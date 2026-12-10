# Work package: booking-service

**Owner:** Person 2 · **Folder:** `./booking` · **Database:** `booking-db`

This is the critical path: it carries most of the business rules (25 % of the grade) and both sides of the messaging. Start with the overlap/capacity rules and the room replica; check-in comes second.

## Responsibility

Source of truth for Bookings. Enforces overlap and capacity rules against a local **room replica**, reacts to room deletion, and decides check-in vs. no-show from sensor readings.

## API

| Method | Path | Notes |
|---|---|---|
| `GET` | `/bookings?roomId=&from=&to=` | Filters optional. `from`/`to` select bookings that **overlap** `[from, to)`: `end > from` and `start < to`; a single bound applies only its half, and `from ≥ to` matches nothing. Returns bookings of every status, ordered by `start`. |
| `POST` | `/bookings` | Body: `roomId`, `organizer`, `title`, `start`, `end`, `expectedAttendees`. Created as `CONFIRMED`; 201 with a relative `Location: bookings/{id}`, which resolves against the called URI, so it is also correct through the gateway's `/api` prefix. |
| `GET` | `/bookings/{id}` | |
| `PUT` | `/bookings/{id}` | Changes writable fields; rules re-checked against all other active bookings. `roomId` is immutable: a different `roomId` → 400 with a field error (to move a booking, cancel it and create a new one; events are keyed by `roomId`, so a move would split one booking's events across two partitions). Only `CONFIRMED` bookings can be changed. `status` may only be set to `CANCELLED`: that cancels the booking exactly like `DELETE` (`BOOKING_CANCELLED` with `reason = USER`) and ignores every other field in the body: they need not be present or pass validation, but must still be readable (a malformed UUID, time or number is a 400 with a field error, see below). `status` absent or `CONFIRMED` changes the fields; any other value, including an unknown one, → 400 with a field error on `status`. Any other change publishes `BOOKING_UPDATED`. |
| `DELETE` | `/bookings/{id}` | **Cancels** the booking (status `CANCELLED`, `reason = USER`), returns 204. The record stays for analytics ([ADR 0008](../adr/0008-delete-booking-means-cancel.md)). Only `CONFIRMED` bookings can be cancelled; cancelling any other, including an already cancelled one, → 409 `ILLEGAL_STATUS_TRANSITION`. |

Validation (400): `organizer` is an e-mail address; `title` non-blank (≤ 200 chars); `start < end`; `start` not more than 1 minute in the past (on `PUT` only checked when `start` changes, so an ongoing booking can still be edited or cancelled); `expectedAttendees ≥ 1`; `roomId` exists and is not deleted in the replica (`UNKNOWN_ROOM`).

Responses carry the fields of `booking` in the booking events ([`contracts/events/booking-created.json`](../../contracts/events/booking-created.json)): `id`, `roomId`, `organizer`, `title`, `start`, `end`, `expectedAttendees`, `status`, `createdAt`.

A 400 for invalid fields lists every invalid field in `errors`, found in one pass: the field constraints, `start < end` (reported on `end`), a past `start`, a changed `roomId` and an unknown or deleted room (on `PUT` only while the booking is `CONFIRMED`; otherwise it gets 409 `ILLEGAL_STATUS_TRANSITION`). If the room is one of them, the problem also carries `code: UNKNOWN_ROOM`. A value that cannot be read (e.g. an unknown `status`, a malformed UUID or time, a fractional or too large number) is a field error on that field; see [`api.md#error-body`](../api.md#error-body) for why it is reported alone.

Business rules (409, see [`api.md`](../api.md) for codes):

- `CAPACITY_EXCEEDED`: `expectedAttendees > room.capacity`; as many attendees as the capacity are allowed.
- `BOOKING_OVERLAP`: another **active** booking (`CONFIRMED` or `CHECKED_IN`) of the same room overlaps. Intervals are half-open `[start, end)`, so back-to-back bookings are allowed. On `PUT` the booking itself does not count. `detail` names the first conflicting booking (by `start`) with its interval and `id`.
- `ILLEGAL_STATUS_TRANSITION`: e.g. cancelling a `NO_SHOW` booking.

`POST` and `PUT` check in this order and stop at the first failure, so a response carries one `code`: 400 for invalid fields (all of them in one response, as above), then `ILLEGAL_STATUS_TRANSITION` (`PUT` only), then `CAPACITY_EXCEEDED`, then `BOOKING_OVERLAP`. A 409 has no `errors`. `PUT` replaces the whole booking, so it checks capacity against the room's current capacity and overlap against all other active bookings even when, say, only the `title` changes. A cancelling `PUT` and `DELETE` check neither rule.

**Concurrency:** two simultaneous requests for the same slot must not both succeed. Lock the room replica row (`SELECT … FOR UPDATE`) inside the transaction that checks overlap and inserts. The room lookup of the validation is this locking read; the overlap query runs after it as a statement of its own, so under PostgreSQL's default READ COMMITTED it sees the booking of a request that held the lock before. Lock order is the room row first, then booking rows; anything that locks both (such as the `ROOM_DELETED` reaction cancelling bookings) must follow it, or two transactions can deadlock. Stretch: a PostgreSQL exclusion constraint on `(room_id, tstzrange(start, end))` for active bookings.

## Data model

- `booking(id, room_id, organizer, title, start_at, end_at, expected_attendees, status, created_at, updated_at, occupancy_seen boolean)`
- `room_replica(id, building_id, name, capacity, type, deleted boolean, updated_at)`: written only by the `catalog.rooms` consumer.
- `room_last_reading(room_id, reading_at)`: timestamp of the latest processed reading per room, written only by the `sensors.occupancy` consumer. It only moves forward (`GREATEST`): a reading older than the stored one, such as a historical demo reading, never moves it back. No foreign key to `room_replica` (no order across topics).
- `demo_history(id, seeded_at, bookings)`: at most one row, written by the [demo-history seed](#demo-history) when it has run; `bookings` is 0 if it found bookings and skipped.
- `processed_event(event_id, processed_at)`: see [`events.md`](../events.md#consumer-rules).
- `outbox(id, event_id, event_type, topic, event_key, payload, created_at, sent_at)`: the transactional outbox ([ADR 0004](../adr/0004-transactional-outbox.md)). `id` is an identity column and gives the publishing order; `payload` is the event's JSON text (`text`, sent unchanged, [ADR 0009](../adr/0009-events-as-json-strings.md)); `sent_at` is null until the broker acknowledged the record. A partial index covers the unsent rows. Sent rows are kept; nothing deletes them.

Persistence: Spring Data JPA, schema by Flyway. Status changes and the overlap lock use explicit queries (`@Modifying` conditional `UPDATE`, `SELECT … FOR UPDATE`).

## Events

Produces on `bookings.events`: `BOOKING_CREATED`, `BOOKING_UPDATED`, `BOOKING_CANCELLED` (with `reason`), `BOOKING_CHECKED_IN`, `BOOKING_NO_SHOW`.

Publishing (decided in #19):

- Every successful change writes **exactly one** event to the `outbox` in its own transaction: `POST` one `BOOKING_CREATED`, `PUT` one `BOOKING_UPDATED` (also when no field changed), `DELETE` and `PUT` with `status = CANCELLED` one `BOOKING_CANCELLED` with `reason = USER`. A rejected request (400, 404, 409, including a second cancel) writes none. Check-in, no-show and room deletion (#20–#22) publish through the same `BookingEvents.publish`.
- The outbox row is always inserted **after** the statement that locks the booking row (the insert, or the conditional `UPDATE`), in the same transaction. Two events of one booking therefore get their `id` in commit order, and the relay publishes them in that order.
- The event `timestamp` is the booking's `updated_at` after the change; for `BOOKING_CREATED` that equals `createdAt`. `updated_at` never moves backwards (`GREATEST(now, updated_at)` in the conditional updates): the service reads the clock before it locks the row, so of two changes that overtake each other the later one could otherwise carry the older time, and analytics drops a booking event older than the one it stored.
- **Relay** (`OutboxRelay`): every `OUTBOX_POLL_INTERVAL` it reads the unsent rows ordered by `id` and sends them one at a time with key and value unchanged, waiting for the broker's acknowledgement (no own timeout: Kafka's delivery timeout completes the send). Only then is `sent_at` set. The first failure ends the run with a `WARN` naming the `eventId` (never the payload: it holds the organizer's e-mail address); the next run starts again at that row, forever, so a row is never skipped and a broker outage only delays events. No database transaction is held while waiting for the broker. A crash after the acknowledgement and before `sent_at` is set publishes the row again, which idempotent consumers absorb ([ADR 0004](../adr/0004-transactional-outbox.md)).

Consumes:

| Topic | Reaction |
|---|---|
| `catalog.rooms` | Upsert the replica. On `ROOM_DELETED`: set `deleted = true` and cancel every `CONFIRMED` booking of that room with `end > event timestamp` (`reason = ROOM_DELETED`), all in one transaction. This covers upcoming bookings and ongoing ones that have not checked in yet; otherwise the latter would turn `NO_SHOW` because a deleted room gets no readings. `CHECKED_IN` bookings are left alone. The cut-off is the event timestamp, not the processing time, so a late consumer cancels the same bookings. |
| `sensors.occupancy` | Record the reading's timestamp as the room's latest reading (`room_last_reading`, also for rooms not yet in the replica). If `peopleCount ≥ 1` and the timestamp lies in the **check-in window** `[start, min(start + CHECKIN_WINDOW, end))` of a `CONFIRMED` booking of that room, set it `CHECKED_IN`. The window never extends past the booking's end, so people arriving for a back-to-back booking cannot check in the previous one. Readings before `start` never count (the team's reading of the spec's "within 15 minutes of the start"). |

Capacity changes (`ROOM_UPDATED`) do not touch existing bookings; they only affect later requests, including a `PUT` of an existing booking.

Room deletion (decided in #20):

- The replica change of an applied `ROOM_DELETED` is flushed before any booking is touched, so the transaction locks the room row first (lock order above). A duplicate or stale `ROOM_DELETED` cancels nothing.
- The `catalog.rooms` consumer hands the deletion to the booking code as a synchronous Spring application event (`RoomDeleted`), handled inside the consumer's transaction: replica change, dedup mark, cancellations and outbox rows commit or roll back together, and a failure retries the record. (`room` must not depend on `booking`.)
- Each cancellation is the conditional update of [one transition per booking](#check-in-and-no-show); a booking checked in meanwhile is skipped. Bookings are cancelled in order of `start`.
- The cut-off is the event timestamp, but each `BOOKING_CANCELLED` carries the processing time as `timestamp` (the booking's `updated_at`), like every other booking event.

Room replica details (decided in #16; the project skill `kafka-consumer` describes the pattern):

- Every event carries the full room snapshot, so `ROOM_CREATED`, `ROOM_UPDATED` and `ROOM_DELETED` all upsert the row; `ROOM_DELETED` also sets `deleted = true`. A `ROOM_DELETED` for a room the replica has never seen still creates the row, marked deleted. Rows are never removed.
- `updated_at` is the event's `timestamp`. An event older than the stored `updated_at` is marked processed but changes nothing; so is a non-delete event with the same timestamp as a stored deletion, because events with equal timestamps have no order and a deletion is final. Per-room ordering ([consumer rule 5](../events.md#consumer-rules)) normally rules that out; the check protects against a record replayed by hand from `catalog.rooms.DLT`, which could otherwise make a deleted room bookable again.
- `type` is an enum of the specification's three room types (`LECTURE`, `LAB`, `MEETING`). `equipment` is not stored; no booking rule uses it.
- An unknown `eventType` or `type` fails JSON parsing, so like invalid JSON it goes to `catalog.rooms.DLT` after the first attempt. Booking does not upsert unknown event types, because a new type is a contract change.
- A missing `eventId`, `eventType`, `timestamp`, `room`, `room.id`, `room.buildingId`, `room.type`, `room.name` or `room.capacity`, a blank `room.name`, or a `room.capacity` below 1 is retried like any other failure and dead-lettered after the 3rd attempt, as [consumer rule 4](../events.md#consumer-rules) requires. A value that cannot be bound (e.g. an `eventId` that is not a UUID or an unparseable `timestamp`) fails parsing and, like invalid JSON, is dead-lettered after the first attempt.

Both consumers (`catalog.rooms` and `sensors.occupancy`) pause between the 3 attempts for `KAFKA_RETRY_BACKOFF` (default `PT2S`) and then five times that, so 2 s and 10 s: a `booking-db` restart does not dead-letter valid events.

Reading consumer details (decided in #21):

- An unknown `eventType`, invalid JSON or a value that cannot be bound (e.g. a `roomId` that is not a UUID) fails parsing and goes to `sensors.occupancy.DLT` after the first attempt.
- A missing `eventId`, `eventType`, `timestamp`, `roomId` or `peopleCount`, or a `peopleCount` below 0, is retried like any other failure and dead-lettered after the 3rd attempt ([consumer rule 4](../events.md#consumer-rules)).

## Check-in and no-show

Decided here because Booking owns the status ([ADR 0005](../adr/0005-check-in-evaluated-by-booking.md)).

- **Check-in** happens in the `sensors.occupancy` consumer (above).
- **No-show:** a scheduler runs every `NO_SHOW_SWEEP_INTERVAL` and sets a `CONFIRMED` booking to `NO_SHOW` once its window end `W = min(start + CHECKIN_WINDOW, end)` has passed **and** the consumer has caught up to it: the room's `room_last_reading.reading_at ≥ W`. Readings of one room arrive in order, so every reading inside the window has been processed by then. Comparing with the wall clock alone would mark attended bookings `NO_SHOW` whenever the consumer lags, e.g. right after a restart.
- **Fallback:** if no reading at or after `W` arrives (simulator down), the booking turns `NO_SHOW` once `now ≥ W + NO_SHOW_GRACE`. A consumer that lags more than `NO_SHOW_GRACE` behind can therefore still cause a wrong `NO_SHOW`; the default `PT2M` is far above the normal lag.
- The sweep marks each due booking in its own transaction with a conditional update that repeats the due condition, so a booking that a reading checked in, or a `PUT` moved, since the query is skipped.
- **One transition per booking.** The readings consumer, the scheduler, and `PUT`/`DELETE` can change the same booking at the same time. Every status change is a conditional update (`UPDATE booking SET status = ? WHERE id = ? AND status = 'CONFIRMED'`); only when it changed exactly one row is the outbox row written, in the same transaction. Otherwise the change is skipped (consumer, scheduler) or rejected with `409 ILLEGAL_STATUS_TRANSITION` (API). The check-in update also repeats the window condition, so a booking that a concurrent `PUT` moved out of the window is not checked in. This is what guarantees exactly one `BOOKING_CHECKED_IN`, `BOOKING_NO_SHOW` or `BOOKING_CANCELLED` per booking.
- For the live demo, `CHECKIN_WINDOW=PT1M`: a booking starting 30 s from now resolves about 90 s later.

## Demo history

So that a fresh stack looks as if RoomFlow had been in use for 10 days (#162, [simulator.md](./simulator.md#stretch-demo-history)), booking-service seeds past bookings at its first start. It is seeded demo data: every such booking has `[history]` at the end of its title.

- **When:** once, at start-up (`DemoHistorySeeder`, an `ApplicationRunner`), in one transaction that first inserts the `demo_history` row. If the row exists (a restart, or `docker compose down` without `-v`) it does nothing; if the database already has bookings it only writes the row. `DEMO_HISTORY_ENABLED=false` switches it off.
- **What:** `DemoHistoryPlan`, deterministic per day (fixed random seed, relative to today in UTC). It plans the bookings by the day they were made, in the 10 days before today: weekdays pick up from 1 to 4 bookings on the launch day to about 4 to 9, with ups and downs and at least one each; weekend days get 0 or 1. Each booking starts a few hours to five days after it was made (two or three days ahead is moved to Monday when that is a weekend; no weekend is booked in advance), always before today, so today stays free for live data. Rooms are picked with uneven weights (A-202 and B-101 often, B-103 and B-203 rarely), lengths depend on the kind of room (meetings 30 to 90 minutes, labs 45 to 90 minutes, lectures 1 to 2 hours), `expectedAttendees` is 40 to 100 % of the capacity, and no two bookings of a room overlap. About one in five is a no-show; the share differs per day. On 2026-12-10 this gave 33 bookings, 7 of them no-shows. The plan stays small on purpose: every attended booking costs the simulator one reading per `SIMULATOR_INTERVAL`, and booking and analytics have to work through them right after the first start.
- **Real events:** each booking lives the life a live one would. The seeder saves it `CONFIRMED` with its past `createdAt` and publishes `BOOKING_CREATED`; then it sets the final status with the same conditional updates the live paths use, at the time it would have happened: `BOOKING_CHECKED_IN` half a check-in window after the start (at most 1 minute), or `BOOKING_NO_SHOW` at `min(start + CHECKIN_WINDOW, end) + NO_SHOW_GRACE`, as the sweep does without readings. The events are written through `BookingEvents` into the outbox in the order of their timestamps, so the relay publishes them on `bookings.events` exactly like live ones (event `timestamp` = `updated_at`). Analytics, the simulator and notification get the history only from these events; nothing writes into their databases.
- **Readings:** the simulator backfills the readings of the checked-in ones ([simulator.md](./simulator.md#stretch-demo-history)). They are older than the live readings, so `room_last_reading` keeps the newer time (`GREATEST`), and they check nothing in, because the history bookings are no longer `CONFIRMED`.
- **No mails:** notification sends no mail for events from before today of bookings marked `[history]` ([notification.md](./notification.md#rules)); it still records their events as processed. MailHog starts empty.

## Configuration

`CHECKIN_WINDOW`, `NO_SHOW_SWEEP_INTERVAL`, `NO_SHOW_GRACE` (see [`architecture.md`](../architecture.md#shared-configuration-variables)), `KAFKA_RETRY_BACKOFF` (first pause between consumer retries, default `PT2S`, [above](#events)), `OUTBOX_POLL_INTERVAL` (pause between two runs of the outbox relay, default `PT0.5S`, [above](#events)), `DEMO_HISTORY_ENABLED` (seed the [demo history](#demo-history) at the first start, default `true`), plus datasource and Kafka settings.

Spring Boot's scheduler has **one thread** by default, and the outbox relay blocks it while the broker is down (each send waits up to Kafka's delivery timeout). The no-show sweep must not wait behind it, so the scheduler has two threads (`spring.task.scheduling.pool.size: 2`, #22).

## Acceptance criteria

- [x] A booking for a room created a moment ago in Catalog is accepted without any HTTP call to Catalog.
- [x] Overlapping booking → 409 `BOOKING_OVERLAP`; back-to-back → 201.
- [x] Too many attendees → 409 `CAPACITY_EXCEEDED`.
- [x] `PUT` with a different `roomId` → 400.
- [x] Two concurrent identical requests: exactly one 201, one 409 (integration test).
- [x] Deleting a room cancels its bookings that have not ended and are not checked in, and publishes one `BOOKING_CANCELLED` each.
- [x] With the simulator running, one booking ends `CHECKED_IN` and another `NO_SHOW` (demo step 4).
- [x] Replaying the same `catalog.rooms` or `sensors.occupancy` event twice changes nothing (test using `contracts/events/`).
- [x] `docker compose restart booking-service` during traffic loses no events, and an attended booking whose window ends during the restart still ends `CHECKED_IN`.
- [x] A reading and the no-show sweep hitting the same booking at once publish exactly one status event (integration test).
- [x] A no-show booking followed back-to-back by an attended one stays `NO_SHOW`.
- [x] On a fresh stack the demo history is seeded once: every `[history]` booking publishes `BOOKING_CREATED` and then `BOOKING_CHECKED_IN` or `BOOKING_NO_SHOW` on `bookings.events`, in the shape of `contracts/events/`, and a restart adds nothing (#162).

