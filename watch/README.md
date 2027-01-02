# departsync watch app

The app for a Wear OS watch, in Kotlin with Jetpack Compose.  A target
is one stop, or the platforms or gates of one station, and the lines
that take the user from there to one destination.  The app holds a
list of targets: those it was built with, and those that the user
sets up on the watch.  It selects a target by the watch's position
and shows that target's dial.  The departures come from the
departsync server.  The user's time to the stop comes from the
watch's position and from a walking route that the server looks up.

## Selecting a target

A target's place is its entrance: the station's entrance, or the stop
itself.  A target is near while the watch is within 1.5 km of that
point in a straight line.  On streets that is a walk of about 25
minutes.

- When the app opens, it reads the watch's position.  With one target
  near, it shows that target's dial.  With several near, or none, it
  shows the chooser.
- The chooser lists every target under the name of its stop, and the
  stop of the nearest target comes first.  The logo of the stop's
  agency stands before the name.  When the name has no room beside
  the logo, the logo is in a row of its own and the name is under
  it, in up to two rows, each in the middle.  Under the name the
  word `to` is on a row of its own, and under it are the buttons of
  the stop's targets.  Two agencies' stops of one name are listed
  apart.  A target's button shows the destination and the lines.  A
  tap on it opens the target's dial.  A button `Add trip` stands
  above the first stop and another after the last stop, so that a
  long list has one at each end.  A tap on either opens the setup of
  a target.  The screens call a target a trip.
- The first row inside a stop's border says how far the stop is from
  the position that the app selected by.  Up to 30 minutes on foot it
  is the walking time in whole minutes, at least 1, with the dial's
  walking figure before it.  A stop further away has its distance in
  miles, with one decimal below 10 miles: the user does not walk
  there.  The time is the dial's rough time: one second for each
  metre of straight line to the entrance of the stop's nearest
  target, and that target's time from the entrance to the platform.
  The miles are those of the straight line.  The chooser asks for no
  walking route.
- Without a position the chooser shows no distance: after the wait
  of 5 seconds without one, without the permission for the precise
  location, and with one target in all, where the app reads no
  position for the chooser.  When the app comes back to the screen
  and reads no position, the chooser keeps its order and its
  distances.
- The chooser opens with the first button of the first stop in the
  middle of the screen, and the stop's name and `to` above it.  The
  upper `Add trip` button shows above them at the screen's edge;
  with the stop's distance above the name, less of it.
  With three or more targets at that stop it opens 6 dp further up:
  the name, `to` and three buttons are higher than the screen, and
  the third button's destination then shows at the bottom.
- A border goes around a stop's name and its targets.  It is one
  line, as wide as the list.  The rows keep their size at the top
  and the bottom of the screen, where a Wear list otherwise draws a
  row smaller, and the round screen cuts into the border and the
  rows there.
- A swipe to the right on the dial goes to the chooser.  A swipe to
  the right on the chooser leaves the app.
- The app waits up to 5 seconds for a position and shows a notice
  meanwhile.  Without a position by then, it shows the chooser with
  the targets in the order of the targets file.  A position that
  comes later does not change the chooser.
- A position is used under the dial's limits: an accuracy of 100 m or
  better, and at most 30 seconds old.
- When the app comes back to the screen, it reads the position again.
  A dial stays while its target is near, because the user may be on
  the way to the stop.  A dial that the user chose in the chooser
  stays for 10 minutes after the app left the screen, wherever the
  user is.  Otherwise the app selects again, and from the chooser it
  always does.
- A tap or a swipe while the app waits for the position ends the
  wait, and what the user chose stays.
- Without the permission for the precise location the app shows the
  chooser at once.
- With one target in all, the app shows that target's dial at once.
  A swipe to the right goes to the chooser, as from any dial.
- With no target, the app shows the chooser at once and does not read
  the position.  The chooser then holds one `Add trip` button
  alone.

## The dial

The time line is a circle that covers one hour, with the stop at the
top.  A thing that is t minutes from the stop sits where a minute hand
stands t minutes before the hour, so 15 minutes away is at 9 o'clock.
The user and the departures move clockwise toward the stop.

- A departure is a mark in its line's colour, with a time beside it.
  The mark is a piece of a ring on the time line.  It is as long as
  it is high, and it covers 1 minute 47 seconds of the line.  The
  colour is the one that the server sends with the departure, so the
  dial follows a colour that changed after the target was set up.
  When the server sends none, it is the colour that is saved with the
  target.  The app saves a colour that the server sends and that
  differs from the saved one; "Targets set up on the watch" says how.
- A bus line's number is written in the mark.  The number is upright,
  and the mark turns with the line.  A mark is as much longer or
  higher as the name needs at its place.  The number is white on a
  dark colour and black on a light one: the one of the two with the
  higher contrast ratio to the colour.  The chooser writes it the
  same way.
- Departures whose marks would overlap form a group.  So do marks
  that would be closer than the gap between two marks of a group.  The
  departures of a group share the stretch of line that their marks
  cover, in the order of their times.  The border between two of them
  is the middle of the stretch that both marks cover.  Two departures
  at one time have half a mark each, in the order of the lines'
  names.  Each departure keeps at least a third of a mark, so four at
  one time make the group a third longer than a mark.
- A group has one time, that of its first departure.  Each of the
  others leaves less than two minutes after the one before it, or
  less than three where a long name makes the marks longer.  A line's
  name is written only where its share has the room for it.  In a
  smaller share the colour alone tells the line.
- The user is a white box with a walking figure and, under it, the
  user's time to the stop, and a pointer to the line.  The box is an
  outline while the time is rough.
- A departure's time is counted from the moment the user reaches the
  stop.  `+4:10` leaves 4 minutes 10 seconds after that moment, so the
  user waits that long at the stop.  `−1:30` leaves 1 minute 30
  seconds before it.  While the dial has no user's box, the time is
  the one to the departure, without a sign.
- A time is written just inside its mark.  Where that place is taken,
  the time takes the free place nearest to its mark: along the line,
  up to 4 minutes to either side; without one, toward the centre;
  without one, anywhere on its side of the user.  The time of the
  first departure after the user reaches the stop is placed first, so
  it has the first choice of the places.
- A time does not pass the user's box.  The time of a departure that
  leaves before the user reaches the stop stands between the box and
  the end of the gap after the top.  The time of a later one stands on
  the other side of the box.
- A time with no free place lies on the centre's rows, on a black
  ground that hides the rows under it.  The user's box is placed
  without regard to the centre: for a few minutes of the walk it
  covers the edge of a wide stop name or a corner of a wide logo's
  plate.
- The centre names the stop and the destination.  Above the stop's
  name it has the logo of the stop's agency.  While the app has no
  logo of the agency, it writes the kind of transit under the stop's
  name instead.
- The line has a gap after the top.  It ends 57 minutes from the stop,
  and departures further away are not drawn.

The dial is redrawn once a second while it is on the screen.

## Departures

While the dial is on the screen, the app asks the server's
`/v1/departures` call for the target's stops and lines: at once, then
a minute after each answer, and 15 seconds after a request that
failed.  The departures of a station's platforms or gates are on one
dial.  The dial does not say which of them a departure leaves from.
These times are counted by a clock that goes on while the watch's
processor sleeps, as it does at times with the screen dimmed.  A
request that became due during a sleep is made within a second after
it.

- The times to the stop are counted from the server's clock, which
  comes with each answer.  A wrong clock on the watch does not move
  them.
- A failed request keeps the last answer.
- Predictions older than two and a half minutes are drawn as old: the
  marks are outlines and the times are grey.  The centre then says
  `offline` when the latest request failed, and `old data` otherwise.
  It also says `offline` when no request has succeeded yet and the
  latest one failed.

## The user's time to the stop

While the dial is on the screen, the app reads the watch's position
about every five seconds from the Fused Location Provider of Google
Play services.  The provider takes the position from the phone or from
the watch's own receiver.

- The time is the walk to the target's entrance plus the target's
  time from the entrance to the platform.  The walk is the straight
  line to the entrance, in metres, times a number of seconds for each
  metre.  At a stop on the street the entrance is the stop and the
  added time is 0.
- Each time the dial comes to the screen, the app asks the server's
  `/v1/walk` call once for the walking route from the watch's
  position to the entrance.  The seconds for each metre are the
  route's time divided by the straight line from the route's start.
  So the number holds how direct the streets are, the crossings on
  the way and the walking pace of the route.  The time is exact at
  the route's start and an estimate further along the walk.
- Until the route's answer comes, the app counts 1 second for each
  metre and draws the user's box as an outline.  With the answer the
  box is filled and moves to the time that the route gives.
- The request sends the watch's position to the server, and the
  server sends it to its routing service.  The position is not
  rounded: a rounded position can lie across a road that has no
  crossing nearby, which gives another route.
- The app asks from a position that is at most 30 seconds old.  It
  does not ask while the entrance is within the position's accuracy
  radius, where the straight line is no measure of the walk, or
  while the user is more than 57 minutes from the stop.  After a
  request that failed, it asks again 15 seconds later from the
  position of that time.
- The time never falls below the time from the entrance to the
  platform, so it is not exact inside a station.
- The app needs the permission for the precise location.  It asks for
  it when it is opened without it, and it checks the permission again
  each time the app comes to the screen.
- The dial has no user's mark without that permission, with only the
  approximate location allowed, with the location switched off on the
  watch, and when the provider refuses the request.
- A position is used only when Android gives it an accuracy of 100 m
  or better.  That figure is a radius that holds the true position
  about two times in three.
- When the last position used is older than 30 seconds, the user's
  box is drawn as an outline.  When it is older than five minutes, the
  mark is not drawn.
- A user more than 57 minutes from the stop has no mark.

A debug build writes each position read to the log as the time to the
stop and the accuracy, and each route's seconds for each metre:
`adb logcat -s departsync`.  The position itself is not written, but
the distance to the entrance follows from the time.

## Staying in front

Wear OS puts the watch face in front when an app has had no touch for
a time.  On a walk to the stop the dial should stay, so the app
declares the dial as an Ongoing Activity, with the
`androidx.wear:wear-ongoing` library.  Wear OS keeps an app with an
Ongoing Activity visible for longer.

- An Ongoing Activity is an ongoing notification that carries the
  library's data.  The app posts it when a dial comes to the front
  and cancels it when the dial leaves the front.  The chooser is no
  Ongoing Activity.
- The app needs the permission to post notifications.  It asks for it
  when it is opened without it.  Without the permission the dial
  works, and the watch goes back to its face as it does for any app.

## Setting up a target

The chooser's `Add trip` buttons open the setup.  It takes the place
that the targets start at and a destination, and offers the targets
that lead from the one to the other.

- The first screen has the title `Departure point` and three buttons
  for the place that the targets start at.  `I know it`: the user
  names the station, stop or dock that the targets leave from.
  `Walk from here`: the targets start at the watch's position.
  `Walk from elsewhere`: the user names another place, and the
  targets start with the walk from there.  The setup asks nothing
  and reads no position until a tap.
- A tap on `Walk from here` opens the watch's speech recognizer with
  the question `Ride to where?`.  A tap on `I know it` opens it with
  `Which station, stop or dock?`, and a tap on `Walk from elsewhere`
  with `Walk from where?`.  After the answer to either, the
  recognizer opens again with `Ride to where?`, without a tap.  The
  app sends a departure point and another place to the server in the
  same way, as the start place.  The two buttons differ in the
  question and in the label that the answer has for the place.
- The setup shows each question on its own screen for 2 seconds
  before it opens the recognizer with it.  The recognizer's screen
  covers the question, and a watch's recognizer may not show the
  question that it is given.  A swipe to the right in that time goes
  back to the chooser, and the recognizer does not open.
- The recognizer is another app's screen.  This app records no sound
  and has no permission for the microphone.
- After the recognizer has closed with the destination, the app reads
  the watch's position.  Meanwhile the screen shows the words for the
  destination, and under them `from` with the words for a start place
  that the user named.  The app sends the words for the destination,
  the words for the start place when the user named one, and the
  position to the server's `/v1/setup` call, and the server sends
  them to its place search and its routing service.  The position
  goes along also with a start place that the user named: the server
  searches for both places near it.  The position is not rounded, as
  in a walk request.  The word of a direction, such as `South`, is a
  destination like any other for the app.  The server searches for
  no place then: it takes the trains from its timetables and asks its
  routing service for the station's entrance.
- The answer names the destination that the server found, under
  `Ride to` and with its address, so that the user sees a wrong
  place before a tap.  A direction has no address.  With a start place that the user named, it
  names that place first: under `Departure point` after `I know it`,
  and under `Walk from` after `Walk from elsewhere`.  The row
  `Tap a trip to add it` follows the places.  Under each stop's name
  there is a button for each target that leaves from it.  The name
  has the logo of the stop's agency before it or above it, and a
  border goes around the name and the stop's buttons, as in the
  chooser.  The button shows the kind of transit and the lines.  A
  tap on it saves the target and opens its dial.  That dial stays as
  one that the user chose in the chooser.
- The stops of the answer are in the server's order: the nearest
  first, counted from the place where the ways start.  The first row
  inside a stop's border says how far the stop is, in the form of
  the chooser's distance.  After `Walk from here` and `Walk from
  elsewhere` it is the walk that the server gives for the stop's
  first target: the routing service's time on foot from the watch's
  position or from the named place to the ride, with the way from
  the entrance to the platform, and beyond 30 minutes the length of
  that way in miles.  A stop whose target has no such walk in the
  answer has no distance.
- After `I know it` the server's ways start at the departure point
  itself, and the walk from there says nothing.  The distance is
  then the one from the watch's position to the stop, counted as in
  the chooser.  A departure point that is another place than the
  user meant shows by its miles.
- The chooser behind the new dial has the targets in the order for
  the position that the setup read, with the nearest first, and its
  list is at the new target's button.  So a target that was set up
  for another place is where the chooser has it the next time, and
  the new target is first only when it is the nearest.
- The server's warnings follow the buttons, such as a timetable that
  has ended.  The last button, `Ask again`, goes back to the first
  screen, where the next tap chooses the start anew.
- A swipe to the right goes back to the chooser and saves nothing.
- While the setup is in front, the app does not select a target by
  the position.

A target that starts at another place than the watch's position is
saved like any other, and its dial opens after the tap.  That dial
has no user's mark while the user is more than 57 minutes from the
stop.  The app selects the target by the position when the user is
near its entrance.

The setup says what it cannot go on from:

- `Nothing heard`, under the title of the first screen: the
  recognizer closed without words, at either question.  The setup
  asks the server nothing then, and the next tap chooses the start
  anew.
- `No speech input on this watch`: the watch has no speech
  recognizer.  The setup has no other input.
- `No position`: no position under the dial's limits came within 10
  seconds, or the app does not have the permission for the precise
  location.  `Try again` reads the position again and keeps the
  words.
- `Nothing found for` and the words: the server found no place for
  the start place or for the destination, no way by public transit,
  or no way that starts at a stop it has a timetable for.  The
  server's sentence says which.  `Ask again` goes back to the first
  screen.
- `No answer from the server`: the request failed, or the answer was
  not one the app can use.  The app waits up to 10 seconds for the
  connection and then 25 seconds for the answer.  `Try again` sends
  the same words again, and `Ask again` goes back to the first
  screen.  A server that does not know the start place answers
  without one: the app does not use such an answer to a request with
  a start place.

When Android ends the app while the recognizer is open, the words are
lost, and the app opens as it does at any start.

## The agencies' logos

The chooser, the setup's answer and the dial show a stop with the logo
of its agency.  The logos come from the server's `/v1/logo` call.  The
app holds none, so the logo of another agency needs no new app.

- The app asks for an agency's logo when a screen shows one of the
  agency's stops.  It keeps the file in its own storage on the watch,
  and the next time it draws from that copy at once.
- It asks again when its copy is a day old.  So a logo that the
  server got or changed since is on the watch within a day.  Until
  the answer comes, and without the server, the app draws the copy
  that it has.
- For an agency without a logo at the server, the app keeps an empty
  file and asks once a day as well.  The chooser then shows the
  stop's name alone, and the dial writes the kind of transit.
- A request that failed is made again a minute later, while the
  screen with the stop is in front.
- A logo is drawn on a white plate, because the agencies' logos are
  made for a light ground.  It is 12 dp high before a stop's name and
  26 of the dial's 400 units high in the dial's centre.  On a screen
  of 384 pixels both are about 25 pixels.
- A wide logo is drawn less high: before a stop's name it is at most
  48 dp wide, and in the dial at most 64 units.  With a wider one the
  user's box would cover more than a corner of the logo's plate.
- The app takes a file of at most 65536 bytes with a picture of at
  most 512 pixels on a side.  The server's files are PNG files; the
  app draws any file that Android reads as a picture.  A file that
  Android cannot read, or with a larger picture, counts as no logo:
  the app writes a line in its log, shows none, and asks again a day
  later.
- The app scales a logo to its place in one step.  A file of about
  twice the height of the place looks best: 32 to 48 pixels for a
  screen of 384 pixels.  A picture with many more pixels is drawn
  with rough edges.

## The targets

The app's targets are those it was built with and those that the
user set up on the watch.

### Targets of the build

Without a targets file the app is built with the sample targets of
`Target.kt`: from 19th Street Oakland by BART to Richmond and to SF,
and from Broadway & 17th St by bus to Jack London Sq.

To build the app with targets of your own, write them as a list in
`local-targets.json` in this directory.  `local-targets.example.json`
shows the form; it holds the sample targets.  Git ignores
`local-targets.json`, because a stop near a developer's home does not
belong in the repository.

Each target has:

- `stop`: the stop's name, on one or two rows.  The chooser lists the
  targets with the same name and agency under one heading.
- `via`: the kind of transit, such as "BART" or "bus".  The dial
  writes it while the app has no logo of the agency.
- `destination`: the destination's name.
- `agency` and `stopIds`: the agency's code and the ids of the stops,
  as the server's departures call takes them.  A station's target
  holds each platform or gate that a line to the destination leaves
  from.  The app asks for the agency's logo by the code.  In the
  place of `stopIds` a target can have `stopId` with one id, as
  targets had it before they could hold several stops.
- `lines`: the lines, each under its name in the agency's feed, with
  its colour as `#rrggbb`.  The chooser draws the line in this
  colour, and the dial does when the server sends no colour with a
  departure.  For a target that the user set up, it is the colour
  that the server sent last.  A `name` beside the colour is written
  in the line's box, as for a bus number.
- `entrance`: where the walk on the street ends: the station's
  entrance, or the stop itself.  The app selects a target by the
  distance to this point.
- `secondsToPlatform`: the seconds from the entrance to the platform;
  0 at a stop on the street.

A targets file that holds an empty list, `[]`, builds the app with no
targets.  Its targets are then those that the user sets up on the
watch, and each of them can be renamed and removed there.

A release build has no targets, whatever the targets file holds.  It
goes to other people's watches, and a developer's stops do not belong
there.

The app does not start with a targets file that it cannot read.
`./gradlew :app:testDebugUnitTest` reports such a file.

### Targets set up on the watch

The app saves the targets that the user sets up in `targets.json` in
its own storage on the watch, in the form of a targets file.  Removing
the app removes them.  The app's files are in no backup of the watch
and in no transfer to another device, because the targets hold stops
near the user.

- They come after the build's targets in the list.  The app selects
  among all of them alike.
- Two targets of one agency with the same destination and a stop in
  common are one entry.  A target that is set up takes the place of
  each saved target that is the same entry, and a build target that
  is the same entry as a saved one is left out of the list.  So a
  station's target takes the place of the targets for single
  platforms of that station, when they have the destination's name.
- A long press on a saved target's button in the chooser opens a
  screen with the target's destination and stop and three buttons.
  `Rename` gives the target a new name, `Remove` removes it, and
  `Keep`, or a swipe to the right, leaves it as it is.  A build
  target cannot be changed on the watch, and a long press on its
  button opens the dial as a tap does.
- `Rename` opens the speech recognizer with `New name`.  The app
  shows what the recognizer heard, with a capital first letter and
  without a full stop at its end, and two buttons: `Save` saves it,
  and `Say again` opens the recognizer again.  When the recognizer
  gave no words, the app shows `Nothing heard` with `Say again`.
  The name takes the place of the destination's name in the chooser,
  on the dial and in the notification.  The target keeps its stops,
  its lines and its place in the list, and the chooser stays where
  it was scrolled to.
- A target does not take a name that another target at the same stop
  has: the two would be one entry.  The app then shows
  `In use at this stop` in the place of `Save`.  A build target that
  a saved target stood for is in the list again once the saved one
  has another name.
- A saved target follows the colours of the server.  When a dial's
  departures come with a colour for a line that differs from the
  saved one, the app saves the new colour, and the chooser draws the
  line in it from then on.  The server has one colour for a line of
  an agency, so the app saves it with every saved target of that
  agency that holds the line.  The dial that is shown goes on: it
  makes no request again, and the chooser stays where it was scrolled
  to.  A colour reaches the watch only with a departure of its line
  on a dial that is open.  So a target keeps its colours while no
  open dial has had a departure of its lines.  A build target keeps
  the colours of its file in the chooser.
- A saved file that cannot be read counts as empty, so that the app
  still starts.  The next target that is set up replaces the file.
- When the file cannot be written, a new target, a new name or a new
  colour works until the app is closed and is gone at the next
  start.  The app gives no notice of it.

## The server's address and access token

The address is fixed when the app is built, from the Gradle property
`departsync.server`.  Set it on the command line with
`-Pdepartsync.server=https://server.example` or in the `gradle.properties`
file of the Gradle user home, which is not part of this repository.

Without the property the address is `http://127.0.0.1:8650`, the
watch itself.  With `adb reverse tcp:8650 tcp:8650` that port leads to
a server on the build machine while the watch is connected over adb.
The app allows plain HTTP only to the watch itself; any other address
needs HTTPS.

A server that limits who uses it asks for an access token.  The token
is fixed when the app is built, from the Gradle property
`departsync.accessToken`, and the app sends it with each request.
Without the property the app sends none.

- Set the property in the `gradle.properties` file of the Gradle user
  home.  On the command line the shell would keep the token in its
  history.
- The built app holds the token as text, and everyone who has the
  app file can read it.  Give an app that is built with a token only
  to people who may use the server.
- The app follows no redirect.  The token, a walk request's
  position, and a setup request's words and position go to the
  server's address and to no other.

## Build

The build needs:

- A JDK, version 17 or newer, that includes the compiler.  Set
  `JAVA_HOME` to it if the `java` on the `PATH` is a runtime without
  one.
- The Android SDK.  Give its directory in `ANDROID_HOME`, or as
  `sdk.dir` in `local.properties`, which is not tracked.  The build
  downloads the SDK platform and the build tools it needs when the
  SDK's licences are accepted.

Run these in `watch/`:

- `./gradlew :app:assembleDebug` builds
  `app/build/outputs/apk/debug/app-debug.apk`.
- `./gradlew :app:testDebugUnitTest` runs the tests.  They need no
  watch and no emulator.  They send no request to the server that the
  build names: Robolectric runs them in `TestApp`, whose requests are
  not sent.  The first run downloads the copy of Android that
  Robolectric runs the drawing tests on.
- `./gradlew :app:lintDebug` runs Android lint.
- `./gradlew :app:installDebug` installs the app on a watch that is
  connected over adb.

A debug build has the id `com.bonsai.departsync.debug` and the name
"departsync debug".  A release has the id `com.bonsai.departsync` and
the name "departsync".  So the watch holds both side by side, each
with its own targets, permissions and kept logos.

### A release build

`./gradlew :app:bundleRelease` builds
`app/build/outputs/bundle/release/app-release.aab`, the app bundle
that Google Play takes.  `./gradlew :app:assembleRelease` builds the
app as an APK in `app/build/outputs/apk/release/`.

A release build differs from a debug build in three points: it cannot
be debugged, it leaves out the log lines that only a debug build
writes, among them those about positions and routes, and it has no
targets of the build.

The build signs a release with the key of a keystore that four Gradle
properties name:

- `departsync.signing.storeFile`: the keystore file, as a full path.
- `departsync.signing.storePassword`: the keystore's password.
- `departsync.signing.keyAlias`: the key's name in the keystore.
- `departsync.signing.keyPassword`: the key's password.

Set them in the `gradle.properties` file of the Gradle user home, and
keep the keystore outside this repository.  Without
`departsync.signing.storeFile` the release is built unsigned.  With it
the build stops when one of the other three is missing.

A release build takes the server's address and the access token as a
debug build does.  Without `departsync.server` the app asks the watch
itself, which is of no use on another person's watch.

A watch does not install a release over one that another key signed.
Google Play signs the app that it delivers with a key of its own, so
a release that is installed over adb and the app from Google Play do
not replace each other.  The installed one has to be removed first,
and the targets that were set up in it go with it.

Google Play takes each version code once.  Raise `versionCode` in
`app/build.gradle.kts` for each bundle that is uploaded.

### Pictures from the tests

`DialPictureTest` draws the dial with the app's code and writes the
pictures to `app/build/outputs/roborazzi/`.  `ChooserTest` writes the
chooser's pictures there, `SetupScreenTest` those of the setup and
`EditScreenTest` those of the screen that a long press opens.
Gradle skips a test task whose inputs have not changed; `--rerun`
makes it run and write the pictures again.

## Code

In `app/src/main/kotlin/com/bonsai/departsync/`:

- `dial/DialScene.kt`: what the dial shows at one moment.
- `dial/DialLayout.kt`: places the dial's shapes.  It has no Android
  code.  Lengths are in units of its own: the screen is 400 units
  across, whatever its size in pixels.
- `dial/Dial.kt`: draws the shapes with Compose.
- `Target.kt`: a target, the sample targets, and the reading and
  writing of a targets file.
- `SavedTargets.kt`: the file of the targets that the user set up,
  and the app's list of all targets.
- `Selection.kt`: which targets are near a position, and what the app
  shows for it.  It has no Android code.
- `Walk.kt`: the user's time to the stop from a position, and the
  request for the walking route that gives the seconds for each metre.
- `PositionFixes.kt`: reads the watch's position.
- `Departures.kt`: the server's answer, the loop that asks for it, and
  the dial's content at a given time.
- `DeparturesClient.kt`, `WalkClient.kt`, `SetupClient.kt` and
  `LogoClient.kt`: the four requests to the server.  `Http.kt` holds
  what they share.
- `Logos.kt`: the app's copies of the agencies' logos.
- `DepartsyncApp.kt`: the app's object.  It holds the targets and the
  logos, and it makes the requests to the server that the build names.
- `DialScreen.kt`: the dial with its loops: one asks for the
  departures, one reads the position, one moves the dial once a
  second.  A fourth part asks for the walking route.  They run only
  while the dial is on the screen.
- `DialOngoing.kt`: declares the dial as an Ongoing Activity and ends
  it.
- `Chooser.kt`: the chooser's list.
- `Distance.kt`: how far a stop is, as the chooser and the setup's
  answer show it.
- `SetupScreen.kt`: the setup of a target.
- `EditScreen.kt`: the screen that a long press on a saved target
  opens, where the user renames or removes it.
- `AppScreen.kt`: the app's screen.  It selects by the position and
  shows the chooser, a target's dial screen, the setup or the edit
  screen of a saved target.
- `MainActivity.kt`: the app's one activity.  It asks for the
  permissions, shows the app's screen with the app's targets and
  requests, opens the speech recognizer for the setup and for a new
  name, and keeps the Ongoing Activity while a dial is in front.
