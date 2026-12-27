//! Two small timetables for the tests, built as GTFS zip files.
//!
//! The rows are taken from the timetables that BART and AC Transit publish:
//! a few stops in the centre of Oakland with their ids, names and
//! positions, and the lines that call at them in the order of their calls.
//! Each line has one trip for each direction, with a trip id that is made up
//! here.  The stops between the chosen ones are left out.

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
/// Street from 900202.  Row 900200 has no position, as GTFS allows for a
/// part inside a station.  The calendar runs from 2026-08-10 to 2027-01-10;
/// `feed_info.txt` names an earlier end, as BART's own file did in December
/// 2026.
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
            "route_id,service_id,trip_id\n\
             Orange-N,weekday,orange-n\n\
             Orange-S,weekday,orange-s\n\
             Red-N,weekday,red-n\n\
             Red-S,weekday,red-s\n\
             Yellow-N,weekday,yellow-n\n\
             Yellow-S,weekday,yellow-s\n"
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
