//! The setup call over HTTP, with local servers in place of the place
//! search and the routing service, and with the timetables of `common`.

mod common;

use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use axum::extract::State;
use axum::http::{HeaderMap, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use departsync_server::access::AccessToken;
use departsync_server::api::{AppState, Setup, router};
use departsync_server::feed::FeedSource;
use departsync_server::places::PlaceSource;
use departsync_server::setup::{Agency, stop_rows, targets};
use departsync_server::timetable::Timetable;
use departsync_server::timetables::Timetables;
use departsync_server::transit::{Ride, TransitSource};
use departsync_server::walk::Place;
use serde_json::{Value, json};

use common::{ac_transit, bart};

const KEY: &str = "test-key";

/// 2026-10-01 00:00 UTC.  Both timetables have services on this day.
const IN_OCTOBER: i64 = 1_790_812_800;

/// 2026-12-24 18:00 UTC.  The AC Transit timetable ended on 2026-12-05; the
/// BART timetable runs until 2027-01-10.
const IN_LATE_DECEMBER: i64 = 1_798_135_200;

/// Where the user stands: Broadway at Grand Avenue in Oakland.
const FROM: (f64, f64) = (37.8113, -122.2662);

/// The place that the place search finds for `Jack London Square`.
const JACK_LONDON: (f64, f64) = (37.7949, -122.2764);

/// The place that the place search finds for `Richmond`.
const RICHMOND: (f64, f64) = (37.9368, -122.3531);

/// The place that the place search finds for `Main Library`.
const MAIN_LIBRARY: (f64, f64) = (37.8011, -122.2634);

/// The point that the Routes API gives for the station 19th Street Oakland.
const STATION_19TH: (f64, f64) = (37.8077665, -122.2689671);

/// An entrance of that station.
const ENTRANCE: (f64, f64) = (37.808983, -122.26786);

/// The entrance as the Routes API writes it.
const ENTRANCE_AS_GIVEN: (f64, f64) = (37.808983, -122.26785999999998);

/// The stop of the lines 12 and 72 toward the south at Broadway & 17th St.
const STOP_50958: (f64, f64) = (37.806323, -122.270078);

/// The request bodies that reached a stand-in.
type Asked = Arc<Mutex<Vec<Value>>>;

fn lat_lng(place: (f64, f64)) -> Value {
    json!({"latLng": {"latitude": place.0, "longitude": place.1}})
}

fn place(place: (f64, f64)) -> Place {
    Place {
        latitude: place.0,
        longitude: place.1,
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

/// Stands in for the place search.  It refuses a request without the key
/// or without the field mask, as the Places API does.  The words choose the
/// answer: `nowhere` finds no place, `error` gives an error status, `noise`
/// a body that is not JSON, `off the map` a place with a latitude out of
/// range, `nameless` a place without a name, `Richmond` the station there,
/// `Main Library` the library in Oakland, and any other words Jack London
/// Square.  A search for `meanwhile` gets its answer only when another
/// search has arrived as well.
async fn place_search(
    State(asked): State<Asked>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> (StatusCode, String) {
    let header = |name: &str| headers.get(name).and_then(|value| value.to_str().ok());
    if header("X-Goog-Api-Key") != Some(KEY) {
        return (StatusCode::FORBIDDEN, String::new());
    }
    if header("X-Goog-FieldMask")
        != Some("places.displayName,places.formattedAddress,places.location")
    {
        return (StatusCode::BAD_REQUEST, String::new());
    }
    let words = body["textQuery"].as_str().unwrap_or_default().to_string();
    asked.lock().unwrap().push(body);
    if words == "meanwhile" {
        let another_arrives = async {
            while asked.lock().unwrap().len() < 2 {
                tokio::time::sleep(Duration::from_millis(5)).await;
            }
        };
        let waited = tokio::time::timeout(Duration::from_secs(2), another_arrives).await;
        if waited.is_err() {
            return (StatusCode::INTERNAL_SERVER_ERROR, String::new());
        }
    }
    let found = |name: Option<&str>, address: &str, place: (f64, f64)| {
        let mut found = json!({
            "formattedAddress": address,
            "location": {"latitude": place.0, "longitude": place.1},
        });
        if let Some(name) = name {
            found["displayName"] = json!({"text": name, "languageCode": "en"});
        }
        json!({"places": [found]}).to_string()
    };
    let answer = match words.as_str() {
        "nowhere" => json!({}).to_string(),
        "error" => return (StatusCode::INTERNAL_SERVER_ERROR, String::new()),
        "noise" => "not an answer".to_string(),
        "off the map" => found(Some("Off the map"), "", (137.0, -122.0)),
        "nameless" => found(None, "Oakland, CA 94607, USA", JACK_LONDON),
        "Richmond" => found(Some("Richmond"), "Richmond, CA 94801, USA", RICHMOND),
        "Main Library" => found(
            Some("Oakland Main Library"),
            "125 14th St, Oakland, CA 94612, USA",
            MAIN_LIBRARY,
        ),
        _ => found(
            Some("Jack London Square"),
            "Oakland, CA 94607, USA",
            JACK_LONDON,
        ),
    };
    (StatusCode::OK, answer)
}

/// A step on foot, as the Routes API writes it.
fn walk_step(instruction: &str, duration: &str, from: (f64, f64)) -> Value {
    json!({
        "travelMode": "WALK",
        "staticDuration": duration,
        "startLocation": lat_lng(from),
        "navigationInstruction": {"maneuver": "DEPART", "instructions": instruction},
    })
}

/// A ride, as the Routes API writes it.
fn ride_step(
    agency: &str,
    line: &str,
    colour: Option<&str>,
    vehicle: &str,
    from: (f64, f64),
    to: (f64, f64),
) -> Value {
    let mut transit_line = json!({
        "agencies": [{"name": agency, "uri": "https://agency.example/"}],
        "nameShort": line,
        "vehicle": {"name": {"text": "Vehicle"}, "type": vehicle},
    });
    if let Some(colour) = colour {
        transit_line["color"] = json!(colour);
    }
    json!({
        "travelMode": "TRANSIT",
        "staticDuration": "600s",
        "startLocation": lat_lng(from),
        "navigationInstruction": {"instructions": "Ride toward the end of the line"},
        "transitDetails": {
            "stopDetails": {
                "departureStop": {"name": "A stop", "location": lat_lng(from)},
                "arrivalStop": {"name": "Another stop", "location": lat_lng(to)},
            },
            "headsign": "The end of the line",
            "transitLine": transit_line,
        },
    })
}

fn route(steps: &[Value]) -> Value {
    json!({"legs": [{"steps": steps}]})
}

fn bart_ride(line: &str, colour: Option<&str>, from: (f64, f64), to: (f64, f64)) -> Value {
    ride_step("Bay Area Rapid Transit", line, colour, "SUBWAY", from, to)
}

fn bus_ride(line: &str, colour: Option<&str>, from: (f64, f64), to: (f64, f64)) -> Value {
    ride_step("AC Transit", line, colour, "BUS", from, to)
}

/// The ways to Jack London Square: line 72 and then line 12 from the same
/// stop, BART from 19th Street to 12th Street through an entrance, a way on
/// foot, and a line of an agency that the server has no timetable for.
fn ways_to_jack_london() -> Value {
    let walk_to_stop = walk_step("Walk to Broadway & 17th St", "420s", FROM);
    let station_12th = (37.8035, -122.2716);
    json!({"routes": [
        route(&[
            walk_to_stop.clone(),
            bus_ride("72", None, STOP_50958, (37.796567, -122.27785)),
            walk_step("Walk to Jack London Square", "200s", (37.796567, -122.27785)),
        ]),
        route(&[
            walk_to_stop,
            bus_ride("12", Some("#87D2DF"), STOP_50958, (37.79442, -122.271546)),
        ]),
        route(&[
            walk_step("Walk to 19th St. Oakland", "240s", FROM),
            walk_step("Take entrance B4", "130s", ENTRANCE),
            bart_ride("Orange-S", None, STATION_19TH, station_12th),
            walk_step("Take exit A2", "150s", station_12th),
        ]),
        route(&[walk_step("Walk to Jack London Square", "1500s", FROM)]),
        route(&[ride_step(
            "A Shuttle Company",
            "Shuttle",
            Some("#123456"),
            "BUS",
            STOP_50958,
            JACK_LONDON,
        )]),
    ]})
}

/// The ways to Richmond: the Orange line and the Red line from the same
/// platform, each through an entrance of its own, and the Orange line a
/// second time.
fn ways_to_richmond() -> Value {
    json!({"routes": [
        route(&[
            walk_step("Walk to 19th St. Oakland", "240s", FROM),
            walk_step("Take entrance B4", "130s", ENTRANCE_AS_GIVEN),
            bart_ride("Orange-N", Some("#f29130"), STATION_19TH, RICHMOND),
        ]),
        route(&[
            walk_step("Walk to 19th St. Oakland", "300s", FROM),
            walk_step("Take entrance A1", "84s", (37.8075, -122.2695)),
            bart_ride("Red-N", Some("#f20000"), STATION_19TH, RICHMOND),
        ]),
        route(&[
            walk_step("Take entrance B4", "130s", ENTRANCE),
            bart_ride("Orange-N", Some("#f29130"), STATION_19TH, RICHMOND),
        ]),
    ]})
}

/// Stands in for the routing service.  It refuses a request without the
/// key or without the field mask.  The destination chooses the answer: the
/// place of Jack London Square and the place of Richmond have the ways
/// above, and a latitude that is a whole number has another answer: 1 no
/// route, 2 an error status, 3 a body that is not JSON, 4 a way on foot
/// only, 5 a line of an agency without a timetable, 6 a stop with a
/// latitude out of range, 7 a line that the timetable does not have, 8 a
/// ride that starts far from every stop of its line, 9 a walk through an
/// entrance whose time cannot be read, 10 a walk after the entrance, 11 a
/// line that has only a long name, 12 two lines with colours that are no
/// colours, 13 a walk along a street with `Entrance` in its name, 14 an
/// entrance that is more than an hour from the platform, 15 one that is an
/// hour from it.
async fn routing_service(
    State(asked): State<Asked>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> (StatusCode, String) {
    let header = |name: &str| headers.get(name).and_then(|value| value.to_str().ok());
    if header("X-Goog-Api-Key") != Some(KEY) {
        return (StatusCode::FORBIDDEN, String::new());
    }
    let field_mask = "routes.legs.steps.travelMode,\
                      routes.legs.steps.staticDuration,\
                      routes.legs.steps.startLocation,\
                      routes.legs.steps.navigationInstruction,\
                      routes.legs.steps.transitDetails";
    if header("X-Goog-FieldMask") != Some(field_mask) {
        return (StatusCode::BAD_REQUEST, String::new());
    }
    let to = body["destination"]["location"]["latLng"]["latitude"].as_f64();
    asked.lock().unwrap().push(body);
    let one_way = |steps: &[Value]| json!({"routes": [route(steps)]});
    let to_richmond = |line: &str| bart_ride(line, None, STATION_19TH, RICHMOND);
    let answer = match to {
        Some(1.0) => json!({}),
        Some(2.0) => return (StatusCode::INTERNAL_SERVER_ERROR, String::new()),
        Some(3.0) => return (StatusCode::OK, "not an answer".to_string()),
        Some(4.0) => one_way(&[walk_step("Walk to the destination", "900s", FROM)]),
        Some(5.0) => one_way(&[ride_step(
            "A Shuttle Company",
            "12",
            None,
            "BUS",
            STOP_50958,
            JACK_LONDON,
        )]),
        Some(6.0) => one_way(&[bart_ride("Orange-N", None, (137.0, -122.0), RICHMOND)]),
        Some(7.0) => one_way(&[to_richmond("Green-N")]),
        Some(8.0) => one_way(&[bart_ride("Orange-N", None, FROM, RICHMOND)]),
        Some(9.0) => one_way(&[
            walk_step("Take entrance B4", "soon", ENTRANCE),
            to_richmond("Orange-N"),
        ]),
        Some(10.0) => one_way(&[
            walk_step("Take entrance B4", "130s", ENTRANCE),
            walk_step("Walk to the platform", "60s", STATION_19TH),
            to_richmond("Orange-N"),
        ]),
        Some(11.0) => {
            let mut ride = to_richmond("Orange-N");
            let line = &mut ride["transitDetails"]["transitLine"];
            line["name"] = line["nameShort"].take();
            line.as_object_mut().unwrap().remove("nameShort");
            one_way(&[ride])
        }
        Some(12.0) => json!({"routes": [
            route(&[bart_ride("Orange-N", Some("red"), STATION_19TH, RICHMOND)]),
            route(&[bart_ride("Red-N", Some("#FFF"), STATION_19TH, RICHMOND)]),
        ]}),
        Some(13.0) => one_way(&[
            walk_step("Turn right onto Park Entrance Rd", "45s", ENTRANCE),
            to_richmond("Orange-N"),
        ]),
        Some(14.0) => one_way(&[
            walk_step("Take entrance B4", "3601s", ENTRANCE),
            to_richmond("Orange-N"),
        ]),
        Some(15.0) => one_way(&[
            walk_step("Take entrance B4", "3600s", ENTRANCE),
            to_richmond("Orange-N"),
        ]),
        Some(latitude) if latitude == RICHMOND.0 => ways_to_richmond(),
        _ => ways_to_jack_london(),
    };
    (StatusCode::OK, answer.to_string())
}

/// The server, and what it asked its place search and its routing service.
struct Started {
    server: SocketAddr,
    places_asked: Asked,
    routes_asked: Asked,
}

impl Started {
    /// How often the place search and the routing service were asked.
    fn asked(&self) -> (usize, usize) {
        (
            self.places_asked.lock().unwrap().len(),
            self.routes_asked.lock().unwrap().len(),
        )
    }
}

/// The server with the timetables of BART and AC Transit, on a day in
/// October.
async fn start() -> Started {
    start_with("BA=BART,AC", &["BA", "AC"], || IN_OCTOBER, None).await
}

/// The server with the agencies of `setting`, of which `loaded` have a
/// timetable, with `clock` as its clock and `token` as its access token.
async fn start_with(
    setting: &str,
    loaded: &[&str],
    clock: fn() -> i64,
    token: Option<&str>,
) -> Started {
    let places_asked = Asked::default();
    let routes_asked = Asked::default();
    let service = serve(services(&places_asked, &routes_asked)).await;
    let setup = setup_with(service, timetables(setting, loaded));
    let server = start_server(Some(setup), clock, token).await;
    Started {
        server,
        places_asked,
        routes_asked,
    }
}

/// The two stand-ins at `/places` and `/routes`.
fn services(places_asked: &Asked, routes_asked: &Asked) -> Router {
    Router::new()
        .route("/places", post(place_search))
        .with_state(places_asked.clone())
        .merge(
            Router::new()
                .route("/routes", post(routing_service))
                .with_state(routes_asked.clone()),
        )
}

/// The agencies of `setting`, of which `loaded` have a timetable.
fn timetables(setting: &str, loaded: &[&str]) -> Timetables {
    let timetables = Timetables::from_setting(setting).unwrap();
    for agency in loaded {
        let files = match *agency {
            "BA" => bart(),
            _ => ac_transit(),
        };
        let timetable = Timetable::from_zip(&files.zip()).unwrap();
        timetables.put(agency, timetable, IN_OCTOBER);
    }
    timetables
}

/// What the setup call needs, with the place search and the routing
/// service at `service`.
fn setup_with(service: SocketAddr, timetables: Timetables) -> Setup {
    Setup {
        places: PlaceSource::new(format!("http://{service}/places"), KEY.to_string()).unwrap(),
        transit: TransitSource::new(format!("http://{service}/routes"), KEY.to_string()).unwrap(),
        timetables: Arc::new(timetables),
    }
}

async fn start_server(setup: Option<Setup>, clock: fn() -> i64, token: Option<&str>) -> SocketAddr {
    let state = AppState {
        feeds: FeedSource::new("http://127.0.0.1:9/feed?agency={agency}".to_string()).unwrap(),
        walks: None,
        setup,
        access: token.map(|token| AccessToken::new(token.to_string()).unwrap()),
        clock,
    };
    serve(router(state)).await
}

/// The status and the text of the answer to a setup request.
async fn post_text(server: SocketAddr, body: String) -> (StatusCode, String) {
    // Without `no_proxy` a proxy variable in the environment would send
    // the request away from this machine.
    let client = reqwest::Client::builder().no_proxy().build().unwrap();
    let response = client
        .post(format!("http://{server}/v1/setup"))
        .header("Content-Type", "application/json")
        .body(body)
        .send()
        .await
        .unwrap();
    let status = StatusCode::from_u16(response.status().as_u16()).unwrap();
    (status, response.text().await.unwrap())
}

async fn post_setup(server: SocketAddr, body: Value) -> (StatusCode, Value) {
    let (status, text) = post_text(server, body.to_string()).await;
    let value =
        serde_json::from_str(&text).unwrap_or_else(|error| panic!("{body}: {text}: {error}"));
    (status, value)
}

/// A setup request from Broadway at Grand Avenue for `destination`.
fn request_for(destination: &str) -> Value {
    json!({
        "from": {"latitude": FROM.0, "longitude": FROM.1},
        "destination": destination,
    })
}

/// A setup request from Broadway at Grand Avenue for the ways from `origin`
/// to `destination`.
fn request_with_origin(origin: &str, destination: &str) -> Value {
    json!({
        "from": {"latitude": FROM.0, "longitude": FROM.1},
        "origin": origin,
        "destination": destination,
    })
}

/// A setup request for a destination whose place the watch knows, at the
/// latitude `to`.
fn request_to(to: f64) -> Value {
    json!({
        "from": {"latitude": FROM.0, "longitude": FROM.1},
        "destination": "Work",
        "to": {"latitude": to, "longitude": -122.3},
    })
}

async fn assert_error(started: &Started, body: Value, expected: StatusCode, error: &str) {
    let (status, answer) = post_setup(started.server, body.clone()).await;
    assert_eq!(status, expected, "{body}");
    assert_eq!(answer, json!({"error": error}), "{body}");
}

fn bus_target() -> Value {
    json!({
        "stop": ["Broadway", "& 17th St"],
        "via": "bus",
        "destination": "Jack London Square",
        "agency": "AC",
        "stopId": "50958",
        "lines": {
            "72": {"colour": "#9e9e9e", "name": "72"},
            "12": {"colour": "#87d2df", "name": "12"},
        },
        "entrance": {"latitude": STOP_50958.0, "longitude": STOP_50958.1},
        "secondsToPlatform": 0,
    })
}

fn bart_target_to_richmond() -> Value {
    json!({
        "stop": ["19th Street", "Oakland"],
        "via": "BART",
        "destination": "Richmond",
        "agency": "BA",
        "stopId": "900201",
        "lines": {
            "Orange-N": {"colour": "#f29130"},
            "Red-N": {"colour": "#f20000"},
        },
        "entrance": {"latitude": ENTRANCE.0, "longitude": ENTRANCE.1},
        "secondsToPlatform": 130,
    })
}

#[tokio::test]
async fn makes_a_target_for_each_stop_that_a_way_starts_at() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_for("Jack London Square")).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer,
        json!({
            "destination": {
                "name": "Jack London Square",
                "address": "Oakland, CA 94607, USA",
                "place": {"latitude": JACK_LONDON.0, "longitude": JACK_LONDON.1},
            },
            "targets": [
                bus_target(),
                {
                    "stop": ["19th Street", "Oakland"],
                    "via": "BART",
                    "destination": "Jack London Square",
                    "agency": "BA",
                    "stopId": "900202",
                    "lines": {"Orange-S": {"colour": "#ff9933"}},
                    "entrance": {"latitude": ENTRANCE.0, "longitude": ENTRANCE.1},
                    "secondsToPlatform": 130,
                },
            ],
            "warnings": [],
        })
    );
}

#[tokio::test]
async fn asks_the_place_search_and_then_the_routing_service() {
    let started = start().await;
    post_setup(started.server, request_for("  Jack London Square \n")).await;

    assert_eq!(
        *started.places_asked.lock().unwrap(),
        [json!({
            "textQuery": "Jack London Square",
            "pageSize": 1,
            "languageCode": "en",
            "locationBias": {"circle": {
                "center": {"latitude": FROM.0, "longitude": FROM.1},
                "radius": 50000.0,
            }},
        })]
    );
    assert_eq!(
        *started.routes_asked.lock().unwrap(),
        [json!({
            "origin": {"location": lat_lng(FROM)},
            "destination": {"location": lat_lng(JACK_LONDON)},
            "travelMode": "TRANSIT",
            "computeAlternativeRoutes": true,
            "languageCode": "en",
        })]
    );
}

#[tokio::test]
async fn the_lines_of_a_target_are_in_the_order_of_the_ways() {
    let started = start().await;
    let (_, text) = post_text(
        started.server,
        request_for("Jack London Square").to_string(),
    )
    .await;

    // The routing service names line 72 first.  A JSON value does not keep
    // the order of an object, so the text is read.
    let line_72 = text.find("\"72\":").unwrap();
    let line_12 = text.find("\"12\":").unwrap();
    assert!(line_72 < line_12, "{text}");
}

#[tokio::test]
async fn lines_from_one_platform_are_one_target_with_the_first_entrance() {
    let started = start().await;
    let (status, text) = post_text(started.server, request_for("Richmond").to_string()).await;
    let answer: Value = serde_json::from_str(&text).unwrap();

    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"], json!([bart_target_to_richmond()]));
    // Two of the ways take the Orange line.  A JSON value would hide a
    // line that the text names twice.
    assert_eq!(text.matches("\"Orange-N\":").count(), 1, "{text}");
    // The entrance has six decimals.
    assert!(text.contains("\"longitude\":-122.26786}"), "{text}");
}

#[tokio::test]
async fn a_place_that_the_watch_knows_is_not_searched_for() {
    let started = start().await;
    let request = json!({
        "from": {"latitude": FROM.0, "longitude": FROM.1},
        "destination": "Work",
        "to": {"latitude": RICHMOND.0, "longitude": RICHMOND.1},
    });
    let (status, answer) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (0, 1));
    assert_eq!(
        answer["destination"],
        json!({
            "name": "Work",
            "address": "",
            "place": {"latitude": RICHMOND.0, "longitude": RICHMOND.1},
        })
    );
    assert_eq!(answer["targets"][0]["destination"], "Work");
    assert_eq!(answer["targets"][0]["stopId"], "900201");
}

#[tokio::test]
async fn a_place_without_a_name_keeps_the_words_of_the_user() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_for("nameless")).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["destination"]["name"], "nameless");
    assert_eq!(answer["targets"][0]["destination"], "nameless");

    let request = request_with_origin(" nameless ", "Jack London Square");
    let (status, answer) = post_setup(started.server, request).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["origin"]["name"], "nameless");
    assert_eq!(answer["destination"]["name"], "Jack London Square");
}

#[tokio::test]
async fn with_an_origin_the_ways_start_at_the_place_that_it_names() {
    let started = start().await;
    let request = request_with_origin(" Main Library\n", "Jack London Square");
    let (status, answer) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["origin"],
        json!({
            "name": "Oakland Main Library",
            "address": "125 14th St, Oakland, CA 94612, USA",
            "place": {"latitude": MAIN_LIBRARY.0, "longitude": MAIN_LIBRARY.1},
        })
    );
    assert_eq!(answer["destination"]["name"], "Jack London Square");
    assert_eq!(answer["targets"][0], bus_target());

    // The searches are made at the same time, so either can arrive first.
    let search = |words: &str| {
        json!({
            "textQuery": words,
            "pageSize": 1,
            "languageCode": "en",
            "locationBias": {"circle": {
                "center": {"latitude": FROM.0, "longitude": FROM.1},
                "radius": 50000.0,
            }},
        })
    };
    let mut searched = started.places_asked.lock().unwrap().clone();
    searched.sort_by_key(|body| body["textQuery"].as_str().map(str::to_string));
    assert_eq!(
        searched,
        [search("Jack London Square"), search("Main Library")]
    );
    assert_eq!(
        *started.routes_asked.lock().unwrap(),
        [json!({
            "origin": {"location": lat_lng(MAIN_LIBRARY)},
            "destination": {"location": lat_lng(JACK_LONDON)},
            "travelMode": "TRANSIT",
            "computeAlternativeRoutes": true,
            "languageCode": "en",
        })]
    );
}

#[tokio::test]
async fn an_origin_is_searched_for_also_when_the_watch_knows_the_destination() {
    let started = start().await;
    let request = json!({
        "from": {"latitude": FROM.0, "longitude": FROM.1},
        "origin": "Main Library",
        "destination": "Work",
        "to": {"latitude": RICHMOND.0, "longitude": RICHMOND.1},
    });
    let (status, answer) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (1, 1));
    assert_eq!(answer["origin"]["name"], "Oakland Main Library");
    assert_eq!(answer["destination"]["name"], "Work");
    let asked = started.routes_asked.lock().unwrap();
    assert_eq!(
        asked[0]["origin"],
        json!({"location": lat_lng(MAIN_LIBRARY)})
    );
    assert_eq!(
        asked[0]["destination"],
        json!({"location": lat_lng(RICHMOND)})
    );
}

#[tokio::test]
async fn an_origin_that_is_null_is_no_origin() {
    let started = start().await;
    let mut request = request_for("Jack London Square");
    request["origin"] = Value::Null;
    let (status, answer) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (1, 1));
    assert_eq!(answer.get("origin"), None);
    let asked = started.routes_asked.lock().unwrap();
    assert_eq!(asked[0]["origin"], json!({"location": lat_lng(FROM)}));
}

#[tokio::test]
async fn an_entrance_is_the_last_walk_and_it_is_worded_and_timed_as_one() {
    let started = start().await;
    let platform = json!({"latitude": 37.808065, "longitude": -122.26872});

    // A time that cannot be read, a walk after the entrance, a street with
    // the word in its name, and a time of more than an hour.
    for to in [9.0, 10.0, 13.0, 14.0] {
        let (status, answer) = post_setup(started.server, request_to(to)).await;
        assert_eq!(status, StatusCode::OK, "{to}");
        let target = &answer["targets"][0];
        assert_eq!(target["stopId"], "900201", "{to}");
        // Without an entrance the walk ends at the stop itself.
        assert_eq!(target["entrance"], platform, "{to}");
        assert_eq!(target["secondsToPlatform"], 0, "{to}");
    }

    let (_, answer) = post_setup(started.server, request_to(15.0)).await;
    let target = &answer["targets"][0];
    assert_eq!(
        target["entrance"],
        json!({"latitude": ENTRANCE.0, "longitude": ENTRANCE.1})
    );
    assert_eq!(target["secondsToPlatform"], 3600);
}

#[tokio::test]
async fn a_line_without_a_short_name_is_looked_up_by_its_long_name() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(11.0)).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"][0]["stopId"], "900201");
    assert_eq!(
        answer["targets"][0]["lines"],
        json!({"Orange-N": {"colour": "#ff9933"}})
    );
}

#[tokio::test]
async fn a_colour_that_is_not_six_digits_gives_way_to_the_timetable() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(12.0)).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["targets"][0]["lines"],
        json!({
            "Orange-N": {"colour": "#ff9933"},
            "Red-N": {"colour": "#ff0000"},
        })
    );
}

#[tokio::test]
async fn does_not_follow_a_redirect_of_the_place_search_or_the_routing_service() {
    // The address that a redirect names would get the key, the words and
    // the places.
    let places_asked = Asked::default();
    let routes_asked = Asked::default();
    let other = serve(services(&places_asked, &routes_asked)).await;
    let redirect_to = |path: &'static str| {
        post(move || async move {
            (
                StatusCode::TEMPORARY_REDIRECT,
                [("Location", format!("http://{other}{path}"))],
            )
        })
    };
    let redirecting = Router::new()
        .route("/places", redirect_to("/places"))
        .route("/routes", redirect_to("/routes"));
    let redirecting = serve(redirecting).await;
    let setup = setup_with(redirecting, timetables("BA=BART,AC", &["BA", "AC"]));
    let started = Started {
        server: start_server(Some(setup), || IN_OCTOBER, None).await,
        places_asked,
        routes_asked,
    };

    assert_error(
        &started,
        request_for("Jack London Square"),
        StatusCode::BAD_GATEWAY,
        "the place search could not be asked",
    )
    .await;
    assert_error(
        &started,
        request_to(RICHMOND.0),
        StatusCode::BAD_GATEWAY,
        "the routing service could not be asked",
    )
    .await;
    assert_eq!(started.asked(), (0, 0));
}

#[tokio::test]
async fn a_timetable_that_has_ended_is_told_with_its_targets() {
    let started = start_with("BA=BART,AC", &["BA", "AC"], || IN_LATE_DECEMBER, None).await;

    let (status, answer) = post_setup(started.server, request_for("Jack London Square")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["warnings"],
        json!(["the timetable of AC ended on 2026-12-05"])
    );

    // The way to Richmond has no target of AC Transit.
    let (status, answer) = post_setup(started.server, request_for("Richmond")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["warnings"], json!([]));
}

#[tokio::test]
async fn an_agency_without_a_timetable_is_told_and_its_ways_are_left_out() {
    let started = start_with("BA=BART,AC", &["BA"], || IN_OCTOBER, None).await;
    let (status, answer) = post_setup(started.server, request_for("Jack London Square")).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"].as_array().unwrap().len(), 1);
    assert_eq!(answer["targets"][0]["agency"], "BA");
    assert_eq!(
        answer["warnings"],
        json!(["no timetable of AC has been fetched"])
    );
}

#[tokio::test]
async fn a_request_that_cannot_be_read_is_refused_and_nothing_is_asked() {
    let started = start().await;
    let reason = "the body is not a setup request";
    for body in [
        "not a request".to_string(),
        json!({"destination": "Jack London Square"}).to_string(),
        json!({"from": {"latitude": FROM.0, "longitude": FROM.1}}).to_string(),
        json!({"from": {"latitude": FROM.0}, "destination": "Jack London Square"}).to_string(),
        json!({"from": "Oakland", "destination": "Jack London Square"}).to_string(),
        json!({"from": {"latitude": FROM.0, "longitude": FROM.1}, "destination": 12}).to_string(),
        json!({
            "from": {"latitude": FROM.0, "longitude": FROM.1},
            "origin": 12,
            "destination": "Jack London Square",
        })
        .to_string(),
    ] {
        let (status, text) = post_text(started.server, body.clone()).await;
        assert_eq!(status, StatusCode::BAD_REQUEST, "{body}");
        let answer: Value = serde_json::from_str(&text).unwrap();
        assert_eq!(answer, json!({"error": reason}), "{body}");
    }

    let reason = "a latitude or a longitude is out of range";
    for (latitude, longitude) in [(91.0, -122.0), (37.8, 181.0)] {
        let from = json!({
            "from": {"latitude": latitude, "longitude": longitude},
            "destination": "Jack London Square",
        });
        assert_error(&started, from, StatusCode::BAD_REQUEST, reason).await;
        let to = json!({
            "from": {"latitude": FROM.0, "longitude": FROM.1},
            "destination": "Jack London Square",
            "to": {"latitude": latitude, "longitude": longitude},
        });
        assert_error(&started, to, StatusCode::BAD_REQUEST, reason).await;
    }

    let reason = "the destination is empty or too long";
    for destination in ["", "  \n", &"a".repeat(201)] {
        let body = request_for(destination);
        assert_error(&started, body, StatusCode::BAD_REQUEST, reason).await;
    }

    // The limit counts bytes: 101 letters of two bytes each are too long.
    let reason = "the origin is empty or too long";
    for origin in ["", "  \n", &"a".repeat(201), &"é".repeat(101)] {
        let body = request_with_origin(origin, "Jack London Square");
        assert_error(&started, body, StatusCode::BAD_REQUEST, reason).await;
    }

    assert_eq!(started.asked(), (0, 0));
}

#[tokio::test]
async fn a_destination_of_200_bytes_is_taken() {
    let started = start().await;
    let (status, _) = post_setup(started.server, request_for(&"a".repeat(200))).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (1, 1));
}

#[tokio::test]
async fn an_origin_of_200_bytes_is_taken() {
    let started = start().await;
    // The spaces around the words do not count.
    let origin = format!("  {}\n", "é".repeat(100));
    let request = request_with_origin(&origin, "Jack London Square");
    let (status, _) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (2, 1));
}

#[tokio::test]
async fn a_place_search_that_finds_nothing_or_fails_is_told() {
    let started = start().await;

    assert_error(
        &started,
        request_for("nowhere"),
        StatusCode::NOT_FOUND,
        "no place was found for the destination",
    )
    .await;
    for words in ["error", "noise", "off the map"] {
        assert_error(
            &started,
            request_for(words),
            StatusCode::BAD_GATEWAY,
            "the place search could not be asked",
        )
        .await;
    }
    // Without a place there is nothing to ask the routing service.
    assert_eq!(started.asked(), (4, 0));
}

#[tokio::test]
async fn a_search_for_the_origin_that_finds_nothing_or_fails_is_told() {
    let started = start().await;

    assert_error(
        &started,
        request_with_origin("nowhere", "Jack London Square"),
        StatusCode::NOT_FOUND,
        "no place was found for the start",
    )
    .await;
    // With neither place found, the answer names the first of the two.
    assert_error(
        &started,
        request_with_origin("nowhere", "nowhere"),
        StatusCode::NOT_FOUND,
        "no place was found for the start",
    )
    .await;
    assert_error(
        &started,
        request_with_origin("Main Library", "nowhere"),
        StatusCode::NOT_FOUND,
        "no place was found for the destination",
    )
    .await;
    for words in ["error", "noise", "off the map"] {
        assert_error(
            &started,
            request_with_origin(words, "Jack London Square"),
            StatusCode::BAD_GATEWAY,
            "the place search could not be asked",
        )
        .await;
    }
    // When both searches fail, the answer tells the origin's failure.
    assert_error(
        &started,
        request_with_origin("nowhere", "error"),
        StatusCode::NOT_FOUND,
        "no place was found for the start",
    )
    .await;
    assert_error(
        &started,
        request_with_origin("error", "nowhere"),
        StatusCode::BAD_GATEWAY,
        "the place search could not be asked",
    )
    .await;
    // Each request made both searches.  Without both places there is
    // nothing to ask the routing service.
    assert_eq!(started.asked(), (16, 0));
}

#[tokio::test]
async fn the_two_place_searches_are_made_at_the_same_time() {
    let started = start().await;
    // The stand-in answers each of these searches only when the other
    // has arrived.
    let request = request_with_origin("meanwhile", "meanwhile");
    let (status, _) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (2, 1));
}

#[tokio::test]
async fn a_routing_service_that_finds_no_way_or_fails_is_told() {
    let started = start().await;

    for to in [1.0, 4.0] {
        assert_error(
            &started,
            request_to(to),
            StatusCode::NOT_FOUND,
            "there is no way to the destination by public transit",
        )
        .await;
    }
    for to in [2.0, 3.0, 6.0] {
        assert_error(
            &started,
            request_to(to),
            StatusCode::BAD_GATEWAY,
            "the routing service could not be asked",
        )
        .await;
    }
}

#[tokio::test]
async fn ways_that_start_at_no_stop_of_a_timetable_are_told() {
    let started = start().await;

    // An agency without a timetable, a line that the timetable does not
    // have, and a ride that starts far from every stop of its line.
    for to in [5.0, 7.0, 8.0] {
        assert_error(
            &started,
            request_to(to),
            StatusCode::NOT_FOUND,
            "the ways to the destination start at no stop that this server has a timetable for",
        )
        .await;
    }
}

#[tokio::test]
async fn a_server_without_the_setup_call_says_so() {
    let server = start_server(None, || IN_OCTOBER, None).await;
    let (status, answer) = post_setup(server, request_for("Jack London Square")).await;

    assert_eq!(status, StatusCode::SERVICE_UNAVAILABLE);
    assert_eq!(
        answer,
        json!({"error": "this server is not set up for the setup call"})
    );
}

#[tokio::test]
async fn a_server_without_any_timetable_asks_nothing() {
    let started = start_with("BA=BART,AC", &[], || IN_OCTOBER, None).await;

    assert_error(
        &started,
        request_for("Jack London Square"),
        StatusCode::SERVICE_UNAVAILABLE,
        "this server has fetched no timetable yet",
    )
    .await;
    assert_eq!(started.asked(), (0, 0));
}

#[tokio::test]
async fn a_setup_request_without_the_token_asks_nothing() {
    let started = start_with("BA=BART,AC", &["BA", "AC"], || IN_OCTOBER, Some("token")).await;
    let (status, _) = post_setup(started.server, request_for("Jack London Square")).await;

    assert_eq!(status, StatusCode::UNAUTHORIZED);
    assert_eq!(started.asked(), (0, 0));
}

#[tokio::test]
async fn an_error_of_a_source_names_neither_the_key_nor_the_places() {
    let unused = unused_address().await;
    let key = "private-key".to_string();
    let places = PlaceSource::new(format!("http://{unused}/places"), key.clone()).unwrap();
    let transit = TransitSource::new(format!("http://{unused}/routes"), key).unwrap();

    let place_error = match places.find("Jack London Square", place(FROM)).await {
        Ok(found) => panic!("the search found {found:?}"),
        Err(error) => error.to_string(),
    };
    let transit_error = match transit.first_rides(place(FROM), place(JACK_LONDON)).await {
        Ok(rides) => panic!("the service found {rides:?}"),
        Err(error) => error.to_string(),
    };
    for message in [place_error, transit_error] {
        for part in ["private-key", "Jack", "37.8", "122.2"] {
            assert!(!message.contains(part), "{message}");
        }
    }
}

#[test]
fn a_key_that_is_empty_or_holds_a_line_break_is_refused() {
    let url = "https://service.example/call".to_string();
    for key in ["", "key\n", "a key"] {
        assert!(
            PlaceSource::new(url.clone(), key.to_string()).is_err(),
            "{key:?}"
        );
        assert!(
            TransitSource::new(url.clone(), key.to_string()).is_err(),
            "{key:?}"
        );
    }
    assert!(PlaceSource::new(url.clone(), "key".to_string()).is_ok());
    assert!(TransitSource::new(url, "key".to_string()).is_ok());
}

#[test]
fn the_address_of_a_source_must_be_an_http_address() {
    for address in ["service.example/call", "ftp://service.example/call"] {
        assert!(
            PlaceSource::new(address.to_string(), KEY.to_string()).is_err(),
            "{address}"
        );
        assert!(
            TransitSource::new(address.to_string(), KEY.to_string()).is_err(),
            "{address}"
        );
    }
}

#[test]
fn a_stop_name_is_put_on_one_or_two_rows() {
    for (name, rows) in [
        ("MacArthur", &["MacArthur"][..]),
        ("  Rockridge  ", &["Rockridge"]),
        ("Alice & 2nd St", &["Alice & 2nd St"]),
        ("19th Street Oakland", &["19th Street", "Oakland"]),
        ("Broadway & 17th St", &["Broadway", "& 17th St"]),
        (
            "Broadway & 17th St (19th St BART)",
            &["Broadway", "& 17th St"],
        ),
        (
            "12th Street / Oakland City Center",
            &["12th Street", "Oakland City Center"],
        ),
        (
            "Downtown - Convention Center",
            &["Downtown", "Convention Center"],
        ),
        (
            "San Francisco International Airport",
            &["San Francisco", "International Airport"],
        ),
        (
            "Thomas L Berkley Way (20th St) & San Pablo Av",
            &["Thomas L Berkley Way (20th St)", "& San Pablo Av"],
        ),
        ("Hauptbahnhofstrasse", &["Hauptbahnhofstrasse"]),
        (
            "Caf\u{e9} \u{d6}sterreich Stra\u{df}e",
            &["Caf\u{e9} \u{d6}sterreich", "Stra\u{df}e"],
        ),
        ("Coliseum (BART)", &["Coliseum"]),
    ] {
        assert_eq!(stop_rows(name), rows, "{name}");
    }
}

#[test]
fn the_word_for_the_transit_comes_from_the_setting_or_the_vehicle() {
    let timetable = Timetable::from_zip(&bart().zip()).unwrap();
    let ride = |vehicle: &str| Ride {
        agency: "Bay Area Rapid Transit".to_string(),
        line: "Orange-N".to_string(),
        colour: None,
        vehicle: vehicle.to_string(),
        from: place(STATION_19TH),
        to: place(RICHMOND),
        entrance: None,
    };
    let via = |word: Option<&str>, vehicle: &str| {
        let agency = Agency {
            code: "BA",
            via: word,
            timetable: &timetable,
        };
        let targets = targets(&[ride(vehicle)], &[agency], "Richmond");
        assert_eq!(targets.len(), 1, "{vehicle}");
        targets[0].via.clone()
    };

    assert_eq!(via(Some("BART"), "SUBWAY"), "BART");
    for (vehicle, word) in [
        ("SUBWAY", "train"),
        ("HEAVY_RAIL", "train"),
        ("BUS", "bus"),
        ("FERRY", "ferry"),
        ("TRAM", "light rail"),
        ("METRO_RAIL", "light rail"),
        ("FUNICULAR", "transit"),
        ("CABLE_CAR", "cable car"),
        ("", "transit"),
        ("GONDOLA_LIFT", "transit"),
    ] {
        assert_eq!(via(None, vehicle), word, "{vehicle}");
    }
}
