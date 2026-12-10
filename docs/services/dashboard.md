# Work package: dashboard and demo script

**Owner:** Person 4 · **Folders:** `./dashboard`, `./demo` · **Host port:** 8080

The dashboard is 20 % of the grade, and the demo script is the hand-in's proof that everything works. Both are owned by the same person because the demo is told through the dashboard.

## Dashboard

A single-page app, built in a multi-stage Dockerfile and served by Nginx on port 8080.

- **Stack:** Vite + plain TypeScript + Chart.js. No framework needed for five widgets and one filter. Multi-stage Dockerfile: Node build stage, Nginx runtime stage.
- **Same-origin API:** Nginx proxies `/api/` to `GATEWAY_URL` (default `http://gateway:8080`, the gateway's container port; the host sees it as 8000, see [container ports](../architecture.md#containers)), so the SPA calls relative `/api/...` URLs and needs no CORS. The target is filled in at container start by the official Nginx image's template mechanism (`nginx/default.conf.template` → `/etc/nginx/templates/`). Nginx resolves the gateway through Docker's DNS (`resolver 127.0.0.11`) at request time, so a recreated gateway container is picked up without restarting the dashboard. Nginx listens on 80 inside the container, mapped to host port 8080. The entry page `index.html` is served with `Cache-Control: no-cache`, so a browser tab opened before a rebuild picks up the new build on its next load; the hashed asset files may be cached. In `npm run dev`, Vite proxies `/api` to `http://localhost:8000`.
- **Refresh:** polls all endpoints every `DASHBOARD_REFRESH_INTERVAL` (default `PT5S`; clamped to the 5 to 10 s the assignment allows). Show a "last updated" time and a non-blocking error banner when a poll fails; the banner names the unavailable service and disappears once it answers again. The [live updates extension](./live-updates.md#dashboard-reacting-to-signals) adds a stream of change signals: a signal reloads the affected widgets at once, and the full poll slows down while the stream is connected.
- **Runtime configuration:** a browser cannot read environment variables, so Nginx serves `CAMPUS_TIMEZONE`, `DASHBOARD_REFRESH_INTERVAL` and `SIMULATOR_INTERVAL` (and the two [live updates](./live-updates.md#configuration) variables) as `/config.json` (a `location` in `nginx/default.conf.template`, filled by the same template mechanism as `GATEWAY_URL`), and the SPA fetches it when it starts. Every variable needs a value (the Dockerfile sets defaults), or Nginx does not start. In `npm run dev`, Vite serves the same document from the repository's `.env`.
- **Building filter:** a *Filter* button opens a panel with one choice per building from `GET /api/buildings` ("All Buildings" + each building; the list is reloaded with every poll). The selected `buildingId` is passed to every analytics call and kept in the URL query.
- **Room Status filter:** a second group in the same panel (All, Occupied, Free, No Signal) narrows both Live Occupancy lists in the browser; it sends no request (except the KPI reload of [live updates](./live-updates.md#dashboard-reacting-to-signals) when its redraw finds a room turned No Signal) and is not kept in the URL. No Signal is described below.
- **Booking Status filter:** a third group in the same panel (All, Confirmed, Checked In, No-Show, Cancelled) narrows the Recent Bookings list in the browser; it sends no request and is not kept in the URL.
- **Design:** layout, palette and wording follow [`docs/design/`](../design/README.md).

| Element | Endpoint | Visual |
|---|---|---|
| KPI tiles: rooms, bookings today, rooms occupied now, no-show rate 7 d | `/api/analytics/kpis` | 4 number tiles |
| Live occupancy | `/api/analytics/occupancy` (with the answers of `/api/bookings`, `/api/rooms` and `/api/buildings` that the page loads anyway, for the booking tags and the hover card) | Rooms in use as rows with a horizontal bar `peopleCount / capacity`, green < 50 %, amber 50–90 %, red > 90 %, and a "Nearly Full" tag over 90 %; the other rooms below them as compact rows without a bar (name and `peopleCount / capacity`); tags for what the bookings say about a room (*Awaiting Check-In*, *No-Show*, *No Booking*); a hover card per room with the exact percentage and the room's details; counters for occupied, free and No Signal rooms |
| Bookings over time | `/api/analytics/bookings-per-day?days=14` | Line chart with shaded weekends, the daily average and today marked; above it the total, the daily average and the change against the previous 7 days. When the first days of the period have no bookings, a note says since when there are any, so a flat line on a fresh system explains itself |
| Booked vs used | `/api/analytics/booked-vs-used?days=7` | Grouped bars per room, sorted by booked hours, every room named under its bars by its code (its full name when the name has no code), tilted as far as needed when many rooms or a narrow window leave no room side by side (Chart.js stops at about 70°), and in a smaller font when the chart is less than 14 px wide per room; full name and exact hours in the tooltip; an info button explains the two terms; below it the totals, the booked but unused hours, and the room with the most of them. Those two figures need each room's utilisation, so the card also calls `/api/analytics/top-rooms?days=7&limit=100` |
| Top rooms | `/api/analytics/top-rooms?days=7&limit=5` | Table with bookings, booked hours and utilisation %; rooms without booked time in the window are left out, although analytics returns them to fill the limit |
| Recent bookings (optional) | `/api/bookings?from=…` (with `/api/rooms` for names and building filter) | Compact list, one row per booking: its time (with its day when it does not start and end today), its title with the room under it, and a Title Case status badge with an icon (`Confirmed`, `Checked In`, `No-Show`, `Cancelled`); the organizer is not shown. Ongoing bookings come first, then upcoming (soonest first), then past (most recent first); a *Show All* toggle in the card header appears above 5 entries. Until `/api/rooms` has loaded once, missing rooms are labelled `Unknown Room` and the building filter is skipped; once loaded, a missing room is labelled `Deleted Room` |

**No Signal:** a room whose latest reading is at least `3 × SIMULATOR_INTERVAL` old, or that has no reading yet, shows "No Signal" instead of Occupied or Free: a row tag in the Warning colour, an empty bar (in a row with a bar) and "–" people, and a third counter next to Occupied and Free. It is the same rule analytics uses for `roomsOccupiedNow`, so the Occupied counter matches that KPI. The dashboard compares `readingAt` with the browser's clock at every redraw, so the state changes even while analytics keeps answering, and during an analytics outage the dimmed list still turns No Signal from its last answer; the threshold comes from `SIMULATOR_INTERVAL` in `/config.json`, never from a constant in TypeScript.

**Two lists:** Live Occupancy lists the rooms with people first, as rows with a bar, and the rooms without people below them as compact rows, so the rooms in use stand out and a campus with many empty rooms stays readable. While no room has a bar, a line says that rooms in use appear there. A room without a signal stays in the list it was in. A room seen for the first time (page load, a change of the Building filter) goes where its reading puts it; a room without a reading yet starts among the compact rows. A room changes lists only when two readings in a row say so. Every reading still shows at once, in the counters and in the room's own row: when the simulator lets someone pass through an empty room ([reading rule 2](./simulator.md#reading-rules-per-room-per-tick)), its compact row shows the Occupied icon, the count and a *Just Entered* tag where a bar would end, and stays where it is. A refresh touches only what changed, and what moves takes the same 0.4 s ([design](../design/README.md#layout-decisions)): a bar glides to its new width, a row whose place changed slides there, and a row that is new in a list fades in.

**Booking tags:** Live Occupancy also reads the bookings that Recent bookings loads; it sends no request of its own. An empty room whose running booking is still `CONFIRMED` shows *Awaiting Check-In* where a bar would end, and *No-Show* once that booking was marked as one. A room in use that no running `CONFIRMED` or `CHECKED_IN` booking holds shows *No Booking* next to its name, unless *No Signal* or *Nearly Full* stands there. The tags change when a booking starts, ends or changes status, and while Booking is unavailable they are left out.

**Hover card:** hovering a room in Live Occupancy, or focusing it with the keyboard, opens a card with its building, type, capacity and equipment, the people in it with the exact percentage and the time of the reading, and its running booking or else its next one. The building comes from `/api/buildings`, type and equipment from `/api/rooms`, the bookings from `/api/bookings`: all three are loaded anyway, and the card does without what a service that is down would supply. An open card follows the readings, and Escape closes it.

Response shapes: [analytics](./analytics.md#api). Until analytics is ready, develop against static JSON files with exactly these shapes: `npm run dev:mock` answers every API call from `dashboard/mock/*.json`. The mock code and data are left out of the production build.

The charts are drawn with Chart.js; a period without data shows a short note, under the empty chart or instead of the Top Rooms table.

Recent bookings uses `GET /api/bookings?from=…` (resolved against `GET /api/rooms`) to display live `CONFIRMED`, `CHECKED_IN`, `NO_SHOW`, and `CANCELLED` badge transitions during the demo.

When the [Keycloak extension](./keycloak.md) is enabled, all `GET` endpoints stay public, the [live updates](./live-updates.md) stream included, so the dashboard needs no login ([ADR 0007](../adr/0007-auth-at-the-gateway.md)).

## Demo script

`demo/demo.sh`: a bash script using `curl` and `jq` that walks the 6 spec steps, pausing for Enter between steps and printing what to look at on the dashboard. Requirements:

- Works against a fresh `docker compose up --build` with only `.env` defaults (and `CHECKIN_WINDOW=PT1M`).
- Step 2 retries `POST /api/bookings` while it answers `400 UNKNOWN_ROOM`, for up to 5 s: a new room reaches Booking's replica asynchronously. The README explains this as eventual consistency, a deliberate consequence of the spec's rule 2.
- [Keycloak extension](./keycloak.md): step 1 sends `POST /api/buildings` with an empty body and no token. `401` means the gateway checks tokens: the script fetches a token of `demo-admin` from `KEYCLOAK` (default `http://localhost:8180`) and sends it with every write, a new one after 20 minutes. Otherwise (catalog answers `400`, nothing is created) it sends no tokens, so it runs with `AUTH_ENABLED=false` too. Reads never carry a token.
- Step 3 prints the 409 Problem Details body. It then shows the other business rules on `D<n>-101` (capacity 30), each checked and printed, stopping on any other answer: a booking for 31 attendees in a free slot answers `409 CAPACITY_EXCEEDED`, and one request with `end` before `start` and `organizer: "not-an-email"` answers `400` whose `errors` list exactly `end` and `organizer`.
- [Notification extension](./notification.md): `LOOK` lines point to MailHog for the "Booking confirmed" mail in step 2 and the "No-show warning" mail in step 4. The script looks each one up through MailHog's search API (by subject and the room code), waiting up to 15 s. A missing mail, or MailHog not answering, prints `WARN` and the demo goes on: an extension never stops a required step.
- Step 4 creates one `[attend]` and one `[no-show]` booking starting ~30 s from now, then polls until both are resolved.
- Step 5 runs `docker compose stop analytics-service`, creates bookings, then `docker compose start analytics-service`.
- Step 6 deletes the room and lists its bookings to show `CANCELLED`.

A Bruno collection with the same requests is optional.

Running it (decided in #36):

- Start the stack with `CHECKIN_WINDOW=PT1M docker compose up --build -d --wait`, then run `demo/demo.sh`. It pauses for Enter between steps; `--no-pause` runs straight through (rehearsals, `/roomflow-review --handin`). `GATEWAY` (default `http://localhost:8000`), `DASHBOARD` (default `http://localhost:8080`) and `MAILHOG` (default `http://localhost:8025`) override the addresses.
- The README's "Running the demo" carries presenter notes for the two deliberate departures the demo shows: the shortened check-in window (`PT1M` instead of the default `PT15M`) and Live Occupancy's compact rows without a bar for empty rooms.
- Every step checks its own result and the script stops at the first one that is not green, with exit code 1. Lines starting with `LOOK` say what to show on the dashboard.
- Step 1 checks that the gateway answers and the services are healthy (it waits up to 90 s for a healthcheck that still says `starting`, e.g. right after the previous run's step 5), and that booking-service runs with a check-in window of at most 2 minutes (read from its container), because step 4 would otherwise take 15 minutes.
- Each run creates its own building, numbered after the Demo Halls that already exist (`Demo Hall <n>`, 1 on a fresh stack), so it can run again on the same stack without a clean start. Its rooms carry the run number in their code, like the seed rooms' `A-` and `B-` codes, so the dashboard can tell the runs apart: step 2 creates room `D<n>-101`; step 4 adds `D<n>-102` for the `[no-show]` booking, because both step 4 bookings start at the same time.
- Step 5 counts the bookings created in the demo building through `GET /api/analytics/bookings-per-day?buildingId=` before the stop and after the start, so it passes only when analytics has caught up on exactly the bookings the script created. If the script stops between the stop and the start (a failed booking, Ctrl+C in the pause), an `EXIT` trap starts analytics-service again.
- Step 6 waits up to 30 s for both future bookings of `D<n>-101` to be `CANCELLED`, and checks that the checked-in `[attend]` booking keeps its status, as [booking](./booking.md) specifies.
- The helpers that `demo/warmup.sh` uses too (requests through the gateway, the Keycloak token, bookings, the step 1 checks) are in `demo/lib.sh`.

### Demo warm-up

`demo/warmup.sh` (#145) gives the dashboard a few minutes of real use today, before the demo. Since #162 a fresh stack already has 10 days of [demo history](./simulator.md#stretch-demo-history), so the charts are not empty without it; it was written while that was a no-go, when the no-show rate, Booked vs Used and Top Rooms started empty and step 6 left the no-show rate at 100 %.

- Run it after the last `docker compose down -v` and before the demo. It is optional: the demo does not need it.
- It books in seed rooms, because the demo deletes only a room of its own Demo Hall: `[attend]` bookings in A-101, B-101, B-202 and A-203, and in A-202 an `[attend]` booking followed right away by a `[no-show]` one, so one room is used only part of its booked time. The first ones start 30 s after the script does, and the longest lasts 5 minutes, or N with `--minutes N` (1 to 60). A longer warm-up gives more booked hours, which Booked vs Used and Top Rooms show with one decimal.
- It waits until every booking has ended as its title says (`CHECKED_IN` or `NO_SHOW`), so when the demo starts no warm-up room is in use and Recent Bookings lists the warm-up's bookings as past ones, below the demo's. Then it waits for analytics to apply the warm-up's own events: today's count in Bookings Over Time must include its bookings, and analytics' consumer group must have no lag on `bookings.events` twice in a row (the seeded history already sets the no-show rate and booked hours, so those cannot tell). Then it prints the No-Show Rate, Top Rooms and the booked and used hours, which include the history.
- Like step 1 it checks that the services are healthy and finds out whether the gateway checks tokens. A check-in window over 2 minutes only gets a note, because a booking that ends before its window is decided at its end; step 4 is what needs the short window.
- It stops with exit code 1 when a booking ends otherwise, a service does not answer, or a warm-up room is still booked in its slot (e.g. by a warm-up that was stopped and started again, whose bookings fill the charts by themselves).
- Its bookings count in Bookings Over Time only for today: it books through the API, which cannot create bookings in the past. The earlier days come from the demo history.

## Acceptance criteria

- [x] All five elements render with live data and refresh without page reload.
- [x] The building filter changes every element.
- [x] Analytics being down shows an error banner, and the dashboard recovers by itself.
- [x] `demo/demo.sh` runs all 6 steps green on a clean machine, twice in a row.
- [x] After `demo/warmup.sh` on a fresh stack, the no-show rate, Booked vs Used and Top Rooms show today's data, the no-show rate stays below 100 % after demo step 6, and `demo/demo.sh` still runs all 6 steps green twice in a row.
