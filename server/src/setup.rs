//! Makes targets for the watch app from the ways that a routing service
//! found.

use serde::ser::SerializeMap;
use serde::{Serialize, Serializer};

use crate::timetable::Timetable;
use crate::transit::Ride;
use crate::walk::Place;

/// The colour of a line for which neither the routing service nor the
/// timetable gives one.
const NO_COLOUR: &str = "#9e9e9e";

/// The longest line name that the dial writes into a line's box.
const MAX_BOX_NAME_CHARS: usize = 3;

/// The longest stop name that stays on one row of the dial.
const MAX_ROW_CHARS: usize = 14;

/// A target in the form in which the watch app saves it: one stop, and the
/// lines that take the user from it toward one destination.
#[derive(Clone, Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Target {
    /// The stop's name, on one or two rows.
    pub stop: Vec<String>,
    /// The kind of transit, such as `BART` or `bus`.
    pub via: String,
    pub destination: String,
    /// The agency's code at the feed source.
    pub agency: String,
    /// The stop's id in the agency's feed.
    pub stop_id: String,
    /// The lines, the routing service's first choice first.
    #[serde(serialize_with = "lines_by_id")]
    pub lines: Vec<TargetLine>,
    /// Where the walk on the street ends: the station's entrance, or the
    /// stop itself.
    pub entrance: Place,
    /// The seconds from the entrance to the platform.  0 at a stop on the
    /// street.
    pub seconds_to_platform: u32,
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

/// Makes the targets for the rides that a routing service found, the
/// service's first choice first.
///
/// Each ride is looked up in the timetable of its agency, which gives the
/// stop and the line as the agency's feed names them.  Rides that start at
/// the same stop become one target with several lines.  A ride is left out
/// when its agency has no timetable here, or when the timetable has no stop
/// for it.
pub fn targets(rides: &[Ride], agencies: &[Agency<'_>], destination: &str) -> Vec<Target> {
    let mut targets: Vec<Target> = Vec::new();
    for ride in rides {
        let Some(agency) = agencies
            .iter()
            .find(|agency| agency.timetable.is_agency(&ride.agency))
        else {
            continue;
        };
        let Some(boarding) = agency.timetable.boarding(&ride.line, ride.from, ride.to) else {
            continue;
        };
        let line = TargetLine {
            id: boarding.line.id.clone(),
            colour: ride
                .colour
                .clone()
                .or_else(|| boarding.line.colour.clone())
                .unwrap_or_else(|| NO_COLOUR.to_string()),
            name: if boarding.line.name.chars().count() <= MAX_BOX_NAME_CHARS {
                boarding.line.name.clone()
            } else {
                String::new()
            },
        };
        let same_stop = targets
            .iter_mut()
            .find(|target| target.agency == agency.code && target.stop_id == boarding.stop.id);
        match same_stop {
            Some(target) => {
                if !target.lines.iter().any(|known| known.id == line.id) {
                    target.lines.push(line);
                }
            }
            None => targets.push(Target {
                stop: stop_rows(&boarding.stop.name),
                via: agency
                    .via
                    .unwrap_or_else(|| vehicle_word(&ride.vehicle))
                    .to_string(),
                destination: destination.to_string(),
                agency: agency.code.to_string(),
                stop_id: boarding.stop.id.clone(),
                lines: vec![line],
                entrance: rounded(
                    ride.entrance
                        .map_or(boarding.stop.place, |entrance| entrance.place),
                ),
                seconds_to_platform: ride
                    .entrance
                    .map_or(0, |entrance| entrance.seconds_to_platform),
            }),
        }
    }
    targets
}
