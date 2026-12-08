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
3. **Booking in progress:** decide once per booking, deterministically from its id, whether it is a no-show (`NO_SHOW_PROBABILITY`).
   - No-show: `0` for the whole booking.
   - Attended: the first reading at or after `start` is ≥ 1, so check-in happens well inside the window; afterwards `round(expectedAttendees × uniform(0.7, 1.0))`, capped at room capacity, varying slightly between ticks.
4. **Demo override:** a booking title containing `[no-show]` is always a no-show; `[attend]` always attends. This makes demo step 4 deterministic.

Each reading has a fresh `eventId`, `timestamp = now`, key = `roomId` ([`events.md`](../events.md)).

## Configuration

`SIMULATOR_INTERVAL` (default `PT5S`), `NO_SHOW_PROBABILITY` (default `0.2`), Kafka settings.

## Stretch: demo history

Empty 7- and 14-day charts make a weak demo. Option, decided at M2 and only if the required demo runs end to end: Booking seeds a few days of past bookings, and the simulator backfills matching historical readings with past timestamps once at first start.

**Decision:** open, taken at M2 ([#31](https://github.com/slienau/lap-roomflow-hackflow/issues/31)). Go only if all three hold: `demo/demo.sh` runs all 6 steps green; the booking owner has time for the seed; the backfill's catch-up time, measured on a clean start, is under 1 minute. Otherwise the fallback from [PLAN.md](../PLAN.md) applies: create bookings early on demo day.

What each chart needs ([analytics.md](./analytics.md#computation-rules)):

| Chart | Needs |
|---|---|
| Bookings per day (14 days) | `BOOKING_CREATED` events whose `createdAt` lies on past days. No readings. |
| Booked vs used, top rooms, utilisation (7 days) | Past non-cancelled bookings, plus readings with `peopleCount ≥ 1` inside them: each adds `SIMULATOR_INTERVAL` of used time. |
| No-show rate (7 days) | Past bookings with status `CHECKED_IN` or `NO_SHOW`. |

**Booking (seed):** a Flyway migration that inserts past bookings relative to the first start (`now() - interval …`, not fixed dates, so they are never stale) over the last 5–10 days, with statuses already `CHECKED_IN`/`NO_SHOW`, plus one outbox row each, so `BOOKING_CREATED` events with past `createdAt` reach analytics and the simulator. Like catalog's seed, it runs once (Flyway history).

**Simulator (backfill), once caught up and before the first live tick:**
- Only on a first start, i.e. `sensors.occupancy` is empty (every partition has beginning offset = end offset). After `docker compose down -v` that is true; after a restart it is not, so the backfill never runs twice.
- For every `CHECKED_IN` booking that has already ended, one reading per `SIMULATOR_INTERVAL` in `[start, end)`, with `timestamp` at that past instant and `peopleCount` from the attended rule above. No zero readings: they change no chart. `NO_SHOW` bookings get no readings.
- `eventId` is a name-based UUID of (roomId, timestamp), so if the backfill is ever published twice, the consumers' `processed_event` tables drop the copies.
- Published before the first live reading, so each room's readings stay in timestamp order, which booking's `room_last_reading` relies on.
- No contract change: these are ordinary `SENSOR_READING` events.

**Cost and risk:** the readings add up quickly. 12 rooms × 5 days × 2 attended hours = 120 h = 86,400 readings at `PT5S`. Analytics processes them ahead of the live readings in the same partitions, so the live occupancy bars lag until it has caught up. Keep the seed small and measure that delay before deciding. Effort: about half a day for the simulator (backfill and a Testcontainers test), and a few hours for the booking seed.

## Acceptance criteria

- [ ] With 12 seed rooms, exactly 12 readings per interval appear on `sensors.occupancy`.
- [ ] Changing `SIMULATOR_INTERVAL` in `.env` changes the rate without a rebuild.
- [ ] A new room starts receiving readings within one interval after it is created; a deleted room stops.
- [ ] Bookings titled `[attend]` end `CHECKED_IN`, bookings titled `[no-show]` end `NO_SHOW`.
- [ ] After `docker compose restart sensor-simulator` it resumes with correct room and booking state.
