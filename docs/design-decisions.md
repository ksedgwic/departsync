# Design decisions

Five questions about how departsync is built: whether the watch app
needs a phone app, where the project is developed and tested, how
the server part is built, how the dial and the chooser show a stop
and its departures, and what the setup says to a new user.  State of
2026-12-31.  Section 3 also has Ken's decisions of 2027-01-02 about
a direction in place of a destination.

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
  built; `watch/README.md` describes it.  Section 4 has what Ken
  changed after his first days of use.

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
  than the watch's position; a saved target can be renamed.  The
  start place was first a button that read "Current location".  Since
  2026-12-31 the setup opens with the departure point; see section 5.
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
- A timetable can name a station for a stop, as the stop's parent
  station.  BART's and Caltrain's timetables name one for each
  platform that a trip calls at.  The San Francisco Bay Ferry's
  names one for the three gates of the Ferry Building.  The
  timetables of AC Transit, Muni, SamTrans and the Golden Gate Ferry
  name none.  (Timetables fetched on 2026-12-29.)
- The timetables that 511.org publishes name a direction for each
  trip.  A file `directions.txt`, which GTFS does not have, holds a
  word for each line and `direction_id`.  BART and Caltrain call
  their trains `North` and `South`, and BART some trips of one line
  `Outbound`.  The other agencies also use `East`, `West`,
  `Inbound`, `Outbound` and `Clockwise`.  In all seven timetables
  every trip has a word.  (Timetables fetched on 2026-12-29.)
- BART's word belongs to the line, not to the way in which a train
  leaves a station.  At 11 of BART's 50 stations, from Lake Merritt
  to Milpitas, the trains of one word leave from two platforms in
  opposite ways.  At Caltrain each platform has the trains of one
  word.
- At a bus stop the word does not tell the way.  At AC Transit's
  stop Broadway & 19th St in Oakland seven lines leave toward the
  south-west, and the file calls them `South`, `North`, `East` and
  `West`.  A bus stop is one side of a street: at more than nine
  stops in ten of AC Transit, Muni and SamTrans all buses leave
  within 45 degrees of each other.
- The departures call takes stops and lines, and no destination.
  The watch app sends the user's words as the destination of a
  setup, and it uses a target's destination as a name only.
- The routing service's time from a station's entrance to the
  platform was 89 to 137 seconds at seven BART stations and 97
  seconds at San Francisco's Caltrain station, in the setups made up
  to 2027-01-02.
- A feed lists a trip's call at its last stop, where the vehicle
  arrives and takes nobody on.  At a ferry terminal the feed held a
  line's departures and its arrivals under one stop and one line.
  (Feeds fetched on 2026-12-29.)
- The Golden Gate Ferry's feed at 511.org was empty in two samples,
  on 2026-12-24 and on 2026-12-29.  On the second day its timetable
  had 60 trips.  SamTrans's feed of 2026-12-29 held 40 of the 99
  trips that started within the hour.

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
  see the point on a line's colour.  Since 2026-12-29 the call asks
  the timetable where a trip ends; see the point on a trip's last
  stop.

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

- **Decided: a line with a picture in Google's answer takes the
  picture's colour.**  (Ken, 2026-12-30)
  A line's colour is the colour of Google's picture when the routing
  answer names one, else the answer's colour for the line, else the
  timetable's, else grey.
  Google's answers have the same red for Muni's lines J and M and
  nearly the same for the N.  Google Maps draws the N in dark blue.
  That is the colour of the picture that the answer names for the
  line: a sign with the line's letter.
  For 186 lines of seven agencies the answer's colour, the picture's
  colour and the timetable's colour were compared.  The answers named
  a picture for five lines, all of Muni: F, J, L, M and N.  Ken liked
  Google's colours better than the timetables' throughout.  Google's
  answers had 44 colours for 69 lines of AC Transit, and the
  timetable has 6 for them.
  The picture's blue for the N is dark on the dial's black.  Ken
  tries it on the watch.
  As built, the server fetches the picture, takes the most common
  colour of its pixels that are neither transparent nor white, and
  keeps that colour as it keeps the others.  When the picture cannot
  be read, the line keeps the colour that the server has, and the
  answer's own colour is not taken.

- **Decided: the dial takes a line's colour from the server with each
  departure, and the chooser draws the colours that are saved with
  the target.**  (Ken, 2026-12-27)
  The server sends the kept colour with each departure.  So the dial
  follows a colour that changed after the target was set up.
  Without one the dial uses the colour that is saved with the
  target.
  The chooser draws each target's lines in the saved colours.  Ken:
  without reading glasses the colours tell him which target it is.
  Not chosen: plain boxes in the chooser and no colour saved on the
  watch.

- **Decided: the app saves a colour that the departures bring, so
  the chooser follows the server too.**  (Ken, 2026-12-30)
  Until then a saved colour was not updated, and only a new setup of
  the target replaced it.  After the rule for the pictures' colours
  the chooser would have kept the old colour of Muni's N for every
  target that was set up before.  Ken: a colour that is fixed later
  then reaches the targets that are already on the watch.
  As built, a colour that comes with a dial's departures and differs
  from the saved one is saved with every saved target of that agency
  that holds the line.  A target keeps its colours while no open
  dial has had a departure of its lines, and so does a target of the
  build.

- **Decided: the server keeps Google's line colours for now.**  (Ken,
  2026-12-28)
  Google's terms were not read for it.  Ken: if keeping the colours
  turns out to be a problem, it is changed then.

- **Open: what Google's terms allow a target to keep.**
  A target on the watch keeps a colour for each line, the entrance's
  position and the seconds to the platform from the routing answer,
  and the destination's name from the place search.  The terms were
  not read for it.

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
  Google names.  The rides that count are those of the target's own
  agency, by the decision of 2026-12-30.
  As built, a way is left out when the walk at its end is more than
  7 minutes longer than the shortest such walk among the ways.
  A target that is saved on the watch keeps its lines until it is
  set up again.

- **Decided: Muni, Caltrain and SamTrans are added with the setup as
  it is.**  (Ken, 2026-12-29)
  Ken's leaning: the setup as it is, without a language model, works
  well and is taken as far as it goes.  The three agencies need no
  change of the code.  Each is an entry in the server's list of
  agencies and a logo file.  The ferries come after them.
  Open under it: the departures where a feed has no live times, as
  for the Golden Gate Ferry and for part of SamTrans's buses.  The
  timetable's times would be new in the departures call.

- **Decided: a target holds every platform or gate of its station
  that serves the destination.**  (Ken, 2026-12-29)
  Ken: going south from MacArthur, the trains of two platforms serve
  his ride, and the gates of a ferry terminal are the same case.
  Before, the setup made a target for each stop that one of Google's
  rides started at.  A ride from MacArthur to San Francisco then had
  two targets with one name, each with the trains of one platform.
  A station is the stops with one parent station in the agency's
  timetable.  The setup makes one target for a station.  It holds
  each stop of the station from which a line goes on to the
  destination, so the platform of the other direction is not in it.
  The departures call takes several stops, and the dial shows their
  departures in one list.
  As built: a target with several stops has the station's name.  It
  has one entrance and one time to the platform, those of the first
  of Google's ways.  The departures call keeps each line that is
  asked for at each stop that is asked for.  In the timetables of
  BART, Caltrain and the San Francisco Bay Ferry no station's target
  then lists a departure in another direction (checked on
  2026-12-29).  A target that is saved on the watch keeps its one
  stop until it is set up again.
  Open under it: whether the dial says which platform or gate a
  departure leaves from.

- **Decided: a trip's call at its last stop is no departure.**  (Ken,
  2026-12-29)
  The departures call listed such a call: a boat that arrives at its
  terminal, a train at the end of its line.  The server leaves the
  entry out when the agency's timetable says that the trip ends at
  that stop.
  As built: the timetable decides, not the feed.  An entry stays when
  the timetable does not hold its trip.  Some trips call at their
  last stop earlier too, such as a trip round a loop.  For them the
  feed's number of the call tells the two calls apart, and an entry
  without a number stays.

- **Decided: a station's target takes the place of a saved target
  for one of its platforms.**  (Ken, 2026-12-29)
  The app's list holds a destination once for a stop.  Two targets of
  one agency with the same destination name and a stop in common are
  one entry, and a target that is set up takes the place of a saved
  one that is the same entry.  Ken: replace for now, until it is
  known why that is bad.
  Not chosen: one entry only for targets with the same stops.  The
  station and its platform would then be two buttons with one name.

- **Decided: the bays of a bus terminal are one station.**  (Ken,
  2026-12-29)
  Ken: the user should have both the limited and the express bus,
  because the express is the better one when it runs.  AC Transit's
  lines NL and NX leave the Salesforce Transit Center in San
  Francisco from two bays, and its timetable names no station for
  them.  The setup made a target for the bay of the line that
  Google's way rode, and the other line was not in it.
  As built: stops without a parent station are one station when
  their names end in `Bay` or `Gate` and a number or a letter, are
  the same before that, and lie within 500 m of the first of them.
  A stop there with the terminal's name alone is a part of it.  The
  timetables of AC Transit, Muni, SamTrans and the Golden Gate Ferry
  have eleven such terminals (checked on 2026-12-29).  At three of
  them a line leaves one bay toward a destination and another bay in
  the other direction.  A target with both bays would list both
  directions, so the setup leaves such a bay out of the target.  The
  bay is a target of its own when one of Google's ways starts at it.
  Open under it: terminals whose bays all have one name, such as AC
  Transit's eleven stops named `Hayward BART`, and names with another
  word, such as `Daly City BART Stop A2`.  Equal names alone do not
  tell a terminal from the two bus stops of a street corner.

- **Decided: a target counts the ends of its own agency's rides
  only.**  (Ken, 2026-12-30)
  A target takes each line that goes on to a place where one of
  Google's rides ends.  The setup counted the rides of every agency.
  A setup from the Oakland ferry terminal to San Francisco then gave
  a BART target at 12th Street with the trains of both directions.
  One of Google's ways started with a bus that the user leaves at
  19th Street, and the trains toward the north reach that station
  from 12th Street.  A target now counts the places where the rides
  of its own agency end.
  As built: the rides of the agency's other stops count as before,
  so a line of one street is in the targets of both neighbouring
  stops.  A target that is saved on the watch keeps its lines until
  it is set up again.

- **Decided: the word of a direction is a destination of its own.**
  (Ken, 2027-01-02)
  Ken: at a station he wants every train of one direction in a
  single view, "because that's how people in the area think of a
  station".  His cases: the southbound Caltrain trains at San
  Francisco, and the southbound trains at 19th Street Oakland, which
  go to San Francisco and to San Jose.
  Before, a user named a destination that every such train calls at.
  From San Francisco's Caltrain station that is 22nd Street: all 123
  southbound trips that start at San Francisco call there.  Ken
  called that a workaround: the user has to find such a station
  first.
  The setup call now takes the word of a direction in place of a
  destination, and the timetables say which trains go that way.  It
  is built for BART and Caltrain first.  The watch app is unchanged.
  As built: the words are north, south, east, west, inbound and
  outbound, alone or with "bound" after them.  Any longer text names
  a place, so "South San Francisco" is still searched for.  A train
  is a trip of a subway or railway line.  Of each agency the setup
  takes the station nearest to the start, within 2 km.  So "South"
  at San Francisco's Caltrain station also offers the BART station
  at Powell Street.  The station's platforms with trains of the word
  are one target.  Its name is the word, and the dial reads "to
  South".
  As built: at the eleven BART stations from Lake Merritt to
  Milpitas a direction gives two targets, one for each platform.
  Platforms are one target only when their trains leave within 90
  degrees of each other, measured to each train's next station.
  Ken's development agent proposed it on 2027-01-02.
  Open under it: the view for buses.  Ken asked whether a bus stop
  can have the same view, and was not sure which view he wants
  (2027-01-02).  The timetable's word does not work there; see the
  facts.  The stop itself gives the direction, so such a trip would
  hold every line of one stop.  Buses, trams and ferries keep a
  destination for now.

- **Decided: a target for a direction takes its entrance from the
  routing service.**  (Ken, 2027-01-02)
  With the timetables alone such a target had no entrance.  Its walk
  ended at the platform's position, and the time from the entrance
  to the platform was 0.  Ken asked whether the walk is counted as
  for other trips.  Of the time from the entrance to the platform he
  said: "I think it's sometimes significant, yes?"  The facts have
  its size.
  The setup call now asks the routing service for the ways from the
  start to the last stop of one of the target's trains.  The ride
  that starts on one of the target's platforms gives the target its
  entrance, the time from there to the platform and the walk from
  the start.
  That last stop selects no trains.  Ken: "South" at 19th Street is
  to be all southbound trains.  The target's platforms and lines
  come from the timetable, as before.  Ken, when he saw that the
  request serves the walk alone: "that is great".
  As built: of the last stops of the target's trains the setup asks
  for the one farthest from the platform.  It asks at the two times
  of a setup, so a direction costs two routing requests for each of
  its targets.  When a request fails, the setup fails.  A ride from
  another platform of the station does not count.  A target whose
  ways all begin with another ride, such as a bus to a station far
  from the start, has no entrance.
  Checked on 2027-01-02 on the installed server: "South" at 19th
  Street Oakland gave one target with the platform of the southbound
  trains, the Orange, Red and Yellow lines, an entrance, and 109
  seconds from there to the platform.

- **Decided: the agencies' logos are files on the server.**  (Ken,
  2026-12-28)
  The watch shows a stop with the logo of its agency; see section 4.
  The server has one file for each agency, named by the agency's
  code at the feed provider, in a directory that a setting names.
  The watch asks the server for the logo of a target's agency.  The
  app holds no logo, so a logo for another agency needs no new
  version of the app.
  Not chosen: the icons that Google's routing answers name.  Of the
  two agencies only BART has one of its own there, at 30 pixels.
  As built: the logo files are not in this repository.  The watch
  keeps a logo for a day.  A logo file that the server cannot use
  stops the server's start.
  Open under it: the agencies' terms for the use of their logos were
  not read.  Ken: there may be a trademark question, and he does not
  expect a problem at the project's present size.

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
  Named on 2026-12-28: what Google's terms allow a target to keep.

## 4. The dial and the chooser

`watch/README.md` describes the two screens.  This section holds the
decisions that Ken made on 2026-12-28 and 2026-12-29, after his first
days of use.

### Facts

- The list of the Wear OS Compose library draws a row smaller and
  dimmer near the top and the bottom of the screen, each row by
  itself.
- The tests draw the screens for a round screen 192 dp across.  Near
  the top and the bottom such a screen is narrower than a row of the
  list, and it cuts the row's ends off.
- The logos of BART and AC Transit are made for a light ground.
  Parts of them are black or nearly black.
- Google's routing answers name an icon for a line's agency.  For
  BART it is a picture of BART's sign, 30 pixels on a side.  For AC
  Transit it is a picture of a bus that stands for any bus agency.
  (Answers and icons looked at on 2026-12-28.)

### Points

- **Decided: departures that leave close together share the line.**
  (Ken, 2026-12-28)
  Before, each departure was a square on the line, and the squares
  of departures less than about two minutes apart lay on each other.
  Ken's picture for it is a Venn diagram.  The part of the line that
  one departure has alone is in its line's colour.  A part that two
  share is divided between them by a radius of the dial.  Departures
  at the same time are in the order of their lines' names and get
  equal shares.
  Two drawings were compared: upright squares cut along those
  borders, and marks that are pieces of the ring.  Ken chose the
  pieces of the ring.  Every share then has the same form.
  As built: marks that would overlap, or nearly touch, form a group.
  The border between two neighbours is in the middle of their
  overlap.  Each departure keeps at least a third of a mark.  A
  line's name is written in its share only where it fits.
  Ken: no limit on the length of a group for now.  Trains that
  follow each other closely for a long time form one long group.

- **Decided: a group shows one time, that of its earliest
  departure.**  (Ken, 2026-12-28)
  The other departures of the group leave soon after it, and the
  dial has less text.
  Ken's reasons, from use: he keeps his own mark at the front edge of
  the train that he wants, which leaves a minute or two to spare.
  That works also when an earlier train of the group is ahead.  The
  time at a later train tells him how long he has before he must
  leave.
  Not chosen: the time of the first departure of the group that the
  user can still reach.

- **Decided: a time that would end on the centre text is left out,
  and the time of the first departure that the user can reach is
  placed first.**  (Ken, 2026-12-28)
  A time is written beside its mark, or further along the line, or
  nearer the centre.  Before, a time that found no free place ended
  on the centre text.  Now it is not written, and its mark stays.
  The times are placed one after the other, so the one that is
  placed first has the most free places.
  Not chosen: no move toward the centre at all.  With random
  timetables that left a time out about three to ten times as often
  (5000 scenes for each of four sets of lines, with text widths
  wider than the watch's font).
  Not decided: more distance between a time and the centre text.
  Since 2026-12-31 no time is left out: see "every departure shows
  its time" below.  The time of the first departure that the user
  can reach is still placed first.

- **Decided: the user's box has a walking figure above the time.**
  (Ken, 2026-12-31)
  The figure says that the box is the user, walking.  First it stood
  before the time.  The box was then wider, and with the user 12 to
  18 minutes from the stop it lay on a wide stop name in the centre.
  Ken's way: the figure above the time, in a higher and narrower box.
  As built: the box is 54 of the dial's 400 units high, which is 26
  dp on a screen of 192 dp, and the figure is 24 units high.  The box
  has 5 units beside the time on each side; before it had 8.  Three
  sizes were drawn, and this is the middle one.  Ken did not name a
  size: he approved pictures that use this one.
  The figure's outline is the icon "directions walk" of Google's
  Material Icons.

- **Decided: every departure shows its time, as close to its mark as
  possible, and a time does not pass the user's box.**  (Ken,
  2026-12-31)
  Ken's reasons, from a walk to a train: when the user's box and a
  departure are close, their places on the line say enough, and the
  place of the time matters little.  The times matter for departures
  10 or 20 minutes off.  So a time may stand some way from its mark,
  but it is shown.  A negative time stands before the user's box and
  a positive one after it.
  As built: a time with no room at its mark takes the free place
  where it comes nearest to the mark.  It looks along the line, up
  to 4 minutes to either side, then toward the centre, then anywhere
  on its side of the box.  For a departure before the user that side
  ends with the gap after the top.  Before, a time tried the side
  away from the user first and took the first free place.
  In 93 dials (three sets of departures, the user 0 to 30 minutes
  from the stop) the rule before left out 8 of 496 times with the
  higher box.  This rule leaves out none.
  A time with no free place lies on the centre's rows, on a black
  ground: 3 of 7067 times in 2000 random scenes.

- **Decided: the user's box and the times may cover the centre a
  little.**  (Ken, 2026-12-31)
  The centre has the logo, the stop and the destination.  Ken: most
  of the time it is in view, and it is no problem when something
  covers it a little while the user is close to a departure.
  As built: the higher box covers the edge of a wide stop name with
  the user 18 and 19 minutes from the stop.  With text wider than the
  watch's font it covers a corner of the widest logo's plate at about
  54 minutes.

- **Decided: a line's name is white on a dark colour.**  (Ken,
  2026-12-28)
  A black name was hard to read on a dark colour, such as the purple
  of AC Transit's 72M.  The rule holds in the dial and in the
  chooser.
  As built, the name is white when white has more contrast with the
  colour than black has, by the relative luminance of WCAG 2.

- **Decided: a stop is shown with the logo of its agency.**  (Ken,
  2026-12-28)
  Ken's proposal is a graphic identity for a station or stop: the
  agency's logo with the stop's name, above the stop's targets in the
  chooser and in the centre of the dial.  His reasons: in the chooser
  the stop's name was very small, and nothing showed that the targets
  under it are of one kind, BART or AC Transit.  The setup's answer
  shows a stop the same way.
  The logo is on a white plate, because the logos are made for a
  light ground.
  As built: in the dial the logo stands in the place of the word for
  the kind of transit, and a stop of an agency without a logo keeps
  the word.  The stop's name in the chooser is white and a size
  larger than before.  The chooser lists two agencies' stops of one
  name apart.
  Open under it: Ken's first point about the dial's centre, the sizes
  and the line breaks of the stop's name there, was not looked at
  apart from the logo.

- **Decided: a border goes around a stop and its targets.**  (Ken,
  2026-12-28)
  In the chooser and in the setup's answer.  With it the rows of one
  stop read as one group.  Ken asked for a more pronounced line than
  the first drawing's.  Of four forms he chose a line 2 dp wide in
  light grey.
  Ken: the line has no steps, and its corners may leave the round
  screen before the rows do, as other things in a list do.
  As built: the border is one line for each stop, drawn under the
  rows from the places that the list reports.  Its corners have a
  radius of 20 dp.
  Open under it: Android stretches a list's rows a little when the
  list is pulled past its end.  Whether the border stays behind then
  was not looked at on a watch.

- **Decided: the rows of a list with stops keep their size, and the
  round screen cuts them.**  (Ken, 2026-12-29)
  The list drew a row smaller near the top and the bottom of the
  screen.  Inside a border of one width, a stop's name and logo then
  changed their size and their place as the list moved.  Ken, after
  using it: that is not needed, and a good layout at the full width
  that the edge of the screen cuts is better.
  As built: the rows are still dimmed near the edge.  The rule holds
  in the chooser and in the setup's answer.
  Open under it: the other lists of the setup and the edit screen
  still draw their rows smaller near the edge.

- **Decided: a logo is above a stop's name that has no room beside
  it.**  (Ken, 2026-12-29)
  AC Transit's logo is wide.  A name beside it went on in a second
  row, and the logo and the name stood left of the middle.  Now the
  logo is in the middle on a row of its own, and the name is in the
  middle under it.  A logo and a name that have room in one row stay
  in one row, as for BART.

- **Decided: the chooser writes "to" between a stop's name and its
  targets.**  (Ken, 2026-12-29)
  The word is on a row of its own.  The list then reads as the stop,
  "to" and the destinations.  Ken: that is much easier to read.
  As built: the word is written once for each stop, in grey and
  smaller than the name.  The setup's answer has no such word,
  because its buttons show the kind of transit.

- **Decided, as built: how the chooser opens.**  (Committed by Ken,
  2026-12-29)
  The chooser opens with the first button of the first stop in the
  middle of the screen, and the stop's name and "to" above it.  With
  one or two targets all of that stop is on the screen.
  A stop's name, "to" and three buttons are about 180 dp high.  A
  round screen 192 dp across does not show that whole.  With three
  or more targets at the first stop the list opens 6 dp further up.
  It shows the name, the first two buttons and the destination of
  the third.
  Not chosen: all three buttons whole and the name cut at the top.
  Since 2026-12-31 a button "Add trip" is above the first stop
  (section 5).  The chooser opens as before, and that button then
  shows at the top edge of the screen.

- **Decided: the chooser and the setup's answer show how far each
  stop is.**  (Ken, 2026-12-31)
  Ken: the distance makes the chooser easier to read.  In the
  setup's answer it helps to tell the places apart, and it shows a
  stop that is not the one the user meant: one that is 3 miles away.
  A way of up to about 30 minutes on foot is shown as its walking
  time, with the dial's walking figure.  A longer way is shown in
  miles, which says that the user does not walk there.  Ken: the
  limit need not be exact.
  As built: the limit is 30 minutes.  The time is in whole minutes,
  at least 1.  The miles have one decimal below 10 miles.
  Open under it: kilometres where the watch's region uses them.

- **Decided: the distance is the first row inside a stop's border,
  above the name.**  (Ken, 2026-12-31)
  It says how far the stop is, not how far a trip is.  A first
  drawing had it under the name.  Ken: before the name its meaning
  is much clearer, and that is worth the higher header for now.
  As built: the row is white and smaller than the name.  When the
  chooser opens, less of the upper "Add trip" button shows.

- **Decided: the chooser counts the distance from the watch's
  position.**  (Ken, 2026-12-31)
  As built: it is the position that the chooser's order was made
  for.  The time is the dial's rough time: a second for each metre
  of straight line to the entrance, and the time from the entrance
  to the platform.  The miles are those of the straight line.  The
  chooser asks for no walking route, which would be a request to
  the routing service for each stop.  Without a position the
  chooser shows no distance.  With one trip in all the app reads no
  position for the chooser, and the list has none.

## 5. The setup as a new user sees it

`watch/README.md` describes the setup's screens.  This section holds
the decisions that Ken made on 2026-12-30 and 2026-12-31 about their
words and their order.  Ken, after some days of use: the setup works
well, but the user has to know what each of its fields means.

### Facts

- A setup has three places: the place that the user walks from, the
  station, stop or dock that the ride leaves from, and the ride's
  destination.
- Before, the setup's first screen had two buttons.  The button under
  "From" read "Current location" until the user named another place.
  The button under "To" read "Where to?".  "From" stood for two of
  the three places.  A user who knew the station named it there, and
  a user who did not named the place that the walk starts at.
- The server's setup call takes one start place, as words.  It makes
  no difference between a station and another place.
- The destination gives the direction and selects the lines.  It need
  not be where the user gets off: the app does nothing with the end
  of the ride.  It is also the name of the saved target until the
  user renames it.
- The setup reads the watch's position before it asks the server,
  also with a start place that the user named.
- The speech recognizer is another app's screen and covers the
  setup's screen.  The app gives it the question as a prompt text.
  On Ken's watch the question was on the screen for a moment only,
  before the recognizer covered it (2026-12-31).
- The tests draw a round screen 192 dp across.  On a button there,
  "Walk from another place" is cut off after "another p".

### Points

- **Decided: the screens call a target a trip.**  (Ken, 2026-12-30)
  The chooser's button for a new one reads "Add trip".  Before, it
  read "New target".  Ken: a new user does not know what a target
  is.  His picture of the chooser is a list of stations or stops,
  each with a list of trips.
  Ken's other ideas for the name included departure, plan, schedule
  and commute.
  As built: only the texts on the screens changed.  The code, the
  saved file, the server's calls, the READMEs and this file keep
  "target".

- **Decided: the place that a trip leaves from is the departure
  point.**  (Ken, 2026-12-30)
  It is a station, a bus stop or a ferry dock.  The chooser does not
  show the words.  Ken: the arrangement there is enough.  The setup
  uses them.
  Not chosen: "stop".  Ken: a station that the user departs from
  does not seem like a stop.  For a later destination a stop would
  be fine.
  As built: the code, the READMEs and this file still say "stop" for
  the place.

- **Decided: the setup opens with the departure point, and the user
  says how it is found.**  (Ken, 2026-12-30)
  The first screen has the title "Departure point" and three
  buttons, one for each case: the user knows the station, stop or
  dock; the user walks from where the watch is; the user walks from
  another place.
  Ken's reasons: the two meanings of "From" were the main confusion.
  A button "Current location" that takes another place when it is
  tapped is fast for a user who knows it, and not what a new user
  expects.  Two places on one screen work only for a user who knows
  the setup.  The words should also say that the walk to the
  departure point is part of what the app does.
  As built: the buttons read "I know it", "Walk from here" and "Walk
  from elsewhere".  The first asks "Which station, stop or dock?",
  the third "Walk from where?".  Ken took these texts with the
  drawings of the screens (2026-12-31).
  As built: the server gets a departure point and another place the
  same way, as the start place.  The answer labels the place that the
  server found "Departure point" or "Walk from", by the button that
  the user tapped.  A line above the answer's buttons reads "Tap a
  trip to add it".  The screens have no other help text.
  As built: the spoken words "current location" no longer stand for
  the watch's position.  After "Ask again", and when the recognizer
  heard nothing, the first screen is back and the user chooses the
  start anew.
  Not chosen: "Near" as the label of the first place.

- **Decided: the question for the destination reads "Ride to
  where?".**  (Ken, 2026-12-31)
  Ken: "Where to?" could also mean the departure station.  The new
  words name the ride of the train, bus or ferry.
  As built: the question follows the answer about the start without
  a tap, and the answer screen labels the destination "Ride to".

- **Decided: the buttons keep the words "Walk from".**  (Ken,
  2026-12-31)
  Ken asked that the words do not rule out a user who drives to a
  ferry dock (2026-12-30).  "Walk from" rules it out.  A drive would
  later get buttons of its own.  It is not built.

- **Decided: "Add trip" is above the first stop of the chooser and
  after the last.**  (Ken, 2026-12-31)
  In a long list the one button at the end was far away.  Without a
  trip the chooser has one button.
  As built: with one trip both buttons are on the screen.  Where the
  first stop's logo is above its name, the words of the upper button
  are above the screen's edge until the user pulls the list down.

- **Decided: after a trip is added, the chooser has its usual order
  and its list is at the new trip.**  (Ken, 2026-12-31)
  Before, the new trip stood first until the app came back to the
  screen.  A trip that was set up for another place then moved
  further down.  Now the list has the order for the position that
  the setup read, with the nearest stop first, and it is scrolled to
  the new trip.  Ken: the setup's position is good enough for the
  order.
  As built: the new trip's dial opens first, as before.  A trip that
  the user sets up a second time leaves the list where it was.

- **Decided: the setup shows a question for two seconds before the
  recognizer opens.**  (Ken, 2026-12-31)
  Ken asked whether the question can be shown while the recognizer
  records.  It cannot: that screen is the recognizer's.  Ken: the
  wait is fine for now, and something better may come later.
  As built: the wait holds for each of the setup's three questions.
  A tap does not shorten it.  The question for a new name on the
  edit screen opens the recognizer at once.
  Open under it: a recording screen of the app's own, with the
  question on it.  The app would need the permission for the
  microphone, which it does not have, and a speech service that an
  app can use on its own screen.  Whether Ken's watch has one was
  not looked at.

- **Decided: the setup's answer lists the stops nearest first,
  counted from the place where the walk starts.**  (Ken, 2026-12-31)
  Before, the answer had the order of the routing service's ways.
  Ken asked for a ride from a park to a town centre.  The first stop
  of the answer was most of the way there on foot, and the bus stop
  in front of the park came second.
  As built: the server sorts the targets by the time on foot from
  the start of the ways to the ride.  Targets with the same time
  keep the routing service's order.

- **Decided: in the setup's answer the distance is counted from the
  place where the walk starts.**  (Ken, 2026-12-31)
  After "Walk from elsewhere" that is the place that the user named,
  and after "Walk from here" the watch's position.
  As built: the server gives each target the time and the length of
  the way on foot before the ride, from the routing service's
  answer.  The time has the way from the entrance to the platform
  in it, as the dial's time has.  A stop without them has no
  distance.  After "I know it" the ways start at the departure
  point, and the walk from there says nothing.  The answer then
  shows how far the stop is from the watch, counted as in the
  chooser.

- **Decided: a setup asks for the ways at two times, now and a
  weekday at noon.**  (Ken, 2026-12-31)
  Before, the server asked the routing service for the ways that
  leave at the time of the setup alone.  Ken set a trip up late in
  the evening, from a park to a town centre.  The answer lacked the
  bus that stops in front of the park, which runs by day only.  A
  trip is set up once and used on other days.
  As built: the server asks the routing service twice at the same
  time, for the ways that leave now and for those that leave at the
  next noon of a Monday to Friday, and makes the targets from both
  answers.  The noon is that of the zone of whole hours around the
  longitude of the start, because the server has no table of time
  zones.  The rule that leaves out a way with a long walk at its end
  compares the ways of one answer only.  When one of the two
  requests fails, the setup fails.
  Limits: a line that runs only in the peak hours, only at night or
  only on Saturday and Sunday is still missed by a setup at another
  time.  The noon can fall on a holiday with the timetable of a
  Sunday.  A setup makes two routing requests, not one.
  Set aside for later: stops from the timetable alone, without the
  routing service.  That answer would not depend on the time.  It
  finds only rides without a change, and it is the larger change.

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
