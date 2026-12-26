//! Asks a routing service for the walking route between two places.

use std::fmt;
use std::time::Duration;

use serde::{Deserialize, Serialize};

/// The address of the Routes API's call for one route.
pub const GOOGLE_ROUTES_URL: &str = "https://routes.googleapis.com/directions/v2:computeRoutes";

/// A client waits for the answer while the route is asked for, so a slow
/// service is given up on.
const ROUTE_TIMEOUT: Duration = Duration::from_secs(10);

/// A place on the ground, in degrees.
#[derive(Clone, Copy, Debug, Deserialize, PartialEq, Serialize)]
pub struct Place {
    pub latitude: f64,
    pub longitude: f64,
}

impl Place {
    /// Whether the two numbers name a place on the earth.
    pub fn is_valid(&self) -> bool {
        (-90.0..=90.0).contains(&self.latitude) && (-180.0..=180.0).contains(&self.longitude)
    }
}

/// A walking route: its time and its length.
#[derive(Clone, Copy, Debug, PartialEq, Serialize)]
pub struct Walk {
    pub seconds: u32,
    pub metres: u32,
}

/// The routing service: Google's Routes API, or a stand-in with the same
/// call.
// Not `Debug`: the key must not be printed.
#[derive(Clone)]
pub struct WalkSource {
    client: reqwest::Client,
    url: String,
    key: String,
}

#[derive(Debug)]
pub enum WalkError {
    /// The request failed or timed out.
    Request(reqwest::Error),
    /// The service answered with a status other than success.
    Status(reqwest::StatusCode),
    /// The body is not an answer of the Routes API.
    Decode(String),
    /// The service found no walking route between the two places.
    NoRoute,
}

impl fmt::Display for WalkError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            WalkError::Request(error) => {
                write!(f, "request failed: {error}")?;
                // reqwest's own message does not say why; its sources do.
                let mut source = std::error::Error::source(error);
                while let Some(cause) = source {
                    write!(f, ": {cause}")?;
                    source = cause.source();
                }
                Ok(())
            }
            WalkError::Status(status) => write!(f, "the routing service answered {status}"),
            WalkError::Decode(reason) => write!(f, "not an answer of the Routes API: {reason}"),
            WalkError::NoRoute => write!(f, "no walking route"),
        }
    }
}

impl std::error::Error for WalkError {}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RouteRequest {
    origin: Waypoint,
    destination: Waypoint,
    travel_mode: &'static str,
}

#[derive(Serialize)]
struct Waypoint {
    location: Location,
}

#[derive(Serialize)]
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
    #[serde(default)]
    routes: Vec<Route>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Route {
    /// Seconds with the unit, as in `298s`.
    duration: String,
    /// The API leaves out a field that is 0.
    #[serde(default)]
    distance_meters: u32,
}

impl WalkSource {
    /// `url` is the address of the Routes API's call for one route, and
    /// `key` is the key that the service asks for.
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

    /// Asks for the walking route from `from` to `to`.
    pub async fn walk(&self, from: Place, to: Place) -> Result<Walk, WalkError> {
        let request = RouteRequest {
            origin: from.into(),
            destination: to.into(),
            travel_mode: "WALK",
        };
        let response = self
            .client
            .post(&self.url)
            .header("X-Goog-Api-Key", &self.key)
            // Without this header the service answers with an error.
            .header("X-Goog-FieldMask", "routes.duration,routes.distanceMeters")
            .json(&request)
            .send()
            .await
            .map_err(|error| WalkError::Request(error.without_url()))?;
        if !response.status().is_success() {
            return Err(WalkError::Status(response.status()));
        }
        let answer: RouteAnswer = response
            .json()
            .await
            .map_err(|error| WalkError::Decode(error.without_url().to_string()))?;
        let route = answer.routes.first().ok_or(WalkError::NoRoute)?;
        let seconds = route
            .duration
            .strip_suffix('s')
            .and_then(|seconds| seconds.parse::<f64>().ok())
            .filter(|seconds| seconds.is_finite() && (0.0..=f64::from(u32::MAX)).contains(seconds))
            .ok_or_else(|| WalkError::Decode(format!("the duration is {:?}", route.duration)))?;
        Ok(Walk {
            seconds: seconds.round() as u32,
            metres: route.distance_meters,
        })
    }
}
