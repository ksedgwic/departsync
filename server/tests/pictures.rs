//! The colour of a line's picture: what is taken from a picture, and how a
//! picture is fetched, with a local server in place of the one that has
//! the pictures.

mod common;

use std::collections::{BTreeMap, BTreeSet};
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use axum::Router;
use axum::extract::{Path, State};
use axum::http::StatusCode;
use axum::http::header::LOCATION;
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use departsync_server::pictures::{MAX_PICTURE_BYTES, PictureError, PictureSource, main_colour};
use reqwest::Url;

use common::{png_rgba, sign};

/// The colour of the sign that the stand-in has.
const BLUE: [u8; 3] = [0x00, 0x2f, 0x87];
const GREEN: [u8; 3] = [0x00, 0x83, 0x3e];
const WHITE: [u8; 3] = [255, 255, 255];

/// A picture of one row with `count` pixels of each `colour` and `alpha`.
fn row(parts: &[(usize, [u8; 3], u8)]) -> Vec<u8> {
    let pixels: Vec<[u8; 4]> = parts
        .iter()
        .flat_map(|&(count, colour, alpha)| {
            std::iter::repeat_n([colour[0], colour[1], colour[2], alpha], count)
        })
        .collect();
    png_rgba(pixels.len() as u32, 1, &pixels)
}

/// A picture of one row of `width` pixels in another kind of PNG.
fn row_of_kind(
    width: u32,
    kind: png::ColorType,
    depth: png::BitDepth,
    palette: Option<(&[u8], &[u8])>,
    data: &[u8],
) -> Vec<u8> {
    let mut picture = Vec::new();
    let mut encoder = png::Encoder::new(&mut picture, width, 1);
    encoder.set_color(kind);
    encoder.set_depth(depth);
    if let Some((palette, alphas)) = palette {
        encoder.set_palette(palette.to_vec());
        encoder.set_trns(alphas.to_vec());
    }
    let mut writer = encoder.write_header().unwrap();
    writer.write_image_data(data).unwrap();
    writer.finish().unwrap();
    picture
}

fn colour_of(picture: &[u8]) -> Option<String> {
    main_colour(picture)
}

#[test]
fn the_colour_of_a_sign_is_that_of_its_disc() {
    assert_eq!(colour_of(&sign(BLUE)).as_deref(), Some("#002f87"));
    assert_eq!(colour_of(&sign(GREEN)).as_deref(), Some("#00833e"));
    assert_eq!(
        colour_of(&sign([0xff, 0x9e, 0x16])).as_deref(),
        Some("#ff9e16")
    );
}

#[test]
fn the_most_common_colour_is_taken() {
    let picture = row(&[(2, GREEN, 255), (3, BLUE, 255), (1, [9, 9, 9], 255)]);
    assert_eq!(colour_of(&picture).as_deref(), Some("#002f87"));
    let picture = row(&[(3, GREEN, 255), (2, BLUE, 255), (1, [9, 9, 9], 255)]);
    assert_eq!(colour_of(&picture).as_deref(), Some("#00833e"));
}

#[test]
fn a_pixel_counts_when_it_is_nearly_opaque() {
    let picture = row(&[(2, GREEN, 255), (3, BLUE, 199)]);
    assert_eq!(colour_of(&picture).as_deref(), Some("#00833e"));
    let picture = row(&[(2, GREEN, 255), (3, BLUE, 200)]);
    assert_eq!(colour_of(&picture).as_deref(), Some("#002f87"));
}

#[test]
fn a_white_pixel_does_not_count() {
    for white in [WHITE, [225, 225, 225], [225, 255, 240]] {
        let picture = row(&[(2, GREEN, 255), (3, white, 255)]);
        assert_eq!(colour_of(&picture).as_deref(), Some("#00833e"), "{white:?}");
    }
    // One part below the limit makes a colour of it.
    let picture = row(&[(2, GREEN, 255), (3, [225, 224, 225], 255)]);
    assert_eq!(colour_of(&picture).as_deref(), Some("#e1e0e1"));
    let picture = row(&[(2, GREEN, 255), (3, [255, 255, 0], 255)]);
    assert_eq!(colour_of(&picture).as_deref(), Some("#ffff00"));
}

#[test]
fn a_picture_without_a_colour_gives_none() {
    assert_eq!(colour_of(&row(&[(4, BLUE, 0), (2, GREEN, 199)])), None);
    assert_eq!(colour_of(&row(&[(4, WHITE, 255)])), None);
    assert_eq!(colour_of(&row(&[(4, WHITE, 255), (2, BLUE, 100)])), None);
}

#[test]
fn each_kind_of_png_is_read() {
    use png::BitDepth::{Eight, One, Sixteen, Two};
    use png::ColorType::{Grayscale, GrayscaleAlpha, Indexed, Rgb};

    let grey = row_of_kind(3, Grayscale, Eight, None, &[0x80, 0x80, 0x10]);
    assert_eq!(colour_of(&grey).as_deref(), Some("#808080"));

    // Seven black pixels and a white one.
    let black_and_white = row_of_kind(8, Grayscale, One, None, &[0b0001_0000]);
    assert_eq!(colour_of(&black_and_white).as_deref(), Some("#000000"));

    let grey_and_alpha = row_of_kind(
        5,
        GrayscaleAlpha,
        Eight,
        None,
        &[0x80, 255, 0x80, 255, 0x10, 0, 0x10, 0, 0x10, 0],
    );
    assert_eq!(colour_of(&grey_and_alpha).as_deref(), Some("#808080"));

    let colours = row_of_kind(
        3,
        Rgb,
        Eight,
        None,
        &[0, 0x2f, 0x87, 0, 0x2f, 0x87, 9, 9, 9],
    );
    assert_eq!(colour_of(&colours).as_deref(), Some("#002f87"));

    let colours_of_16_bits = row_of_kind(
        2,
        Rgb,
        Sixteen,
        None,
        &[
            0x12, 0xab, 0x34, 0xcd, 0x56, 0xef, 0x12, 0xab, 0x34, 0xcd, 0x56, 0xef,
        ],
    );
    assert_eq!(colour_of(&colours_of_16_bits).as_deref(), Some("#123456"));

    // The palette: transparent black, the blue, white.
    let palette: &[u8] = &[0, 0, 0, 0x00, 0x2f, 0x87, 255, 255, 255];
    let alphas: &[u8] = &[0, 255, 255];
    let with_a_palette = row_of_kind(
        9,
        Indexed,
        Eight,
        Some((palette, alphas)),
        &[0, 0, 0, 0, 1, 1, 2, 2, 2],
    );
    assert_eq!(colour_of(&with_a_palette).as_deref(), Some("#002f87"));

    // Four pixels in a byte: transparent, transparent, blue, white.
    let with_a_small_palette =
        row_of_kind(4, Indexed, Two, Some((palette, alphas)), &[0b00_00_01_10]);
    assert_eq!(colour_of(&with_a_small_palette).as_deref(), Some("#002f87"));
}

#[test]
fn bytes_that_are_no_picture_give_none() {
    let whole = sign(BLUE);
    let cases: [&[u8]; 6] = [
        b"",
        b"not a picture",
        b"<svg xmlns=\"http://www.w3.org/2000/svg\"/>",
        b"\x89PNG\r\n\x1a\n",
        &whole[..whole.len() / 2],
        b"\xff\xd8\xff\xe0\x00\x10JFIF\x00",
    ];
    for bytes in cases {
        assert_eq!(colour_of(bytes), None, "{} bytes", bytes.len());
    }
}

#[test]
fn a_picture_with_too_many_pixels_is_not_read() {
    let square = |width: u32, height: u32| {
        let pixels = vec![[0x00, 0x2f, 0x87, 255]; (width * height) as usize];
        png_rgba(width, height, &pixels)
    };
    assert_eq!(colour_of(&square(256, 256)).as_deref(), Some("#002f87"));
    assert_eq!(colour_of(&square(257, 256)), None);
    assert_eq!(colour_of(&square(256, 257)), None);
}

/// What the stand-in was asked for: how often each picture.
#[derive(Default)]
struct Asked(Mutex<BTreeMap<String, usize>>);

impl Asked {
    fn count(&self, name: &str) -> usize {
        self.0.lock().unwrap().get(name).copied().unwrap_or(0)
    }

    /// Counts a request for the picture, and returns how often it has been
    /// asked for with this one.
    fn add(&self, name: &str) -> usize {
        let mut asked = self.0.lock().unwrap();
        let count = asked.entry(name.to_string()).or_default();
        *count += 1;
        *count
    }
}

/// The sign with bytes after its end, `len` bytes in all.
fn sign_of_len(len: usize) -> Vec<u8> {
    let mut picture = sign(BLUE);
    assert!(picture.len() <= len);
    picture.resize(len, 0);
    picture
}

/// Stands in for the server that has the pictures.  The name chooses the
/// answer: `sign` is the blue sign and `green` the green one, `gone` has
/// the status 404, `text` is no picture, `moved` is a redirect to `sign`,
/// `late` is an error the first time and the sign after it, `full` is the
/// sign in the longest size that the server reads and `long` is one byte
/// longer, `never` does not answer, and `first` and `second` each get the
/// sign only when the other one has been asked for as well.
async fn picture(State(asked): State<Arc<Asked>>, Path(name): Path<String>) -> Response {
    let count = asked.add(&name);
    match name.as_str() {
        "sign" => sign(BLUE).into_response(),
        "green" => sign(GREEN).into_response(),
        "text" => "not a picture".into_response(),
        "moved" => (StatusCode::FOUND, [(LOCATION, "/pictures/sign")]).into_response(),
        "late" if count == 1 => StatusCode::INTERNAL_SERVER_ERROR.into_response(),
        "late" => sign(BLUE).into_response(),
        "full" => sign_of_len(MAX_PICTURE_BYTES).into_response(),
        "long" => sign_of_len(MAX_PICTURE_BYTES + 1).into_response(),
        "never" => {
            tokio::time::sleep(Duration::from_secs(60)).await;
            sign(BLUE).into_response()
        }
        "first" | "second" => {
            let both_asked = async {
                while asked.count("first") == 0 || asked.count("second") == 0 {
                    tokio::time::sleep(Duration::from_millis(10)).await;
                }
            };
            match tokio::time::timeout(Duration::from_secs(2), both_asked).await {
                Ok(()) => sign(BLUE).into_response(),
                Err(_) => StatusCode::INTERNAL_SERVER_ERROR.into_response(),
            }
        }
        _ => StatusCode::NOT_FOUND.into_response(),
    }
}

/// The stand-in, and what it was asked for.
struct Started {
    server: SocketAddr,
    asked: Arc<Asked>,
}

impl Started {
    fn address(&self, name: &str) -> Url {
        Url::parse(&format!("http://{}/pictures/{name}", self.server)).unwrap()
    }
}

async fn start() -> Started {
    let asked = Arc::new(Asked::default());
    let router = Router::new()
        .route("/pictures/{name}", get(picture))
        .with_state(asked.clone());
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let server = listener.local_addr().unwrap();
    tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
    Started { server, asked }
}

#[tokio::test]
async fn a_picture_is_fetched_once() {
    let started = start().await;
    let source = PictureSource::new().unwrap();

    for _ in 0..3 {
        let colour = source.colour(&started.address("sign")).await;
        assert_eq!(colour.unwrap(), "#002f87");
    }
    assert_eq!(started.asked.count("sign"), 1);

    // Another picture has its own colour.
    let colour = source.colour(&started.address("green")).await;
    assert_eq!(colour.unwrap(), "#00833e");

    // Another source has not fetched the picture yet.
    let other = PictureSource::new().unwrap();
    assert_eq!(
        other.colour(&started.address("sign")).await.unwrap(),
        "#002f87"
    );
    assert_eq!(started.asked.count("sign"), 2);
}

#[tokio::test]
async fn a_picture_that_gave_no_colour_is_fetched_again() {
    let started = start().await;
    let source = PictureSource::new().unwrap();

    let first = source.colour(&started.address("late")).await;
    assert!(
        matches!(first, Err(PictureError::Status(status)) if status == 500),
        "{first:?}"
    );
    let second = source.colour(&started.address("late")).await;
    assert_eq!(second.unwrap(), "#002f87");
    let third = source.colour(&started.address("late")).await;
    assert_eq!(third.unwrap(), "#002f87");
    assert_eq!(started.asked.count("late"), 2);
}

#[tokio::test]
async fn a_picture_that_cannot_be_read_gives_the_reason() {
    let started = start().await;
    let source = PictureSource::new().unwrap();
    let reason = async |name: &str| {
        let colour = source.colour(&started.address(name)).await;
        colour.expect_err(name).to_string()
    };

    assert_eq!(
        reason("gone").await,
        "the answer has the status 404 Not Found"
    );
    assert_eq!(
        reason("text").await,
        "no colour can be taken from the picture"
    );
    assert_eq!(
        reason("long").await,
        "the picture is longer than 65536 bytes"
    );

    // A redirect is not followed.
    assert_eq!(reason("moved").await, "the answer has the status 302 Found");
    assert_eq!(started.asked.count("sign"), 0);

    // Nothing listens at the address.
    let unused = {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        listener.local_addr().unwrap()
    };
    let address = Url::parse(&format!("http://{unused}/pictures/of-line-n.png")).unwrap();
    let told = source.colour(&address).await.unwrap_err().to_string();
    assert!(told.starts_with("request failed: "), "{told}");
    // The reason names no address.
    assert!(!told.contains("of-line-n"), "{told}");
    assert!(!told.contains("/pictures"), "{told}");
}

#[tokio::test]
async fn a_picture_of_the_longest_size_is_read() {
    let started = start().await;
    let source = PictureSource::new().unwrap();
    let colour = source.colour(&started.address("full")).await;
    assert_eq!(colour.unwrap(), "#002f87");
}

#[tokio::test]
async fn the_pictures_are_fetched_at_the_same_time() {
    let started = start().await;
    let source = PictureSource::new().unwrap();
    let names = ["first", "second", "gone", "green"];
    let addresses: BTreeSet<Url> = names.iter().map(|name| started.address(name)).collect();

    let colours = source.colours(addresses).await;

    let colour = |name: &str| match &colours[&started.address(name)] {
        Ok(colour) => colour.clone(),
        Err(error) => error.to_string(),
    };
    assert_eq!(colours.len(), 4);
    assert_eq!(colour("first"), "#002f87");
    assert_eq!(colour("second"), "#002f87");
    assert_eq!(colour("green"), "#00833e");
    assert_eq!(colour("gone"), "the answer has the status 404 Not Found");

    // The colours are held: nothing is fetched for them again.
    let again = source
        .colours(BTreeSet::from([started.address("first")]))
        .await;
    assert_eq!(
        again[&started.address("first")].as_deref().ok(),
        Some("#002f87")
    );
    assert_eq!(started.asked.count("first"), 1);
}

#[tokio::test]
async fn a_picture_that_does_not_come_is_given_up_on() {
    let started = start().await;
    let source = PictureSource::new().unwrap();
    let asked_at = Instant::now();

    let colour = source.colour(&started.address("never")).await;

    assert!(
        matches!(colour, Err(PictureError::Request(_))),
        "{colour:?}"
    );
    let waited = asked_at.elapsed();
    assert!(
        waited >= Duration::from_secs(2) && waited <= Duration::from_secs(10),
        "{waited:?}"
    );
}
