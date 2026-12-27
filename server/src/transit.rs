//! Asks a routing service for the ways to a place by public transit.

use std::fmt;
use std::time::Duration;

use serde::{Deserialize, Serialize};

use crate::colours::checked_colour;
use crate::walk::Place;

/// A client waits for the answer while the routes are asked for, so a slow
/// service is given up on.
const ROUTE_TIMEOUT: Duration = Duration::from_secs(10);

/// What the answer has to hold: for each step its kind, its time and its
/// start, the words of its instruction, and the details of a ride.
const FIELD_MASK: &str = "routes.legs.steps.travelMode,\
    routes.legs.steps.staticDuration,\
    routes.legs.steps.startLocation,\
    routes.legs.steps.navigationInstruction,\
    routes.legs.steps.transitDetails";

/// The longest time from an entrance to a platform that is taken as one.
const MAX_SECONDS_TO_PLATFORM: u32 = 3600;

/// The first ride of one way to the destination: the line, and where the
/// user gets on and off.
#[derive(Clone, Debug, PartialEq)]
pub struct Ride {
    /// The agency's name, as the routing service writes it.
    pub agency: String,
    /// The line's short name, such as `12` or `Red-N`.  For a line without
    /// one it is the long name.
    pub line: String,
    /// The kind of vehicle, as the Routes API names it: `BUS`, `SUBWAY`,
    /// `FERRY` and so on.
    pub vehicle: String,
    /// Where the user gets on.  For a station it is one point for all
    /// platforms.
    pub from: Place,
    /// Where the user gets off this line.
    pub to: Place,
    /// The station's entrance, when the walk to the stop ends with a way
    /// through a station.
    pub entrance: Option<Entrance>,
    /// The time on foot at the end of the way, from its last stop to the
    /// destination.  `None` when the service gives a step there without a
    /// time that can be read.
    pub seconds_from_last_stop: Option<u32>,
}

/// Where the walk on the street ends at a station.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Entrance {
    pub place: Place,
    /// The time from the entrance to the platform.
    pub seconds_to_platform: u32,
}

/// The colour that the routing service gives the line of one ride.
#[derive(Clone, Debug, PartialEq)]
pub struct RideColour {
    /// The agency's name, as the routing service writes it.
    pub agency: String,
    /// The line's name, as in `Ride::line`.
    pub line: String,
    /// Where the ride starts.
    pub from: Place,
    /// Where the ride ends.
    pub to: Place,
    /// `#rrggbb`.
    pub colour: String,
}

/// What the setup takes from the ways of one answer.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Ways {
    /// The first ride of each way, the service's first choice first.  A way
    /// that is a walk only has none.
    pub rides: Vec<Ride>,
    /// The colour of each ride's line, in the order of the answer: of the
    /// first ride of a way and of the rides after a change.  A line that
    /// several ways ride is here several times.
    pub colours: Vec<RideColour>,
}

/// The routing service: Google's Routes API, or a stand-in with the same
/// call.
// Not `Debug`: the key must not be printed.
#[derive(Clone)]
pub struct TransitSource {
    client: reqwest::Client,
    url: String,
    key: String,
}

#[derive(Debug)]
pub enum TransitError {
    /// The request failed or timed out.
    Request(reqwest::Error),
    /// The service answered with a status other than success.
    Status(reqwest::StatusCode),
    /// The body is not an answer of the Routes API.
    Decode(String),
}

impl fmt::Display for TransitError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            TransitError::Request(error) => {
                write!(f, "request failed: {error}")?;
                // reqwest's own message does not say why; its sources do.
                let mut source = std::error::Error::source(error);
                while let Some(cause) = source {
                    write!(f, ": {cause}")?;
                    source = cause.source();
                }
                Ok(())
            }
            TransitError::Status(status) => write!(f, "the routing service answered {status}"),
            TransitError::Decode(reason) => write!(f, "not an answer of the Routes API: {reason}"),
        }
    }
}

impl std::error::Error for TransitError {}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RouteRequest {
    origin: Waypoint,
    destination: Waypoint,
    travel_mode: &'static str,
    /// Each other way can start at another stop or with another line.
    compute_alternative_routes: bool,
    /// The entrance of a station is found by the words of an instruction.
    language_code: &'static str,
}

#[derive(Serialize)]
struct Waypoint {
    location: Location,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct Location {
    lat_lng: Place,
}

impl From<Place> for Waypoint {
    fn from(place: Place) -> Self {
        Waypoint {
            location: Location { lat_lng: place },
        }
    }
}

#[derive(Deserialize)]
struct RouteAnswer {
    /// The API leaves the field out when it finds no route.
    #[serde(default)]
    routes: Vec<Route>,
}

#[derive(Deserialize)]
struct Route {
    #[serde(default)]
    legs: Vec<Leg>,
}

#[derive(Deserialize)]
struct Leg {
    #[serde(default)]
    steps: Vec<Step>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Step {
    #[serde(default)]
    travel_mode: String,
    /// Seconds with the unit, as in `130s`.
    #[serde(default)]
    static_duration: String,
    start_location: Option<Location>,
    navigation_instruction: Option<Instruction>,
    transit_details: Option<TransitDetails>,
}

#[derive(Deserialize)]
struct Instruction {
    #[serde(default)]
    instructions: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct TransitDetails {
    stop_details: StopDetails,
    transit_line: TransitLine,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct StopDetails {
    departure_stop: AnswerStop,
    arrival_stop: AnswerStop,
}

#[derive(Deserialize)]
struct AnswerStop {
    location: Location,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct TransitLine {
    #[serde(default)]
    agencies: Vec<AnswerAgency>,
    #[serde(default)]
    name_short: String,
    /// The long name.  Some lines have no short one.
    #[serde(default)]
    name: String,
    #[serde(default)]
    color: String,
    #[serde(default)]
    vehicle: Vehicle,
}

impl TransitLine {
    /// The name of the line's first agency.
    fn agency(&self) -> &str {
        self.agencies
            .first()
            .map_or("", |agency| agency.name.as_str())
    }

    /// The short name, or the long one for a line without it.
    fn line(&self) -> &str {
        if self.name_short.is_empty() {
            &self.name
        } else {
            &self.name_short
        }
    }
}

#[derive(Deserialize)]
struct AnswerAgency {
    #[serde(default)]
    name: String,
}

#[derive(Default, Deserialize)]
struct Vehicle {
    #[serde(default, rename = "type")]
    kind: String,
}

/// The whole seconds of a time that the API writes as `130s`.
fn seconds(duration: &str) -> Option<u32> {
    duration
        .strip_suffix('s')
        .and_then(|seconds| seconds.parse::<f64>().ok())
        .filter(|seconds| seconds.is_finite() && (0.0..=f64::from(u32::MAX)).contains(seconds))
        .map(|seconds| seconds.round() as u32)
}

/// The first ride of a route.  `None` for a route that is a walk only.
/// The colour of each ride's line is added to `colours`.
fn first_ride(route: Route, colours: &mut Vec<RideColour>) -> Result<Option<Ride>, TransitError> {
    // The step before the ride, when it is a walk.
    let mut walk_before: Option<Step> = None;
    let mut first: Option<Ride> = None;
    for step in route.legs.into_iter().flat_map(|leg| leg.steps) {
        if let Some(details) = &step.transit_details {
            let line = &details.transit_line;
            colours.extend(checked_colour(&line.color).map(|colour| RideColour {
                agency: line.agency().to_string(),
                line: line.line().to_string(),
                from: details.stop_details.departure_stop.location.lat_lng,
                to: details.stop_details.arrival_stop.location.lat_lng,
                colour,
            }));
        }
        if let Some(ride) = &mut first {
            // A later ride begins the count again: the walk to it is a
            // change, not the end of the way.
            ride.seconds_from_last_stop = if step.transit_details.is_some() {
                Some(0)
            } else {
                ride.seconds_from_last_stop
                    .zip(seconds(&step.static_duration))
                    .map(|(sum, step)| sum.saturating_add(step))
            };
            continue;
        }
        let Some(details) = step.transit_details else {
            walk_before = (step.travel_mode == "WALK").then_some(step);
            continue;
        };
        let from = details.stop_details.departure_stop.location.lat_lng;
        let to = details.stop_details.arrival_stop.location.lat_lng;
        if !from.is_valid() || !to.is_valid() {
            return Err(TransitError::Decode(
                "a stop's position is out of range".to_string(),
            ));
        }
        // The Routes API ends the walk to a station with a step such as
        // "Take entrance B4".  It begins at the entrance and takes the time
        // to the platform.  The walk to a stop on the street has no such
        // step; it can name a street with the word in it.
        let entrance = walk_before.take().and_then(|walk| {
            let instruction = walk.navigation_instruction?.instructions;
            let place = walk.start_location?.lat_lng;
            let instruction = instruction.trim_start().to_ascii_lowercase();
            if !instruction.starts_with("take entrance") || !place.is_valid() {
                return None;
            }
            let seconds_to_platform = seconds(&walk.static_duration)
                .filter(|seconds| *seconds <= MAX_SECONDS_TO_PLATFORM)?;
            Some(Entrance {
                place,
                seconds_to_platform,
            })
        });
        let line = details.transit_line;
        first = Some(Ride {
            agency: line.agency().to_string(),
            line: line.line().to_string(),
            vehicle: line.vehicle.kind,
            from,
            to,
            entrance,
            seconds_from_last_stop: Some(0),
        });
    }
    Ok(first)
}

impl TransitSource {
    /// `url` is the address of the Routes API's call for routes, and `key`
    /// is the key that the service asks for.
    pub fn new(url: String, key: String) -> Result<Self, String> {
        match reqwest::Url::parse(&url) {
            Ok(url) if matches!(url.scheme(), "http" | "https") => {}
            Ok(_) => {
                return Err("the routing address is not an http or https address".to_string());
            }
            Err(error) => return Err(format!("the routing address is not valid: {error}")),
        }
        if key.is_empty() || key.chars().any(|c| c.is_whitespace() || c.is_control()) {
            return Err("the key is empty or holds a space or a line break".to_string());
        }
        // A proxy variable in the environment or a redirect of the service
        // must not change where the places and the key go.
        let client = reqwest::Client::builder()
            .no_proxy()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(ROUTE_TIMEOUT)
            .user_agent(concat!("departsync-server/", env!("CARGO_PKG_VERSION")))
            .build()
            .map_err(|error| format!("cannot set up the HTTP client: {error}"))?;
        Ok(Self { client, url, key })
    }

    /// Asks for the ways from `from` to `to` by public transit that leave
    /// now, and returns the first ride of each and the colours of the
    /// lines that they ride.
    pub async fn ways(&self, from: Place, to: Place) -> Result<Ways, TransitError> {
        let request = RouteRequest {
            origin: from.into(),
            destination: to.into(),
            travel_mode: "TRANSIT",
            compute_alternative_routes: true,
            language_code: "en",
        };
        let response = self
            .client
            .post(&self.url)
            .header("X-Goog-Api-Key", &self.key)
            // Without this header the service answers with an error.
            .header("X-Goog-FieldMask", FIELD_MASK)
            .json(&request)
            .send()
            .await
            .map_err(|error| TransitError::Request(error.without_url()))?;
        if !response.status().is_success() {
            return Err(TransitError::Status(response.status()));
        }
        let answer: RouteAnswer = response
            .json()
            .await
            .map_err(|error| TransitError::Decode(error.without_url().to_string()))?;
        let mut ways = Ways::default();
        for route in answer.routes {
            let ride = first_ride(route, &mut ways.colours)?;
            ways.rides.extend(ride);
        }
        Ok(ways)
    }
}
