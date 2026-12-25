# Design decisions

Two questions about how departsync is built: whether the watch app
needs a phone app, and where the project is developed and tested.
State of 2026-12-24.

- Each point is marked **Decided** or **Open**.  A decided point
  names who decided it and when.  Dates are UTC.
- A line that starts "Proposed" is a suggestion from the agent
  session that prepared this file.  It is not a decision.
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
  feeds measured in November 2026: about 40 kB per fetch for a rail
  agency, about 180 kB for a bus agency.  At 4 kB per second they
  take about 10 and 45 seconds.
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
  The decisions about a phone app and about a server wait for it.

- **Open: whether there is a phone app at all.**
  Of the requirements above, only the choice of connections gains
  from a phone.  Location and network reach the watch without a
  phone app.  A phone app costs a second app, works with Android
  phones only, and adds a link that can be tested only with a paired
  phone and watch.
  Proposed: no phone app in the first version.

- **Open: how the user chooses the connections for a place.**
  Three options:
  1. On the watch.  It lists the stops near the current position and
     the user selects the ones wanted.  No phone app.
  2. On a web page, opened on a phone or a computer.  The watch
     fetches its settings from the server that serves the page.  No
     phone app.
  3. In a phone app that sends the settings to the watch.
  The requirements discussion also leaves open whether the user
  chooses at all, or the app picks from time and location.
  Proposed: option 1 first.  Option 2 if the watch screen proves too
  small.

- **Open: where the watch gets the departures.**
  Four options:
  1. The watch downloads the whole feeds.  Slow over Bluetooth, and
     each download costs battery.
  2. A phone app downloads them and passes the result to the watch.
     It has to run in the background, which Android restricts, and
     Google advises against this path.
  3. A server polls the feeds and answers the watch with the
     departures for the chosen stops only.  The watch asks while the
     timeline is on screen.
  4. The watch sends an agency's own request for one stop, where the
     agency has one.  No server.  Where the agency requires a key,
     the key is in the app package.
  With option 3 the API keys stay on the server, and the server's
  cache keeps the requests of several users from each going to the
  agency.  The same server could answer an app on another watch
  platform; Apple Watch support is an open question in the
  requirements discussion.
  Ken (2026-12-24): the simplest thing first.  He sees much to gain
  from the proxy he already runs for another project; see the next
  point.  This is a preference, not a decision.
  Set aside in the design discussion: Google's Routes API.  It plans
  a trip from A to B and has no request for the departures at one
  stop.
  Proposed: option 3.
  Proposed in the design discussion: option 4 for the first version,
  and a server once other people use the app.

- **Open: where the server part lives and who runs it.**
  A proxy that already fetches such feeds for another project exists.
  What it has: the trip-update feeds of the agencies of one regional
  feed provider, and a cache of 30 seconds.  It adds the provider's
  key to each request, so a client needs none.  It already fetches
  the two feeds measured above, so a watch causes few or no further
  requests to the provider.
  What it lacks: an answer per stop for those two agencies.  It runs
  a service that gives such answers for one rail line of another
  agency (SIRI stop monitoring, in JSON).  That service has not been
  tried with the feeds of other agencies.
  Needed as well before people other than the developers use it:
  HTTPS [11], and a limit on who may use it.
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
  Proposed in the design discussion as starting values: 60 seconds
  for the predictions, 5 seconds for the position.
  Open under it: the power use at that rate, measured on a real
  watch.

- **Open: whether departures show without opening the app.**
  A tile or a watch-face complication would show them at a glance.
  Either means work in the background, and possibly the permission
  for location in the background.  Not discussed yet.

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
  Wi-Fi debugging works with every current watch.  From a virtual
  machine behind NAT, `adb` is not expected to find the watch by
  itself; the address and port shown on the watch are typed.  Not
  tested yet.

- **Open: the emulator without acceleration.**
  Not tried.  It may be too slow to use, or may not start a Wear OS
  image at all.
  Proposed: try it once and record the result here.  Do not make any
  build or test step depend on it.
  A contributor whose own machine has `/dev/kvm`, and is not itself a
  virtual machine, can use the accelerated emulator.

- **Open: screenshot tests on the build machine.**
  They would let a contributor without a watch, and an agent, see
  what a screen looks like.  Not tried.  Which tool and which
  versions is part of the build setup below.

- **Open: which watches are used for testing.**
  The make, model and Wear OS version of the first test watch are not
  recorded yet.  They decide whether USB is available.  The
  requirements discussion notes that nobody else has reported having
  an Android watch.

- **Open: the build setup.**
  JDK, Android SDK packages, Gradle and plugin versions are not
  chosen.  When they are, the commands go into `AGENTS.md`.
  Proposed: the build and the unit tests need neither an emulator
  nor a watch, so that every contributor can run them.

## Sources

Sources 1 to 10 read on 2026-12-23, source 11 on 2026-12-24.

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
