# Requirements discussion

This file records what departsync is to do, from the design
discussion up to 2026-12-27 17:00 UTC.  The part "Setting up a
target" also has Ken's decisions of 2026-12-30 and 2026-12-31 about
the words and the screens of the setup, and those of 2027-01-02
about a direction in place of a destination.  Decisions and
requirements name the person who stated them.  Dates are UTC.  Open
questions are listed separately.  None of them is decided.

How the app and the server are built is in
[design-decisions.md](./design-decisions.md).  What was built is
described in the READMEs of `watch/` and `server/`.

## Decisions

- Name: departsync, the same as the repository.  (Ken, 2026-12-23)
- Platform: an Android (Wear OS) watch.  (Ken, 2026-12-23)
- Intended use: the app is for people who make the same trips every
  day.  It is not for a place where the user does not know which stop
  to go to.  (Ken, 2026-12-23)
  Ken built the same display as LED strips for another project and
  uses them daily.  The app serves the same purpose on the wrist.
- A choice is one stop and one set of bus and train lines that leave
  from it.  (Ken, 2026-12-23)
  Ken: "the simplest thing which covers the basic case".  It follows
  that the app does not compare stops, and that a user with two
  stops for one destination sets up two choices.  The code and the
  READMEs call a choice a target.  The app's screens call it a trip;
  see "Setting up a target".
- The main watch screen is settled first, with mockups.  (Ken,
  2026-12-23)

### The dial

- The centre names the stop, the kind of transit, and "to" with the
  destination.  Nothing is written at the top.  (Ken, 2026-12-24)
  It replaces the form of 2026-12-23: the destination in the centre
  and the stop's name at the top.
- The user's mark is white, for now.  The fine points of the dial are
  tuned later.  (Ken, 2026-12-24)
- A target shows every train that takes the user toward the
  destination, also a train that needs a change later.  (Ken,
  2026-12-24)
- Less than the full hour is acceptable for the first version.  About
  40 minutes of trains at the first station of a BART line is
  enough.  (Ken, 2026-12-24)
- The dial stays in front until the user leaves it.  (Ken,
  2026-12-25)
- A tile as the way into the dial is a later step.  The dial stays an
  app.  (Ken, 2026-12-25)
- A departure's time on the dial is counted from the user's arrival
  at the stop: plus when it leaves after that, minus when before.
  (Ken, 2026-12-26)
  Reason: the time relative to the user's own mark is more useful
  than the time to the departure.

### The user's time to the stop

- Something simple first.  A coarse estimate is enough, because the
  user sees the departures come closer and knows whether to hurry.
  (Ken, 2026-12-24)
- The departure predictions are read about once a minute, because
  they change, the buses most of all.  The user's position is read
  often, and less often only if the power use proves a problem.
  (Ken, 2026-12-24)
- The user's time includes the time from a station's entrance to the
  platform.  At the entrance the user's mark is still short of the
  stop by that time.  (Ken, 2026-12-24)
- The walk is looked up as a walking route from the exact position,
  each time the dial opens.  (Ken, 2026-12-26)
  Reason: a number that is fixed when the target is set up does not
  fit a walk from another place.  The position is not rounded: next
  to a highway a small error gives a different path.
- Until the route's answer comes, and when the request fails, the
  dial shows a rough estimate, and the rough time looks different
  from the looked-up one.  (Ken, 2026-12-26)

### Selecting a target

- The app selects a target by the watch's position.  (Ken,
  2026-12-26)
- A target's location is the point where its ride starts, not a place
  of its own.  Near that point the user wants the target also when
  coming from another side, and the walk is looked up from where the
  user is.  (Ken, 2026-12-26)
- "Near" is at least a 15-minute walk wide.  (Ken, 2026-12-26)
  As built it is 1.5 km in a straight line.

### Setting up a target

- The setup may require the phone to be nearby, for its network.  A
  setup that needs no companion phone app is preferred.  (Ken,
  2026-12-24)
- The setup is a conversation.  The watch asks where the user wants
  to go and then asks refining questions, such as whether to take a
  ferry, a bus or a train.  It does not gather everything first.
  (Ken, 2026-12-24)
  Built so far: the destination by speech, and the ways there as
  buttons.  The refining questions are not built.
- The targets that the user sets up are saved on the watch, beside
  those that the app was built with.  The chooser has a button for a
  new one.  A saved target is removed after a long press on its
  button.  (Ken, 2026-12-27)
- The setup takes a start place by speech.  (Ken, 2026-12-27)
  Reason: a user sets up a target for one place while being at
  another.
  At first the setup's screen showed "Current location" as the
  default.  The decisions of 2026-12-30 below replace that screen.
- A saved target can be renamed after a long press on its button.
  The name comes by speech and is shown before it is saved.  (Ken,
  2026-12-27)
  The app has no keyboard of its own.  A name that was heard wrong is
  said again, or corrected with the keyboard that the watch's speech
  input offers before it gives the words to the app.

Ken decided the following on 2026-12-30 and 2026-12-31, after some
days of use.  His aim: a new user understands the setup without
knowing beforehand what each of its fields means.  The reasons and
what was built are in section 5 of
[design-decisions.md](./design-decisions.md).

- The screens call a target a trip, and the button for a new one
  reads "Add trip".  (Ken, 2026-12-30)
- The place that a trip leaves from is the departure point: a
  station, a bus stop or a ferry dock.  The chooser does not show
  the words.  The setup uses them.  (Ken, 2026-12-30)
- The setup opens with a screen titled "Departure point".  It has
  three buttons: the user knows the departure point, walks from
  where the watch is, or walks from another place.  (Ken,
  2026-12-30)
- The question for the destination reads "Ride to where?".  (Ken,
  2026-12-31)
- The buttons keep the words "Walk from".  A drive to a ferry dock
  would later get buttons of its own.  (Ken, 2026-12-31)
- "Add trip" is above the first stop of the chooser and after the
  last.  Without a trip the chooser has one button.  (Ken,
  2026-12-31)
- After a trip is added, the chooser has its usual order, with the
  nearest stop first, and its list is at the new trip.  (Ken,
  2026-12-31)
- The setup shows each question for two seconds before the speech
  recognizer opens, because the recognizer's screen covers the
  question.  Ken: fine for now; something better may come later.
  (Ken, 2026-12-31)

Ken decided the following on 2027-01-02.  The reasons and what was
built are in section 3 of
[design-decisions.md](./design-decisions.md).

- The user can name a direction, such as "South", in place of a
  destination.  The trip then holds every train that leaves the
  station in that direction, wherever it ends.  (Ken, 2027-01-02)
  Ken: that is how people in the area think of a station.  His
  cases: the southbound Caltrain trains at San Francisco, and the
  southbound trains at 19th Street Oakland.  Requirement 22 names
  the same choice: rail lines one way from a station.
  Built for BART and Caltrain.
- Such a trip has the station's entrance and the time from there to
  the platform, as a trip for a destination has.  (Ken, 2027-01-02)

## Requirements

All stated by Ken on 2026-12-23.  The example: a user who is at work
and ready to go home.

1. The watch shows the upcoming departures of trains and buses.  It
   chooses them by the time and the user's location.
2. The watch uses GPS to find how far the user is from the platform
   or stop.
3. The display is one timeline.  It shows the user, the trains or
   buses, and the stop.
4. The user's glyph moves along the line toward the stop as the user
   walks.
5. Each train or bus moves along the same line as it approaches the
   stop.
6. The line is marked in minutes and seconds.  It shows estimated
   time to the stop, not distance.
7. Reading the line: a user who is ahead of a train or bus will make
   that departure.  A user who is behind must walk faster or take a
   later one.
8. Intended users: people who walk a few minutes to reach the stop.

### Stated outside the discussion

Ken stated these on 2026-12-23 to the agent session that prepared
[design-decisions.md](./design-decisions.md).  That file lists them
too and sets out the questions that follow from them.

9. In use the app is watch only.  The user does not take out the
   phone.
10. The first time in a place, the user chooses which transit
    connections matter there.  Ken: a phone may suit this better
    than a watch.
11. The app depends on the user's location.  Requirements 1 and 2
    name two uses of it.
12. The transit feeds have to be polled.

### The dial

Stated by Ken on 2026-12-23, in answer to the first mockups.

13. The line is bent into a circle around the watch face.
14. The stop is at the top of the circle.
15. The circle covers one hour, also when the trains and buses are
    closer than that.  An hour of upcoming departures lets the user
    plan ahead.
16. The line winds clockwise, so the user and the trains and buses
    move clockwise.  A user who is a 15-minute walk from the stop is
    at about 9 o'clock.
17. The circle is not closed.  A gap just after the top shows that it
    is a number line wrapped into a circle.
18. The times of the user and of the trains and buses are in minutes
    and seconds.
19. The user is a circle, and the trains and buses are squares.
20. A train or bus keeps its colour when it is ahead of the user.  A
    change of colour as it passes the user would confuse.  In the
    mockups and in the app a square has the colour of its line.

As built, the user's mark is a white box that holds the user's time,
with a pointer to the line.  Ken has not decided that form as a
separate point.

### The chooser

Stated by Ken on 2026-12-23.

21. A screen comes before the dial.  On it the user picks where to
    go.
22. The choices belong to a location.  One place can have three
    choices: rail lines one way from a station, bus lines from a stop
    nearby, and rail lines the other way from the same station.
23. Two or three choices fit on the screen without scrolling.  With
    more, the user scrolls.

## Open questions

### Raised in the discussion

- Apple Watch support.  Raunaq offered an older Apple Watch for
  testing.  Ken is not sure he wants to develop for Apple.  He said
  covering both platforms could work if someone else takes the Apple
  side.
- Android watches for testing.  Ken asked who has one.  His own is a
  Pixel Watch 3.  Nobody else in the discussion has reported having
  one.
- Citymapper.  Raunaq asked whether Citymapper already does something
  similar.  A check of public descriptions found no such view; see
  "Comparison with Citymapper" below.  Nobody has looked at
  Citymapper on a Wear OS watch.
- tellviolet.com.  Raunaq posted the link.  Its relation to
  departsync was not stated.
- Several stops for one trip.  Raunaq asked what the app does when
  several stops lead to one destination, and when a stop with a
  longer walk has a departure that the user catches sooner.  Ken
  chose one stop for a choice; see "Decisions".  Whether the app
  handles several stops later was not said.
- What a chooser button shows.  Raunaq suggested that a button need
  not show the lines.  As built it shows the destination and the
  lines.  Ken has not decided it as a separate point.
- A direction for buses.  Ken asked whether a bus stop can have the
  view that a direction gives at a train station, and was not sure
  which view he wants (2027-01-02).  The timetables' word for a
  direction does not tell the way at a bus stop.  The stop itself
  does, so such a trip would hold every line of one stop.  Buses
  keep a destination for now.
- The walking pace.  After the first walk with the app, on
  2026-12-26, Ken found the user's time mostly right; another walker
  was a little faster.  Whether the pace is fitted to the user is
  open.  As built it is the pace of the looked-up route, the same for
  every user.

### Left open by what was built

Raised by Ken's development agent.  Not discussed, except where an
item says so.

- A dial that the user forgets to leave.  Nothing closes it, and the
  app reads the position and asks the server meanwhile.
- The refining questions of the setup, and a saved place such as
  "home" that the user can name in it.
- Agencies.  The app was tried with BART and AC Transit.  A ride with
  an agency that the server has no timetable for gets no target.
- The values that were chosen in the build, such as 1.5 km for "near"
  and 10 minutes for a dial that the user picked.  They are in
  `watch/README.md`.  Ken looks at them again after using the app
  (2026-12-27).
- The power use over a day.  It has not been measured.

Answered since 2026-12-23, under "Decisions" or in
[design-decisions.md](./design-decisions.md): whether the departure
times are predictions or the timetable, how the user's time to the
stop is estimated, who chooses the stop and the lines, and whether
the dial shows more than one stop.

## Comparison with Citymapper

Ken asked whether Citymapper has an abbreviated view like the
timeline described above.  Ken's development agent checked public
web pages on 2026-12-23 and found no such view.  The app was not run
on a watch, so the result is "not found", not "does not exist".

What Citymapper does on the phone:

- It plans a trip from A to B and compares transit, walking, cycling
  and taxis.
- It shows live departure times.
- GO gives step-by-step guidance during a trip.  It plans a new
  route if the user waits for the next departure, walks to another
  stop or leaves the route.
- On Android, "More trips in the next hour" lists the other
  departures for the same trip.
- It marks a transfer "tight" when there is little time for the
  walk.  The walk time comes from an average walking speed.
- On iPhone, a GO trip shows on the lock screen.  This is the
  closest thing to an abbreviated view that the check found.

What the watch apps do:

- There is an Apple Watch app and a Wear OS app.
- Their descriptions say the watch shows a trip after the user
  presses GO on the phone: one card per step, the next departure,
  "get off at the next stop".
- Citymapper's 2015 Apple Watch announcement also mentions nearby
  departures on the watch.  The check found no recent description of
  that screen.

What the check did not find:

- One line or time scale that shows the user and the vehicles
  together.
- A statement that the user will make or miss a departure, worked
  out from the user's live position.  Citymapper gives minutes to
  departure and minutes to walk.  The user compares them.

Limits of the check:

- Most pages about the watch apps date from 2015.  The Google Play
  listing did not load.
- The app is maintained.  The App Store showed version 11.57,
  released in December 2026.  Via Transportation has owned
  Citymapper since March 2023.

To settle the question, install Citymapper on a Wear OS watch and
look at what it shows before a trip is started.

Sources:

- [Citymapper on Apple Watch](https://citymapper.com/news/1645/citymapper-on-apple-watch)
- [Citymapper on Android Wear](https://content.citymapper.com/i/2251/citymapper-on-android-wear)
- [Pocket-lint on the Android Wear app, 2015](https://www.pocket-lint.com/apps/news/google/134075-android-wear-support-is-the-cherry-on-top-of-the-citymapper-awesome-cake)
- [Pick the best time to leave](https://citymapper.com/news/2571/)
- [Club features available to all](https://citymapper.com/news/2589/citymapper-club-features-are-now-available-to-all)
- [The Next Web on GO, 2015](https://thenextweb.com/news/go-go-go)
- [App Store listing](https://apps.apple.com/us/app/citymapper-all-live-transit/id469463298)
- [Wear OS app roundup](https://watchranker.com/18-essential-wear-os-apps-worth-downloading-the-best-picks-for-2025-and-beyond/)
- [Wikipedia: Citymapper](https://en.wikipedia.org/wiki/Citymapper)
