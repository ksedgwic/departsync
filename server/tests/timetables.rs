//! Fetching the timetables and checking the copies, with local servers in
//! place of the timetable source and the feed source, and the status call
//! over HTTP.

mod common;

use std::collections::HashMap;
use std::io::{Read, Write};
use std::net::SocketAddr;
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use axum::Router;
use axum::extract::{Query, State};
use axum::http::{HeaderMap, StatusCode};
use axum::routing::get;
use departsync_server::api::{AppState, Setup, router};
use departsync_server::colours::ColourStore;
use departsync_server::feed::FeedSource;
use departsync_server::gtfs_rt::{
    FeedEntity, FeedHeader, FeedMessage, StopTimeUpdate, TripDescriptor, TripUpdate,
};
use departsync_server::logos::Logos;
use departsync_server::places::PlaceSource;
use departsync_server::timetable::{Fit, Share, Timetable};
use departsync_server::timetables::{
    AgencySetting, MAX_ZIP_BYTES, REFRESH_SECS, TimetableSource, TimetableStatus, Timetables,
};
use departsync_server::transit::TransitSource;
use prost::Message;
use serde_json::{Value, json};

use common::{BART_TRIPS, ac_transit, bart};

/// 2026-10-01 00:00 UTC.  Both timetables have services on this day.
const IN_OCTOBER: i64 = 1_790_812_800;

/// 2026-12-24 18:00 UTC, after the last day of the AC Transit timetable.
const IN_LATE_DECEMBER: i64 = 1_798_135_200;

/// 2026-08-01 00:00 UTC, before the first day of both timetables.
const IN_EARLY_AUGUST: i64 = 1_785_542_400;

const MINUTES_10: i64 = 600;

/// Declares a clock that a test sets: a static that holds the time, and a
/// function that reads it.  The server takes its clock as a function, and
/// each test needs a clock of its own because the tests run side by side.
macro_rules! test_clock {
    ($now:ident, $clock:ident) => {
        static $now: AtomicI64 = AtomicI64::new(IN_OCTOBER);
        fn $clock() -> i64 {
            $now.load(Ordering::SeqCst)
        }
    };
}

/// The two stand-ins: what they answer and how often they were asked.
#[derive(Default)]
struct Sources {
    /// How often the timetable of each agency was asked for.
    timetables_asked: Mutex<HashMap<String, usize>>,
    /// While it is set, the timetable source answers with an error status.
    timetables_broken: AtomicBool,
    feeds_asked: AtomicUsize,
    /// The feed of every agency.  Without one the feed source answers with
    /// an error status.
    feed: Mutex<Option<Vec<u8>>>,
}

impl Sources {
    fn timetable_asked(&self, agency: &str) -> usize {
        let asked = self.timetables_asked.lock().unwrap();
        asked.get(agency).copied().unwrap_or(0)
    }

    fn feeds_asked(&self) -> usize {
        self.feeds_asked.load(Ordering::SeqCst)
    }

    fn set_feed(&self, feed: Vec<u8>) {
        *self.feed.lock().unwrap() = Some(feed);
    }
}

/// Stands in for the timetable source.  `BA` and `AC` have the timetables
/// of `common`, `BAD` has a body that is no zip file, and any other agency
/// is not found.
async fn timetable_source(
    State(sources): State<Arc<Sources>>,
    Query(params): Query<HashMap<String, String>>,
) -> (StatusCode, Vec<u8>) {
    let agency = params.get("agency").cloned().unwrap_or_default();
    *sources
        .timetables_asked
        .lock()
        .unwrap()
        .entry(agency.clone())
        .or_default() += 1;
    if sources.timetables_broken.load(Ordering::SeqCst) {
        return (StatusCode::INTERNAL_SERVER_ERROR, Vec::new());
    }
    match agency.as_str() {
        "BA" => (StatusCode::OK, bart().zip()),
        "AC" => (StatusCode::OK, ac_transit().zip()),
        "BAD" => (StatusCode::OK, b"not a zip file".to_vec()),
        _ => (StatusCode::NOT_FOUND, Vec::new()),
    }
}

async fn feed_source(State(sources): State<Arc<Sources>>) -> (StatusCode, Vec<u8>) {
    sources.feeds_asked.fetch_add(1, Ordering::SeqCst);
    match sources.feed.lock().unwrap().clone() {
        Some(feed) => (StatusCode::OK, feed),
        None => (StatusCode::INTERNAL_SERVER_ERROR, Vec::new()),
    }
}

async fn serve(router: Router) -> SocketAddr {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let address = listener.local_addr().unwrap();
    tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
    address
}

/// An address on this machine that nothing listens on.
async fn unused_address() -> SocketAddr {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    listener.local_addr().unwrap()
}

/// Starts the two stand-ins.  The feed source has `feed` for every agency.
async fn start(feed: Option<Vec<u8>>) -> (Arc<Sources>, TimetableSource, FeedSource) {
    let sources = Arc::new(Sources::default());
    *sources.feed.lock().unwrap() = feed;
    let address = serve(
        Router::new()
            .route("/timetable", get(timetable_source))
            .route("/feed", get(feed_source))
            .with_state(sources.clone()),
    )
    .await;
    let timetables =
        TimetableSource::new(format!("http://{address}/timetable?agency={{agency}}")).unwrap();
    let feeds = FeedSource::new(format!("http://{address}/feed?agency={{agency}}")).unwrap();
    (sources, timetables, feeds)
}

/// A feed with `known` trips of the BART timetable and `unknown` other
/// trips.  Each trip is of the line Orange-N and calls at `stops`.
fn feed_with_stops(known: usize, unknown: usize, stops: &[&str]) -> Vec<u8> {
    let known = BART_TRIPS[..known].iter().map(|trip| trip.to_string());
    let unknown = (0..unknown).map(|n| format!("another-trip-{n}"));
    FeedMessage {
        header: Some(FeedHeader {
            timestamp: Some(IN_OCTOBER as u64),
        }),
        entity: known
            .chain(unknown)
            .map(|trip| FeedEntity {
                trip_update: Some(TripUpdate {
                    trip: Some(TripDescriptor {
                        trip_id: Some(trip),
                        schedule_relationship: None,
                        route_id: Some("Orange-N".to_string()),
                    }),
                    stop_time_update: stops
                        .iter()
                        .map(|stop| StopTimeUpdate {
                            stop_sequence: None,
                            arrival: None,
                            departure: None,
                            stop_id: Some(stop.to_string()),
                            schedule_relationship: None,
                        })
                        .collect(),
                }),
            })
            .collect(),
    }
    .encode_to_vec()
}

fn feed(known: usize, unknown: usize) -> Vec<u8> {
    feed_with_stops(known, unknown, &["900201"])
}

/// How a timetable fits a feed of `feed`.
fn fit(known: usize, unknown: usize) -> Fit {
    Fit {
        stops: Share { found: 1, of: 1 },
        lines: Share { found: 1, of: 1 },
        trips: Share {
            found: known,
            of: known + unknown,
        },
    }
}

/// The state of a copy of the BART timetable that was fetched at `fetched`.
fn bart_status(fetched: i64, feed: Option<Fit>, problems: &[&str]) -> TimetableStatus {
    TimetableStatus {
        agency: "BA".to_string(),
        fetched: Some(fetched),
        first_day: Some("2026-08-10".to_string()),
        last_day: Some("2027-01-10".to_string()),
        feed,
        problems: problems.iter().map(|problem| problem.to_string()).collect(),
    }
}

fn setting(text: &str) -> Timetables {
    match Timetables::from_setting(text) {
        Ok(timetables) => timetables,
        Err(error) => panic!("{text:?}: {error}"),
    }
}

#[test]
fn the_setting_names_the_agencies_and_their_words() {
    let agency = |code: &str, via: Option<&str>| AgencySetting {
        code: code.to_string(),
        via: via.map(str::to_string),
    };

    assert_eq!(
        setting("BA=BART,AC").agencies(),
        [agency("BA", Some("BART")), agency("AC", None)]
    );
    assert_eq!(
        setting(" BA = BART , SF=light rail ").agencies(),
        [agency("BA", Some("BART")), agency("SF", Some("light rail"))]
    );
    assert_eq!(setting("AC").agencies(), [agency("AC", None)]);
}

#[test]
fn a_setting_that_names_no_agency_or_one_twice_is_refused() {
    for text in [
        "",
        " ",
        "BA,,AC",
        "BA,",
        "BA,BA",
        "BA=BART,BA=train",
        "TOOLONGCODE",
        "B A",
        "B/A",
        "{agency}",
        "BA=",
        "BA= ",
        "BA=seventeen letters",
        "BA=BART\u{7}",
    ] {
        assert!(Timetables::from_setting(text).is_err(), "{text:?}");
    }
}

#[tokio::test]
async fn the_first_pass_fetches_each_timetable_and_checks_it_against_the_feed() {
    test_clock!(NOW, clock);
    let (sources, source, feeds) = start(Some(feed(6, 4))).await;
    let timetables = setting("BA=BART");

    assert!(timetables.covered().is_empty());
    timetables.refresh(&source, &feeds, clock).await;

    assert_eq!(
        timetables.status(IN_OCTOBER),
        [bart_status(IN_OCTOBER, Some(fit(6, 4)), &[])]
    );
    let covered = timetables.covered();
    assert_eq!(covered.len(), 1);
    assert_eq!(covered[0].code, "BA");
    assert_eq!(covered[0].via.as_deref(), Some("BART"));
    assert_eq!(covered[0].timetable.stop_count(), 15);
    assert_eq!(sources.timetable_asked("BA"), 1);
    assert_eq!(sources.feeds_asked(), 1);
}

#[tokio::test]
async fn a_copy_is_kept_for_a_day_and_then_fetched_again() {
    test_clock!(NOW, clock);
    let (sources, source, feeds) = start(Some(feed(6, 4))).await;
    let timetables = setting("BA");
    timetables.refresh(&source, &feeds, clock).await;

    NOW.store(IN_OCTOBER + REFRESH_SECS - 1, Ordering::SeqCst);
    timetables.refresh(&source, &feeds, clock).await;
    assert_eq!(sources.timetable_asked("BA"), 1);
    // A copy that has been checked against the feed is not checked again.
    assert_eq!(sources.feeds_asked(), 1);

    let a_day_later = IN_OCTOBER + REFRESH_SECS;
    NOW.store(a_day_later, Ordering::SeqCst);
    sources.set_feed(feed(5, 5));
    timetables.refresh(&source, &feeds, clock).await;
    assert_eq!(sources.timetable_asked("BA"), 2);
    assert_eq!(sources.feeds_asked(), 2);
    assert_eq!(
        timetables.status(a_day_later),
        [bart_status(a_day_later, Some(fit(5, 5)), &[])]
    );
}

#[tokio::test]
async fn a_timetable_that_does_not_fit_the_feed_is_a_problem() {
    test_clock!(NOW, clock);

    // Fewer than half of the feed's trips.
    let (_, source, feeds) = start(Some(feed(4, 6))).await;
    let timetables = setting("BA");
    timetables.refresh(&source, &feeds, clock).await;
    let problem = "the timetable of BA does not fit the live feed: \
                   it holds 4 of the feed's 10 trips and 1 of its 1 stops";
    assert_eq!(
        timetables.status(IN_OCTOBER),
        [bart_status(IN_OCTOBER, Some(fit(4, 6)), &[problem])]
    );

    // Fewer than nine in ten of the feed's stops.
    let stops = [
        "900101", "900201", "900301", "904601", "900102", "900202", "900302", "904602", "900103",
        "999998", "999999",
    ];
    let (_, source, feeds) = start(Some(feed_with_stops(6, 4, &stops))).await;
    let timetables = setting("BA");
    timetables.refresh(&source, &feeds, clock).await;
    let status = timetables.status(IN_OCTOBER);
    assert_eq!(
        status[0].problems,
        ["the timetable of BA does not fit the live feed: \
          it holds 6 of the feed's 10 trips and 9 of its 11 stops"]
    );

    // Nine in ten of the stops are enough.
    let (_, source, feeds) = start(Some(feed_with_stops(6, 4, &stops[..10]))).await;
    let timetables = setting("BA");
    timetables.refresh(&source, &feeds, clock).await;
    let status = timetables.status(IN_OCTOBER);
    assert_eq!(status[0].feed.unwrap().stops, Share { found: 9, of: 10 });
    assert!(status[0].problems.is_empty(), "{:?}", status[0].problems);
}

#[tokio::test]
async fn a_feed_with_few_trips_is_not_judged_by_and_is_read_again_after_an_hour() {
    test_clock!(NOW, clock);
    // Nine trips, of which the timetable holds none.
    let (sources, source, feeds) = start(Some(feed(0, 9))).await;
    let timetables = setting("BA");
    timetables.refresh(&source, &feeds, clock).await;
    assert_eq!(
        timetables.status(IN_OCTOBER),
        [bart_status(IN_OCTOBER, None, &[])]
    );
    assert_eq!(sources.feeds_asked(), 1);

    sources.set_feed(feed(0, 10));
    NOW.store(IN_OCTOBER + 3600 - 1, Ordering::SeqCst);
    timetables.refresh(&source, &feeds, clock).await;
    assert_eq!(sources.feeds_asked(), 1);

    NOW.store(IN_OCTOBER + 3600, Ordering::SeqCst);
    timetables.refresh(&source, &feeds, clock).await;
    assert_eq!(sources.feeds_asked(), 2);
    let problem = "the timetable of BA does not fit the live feed: \
                   it holds 0 of the feed's 10 trips and 1 of its 1 stops";
    assert_eq!(
        timetables.status(IN_OCTOBER + 3600),
        [bart_status(IN_OCTOBER, Some(fit(0, 10)), &[problem])]
    );
    assert_eq!(sources.timetable_asked("BA"), 1);
}

#[tokio::test]
async fn a_feed_that_cannot_be_read_leaves_the_copy_unchecked() {
    test_clock!(NOW, clock);
    let (sources, source, feeds) = start(None).await;
    let timetables = setting("BA");
    timetables.refresh(&source, &feeds, clock).await;

    assert_eq!(
        timetables.status(IN_OCTOBER),
        [bart_status(IN_OCTOBER, None, &[])]
    );
    assert_eq!(timetables.covered().len(), 1);
    assert_eq!(sources.feeds_asked(), 1);
}

#[tokio::test]
async fn a_fetch_that_fails_keeps_the_copy_and_is_tried_again_at_the_next_pass() {
    test_clock!(NOW, clock);
    let (sources, source, feeds) = start(Some(feed(6, 4))).await;
    let timetables = setting("BA");
    timetables.refresh(&source, &feeds, clock).await;

    sources.timetables_broken.store(true, Ordering::SeqCst);
    let a_day_later = IN_OCTOBER + REFRESH_SECS;
    NOW.store(a_day_later, Ordering::SeqCst);
    timetables.refresh(&source, &feeds, clock).await;
    let problem = "the last fetch of the timetable of BA failed: \
                   the source answered 500 Internal Server Error";
    assert_eq!(
        timetables.status(a_day_later),
        [bart_status(IN_OCTOBER, Some(fit(6, 4)), &[problem])]
    );
    assert_eq!(timetables.covered().len(), 1);
    assert_eq!(sources.timetable_asked("BA"), 2);

    NOW.store(a_day_later + MINUTES_10, Ordering::SeqCst);
    timetables.refresh(&source, &feeds, clock).await;
    assert_eq!(sources.timetable_asked("BA"), 3);

    sources.timetables_broken.store(false, Ordering::SeqCst);
    let repaired = a_day_later + 2 * MINUTES_10;
    NOW.store(repaired, Ordering::SeqCst);
    timetables.refresh(&source, &feeds, clock).await;
    assert_eq!(sources.timetable_asked("BA"), 4);
    assert_eq!(
        timetables.status(repaired),
        [bart_status(repaired, Some(fit(6, 4)), &[])]
    );
}

#[tokio::test]
async fn an_agency_without_a_timetable_does_not_stop_the_others() {
    test_clock!(NOW, clock);
    let (sources, source, feeds) = start(Some(feed(6, 4))).await;
    let timetables = setting("BAD,XX,BA");
    timetables.refresh(&source, &feeds, clock).await;

    let status = timetables.status(IN_OCTOBER);
    assert_eq!(status.len(), 3);
    for (status, reason) in [
        (&status[0], "not a timetable zip file: "),
        (&status[1], "the source answered 404 Not Found"),
    ] {
        assert_eq!(status.fetched, None);
        assert_eq!(status.first_day, None);
        assert_eq!(status.last_day, None);
        assert_eq!(status.feed, None);
        let agency = &status.agency;
        assert_eq!(status.problems.len(), 2, "{:?}", status.problems);
        assert_eq!(
            status.problems[0],
            format!("no timetable of {agency} has been fetched")
        );
        let failed = format!("the last fetch of the timetable of {agency} failed: {reason}");
        assert!(
            status.problems[1].starts_with(&failed),
            "{:?}",
            status.problems
        );
    }
    assert_eq!(status[2], bart_status(IN_OCTOBER, Some(fit(6, 4)), &[]));
    let covered = timetables.covered();
    assert_eq!(covered.len(), 1);
    assert_eq!(covered[0].code, "BA");

    // A timetable that was never fetched is asked for again at each pass.
    timetables.refresh(&source, &feeds, clock).await;
    assert_eq!(sources.timetable_asked("BAD"), 2);
    assert_eq!(sources.timetable_asked("XX"), 2);
    assert_eq!(sources.timetable_asked("BA"), 1);
    // Only the agency with a timetable has its feed read.
    assert_eq!(sources.feeds_asked(), 1);
}

#[test]
fn the_days_of_a_copy_are_judged_at_the_time_of_the_question() {
    let timetables = setting("AC");
    let timetable = Timetable::from_zip(&ac_transit().zip()).unwrap();
    timetables.put("AC", timetable, IN_EARLY_AUGUST);
    let problems = |now| timetables.status(now).remove(0).problems;

    assert_eq!(
        problems(IN_EARLY_AUGUST),
        ["the timetable of AC begins on 2026-08-09"]
    );
    assert!(problems(IN_OCTOBER).is_empty());
    assert_eq!(
        problems(IN_LATE_DECEMBER),
        ["the timetable of AC ended on 2026-12-05"]
    );
}

#[tokio::test]
async fn a_fetch_error_does_not_name_the_address() {
    test_clock!(NOW, clock);
    let (_, _, feeds) = start(None).await;
    let unused = unused_address().await;
    let source = TimetableSource::new(format!(
        "http://{unused}/timetable?api_key=secret&agency={{agency}}"
    ))
    .unwrap();
    let timetables = setting("BA");
    timetables.refresh(&source, &feeds, clock).await;

    let problems = timetables.status(IN_OCTOBER).remove(0).problems;
    assert_eq!(problems.len(), 2, "{problems:?}");
    assert!(
        problems[1].starts_with("the last fetch of the timetable of BA failed: request failed"),
        "{problems:?}"
    );
    for part in ["secret", "api_key", &unused.port().to_string()] {
        assert!(!problems[1].contains(part), "{problems:?}");
    }
}

/// A source that answers one request with `length` bytes.  It does not say
/// how long its answer is; it closes the connection at the end.
fn source_of_length(length: usize) -> TimetableSource {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let address = listener.local_addr().unwrap();
    std::thread::spawn(move || {
        let (mut stream, _) = listener.accept().unwrap();
        let mut request = [0; 4096];
        let _ = stream.read(&mut request);
        let head = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nConnection: close\r\n\r\n";
        let mut left = length;
        let part = vec![0; 1024 * 1024];
        // The client gives up at the limit, and the next write fails.
        if stream.write_all(head.as_bytes()).is_err() {
            return;
        }
        while left > 0 {
            let count = left.min(part.len());
            if stream.write_all(&part[..count]).is_err() {
                return;
            }
            left -= count;
        }
    });
    TimetableSource::new(format!("http://{address}/timetable?agency={{agency}}")).unwrap()
}

#[tokio::test]
async fn a_file_that_is_larger_than_the_limit_is_given_up_on() {
    let file = source_of_length(MAX_ZIP_BYTES).fetch("BA").await.unwrap();
    assert_eq!(file.len(), MAX_ZIP_BYTES);

    match source_of_length(MAX_ZIP_BYTES + 1).fetch("BA").await {
        Ok(file) => panic!("{} bytes were taken", file.len()),
        Err(error) => assert_eq!(error.to_string(), "the file is larger than 64 MB"),
    }
}

#[tokio::test]
async fn a_redirect_of_the_source_does_not_pass_the_address_on() {
    // The place that a redirect names keeps the `Referer` header of each
    // request.  The header would hold the address with its key.
    let referers: Arc<Mutex<Vec<Option<String>>>> = Arc::default();
    let elsewhere = {
        let referers = referers.clone();
        move |headers: HeaderMap| async move {
            let referer = headers.get("Referer").map(|value| format!("{value:?}"));
            referers.lock().unwrap().push(referer);
            bart().zip()
        }
    };
    let other = serve(Router::new().route("/elsewhere", get(elsewhere))).await;
    let redirect = move || async move {
        (
            StatusCode::FOUND,
            [("Location", format!("http://{other}/elsewhere"))],
        )
    };
    let redirecting = serve(Router::new().route("/timetable", get(redirect))).await;
    let source = TimetableSource::new(format!(
        "http://{redirecting}/timetable?api_key=secret&agency={{agency}}"
    ))
    .unwrap();

    let file = source.fetch("BA").await.unwrap();
    assert!(Timetable::from_zip(&file).is_ok());
    assert_eq!(*referers.lock().unwrap(), [None]);
}

#[test]
fn the_address_of_the_timetables_needs_the_placeholder_and_http() {
    for address in [
        "https://source.example/timetable?api_key=secret",
        "ftp://source.example/timetable?api_key=secret&agency={agency}",
        "source.example/timetable?api_key=secret&agency={agency}",
    ] {
        let Err(error) = TimetableSource::new(address.to_string()) else {
            panic!("{address} was taken");
        };
        assert!(!error.contains("secret"), "{error}");
    }
    let address = "https://source.example/timetable?api_key=secret&agency={agency}";
    assert!(TimetableSource::new(address.to_string()).is_ok());
}

/// The server with `timetables`.  Its place search and its routing service
/// are not asked by the status call.
async fn start_server(timetables: Option<Timetables>, clock: fn() -> i64) -> SocketAddr {
    let unused = unused_address().await;
    let key = "test-key".to_string();
    let setup = timetables.map(|timetables| Setup {
        places: PlaceSource::new(format!("http://{unused}/places"), key.clone()).unwrap(),
        transit: TransitSource::new(format!("http://{unused}/routes"), key.clone()).unwrap(),
        timetables: Arc::new(timetables),
        colours: Arc::new(ColourStore::in_memory()),
    });
    let state = AppState {
        feeds: FeedSource::new(format!("http://{unused}/feed?agency={{agency}}")).unwrap(),
        walks: None,
        setup,
        logos: Logos::default(),
        access: None,
        clock,
    };
    serve(router(state)).await
}

async fn get_timetables(server: SocketAddr) -> (StatusCode, Value) {
    // Without `no_proxy` a proxy variable in the environment would send
    // the request away from this machine.
    let client = reqwest::Client::builder().no_proxy().build().unwrap();
    let response = client
        .get(format!("http://{server}/v1/timetables"))
        .send()
        .await
        .unwrap();
    let status = StatusCode::from_u16(response.status().as_u16()).unwrap();
    (status, response.json().await.unwrap())
}

#[tokio::test]
async fn the_status_call_gives_the_state_of_each_timetable() {
    test_clock!(NOW, clock);
    let (_, source, feeds) = start(Some(feed(6, 4))).await;
    let timetables = setting("BA=BART,XX");
    timetables.refresh(&source, &feeds, clock).await;
    NOW.store(IN_OCTOBER + MINUTES_10, Ordering::SeqCst);
    let server = start_server(Some(timetables), clock).await;

    let (status, answer) = get_timetables(server).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer,
        json!({
            "server_time": IN_OCTOBER + MINUTES_10,
            "timetables": [
                {
                    "agency": "BA",
                    "fetched": IN_OCTOBER,
                    "first_day": "2026-08-10",
                    "last_day": "2027-01-10",
                    "feed": {
                        "stops": {"found": 1, "of": 1},
                        "lines": {"found": 1, "of": 1},
                        "trips": {"found": 6, "of": 10},
                    },
                    "problems": [],
                },
                {
                    "agency": "XX",
                    "fetched": null,
                    "first_day": null,
                    "last_day": null,
                    "feed": null,
                    "problems": [
                        "no timetable of XX has been fetched",
                        "the last fetch of the timetable of XX failed: \
                         the source answered 404 Not Found",
                    ],
                },
            ],
        })
    );
}

#[tokio::test]
async fn the_status_call_of_a_server_without_the_setup_call_says_so() {
    let server = start_server(None, || IN_OCTOBER).await;
    let (status, answer) = get_timetables(server).await;

    assert_eq!(status, StatusCode::SERVICE_UNAVAILABLE);
    assert_eq!(
        answer,
        json!({"error": "this server is not set up for the setup call"})
    );
}
