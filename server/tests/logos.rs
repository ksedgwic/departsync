//! The agencies' logos: the directory that holds them, and the logo call
//! over HTTP.

use std::ffi::OsString;
use std::net::SocketAddr;
use std::path::PathBuf;

use axum::Router;
use axum::http::StatusCode;
use departsync_server::access::AccessToken;
use departsync_server::api::{AppState, router};
use departsync_server::feed::FeedSource;
use departsync_server::logos::{Logos, MAX_LOGO_BYTES};
use serde_json::Value;

const TOKEN: &str = "test-token";

/// The first bytes of every PNG file.
const PNG_SIGNATURE: &[u8] = b"\x89PNG\r\n\x1a\n";

/// The bytes of a made-up logo file.  The server reads only the first
/// bytes, so the rest is no picture.
fn logo_bytes(rest: &str) -> Vec<u8> {
    [PNG_SIGNATURE, rest.as_bytes()].concat()
}

/// An empty directory for the test `test`.
fn empty_directory(test: &str) -> PathBuf {
    let directory = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(format!("logos-{test}"));
    let _ = std::fs::remove_dir_all(&directory);
    std::fs::create_dir(&directory).unwrap();
    directory
}

/// A directory for the test `test` that holds `files`, each a name and the
/// file's bytes.
fn directory_with(test: &str, files: &[(&str, Vec<u8>)]) -> PathBuf {
    let directory = empty_directory(test);
    for (name, bytes) in files {
        std::fs::write(directory.join(name), bytes).unwrap();
    }
    directory
}

fn agencies(logos: &Logos) -> Vec<&str> {
    logos.agencies().collect()
}

#[test]
fn a_file_named_by_an_agency_code_is_the_agencys_logo() {
    let directory = directory_with(
        "by-code",
        &[
            ("BA.png", logo_bytes("trains")),
            ("AC.png", logo_bytes("buses")),
        ],
    );
    let logos = Logos::read(&directory).unwrap();
    assert_eq!(agencies(&logos), ["AC", "BA"]);
    assert_eq!(logos.of("BA").unwrap(), logo_bytes("trains"));
    assert_eq!(logos.of("AC").unwrap(), logo_bytes("buses"));
    assert_eq!(logos.of("SF"), None);
}

#[test]
fn a_file_with_another_name_is_passed_over() {
    let directory = directory_with(
        "other-names",
        &[
            ("BA.png", logo_bytes("trains")),
            // Not PNG files by their names, so their content is not read.
            ("README", b"about the logos".to_vec()),
            ("BA.svg", b"<svg/>".to_vec()),
            ("BA.png.old", b"an older file".to_vec()),
            ("BA.PNG", b"another ending".to_vec()),
            // No agency codes before the ending.
            (".png", b"no code".to_vec()),
            ("A C.png", b"a space".to_vec()),
            ("A-C.png", b"a hyphen".to_vec()),
            ("A.C.png", b"a dot".to_vec()),
            ("ABCDEFGHI.png", b"nine characters".to_vec()),
        ],
    );
    std::fs::create_dir(directory.join("older")).unwrap();
    let logos = Logos::read(&directory).unwrap();
    assert_eq!(agencies(&logos), ["BA"]);
}

#[test]
fn a_code_keeps_its_letters_case() {
    let directory = directory_with("case", &[("ba.png", logo_bytes("small letters"))]);
    let logos = Logos::read(&directory).unwrap();
    assert_eq!(agencies(&logos), ["ba"]);
    assert_eq!(logos.of("BA"), None);
}

#[test]
fn a_code_has_up_to_eight_characters() {
    let directory = directory_with("eight", &[("ABCDEFG8.png", logo_bytes("long code"))]);
    let logos = Logos::read(&directory).unwrap();
    assert_eq!(agencies(&logos), ["ABCDEFG8"]);
}

#[test]
fn an_empty_directory_has_no_logos() {
    let logos = Logos::read(&empty_directory("empty")).unwrap();
    assert!(agencies(&logos).is_empty());
}

#[test]
fn a_logo_file_that_is_no_png_file_is_an_error() {
    let directory = directory_with(
        "no-png",
        &[
            ("BA.png", logo_bytes("trains")),
            ("AC.png", b"<svg/>".to_vec()),
        ],
    );
    let error = Logos::read(&directory).err().unwrap();
    assert_eq!(error, "AC.png is not a PNG file");
}

#[test]
fn an_empty_logo_file_is_an_error() {
    let directory = directory_with("empty-file", &[("BA.png", Vec::new())]);
    let error = Logos::read(&directory).err().unwrap();
    assert_eq!(error, "BA.png is not a PNG file");
}

#[test]
fn a_logo_file_starts_with_all_eight_bytes_of_a_png_file() {
    let directory = directory_with("whole-start", &[("BA.png", PNG_SIGNATURE.to_vec())]);
    let logos = Logos::read(&directory).unwrap();
    assert_eq!(logos.of("BA").unwrap(), PNG_SIGNATURE);

    for count in 1..PNG_SIGNATURE.len() {
        // The first bytes of a PNG file, and then other ones.
        let bytes = [&PNG_SIGNATURE[..count], b"other bytes"].concat();
        let directory = directory_with("part-of-start", &[("BA.png", bytes)]);
        let error = Logos::read(&directory).err().unwrap();
        assert_eq!(error, "BA.png is not a PNG file", "{count} bytes");
    }
}

#[test]
fn a_logo_file_of_the_largest_size_is_taken() {
    let mut bytes = logo_bytes("");
    bytes.resize(MAX_LOGO_BYTES as usize, b'x');
    let directory = directory_with("largest", &[("BA.png", bytes.clone())]);
    let logos = Logos::read(&directory).unwrap();
    assert_eq!(logos.of("BA").unwrap(), bytes);
}

#[test]
fn a_logo_file_above_the_largest_size_is_an_error() {
    let mut bytes = logo_bytes("");
    bytes.resize(MAX_LOGO_BYTES as usize + 1, b'x');
    let directory = directory_with("too-large", &[("BA.png", bytes)]);
    let error = Logos::read(&directory).err().unwrap();
    assert_eq!(error, "BA.png has more than 65536 bytes");
}

#[test]
fn a_directory_that_is_missing_is_an_error() {
    let directory = empty_directory("missing").join("not-there");
    let error = Logos::read(&directory).err().unwrap();
    assert!(
        error.starts_with("the directory cannot be read: "),
        "{error}"
    );
}

#[test]
fn a_logo_file_that_is_a_directory_is_an_error() {
    let directory = empty_directory("directory-as-file");
    std::fs::create_dir(directory.join("BA.png")).unwrap();
    let error = Logos::read(&directory).err().unwrap();
    assert_eq!(error, "BA.png is not a file");
}

#[cfg(unix)]
#[test]
fn a_link_to_a_logo_file_is_followed() {
    let directory = empty_directory("link");
    let elsewhere = empty_directory("link-elsewhere");
    std::fs::write(elsewhere.join("bart.png"), logo_bytes("trains")).unwrap();
    std::os::unix::fs::symlink(elsewhere.join("bart.png"), directory.join("BA.png")).unwrap();
    let logos = Logos::read(&directory).unwrap();
    assert_eq!(logos.of("BA").unwrap(), logo_bytes("trains"));
}

#[cfg(unix)]
#[test]
fn a_link_to_a_file_above_the_largest_size_is_an_error() {
    let directory = empty_directory("link-too-large");
    let elsewhere = empty_directory("link-too-large-elsewhere");
    let mut bytes = logo_bytes("");
    bytes.resize(MAX_LOGO_BYTES as usize + 1, b'x');
    std::fs::write(elsewhere.join("bart.png"), bytes).unwrap();
    std::os::unix::fs::symlink(elsewhere.join("bart.png"), directory.join("BA.png")).unwrap();
    let error = Logos::read(&directory).err().unwrap();
    assert_eq!(error, "BA.png has more than 65536 bytes");
}

#[cfg(unix)]
#[test]
fn a_link_to_what_is_no_file_is_an_error() {
    // A device that gives bytes without an end.
    let directory = empty_directory("link-device");
    std::os::unix::fs::symlink("/dev/zero", directory.join("BA.png")).unwrap();
    let error = Logos::read(&directory).err().unwrap();
    assert_eq!(error, "BA.png is not a file");

    // A link to nothing.
    let directory = empty_directory("link-nothing");
    std::os::unix::fs::symlink("not-there", directory.join("BA.png")).unwrap();
    let error = Logos::read(&directory).err().unwrap();
    assert!(error.starts_with("BA.png cannot be read: "), "{error}");
}

#[test]
fn the_setting_names_the_directory() {
    let directory = directory_with("setting", &[("BA.png", logo_bytes("trains"))]);
    let logos = Logos::from_setting(Some(directory.into_os_string()))
        .unwrap()
        .unwrap();
    assert_eq!(agencies(&logos), ["BA"]);
}

#[test]
fn without_the_setting_there_are_no_logos() {
    assert!(Logos::from_setting(None).unwrap().is_none());
    assert!(
        Logos::from_setting(Some(OsString::new()))
            .unwrap()
            .is_none()
    );
}

#[test]
fn a_setting_that_names_no_directory_is_an_error() {
    let directory = empty_directory("setting-missing").join("not-there");
    assert!(Logos::from_setting(Some(directory.into_os_string())).is_err());
}

async fn serve(router: Router) -> SocketAddr {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let address = listener.local_addr().unwrap();
    tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
    address
}

/// The server with `logos`, and with `token` as its access token or
/// without one.  The logo call asks no feed source.
async fn start(logos: Logos, token: Option<&str>) -> SocketAddr {
    let state = AppState {
        feeds: FeedSource::new("http://127.0.0.1:9/feed?agency={agency}".to_string()).unwrap(),
        walks: None,
        setup: None,
        logos,
        access: token.map(|token| AccessToken::new(token.to_string()).unwrap()),
        clock: || 0,
    };
    serve(router(state)).await
}

/// The server with made-up logos of two agencies.
async fn start_with_two(test: &str, token: Option<&str>) -> SocketAddr {
    let directory = directory_with(
        test,
        &[
            ("BA.png", logo_bytes("trains")),
            ("AC.png", logo_bytes("buses")),
        ],
    );
    start(Logos::read(&directory).unwrap(), token).await
}

async fn get(server: SocketAddr, path_and_query: &str, token: Option<&str>) -> reqwest::Response {
    // Without `no_proxy` a proxy variable in the environment would send
    // the request away from this machine.
    let client = reqwest::Client::builder().no_proxy().build().unwrap();
    let mut request = client.get(format!("http://{server}{path_and_query}"));
    if let Some(token) = token {
        request = request.header("Authorization", format!("Bearer {token}"));
    }
    request.send().await.unwrap()
}

/// The status and the error sentence of an answer that is no logo.
async fn refusal(server: SocketAddr, path_and_query: &str) -> (StatusCode, String) {
    let response = get(server, path_and_query, None).await;
    let status = response.status();
    let body: Value = response.json().await.unwrap();
    (status, body["error"].as_str().unwrap().to_string())
}

#[tokio::test]
async fn the_logo_call_answers_with_the_agencys_file() {
    let server = start_with_two("call", None).await;
    for (agency, rest) in [("BA", "trains"), ("AC", "buses")] {
        let response = get(server, &format!("/v1/logo?agency={agency}"), None).await;
        assert_eq!(response.status(), StatusCode::OK);
        assert_eq!(response.headers()["content-type"], "image/png");
        assert_eq!(response.bytes().await.unwrap(), logo_bytes(rest));
    }
}

#[tokio::test]
async fn an_agency_without_a_logo_is_not_found() {
    let server = start_with_two("call-not-found", None).await;
    for agency in ["SF", "ba", "BA2"] {
        assert_eq!(
            refusal(server, &format!("/v1/logo?agency={agency}")).await,
            (
                StatusCode::NOT_FOUND,
                "this server has no logo for the agency".to_string()
            ),
            "{agency}"
        );
    }
}

#[tokio::test]
async fn a_server_without_logos_finds_none() {
    let server = start(Logos::default(), None).await;
    assert_eq!(
        refusal(server, "/v1/logo?agency=BA").await,
        (
            StatusCode::NOT_FOUND,
            "this server has no logo for the agency".to_string()
        )
    );
}

#[tokio::test]
async fn a_logo_request_without_an_agency_is_refused() {
    let server = start_with_two("call-no-agency", None).await;
    for path_and_query in ["/v1/logo", "/v1/logo?agency=", "/v1/logo?stop=900201"] {
        assert_eq!(
            refusal(server, path_and_query).await,
            (
                StatusCode::BAD_REQUEST,
                "the agency parameter is missing".to_string()
            ),
            "{path_and_query}"
        );
    }
}

#[tokio::test]
async fn a_logo_request_with_no_agency_code_is_refused() {
    let server = start_with_two("call-no-code", None).await;
    for agency in ["..%2FBA", "BA.png", "B%20A", "ABCDEFGHI", "B%C3%84"] {
        assert_eq!(
            refusal(server, &format!("/v1/logo?agency={agency}")).await,
            (
                StatusCode::BAD_REQUEST,
                "the agency parameter is not an agency code".to_string()
            ),
            "{agency}"
        );
    }
}

#[tokio::test]
async fn a_logo_request_with_the_agency_twice_is_refused() {
    let server = start_with_two("call-twice", None).await;
    assert_eq!(
        refusal(server, "/v1/logo?agency=BA&agency=AC").await,
        (
            StatusCode::BAD_REQUEST,
            "the parameters cannot be read".to_string()
        )
    );
}

#[tokio::test]
async fn the_logo_call_needs_the_access_token() {
    let server = start_with_two("call-token", Some(TOKEN)).await;
    let path_and_query = "/v1/logo?agency=BA";
    let response = get(server, path_and_query, None).await;
    assert_eq!(response.status(), StatusCode::UNAUTHORIZED);
    let response = get(server, path_and_query, Some("another-token")).await;
    assert_eq!(response.status(), StatusCode::UNAUTHORIZED);
    let response = get(server, path_and_query, Some(TOKEN)).await;
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(response.bytes().await.unwrap(), logo_bytes("trains"));
}

#[tokio::test]
async fn the_logo_call_takes_get_only() {
    let server = start_with_two("call-method", None).await;
    let client = reqwest::Client::builder().no_proxy().build().unwrap();
    let response = client
        .post(format!("http://{server}/v1/logo?agency=BA"))
        .send()
        .await
        .unwrap();
    assert_eq!(response.status(), StatusCode::METHOD_NOT_ALLOWED);
}
