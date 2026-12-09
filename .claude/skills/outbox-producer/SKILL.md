---
name: outbox-producer
description: How a RoomFlow service publishes Kafka events through the transactional outbox — outbox table (Flyway), writing the event in the same transaction as the state change, OutboxRelay that publishes unsent rows in order and marks them sent after the broker's ack, key = roomId, JSON string values in the common envelope, and the tests (one event per change, contract fields, broker down). Use this whenever you publish an event from catalog or booking, add an event type, touch an outbox table or relay, or seed data that must be published — even if the request doesn't say "outbox-producer".
---

# outbox-producer

Catalog and booking publish every event through a transactional outbox, so a state change and its event commit together and no event is lost when the broker is down. The reference implementation is catalog's room events (issue #13): **copy it and adapt it** rather than re-deriving.

The binding rules live in the docs; this skill is the how-to. If they disagree, the docs win:
- [`docs/events.md`](../../../docs/events.md): topics, keys, envelope, wire format, event bodies, producer rules 1–4
- [`docs/adr/0004-transactional-outbox.md`](../../../docs/adr/0004-transactional-outbox.md): why an outbox, duplicates are acceptable
- [`docs/adr/0009-events-as-json-strings.md`](../../../docs/adr/0009-events-as-json-strings.md): no type headers
- `contracts/events/*.json`: the example of every event type

Adding or renaming an event type or field is a contract change: stop and tell the user (CLAUDE.md#contract-changes).

## Reference files (catalog)

| Role | File |
|---|---|
| Schema | `catalog/src/main/resources/db/migration/V3__outbox.sql` |
| Envelope interface | `catalog/src/main/java/it/lap/roomflow/catalog/outbox/OutboxMessage.java` |
| Entity + repository | `…/outbox/OutboxEvent.java`, `OutboxRepository.java` |
| Write in the caller's transaction | `…/outbox/Outbox.java` |
| Publish after commit | `…/outbox/OutboxRelay.java` |
| Clock + `@EnableScheduling` | `…/ClockConfiguration.java` |
| Event record + types | `…/room/RoomEvent.java`, `RoomEventType.java` |
| Where events are written | `…/room/RoomService.java` (`lockOrThrow` for update/delete, `publish(...)` after each change) |
| Config | `catalog/src/main/resources/application.yaml` (`spring.kafka.producer.*`, `catalog.outbox.poll-interval`) |
| Tests | `catalog/src/test/java/it/lap/roomflow/catalog/room/RoomEventsTest.java`, `…/outbox/OutboxRelayTest.java` |

The `outbox` package is written **once per service**. A second event type in catalog only adds its event record and calls `outbox.add(...)`; in booking see [Booking](#booking).

## Booking

Booking already has its own outbox (#84), built on the same pattern with different names. When you work in booking, follow booking's code, not catalog's names:

| | Catalog | Booking |
|---|---|---|
| Write an event | `Outbox.add(topic, key, message)` with an `OutboxMessage` record | `Outbox.add(eventId, eventType, topic, eventKey, payload)`; new booking events go through `BookingEvents.publish(...)` ([booking.md](../../../docs/services/booking.md#events)) |
| `OutboxMessage` | interface implemented by the event record | the JPA entity of the `outbox` table |
| Poll property | `catalog.outbox.poll-interval` | `roomflow.outbox.poll-interval` (both from `OUTBOX_POLL_INTERVAL`) |
| Relay run | one batch of up to 100 rows | repeats batches of 100 until no unsent row is left |

Column names (`event_id`, `event_type`, `topic`, `event_key`, `payload`, `sent_at`), the ordering rule and the relay's behaviour on failure are the same in both.

## The pattern

1. **Table** (`outbox`): `id BIGINT GENERATED ALWAYS AS IDENTITY` (the publish order), `event_id UUID UNIQUE`, `event_type`, `topic`, `event_key`, `payload TEXT` (the finished JSON), `created_at`, `sent_at` (null = unsent), plus a partial index `WHERE sent_at IS NULL`.
2. **Event record** implementing `OutboxMessage` (`eventId`, `eventType`, `timestamp`) with the body fields of `docs/events.md`, e.g. `record RoomEvent(UUID eventId, String eventType, Instant timestamp, RoomResponse room)`. New `eventId` per event (`UUID.randomUUID()`), `timestamp` from the injected `Clock`. Serialized with the injected Jackson 3 `JsonMapper`; `Instant` comes out as an ISO-8601 string.
3. **Write it in the business transaction.** `Outbox.add(topic, key, message)` is `@Transactional(propagation = MANDATORY)`: calling it outside a transaction fails loudly. Update and delete load the entity with a **row lock** (`@Lock(PESSIMISTIC_WRITE)` repository method, `SELECT ... FOR UPDATE`, see `RoomRepository.findByIdForUpdate`) and hold it until commit: a concurrent change of the same entity waits, sees the new state and gets a later outbox id, which keeps per-room order. A flush alone is not enough: a PUT that changes nothing writes no `UPDATE`, takes no lock and could publish a stale snapshot after a newer one. A change that waited for a concurrent delete finds nothing and returns 404. A rejected change (400/404/409) throws before `add`, or rolls the row back with it.
4. **Relay** (`@Scheduled(fixedDelayString = "${<service>.outbox.poll-interval}")`; in `application.yaml` `poll-interval: ${OUTBOX_POLL_INTERVAL:PT0.5S}`, with the env var also in the service's compose entry and `.env.example`): load the oldest unsent rows (`findTop100BySentAtIsNullOrderByIdAsc`), for each `kafkaTemplate.send(topic, key, payload).get()`, then `markSent(id, clock.instant())`. On the first failure log `WARN` with the `eventId` and **stop the run**; the next run starts again at that row. Never send from inside the business transaction (docs/guidelines.md#kafka).
5. **Kafka config:** `StringSerializer` for key and value, `acks: all`, `enable.idempotence: true`; the key is always the `roomId` as a string.
6. **Seed data** is published by inserting outbox rows in the same Flyway migration as the seed rows (docs/events.md producer rule 4).

## Tests

- **One event per change** (`RoomEventsTest`): create, update, delete through MockMvc; read the topic with a consumer from the autoconfigured `ConsumerFactory` (new group, `auto.offset.reset=earliest`); assert exactly the expected event types in order, key = id, unique `eventId`s, the snapshot values, and no unsent row left. Rejected changes publish nothing.
- **Contract**: compare every field path and JSON type of the published event with the matching file in `../contracts/events/`.
- **Broker down** (`OutboxRelayTest`, plain Mockito): a failed send leaves the row unsent and does not send later rows; a successful run sends and marks in order.
- Testcontainers' Kafka creates topics on first use; compose does not (topics come from `kafka-init`).

## Pitfalls

- Loading the entity without a row lock in update/delete: a concurrent change (even a no-op PUT) can then get a later outbox id with an older snapshot, and consumers end up with stale state or a room recreated after `ROOM_DELETED`.
- Publishing later rows after a failed one: breaks per-room order. Stop the run instead.
- A literal interval in `@Scheduled` or a `Duration` literal: `scripts/check-hardcoded-config.sh` fails CI. Put it in `application.yaml` as an env var (`OUTBOX_POLL_INTERVAL`); the script does not scan YAML, so check that yourself.
