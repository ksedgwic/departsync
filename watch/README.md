# departsync watch app

The app for a Wear OS watch, in Kotlin with Jetpack Compose.  A target
is one stop and the lines that take the user from it to one
destination.  The app holds a list of targets that is fixed when it is
built.  It selects a target by the watch's position and shows that
target's dial.  The departures come from the departsync server.  The
user's time to the stop comes from the watch's position and from a
walking route that the server looks up.

## Selecting a target

A target's place is its entrance: the station's entrance, or the stop
itself.  A target is near while the watch is within 1.5 km of that
point in a straight line.  On streets that is a walk of about 25
minutes.

- When the app opens, it reads the watch's position.  With one target
  near, it shows that target's dial.  With several near, or none, it
  shows the chooser.
- The chooser lists every target under the name of its stop, and the
  stop of the nearest target comes first.  A target's button shows
  the destination and the lines.  A tap on it opens the target's
  dial.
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
- With one target in all, the app shows that target's dial at once
  and has no chooser.  A swipe to the right then leaves the app.

## The dial

The time line is a circle that covers one hour, with the stop at the
top.  A thing that is t minutes from the stop sits where a minute hand
stands t minutes before the hour, so 15 minutes away is at 9 o'clock.
The user and the departures move clockwise toward the stop.

- A departure is a square in its line's colour, with a time beside
  it.  A bus line's number is written in the square.
- The user is a white box with the user's time to the stop, and a
  pointer to the line.  The box is an outline while the time is rough.
- A departure's time is counted from the moment the user reaches the
  stop.  `+4:10` leaves 4 minutes 10 seconds after that moment, so the
  user waits that long at the stop.  `−1:30` leaves 1 minute 30
  seconds before it.  While the dial has no user's box, the time is
  the one to the departure, without a sign.
- The centre names the stop, the kind of transit and the destination.
- The line has a gap after the top.  It ends 57 minutes from the stop,
  and departures further away are not drawn.

The dial is redrawn once a second while it is on the screen.

## Departures

While the dial is on the screen, the app asks the server's
`/v1/departures` call for the target's stop and lines: at once, then a
minute after each answer, and 15 seconds after a request that failed.
These times are counted by a clock that goes on while the watch's
processor sleeps, as it does at times with the screen dimmed.  A
request that became due during a sleep is made within a second after
it.

- The times to the stop are counted from the server's clock, which
  comes with each answer.  A wrong clock on the watch does not move
  them.
- A failed request keeps the last answer.
- Predictions older than two and a half minutes are drawn as old: the
  squares are outlines and the times are grey.  The centre then says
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

## The targets

The app has no setup yet, so its targets are fixed when the app is
built.

Without a targets file the app has the sample targets of `Target.kt`:
from 19th Street Oakland by BART to Richmond and to SF, and from
Broadway & 17th St by bus to Jack London Sq.

To build the app with targets of your own, write them as a list in
`local-targets.json` in this directory.  `local-targets.example.json`
shows the form; it holds the sample targets.  Git ignores
`local-targets.json`, because a stop near a developer's home does not
belong in the repository.

Each target has:

- `stop`: the stop's name, on one or two rows.  The chooser lists the
  targets with the same name under one heading.
- `via`: the kind of transit, such as "BART" or "bus".
- `destination`: the destination's name.
- `agency` and `stopId`: the agency's code and the stop's id, as the
  server's departures call takes them.
- `lines`: the lines, each under its name in the agency's feed, with
  its colour as `#rrggbb`.  A `name` beside the colour is written in
  the line's box, as for a bus number.
- `entrance`: where the walk on the street ends: the station's
  entrance, or the stop itself.  The app selects a target by the
  distance to this point.
- `secondsToPlatform`: the seconds from the entrance to the platform;
  0 at a stop on the street.

The app does not start with a targets file that it cannot read.
`./gradlew :app:testDebugUnitTest` reports such a file.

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
- The built app holds the token as text.  An app that is built with a
  token is for the builder's own watch, not for giving to others.
- The app follows no redirect.  The token and a walk request's
  position go to the server's address and to no other.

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

`DialPictureTest` draws the dial with the app's code and writes the
pictures to `app/build/outputs/roborazzi/`.  `ChooserTest` writes the
chooser's pictures there.  Gradle skips a test task
whose inputs have not changed; `--rerun` makes it run and write the
pictures again.

## Code

In `app/src/main/kotlin/com/bonsai/departsync/`:

- `dial/DialScene.kt`: what the dial shows at one moment.
- `dial/DialLayout.kt`: places the dial's shapes.  It has no Android
  code.  Lengths are in units of its own: the screen is 400 units
  across, whatever its size in pixels.
- `dial/Dial.kt`: draws the shapes with Compose.
- `Target.kt`: a target, the sample targets, and the reading of a
  targets file.
- `Selection.kt`: which targets are near a position, and what the app
  shows for it.  It has no Android code.
- `Walk.kt`: the user's time to the stop from a position, and the
  request for the walking route that gives the seconds for each metre.
- `PositionFixes.kt`: reads the watch's position.
- `Departures.kt`: the server's answer, the loop that asks for it, and
  the dial's content at a given time.
- `DeparturesClient.kt` and `WalkClient.kt`: the two requests to the
  server.  `Http.kt` holds what they share.
- `DepartsyncApp.kt`: the app's object.  It holds the targets, and it
  makes the dial's requests to the server that the build names.
- `DialScreen.kt`: the dial with its loops: one asks for the
  departures, one reads the position, one moves the dial once a
  second.  A fourth part asks for the walking route.  They run only
  while the dial is on the screen.
- `DialOngoing.kt`: declares the dial as an Ongoing Activity and ends
  it.
- `Chooser.kt`: the chooser's list.
- `AppScreen.kt`: the app's screen.  It selects by the position and
  shows the chooser or a target's dial screen.
- `MainActivity.kt`: the app's one activity.  It asks for the
  permissions, shows the app's screen with the app's targets and
  requests, and keeps the Ongoing Activity while a dial is in front.
