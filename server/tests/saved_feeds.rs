//! The stop filter on two saved trip-update feeds.  `tests/data/README.md`
//! says where the feeds come from.

use departsync_server::departures::{Departure, departures_at_stop};
use departsync_server::gtfs_rt::{FeedMessage, STOP_SKIPPED, TRIP_CANCELED};
use prost::Message;

fn load(name: &str) -> FeedMessage {
    let path = format!("{}/tests/data/{name}", env!("CARGO_MANIFEST_DIR"));
    let bytes = std::fs::read(&path).unwrap_or_else(|error| panic!("{path}: {error}"));
    FeedMessage::decode(bytes.as_slice()).unwrap_or_else(|error| panic!("{path}: {error}"))
}

fn feed_time(feed: &FeedMessage) -> i64 {
    feed.header.as_ref().unwrap().timestamp.unwrap() as i64
}

fn lines(names: &[&str]) -> Vec<String> {
    names.iter().map(|name| name.to_string()).collect()
}

fn expected(rows: &[(&str, i64, &str)]) -> Vec<Departure> {
    rows.iter()
        .map(|(line, time, trip)| Departure {
            line: line.to_string(),
            time: *time,
            trip: trip.to_string(),
            colour: None,
        })
        .collect()
}

/// BART names a line by colour and direction and gives a departure time
/// for nearly every stop.  900201 is platform 1 of 19th St Oakland.
#[test]
fn bart_platform_with_two_lines() {
    let feed = load("bart.pb");
    let now = feed_time(&feed);
    assert_eq!(now, 1798135207);
    let found = departures_at_stop(&feed, "900201", &lines(&["Red-N", "Orange-N"]), now);
    assert_eq!(
        found,
        expected(&[
            ("Red-N", 1798135555, "1965678"),
            ("Orange-N", 1798136083, "1965380"),
            ("Red-N", 1798136595, "1965679"),
            ("Orange-N", 1798137283, "1965381"),
            ("Red-N", 1798137795, "1965680"),
            ("Orange-N", 1798138483, "1965382"),
        ])
    );
}

#[test]
fn bart_platform_with_one_line() {
    let feed = load("bart.pb");
    let found = departures_at_stop(&feed, "900201", &lines(&["Red-N"]), feed_time(&feed));
    assert_eq!(found.len(), 3);
    assert!(found.iter().all(|departure| departure.line == "Red-N"));
}

/// AC Transit gives an arrival time and no departure time for most stops.
/// 50958 is Broadway & 17th St toward Jack London Square.
#[test]
fn bus_stop_with_three_lines() {
    let feed = load("actransit.pb");
    let now = feed_time(&feed);
    assert_eq!(now, 1798135224);
    let found = departures_at_stop(&feed, "50958", &lines(&["12", "72", "72M"]), now);
    assert_eq!(
        found,
        expected(&[
            ("12", 1798135224, "13589180"),
            ("72", 1798135580, "5504020"),
            ("12", 1798136873, "5250020"),
            ("72", 1798137262, "7252020"),
            ("12", 1798137767, "1770020"),
            ("72M", 1798138103, "12138020"),
            ("12", 1798138782, "9506020"),
        ])
    );
}

/// 53335 is the stop across the street, for the other direction.
#[test]
fn bus_stop_in_the_other_direction() {
    let feed = load("actransit.pb");
    let now = feed_time(&feed);
    let found = departures_at_stop(&feed, "53335", &lines(&["12", "72", "72M"]), now);
    assert_eq!(
        found,
        expected(&[
            ("12", 1798135653, "4616020"),
            ("72", 1798135682, "12033080"),
            ("72M", 1798136608, "10017020"),
            ("12", 1798136953, "2153020"),
            ("72", 1798137559, "2163020"),
            ("12", 1798138097, "10324180"),
        ])
    );
}

#[test]
fn bus_stop_without_a_line_filter_has_every_line() {
    let feed = load("actransit.pb");
    let found = departures_at_stop(&feed, "50958", &[], feed_time(&feed));
    assert_eq!(found.len(), 25);
    let mut names: Vec<&str> = found.iter().map(|d| d.line.as_str()).collect();
    names.sort();
    names.dedup();
    assert_eq!(names, ["12", "18", "51A", "6", "72", "72M", "88"]);
}

#[test]
fn unknown_stop_has_no_departures() {
    let feed = load("bart.pb");
    assert!(departures_at_stop(&feed, "000000", &[], feed_time(&feed)).is_empty());
}

/// Counts in each feed (trips, stop entries, cancelled trips, skipped
/// stops), found with a separate reader.  They show that the field numbers
/// and the two marks are read as the feed has them.
#[test]
fn reads_the_cancelled_and_skipped_marks() {
    for (name, trips, entries, cancelled, skipped) in [
        ("bart.pb", 70, 1014, 1, 0),
        ("actransit.pb", 486, 12217, 23, 24),
    ] {
        let feed = load(name);
        let updates: Vec<_> = feed
            .entity
            .iter()
            .filter_map(|entity| entity.trip_update.as_ref())
            .collect();
        assert_eq!(updates.len(), trips, "{name}");
        let stop_times = updates.iter().flat_map(|update| &update.stop_time_update);
        assert_eq!(stop_times.clone().count(), entries, "{name}");
        let is_cancelled = |relationship: Option<i32>| relationship == Some(TRIP_CANCELED);
        assert_eq!(
            updates
                .iter()
                .filter_map(|update| update.trip.as_ref())
                .filter(|trip| is_cancelled(trip.schedule_relationship))
                .count(),
            cancelled,
            "{name}"
        );
        assert_eq!(
            stop_times
                .filter(|stop_time| stop_time.schedule_relationship == Some(STOP_SKIPPED))
                .count(),
            skipped,
            "{name}"
        );
    }
}
