# Work package: sensor-simulator

**Owner:** Person 5 (also owns [infrastructure](./infrastructure.md)) · **Folder:** `./simulator` · **Database:** none

## Responsibility

Publishes one plausible occupancy reading per existing room every `SIMULATOR_INTERVAL` on `sensors.occupancy`. To be plausible it must know rooms and bookings, which it learns from events ([ADR 0006](../adr/0006-simulator-consumes-events.md)). No REST API besides the actuator health endpoint.

## State

In memory only: rooms (id, capacity, deleted) from `catalog.rooms` and bookings (id, roomId, start, end, expectedAttendees, status, title) from `bookings.events`.

On every start the simulator **seeks both topics to the beginning** and rebuilds this state (fixed consumer group `sensor-simulator`, seek on partition assignment). It starts publishing once it has caught up to the end offsets at startup.

- The seek happens the first time a partition is assigned after start. A later rebalance while running resumes from the committed offsets, so the state never falls back to old snapshots while readings are being published. A partition revoked or lost before the simulator has caught up is replayed from the beginning again, because this run may not have committed anything for it yet.
- Caught up means: every partition assigned at startup has been read up to the end offset it had at assignment time. A record that goes to the dead-letter topic also counts as read, so an invalid last record cannot keep the simulator from publishing; a record that is still being retried does not count yet.
- If the offsets cannot be read at assignment, the simulator exits and compose restarts it, instead of running without ever publishing.
- Because the simulator re-reads everything on every start, an invalid record that stays on a topic is dead-lettered again after each restart. Harmless (the `.DLT` topics are only inspected by humans), but expect repeats there.
- Applying a snapshot twice gives the same state, so no `processed_event` table is needed ([consumer rule 1](../events.md#consumer-rules)).

## Reading rules (per room, per tick)

1. Deleted rooms get no readings.
2. **No booking in progress** (no `CONFIRMED`/`CHECKED_IN` booking covering now): `peopleCount = 0`, except a small chance (≈ 3 %) of 1–2 people passing through.
3. **Booking in progress:** decide once per booking, deterministically from its id, whether it is a no-show (`NO_SHOW_PROBABILITY`). A booking that is already `CHECKED_IN` always attends, even if `NO_SHOW_PROBABILITY` changed since.
   - No-show: `0` for the whole booking. Once booking has set it `NO_SHOW` (also by its grace fallback), it reads `0` for the rest of its slot whatever the seed or the title says, and the room does not fall back to passers-by.
   - Attended: the first reading at or after `start` is ≥ 1, so check-in happens well inside the window; afterwards `round(expectedAttendees × uniform(0.7, 1.0))`, capped at room capacity, varying slightly between ticks.
4. **Demo override:** a booking title containing `[no-show]` is always a no-show; `[attend]` always attends. This makes demo step 4 deterministic.

Each reading has a fresh `eventId`, `timestamp = now`, key = `roomId` ([`events.md`](../events.md)).

## Configuration

`SIMULATOR_INTERVAL` (default `PT5S`), `NO_SHOW_PROBABILITY` (default `0.2`), Kafka settings. `NO_SHOW_PROBABILITY` must be between 0 and 1; any other value stops the simulator at startup.

## Stretch: demo history

Empty 7- and 14-day charts make a weak demo. Option, decided at M2 and only if the required demo runs end to end: Booking seeds a few days of past bookings (via outbox, statuses already `CHECKED_IN`/`NO_SHOW`), and the simulator backfills matching historical readings with past timestamps once at first start. Only worth it once the required demo runs end to end.

## Acceptance criteria

- [ ] With 12 seed rooms, exactly 12 readings per interval appear on `sensors.occupancy`.
- [ ] Changing `SIMULATOR_INTERVAL` in `.env` changes the rate without a rebuild.
- [ ] A new room starts receiving readings within one interval after it is created; a deleted room stops.
- [ ] Bookings titled `[attend]` end `CHECKED_IN`, bookings titled `[no-show]` end `NO_SHOW`.
- [ ] After `docker compose restart sensor-simulator` it resumes with correct room and booking state.
