# departsync

departsync is an app for an Android (Wear OS) watch.  It shows the
trains and buses that leave one stop in the next hour, and the user's
own walking time to that stop, on one time line.  A user who is ahead
of a departure on the line makes it.  A user who is behind walks
faster or takes a later one.

The app is for people who walk a few minutes to a stop and make the
same trips every day.  It does not plan a trip in a place that the
user does not know.

## What the watch shows

- The dial.  The time line is a circle that covers one hour, with the
  stop at the top.  A departure is a mark in its line's colour, and
  the user is a white box.  Both move clockwise toward the stop.
  Departures that leave close together share a stretch of the line
  and have one time.  A departure's time is counted from the moment
  the user reaches the stop: `+4:10` leaves 4 minutes 10 seconds
  after that moment, and `−1:30` leaves 1 minute 30 seconds before
  it.
- The chooser.  A target is one stop, or the platforms, gates or
  bays of one station, and the lines that take the user from there to
  one destination.  The screens call a target a trip.  The app
  selects a target by the watch's position.  With several targets
  near, the user picks one.  The chooser's `Add trip` buttons open
  the setup.
- The setup of a target.  The user chooses where the targets start:
  at a station, stop or dock that the user names, at the watch's
  position, or at another place that the user names and walks from.
  Then the user says where to go.  The app offers the stops and
  lines that lead there, and a tap saves one as a target.  The word
  of a direction, such as `South`, in place of a destination gives
  the trains that leave the nearest train station in that direction,
  wherever they end.

## The parts

- [`watch/`](watch/README.md): the watch app, in Kotlin with Jetpack
  Compose.
- [`server/`](server/README.md): the departsync server, in Rust.  It
  answers the watch app's requests: the departures at a target's
  stops, the walking time to the stop, and the targets for a
  destination.
- [`docs/`](docs/): the requirements and the design decisions.

The app needs no app on the phone.  The watch reaches the server
through the phone's connection or through its own.

## What it needs

- A watch with Wear OS 3 or newer and a speech recognizer, which the
  setup of a target uses.  The app has run only on a Pixel Watch 3
  with Wear OS 7.1.
- A machine that runs the departsync server, and a web server in
  front of it that adds HTTPS.
- A source of the transit agencies' live feeds (GTFS-realtime trip
  updates) and timetables (GTFS).  The server has run with the feeds
  that 511.org publishes for BART, AC Transit, Muni, Caltrain and
  SamTrans in the San Francisco Bay Area.
- A Google Maps Platform key on the server.  The walking time needs
  the Routes API, and the setup of a target needs the Routes API and
  the Places API (New).

## What the app sends

- A departures request names the agency, the target's stops and the
  lines.  It holds no position.
- Each time a dial comes to the screen, the app sends the watch's
  position and the target's entrance to the server for the walking
  route, and the server sends both to Google's Routes API.  After a
  request that failed, the app sends the position again 15 seconds
  later.
- A setup sends the words that the user said and the watch's position
  to the server.  The server sends the words and the position to
  Google's Places API, and the start and the destination as positions
  to Google's Routes API.  For a line that the Routes API names a
  picture for, the server fetches the picture from the address in the
  answer.  That request names the picture and nothing else.  For a
  direction in place of a destination the server searches for no
  destination.  It sends the Routes API the start and the position of
  the last stop of a train in that direction.
- The server writes neither the positions nor the words to its
  output.
- The targets that the user sets up are saved on the watch only; the
  server keeps none.  They are in no backup of the watch and in no
  transfer to another device.
- The server keeps the colour of each line that a way of a setup
  rides, under the agency's code and the line's id.  It keeps no
  place and no word with it.  It gives the colour with the departures
  of that line to every client that asks for them.

## State

Version 0.1.0.  The app is installed on a watch as a debug build over
adb.  A release build can be signed for Google Play.  The server's
address and its access token are fixed when the app is built, and
everyone who has the built app can read both.  The README of each
program gives its build and its tests.

## Licence

MIT; see [LICENSE](LICENSE).

The walking figure of the watch app is the icon "directions
walk" of Google's Material Icons, which are under the
[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
