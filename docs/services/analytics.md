# Work package: analytics-service

**Owner:** Person 3 · **Folder:** `./analytics` · **Database:** `analytics-db` (PostgreSQL)

## Responsibility

Builds a read model **only from events** (`catalog.rooms`, `bookings.events`, `sensors.occupancy`) and serves the KPIs the dashboard needs. Never calls another service and never reads another service's database.

## API

All endpoints are `GET`, accept an optional `buildingId` filter, and return JSON shaped for the chart that uses it. Definitions of the numbers are in [`GLOSSARY.md`](../../GLOSSARY.md); computation rules below.

| Path | Response | Dashboard element |
|---|---|---|
| `/analytics/kpis` | `{ rooms, bookingsToday, roomsOccupiedNow, noShowRate7d }` | KPI tiles |
| `/analytics/occupancy` | `[{ roomId, roomName, buildingId, capacity, peopleCount, occupancyRatio, readingAt }]` | Live occupancy bars |
| `/analytics/bookings-per-day?days=14` | `[{ date, count }]`, one entry per day incl. zeros, oldest first | Line chart |
| `/analytics/booked-vs-used?days=7` | `[{ roomId, roomName, bookedHours, usedHours }]` | Grouped bars |
| `/analytics/top-rooms?days=7&limit=5` | `[{ roomId, roomName, bookingCount, bookedHours, utilisation }]` | Table |

`noShowRate7d` and `utilisation` are fractions `0.0–1.0` (the dashboard formats them as %); `null` when the denominator is 0.

Query parameter bounds: `days` must be in `1–365`; `limit` must be in `1–100`. Out-of-range values return `400 Bad Request` with RFC 9457 Problem Details and an `errors` array.

Every other error is Problem Details too ([api.md](../api.md#error-body)): an unknown path answers `404`, `POST`, `PUT`, `PATCH` and `DELETE` answer `405`, and an unexpected failure answers `500` with the detail `Unexpected error`, never the exception message.

The [live updates extension](./live-updates.md#stream-contract) adds one endpoint that returns no JSON and takes no `buildingId`: `GET /analytics/stream`, a Server-Sent Events stream of change signals. Its rules are in [that work package](./live-updates.md#analytics-sending-signals).

## Read model (proposal)

- `room(id, building_id, name, capacity, deleted)`
- `booking(id, room_id, start_at, end_at, status, created_at)`: latest snapshot per booking.
- `room_current_occupancy(room_id, people_count, reading_at)`
- `occupancy_reading(event_id, room_id, measured_at, occupied_seconds)`: one row per occupied reading. Holds only facts from `sensors.occupancy`; which readings fall inside a booking is decided at query time ([`events.md`](../events.md#consumer-rules), rule 6). Precomputing an "in booking" counter per reading would lose every reading processed before its booking's event, which is the normal case when analytics catches up after downtime.
- `processed_event(event_id, processed_at)`

Persistence: `JdbcClient` with plain SQL (the KPIs are aggregations and time-window joins), schema by Flyway.

No foreign keys between these tables: events from different topics arrive in no guaranteed order, so a booking may be seen before its room.

## Computation rules

- **Day buckets** use `CAMPUS_TIMEZONE`.
- **rooms:** rooms not deleted.
- **bookingsToday:** bookings whose `start` falls on today, status ≠ `CANCELLED`.
- **roomsOccupiedNow:** rooms whose latest reading has `peopleCount ≥ 1` and is younger than `3 × SIMULATOR_INTERVAL`.
- **noShowRate7d:** `NO_SHOW / (CHECKED_IN + NO_SHOW)` over bookings with `start` in the last 7 days.
- **bookings-per-day:** count of `BOOKING_CREATED` by `createdAt` day (cancelled ones still count; they were created).
- **bookedHours:** sum of the parts of non-cancelled bookings that overlap `[now − days, now)`.
- **usedHours:** each reading with `peopleCount ≥ 1` adds `SIMULATOR_INTERVAL` seconds of occupied time to its room and minute; summed over `[now − days, now)`.
- **utilisation:** occupied time **inside** non-cancelled bookings ÷ booked time, over the requested window (`days`, default 7), so it never exceeds 100 %. Computed at query time by joining `occupancy_reading` with `booking`: a reading counts when its `measured_at` lies in `[start, end)` of a non-cancelled booking of that room.
- **top-rooms:** ordered by `bookingCount` (non-cancelled bookings starting in the window), ties broken by `bookedHours`.
- Deleted rooms disappear from every view except `bookings-per-day`.

## Acceptance criteria

- [x] Every endpoint answers in < 200 ms with seed data plus a few hours of readings.
- [x] Every endpoint honours `buildingId`.
- [x] Demo step 5: stop analytics, create bookings, restart it: the dashboard shows them within one refresh.
- [x] Processing the same event twice does not change any number (test with `contracts/events/`).
- [x] A message that cannot be deserialized (e.g. invalid JSON on `bookings.events`) goes straight to `bookings.events.DLT` without retries, and processing continues.
- [x] A message that throws in the listener is attempted 3 times, then goes to the DLT, and processing continues.
- [x] Readings processed before their booking's `BOOKING_CREATED` (e.g. after a restart) still count towards that booking's utilisation.

