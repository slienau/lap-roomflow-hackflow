# Work package: sensor-simulator

**Owner:** Person 5 (also owns [infrastructure](./infrastructure.md) and [notification](./notification.md)) · **Folder:** `./simulator` · **Database:** none

## Responsibility

Publishes one plausible occupancy reading per existing room every `SIMULATOR_INTERVAL` on `sensors.occupancy`. To be plausible it must know rooms and bookings, which it learns from events ([ADR 0006](../adr/0006-simulator-consumes-events.md)). No REST API besides the actuator health endpoint.

## State

In memory only: rooms (id, capacity, deleted) from `catalog.rooms` and bookings (id, roomId, start, end, expectedAttendees, status, title) from `bookings.events`.

On every start the simulator **seeks both topics to the beginning** and rebuilds this state (fixed consumer group `sensor-simulator`, seek on partition assignment). It starts publishing once it has caught up to the end offsets at startup.

## Reading rules (per room, per tick)

1. Deleted rooms get no readings.
2. **No booking in progress** (no `CONFIRMED`/`CHECKED_IN` booking covering now): `peopleCount = 0`, except a small chance (≈ 3 %) of 1–2 people passing through.
3. **Booking in progress:** decide once per booking, deterministically from its id, whether it is a no-show (`NO_SHOW_PROBABILITY`).
   - No-show: `0` for the whole booking.
   - Attended: the first reading at or after `start` is ≥ 1, so check-in happens well inside the window; afterwards `round(expectedAttendees × uniform(0.7, 1.0))`, capped at room capacity, varying slightly between ticks.
4. **Demo override:** a booking title containing `[no-show]` is always a no-show; `[attend]` always attends. This makes demo step 4 deterministic.

Each reading has a fresh `eventId`, `timestamp = now`, key = `roomId` ([`events.md`](../events.md)).

## Configuration

`SIMULATOR_INTERVAL` (default `PT5S`), `NO_SHOW_PROBABILITY` (default `0.2`), Kafka settings.

## Stretch: demo history

Empty 7- and 14-day charts make a weak demo. Option, to be decided on day 2: Booking seeds a few days of past bookings (via outbox, statuses already `CHECKED_IN`/`NO_SHOW`), and the simulator backfills matching historical readings with past timestamps once at first start. Only worth it once the required demo runs end to end.

## Acceptance criteria

- [ ] With 12 seed rooms, exactly 12 readings per interval appear on `sensors.occupancy`.
- [ ] Changing `SIMULATOR_INTERVAL` in `.env` changes the rate without a rebuild.
- [ ] A new room starts receiving readings within one interval after it is created; a deleted room stops.
- [ ] Bookings titled `[attend]` end `CHECKED_IN`, bookings titled `[no-show]` end `NO_SHOW`.
- [ ] After `docker compose restart sensor-simulator` it resumes with correct room and booking state.
