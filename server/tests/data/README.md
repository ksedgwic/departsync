# Saved feeds for the tests

Two GTFS-realtime trip-update feeds as 511.org published them, each
fetched once on 2026-12-24 at 18:00 UTC (10:00 Pacific time, a
Thursday).  The tests read them in place of a live feed.

| File | Agency | Feed time (Unix) | Trips | Bytes |
|---|---|---|---|---|
| `bart.pb` | BART (`BA`) | 1798135207 | 70 | 38,834 |
| `actransit.pb` | AC Transit (`AC`) | 1798135224 | 486 | 298,752 |

The two feeds differ in these ways:

- BART gives a departure time for nearly every stop (1,011 of 1,014
  entries).  AC Transit gives an arrival time for most stops and a
  departure time for about one in ten (1,200 of 12,217 entries).
- BART's `route_id` names the line and the direction (`Red-N`).  AC
  Transit's names the line only (`12`).
- Both hold cancelled trips (1 and 23).  The AC Transit feed also
  holds 24 stops that a trip skips.  The cancelled trips have no stop
  entries and the skipped stops have no time, so the tests count
  these marks; they cannot show that the filter leaves them out.

Data provided by [511.org](http://www.511.org).
