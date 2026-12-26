//! The HTTP calls that the watch app uses.

use std::io::Write;
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use axum::extract::rejection::{JsonRejection, QueryRejection};
use axum::extract::{Query, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use serde::{Deserialize, Serialize};

use crate::departures::{Departure, departures_at_stop};
use crate::feed::FeedSource;
use crate::walk::{Place, Walk, WalkError, WalkSource};

/// The longest agency code that is accepted.  511.org's codes have two
/// letters; the limit leaves room for the codes of other sources.
const MAX_AGENCY_LEN: usize = 8;

/// What the calls need to answer a request.
pub struct AppState {
    pub feeds: FeedSource,
    /// The routing service of the walk call.  `None` when the server has
    /// no key for it.
    pub walks: Option<WalkSource>,
    /// The current time in seconds since the Unix epoch.
    pub clock: fn() -> i64,
}

impl AppState {
    /// A state that reads the time from the system clock.
    pub fn new(feeds: FeedSource, walks: Option<WalkSource>) -> Self {
        Self {
            feeds,
            walks,
            clock: system_time,
        }
    }
}

fn system_time() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|since_epoch| since_epoch.as_secs() as i64)
        .unwrap_or(0)
}

pub fn router(state: AppState) -> Router {
    Router::new()
        .route("/v1/departures", get(departures))
        .route("/v1/walk", post(walk))
        .with_state(Arc::new(state))
}

#[derive(Debug, Deserialize)]
struct DeparturesParams {
    agency: Option<String>,
    stop: Option<String>,
    /// The asked lines, separated by commas.
    lines: Option<String>,
}

#[derive(Debug, Serialize)]
struct DeparturesAnswer {
    agency: String,
    stop: String,
    /// The server's clock when it made the answer.
    server_time: i64,
    /// When the feed was made, or null when the feed does not say.
    feed_time: Option<u64>,
    departures: Vec<Departure>,
}

/// The two places of a walk request.
#[derive(Debug, Deserialize)]
struct WalkParams {
    from: Place,
    to: Place,
}

#[derive(Debug)]
enum ApiError {
    BadRequest(&'static str),
    FeedUnavailable,
    NoWalkingRoute,
    RoutingUnavailable,
    WalkNotSetUp,
}

#[derive(Serialize)]
struct ErrorAnswer {
    error: &'static str,
}

impl IntoResponse for ApiError {
    fn into_response(self) -> Response {
        let (status, error) = match self {
            ApiError::BadRequest(reason) => (StatusCode::BAD_REQUEST, reason),
            ApiError::FeedUnavailable => (
                StatusCode::BAD_GATEWAY,
                "the feed of this agency could not be read",
            ),
            ApiError::NoWalkingRoute => (
                StatusCode::NOT_FOUND,
                "there is no walking route between the two places",
            ),
            ApiError::RoutingUnavailable => (
                StatusCode::BAD_GATEWAY,
                "the routing service could not be asked",
            ),
            ApiError::WalkNotSetUp => (
                StatusCode::SERVICE_UNAVAILABLE,
                "this server has no key for the routing service",
            ),
        };
        (status, Json(ErrorAnswer { error })).into_response()
    }
}

async fn departures(
    State(state): State<Arc<AppState>>,
    params: Result<Query<DeparturesParams>, QueryRejection>,
) -> Result<Json<DeparturesAnswer>, ApiError> {
    // A parameter that is given twice ends here.
    let Query(params) =
        params.map_err(|_| ApiError::BadRequest("the parameters cannot be read"))?;
    let agency = params
        .agency
        .filter(|agency| !agency.is_empty())
        .ok_or(ApiError::BadRequest("the agency parameter is missing"))?;
    // The agency's code becomes part of the feed's address.
    if agency.len() > MAX_AGENCY_LEN || !agency.chars().all(|c| c.is_ascii_alphanumeric()) {
        return Err(ApiError::BadRequest(
            "the agency parameter is not an agency code",
        ));
    }
    let stop = params
        .stop
        .filter(|stop| !stop.is_empty())
        .ok_or(ApiError::BadRequest("the stop parameter is missing"))?;
    let lines: Vec<String> = params
        .lines
        .as_deref()
        .unwrap_or_default()
        .split(',')
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .map(str::to_string)
        .collect();

    let feed = state.feeds.fetch(&agency).await.map_err(|error| {
        // `eprintln!` would panic when standard error is closed.
        let _ = writeln!(std::io::stderr(), "feed of agency {agency}: {error}");
        ApiError::FeedUnavailable
    })?;
    let server_time = (state.clock)();
    let departures = departures_at_stop(&feed, &stop, &lines, server_time);
    Ok(Json(DeparturesAnswer {
        agency,
        stop,
        server_time,
        feed_time: feed.header.and_then(|header| header.timestamp),
        departures,
    }))
}

async fn walk(
    State(state): State<Arc<AppState>>,
    params: Result<Json<WalkParams>, JsonRejection>,
) -> Result<Json<Walk>, ApiError> {
    let Json(params) =
        params.map_err(|_| ApiError::BadRequest("the body is not a walk request"))?;
    if !params.from.is_valid() || !params.to.is_valid() {
        return Err(ApiError::BadRequest(
            "a latitude or a longitude is out of range",
        ));
    }
    let walks = state.walks.as_ref().ok_or(ApiError::WalkNotSetUp)?;
    let walk = walks
        .walk(params.from, params.to)
        .await
        .map_err(|error| match error {
            WalkError::NoRoute => ApiError::NoWalkingRoute,
            error => {
                // The places are left out: they say where a user is.
                let _ = writeln!(std::io::stderr(), "walking route: {error}");
                ApiError::RoutingUnavailable
            }
        })?;
    Ok(Json(walk))
}
