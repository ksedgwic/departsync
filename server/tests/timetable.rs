//! Reading a timetable from a GTFS zip file, and what it is asked.

mod common;

use departsync_server::gtfs_rt::{
    FeedEntity, FeedMessage, StopTimeUpdate, TripDescriptor, TripUpdate,
};
use departsync_server::timetable::{Fit, Share, Timetable, TimetableError, metres_between};
use departsync_server::walk::Place;

use common::{ac_transit, bart, bay_ferry, round_trips};

/// The first second of 2027-01-10 in UTC, the last day of the BART
/// timetable.
const BART_LAST_DAY: i64 = 1_799_539_200;

/// The first second of 2026-08-10 in UTC, the first day of the BART
/// timetable.
const BART_FIRST_DAY: i64 = 1_786_320_000;

fn place(latitude: f64, longitude: f64) -> Place {
    Place {
        latitude,
        longitude,
    }
}

/// The point that the Routes API gives for the station 19th Street Oakland.
/// It stands for all platforms.
fn station_19th_street() -> Place {
    place(37.8077665, -122.2689671)
}

fn station_12th_street() -> Place {
    place(37.8035, -122.2716)
}

fn station_richmond() -> Place {
    place(37.9368, -122.3531)
}

fn station_rockridge() -> Place {
    place(37.8447, -122.2512)
}

/// A place on Broadway between the two stops at 17th Street.
fn broadway_at_17th() -> Place {
    place(37.8064, -122.2699)
}

fn alice_at_2nd() -> Place {
    place(37.79442, -122.271546)
}

fn grand_at_webster() -> Place {
    place(37.811111, -122.265079)
}

fn washington_at_2nd() -> Place {
    place(37.796567, -122.27785)
}

fn read(files: &common::Files) -> Timetable {
    Timetable::from_zip(&files.zip()).unwrap()
}

fn error_of(files: &common::Files) -> String {
    match Timetable::from_zip(&files.zip()) {
        Ok(_) => panic!("the files were read as a timetable"),
        Err(error) => error.to_string(),
    }
}

/// The id of the stop at which a ride on `line` from `from` to `to` starts.
fn boarding_stop(timetable: &Timetable, line: &str, from: Place, to: Place) -> Option<String> {
    timetable
        .boarding(line, from, to)
        .map(|boarding| boarding.stop.id.clone())
}

/// A feed with one trip for each of `trips`: its trip id, its line and the
/// stops that it calls at.
fn feed(trips: &[(&str, &str, &[&str])]) -> FeedMessage {
    FeedMessage {
        header: None,
        entity: trips
            .iter()
            .map(|(trip, line, stops)| FeedEntity {
                trip_update: Some(TripUpdate {
                    trip: Some(TripDescriptor {
                        trip_id: Some(trip.to_string()),
                        schedule_relationship: None,
                        route_id: Some(line.to_string()),
                    }),
                    stop_time_update: stops
                        .iter()
                        .map(|stop| StopTimeUpdate {
                            stop_sequence: None,
                            arrival: None,
                            departure: None,
                            stop_id: Some(stop.to_string()),
                            schedule_relationship: None,
                        })
                        .collect(),
                }),
            })
            .collect(),
    }
}

#[test]
fn reads_the_stops_the_lines_and_the_days() {
    let timetable = read(&bart());

    // The row without a position is not a stop.
    assert_eq!(timetable.stop_count(), 15);
    assert_eq!(timetable.line_count(), 6);
    assert_eq!(timetable.first_day().unwrap().to_string(), "2026-08-10");
    assert_eq!(timetable.last_day().unwrap().to_string(), "2027-01-10");
}

#[test]
fn a_byte_order_mark_does_not_hide_the_first_column() {
    // Some agencies begin a file with the mark.  The csv reader drops it.
    let timetable = read(&ac_transit());

    assert_eq!(timetable.stop_count(), 16);
    assert_eq!(
        boarding_stop(&timetable, "12", broadway_at_17th(), alice_at_2nd()).as_deref(),
        Some("50958")
    );
}

#[test]
fn the_days_come_from_the_added_days_when_there_is_no_calendar() {
    let timetable = read(&ac_transit());

    // 2026-12-25 is a day on which a service is taken away.
    assert_eq!(timetable.first_day().unwrap().to_string(), "2026-08-09");
    assert_eq!(timetable.last_day().unwrap().to_string(), "2026-12-05");
}

#[test]
fn the_feed_information_gives_the_days_only_without_a_calendar() {
    let timetable = read(&bart().without("calendar.txt"));
    assert_eq!(timetable.first_day().unwrap().to_string(), "2026-08-10");
    assert_eq!(timetable.last_day().unwrap().to_string(), "2026-08-30");

    let timetable = read(&bart().without("calendar.txt").without("feed_info.txt"));
    assert_eq!(timetable.first_day(), None);
    assert_eq!(timetable.last_day(), None);
    assert!(!timetable.is_over(i64::MAX));
    assert!(!timetable.starts_later(0));
}

#[test]
fn the_feed_information_does_not_widen_the_days_of_the_calendar() {
    let feed_info = "feed_publisher_name,feed_start_date,feed_end_date\n\
                     Bay Area Rapid Transit,20260101,20271231\n";
    let timetable = read(&bart().with("feed_info.txt", feed_info));

    assert_eq!(timetable.first_day().unwrap().to_string(), "2026-08-10");
    assert_eq!(timetable.last_day().unwrap().to_string(), "2027-01-10");
}

#[test]
fn a_day_that_is_not_a_date_is_left_out() {
    let calendar = "service_id,start_date,end_date\n\
                    a,20260810,20270110\n\
                    b,2026-08-01,20271340\n\
                    c,,\n";
    let timetable = read(&bart().with("calendar.txt", calendar));

    assert_eq!(timetable.first_day().unwrap().to_string(), "2026-08-10");
    assert_eq!(timetable.last_day().unwrap().to_string(), "2027-01-10");
}

#[test]
fn the_last_day_is_over_when_it_is_over_in_every_time_zone() {
    let timetable = read(&bart());
    let over_at = BART_LAST_DAY + 36 * 3600;

    assert!(!timetable.is_over(BART_LAST_DAY));
    assert!(!timetable.is_over(over_at - 1));
    assert!(timetable.is_over(over_at));
}

#[test]
fn the_first_day_is_later_until_it_begins_in_some_time_zone() {
    let timetable = read(&bart());
    let begins_at = BART_FIRST_DAY - 14 * 3600;

    assert!(timetable.starts_later(begins_at - 1));
    assert!(!timetable.starts_later(begins_at));
    assert!(!timetable.starts_later(BART_FIRST_DAY));
}

#[test]
fn a_station_gives_the_platform_of_the_line() {
    let timetable = read(&bart());
    let from = station_19th_street();

    let boarding = timetable
        .boarding("Orange-N", from, station_richmond())
        .unwrap();
    assert_eq!(boarding.stop.id, "900201");
    assert_eq!(boarding.stop.name, "19th Street Oakland");
    assert_eq!(boarding.line.id, "Orange-N");
    assert_eq!(boarding.line.colour.as_deref(), Some("#ff9933"));

    assert_eq!(
        boarding_stop(&timetable, "Red-N", from, station_richmond()).as_deref(),
        Some("900201")
    );
    assert_eq!(
        boarding_stop(&timetable, "Yellow-N", from, station_rockridge()).as_deref(),
        Some("900203")
    );
    assert_eq!(
        boarding_stop(&timetable, "Yellow-S", from, station_12th_street()).as_deref(),
        Some("900202")
    );
}

#[test]
fn a_line_that_does_not_go_on_to_the_destination_has_no_stop() {
    let timetable = read(&bart());
    let from = station_19th_street();

    // The line turns off before Richmond.
    assert_eq!(
        boarding_stop(&timetable, "Yellow-N", from, station_richmond()),
        None
    );
    // The line runs the other way.
    assert_eq!(
        boarding_stop(&timetable, "Orange-N", from, station_12th_street()),
        None
    );
    assert_eq!(
        boarding_stop(&timetable, "Orange-S", from, station_richmond()),
        None
    );
    // The timetable has no such line.
    assert_eq!(
        boarding_stop(&timetable, "Green-N", from, station_richmond()),
        None
    );
    // A ride does not end where it starts.
    assert_eq!(boarding_stop(&timetable, "Orange-N", from, from), None);
}

#[test]
fn the_direction_of_the_ride_gives_the_side_of_the_street() {
    let timetable = read(&ac_transit());
    let from = broadway_at_17th();

    assert_eq!(
        boarding_stop(&timetable, "12", from, alice_at_2nd()).as_deref(),
        Some("50958")
    );
    assert_eq!(
        boarding_stop(&timetable, "12", from, grand_at_webster()).as_deref(),
        Some("53335")
    );
    // Line 72 calls at the same two stops and ends elsewhere.
    assert_eq!(boarding_stop(&timetable, "72", from, alice_at_2nd()), None);
    assert_eq!(
        boarding_stop(&timetable, "72", from, washington_at_2nd()).as_deref(),
        Some("50958")
    );
}

#[test]
fn the_nearest_of_several_stops_of_a_line_is_taken() {
    let timetable = read(&ac_transit());

    // The stops at 19th Street and at 17th Street are 198 m apart, and
    // line 12 calls at both on the way south.
    let at_19th = place(37.807922, -122.269089);
    assert!(metres_between(at_19th, place(37.806323, -122.270078)) < 300.0);
    assert_eq!(
        boarding_stop(&timetable, "12", at_19th, alice_at_2nd()).as_deref(),
        Some("54700")
    );
}

#[test]
fn the_lines_from_a_stop_are_those_that_go_on_to_one_of_the_places() {
    let timetable = read(&ac_transit());
    let lines_from = |stop: &str, ends: &[Place]| -> Vec<String> {
        let lines = timetable.lines_from(stop, ends);
        lines.iter().map(|line| line.id.clone()).collect()
    };
    let broadway_at_3rd = place(37.796891, -122.275956);

    // Line 12 toward the south calls at 19th Street, at 17th Street and
    // then at Broadway & 3rd St.  Line 72 joins it at 17th Street.
    assert_eq!(lines_from("54700", &[broadway_at_3rd]), ["12"]);
    assert_eq!(lines_from("50958", &[broadway_at_3rd]), ["12", "72"]);
    // Only line 12 goes on to Alice St & 2nd St.
    assert_eq!(lines_from("50958", &[alice_at_2nd()]), ["12"]);
    // Toward the north both lines call at stop 53335 after Broadway & 3rd
    // St, not before it.  Line 12 goes on to Grand Av & Webster St.
    assert!(lines_from("53335", &[broadway_at_3rd]).is_empty());
    assert_eq!(
        lines_from("53335", &[broadway_at_3rd, grand_at_webster()]),
        ["12"]
    );
    // A stop is not after itself, and the last stop of a trip toward the
    // south has none after it.
    assert!(lines_from("50958", &[broadway_at_17th()]).is_empty());
    assert!(lines_from("50292", &[alice_at_2nd()]).is_empty());
    // A stop that the timetable does not have, and no place at all.
    assert!(lines_from("1", &[broadway_at_3rd]).is_empty());
    assert!(lines_from("50958", &[]).is_empty());
}

#[test]
fn a_call_at_which_riders_cannot_get_on_or_off_is_no_start_and_no_end_of_a_ride() {
    // Line 72 toward the south takes no riders on at Broadway & 17th St
    // and at its last stop, and it sets none down at its first stop and at
    // Broadway & 12th St.  At Broadway & 3rd St both are to be arranged.
    // The first rows of line 12 leave the two columns empty.
    let files = ac_transit().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type\n\
         12-south,09:00:00,09:00:00,53353,10,,\n\
         12-south,09:01:00,09:01:00,54700,20,,\n\
         12-south,09:02:00,09:02:00,50958,30,0,0\n\
         12-south,09:04:00,09:04:00,55222,40,0,0\n\
         12-south,09:08:00,09:08:00,57080,50,0,0\n\
         12-south,09:12:00,09:12:00,50292,60,0,0\n\
         72-south,09:00:00,09:00:00,59567,1,0,1\n\
         72-south,09:03:00,09:03:00,50958,2,1,0\n\
         72-south,09:05:00,09:05:00,55222,3,0,1\n\
         72-south,09:09:00,09:09:00,57080,4,2,3\n\
         72-south,09:11:00,09:11:00,51632,5,1,0\n",
    );
    let timetable = read(&files);
    let lines_from = |stop: &str, end: Place| -> Vec<String> {
        let lines = timetable.lines_from(stop, &[end]);
        lines.iter().map(|line| line.id.clone()).collect()
    };
    let first_of_72 = place(37.81001, -122.272771);
    let broadway_at_12th = place(37.802652, -122.2724);
    let broadway_at_3rd = place(37.796891, -122.275956);

    // No rider gets on line 72 at Broadway & 17th St.
    assert_eq!(lines_from("50958", broadway_at_3rd), ["12"]);
    assert_eq!(
        boarding_stop(&timetable, "72", broadway_at_17th(), broadway_at_3rd),
        None
    );
    // No rider gets off it at Broadway & 12th St.
    assert!(lines_from("59567", broadway_at_12th).is_empty());
    assert_eq!(
        boarding_stop(&timetable, "72", first_of_72, broadway_at_12th),
        None
    );
    // A call that is to be arranged is a call.  Of the stops of line 72
    // this place is within reach of Broadway & 3rd St alone.
    let east_of_3rd = place(37.796891, -122.2735);
    assert!(metres_between(east_of_3rd, washington_at_2nd()) > 300.0);
    assert_eq!(lines_from("59567", east_of_3rd), ["72"]);
    assert_eq!(lines_from("55222", broadway_at_3rd), ["12", "72"]);
    assert_eq!(lines_from("57080", washington_at_2nd()), ["72"]);
    assert_eq!(
        boarding_stop(&timetable, "72", first_of_72, broadway_at_3rd).as_deref(),
        Some("59567")
    );
    // So is a call without a value.
    assert_eq!(lines_from("54700", broadway_at_3rd), ["12"]);
    assert_eq!(
        boarding_stop(&timetable, "12", broadway_at_17th(), broadway_at_3rd).as_deref(),
        Some("50958")
    );
}

#[test]
fn a_place_far_from_every_stop_of_the_line_has_no_stop() {
    let timetable = read(&ac_transit());

    // 404 m from the nearest stop of line 12 toward the south: more than
    // the reach of 300 m.
    let far = place(37.8148, -122.2670);
    assert!(metres_between(far, place(37.811175, -122.267044)) > 300.0);
    assert_eq!(boarding_stop(&timetable, "12", far, alice_at_2nd()), None);
    // The same for the end of the ride.
    assert_eq!(
        boarding_stop(&timetable, "12", broadway_at_17th(), far),
        None
    );
}

#[test]
fn the_calls_of_a_trip_are_put_in_the_order_of_their_numbers() {
    let timetable = read(&ac_transit());

    // The file lists the call of trip `12-south` at Broadway & 3rd St
    // before its other calls.  Read in the file's order, the trip would go
    // from there north to 12th Street, and its stop would be taken.
    let broadway_at_3rd = place(37.796891, -122.275956);
    let broadway_at_12th = place(37.802652, -122.2724);
    assert_eq!(
        boarding_stop(&timetable, "12", broadway_at_3rd, broadway_at_12th).as_deref(),
        Some("59393")
    );
}

/// The ids of the stops of the station of `stop_id`.
fn station_stop_ids<'a>(timetable: &'a Timetable, stop_id: &str) -> Vec<&'a str> {
    let stops = timetable.station_stops(stop_id);
    stops.iter().map(|stop| stop.id.as_str()).collect()
}

/// The name of the station of the stop `stop_id`.
fn station_name<'a>(timetable: &'a Timetable, stop_id: &str) -> Option<&'a str> {
    let stops = timetable.station_stops(stop_id);
    let stop = stops.iter().find(|stop| stop.id == stop_id).unwrap();
    timetable.station_name(stop)
}

#[test]
fn the_stops_of_a_station_are_those_with_its_id_as_their_parent() {
    let timetable = read(&bart());

    // 19th Street has three platforms.  Its row without a position is not
    // a stop, and the station's own row is no part of the station.
    for platform in ["900201", "900202", "900203"] {
        assert_eq!(
            station_stop_ids(&timetable, platform),
            ["900201", "900202", "900203"],
            "{platform}"
        );
        assert_eq!(
            station_name(&timetable, platform),
            Some("19th Street Oakland")
        );
    }
    assert_eq!(station_stop_ids(&timetable, "900209"), ["900209"]);
    assert_eq!(station_name(&timetable, "900209"), None);
    assert!(station_stop_ids(&timetable, "900200").is_empty());
    assert!(station_stop_ids(&timetable, "nowhere").is_empty());

    let ferry = read(&bay_ferry());
    assert_eq!(
        station_stop_ids(&ferry, "72012"),
        ["72011", "72012", "72013"]
    );
    assert_eq!(
        station_name(&ferry, "72012"),
        Some("San Francisco Ferry Building")
    );
}

#[test]
fn a_stop_that_is_no_part_of_a_station_is_alone() {
    // The file names no station for the platforms of 12th Street.
    let timetable = read(&bart());
    assert_eq!(station_stop_ids(&timetable, "900101"), ["900101"]);
    assert_eq!(station_name(&timetable, "900101"), None);

    // AC Transit's file has no column for the station.
    let timetable = read(&ac_transit());
    assert_eq!(station_stop_ids(&timetable, "50958"), ["50958"]);
    assert_eq!(station_name(&timetable, "50958"), None);
}

#[test]
fn a_station_has_a_name_also_without_a_position_and_none_without_a_row() {
    // The station `S` has no position, and the station `T` has no row.
    let stops = "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
                 S,Central,,,1,\n\
                 900201,Central platform 1,37.808065,-122.268720,0,S\n\
                 900202,Central platform 2,37.808060,-122.268722,0,S\n\
                 904601,Richmond,37.936795,-122.353004,0,T\n\
                 904602,Richmond,37.936731,-122.353117,0,T\n";
    let timetable = read(&bart().with("stops.txt", stops));

    assert_eq!(station_stop_ids(&timetable, "900202"), ["900201", "900202"]);
    assert_eq!(station_name(&timetable, "900202"), Some("Central"));
    assert_eq!(station_stop_ids(&timetable, "904601"), ["904601", "904602"]);
    assert_eq!(station_name(&timetable, "904601"), None);
}

#[test]
fn the_last_call_of_a_trip_is_at_its_last_stop() {
    let timetable = read(&bart());

    // The trip `orange-n` ends at Richmond.  A feed's number for the call
    // makes no difference.
    assert!(timetable.is_last_call("orange-n", "904601", None));
    assert!(timetable.is_last_call("orange-n", "904601", Some(4)));
    assert!(timetable.is_last_call("orange-n", "904601", Some(1)));
    // Its first call and a call on the way are not the last.
    assert!(!timetable.is_last_call("orange-n", "900101", None));
    assert!(!timetable.is_last_call("orange-n", "900301", Some(3)));
    // The trip `orange-s` starts at Richmond, from the other platform.
    assert!(!timetable.is_last_call("orange-s", "904602", None));
    assert!(!timetable.is_last_call("orange-s", "904601", None));
    // A stop that the trip does not call at, and one that is unknown.
    assert!(!timetable.is_last_call("orange-n", "903101", None));
    assert!(!timetable.is_last_call("orange-n", "", None));
}

#[test]
fn the_last_call_is_the_one_with_the_largest_number() {
    let timetable = read(&ac_transit());

    // The file lists the call of trip `12-south` at Broadway & 3rd St
    // first and the one at Alice St & 2nd St last.  The numbers give the
    // same end here, so the rows are turned round for a second reading.
    assert!(timetable.is_last_call("12-south", "50292", None));
    assert!(!timetable.is_last_call("12-south", "57080", None));
    let turned = read(&ac_transit().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         12-south,09:12:00,09:12:00,50292,60\n\
         12-south,09:08:00,09:08:00,57080,50\n\
         12-south,09:00:00,09:00:00,53353,10\n",
    ));
    assert!(turned.is_last_call("12-south", "50292", None));
    assert!(!turned.is_last_call("12-south", "53353", None));
}

#[test]
fn a_trip_that_the_timetable_does_not_hold_has_no_last_call() {
    let timetable = read(&bart());

    assert!(!timetable.is_last_call("another-trip", "904601", None));
    assert!(!timetable.is_last_call("", "904601", None));
}

#[test]
fn a_trip_of_one_call_has_no_last_call() {
    let timetable = read(&bart().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         orange-n,08:00:00,08:00:00,900101,1\n\
         orange-n,08:25:00,08:25:00,904601,4\n\
         red-n,08:35:00,08:35:00,904601,4\n",
    ));

    assert!(timetable.is_last_call("orange-n", "904601", None));
    assert!(!timetable.is_last_call("red-n", "904601", None));
    // The file names the trip `red-s`, and no call of it.
    assert!(!timetable.is_last_call("red-s", "900102", None));
}

#[test]
fn a_trip_with_a_row_that_is_left_out_has_no_last_call() {
    // The last row of `orange-n` is at a stop without a position, which the
    // timetable does not hold, and the last row of `red-n` has a number
    // that cannot be read.  Without those rows each trip would seem to end
    // at MacArthur.  The trip `yellow-n` has all its rows.
    let timetable = read(&bart().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         orange-n,08:00:00,08:00:00,900101,1\n\
         orange-n,08:05:00,08:05:00,900301,3\n\
         orange-n,08:25:00,08:25:00,900200,4\n\
         red-n,08:10:00,08:10:00,900101,1\n\
         red-n,08:15:00,08:15:00,900301,3\n\
         red-n,08:35:00,08:35:00,904601,last\n\
         yellow-n,08:05:00,08:05:00,900103,1\n\
         yellow-n,08:10:00,08:10:00,900303,3\n",
    ));

    assert!(!timetable.is_last_call("orange-n", "900301", None));
    assert!(!timetable.is_last_call("red-n", "900301", None));
    assert!(!timetable.is_last_call("red-n", "904601", None));
    assert!(timetable.is_last_call("yellow-n", "900303", None));
}

#[test]
fn a_trip_with_two_calls_of_one_number_has_no_last_call() {
    // Which of the two calls with the number 4 comes last is not known.
    let timetable = read(&bart().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         orange-n,08:00:00,08:00:00,900101,1\n\
         orange-n,08:05:00,08:05:00,900301,4\n\
         orange-n,08:25:00,08:25:00,904601,4\n",
    ));

    assert!(!timetable.is_last_call("orange-n", "900301", None));
    assert!(!timetable.is_last_call("orange-n", "904601", None));
}

#[test]
fn a_trip_that_calls_at_its_last_stop_twice_ends_at_the_later_call() {
    let timetable = read(&round_trips());

    // The feed gives the last call the timetable's number, 8, or its place
    // in the trip, 4.
    assert!(timetable.is_last_call("12-north", "50292", Some(8)));
    assert!(timetable.is_last_call("12-north", "50292", Some(4)));
    // The first call has the number 2 or the place 1.  Riders get on there.
    assert!(!timetable.is_last_call("12-north", "50292", Some(2)));
    assert!(!timetable.is_last_call("12-north", "50292", Some(1)));
    // A stop on the way.
    assert!(!timetable.is_last_call("12-north", "52999", Some(6)));
}

#[test]
fn of_three_calls_at_the_last_stop_only_the_third_is_the_last() {
    let timetable = read(&ac_transit().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         12-north,09:00:00,09:00:00,50292,1\n\
         12-north,09:03:00,09:03:00,59393,2\n\
         12-north,09:06:00,09:06:00,50292,3\n\
         12-north,09:09:00,09:09:00,52999,4\n\
         12-north,09:12:00,09:12:00,50292,5\n",
    ));

    assert!(!timetable.is_last_call("12-north", "50292", Some(1)));
    assert!(!timetable.is_last_call("12-north", "50292", Some(3)));
    assert!(timetable.is_last_call("12-north", "50292", Some(5)));
}

#[test]
fn a_call_at_such_a_stop_without_a_number_is_not_known_to_be_the_last() {
    let timetable = read(&round_trips());

    assert!(!timetable.is_last_call("12-north", "50292", None));
}

#[test]
fn the_place_of_the_earlier_call_counts_when_the_numbers_begin_at_0() {
    // The trip's first call has the number 0 in the timetable.  A feed that
    // numbers the calls by their place gives it the number 1.
    let timetable = read(&ac_transit().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         12-north,09:00:00,09:00:00,50292,0\n\
         12-north,09:03:00,09:03:00,59393,1\n\
         12-north,09:12:00,09:12:00,50292,2\n",
    ));

    assert!(!timetable.is_last_call("12-north", "50292", Some(0)));
    assert!(!timetable.is_last_call("12-north", "50292", Some(1)));
    assert!(timetable.is_last_call("12-north", "50292", Some(2)));
    assert!(timetable.is_last_call("12-north", "50292", Some(3)));
}

#[test]
fn a_number_that_fits_the_earlier_call_as_well_does_not_make_a_call_the_last() {
    // The trip calls at Broadway & 3rd St with the number 20, as its
    // second call, and ends there with the number 50, as its fifth call.
    let timetable = read(&ac_transit().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         12-north,09:00:00,09:00:00,50292,10\n\
         12-north,09:03:00,09:03:00,59393,20\n\
         12-north,09:07:00,09:07:00,52999,30\n\
         12-north,09:09:00,09:09:00,52894,40\n\
         12-north,09:12:00,09:12:00,59393,50\n",
    ));

    assert!(timetable.is_last_call("12-north", "59393", Some(50)));
    // 5 is the place of the last call.  It is below 20, the timetable's
    // number of the earlier call, so it could be a number of that call.
    assert!(!timetable.is_last_call("12-north", "59393", Some(5)));
    assert!(!timetable.is_last_call("12-north", "59393", Some(20)));
    assert!(!timetable.is_last_call("12-north", "59393", Some(2)));
}

#[test]
fn a_colour_comes_from_the_timetable_when_it_has_six_digits() {
    let timetable = read(&ac_transit());
    let line_12 = timetable
        .boarding("12", broadway_at_17th(), alice_at_2nd())
        .unwrap()
        .line;
    let line_72 = timetable
        .boarding("72", broadway_at_17th(), washington_at_2nd())
        .unwrap()
        .line;

    assert_eq!(line_12.colour.as_deref(), Some("#2b589c"));
    // The file gives line 72 no colour.
    assert_eq!(line_72.colour, None);
}

#[test]
fn a_line_without_a_short_name_is_known_by_its_long_name() {
    let routes = "route_id,route_short_name,route_long_name,route_color\n\
                  Orange-N,,Berryessa to Richmond,FF9933\n\
                  Red-N,Red-N,Millbrae to Richmond,FF0000\n";
    let timetable = read(&bart().with("routes.txt", routes));
    let from = station_19th_street();

    let boarding = timetable
        .boarding("Berryessa to Richmond", from, station_richmond())
        .unwrap();
    assert_eq!(boarding.line.id, "Orange-N");
    assert_eq!(boarding.line.name, "Berryessa to Richmond");
    // A line with a short name is not known by its long one.
    assert_eq!(
        boarding_stop(&timetable, "Millbrae to Richmond", from, station_richmond()),
        None
    );
    assert_eq!(
        boarding_stop(&timetable, "Red-N", from, station_richmond()).as_deref(),
        Some("900201")
    );
}

#[test]
fn knows_its_agency_by_name_without_case_and_punctuation() {
    let timetable = read(&ac_transit());
    assert!(timetable.is_agency("AC Transit"));
    assert!(timetable.is_agency("AC TRANSIT"));
    assert!(timetable.is_agency("A.C. Transit"));
    assert!(!timetable.is_agency("Bay Area Rapid Transit"));
    assert!(!timetable.is_agency(""));
    assert!(!timetable.is_agency(" - "));

    assert!(read(&bart()).is_agency("Bay Area Rapid Transit"));
}

#[test]
fn counts_the_ids_of_a_feed_that_it_holds() {
    let timetable = read(&bart());
    let feed = feed(&[
        ("orange-n", "Orange-N", &["900201", "900301", "904601"]),
        ("red-n", "Red-N", &["900201", "900301"]),
        ("another-trip", "Red-N", &["900201", "909999"]),
        ("a-fourth", "Green-N", &["", "900202"]),
        ("", "", &[]),
    ]);

    assert_eq!(
        timetable.fit(&feed),
        Fit {
            stops: Share { found: 4, of: 5 },
            lines: Share { found: 2, of: 3 },
            trips: Share { found: 2, of: 4 },
        }
    );
}

#[test]
fn a_feed_without_trips_has_nothing_to_count() {
    let timetable = read(&bart());
    let empty = FeedMessage {
        header: None,
        entity: vec![FeedEntity { trip_update: None }],
    };

    assert_eq!(timetable.fit(&empty), Fit::default());
}

#[test]
fn bytes_that_are_no_zip_file_are_refused() {
    for bytes in [&b""[..], b"not a zip file", b"PK\x03\x04 and no more"] {
        let Err(error) = Timetable::from_zip(bytes) else {
            panic!("{bytes:?} was read as a timetable");
        };
        assert!(matches!(error, TimetableError::Zip(_)), "{error}");
    }
}

#[test]
fn a_zip_file_without_one_of_the_tables_is_refused() {
    for name in [
        "agency.txt",
        "stops.txt",
        "routes.txt",
        "trips.txt",
        "stop_times.txt",
    ] {
        assert_eq!(
            error_of(&bart().without(name)),
            format!("the timetable has no {name}")
        );
    }
}

#[test]
fn a_timetable_without_stops_lines_or_calls_is_refused() {
    let no_positions = "stop_id,stop_name\n900201,19th Street Oakland\n";
    assert_eq!(
        error_of(&bart().with("stops.txt", no_positions)),
        "the timetable holds no stop with a position"
    );
    let out_of_range =
        "stop_id,stop_name,stop_lat,stop_lon\n900201,19th Street Oakland,137.8,-122.2\n";
    assert_eq!(
        error_of(&bart().with("stops.txt", out_of_range)),
        "the timetable holds no stop with a position"
    );
    assert_eq!(
        error_of(&bart().with("routes.txt", "route_id,route_short_name\n")),
        "the timetable holds no line"
    );
    let other_trips = "trip_id,stop_id,stop_sequence\nunknown,900201,1\norange-n,900201,first\n";
    assert_eq!(
        error_of(&bart().with("stop_times.txt", other_trips)),
        "the timetable holds no trip that calls at a stop"
    );
}

#[test]
fn rows_with_values_that_cannot_be_used_are_left_out() {
    let stops = "stop_id,stop_name,stop_lat,stop_lon\n\
                 900201,19th Street Oakland,37.808065,-122.268720\n\
                 904601,Richmond,37.936795,-122.353004\n\
                 N,Not a number,nan,-122.0\n\
                 I,Without an end,inf,-122.0\n\
                 ,Without an id,37.8,-122.2\n";
    // The second row gives the trip of the first to another line, and the
    // third names a line that the timetable does not have.
    let trips = "route_id,service_id,trip_id\n\
                 Orange-N,weekday,orange-n\n\
                 Red-N,weekday,orange-n\n\
                 Green-N,weekday,red-n\n";
    let timetable = read(&bart().with("stops.txt", stops).with("trips.txt", trips));
    let from = station_19th_street();

    assert_eq!(timetable.stop_count(), 2);
    assert_eq!(
        boarding_stop(&timetable, "Orange-N", from, station_richmond()).as_deref(),
        Some("900201")
    );
    assert_eq!(
        boarding_stop(&timetable, "Red-N", from, station_richmond()),
        None
    );
}

#[test]
fn rows_of_uneven_length_and_values_with_spaces_are_read() {
    let stops = "stop_id, stop_name ,stop_lat,stop_lon,zone_id\n\
                 900201 , 19th Street Oakland , 37.808065 , -122.268720\n\
                 904601,\"Richmond\",37.936795,-122.353004,zone,more\n\
                 900201,A second row with the same id,37.0,-122.0\n";
    let timetable = read(&bart().with("stops.txt", stops));

    assert_eq!(timetable.stop_count(), 2);
    let boarding = timetable
        .boarding("Orange-N", station_19th_street(), station_richmond())
        .unwrap();
    assert_eq!(boarding.stop.id, "900201");
    assert_eq!(boarding.stop.name, "19th Street Oakland");
}
