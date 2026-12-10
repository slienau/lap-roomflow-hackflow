# Work package: sensor-simulator

**Owner:** Person 5 (also owns [infrastructure](./infrastructure.md)) · **Folder:** `./simulator` · **Database:** none

## Responsibility

Publishes one plausible occupancy reading per existing room every `SIMULATOR_INTERVAL` on `sensors.occupancy` (plus the historical readings of the [demo history](#stretch-demo-history)). To be plausible it must know rooms and bookings, which it learns from events ([ADR 0006](../adr/0006-simulator-consumes-events.md)). No REST API besides the actuator health endpoint.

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
2. **No booking in progress** (no `CONFIRMED`/`CHECKED_IN` booking covering now): `peopleCount = 0`, except a small chance (≈ 3 %) of 1–2 people passing through. Inside the slot of a `NO_SHOW` booking it is always `0` (see 3).
3. **Booking in progress:** decide once per booking, deterministically from its id, whether it is a no-show (`NO_SHOW_PROBABILITY`). A booking that is already `CHECKED_IN` always attends, even if `NO_SHOW_PROBABILITY` changed since.
   - No-show: `0` for the whole booking. Once booking has set it `NO_SHOW` (also by its grace fallback), its slot reads `0` whatever the seed or the title says, instead of passers-by, unless another booking covers now: a `NO_SHOW` booking no longer blocks the room, so a booking made into its slot follows its own rule.
   - Attended: the first reading at or after `start` is ≥ 1, so check-in happens well inside the window; afterwards `round(expectedAttendees × uniform(0.7, 1.0))`, capped at room capacity, varying slightly between ticks.
4. **Demo override:** a booking title containing `[no-show]` is always a no-show; `[attend]` always attends. This makes demo step 4 deterministic.

Each live reading has a fresh `eventId`, `timestamp = now`, key = `roomId` ([`events.md`](../events.md)). Historical readings of the demo-history stretch differ, see below.

## Configuration

`SIMULATOR_INTERVAL` (default `PT5S`), `NO_SHOW_PROBABILITY` (default `0.2`), `KAFKA_RETRY_BACKOFF` (pause between the 3 attempts of a failing record before it goes to `<topic>.DLT`, default `PT2S`; the simulator uses it as a fixed pause), Kafka settings. `NO_SHOW_PROBABILITY` must be between 0 and 1; any other value stops the simulator at startup.

## Stretch: demo history

Empty 7- and 14-day charts make a weak demo. Booking seeds 10 days of past bookings at its first start, and the simulator backfills matching historical readings with past timestamps, so a fresh `docker compose up --build` shows a campus that has used RoomFlow for 10 days, with no manual step. All of it is seeded demo data, marked `[history]` in the booking titles.

**Decision history:** no-go at M2 on 2026-12-09 ([#31](https://github.com/slienau/lap-roomflow-hackflow/issues/31)): of the three go criteria only the first held (`demo/demo.sh` green), nobody had time set aside for the seed, and the backfill was a risk for demo step 4. [`demo/warmup.sh`](../../demo/warmup.sh) became the fallback. On 2026-12-10 the dashboard owner asked for it after all, because Bookings Over Time stays empty before today even after the warm-up; built in [#162](https://github.com/slienau/lap-roomflow-hackflow/issues/162) after the M3 code freeze, as a freeze exception for the team to accept. The warm-up stays optional.

What each chart needs ([analytics.md](./analytics.md#computation-rules)):

| Chart | Needs |
|---|---|
| Bookings per day (14 days) | `BOOKING_CREATED` events whose `createdAt` lies on past days. No readings. |
| Booked vs used, top rooms, utilisation (7 days) | Past non-cancelled bookings, plus readings with `peopleCount ≥ 1` inside them: each adds `SIMULATOR_INTERVAL` of used time. |
| No-show rate (7 days) | Past bookings with status `CHECKED_IN` or `NO_SHOW`. |

**Booking (seed):** [booking.md](./booking.md#demo-history). About 30 to 40 bookings over the 10 days before today (33 on 2026-12-10), each made a few hours to five days before it took place, with `BOOKING_CREATED` and then `BOOKING_CHECKED_IN` or `BOOKING_NO_SHOW` published through booking's outbox like live events; about one in five is a no-show. Built as a one-time start-up seeder guarded by a marker row instead of the Flyway migration first planned: it writes the events with booking's own `BookingEvents` and status updates, so their payloads cannot drift from live ones, and SQL could not build them that safely. `room_last_reading` keeps the maximum (`GREATEST`), so historical readings never move it back.

**Simulator (historical readings):** `HistoryBackfill`, called at the start of every tick once the state has caught up.
- For each booking with `[history]` in the title, status `CHECKED_IN` and `end` in the past: one reading per `SIMULATOR_INTERVAL` from `start` for as long as the room was in use, with `timestamp` at that past instant and `peopleCount` from the attended rule above. About 60 % of the bookings use their whole slot; the others end early, after half to nine tenths of it, so utilisation varies; both are decided from the booking id, like the no-show decision. No zero readings: they change no chart. `NO_SHOW` bookings get none. This works whenever the seed arrives, before or after the first live tick, so it does not depend on start order. A booking whose room is not known yet waits for it.
- Only the seed's bookings: their title ends with ` [history]` and their `CHECKED_IN` event was published at least an hour after its own `timestamp`, which only the seed does (a live event leaves booking's outbox within a second). A real booking that already ended got live readings, and backfilling it would count its used time twice, also when a user titled it "... [history]".
- `eventId` is a name-based UUID of (roomId, timestamp). The simulator replays `bookings.events` on every start, so it publishes the same readings again after each restart; the consumers' `processed_event` tables drop the copies. That holds only while `SIMULATOR_INTERVAL` stays the same: the timestamps lie on the grid `start + k × SIMULATOR_INTERVAL`, so after a change most readings get new `eventId`s and analytics would count the history twice. With the demo history loaded, changing `SIMULATOR_INTERVAL` therefore needs `docker compose down -v`; the acceptance criterion on changing the interval is tested without the seed.
- At most 36 hours of attended time per run (`HistoryBackfill.MAX_USED_TIME`), which is 26,000 readings at the default `PT5S` and scales with `SIMULATOR_INTERVAL`, so a shorter interval does not silently drop history; a booking that would exceed it gets none and a `WARN`. The plan stays below it on every day even if every attended booking used its whole slot (`DemoHistoryPlanTests`), so the cap never cuts one off: 13,995 readings at `PT5S` on 2026-12-10. Readings cannot be coarser than `SIMULATOR_INTERVAL`, because analytics counts each one as that much use; the history is kept small instead, and a shorter interval means proportionally more readings to catch up with.
- Consumers keep each room's newest reading by its timestamp (booking: `GREATEST`; analytics: `room_current_occupancy` only takes a newer `measured_at`), so a historical reading never makes a live room look stale.
- No contract change: these are ordinary `SENSOR_READING` events.

**Cost and risk:** both consumers of `sensors.occupancy` work through the historical readings ahead of later live readings in the same partition (3 partitions, so every room shares one with seed rooms): analytics' live bars and booking's check-ins lag until they have caught up, also after every simulator restart. With `CHECKIN_WINDOW=PT1M` an `[attend]` booking would turn `NO_SHOW` by the fallback (`W + NO_SHOW_GRACE`) if booking were still behind about 3 minutes after its start. Measured on 2026-12-10 on a fresh stack with `CHECKIN_WINDOW=PT1M`, `demo/demo.sh` started the moment `docker compose up --build --wait` returned: the simulator sent the 13,995 historical readings within its first two ticks, booking had worked through them about 45 s later and analytics about 35 s later, and step 4's `[attend]` booking was checked in within 2 s of its start, while booking was still catching up.

## Acceptance criteria

- [x] With 12 seed rooms, exactly 12 live readings per interval appear on `sensors.occupancy` (historical readings of the demo-history stretch not counted).
- [x] Changing `SIMULATOR_INTERVAL` in `.env` changes the rate without a rebuild.
- [x] A new room starts receiving readings within one interval after it is created; a deleted room stops.
- [x] Bookings titled `[attend]` end `CHECKED_IN`, bookings titled `[no-show]` end `NO_SHOW`.
- [x] After `docker compose restart sensor-simulator` it resumes with correct room and booking state.

Verified on 2026-12-10 on the real stack: with 18 live rooms every tick had exactly 18 readings from 18 distinct rooms, 5.00 s apart; `SIMULATOR_INTERVAL=PT2S docker compose up -d --no-build sensor-simulator` changed the spacing to 2.00 s (18 readings per tick) and back to 5.00 s after restoring, without a rebuild. A new room getting readings and a deleted room losing them is covered by `ReadingPublisherTests`, and live by `demo/demo.sh` step 4, where the `[attend]` booking in a room created moments before reaches `CHECKED_IN`; "within one interval" follows from the design (every tick reads the current room set) and is not timed by a test. `[attend]`/`[no-show]` ended `CHECKED_IN`/`NO_SHOW` in `demo/demo.sh` step 4 and in `demo/warmup.sh` (5 checked in, 1 no-show). Room and booking state after a restart is covered by `StateRebuildTests` (a room deletion, a room creation and a booking status change while the simulator is down are all in the rebuilt state); `scripts/restart-test.sh --strict --fresh-images` (114 passed, 0 failed, 0 skipped on `main` at acb9d24) adds that after `sensor-simulator` restarts the stack is healthy, its consumer group is back at lag 0 and no dead letters appeared.
