# departsync server

The server answers the watch app's requests.  It has two calls: the
departures at one stop, and the walking time between two places.

The watch's dial shows the next hour at one stop.  A transit agency's
live feed holds every trip of the agency: about 40 kB for BART and
300 kB for AC Transit by day.  The server reads the feed and returns
the entries for one stop and the asked lines, a few hundred bytes.

The dial also shows the user's walking time to the stop.  The server
asks Google's Routes API for the walking route, so the key for that
service stays on the server.

## Build and test

```
cargo build --release
cargo test
```

The tests need no network.  They read two saved feeds in
`tests/data/`, and a server on the test machine stands in for the
routing service.

## Run

```
DEPARTSYNC_FEED_URL='https://feeds.example/tripupdates?agency={agency}' \
    target/release/departsync-server
```

| Variable | Meaning | Default |
|---|---|---|
| `DEPARTSYNC_FEED_URL` | Address of the GTFS-realtime trip-update feeds.  `{agency}` is replaced by the agency code of the request. | required |
| `DEPARTSYNC_LISTEN` | Address and port the server listens on. | `127.0.0.1:8650` |
| `DEPARTSYNC_GOOGLE_KEY_FILE` | A file that holds a Google Maps Platform key with the Routes API enabled, and nothing else.  The walk call needs it. | not set: no walk call |
| `DEPARTSYNC_ACCESS_TOKEN_FILE` | A file that holds the access token, and nothing else.  With it the server answers only the requests that carry the token. | not set: anyone may ask |

The server does not start when `DEPARTSYNC_FEED_URL` is not set, has
no `{agency}` placeholder or is not an `http` or `https` address.  It
does not start either when `DEPARTSYNC_GOOGLE_KEY_FILE` names a file
that cannot be read or that holds no key.  With
`DEPARTSYNC_ACCESS_TOKEN_FILE` it does not start when the variable is
empty, when the file cannot be read, or when the file holds no token
or one that has a space or a character that is not ASCII.  Both files
are read once, at the start.

The server fetches the feed on each request and keeps no copy.  The
feed source should cache its answers.  The fetch goes straight to the
feed's address: proxy variables in the environment (`http_proxy` and
the like) are not used.

## Access

Without `DEPARTSYNC_ACCESS_TOKEN_FILE` the server answers anyone who
reaches it.  That suits a server that listens only on its own machine.
Each request to the walk call makes one request to the Routes API,
which counts against the key's quota, so a server that others can
reach needs the token.

With the token, a request has to carry it in a header:

```
Authorization: Bearer <token>
```

- A request without the header, or with another token, gets status
  401, the header `WWW-Authenticate: Bearer` and a JSON body with one
  field, `error`.  This holds for every address and every method,
  also for an address that is no call.
- A walk request that is refused makes no request to the Routes API.
- The token is any text without spaces, in ASCII.  It should be long
  and random: `openssl rand -hex 32` makes one.
- The token file should be readable only by the user the server runs
  as.  The server writes the token to no output.

## Behind a web server

The server serves plain HTTP.  The access token and a walk request's
places travel in each request, so a server that is reached over a
network needs a web server in front of it that adds HTTPS.

With nginx, inside a `server` block that has a certificate:

```
location /departsync/ {
    proxy_pass http://127.0.0.1:8650/;
}
```

The slash at the end of the `proxy_pass` address makes nginx leave
`/departsync` out of the address it passes on.  The watch app's
server address is then `https://server.example/departsync`.

In its default format nginx's access log holds the address of each
request.  So it shows which stop was asked for.  It shows neither the
token nor the places of a walk request.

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
| 401 | The server has an access token and the request does not carry it. |
| 502 | The feed could not be fetched or is not a GTFS-realtime feed.  The server writes the cause to its standard error.  It gives up on the feed source after 10 seconds, so this answer can take that long. |

## Walking time between two places

```
POST /v1/walk
Content-Type: application/json

{"from": {"latitude": 37.8113, "longitude": -122.2662},
 "to": {"latitude": 37.808983, "longitude": -122.26786}}
```

`from` and `to` are places in degrees.  They are in the body and not
in the address, so that a web server in front of this one does not
write a user's position to its access log.  This server writes
neither place to its own output.

The answer:

```json
{"seconds": 298, "metres": 371}
```

| Field | Meaning |
|---|---|
| `seconds` | The time of the walking route that the Routes API gives from `from` to `to`. |
| `metres` | The length of that route. |

The route ends at `to`.  It holds no time for a way from a station's
entrance to its platform.

The errors of this call have a JSON body with one field, `error`,
that holds a sentence.

| Status | Cause |
|---|---|
| 400 | The body is not JSON of the form above, the `Content-Type` is not `application/json`, or a latitude or a longitude is out of range. |
| 401 | The server has an access token and the request does not carry it. |
| 404 | The Routes API has no walking route between the two places. |
| 502 | The Routes API could not be reached, answered with an error or gave an answer that cannot be read.  The server writes the cause to its standard error.  It gives up on the Routes API after 10 seconds, so this answer can take that long. |
| 503 | The server was started without `DEPARTSYNC_GOOGLE_KEY_FILE`. |

Each request sends both places to Google.  The request to the Routes
API does not go through a proxy from the environment (`http_proxy`
and the like).

## Limits

- The answer holds what the feed holds.  The feed may list a trip
  only some time before it starts, so the answer can end before the
  60 minutes do.
- The filter does not know where a trip ends.  At the last stop of a
  trip the feed gives an arrival, and the answer lists it as a
  departure.  This matters when a stop is the end of one trip and the
  start of another and `lines` does not tell them apart.
- The walk call keeps no copy of an answer.  Two requests for the
  same places make two requests to the Routes API.
