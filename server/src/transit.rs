//! Asks a routing service for the ways to a place by public transit.

use std::collections::BTreeSet;
use std::fmt;
use std::time::Duration;

use reqwest::Url;
use serde::{Deserialize, Serialize};

use crate::colours::checked_colour;
use crate::pictures::PictureSource;
use crate::timetable::Date;
use crate::walk::Place;

/// A client waits for the answer while the routes are asked for, so a slow
/// service is given up on.
const ROUTE_TIMEOUT: Duration = Duration::from_secs(10);

/// What the answer has to hold: for each step its kind, its time and its
/// start, the words of its instruction, and the details of a ride.
const FIELD_MASK: &str = "routes.legs.steps.travelMode,\
    routes.legs.steps.staticDuration,\
    routes.legs.steps.distanceMeters,\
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
    /// The way on foot from the start of the way to the vehicle: every
    /// step before the ride, with the way through a station.  `None` when
    /// the service gives a step there without a time that can be read.
    pub walk_to_ride: Option<WalkToRide>,
}

/// The way on foot from the start of a way to its first ride.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct WalkToRide {
    pub seconds: u32,
    /// `None` when the service gives a step without a length.
    pub metres: Option<u32>,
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
    /// `#rrggbb`: the main colour of the line's picture when the service
    /// names one, and the service's colour for the line without one.
    pub colour: String,
}

/// What an answer says of the colour of one ride's line.
struct SeenLine {
    agency: String,
    line: String,
    from: Place,
    to: Place,
    /// The service's colour for the line, as `#rrggbb`.
    colour: Option<String>,
    /// The address of the line's picture, as the service writes it.
    picture: Option<String>,
}

/// What the setup takes from the ways of the two answers: of the answer
/// for the ways that leave now, and of the answer for a later time.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Ways {
    /// The first ride of each way that leaves now, the service's first
    /// choice first.  A way that is a walk only has none.
    pub leaving_now: Vec<Ride>,
    /// The same of the ways that leave at the later time.
    pub leaving_later: Vec<Ride>,
    /// The colour of each ride's line, in the order of the answers, the
    /// answer for now first: of the first ride of a way and of the rides
    /// after a change.  A line that several ways ride is here several
    /// times.  A line whose picture could not be read is not here.
    pub colours: Vec<RideColour>,
    /// Why a picture gave no colour, once for each such picture.  The
    /// texts name no address.
    pub unread_pictures: Vec<String>,
}

/// The routing service: Google's Routes API, or a stand-in with the same
/// call.
// Not `Debug`: the key must not be printed.
#[derive(Clone)]
pub struct TransitSource {
    client: reqwest::Client,
    url: Url,
    key: String,
    pictures: PictureSource,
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
    /// When the ways leave.  Without it they leave now.
    #[serde(skip_serializing_if = "Option::is_none")]
    departure_time: Option<String>,
}

/// A time in seconds since the Unix epoch as the Routes API reads it: in
/// UTC, such as `2026-10-01T20:00:00Z`.
fn in_utc(time: i64) -> String {
    let of_day = time.rem_euclid(86_400);
    format!(
        "{}T{:02}:{:02}:{:02}Z",
        Date::of_utc(time),
        of_day / 3600,
        of_day % 3600 / 60,
        of_day % 60
    )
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
    /// The Routes API leaves the field out of a step of no length.
    #[serde(default)]
    distance_meters: Option<f64>,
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
    /// The address of the line's picture.  Few lines have one.
    #[serde(default)]
    icon_uri: String,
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

/// A step's length in whole metres.  A step without the field has no
/// length: the Routes API leaves a 0 out.  `None` for a number that is no
/// length.
fn metres(length: Option<f64>) -> Option<u32> {
    let length = length.unwrap_or(0.0);
    (length.is_finite() && (0.0..=f64::from(u32::MAX)).contains(&length))
        .then(|| length.round() as u32)
}

/// The first ride of a route.  `None` for a route that is a walk only.
/// What the route says of the colour of each ride's line is added to
/// `seen`.
fn first_ride(route: Route, seen: &mut Vec<SeenLine>) -> Result<Option<Ride>, TransitError> {
    // The step before the ride, when it is a walk.
    let mut walk_before: Option<Step> = None;
    // The time and the length of all steps before the ride.
    let mut seconds_before = Some(0u32);
    let mut metres_before = Some(0u32);
    let mut first: Option<Ride> = None;
    for step in route.legs.into_iter().flat_map(|leg| leg.steps) {
        if let Some(details) = &step.transit_details {
            let line = &details.transit_line;
            seen.push(SeenLine {
                agency: line.agency().to_string(),
                line: line.line().to_string(),
                from: details.stop_details.departure_stop.location.lat_lng,
                to: details.stop_details.arrival_stop.location.lat_lng,
                colour: checked_colour(&line.color),
                picture: Some(line.icon_uri.trim())
                    .filter(|uri| !uri.is_empty())
                    .map(str::to_string),
            });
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
            seconds_before = seconds_before
                .zip(seconds(&step.static_duration))
                .map(|(sum, step)| sum.saturating_add(step));
            metres_before = metres_before
                .zip(metres(step.distance_meters))
                .map(|(sum, step)| sum.saturating_add(step));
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
            // Steps that take time and have no length give no length.
            walk_to_ride: seconds_before.map(|seconds| WalkToRide {
                seconds,
                metres: metres_before.filter(|metres| *metres > 0 || seconds == 0),
            }),
        });
    }
    Ok(first)
}

impl TransitSource {
    /// `url` is the address of the Routes API's call for routes, and `key`
    /// is the key that the service asks for.
    pub fn new(url: String, key: String) -> Result<Self, String> {
        let url = match Url::parse(&url) {
            Ok(url) if matches!(url.scheme(), "http" | "https") => url,
            Ok(_) => {
                return Err("the routing address is not an http or https address".to_string());
            }
            Err(error) => return Err(format!("the routing address is not valid: {error}")),
        };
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
        Ok(Self {
            client,
            url,
            key,
            pictures: PictureSource::new()?,
        })
    }

    /// The address of a picture that an answer names as `uri`.  The Routes
    /// API writes it without a scheme, as `//host/path`: it is an address
    /// with the scheme of the Routes API's own address.  `None` for an
    /// address with another scheme, so an answer cannot name a file or,
    /// to a server that asks over `https`, an address without it.
    fn picture_address(&self, uri: &str) -> Option<Url> {
        let address = self.url.join(uri).ok()?;
        (address.scheme() == self.url.scheme() && address.has_host()).then_some(address)
    }

    /// The colour of each line in `seen`, and why a picture gave none.
    ///
    /// A line with a picture has the picture's main colour, and the
    /// service's own colour for it is not taken.  When the picture cannot
    /// be read, the answer gives the line no colour: the service's colour
    /// would take the place of the picture's colour from an earlier
    /// answer.
    async fn colours(&self, seen: Vec<SeenLine>) -> (Vec<RideColour>, Vec<String>) {
        let mut unread = BTreeSet::new();
        let addresses: Vec<Option<Url>> = seen
            .iter()
            .map(|line| self.picture_address(line.picture.as_deref()?))
            .collect();
        let mut of_pictures = self
            .pictures
            .colours(addresses.iter().flatten().cloned().collect())
            .await;
        let mut colours = Vec::new();
        for (line, address) in seen.into_iter().zip(addresses) {
            let colour = match (&line.picture, address) {
                (None, _) => line.colour,
                (Some(_), None) => {
                    unread.insert("the address is not one to fetch a picture from".to_string());
                    None
                }
                (Some(_), Some(address)) => match of_pictures.get(&address) {
                    Some(Ok(colour)) => Some(colour.clone()),
                    _ => None,
                },
            };
            colours.extend(colour.map(|colour| RideColour {
                agency: line.agency,
                line: line.line,
                from: line.from,
                to: line.to,
                colour,
            }));
        }
        let mut unread: Vec<String> = unread.into_iter().collect();
        while let Some((_, colour)) = of_pictures.pop_first() {
            unread.extend(colour.err().map(|error| error.to_string()));
        }
        (colours, unread)
    }

    /// Asks for the ways from `from` to `to` by public transit that leave
    /// at `leave_at`, in seconds since the Unix epoch, or now without it.
    /// Returns the first ride of each way, and what the answer says of the
    /// colours of the lines.
    async fn first_rides(
        &self,
        from: Place,
        to: Place,
        leave_at: Option<i64>,
    ) -> Result<(Vec<Ride>, Vec<SeenLine>), TransitError> {
        let request = RouteRequest {
            origin: from.into(),
            destination: to.into(),
            travel_mode: "TRANSIT",
            compute_alternative_routes: true,
            language_code: "en",
            departure_time: leave_at.map(in_utc),
        };
        let response = self
            .client
            .post(self.url.clone())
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
        let mut rides = Vec::new();
        let mut seen = Vec::new();
        for route in answer.routes {
            rides.extend(first_ride(route, &mut seen)?);
        }
        Ok((rides, seen))
    }

    /// Asks for the ways from `from` to `to` by public transit twice: for
    /// those that leave now, and for those that leave at `later`, in
    /// seconds since the Unix epoch.  Returns the first ride of each way
    /// and the colours of the lines that the ways ride.
    ///
    /// The two requests are made at the same time, so the two together
    /// take no longer than one timeout.  When one of them fails the call
    /// fails: an answer with the ways of one time alone would differ from
    /// the answer to the same request a minute later.
    pub async fn ways(&self, from: Place, to: Place, later: i64) -> Result<Ways, TransitError> {
        let (now, at_later) = tokio::join!(
            self.first_rides(from, to, None),
            self.first_rides(from, to, Some(later)),
        );
        let (leaving_now, mut seen) = now?;
        let (leaving_later, seen_later) = at_later?;
        seen.extend(seen_later);
        let (colours, unread_pictures) = self.colours(seen).await;
        Ok(Ways {
            leaving_now,
            leaving_later,
            colours,
            unread_pictures,
        })
    }
}
