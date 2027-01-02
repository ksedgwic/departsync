//! Makes targets for the watch app: from the ways that a routing service
//! found to a destination, or from the timetables for a direction, with
//! the entrance that the routing service names.

use serde::ser::SerializeMap;
use serde::{Serialize, Serializer};

use crate::colours::{LineColours, shows_on_black};
use crate::timetable::{Boarding, Direction, Line, Stop, Timetable, Trains, metres_between};
use crate::transit::{Ride, RideColour, Ways};
use crate::walk::Place;

/// The colour of a line for which neither the routing service nor the
/// timetable gives one that the dial can show.
const NO_COLOUR: &str = "#9e9e9e";

/// The longest line name that the dial writes into a line's box.
const MAX_BOX_NAME_CHARS: usize = 3;

/// The longest stop name that stays on one row of the dial.
const MAX_ROW_CHARS: usize = 14;

/// How much longer than the shortest one the walk at the end of a way may
/// be, in seconds.  The Routes API also gives ways that leave a line after
/// a stop or two and go the rest on foot.  Such a line does not lead to the
/// destination.
const MAX_EXTRA_WALK_SECONDS: u32 = 420;

/// How far from the place where the user starts the station of a
/// direction may lie, in metres: about 25 minutes on foot.  A user names a
/// direction at a station or on the way to it, and the nearest station of
/// an agency can be in another city.
const STATION_REACH_METRES: f64 = 2_000.0;

/// A target in the form in which the watch app saves it: one stop, or the
/// stops of one station, and the lines that take the user from there
/// toward one destination or in one direction.
#[derive(Clone, Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Target {
    /// The name of the stop, or of the station when the target holds
    /// several of its stops, on one or two rows.
    pub stop: Vec<String>,
    /// The kind of transit, such as `BART` or `bus`.
    pub via: String,
    /// The name of the destination, or the word of the direction.
    pub destination: String,
    /// The agency's code at the feed source.
    pub agency: String,
    /// The first of `stop_ids`, for a client that asks for the departures
    /// at one stop.
    pub stop_id: String,
    /// The stops' ids in the agency's feed: first the stops that the
    /// routing service's ways start at, in the order of the ways, then the
    /// station's other stops, in the order of the timetable.  A target for
    /// a direction has them all in the order of the timetable.
    pub stop_ids: Vec<String>,
    /// The lines: first those of the routing service's ways, in the order
    /// of the ways, then the others, in the order of the timetable.  A
    /// target for a direction has them all in the order of the timetable.
    #[serde(serialize_with = "lines_by_id")]
    pub lines: Vec<TargetLine>,
    /// Where the walk on the street ends: the station's entrance, or the
    /// stop itself.  For a direction without a ride of the routing service
    /// it is the target's first platform.
    pub entrance: Place,
    /// The seconds from the entrance to the platform.  0 at a stop on the
    /// street, and for a direction without a ride of the routing service.
    pub seconds_to_platform: u32,
    /// The time on foot from the start of the ways to the vehicle, in
    /// seconds, with the way from the entrance to the platform: that of the
    /// first way that starts at this target.  It belongs to the request,
    /// not to the target: a client shows it and does not save it.  Left out
    /// when the routing service gives a step there without a time that can
    /// be read, and for a direction without a ride of the routing service.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub walk_seconds: Option<u32>,
    /// The length of that way in metres.  Left out without `walk_seconds`,
    /// and when the routing service gives a step without a length.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub walk_metres: Option<u32>,
}

/// One line of a target.
#[derive(Clone, Debug, PartialEq)]
pub struct TargetLine {
    /// The line's id in the agency's feed.
    pub id: String,
    /// `#rrggbb`.
    pub colour: String,
    /// The name to write in the line's box.  Empty for a line that is known
    /// by its colour alone.
    pub name: String,
}

#[derive(Serialize)]
struct LineLook<'a> {
    colour: &'a str,
    #[serde(skip_serializing_if = "str::is_empty")]
    name: &'a str,
}

/// Writes the lines as the app reads them: an object with one entry for
/// each line, under the line's id.
fn lines_by_id<S: Serializer>(lines: &[TargetLine], serializer: S) -> Result<S::Ok, S::Error> {
    let mut map = serializer.serialize_map(Some(lines.len()))?;
    for line in lines {
        map.serialize_entry(
            &line.id,
            &LineLook {
                colour: &line.colour,
                name: &line.name,
            },
        )?;
    }
    map.end()
}

/// An agency that targets can be made for.
#[derive(Clone, Copy)]
pub struct Agency<'a> {
    /// The agency's code at the feed source.
    pub code: &'a str,
    /// The word for the kind of transit on the dial, such as `BART`.
    /// Without it the word comes from the kind of vehicle.
    pub via: Option<&'a str>,
    pub timetable: &'a Timetable,
}

/// `place` with six decimals, which is about a tenth of a metre.  The
/// Routes API gives some places with the error of a binary fraction, as in
/// -122.26785999999998.
fn rounded(place: Place) -> Place {
    let round = |degrees: f64| (degrees * 1e6).round() / 1e6;
    Place {
        latitude: round(place.latitude),
        longitude: round(place.longitude),
    }
}

/// The word for a kind of vehicle, as the Routes API names the kinds.
fn vehicle_word(vehicle: &str) -> &'static str {
    match vehicle {
        "BUS" | "INTERCITY_BUS" | "TROLLEYBUS" | "SHARE_TAXI" => "bus",
        "FERRY" => "ferry",
        "TRAM" | "METRO_RAIL" => "light rail",
        "CABLE_CAR" => "cable car",
        "SUBWAY"
        | "HEAVY_RAIL"
        | "COMMUTER_TRAIN"
        | "HIGH_SPEED_TRAIN"
        | "LONG_DISTANCE_TRAIN"
        | "RAIL"
        | "MONORAIL" => "train",
        _ => "transit",
    }
}

/// A stop's name on one or two rows for the centre of the dial.
///
/// A note in brackets at the end, as in `Broadway & 17th St (19th St
/// BART)`, is left out.  A name that is too long for one row is split at
/// the sign between its two parts: ` / ` or ` - `, which is dropped, or
/// ` & `, which begins the second row.  A name without such a sign is split
/// at the space nearest to its middle.
pub fn stop_rows(name: &str) -> Vec<String> {
    let name = name.split_whitespace().collect::<Vec<_>>().join(" ");
    let name = match name.rfind(" (") {
        Some(bracket) if name.ends_with(')') => &name[..bracket],
        _ => name.as_str(),
    };
    if name.chars().count() <= MAX_ROW_CHARS {
        return vec![name.to_string()];
    }
    for sign in [" / ", " - "] {
        if let Some((first, second)) = name.split_once(sign) {
            return vec![first.to_string(), second.to_string()];
        }
    }
    if let Some((first, second)) = name.split_once(" & ") {
        return vec![first.to_string(), format!("& {second}")];
    }
    let middle = name.len() / 2;
    let split = name
        .match_indices(' ')
        .map(|(at, _)| at)
        .min_by_key(|at| at.abs_diff(middle));
    match split {
        Some(at) => vec![name[..at].to_string(), name[at + 1..].to_string()],
        None => vec![name.to_string()],
    }
}

/// The colours that one answer of the routing service gives, for the lines
/// of the agencies' timetables: under the agency's code and the line's id.
///
/// The routing service names an agency and a line by their names.  The
/// line of a ride is looked up as for a target: it is the line of that name
/// that the agency's timetable has between the two stops of the ride.  So a
/// line of the same name elsewhere does not get the colour.  A colour is
/// left out when its agency has no timetable here, or when the timetable
/// has no such line.  Of two colours for one line the first is taken.
pub fn colours_in_answer(seen: &[RideColour], agencies: &[Agency<'_>]) -> LineColours {
    let mut colours = LineColours::default();
    for seen in seen {
        let Some(agency) = agencies
            .iter()
            .find(|agency| agency.timetable.is_agency(&seen.agency))
        else {
            continue;
        };
        let Some(boarding) = agency.timetable.boarding(&seen.line, seen.from, seen.to) else {
            continue;
        };
        if colours.of(agency.code, &boarding.line.id).is_none() {
            colours.set(agency.code, &boarding.line.id, &seen.colour);
        }
    }
    colours
}

/// `line` as a target of the agency `agency` holds it.  Its colour is the
/// one that `colours` holds for it, and without one the timetable's.  A
/// colour that does not show on black is passed over.
fn target_line(agency: &str, line: &Line, colours: &LineColours) -> TargetLine {
    let colour = colours
        .of(agency, &line.id)
        .into_iter()
        .chain(line.colour.as_deref())
        .find(|colour| shows_on_black(colour))
        .unwrap_or(NO_COLOUR);
    TargetLine {
        id: line.id.clone(),
        colour: colour.to_string(),
        name: if line.name.chars().count() <= MAX_BOX_NAME_CHARS {
            line.name.clone()
        } else {
            String::new()
        },
    }
}

/// The direction that `words` name in place of a destination: the word
/// for a direction alone, with or without `bound` after it, as in `South`,
/// `northbound` or `east bound`.  `None` for any other words: `South San
/// Francisco` names a place.
pub fn direction_asked(words: &str) -> Option<Direction> {
    let word: String = words
        .trim_end_matches('.')
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-')
        .collect::<String>()
        .to_ascii_lowercase();
    Direction::from_word(&word).or_else(|| Direction::from_word(word.strip_suffix("bound")?))
}

/// The trains that become one target for a direction, with their agency.
pub struct TrainsToward<'t> {
    agency: Agency<'t>,
    trains: Trains<'t>,
}

impl TrainsToward<'_> {
    /// A place that these trains go to: the last stop of one of them.  The
    /// way there from the station starts on one of the target's platforms,
    /// so a routing service that is asked for it names the station's
    /// entrance.
    pub fn end(&self) -> Place {
        self.trains.end.place
    }
}

/// The trains of a direction that the user named in place of a
/// destination, for a user who starts at `start`.
///
/// Each agency gives the trains that leave its station nearest to `start`
/// in the direction, when that station lies within `STATION_REACH_METRES`.
/// `Timetable::trains_toward` says which trains they are and which
/// platforms are taken together.  Each of its entries is one entry here
/// and becomes one target.  The entries of the nearest station come first.
pub fn trains_toward<'t>(
    direction: Direction,
    start: Place,
    agencies: &[Agency<'t>],
) -> Vec<TrainsToward<'t>> {
    let mut found: Vec<(f64, TrainsToward<'t>)> = Vec::new();
    for &agency in agencies {
        let entries = agency
            .timetable
            .trains_toward(direction, start, STATION_REACH_METRES);
        // One distance for the station, so that its entries stay in the
        // order of the timetable.
        let metres = entries
            .iter()
            .flat_map(|trains| &trains.stops)
            .map(|stop| metres_between(start, stop.place))
            .fold(f64::INFINITY, f64::min);
        for trains in entries {
            found.push((metres, TrainsToward { agency, trains }));
        }
    }
    // The sort keeps the order of equal distances.
    found.sort_by(|a, b| a.0.total_cmp(&b.0));
    found.into_iter().map(|(_, trains)| trains).collect()
}

/// Makes the targets for a direction: one for each entry of `found`, in
/// that order, with the direction's word as its destination.
///
/// The timetable gives a target its platforms and its lines, and the
/// routing service its entrance.  `answers` holds the service's ways from
/// the place where the user starts to `end` of each entry, in the order of
/// `found`.  The first ride of an entry's ways that starts on one of its
/// platforms gives the target the entrance, the time from there to the
/// platform and the walk from the start, as a ride does in `targets`.  The
/// ways that leave now come before those of the later time.  A ride from
/// another platform of the station does not count: the time to the
/// platform is that of the ride's own platform.
///
/// An entry without such a ride, or without an answer, becomes a target
/// without an entrance and without a time to the platform: the walk ends
/// at its first platform.  It has no walk from the start either.  The way
/// of a user who starts far from the station begins with another ride.
///
/// The departures call keeps each line of a target at each of its stops.
/// A line whose id is the same in both directions leaves a platform in one
/// of them.  Where trains of one id leave one platform in two directions,
/// the target lists both: a departure of the feed carries the line and not
/// the direction.
///
/// A line has the colour that `colours` holds for it, as in `targets`.
pub fn targets_toward(
    direction: Direction,
    found: &[TrainsToward<'_>],
    answers: &[Ways],
    colours: &LineColours,
) -> Vec<Target> {
    let mut targets = Vec::new();
    for (index, TrainsToward { agency, trains }) in found.iter().enumerate() {
        let Some(&first) = trains.stops.first() else {
            continue;
        };
        let name = match agency.timetable.station_name(first) {
            Some(station) if trains.stops.len() > 1 => station,
            _ => &first.name,
        };
        let starts_here = |ride: &&Ride| {
            agency.timetable.is_agency(&ride.agency)
                && agency
                    .timetable
                    .boarding(&ride.line, ride.from, ride.to)
                    .is_some_and(|boarding| {
                        trains.stops.iter().any(|stop| stop.id == boarding.stop.id)
                    })
        };
        let ride = answers.get(index).and_then(|ways| {
            ways.leaving_now
                .iter()
                .chain(&ways.leaving_later)
                .find(starts_here)
        });
        let entrance = ride.and_then(|ride| ride.entrance);
        let walk = ride.and_then(|ride| ride.walk_to_ride);
        targets.push(Target {
            stop: stop_rows(name),
            via: agency.via.unwrap_or("train").to_string(),
            destination: direction.word().to_string(),
            agency: agency.code.to_string(),
            stop_id: first.id.clone(),
            stop_ids: trains.stops.iter().map(|stop| stop.id.clone()).collect(),
            lines: trains
                .lines
                .iter()
                .map(|line| target_line(agency.code, line, colours))
                .collect(),
            entrance: rounded(entrance.map_or(first.place, |entrance| entrance.place)),
            seconds_to_platform: entrance.map_or(0, |entrance| entrance.seconds_to_platform),
            walk_seconds: walk.map(|walk| walk.seconds),
            walk_metres: walk.and_then(|walk| walk.metres),
        });
    }
    targets
}

/// A ride whose agency has a timetable here, with the stop and the line
/// that the timetable has for it.
struct Found<'r, 't> {
    ride: &'r Ride,
    agency: Agency<'t>,
    boarding: Boarding<'t>,
}

/// A time for the routing service's second answer: the next noon of a
/// Monday to Friday after `now`, in seconds since the Unix epoch.
///
/// The routing service gives the ways that are best at one time, and a
/// target is used on other days than that of its setup.  A line that does
/// not run when the user sets the target up, such as a bus of the daytime
/// late in the evening, is in none of the ways that leave then.
///
/// The noon is that of the zone of whole hours around the longitude of
/// `start`: the server has no table of time zones.  The clocks of a place
/// differ from that zone, mostly by an hour or less.  The day can be a
/// holiday with the timetable of a Sunday.
pub fn weekday_noon(now: i64, start: Place) -> i64 {
    const DAY: i64 = 86_400;
    // The sun passes 15 degrees of longitude in an hour.
    let ahead_of_utc = (start.longitude / 15.0).round() as i64 * 3600;
    let there = now + ahead_of_utc;
    let mut day = there.div_euclid(DAY);
    if there.rem_euclid(DAY) >= DAY / 2 {
        day += 1;
    }
    // Day 0 was a Thursday, so days 2 and 3 of a week are its Saturday
    // and Sunday.
    while matches!(day.rem_euclid(7), 2 | 3) {
        day += 1;
    }
    day * DAY + DAY / 2 - ahead_of_utc
}

/// The rides of one answer whose agency has a timetable here and whose
/// stop the timetable has, without those whose way ends with a walk that
/// is more than `MAX_EXTRA_WALK_SECONDS` longer than the shortest such
/// walk of the answer.
fn leading_to_the_destination<'r, 't>(
    rides: &'r [Ride],
    agencies: &[Agency<'t>],
) -> Vec<Found<'r, 't>> {
    let found: Vec<Found<'_, '_>> = rides
        .iter()
        .filter_map(|ride| {
            let agency = *agencies
                .iter()
                .find(|agency| agency.timetable.is_agency(&ride.agency))?;
            let boarding = agency.timetable.boarding(&ride.line, ride.from, ride.to)?;
            Some(Found {
                ride,
                agency,
                boarding,
            })
        })
        .collect();
    let shortest_walk = found
        .iter()
        .filter_map(|way| way.ride.seconds_from_last_stop)
        .min();
    let longest_walk =
        shortest_walk.map(|shortest| shortest.saturating_add(MAX_EXTRA_WALK_SECONDS));
    found
        .into_iter()
        .filter(|way| {
            // A walk of unknown length is not known to be too long.
            way.ride
                .seconds_from_last_stop
                .zip(longest_walk)
                .is_none_or(|(seconds, longest)| seconds <= longest)
        })
        .collect()
}

/// Makes the targets for the rides that a routing service found.
/// `answers` holds the rides of each of its answers, which are for
/// different times; the rides of the first answer come first.  The target
/// with the shortest way on foot from the start to its vehicle is first.
/// Targets with equal ways, and after them those whose way has no time,
/// are in the order of the service's ways.
///
/// Each ride is looked up in the timetable of its agency, which gives the
/// stop and the line as the agency's feed names them.  A ride is left out
/// when its agency has no timetable here, or when the timetable has no stop
/// for it.  Of the others a ride is left out when the walk at the end of
/// its way is more than `MAX_EXTRA_WALK_SECONDS` longer than the shortest
/// such walk of its answer.  The rides of another answer do not count
/// there: the best way at night can end farther from the destination than
/// the best way at noon, and it is the one that runs at night.
///
/// Each station that one of the remaining rides starts at becomes one
/// target, and so does each such stop that is no part of a station.  The
/// target's stops and lines come from the timetable.  Its stops are the
/// stops of the station at which a line takes riders on and goes on to a
/// place where one of these rides of the station's agency ends: trains to
/// one destination can leave from two platforms, a ferry line from two
/// gates, and the limited and the express bus from two bays of a terminal.
/// Its lines are those lines.  The routing service names the lines of the
/// ways that are best at the time of the request, and each at one stop.
/// Another line of the timetable serves the same ride at another time, and
/// a line of the ways can call at several stops near the user.
///
/// The end of another agency's ride does not count.  A bus that the user
/// leaves at a train station ends beside a platform that the trains in the
/// other direction reach from the user's station.
///
/// The departures call keeps each line of a target at each of its stops.  So
/// a stop of the station is left out of the target when one of the target's
/// lines would then leave one of its stops for another place: a line can
/// leave one bay of a terminal in one direction and another bay in the
/// other.  Such a stop becomes a target of its own when a ride starts at it.
///
/// A line has the colour that `colours` holds for it: the routing service's
/// colour, from this answer or an earlier one.  Without it the colour is the
/// timetable's.
pub fn targets(
    answers: &[&[Ride]],
    agencies: &[Agency<'_>],
    destination: &str,
    colours: &LineColours,
) -> Vec<Target> {
    let kept: Vec<Found<'_, '_>> = answers
        .iter()
        .flat_map(|rides| leading_to_the_destination(rides, agencies))
        .collect();

    let mut targets: Vec<Target> = Vec::new();
    for first in &kept {
        let agency = first.agency;
        let stop = first.boarding.stop;
        if targets
            .iter()
            .any(|target| target.agency == agency.code && target.stop_ids.contains(&stop.id))
        {
            continue;
        }
        let of_this_agency = || kept.iter().filter(|way| way.agency.code == agency.code);
        let ends: Vec<Place> = of_this_agency().map(|way| way.ride.to).collect();
        // The stops of the station from which a line goes on, each with
        // those lines, without the stops of an earlier target.  The stop of
        // this ride is one of them.
        let mut at_station: Vec<(&Stop, Vec<&Line>)> = agency
            .timetable
            .station_stops(&stop.id)
            .into_iter()
            .filter(|stop| {
                !targets.iter().any(|target| {
                    target.agency == agency.code && target.stop_ids.contains(&stop.id)
                })
            })
            .map(|stop| (stop, agency.timetable.lines_from(&stop.id, &ends)))
            .filter(|(_, lines)| !lines.is_empty())
            .collect();
        if !at_station.iter().any(|(other, _)| other.id == stop.id) {
            continue;
        }
        // The stops of the rides come first, in the order of the ways.
        // The stop of this ride is the first of them: the stops of the
        // earlier ways are in the earlier targets.
        at_station.sort_by_key(|(stop, _)| {
            of_this_agency()
                .position(|way| way.boarding.stop.id == stop.id)
                .unwrap_or(usize::MAX)
        });
        // Whether one of `lines` leaves `stop` and is not among `own`, the
        // lines that go on from the stop to the end of a ride.
        let leaves_for_another_place = |stop: &Stop, own: &[&Line], lines: &[&Line]| {
            lines.iter().any(|line| {
                !own.iter().any(|known| known.id == line.id)
                    && agency.timetable.leaves_from(line, &stop.id)
            })
        };
        let mut served: Vec<(&Stop, Vec<&Line>)> = Vec::new();
        for (other, lines) in at_station {
            let fits = served.iter().all(|(member, member_lines)| {
                !leaves_for_another_place(member, member_lines, &lines)
                    && !leaves_for_another_place(other, &lines, member_lines)
            });
            if fits {
                served.push((other, lines));
            }
        }
        let from_station = || served.iter().flat_map(|(_, lines)| lines.iter().copied());
        // The lines of the rides come first, in the order of the ways.
        let of_rides = of_this_agency()
            .map(|way| way.boarding.line)
            .filter(|line| from_station().any(|known| known.id == line.id));
        let mut lines: Vec<TargetLine> = Vec::new();
        for line in of_rides.chain(from_station()) {
            if lines.iter().any(|known| known.id == line.id) {
                continue;
            }
            lines.push(target_line(agency.code, line, colours));
        }
        // A station's stops can have names of their own, such as the gates
        // of a ferry terminal.
        let name = match agency.timetable.station_name(stop) {
            Some(station) if served.len() > 1 => station,
            _ => &stop.name,
        };
        targets.push(Target {
            stop: stop_rows(name),
            via: agency
                .via
                .unwrap_or_else(|| vehicle_word(&first.ride.vehicle))
                .to_string(),
            destination: destination.to_string(),
            agency: agency.code.to_string(),
            stop_id: stop.id.clone(),
            stop_ids: served.iter().map(|(stop, _)| stop.id.clone()).collect(),
            lines,
            entrance: rounded(
                first
                    .ride
                    .entrance
                    .map_or(stop.place, |entrance| entrance.place),
            ),
            seconds_to_platform: first
                .ride
                .entrance
                .map_or(0, |entrance| entrance.seconds_to_platform),
            walk_seconds: first.ride.walk_to_ride.map(|walk| walk.seconds),
            walk_metres: first.ride.walk_to_ride.and_then(|walk| walk.metres),
        });
    }
    // The sort keeps the order of equal targets.
    targets.sort_by_key(|target| target.walk_seconds.unwrap_or(u32::MAX));
    targets
}
