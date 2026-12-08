# Work package: analytics-service

**Owner:** Person 3 · **Folder:** `./analytics` · **Database:** `analytics-db` (PostgreSQL)

## Responsibility

Builds a read model **only from events** (`catalog.rooms`, `bookings.events`, `sensors.occupancy`) and serves the KPIs the dashboard needs. Never calls another service and never reads another service's database.

## API

All endpoints are `GET`, accept an optional `buildingId` filter, and return JSON shaped for the chart that uses it. Definitions of the numbers are in [`GLOSSARY.md`](../../GLOSSARY.md); computation rules below.

| Path | Response | Dashboard element |
|---|---|---|
| `/analytics/kpis` | `{ rooms, bookingsToday, roomsOccupiedNow, noShowRate7d }` | KPI tiles |
| `/analytics/occupancy` | `[{ roomId, roomName, buildingId, capacity, peopleCount, occupancyRatio, measuredAt }]` | Live occupancy bars |
| `/analytics/bookings-per-day?days=14` | `[{ date, count }]`, one entry per day incl. zeros, oldest first | Line chart |
| `/analytics/booked-vs-used?days=7` | `[{ roomId, roomName, bookedHours, usedHours }]` | Grouped bars |
| `/analytics/top-rooms?days=7&limit=5` | `[{ roomId, roomName, bookingCount, bookedHours, utilisation }]` | Table |

`noShowRate7d` and `utilisation` are fractions `0.0–1.0` (the dashboard formats them as %); `null` when the denominator is 0.

## Read model (proposal)

- `room(id, building_id, name, capacity, deleted)`
- `booking(id, room_id, start_at, end_at, status, created_at)`: latest snapshot per booking.
- `room_current_occupancy(room_id, people_count, measured_at)`
- `room_hourly_usage(room_id, hour_start, occupied_seconds, occupied_seconds_in_booking)`: incremented per reading.
- `processed_event(event_id, processed_at)`

No foreign keys between these tables: events from different topics arrive in no guaranteed order, so a booking may be seen before its room.

## Computation rules

- **Day buckets** use `CAMPUS_TIMEZONE`.
- **rooms:** rooms not deleted.
- **bookingsToday:** bookings whose `start` falls on today, status ≠ `CANCELLED`.
- **roomsOccupiedNow:** rooms whose latest reading has `peopleCount ≥ 1` and is younger than `3 × SIMULATOR_INTERVAL`.
- **noShowRate7d:** `NO_SHOW / (CHECKED_IN + NO_SHOW)` over bookings with `start` in the last 7 days.
- **bookings-per-day:** count of `BOOKING_CREATED` by `createdAt` day (cancelled ones still count; they were created).
- **bookedHours:** sum of the parts of non-cancelled bookings that overlap `[now − days, now)`.
- **usedHours:** each reading with `peopleCount ≥ 1` adds `SIMULATOR_INTERVAL` seconds of occupied time to its room and hour; summed over `[now − days, now)`.
- **utilisation:** occupied time **inside** non-cancelled bookings ÷ booked time, last 7 days.
- **top-rooms:** ordered by `bookingCount` (non-cancelled bookings starting in the window), ties broken by `bookedHours`.
- Deleted rooms disappear from every view except `bookings-per-day`.

## Acceptance criteria

- [ ] Every endpoint answers in < 200 ms with seed data plus a few hours of readings.
- [ ] Every endpoint honours `buildingId`.
- [ ] Demo step 5: stop analytics, create bookings, restart it: the dashboard shows them within one refresh.
- [ ] Processing the same event twice does not change any number (test with `contracts/events/`).
- [ ] A poison message (e.g. invalid JSON on `bookings.events`) ends up in `bookings.events.DLT` after 3 attempts and processing continues.

## Open questions

- "Most booked": by booking count (proposal) or booked hours?
- Should `utilisation` count occupancy outside bookings? Proposal: no, otherwise it can exceed 100 %.
