# Work package: booking-service

**Owner:** Person 2 · **Folder:** `./booking` · **Database:** `booking-db`

This is the critical path: it carries most of the business rules (25 % of the grade) and both sides of the messaging. Start with the overlap/capacity rules and the room replica; check-in comes second.

## Responsibility

Source of truth for Bookings. Enforces overlap and capacity rules against a local **room replica**, reacts to room deletion, and decides check-in vs. no-show from sensor readings.

## API

| Method | Path | Notes |
|---|---|---|
| `GET` | `/bookings?roomId=&from=&to=` | Filters optional. `from`/`to` select bookings that **overlap** `[from, to)`. |
| `POST` | `/bookings` | Body: `roomId`, `organizer`, `title`, `start`, `end`, `expectedAttendees`. Created as `CONFIRMED`. |
| `GET` | `/bookings/{id}` | |
| `PUT` | `/bookings/{id}` | Changes writable fields; rules re-checked against all other active bookings. `status` may only be set to `CANCELLED`. Only `CONFIRMED` bookings can be changed. |
| `DELETE` | `/bookings/{id}` | **Cancels** the booking (status `CANCELLED`, `reason = USER`), returns 204. The record stays for analytics ([ADR 0008](../adr/0008-delete-booking-means-cancel.md)). |

Validation (400): `organizer` is an e-mail address; `title` non-blank (≤ 200 chars); `start < end`; `start` not more than 1 minute in the past; `expectedAttendees ≥ 1`; `roomId` exists and is not deleted in the replica (`UNKNOWN_ROOM`).

Business rules (409, see [`api.md`](../api.md) for codes):

- `CAPACITY_EXCEEDED`: `expectedAttendees > room.capacity`.
- `BOOKING_OVERLAP`: another **active** booking (`CONFIRMED` or `CHECKED_IN`) of the same room overlaps. Intervals are half-open `[start, end)`, so back-to-back bookings are allowed.
- `ILLEGAL_STATUS_TRANSITION`: e.g. cancelling a `NO_SHOW` booking.

**Concurrency:** two simultaneous requests for the same slot must not both succeed. Lock the room replica row (`SELECT … FOR UPDATE`) inside the transaction that checks overlap and inserts. Stretch: a PostgreSQL exclusion constraint on `(room_id, tstzrange(start, end))` for active bookings.

## Data model

- `booking(id, room_id, organizer, title, start_at, end_at, expected_attendees, status, created_at, updated_at, occupancy_seen boolean)`
- `room_replica(id, building_id, name, capacity, type, deleted boolean, updated_at)`: written only by the `catalog.rooms` consumer.
- `processed_event(event_id, processed_at)` and `outbox(...)`: see [`events.md`](../events.md).

## Events

Produces on `bookings.events`: `BOOKING_CREATED`, `BOOKING_UPDATED`, `BOOKING_CANCELLED` (with `reason`), `BOOKING_CHECKED_IN`, `BOOKING_NO_SHOW`.

Consumes:

| Topic | Reaction |
|---|---|
| `catalog.rooms` | Upsert the replica. On `ROOM_DELETED`: set `deleted = true` and cancel every active booking of that room with `start > event timestamp` (`reason = ROOM_DELETED`), all in one transaction. Ongoing bookings are left alone. |
| `sensors.occupancy` | If `peopleCount ≥ 1` and the reading's timestamp lies in the **check-in window** `[start, start + CHECKIN_WINDOW)` of a `CONFIRMED` booking of that room, set it `CHECKED_IN`. |

Capacity changes (`ROOM_UPDATED`) do not touch existing bookings; they only affect new requests.

## Check-in and no-show

Decided here because Booking owns the status ([ADR 0005](../adr/0005-check-in-evaluated-by-booking.md)).

- **Check-in** happens in the `sensors.occupancy` consumer (above).
- **No-show:** a scheduler runs every `NO_SHOW_SWEEP_INTERVAL` and sets every `CONFIRMED` booking with `start + CHECKIN_WINDOW ≤ now` to `NO_SHOW`.
- Each transition writes the outbox row in the same transaction as the status change, so exactly one `BOOKING_CHECKED_IN` or `BOOKING_NO_SHOW` is published per booking.
- For the live demo, `CHECKIN_WINDOW=PT1M`: a booking starting 30 s from now resolves about 90 s later.

## Configuration

`CHECKIN_WINDOW`, `NO_SHOW_SWEEP_INTERVAL` (see [`architecture.md`](../architecture.md#shared-configuration-variables)), plus datasource and Kafka settings.

## Acceptance criteria

- [ ] A booking for a room created a moment ago in Catalog is accepted without any HTTP call to Catalog.
- [ ] Overlapping booking → 409 `BOOKING_OVERLAP`; back-to-back → 201.
- [ ] Too many attendees → 409 `CAPACITY_EXCEEDED`.
- [ ] Two concurrent identical requests: exactly one 201, one 409 (integration test).
- [ ] Deleting a room cancels its future bookings and publishes one `BOOKING_CANCELLED` each.
- [ ] With the simulator running, one booking ends `CHECKED_IN` and another `NO_SHOW` (demo step 4).
- [ ] Replaying the same `catalog.rooms` or `sensors.occupancy` event twice changes nothing (test using `contracts/events/`).
- [ ] `docker compose restart booking-service` during traffic loses no events.

## Open questions

- Should `PUT` allow moving a booking to another room? Proposal: yes, same rules apply.
