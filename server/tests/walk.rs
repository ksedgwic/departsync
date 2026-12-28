//! The walk call over HTTP, with a local server in place of the routing
//! service.

use std::net::SocketAddr;
use std::sync::{Arc, Mutex};

use axum::extract::State;
use axum::http::{HeaderMap, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use departsync_server::api::{AppState, router};
use departsync_server::feed::FeedSource;
use departsync_server::logos::Logos;
use departsync_server::walk::{Place, Walk, WalkSource};
use serde_json::{Value, json};

const KEY: &str = "test-key";

/// The request bodies that reached the stand-in for the routing service.
type Asked = Arc<Mutex<Vec<Value>>>;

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

/// Stands in for the routing service.  It refuses a request without the
/// key or without the field mask, as the Routes API does.  The latitude of
/// the destination chooses the answer: 1 has no route, 2 an error status, 3
/// a body that is not JSON, 4 a route of no length, 5 a duration that is
/// not a number, 6 a duration with a fraction, and any other a route of
/// 371 m in 298 s.
async fn routing_service(
    State(asked): State<Asked>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> (StatusCode, String) {
    let header = |name: &str| headers.get(name).and_then(|value| value.to_str().ok());
    if header("X-Goog-Api-Key") != Some(KEY) {
        return (StatusCode::FORBIDDEN, String::new());
    }
    if header("X-Goog-FieldMask") != Some("routes.duration,routes.distanceMeters") {
        return (StatusCode::BAD_REQUEST, String::new());
    }
    let to = body["destination"]["location"]["latLng"]["latitude"].as_f64();
    asked.lock().unwrap().push(body);
    let answer = match to {
        Some(1.0) => json!({}).to_string(),
        Some(2.0) => return (StatusCode::INTERNAL_SERVER_ERROR, String::new()),
        Some(3.0) => "not an answer".to_string(),
        Some(4.0) => json!({"routes": [{"duration": "0s"}]}).to_string(),
        Some(5.0) => json!({"routes": [{"distanceMeters": 371, "duration": "soon"}]}).to_string(),
        Some(6.0) => json!({"routes": [{"distanceMeters": 371, "duration": "297.6s"}]}).to_string(),
        _ => json!({"routes": [{"distanceMeters": 371, "duration": "298s"}]}).to_string(),
    };
    (StatusCode::OK, answer)
}

/// The server with the walk call, and what its routing service was asked.
async fn start() -> (SocketAddr, Asked) {
    let asked = Asked::default();
    let service = Router::new()
        .route("/routes", post(routing_service))
        .with_state(asked.clone());
    let service = serve(service).await;
    let walks = WalkSource::new(format!("http://{service}/routes"), KEY.to_string()).unwrap();
    (start_with(Some(walks)).await, asked)
}

async fn start_with(walks: Option<WalkSource>) -> SocketAddr {
    let state = AppState {
        feeds: FeedSource::new("http://127.0.0.1:9/feed?agency={agency}".to_string()).unwrap(),
        walks,
        setup: None,
        logos: Logos::default(),
        access: None,
        clock: || 0,
    };
    serve(router(state)).await
}

async fn post_walk(server: SocketAddr, body: String) -> (StatusCode, Value) {
    // Without `no_proxy` a proxy variable in the environment would send
    // the request away from this machine.
    let client = reqwest::Client::builder().no_proxy().build().unwrap();
    let response = client
        .post(format!("http://{server}/v1/walk"))
        .header("Content-Type", "application/json")
        .body(body.clone())
        .send()
        .await
        .unwrap();
    let status = StatusCode::from_u16(response.status().as_u16()).unwrap();
    let text = response.text().await.unwrap();
    let value =
        serde_json::from_str(&text).unwrap_or_else(|error| panic!("{body}: {text}: {error}"));
    (status, value)
}

/// A walk request from a place in Oakland to a place at latitude `to`.
fn walk_to(to: f64) -> String {
    json!({
        "from": {"latitude": 37.8113, "longitude": -122.2662},
        "to": {"latitude": to, "longitude": -122.26786},
    })
    .to_string()
}

async fn assert_error(server: SocketAddr, body: String, expected: StatusCode) {
    let (status, answer) = post_walk(server, body.clone()).await;
    assert_eq!(status, expected, "{body}");
    assert!(answer["error"].is_string(), "{body}");
}

#[tokio::test]
async fn answers_with_the_time_and_the_length_of_the_walking_route() {
    let (server, asked) = start().await;
    let (status, answer) = post_walk(server, walk_to(37.808983)).await;

    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer, json!({"seconds": 298, "metres": 371}));
    assert_eq!(
        *asked.lock().unwrap(),
        [json!({
            "origin": {"location": {"latLng": {"latitude": 37.8113, "longitude": -122.2662}}},
            "destination": {"location": {"latLng": {"latitude": 37.808983, "longitude": -122.26786}}},
            "travelMode": "WALK",
        })]
    );
}

#[tokio::test]
async fn a_duration_with_a_fraction_is_rounded() {
    let (server, _) = start().await;
    let (status, answer) = post_walk(server, walk_to(6.0)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer, json!({"seconds": 298, "metres": 371}));
}

#[tokio::test]
async fn a_route_of_no_length_is_an_answer() {
    let (server, _) = start().await;
    let (status, answer) = post_walk(server, walk_to(4.0)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(answer, json!({"seconds": 0, "metres": 0}));
}

#[tokio::test]
async fn refuses_a_body_that_is_not_a_walk_request() {
    let (server, asked) = start().await;
    let place = json!({"latitude": 37.8, "longitude": -122.27});
    for body in [
        "walk".to_string(),
        json!({}).to_string(),
        json!({"from": place}).to_string(),
        json!({"from": place, "to": {"latitude": 37.8}}).to_string(),
        json!({"from": place, "to": {"latitude": "37.8", "longitude": -122.27}}).to_string(),
    ] {
        assert_error(server, body, StatusCode::BAD_REQUEST).await;
    }
    assert!(asked.lock().unwrap().is_empty());
}

#[tokio::test]
async fn refuses_a_latitude_or_a_longitude_that_is_out_of_range() {
    let (server, asked) = start().await;
    let place = json!({"latitude": 37.8, "longitude": -122.27});
    for odd in [
        json!({"latitude": 90.1, "longitude": -122.27}),
        json!({"latitude": -90.1, "longitude": -122.27}),
        json!({"latitude": 37.8, "longitude": 180.1}),
        json!({"latitude": 37.8, "longitude": -180.1}),
    ] {
        let from_odd = json!({"from": odd, "to": place}).to_string();
        assert_error(server, from_odd, StatusCode::BAD_REQUEST).await;
        let to_odd = json!({"from": place, "to": odd}).to_string();
        assert_error(server, to_odd, StatusCode::BAD_REQUEST).await;
    }
    assert!(asked.lock().unwrap().is_empty());
}

#[tokio::test]
async fn a_server_without_a_key_has_no_walk_call() {
    let server = start_with(None).await;
    assert_error(server, walk_to(37.808983), StatusCode::SERVICE_UNAVAILABLE).await;
}

#[tokio::test]
async fn reports_two_places_without_a_walking_route() {
    let (server, _) = start().await;
    assert_error(server, walk_to(1.0), StatusCode::NOT_FOUND).await;
}

#[tokio::test]
async fn reports_a_routing_service_that_fails() {
    let (server, _) = start().await;
    // The service answers with an error status, with a body that is not
    // JSON, and with a duration that is not a number.
    for to in [2.0, 3.0, 5.0] {
        assert_error(server, walk_to(to), StatusCode::BAD_GATEWAY).await;
    }
}

#[tokio::test]
async fn reports_a_routing_service_that_refuses_the_key() {
    let asked = Asked::default();
    let service = Router::new()
        .route("/routes", post(routing_service))
        .with_state(asked.clone());
    let service = serve(service).await;
    let walks =
        WalkSource::new(format!("http://{service}/routes"), "other-key".to_string()).unwrap();
    let server = start_with(Some(walks)).await;

    assert_error(server, walk_to(37.808983), StatusCode::BAD_GATEWAY).await;
    assert!(asked.lock().unwrap().is_empty());
}

#[tokio::test]
async fn reports_a_routing_service_that_refuses_the_connection() {
    let unused = unused_address().await;
    let walks = WalkSource::new(format!("http://{unused}/routes"), KEY.to_string()).unwrap();
    let server = start_with(Some(walks)).await;
    assert_error(server, walk_to(37.808983), StatusCode::BAD_GATEWAY).await;
}

#[tokio::test]
async fn does_not_follow_a_redirect_of_the_routing_service() {
    // The address that a redirect names would get the key and the places.
    let asked = Asked::default();
    let other = Router::new()
        .route("/routes", post(routing_service))
        .with_state(asked.clone());
    let other = serve(other).await;
    let redirecting = Router::new().route(
        "/routes",
        post(move || async move {
            (
                StatusCode::TEMPORARY_REDIRECT,
                [("Location", format!("http://{other}/routes"))],
            )
        }),
    );
    let redirecting = serve(redirecting).await;
    let walks = WalkSource::new(format!("http://{redirecting}/routes"), KEY.to_string()).unwrap();
    let server = start_with(Some(walks)).await;

    assert_error(server, walk_to(37.808983), StatusCode::BAD_GATEWAY).await;
    assert!(asked.lock().unwrap().is_empty());
}

#[tokio::test]
async fn a_walk_error_names_neither_the_key_nor_the_places() {
    let unused = unused_address().await;
    let walks =
        WalkSource::new(format!("http://{unused}/routes"), "private-key".to_string()).unwrap();
    let from = Place {
        latitude: 37.8113,
        longitude: -122.2662,
    };
    let to = Place {
        latitude: 37.808983,
        longitude: -122.26786,
    };
    let message = match walks.walk(from, to).await {
        Ok(Walk { .. }) => panic!("the request succeeded"),
        Err(error) => error.to_string(),
    };
    for part in ["private-key", "37.8", "122.2"] {
        assert!(!message.contains(part), "{message}");
    }
}

#[test]
fn a_key_that_is_empty_or_holds_a_line_break_is_refused() {
    let url = "https://routes.example/route".to_string();
    for key in ["", "key\n", "a key"] {
        assert!(
            WalkSource::new(url.clone(), key.to_string()).is_err(),
            "{key:?}"
        );
    }
    assert!(WalkSource::new(url, "key".to_string()).is_ok());
}

#[test]
fn a_routing_address_must_be_an_http_address() {
    for address in ["routes.example/route", "ftp://routes.example/route"] {
        assert!(
            WalkSource::new(address.to_string(), KEY.to_string()).is_err(),
            "{address}"
        );
    }
}
