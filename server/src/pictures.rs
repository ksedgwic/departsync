//! The colour of the picture that the routing service names for a line.
//!
//! The Routes API gives some lines a picture beside the colour: a sign
//! with the line's letter.  For such a line the colour can be another one
//! than the sign's.  Muni's lines J and M have the same red as their
//! colour, and the N has nearly the same one, while each of the three
//! signs has a colour of its own.

use std::collections::{BTreeMap, BTreeSet};
use std::fmt;
use std::io::Cursor;
use std::sync::{Arc, Mutex, PoisonError};
use std::time::Duration;

use reqwest::Url;

/// A client waits for the setup's answer while a picture is fetched.
const PICTURE_TIMEOUT: Duration = Duration::from_secs(3);

/// A longer picture is not read.  The Routes API's pictures of lines are
/// below a kilobyte.
pub const MAX_PICTURE_BYTES: usize = 64 * 1024;

/// A picture with more pixels is not read.  The Routes API's pictures of
/// lines are 30 pixels wide and high.
const MAX_PICTURE_PIXELS: u64 = 256 * 256;

/// A pixel counts when it is at least this opaque.  The edge of a sign is
/// drawn with pixels that are partly transparent.
const MIN_ALPHA: u8 = 200;

/// A pixel whose red, green and blue are all at least this is taken as
/// white.  The letter on a sign is white.
const WHITE_FROM: u8 = 225;

/// The main colour of a picture in the PNG format, as `#rrggbb`: the most
/// common colour of its pixels that are neither transparent nor white.
/// `None` when the bytes are no such picture, when the picture is too large
/// or when it has no such pixel.
pub fn main_colour(picture: &[u8]) -> Option<String> {
    let mut decoder = png::Decoder::new(Cursor::new(picture));
    // Each kind of PNG is read as grey or as red, green and blue, with 8
    // bits each, with or without alpha.
    decoder.set_transformations(png::Transformations::normalize_to_color8());
    let mut reader = decoder.read_info().ok()?;
    let (width, height) = reader.info().size();
    if u64::from(width) * u64::from(height) > MAX_PICTURE_PIXELS {
        return None;
    }
    let mut pixels = vec![0; reader.output_buffer_size()?];
    let frame = reader.next_frame(&mut pixels).ok()?;
    if frame.bit_depth != png::BitDepth::Eight {
        return None;
    }
    let colour_and_alpha: fn(&[u8]) -> ([u8; 3], u8) = match frame.color_type {
        png::ColorType::Grayscale => |pixel| ([pixel[0]; 3], u8::MAX),
        png::ColorType::GrayscaleAlpha => |pixel| ([pixel[0]; 3], pixel[1]),
        png::ColorType::Rgb => |pixel| ([pixel[0], pixel[1], pixel[2]], u8::MAX),
        png::ColorType::Rgba => |pixel| ([pixel[0], pixel[1], pixel[2]], pixel[3]),
        png::ColorType::Indexed => return None,
    };
    let mut counts: BTreeMap<[u8; 3], u32> = BTreeMap::new();
    for pixel in pixels[..frame.buffer_size()].chunks_exact(frame.color_type.samples()) {
        let (colour, alpha) = colour_and_alpha(pixel);
        if alpha >= MIN_ALPHA && colour.iter().any(|part| *part < WHITE_FROM) {
            *counts.entry(colour).or_default() += 1;
        }
    }
    // Of two colours with the same count the same one is taken each time.
    let (colour, _) = counts.into_iter().max_by_key(|(_, count)| *count)?;
    Some(format!(
        "#{:02x}{:02x}{:02x}",
        colour[0], colour[1], colour[2]
    ))
}

/// Why a picture gave no colour.  The text names no address: a picture's
/// address names a line that a user's way rides.
#[derive(Debug)]
pub enum PictureError {
    /// The request failed or timed out.
    Request(reqwest::Error),
    /// The answer has a status other than success.
    Status(reqwest::StatusCode),
    /// The picture is longer than the server reads.
    TooLong,
    /// The bytes are no picture that `main_colour` takes a colour from.
    NoColour,
    /// The fetching stopped before its end.
    Stopped,
}

impl fmt::Display for PictureError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            PictureError::Request(error) => {
                write!(f, "request failed: {error}")?;
                // reqwest's own message does not say why; its sources do.
                let mut source = std::error::Error::source(error);
                while let Some(cause) = source {
                    write!(f, ": {cause}")?;
                    source = cause.source();
                }
                Ok(())
            }
            PictureError::Status(status) => write!(f, "the answer has the status {status}"),
            PictureError::TooLong => {
                write!(f, "the picture is longer than {MAX_PICTURE_BYTES} bytes")
            }
            PictureError::NoColour => write!(f, "no colour can be taken from the picture"),
            PictureError::Stopped => write!(f, "the fetching stopped before its end"),
        }
    }
}

impl std::error::Error for PictureError {}

/// Fetches the pictures of lines and holds each one's main colour.
#[derive(Clone)]
pub struct PictureSource {
    client: reqwest::Client,
    /// The colour of each picture that was read, under its address.  So a
    /// picture is fetched once while the server runs.  A picture that gave
    /// no colour is fetched again the next time.
    known: Arc<Mutex<BTreeMap<Url, String>>>,
}

impl PictureSource {
    pub fn new() -> Result<Self, String> {
        // A proxy variable in the environment or a redirect must not
        // change where the request goes.
        let client = reqwest::Client::builder()
            .no_proxy()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(PICTURE_TIMEOUT)
            .user_agent(concat!("departsync-server/", env!("CARGO_PKG_VERSION")))
            .build()
            .map_err(|error| format!("cannot set up the HTTP client: {error}"))?;
        Ok(Self {
            client,
            known: Arc::default(),
        })
    }

    fn known(&self, address: &Url) -> Option<String> {
        // A panic of another request leaves the colours as they were
        // before or after one picture's colour was added.
        let known = self.known.lock().unwrap_or_else(PoisonError::into_inner);
        known.get(address).cloned()
    }

    /// The main colour of the picture at `address`, as `#rrggbb`.
    pub async fn colour(&self, address: &Url) -> Result<String, PictureError> {
        if let Some(colour) = self.known(address) {
            return Ok(colour);
        }
        let mut response = self
            .client
            .get(address.clone())
            .send()
            .await
            .map_err(|error| PictureError::Request(error.without_url()))?;
        if !response.status().is_success() {
            return Err(PictureError::Status(response.status()));
        }
        let mut picture = Vec::new();
        while let Some(part) = response
            .chunk()
            .await
            .map_err(|error| PictureError::Request(error.without_url()))?
        {
            if picture.len() + part.len() > MAX_PICTURE_BYTES {
                return Err(PictureError::TooLong);
            }
            picture.extend_from_slice(&part);
        }
        let colour = main_colour(&picture).ok_or(PictureError::NoColour)?;
        self.known
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .insert(address.clone(), colour.clone());
        Ok(colour)
    }

    /// The main colour of each of the pictures, under its address.  The
    /// pictures are fetched at the same time, so all of them together take
    /// no longer than one timeout.
    pub async fn colours(
        &self,
        addresses: BTreeSet<Url>,
    ) -> BTreeMap<Url, Result<String, PictureError>> {
        let fetching: Vec<_> = addresses
            .into_iter()
            .map(|address| {
                let source = self.clone();
                let fetched = address.clone();
                let task = tokio::spawn(async move { source.colour(&fetched).await });
                (address, task)
            })
            .collect();
        let mut colours = BTreeMap::new();
        for (address, task) in fetching {
            let colour = task.await.unwrap_or(Err(PictureError::Stopped));
            colours.insert(address, colour);
        }
        colours
    }
}
