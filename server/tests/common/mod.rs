//! Small timetables for the tests, built as GTFS zip files.
//!
//! The rows are taken from the timetables that BART and AC Transit publish.
//! `bart` and `ac_transit` hold a few stops in the centre of Oakland with
//! their ids, names and positions, and the lines that call at them in the
//! order of their calls.  Each line has one trip for each direction, with a
//! trip id that is made up here.  The stops between the chosen ones are
//! left out.
//!
//! `bart_at_pittsburg` and `ac_transit_at_11th_and_clay` hold trips of the
//! saved feeds in `tests/data`, with the trip ids of those feeds.
//! `round_trips` is made up.
//!
//! `bay_ferry` holds the gates of the Ferry Building in San Francisco and
//! three lines of the San Francisco Bay Ferry, with trip ids that are made
//! up here.
//!
//! `transit_center` and `serramonte` hold the bays of two bus terminals as
//! AC Transit and SamTrans list them, each with the lines that leave from
//! it.  The trips are made up: each goes to one or two stops.
//!
//! `bart_at_lake_merritt` and `caltrain` hold a few stations with the
//! lines that call at them and the directions that 511.org's files name
//! for their trips.  The trip ids are made up.
//!
//! `sign` is a picture as the Routes API has it for a line, drawn here.

// Each test file uses a part of this module.
#![allow(dead_code)]

use std::io::{Cursor, Write};

/// The files of a GTFS zip file: the name and the text of each.
#[derive(Clone)]
pub struct Files(Vec<(&'static str, String)>);

impl Files {
    /// These files with `text` as the file `name`, in place of the file of
    /// that name when there is one.
    pub fn with(mut self, name: &'static str, text: &str) -> Self {
        self.0.retain(|(known, _)| *known != name);
        self.0.push((name, text.to_string()));
        self
    }

    /// These files with `rows` after the last row of the file `name`.
    pub fn with_rows(mut self, name: &str, rows: &str) -> Self {
        for (known, text) in &mut self.0 {
            if *known == name {
                text.push_str(rows);
            }
        }
        self
    }

    /// These files without the file `name`.
    pub fn without(mut self, name: &str) -> Self {
        self.0.retain(|(known, _)| *known != name);
        self
    }

    /// The zip file that holds these files.
    pub fn zip(&self) -> Vec<u8> {
        let mut writer = zip::ZipWriter::new(Cursor::new(Vec::new()));
        let options = zip::write::SimpleFileOptions::default()
            .compression_method(zip::CompressionMethod::Deflated);
        for (name, text) in &self.0 {
            writer.start_file(*name, options).unwrap();
            writer.write_all(text.as_bytes()).unwrap();
        }
        writer.finish().unwrap().into_inner()
    }
}

/// The trip ids of the BART timetable.
pub const BART_TRIPS: [&str; 6] = [
    "orange-n", "orange-s", "red-n", "red-s", "yellow-n", "yellow-s",
];

/// A part of BART's timetable in the form in which 511.org publishes it: a
/// stop is one platform, and a line's id names the line and its direction.
///
/// At 19th Street the trains toward Richmond leave from platform 900201,
/// the trains toward Rockridge from 900203, and all trains toward 12th
/// Street from 900202.  `directions.txt` calls the first two kinds
/// northbound and the third southbound.  Row 900200 has no position, as
/// GTFS allows for a part inside a station.  The calendar runs from
/// 2026-08-10 to 2027-01-10; `feed_info.txt` names an earlier end, as
/// BART's own file did in December 2026.
pub fn bart() -> Files {
    Files(vec![
        (
            "agency.txt",
            "agency_id,agency_name,agency_url,agency_timezone\n\
             BA,Bay Area Rapid Transit,https://www.bart.gov/,America/Los_Angeles\n"
                .to_string(),
        ),
        (
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
             900101,12th Street / Oakland City Center,37.803463,-122.271596,0,\n\
             900102,12th Street / Oakland City Center,37.803471,-122.271589,0,\n\
             900103,12th Street / Oakland City Center,37.803508,-122.271694,0,\n\
             900209,19th Street Oakland,37.808078,-122.268758,1,\n\
             900200,19th Street Oakland,,,3,900209\n\
             900201,19th Street Oakland,37.808065,-122.268720,0,900209\n\
             900202,19th Street Oakland,37.808060,-122.268722,0,900209\n\
             900203,19th Street Oakland,37.808105,-122.268821,0,900209\n\
             900301,MacArthur,37.828790,-122.266978,0,\n\
             900302,MacArthur,37.828827,-122.267259,0,\n\
             900303,MacArthur,37.828801,-122.267076,0,\n\
             900304,MacArthur,37.828814,-122.267163,0,\n\
             903101,Rockridge,37.844725,-122.251225,0,\n\
             903102,Rockridge,37.844795,-122.251271,0,\n\
             904601,Richmond,37.936795,-122.353004,0,\n\
             904602,Richmond,37.936731,-122.353117,0,\n"
                .to_string(),
        ),
        (
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             Orange-N,BA,Orange-N,Berryessa/North San Jose to Richmond,1,FF9933\n\
             Orange-S,BA,Orange-S,Richmond to Berryessa/North San Jose,1,FF9933\n\
             Red-N,BA,Red-N,Millbrae/SFIA to Richmond,1,FF0000\n\
             Red-S,BA,Red-S,Richmond to Millbrae/SFIA,1,FF0000\n\
             Yellow-N,BA,Yellow-N,Millbrae/SFIA to Antioch,1,FFFF33\n\
             Yellow-S,BA,Yellow-S,Antioch to Millbrae/SFIA,1,FFFF33\n"
                .to_string(),
        ),
        (
            "trips.txt",
            "route_id,service_id,trip_id,direction_id\n\
             Orange-N,weekday,orange-n,0\n\
             Orange-S,weekday,orange-s,1\n\
             Red-N,weekday,red-n,0\n\
             Red-S,weekday,red-s,1\n\
             Yellow-N,weekday,yellow-n,0\n\
             Yellow-S,weekday,yellow-s,1\n"
                .to_string(),
        ),
        (
            "directions.txt",
            "route_id,direction_id,direction\n\
             Orange-N,0,North\n\
             Orange-S,1,South\n\
             Red-N,0,North\n\
             Red-S,1,South\n\
             Yellow-N,0,North\n\
             Yellow-S,1,South\n"
                .to_string(),
        ),
        (
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
             orange-n,08:00:00,08:00:00,900101,1\n\
             orange-n,08:02:00,08:02:00,900201,2\n\
             orange-n,08:05:00,08:05:00,900301,3\n\
             orange-n,08:25:00,08:25:00,904601,4\n\
             orange-s,08:00:00,08:00:00,904602,1\n\
             orange-s,08:20:00,08:20:00,900302,2\n\
             orange-s,08:23:00,08:23:00,900202,3\n\
             orange-s,08:25:00,08:25:00,900102,4\n\
             red-n,08:10:00,08:10:00,900101,1\n\
             red-n,08:12:00,08:12:00,900201,2\n\
             red-n,08:15:00,08:15:00,900301,3\n\
             red-n,08:35:00,08:35:00,904601,4\n\
             red-s,08:10:00,08:10:00,904602,1\n\
             red-s,08:30:00,08:30:00,900302,2\n\
             red-s,08:33:00,08:33:00,900202,3\n\
             red-s,08:35:00,08:35:00,900102,4\n\
             yellow-n,08:05:00,08:05:00,900103,1\n\
             yellow-n,08:07:00,08:07:00,900203,2\n\
             yellow-n,08:10:00,08:10:00,900303,3\n\
             yellow-n,08:14:00,08:14:00,903101,4\n\
             yellow-s,08:05:00,08:05:00,903102,1\n\
             yellow-s,08:09:00,08:09:00,900304,2\n\
             yellow-s,08:12:00,08:12:00,900202,3\n\
             yellow-s,08:14:00,08:14:00,900102,4\n"
                .to_string(),
        ),
        (
            "calendar.txt",
            "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\n\
             weekday,1,1,1,1,1,0,0,20260810,20270110\n"
                .to_string(),
        ),
        (
            "feed_info.txt",
            "feed_publisher_name,feed_publisher_url,feed_lang,feed_start_date,feed_end_date\n\
             Bay Area Rapid Transit,https://www.bart.gov/,en,20260810,20260830\n"
                .to_string(),
        ),
    ])
}

/// A part of AC Transit's timetable: the lines 12 and 72 on Broadway in
/// Oakland.  A stop is one side of the street, and a line's id is the same
/// in both directions.
///
/// Both lines call at stop 50958 on the way south and at stop 53335, across
/// the street, on the way north.  Line 72 has no colour here.  `stops.txt`
/// begins with a byte order mark.  The days of the timetable, 2026-08-09 to
/// 2026-12-05, come from `calendar_dates.txt` alone.
pub fn ac_transit() -> Files {
    Files(vec![
        (
            "agency.txt",
            "agency_id,agency_name,agency_url,agency_timezone\n\
             AC,AC TRANSIT,https://www.actransit.org,America/Los_Angeles\n"
                .to_string(),
        ),
        (
            "stops.txt",
            "\u{feff}stop_id,stop_name,stop_lat,stop_lon\n\
             53353,Broadway & W Grand Av,37.811175,-122.267044\n\
             54700,Broadway & 19th St (19th St BART),37.807922,-122.269089\n\
             50958,Broadway & 17th St (19th St BART),37.806323,-122.270078\n\
             55222,Broadway & 12th St (12th St BART),37.802652,-122.2724\n\
             57080,Broadway & 3rd St,37.796891,-122.275956\n\
             50292,Alice St & 2nd St,37.79442,-122.271546\n\
             51632,2nd St & Washington St,37.796567,-122.27785\n\
             59393,Broadway & 3rd St,37.796581,-122.275884\n\
             52999,Broadway & 11th St (12th St BART),37.80208,-122.272453\n\
             51111,Broadway & 12th St (12th St BART),37.802806,-122.272015\n\
             52894,Broadway & 15th St,37.805037,-122.270599\n\
             53335,Broadway & 17th St,37.806506,-122.26971\n\
             57111,Broadway & Thomas L Berkley Way (20th St),37.809324,-122.267939\n\
             52899,Grand Av & Webster St,37.811111,-122.265079\n\
             59567,Thomas L Berkley Way (20th St) & San Pablo Av,37.81001,-122.272771\n\
             55770,Thomas L Berkley Way (20th St) & San Pablo Av,37.810217,-122.272968\n"
                .to_string(),
        ),
        (
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             12,AC,12,,3,2B589C\n\
             72,AC,72,,3,\n"
                .to_string(),
        ),
        (
            "trips.txt",
            "route_id,service_id,trip_id,direction_id\n\
             12,weekday,12-south,1\n\
             12,weekday,12-north,0\n\
             72,weekday,72-south,1\n\
             72,weekday,72-north,0\n"
                .to_string(),
        ),
        (
            // The rows of a trip are not in the order of its calls.  GTFS
            // does not ask for that order.
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
             12-south,09:08:00,09:08:00,57080,50\n\
             12-south,09:00:00,09:00:00,53353,10\n\
             12-south,09:01:00,09:01:00,54700,20\n\
             12-south,09:02:00,09:02:00,50958,30\n\
             12-south,09:04:00,09:04:00,55222,40\n\
             12-south,09:12:00,09:12:00,50292,60\n\
             12-north,09:00:00,09:00:00,50292,1\n\
             12-north,09:03:00,09:03:00,59393,2\n\
             12-north,09:07:00,09:07:00,52999,3\n\
             12-north,09:09:00,09:09:00,52894,4\n\
             12-north,09:10:00,09:10:00,53335,5\n\
             12-north,09:12:00,09:12:00,57111,6\n\
             12-north,09:14:00,09:14:00,52899,7\n\
             72-south,09:00:00,09:00:00,59567,1\n\
             72-south,09:03:00,09:03:00,50958,2\n\
             72-south,09:05:00,09:05:00,55222,3\n\
             72-south,09:09:00,09:09:00,57080,4\n\
             72-south,09:11:00,09:11:00,51632,5\n\
             72-north,09:00:00,09:00:00,51632,1\n\
             72-north,09:02:00,09:02:00,59393,2\n\
             72-north,09:06:00,09:06:00,51111,3\n\
             72-north,09:09:00,09:09:00,53335,4\n\
             72-north,09:12:00,09:12:00,55770,5\n"
                .to_string(),
        ),
        (
            "calendar_dates.txt",
            "service_id,date,exception_type\n\
             weekday,20260809,1\n\
             weekday,20261205,1\n\
             weekday,20261225,2\n"
                .to_string(),
        ),
    ])
}

/// A part of BART's timetable of December 2026: the four trips of the line
/// Yellow-N that the saved feed lists at Pittsburg / Bay Point, platform
/// 903801, in the hour after its time, each from North Concord on.  Two of
/// them end at Pittsburg / Bay Point and two go on to Antioch.
pub fn bart_at_pittsburg() -> Files {
    bart()
        .with(
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon\n\
             903701,North Concord / Martinez,38.003369,-122.02449\n\
             903801,Pittsburg / Bay Point,38.018881,-121.944249\n\
             908201,Pittsburg Center,38.016805,-121.889039\n\
             908302,Antioch,37.995415,-121.780353\n",
        )
        .with(
            "trips.txt",
            "route_id,service_id,trip_id\n\
             Yellow-N,weekday,1965317\n\
             Yellow-N,weekday,1965252\n\
             Yellow-N,weekday,1965319\n\
             Yellow-N,weekday,1965254\n",
        )
        .with(
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
             1965317,9:58:00,9:59:00,903701,24\n\
             1965317,10:05:00,10:05:00,903801,25\n\
             1965252,10:07:00,10:07:00,903701,24\n\
             1965252,10:13:00,10:14:00,903801,25\n\
             1965252,10:25:00,10:25:00,908201,26\n\
             1965252,10:32:00,10:33:00,908302,27\n\
             1965319,10:38:00,10:39:00,903701,24\n\
             1965319,10:45:00,10:45:00,903801,25\n\
             1965254,10:47:00,10:47:00,903701,24\n\
             1965254,10:53:00,10:54:00,903801,25\n\
             1965254,11:05:00,11:05:00,908201,26\n\
             1965254,11:12:00,11:13:00,908302,27\n",
        )
}

/// A part of AC Transit's timetable of December 2026: the twelve trips of
/// line 40 that the saved feed lists at 11th St & Clay St, stop 51828, in
/// the hour after its time.  Six of them end at the stop and six start
/// from it.  Each trip has two of its rows here.
pub fn ac_transit_at_11th_and_clay() -> Files {
    ac_transit()
        .with(
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon\n\
             51528,12th & Clay St,37.804172,-122.274889\n\
             51828,11th St & Clay St,37.803309,-122.275305\n\
             52728,11th St & Broadway,37.802032,-122.272189\n",
        )
        .with(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             40,AC,40,Foothill - Bancroft - Bay Fair,3,A30D11\n",
        )
        .with(
            "trips.txt",
            "route_id,service_id,trip_id,direction_id\n\
             40,weekday,12095020,0\n\
             40,weekday,3352020,1\n\
             40,weekday,3452020,0\n\
             40,weekday,12761020,1\n\
             40,weekday,13552020,1\n\
             40,weekday,5997020,0\n\
             40,weekday,14104020,0\n\
             40,weekday,4850020,1\n\
             40,weekday,7870020,1\n\
             40,weekday,8724020,0\n\
             40,weekday,6999020,1\n\
             40,weekday,4955020,0\n",
        )
        .with(
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type\n\
             12095020,10:05:00,10:05:00,51828,1,0,0\n\
             12095020,10:05:50,10:05:50,52728,2,0,0\n\
             3352020,10:04:41,10:04:41,51528,35,0,0\n\
             3352020,10:06:00,10:06:00,51828,36,1,0\n\
             3452020,10:15:00,10:15:00,51828,1,0,0\n\
             3452020,10:15:45,10:15:45,52728,2,0,0\n\
             12761020,10:15:40,10:15:40,51528,68,0,0\n\
             12761020,10:17:00,10:17:00,51828,69,1,0\n\
             13552020,10:24:41,10:24:41,51528,35,0,0\n\
             13552020,10:26:00,10:26:00,51828,36,1,0\n\
             5997020,10:25:00,10:25:00,51828,1,0,0\n\
             5997020,10:25:50,10:25:50,52728,2,0,0\n\
             14104020,10:35:00,10:35:00,51828,1,0,0\n\
             14104020,10:35:45,10:35:45,52728,2,0,0\n\
             4850020,10:35:40,10:35:40,51528,68,0,0\n\
             4850020,10:37:00,10:37:00,51828,69,1,0\n\
             7870020,10:44:41,10:44:41,51528,35,0,0\n\
             7870020,10:46:00,10:46:00,51828,36,1,0\n\
             8724020,10:45:00,10:45:00,51828,1,0,0\n\
             8724020,10:45:50,10:45:50,52728,2,0,0\n\
             6999020,10:55:40,10:55:40,51528,68,0,0\n\
             6999020,10:57:00,10:57:00,51828,69,1,0\n\
             4955020,10:55:00,10:55:00,51828,1,0,0\n\
             4955020,10:55:45,10:55:45,52728,2,0,0\n",
        )
}

/// The stops and lines of `ac_transit` with three trips that are made up.
/// Each ends at Alice St & 2nd St, stop 50292, where it starts.  The
/// numbers of the calls begin at 2 and leave gaps, as Muni's timetable has
/// them.
pub fn round_trips() -> Files {
    ac_transit().with(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         12-north,09:00:00,09:00:00,50292,2\n\
         12-north,09:03:00,09:03:00,59393,4\n\
         12-north,09:07:00,09:07:00,52999,6\n\
         12-north,09:12:00,09:12:00,50292,8\n\
         12-south,09:20:00,09:20:00,50292,2\n\
         12-south,09:23:00,09:23:00,59393,4\n\
         12-south,09:27:00,09:27:00,52999,6\n\
         12-south,09:32:00,09:32:00,50292,8\n\
         72-north,09:40:00,09:40:00,50292,2\n\
         72-north,09:43:00,09:43:00,59393,4\n\
         72-north,09:47:00,09:47:00,52999,6\n\
         72-north,09:52:00,09:52:00,50292,8\n",
    )
}

/// A part of the San Francisco Bay Ferry's timetable of December 2026.
///
/// The Ferry Building is a station, 7201, with three gates.  Line OA leaves
/// for Oakland from Gate G and, once a day, from Gate E.  Line RCH leaves
/// for Richmond from Gate E and from Gate F, and line VJO for Vallejo from
/// Gate E alone.  The boats from Oakland end at Gate G.
pub fn bay_ferry() -> Files {
    bart()
        .with(
            "agency.txt",
            "agency_id,agency_name,agency_url,agency_timezone\n\
             SB,San Francisco Bay Ferry,https://sfbayferry.com,America/Los_Angeles\n",
        )
        .with(
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station,platform_code\n\
             7201,San Francisco Ferry Building,37.79476,-122.3922,1,,\n\
             72011,San Francisco Ferry Building Gate E,37.795106,-122.391612,0,7201,E\n\
             72012,San Francisco Ferry Building Gate G,37.79439,-122.39093,0,7201,G\n\
             72013,San Francisco Ferry Building Gate F,37.79476,-122.39125,0,7201,F\n\
             7209,Oakland Ferry Terminal,37.79509,-122.27976,0,,\n\
             7211,Richmond Ferry Terminal,37.90951,-122.35925,0,,\n\
             7212,Vallejo Ferry Terminal,38.10012,-122.26263,0,,\n",
        )
        .with(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             OA,SB,OA,Oakland & Alameda,4,4fab47\n\
             RCH,SB,RCH,Richmond,4,004576\n\
             VJO,SB,VJO,Vallejo,4,008c99\n",
        )
        .with(
            "trips.txt",
            "route_id,service_id,trip_id\n\
             OA,weekday,oa-from-g\n\
             OA,weekday,oa-from-e\n\
             OA,weekday,oa-to-g\n\
             RCH,weekday,rch-from-e\n\
             RCH,weekday,rch-from-f\n\
             VJO,weekday,vjo-from-e\n",
        )
        .with(
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
             oa-from-g,7:05:00,7:05:00,72012,1\n\
             oa-from-g,7:30:00,7:30:00,7209,2\n\
             oa-from-e,10:05:00,10:05:00,72011,1\n\
             oa-from-e,10:30:00,10:30:00,7209,2\n\
             oa-to-g,6:30:00,6:30:00,7209,1\n\
             oa-to-g,6:55:00,6:55:00,72012,2\n\
             rch-from-e,7:15:00,7:15:00,72011,1\n\
             rch-from-e,7:50:00,7:50:00,7211,2\n\
             rch-from-f,9:35:00,9:35:00,72013,1\n\
             rch-from-f,10:10:00,10:10:00,7211,2\n\
             vjo-from-e,7:00:00,7:00:00,72011,1\n\
             vjo-from-e,8:00:00,8:00:00,7212,2\n",
        )
}

/// A part of AC Transit's timetable of December 2026: its stops in the
/// Salesforce Transit Center in San Francisco.  The file names no station
/// for them.
///
/// Line NL leaves from Bay 30, line NX from Bay 20, line E from Bay 33,
/// and line FS from a stop that has the name of the terminal alone.  The
/// buses of line NX from Oakland end at another stop of that name, where
/// nobody gets on, and those of line NL at Bay 30.  The trips here are
/// made up.  Lines NL and NX both call at Grand Av & Webster St in
/// Oakland, and lines E and FS go to Alice St & 2nd St.  On its way from
/// San Francisco line NL sets riders down at Broadway & 20th St, where
/// nobody gets on.
pub fn transit_center() -> Files {
    ac_transit()
        .with(
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
             50019,Salesforce Transit Center,37.789252,-122.396897,,\n\
             50010,Salesforce Transit Center,37.788419,-122.397609,,\n\
             50020,Salesforce Transit Center Bay 20,37.789012,-122.396855,,\n\
             50030,Salesforce Transit Center Bay 30,37.7898,-122.395854,,\n\
             50033,Salesforce Transit Center Bay 33,37.790237,-122.395619,,\n\
             57111,Broadway & Thomas L Berkley Way (20th St),37.809324,-122.267939,,\n\
             52899,Grand Av & Webster St,37.811111,-122.265079,,\n\
             50292,Alice St & 2nd St,37.79442,-122.271546,,\n",
        )
        .with(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             E,AC,E,Tunnel Rd. - Claremont Transbay,3,BC8E2D\n\
             FS,AC,FS,Shattuck - University Transbay,3,BC8E2D\n\
             NL,AC,NL,MacArthur Transbay Limited,3,2B589C\n\
             NX,AC,NX,Grand Lake - Laurel  Transbay,3,BC8E2D\n",
        )
        .with(
            "trips.txt",
            "route_id,service_id,trip_id,direction_id\n\
             NL,weekday,nl-out,1\n\
             NL,weekday,nl-in,0\n\
             NX,weekday,nx-out,1\n\
             NX,weekday,nx-in,0\n\
             E,weekday,e-out,1\n\
             FS,weekday,fs-out,1\n",
        )
        .with(
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type\n\
             nl-out,17:00:00,17:00:00,50030,1,0,1\n\
             nl-out,17:25:00,17:25:00,57111,2,1,0\n\
             nl-out,17:28:00,17:28:00,52899,3,1,0\n\
             nl-in,7:00:00,7:00:00,52899,1,0,1\n\
             nl-in,7:30:00,7:30:00,50030,2,1,0\n\
             nx-out,17:15:00,17:15:00,50020,1,0,1\n\
             nx-out,17:35:00,17:35:00,52899,2,1,0\n\
             nx-in,7:10:00,7:10:00,52899,1,0,1\n\
             nx-in,7:35:00,7:35:00,50019,2,1,0\n\
             e-out,17:05:00,17:05:00,50033,1,0,1\n\
             e-out,17:30:00,17:30:00,50292,2,1,0\n\
             fs-out,17:10:00,17:10:00,50010,1,0,1\n\
             fs-out,17:40:00,17:40:00,50292,2,1,0\n",
        )
}

/// A part of SamTrans's timetable of December 2026: three of its stops at
/// the Serramonte Shopping Center in Daly City.  The file names no station
/// for them, and two of them have the same name.
///
/// Lines 121 and 122 each call at one stop named Bay 5 in one direction
/// and at the other in the other direction.  From stop 332535 line 121
/// goes on to the Seton Medical Center and line 122 to the BART station of
/// South San Francisco.  From stop 332537 line 122 goes on to the Seton
/// Medical Center and line 121 to Skyline College.  Line 112 calls at Bay
/// 4.  The trips are shortened, and that of line 112 to the Seton Medical
/// Center is made up.
pub fn serramonte() -> Files {
    ac_transit()
        .with(
            "agency.txt",
            "agency_id,agency_name,agency_url,agency_timezone\n\
             SM,SamTrans,http://www.samtrans.com,America/Los_Angeles\n",
        )
        .with(
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
             332534,Serramonte Shopping Ctr-Bay 4,37.670518,-122.472037,,\n\
             332535,Serramonte Shopping Ctr-Bay 5,37.67018,-122.472051,,\n\
             332537,Serramonte Shopping Ctr-Bay 5,37.670278,-122.471954,,\n\
             332209,Seton Medical Ctr-Daly City,37.679396,-122.474597,,\n\
             335639,Skyline College Transit Ctr,37.629398,-122.466471,,\n\
             334620,South SF BART-Bay 5 Westside Busway,37.66438,-122.444582,,\n",
        )
        .with(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             112,SM,112,Sharp Park - Colma BART,3,\n\
             121,SM,121,Pope/Bellevue - Skyline College,3,\n\
             122,SM,122,South SF BART - Stonestown/SF State,3,\n",
        )
        .with(
            "trips.txt",
            "route_id,service_id,trip_id,direction_id\n\
             112,weekday,112-north,0\n\
             121,weekday,121-north,0\n\
             121,weekday,121-south,1\n\
             122,weekday,122-north,0\n\
             122,weekday,122-south,1\n",
        )
        .with(
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
             112-north,9:00:00,9:00:00,332534,1\n\
             112-north,9:06:00,9:06:00,332209,2\n\
             121-north,9:00:00,9:00:00,335639,1\n\
             121-north,9:15:00,9:15:00,332535,2\n\
             121-north,9:21:00,9:21:00,332209,3\n\
             121-south,9:00:00,9:00:00,332209,1\n\
             121-south,9:06:00,9:06:00,332537,2\n\
             121-south,9:21:00,9:21:00,335639,3\n\
             122-north,9:00:00,9:00:00,334620,1\n\
             122-north,9:12:00,9:12:00,332537,2\n\
             122-north,9:18:00,9:18:00,332209,3\n\
             122-south,9:00:00,9:00:00,332209,1\n\
             122-south,9:06:00,9:06:00,332535,2\n\
             122-south,9:18:00,9:18:00,334620,3\n",
        )
}

/// A part of BART's timetable of December 2026 around Lake Merritt, where
/// two branches meet.
///
/// The Orange line runs between 12th Street and Fruitvale, and the Blue
/// line between West Oakland and Fruitvale.  `directions.txt` calls the
/// trains toward Fruitvale on the Orange line southbound and those on the
/// Blue line northbound.  So Lake Merritt's platform 902101, toward
/// Fruitvale, has a southbound and a northbound line, and so has platform
/// 902102, toward 12th Street and West Oakland.
pub fn bart_at_lake_merritt() -> Files {
    bart()
        .with(
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
             900101,12th Street / Oakland City Center,37.803463,-122.271596,0,\n\
             900102,12th Street / Oakland City Center,37.803471,-122.271589,0,\n\
             901101,West Oakland,37.804923,-122.295144,0,901109\n\
             901102,West Oakland,37.804862,-122.295185,0,901109\n\
             901109,West Oakland,37.804888,-122.295151,1,\n\
             902101,Lake Merritt,37.797296,-122.265287,0,902109\n\
             902102,Lake Merritt,37.797357,-122.265232,0,902109\n\
             902109,Lake Merritt,37.797322,-122.265247,1,\n\
             902201,Fruitvale,37.774818,-122.224121,0,902209\n\
             902202,Fruitvale,37.774873,-122.224067,0,902209\n\
             902209,Fruitvale,37.774841,-122.224081,1,\n",
        )
        .with(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             Blue-N,BA,Blue-N,Daly City to Dublin/Pleasanton,1,0099CC\n\
             Blue-S,BA,Blue-S,Dublin/Pleasanton to Daly City,1,0099CC\n\
             Orange-N,BA,Orange-N,Berryessa/North San Jose to Richmond,1,FF9933\n\
             Orange-S,BA,Orange-S,Richmond to Berryessa/North San Jose,1,FF9933\n",
        )
        .with(
            "trips.txt",
            "route_id,service_id,trip_id,direction_id\n\
             Blue-N,weekday,blue-n,0\n\
             Blue-S,weekday,blue-s,1\n\
             Orange-N,weekday,orange-n,0\n\
             Orange-S,weekday,orange-s,1\n",
        )
        .with(
            "directions.txt",
            "route_id,direction_id,direction\n\
             Blue-N,0,North\n\
             Blue-S,1,South\n\
             Orange-N,0,North\n\
             Orange-S,1,South\n",
        )
        .with(
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
             blue-n,08:00:00,08:00:00,901102,1\n\
             blue-n,08:06:00,08:06:00,902101,2\n\
             blue-n,08:10:00,08:10:00,902201,3\n\
             blue-s,08:00:00,08:00:00,902202,1\n\
             blue-s,08:04:00,08:04:00,902102,2\n\
             blue-s,08:10:00,08:10:00,901101,3\n\
             orange-n,08:05:00,08:05:00,902202,1\n\
             orange-n,08:09:00,08:09:00,902102,2\n\
             orange-n,08:12:00,08:12:00,900101,3\n\
             orange-s,08:05:00,08:05:00,900102,1\n\
             orange-s,08:08:00,08:08:00,902101,2\n\
             orange-s,08:12:00,08:12:00,902201,3\n",
        )
}

/// A part of Caltrain's timetable of December 2026: its first four
/// stations from San Francisco.
///
/// A station has a platform for each direction, and a line's id is the
/// same in both.  The Local trains call at every station.  The Express
/// trains pass Bayshore.  The trains toward San Francisco end at platform
/// 70011, where nobody gets on.
pub fn caltrain() -> Files {
    bart()
        .with(
            "agency.txt",
            "agency_id,agency_name,agency_url,agency_timezone\n\
             CT,Caltrain,http://www.caltrain.com,America/Los_Angeles\n",
        )
        .with(
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
             san_francisco,San Francisco Caltrain Station,37.776404,-122.394911,1,\n\
             70011,San Francisco Caltrain Station Northbound,37.77639,-122.394992,0,san_francisco\n\
             70012,San Francisco Caltrain Station Southbound,37.776348,-122.394935,0,san_francisco\n\
             22nd_street,22nd Street,37.756972,-122.392492,1,\n\
             70021,22nd Street Caltrain Station Northbound,37.757599,-122.39188,0,22nd_street\n\
             70022,22nd Street Caltrain Station Southbound,37.757583,-122.392404,0,22nd_street\n\
             bayshore,Bayshore,37.70766,-122.401665,1,\n\
             70031,Bayshore Caltrain Station Northbound,37.709537,-122.401586,0,bayshore\n\
             70032,Bayshore Caltrain Station Southbound,37.709544,-122.40198,0,bayshore\n\
             south_sf,South San Francisco Caltrain Station,37.655941,-122.404979,1,\n\
             70041,South San Francisco Caltrain Station Northbound,37.655941,-122.404979,0,south_sf\n\
             70042,South San Francisco Caltrain Station Southbound,37.655942,-122.40498,0,south_sf\n",
        )
        .with(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n\
             Local Weekday,CT,Local Weekday,,2,dcddde\n\
             Express,CT,Express,,2,ce202f\n",
        )
        .with(
            "trips.txt",
            "route_id,service_id,trip_id,direction_id\n\
             Local Weekday,weekday,local-north,0\n\
             Local Weekday,weekday,local-south,1\n\
             Express,weekday,express-north,0\n\
             Express,weekday,express-south,1\n",
        )
        .with(
            "directions.txt",
            "route_id,direction_id,direction\n\
             Local Weekday,0,North\n\
             Local Weekday,1,South\n\
             Express,1,South\n\
             Express,0,North\n",
        )
        .with(
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
             local-north,08:00:00,08:00:00,70041,1\n\
             local-north,08:06:00,08:06:00,70031,2\n\
             local-north,08:12:00,08:12:00,70021,3\n\
             local-north,08:17:00,08:17:00,70011,4\n\
             local-south,08:00:00,08:00:00,70012,1\n\
             local-south,08:05:00,08:05:00,70022,2\n\
             local-south,08:11:00,08:11:00,70032,3\n\
             local-south,08:17:00,08:17:00,70042,4\n\
             express-north,08:30:00,08:30:00,70041,1\n\
             express-north,08:40:00,08:40:00,70021,2\n\
             express-north,08:45:00,08:45:00,70011,3\n\
             express-south,08:30:00,08:30:00,70012,1\n\
             express-south,08:35:00,08:35:00,70022,2\n\
             express-south,08:45:00,08:45:00,70042,3\n",
        )
}

/// A picture in the PNG format with red, green, blue and alpha for each
/// pixel, row by row.
pub fn png_rgba(width: u32, height: u32, pixels: &[[u8; 4]]) -> Vec<u8> {
    assert_eq!(pixels.len() as u64, u64::from(width) * u64::from(height));
    let mut picture = Vec::new();
    let mut encoder = png::Encoder::new(&mut picture, width, height);
    encoder.set_color(png::ColorType::Rgba);
    encoder.set_depth(png::BitDepth::Eight);
    let mut writer = encoder.write_header().unwrap();
    writer.write_image_data(&pixels.concat()).unwrap();
    writer.finish().unwrap();
    picture
}

/// A sign of a line: 30 pixels wide and high, a disc in `colour` with a
/// white bar for the letter, on a transparent ground.  The edge of the
/// disc is partly transparent and darker, and the edge of the bar is
/// lighter than the disc.  The ground has more pixels than the disc.
pub fn sign(colour: [u8; 3]) -> Vec<u8> {
    let darker = colour.map(|part| part / 2);
    let lighter = colour.map(|part| part / 2 + 100);
    let mut pixels = Vec::new();
    for y in 0..30 {
        for x in 0..30 {
            let from_centre = f64::hypot(f64::from(x) - 14.5, f64::from(y) - 14.5);
            let in_bar = (12..18).contains(&x) && (9..21).contains(&y);
            let at_bar = (11..19).contains(&x) && (8..22).contains(&y);
            pixels.push(match () {
                () if from_centre > 10.5 => [0, 0, 0, 0],
                () if from_centre > 9.0 => [darker[0], darker[1], darker[2], 120],
                () if in_bar => [255, 255, 255, 255],
                () if at_bar => [lighter[0], lighter[1], lighter[2], 255],
                () => [colour[0], colour[1], colour[2], 255],
            });
        }
    }
    png_rgba(30, 30, &pixels)
}
