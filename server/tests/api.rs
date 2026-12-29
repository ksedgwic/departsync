//! The departures call over HTTP, with a local server in place of the feed
//! source.

mod common;

use std::collections::HashMap;
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};

use axum::Router;
use axum::extract::Query;
use axum::http::{HeaderMap, StatusCode};
use axum::routing::get;
use departsync_server::api::{AppState, Setup, router};
use departsync_server::colours::{ColourStore, LineColours};
use departsync_server::feed::FeedSource;
use departsync_server::gtfs_rt::{
    FeedEntity, FeedHeader, FeedMessage, StopTimeEvent, StopTimeUpdate, TripDescriptor, TripUpdate,
};
use departsync_server::logos::Logos;
use departsync_server::places::PlaceSource;
use departsync_server::timetable::Timetable;
use departsync_server::timetables::Timetables;
use departsync_server::transit::TransitSource;
use prost::Message;
use serde_json::{Value, json};

const BART_FEED_TIME: i64 = 1798135207;

fn bart_feed_time() -> i64 {
    BART_FEED_TIME
}

fn saved_feed(name: &str) -> Vec<u8> {
    let path = format!("{}/tests/data/{name}", env!("CARGO_MANIFEST_DIR"));
    std::fs::read(&path).unwrap_or_else(|error| panic!("{path}: {error}"))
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

/// A feed with line names that hold a space or a slash, as some agencies
/// have them.  Each line has one departure at stop `S`; `Blue` is there to
/// show that `Blue Line` is not taken apart.
fn feed_with_spaces_and_slashes() -> Vec<u8> {
    let departure = |line: &str, seconds: i64| FeedEntity {
        trip_update: Some(TripUpdate {
            trip: Some(TripDescriptor {
                trip_id: Some(format!("trip {line}")),
                schedule_relationship: None,
                route_id: Some(line.to_string()),
            }),
            stop_time_update: vec![StopTimeUpdate {
                stop_sequence: None,
                arrival: None,
                departure: Some(StopTimeEvent {
                    time: Some(BART_FEED_TIME + seconds),
                }),
                stop_id: Some("S".to_string()),
                schedule_relationship: None,
            }],
        }),
    };
    FeedMessage {
        header: Some(FeedHeader {
            timestamp: Some(BART_FEED_TIME as u64),
        }),
        entity: vec![
            departure("Blue Line", 60),
            departure("Hollis/Holi", 120),
            departure("Blue", 180),
        ],
    }
    .encode_to_vec()
}

/// A feed with the three trips of `common::round_trips`.  Each calls at
/// stop 50292 first and last.  The feed gives the calls of `12-north` the
/// numbers of the timetable and those of `72-north` their places in the
/// trip, and it gives the calls of `12-south` no numbers.
fn feed_with_round_trips() -> Vec<u8> {
    let trip = |trip: &str, line: &str, minutes: i64, numbers: [Option<u32>; 4]| FeedEntity {
        trip_update: Some(TripUpdate {
            trip: Some(TripDescriptor {
                trip_id: Some(trip.to_string()),
                schedule_relationship: None,
                route_id: Some(line.to_string()),
            }),
            stop_time_update: ["50292", "59393", "52999", "50292"]
                .iter()
                .zip(numbers)
                .zip([0, 3, 7, 12])
                .map(|((stop, number), later)| StopTimeUpdate {
                    stop_sequence: number,
                    arrival: Some(StopTimeEvent {
                        time: Some(BART_FEED_TIME + (minutes + later) * 60),
                    }),
                    departure: None,
                    stop_id: Some(stop.to_string()),
                    schedule_relationship: None,
                })
                .collect(),
        }),
    };
    FeedMessage {
        header: Some(FeedHeader {
            timestamp: Some(BART_FEED_TIME as u64),
        }),
        entity: vec![
            trip("12-north", "12", 1, [Some(2), Some(4), Some(6), Some(8)]),
            trip("12-south", "12", 21, [None; 4]),
            trip("72-north", "72", 41, [Some(1), Some(2), Some(3), Some(4)]),
        ],
    }
    .encode_to_vec()
}

/// Stands in for the feed source.  `BA` has the saved BART feed, `ODD` has
/// the feed with spaces and slashes in its line names, `ROUND` has the feed
/// with round trips, `BAD` has a body that is not a feed, `EMPTY` has an
/// empty body, and any other agency gets an error status.
async fn feed_source(Query(params): Query<HashMap<String, String>>) -> (StatusCode, Vec<u8>) {
    match params.get("agency").map(String::as_str) {
        Some("BA") => (StatusCode::OK, saved_feed("bart.pb")),
        Some("ODD") => (StatusCode::OK, feed_with_spaces_and_slashes()),
        Some("ROUND") => (StatusCode::OK, feed_with_round_trips()),
        Some("BAD") => (StatusCode::OK, b"not a feed".to_vec()),
        Some("EMPTY") => (StatusCode::OK, Vec::new()),
        _ => (StatusCode::INTERNAL_SERVER_ERROR, Vec::new()),
    }
}

/// Starts the feed source and the server, and returns the server's address.
async fn start() -> SocketAddr {
    let source = serve(Router::new().route("/feed", get(feed_source))).await;
    start_with_feed_url(format!("http://{source}/feed?agency={{agency}}")).await
}

async fn start_with_feed_url(feed_url: String) -> SocketAddr {
    let state = AppState {
        feeds: FeedSource::new(feed_url).unwrap(),
        walks: None,
        setup: None,
        logos: Logos::default(),
        access: None,
        clock: bart_feed_time,
    };
    serve(router(state)).await
}

/// Starts the feed source and a server that is set up for the setup call.
/// Returns the server's address and its store of line colours.
async fn start_with_store() -> (SocketAddr, Arc<ColourStore>) {
    let (server, store, _) = start_with_setup().await;
    (server, store)
}

/// The same, and returns the server's timetables as well.  They are empty.
/// The server's place search and its routing service are not asked by the
/// departures call.
async fn start_with_setup() -> (SocketAddr, Arc<ColourStore>, Arc<Timetables>) {
    let store = Arc::new(ColourStore::in_memory());
    let timetables = Arc::new(Timetables::from_setting("BA=BART,AC").unwrap());
    let source = serve(Router::new().route("/feed", get(feed_source))).await;
    let unused = unused_address().await;
    let key = "test-key".to_string();
    let state = AppState {
        feeds: FeedSource::new(format!("http://{source}/feed?agency={{agency}}")).unwrap(),
        walks: None,
        setup: Some(Setup {
            places: PlaceSource::new(format!("http://{unused}/places"), key.clone()).unwrap(),
            transit: TransitSource::new(format!("http://{unused}/routes"), key).unwrap(),
            timetables: timetables.clone(),
            colours: store.clone(),
        }),
        logos: Logos::default(),
        access: None,
        clock: bart_feed_time,
    };
    (serve(router(state)).await, store, timetables)
}

/// Gives the store the colours of one answer of the routing service, each
/// an agency's code, a line's id and a colour.
async fn learn(store: &Arc<ColourStore>, colours: &[(&str, &str, &str)]) {
    let mut newer = LineColours::default();
    for (agency, line, colour) in colours {
        newer.set(agency, line, colour);
    }
    assert_eq!(store.learn(newer).await.1, Ok(()));
}

async fn get_json(server: SocketAddr, path_and_query: &str) -> (StatusCode, Value) {
    // Without `no_proxy` a proxy variable in the environment would send
    // the request away from this machine.
    let client = reqwest::Client::builder().no_proxy().build().unwrap();
    let response = client
        .get(format!("http://{server}{path_and_query}"))
        .send()
        .await
        .unwrap();
    let status = StatusCode::from_u16(response.status().as_u16()).unwrap();
    let body = response.text().await.unwrap();
    let value = serde_json::from_str(&body).unwrap_or_else(|error| panic!("{body}: {error}"));
    (status, value)
}

async fn departure_count(server: SocketAddr, query: &str) -> usize {
    let (status, body) = get_json(server, &format!("/v1/departures?{query}")).await;
    assert_eq!(status, StatusCode::OK, "{query}");
    body["departures"].as_array().unwrap().len()
}

async fn assert_error(server: SocketAddr, query: &str, expected: StatusCode) {
    let (status, body) = get_json(server, &format!("/v1/departures?{query}")).await;
    assert_eq!(status, expected, "{query}");
    assert!(body["error"].is_string(), "{query}");
}

#[tokio::test]
async fn answers_with_the_departures_of_the_asked_lines() {
    let server = start().await;
    let (status, body) = get_json(
        server,
        "/v1/departures?agency=BA&stop=900201&lines=Red-N,Orange-N",
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        body,
        json!({
            "agency": "BA",
            "stops": ["900201"],
            "server_time": BART_FEED_TIME,
            "feed_time": BART_FEED_TIME,
            "departures": [
                {"stop": "900201", "line": "Red-N", "time": 1798135555, "trip": "1965678"},
                {"stop": "900201", "line": "Orange-N", "time": 1798136083, "trip": "1965380"},
                {"stop": "900201", "line": "Red-N", "time": 1798136595, "trip": "1965679"},
                {"stop": "900201", "line": "Orange-N", "time": 1798137283, "trip": "1965381"},
                {"stop": "900201", "line": "Red-N", "time": 1798137795, "trip": "1965680"},
                {"stop": "900201", "line": "Orange-N", "time": 1798138483, "trip": "1965382"},
            ],
        })
    );
}

/// A departure has the colour that the server holds for its line of the
/// asked agency when the request comes.
#[tokio::test]
async fn a_departure_has_the_colour_that_the_server_holds_for_its_line() {
    let (server, store) = start_with_store().await;
    let departures = || async {
        let query = "/v1/departures?agency=BA&stop=900201&lines=Red-N,Orange-N";
        let (status, body) = get_json(server, query).await;
        assert_eq!(status, StatusCode::OK);
        body["departures"].clone()
    };
    let with_red = |red: Option<&str>| {
        let mut expected = json!([
            {"stop": "900201", "line": "Red-N", "time": 1798135555, "trip": "1965678"},
            {"stop": "900201", "line": "Orange-N", "time": 1798136083, "trip": "1965380"},
            {"stop": "900201", "line": "Red-N", "time": 1798136595, "trip": "1965679"},
            {"stop": "900201", "line": "Orange-N", "time": 1798137283, "trip": "1965381"},
            {"stop": "900201", "line": "Red-N", "time": 1798137795, "trip": "1965680"},
            {"stop": "900201", "line": "Orange-N", "time": 1798138483, "trip": "1965382"},
        ]);
        for departure in expected.as_array_mut().unwrap() {
            if let (Some(red), "Red-N") = (red, departure["line"].as_str().unwrap()) {
                departure["colour"] = json!(red);
            }
        }
        expected
    };

    // The server holds no colour yet.
    assert_eq!(departures().await, with_red(None));

    // An answer of the routing service brings the colour of Red-N.  The
    // answer has no colour for Orange-N: the server holds one only for a
    // line of that id of another agency.
    learn(
        &store,
        &[("BA", "Red-N", "#f20000"), ("AC", "Orange-N", "#f29130")],
    )
    .await;
    assert_eq!(departures().await, with_red(Some("#f20000")));

    // A later answer changes the colour.
    learn(&store, &[("BA", "Red-N", "#aa3366")]).await;
    assert_eq!(departures().await, with_red(Some("#aa3366")));
}

/// The platform has three Red-N and three Orange-N trains in the hour.
/// The saved feed lists four trains at Pittsburg / Bay Point, platform
/// 903801, and two of them end there.
#[tokio::test]
async fn a_train_that_ends_at_the_stop_is_left_out_when_the_server_has_the_timetable() {
    let (server, _, timetables) = start_with_setup().await;
    let trips = || async {
        let (status, body) = get_json(server, "/v1/departures?agency=BA&stop=903801").await;
        assert_eq!(status, StatusCode::OK);
        let departures = body["departures"].as_array().unwrap().clone();
        let trip = |departure: &Value| departure["trip"].as_str().unwrap().to_string();
        departures.iter().map(trip).collect::<Vec<String>>()
    };
    let timetable = || Timetable::from_zip(&common::bart_at_pittsburg().zip()).unwrap();

    // The server has no timetable yet.
    assert_eq!(trips().await, ["1965317", "1965252", "1965319", "1965254"]);
    // The timetable of another agency is not asked.
    timetables.put("AC", timetable(), BART_FEED_TIME);
    assert_eq!(trips().await, ["1965317", "1965252", "1965319", "1965254"]);
    timetables.put("BA", timetable(), BART_FEED_TIME);
    assert_eq!(trips().await, ["1965252", "1965254"]);
}

/// A trip that ends at the stop where it starts has two entries for the
/// stop.  The numbers of the calls tell which one is the end.
#[tokio::test]
async fn a_round_trip_keeps_its_first_call_and_loses_its_last_by_the_number() {
    let (server, _, timetables) = start_with_setup().await;
    let calls = || async {
        let (status, body) = get_json(server, "/v1/departures?agency=ROUND&stop=50292").await;
        assert_eq!(status, StatusCode::OK);
        let departures = body["departures"].as_array().unwrap().clone();
        let call = |departure: &Value| {
            let minutes = (departure["time"].as_i64().unwrap() - BART_FEED_TIME) / 60;
            (departure["trip"].as_str().unwrap().to_string(), minutes)
        };
        departures.iter().map(call).collect::<Vec<(String, i64)>>()
    };
    let call = |trip: &str, minutes: i64| (trip.to_string(), minutes);

    assert_eq!(
        calls().await,
        [
            call("12-north", 1),
            call("12-north", 13),
            call("12-south", 21),
            call("12-south", 33),
            call("72-north", 41),
            call("72-north", 53),
        ]
    );
    let timetable = Timetable::from_zip(&common::round_trips().zip()).unwrap();
    timetables.put("ROUND", timetable, BART_FEED_TIME);
    // The last call of `12-south` has no number, so it stays.
    assert_eq!(
        calls().await,
        [
            call("12-north", 1),
            call("12-south", 21),
            call("12-south", 33),
            call("72-north", 41),
        ]
    );
}

/// A server that is not set up for the setup call has no timetables.
#[tokio::test]
async fn a_train_that_ends_at_the_stop_is_listed_by_a_server_without_timetables() {
    let server = start().await;
    assert_eq!(departure_count(server, "agency=BA&stop=903801").await, 4);
}

/// The answer for two platforms of 19th St Oakland has the departures at
/// both, each with its platform.
#[tokio::test]
async fn the_stop_parameter_takes_several_stops() {
    let server = start().await;
    let query = "/v1/departures?agency=BA&stop=900201,900203&lines=Red-N,Yellow-N";
    let (status, body) = get_json(server, query).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        body,
        json!({
            "agency": "BA",
            "stops": ["900201", "900203"],
            "server_time": BART_FEED_TIME,
            "feed_time": BART_FEED_TIME,
            "departures": [
                {"stop": "900201", "line": "Red-N", "time": 1798135555, "trip": "1965678"},
                {"stop": "900203", "line": "Yellow-N", "time": 1798135701, "trip": "1965319"},
                {"stop": "900203", "line": "Yellow-N", "time": 1798136113, "trip": "1965254"},
                {"stop": "900201", "line": "Red-N", "time": 1798136595, "trip": "1965679"},
                {"stop": "900203", "line": "Yellow-N", "time": 1798136809, "trip": "1965320"},
                {"stop": "900203", "line": "Yellow-N", "time": 1798137313, "trip": "1965255"},
                {"stop": "900201", "line": "Red-N", "time": 1798137795, "trip": "1965680"},
                {"stop": "900203", "line": "Yellow-N", "time": 1798138009, "trip": "1965321"},
                {"stop": "900203", "line": "Yellow-N", "time": 1798138513, "trip": "1965256"},
            ],
        })
    );
}

#[tokio::test]
async fn spaces_empty_items_and_repeats_in_stop_are_ignored() {
    let server = start().await;
    let query = "/v1/departures?agency=BA&stop=%20900203%20,,900201,900203,";
    let (status, body) = get_json(server, query).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body["stops"], json!(["900203", "900201"]));
    // Platform 1 has 6 departures in the hour and platform 3 has 6.
    assert_eq!(body["departures"].as_array().unwrap().len(), 12);
}

#[tokio::test]
async fn the_lines_parameter_limits_the_answer() {
    let server = start().await;
    assert_eq!(
        departure_count(server, "agency=BA&stop=900201&lines=Red-N").await,
        3
    );
    assert_eq!(departure_count(server, "agency=BA&stop=900201").await, 6);
    assert_eq!(
        departure_count(server, "agency=BA&stop=900201&lines=").await,
        6
    );
}

#[tokio::test]
async fn spaces_and_empty_items_in_lines_are_ignored() {
    let server = start().await;
    assert_eq!(
        departure_count(server, "agency=BA&stop=900201&lines=%20Red-N%20,,").await,
        3
    );
}

async fn departure_lines(server: SocketAddr, query: &str) -> Vec<String> {
    let (status, body) = get_json(server, &format!("/v1/departures?{query}")).await;
    assert_eq!(status, StatusCode::OK, "{query}");
    let departures = body["departures"].as_array().unwrap();
    let line = |departure: &Value| departure["line"].as_str().unwrap().to_string();
    departures.iter().map(line).collect()
}

#[tokio::test]
async fn an_escaped_line_name_with_a_space_or_a_slash_is_matched() {
    let server = start().await;
    // As the watch app writes them: "+" for the space, "%2F" for the slash
    // and "%2C" for the comma between two lines.
    assert_eq!(
        departure_lines(server, "agency=ODD&stop=S&lines=Blue+Line%2CHollis%2FHoli").await,
        ["Blue Line", "Hollis/Holi"]
    );
    assert_eq!(
        departure_lines(server, "agency=ODD&stop=S&lines=Blue%20Line").await,
        ["Blue Line"]
    );
    assert_eq!(
        departure_lines(server, "agency=ODD&stop=S&lines=Blue").await,
        ["Blue"]
    );
}

#[tokio::test]
async fn an_unknown_stop_has_an_empty_list() {
    let server = start().await;
    assert_eq!(departure_count(server, "agency=BA&stop=nowhere").await, 0);
}

#[tokio::test]
async fn refuses_a_request_without_agency_or_stop() {
    let server = start().await;
    for query in [
        "stop=900201",
        "agency=&stop=900201",
        "agency=BA",
        "agency=BA&stop=",
        // A stop parameter that names no stop.
        "agency=BA&stop=,",
        "agency=BA&stop=%20",
        "",
    ] {
        assert_error(server, query, StatusCode::BAD_REQUEST).await;
    }
}

#[tokio::test]
async fn refuses_a_parameter_that_is_given_twice() {
    let server = start().await;
    for query in [
        "agency=BA&agency=XX&stop=900201",
        "agency=BA&stop=900201&stop=900202",
    ] {
        assert_error(server, query, StatusCode::BAD_REQUEST).await;
    }
}

/// The agency becomes part of the feed's address.  `A%26b%3Dc` is `A&b=c`,
/// which would add a parameter to it.
#[tokio::test]
async fn refuses_an_agency_that_is_not_a_code() {
    let server = start().await;
    for agency in ["A%26b%3Dc", "..%2Fother", "B%20A", "ABCDEFGHI"] {
        let query = format!("agency={agency}&stop=900201");
        assert_error(server, &query, StatusCode::BAD_REQUEST).await;
    }
}

#[tokio::test]
async fn reports_a_feed_that_cannot_be_read() {
    let server = start().await;
    // The source answers with an error status, with a body that is not a
    // feed, and with an empty body.
    for agency in ["XX", "BAD", "EMPTY"] {
        let query = format!("agency={agency}&stop=900201");
        assert_error(server, &query, StatusCode::BAD_GATEWAY).await;
    }
}

#[tokio::test]
async fn reports_a_feed_source_that_refuses_the_connection() {
    let unused = unused_address().await;
    let server = start_with_feed_url(format!("http://{unused}/feed?agency={{agency}}")).await;
    assert_error(server, "agency=BA&stop=900201", StatusCode::BAD_GATEWAY).await;
}

#[tokio::test]
async fn a_fetch_error_does_not_name_the_feed_address() {
    let unused = unused_address().await;
    let feeds = FeedSource::new(format!(
        "http://{unused}/private-path?agency={{agency}}&key=private-key"
    ))
    .unwrap();
    let message = match feeds.fetch("BA").await {
        Ok(_) => panic!("the fetch succeeded"),
        Err(error) => error.to_string(),
    };
    for part in ["private-path", "private-key", &unused.to_string()] {
        assert!(!message.contains(part), "{message}");
    }
}

#[tokio::test]
async fn a_redirect_of_the_feed_source_does_not_pass_the_address_on() {
    // The place that a redirect names keeps the `Referer` header of each
    // request.  The header would hold the feed address with its key.
    let referers: Arc<Mutex<Vec<Option<String>>>> = Arc::default();
    let elsewhere = {
        let referers = referers.clone();
        move |headers: HeaderMap| async move {
            let referer = headers.get("Referer").map(|value| format!("{value:?}"));
            referers.lock().unwrap().push(referer);
            saved_feed("bart.pb")
        }
    };
    let other = serve(Router::new().route("/elsewhere", get(elsewhere))).await;
    let redirect = move || async move {
        (
            StatusCode::FOUND,
            [("Location", format!("http://{other}/elsewhere"))],
        )
    };
    let redirecting = serve(Router::new().route("/feed", get(redirect))).await;
    let feeds = FeedSource::new(format!(
        "http://{redirecting}/feed?api_key=secret&agency={{agency}}"
    ))
    .unwrap();

    let feed = feeds.fetch("BA").await.unwrap();
    assert!(!feed.entity.is_empty());
    assert_eq!(*referers.lock().unwrap(), [None]);
}

#[test]
fn a_feed_address_needs_the_agency_placeholder() {
    assert!(FeedSource::new("http://127.0.0.1/feed".to_string()).is_err());
}

#[test]
fn a_feed_address_must_be_an_http_address() {
    for address in [
        "feeds.example/feed?agency={agency}",
        "ftp://feeds.example/feed?agency={agency}",
    ] {
        assert!(FeedSource::new(address.to_string()).is_err(), "{address}");
    }
    assert!(FeedSource::new("https://feeds.example/feed?agency={agency}".to_string()).is_ok());
}
