use std::env;
use std::process::ExitCode;

use departsync_server::api::{AppState, router};
use departsync_server::feed::FeedSource;

/// The address the server listens on.
const LISTEN_VAR: &str = "DEPARTSYNC_LISTEN";
const DEFAULT_LISTEN: &str = "127.0.0.1:8650";

/// The address of the trip-update feeds, with `{agency}` where the
/// agency's code goes.
const FEED_URL_VAR: &str = "DEPARTSYNC_FEED_URL";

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
    let listen = env::var(LISTEN_VAR).unwrap_or_else(|_| DEFAULT_LISTEN.to_string());
    let listener = tokio::net::TcpListener::bind(&listen)
        .await
        .map_err(|error| format!("cannot listen on {listen}: {error}"))?;
    eprintln!("departsync-server: listening on {listen}");
    axum::serve(listener, router(AppState::new(feeds)))
        .await
        .map_err(|error| format!("the server stopped: {error}"))
}
