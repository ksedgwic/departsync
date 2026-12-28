//! Fetches the GTFS-realtime trip-update feed of one agency.

use std::fmt;
use std::time::Duration;

use prost::Message;

use crate::gtfs_rt::FeedMessage;

/// The place in the feed address that is replaced by the agency's code.
pub const AGENCY_PLACEHOLDER: &str = "{agency}";

/// The longest agency code.  511.org's codes have two letters; the limit
/// leaves room for the codes of other sources.
const MAX_AGENCY_LEN: usize = 8;

/// Whether `code` can be an agency's code at the feed source: letters and
/// digits, at most [`MAX_AGENCY_LEN`].  A code is put into the feed's
/// address as it is, so it holds no other character.
pub fn is_agency_code(code: &str) -> bool {
    !code.is_empty()
        && code.len() <= MAX_AGENCY_LEN
        && code.chars().all(|c| c.is_ascii_alphanumeric())
}

/// A client waits for the answer while the feed is fetched, so a slow
/// source is given up on.
const FETCH_TIMEOUT: Duration = Duration::from_secs(10);

/// Where the feeds come from: one address for each agency.
// Not `Debug`: the address can hold a key and must not be printed.
#[derive(Clone)]
pub struct FeedSource {
    client: reqwest::Client,
    url_template: String,
}

#[derive(Debug)]
pub enum FeedError {
    /// The request failed or timed out.
    Request(reqwest::Error),
    /// The source answered with a status other than success.
    Status(reqwest::StatusCode),
    /// The body is not a GTFS-realtime message.
    Decode(prost::DecodeError),
    /// The body has no feed header.  An empty body decodes without an
    /// error and is found by this.
    NoHeader,
}

impl fmt::Display for FeedError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            FeedError::Request(error) => {
                write!(f, "request failed: {error}")?;
                // reqwest's own message does not say why; its sources do.
                let mut source = std::error::Error::source(error);
                while let Some(cause) = source {
                    write!(f, ": {cause}")?;
                    source = cause.source();
                }
                Ok(())
            }
            FeedError::Status(status) => write!(f, "the source answered {status}"),
            FeedError::Decode(error) => write!(f, "not a GTFS-realtime feed: {error}"),
            FeedError::NoHeader => write!(f, "not a GTFS-realtime feed: no header"),
        }
    }
}

impl std::error::Error for FeedError {}

impl FeedSource {
    /// `url_template` is the feed's address with `{agency}` where the
    /// agency's code goes.
    pub fn new(url_template: String) -> Result<Self, String> {
        if !url_template.contains(AGENCY_PLACEHOLDER) {
            return Err(format!(
                "the feed address has no {AGENCY_PLACEHOLDER} placeholder"
            ));
        }
        // The messages do not repeat the address: it can hold a key.
        let sample = url_template.replace(AGENCY_PLACEHOLDER, "agency");
        match reqwest::Url::parse(&sample) {
            Ok(url) if matches!(url.scheme(), "http" | "https") => {}
            Ok(_) => return Err("the feed address is not an http or https address".to_string()),
            Err(error) => return Err(format!("the feed address is not valid: {error}")),
        }
        // The feed address is an explicit setting.  A proxy variable in the
        // environment must not change where the request and its key go.
        // Without `referer(false)` a redirect of the source would pass the
        // address, with its key, on to the place that it names.
        let client = reqwest::Client::builder()
            .no_proxy()
            .referer(false)
            .timeout(FETCH_TIMEOUT)
            .user_agent(concat!("departsync-server/", env!("CARGO_PKG_VERSION")))
            .build()
            .map_err(|error| format!("cannot set up the HTTP client: {error}"))?;
        Ok(Self {
            client,
            url_template,
        })
    }

    /// Fetches and decodes the feed of `agency`.
    ///
    /// `agency` is put into the address as it is.  The caller checks it
    /// with [`is_agency_code`].
    pub async fn fetch(&self, agency: &str) -> Result<FeedMessage, FeedError> {
        let url = self.url_template.replace(AGENCY_PLACEHOLDER, agency);
        // The address is left out of the errors: it can hold a key.
        let response = self
            .client
            .get(url)
            .send()
            .await
            .map_err(|error| FeedError::Request(error.without_url()))?;
        if !response.status().is_success() {
            return Err(FeedError::Status(response.status()));
        }
        let body = response
            .bytes()
            .await
            .map_err(|error| FeedError::Request(error.without_url()))?;
        let feed = FeedMessage::decode(body).map_err(FeedError::Decode)?;
        if feed.header.is_none() {
            return Err(FeedError::NoHeader);
        }
        Ok(feed)
    }
}
