use std::env;
use std::process::ExitCode;

use departsync_server::access::AccessToken;
use departsync_server::api::{AppState, router};
use departsync_server::feed::FeedSource;
use departsync_server::walk::{GOOGLE_ROUTES_URL, WalkSource};

/// The address the server listens on.
const LISTEN_VAR: &str = "DEPARTSYNC_LISTEN";
const DEFAULT_LISTEN: &str = "127.0.0.1:8650";

/// The address of the trip-update feeds, with `{agency}` where the
/// agency's code goes.
const FEED_URL_VAR: &str = "DEPARTSYNC_FEED_URL";

/// A file that holds the key for Google's Routes API.  The walk call
/// needs it.
const GOOGLE_KEY_FILE_VAR: &str = "DEPARTSYNC_GOOGLE_KEY_FILE";

/// A file that holds the access token.  With it the server answers only
/// the requests that carry the token.
const ACCESS_TOKEN_FILE_VAR: &str = "DEPARTSYNC_ACCESS_TOKEN_FILE";

#[tokio::main]
async fn main() -> ExitCode {
    match run().await {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("departsync-server: {error}");
            ExitCode::FAILURE
        }
    }
}

async fn run() -> Result<(), String> {
    let feed_url = env::var(FEED_URL_VAR).map_err(|_| format!("{FEED_URL_VAR} is not set"))?;
    let feeds = FeedSource::new(feed_url).map_err(|error| format!("{FEED_URL_VAR}: {error}"))?;
    let walks = match env::var(GOOGLE_KEY_FILE_VAR) {
        Ok(path) if !path.is_empty() => Some(walk_source(&path)?),
        _ => {
            eprintln!("departsync-server: no walk call: {GOOGLE_KEY_FILE_VAR} is not set");
            None
        }
    };
    let access = AccessToken::from_setting(env::var_os(ACCESS_TOKEN_FILE_VAR))
        .map_err(|error| format!("{ACCESS_TOKEN_FILE_VAR}: {error}"))?;
    if access.is_none() {
        eprintln!("departsync-server: anyone may ask: {ACCESS_TOKEN_FILE_VAR} is not set");
    }
    let listen = env::var(LISTEN_VAR).unwrap_or_else(|_| DEFAULT_LISTEN.to_string());
    let listener = tokio::net::TcpListener::bind(&listen)
        .await
        .map_err(|error| format!("cannot listen on {listen}: {error}"))?;
    eprintln!("departsync-server: listening on {listen}");
    axum::serve(listener, router(AppState::new(feeds, walks, access)))
        .await
        .map_err(|error| format!("the server stopped: {error}"))
}

/// The routing service with the key from the file at `key_file`.
fn walk_source(key_file: &str) -> Result<WalkSource, String> {
    let key = std::fs::read_to_string(key_file)
        .map_err(|error| format!("{GOOGLE_KEY_FILE_VAR}: the file cannot be read: {error}"))?;
    WalkSource::new(GOOGLE_ROUTES_URL.to_string(), key.trim().to_string())
        .map_err(|error| format!("{GOOGLE_KEY_FILE_VAR}: {error}"))
}
