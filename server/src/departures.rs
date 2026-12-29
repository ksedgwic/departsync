//! Selects the departures at the stops of a target from a GTFS-realtime
//! trip-update feed.

use serde::Serialize;

use crate::colours::{LineColours, shows_on_black};
use crate::gtfs_rt::{FeedMessage, STOP_SKIPPED, StopTimeUpdate, TRIP_CANCELED, TRIP_DELETED};
use crate::timetable::Timetable;

/// How far ahead the answer reaches, in seconds.  The watch's dial shows
/// one hour.
pub const HORIZON_SECS: i64 = 3600;

/// One predicted departure at a stop.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Departure {
    /// The stop that the vehicle leaves from, as the feed names it in
    /// `stop_id`.
    pub stop: String,
    /// The line, as the feed names it in `route_id`.
    pub line: String,
    /// The predicted departure, in seconds since the Unix epoch.
    pub time: i64,
    /// The feed's id for the trip.  It is the same in successive feeds, so
    /// a client can follow one vehicle from answer to answer.
    pub trip: String,
    /// The line's colour as `#rrggbb`.  `None` when the server holds none
    /// for the line, or one that the dial cannot show.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub colour: Option<String>,
}

/// Returns the departures at each of `stops` from `now` to
/// `now + HORIZON_SECS`, earliest first.  The stops are the platforms or
/// gates of one station that a target holds, or one stop.
///
/// `lines` limits the answer to those lines; an empty slice keeps every
/// line.  Cancelled and deleted trips and stops that a trip skips are left
/// out.
///
/// `timetable` is the agency's timetable, when there is one.  A feed also
/// has an entry for the stop at which a trip ends.  The vehicle arrives
/// there and takes nobody on, so the entry is left out when the timetable
/// says that the call is the trip's last.
pub fn departures_at_stops(
    feed: &FeedMessage,
    stops: &[String],
    lines: &[String],
    now: i64,
    timetable: Option<&Timetable>,
) -> Vec<Departure> {
    let mut found = Vec::new();
    for trip_update in feed.entity.iter().filter_map(|e| e.trip_update.as_ref()) {
        let Some(trip) = &trip_update.trip else {
            continue;
        };
        if matches!(
            trip.schedule_relationship,
            Some(TRIP_CANCELED | TRIP_DELETED)
        ) {
            continue;
        }
        let line = trip.route_id.as_deref().unwrap_or_default();
        if !lines.is_empty() && !lines.iter().any(|l| l == line) {
            continue;
        }
        let trip_id = trip.trip_id.as_deref().unwrap_or_default();
        for update in &trip_update.stop_time_update {
            let Some(stop) = update.stop_id.as_deref() else {
                continue;
            };
            if !stops.iter().any(|asked| asked == stop) {
                continue;
            }
            if timetable.is_some_and(|timetable| {
                timetable.is_last_call(trip_id, stop, update.stop_sequence)
            }) {
                continue;
            }
            let Some(time) = departure_time(update) else {
                continue;
            };
            if time < now || time > now + HORIZON_SECS {
                continue;
            }
            found.push(Departure {
                stop: stop.to_string(),
                line: line.to_string(),
                time,
                trip: trip_id.to_string(),
                colour: None,
            });
        }
    }
    found.sort_by(|a, b| {
        (a.time, &a.line, &a.trip, &a.stop).cmp(&(b.time, &b.line, &b.trip, &b.stop))
    });
    found
}

/// Gives each departure the colour that `colours` holds for its line of
/// the agency `agency`.  A departure whose line has no colour there, or one
/// that the dial cannot show, is left without a colour.
pub fn set_colours(departures: &mut [Departure], agency: &str, colours: &LineColours) {
    for departure in departures {
        departure.colour = colours
            .of(agency, &departure.line)
            .filter(|colour| shows_on_black(colour))
            .map(str::to_string);
    }
}

/// The time a vehicle leaves the stop, or `None` when the trip skips the
/// stop or the feed gives no time.
///
/// Some feeds give only an arrival time for most stops.  It then stands in
/// for the departure.
fn departure_time(update: &StopTimeUpdate) -> Option<i64> {
    if update.schedule_relationship == Some(STOP_SKIPPED) {
        return None;
    }
    let departure = update.departure.as_ref().and_then(|event| event.time);
    let arrival = update.arrival.as_ref().and_then(|event| event.time);
    departure.or(arrival)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::gtfs_rt::{FeedEntity, StopTimeEvent, TripDescriptor, TripUpdate};

    const NOW: i64 = 1_000_000;

    fn event(time: i64) -> Option<StopTimeEvent> {
        Some(StopTimeEvent { time: Some(time) })
    }

    fn stop_time(stop: &str, arrival: Option<i64>, departure: Option<i64>) -> StopTimeUpdate {
        StopTimeUpdate {
            stop_sequence: None,
            arrival: arrival.and_then(event),
            departure: departure.and_then(event),
            stop_id: Some(stop.to_string()),
            schedule_relationship: None,
        }
    }

    fn trip(trip_id: &str, line: &str, stop_times: Vec<StopTimeUpdate>) -> FeedEntity {
        FeedEntity {
            trip_update: Some(TripUpdate {
                trip: Some(TripDescriptor {
                    trip_id: Some(trip_id.to_string()),
                    schedule_relationship: None,
                    route_id: Some(line.to_string()),
                }),
                stop_time_update: stop_times,
            }),
        }
    }

    fn feed(entity: Vec<FeedEntity>) -> FeedMessage {
        FeedMessage {
            header: None,
            entity,
        }
    }

    fn lines(names: &[&str]) -> Vec<String> {
        names.iter().map(|name| name.to_string()).collect()
    }

    fn stops(ids: &[&str]) -> Vec<String> {
        ids.iter().map(|id| id.to_string()).collect()
    }

    fn times(departures: &[Departure]) -> Vec<i64> {
        departures.iter().map(|d| d.time).collect()
    }

    #[test]
    fn keeps_only_the_asked_stop() {
        let feed = feed(vec![trip(
            "t1",
            "12",
            vec![
                stop_time("A", None, Some(NOW + 60)),
                stop_time("B", None, Some(NOW + 120)),
            ],
        )]);
        let found = departures_at_stops(&feed, &stops(&["B"]), &[], NOW, None);
        assert_eq!(
            found,
            vec![Departure {
                stop: "B".to_string(),
                line: "12".to_string(),
                time: NOW + 120,
                trip: "t1".to_string(),
                colour: None,
            }]
        );
    }

    #[test]
    fn keeps_the_departures_of_every_asked_stop() {
        let feed = feed(vec![
            trip("t1", "12", vec![stop_time("A", None, Some(NOW + 300))]),
            trip("t2", "72", vec![stop_time("B", None, Some(NOW + 60))]),
            trip("t3", "12", vec![stop_time("C", None, Some(NOW + 120))]),
            trip("t4", "72", vec![stop_time("A", None, Some(NOW + 180))]),
        ]);
        let found = departures_at_stops(&feed, &stops(&["A", "B"]), &[], NOW, None);
        let found: Vec<(&str, &str, i64)> = found
            .iter()
            .map(|d| (d.stop.as_str(), d.trip.as_str(), d.time))
            .collect();
        assert_eq!(
            found,
            [
                ("B", "t2", NOW + 60),
                ("A", "t4", NOW + 180),
                ("A", "t1", NOW + 300)
            ]
        );
        // The lines are those of all asked stops.
        let found = departures_at_stops(&feed, &stops(&["A", "B"]), &lines(&["72"]), NOW, None);
        assert_eq!(times(&found), vec![NOW + 60, NOW + 180]);
    }

    #[test]
    fn a_trip_that_calls_at_two_asked_stops_is_listed_at_each() {
        let feed = feed(vec![trip(
            "t1",
            "12",
            vec![
                stop_time("A", None, Some(NOW + 60)),
                stop_time("B", None, Some(NOW + 120)),
            ],
        )]);
        let found = departures_at_stops(&feed, &stops(&["A", "B"]), &[], NOW, None);
        let found: Vec<(&str, i64)> = found.iter().map(|d| (d.stop.as_str(), d.time)).collect();
        assert_eq!(found, [("A", NOW + 60), ("B", NOW + 120)]);
    }

    #[test]
    fn no_asked_stop_gives_no_departures() {
        let feed = feed(vec![trip(
            "t1",
            "12",
            vec![stop_time("A", None, Some(NOW + 60))],
        )]);
        assert!(departures_at_stops(&feed, &[], &[], NOW, None).is_empty());
    }

    #[test]
    fn a_departure_gets_the_colour_of_its_line_of_the_agency() {
        let feed = feed(vec![
            trip("t1", "12", vec![stop_time("A", None, Some(NOW + 60))]),
            trip("t2", "72", vec![stop_time("A", None, Some(NOW + 120))]),
            trip("t3", "651", vec![stop_time("A", None, Some(NOW + 180))]),
            trip("t4", "12", vec![stop_time("A", None, Some(NOW + 240))]),
        ]);
        let mut colours = LineColours::default();
        colours.set("AC", "12", "#87d2df");
        // Another agency has a line 72.  The dial cannot show the colour of
        // line 651.
        colours.set("BA", "72", "#249870");
        colours.set("AC", "651", "#3f0000");

        let mut found = departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None);
        set_colours(&mut found, "AC", &colours);
        let colours_found: Vec<Option<&str>> = found.iter().map(|d| d.colour.as_deref()).collect();
        assert_eq!(
            colours_found,
            vec![Some("#87d2df"), None, None, Some("#87d2df")]
        );
    }

    #[test]
    fn keeps_only_the_asked_lines() {
        let feed = feed(vec![
            trip("t1", "12", vec![stop_time("A", None, Some(NOW + 60))]),
            trip("t2", "72", vec![stop_time("A", None, Some(NOW + 120))]),
            trip("t3", "72M", vec![stop_time("A", None, Some(NOW + 180))]),
        ]);
        let found = departures_at_stops(&feed, &stops(&["A"]), &lines(&["12", "72M"]), NOW, None);
        assert_eq!(times(&found), vec![NOW + 60, NOW + 180]);
        let all = departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None);
        assert_eq!(all.len(), 3);
    }

    #[test]
    fn a_line_name_must_match_in_full() {
        let feed = feed(vec![trip(
            "t1",
            "72M",
            vec![stop_time("A", None, Some(NOW))],
        )]);
        assert!(departures_at_stops(&feed, &stops(&["A"]), &lines(&["72"]), NOW, None).is_empty());
    }

    #[test]
    fn sorts_by_time() {
        let feed = feed(vec![
            trip("late", "12", vec![stop_time("A", None, Some(NOW + 900))]),
            trip("early", "12", vec![stop_time("A", None, Some(NOW + 30))]),
        ]);
        let found = departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None);
        assert_eq!(times(&found), vec![NOW + 30, NOW + 900]);
    }

    #[test]
    fn uses_the_arrival_when_there_is_no_departure() {
        let feed = feed(vec![
            trip("t1", "12", vec![stop_time("A", Some(NOW + 50), None)]),
            trip(
                "t2",
                "12",
                vec![stop_time("A", Some(NOW + 100), Some(NOW + 130))],
            ),
        ]);
        let found = departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None);
        assert_eq!(times(&found), vec![NOW + 50, NOW + 130]);
    }

    #[test]
    fn leaves_out_a_stop_without_a_time() {
        let feed = feed(vec![trip("t1", "12", vec![stop_time("A", None, None)])]);
        assert!(departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None).is_empty());
    }

    #[test]
    fn leaves_out_cancelled_and_deleted_trips() {
        for relationship in [TRIP_CANCELED, TRIP_DELETED] {
            let mut removed = trip("t1", "12", vec![stop_time("A", None, Some(NOW + 60))]);
            removed
                .trip_update
                .as_mut()
                .unwrap()
                .trip
                .as_mut()
                .unwrap()
                .schedule_relationship = Some(relationship);
            let feed = feed(vec![removed]);
            assert!(departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None).is_empty());
        }
    }

    #[test]
    fn keeps_trips_with_another_schedule_relationship() {
        // 0 is SCHEDULED, 2 UNSCHEDULED, 6 DUPLICATED, 8 NEW: all of them run.
        for relationship in [0, 2, 6, 8] {
            let mut running = trip("t1", "12", vec![stop_time("A", None, Some(NOW + 60))]);
            running
                .trip_update
                .as_mut()
                .unwrap()
                .trip
                .as_mut()
                .unwrap()
                .schedule_relationship = Some(relationship);
            let feed = feed(vec![running]);
            assert_eq!(
                departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None).len(),
                1
            );
        }
    }

    #[test]
    fn leaves_out_skipped_stops() {
        let mut skipped = stop_time("A", None, Some(NOW + 60));
        skipped.schedule_relationship = Some(STOP_SKIPPED);
        let feed = feed(vec![trip("t1", "12", vec![skipped])]);
        assert!(departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None).is_empty());
    }

    #[test]
    fn keeps_departures_from_now_to_the_horizon() {
        let feed = feed(vec![
            trip("past", "12", vec![stop_time("A", None, Some(NOW - 1))]),
            trip("now", "12", vec![stop_time("A", None, Some(NOW))]),
            trip(
                "last",
                "12",
                vec![stop_time("A", None, Some(NOW + HORIZON_SECS))],
            ),
            trip(
                "beyond",
                "12",
                vec![stop_time("A", None, Some(NOW + HORIZON_SECS + 1))],
            ),
        ]);
        let found = departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None);
        assert_eq!(times(&found), vec![NOW, NOW + HORIZON_SECS]);
    }

    #[test]
    fn a_trip_without_a_line_matches_no_asked_line() {
        let mut entity = trip("t1", "", vec![stop_time("A", None, Some(NOW + 60))]);
        entity
            .trip_update
            .as_mut()
            .unwrap()
            .trip
            .as_mut()
            .unwrap()
            .route_id = None;
        let feed = feed(vec![entity]);
        assert!(departures_at_stops(&feed, &stops(&["A"]), &lines(&["12"]), NOW, None).is_empty());
        assert_eq!(
            departures_at_stops(&feed, &stops(&["A"]), &[], NOW, None).len(),
            1
        );
    }
}
