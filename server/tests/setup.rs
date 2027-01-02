//! The setup call over HTTP, with local servers in place of the place
//! search and the routing service, and with the timetables of `common`.

mod common;

use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode};
use axum::routing::{get, post};
use axum::{Json, Router};
use departsync_server::access::AccessToken;
use departsync_server::api::{AppState, Setup, router};
use departsync_server::colours::{ColourStore, LineColours};
use departsync_server::feed::FeedSource;
use departsync_server::logos::Logos;
use departsync_server::places::PlaceSource;
use departsync_server::setup::{
    Agency, colours_in_answer, direction_asked, stop_rows, targets, targets_toward, trains_toward,
    weekday_noon,
};
use departsync_server::timetable::{Direction, Timetable};
use departsync_server::timetables::Timetables;
use departsync_server::transit::{Entrance, Ride, RideColour, TransitSource, WalkToRide, Ways};
use departsync_server::walk::Place;
use serde_json::{Value, json};

use common::{
    ac_transit, bart, bart_at_lake_merritt, bay_ferry, caltrain, serramonte, sign, transit_center,
};

const KEY: &str = "test-key";

/// 2026-10-01 00:00 UTC.  Both timetables have services on this day.
const IN_OCTOBER: i64 = 1_790_812_800;

/// The next noon of a weekday after `IN_OCTOBER` in Oakland's zone of whole
/// hours, which is eight hours behind UTC: Thursday, 2026-10-01 20:00 UTC.
const NEXT_NOON: i64 = IN_OCTOBER + 20 * 3600;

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

/// Another entrance of that station.
const ENTRANCE_A1: (f64, f64) = (37.8075, -122.2695);

/// The platform at 12th Street at which the southbound trains of the BART
/// timetable end.
const PLATFORM_900102: (f64, f64) = (37.803471, -122.271589);

/// The entrance as the Routes API writes it.
const ENTRANCE_AS_GIVEN: (f64, f64) = (37.808983, -122.26785999999998);

/// The stop of the lines 12 and 72 toward the south at Broadway & 17th St.
const STOP_50958: (f64, f64) = (37.806323, -122.270078);

/// The stop before it on line 12, at Broadway & 19th St.  Line 72 does not
/// call there.
const STOP_54700: (f64, f64) = (37.807922, -122.269089);

/// The first stop of line 72 toward the south, at Thomas L Berkley Way & San
/// Pablo Av.  Line 12 does not call there.
const STOP_59567: (f64, f64) = (37.81001, -122.272771);

/// The stop of both lines toward the north at Broadway & 17th St, across
/// the street from stop 50958.
const STOP_53335: (f64, f64) = (37.806506, -122.26971);

/// The stops of both lines toward the south at Broadway & 12th St and at
/// Broadway & 3rd St.
const STOP_55222: (f64, f64) = (37.802652, -122.2724);
const STOP_57080: (f64, f64) = (37.796891, -122.275956);

/// The stop of both lines toward the north at Broadway & 3rd St.
const STOP_59393: (f64, f64) = (37.796581, -122.275884);

/// The last stop of line 12 toward the south, at Alice St & 2nd St.  Line 72
/// does not come near it.
const STOP_50292: (f64, f64) = (37.79442, -122.271546);

/// The colours of the two signs that the stand-in has as pictures of
/// lines.
const SIGN_COLOUR: &str = "#002f87";
const GREEN_SIGN_COLOUR: &str = "#00833e";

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

/// A step on foot with a length in metres.
fn walk_of(instruction: &str, duration: &str, metres: u32, from: (f64, f64)) -> Value {
    let mut step = walk_step(instruction, duration, from);
    step["distanceMeters"] = json!(metres);
    step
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

/// A ride by bus from Broadway & 17th St on a line with a picture at the
/// address `picture`.
fn ride_with_picture(line: &str, colour: Option<&str>, picture: &str, to: (f64, f64)) -> Value {
    let mut ride = bus_ride(line, colour, STOP_50958, to);
    ride["transitDetails"]["transitLine"]["iconUri"] = json!(picture);
    ride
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

/// Two ways by bus from Broadway & 17th St: line 12 to Alice St & 2nd St
/// with a walk of 110 seconds at the end, and line 72 to Broadway & 12th St
/// with the steps `after` at the end.
fn two_bus_ways(after: &[Value]) -> Value {
    let mut second = vec![bus_ride("72", None, STOP_50958, STOP_55222)];
    second.extend_from_slice(after);
    json!({"routes": [
        route(&[
            bus_ride("12", None, STOP_50958, STOP_50292),
            walk_step("Walk to the destination", "110s", STOP_50292),
        ]),
        route(&second),
    ]})
}

/// A way on line 12 from Broadway & 17th St to Alice St & 2nd St after a
/// walk of 420 seconds.
fn line_12_after_a_walk() -> Value {
    route(&[
        walk_step("Walk to Broadway & 17th St", "420s", FROM),
        bus_ride("12", None, STOP_50958, STOP_50292),
    ])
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
/// hour from it, 16 line 12 from Broadway & 17th St to its last stop and
/// line 72 from its first stop to Broadway & 3rd St, 17 line 12 toward the
/// north and line 72 toward the south from the two sides of Broadway at
/// 17th St.  18 to 23 are the two bus ways above, with this at the end of
/// the way on line 72: 18 a walk of 531 seconds, 19 one of 530 seconds, 20
/// two walks of 531 seconds together, 21 a walk whose time cannot be read,
/// 22 a walk of 900 seconds to line 12 and one of 110 seconds after it.  23
/// has walks of 600 and 1000 seconds after the two lines, and a third way
/// of an agency without a timetable that ends at the destination.  24 is
/// one way, on line 72 from Broadway & 17th St to Broadway & 3rd St.  25
/// has line 12 from Broadway & 19th St with a walk of 500 seconds at the
/// end, and line 72 from its first stop with a walk whose time cannot be
/// read.  26 is the two bus ways with this after line 72: a walk whose time
/// cannot be read, line 12 and a walk of 531 seconds.  27 is one way, on
/// line 12 without a colour from Broadway & 17th St to Broadway & 3rd St.
/// 28 is the way of 24 with another colour for line 72.  29 is one way: line
/// 12 without a colour to Broadway & 12th St, and from there line 72 with a
/// colour.  30 is one way: a line of an agency without a timetable to
/// Broadway & 12th St, and from there line 72 with a colour.  31 has line
/// 12 without a colour to Broadway & 3rd St with a walk of 110 seconds at
/// the end, and line 72 with a colour to Broadway & 12th St with a walk of
/// 531 seconds.  39 has two ways with lengths: line 12 after two walks of
/// 400 seconds and 500 metres and of 200 seconds and 200 metres, and BART
/// from 19th Street after a walk of 240 seconds and 310 metres and an
/// entrance of 130 seconds and 40 metres.  40 is one way: line 12 after a
/// walk of 420 seconds without a length.  41 has line 12 after a walk whose
/// time cannot be read, and BART from 19th Street after a walk of 900
/// seconds and 1100 metres.
///
/// The answers above are the same for every time.  From 42 on the answer
/// for the ways that leave now is not the one for a request with a time.
/// 42 has BART from 19th Street after a walk of 900 seconds and 1100 metres
/// at both times, and at the later time line 12 after a walk of 420 seconds
/// as well.  43 has no way now and line 12 at the later time, and 44 has
/// line 12 now and no way at the later time.  45 has line 72 to Broadway &
/// 12th St with a walk of 531 seconds at the end now, and line 12 to Alice
/// St & 2nd St with a walk of 110 seconds at the end at the later time.  46
/// has line 12 now and an error status for the later time, and 47 has them
/// the other way round.  48 has line 12 at both times, and each of its two
/// requests gets its answer only when the other has arrived as well.  49
/// has no way now, and at the later time BART toward the south from 19th
/// Street, with a colour, after a walk of 300 seconds and an entrance of 84
/// seconds.  50 has BART toward the south from 19th Street through an
/// entrance of 130 seconds now, and through another one of 84 seconds at
/// the later time.  51 has BART toward the south from 19th Street through
/// an entrance of 84 seconds at both times, and each of its requests gets
/// its answer 50 milliseconds after four requests have arrived.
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
                      routes.legs.steps.distanceMeters,\
                      routes.legs.steps.startLocation,\
                      routes.legs.steps.navigationInstruction,\
                      routes.legs.steps.transitDetails";
    if header("X-Goog-FieldMask") != Some(field_mask) {
        return (StatusCode::BAD_REQUEST, String::new());
    }
    let to = body["destination"]["location"]["latLng"]["latitude"].as_f64();
    let later = body.get("departureTime").is_some();
    asked.lock().unwrap().push(body);
    if to == Some(48.0) {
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
    if to == Some(51.0) {
        let all_arrive = async {
            while asked.lock().unwrap().len() < 4 {
                tokio::time::sleep(Duration::from_millis(5)).await;
            }
        };
        let waited = tokio::time::timeout(Duration::from_secs(2), all_arrive).await;
        if waited.is_err() {
            return (StatusCode::INTERNAL_SERVER_ERROR, String::new());
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    // The stand-in has the pictures as well.  The Routes API writes the
    // address of a picture without a scheme.
    let picture = |name: &str| format!("//{}/pictures/{name}", header("host").unwrap_or_default());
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
        Some(16.0) => json!({"routes": [
            route(&[bus_ride("12", None, STOP_50958, STOP_50292)]),
            route(&[bus_ride("72", None, STOP_59567, STOP_57080)]),
        ]}),
        Some(17.0) => json!({"routes": [
            route(&[bus_ride("12", None, STOP_53335, (37.811111, -122.265079))]),
            route(&[bus_ride("72", None, STOP_50958, STOP_57080)]),
        ]}),
        Some(18.0) => two_bus_ways(&[walk_step("Walk to the destination", "531s", STOP_55222)]),
        Some(19.0) => two_bus_ways(&[walk_step("Walk to the destination", "530s", STOP_55222)]),
        Some(20.0) => two_bus_ways(&[
            walk_step("Walk south on Broadway", "300s", STOP_55222),
            walk_step("Turn right to the destination", "231s", STOP_57080),
        ]),
        Some(21.0) => two_bus_ways(&[walk_step("Walk to the destination", "soon", STOP_55222)]),
        Some(22.0) => two_bus_ways(&[
            walk_step("Walk to Broadway & 12th St", "900s", STOP_55222),
            bus_ride("12", None, STOP_55222, STOP_50292),
            walk_step("Walk to the destination", "110s", STOP_50292),
        ]),
        Some(23.0) => json!({"routes": [
            route(&[
                bus_ride("12", None, STOP_50958, STOP_50292),
                walk_step("Walk to the destination", "600s", STOP_50292),
            ]),
            route(&[
                bus_ride("72", None, STOP_50958, STOP_55222),
                walk_step("Walk to the destination", "1000s", STOP_55222),
            ]),
            route(&[ride_step(
                "A Shuttle Company",
                "Shuttle",
                None,
                "BUS",
                STOP_50958,
                JACK_LONDON,
            )]),
        ]}),
        Some(24.0) => one_way(&[bus_ride("72", Some("#249870"), STOP_50958, STOP_57080)]),
        Some(25.0) => json!({"routes": [
            route(&[
                bus_ride("12", None, STOP_54700, STOP_50292),
                walk_step("Walk to the destination", "500s", STOP_50292),
            ]),
            route(&[
                bus_ride("72", None, STOP_59567, STOP_55222),
                walk_step("Walk to the destination", "soon", STOP_55222),
            ]),
        ]}),
        Some(26.0) => two_bus_ways(&[
            walk_step("Walk to Broadway & 12th St", "soon", STOP_55222),
            bus_ride("12", None, STOP_55222, STOP_50292),
            walk_step("Walk to the destination", "531s", STOP_50292),
        ]),
        Some(27.0) => one_way(&[bus_ride("12", None, STOP_50958, STOP_57080)]),
        Some(28.0) => one_way(&[bus_ride("72", Some("#AA3366"), STOP_50958, STOP_57080)]),
        Some(29.0) => one_way(&[
            bus_ride("12", None, STOP_50958, STOP_55222),
            walk_step("Walk to the other stop", "60s", STOP_55222),
            bus_ride("72", Some("#249870"), STOP_55222, STOP_57080),
        ]),
        Some(30.0) => one_way(&[
            ride_step(
                "A Shuttle Company",
                "Shuttle",
                None,
                "BUS",
                FROM,
                STOP_55222,
            ),
            bus_ride("72", Some("#249870"), STOP_55222, STOP_57080),
        ]),
        Some(31.0) => json!({"routes": [
            route(&[
                bus_ride("12", None, STOP_50958, STOP_57080),
                walk_step("Walk to the destination", "110s", STOP_57080),
            ]),
            route(&[
                bus_ride("72", Some("#249870"), STOP_50958, STOP_55222),
                walk_step("Walk to the destination", "531s", STOP_55222),
            ]),
        ]}),
        Some(32.0) => one_way(&[ride_with_picture(
            "72",
            Some("#c41f51"),
            &picture("sign"),
            STOP_57080,
        )]),
        Some(33.0) => one_way(&[ride_with_picture(
            "72",
            Some("#c41f51"),
            &picture("gone"),
            STOP_57080,
        )]),
        Some(34.0) => one_way(&[ride_with_picture("72", None, &picture("sign"), STOP_57080)]),
        Some(35.0) => one_way(&[ride_with_picture(
            "72",
            Some("#c41f51"),
            &format!("https:{}", picture("sign")),
            STOP_57080,
        )]),
        Some(36.0) => json!({"routes": [
            route(&[ride_with_picture(
                "12",
                Some("#87d2df"),
                "ftp://pictures.example/sign",
                STOP_50292,
            )]),
            route(&[ride_with_picture(
                "72",
                Some("#c41f51"),
                "file:///etc/hostname",
                STOP_57080,
            )]),
        ]}),
        Some(37.0) => json!({"routes": [
            route(&[ride_with_picture(
                "12",
                Some("#87d2df"),
                &picture("gone"),
                STOP_50292,
            )]),
            route(&[ride_with_picture(
                "72",
                Some("#c41f51"),
                &picture("sign"),
                STOP_57080,
            )]),
        ]}),
        Some(38.0) => json!({"routes": [
            route(&[ride_with_picture(
                "12",
                Some("#87d2df"),
                &picture("green"),
                STOP_50292,
            )]),
            route(&[ride_with_picture(
                "72",
                Some("#c41f51"),
                &picture("sign"),
                STOP_57080,
            )]),
        ]}),
        Some(39.0) => json!({"routes": [
            route(&[
                walk_of("Walk north on Franklin St", "400s", 500, FROM),
                walk_of("Walk to Broadway & 17th St", "200s", 200, STOP_53335),
                bus_ride("12", None, STOP_50958, STOP_50292),
            ]),
            route(&[
                walk_of("Walk to 19th St. Oakland", "240s", 310, FROM),
                walk_of("Take entrance B4", "130s", 40, ENTRANCE),
                bart_ride("Orange-S", None, STATION_19TH, STATION_12TH),
            ]),
        ]}),
        Some(40.0) => one_way(&[
            walk_step("Walk to Broadway & 17th St", "420s", FROM),
            bus_ride("12", None, STOP_50958, STOP_50292),
        ]),
        Some(41.0) => json!({"routes": [
            route(&[
                walk_of("Walk to Broadway & 17th St", "soon", 700, FROM),
                bus_ride("12", None, STOP_50958, STOP_50292),
            ]),
            route(&[
                walk_of("Walk to 19th St. Oakland", "900s", 1100, FROM),
                bart_ride("Orange-S", None, STATION_19TH, STATION_12TH),
            ]),
        ]}),
        Some(42.0) => {
            let mut routes = vec![route(&[
                walk_of("Walk to 19th St. Oakland", "900s", 1100, FROM),
                bart_ride("Orange-S", None, STATION_19TH, STATION_12TH),
            ])];
            if later {
                routes.push(line_12_after_a_walk());
            }
            json!({"routes": routes})
        }
        Some(43.0) if !later => json!({}),
        Some(44.0) if later => json!({}),
        Some(43.0 | 44.0) => json!({"routes": [line_12_after_a_walk()]}),
        Some(45.0) if !later => one_way(&[
            bus_ride("72", None, STOP_50958, STOP_55222),
            walk_step("Walk to the destination", "531s", STOP_55222),
        ]),
        Some(45.0) => one_way(&[
            bus_ride("12", None, STOP_50958, STOP_50292),
            walk_step("Walk to the destination", "110s", STOP_50292),
        ]),
        Some(46.0) if later => return (StatusCode::INTERNAL_SERVER_ERROR, String::new()),
        Some(47.0) if !later => return (StatusCode::INTERNAL_SERVER_ERROR, String::new()),
        Some(46.0..=48.0) => json!({"routes": [line_12_after_a_walk()]}),
        Some(49.0) if !later => json!({}),
        Some(49.0) => one_way(&[
            walk_step("Walk to 19th St. Oakland", "300s", FROM),
            walk_step("Take entrance A1", "84s", ENTRANCE_A1),
            bart_ride("Orange-S", Some("#f29131"), STATION_19TH, STATION_12TH),
        ]),
        Some(50.0) if !later => one_way(&[
            walk_step("Take entrance B4", "130s", ENTRANCE),
            bart_ride("Orange-S", None, STATION_19TH, STATION_12TH),
        ]),
        Some(50.0 | 51.0) => one_way(&[
            walk_step("Take entrance A1", "84s", ENTRANCE_A1),
            bart_ride("Red-S", None, STATION_19TH, STATION_12TH),
        ]),
        Some(latitude) if latitude == RICHMOND.0 => ways_to_richmond(),
        _ => ways_to_jack_london(),
    };
    (StatusCode::OK, answer.to_string())
}

/// Stands in for the server that has the pictures of the lines.  `sign` is
/// a sign in the colour `SIGN_COLOUR` and `green` is one in the colour
/// `GREEN_SIGN_COLOUR`.  Any other name has the status 404.  Of each request it notes the name, and whether the request
/// carried the key.
async fn picture(
    State(asked): State<Asked>,
    Path(name): Path<String>,
    headers: HeaderMap,
) -> (StatusCode, Vec<u8>) {
    let key = headers.contains_key("X-Goog-Api-Key");
    let answer = match name.as_str() {
        "sign" => (StatusCode::OK, sign([0x00, 0x2f, 0x87])),
        "green" => (StatusCode::OK, sign([0x00, 0x83, 0x3e])),
        _ => (StatusCode::NOT_FOUND, Vec::new()),
    };
    asked
        .lock()
        .unwrap()
        .push(json!({"name": name, "key": key}));
    answer
}

/// The server, and what it asked its place search, its routing service and
/// the server of the pictures.
struct Started {
    server: SocketAddr,
    places_asked: Asked,
    routes_asked: Asked,
    pictures_asked: Asked,
}

impl Started {
    /// How often the place search and the routing service were asked.
    fn asked(&self) -> (usize, usize) {
        (
            self.places_asked.lock().unwrap().len(),
            self.routes_asked.lock().unwrap().len(),
        )
    }

    /// What the routing service was asked, the request for the ways that
    /// leave now before the one for a later time.  The two of a setup are
    /// made at the same time and arrive in either order.
    fn routes_asked(&self) -> Vec<Value> {
        let mut asked = self.routes_asked.lock().unwrap().clone();
        asked.sort_by_key(|request| request.get("departureTime").is_some());
        asked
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
    let pictures_asked = Asked::default();
    let service = serve(services(&places_asked, &routes_asked, &pictures_asked)).await;
    let setup = setup_with(service, timetables(setting, loaded));
    let server = start_server(Some(setup), clock, token).await;
    Started {
        server,
        places_asked,
        routes_asked,
        pictures_asked,
    }
}

/// The server with `files` as the timetable of BART and no other, on a day
/// in October.
async fn start_with_bart(files: common::Files) -> Started {
    let places_asked = Asked::default();
    let routes_asked = Asked::default();
    let pictures_asked = Asked::default();
    let service = serve(services(&places_asked, &routes_asked, &pictures_asked)).await;
    let timetables = Timetables::from_setting("BA=BART").unwrap();
    let timetable = Timetable::from_zip(&files.zip()).unwrap();
    timetables.put("BA", timetable, IN_OCTOBER);
    let server = start_server(Some(setup_with(service, timetables)), || IN_OCTOBER, None).await;
    Started {
        server,
        places_asked,
        routes_asked,
        pictures_asked,
    }
}

/// BART's timetable with southbound trains that go on from 12th Street to
/// a last stop at the latitude `latitude`.  For a direction the routing
/// service is asked for the way to the last stop of a train, so the
/// latitude chooses the answer of the stand-in.
fn bart_ending_at(latitude: f64) -> common::Files {
    bart()
        .with_rows(
            "stops.txt",
            &format!("909102,The End of the Line,{latitude:.1},-122.3,0,\n"),
        )
        .with_rows(
            "stop_times.txt",
            "orange-s,08:45:00,08:45:00,909102,5\n\
             red-s,08:55:00,08:55:00,909102,5\n\
             yellow-s,08:34:00,08:34:00,909102,5\n",
        )
}

/// The server of `start` with `colours` as its store of line colours.
async fn start_with_store(colours: ColourStore) -> Started {
    let places_asked = Asked::default();
    let routes_asked = Asked::default();
    let pictures_asked = Asked::default();
    let service = serve(services(&places_asked, &routes_asked, &pictures_asked)).await;
    let mut setup = setup_with(service, timetables("BA=BART,AC", &["BA", "AC"]));
    setup.colours = Arc::new(colours);
    let server = start_server(Some(setup), || IN_OCTOBER, None).await;
    Started {
        server,
        places_asked,
        routes_asked,
        pictures_asked,
    }
}

/// The stand-ins at `/places` and `/routes`, and the pictures of lines
/// under `/pictures`.
fn services(places_asked: &Asked, routes_asked: &Asked, pictures_asked: &Asked) -> Router {
    Router::new()
        .route("/places", post(place_search))
        .with_state(places_asked.clone())
        .merge(
            Router::new()
                .route("/routes", post(routing_service))
                .with_state(routes_asked.clone()),
        )
        .merge(
            Router::new()
                .route("/pictures/{name}", get(picture))
                .with_state(pictures_asked.clone()),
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
        colours: Arc::new(ColourStore::in_memory()),
    }
}

async fn start_server(setup: Option<Setup>, clock: fn() -> i64, token: Option<&str>) -> SocketAddr {
    let state = AppState {
        feeds: FeedSource::new("http://127.0.0.1:9/feed?agency={agency}".to_string()).unwrap(),
        walks: None,
        setup,
        logos: Logos::default(),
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
        "stopIds": ["50958"],
        "lines": {
            "72": {"colour": "#9e9e9e", "name": "72"},
            "12": {"colour": "#87d2df", "name": "12"},
        },
        "entrance": {"latitude": STOP_50958.0, "longitude": STOP_50958.1},
        "secondsToPlatform": 0,
        "walkSeconds": 420,
    })
}

fn bart_target_to_richmond() -> Value {
    json!({
        "stop": ["19th Street", "Oakland"],
        "via": "BART",
        "destination": "Richmond",
        "agency": "BA",
        "stopId": "900201",
        "stopIds": ["900201"],
        "lines": {
            "Orange-N": {"colour": "#f29130"},
            "Red-N": {"colour": "#f20000"},
        },
        "entrance": {"latitude": ENTRANCE.0, "longitude": ENTRANCE.1},
        "secondsToPlatform": 130,
        // The walk to the station and the way through the entrance.
        "walkSeconds": 370,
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
            // The station is nearer than the stop of the first way.
            "targets": [
                {
                    "stop": ["19th Street", "Oakland"],
                    "via": "BART",
                    "destination": "Jack London Square",
                    "agency": "BA",
                    "stopId": "900202",
                    "stopIds": ["900202"],
                    // Each train toward the south goes on from the platform
                    // to 12th Street.
                    "lines": {
                        "Orange-S": {"colour": "#ff9933"},
                        "Red-S": {"colour": "#ff0000"},
                        "Yellow-S": {"colour": "#ffff33"},
                    },
                    "entrance": {"latitude": ENTRANCE.0, "longitude": ENTRANCE.1},
                    "secondsToPlatform": 130,
                    "walkSeconds": 370,
                },
                bus_target(),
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
    // The ways are asked for twice: for now, and for the next noon of a
    // weekday at the start of the ways.
    let ways = json!({
        "origin": {"location": lat_lng(FROM)},
        "destination": {"location": lat_lng(JACK_LONDON)},
        "travelMode": "TRANSIT",
        "computeAlternativeRoutes": true,
        "languageCode": "en",
    });
    let mut ways_at_noon = ways.clone();
    ways_at_noon["departureTime"] = json!("2026-10-01T20:00:00Z");
    assert_eq!(started.routes_asked(), [ways, ways_at_noon]);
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

/// The line ids of the answer's target number `target`, sorted.  A JSON
/// value does not keep the order of the lines.
fn line_ids(answer: &Value, target: usize) -> Vec<&str> {
    let lines = answer["targets"][target]["lines"].as_object().unwrap();
    let mut ids: Vec<&str> = lines.keys().map(String::as_str).collect();
    ids.sort_unstable();
    ids
}

#[tokio::test]
async fn a_target_holds_the_lines_of_the_timetable_that_go_on_to_the_end_of_a_ride() {
    let started = start().await;
    let (status, text) = post_text(started.server, request_to(24.0).to_string()).await;
    let answer: Value = serde_json::from_str(&text).unwrap();

    // The routing service names line 72 alone.  Line 12 calls at the stop
    // as well and goes on to Broadway & 3rd St, where the ride ends.  Its
    // colour is the timetable's.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["targets"],
        json!([{
            "stop": ["Broadway", "& 17th St"],
            "via": "bus",
            "destination": "Work",
            "agency": "AC",
            "stopId": "50958",
            "stopIds": ["50958"],
            "lines": {
                "72": {"colour": "#249870", "name": "72"},
                "12": {"colour": "#2b589c", "name": "12"},
            },
            "entrance": {"latitude": STOP_50958.0, "longitude": STOP_50958.1},
            "secondsToPlatform": 0,
            // The way starts with the ride.
            "walkSeconds": 0,
            "walkMetres": 0,
        }])
    );
    // The line of the ride comes first.
    let line_72 = text.find("\"72\":").unwrap();
    let line_12 = text.find("\"12\":").unwrap();
    assert!(line_72 < line_12, "{text}");
}

/// The stop id, the time and the length of the walk of each target.
fn walks(answer: &Value) -> Vec<(&str, Option<u64>, Option<u64>)> {
    let targets = answer["targets"].as_array().unwrap();
    targets
        .iter()
        .map(|target| {
            (
                target["stopId"].as_str().unwrap(),
                target["walkSeconds"].as_u64(),
                target["walkMetres"].as_u64(),
            )
        })
        .collect()
}

#[tokio::test]
async fn the_targets_are_in_the_order_of_the_walk_to_the_ride_with_its_time_and_length() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(39.0)).await;

    // The way by bus comes first from the routing service.  Its two steps
    // on foot take 600 seconds together.  The walk to the station and the
    // way through its entrance take 370 seconds.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        walks(&answer),
        [
            ("900202", Some(370), Some(350)),
            ("50958", Some(600), Some(700)),
        ],
        "{answer}"
    );
}

#[tokio::test]
async fn a_walk_that_takes_time_and_has_no_length_gives_its_time_alone() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(40.0)).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(walks(&answer), [("50958", Some(420), None)], "{answer}");
}

#[tokio::test]
async fn a_target_whose_walk_has_no_readable_time_comes_last_without_the_walk() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(41.0)).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        walks(&answer),
        [("900202", Some(900), Some(1100)), ("50958", None, None)],
        "{answer}"
    );
}

#[tokio::test]
async fn a_line_of_the_ways_is_kept_at_each_stop_from_which_it_goes_on() {
    let started = start().await;
    let (status, text) = post_text(started.server, request_to(16.0).to_string()).await;
    let answer: Value = serde_json::from_str(&text).unwrap();

    // The routing service starts line 72 at its first stop.  The line
    // calls at 17th Street as well, where the ride on line 12 starts.  It
    // does not go on to the place where that ride ends, and it is kept
    // there for the end of its own ride.  Line 12 does not call at the
    // first stop of line 72.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"].as_array().unwrap().len(), 2, "{answer}");
    assert_eq!(answer["targets"][0]["stopId"], "50958");
    assert_eq!(line_ids(&answer, 0), ["12", "72"]);
    assert_eq!(answer["targets"][1]["stopId"], "59567");
    assert_eq!(line_ids(&answer, 1), ["72"]);
}

#[tokio::test]
async fn a_line_is_not_kept_at_a_stop_that_it_calls_at_after_the_end_of_the_ride() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(17.0)).await;

    // Line 12 starts toward the north and line 72 toward the south, on the
    // two sides of Broadway.  Toward the south line 12 goes on to Broadway &
    // 3rd St, where the ride on line 72 ends.  Toward the north line 72
    // calls at stop 53335 after Broadway & 3rd St, not before it.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"].as_array().unwrap().len(), 2, "{answer}");
    assert_eq!(answer["targets"][0]["stopId"], "53335");
    assert_eq!(line_ids(&answer, 0), ["12"]);
    assert_eq!(answer["targets"][1]["stopId"], "50958");
    assert_eq!(line_ids(&answer, 1), ["12", "72"]);
}

#[tokio::test]
async fn a_line_whose_way_ends_with_a_much_longer_walk_is_left_out() {
    let started = start().await;

    // The way on line 12 ends with a walk of 110 seconds.  The way on line
    // 72 may end with one of 420 seconds more.  Two steps on foot count
    // together.  Line 72 does not go on to the end of the ride on line 12,
    // so the timetable does not bring it back.
    for (to, lines) in [
        (18.0, vec!["12"]),
        (19.0, vec!["12", "72"]),
        (20.0, vec!["12"]),
    ] {
        let (status, answer) = post_setup(started.server, request_to(to)).await;
        assert_eq!(status, StatusCode::OK, "{to}");
        assert_eq!(answer["targets"].as_array().unwrap().len(), 1, "{to}");
        assert_eq!(line_ids(&answer, 0), lines, "{to}");
    }
}

#[tokio::test]
async fn a_walk_of_unknown_length_leaves_no_line_out() {
    let started = start().await;

    let (status, answer) = post_setup(started.server, request_to(21.0)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(line_ids(&answer, 0), ["12", "72"]);

    // An unknown walk is not a walk of no time: the way that ends with a
    // walk of 500 seconds keeps its target.
    let (status, answer) = post_setup(started.server, request_to(25.0)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"].as_array().unwrap().len(), 2, "{answer}");
    assert_eq!(answer["targets"][0]["stopId"], "54700");
    assert_eq!(answer["targets"][1]["stopId"], "59567");
}

#[tokio::test]
async fn the_walk_to_a_change_is_not_the_walk_at_the_end() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(22.0)).await;

    // The way that starts on line 72 has a walk of 900 seconds to its
    // second ride, and it ends with one of 110 seconds.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(line_ids(&answer, 0), ["12", "72"]);

    // The second ride begins the count also after a walk whose time cannot
    // be read: the walk of 531 seconds at the end is known, and it is too
    // long.
    let (status, answer) = post_setup(started.server, request_to(26.0)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(line_ids(&answer, 0), ["12"]);
}

#[tokio::test]
async fn the_shortest_walk_is_that_of_a_way_with_a_timetable() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(23.0)).await;

    // The way without a timetable ends at the destination.  The walks of
    // 600 and 1000 seconds are compared with each other, not with it.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(line_ids(&answer, 0), ["12", "72"]);
}

#[tokio::test]
async fn a_stop_of_the_ways_at_the_later_time_is_a_target_as_well() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(42.0)).await;

    // The ways that leave now start at the station alone.  The bus stop of
    // the later ways is nearer, so it comes first.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        walks(&answer),
        [
            ("50958", Some(420), None),
            ("900202", Some(900), Some(1100)),
        ],
        "{answer}"
    );
}

#[tokio::test]
async fn the_ways_of_one_time_are_enough_for_a_target() {
    let started = start().await;

    for to in [43.0, 44.0] {
        let (status, answer) = post_setup(started.server, request_to(to)).await;
        assert_eq!(status, StatusCode::OK, "{to}");
        assert_eq!(walks(&answer), [("50958", Some(420), None)], "{to}");
    }
}

#[tokio::test]
async fn the_walk_at_the_end_is_compared_with_those_of_the_same_time() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(45.0)).await;

    // In one answer the way on line 72 would be left out: its walk at the
    // end is 421 seconds longer than that of the way on line 12.  It is
    // the only way that leaves now, so it stays.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"].as_array().unwrap().len(), 1, "{answer}");
    assert_eq!(line_ids(&answer, 0), ["12", "72"]);
}

#[tokio::test]
async fn a_failure_at_one_of_the_two_times_is_told() {
    let started = start().await;

    for to in [46.0, 47.0] {
        assert_error(
            &started,
            request_to(to),
            StatusCode::BAD_GATEWAY,
            "the routing service could not be asked",
        )
        .await;
    }
}

/// 2026-10-01 20:00 UTC, a Thursday: noon in the zone of whole hours of
/// Oakland.  One day and one hour as seconds.
const THURSDAY_NOON: i64 = NEXT_NOON;
const DAY: i64 = 86_400;
const HOUR: i64 = 3600;

#[test]
fn the_later_time_is_the_next_noon_of_a_weekday() {
    let oakland = place(FROM);
    let after = |now: i64| weekday_noon(now, oakland);

    // In the morning it is the noon of the same day, and from noon on
    // that of the next day.
    assert_eq!(after(THURSDAY_NOON - 4 * HOUR), THURSDAY_NOON);
    assert_eq!(after(THURSDAY_NOON - 1), THURSDAY_NOON);
    assert_eq!(after(THURSDAY_NOON), THURSDAY_NOON + DAY);
    assert_eq!(after(THURSDAY_NOON + 11 * HOUR), THURSDAY_NOON + DAY);
    // After the noon of Friday it is that of Monday, and so it is on
    // Saturday and on Sunday.
    assert_eq!(after(THURSDAY_NOON + DAY + 1), THURSDAY_NOON + 4 * DAY);
    assert_eq!(
        after(THURSDAY_NOON + 2 * DAY - HOUR),
        THURSDAY_NOON + 4 * DAY
    );
    assert_eq!(
        after(THURSDAY_NOON + 3 * DAY + HOUR),
        THURSDAY_NOON + 4 * DAY
    );
    // Sunday evening in Oakland is Monday in UTC already.
    assert_eq!(
        after(THURSDAY_NOON + 3 * DAY + 10 * HOUR),
        THURSDAY_NOON + 4 * DAY
    );
    assert_eq!(after(THURSDAY_NOON + 4 * DAY), THURSDAY_NOON + 5 * DAY);
}

#[test]
fn the_noon_is_that_of_the_longitude_of_the_start() {
    let at = |longitude: f64| Place {
        latitude: 0.0,
        longitude,
    };
    // 2026-10-01 23:00 UTC, a Thursday.
    let now = THURSDAY_NOON + 3 * HOUR;

    // Greenwich: Friday at 12:00 UTC.
    assert_eq!(weekday_noon(now, at(0.0)), THURSDAY_NOON + 16 * HOUR);
    // Sydney is ten hours ahead: there it is Friday morning, and noon is
    // at 02:00 UTC.
    assert_eq!(weekday_noon(now, at(151.2)), THURSDAY_NOON + 6 * HOUR);
    // Honolulu is eleven hours behind by its longitude: there it is noon
    // on Thursday, so the next noon is Friday's, at 23:00 UTC.
    assert_eq!(weekday_noon(now, at(-157.9)), THURSDAY_NOON + 27 * HOUR);
    // The zone changes half way between two of its middles.
    assert_eq!(weekday_noon(now, at(7.4)), THURSDAY_NOON + 16 * HOUR);
    assert_eq!(weekday_noon(now, at(7.6)), THURSDAY_NOON + 15 * HOUR);
}

/// The colour of line 72 in the target of the answer for the way on line 12
/// from Broadway & 17th St to Broadway & 3rd St.  The routing service names
/// line 12 alone there, and the timetable, which has no colour for line 72,
/// adds that line.
async fn colour_of_line_72(started: &Started) -> Value {
    let (status, answer) = post_setup(started.server, request_to(27.0)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(line_ids(&answer, 0), ["12", "72"]);
    answer["targets"][0]["lines"]["72"]["colour"].clone()
}

#[tokio::test]
async fn a_line_keeps_the_colour_of_an_earlier_answer_until_a_newer_one() {
    let started = start().await;
    assert_eq!(colour_of_line_72(&started).await, "#9e9e9e");

    // An answer that rides line 72 brings its colour.
    post_setup(started.server, request_to(24.0)).await;
    assert_eq!(colour_of_line_72(&started).await, "#249870");

    // A later answer has another colour for the line.
    post_setup(started.server, request_to(28.0)).await;
    assert_eq!(colour_of_line_72(&started).await, "#aa3366");

    // The first answer comes again.  It is the newer one now, so the line
    // has its colour again.
    post_setup(started.server, request_to(24.0)).await;
    assert_eq!(colour_of_line_72(&started).await, "#249870");

    // An answer that rides the line without a colour leaves the colour.
    let (_, answer) = post_setup(started.server, request_to(16.0)).await;
    assert_eq!(answer["targets"][0]["lines"]["72"]["colour"], "#249870");
    assert_eq!(colour_of_line_72(&started).await, "#249870");
}

#[tokio::test]
async fn the_colour_of_a_line_after_a_change_is_taken() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(29.0)).await;

    // The way starts on line 12 and goes on with line 72.  Line 72 calls
    // at the first stop as well, so it is in the target, with the colour
    // of the ride after the change.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["targets"][0]["lines"],
        json!({
            "12": {"colour": "#2b589c", "name": "12"},
            "72": {"colour": "#249870", "name": "72"},
        })
    );
    assert_eq!(colour_of_line_72(&started).await, "#249870");
}

#[tokio::test]
async fn the_colour_of_a_way_that_is_left_out_for_its_walk_is_taken() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(31.0)).await;

    // The way on line 72 is left out.  The timetable has the line for the
    // target, because it goes on to the end of the ride on line 12.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["targets"][0]["lines"],
        json!({
            "12": {"colour": "#2b589c", "name": "12"},
            "72": {"colour": "#249870", "name": "72"},
        })
    );
}

#[tokio::test]
async fn the_colours_of_an_answer_without_a_target_are_kept() {
    let started = start().await;
    assert_eq!(colour_of_line_72(&started).await, "#9e9e9e");

    // The way starts with a line of an agency without a timetable.
    assert_error(
        &started,
        request_to(30.0),
        StatusCode::NOT_FOUND,
        "the ways to the destination start at no stop that this server has a timetable for",
    )
    .await;
    assert_eq!(colour_of_line_72(&started).await, "#249870");
}

#[tokio::test]
async fn an_answer_has_its_colours_when_the_file_cannot_be_written() {
    let directory = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("setup-colours");
    let _ = std::fs::remove_dir_all(&directory);
    std::fs::create_dir(&directory).unwrap();
    let file = directory.join("line-colours.json");
    let started = start_with_store(ColourStore::open(file.clone()).unwrap()).await;

    post_setup(started.server, request_to(24.0)).await;
    assert_eq!(
        std::fs::read_to_string(&file).unwrap(),
        "{\n  \"AC\": {\n    \"72\": \"#249870\"\n  }\n}\n"
    );

    // The place of the file is gone.  The answer has the newer colour all
    // the same, and so has the answer after it.
    std::fs::remove_dir_all(&directory).unwrap();
    let (status, answer) = post_setup(started.server, request_to(28.0)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"][0]["lines"]["72"]["colour"], "#aa3366");
    assert_eq!(colour_of_line_72(&started).await, "#aa3366");
}

#[tokio::test]
async fn a_line_with_a_picture_has_the_colour_of_the_picture() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(32.0)).await;

    // The routing service's own colour for the line is not taken.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"][0]["lines"]["72"]["colour"], SIGN_COLOUR);
    assert_eq!(colour_of_line_72(&started).await, SIGN_COLOUR);

    // The picture is fetched once, also for a second answer that names
    // it, and the request for it does not carry the key.
    let (_, answer) = post_setup(started.server, request_to(32.0)).await;
    assert_eq!(answer["targets"][0]["lines"]["72"]["colour"], SIGN_COLOUR);
    assert_eq!(
        *started.pictures_asked.lock().unwrap(),
        [json!({"name": "sign", "key": false})]
    );

    // A newer answer that names no picture for the line brings the
    // routing service's colour, as for any other line.
    post_setup(started.server, request_to(28.0)).await;
    assert_eq!(colour_of_line_72(&started).await, "#aa3366");
}

#[tokio::test]
async fn each_line_has_the_colour_of_its_own_picture() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(38.0)).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["targets"][0]["lines"],
        json!({
            "12": {"colour": GREEN_SIGN_COLOUR, "name": "12"},
            "72": {"colour": SIGN_COLOUR, "name": "72"},
        })
    );
}

#[tokio::test]
async fn a_line_without_a_colour_has_the_colour_of_its_picture() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(34.0)).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"][0]["lines"]["72"]["colour"], SIGN_COLOUR);
    assert_eq!(colour_of_line_72(&started).await, SIGN_COLOUR);
}

#[tokio::test]
async fn a_picture_that_cannot_be_read_leaves_the_line_its_colour() {
    let started = start().await;

    // The server has no colour for the line yet, and the timetable has
    // none.  The routing service's own colour for the line is not taken.
    let (status, answer) = post_setup(started.server, request_to(33.0)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"][0]["lines"]["72"]["colour"], "#9e9e9e");
    assert_eq!(colour_of_line_72(&started).await, "#9e9e9e");

    // The server has the colour of a picture from an earlier answer.
    post_setup(started.server, request_to(32.0)).await;
    let (_, answer) = post_setup(started.server, request_to(33.0)).await;
    assert_eq!(answer["targets"][0]["lines"]["72"]["colour"], SIGN_COLOUR);
    assert_eq!(colour_of_line_72(&started).await, SIGN_COLOUR);

    // A picture that gave no colour is asked for again each time.
    let asked = started.pictures_asked.lock().unwrap();
    let names: Vec<&str> = asked
        .iter()
        .filter_map(|one| one["name"].as_str())
        .collect();
    assert_eq!(names, ["gone", "sign", "gone"]);
}

#[tokio::test]
async fn one_picture_that_cannot_be_read_leaves_the_other_line_its_picture() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_to(37.0)).await;

    // Line 12 has the timetable's colour, and not the routing service's.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["targets"][0]["lines"],
        json!({
            "12": {"colour": "#2b589c", "name": "12"},
            "72": {"colour": SIGN_COLOUR, "name": "72"},
        })
    );
}

#[tokio::test]
async fn a_picture_is_fetched_only_from_an_address_with_the_scheme_of_the_routing_service() {
    let started = start().await;

    // The routing service is asked over `http` here.  One answer names a
    // picture at an `https` address, and one names a file and an `ftp`
    // address.
    for to in [35.0, 36.0] {
        let (status, answer) = post_setup(started.server, request_to(to)).await;
        assert_eq!(status, StatusCode::OK, "{to}");
        let lines = &answer["targets"][0]["lines"];
        assert_eq!(lines["72"]["colour"], "#9e9e9e", "{to}");
        // The timetable's colour, and not the routing service's.
        assert_eq!(lines["12"]["colour"], "#2b589c", "{to}");
    }
    assert!(started.pictures_asked.lock().unwrap().is_empty());
}

#[tokio::test]
async fn the_reason_why_a_picture_gave_no_colour_is_told_once() {
    let asked = Asked::default();
    let service = serve(services(&asked, &asked, &asked)).await;
    let transit = TransitSource::new(format!("http://{service}/routes"), KEY.to_string()).unwrap();
    let reasons = async |to: f64| {
        let to = place((to, -122.3));
        let ways = transit.ways(place(FROM), to, NEXT_NOON).await.unwrap();
        (ways.colours.len(), ways.unread_pictures)
    };

    // The stand-in gives these ways at both times, so each line with a
    // colour is there twice.  A reason is told once all the same.
    assert_eq!(reasons(32.0).await, (2, vec![]));
    assert_eq!(
        reasons(33.0).await,
        (
            0,
            vec!["the answer has the status 404 Not Found".to_string()]
        )
    );
    // No request is made for a picture at such an address.  An answer
    // with two such addresses tells the reason once.
    let unusable = "the address is not one to fetch a picture from".to_string();
    assert_eq!(reasons(35.0).await, (0, vec![unusable.clone()]));
    assert_eq!(reasons(36.0).await, (0, vec![unusable]));
    assert_eq!(reasons(38.0).await, (4, vec![]));
    assert_eq!(
        reasons(37.0).await,
        (
            2,
            vec!["the answer has the status 404 Not Found".to_string()]
        )
    );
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
    assert_eq!(started.asked(), (0, 2));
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
    assert_eq!(answer["targets"][1], bus_target());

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
    let ways = json!({
        "origin": {"location": lat_lng(MAIN_LIBRARY)},
        "destination": {"location": lat_lng(JACK_LONDON)},
        "travelMode": "TRANSIT",
        "computeAlternativeRoutes": true,
        "languageCode": "en",
    });
    let mut ways_at_noon = ways.clone();
    ways_at_noon["departureTime"] = json!("2026-10-01T20:00:00Z");
    assert_eq!(started.routes_asked(), [ways, ways_at_noon]);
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
    assert_eq!(started.asked(), (1, 2));
    assert_eq!(answer["origin"]["name"], "Oakland Main Library");
    assert_eq!(answer["destination"]["name"], "Work");
    for asked in started.routes_asked() {
        assert_eq!(asked["origin"], json!({"location": lat_lng(MAIN_LIBRARY)}));
        assert_eq!(asked["destination"], json!({"location": lat_lng(RICHMOND)}));
    }
}

#[tokio::test]
async fn an_origin_that_is_null_is_no_origin() {
    let started = start().await;
    let mut request = request_for("Jack London Square");
    request["origin"] = Value::Null;
    let (status, answer) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (1, 2));
    assert_eq!(answer.get("origin"), None);
    for asked in started.routes_asked() {
        assert_eq!(asked["origin"], json!({"location": lat_lng(FROM)}));
    }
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
    // The Red line goes on from the platform to Richmond as well.
    assert_eq!(
        answer["targets"][0]["lines"],
        json!({
            "Orange-N": {"colour": "#ff9933"},
            "Red-N": {"colour": "#ff0000"},
        })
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
    let pictures_asked = Asked::default();
    let other = serve(services(&places_asked, &routes_asked, &pictures_asked)).await;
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
        pictures_asked,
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

/// The target for the southbound trains at 19th Street, as the timetable
/// alone gives it: without a ride of the routing service.
fn bart_target_southbound() -> Value {
    json!({
        "stop": ["19th Street", "Oakland"],
        "via": "BART",
        "destination": "South",
        "agency": "BA",
        "stopId": "900202",
        "stopIds": ["900202"],
        "lines": {
            "Orange-S": {"colour": "#ff9933"},
            "Red-S": {"colour": "#ff0000"},
            "Yellow-S": {"colour": "#ffff33"},
        },
        // The platform: no routing service names an entrance.
        "entrance": {"latitude": 37.80806, "longitude": -122.268722},
        "secondsToPlatform": 0,
    })
}

#[tokio::test]
async fn a_direction_gives_the_trains_of_the_nearest_station_and_the_entrance_of_a_ride_there() {
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;

    // The stand-in answers with the ways to Jack London Square.  One of
    // them starts on the southbound platform, after a walk of 240 seconds
    // and through an entrance.
    let mut target = bart_target_southbound();
    target["entrance"] = json!({"latitude": ENTRANCE.0, "longitude": ENTRANCE.1});
    target["secondsToPlatform"] = json!(130);
    target["walkSeconds"] = json!(370);
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer,
        json!({
            "destination": {"name": "South", "address": ""},
            "targets": [target],
            "warnings": [],
        })
    );
    assert_eq!(line_ids(&answer, 0), ["Orange-S", "Red-S", "Yellow-S"]);

    // No place is searched for.  The ways are asked for from the start to
    // the last stop of the southbound trains, for now and for the next
    // noon of a weekday.
    assert_eq!(started.asked(), (0, 2));
    let ways = json!({
        "origin": {"location": lat_lng(FROM)},
        "destination": {"location": lat_lng(PLATFORM_900102)},
        "travelMode": "TRANSIT",
        "computeAlternativeRoutes": true,
        "languageCode": "en",
    });
    let mut ways_at_noon = ways.clone();
    ways_at_noon["departureTime"] = json!("2026-10-01T20:00:00Z");
    assert_eq!(started.routes_asked(), [ways, ways_at_noon]);
}

#[tokio::test]
async fn a_ride_from_another_platform_of_the_station_gives_a_direction_no_entrance() {
    // The stand-in answers with the ways to Jack London Square.  Their
    // ride by BART starts on the southbound platform.
    let started = start().await;
    let (status, answer) = post_setup(started.server, request_for("North")).await;
    assert_eq!(status, StatusCode::OK);
    let target = &answer["targets"][0];
    assert_eq!(target["stopIds"], json!(["900201", "900203"]));
    // The first platform.
    assert_eq!(
        target["entrance"],
        json!({"latitude": 37.808065, "longitude": -122.26872})
    );
    assert_eq!(target["secondsToPlatform"], 0);
    assert_eq!(target.get("walkSeconds"), None);

    // A ride toward Richmond through an entrance.
    let started = start_with_bart(bart_ending_at(15.0)).await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"], json!([bart_target_southbound()]));
}

#[tokio::test]
async fn a_direction_without_a_ride_from_its_platform_has_no_entrance() {
    // No way, a way on foot only, a bus at the later time only, and a line
    // of an agency without a timetable.
    for latitude in [1.0, 4.0, 43.0, 5.0] {
        let started = start_with_bart(bart_ending_at(latitude)).await;
        let (status, answer) = post_setup(started.server, request_for("South")).await;
        assert_eq!(status, StatusCode::OK, "{latitude}");
        assert_eq!(
            answer["targets"],
            json!([bart_target_southbound()]),
            "{latitude}"
        );
        assert_eq!(started.asked(), (0, 2), "{latitude}");
    }
}

#[tokio::test]
async fn a_direction_has_the_walk_of_the_ride_from_its_platform() {
    // The ride starts after a walk of 900 seconds and 1100 metres, and the
    // routing service names no entrance.
    let started = start_with_bart(bart_ending_at(42.0)).await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;
    let mut target = bart_target_southbound();
    target["walkSeconds"] = json!(900);
    target["walkMetres"] = json!(1100);
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"], json!([target]));

    // A walk of 240 seconds and 310 metres, and an entrance of 130 seconds
    // and 40 metres.  The way before it is by bus.
    let started = start_with_bart(bart_ending_at(39.0)).await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;
    let mut target = bart_target_southbound();
    target["entrance"] = json!({"latitude": ENTRANCE.0, "longitude": ENTRANCE.1});
    target["secondsToPlatform"] = json!(130);
    target["walkSeconds"] = json!(370);
    target["walkMetres"] = json!(350);
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"], json!([target]));
}

#[tokio::test]
async fn the_ride_of_a_direction_that_leaves_now_comes_before_one_of_the_later_time() {
    let through = |entrance: (f64, f64), seconds: u32, walk: u32| {
        let mut target = bart_target_southbound();
        target["entrance"] = json!({"latitude": entrance.0, "longitude": entrance.1});
        target["secondsToPlatform"] = json!(seconds);
        target["walkSeconds"] = json!(walk);
        target
    };

    let started = start_with_bart(bart_ending_at(50.0)).await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"], json!([through(ENTRANCE, 130, 130)]));

    // No way leaves now.  The ride of the later time has a colour, and the
    // target has it.
    let started = start_with_bart(bart_ending_at(49.0)).await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;
    let mut target = through(ENTRANCE_A1, 84, 384);
    target["lines"]["Orange-S"]["colour"] = json!("#f29131");
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"], json!([target]));
}

#[tokio::test]
async fn a_direction_fails_when_the_routing_service_fails() {
    // An error status, a body that is not JSON, and an error status for
    // one of the two times.
    for latitude in [2.0, 3.0, 46.0, 47.0] {
        let started = start_with_bart(bart_ending_at(latitude)).await;
        assert_error(
            &started,
            request_for("South"),
            StatusCode::BAD_GATEWAY,
            "the routing service could not be asked",
        )
        .await;
    }
}

#[tokio::test]
async fn the_targets_of_a_direction_each_take_the_answer_to_their_own_request() {
    // The timetable calls the trains toward Rockridge southbound as well.
    // They leave 19th Street the other way, so the direction has two
    // targets.
    let files = bart_ending_at(51.0).with(
        "directions.txt",
        "route_id,direction_id,direction\n\
         Orange-N,0,North\n\
         Orange-S,1,South\n\
         Red-N,0,North\n\
         Red-S,1,South\n\
         Yellow-N,0,South\n\
         Yellow-S,1,South\n",
    );
    let started = start_with_bart(files).await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"].as_array().unwrap().len(), 2);

    // The answer to the first target's request comes last.  Its ride
    // starts on the first target's platform.  The ways to Rockridge are
    // those to Jack London Square, whose ride starts there too.
    let first = &answer["targets"][0];
    assert_eq!(first["stopIds"], json!(["900202"]));
    assert_eq!(
        first["entrance"],
        json!({"latitude": ENTRANCE_A1.0, "longitude": ENTRANCE_A1.1})
    );
    assert_eq!(first["secondsToPlatform"], 84);
    let second = &answer["targets"][1];
    assert_eq!(second["stopIds"], json!(["900203"]));
    assert_eq!(line_ids(&answer, 1), ["Yellow-N"]);
    assert_eq!(second["secondsToPlatform"], 0);
    assert_eq!(second.get("walkSeconds"), None);

    // Each target has its two requests, to the last stop of its trains.
    let mut ends: Vec<f64> = started
        .routes_asked()
        .iter()
        .map(|asked| {
            asked["destination"]["location"]["latLng"]["latitude"]
                .as_f64()
                .unwrap()
        })
        .collect();
    ends.sort_by(f64::total_cmp);
    assert_eq!(ends, [37.844725, 37.844725, 51.0, 51.0]);
}

#[tokio::test]
async fn the_platforms_of_a_direction_are_one_target_with_the_name_of_the_station() {
    let started = start().await;
    for words in [
        "North",
        "northbound",
        "North bound",
        " NORTH-BOUND ",
        "Northbound.",
    ] {
        let (status, answer) = post_setup(started.server, request_for(words)).await;

        assert_eq!(status, StatusCode::OK, "{words}");
        assert_eq!(
            answer["destination"],
            json!({"name": "North", "address": ""}),
            "{words}"
        );
        assert_eq!(answer["targets"].as_array().unwrap().len(), 1, "{words}");
        let target = &answer["targets"][0];
        assert_eq!(target["stop"], json!(["19th Street", "Oakland"]), "{words}");
        assert_eq!(target["destination"], "North", "{words}");
        assert_eq!(target["stopId"], "900201", "{words}");
        assert_eq!(target["stopIds"], json!(["900201", "900203"]), "{words}");
        assert_eq!(
            line_ids(&answer, 0),
            ["Orange-N", "Red-N", "Yellow-N"],
            "{words}"
        );
    }
    // The words are not searched for.
    assert_eq!(started.asked(), (0, 10));
}

#[tokio::test]
async fn words_that_say_more_than_a_direction_name_a_place() {
    for (words, direction) in [
        ("south", Some(Direction::South)),
        ("Westbound", Some(Direction::West)),
        ("east  bound", Some(Direction::East)),
        ("Inbound", Some(Direction::Inbound)),
        ("out-bound", Some(Direction::Outbound)),
        ("South San Francisco", None),
        ("Southern", None),
        ("South East", None),
        ("North 40", None),
        ("Northbound train", None),
        ("bound", None),
        ("", None),
    ] {
        assert_eq!(direction_asked(words), direction, "{words}");
    }

    let started = start().await;
    let (status, answer) = post_setup(started.server, request_for("South San Francisco")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["destination"]["name"], "Jack London Square");
    assert_eq!(started.asked(), (1, 2));
}

#[tokio::test]
async fn a_direction_with_a_place_is_the_name_of_that_place() {
    let started = start().await;
    let request = json!({
        "from": {"latitude": FROM.0, "longitude": FROM.1},
        "destination": "South",
        "to": {"latitude": RICHMOND.0, "longitude": RICHMOND.1},
    });
    let (status, answer) = post_setup(started.server, request).await;

    // The ways to Richmond start at the northbound platform.
    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (0, 2));
    assert_eq!(
        answer["destination"],
        json!({
            "name": "South",
            "address": "",
            "place": {"latitude": RICHMOND.0, "longitude": RICHMOND.1},
        })
    );
    assert_eq!(answer["targets"][0]["destination"], "South");
    assert_eq!(answer["targets"][0]["stopId"], "900201");
}

#[tokio::test]
async fn the_station_of_a_direction_is_the_one_nearest_to_the_origin() {
    let started = start().await;
    let request = request_with_origin("Richmond", "South");
    let (status, answer) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["origin"]["name"], "Richmond");
    assert_eq!(
        answer["destination"],
        json!({"name": "South", "address": ""})
    );
    assert_eq!(answer["targets"].as_array().unwrap().len(), 1);
    assert_eq!(answer["targets"][0]["stop"], json!(["Richmond"]));
    assert_eq!(answer["targets"][0]["stopIds"], json!(["904602"]));
    assert_eq!(line_ids(&answer, 0), ["Orange-S", "Red-S"]);
    // The origin is searched for, and the direction is not.
    assert_eq!(started.asked(), (1, 2));
    assert_eq!(
        started.places_asked.lock().unwrap()[0]["textQuery"],
        "Richmond"
    );
    // The ways start at the origin.
    for asked in started.routes_asked() {
        assert_eq!(asked["origin"], json!({"location": lat_lng(RICHMOND)}));
    }
}

#[tokio::test]
async fn a_direction_without_a_train_near_the_start_finds_nothing() {
    let started = start().await;
    let reason = "no station near the start has trains in that direction";
    let not_found = StatusCode::NOT_FOUND;

    // The timetable calls no train at 19th Street eastbound.
    assert_error(&started, request_for("East"), not_found, reason).await;
    // The northbound trains end at Richmond.
    let from_richmond = request_with_origin("Richmond", "North");
    assert_error(&started, from_richmond, not_found, reason).await;
    assert_eq!(started.asked(), (1, 0));

    // A station more than 2 km from the start is not taken.  The places
    // lie east of platform 900202, 1,978 m and 2,040 m from it.
    let from = |longitude: f64| {
        json!({
            "from": {"latitude": 37.80806, "longitude": longitude},
            "destination": "South",
        })
    };
    let (status, answer) = post_setup(started.server, from(-122.2462)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["targets"][0]["stopIds"], json!(["900202"]));
    assert_error(&started, from(-122.2455), not_found, reason).await;
    // The routing service is asked only for a station that is found.
    assert_eq!(started.asked(), (1, 2));
}

#[tokio::test]
async fn a_line_of_a_direction_has_the_colour_that_the_server_keeps() {
    let started = start().await;
    let (status, _) = post_setup(started.server, request_for("Richmond")).await;
    assert_eq!(status, StatusCode::OK);

    // The routing service gave the colours of the two lines to Richmond.
    // The Yellow line has the timetable's colour.
    let (status, answer) = post_setup(started.server, request_for("North")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["targets"][0]["lines"],
        json!({
            "Orange-N": {"colour": "#f29130"},
            "Red-N": {"colour": "#f20000"},
            "Yellow-N": {"colour": "#ffff33"},
        })
    );
}

#[tokio::test]
async fn a_direction_tells_the_problems_of_the_timetables_as_a_destination_does() {
    // AC Transit's timetable has ended, and no target comes from it.
    let started = start_with("BA=BART,AC", &["BA", "AC"], || IN_LATE_DECEMBER, None).await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer["warnings"], json!([]));

    let started = start_with("BA=BART,AC", &["BA"], || IN_OCTOBER, None).await;
    let (status, answer) = post_setup(started.server, request_for("South")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        answer["warnings"],
        json!(["no timetable of AC has been fetched"])
    );

    // Without any timetable the direction finds nothing to ask.
    let started = start_with("BA=BART,AC", &[], || IN_OCTOBER, None).await;
    assert_error(
        &started,
        request_for("South"),
        StatusCode::SERVICE_UNAVAILABLE,
        "this server has fetched no timetable yet",
    )
    .await;
}

#[test]
fn the_targets_of_a_direction_are_in_the_order_of_their_stations_from_the_start() {
    let bart = Timetable::from_zip(&bart().zip()).unwrap();
    let at_lake_merritt = Timetable::from_zip(&bart_at_lake_merritt().zip()).unwrap();
    let agencies = [
        Agency {
            code: "BA",
            via: Some("BART"),
            timetable: &bart,
        },
        Agency {
            code: "LM",
            via: None,
            timetable: &at_lake_merritt,
        },
    ];
    // A place 300 m north of Lake Merritt.  The nearest platform of the
    // first timetable is at 12th Street, 620 m away.
    let start = place((37.8, -122.266));
    let trains = trains_toward(Direction::North, start, &agencies);
    let found = targets_toward(Direction::North, &trains, &[], &LineColours::default());

    let seen: Vec<(&str, &str, &str)> = found
        .iter()
        .map(|target| {
            (
                target.agency.as_str(),
                target.stop_id.as_str(),
                target.via.as_str(),
            )
        })
        .collect();
    // The two targets of Lake Merritt keep the order of the timetable.
    // An agency without a word of its own has the word `train`.
    assert_eq!(
        seen,
        [
            ("LM", "902101", "train"),
            ("LM", "902102", "train"),
            ("BA", "900101", "BART"),
        ]
    );
    assert!(found.iter().all(|target| target.destination == "North"));
    assert!(found.iter().all(|target| target.seconds_to_platform == 0));
    assert!(found.iter().all(|target| target.walk_seconds.is_none()));
    assert_eq!(found[0].stop, ["Lake Merritt"]);
    assert_eq!(found[0].entrance, place((37.797296, -122.265287)));
}

#[test]
fn a_target_of_a_direction_takes_the_entrance_from_the_answer_for_its_own_trains() {
    let bart = Timetable::from_zip(&bart().zip()).unwrap();
    let at_lake_merritt = Timetable::from_zip(&bart_at_lake_merritt().zip()).unwrap();
    let agencies = [
        Agency {
            code: "BA",
            via: Some("BART"),
            timetable: &bart,
        },
        Agency {
            code: "LM",
            via: None,
            timetable: &at_lake_merritt,
        },
    ];
    // A place 300 m north of Lake Merritt: two targets there, and one at
    // 12th Street.
    let start = place((37.8, -122.266));
    let trains = trains_toward(Direction::North, start, &agencies);

    let lake_merritt = (37.7973, -122.2652);
    let ride = |line: &str, from: (f64, f64), to: (f64, f64), seconds_to_platform: u32| Ride {
        agency: "Bay Area Rapid Transit".to_string(),
        line: line.to_string(),
        vehicle: "SUBWAY".to_string(),
        from: place(from),
        to: place(to),
        entrance: Some(Entrance {
            place: place(ENTRANCE_AS_GIVEN),
            seconds_to_platform,
        }),
        seconds_from_last_stop: Some(0),
        walk_to_ride: Some(WalkToRide {
            seconds: 300,
            metres: Some(350),
        }),
    };
    let answers = [
        Ways::default(),
        // The Orange line toward 12th Street leaves the second platform.
        // The ride before it is of another agency.
        Ways {
            leaving_later: vec![
                Ride {
                    agency: "A Shuttle Company".to_string(),
                    ..ride("Orange-N", lake_merritt, STATION_12TH, 55)
                },
                ride("Orange-N", lake_merritt, STATION_12TH, 89),
            ],
            ..Ways::default()
        },
        // The first timetable has no Blue line.
        Ways {
            leaving_now: vec![
                ride("Blue-N", lake_merritt, (37.7748, -122.2241), 89),
                ride("Orange-N", STATION_12TH, STATION_19TH, 137),
            ],
            ..Ways::default()
        },
    ];
    let found = targets_toward(Direction::North, &trains, &answers, &LineColours::default());

    // The platform, the entrance, the time to the platform and the walk.
    let seen: Vec<_> = found
        .iter()
        .map(|target| {
            (
                target.stop_id.as_str(),
                target.entrance,
                target.seconds_to_platform,
                target.walk_seconds,
                target.walk_metres,
            )
        })
        .collect();
    assert_eq!(
        seen,
        [
            ("902101", place((37.797296, -122.265287)), 0, None, None),
            ("902102", place(ENTRANCE), 89, Some(300), Some(350)),
            ("900101", place(ENTRANCE), 137, Some(300), Some(350)),
        ]
    );
}

#[test]
fn a_target_of_one_platform_has_its_name_and_one_of_several_the_name_of_the_station() {
    let at_san_francisco = place((37.7764, -122.3949));
    let southbound = |files: common::Files| {
        let timetable = Timetable::from_zip(&files.zip()).unwrap();
        let agencies = [Agency {
            code: "CT",
            via: Some("Caltrain"),
            timetable: &timetable,
        }];
        let trains = trains_toward(Direction::South, at_san_francisco, &agencies);
        let mut found = targets_toward(Direction::South, &trains, &[], &LineColours::default());
        assert_eq!(found.len(), 1);
        found.remove(0)
    };

    let target = southbound(caltrain());
    assert_eq!(target.stop_ids, ["70012"]);
    assert_eq!(
        target.stop,
        stop_rows("San Francisco Caltrain Station Southbound")
    );

    // The Express leaves from the other platform of the station.
    let target = southbound(
        caltrain()
            .with(
                "trips.txt",
                "route_id,service_id,trip_id,direction_id\n\
                 Local Weekday,weekday,local-south,1\n\
                 Express,weekday,express-south,1\n",
            )
            .with(
                "stop_times.txt",
                "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
                 local-south,08:00:00,08:00:00,70012,1\n\
                 local-south,08:05:00,08:05:00,70022,2\n\
                 local-south,08:17:00,08:17:00,70042,3\n\
                 express-south,08:30:00,08:30:00,70011,1\n\
                 express-south,08:35:00,08:35:00,70022,2\n\
                 express-south,08:45:00,08:45:00,70042,3\n",
            ),
    );
    assert_eq!(target.stop_ids, ["70011", "70012"]);
    assert_eq!(target.stop, stop_rows("San Francisco Caltrain Station"));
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
    assert_eq!(started.asked(), (1, 2));
}

#[tokio::test]
async fn an_origin_of_200_bytes_is_taken() {
    let started = start().await;
    // The spaces around the words do not count.
    let origin = format!("  {}\n", "é".repeat(100));
    let request = request_with_origin(&origin, "Jack London Square");
    let (status, _) = post_setup(started.server, request).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (2, 2));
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
    assert_eq!(started.asked(), (2, 2));
}

#[tokio::test]
async fn the_ways_of_the_two_times_are_asked_for_at_the_same_time() {
    let started = start().await;
    // The stand-in answers each of these requests only when the other
    // has arrived.
    let (status, _) = post_setup(started.server, request_to(48.0)).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(started.asked(), (0, 2));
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
    let transit_error = match transit
        .ways(place(FROM), place(JACK_LONDON), NEXT_NOON)
        .await
    {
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
fn a_line_of_one_agency_is_not_taken_for_the_line_of_another_with_the_same_id() {
    // A second agency whose timetable has the same stops and the same line
    // ids, with a colour of its own for line 12.
    let other_files = ac_transit()
        .with(
            "agency.txt",
            "agency_id,agency_name,agency_url,agency_timezone\n\
             OT,Other Transit,https://other.example/,America/Los_Angeles\n",
        )
        .with(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             12,OT,12,,3,FF0000\n\
             72,OT,72,,3,\n",
        );
    let other = Timetable::from_zip(&other_files.zip()).unwrap();
    let ac = Timetable::from_zip(&ac_transit().zip()).unwrap();
    let ride = |agency: &str, line: &str, to: (f64, f64)| Ride {
        agency: agency.to_string(),
        line: line.to_string(),
        vehicle: "BUS".to_string(),
        from: place(STOP_50958),
        to: place(to),
        entrance: None,
        seconds_from_last_stop: Some(0),
        walk_to_ride: None,
    };
    let agencies = [
        Agency {
            code: "OT",
            via: None,
            timetable: &other,
        },
        Agency {
            code: "AC",
            via: None,
            timetable: &ac,
        },
    ];
    // Each agency has a ride on both lines.  The routing service names a
    // colour for the first ride of each.
    let rides = [
        ride("Other Transit", "12", STOP_50292),
        ride("AC TRANSIT", "72", STOP_57080),
        ride("Other Transit", "72", STOP_57080),
        ride("AC TRANSIT", "12", STOP_50292),
    ];
    let seen = [
        ride_colour("Other Transit", "12", STOP_50958, STOP_50292, "#00ff00"),
        ride_colour("AC TRANSIT", "72", STOP_50958, STOP_57080, "#0000ff"),
    ];
    let colours = colours_in_answer(&seen, &agencies);
    let targets = targets(&[&rides], &agencies, "Work", &colours);
    let lines = |target: usize| -> Vec<(&str, &str)> {
        let lines = targets[target].lines.iter();
        lines
            .map(|line| (line.id.as_str(), line.colour.as_str()))
            .collect()
    };

    // Each colour is that of the line of its own agency.  The other line
    // has the colour of that agency's timetable, or none.
    assert_eq!(targets.len(), 2);
    assert_eq!(targets[0].agency, "OT");
    assert_eq!(lines(0), [("12", "#00ff00"), ("72", "#9e9e9e")]);
    // The first ride of this agency is on line 72.  Its line 12 comes after
    // it.
    assert_eq!(targets[1].agency, "AC");
    assert_eq!(lines(1), [("72", "#0000ff"), ("12", "#2b589c")]);
}

/// The colour `colour` for the line of a ride from `from` to `to`, as the
/// routing service names the agency and the line.
fn ride_colour(
    agency: &str,
    line: &str,
    from: (f64, f64),
    to: (f64, f64),
    colour: &str,
) -> RideColour {
    RideColour {
        agency: agency.to_string(),
        line: line.to_string(),
        from: place(from),
        to: place(to),
        colour: colour.to_string(),
    }
}

/// A ride by bus on `line` that ends with a walk of `walk` seconds.
fn bus(line: &str, from: (f64, f64), to: (f64, f64), walk: u32) -> Ride {
    Ride {
        agency: "AC Transit".to_string(),
        line: line.to_string(),
        vehicle: "BUS".to_string(),
        from: place(from),
        to: place(to),
        entrance: None,
        seconds_from_last_stop: Some(walk),
        walk_to_ride: None,
    }
}

/// The targets for `rides` with the timetable `files` of AC Transit, when
/// the routing service gives the colours `seen`, each for the ride on the
/// line of that name: the stop of each target, and its lines with their
/// colours in their order.
fn bus_targets(
    files: &common::Files,
    rides: &[Ride],
    seen: &[(&str, &str)],
) -> Vec<(String, Vec<(String, String)>)> {
    let timetable = Timetable::from_zip(&files.zip()).unwrap();
    let agencies = [Agency {
        code: "AC",
        via: None,
        timetable: &timetable,
    }];
    let seen: Vec<RideColour> = seen
        .iter()
        .map(|(line, colour)| {
            let ride = rides.iter().find(|ride| ride.line == *line).unwrap();
            RideColour {
                agency: ride.agency.clone(),
                line: ride.line.clone(),
                from: ride.from,
                to: ride.to,
                colour: colour.to_string(),
            }
        })
        .collect();
    let colours = colours_in_answer(&seen, &agencies);
    targets(&[rides], &agencies, "Work", &colours)
        .into_iter()
        .map(|target| {
            let lines = target.lines.into_iter();
            (
                target.stop_id,
                lines.map(|line| (line.id, line.colour)).collect(),
            )
        })
        .collect()
}

fn line(id: &str, colour: &str) -> (String, String) {
    (id.to_string(), colour.to_string())
}

#[test]
fn a_line_has_its_colour_at_each_stop() {
    // Line 12 starts at 19th Street and line 72 at 17th Street, where line
    // 12 calls as well.
    let rides = [
        bus("12", STOP_54700, STOP_50292, 0),
        bus("72", STOP_50958, STOP_57080, 0),
    ];

    assert_eq!(
        bus_targets(&ac_transit(), &rides, &[("12", "#87d2df")]),
        [
            ("54700".to_string(), vec![line("12", "#87d2df")]),
            (
                "50958".to_string(),
                vec![line("12", "#87d2df"), line("72", "#9e9e9e")]
            ),
        ]
    );
}

#[test]
fn a_line_that_the_timetable_brings_back_keeps_the_colour_of_its_way() {
    let rides = |walk: u32| {
        [
            bus("72", STOP_50958, STOP_55222, walk),
            bus("12", STOP_50958, STOP_57080, 0),
        ]
    };
    let seen = [("72", "#249870")];

    // The way on line 72 is kept, and its line comes first.
    assert_eq!(
        bus_targets(&ac_transit(), &rides(420), &seen),
        [(
            "50958".to_string(),
            vec![line("72", "#249870"), line("12", "#2b589c")]
        )]
    );
    // The way is left out for its walk.  Line 72 goes on to Broadway & 3rd
    // St, where the ride on line 12 ends, so the timetable has it for the
    // target.  It comes after the line of the ride.
    assert_eq!(
        bus_targets(&ac_transit(), &rides(421), &seen),
        [(
            "50958".to_string(),
            vec![line("12", "#2b589c"), line("72", "#249870")]
        )]
    );
}

#[test]
fn a_stop_whose_only_way_is_left_out_is_no_target() {
    let rides = |walk: u32| {
        [
            bus("12", STOP_54700, STOP_50292, 0),
            bus("72", STOP_59567, STOP_55222, walk),
        ]
    };
    let stops = |walk: u32| -> Vec<String> {
        let targets = bus_targets(&ac_transit(), &rides(walk), &[]);
        targets.into_iter().map(|(stop, _)| stop).collect()
    };

    assert_eq!(stops(420), ["54700", "59567"]);
    assert_eq!(stops(421), ["54700"]);
}

#[test]
fn a_colour_close_to_black_is_not_used() {
    // The dial draws a line's box on black.
    for (of_timetable, of_service, expected) in [
        ("000000", None, "#9e9e9e"),
        ("3F3F3F", None, "#9e9e9e"),
        ("3F3F40", None, "#3f3f40"),
        ("003F40", None, "#003f40"),
        ("400000", None, "#400000"),
        // The routing service's colour comes first when it can be shown.
        ("2B589C", Some("#87d2df"), "#87d2df"),
        ("2B589C", Some("#101010"), "#2b589c"),
        ("000000", Some("#101010"), "#9e9e9e"),
    ] {
        let routes = format!(
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             12,AC,12,,3,{of_timetable}\n\
             72,AC,72,,3,\n"
        );
        let files = ac_transit().with("routes.txt", &routes);
        let rides = [bus("12", STOP_50958, STOP_50292, 0)];
        let seen: Vec<(&str, &str)> = of_service
            .map(|colour| ("12", colour))
            .into_iter()
            .collect();

        assert_eq!(
            bus_targets(&files, &rides, &seen),
            [("50958".to_string(), vec![line("12", expected)])],
            "{of_timetable} {of_service:?}"
        );
    }
}

#[test]
fn the_lines_that_the_timetable_adds_are_in_its_order() {
    let timetable = Timetable::from_zip(&bart().zip()).unwrap();
    let agencies = [Agency {
        code: "BA",
        via: Some("BART"),
        timetable: &timetable,
    }];
    let rides = [Ride {
        agency: "Bay Area Rapid Transit".to_string(),
        line: "Yellow-S".to_string(),
        vehicle: "SUBWAY".to_string(),
        from: place(STATION_19TH),
        to: place((37.8035, -122.2716)),
        entrance: None,
        seconds_from_last_stop: Some(0),
        walk_to_ride: None,
    }];
    let targets = targets(&[&rides], &agencies, "Work", &LineColours::default());
    let ids: Vec<&str> = targets[0]
        .lines
        .iter()
        .map(|line| line.id.as_str())
        .collect();

    // The line of the ride, then the other lines toward 12th Street as
    // `routes.txt` lists them.
    assert_eq!(targets.len(), 1);
    assert_eq!(ids, ["Yellow-S", "Orange-S", "Red-S"]);
}

#[test]
fn the_colours_of_an_answer_are_those_of_the_lines_of_the_timetables() {
    // Two lines of this timetable have the name 72.  One runs toward the
    // south and the other toward the north.
    let files = ac_transit()
        .with(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             12,AC,12,,3,2B589C\n\
             72,AC,72,,3,\n\
             72-owl,AC,72,,3,\n",
        )
        .with(
            "trips.txt",
            "route_id,service_id,trip_id,direction_id\n\
             12,weekday,12-south,1\n\
             12,weekday,12-north,0\n\
             72,weekday,72-south,1\n\
             72-owl,weekday,72-north,0\n",
        );
    let ac = Timetable::from_zip(&files.zip()).unwrap();
    let bart = Timetable::from_zip(&bart().zip()).unwrap();
    let agencies = [
        Agency {
            code: "AC",
            via: None,
            timetable: &ac,
        },
        Agency {
            code: "BA",
            via: Some("BART"),
            timetable: &bart,
        },
    ];
    let seen = [
        ride_colour("AC Transit", "72", STOP_50958, STOP_57080, "#249870"),
        // The first colour of a line is taken.
        ride_colour("AC Transit", "72", STOP_50958, STOP_55222, "#aa3366"),
        // This ride goes toward the north, so it is on the other line of
        // that name.
        ride_colour("AC Transit", "72", STOP_59393, STOP_53335, "#bb4477"),
        ride_colour(
            "Bay Area Rapid Transit",
            "Red-N",
            STATION_19TH,
            RICHMOND,
            "#f20000",
        ),
        // An agency without a timetable here, a line that the agency's
        // timetable does not have, a line of the other agency, and a ride
        // that starts far from every stop of its line.
        ride_colour("A Shuttle Company", "12", STOP_50958, STOP_57080, "#111111"),
        ride_colour("AC Transit", "99", STOP_50958, STOP_57080, "#222222"),
        ride_colour(
            "Bay Area Rapid Transit",
            "12",
            STOP_50958,
            STOP_57080,
            "#333333",
        ),
        ride_colour("AC Transit", "12", RICHMOND, STOP_57080, "#444444"),
    ];

    let mut expected = LineColours::default();
    expected.set("AC", "72", "#249870");
    expected.set("AC", "72-owl", "#bb4477");
    expected.set("BA", "Red-N", "#f20000");
    assert_eq!(colours_in_answer(&seen, &agencies), expected);
}

/// The point that the Routes API gives for the station MacArthur.
const STATION_MACARTHUR: (f64, f64) = (37.8288, -122.2671);

/// A point at the station 12th Street / Oakland City Center.
const STATION_12TH: (f64, f64) = (37.8035, -122.2716);

/// Gate G of the Ferry Building in San Francisco, and three ferry
/// terminals.
const GATE_G: (f64, f64) = (37.79439, -122.39093);
const OAKLAND_FERRY: (f64, f64) = (37.79509, -122.27976);
const RICHMOND_FERRY: (f64, f64) = (37.90951, -122.35925);
const VALLEJO_FERRY: (f64, f64) = (38.10012, -122.26263);

/// A ride on `line` of `agency` that ends at its last stop.
fn ride_on(agency: &str, line: &str, vehicle: &str, from: (f64, f64), to: (f64, f64)) -> Ride {
    Ride {
        agency: agency.to_string(),
        line: line.to_string(),
        vehicle: vehicle.to_string(),
        from: place(from),
        to: place(to),
        entrance: None,
        seconds_from_last_stop: Some(0),
        walk_to_ride: None,
    }
}

/// What a test reads of a target: its name, its first stop, its stops and
/// its lines, in their order.
type StationTarget = (Vec<String>, String, Vec<String>, Vec<String>);

/// The targets for `rides` with the timetable `files` of the agency `code`.
fn station_targets(files: &common::Files, code: &str, rides: &[Ride]) -> Vec<StationTarget> {
    let timetable = Timetable::from_zip(&files.zip()).unwrap();
    let agencies = [Agency {
        code,
        via: None,
        timetable: &timetable,
    }];
    targets(&[rides], &agencies, "Work", &LineColours::default())
        .into_iter()
        .map(|target| {
            let lines = target.lines.into_iter().map(|line| line.id).collect();
            (target.stop, target.stop_id, target.stop_ids, lines)
        })
        .collect()
}

fn texts(texts: &[&str]) -> Vec<String> {
    texts.iter().map(|text| text.to_string()).collect()
}

#[test]
fn the_platforms_of_a_station_that_serve_the_destination_are_one_target() {
    const BART: &str = "Bay Area Rapid Transit";
    // From 19th Street the Yellow line leaves for MacArthur from platform
    // 3, and the Red and the Orange line leave from platform 1.
    let yellow = ride_on(BART, "Yellow-N", "SUBWAY", STATION_19TH, STATION_MACARTHUR);
    let red = ride_on(BART, "Red-N", "SUBWAY", STATION_19TH, STATION_MACARTHUR);

    assert_eq!(
        station_targets(&bart(), "BA", &[yellow.clone(), red.clone()]),
        [(
            texts(&["19th Street", "Oakland"]),
            "900203".to_string(),
            texts(&["900203", "900201"]),
            texts(&["Yellow-N", "Red-N", "Orange-N"]),
        )]
    );
    // The stop of the first way comes first.
    assert_eq!(
        station_targets(&bart(), "BA", &[red.clone(), yellow]),
        [(
            texts(&["19th Street", "Oakland"]),
            "900201".to_string(),
            texts(&["900201", "900203"]),
            texts(&["Red-N", "Yellow-N", "Orange-N"]),
        )]
    );
    // The routing service names one line.  The other platform is in the
    // target all the same: the timetable has a line from it to MacArthur.
    assert_eq!(
        station_targets(&bart(), "BA", &[red]),
        [(
            texts(&["19th Street", "Oakland"]),
            "900201".to_string(),
            texts(&["900201", "900203"]),
            texts(&["Red-N", "Orange-N", "Yellow-N"]),
        )]
    );
}

#[test]
fn a_platform_from_which_no_line_goes_on_to_the_destination_is_left_out() {
    // No train goes from platform 2 or 3 of 19th Street to Richmond.
    let ride = ride_on(
        "Bay Area Rapid Transit",
        "Red-N",
        "SUBWAY",
        STATION_19TH,
        RICHMOND,
    );

    assert_eq!(
        station_targets(&bart(), "BA", &[ride]),
        [(
            texts(&["19th Street", "Oakland"]),
            "900201".to_string(),
            texts(&["900201"]),
            texts(&["Red-N", "Orange-N"]),
        )]
    );
}

/// The targets for `rides` with the timetables of BART and AC Transit: the
/// agency of each, its stops and its lines, in their order.
fn targets_of_two_agencies(rides: &[Ride]) -> Vec<(String, Vec<String>, Vec<String>)> {
    let bart = Timetable::from_zip(&bart().zip()).unwrap();
    let ac = Timetable::from_zip(&ac_transit().zip()).unwrap();
    let agencies = [
        Agency {
            code: "BA",
            via: Some("BART"),
            timetable: &bart,
        },
        Agency {
            code: "AC",
            via: None,
            timetable: &ac,
        },
    ];
    targets(&[rides], &agencies, "Work", &LineColours::default())
        .into_iter()
        .map(|target| {
            let lines = target.lines.into_iter().map(|line| line.id).collect();
            (target.agency, target.stop_ids, lines)
        })
        .collect()
}

#[test]
fn the_end_of_a_ride_counts_for_the_targets_of_its_own_agency_alone() {
    const BART: &str = "Bay Area Rapid Transit";
    // One way starts with the train from 19th Street toward the north.
    // Another starts with a bus that ends at Broadway & 12th St, beside the
    // station 12th Street.  The trains toward the south reach that station
    // from platform 900202.  They are not in the target.
    let rides = [
        ride_on(BART, "Red-N", "SUBWAY", STATION_19TH, RICHMOND),
        ride_on("AC TRANSIT", "12", "BUS", STOP_54700, STOP_55222),
    ];
    assert_eq!(
        targets_of_two_agencies(&rides),
        [
            (
                "BA".to_string(),
                texts(&["900201"]),
                texts(&["Red-N", "Orange-N"]),
            ),
            ("AC".to_string(), texts(&["54700"]), texts(&["12"])),
        ]
    );
    // One way starts with the bus of line 12 to Alice St & 2nd St.  Another
    // starts with a train that ends at 12th Street.  Line 72 goes on from
    // the bus stop to Broadway & 12th St and not to Alice St & 2nd St.  It
    // is not in the target.
    let rides = [
        ride_on("AC TRANSIT", "12", "BUS", STOP_50958, STOP_50292),
        ride_on(BART, "Orange-S", "SUBWAY", STATION_19TH, STATION_12TH),
    ];
    assert_eq!(
        targets_of_two_agencies(&rides),
        [
            ("AC".to_string(), texts(&["50958"]), texts(&["12"])),
            (
                "BA".to_string(),
                texts(&["900202"]),
                texts(&["Orange-S", "Red-S", "Yellow-S"]),
            ),
        ]
    );
}

#[test]
fn stops_that_are_no_part_of_a_station_are_a_target_each() {
    const BART: &str = "Bay Area Rapid Transit";
    // The timetable names no station for the platforms of 12th Street.
    let rides = [
        ride_on(BART, "Yellow-N", "SUBWAY", STATION_12TH, STATION_MACARTHUR),
        ride_on(BART, "Red-N", "SUBWAY", STATION_12TH, STATION_MACARTHUR),
    ];
    let name = stop_rows("12th Street / Oakland City Center");

    assert_eq!(
        station_targets(&bart(), "BA", &rides),
        [
            (
                name.clone(),
                "900103".to_string(),
                texts(&["900103"]),
                texts(&["Yellow-N"]),
            ),
            (
                name,
                "900101".to_string(),
                texts(&["900101"]),
                texts(&["Red-N", "Orange-N"]),
            ),
        ]
    );
}

#[test]
fn the_gates_of_a_ferry_terminal_are_one_target_with_the_name_of_the_terminal() {
    const FERRY: &str = "San Francisco Bay Ferry";
    // Line OA leaves for Oakland from Gate G and from Gate E.  Gate F has
    // no boat to Oakland.
    let to_oakland = ride_on(FERRY, "OA", "FERRY", GATE_G, OAKLAND_FERRY);
    assert_eq!(
        station_targets(&bay_ferry(), "SB", &[to_oakland]),
        [(
            texts(&["San Francisco", "Ferry Building"]),
            "72012".to_string(),
            texts(&["72012", "72011"]),
            texts(&["OA"]),
        )]
    );
    // Line RCH leaves for Richmond from Gate E and from Gate F.  The stop
    // that no way starts at comes after the other.
    let to_richmond = ride_on(FERRY, "RCH", "FERRY", GATE_G, RICHMOND_FERRY);
    assert_eq!(
        station_targets(&bay_ferry(), "SB", &[to_richmond]),
        [(
            texts(&["San Francisco", "Ferry Building"]),
            "72013".to_string(),
            texts(&["72013", "72011"]),
            texts(&["RCH"]),
        )]
    );
}

#[test]
fn a_target_with_one_gate_has_the_name_of_the_gate() {
    // Line VJO leaves for Vallejo from Gate E alone.
    let ride = ride_on(
        "San Francisco Bay Ferry",
        "VJO",
        "FERRY",
        GATE_G,
        VALLEJO_FERRY,
    );

    assert_eq!(
        station_targets(&bay_ferry(), "SB", &[ride]),
        [(
            stop_rows("San Francisco Ferry Building Gate E"),
            "72011".to_string(),
            texts(&["72011"]),
            texts(&["VJO"]),
        )]
    );
}

/// AC Transit's part of the Salesforce Transit Center in San Francisco,
/// and two of its stops in Oakland.
const TRANSIT_CENTER: (f64, f64) = (37.7895, -122.3964);
const GRAND_AT_WEBSTER: (f64, f64) = (37.811111, -122.265079);
const ALICE_AT_2ND: (f64, f64) = (37.79442, -122.271546);

#[test]
fn the_bays_of_a_bus_terminal_that_serve_the_destination_are_one_target() {
    const AC: &str = "AC Transit";
    // Line NL leaves for Grand Av & Webster St from Bay 30, and line NX
    // from Bay 20.  Line E leaves from Bay 33 and line FS from the stop
    // without a bay, both for another place.
    let limited = ride_on(AC, "NL", "BUS", TRANSIT_CENTER, GRAND_AT_WEBSTER);
    let express = ride_on(AC, "NX", "BUS", TRANSIT_CENTER, GRAND_AT_WEBSTER);
    assert_eq!(
        station_targets(&transit_center(), "AC", &[express, limited.clone()]),
        [(
            stop_rows("Salesforce Transit Center"),
            "50020".to_string(),
            texts(&["50020", "50030"]),
            texts(&["NX", "NL"]),
        )]
    );
    // The routing service names one line, at an hour when the express bus
    // does not run.  Its bay is in the target all the same.
    assert_eq!(
        station_targets(&transit_center(), "AC", &[limited]),
        [(
            stop_rows("Salesforce Transit Center"),
            "50030".to_string(),
            texts(&["50030", "50020"]),
            texts(&["NL", "NX"]),
        )]
    );
    // The stop that has the name of the terminal alone is a part of it.
    let ride = ride_on(AC, "E", "BUS", TRANSIT_CENTER, ALICE_AT_2ND);
    assert_eq!(
        station_targets(&transit_center(), "AC", &[ride]),
        [(
            stop_rows("Salesforce Transit Center"),
            "50033".to_string(),
            texts(&["50033", "50010"]),
            texts(&["E", "FS"]),
        )]
    );
}

#[test]
fn a_target_with_one_bay_has_the_name_of_the_bay() {
    // Line NL alone goes on to Broadway & 20th St.
    let ride = ride_on(
        "AC Transit",
        "NL",
        "BUS",
        TRANSIT_CENTER,
        (37.809324, -122.267939),
    );

    assert_eq!(
        station_targets(&transit_center(), "AC", &[ride]),
        [(
            stop_rows("Salesforce Transit Center Bay 30"),
            "50030".to_string(),
            texts(&["50030"]),
            texts(&["NL"]),
        )]
    );
}

/// SamTrans's stops at the Serramonte Shopping Center in Daly City, and
/// the Seton Medical Center.
const SERRAMONTE: (f64, f64) = (37.6703, -122.4720);
const SETON: (f64, f64) = (37.679396, -122.474597);

#[test]
fn a_bay_that_a_line_of_the_target_leaves_for_another_place_is_left_out() {
    const SAMTRANS: &str = "SamTrans";
    // To the Seton Medical Center line 121 leaves from stop 332535, line
    // 122 from stop 332537 and line 112 from Bay 4.  Line 122 also calls
    // at 332535, on its way to South San Francisco, and line 121 at 332537
    // on its way to Skyline College.  A request for both stops and both
    // lines would list those buses as well.
    let on_121 = ride_on(SAMTRANS, "121", "BUS", SERRAMONTE, SETON);
    let on_122 = ride_on(SAMTRANS, "122", "BUS", SERRAMONTE, SETON);

    // A stop that is left out is a target of its own when a ride starts
    // at it.  Bay 4 is in the first target alone.
    assert_eq!(
        station_targets(&serramonte(), "SM", &[on_122, on_121.clone()]),
        [
            (
                stop_rows("Serramonte Shopping Ctr"),
                "332537".to_string(),
                texts(&["332537", "332534"]),
                texts(&["122", "112"]),
            ),
            (
                stop_rows("Serramonte Shopping Ctr-Bay 5"),
                "332535".to_string(),
                texts(&["332535"]),
                texts(&["121"]),
            ),
        ]
    );
    assert_eq!(
        station_targets(&serramonte(), "SM", &[on_121]),
        [(
            stop_rows("Serramonte Shopping Ctr"),
            "332535".to_string(),
            texts(&["332535", "332534"]),
            texts(&["121", "112"]),
        )]
    );
}

#[test]
fn a_bay_is_left_out_whichever_of_the_two_stops_the_line_leaves() {
    const SAMTRANS: &str = "SamTrans";
    // Without the trip of line 122 to South San Francisco, line 121 alone
    // leaves a stop for another place: stop 332537, on its way to Skyline
    // College.  No line does so at stop 332535.
    let files = serramonte().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         112-north,9:00:00,9:00:00,332534,1\n\
         112-north,9:06:00,9:06:00,332209,2\n\
         121-north,9:00:00,9:00:00,335639,1\n\
         121-north,9:15:00,9:15:00,332535,2\n\
         121-north,9:21:00,9:21:00,332209,3\n\
         121-south,9:00:00,9:00:00,332209,1\n\
         121-south,9:06:00,9:06:00,332537,2\n\
         121-south,9:21:00,9:21:00,335639,3\n\
         122-north,9:00:00,9:00:00,334620,1\n\
         122-north,9:12:00,9:12:00,332537,2\n\
         122-north,9:18:00,9:18:00,332209,3\n",
    );

    // The target of line 121 would list its buses to Skyline College at
    // stop 332537, whichever of the two stops the target starts with.
    let on_121 = ride_on(SAMTRANS, "121", "BUS", SERRAMONTE, SETON);
    assert_eq!(
        station_targets(&files, "SM", &[on_121]),
        [(
            stop_rows("Serramonte Shopping Ctr"),
            "332535".to_string(),
            texts(&["332535", "332534"]),
            texts(&["121", "112"]),
        )]
    );
    let on_122 = ride_on(SAMTRANS, "122", "BUS", SERRAMONTE, SETON);
    assert_eq!(
        station_targets(&files, "SM", &[on_122]),
        [(
            stop_rows("Serramonte Shopping Ctr"),
            "332537".to_string(),
            texts(&["332537", "332534"]),
            texts(&["122", "112"]),
        )]
    );
}

#[test]
fn the_word_for_the_transit_comes_from_the_setting_or_the_vehicle() {
    let timetable = Timetable::from_zip(&bart().zip()).unwrap();
    let ride = |vehicle: &str| Ride {
        agency: "Bay Area Rapid Transit".to_string(),
        line: "Orange-N".to_string(),
        vehicle: vehicle.to_string(),
        from: place(STATION_19TH),
        to: place(RICHMOND),
        entrance: None,
        seconds_from_last_stop: Some(0),
        walk_to_ride: None,
    };
    let via = |word: Option<&str>, vehicle: &str| {
        let agency = Agency {
            code: "BA",
            via: word,
            timetable: &timetable,
        };
        let targets = targets(
            &[&[ride(vehicle)]],
            &[agency],
            "Richmond",
            &LineColours::default(),
        );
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
