//! Keeps a timetable for each agency that the setup call covers: fetches it,
//! fetches it again each day, and checks the copy.

use std::collections::HashMap;
use std::fmt;
use std::io::Write;
use std::sync::{Arc, RwLock};
use std::time::Duration;

use serde::Serialize;

use crate::feed::{AGENCY_PLACEHOLDER, FeedSource};
use crate::timetable::{Fit, Timetable};

/// A copy is fetched again when it is this old.
pub const REFRESH_SECS: i64 = 24 * 3600;

/// How often the server looks whether a copy is due.  A fetch that failed
/// is tried again after this time.
const PASS_INTERVAL: Duration = Duration::from_secs(600);

/// A copy is checked against the live feed once.  When the feed holds too
/// few trips to judge by, as at night, the check is tried again after this
/// time.
const FIT_RETRY_SECS: i64 = 3600;

/// The fewest trips of a live feed that the check judges a timetable by.
const MIN_TRIPS_TO_JUDGE: usize = 10;

/// An agency's timetable is several megabytes, so the fetch gets more time
/// than a request that a client waits for.
const FETCH_TIMEOUT: Duration = Duration::from_secs(120);

/// The largest zip file that is taken.  AC Transit's was 8 MB in December
/// 2026.  A source that sends more is given up on, so that a broken or a
/// false source cannot fill the server's memory.
pub const MAX_ZIP_BYTES: usize = 64 * 1024 * 1024;

/// The longest agency code.  The departures call has the same limit.
const MAX_AGENCY_LEN: usize = 8;

/// The longest word for the kind of transit.
const MAX_VIA_CHARS: usize = 16;

/// Where the timetables come from: one address for each agency.
// Not `Debug`: the address can hold a key and must not be printed.
#[derive(Clone)]
pub struct TimetableSource {
    client: reqwest::Client,
    url_template: String,
}

#[derive(Debug)]
pub enum FetchError {
    /// The request failed or timed out.
    Request(reqwest::Error),
    /// The source answered with a status other than success.
    Status(reqwest::StatusCode),
    /// The body is larger than `MAX_ZIP_BYTES`.
    TooLarge,
}

impl fmt::Display for FetchError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            FetchError::Request(error) => {
                write!(f, "request failed: {error}")?;
                // reqwest's own message does not say why; its sources do.
                let mut source = std::error::Error::source(error);
                while let Some(cause) = source {
                    write!(f, ": {cause}")?;
                    source = cause.source();
                }
                Ok(())
            }
            FetchError::Status(status) => write!(f, "the source answered {status}"),
            FetchError::TooLarge => write!(
                f,
                "the file is larger than {} MB",
                MAX_ZIP_BYTES / (1024 * 1024)
            ),
        }
    }
}

impl std::error::Error for FetchError {}

impl TimetableSource {
    /// `url_template` is the address of an agency's GTFS zip file, with
    /// `{agency}` where the agency's code goes.
    pub fn new(url_template: String) -> Result<Self, String> {
        if !url_template.contains(AGENCY_PLACEHOLDER) {
            return Err(format!(
                "the timetable address has no {AGENCY_PLACEHOLDER} placeholder"
            ));
        }
        // The messages do not repeat the address: it can hold a key.
        let sample = url_template.replace(AGENCY_PLACEHOLDER, "agency");
        match reqwest::Url::parse(&sample) {
            Ok(url) if matches!(url.scheme(), "http" | "https") => {}
            Ok(_) => {
                return Err("the timetable address is not an http or https address".to_string());
            }
            Err(error) => return Err(format!("the timetable address is not valid: {error}")),
        }
        // The address is an explicit setting.  A proxy variable in the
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

    /// Fetches the zip file of `agency`.
    ///
    /// `agency` is put into the address as it is.  An agency's code holds
    /// only letters and digits.
    pub async fn fetch(&self, agency: &str) -> Result<Vec<u8>, FetchError> {
        let url = self.url_template.replace(AGENCY_PLACEHOLDER, agency);
        // The address is left out of the errors: it can hold a key.
        let mut response = self
            .client
            .get(url)
            .send()
            .await
            .map_err(|error| FetchError::Request(error.without_url()))?;
        if !response.status().is_success() {
            return Err(FetchError::Status(response.status()));
        }
        let mut body = Vec::new();
        while let Some(part) = response
            .chunk()
            .await
            .map_err(|error| FetchError::Request(error.without_url()))?
        {
            if body.len() + part.len() > MAX_ZIP_BYTES {
                return Err(FetchError::TooLarge);
            }
            body.extend_from_slice(&part);
        }
        Ok(body)
    }
}

/// An agency that the setup call covers.
#[derive(Clone, Debug, PartialEq)]
pub struct AgencySetting {
    /// The agency's code at the feed source and at the timetable source.
    pub code: String,
    /// The word for the kind of transit on the dial, such as `BART`.
    pub via: Option<String>,
}

/// What the server holds for one agency.
#[derive(Default)]
struct TimetableCopy {
    timetable: Option<Arc<Timetable>>,
    /// When the timetable was fetched, in seconds since the Unix epoch.
    fetched: Option<i64>,
    /// How the timetable fits the live feed.  `None` until a feed with
    /// enough trips was read.
    fit: Option<Fit>,
    /// When the live feed was last asked for the check.
    fit_tried: Option<i64>,
    /// Why the last fetch failed.  `None` after a fetch that worked.
    fetch_error: Option<String>,
}

/// An agency with its timetable, for making targets.
#[derive(Clone)]
pub struct CoveredAgency {
    pub code: String,
    pub via: Option<String>,
    pub timetable: Arc<Timetable>,
}

/// The state of one agency's timetable, as the status call gives it.
#[derive(Debug, PartialEq, Serialize)]
pub struct TimetableStatus {
    pub agency: String,
    /// When the server fetched its copy, in seconds since the Unix epoch.
    /// Null when it has none.
    pub fetched: Option<i64>,
    /// The first and the last day on which the timetable has a service,
    /// as `YYYY-MM-DD`.
    pub first_day: Option<String>,
    pub last_day: Option<String>,
    /// How many of the ids in the agency's live feed the timetable holds.
    /// Null until a feed with enough trips was read.
    pub feed: Option<Fit>,
    /// What is wrong with the copy, one sentence for each problem.
    pub problems: Vec<String>,
}

/// The timetables of the agencies that the setup call covers.
pub struct Timetables {
    agencies: Vec<AgencySetting>,
    copies: RwLock<HashMap<String, TimetableCopy>>,
}

/// Whether the timetable does not belong to the feed: it holds fewer than
/// half of the feed's trips, or fewer than nine in ten of its stops.
fn is_poor(fit: &Fit) -> bool {
    fit.trips.found * 2 < fit.trips.of || fit.stops.found * 10 < fit.stops.of * 9
}

fn log(line: fmt::Arguments<'_>) {
    // `eprintln!` would panic when standard error is closed.
    let _ = writeln!(std::io::stderr(), "{line}");
}

impl Timetables {
    pub fn new(agencies: Vec<AgencySetting>) -> Self {
        Self {
            agencies,
            copies: RwLock::default(),
        }
    }

    /// Reads the agencies from a setting such as `BA=BART,AC`: the codes,
    /// separated by commas, each with an optional word for the kind of
    /// transit after `=`.
    pub fn from_setting(setting: &str) -> Result<Self, String> {
        let mut agencies: Vec<AgencySetting> = Vec::new();
        for item in setting.split(',').map(str::trim) {
            let (code, via) = match item.split_once('=') {
                Some((code, via)) => (code.trim(), Some(via.trim())),
                None => (item, None),
            };
            if code.is_empty()
                || code.len() > MAX_AGENCY_LEN
                || !code.chars().all(|c| c.is_ascii_alphanumeric())
            {
                return Err(format!("{code:?} is not an agency code"));
            }
            if agencies.iter().any(|agency| agency.code == code) {
                return Err(format!("the agency {code} is named twice"));
            }
            if let Some(via) = via
                && (via.is_empty()
                    || via.chars().count() > MAX_VIA_CHARS
                    || via.chars().any(char::is_control))
            {
                return Err(format!(
                    "the word after {code}= is empty or longer than {MAX_VIA_CHARS} characters"
                ));
            }
            agencies.push(AgencySetting {
                code: code.to_string(),
                via: via.map(str::to_string),
            });
        }
        Ok(Self::new(agencies))
    }

    pub fn agencies(&self) -> &[AgencySetting] {
        &self.agencies
    }

    /// Takes `timetable` as the copy of `agency`, fetched at `now`.
    pub fn put(&self, agency: &str, timetable: Timetable, now: i64) {
        let mut copies = self.copies.write().unwrap();
        copies.insert(
            agency.to_string(),
            TimetableCopy {
                timetable: Some(Arc::new(timetable)),
                fetched: Some(now),
                ..TimetableCopy::default()
            },
        );
    }

    /// The agencies that have a timetable, in the order of the setting.
    pub fn covered(&self) -> Vec<CoveredAgency> {
        let copies = self.copies.read().unwrap();
        self.agencies
            .iter()
            .filter_map(|agency| {
                let timetable = copies.get(&agency.code)?.timetable.clone()?;
                Some(CoveredAgency {
                    code: agency.code.clone(),
                    via: agency.via.clone(),
                    timetable,
                })
            })
            .collect()
    }

    /// The state of each agency's timetable at `now`.
    pub fn status(&self, now: i64) -> Vec<TimetableStatus> {
        let copies = self.copies.read().unwrap();
        let none = TimetableCopy::default();
        self.agencies
            .iter()
            .map(|agency| {
                let copy = copies.get(&agency.code).unwrap_or(&none);
                let timetable = copy.timetable.as_deref();
                let day = |day: Option<crate::timetable::Date>| day.map(|day| day.to_string());
                TimetableStatus {
                    agency: agency.code.clone(),
                    fetched: copy.fetched,
                    first_day: day(timetable.and_then(Timetable::first_day)),
                    last_day: day(timetable.and_then(Timetable::last_day)),
                    feed: copy.fit,
                    problems: problems(&agency.code, copy, now),
                }
            })
            .collect()
    }

    /// One pass: fetches each timetable that is missing or due, and checks
    /// each new copy against the agency's live feed.
    ///
    /// What is wrong with a copy is written to standard error once: its
    /// days when it is fetched, and its fit when the feed has been read.
    pub async fn refresh(&self, source: &TimetableSource, feeds: &FeedSource, clock: fn() -> i64) {
        for agency in &self.agencies {
            let code = agency.code.as_str();
            let due = {
                let copies = self.copies.read().unwrap();
                copies
                    .get(code)
                    .and_then(|copy| copy.fetched)
                    .is_none_or(|fetched| clock() - fetched >= REFRESH_SECS)
            };
            if due {
                match fetch_timetable(source, code).await {
                    Ok(timetable) => {
                        log(format_args!(
                            "timetable of agency {code}: fetched, {} stops, {} lines",
                            timetable.stop_count(),
                            timetable.line_count(),
                        ));
                        for problem in day_problems(code, &timetable, clock()) {
                            log(format_args!("{problem}"));
                        }
                        self.put(code, timetable, clock());
                    }
                    Err(reason) => {
                        // The fetch is tried again at each pass.  A failure
                        // that stays the same is written once.
                        let is_new = {
                            let mut copies = self.copies.write().unwrap();
                            let copy = copies.entry(code.to_string()).or_default();
                            let is_new = copy.fetch_error.as_deref() != Some(reason.as_str());
                            copy.fetch_error = Some(reason.clone());
                            is_new
                        };
                        if is_new {
                            log(format_args!("timetable of agency {code}: {reason}"));
                        }
                    }
                }
            }
            let to_check = {
                let copies = self.copies.read().unwrap();
                copies.get(code).and_then(|copy| {
                    let tried_lately = copy
                        .fit_tried
                        .is_some_and(|tried| clock() - tried < FIT_RETRY_SECS);
                    (copy.fit.is_none() && !tried_lately)
                        .then(|| copy.timetable.clone())
                        .flatten()
                })
            };
            let Some(timetable) = to_check else {
                continue;
            };
            // A feed that cannot be read leaves the copy unchecked.
            let fit = feeds
                .fetch(code)
                .await
                .ok()
                .map(|feed| timetable.fit(&feed))
                .filter(|fit| fit.trips.of >= MIN_TRIPS_TO_JUDGE);
            {
                let mut copies = self.copies.write().unwrap();
                // A newer copy may have come while the feed was read.
                let Some(copy) = copies.get_mut(code).filter(|copy| {
                    copy.timetable
                        .as_ref()
                        .is_some_and(|held| Arc::ptr_eq(held, &timetable))
                }) else {
                    continue;
                };
                copy.fit_tried = Some(clock());
                copy.fit = fit;
            }
            if let Some(problem) = fit.and_then(|fit| fit_problem(code, &fit)) {
                log(format_args!("{problem}"));
            }
        }
    }

    /// Keeps the timetables fresh for as long as the server runs.
    pub async fn keep_fresh(
        self: Arc<Self>,
        source: TimetableSource,
        feeds: FeedSource,
        clock: fn() -> i64,
    ) {
        loop {
            self.refresh(&source, &feeds, clock).await;
            tokio::time::sleep(PASS_INTERVAL).await;
        }
    }
}

/// Fetches and reads the timetable of `agency`.
async fn fetch_timetable(source: &TimetableSource, agency: &str) -> Result<Timetable, String> {
    let bytes = source
        .fetch(agency)
        .await
        .map_err(|error| error.to_string())?;
    // Reading a large timetable takes part of a second, which is too long
    // for a thread that also answers requests.
    tokio::task::spawn_blocking(move || Timetable::from_zip(&bytes))
        .await
        .map_err(|error| format!("the timetable could not be read: {error}"))?
        .map_err(|error| error.to_string())
}

/// What the days of `timetable` say against its use at `now`.
fn day_problems(agency: &str, timetable: &Timetable, now: i64) -> Vec<String> {
    let mut problems = Vec::new();
    if let Some(day) = timetable.last_day().filter(|_| timetable.is_over(now)) {
        problems.push(format!("the timetable of {agency} ended on {day}"));
    }
    if let Some(day) = timetable
        .first_day()
        .filter(|_| timetable.starts_later(now))
    {
        problems.push(format!("the timetable of {agency} begins on {day}"));
    }
    problems
}

/// The sentence for a timetable that does not belong to the live feed.
fn fit_problem(agency: &str, fit: &Fit) -> Option<String> {
    is_poor(fit).then(|| {
        format!(
            "the timetable of {agency} does not fit the live feed: \
             it holds {} of the feed's {} trips and {} of its {} stops",
            fit.trips.found, fit.trips.of, fit.stops.found, fit.stops.of,
        )
    })
}

/// What is wrong with the copy of `agency` at `now`.
fn problems(agency: &str, copy: &TimetableCopy, now: i64) -> Vec<String> {
    let mut problems = Vec::new();
    match &copy.timetable {
        None => problems.push(format!("no timetable of {agency} has been fetched")),
        Some(timetable) => {
            problems.extend(day_problems(agency, timetable, now));
            problems.extend(copy.fit.and_then(|fit| fit_problem(agency, &fit)));
        }
    }
    if let Some(reason) = &copy.fetch_error {
        problems.push(format!(
            "the last fetch of the timetable of {agency} failed: {reason}"
        ));
    }
    problems
}
