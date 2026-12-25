# Requirements discussion

This file records the design discussion for departsync up to
2026-12-23 19:38 UTC.  Decisions and requirements name the person who
stated them.  Open questions are listed separately.  None of them is
decided.

## Decisions

- Name: departsync, the same as the repository.  (Ken, 2026-12-23)
- Platform: an Android (Wear OS) watch.  (Ken, 2026-12-23)

## Requirements

All stated by Ken on 2026-12-23.  His example: the user is at work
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

## Open questions

### Raised in the discussion

- Apple Watch support.  Raunaq offered an Apple Watch for testing.
  Ken is not sure he wants to develop for Apple.  He said covering
  both platforms could work if someone else takes the Apple side.
- Android watches for testing.  Ken asked who has one.  Nobody in
  the discussion has reported having one.
- Citymapper.  Raunaq asked whether Citymapper already does something
  similar.  A check of public descriptions found no such view; see
  "Comparison with Citymapper" below.  Nobody has looked at
  Citymapper on a Wear OS watch.
- tellviolet.com.  Raunaq posted the link.  Its relation to
  departsync was not stated.

### Left open by the requirements

Raised by Ken's development agent in its summary of the discussion.
Not discussed yet.

- Data.  Which transit agencies come first?  Are the departure times
  real-time predictions or the timetable?
- The user's time to the stop.  How is it estimated from the GPS
  position: straight-line distance at a fixed walking speed, the
  walking route, or the user's measured pace?
- Choice of stop and lines.  Does the user pick them beforehand for
  each place, or does the app pick them from time and location?
  Requirement 10 answers part of this: the user chooses the
  connections for a place.  How the user chooses them is open; see
  [design-decisions.md](./design-decisions.md).
- Several departures.  How many trains or buses does the line show
  at once?  Can it show more than one stop?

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
