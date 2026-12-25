# departsync server

The server answers the watch app's requests.  It has one call so far:
the departures at one stop.

The watch's dial shows the next hour at one stop.  A transit agency's
live feed holds every trip of the agency: about 40 kB for BART and
300 kB for AC Transit by day.  The server reads the feed and returns
the entries for one stop and the asked lines, a few hundred bytes.

## Build and test

```
cargo build --release
cargo test
```

The tests need no network.  They read two saved feeds in
`tests/data/`.

## Run

```
DEPARTSYNC_FEED_URL='https://feeds.example/tripupdates?agency={agency}' \
    target/release/departsync-server
```

| Variable | Meaning | Default |
|---|---|---|
| `DEPARTSYNC_FEED_URL` | Address of the GTFS-realtime trip-update feeds.  `{agency}` is replaced by the agency code of the request. | required |
| `DEPARTSYNC_LISTEN` | Address and port the server listens on. | `127.0.0.1:8650` |

The server does not start when `DEPARTSYNC_FEED_URL` is not set, has
no `{agency}` placeholder or is not an `http` or `https` address.

The server serves plain HTTP and does not check who asks.  It is meant
to run behind a web server that adds HTTPS and limits access.

The server fetches the feed on each request and keeps no copy.  The
feed source should cache its answers.  The fetch goes straight to the
feed's address: proxy variables in the environment (`http_proxy` and
the like) are not used.

## Departures at one stop

```
GET /v1/departures?agency=BA&stop=900201&lines=Red-N,Orange-N
```

| Parameter | Meaning |
|---|---|
| `agency` | The agency's code at the feed source: letters and digits, at most 8.  511.org uses `BA` for BART and `AC` for AC Transit. |
| `stop` | The stop's `stop_id` in the feed.  For BART it names one platform.  For a bus it names the stop on one side of the street. |
| `lines` | Optional.  The lines to keep, as the feed names them in `route_id`, separated by commas.  Without it, or when it is empty, the answer has every line at the stop.  A name is escaped like any query value, so it may hold a space or a slash.  A name that holds a comma cannot be asked for. |

The answer:

```json
{
  "agency": "BA",
  "stop": "900201",
  "server_time": 1798163993,
  "feed_time": 1798163993,
  "departures": [
    {"line": "Red-N", "time": 1798164483, "trip": "1965702"},
    {"line": "Orange-N", "time": 1798164950, "trip": "1965404"}
  ]
}
```

All times are seconds since the Unix epoch.

| Field | Meaning |
|---|---|
| `server_time` | The server's clock when it made the answer.  A client that subtracts it from a departure's `time` gets the time left, whatever its own clock says. |
| `feed_time` | When the feed was made.  `null` when the feed does not say.  The server passes on a feed of any age; a client that wants to know how old the predictions are compares `feed_time` with `server_time`. |
| `departures` | The departures from `server_time` to 60 minutes later, earliest first. |
| `line` | The trip's `route_id` in the feed.  Empty when the feed gives none. |
| `time` | The predicted departure.  When the feed gives only an arrival time for the stop, it is the arrival time. |
| `trip` | The trip's `trip_id` in the feed.  It stays the same from one feed to the next, so a client can follow one vehicle.  Empty when the feed gives none. |

Left out of the answer:

- cancelled and deleted trips,
- stops that a trip skips,
- entries without a time.

A stop that the feed does not know gets an empty list.

The errors of this call have a JSON body with one field, `error`,
that holds a sentence.

| Status | Cause |
|---|---|
| 400 | `agency` or `stop` is missing or empty, `agency` is not an agency code, or a parameter is given twice. |
| 502 | The feed could not be fetched or is not a GTFS-realtime feed.  The server writes the cause to its standard error.  It gives up on the feed source after 10 seconds, so this answer can take that long. |

## Limits

- The answer holds what the feed holds.  The feed may list a trip
  only some time before it starts, so the answer can end before the
  60 minutes do.
- The filter does not know where a trip ends.  At the last stop of a
  trip the feed gives an arrival, and the answer lists it as a
  departure.  This matters when a stop is the end of one trip and the
  start of another and `lines` does not tell them apart.
