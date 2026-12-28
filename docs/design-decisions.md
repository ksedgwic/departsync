# Design decisions

Three questions about how departsync is built: whether the watch app
needs a phone app, where the project is developed and tested, and
how the server part is built.  State of 2026-12-27.

- Each point is marked **Decided** or **Open**.  A decided point
  names who decided it and when.  Dates are UTC.
- A line that starts "Proposed" is a suggestion from the agent
  session that prepared this file.  It is not a decision.
- A point marked "as built" was a choice that Ken's development
  agent made in the build.  Ken committed it and has not decided it
  as a separate point.
- Numbers in brackets refer to the sources at the end.

The requirements and the discussion behind them are in
[requirements-discussion.md](./requirements-discussion.md).

## 1. Watch only, or watch plus phone app

### Requirements that bear on the question

Stated by Ken on 2026-12-23.  They are requirements 9 to 12 in the
requirements discussion:

- In use the app is watch only.  The user does not take out the
  phone.
- The first time in a place, the user chooses which transit
  connections matter there.  A phone may suit this better than a
  watch.
- The app depends on the user's location.
- The transit feeds have to be polled.

### Facts

- Location reaches the watch app without a phone app.  A Wear OS app
  asks the system's location provider.  "The system retrieves the
  location from either the phone or the watch using the most
  power-efficient method."  A watch with GPS gets a location when no
  phone is connected.  [1]
- A watch app can make network requests itself.  When the watch is
  connected to a phone by Bluetooth, its traffic generally goes
  through the phone.  Otherwise it uses Wi-Fi or cellular, depending
  on the watch.  [2]
- The Bluetooth path can be slow.  An app "might have access to a
  bandwidth of only 4 kilobytes per second, depending on the watch".
  [4]
- Whole feeds are large for that path.  Two GTFS-realtime trip-update
  feeds measured in November and December 2026: about 40 kB per fetch
  for a rail agency, and 180 kB to 300 kB for a bus agency.  At 4 kB
  per second they take about 10 seconds and 45 to 75 seconds.
- Google advises against a phone app as the watch's network path.
  "Don't use the Data Layer API to connect a Wear OS app to a
  network."  [2]
- A phone app and a watch app exchange data through the Wearable
  Data Layer API.  It works with Android phones only.  With a watch
  paired to an iPhone it does not work.  [3]
- Google recommends watch apps that do not need the phone.  "We
  recommend that Wear OS apps work independently of a phone so users
  can complete tasks on a watch without access to an Android or iOS
  phone."  [4]
- The trip-update feeds hold predicted times for each stop.  They do
  not hold vehicle positions.  The timeline needs times only.
- Some agencies also answer a request for the departures at one
  stop.  One such answer, for one rail stop and one direction, was
  measured in the design discussion at 1.4 kB.
- Feed providers issue API keys with request limits.  A key built
  into an app package can be read out of it.
- An Android app refuses unencrypted HTTP unless its configuration
  allows it.  "Starting with Android 9 (API level 28), cleartext
  support is disabled by default."  [11]

### Points

- **Decided: in use the app is watch only.**  (Ken, 2026-12-23)

- **Decided: the main watch screen is settled first, with mockups.**
  (Ken, 2026-12-23)
  The decisions about a phone app and about a server waited for it.
  The dial was drawn in mockups on 2026-12-23 and 2026-12-24 and then
  built; `watch/README.md` describes it.

- **Decided: no phone app.**  (Ken, 2026-12-24, as a preference.  The
  app was then built without one, and Ken tried and committed each
  step.)
  Ken: a companion phone app for the setup is harder to find among
  the other apps and is one more app.  He accepts that the phone has
  to be nearby during the setup, for its network.
  Of the requirements above, only the choice of connections would
  gain from a phone, and it is made on the watch; see the next point.
  Location and network reach the watch without a phone app.  The app
  is declared as standalone.

- **Decided: the user sets up the connections on the watch, by
  speech.**  (Ken, 2026-12-24 and 2026-12-27)
  Three options were considered: on the watch from a list of the
  stops nearby, on a web page, and in a phone app.  What was built is
  on the watch and has no list of stops.  The user says where to go.
  The server answers with the stops and lines that lead there
  (section 3), and a tap saves one of them as a target.
  Ken (2026-12-24): the setup asks where the user wants to go and
  then asks refining questions.  It does not gather everything first.
  Added by Ken on 2026-12-27: the user can name a start place other
  than the watch's position, with "Current location" as the default;
  a saved target can be renamed.
  Open under it: the refining questions, such as bus, train or ferry.
  They are not built.  The setup offers each target that the server
  made as a button.

- **Decided: the watch gets the departures from a server.**  (Ken,
  2026-12-25)
  Four options were considered:
  1. The watch downloads the whole feeds.  Slow over Bluetooth, and
     each download costs battery.
  2. A phone app downloads them and passes the result to the watch.
     It has to run in the background, which Android restricts, and
     Google advises against this path.
  3. A server reads the feeds and answers the watch with the
     departures for one stop only.  The watch asks while the dial is
     on the screen.
  4. The watch sends an agency's own request for one stop, where the
     agency has one.  No server.  Where the agency requires a key,
     the key is in the app package.

  Option 3 was chosen.  The API keys stay on the server side: the
  proxy holds the feed provider's key, and the server holds the
  Google key.  The proxy's cache, between the server and the feed
  provider, keeps the requests of several users from each going to
  the feed provider.  The same server could answer an app on another
  watch platform; Apple Watch support is an open question in the
  requirements discussion.
  Set aside in the design discussion: Google's Routes API as the
  source of the departures.  It plans a trip from A to B and has no
  request for the departures at one stop.

- **Decided: the server part is a program of this project, behind
  the proxy that Ken already runs for another project.**  (Ken,
  2026-12-25 and 2026-12-26)
  What the proxy has: the trip-update feeds of the agencies of one
  regional feed provider, and a cache of 30 seconds.  It adds the
  provider's key to each request, so a client needs none.  It
  already fetches the feeds of the two agencies that the app was
  tried with, so a watch causes few or no further requests to the
  provider.
  What it lacked, an answer for one stop, is a call of the departsync
  server.  Section 3 has the points.
  The proxy's address and request paths stay out of this repository;
  see "Private data" in `AGENTS.md`.

- **Decided: the departure predictions are read about once a minute,
  the user's position often.**  (Ken, 2026-12-24)
  The position is read often from the start.  The rate is lowered
  only if the power use proves a problem.  Reason: the app is in use
  for at most about 15 minutes at a time.
  The requirements have the user's mark move along the line as the
  user walks.  Google's advice for battery life, a location no more
  than once per minute [1], is too coarse for that.
  Built with 60 seconds for the predictions and 5 seconds for the
  position.
  Open under it: the power use at that rate, measured on a real
  watch.

- **Decided: the dial stays in front until the user leaves it.**
  (Ken, 2026-12-25)
  Wear OS may put the watch face in front when an app has had no
  touch for a time.  [12]  On the test watch that happened about 110
  seconds after the dial came to the front.  The app declares the
  dial as an Ongoing Activity, which keeps an app visible for longer.
  [13]  With it the dial stayed in front for 7 minutes 55 seconds,
  with the screen dimmed for most of that time, until the user left
  it.  A longer time was not tried.
  Open under it: nothing closes a dial that the user forgets to
  leave.  The app reads the position and asks the server meanwhile.

- **Decided: the dial is an app.  A tile as the way into the dial is
  a later step.**  (Ken, 2026-12-25)
  A tile shows a small amount of information for a glance, and a tap
  on it can open an app.  [14]  The pages that were read do not say
  that a tile can stay in front during a walk.  The tile would show
  the next departures, and a tap on it would open the dial.
  Not discussed: a watch-face complication.

## 2. Where to develop and test

### Facts

- The Android emulator needs hardware virtualization to run at a
  usable speed.  On Linux that is KVM.  [5]
- The accelerated emulator does not run inside a virtual machine.
  "You can't run a VM-accelerated emulator inside another VM, such as
  a VM hosted by VirtualBox, VMWare, or Docker."  [5]
- The emulator can run without acceleration, but Google does not
  support it.  The option `-accel off` "disables acceleration and
  uses software emulation.  This mode is not supported and is very
  slow."  The emulator starts in this mode only when the environment
  variable `ANDROID_I_WANT_MY_TCG` is set to `yes`.  [6]
- Wear OS emulator images for Wear OS 4 (API 33) and higher exist for
  x86-64 and arm64 only.  [7]
- The emulator does not replace a watch.  "Emulator performance,
  especially regarding battery consumption and rendering speed, may
  differ significantly from physical devices.  Always test on real
  hardware for final performance validation and battery
  optimization."  It simulates location and sensors.  [7]
- A real watch is reached with `adb` over Wi-Fi.  On the watch:
  Settings, Developer options, switch on "ADB debugging" and
  "Wireless debugging".  Pair once with `adb pair`, using the address,
  port and code shown under "Pair new device".  Then `adb connect`
  with the address and port shown under "Wireless debugging".  A new
  `adb connect` is needed each time wireless debugging is restarted
  or the watch changes networks.  [8]
- The computer and the watch must be on the same Wi-Fi network.  An
  access point that isolates its clients blocks the connection; a
  phone hotspot is a way around it.  [8]
- USB works only on some watches.  "On supported watches that have a
  USB connection, such as a charging cradle that supports data
  transfer, you can connect using a physical USB cable."  [9]
- Debugging over Bluetooth through the phone "is no longer supported
  as of Wear OS 3".  [9]
- Screens written with Compose can be rendered to image files on the
  build machine, with no emulator and no watch.  Google's tool for it
  "runs host-side tests".  Its standalone Gradle plugin is no longer
  maintained; Google recommends the screenshot test suites of the
  Android Gradle Plugin, version 9.5 or higher.  [10]

### Points

- **Decided: the project is developed and tested on a laptop.**
  (Ken, 2026-12-23)
  Reason: the Buzz workspace and its agent run on that machine, and
  others may contribute.  The development environment there is a
  virtual machine, so it has no `/dev/kvm`.
  Considered and not chosen: a separate server with hardware
  virtualization, which could run the accelerated emulator.  The
  workspace is not there, and a watch that is with the developer is
  harder to reach from it.

- **Decided: tests that need the running app use a real watch over
  `adb`.**  (Follows from the point above.)
  The supported emulator is not available in that environment.
  Wi-Fi debugging works from the virtual machine.  The address and
  port that the watch shows are typed: `adb pair` with the code, then
  `adb connect` to the address and port shown under "Wireless
  debugging".  Tested on 2026-12-25.

- **Decided: the watch is debugged over Wi-Fi, not over its charging
  cable.**  (Ken, 2026-12-25)
  The test watch's charging cable carries data, and `adb` lists the
  watch.  But a watch with a screen lock locks again in its cradle,
  so the watch's question whether to allow debugging from the
  computer could not be answered there.  Over Wi-Fi the watch is on
  the wrist and stays unlocked.  The screen lock stays on.

- **Open: the emulator without acceleration.**
  Not tried.  It may be too slow to use, or may not start a Wear OS
  image at all.
  Proposed: try it once and record the result here.  Do not make any
  build or test step depend on it.
  A contributor whose own machine has `/dev/kvm`, and is not itself a
  virtual machine, can use the accelerated emulator.

- **Decided, as built: the unit tests draw the screens on the build
  machine.**  (Committed by Ken, 2026-12-26)
  Robolectric runs the app's drawing code, and Roborazzi writes the
  pictures to `watch/app/build/outputs/roborazzi/`.  So a contributor
  without a watch, and an agent, can see each screen.  The tool of
  source 10 is not used.

- **Decided: the first test watch is a Pixel Watch 3 with Wear OS
  7.1.**  (Ken, 2026-12-25)
  The app is compiled against that version's API level, 37.2.  Its
  lowest supported version is Wear OS 3 (API level 30).  It has run
  only on the test watch.  The requirements discussion notes that
  nobody else has reported having an Android watch.

- **Decided, as built: the build setup.**  (Committed by Ken,
  2026-12-25 and 2026-12-26)
  The server builds with Cargo.  The watch app builds with the Gradle
  wrapper, a JDK of version 17 or newer and the Android SDK.  The
  commands are in `AGENTS.md` and in the README of each program.  The
  builds and the unit tests need neither an emulator nor a watch.
  The server's tests need no network.  The watch app's tests send no
  request to a departsync server; their first run downloads the copy
  of Android that Robolectric uses.

## 3. The server

`server/README.md` describes the server's calls and settings.  This
section holds the decisions behind them.

### Facts

- A transit agency's live feed holds every trip of the agency.  In
  December 2026 the feeds that 511.org publishes had about 40 kB for
  BART and about 300 kB for AC Transit by day.
- BART's feed lists a train from about 40 minutes before the train
  starts its run.  At the first station of a line the feed therefore
  holds about 40 minutes of trains, and more at each later station.
  AC Transit's feed holds every predicted arrival of the next 59
  minutes, also for buses that have not started.  (Feeds fetched on
  2026-12-24, by night and by day.)
- Google's Routes API names a stop by its name and position and a
  line by its name.  It gives no stop id.  The live feed names stops
  and lines by ids.  The agency's timetable (GTFS) holds the names,
  the positions and the ids.
- A walking request to a station gives the walk on the streets only.
  A request for a way by public transit has a step for the station's
  entrance, with the time from the entrance to the platform.

### Points

- **Decided: one server program gives the watch the departures and
  the setup.**  (Ken, 2026-12-25)
  It is in this repository, in `server/`.  The proxy also runs a
  service that answers for one stop on one rail line of another
  agency.  That service is not changed and not used.

- **Decided: the server is written in Rust.**  (Ken, 2026-12-25)

- **Decided: the departures come from the live feed alone.**  (Ken,
  2026-12-24, for BART.  The buses are built the same way.)
  The departures call uses no timetable and matches no timetable to
  the feed.  The dial can therefore show less than its hour near the
  start of a line.  Ken: about 40 minutes of trains at the first
  station of a BART line is enough for the first version.
  As built, the server fetches the feed through the proxy on each
  request and keeps no copy.  The proxy's cache of 30 seconds bounds
  the requests to the feed provider.
  The times and the lines of the answer come from the feed.  Since
  2026-12-27 the server adds the colour that it keeps for each line;
  see the point on a line's colour.

- **Decided: the server runs behind the proxy, with HTTPS.**  (Ken,
  2026-12-26)
  The proxy's web server adds HTTPS and passes the requests on.  The
  app allows plain HTTP only to the watch itself.  [11]

- **Decided: an access token limits who may use the server, with one
  token for now.**  (Ken, 2026-12-26)
  The app sends the token with each request, and the server answers
  with status 401 without it.  Reason: each walk request and each
  setup request counts against the quota of the server's Google key.
  A token for each watch can come with a second watch.
  The token is fixed when the app is built, and the built app holds
  it as text.  So a build is for the builder's own watch.

- **Decided: the user's walking time comes from a walking route that
  is looked up each time the dial opens.**  (Ken, 2026-12-26)
  As built, that is each time the dial comes to the screen, also
  when it comes back from the watch face or from another app.
  The server asks Google's Routes API for the route from the watch's
  position to the target's entrance.  For the rest of the walk the
  watch scales its straight line to the entrance by the answer.
  Until the answer comes, and when the request fails, the dial counts
  1 second for each metre and draws the user's box as an outline.
  It replaces the first form, a straight line at a fixed factor and
  walking speed (Ken, 2026-12-24: something simple first).
  Not chosen: a number that the setup saves with the target.  It does
  not fit a walk that starts at another place.

- **Decided: a route request carries the precise position.**  (Ken,
  2026-12-26)
  A rounded position can lie across a road that has no crossing
  nearby, which gives another route.  Ken accepts that the precise
  position goes to the routing service.

- **Decided: the user's time includes the time from a station's
  entrance to the platform.**  (Ken, 2026-12-24)
  The setup takes the entrance and the seconds from the routing
  answer's entrance step and saves them with the target.

- **Decided: a line's colour comes from Google's routing answers,
  and the server keeps it.**  (Ken, 2026-12-25 for the source,
  2026-12-27 for the server's file)
  The live feed carries no colour.  Google names a line's colour only
  in an answer that rides the line.  AC Transit's timetable has 8
  colours for its 123 lines.  So a line that an answer did not ride
  had another colour than in a setup whose answer rode it.
  The server keeps the colour of each line that an answer rides, in
  a file.  The newest colour takes the place of the kept one.  Ken:
  the file has to follow a colour that Google changes.  A line of a
  new target gets the kept colour.  Without one it gets the
  timetable's colour, and grey without that.
  As built, a colour close to black is passed over, because the dial
  draws on black.

- **Decided: the dial takes a line's colour from the server with each
  departure, and the chooser keeps the colours of the setup.**  (Ken,
  2026-12-27)
  The server sends the kept colour with each departure.  So the dial
  follows a colour that changed after the target was set up.
  Without one the dial uses the colour that is saved with the
  target.
  The chooser draws each target's lines in the saved colours.  Ken:
  without reading glasses the colours tell him which target it is.
  Not chosen: plain boxes in the chooser and no colour saved on the
  watch.
  A saved colour is not updated for now.  Ken: removing a target and
  setting it up again gives the new colours, and that is good enough.

- **Open: what Google's terms allow the app and the server to keep.**
  The server's file keeps the lines' colours from Google's answers.
  A target keeps a colour for each line, the entrance's position and
  the seconds to the platform from the routing answer, and the
  destination's name from the place search.

- **Decided: the server takes the agencies' timetables through the
  proxy.**  (Ken, 2026-12-27)
  The setup needs a timetable to find the feed's ids for the stops
  and lines that Google names.  Not chosen: timetable files that
  someone puts in a directory.  Ken: such files go out of date and
  nobody notices.  The server fetches each timetable when it starts
  and once a day, and compares its copy with the live feed.

- **Decided: a new target gets its lines from the timetable.**  (Ken,
  2026-12-27)
  Google's answer holds a few ways, those that are best at the minute
  of the setup, and it names one stop for each line.  A target with
  the lines of the answer alone lacked a line that did not leave
  soon.  A target now holds every line of the timetable that takes
  riders on at its stop and sets them down within 300 m of a place
  where one of Google's rides ends.  Not chosen: only the lines that
  Google names.
  As built, a way is left out when the walk at its end is more than
  7 minutes longer than the shortest such walk among the ways.
  A target that is saved on the watch keeps its lines until it is
  set up again.

- **Decided: two saved feeds are in the repository as test data.**
  (Ken, 2026-12-25)
  One trip-update feed of BART and one of AC Transit, as 511.org
  published them, with the credit beside them.

- **Decided: the watch app's id is under the company's name.**  (Ken,
  2026-12-25)
  It is `com.bonsai.departsync`.  The spelling was chosen in the
  build.

- **Open: what is needed before other people use the app.**
  Not discussed.  Named by Ken's development agent on 2026-12-27: an
  install that does not need the build machine, and an access token
  for each watch.  The README at the top of the repository states
  what the app sends.

## Sources

Sources 1 to 10 read on 2026-12-23, source 11 on 2026-12-24, sources
12 to 14 on 2026-12-25.

1. [Detect location on Wear OS](https://developer.android.com/training/articles/wear-location-detection)
2. [Network access and sync on Wear OS](https://developer.android.com/training/wearables/data/network-access)
3. [Wearable Data Layer API](https://developer.android.com/training/wearables/data/data-layer)
4. [Standalone and non-standalone Wear OS apps](https://developer.android.com/training/wearables/apps/standalone-apps)
5. [Configure hardware acceleration for the Android Emulator](https://developer.android.com/studio/run/emulator-acceleration)
6. [Start the emulator from the command line](https://developer.android.com/studio/run/emulator-commandline)
7. [Test on the Wear OS emulator](https://developer.android.com/training/wearables/get-started/emulator)
8. [Debug Wear OS over Wi-Fi](https://developer.android.com/training/wearables/get-started/debug-wifi)
9. [Debug a Wear OS app](https://developer.android.com/training/wearables/get-started/debugging)
10. [Compose Preview Screenshot Testing](https://developer.android.com/studio/preview/compose-screenshot-testing)
11. [Network security configuration](https://developer.android.com/privacy-and-security/security-config)
12. [Always-on apps and system ambient mode](https://developer.android.com/training/wearables/always-on)
13. [Display ongoing activities](https://developer.android.com/training/wearables/notifications/ongoing-activity)
14. [Tiles](https://developer.android.com/training/wearables/tiles)
