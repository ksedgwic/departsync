//! Asks a place search for the place that a user names.

use std::fmt;
use std::time::Duration;

use serde::{Deserialize, Serialize};

use crate::walk::Place;

/// The address of the Places API's search by text.
pub const GOOGLE_PLACES_URL: &str = "https://places.googleapis.com/v1/places:searchText";

/// A client waits for the answer while the place is searched for, so a slow
/// service is given up on.
const SEARCH_TIMEOUT: Duration = Duration::from_secs(10);

/// The search prefers places within this distance of the user.  It is the
/// largest circle that the Places API takes.
const NEAR_METRES: f64 = 50_000.0;

/// A place that the search found.
#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct FoundPlace {
    pub name: String,
    pub address: String,
    pub place: Place,
}

/// The place search: Google's Places API, or a stand-in with the same call.
// Not `Debug`: the key must not be printed.
#[derive(Clone)]
pub struct PlaceSource {
    client: reqwest::Client,
    url: String,
    key: String,
}

#[derive(Debug)]
pub enum PlaceError {
    /// The request failed or timed out.
    Request(reqwest::Error),
    /// The service answered with a status other than success.
    Status(reqwest::StatusCode),
    /// The body is not an answer of the Places API.
    Decode(String),
    /// The service found no place for the words.
    NoPlace,
}

impl fmt::Display for PlaceError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            PlaceError::Request(error) => {
                write!(f, "request failed: {error}")?;
                // reqwest's own message does not say why; its sources do.
                let mut source = std::error::Error::source(error);
                while let Some(cause) = source {
                    write!(f, ": {cause}")?;
                    source = cause.source();
                }
                Ok(())
            }
            PlaceError::Status(status) => write!(f, "the place search answered {status}"),
            PlaceError::Decode(reason) => write!(f, "not an answer of the Places API: {reason}"),
            PlaceError::NoPlace => write!(f, "no place"),
        }
    }
}

impl std::error::Error for PlaceError {}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct SearchRequest<'a> {
    text_query: &'a str,
    /// The first place is the one that is used.
    page_size: u32,
    /// The language of the place's name and address.
    language_code: &'static str,
    location_bias: LocationBias,
}

#[derive(Serialize)]
struct LocationBias {
    circle: Circle,
}

#[derive(Serialize)]
struct Circle {
    center: Place,
    radius: f64,
}

#[derive(Deserialize)]
struct SearchAnswer {
    /// The API leaves the field out when it finds no place.
    #[serde(default)]
    places: Vec<AnswerPlace>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct AnswerPlace {
    #[serde(default)]
    display_name: Text,
    #[serde(default)]
    formatted_address: String,
    location: Place,
}

#[derive(Default, Deserialize)]
struct Text {
    #[serde(default)]
    text: String,
}

impl PlaceSource {
    /// `url` is the address of the Places API's search by text, and `key`
    /// is the key that the service asks for.
    pub fn new(url: String, key: String) -> Result<Self, String> {
        match reqwest::Url::parse(&url) {
            Ok(url) if matches!(url.scheme(), "http" | "https") => {}
            Ok(_) => {
                return Err("the place search address is not an http or https address".to_string());
            }
            Err(error) => return Err(format!("the place search address is not valid: {error}")),
        }
        if key.is_empty() || key.chars().any(|c| c.is_whitespace() || c.is_control()) {
            return Err("the key is empty or holds a space or a line break".to_string());
        }
        // A proxy variable in the environment or a redirect of the service
        // must not change where the words, the place and the key go.
        let client = reqwest::Client::builder()
            .no_proxy()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(SEARCH_TIMEOUT)
            .user_agent(concat!("departsync-server/", env!("CARGO_PKG_VERSION")))
            .build()
            .map_err(|error| format!("cannot set up the HTTP client: {error}"))?;
        Ok(Self { client, url, key })
    }

    /// Searches for the place that `words` name.  Places near `near` are
    /// preferred.
    pub async fn find(&self, words: &str, near: Place) -> Result<FoundPlace, PlaceError> {
        let request = SearchRequest {
            text_query: words,
            page_size: 1,
            language_code: "en",
            location_bias: LocationBias {
                circle: Circle {
                    center: near,
                    radius: NEAR_METRES,
                },
            },
        };
        let response = self
            .client
            .post(&self.url)
            .header("X-Goog-Api-Key", &self.key)
            // Without this header the service answers with an error.
            .header(
                "X-Goog-FieldMask",
                "places.displayName,places.formattedAddress,places.location",
            )
            .json(&request)
            .send()
            .await
            .map_err(|error| PlaceError::Request(error.without_url()))?;
        if !response.status().is_success() {
            return Err(PlaceError::Status(response.status()));
        }
        let answer: SearchAnswer = response
            .json()
            .await
            .map_err(|error| PlaceError::Decode(error.without_url().to_string()))?;
        let found = answer
            .places
            .into_iter()
            .next()
            .ok_or(PlaceError::NoPlace)?;
        if !found.location.is_valid() {
            return Err(PlaceError::Decode(
                "the place's position is out of range".to_string(),
            ));
        }
        Ok(FoundPlace {
            name: found.display_name.text,
            address: found.formatted_address,
            place: found.location,
        })
    }
}
