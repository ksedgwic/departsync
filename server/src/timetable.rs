//! An agency's timetable, read from a GTFS zip file.
//!
//! A routing service names a stop by its position and a line by its name.
//! The timetable gives the ids that the agency's live feed uses for them.

use std::borrow::Cow;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fmt;
use std::io::{self, Cursor, Read, Seek};

use serde::Serialize;

use crate::gtfs_rt::FeedMessage;
use crate::walk::Place;

/// How far a stop of the timetable may lie from the place that a routing
/// service gives for it.  A station's platforms lie some tens of metres
/// from the point that stands for the station.
pub const STOP_REACH_METRES: f64 = 300.0;

/// How far a bay or a gate of a terminal may lie from the first one that
/// the timetable lists.  Another place can have the same name.  The bays
/// of the Salesforce Transit Center lay up to 323 m apart in AC Transit's
/// timetable of December 2026.
const TERMINAL_REACH_METRES: f64 = 500.0;

/// How far apart, in degrees of the compass, the ways may lie in which the
/// trains of one direction leave two platforms of a station that are taken
/// together.  The platforms before a fork are together: at MacArthur the
/// northbound trains leave toward Ashby and toward Rockridge, 43 degrees
/// apart.  At Lake Merritt the trains that BART calls southbound leave one
/// platform toward Fruitvale and the other toward West Oakland, 163
/// degrees apart.
const SAME_WAY_DEGREES: f64 = 90.0;

/// The largest file of a timetable that is read, unpacked.  AC Transit's
/// `stop_times.txt` had 36 MB in December 2026.  A small zip file can
/// unpack to many gigabytes, so a longer file is refused.
const MAX_TABLE_BYTES: u64 = 512 * 1024 * 1024;

/// A stop: a bus stop on one side of the street, one platform of a
/// station, or one bay of a bus terminal.
#[derive(Clone, Debug, PartialEq)]
pub struct Stop {
    /// `stop_id`.
    pub id: String,
    pub name: String,
    pub place: Place,
    /// The station that the stop is a part of, as an index of the
    /// timetable's stations.  `None` for a stop that is no part of one.
    station: Option<u32>,
}

/// A line.
#[derive(Clone, Debug, PartialEq)]
pub struct Line {
    /// `route_id`.
    pub id: String,
    /// `route_short_name`, such as `12` or `Red-N`.  For a line without
    /// one it is `route_long_name`.
    pub name: String,
    /// `route_color` as `#rrggbb`, when the timetable gives one.
    pub colour: Option<String>,
    /// Whether the line's vehicles are trains: `route_type` 1, a subway or
    /// a metro, or 2, a railway.
    train: bool,
    /// Each order of calls that a trip of the line makes, once for each
    /// direction that the timetable names for such a trip.
    patterns: Vec<Pattern>,
}

/// A direction in which the trips of a line go, as `directions.txt` names
/// it.  GTFS has no such file.  The timetables that 511.org publishes have
/// one.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Direction {
    North,
    South,
    East,
    West,
    Inbound,
    Outbound,
}

impl Direction {
    const ALL: [Direction; 6] = [
        Direction::North,
        Direction::South,
        Direction::East,
        Direction::West,
        Direction::Inbound,
        Direction::Outbound,
    ];

    /// The direction that `word` names.  The case of its letters does not
    /// count.  `None` for any other word: some timetables call the way
    /// round a loop `Clockwise`.
    pub fn from_word(word: &str) -> Option<Direction> {
        Self::ALL
            .into_iter()
            .find(|direction| direction.word().eq_ignore_ascii_case(word))
    }

    /// The word for the direction, as the timetables write it.
    pub fn word(self) -> &'static str {
        match self {
            Direction::North => "North",
            Direction::South => "South",
            Direction::East => "East",
            Direction::West => "West",
            Direction::Inbound => "Inbound",
            Direction::Outbound => "Outbound",
        }
    }
}

/// One order of calls that trips of a line make.
#[derive(Clone, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
struct Pattern {
    /// The direction that the timetable names for these trips.  `None`
    /// when it names none, or one that `Direction` does not have.
    direction: Option<Direction>,
    calls: Vec<Call>,
}

/// One call of a trip at a stop.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
struct Call {
    /// The stop, as an index of the timetable's stops.
    stop: u32,
    /// Whether riders may get on.  A line to another city often only sets
    /// riders down at the stops on its way back.
    board: bool,
    /// Whether riders may get off.
    alight: bool,
}

/// Where a trip ends.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct TripEnd {
    /// The last stop, as an index of the timetable's stops.
    stop: u32,
    /// For a trip that calls at its last stop earlier as well, such as one
    /// that goes round a loop: the larger of that earlier call's
    /// `stop_sequence` and its place in the trip, counted from 1.
    earlier_call: Option<u32>,
}

/// Where a trip with these calls ends.  The calls are in the order of the
/// trip, each with its `stop_sequence`.  `None` for a trip of one call,
/// which takes nobody anywhere, and for a trip in which two calls have the
/// same number.
fn trip_end(calls: &[(u32, Call)]) -> Option<TripEnd> {
    let (&(_, last), before) = calls.split_last()?;
    if before.is_empty() {
        return None;
    }
    // Two calls with one number have no order.
    if calls.windows(2).any(|pair| pair[0].0 == pair[1].0) {
        return None;
    }
    // The numbers grow along the trip, so the latest earlier call at the
    // stop has the largest.
    let earlier_call = before
        .iter()
        .enumerate()
        .rev()
        .find(|(_, (_, call))| call.stop == last.stop)
        .map(|(place, &(sequence, _))| sequence.max(place as u32 + 1));
    Some(TripEnd {
        stop: last.stop,
        earlier_call,
    })
}

/// A day of the calendar.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub struct Date {
    year: i64,
    month: i64,
    day: i64,
}

impl Date {
    /// The day that `text` names in GTFS's form, `YYYYMMDD`.
    pub fn from_gtfs(text: &str) -> Option<Date> {
        if text.len() != 8 || !text.bytes().all(|b| b.is_ascii_digit()) {
            return None;
        }
        let date = Date {
            year: text[..4].parse().ok()?,
            month: text[4..6].parse().ok()?,
            day: text[6..].parse().ok()?,
        };
        ((1..=12).contains(&date.month) && (1..=31).contains(&date.day)).then_some(date)
    }

    /// The day in UTC of a time in seconds since the Unix epoch.
    pub fn of_utc(time: i64) -> Date {
        // The reverse of `start_utc`: the days are counted from the first
        // of March of a year that 400 divides.
        let days = time.div_euclid(86_400) + 719_468;
        let era = days.div_euclid(146_097);
        let day_of_era = days.rem_euclid(146_097);
        let year_of_era =
            (day_of_era - day_of_era / 1_460 + day_of_era / 36_524 - day_of_era / 146_096) / 365;
        let day_of_year = day_of_era - (365 * year_of_era + year_of_era / 4 - year_of_era / 100);
        let month_from_march = (5 * day_of_year + 2) / 153;
        let month = (month_from_march + 2) % 12 + 1;
        Date {
            year: era * 400 + year_of_era + i64::from(month <= 2),
            month,
            day: day_of_year - (153 * month_from_march + 2) / 5 + 1,
        }
    }

    /// The seconds since the Unix epoch at which the day begins in UTC.
    fn start_utc(self) -> i64 {
        // The count of days of the proleptic Gregorian calendar, with the
        // year taken to begin in March so that the leap day comes last.
        let year = if self.month <= 2 {
            self.year - 1
        } else {
            self.year
        };
        let era = year.div_euclid(400);
        let year_of_era = year.rem_euclid(400);
        let month_from_march = (self.month + 9) % 12;
        let day_of_year = (153 * month_from_march + 2) / 5 + self.day - 1;
        let day_of_era = year_of_era * 365 + year_of_era / 4 - year_of_era / 100 + day_of_year;
        (era * 146_097 + day_of_era - 719_468) * 86_400
    }
}

impl fmt::Display for Date {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{:04}-{:02}-{:02}", self.year, self.month, self.day)
    }
}

/// A count of ids of a live feed, and how many of them the timetable
/// holds.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize)]
pub struct Share {
    pub found: usize,
    pub of: usize,
}

/// How well a timetable fits a live feed of the same agency.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize)]
pub struct Fit {
    pub stops: Share,
    pub lines: Share,
    pub trips: Share,
}

/// Where a ride starts: the stop and the line, as the timetable has them.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Boarding<'a> {
    pub stop: &'a Stop,
    pub line: &'a Line,
}

/// The trains that leave a station in one direction.
#[derive(Clone, Debug, PartialEq)]
pub struct Trains<'a> {
    /// The platforms that they leave from, in the order of the timetable.
    pub stops: Vec<&'a Stop>,
    /// Their lines, in the order of the timetable.
    pub lines: Vec<&'a Line>,
    /// The last stop of one of these trains: of the last stops of them
    /// all, the one that is farthest from the first platform.
    pub end: &'a Stop,
}

#[derive(Debug)]
pub enum TimetableError {
    /// The bytes are not a zip file, or a file in it cannot be read.
    Zip(String),
    /// The zip file lacks a file that every timetable has.
    Missing(&'static str),
    /// A file of the timetable is not a table.
    Table(&'static str, String),
    /// The files hold no stop, no line, or no trip that calls at stops.
    Empty(&'static str),
}

impl fmt::Display for TimetableError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            TimetableError::Zip(reason) => write!(f, "not a timetable zip file: {reason}"),
            TimetableError::Missing(file) => write!(f, "the timetable has no {file}"),
            TimetableError::Table(file, reason) => write!(f, "{file} cannot be read: {reason}"),
            TimetableError::Empty(what) => write!(f, "the timetable holds no {what}"),
        }
    }
}

impl std::error::Error for TimetableError {}

/// One agency's timetable.
#[derive(Clone, Debug)]
pub struct Timetable {
    /// The names in `agency.txt`.
    agencies: Vec<String>,
    stops: Vec<Stop>,
    /// The name of each station that a stop is a part of.  `None` for a
    /// station that the timetable does not name.
    station_names: Vec<Option<String>>,
    lines: Vec<Line>,
    stop_ids: HashSet<String>,
    line_ids: HashSet<String>,
    /// Each trip's id, with where the trip ends.  `None` for a trip whose
    /// end the files do not tell.
    trips: HashMap<String, Option<TripEnd>>,
    first_day: Option<Date>,
    last_day: Option<Date>,
}

/// Reads a file up to a limit and fails when the file goes on after it.
struct Limited<R> {
    file: R,
    /// The most bytes that the file may have.
    limit: u64,
    /// The bytes that were read.
    read: u64,
}

impl<R: Read> Read for Limited<R> {
    fn read(&mut self, buffer: &mut [u8]) -> io::Result<usize> {
        let count = self.file.read(buffer)?;
        self.read += count as u64;
        if self.read > self.limit {
            return Err(io::Error::other(format!(
                "the file is larger than {} bytes",
                self.limit
            )));
        }
        Ok(count)
    }
}

/// One row of a table, limited to the columns that were asked for.
struct Row<'a> {
    record: &'a csv::ByteRecord,
    columns: &'a [Option<usize>],
}

impl Row<'_> {
    /// The value of the `n`th asked column without the spaces around it.
    /// Empty when the table or the row has no such column.
    fn get(&self, n: usize) -> Cow<'_, str> {
        let value = self.columns[n]
            .and_then(|column| self.record.get(column))
            .unwrap_or_default();
        match String::from_utf8_lossy(value) {
            Cow::Borrowed(text) => Cow::Borrowed(text.trim()),
            Cow::Owned(text) => Cow::Owned(text.trim().to_string()),
        }
    }
}

/// Gives each row of the file `name` to `each`.  Returns whether the zip
/// file holds the file.
fn read_table<R: Read + Seek>(
    archive: &mut zip::ZipArchive<R>,
    max_table_bytes: u64,
    name: &'static str,
    columns: &[&str],
    mut each: impl FnMut(Row<'_>),
) -> Result<bool, TimetableError> {
    let file = match archive.by_name(name) {
        Ok(file) => file,
        Err(zip::result::ZipError::FileNotFound) => return Ok(false),
        Err(error) => return Err(TimetableError::Zip(format!("{name}: {error}"))),
    };
    let table_error = |error: csv::Error| TimetableError::Table(name, error.to_string());
    let file = Limited {
        file,
        limit: max_table_bytes,
        read: 0,
    };
    let mut reader = csv::ReaderBuilder::new().flexible(true).from_reader(file);
    let headers = reader.byte_headers().map_err(table_error)?;
    let columns: Vec<Option<usize>> = columns
        .iter()
        .map(|column| {
            headers
                .iter()
                .position(|header| header.trim_ascii() == column.as_bytes())
        })
        .collect();
    let mut record = csv::ByteRecord::new();
    while reader.read_byte_record(&mut record).map_err(table_error)? {
        each(Row {
            record: &record,
            columns: &columns,
        });
    }
    Ok(true)
}

/// Like `read_table`, for a file that every timetable has.
fn read_required_table<R: Read + Seek>(
    archive: &mut zip::ZipArchive<R>,
    max_table_bytes: u64,
    name: &'static str,
    columns: &[&str],
    each: impl FnMut(Row<'_>),
) -> Result<(), TimetableError> {
    if read_table(archive, max_table_bytes, name, columns, each)? {
        Ok(())
    } else {
        Err(TimetableError::Missing(name))
    }
}

/// The distance between two places, in metres.
pub fn metres_between(a: Place, b: Place) -> f64 {
    const EARTH_RADIUS_METRES: f64 = 6_371_000.0;
    let (latitude_a, latitude_b) = (a.latitude.to_radians(), b.latitude.to_radians());
    let half_latitude = (latitude_b - latitude_a) / 2.0;
    let half_longitude = (b.longitude - a.longitude).to_radians() / 2.0;
    let h = half_latitude.sin().powi(2)
        + latitude_a.cos() * latitude_b.cos() * half_longitude.sin().powi(2);
    2.0 * EARTH_RADIUS_METRES * h.sqrt().asin()
}

/// The direction of the compass in which `b` lies from `a`, in degrees
/// from north through east.
fn bearing(a: Place, b: Place) -> f64 {
    let (latitude_a, latitude_b) = (a.latitude.to_radians(), b.latitude.to_radians());
    let longitude = (b.longitude - a.longitude).to_radians();
    let east = longitude.sin() * latitude_b.cos();
    let north =
        latitude_a.cos() * latitude_b.sin() - latitude_a.sin() * latitude_b.cos() * longitude.cos();
    east.atan2(north).to_degrees().rem_euclid(360.0)
}

/// The angle between two directions of the compass, in degrees: 180 at
/// most.
fn degrees_apart(a: f64, b: f64) -> f64 {
    let apart = (a - b).rem_euclid(360.0);
    apart.min(360.0 - apart)
}

/// Whether `mark` tells one bay of a terminal from another: a number such
/// as `30` or `3A`, or a letter such as `B` or `A1`.
fn is_bay_mark(mark: &str) -> bool {
    let is_number =
        |digits: &[u8], most: usize| digits.len() <= most && digits.iter().all(u8::is_ascii_digit);
    match mark.as_bytes() {
        [letter, digits @ ..] if letter.is_ascii_alphabetic() => is_number(digits, 2),
        [digits @ .., last] => {
            let digits = if last.is_ascii_alphabetic() {
                digits
            } else {
                mark.as_bytes()
            };
            !digits.is_empty() && is_number(digits, 3)
        }
        [] => false,
    }
}

/// The name of the terminal of which a stop with the name `name` is a bay
/// or a gate: the name without the word `Bay` or `Gate` and the number or
/// letter at its end.  `Salesforce Transit Center Bay 30` gives `Salesforce
/// Transit Center`, and `San Francisco-Gate B` gives `San Francisco`.
///
/// `None` for another name.  `Santa Clara Av & Bay St` is a street corner.
/// So is `Bridgeway & Gate 5`, where the word names the street.
fn terminal_name(name: &str) -> Option<&str> {
    let (rest, mark) = name.trim_end().rsplit_once(char::is_whitespace)?;
    if !is_bay_mark(mark) {
        return None;
    }
    let rest = rest.trim_end();
    let word = ["bay", "gate"].into_iter().find(|word| {
        rest.len() >= word.len()
            && rest.is_char_boundary(rest.len() - word.len())
            && rest[rest.len() - word.len()..].eq_ignore_ascii_case(word)
    })?;
    let before = &rest[..rest.len() - word.len()];
    let is_separate = |c: char| c.is_whitespace() || matches!(c, '-' | ',' | '/');
    if !before.ends_with(is_separate) {
        return None;
    }
    let terminal = before.trim_end_matches(is_separate);
    (!terminal.is_empty() && !terminal.ends_with('&')).then_some(terminal)
}

/// Gives each stop its station and returns the names of the stations.
///
/// A stop with a `parent_station` is a part of that station.  `parents`
/// holds it for each stop, and `row_names` the name of each row of
/// `stops.txt` under its id.
///
/// Bus agencies list the bays of a terminal without one, and the Golden
/// Gate Ferry its gates.  Such stops are one station when their names
/// differ only in the bay or the gate and they lie within
/// `TERMINAL_REACH_METRES` of the first of them.  A stop near them whose
/// name is the terminal's alone is a part of it too.  The station has the
/// terminal's name.  A bay without a second stop stays a stop of its own.
/// The row of a station that the timetable names is no part of a terminal.
fn join_stations(
    stops: &mut [Stop],
    parents: &[String],
    row_names: &HashMap<String, String>,
) -> Vec<Option<String>> {
    let mut station_names: Vec<Option<String>> = Vec::new();
    let mut parent_stations: HashMap<&str, u32> = HashMap::new();
    for (stop, parent) in stops.iter_mut().zip(parents) {
        if parent.is_empty() {
            continue;
        }
        let station = *parent_stations.entry(parent).or_insert_with(|| {
            let name = row_names.get(parent).filter(|name| !name.is_empty());
            station_names.push(name.cloned());
            station_names.len() as u32 - 1
        });
        stop.station = Some(station);
    }

    // The terminals of each name, each as the indexes of its stops.
    let mut terminals: HashMap<&str, Vec<Vec<usize>>> = HashMap::new();
    let within_reach = |terminal: &[usize], stop: &Stop| {
        metres_between(stops[terminal[0]].place, stop.place) <= TERMINAL_REACH_METRES
    };
    let without_parent = || {
        stops.iter().enumerate().filter(|(index, stop)| {
            parents[*index].is_empty() && !parent_stations.contains_key(stop.id.as_str())
        })
    };
    for (index, stop) in without_parent() {
        let Some(name) = terminal_name(&stop.name) else {
            continue;
        };
        let of_name = terminals.entry(name).or_default();
        match of_name
            .iter_mut()
            .find(|terminal| within_reach(terminal, stop))
        {
            Some(terminal) => terminal.push(index),
            None => of_name.push(vec![index]),
        }
    }
    for (index, stop) in without_parent() {
        if terminal_name(&stop.name).is_some() {
            continue;
        }
        let terminal = terminals.get_mut(stop.name.as_str()).and_then(|of_name| {
            of_name
                .iter_mut()
                .find(|terminal| within_reach(terminal, stop))
        });
        if let Some(terminal) = terminal {
            terminal.push(index);
        }
    }
    let mut joined: Vec<(String, Vec<usize>)> = terminals
        .into_iter()
        .flat_map(|(name, of_name)| {
            of_name
                .into_iter()
                .filter(|terminal| terminal.len() > 1)
                .map(move |terminal| (name.to_string(), terminal))
        })
        .collect();
    // A map has no order.  The same file always gives the same timetable.
    joined.sort_unstable_by_key(|(_, terminal)| terminal.iter().min().copied());
    for (name, terminal) in joined {
        for index in terminal {
            stops[index].station = Some(station_names.len() as u32);
        }
        station_names.push(Some(name));
    }
    station_names
}

/// A name without its case and without everything but letters and digits,
/// so that `AC TRANSIT` and `AC Transit` are the same name.
fn plain_name(name: &str) -> String {
    name.chars()
        .filter(|c| c.is_alphanumeric())
        .flat_map(char::to_lowercase)
        .collect()
}

impl Timetable {
    /// Reads a timetable from the bytes of a GTFS zip file.
    pub fn from_zip(bytes: &[u8]) -> Result<Timetable, TimetableError> {
        Self::from_zip_with_limit(bytes, MAX_TABLE_BYTES)
    }

    /// Like `from_zip`, with `max_table_bytes` as the largest file that is
    /// read.
    fn from_zip_with_limit(
        bytes: &[u8],
        max_table_bytes: u64,
    ) -> Result<Timetable, TimetableError> {
        let mut archive = zip::ZipArchive::new(Cursor::new(bytes))
            .map_err(|error| TimetableError::Zip(error.to_string()))?;
        let archive = &mut archive;
        let limit = max_table_bytes;

        let mut agencies = Vec::new();
        read_required_table(archive, limit, "agency.txt", &["agency_name"], |row| {
            let name = row.get(0);
            if !name.is_empty() {
                agencies.push(name.into_owned());
            }
        })?;

        // A row without a position is no place to board: GTFS allows it
        // for the inner parts of a station.  A station's own row gives the
        // station's name, with or without a position.
        let mut stops: Vec<Stop> = Vec::new();
        // Each stop's `parent_station`.  Empty for a stop without one.
        let mut parents: Vec<String> = Vec::new();
        let mut stop_index = HashMap::new();
        let mut row_names: HashMap<String, String> = HashMap::new();
        read_required_table(
            archive,
            limit,
            "stops.txt",
            &[
                "stop_id",
                "stop_name",
                "stop_lat",
                "stop_lon",
                "parent_station",
            ],
            |row| {
                let id = row.get(0).into_owned();
                if id.is_empty() {
                    return;
                }
                row_names
                    .entry(id.clone())
                    .or_insert_with(|| row.get(1).into_owned());
                let (Ok(latitude), Ok(longitude)) =
                    (row.get(2).parse::<f64>(), row.get(3).parse::<f64>())
                else {
                    return;
                };
                let place = Place {
                    latitude,
                    longitude,
                };
                if !place.is_valid() || stop_index.contains_key(&id) {
                    return;
                }
                stop_index.insert(id.clone(), stops.len() as u32);
                stops.push(Stop {
                    id,
                    name: row.get(1).into_owned(),
                    place,
                    station: None,
                });
                parents.push(row.get(4).into_owned());
            },
        )?;
        let station_names = join_stations(&mut stops, &parents, &row_names);

        let mut lines = Vec::new();
        let mut line_index = HashMap::new();
        read_required_table(
            archive,
            limit,
            "routes.txt",
            &[
                "route_id",
                "route_short_name",
                "route_long_name",
                "route_color",
                "route_type",
            ],
            |row| {
                let id = row.get(0).into_owned();
                if id.is_empty() || line_index.contains_key(&id) {
                    return;
                }
                let name = match row.get(1) {
                    short_name if short_name.is_empty() => row.get(2),
                    short_name => short_name,
                };
                let colour = row.get(3);
                line_index.insert(id.clone(), lines.len());
                lines.push(Line {
                    id,
                    name: name.into_owned(),
                    colour: (colour.len() == 6 && colour.bytes().all(|b| b.is_ascii_hexdigit()))
                        .then(|| format!("#{}", colour.to_ascii_lowercase())),
                    train: matches!(row.get(4).as_ref(), "1" | "2"),
                    patterns: Vec::new(),
                });
            },
        )?;

        // The direction of the trips of a line that have one
        // `direction_id`.  Of two rows for the same trips the first
        // counts.
        let mut directions: HashMap<(usize, String), Direction> = HashMap::new();
        read_table(
            archive,
            limit,
            "directions.txt",
            &["route_id", "direction_id", "direction"],
            |row| {
                let (Some(&line), Some(direction)) = (
                    line_index.get(row.get(0).as_ref()),
                    Direction::from_word(&row.get(2)),
                ) else {
                    return;
                };
                directions
                    .entry((line, row.get(1).into_owned()))
                    .or_insert(direction);
            },
        )?;

        // For each trip its line and its direction, and its calls as the
        // place in the trip and the stop.
        let mut trip_index = HashMap::new();
        let mut trip_lines = Vec::new();
        let mut trip_directions = Vec::new();
        read_required_table(
            archive,
            limit,
            "trips.txt",
            &["trip_id", "route_id", "direction_id"],
            |row| {
                let id = row.get(0).into_owned();
                let Some(&line) = line_index.get(row.get(1).as_ref()) else {
                    return;
                };
                if id.is_empty() || trip_index.contains_key(&id) {
                    return;
                }
                trip_index.insert(id, trip_lines.len());
                trip_lines.push(line);
                trip_directions.push(directions.get(&(line, row.get(2).into_owned())).copied());
            },
        )?;
        let mut calls: Vec<Vec<(u32, Call)>> = vec![Vec::new(); trip_lines.len()];
        // The trips of which a row is not taken.  Where such a trip ends is
        // not known.
        let mut in_part = vec![false; trip_lines.len()];
        read_required_table(
            archive,
            limit,
            "stop_times.txt",
            &[
                "trip_id",
                "stop_id",
                "stop_sequence",
                "pickup_type",
                "drop_off_type",
            ],
            |row| {
                let Some(&trip) = trip_index.get(row.get(0).as_ref()) else {
                    return;
                };
                let (Some(&stop), Ok(sequence)) = (
                    stop_index.get(row.get(1).as_ref()),
                    row.get(2).parse::<u32>(),
                ) else {
                    in_part[trip] = true;
                    return;
                };
                // 1 says that riders cannot get on, or off.  The other
                // values are ways to arrange it, and a file may leave the
                // columns out.
                let call = Call {
                    stop,
                    board: row.get(3) != "1",
                    alight: row.get(4) != "1",
                };
                calls[trip].push((sequence, call));
            },
        )?;
        let mut patterns: Vec<HashSet<Pattern>> = vec![HashSet::new(); lines.len()];
        let mut ends: Vec<Option<TripEnd>> = vec![None; trip_lines.len()];
        for (trip, mut calls) in calls.into_iter().enumerate() {
            if calls.is_empty() {
                continue;
            }
            calls.sort_unstable();
            if !in_part[trip] {
                ends[trip] = trip_end(&calls);
            }
            patterns[trip_lines[trip]].insert(Pattern {
                direction: trip_directions[trip],
                calls: calls.into_iter().map(|(_, call)| call).collect(),
            });
        }
        for (line, patterns) in lines.iter_mut().zip(patterns) {
            line.patterns = patterns.into_iter().collect();
            // A set has no order.  The same file always gives the same
            // timetable.
            line.patterns.sort_unstable();
        }

        // The days on which the timetable has a service.  `feed_info.txt`
        // is not used when the calendar says it: BART's file of December
        // 2026 has an end date there that is four months before the last
        // day of its calendar.
        let mut days: Vec<Date> = Vec::new();
        read_table(
            archive,
            limit,
            "calendar.txt",
            &["start_date", "end_date"],
            |row| {
                days.extend(Date::from_gtfs(&row.get(0)));
                days.extend(Date::from_gtfs(&row.get(1)));
            },
        )?;
        read_table(
            archive,
            limit,
            "calendar_dates.txt",
            &["date", "exception_type"],
            |row| {
                // 1 adds a service on the day; 2 takes one away.
                if row.get(1) == "1" {
                    days.extend(Date::from_gtfs(&row.get(0)));
                }
            },
        )?;
        if days.is_empty() {
            read_table(
                archive,
                limit,
                "feed_info.txt",
                &["feed_start_date", "feed_end_date"],
                |row| {
                    days.extend(Date::from_gtfs(&row.get(0)));
                    days.extend(Date::from_gtfs(&row.get(1)));
                },
            )?;
        }

        if stops.is_empty() {
            return Err(TimetableError::Empty("stop with a position"));
        }
        if lines.is_empty() {
            return Err(TimetableError::Empty("line"));
        }
        if lines.iter().all(|line| line.patterns.is_empty()) {
            return Err(TimetableError::Empty("trip that calls at a stop"));
        }
        Ok(Timetable {
            agencies,
            stop_ids: stop_index.into_keys().collect(),
            line_ids: line_index.into_keys().collect(),
            trips: trip_index
                .into_iter()
                .map(|(id, trip)| (id, ends[trip]))
                .collect(),
            stops,
            station_names,
            lines,
            first_day: days.iter().min().copied(),
            last_day: days.iter().max().copied(),
        })
    }

    /// Whether `name` is one of the agencies of this timetable.  The case
    /// and the punctuation of the name do not count.
    pub fn is_agency(&self, name: &str) -> bool {
        let name = plain_name(name);
        !name.is_empty()
            && self
                .agencies
                .iter()
                .any(|agency| plain_name(agency) == name)
    }

    pub fn stop_count(&self) -> usize {
        self.stops.len()
    }

    pub fn line_count(&self) -> usize {
        self.lines.len()
    }

    /// The first day on which the timetable has a service.  `None` when
    /// the files do not say.
    pub fn first_day(&self) -> Option<Date> {
        self.first_day
    }

    /// The last day on which the timetable has a service.
    pub fn last_day(&self) -> Option<Date> {
        self.last_day
    }

    /// Whether the last day is over at `now`, in seconds since the Unix
    /// epoch.  The timetable does not say which time zone the server's
    /// clock should be read in, so the day counts as over when it is over
    /// in every time zone: 12 hours after it ends in UTC.
    pub fn is_over(&self, now: i64) -> bool {
        self.last_day
            .is_some_and(|day| now >= day.start_utc() + 36 * 3600)
    }

    /// Whether the first day has not begun at `now` in any time zone: it
    /// begins 14 hours before it does in UTC.
    pub fn starts_later(&self, now: i64) -> bool {
        self.first_day
            .is_some_and(|day| now < day.start_utc() - 14 * 3600)
    }

    /// Finds where a ride on the line `line_name` starts, when a routing
    /// service says that it starts near `from` and ends near `to`.
    ///
    /// The answer is a stop within `STOP_REACH_METRES` of `from` at which a
    /// trip of the line takes riders on and from which it goes on to a
    /// stop within that distance of `to` where it sets riders down.  The
    /// order of the stops tells the two sides of a street apart, and the
    /// two platforms of a station.  Of several such stops the one with the
    /// smallest distances wins.
    pub fn boarding(&self, line_name: &str, from: Place, to: Place) -> Option<Boarding<'_>> {
        let mut best: Option<(f64, Boarding<'_>)> = None;
        for line in self.lines.iter().filter(|line| line.name == line_name) {
            for pattern in line.patterns.iter().map(|pattern| &pattern.calls) {
                // The nearest stop to `to` among the stops after each call.
                let mut nearest_after = f64::INFINITY;
                let mut alight_after = vec![f64::INFINITY; pattern.len()];
                for (n, call) in pattern.iter().enumerate().rev() {
                    alight_after[n] = nearest_after;
                    let metres = metres_between(self.stops[call.stop as usize].place, to);
                    if call.alight && metres <= STOP_REACH_METRES {
                        nearest_after = nearest_after.min(metres);
                    }
                }
                for (n, call) in pattern.iter().enumerate() {
                    let stop = &self.stops[call.stop as usize];
                    let metres = metres_between(stop.place, from);
                    let total = metres + alight_after[n];
                    if call.board
                        && metres <= STOP_REACH_METRES
                        && total.is_finite()
                        && best.is_none_or(|(least, _)| total < least)
                    {
                        best = Some((total, Boarding { stop, line }));
                    }
                }
            }
        }
        best.map(|(_, boarding)| boarding)
    }

    /// The lines of which a trip takes riders on at the stop `stop_id` and
    /// goes on to a stop within `STOP_REACH_METRES` of one of `ends` where
    /// it sets riders down, in the order of the timetable.
    pub fn lines_from(&self, stop_id: &str, ends: &[Place]) -> Vec<&Line> {
        let Some(from) = self.stops.iter().position(|stop| stop.id == stop_id) else {
            return Vec::new();
        };
        let near_an_end = |stop: u32| {
            let place = self.stops[stop as usize].place;
            ends.iter()
                .any(|&end| metres_between(place, end) <= STOP_REACH_METRES)
        };
        let goes_on = |pattern: &Vec<Call>| {
            // The first call at which riders may get on has every later
            // call after it.
            let first = pattern
                .iter()
                .position(|call| call.board && call.stop as usize == from);
            first.is_some_and(|first| {
                pattern[first + 1..]
                    .iter()
                    .any(|call| call.alight && near_an_end(call.stop))
            })
        };
        self.lines
            .iter()
            .filter(|line| line.patterns.iter().any(|pattern| goes_on(&pattern.calls)))
            .collect()
    }

    /// Whether a trip of `line` calls at the stop `stop_id` and goes on
    /// from it.  A live feed lists such a call as a departure of the line
    /// at the stop, wherever the trip goes.
    pub fn leaves_from(&self, line: &Line, stop_id: &str) -> bool {
        let Some(stop) = self.stops.iter().position(|stop| stop.id == stop_id) else {
            return false;
        };
        line.patterns.iter().any(|pattern| {
            let before_last = &pattern.calls[..pattern.calls.len().saturating_sub(1)];
            before_last.iter().any(|call| call.stop as usize == stop)
        })
    }

    /// Whether `a` and `b` are one stop, or parts of one station.
    fn is_same_station(&self, a: u32, b: u32) -> bool {
        let station = self.stops[a as usize].station;
        a == b || (station.is_some() && station == self.stops[b as usize].station)
    }

    /// The trains that leave the station nearest to `from` in the direction
    /// `direction`, when that station lies within `reach` metres of `from`.
    ///
    /// A train is a trip of a line that is a subway or a railway.  The
    /// station is the nearest one at which a train takes riders on and goes
    /// on to another station, whichever way the train goes.  A platform
    /// that is no part of a station is a station of its own.  A train goes
    /// in the direction that the timetable names for its trip.
    ///
    /// Platforms from which these trains leave the same way are one entry,
    /// with the lines of them all: the trains toward Richmond and those
    /// toward Antioch leave 19th Street Oakland from two platforms and are
    /// both northbound.  Platforms from which they leave more than
    /// `SAME_WAY_DEGREES` apart are an entry each.  The way is the
    /// direction of the compass to the train's next station.  A platform
    /// joins the first entry whose trains all leave within that angle of
    /// its own trains.
    ///
    /// Each entry names the last stop of one of its trains.  The way there
    /// from the station begins with one of these trains, or with another
    /// train from one of these platforms.
    ///
    /// Empty when no train leaves the station in the direction, and for a
    /// timetable that names no directions.
    pub fn trains_toward(&self, direction: Direction, from: Place, reach: f64) -> Vec<Trains<'_>> {
        // Each call at which a train takes riders on and goes on to
        // another station: the stop, the line, the train's direction, the
        // way in which it leaves and its last stop.
        let mut leaving: Vec<(u32, usize, Option<Direction>, f64, u32)> = Vec::new();
        for (index, line) in self.lines.iter().enumerate() {
            if !line.train {
                continue;
            }
            for pattern in &line.patterns {
                for (n, call) in pattern.calls.iter().enumerate() {
                    let next = pattern.calls[n + 1..]
                        .iter()
                        .find(|later| !self.is_same_station(call.stop, later.stop));
                    if let (true, Some(next)) = (call.board, next) {
                        let way = bearing(
                            self.stops[call.stop as usize].place,
                            self.stops[next.stop as usize].place,
                        );
                        // The calls from `n + 1` on are not empty: `next`
                        // is one of them.
                        let end = pattern.calls.last().map_or(next.stop, |last| last.stop);
                        leaving.push((call.stop, index, pattern.direction, way, end));
                    }
                }
            }
        }
        let metres = |stop: u32| metres_between(from, self.stops[stop as usize].place);
        let nearest = leaving
            .iter()
            .map(|&(stop, ..)| stop)
            .min_by(|&a, &b| metres(a).total_cmp(&metres(b)));
        let Some(nearest) = nearest.filter(|&stop| metres(stop) <= reach) else {
            return Vec::new();
        };

        /// What the trains of the direction give one platform: their
        /// lines, the ways in which they leave and their last stops.
        #[derive(Default)]
        struct Platform {
            lines: Vec<usize>,
            ways: Vec<f64>,
            ends: Vec<u32>,
        }
        // The station's platforms with a train in the direction, in the
        // order of the timetable.
        let mut platforms: BTreeMap<u32, Platform> = BTreeMap::new();
        for &(stop, line, of_train, way, end) in &leaving {
            if of_train == Some(direction) && self.is_same_station(stop, nearest) {
                let platform = platforms.entry(stop).or_default();
                platform.lines.push(line);
                platform.ways.push(way);
                platform.ends.push(end);
            }
        }
        let mut entries: Vec<Vec<u32>> = Vec::new();
        for (&stop, platform) in &platforms {
            let same_way = |other: &u32| {
                let others = &platforms[other].ways;
                platform.ways.iter().all(|&a| {
                    others
                        .iter()
                        .all(|&b| degrees_apart(a, b) <= SAME_WAY_DEGREES)
                })
            };
            match entries.iter_mut().find(|entry| entry.iter().all(same_way)) {
                Some(entry) => entry.push(stop),
                None => entries.push(vec![stop]),
            }
        }
        entries
            .into_iter()
            .map(|stops| {
                let mut lines: Vec<usize> = stops
                    .iter()
                    .flat_map(|stop| platforms[stop].lines.iter().copied())
                    .collect();
                lines.sort_unstable();
                lines.dedup();
                // An entry has a platform, and a platform has a train.  Of
                // two last stops that are equally far the first of the
                // timetable is taken.
                let first = self.stops[stops[0] as usize].place;
                let far = |stop: u32| metres_between(first, self.stops[stop as usize].place);
                let end = stops
                    .iter()
                    .flat_map(|stop| platforms[stop].ends.iter().copied())
                    .min_by(|&a, &b| far(b).total_cmp(&far(a)).then(a.cmp(&b)))
                    .unwrap_or(stops[0]);
                Trains {
                    end: &self.stops[end as usize],
                    stops: stops
                        .into_iter()
                        .map(|stop| &self.stops[stop as usize])
                        .collect(),
                    lines: lines.into_iter().map(|line| &self.lines[line]).collect(),
                }
            })
            .collect()
    }

    /// The stops of the station that the stop `stop_id` is a part of, the
    /// stop among them, in the order of the timetable: the platforms of a
    /// train station, the gates of a ferry terminal, or the bays of a bus
    /// terminal.  A stop that is no part of a station is alone.  Empty for
    /// a stop that the timetable does not hold.
    pub fn station_stops(&self, stop_id: &str) -> Vec<&Stop> {
        let Some(stop) = self.stops.iter().find(|stop| stop.id == stop_id) else {
            return Vec::new();
        };
        match stop.station {
            None => vec![stop],
            Some(station) => self
                .stops
                .iter()
                .filter(|other| other.station == Some(station))
                .collect(),
        }
    }

    /// The name of the station that `stop` is a part of.  `None` for a
    /// stop that is no part of a station, and for a station that the
    /// timetable does not name.
    pub fn station_name(&self, stop: &Stop) -> Option<&str> {
        self.station_names.get(stop.station? as usize)?.as_deref()
    }

    /// Whether a call of the trip `trip_id` at the stop `stop_id` is the
    /// trip's last call.  A vehicle arrives there and takes nobody on.
    ///
    /// `sequence` is the number that a live feed gives the call, when it
    /// gives one.  It counts only for a trip that calls at its last stop
    /// earlier as well.  A feed numbers a trip's calls as the timetable
    /// does or by their place in the trip; Muni's feed of December 2026
    /// did both.  So such a call is the last one when its number is above
    /// both numbers of the earlier call, and without a number it is not
    /// known to be the last.
    ///
    /// `false` for a trip that the timetable does not hold, and for one of
    /// which it holds only a part of the calls.
    pub fn is_last_call(&self, trip_id: &str, stop_id: &str, sequence: Option<u32>) -> bool {
        let Some(Some(end)) = self.trips.get(trip_id) else {
            return false;
        };
        if self.stops[end.stop as usize].id != stop_id {
            return false;
        }
        match (end.earlier_call, sequence) {
            (None, _) => true,
            (Some(earlier), Some(sequence)) => sequence > earlier,
            (Some(_), None) => false,
        }
    }

    /// Counts the stops, lines and trips that `feed` names, and how many
    /// of each the timetable holds.
    pub fn fit(&self, feed: &FeedMessage) -> Fit {
        let mut stops = HashSet::new();
        let mut lines = HashSet::new();
        let mut trips = HashSet::new();
        for trip_update in feed.entity.iter().filter_map(|e| e.trip_update.as_ref()) {
            if let Some(trip) = &trip_update.trip {
                lines.extend(trip.route_id.as_deref().filter(|id| !id.is_empty()));
                trips.extend(trip.trip_id.as_deref().filter(|id| !id.is_empty()));
            }
            for update in &trip_update.stop_time_update {
                stops.extend(update.stop_id.as_deref().filter(|id| !id.is_empty()));
            }
        }
        let share = |ids: &HashSet<&str>, known: &dyn Fn(&str) -> bool| Share {
            found: ids.iter().filter(|id| known(id)).count(),
            of: ids.len(),
        };
        Fit {
            stops: share(&stops, &|id| self.stop_ids.contains(id)),
            lines: share(&lines, &|id| self.line_ids.contains(id)),
            trips: share(&trips, &|id| self.trips.contains_key(id)),
        }
    }
}

#[cfg(test)]
mod tests {
    use std::io::Write;

    use super::*;

    #[test]
    fn the_day_of_a_time_is_the_day_that_begins_before_it() {
        let day = |text: &str| Date::from_gtfs(text).unwrap();
        // The last day of a year, a leap day and the day after it, the day
        // after the 29th of February of a year that 100 divides, and a day
        // before 1970.
        for text in ["20261231", "20280229", "20280301", "21000301", "19690720"] {
            let start = day(text).start_utc();
            assert_eq!(Date::of_utc(start), day(text), "{text}");
            assert_eq!(Date::of_utc(start + 86_399), day(text), "{text}");
            assert_ne!(Date::of_utc(start - 1), day(text), "{text}");
        }
        assert_eq!(Date::of_utc(0), day("19700101"));
        assert_eq!(Date::of_utc(1_790_812_800), day("20261001"));
        assert_eq!(Date::of_utc(-1), day("19691231"));
    }

    #[test]
    fn a_way_is_counted_in_degrees_from_north_through_east() {
        let here = Place {
            latitude: 37.8,
            longitude: -122.27,
        };
        let way_to = |north: f64, east: f64| {
            let there = Place {
                latitude: here.latitude + north,
                longitude: here.longitude + east,
            };
            bearing(here, there)
        };
        for (north, east, degrees) in [
            (0.01, 0.0, 0.0),
            (0.0, 0.01, 90.0),
            (-0.01, 0.0, 180.0),
            (0.0, -0.01, 270.0),
        ] {
            let way = way_to(north, east);
            assert!((way - degrees).abs() < 0.1, "{north} {east}: {way}");
        }
    }

    #[test]
    fn the_angle_between_two_ways_is_the_smaller_one() {
        for (a, b, degrees) in [
            (10.0, 350.0, 20.0),
            (350.0, 10.0, 20.0),
            (315.0, 45.0, 90.0),
            (0.0, 180.0, 180.0),
            (90.0, 90.0, 0.0),
        ] {
            let apart = degrees_apart(a, b);
            assert!((apart - degrees).abs() < 1e-9, "{a} {b}: {apart}");
        }
    }

    /// The longest file of the zip file below.
    const STOPS: &str = "stop_id,stop_name,stop_lat,stop_lon\n\
                         A,First Street,37.80,-122.27\n\
                         B,Second Street,37.81,-122.27\n";

    /// A zip file with the five files that every timetable has.
    fn small_zip() -> Vec<u8> {
        let files = [
            ("agency.txt", "agency_name\nAn Agency\n"),
            ("stops.txt", STOPS),
            ("routes.txt", "route_id,route_short_name\n1,1\n"),
            ("trips.txt", "trip_id,route_id\nT,1\n"),
            (
                "stop_times.txt",
                "trip_id,stop_id,stop_sequence\nT,A,1\nT,B,2\n",
            ),
        ];
        let mut writer = zip::ZipWriter::new(Cursor::new(Vec::new()));
        let options = zip::write::SimpleFileOptions::default();
        for (name, text) in files {
            writer.start_file(name, options).unwrap();
            writer.write_all(text.as_bytes()).unwrap();
        }
        writer.finish().unwrap().into_inner()
    }

    #[test]
    fn a_file_that_is_longer_than_the_limit_is_refused() {
        let zip = small_zip();
        let length = STOPS.len() as u64;

        assert!(Timetable::from_zip_with_limit(&zip, length).is_ok());
        let Err(error) = Timetable::from_zip_with_limit(&zip, length - 1) else {
            panic!("the file was read");
        };
        assert_eq!(
            error.to_string(),
            format!(
                "stops.txt cannot be read: the file is larger than {} bytes",
                length - 1
            )
        );
    }
}
