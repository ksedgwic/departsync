//! The HTTP calls that the watch app uses.

use std::io::Write;
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use axum::extract::rejection::{JsonRejection, QueryRejection};
use axum::extract::{Query, Request, State};
use axum::http::header::{AUTHORIZATION, CONTENT_TYPE, WWW_AUTHENTICATE};
use axum::http::{HeaderValue, StatusCode};
use axum::middleware::{self, Next};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use serde::{Deserialize, Serialize};
use tokio::task::JoinSet;

use crate::access::AccessToken;
use crate::colours::{ColourStore, LineColours};
use crate::departures::{Departure, departures_at_stops, set_colours};
use crate::feed::{FeedSource, is_agency_code};
use crate::logos::Logos;
use crate::places::{FoundPlace, PlaceError, PlaceSource};
use crate::setup::{
    Agency, Target, colours_in_answer, direction_asked, targets, targets_toward, trains_toward,
    weekday_noon,
};
use crate::timetable::Direction;
use crate::timetables::{TimetableStatus, Timetables};
use crate::transit::{RideColour, TransitSource, Ways};
use crate::walk::{Place, Walk, WalkError, WalkSource};

/// The longest origin or destination that the setup call takes, in bytes.
/// Each is what a user calls a place: a name or an address.  One that a
/// user says is much shorter.
const MAX_PLACE_NAME_LEN: usize = 200;

/// What the setup call asks and reads.
pub struct Setup {
    pub places: PlaceSource,
    pub transit: TransitSource,
    pub timetables: Arc<Timetables>,
    /// The colours that the routing service has given the lines.  The
    /// departures call reads them as well.
    pub colours: Arc<ColourStore>,
}

/// What the calls need to answer a request.
pub struct AppState {
    pub feeds: FeedSource,
    /// The routing service of the walk call.  `None` when the server has
    /// no key for it.
    pub walks: Option<WalkSource>,
    /// `None` when the server is not set up for the setup call.
    pub setup: Option<Setup>,
    /// The agencies' logos.  Empty when the server has none.
    pub logos: Logos,
    /// The token that each request must carry.  `None` when the server
    /// does not limit who uses it.
    pub access: Option<AccessToken>,
    /// The current time in seconds since the Unix epoch.
    pub clock: fn() -> i64,
}

impl AppState {
    /// A state that reads the time from the system clock.
    pub fn new(
        feeds: FeedSource,
        walks: Option<WalkSource>,
        setup: Option<Setup>,
        logos: Logos,
        access: Option<AccessToken>,
    ) -> Self {
        Self {
            feeds,
            walks,
            setup,
            logos,
            access,
            clock: system_time,
        }
    }
}

/// The current time in seconds since the Unix epoch, from the system clock.
pub fn system_time() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|since_epoch| since_epoch.as_secs() as i64)
        .unwrap_or(0)
}

pub fn router(state: AppState) -> Router {
    let state = Arc::new(state);
    let calls = Router::new()
        .route("/v1/departures", get(departures))
        .route("/v1/walk", post(walk))
        .route("/v1/setup", post(setup))
        .route("/v1/timetables", get(timetables))
        .route("/v1/logo", get(logo))
        .with_state(state.clone());
    // The check stands in front of the calls as a whole.  As a layer on
    // the calls it would let their router add a call's methods to the
    // answer of a refused request, which tells that the address is a call.
    Router::new()
        .fallback_service(calls)
        .layer(middleware::from_fn_with_state(state, check_access))
}

/// Refuses a request that does not carry the access token, when the server
/// has one.
async fn check_access(
    State(state): State<Arc<AppState>>,
    request: Request,
    next: Next,
) -> Response {
    match &state.access {
        Some(token) if !token.admits(request.headers().get(AUTHORIZATION)) => {
            ApiError::NoAccess.into_response()
        }
        _ => next.run(request).await,
    }
}

#[derive(Debug, Deserialize)]
struct DeparturesParams {
    agency: Option<String>,
    /// The asked stops, separated by commas.
    stop: Option<String>,
    /// The asked lines, separated by commas.
    lines: Option<String>,
}

#[derive(Debug, Deserialize)]
struct LogoParams {
    agency: Option<String>,
}

#[derive(Debug, Serialize)]
struct DeparturesAnswer {
    agency: String,
    /// The asked stops.
    stops: Vec<String>,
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

/// The position of the watch, and the origin and the destination of a
/// setup request.
#[derive(Deserialize)]
struct SetupParams {
    from: Place,
    /// What the user called the place where the ways start.  Without it
    /// they start at `from`.
    origin: Option<String>,
    /// What the user called the destination, or the word for a direction.
    destination: String,
    /// Where the destination is, when the watch knows it.
    to: Option<Place>,
}

/// What the targets of a setup answer lead to.
#[derive(Serialize)]
#[serde(untagged)]
enum Destination {
    Place(FoundPlace),
    /// A direction has a name and no place.  The address is empty, as for
    /// a place that the watch knew.
    Direction {
        name: &'static str,
        address: &'static str,
    },
}

/// What a setup request asks the way to.
enum Asked {
    Place(FoundPlace),
    Direction(Direction),
}

#[derive(Serialize)]
struct SetupAnswer {
    /// The place where the ways start, when the request named one.
    #[serde(skip_serializing_if = "Option::is_none")]
    origin: Option<FoundPlace>,
    destination: Destination,
    targets: Vec<Target>,
    /// What is wrong with the timetables that the targets come from.
    warnings: Vec<String>,
}

#[derive(Serialize)]
struct TimetablesAnswer {
    /// The server's clock when it made the answer.
    server_time: i64,
    timetables: Vec<TimetableStatus>,
}

#[derive(Debug)]
enum ApiError {
    BadRequest(&'static str),
    FeedUnavailable,
    NoAccess,
    NoDestination,
    NoLogo,
    NoOrigin,
    NoStopCovered,
    NoTimetable,
    NoTrainThatWay,
    NoTransitRoute,
    NoWalkingRoute,
    PlaceSearchUnavailable,
    RoutingUnavailable,
    SetupNotSetUp,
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
            ApiError::NoAccess => (
                StatusCode::UNAUTHORIZED,
                "the request does not carry the access token",
            ),
            ApiError::NoDestination => (
                StatusCode::NOT_FOUND,
                "no place was found for the destination",
            ),
            ApiError::NoLogo => (
                StatusCode::NOT_FOUND,
                "this server has no logo for the agency",
            ),
            ApiError::NoOrigin => (StatusCode::NOT_FOUND, "no place was found for the start"),
            ApiError::NoStopCovered => (
                StatusCode::NOT_FOUND,
                "the ways to the destination start at no stop that this server has a timetable for",
            ),
            ApiError::NoTimetable => (
                StatusCode::SERVICE_UNAVAILABLE,
                "this server has fetched no timetable yet",
            ),
            ApiError::NoTrainThatWay => (
                StatusCode::NOT_FOUND,
                "no station near the start has trains in that direction",
            ),
            ApiError::NoTransitRoute => (
                StatusCode::NOT_FOUND,
                "there is no way to the destination by public transit",
            ),
            ApiError::NoWalkingRoute => (
                StatusCode::NOT_FOUND,
                "there is no walking route between the two places",
            ),
            ApiError::PlaceSearchUnavailable => (
                StatusCode::BAD_GATEWAY,
                "the place search could not be asked",
            ),
            ApiError::RoutingUnavailable => (
                StatusCode::BAD_GATEWAY,
                "the routing service could not be asked",
            ),
            ApiError::SetupNotSetUp => (
                StatusCode::SERVICE_UNAVAILABLE,
                "this server is not set up for the setup call",
            ),
            ApiError::WalkNotSetUp => (
                StatusCode::SERVICE_UNAVAILABLE,
                "this server has no key for the routing service",
            ),
        };
        let mut response = (status, Json(ErrorAnswer { error })).into_response();
        if status == StatusCode::UNAUTHORIZED {
            // HTTP asks a 401 answer to name the way to get access.
            response
                .headers_mut()
                .insert(WWW_AUTHENTICATE, HeaderValue::from_static("Bearer"));
        }
        response
    }
}

async fn departures(
    State(state): State<Arc<AppState>>,
    params: Result<Query<DeparturesParams>, QueryRejection>,
) -> Result<Json<DeparturesAnswer>, ApiError> {
    // A parameter that is given twice ends here.
    let Query(params) =
        params.map_err(|_| ApiError::BadRequest("the parameters cannot be read"))?;
    let agency = agency_code(params.agency)?;
    let stops = list_items(params.stop.as_deref());
    if stops.is_empty() {
        return Err(ApiError::BadRequest("the stop parameter is missing"));
    }
    let lines = list_items(params.lines.as_deref());

    let feed = state.feeds.fetch(&agency).await.map_err(|error| {
        // `eprintln!` would panic when standard error is closed.
        let _ = writeln!(std::io::stderr(), "feed of agency {agency}: {error}");
        ApiError::FeedUnavailable
    })?;
    let server_time = (state.clock)();
    // The agency's timetable says where a trip ends.
    let timetable = state
        .setup
        .as_ref()
        .and_then(|setup| setup.timetables.of(&agency));
    let mut departures =
        departures_at_stops(&feed, &stops, &lines, server_time, timetable.as_deref());
    // The colours come from the answers to the setup call.
    if let Some(setup) = &state.setup {
        set_colours(&mut departures, &agency, &setup.colours.known());
    }
    Ok(Json(DeparturesAnswer {
        agency,
        stops,
        server_time,
        feed_time: feed.header.and_then(|header| header.timestamp),
        departures,
    }))
}

/// The items of a parameter that holds a list: its parts between commas,
/// without the spaces around them.  An empty part is left out, and so is a
/// part that came before.
fn list_items(value: Option<&str>) -> Vec<String> {
    let mut items: Vec<String> = Vec::new();
    for item in value.unwrap_or_default().split(',').map(str::trim) {
        if !item.is_empty() && !items.iter().any(|known| known == item) {
            items.push(item.to_string());
        }
    }
    items
}

/// The agency's code of a request, from its `agency` parameter.
fn agency_code(agency: Option<String>) -> Result<String, ApiError> {
    let agency = agency
        .filter(|agency| !agency.is_empty())
        .ok_or(ApiError::BadRequest("the agency parameter is missing"))?;
    if !is_agency_code(&agency) {
        return Err(ApiError::BadRequest(
            "the agency parameter is not an agency code",
        ));
    }
    Ok(agency)
}

async fn logo(
    State(state): State<Arc<AppState>>,
    params: Result<Query<LogoParams>, QueryRejection>,
) -> Result<Response, ApiError> {
    // A parameter that is given twice ends here.
    let Query(params) =
        params.map_err(|_| ApiError::BadRequest("the parameters cannot be read"))?;
    let agency = agency_code(params.agency)?;
    let logo = state.logos.of(&agency).ok_or(ApiError::NoLogo)?;
    Ok(([(CONTENT_TYPE, "image/png")], logo).into_response())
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

async fn setup(
    State(state): State<Arc<AppState>>,
    params: Result<Json<SetupParams>, JsonRejection>,
) -> Result<Json<SetupAnswer>, ApiError> {
    let Json(params) =
        params.map_err(|_| ApiError::BadRequest("the body is not a setup request"))?;
    if !params.from.is_valid() || params.to.is_some_and(|to| !to.is_valid()) {
        return Err(ApiError::BadRequest(
            "a latitude or a longitude is out of range",
        ));
    }
    let destination_words = params.destination.trim();
    if destination_words.is_empty() || destination_words.len() > MAX_PLACE_NAME_LEN {
        return Err(ApiError::BadRequest("the destination is empty or too long"));
    }
    let origin_words = params.origin.as_deref().map(str::trim);
    if origin_words.is_some_and(|origin| origin.is_empty() || origin.len() > MAX_PLACE_NAME_LEN) {
        return Err(ApiError::BadRequest("the origin is empty or too long"));
    }
    let setup = state.setup.as_ref().ok_or(ApiError::SetupNotSetUp)?;
    let covered = setup.timetables.covered();
    if covered.is_empty() {
        return Err(ApiError::NoTimetable);
    }
    // With `to` the words are the name of that place, whatever they say.
    let direction = match params.to {
        Some(_) => None,
        None => direction_asked(destination_words),
    };

    // The log lines leave out the words and the places: they say where a
    // user is and where the user goes.
    //
    // The two searches are made at the same time, so the two together
    // take no longer than one timeout: a client waits for the answer.
    let find_origin = async {
        match origin_words {
            Some(origin) => setup.places.find(origin, params.from).await.map(Some),
            None => Ok(None),
        }
    };
    let find_destination = async {
        // A direction is no place to search for.
        if let Some(direction) = direction {
            return Ok(Asked::Direction(direction));
        }
        let found = match params.to {
            Some(place) => FoundPlace {
                name: destination_words.to_string(),
                address: String::new(),
                place,
            },
            None => setup.places.find(destination_words, params.from).await?,
        };
        Ok(Asked::Place(found))
    };
    let (origin, destination) = tokio::join!(find_origin, find_destination);
    // Both results are read before either error is returned: a failure
    // of the second search is written to the output also when the answer
    // tells the error of the first.
    let origin = origin.map_err(|error| search_error(error, ApiError::NoOrigin));
    let destination = destination.map_err(|error| search_error(error, ApiError::NoDestination));
    let origin = origin?.map(|found| named(found, origin_words.unwrap_or_default()));
    let destination = destination?;
    let start = origin.as_ref().map_or(params.from, |origin| origin.place);
    let agencies: Vec<Agency<'_>> = covered
        .iter()
        .map(|agency| Agency {
            code: &agency.code,
            via: agency.via.as_deref(),
            timetable: &agency.timetable,
        })
        .collect();
    let destination = match destination {
        Asked::Place(found) => named(found, destination_words),
        Asked::Direction(direction) => {
            // The timetables say which trains go that way.
            let found = trains_toward(direction, start, &agencies);
            if found.is_empty() {
                return Err(ApiError::NoTrainThatWay);
            }
            // The routing service names a station's entrance.  It is asked
            // for the way to a place that the trains of each target go to.
            // The requests are made at the same time, so they take no
            // longer together than one timeout, and they end when the
            // client goes away.
            let later = weekday_noon((state.clock)(), start);
            let mut asked = JoinSet::new();
            for (index, trains) in found.iter().enumerate() {
                let transit = setup.transit.clone();
                let end = trains.end();
                asked.spawn(async move { (index, transit.ways(start, end, later).await) });
            }
            // Every result is read before an error is returned, so each
            // failure is written to the output.
            let mut answers: Vec<Option<Ways>> = vec![None; found.len()];
            while let Some(joined) = asked.join_next().await {
                match joined {
                    Ok((index, Ok(ways))) => answers[index] = Some(ways),
                    Ok((_, Err(error))) => {
                        let _ = writeln!(std::io::stderr(), "transit routes: {error}");
                    }
                    Err(_) => {
                        let _ = writeln!(std::io::stderr(), "transit routes: a request stopped");
                    }
                }
            }
            // As for a destination, the call fails when a request fails:
            // a target without its entrance would differ from the target
            // of the same request a minute later.
            let answers: Vec<Ways> = answers
                .into_iter()
                .collect::<Option<_>>()
                .ok_or(ApiError::RoutingUnavailable)?;
            let seen: Vec<RideColour> = answers
                .iter()
                .flat_map(|ways| ways.colours.iter().cloned())
                .collect();
            for reason in answers.iter().flat_map(|ways| &ways.unread_pictures) {
                let _ = writeln!(std::io::stderr(), "line picture: {reason}");
            }
            let colours = learn_colours(setup, &seen, &agencies).await;
            let targets = targets_toward(direction, &found, &answers, &colours);
            return Ok(Json(SetupAnswer {
                origin,
                destination: Destination::Direction {
                    name: direction.word(),
                    address: "",
                },
                warnings: warnings(setup, (state.clock)(), &targets),
                targets,
            }));
        }
    };
    // The ways that leave now can lack a line that runs at other times.
    let later = weekday_noon((state.clock)(), start);
    let ways = setup
        .transit
        .ways(start, destination.place, later)
        .await
        .map_err(|error| {
            let _ = writeln!(std::io::stderr(), "transit routes: {error}");
            ApiError::RoutingUnavailable
        })?;
    for reason in &ways.unread_pictures {
        let _ = writeln!(std::io::stderr(), "line picture: {reason}");
    }
    if ways.leaving_now.is_empty() && ways.leaving_later.is_empty() {
        return Err(ApiError::NoTransitRoute);
    }
    // The colours of this answer are taken in first, so a target has them.
    let colours = learn_colours(setup, &ways.colours, &agencies).await;
    let targets = targets(
        &[&ways.leaving_now, &ways.leaving_later],
        &agencies,
        &destination.name,
        &colours,
    );
    if targets.is_empty() {
        return Err(ApiError::NoStopCovered);
    }
    Ok(Json(SetupAnswer {
        origin,
        destination: Destination::Place(destination),
        warnings: warnings(setup, (state.clock)(), &targets),
        targets,
    }))
}

/// Takes the colours `seen` in answers of the routing service into the
/// store, and returns all colours that the store holds after that.
async fn learn_colours(setup: &Setup, seen: &[RideColour], agencies: &[Agency<'_>]) -> LineColours {
    let (colours, kept) = setup.colours.learn(colours_in_answer(seen, agencies)).await;
    if let Err(error) = kept {
        let _ = writeln!(std::io::stderr(), "line colours: {error}");
    }
    colours
}

/// The problems at `now` of the timetables that `targets` come from.  A
/// timetable that is missing can have cost a target, so its problem is
/// told as well.
fn warnings(setup: &Setup, now: i64, targets: &[Target]) -> Vec<String> {
    setup
        .timetables
        .status(now)
        .into_iter()
        .filter(|status| {
            status.fetched.is_none() || targets.iter().any(|t| t.agency == status.agency)
        })
        .flat_map(|status| status.problems)
        .collect()
}

/// The setup call's error for a place search that failed.  A search that
/// found no place gives `none`.  Any other failure is written to the
/// server's output, without the words that were searched for.
fn search_error(error: PlaceError, none: ApiError) -> ApiError {
    match error {
        PlaceError::NoPlace => none,
        error => {
            let _ = writeln!(std::io::stderr(), "place search: {error}");
            ApiError::PlaceSearchUnavailable
        }
    }
}

/// `found` under the user's `words` when the search gave it no name.  The
/// destination's name goes onto the dial.
fn named(found: FoundPlace, words: &str) -> FoundPlace {
    if found.name.trim().is_empty() {
        FoundPlace {
            name: words.to_string(),
            ..found
        }
    } else {
        found
    }
}

async fn timetables(
    State(state): State<Arc<AppState>>,
) -> Result<Json<TimetablesAnswer>, ApiError> {
    let setup = state.setup.as_ref().ok_or(ApiError::SetupNotSetUp)?;
    let server_time = (state.clock)();
    Ok(Json(TimetablesAnswer {
        server_time,
        timetables: setup.timetables.status(server_time),
    }))
}
