use std::env;
use std::process::ExitCode;
use std::sync::Arc;

use departsync_server::access::AccessToken;
use departsync_server::api::{AppState, Setup, router, system_time};
use departsync_server::colours::ColourStore;
use departsync_server::feed::FeedSource;
use departsync_server::logos::Logos;
use departsync_server::places::{GOOGLE_PLACES_URL, PlaceSource};
use departsync_server::timetables::{TimetableSource, Timetables};
use departsync_server::transit::TransitSource;
use departsync_server::walk::{GOOGLE_ROUTES_URL, WalkSource};

/// The address the server listens on.
const LISTEN_VAR: &str = "DEPARTSYNC_LISTEN";
const DEFAULT_LISTEN: &str = "127.0.0.1:8650";

/// The address of the trip-update feeds, with `{agency}` where the
/// agency's code goes.
const FEED_URL_VAR: &str = "DEPARTSYNC_FEED_URL";

/// A file that holds the key for Google's Routes API and Places API.  The
/// walk call and the setup call need it.
const GOOGLE_KEY_FILE_VAR: &str = "DEPARTSYNC_GOOGLE_KEY_FILE";

/// The address of the agencies' GTFS zip files, with `{agency}` where the
/// agency's code goes.  The setup call needs it.
const TIMETABLE_URL_VAR: &str = "DEPARTSYNC_TIMETABLE_URL";

/// The agencies that the setup call covers, as in `BA=BART,AC`.
const AGENCIES_VAR: &str = "DEPARTSYNC_AGENCIES";

/// A file in which the setup call keeps the colours of the lines.  The
/// server writes it.
const LINE_COLOURS_FILE_VAR: &str = "DEPARTSYNC_LINE_COLOURS_FILE";

/// A directory that holds the agencies' logos, one PNG file for each agency.
const LOGO_DIR_VAR: &str = "DEPARTSYNC_LOGO_DIR";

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
    let google_key = match env::var(GOOGLE_KEY_FILE_VAR) {
        Ok(path) if !path.is_empty() => Some(google_key(&path)?),
        _ => None,
    };
    let walks = match &google_key {
        Some(key) => Some(
            WalkSource::new(GOOGLE_ROUTES_URL.to_string(), key.clone())
                .map_err(|error| format!("{GOOGLE_KEY_FILE_VAR}: {error}"))?,
        ),
        None => {
            eprintln!("departsync-server: no walk call: {GOOGLE_KEY_FILE_VAR} is not set");
            None
        }
    };
    let setup = setup(google_key, &feeds)?;
    let logos = logos()?;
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
    axum::serve(
        listener,
        router(AppState::new(feeds, walks, setup, logos, access)),
    )
    .await
    .map_err(|error| format!("the server stopped: {error}"))
}

/// The key in the file at `key_file`.
fn google_key(key_file: &str) -> Result<String, String> {
    let key = std::fs::read_to_string(key_file)
        .map_err(|error| format!("{GOOGLE_KEY_FILE_VAR}: the file cannot be read: {error}"))?;
    Ok(key.trim().to_string())
}

/// The agencies' logos.  A line at the start names the agencies that have
/// one, because a file with another name is passed over without a word.
fn logos() -> Result<Logos, String> {
    let logos = Logos::from_setting(env::var_os(LOGO_DIR_VAR))
        .map_err(|error| format!("{LOGO_DIR_VAR}: {error}"))?;
    let Some(logos) = logos else {
        eprintln!("departsync-server: no logos: {LOGO_DIR_VAR} is not set");
        return Ok(Logos::default());
    };
    let agencies: Vec<&str> = logos.agencies().collect();
    if agencies.is_empty() {
        eprintln!("departsync-server: no logos: the directory holds no logo file");
    } else {
        eprintln!("departsync-server: logos of {}", agencies.join(", "));
    }
    Ok(logos)
}

/// What the setup call needs, when the settings ask for the call.  It also
/// starts the task that fetches the timetables.
fn setup(google_key: Option<String>, feeds: &FeedSource) -> Result<Option<Setup>, String> {
    let setting = |name| {
        env::var(name)
            .ok()
            .filter(|value: &String| !value.is_empty())
    };
    let (url, agencies) = match (setting(TIMETABLE_URL_VAR), setting(AGENCIES_VAR)) {
        (Some(url), Some(agencies)) => (url, agencies),
        (None, None) => {
            eprintln!("departsync-server: no setup call: {TIMETABLE_URL_VAR} is not set");
            return Ok(None);
        }
        (Some(_), None) => {
            return Err(format!(
                "{TIMETABLE_URL_VAR} is set and {AGENCIES_VAR} is not"
            ));
        }
        (None, Some(_)) => {
            return Err(format!(
                "{AGENCIES_VAR} is set and {TIMETABLE_URL_VAR} is not"
            ));
        }
    };
    let key = google_key.ok_or(format!(
        "{TIMETABLE_URL_VAR}: the setup call also needs {GOOGLE_KEY_FILE_VAR}"
    ))?;
    let source =
        TimetableSource::new(url).map_err(|error| format!("{TIMETABLE_URL_VAR}: {error}"))?;
    let timetables = Arc::new(
        Timetables::from_setting(&agencies).map_err(|error| format!("{AGENCIES_VAR}: {error}"))?,
    );
    let places = PlaceSource::new(GOOGLE_PLACES_URL.to_string(), key.clone())
        .map_err(|error| format!("{GOOGLE_KEY_FILE_VAR}: {error}"))?;
    let transit = TransitSource::new(GOOGLE_ROUTES_URL.to_string(), key)
        .map_err(|error| format!("{GOOGLE_KEY_FILE_VAR}: {error}"))?;
    let colours = match setting(LINE_COLOURS_FILE_VAR) {
        Some(file) => ColourStore::open(file.into())
            .map_err(|error| format!("{LINE_COLOURS_FILE_VAR}: {error}"))?,
        None => {
            eprintln!(
                "departsync-server: line colours are not kept over a restart: \
                 {LINE_COLOURS_FILE_VAR} is not set"
            );
            ColourStore::in_memory()
        }
    };
    // The server answers its other calls while the timetables are fetched.
    tokio::spawn(
        timetables
            .clone()
            .keep_fresh(source, feeds.clone(), system_time),
    );
    Ok(Some(Setup {
        places,
        transit,
        timetables,
        colours: Arc::new(colours),
    }))
}
