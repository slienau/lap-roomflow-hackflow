# Events and Messaging

All coordination between services goes through three Kafka topics. This document is the **event contract**. Example payloads for every event type live in [`contracts/events/`](../contracts/events/); every consumer has a test that deserializes them ([ADR 0003](./adr/0003-contracts-as-json-examples.md)).

Changing anything in this file or in `contracts/` is a **contract change**: one PR that updates the doc, the examples, and gets a review from the owner of every consumer.

## Topics

| Topic | Key | Producer | Consumers (consumer group) | Event types |
|---|---|---|---|---|
| `catalog.rooms` | `roomId` | catalog-service | `booking-service`, `analytics-service`, `sensor-simulator`, `notification-service` (extension, optional, room names) | `ROOM_CREATED`, `ROOM_UPDATED`, `ROOM_DELETED` |
| `bookings.events` | `roomId` | booking-service | `analytics-service`, `sensor-simulator`, `notification-service` (extension) | `BOOKING_CREATED`, `BOOKING_UPDATED`, `BOOKING_CANCELLED`, `BOOKING_CHECKED_IN`, `BOOKING_NO_SHOW` |
| `sensors.occupancy` | `roomId` | sensor-simulator | `booking-service`, `analytics-service` | `SENSOR_READING` |
| `<topic>.DLT` | same as source | Spring Kafka dead-letter recoverer | — (inspected by humans) | failed records, unchanged |

- **Partitions:** 3 per topic, replication factor 1. Every `.DLT` topic has the **same partition count as its source topic**, because every consumer dead-letters a record to the same partition number of `<topic>.DLT` (consumer rule 4).
- **Retention:** broker default (7 days) is enough for the hackathon.
- Topics, including `.DLT` topics, are created by the `kafka-init` container before any service starts. Auto-create stays off so a typo in a topic name fails loudly.

## Envelope

Every event is a JSON object with these top-level fields, plus the type-specific body:

| Field | Type | Meaning |
|---|---|---|
| `eventId` | UUID string | Unique per event. Consumers deduplicate on it. A redelivered event keeps its `eventId`. |
| `eventType` | string enum | One of the event types above. |
| `timestamp` | ISO-8601 UTC instant | When the change happened in the producer (not when it was published). |

Unknown fields must be ignored by consumers (`FAIL_ON_UNKNOWN_PROPERTIES = false`), so producers can add fields without breaking anyone. Removing or renaming a field is a contract change.

## Wire format

Keys and values are UTF-8 strings: the key is the `roomId`, the value is the event's JSON text. Producers use `StringSerializer`, consumers use `StringDeserializer` and parse the JSON into their own DTOs. No Spring type headers (`__TypeId__`) are sent or read, because services share no classes ([ADR 0009](./adr/0009-events-as-json-strings.md)).

## Event bodies

### `catalog.rooms`: `ROOM_CREATED`, `ROOM_UPDATED`, `ROOM_DELETED`

Body: `room`, a full snapshot of the room after the change. For `ROOM_DELETED`, the last known state.

| Field | Type |
|---|---|
| `room.id` | UUID |
| `room.buildingId` | UUID |
| `room.name` | string |
| `room.capacity` | integer ≥ 1 |
| `room.type` | `LECTURE` \| `LAB` \| `MEETING` |
| `room.equipment` | array of strings |

Examples: [`room-created.json`](../contracts/events/room-created.json), [`room-updated.json`](../contracts/events/room-updated.json), [`room-deleted.json`](../contracts/events/room-deleted.json).

Buildings are not published: no other service needs them. The dashboard reads building names from the Catalog API through the gateway.

### `bookings.events`: `BOOKING_*`

Body: `booking`, a full snapshot of the booking after the change, and for `BOOKING_CANCELLED` an additional top-level `reason`.

| Field | Type |
|---|---|
| `booking.id` | UUID |
| `booking.roomId` | UUID |
| `booking.organizer` | e-mail address |
| `booking.title` | string |
| `booking.start`, `booking.end` | ISO-8601 UTC instants, `start < end` |
| `booking.expectedAttendees` | integer ≥ 1 |
| `booking.status` | `CONFIRMED` \| `CANCELLED` \| `CHECKED_IN` \| `NO_SHOW` |
| `booking.createdAt` | ISO-8601 UTC instant |
| `reason` (only `BOOKING_CANCELLED`) | `USER` \| `ROOM_DELETED` |

Examples: [`booking-created.json`](../contracts/events/booking-created.json), [`booking-updated.json`](../contracts/events/booking-updated.json), [`booking-cancelled.json`](../contracts/events/booking-cancelled.json), [`booking-checked-in.json`](../contracts/events/booking-checked-in.json), [`booking-no-show.json`](../contracts/events/booking-no-show.json).

### `sensors.occupancy`: `SENSOR_READING`

| Field | Type |
|---|---|
| `roomId` | UUID |
| `peopleCount` | integer ≥ 0 |

The envelope's `timestamp` is the time of the reading. Example: [`sensor-reading.json`](../contracts/events/sensor-reading.json).

## Consumer rules

Every consumer in every service follows the same pattern. Write it once as a project skill and reuse it ([`claude-code.md`](./claude-code.md)).

1. **Idempotency.** Each consuming service has a `processed_event(event_id PRIMARY KEY, processed_at)` table. Inserting the `eventId` and applying the change happen in **one database transaction**; if the insert hits the primary key, the event is skipped. Only the simulator, which has no database, is exempt: it rebuilds its in-memory state from the topics on every start ([ADR 0006](./adr/0006-simulator-consumes-events.md)).
2. **Ordering.** All topics are keyed by `roomId`, so events about one room land in one partition and are processed in order. Consumers process records of a partition sequentially (no async hand-off).
3. **Durability.** Each service uses a fixed consumer group id (its service name). Offsets are committed after successful processing (Spring Kafka's default `AckMode.BATCH` after the listener returns). A restarted consumer resumes where it stopped. Every consumer group sets `auto.offset.reset=earliest`: the Kafka default `latest` would make a group that joins for the first time skip everything already on the topic, e.g. the seed `ROOM_CREATED` events that catalog publishes before analytics has started. The setting only applies while a group has no committed offset.
4. **Retries and dead letters.** A record that throws is retried, then published to `<topic>.DLT` after the **3rd failed attempt** and logged at `ERROR` with `eventId`, topic, partition, and offset. Use Spring Kafka's `DefaultErrorHandler` with a `DeadLetterPublishingRecoverer` and a back-off of 2 retries (1 initial attempt + 2 retries = 3 attempts). Give the recoverer an explicit destination resolver, `(record, ex) -> new TopicPartition(record.topic() + ".DLT", record.partition())`: Spring Kafka 4's default destination is `<topic>-dlt`, which does not exist on the real stack (auto-create is off), while the Testcontainers broker auto-creates it, so tests would still pass. For the same reason, a dead-letter test reads from `<topic>.DLT` by its exact name, so a wrong destination fails the test. Invalid JSON is not retried: the listener's JSON parse exception is registered as not retryable on the `DefaultErrorHandler`, so the record goes straight to the DLT after the first attempt.
5. **Stale updates.** Snapshots carry full state, so a consumer applies the latest snapshot it sees for an entity. Because of per-room ordering, the last processed snapshot is the newest.
6. **No order across topics.** A `BOOKING_CREATED` can be processed before the `ROOM_CREATED` of its room, and a reading can arrive for a room that is not known yet. Read models therefore use no foreign keys between entities from different topics, and consumers tolerate unknown references (store or ignore, never throw, because throwing would dead-letter a valid event). Values that combine data from two topics (e.g. occupancy inside a booking) are computed at query time from stored facts, never fixed at processing time, because the other topic's event may not have arrived yet.

## Producer rules

1. Catalog and Booking publish through a **transactional outbox** ([ADR 0004](./adr/0004-transactional-outbox.md)): the state change and the outbox row commit together; a relay publishes and marks the row as sent. A crash between commit and publish can only cause a duplicate, which idempotent consumers absorb. The relay publishes unsent rows one at a time in insertion order and waits for the broker's acknowledgement before marking a row sent, so per-room order is kept; this relies on [one instance per service](./architecture.md#cross-cutting-conventions).
2. The Kafka key is always the `roomId` as a string; the value is the event's JSON text ([wire format](#wire-format)).
3. Producers set `acks=all` and `enable.idempotence=true` (Kafka defaults in current clients).
4. Seed data is published through the same outbox, so consumers learn about seed rooms exactly like any other room.
