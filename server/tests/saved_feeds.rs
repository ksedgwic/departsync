//! The stop filter on two saved trip-update feeds.  `tests/data/README.md`
//! says where the feeds come from.

mod common;

use departsync_server::departures::{Departure, departures_at_stops};
use departsync_server::gtfs_rt::{FeedMessage, STOP_SKIPPED, TRIP_CANCELED};
use departsync_server::timetable::Timetable;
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

fn stops(ids: &[&str]) -> Vec<String> {
    ids.iter().map(|id| id.to_string()).collect()
}

fn read(files: &common::Files) -> Timetable {
    Timetable::from_zip(&files.zip()).unwrap()
}

/// Departures at `stop`, each with its line, its time and its trip.
fn expected(stop: &str, rows: &[(&str, i64, &str)]) -> Vec<Departure> {
    rows.iter()
        .map(|(line, time, trip)| Departure {
            stop: stop.to_string(),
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
    let found = departures_at_stops(
        &feed,
        &stops(&["900201"]),
        &lines(&["Red-N", "Orange-N"]),
        now,
        None,
    );
    assert_eq!(
        found,
        expected(
            "900201",
            &[
                ("Red-N", 1798135555, "1965678"),
                ("Orange-N", 1798136083, "1965380"),
                ("Red-N", 1798136595, "1965679"),
                ("Orange-N", 1798137283, "1965381"),
                ("Red-N", 1798137795, "1965680"),
                ("Orange-N", 1798138483, "1965382"),
            ]
        )
    );
}

#[test]
fn bart_platform_with_one_line() {
    let feed = load("bart.pb");
    let found = departures_at_stops(
        &feed,
        &stops(&["900201"]),
        &lines(&["Red-N"]),
        feed_time(&feed),
        None,
    );
    assert_eq!(found.len(), 3);
    assert!(found.iter().all(|departure| departure.line == "Red-N"));
}

/// Trains from 19th St Oakland to MacArthur leave from platform 1
/// (900201) and from platform 3 (900203).
#[test]
fn two_platforms_of_one_station() {
    let feed = load("bart.pb");
    let now = feed_time(&feed);
    let asked = lines(&["Red-N", "Orange-N", "Yellow-N"]);
    let found = departures_at_stops(&feed, &stops(&["900201", "900203"]), &asked, now, None);
    let rows: Vec<(&str, &str, i64, &str)> = found
        .iter()
        .map(|d| (d.stop.as_str(), d.line.as_str(), d.time, d.trip.as_str()))
        .collect();
    assert_eq!(
        rows,
        [
            ("900201", "Red-N", 1798135555, "1965678"),
            ("900203", "Yellow-N", 1798135701, "1965319"),
            ("900201", "Orange-N", 1798136083, "1965380"),
            ("900203", "Yellow-N", 1798136113, "1965254"),
            ("900201", "Red-N", 1798136595, "1965679"),
            ("900203", "Yellow-N", 1798136809, "1965320"),
            ("900201", "Orange-N", 1798137283, "1965381"),
            ("900203", "Yellow-N", 1798137313, "1965255"),
            ("900201", "Red-N", 1798137795, "1965680"),
            ("900203", "Yellow-N", 1798138009, "1965321"),
            ("900201", "Orange-N", 1798138483, "1965382"),
            ("900203", "Yellow-N", 1798138513, "1965256"),
        ]
    );
    // The order of the asked stops makes no difference.
    assert_eq!(
        departures_at_stops(&feed, &stops(&["900203", "900201"]), &asked, now, None),
        found
    );
    // Each platform alone has its own part of the list.
    for stop in ["900201", "900203"] {
        let alone = departures_at_stops(&feed, &stops(&[stop]), &asked, now, None);
        let part: Vec<Departure> = found.iter().filter(|d| d.stop == stop).cloned().collect();
        assert_eq!(alone.len(), 6, "{stop}");
        assert_eq!(alone, part, "{stop}");
    }
}

/// AC Transit gives an arrival time and no departure time for most stops.
/// 50958 is Broadway & 17th St toward Jack London Square.
#[test]
fn bus_stop_with_three_lines() {
    let feed = load("actransit.pb");
    let now = feed_time(&feed);
    assert_eq!(now, 1798135224);
    let found = departures_at_stops(
        &feed,
        &stops(&["50958"]),
        &lines(&["12", "72", "72M"]),
        now,
        None,
    );
    assert_eq!(
        found,
        expected(
            "50958",
            &[
                ("12", 1798135224, "13589180"),
                ("72", 1798135580, "5504020"),
                ("12", 1798136873, "5250020"),
                ("72", 1798137262, "7252020"),
                ("12", 1798137767, "1770020"),
                ("72M", 1798138103, "12138020"),
                ("12", 1798138782, "9506020"),
            ]
        )
    );
}

/// 53335 is the stop across the street, for the other direction.
#[test]
fn bus_stop_in_the_other_direction() {
    let feed = load("actransit.pb");
    let now = feed_time(&feed);
    let found = departures_at_stops(
        &feed,
        &stops(&["53335"]),
        &lines(&["12", "72", "72M"]),
        now,
        None,
    );
    assert_eq!(
        found,
        expected(
            "53335",
            &[
                ("12", 1798135653, "4616020"),
                ("72", 1798135682, "12033080"),
                ("72M", 1798136608, "10017020"),
                ("12", 1798136953, "2153020"),
                ("72", 1798137559, "2163020"),
                ("12", 1798138097, "10324180"),
            ]
        )
    );
}

#[test]
fn bus_stop_without_a_line_filter_has_every_line() {
    let feed = load("actransit.pb");
    let found = departures_at_stops(&feed, &stops(&["50958"]), &[], feed_time(&feed), None);
    assert_eq!(found.len(), 25);
    let mut names: Vec<&str> = found.iter().map(|d| d.line.as_str()).collect();
    names.sort();
    names.dedup();
    assert_eq!(names, ["12", "18", "51A", "6", "72", "72M", "88"]);
}

#[test]
fn unknown_stop_has_no_departures() {
    let feed = load("bart.pb");
    assert!(
        departures_at_stops(&feed, &stops(&["000000"]), &[], feed_time(&feed), None).is_empty()
    );
}

/// BART's feed has an entry for the platform at which a train ends, with
/// an arrival time.  It gives no numbers for the calls of a trip.
#[test]
fn a_train_that_ends_at_the_platform_is_no_departure() {
    let feed = load("bart.pb");
    let now = feed_time(&feed);
    let timetable = read(&common::bart_at_pittsburg());

    // Without a timetable the two trains that end there are listed.
    assert_eq!(
        departures_at_stops(&feed, &stops(&["903801"]), &[], now, None),
        expected(
            "903801",
            &[
                ("Yellow-N", 1798135555, "1965317"),
                ("Yellow-N", 1798136083, "1965252"),
                ("Yellow-N", 1798137955, "1965319"),
                ("Yellow-N", 1798138483, "1965254"),
            ]
        )
    );
    assert_eq!(
        departures_at_stops(&feed, &stops(&["903801"]), &[], now, Some(&timetable)),
        expected(
            "903801",
            &[
                ("Yellow-N", 1798136083, "1965252"),
                ("Yellow-N", 1798138483, "1965254"),
            ]
        )
    );
    // At the platform before, all four trains take riders on.
    let before = departures_at_stops(&feed, &stops(&["903701"]), &[], now, Some(&timetable));
    assert_eq!(
        before,
        departures_at_stops(&feed, &stops(&["903701"]), &[], now, None)
    );
    for trip in ["1965317", "1965252", "1965319", "1965254"] {
        assert!(before.iter().any(|found| found.trip == trip), "{trip}");
    }
}

/// With several asked stops, the end of a trip is looked up for the stop of
/// each entry.
#[test]
fn a_train_that_ends_at_one_of_the_asked_platforms_is_left_out_there_alone() {
    let feed = load("bart.pb");
    let now = feed_time(&feed);
    let timetable = read(&common::bart_at_pittsburg());

    for asked in [["903701", "903801"], ["903801", "903701"]] {
        let found = departures_at_stops(&feed, &stops(&asked), &[], now, Some(&timetable));
        let trips_at = |stop: &str| -> Vec<&str> {
            let at_stop = found.iter().filter(|d| d.stop == stop);
            at_stop.map(|d| d.trip.as_str()).collect()
        };
        // Six trains leave North Concord in the hour.  Two of them end at
        // Pittsburg / Bay Point, and two go on from there.
        assert_eq!(
            trips_at("903701"),
            [
                "1965317", "1965252", "1965318", "1965319", "1965254", "1965320"
            ],
            "{asked:?}"
        );
        assert_eq!(trips_at("903801"), ["1965252", "1965254"], "{asked:?}");
    }
}

/// At a stop where a line ends and starts, half of the feed's entries are
/// buses that end there.  AC Transit's feed gives each call the number
/// that the timetable has for it.
#[test]
fn a_bus_that_ends_at_the_stop_is_no_departure() {
    let feed = load("actransit.pb");
    let now = feed_time(&feed);
    let timetable = read(&common::ac_transit_at_11th_and_clay());

    assert_eq!(
        departures_at_stops(&feed, &stops(&["51828"]), &lines(&["40"]), now, None),
        expected(
            "51828",
            &[
                ("40", 1798135500, "12095020"),
                ("40", 1798135715, "3352020"),
                ("40", 1798136100, "3452020"),
                ("40", 1798136265, "12761020"),
                ("40", 1798136591, "13552020"),
                ("40", 1798136700, "5997020"),
                ("40", 1798137300, "14104020"),
                ("40", 1798137395, "4850020"),
                ("40", 1798137777, "7870020"),
                ("40", 1798137900, "8724020"),
                ("40", 1798138389, "6999020"),
                ("40", 1798138500, "4955020"),
            ]
        )
    );
    assert_eq!(
        departures_at_stops(
            &feed,
            &stops(&["51828"]),
            &lines(&["40"]),
            now,
            Some(&timetable)
        ),
        expected(
            "51828",
            &[
                ("40", 1798135500, "12095020"),
                ("40", 1798136100, "3452020"),
                ("40", 1798136700, "5997020"),
                ("40", 1798137300, "14104020"),
                ("40", 1798137900, "8724020"),
                ("40", 1798138500, "4955020"),
            ]
        )
    );
}

/// Counts found with a separate reader: AC Transit's feed gives every
/// entry a number, and BART's feed gives none.
#[test]
fn reads_the_numbers_of_the_calls() {
    for (name, entries_with_a_number) in [("bart.pb", 0), ("actransit.pb", 12217)] {
        let feed = load(name);
        let updates = feed.entity.iter().filter_map(|e| e.trip_update.as_ref());
        let stop_times = updates.flat_map(|update| &update.stop_time_update);
        assert_eq!(
            stop_times
                .filter(|stop_time| stop_time.stop_sequence.is_some())
                .count(),
            entries_with_a_number,
            "{name}"
        );
    }
    // Trip 3352020 of line 40 ends at 11th St & Clay St with its 36th call.
    let feed = load("actransit.pb");
    let trip = feed
        .entity
        .iter()
        .filter_map(|entity| entity.trip_update.as_ref())
        .find(|update| update.trip.as_ref().unwrap().trip_id.as_deref() == Some("3352020"))
        .unwrap();
    let last = trip.stop_time_update.last().unwrap();
    assert_eq!(last.stop_id.as_deref(), Some("51828"));
    assert_eq!(last.stop_sequence, Some(36));
}

/// A trip that the timetable does not hold keeps its entries, so a
/// timetable of another season changes nothing.
#[test]
fn a_timetable_without_the_trips_of_the_feed_changes_nothing() {
    let feed = load("bart.pb");
    let now = feed_time(&feed);
    // The trip ids of this timetable are made up.
    let timetable = read(&common::bart());

    for stop in ["900201", "903801", "904601"] {
        assert_eq!(
            departures_at_stops(&feed, &stops(&[stop]), &[], now, Some(&timetable)),
            departures_at_stops(&feed, &stops(&[stop]), &[], now, None),
            "{stop}"
        );
    }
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
