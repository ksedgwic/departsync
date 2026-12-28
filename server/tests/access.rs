//! The access token over HTTP, with local servers in place of the feed
//! source and the routing service.

use std::net::SocketAddr;
use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};

use axum::extract::State;
use axum::http::StatusCode;
use axum::routing::{get, post};
use axum::{Json, Router};
use departsync_server::access::AccessToken;
use departsync_server::api::{AppState, router};
use departsync_server::feed::FeedSource;
use departsync_server::logos::Logos;
use departsync_server::walk::WalkSource;
use serde_json::{Value, json};

const TOKEN: &str = "test-token";

const BART_FEED_TIME: i64 = 1798135207;

const DEPARTURES: &str = "/v1/departures?agency=BA&stop=900201";

/// How often a stand-in was asked.
type Asked = Arc<AtomicUsize>;

/// The server, and how often it asked its feed source and its routing
/// service.
struct Started {
    server: SocketAddr,
    feeds_asked: Asked,
    routes_asked: Asked,
}

impl Started {
    /// How often the feed source and the routing service were asked.
    fn asked(&self) -> (usize, usize) {
        (
            self.feeds_asked.load(Ordering::SeqCst),
            self.routes_asked.load(Ordering::SeqCst),
        )
    }
}

async fn serve(router: Router) -> SocketAddr {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let address = listener.local_addr().unwrap();
    tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
    address
}

async fn feed_source(State(asked): State<Asked>) -> Vec<u8> {
    asked.fetch_add(1, Ordering::SeqCst);
    let path = format!("{}/tests/data/bart.pb", env!("CARGO_MANIFEST_DIR"));
    std::fs::read(&path).unwrap_or_else(|error| panic!("{path}: {error}"))
}

async fn routing_service(State(asked): State<Asked>) -> Json<Value> {
    asked.fetch_add(1, Ordering::SeqCst);
    Json(json!({"routes": [{"distanceMeters": 371, "duration": "298s"}]}))
}

/// The server with `token` as its access token, or without one.
async fn start(token: Option<&str>) -> Started {
    let feeds_asked = Asked::default();
    let routes_asked = Asked::default();
    let source = Router::new()
        .route("/feed", get(feed_source))
        .with_state(feeds_asked.clone());
    let source = serve(source).await;
    let service = Router::new()
        .route("/routes", post(routing_service))
        .with_state(routes_asked.clone());
    let service = serve(service).await;
    let state = AppState {
        feeds: FeedSource::new(format!("http://{source}/feed?agency={{agency}}")).unwrap(),
        walks: Some(
            WalkSource::new(format!("http://{service}/routes"), "key".to_string()).unwrap(),
        ),
        setup: None,
        logos: Logos::default(),
        access: token.map(|token| AccessToken::new(token.to_string()).unwrap()),
        clock: || BART_FEED_TIME,
    };
    Started {
        server: serve(router(state)).await,
        feeds_asked,
        routes_asked,
    }
}

/// The answer to a request with `authorization` as its `Authorization`
/// header.  The request has the body `body` when there is one.
async fn ask(
    server: SocketAddr,
    method: &str,
    path_and_query: &str,
    authorization: Option<&str>,
    body: Option<String>,
) -> reqwest::Response {
    // Without `no_proxy` a proxy variable in the environment would send
    // the request away from this machine.
    let client = reqwest::Client::builder().no_proxy().build().unwrap();
    let method = reqwest::Method::from_bytes(method.as_bytes()).unwrap();
    let mut request = client.request(method, format!("http://{server}{path_and_query}"));
    if let Some(body) = body {
        request = request
            .header("Content-Type", "application/json")
            .body(body);
    }
    if let Some(authorization) = authorization {
        request = request.header("Authorization", authorization);
    }
    request.send().await.unwrap()
}

async fn status(
    server: SocketAddr,
    method: &str,
    path_and_query: &str,
    authorization: Option<&str>,
    body: Option<String>,
) -> StatusCode {
    let response = ask(server, method, path_and_query, authorization, body).await;
    StatusCode::from_u16(response.status().as_u16()).unwrap()
}

fn walk_request() -> Option<String> {
    let request = json!({
        "from": {"latitude": 37.8113, "longitude": -122.2662},
        "to": {"latitude": 37.808983, "longitude": -122.26786},
    });
    Some(request.to_string())
}

#[tokio::test]
async fn a_request_with_the_token_is_answered() {
    let started = start(Some(TOKEN)).await;
    let authorization = Some("Bearer test-token");
    let response = ask(started.server, "GET", DEPARTURES, authorization, None).await;

    assert_eq!(response.status().as_u16(), 200);
    let answer: Value = response.json().await.unwrap();
    assert!(!answer["departures"].as_array().unwrap().is_empty());
    assert_eq!(started.asked(), (1, 0));
}

#[tokio::test]
async fn a_request_without_the_token_is_refused() {
    let started = start(Some(TOKEN)).await;
    let response = ask(started.server, "GET", DEPARTURES, None, None).await;

    assert_eq!(response.status().as_u16(), 401);
    assert_eq!(response.headers()["WWW-Authenticate"], "Bearer");
    let answer: Value = response.json().await.unwrap();
    assert!(answer["error"].is_string());
    assert!(answer.get("departures").is_none());
    // The feed source was not asked for a request that is refused.
    assert_eq!(started.asked(), (0, 0));
}

#[tokio::test]
async fn a_request_with_another_token_is_refused() {
    let started = start(Some(TOKEN)).await;
    for authorization in [
        "Bearer test-toke",
        "Bearer test-token2",
        "Basic test-token",
        "",
    ] {
        assert_eq!(
            status(started.server, "GET", DEPARTURES, Some(authorization), None).await,
            StatusCode::UNAUTHORIZED,
            "{authorization:?}"
        );
    }
    assert_eq!(started.asked(), (0, 0));
}

#[tokio::test]
async fn a_walk_request_without_the_token_does_not_reach_the_routing_service() {
    let started = start(Some(TOKEN)).await;
    let server = started.server;

    assert_eq!(
        status(server, "POST", "/v1/walk", None, walk_request()).await,
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        status(
            server,
            "POST",
            "/v1/walk",
            Some("Bearer other"),
            walk_request()
        )
        .await,
        StatusCode::UNAUTHORIZED
    );
    // The token is asked for before the body is read.
    assert_eq!(
        status(
            server,
            "POST",
            "/v1/walk",
            None,
            Some("not JSON".to_string())
        )
        .await,
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(started.asked(), (0, 0));

    let authorization = Some("Bearer test-token");
    assert_eq!(
        status(server, "POST", "/v1/walk", authorization, walk_request()).await,
        StatusCode::OK
    );
    assert_eq!(started.asked(), (0, 1));
}

#[tokio::test]
async fn a_refused_request_does_not_learn_which_addresses_are_calls() {
    let started = start(Some(TOKEN)).await;
    let server = started.server;

    // A call with its own method, a call with another method, and an
    // address that is no call get the same answer.
    for (method, path_and_query) in [
        ("GET", DEPARTURES),
        ("POST", DEPARTURES),
        ("DELETE", "/v1/walk"),
        ("OPTIONS", "/v1/walk"),
        ("POST", "/v1/setup"),
        ("GET", "/v1/timetables"),
        ("GET", "/v1/other"),
        ("GET", "/"),
    ] {
        let response = ask(server, method, path_and_query, None, None).await;
        let asked = format!("{method} {path_and_query}");
        assert_eq!(response.status().as_u16(), 401, "{asked}");
        assert_eq!(response.headers()["WWW-Authenticate"], "Bearer", "{asked}");
        // `Allow` would list the methods of a call.
        assert!(response.headers().get("Allow").is_none(), "{asked}");
        let answer: Value = response.json().await.unwrap();
        assert!(answer["error"].is_string(), "{asked}");
    }

    // With the token the three are told apart.
    let authorization = Some("Bearer test-token");
    assert_eq!(
        status(server, "POST", DEPARTURES, authorization, None).await,
        StatusCode::METHOD_NOT_ALLOWED
    );
    assert_eq!(
        status(server, "GET", "/v1/other", authorization, None).await,
        StatusCode::NOT_FOUND
    );
    assert_eq!(started.asked(), (0, 0));
}

#[tokio::test]
async fn a_server_without_a_token_answers_every_request() {
    let started = start(None).await;
    let server = started.server;

    assert_eq!(
        status(server, "GET", DEPARTURES, None, None).await,
        StatusCode::OK
    );
    assert_eq!(
        status(server, "GET", DEPARTURES, Some("Bearer any"), None).await,
        StatusCode::OK
    );
    assert_eq!(
        status(server, "POST", "/v1/walk", None, walk_request()).await,
        StatusCode::OK
    );
    assert_eq!(started.asked(), (2, 1));
}
