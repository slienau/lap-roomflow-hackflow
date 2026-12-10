# Work package: live dashboard updates (extension)

**Owner:** Person 3 (Niladri) · **Folders:** `./analytics` (stream), `./gateway` (pass-through), `./dashboard` (client, Nginx) · **Starts:** as soon as the issues it depends on are closed ([PLAN.md](../PLAN.md#extensions))

The assignment's third extension: "live dashboard updates through WebSocket or Server-Sent Events". Decision and trade-offs: [ADR 0010](../adr/0010-live-updates-as-change-signals.md).

With `LIVE_UPDATES_ENABLED=false` the dashboard only polls ([dashboard](./dashboard.md)), as it did before this package.

## How it works

1. analytics-service applies an event from Kafka to its read model, as it does today.
2. After the commit, analytics sends a [change signal](../../GLOSSARY.md#live-updates) on a Server-Sent Events stream: "rooms changed", "bookings changed" or "occupancy changed". The signal carries no data.
3. The dashboard holds one stream open and reloads the widgets that show that kind of data, through the REST endpoints it already uses.
4. While the stream is connected, the full poll of all widgets slows down. Without the stream (switched off, or analytics down) the dashboard polls exactly as before.

A change signal is not a Kafka event. "Event" stays reserved for messaging ([glossary](../../GLOSSARY.md)); only the SSE field that names the signal is called `event`.

## Stream contract

`GET /analytics/stream`, reached through the gateway as `/api/analytics/stream`. The response has `Content-Type: text/event-stream` and stays open until the client closes it.

- No query parameters. The stream is the same for every client; the building filter stays in the REST calls.
- Public like every `GET` ([ADR 0007](../adr/0007-auth-at-the-gateway.md)): the browser's `EventSource` cannot send a token.
- One signal per kind of change. The SSE `event` field names the kind:

| `event` | Sent after analytics applied an event from |
|---|---|
| `rooms-changed` | `catalog.rooms` |
| `bookings-changed` | `bookings.events` |
| `occupancy-changed` | `sensors.occupancy` |

- `data` is a JSON object with one field: `at`, the UTC instant at which analytics sent the signal. It is there for people reading the stream; clients must not depend on it.
- No `id` field and no replay: a client that connects learns nothing about earlier changes and reloads everything once instead.
- Lines starting with `:` are comments. Analytics sends one right after the connection opens, and one as heartbeat whenever `STREAM_HEARTBEAT_INTERVAL` has passed.

```
: connected

event: bookings-changed
data: {"at":"2026-12-09T10:15:02Z"}

event: occupancy-changed
data: {"at":"2026-12-09T10:15:05Z"}

: heartbeat
```

When analytics is down, the gateway answers `503` Problem Details as on every route ([api.md](../api.md#status-codes)).

## Analytics: sending signals

- **After the commit.** The code that applies an event reports the kind of change inside its transaction, and the report counts only once that transaction has committed (Spring's after-commit hooks). A client that reloads on a signal must find the change in the read model.
- **Nothing for duplicates.** An event skipped by the `processed_event` check sends no signal. An applied event sends one even when it moved no visible number: a signal means "may have changed".
- **Coalescing.** A scheduled task runs every `STREAM_SIGNAL_INTERVAL` and sends one signal for each kind that was reported since its last run. The simulator's burst of one reading per room therefore gives one `occupancy-changed`, or two when analytics applies the burst across two runs (seen on a real stack: two signals 1 s apart per tick), and catching up after downtime gives at most one signal per kind and interval.
- **Listeners never write to a connection.** A Kafka listener thread only marks a kind as changed; the scheduled task does the sending. A slow or broken client can therefore never delay or fail event processing. A connection that fails on sending is dropped.
- **Connections live in memory.** Every service runs as one instance ([architecture](../architecture.md#cross-cutting-conventions)), so every open stream gets every signal and nothing is stored.
- **Shutdown.** When analytics stops, it completes every open stream and stops sending. A client that connects while it is shutting down gets an empty, completed response instead of a new stream, so `docker compose stop analytics-service` never waits for an open connection.
- **OpenAPI.** The endpoint is documented with media type `text/event-stream`; its description lists the three signals.
- Spring MVC's `SseEmitter` fits the servlet stack. Check the current Spring docs through Context7 before writing the code ([ADR 0002](../adr/0002-spring-boot-for-all-services.md)).

## Gateway: passing the stream through

- **No new route.** `/api/analytics/**` already covers the stream ([api.md](../api.md#paths)).
- **No buffering.** Spring Cloud Gateway Server Web MVC flushes a `text/event-stream` response chunk by chunk by default (`spring.cloud.gateway.server.webmvc.streaming-media-types`). A test proves it: a stub upstream sends one chunk and keeps the response open, and the client receives that chunk while the response is still open.
- **No timeout on an idle stream.** The stream must survive several heartbeat intervals without a signal. If the gateway's HTTP client has a read timeout, it must be longer than `STREAM_HEARTBEAT_INTERVAL`. Currently the gateway uses Spring Boot's default `JdkClientHttpRequestFactory` with no read timeout (`spring.http.clients.read-timeout` is unset, pinned by `AnalyticsStreamPassThroughTest`).

## Dashboard: reacting to signals

**Stream client**

- One `EventSource` on `/api/analytics/stream`, opened when `LIVE_UPDATES_ENABLED` is `true`. Not opened in `npm run dev:mock`.
- The browser stops retrying when a reconnect attempt gets an HTTP error, and the gateway answers `503` while analytics is down (demo step 5). So the dashboard does not rely on the browser's retry: on the stream's `error` it closes the `EventSource`, and it opens a new one with every full round until one connects.
- When the stream opens, one full round runs at once. That is the catch-up for everything missed while it was closed.
- A hidden tab closes its stream and polls as without it; when it becomes visible again it reopens the stream. Nginx serves HTTP/1.1, where a browser allows six connections per host, so streams held by background tabs would leave the widgets' requests waiting.

**Which signal reloads what**

Each widget declares the signals it reloads on:

| Signal | Reloads |
|---|---|
| `occupancy-changed` | Live Occupancy, KPI tiles |
| `bookings-changed` | KPI tiles, Bookings Over Time, Booked vs Used, Top Rooms, Recent Bookings |
| `rooms-changed` | everything (a full round) |

Booked vs Used and Top Rooms do not reload on `occupancy-changed`: one reading moves a 7-day figure by a few seconds. They follow with the next `bookings-changed` or full round. The building list has no signal, because buildings have no event; it reloads with full rounds.

**Rounds**

- A signal starts a round with only the widgets it names.
- A signal that arrives while a round is running does not abort it. The signals are collected, and one follow-up round reloads their widgets when the running round has ended. A filter change still aborts the running round and starts a full one, as today.
- Full rounds run every `DASHBOARD_LIVE_REFRESH_INTERVAL` while the stream is connected, and every `DASHBOARD_REFRESH_INTERVAL` while it is not. Signal rounds do not move that timer. A `DASHBOARD_LIVE_REFRESH_INTERVAL` shorter than `DASHBOARD_REFRESH_INTERVAL` is raised to it.
- After a signal round, the error banner and the "Last Updated" time change only for the services that took part: one that answered leaves the banner, one that failed enters it, the others keep their state.
- While the stream is connected, the Live Occupancy list is drawn again from its last data once it has not been drawn for `DASHBOARD_REFRESH_INTERVAL`, without a request, so a room still turns to No Signal on time when readings stop. When that redraw, or any other redraw from data already loaded (after a Room Status choice, or after the room list or Recent Bookings loaded), changes a room's state, the widgets of `occupancy-changed` reload, so the Rooms Occupied tile keeps matching the list's Occupied counter.

**What the user sees**

- The sidebar note reads "Live updates" while the stream is connected and "Refreshes every 5 s" (the configured interval) while it is not.
- A lost stream shows no banner of its own. If analytics is down, the failing poll shows the banner as today.

**Nginx and configuration**

- The stream gets its own `location` in `nginx/default.conf.template` with response buffering switched off; with buffering on, Nginx holds signals back. Its read timeout must be longer than `STREAM_HEARTBEAT_INTERVAL` (Nginx's default of 60 s is).
- `/config.json` gains `LIVE_UPDATES_ENABLED` and `DASHBOARD_LIVE_REFRESH_INTERVAL`. The switch is served as a string, and only `true` turns the stream on, so a typo in `.env` can never break the page.
- The dashboard has no test runner, so its criteria below are checked by hand in the browser.

## Configuration

Each variable is added to `application.yaml` or the Nginx template, to `docker-compose.yml` and to `.env.example` by the issue that first reads it.

| Variable | Default | Used by | Meaning |
|---|---|---|---|
| `STREAM_SIGNAL_INTERVAL` | `PT1S` | analytics | At most one change signal per kind is sent in this interval. Also the longest wait between a commit and its signal. |
| `STREAM_HEARTBEAT_INTERVAL` | `PT15S` | analytics | How often an open stream gets a heartbeat comment. Must stay below the read timeouts of Nginx and the gateway. |
| `LIVE_UPDATES_ENABLED` | `true` | dashboard | `false` keeps the dashboard from opening the stream; it then only polls. The off switch if the extension misbehaves before the demo. |
| `DASHBOARD_LIVE_REFRESH_INTERVAL` | `PT30S` | dashboard | How often the dashboard reloads everything while the stream is connected. A value shorter than `DASHBOARD_REFRESH_INTERVAL` is raised to it; a value that is not an ISO-8601 duration means no slow-down (a console warning, and full rounds keep `DASHBOARD_REFRESH_INTERVAL`). |

## Acceptance criteria

Analytics:

- [x] `curl -N http://localhost:8000/api/analytics/stream` shows `bookings-changed` within 2 s of a `POST /api/bookings`, and `occupancy-changed` while the simulator runs.
- [x] Several events of one kind inside one `STREAM_SIGNAL_INTERVAL` give one signal of that kind.
- [x] A duplicate event sends no signal (test with `contracts/events/`).
- [x] A client that disconnects causes no error in event processing, and later signals still reach the other clients.

Gateway:

- [x] Signals arrive one by one through `http://localhost:8000`, not in a batch when the stream closes.
- [x] An idle stream stays open for at least 2 minutes through the gateway and Nginx, with a heartbeat every `STREAM_HEARTBEAT_INTERVAL`.
- [x] With analytics stopped, `/api/analytics/stream` answers `503` Problem Details.

The first two gateway criteria were verified on 2026-12-10 on a real stack (macOS + OrbStack, `main` at `007018a`) with `curl -N` on `/api/analytics/stream`, once on port 8000 (gateway) and once on port 8080 (Nginx → gateway). With the simulator running, `occupancy-changed` signals arrived as they were sent, about every 5 s for 30 s. With the simulator stopped, both streams stayed open for 150 s, getting only a heartbeat every 15 s, until curl's own time limit ended them. The logs are in the PR that ticked these boxes.

Dashboard:

- [x] With the stream connected, a new booking shows in Recent Bookings and the KPI tiles within 3 s, and the network tab shows only the requests of the widgets named for `bookings-changed`.
- [x] While the stream is connected, full rounds run every `DASHBOARD_LIVE_REFRESH_INTERVAL`; the sidebar reads "Live updates".
- [x] Demo step 5: with analytics stopped, the banner appears as today and full rounds return to `DASHBOARD_REFRESH_INTERVAL`; after the restart the stream reconnects without a page reload.
- [x] With `LIVE_UPDATES_ENABLED=false`, the browser opens no stream and the dashboard behaves as before this package.
- [x] `demo/demo.sh` runs green with the extension on and with it off.

Dashboard criteria verified on 2026-12-09 on a real stack (Windows + Docker Desktop, this package's dashboard with analytics from main), with requests read from the Nginx access log: [PR 134](https://github.com/slienau/lap-roomflow-hackflow/pull/134#issuecomment-7559125984).

Gateway and Nginx streaming criteria verified on 2026-12-10 on the full `docker compose` stack: 4 chunked `occupancy-changed` signals received at 5 s intervals on `:8000` while open, and idle streams held open for 130 s through both `:8000` (gateway) and `:8080` (Nginx) with 8 `:heartbeat` frames every 15 s.
