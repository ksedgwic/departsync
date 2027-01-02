# departsync server

The server answers the watch app's requests.  It has five calls: the
departures at a stop, the walking time between two places, the
targets for a destination, the state of its timetables, and an
agency's logo.

The watch's dial shows the next hour at one stop, or at the platforms
of one station or the bays of one bus terminal.  A transit agency's
live feed holds every trip of the agency: about 40 kB for BART and
300 kB for AC Transit by day.  The server reads the feed and returns
the entries for the asked stops and lines, a few hundred bytes.

The dial also shows the user's walking time to the stop.  The server
asks Google's Routes API for the walking route, so the key for that
service stays on the server.

A target is what the watch app needs to show one stop: the stop's id
in the live feed, the lines to keep, and the place where the walk to
the stop ends.  At a station a target holds each platform, gate or
bay from which a line leaves for the destination.  The setup call makes
targets from the watch's position and the name of a destination.  It
asks Google's Places API where the destination is, and Google's
Routes API for the ways there by public transit.  The ways can also
start at a place that the user names.  Google names a stop by its
position and a line by its name.  The server looks both up in the
agency's timetable, which gives the ids that the live feed uses.
For the word of a direction in place of a destination, such as
`South`, the timetables give the targets: the trains that leave the
nearest station in that direction.  The Routes API names the
station's entrance.

A client shows an agency's logo with the name of a stop.  The server
holds the logos as files, so a logo for another agency needs no new
version of the client.

## Build and test

```
cargo build --release
cargo test
```

The tests need no network.  They read two saved feeds in
`tests/data/` and build two small timetables from the rows in
`tests/common/`.  Servers on the test machine stand in for the feed
source, the timetable source, the place search and the routing
service.

## Run

```
DEPARTSYNC_FEED_URL='https://feeds.example/tripupdates?agency={agency}' \
    target/release/departsync-server
```

| Variable | Meaning | Default |
|---|---|---|
| `DEPARTSYNC_FEED_URL` | Address of the GTFS-realtime trip-update feeds.  `{agency}` is replaced by the agency code of the request. | required |
| `DEPARTSYNC_LISTEN` | Address and port the server listens on. | `127.0.0.1:8650` |
| `DEPARTSYNC_GOOGLE_KEY_FILE` | A file that holds a Google Maps Platform key, and nothing else.  The walk call needs a key with the Routes API enabled.  The setup call needs the Routes API and the Places API (New). | not set: no walk call and no setup call |
| `DEPARTSYNC_TIMETABLE_URL` | Address of the agencies' timetables as GTFS zip files.  `{agency}` is replaced by an agency code of `DEPARTSYNC_AGENCIES`.  The setup call needs it. | not set: no setup call |
| `DEPARTSYNC_AGENCIES` | The agencies that the setup call makes targets for: their codes at the feed source and the timetable source, separated by commas.  A code can be followed by `=` and the word that the dial shows for the agency's transit, as in `BA=BART,AC`.  Without the word the dial shows the kind of vehicle, such as `bus`. | required with `DEPARTSYNC_TIMETABLE_URL` |
| `DEPARTSYNC_LINE_COLOURS_FILE` | A file in which the setup call keeps the colours of the lines.  The server writes it, and it writes a second file beside it, so it needs the right to write in the file's directory.  A server without the setup call does not read it.  "Line colours" describes the file. | not set: the colours are forgotten when the server stops |
| `DEPARTSYNC_LOGO_DIR` | A directory that holds the agencies' logos: one PNG file for each agency, named by the agency's code, as in `BA.png`.  "An agency's logo" describes the files. | not set: no logos |
| `DEPARTSYNC_ACCESS_TOKEN_FILE` | A file that holds the access token, and nothing else.  With it the server answers only the requests that carry the token. | not set: anyone may ask |

The server does not start when `DEPARTSYNC_FEED_URL` is not set, has
no `{agency}` placeholder or is not an `http` or `https` address.  It
does not start either when `DEPARTSYNC_GOOGLE_KEY_FILE` names a file
that cannot be read or that holds no key.  With
`DEPARTSYNC_ACCESS_TOKEN_FILE` it does not start when the variable is
empty, when the file cannot be read, or when the file holds no token
or one that has a space or a character that is not ASCII.  Both files
are read once, at the start.  With `DEPARTSYNC_LINE_COLOURS_FILE` and
the setup call it does not start when the file cannot be read, when
it holds something other than line colours, or when it cannot be
written.  A file that is not there yet is made, and a file without
text holds no colours.  With `DEPARTSYNC_LOGO_DIR` it does not start
when the directory cannot be read, or when a logo file in it cannot
be read, is no file, is no PNG file or has more than 65536 bytes.

`DEPARTSYNC_TIMETABLE_URL` and `DEPARTSYNC_AGENCIES` belong together,
and they need `DEPARTSYNC_GOOGLE_KEY_FILE`.  The server does not
start when one of the three is missing while another of the first two
is set.  It does not start either when the timetable address has no
`{agency}` placeholder or is not an `http` or `https` address, or
when the list of agencies is empty, names an agency twice, or holds a
code that is not made of letters and digits, at most 8.  A word after
`=` has at most 16 characters.

The server fetches the feed on each request and keeps no copy.  The
feed source should cache its answers.  The fetch goes straight to the
feed's address: proxy variables in the environment (`http_proxy` and
the like) are not used.  When the source redirects the request, the
server follows and sends no `Referer` header, which would hold the
address and its key.

## Access

Without `DEPARTSYNC_ACCESS_TOKEN_FILE` the server answers anyone who
reaches it.  That suits a server that listens only on its own machine.
Each request to the walk call makes one request to the Routes API,
and each request to the setup call makes at most two to the Places
API and two to the Routes API.  A setup for a direction makes two
requests to the Routes API for each of its targets.  They count
against the key's quota, so a server that others can reach needs the
token.

With the token, a request has to carry it in a header:

```
Authorization: Bearer <token>
```

- A request without the header, or with another token, gets status
  401, the header `WWW-Authenticate: Bearer` and a JSON body with one
  field, `error`.  This holds for every address and every method,
  also for an address that is no call.
- A walk request or a setup request that is refused makes no request
  to Google.
- The token is any text without spaces, in ASCII.  It should be long
  and random: `openssl rand -hex 32` makes one.
- The token file should be readable only by the user the server runs
  as.  The server writes the token to no output.

## Behind a web server

The server serves plain HTTP.  The access token travels in each
request, and so do the places of a walk request and the position, the
origin and the destination of a setup request.  A server that is
reached over a network needs a web server in front of it that adds
HTTPS.

With nginx, inside a `server` block that has a certificate:

```
location /departsync/ {
    proxy_pass http://127.0.0.1:8650/;
}
```

The slash at the end of the `proxy_pass` address makes nginx leave
`/departsync` out of the address it passes on.  The watch app's
server address is then `https://server.example/departsync`.

In its default format nginx's access log holds the address of each
request.  So it shows which stop was asked for.  It shows neither the
token nor the body of a walk request or a setup request.

## Departures at a stop

```
GET /v1/departures?agency=BA&stop=900201,900203&lines=Red-N,Yellow-N
```

| Parameter | Meaning |
|---|---|
| `agency` | The agency's code at the feed source: letters and digits, at most 8.  511.org uses `BA` for BART, `AC` for AC Transit, `SF` for Muni, `CT` for Caltrain and `SM` for SamTrans. |
| `stop` | The stop's `stop_id` in the feed, or the ids of several stops, separated by commas: the stops of a target.  For BART an id names one platform.  For a bus it names the stop on one side of the street.  An id that holds a comma cannot be asked for. |
| `lines` | Optional.  The lines to keep, as the feed names them in `route_id`, separated by commas.  Without it, or when it is empty, the answer has every line at the stops.  Each line is kept at each asked stop.  A name is escaped like any query value, so it may hold a space or a slash.  A name that holds a comma cannot be asked for. |

In `stop` and in `lines` the spaces around an item do not count, and
an empty item and one that came before are left out.

The answer:

```json
{
  "agency": "BA",
  "stops": ["900201", "900203"],
  "server_time": 1798163993,
  "feed_time": 1798163993,
  "departures": [
    {"stop": "900201", "line": "Red-N", "time": 1798164483, "trip": "1965702", "colour": "#f20000"},
    {"stop": "900203", "line": "Yellow-N", "time": 1798164950, "trip": "1965278"}
  ]
}
```

All times are seconds since the Unix epoch.

| Field | Meaning |
|---|---|
| `server_time` | The server's clock when it made the answer.  A client that subtracts it from a departure's `time` gets the time left, whatever its own clock says. |
| `feed_time` | When the feed was made.  `null` when the feed does not say.  The server passes on a feed of any age; a client that wants to know how old the predictions are compares `feed_time` with `server_time`. |
| `stops` | The asked stops, in the order of the request. |
| `departures` | The departures at the asked stops from `server_time` to 60 minutes later, earliest first. |
| `stop` | The stop that the vehicle leaves from: one of the asked stops. |
| `line` | The trip's `route_id` in the feed.  Empty when the feed gives none. |
| `time` | The predicted departure.  When the feed gives only an arrival time for the stop, it is the arrival time. |
| `trip` | The trip's `trip_id` in the feed.  It stays the same from one feed to the next, so a client can follow one vehicle.  Empty when the feed gives none. |
| `colour` | The line's colour as `#rrggbb`, as the server holds it now; see "Line colours".  Left out when the server holds none for the line, or one that is close to black.  A client then draws the line in the colour that it has from the setup call. |

Left out of the answer:

- cancelled and deleted trips,
- stops that a trip skips,
- entries without a time,
- a trip's call at its last stop, when the server has the agency's
  timetable.

A stop that the feed does not know gets an empty list.

A feed has an entry for the stop at which a trip ends.  The vehicle
arrives there and takes nobody on.  The agency's timetable says where
a trip ends.  The server has timetables with the settings of the
setup call, for the agencies in `DEPARTSYNC_AGENCIES`; see
"Timetables".  For another agency, and for a trip that the timetable
does not hold, the entry stays in the answer.

Some trips call at their last stop earlier as well, such as a trip
round a loop, and riders get on at the earlier call.  The feed's
`stop_sequence` then tells the two calls apart.  A feed numbers the
calls of a trip as the timetable does or by their place in the trip;
Muni's feed did both in December 2026.  The entry is left out when
its number is above both numbers of the earlier call.  Without a
number it stays in the answer.

The errors of this call have a JSON body with one field, `error`,
that holds a sentence.

| Status | Cause |
|---|---|
| 400 | `agency` or `stop` is missing or names nothing, `agency` is not an agency code, or a parameter is given twice. |
| 401 | The server has an access token and the request does not carry it. |
| 502 | The feed could not be fetched or is not a GTFS-realtime feed.  The server writes the cause to its standard error.  It gives up on the feed source after 10 seconds, so this answer can take that long. |

## Walking time between two places

```
POST /v1/walk
Content-Type: application/json

{"from": {"latitude": 37.8113, "longitude": -122.2662},
 "to": {"latitude": 37.808983, "longitude": -122.26786}}
```

`from` and `to` are places in degrees.  They are in the body and not
in the address, so that a web server in front of this one does not
write a user's position to its access log.  This server writes
neither place to its own output.

The answer:

```json
{"seconds": 298, "metres": 371}
```

| Field | Meaning |
|---|---|
| `seconds` | The time of the walking route that the Routes API gives from `from` to `to`. |
| `metres` | The length of that route. |

The route ends at `to`.  It holds no time for a way from a station's
entrance to its platform.

The errors of this call have a JSON body with one field, `error`,
that holds a sentence.

| Status | Cause |
|---|---|
| 400 | The body is not JSON of the form above, the `Content-Type` is not `application/json`, or a latitude or a longitude is out of range. |
| 401 | The server has an access token and the request does not carry it. |
| 404 | The Routes API has no walking route between the two places. |
| 502 | The Routes API could not be reached, answered with an error or gave an answer that cannot be read.  The server writes the cause to its standard error.  It gives up on the Routes API after 10 seconds, so this answer can take that long. |
| 503 | The server was started without `DEPARTSYNC_GOOGLE_KEY_FILE`. |

Each request sends both places to Google.  The request to the Routes
API does not go through a proxy from the environment (`http_proxy`
and the like).

## Targets for a destination

```
POST /v1/setup
Content-Type: application/json

{"from": {"latitude": 37.8113, "longitude": -122.2662},
 "destination": "Jack London Square"}
```

| Field | Meaning |
|---|---|
| `from` | The watch's position, in degrees.  The place searches prefer places near it.  Without `origin` the ways start there. |
| `origin` | Optional.  What the user calls the place where the ways start: a name or an address, at most 200 bytes.  With it the targets are for a user who is at that place, not at `from`. |
| `destination` | What the user calls the destination: a name or an address, at most 200 bytes.  The word of a direction alone, such as `South`, names no place: "Targets for a direction" says what the server does with it. |
| `to` | Optional.  The destination's position, when the watch knows it.  With it the server makes no place search for the destination, and `destination` is only the name that the dial shows. |

The four are in the body for the same reason as the places of a walk
request.  This server writes none of them to its own output.

The server makes the targets in these steps:

1. It asks the Places API for the place that `destination` names,
   and for the place that `origin` names when the request has one.
   The two searches are made at the same time.  Each prefers places
   within 50 km of `from`, and the server takes the first place of
   its answer.
2. It asks the Routes API for the ways by public transit from the
   origin's place, or from `from` without one, to the destination's
   place.  It asks twice, at the same time and with alternatives:
   for the ways that leave now, and for the ways that leave at the
   next noon of a Monday to Friday.  A target is used on other days
   than that of its setup, and the ways that leave late in the
   evening lack a line that runs by day.
   The noon is that of the zone of whole hours around the longitude
   of the place where the ways start: the server has no table of time
   zones.  The clocks of a place differ from that zone, mostly by an
   hour or less.
3. Of each way of the two answers it takes the first ride: the
   agency, the line, and the places where the user gets on and off.
   It also takes the time and the length of the way on foot before
   the ride, the time on foot at the end of the way, from its last
   stop to the destination, and the colour of each line that the way
   rides, also after a change.  For a line that the answer names a
   picture for, the colour is that of the picture.
4. It looks the ride up in the timetable of the agency.  The agency
   is found by its name.  The line is found by its short name, or by
   its long name when it has no short one.  The stop is
   one within 300 m of the place where the ride starts, from which a
   trip of the line goes on to a stop within 300 m of the place where
   the ride ends.  The order of a trip's stops tells the two sides of
   a street apart, and the platforms of a station.  A call at which
   the timetable lets no rider get on is not the start of a ride, and
   one at which it lets none get off is not the end.
5. It leaves out a ride when the walk at the end of its way is more
   than 7 minutes longer than the shortest such walk among the rides
   of the same answer that step 4 found.  The Routes API also gives
   ways that leave a line after a stop or two and go the rest on
   foot, and such a line does not lead to the destination.  A walk
   whose time cannot be read leaves no ride out.  The rides of the
   other answer do not count: the best way at night can end farther
   from the destination than the best way at noon, and it is the one
   that runs at night.
6. Each stop that one of the remaining rides starts at becomes one
   target.  Its lines come from the timetable: each line that takes
   riders on at the stop and sets them down at a later stop within
   300 m of a place where one of these rides of the stop's agency
   ends.
   The Routes API names the lines of the ways that are best at the
   two times of step 2, and each at one stop.  Another line of the
   timetable serves the same ride at another time, and a line of the
   ways can call at several stops near the user.
   The end of another agency's ride does not count.  A bus that the
   user leaves at a train station ends beside a platform that the
   trains in the other direction reach from the user's station.
7. A stop can be a part of a station: a platform of a train station,
   a gate of a ferry terminal, or a bay of a bus terminal.  Such a
   station becomes one target, with each of its stops that has a line
   by the rule of step 6, and with the lines of them all.  Trains to
   one destination can leave from two platforms, a ferry line from
   two gates, and a limited and an express bus from two bays.  A stop
   of the station from which no line goes on to the end of a ride is
   not in the target: the platform for the other direction is one.
8. The timetable names a stop's station in `parent_station`.  The
   timetables of AC Transit, Muni, SamTrans and the Golden Gate Ferry
   name none.  There the stops of a terminal are known by their
   names: `Salesforce Transit Center Bay 30`, `Colma BART-Bay A1`,
   `San Francisco-Gate B`.  Stops without a `parent_station` are one
   station when their names end in `Bay` or `Gate` and a number or a
   letter, are the same before that, and the stops lie within 500 m
   of the first of them.  A stop within that distance whose name is
   the terminal's alone is a part of the station too.  The number is
   up to three digits with or without one letter after them, or one
   letter with up to two digits after it.  A space, `-`, `,` or `/`
   stands before the word, and no `&`: `Bridgeway & Gate 5` is a
   street corner.  The station has the name without the word and the
   number.
9. The departures call keeps each line of a target at each of its
   stops.  So a stop of the station is left out of a target when one
   of the target's lines would then leave one of its stops without
   going on to the end of a ride.  At SamTrans's stops of the
   Serramonte Shopping Center line 121 leaves one bay for Daly City
   and another bay for Skyline College, and a target with both bays
   would list the buses of both directions.  The stop of the first
   way stays, and each further stop is taken when it brings no such
   line.  A stop that is left out becomes a target of its own when a
   way starts at it.

The answer:

```json
{
  "destination": {
    "name": "Jack London Square",
    "address": "Oakland, CA 94607, USA",
    "place": {"latitude": 37.7949, "longitude": -122.2764}
  },
  "targets": [
    {
      "stop": ["Broadway", "& 17th St"],
      "via": "bus",
      "destination": "Jack London Square",
      "agency": "AC",
      "stopId": "50958",
      "stopIds": ["50958"],
      "lines": {
        "12": {"colour": "#87d2df", "name": "12"},
        "72M": {"colour": "#2b589c", "name": "72M"}
      },
      "entrance": {"latitude": 37.806323, "longitude": -122.270078},
      "secondsToPlatform": 0,
      "walkSeconds": 420,
      "walkMetres": 510
    }
  ],
  "warnings": []
}
```

| Field | Meaning |
|---|---|
| `origin` | Only with `origin` in the request: the place where the ways start, with `name`, `address` and `place` as for `destination`.  A client that sent `origin` can tell by this field that the server took it: a server without the field in its answer made the targets from `from`. |
| `destination` | The place that the targets lead to.  `name` and `address` are the Places API's, in English.  With `to` in the request, `place` is `to`, `name` is the request's `destination` and `address` is empty. |
| `targets` | One target for each stop or station that a ride of step 6 starts at, the nearest first: in the order of `walkSeconds`.  Targets with the same time keep the order of the Routes API's ways, those that leave now first.  A target without the field comes last.  A station gives a second target when step 9 leaves out a stop that a way starts at.  A target has the form in which the watch app keeps its targets, and `walkSeconds` and `walkMetres` besides. |
| `stop` | The stop's name in the timetable, on one or two rows for the dial.  A note in brackets at the end of the name is left out.  For a target with several stops it is the station's name, because the stops of a station can have names of their own, such as `San Francisco Ferry Building Gate E`. |
| `via` | The word of `DEPARTSYNC_AGENCIES` for the agency.  Without one it is the kind of vehicle: `bus`, `train`, `light rail`, `ferry`, `cable car` or `transit`. |
| `destination` (of a target) | The `name` of the place. |
| `agency` | The agency's code, as the departures call takes it. |
| `stopIds` | The `stop_id` of each stop of the target, as the departures call takes them: first the stops that the ways start at, in the order of the ways, then the station's other stops in the order of the timetable.  One id for a stop that is no part of a station. |
| `stopId` | The first of `stopIds`, for a client that asks for the departures at one stop. |
| `lines` | The lines to keep, each under its `route_id`: first the lines of the ways in their order, then the other lines, stop by stop, in the order of the timetable.  A line can be in several targets.  `colour` is the colour that the server took from the Routes API for the line, in this answer or in an earlier one: the colour of the line's picture when the answer names one, and the answer's colour for the line without one.  Without such a colour it is the timetable's, or else grey.  "Line colours" says how the server takes and keeps it.  A colour in which red, green and blue are each below `40` of `ff` is passed over, because the dial draws a line's box on black.  `name` is the line's name when it has at most 3 characters.  A longer name does not fit into the dial's box for a line, and the field is left out. |
| `entrance` | The place where the walk on the street ends.  The Routes API ends the walk to a station with a step that it words as `Take entrance` and the entrance's name.  When the last step on foot before the ride is such a step, `entrance` is the place where it starts.  Otherwise it is the stop.  For a target with several stops it comes from the first way that starts at one of them, and so does `secondsToPlatform`. |
| `secondsToPlatform` | The time of that step: from the entrance to the platform.  0 at a stop on the street.  A step of more than an hour is not taken as an entrance. |
| `walkSeconds` | The time on foot from the place where the ways start to the ride: the origin's place, or `from` without one.  It is the Routes API's time of every step before the first ride, with the step through the entrance.  0 when the way starts with the ride.  For a target with several stops it comes from the first way that starts at one of them.  Left out when the time of one of these steps cannot be read. |
| `walkMetres` | The length of that way in metres.  Left out without `walkSeconds`, and when the steps take time and the Routes API gives no length for them. |
| `warnings` | The problems of the timetables that the targets come from, and of each agency that has no timetable, one sentence for each.  "Timetables" lists the sentences. |

Left out of the answer:

- ways on foot only,
- rides of an agency that is not in `DEPARTSYNC_AGENCIES`, or whose
  timetable has not been fetched,
- rides for which the timetable has no line of that name or no stop
  near enough,
- rides whose way ends with a walk that is more than 7 minutes longer
  than the shortest one.

The errors of this call have a JSON body with one field, `error`,
that holds a sentence.

| Status | Cause |
|---|---|
| 400 | The body is not JSON of the form above, the `Content-Type` is not `application/json`, a latitude or a longitude is out of range, or `origin` or `destination` is empty or longer than 200 bytes. |
| 401 | The server has an access token and the request does not carry it. |
| 404 | The Places API found no place for the origin or for the destination, the Routes API found no way there by public transit, or no way starts at a stop that the server has a timetable for.  For a direction: no station near the start has trains in that direction.  The sentence says which. |
| 502 | The Places API or the Routes API could not be reached, answered with an error or gave an answer that cannot be read.  One of the two requests to the Routes API that fails is enough: the answer does not hold the ways of one time alone.  The server writes the cause to its standard error.  It gives up on the place searches after 10 seconds and on the Routes API after 10 seconds, so this answer can take 20 seconds. |
| 503 | The server was started without the settings of the setup call, or it has fetched no timetable yet. |

When the search for the origin and the search for the destination
both fail, the answer tells the failure of the search for the origin.

Each request sends the watch's position to Google, and with it the
origin and the destination that the server searches for.  For a line
with a picture the server also asks for the picture, at the address
that the Routes API names.  That request names the picture and
nothing else.  The requests do not go through a proxy from the
environment.

## Targets for a direction

At a station a user can want every train of one direction, wherever
it ends.  The setup call takes the word of a direction in place of a
destination:

```
POST /v1/setup
Content-Type: application/json

{"from": {"latitude": 37.8081, "longitude": -122.2687},
 "destination": "South"}
```

The words are `North`, `South`, `East`, `West`, `Inbound` and
`Outbound`, in capital or small letters, alone or with `bound` after
them: `south`, `Northbound`, `east bound`.  Any other words name a
place, and so does such a word in a request with `to`.

The server asks the Places API for the origin when the request has
one, and not for the direction.  It makes the targets in these
steps.  The timetables give the trains, and the Routes API the
entrance:

1. A train is a trip of a line with `route_type` 1 or 2 in
   `routes.txt`: a subway or a metro, or a railway.  In the
   timetables of December 2026 these are the lines of BART and
   Caltrain.
2. Of each agency the server takes the station nearest to the place
   where the user starts: the origin's place, or `from` without one.
   It is the nearest station at which a train takes riders on and
   goes on to another station, whichever way the train goes.  A
   platform without a `parent_station` is a station of its own.  A
   station more than 2 km from the start gives no target.
3. The direction of a trip is the word that `directions.txt` has for
   the trip's `route_id` and `direction_id`.  GTFS has no such file.
   The timetables that 511.org publishes have one.  A timetable
   without the file gives no target.  Neither does a word that no
   train of the station has: BART and Caltrain call their trains
   `North` and `South`, and BART some trips of its Yellow line
   `Outbound`.
4. The station's platforms from which the trains of the direction
   leave become one target, with the lines of these trains.  At 19th
   Street Oakland the northbound trains leave from two platforms,
   toward Richmond and toward Antioch.
5. Platforms from which these trains leave in opposite ways become a
   target each.  BART names the direction of a line, not the way in
   which its trains leave a station: at Lake Merritt its southbound
   trains leave one platform toward Fruitvale and the other toward
   West Oakland.  The way of a train is the direction of the compass
   from the platform to the train's next station.  Two platforms are
   in one target when all these ways of the two lie within 90
   degrees of each other.  In BART's timetable of December 2026 a
   direction has two targets at the eleven stations from Lake Merritt
   to Milpitas, and at no other station.
6. The Routes API names a station's entrance in a way that starts
   there.  For each target the server asks it for the ways by public
   transit from the place where the user starts to the last stop of
   one of the target's trains: of the last stops of these trains the
   one farthest from the target's first platform.  It asks for the
   ways of two times, as for a destination.  The server looks each
   way's first ride up in the timetable, as for a destination.  The
   first ride that starts on one of the target's platforms gives the
   target its entrance, the time from there to the platform and the
   walk from the start.  The ways that leave now come before those of
   the later time.  A ride from another platform of the station does
   not count: the time to the platform is that of the ride's own
   platform.
7. A target without such a ride has no entrance: the walk ends at its
   first platform.  That is so when the Routes API finds no way, and
   when each way begins with another ride, such as a bus to the
   station for a user who starts far from it.

The answer has the form of the answer for a destination, with these
differences:

| Field | Meaning |
|---|---|
| `destination` | `name` is the direction's word as the timetables write it, such as `South`.  `address` is empty, and there is no `place`. |
| `targets` | One target, or the two of step 5, for each agency's station, the nearest station first.  The targets of one station are in the order of the timetable. |
| `stop` | The platform's name, and for a target with several platforms the station's name. |
| `via` | The word of `DEPARTSYNC_AGENCIES` for the agency.  Without one it is `train`. |
| `destination` (of a target) | The direction's word. |
| `stopIds` | The `stop_id` of each platform of the target, in the order of the timetable. |
| `lines` | The lines of the trains of the direction, in the order of the timetable, with `colour` and `name` as for a destination. |
| `entrance` | The entrance of the ride of step 6, as for a destination.  Without such a ride it is the first platform of the target. |
| `secondsToPlatform` | The time from that entrance to the platform.  Without such a ride it is 0. |
| `walkSeconds`, `walkMetres` | The walk before the ride of step 6, as for a destination.  Left out without such a ride. |

When the timetables give no target, the answer has status 404 and
the sentence `no station near the start has trains in that
direction`, and the Routes API is not asked.  When a request to the
Routes API fails, the answer has status 502, as for a destination.
The other errors are those of a destination.

For a direction the server sends the Routes API the place where the
user starts and the position of a train's last stop.  It sends the
direction's word to no service.

## Line colours

The Routes API names the colour of a line only in a way that rides
the line.  A target also holds lines that the answer at hand does not
name.  The timetable's colour for such a line can be another one: AC
Transit's timetable has one colour for each group of its lines.

So the server keeps the Routes API's colour of each line, under the
agency's code and the line's `route_id`.  Each answer of the Routes
API to a setup call brings the colours of the lines that its ways
ride.  A colour of the newer answer takes the place of the kept one,
so the kept colours follow a colour that the Routes API changes.  An
answer that rides a line without a colour leaves the kept one.

The Routes API names a picture for some lines: a sign with the line's
letter.  For such a line the server takes the main colour of the
picture, and not the answer's colour for the line.  The two can
differ.  For Muni's lines J and M the answers have the same red, and
for the N nearly the same one, while the three signs are orange,
green and blue.  The main colour is the most common colour of the
picture's pixels that are neither transparent nor white.

The answer names the picture by an address without a scheme, such as
`//host/path`.  The server asks for it with the scheme of the Routes
API's address, and it asks for no picture at an address with another
scheme.  The request carries no key.  The server reads a picture in
the PNG format of at most 64 KiB and at most 65536 pixels.  It
fetches a picture once while it runs and holds the picture's colour
in memory.  The pictures of one answer are fetched at the same time,
and the server gives up on them after 3 seconds, so a setup call can
take that much longer.

When a picture cannot be fetched or read, the server writes the cause
to its standard error, without the address, and the answer gives the
line no colour.  The line then has the colour that the server kept
for it before, or else the timetable's.  The answer's own colour for
the line is not taken: it would take the place of the picture's
colour from an earlier answer.  The server asks for such a picture
again when the next answer names it.

The Routes API names the agency and the line of a ride by their
names.  The server looks the line up as it does for a target: it is
the line of that name that the agency's timetable has between the two
stops of the ride.  So of two lines with one name each has its own
colour, and a line of that name in another city does not change the
colour.  A colour is not kept when the server has no timetable of the
agency, or when the timetable has no such line.

With `DEPARTSYNC_LINE_COLOURS_FILE` the colours are in that file, as
JSON:

```json
{
  "AC": {
    "12": "#87d2df",
    "72": "#249870"
  }
}
```

The server reads the file when it starts, and it writes the file once
then and after each answer that changes a colour.  The new text goes
to a second file with `.new` at the end of the name, which then takes
the place of the first, so a server that is stopped in the middle
leaves the old file whole.  The file that takes the place has the
rights of a new file of the server's user, and it takes the place of
a symbolic link at that name as well.  When the file cannot be
written while the server runs, the server says so on its standard
error, keeps the colours in memory and writes the file again after
the next answer.

The file is for one server.  Two servers with the same file would
each write its own colours over the other's.  The file names the
lines that the ways of the setup calls rode.  It holds no place, no
time and no word of a user.

Without the setting the server forgets the colours when it stops.  A
line then has the timetable's colour until an answer names it again.

The departures call gives each departure the colour that the server
holds for its line at that moment.  So a client that draws a
departure in that colour follows a colour that changed after the
setup call.  The departures call gives no colour of a timetable: a
client has that one from the setup call.  A server without the setup
call holds no colours and gives none.  A server that has forgotten
its colours gives none for a line until an answer of the Routes API
rides the line again.  A client draws the line in its saved colour
meanwhile.

## Timetables

With the settings of the setup call, the server fetches the timetable
of each agency in `DEPARTSYNC_AGENCIES` when it starts, and again
when its copy is a day old.  It keeps the copies in memory.  A fetch
that fails is tried again every 10 minutes, and the copy that the
server has stays in use.  The fetch goes straight to the timetable
address: proxy variables in the environment are not used.  When the
source redirects the request, the server follows and sends no
`Referer` header, which would hold the address and its key.

A zip file of more than 64 MB is not taken, and neither is a
timetable with a file that unpacks to more than 512 MB.  AC Transit's
zip file had 8 MB in December 2026.

A timetable must use the ids of the agency's live feed in `stop_id`
and `route_id`, because the targets hold them, and in `trip_id`,
because the departures call looks up where a trip ends.  An agency's
own files can use other ids than the feed that a third party
publishes for the agency.  The server cannot repair that; it checks
each copy and tells what it finds:

- The days.  The first and the last day on which the timetable has a
  service come from `calendar.txt` and `calendar_dates.txt`, and from
  `feed_info.txt` only when the two give none.  The last day counts
  as over 36 hours after it begins in UTC, when it is over in every
  time zone.
- The live feed.  Once for each copy, the server reads the agency's
  feed and counts the stops, lines and trips that the feed names, and
  how many of each the timetable holds.  A timetable that holds fewer
  than half of the feed's trips, or fewer than nine in ten of its
  stops, does not belong to the feed.  A feed with fewer than 10
  trips is not judged by; the server reads the feed again an hour
  later.

A copy with a problem stays in use.  The server writes the problem to
its standard error when it fetches the copy and when it has read the
feed.  The status call lists it, and the setup call passes it on in
`warnings`.  The sentences, for an agency `BA`:

- `no timetable of BA has been fetched`
- `the timetable of BA ended on 2027-01-10`
- `the timetable of BA begins on 2027-01-11`
- `the timetable of BA does not fit the live feed: it holds 0 of the
  feed's 70 trips and 95 of its 95 stops`
- `the last fetch of the timetable of BA failed:` and the cause

## State of the timetables

```
GET /v1/timetables
```

The answer:

```json
{
  "server_time": 1798164600,
  "timetables": [
    {
      "agency": "BA",
      "fetched": 1798135300,
      "first_day": "2026-08-10",
      "last_day": "2027-01-10",
      "feed": {
        "stops": {"found": 95, "of": 95},
        "lines": {"found": 10, "of": 10},
        "trips": {"found": 70, "of": 70}
      },
      "problems": []
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `server_time` | The server's clock when it made the answer, in seconds since the Unix epoch. |
| `timetables` | One entry for each agency in `DEPARTSYNC_AGENCIES`, in that order. |
| `fetched` | When the server fetched its copy.  `null` when it has none. |
| `first_day`, `last_day` | The first and the last day on which the timetable has a service.  `null` when the server has no copy or the files give no day. |
| `feed` | How many of the stops, lines and trips in the agency's live feed the timetable holds.  `null` until a feed with at least 10 trips was read for this copy. |
| `problems` | What is wrong with the copy at `server_time`, one sentence for each problem.  Empty when nothing is. |

| Status | Cause |
|---|---|
| 401 | The server has an access token and the request does not carry it. |
| 503 | The server was started without the settings of the setup call. |

## An agency's logo

```
GET /v1/logo?agency=BA
```

| Parameter | Meaning |
|---|---|
| `agency` | The agency's code at the feed source: letters and digits, at most 8. |

The answer is the agency's logo: the bytes of its file, with the
header `Content-Type: image/png`.

The errors of this call have a JSON body with one field, `error`,
that holds a sentence.

The logos are the files in the directory of `DEPARTSYNC_LOGO_DIR`.  A
file is an agency's logo when its name is the agency's code and
`.png`: `BA.png` is the logo of the agency `BA`.  The code has the
letters of the feed source, so `ba.png` is not the logo of `BA`.  A
file with another name is passed over.  A symbolic link to a file
counts as the file.

The server reads the directory once, at the start.  It then writes a
line that names the agencies that have a logo.  A file that is added
or changed later is served after the next start.

A logo is a PNG file of at most 65536 bytes.  The server checks the
size of a file and its first 8 bytes, which are the same in every PNG
file.  It does not read the picture, so a client checks the picture
that it gets.

The watch app draws a logo about 25 pixels high, on a white ground.
A picture of 32 to 48 pixels in height suits it.  The app's README
says which pictures the app takes, and why a larger one looks worse.

This repository holds no logo files.  An agency's logo is its
trademark.  Whether a server may give it out is a matter between the
agency and whoever runs the server.

| Status | Cause |
|---|---|
| 400 | `agency` is missing or empty, is not an agency code, or is given twice. |
| 401 | The server has an access token and the request does not carry it. |
| 404 | The server has no logo for the agency.  A server without `DEPARTSYNC_LOGO_DIR` has none. |

## Limits

- The answer holds what the feed holds.  The feed may list a trip
  only some time before it starts, so the answer can end before the
  60 minutes do.
- Where a trip ends comes from the agency's timetable.  Without one
  the answer lists the arrival at a trip's last stop as a departure:
  on a server without the settings of the setup call, for an agency
  that is not in `DEPARTSYNC_AGENCIES`, and until the first timetable
  has come.  This matters when a stop is the end of one trip and the
  start of another and `lines` does not tell them apart.
- The walk call keeps no copy of an answer.  Two requests for the
  same places make two requests to the Routes API.  The same holds
  for the setup call and its requests.
- The setup call asks for the ways that leave at two times: at the
  time of the request, and at the next noon of a Monday to Friday.
  A stop gets a target only when one of those ways starts at it.  A
  stop whose lines run only at other times gets none: in the peak
  hours only, at night only, or on Saturday and Sunday only.  The
  noon can fall on a holiday with the timetable of a Sunday.
- A target of a station has one entrance and one time to the
  platform, those of the first way.  Another platform of the target
  can be further from the entrance, and so can another bay: AC
  Transit's bays of the Salesforce Transit Center lie up to 323 m
  apart.
- A target does not say which of its lines leaves from which of its
  stops, and neither does the answer of the setup call.  The
  departures call names the stop of each departure.
- A stop that step 9 leaves out of a station's target is in no
  target unless a way starts at it.  Its lines are then missing for
  that destination.  In the timetables of December 2026 this happens
  at SamTrans's stops of the Serramonte Shopping Center, at Muni's
  Transit Center and at the Golden Gate Ferry's gates in San
  Francisco, each for a part of the destinations, and at none of AC
  Transit's bays of the Salesforce Transit Center.
- A terminal without `parent_station` is known by the names of step
  8 alone.  Three kinds of stops stay a target each: the bays of a
  terminal that all have one name, such as AC Transit's eleven stops
  named `Hayward BART`; a name with another word, such as `Daly City
  BART Stop A2`; and a name that goes on after the number, such as
  `San Bruno BART-Bay 7 Outer Busway`.  Equal names alone do not make
  a station, because the two bus stops of a street corner have equal
  names as well.
- A target holds every line of the timetable that goes on from its
  stop to the end of a ride, also a line that runs only at night or
  on some days, and one that takes much longer to get there.  A ride
  of a few stops in a city centre can bring ten lines and more.
- A line has the timetable's colour until an answer of the Routes
  API rides it for the first time.  AC Transit's timetable has one
  colour for each group of its lines, so until then two lines of a
  target can have the same colour.
- A target has the colours that the server kept at the time of the
  setup call.  A colour that changes later does not reach a target
  that a client has saved; it reaches the client with the departures.
- The server asks for a line's picture at whichever host the Routes
  API's answer names.  It holds no list of hosts.
- The server removes no kept colour.  When a newer timetable gives a
  line's `route_id` to another line, that line has the kept colour
  until an answer of the Routes API rides it.
- The setup call takes the first place that the Places API gives for
  the words.  It offers no choice among several places.
- A direction gives the trains of BART and Caltrain.  A bus, a tram,
  a cable car and a ferry get no target for a direction.  The lines
  that leave one bus stop the same way have different words in
  `directions.txt`: at AC Transit's stop Broadway & 19th St in
  Oakland seven lines leave toward the south-west, and the file calls
  them `South`, `North`, `East` and `West`.
- A target for a direction has an entrance and a time to the platform
  only when a way of the Routes API from the start begins with a
  train from one of the target's platforms.  For a user who starts
  far from the station the way begins with a bus or with another
  train.  The walk of that target ends at its first platform, and the
  way from the entrance to the platform is not counted.
- A direction gives one station of each agency, the nearest.  A
  station that is a little farther is offered only when the user
  names it as the origin.
- The departures call keeps each line of a target at each of its
  stops, whatever the direction of a trip.  So a target for a
  direction also lists a train of one of its lines that leaves one of
  its platforms with another word.  In BART's timetable of December
  2026 this is the Yellow line at Millbrae: the trips that the file
  calls `Outbound` leave the platform of the northbound ones.
- When the search for the origin finds no place, the search for the
  destination has been made as well, because the two are made at the
  same time.
- A target holds a line whose way goes on with another line after a
  change.  The walk to a change does not count as the walk at the end
  of the way.
- The limit of 7 minutes compares the ways with each other.  When
  every way ends with a long walk, their lines are kept.  It looks at
  the walk at the end alone: a way that takes less time and ends with
  the longer walk is left out, and its stop gets no target.
- A ride gets no target when the Routes API and the timetable differ
  in the agency's name, apart from case and punctuation, or in the
  line's name.
- The copies of the timetables are not saved.  A server that starts
  fetches them again, and the setup call answers with status 503
  until the first one has come.
- The answer to the logo call does not say whether the logo has
  changed or how long it holds.  A client that keeps a copy fetches
  the whole file when it asks again.
