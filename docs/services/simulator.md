# Work package: sensor-simulator

**Owner:** Person 5 (also owns [infrastructure](./infrastructure.md)) · **Folder:** `./simulator` · **Database:** none

## Responsibility

Publishes one plausible occupancy reading per existing room every `SIMULATOR_INTERVAL` on `sensors.occupancy` (plus, only if the [demo-history stretch](#stretch-demo-history) is built, one-time historical readings). To be plausible it must know rooms and bookings, which it learns from events ([ADR 0006](../adr/0006-simulator-consumes-events.md)). No REST API besides the actuator health endpoint.

## State

In memory only: rooms (id, capacity, deleted) from `catalog.rooms` and bookings (id, roomId, start, end, expectedAttendees, status, title) from `bookings.events`.

On every start the simulator **seeks both topics to the beginning** and rebuilds this state (fixed consumer group `sensor-simulator`, seek on partition assignment). It starts publishing once it has caught up to the end offsets at startup.

- The seek happens the first time a partition is assigned after start. A later rebalance while running resumes from the committed offsets, so the state never falls back to old snapshots while readings are being published. A partition revoked or lost before the simulator has caught up is replayed from the beginning again, because this run may not have committed anything for it yet.
- Caught up means: every partition assigned at startup has been read up to the end offset it had at assignment time. A record that goes to the dead-letter topic also counts as read, so an invalid last record cannot keep the simulator from publishing; a record that is still being retried does not count yet.
- If the offsets cannot be read at assignment, the simulator exits and compose restarts it, instead of running without ever publishing.
- Because the simulator re-reads everything on every start, an invalid record that stays on a topic is dead-lettered again after each restart. Harmless (the `.DLT` topics are only inspected by humans), but expect repeats there.
- Retries follow [consumer rule 4](../events.md#consumer-rules) like in every other consumer: only a record that Jackson cannot parse or bind (invalid JSON, an unknown `eventType`, a malformed UUID or instant) goes to the DLT after the first attempt. A record that parses but lacks a required field or has an out-of-range value (`capacity` 0, `start >= end`), or that has no value at all, is tried 3 times first, so each such record that stays on a topic delays the catch-up by two retry pauses (4 s with the default `KAFKA_RETRY_BACKOFF`) on every start.
- Applying a snapshot twice gives the same state, so no `processed_event` table is needed ([consumer rule 1](../events.md#consumer-rules)).

## Reading rules (per room, per tick)

1. Deleted rooms get no readings.
2. **No booking in progress** (no `CONFIRMED`/`CHECKED_IN` booking covering now): `peopleCount = 0`, except a small chance (≈ 3 %) of 1–2 people passing through. Inside the slot of a `NO_SHOW` booking it is always `0` (see 3).
3. **Booking in progress:** decide once per booking, deterministically from its id, whether it is a no-show (`NO_SHOW_PROBABILITY`). A booking that is already `CHECKED_IN` always attends, even if `NO_SHOW_PROBABILITY` changed since.
   - No-show: `0` for the whole booking. Once booking has set it `NO_SHOW` (also by its grace fallback), its slot reads `0` whatever the seed or the title says, instead of passers-by, unless another booking covers now: a `NO_SHOW` booking no longer blocks the room, so a booking made into its slot follows its own rule.
   - Attended: the first reading at or after `start` is ≥ 1, so check-in happens well inside the window; afterwards `round(expectedAttendees × uniform(0.7, 1.0))`, capped at room capacity, varying slightly between ticks.
4. **Demo override:** a booking title containing `[no-show]` is always a no-show; `[attend]` always attends. This makes demo step 4 deterministic.

Each live reading has a fresh `eventId`, `timestamp = now`, key = `roomId` ([`events.md`](../events.md)). Historical readings of the demo-history stretch differ, see below.

## Configuration

`SIMULATOR_INTERVAL` (default `PT5S`), `NO_SHOW_PROBABILITY` (default `0.2`), `KAFKA_RETRY_BACKOFF` (pause between the 3 attempts of a failing record before it goes to `<topic>.DLT`, default `PT2S`; the simulator uses it as a fixed pause), Kafka settings. `NO_SHOW_PROBABILITY` must be between 0 and 1; any other value stops the simulator at startup.

## Stretch: demo history

Empty 7- and 14-day charts make a weak demo. Option, decided at M2 and only if the required demo runs end to end: Booking seeds a few days of past bookings, and the simulator backfills matching historical readings with past timestamps once at first start.

**Decision: no-go**, taken at M2 on 2026-12-09 ([#31](https://github.com/slienau/lap-roomflow-hackflow/issues/31)). The fallback from [PLAN.md](../PLAN.md) applies: create bookings early on demo day. [`demo/warmup.sh`](../../demo/warmup.sh) does it ([dashboard](./dashboard.md#demo-warm-up), #145): run after the last `docker compose down -v` and before the demo, it books five `[attend]` bookings and one `[no-show]` booking in **seed rooms** (not rooms the demo deletes), each a few minutes long, and waits until all of them have ended. Then the KPI tiles (no-show rate, utilisation) and the booked-vs-used and top-rooms charts show plausible values, though only for today; the 7- and 14-day charts have no earlier days. Running `demo/demo.sh` instead is not enough: its step 6 deletes the room of its only checked-in booking, so the no-show rate would start at 100 %.

Of the three go criteria only the first held: `demo/demo.sh` ran all 6 steps green twice in a row on the real stack, on the branch of [PR #107](https://github.com/slienau/lap-roomflow-hackflow/pull/107) ([#36](https://github.com/slienau/lap-roomflow-hackflow/issues/36)). Nobody had time set aside for the booking seed, and the catch-up criterion could only be measured after building the seed and the backfill: about a day of work before the code freeze, with the risk the section below describes for demo step 4. The design below stays as a record in case it is picked up as an extension.

The go criteria were: `demo/demo.sh` runs all 6 steps green; the booking owner has time for the seed; and on a fresh `docker compose up`, **booking and analytics** both catch up with the historical readings within 1 minute, measured by running demo step 4 right after `up`.

What each chart needs ([analytics.md](./analytics.md#computation-rules)):

| Chart | Needs |
|---|---|
| Bookings per day (14 days) | `BOOKING_CREATED` events whose `createdAt` lies on past days. No readings. |
| Booked vs used, top rooms, utilisation (7 days) | Past non-cancelled bookings, plus readings with `peopleCount ≥ 1` inside them: each adds `SIMULATOR_INTERVAL` of used time. |
| No-show rate (7 days) | Past bookings with status `CHECKED_IN` or `NO_SHOW`. |

**Booking (seed):** a Flyway migration that inserts past bookings relative to the first start (`now() - interval …`, not fixed dates, so they are never stale) over the last 5–10 days, with statuses already `CHECKED_IN`/`NO_SHOW` and `[history]` in the title, plus one outbox row each, so `BOOKING_CREATED` events with past `createdAt` reach analytics and the simulator. Like catalog's seed, it runs once (Flyway history). Historical readings arrive after live ones of the same room, so booking must store `room_last_reading` as the maximum (`GREATEST`), never let it go back.

**Simulator (historical readings):**
- Per booking, when the simulator applies a booking with `[history]` in the title, status `CHECKED_IN` and `end` in the past: one reading per `SIMULATOR_INTERVAL` in `[start, end)`, with `timestamp` at that past instant and `peopleCount` from the attended rule above. No zero readings: they change no chart. `NO_SHOW` bookings get no readings. This works whenever the seed arrives, before or after the first live tick, so it does not depend on start order (the simulator does not wait for booking).
- Only `[history]` bookings: a real booking that already ended got live readings, and backfilling it would count its used time twice.
- `eventId` is a name-based UUID of (roomId, timestamp). The simulator replays `bookings.events` on every start, so it publishes the same readings again after each restart (also after a crash halfway through); the consumers' `processed_event` tables drop the copies. That holds only while `SIMULATOR_INTERVAL` stays the same: the timestamps lie on the grid `start + k × SIMULATOR_INTERVAL`, so after a change most readings get new `eventId`s and analytics would count the history twice. With demo history loaded, changing `SIMULATOR_INTERVAL` therefore needs `docker compose down -v`; the acceptance criterion on changing the interval is tested without the seed.
- No contract change: these are ordinary `SENSOR_READING` events.

**Cost and risk:** the readings add up quickly, and both consumers of `sensors.occupancy` work through them ahead of live readings in the same partition (3 partitions, so every room shares one with seed rooms):
- Analytics: the live occupancy bars lag.
- Booking: worse, because no check-in happens until it reaches the live readings. With `CHECKIN_WINDOW=PT1M`, the `[attend]` booking of demo step 4 turns `NO_SHOW` by the fallback (`W + NO_SHOW_GRACE`) about 3 minutes after its start if booking is still behind.

So keep the seed small: about 20,000 readings, e.g. 28 attended hours at `PT5S` (12 rooms × 5 days × 2 hours would already be 86,400). The same volume is published again, and deduplicated, after every simulator restart. Measure the catch-up as in the go criterion before deciding; if it is close, demo.sh can wait for it before step 4. Effort: about half a day for the simulator (historical readings and a Testcontainers test), and a few hours for the booking seed.

## Acceptance criteria

- [x] With 12 seed rooms, exactly 12 live readings per interval appear on `sensors.occupancy` (historical readings of the demo-history stretch not counted).
- [x] Changing `SIMULATOR_INTERVAL` in `.env` changes the rate without a rebuild.
- [x] A new room starts receiving readings within one interval after it is created; a deleted room stops.
- [x] Bookings titled `[attend]` end `CHECKED_IN`, bookings titled `[no-show]` end `NO_SHOW`.
- [x] After `docker compose restart sensor-simulator` it resumes with correct room and booking state.

Verified on 2026-12-10 on the real stack: with 18 live rooms every tick had exactly 18 readings from 18 distinct rooms, 5.00 s apart; `SIMULATOR_INTERVAL=PT2S docker compose up -d --no-build sensor-simulator` changed the spacing to 2.00 s (18 readings per tick) and back to 5.00 s after restoring, without a rebuild. A new room getting readings and a deleted room losing them is covered by `ReadingPublisherTests`, and live by `demo/demo.sh` step 4, where the `[attend]` booking in a room created moments before reaches `CHECKED_IN`; "within one interval" follows from the design (every tick reads the current room set) and is not timed by a test. `[attend]`/`[no-show]` ended `CHECKED_IN`/`NO_SHOW` in `demo/demo.sh` step 4 and in `demo/warmup.sh` (5 checked in, 1 no-show). Room and booking state after a restart is covered by `StateRebuildTests` (a room deletion, a room creation and a booking status change while the simulator is down are all in the rebuilt state); `scripts/restart-test.sh --strict --fresh-images` (114 passed, 0 failed, 0 skipped on `main` at acb9d24) adds that after `sensor-simulator` restarts the stack is healthy, its consumer group is back at lag 0 and no dead letters appeared.
