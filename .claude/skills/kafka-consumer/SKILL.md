---
name: kafka-consumer
description: How a RoomFlow service consumes a Kafka topic — @KafkaListener that only parses, event record with contract validation, processed_event dedup in the same transaction, DefaultErrorHandler with 3 attempts and <topic>.DLT, invalid JSON and contract violations dead-lettered without retry, and the tests every consumer needs (contract examples, duplicate event, retries, DLT). Use this whenever you add or change a consumer of catalog.rooms, bookings.events or sensors.occupancy (booking, analytics, notification), touch a processed_event table or a Kafka error handler, or write consumer tests — even if the request doesn't say "kafka-consumer".
---

# kafka-consumer

Every consumer in RoomFlow follows the same pattern, so the grading criteria for messaging (idempotency, ordering, durability, dead letters) hold everywhere. The reference implementation is booking's `catalog.rooms` consumer (issue #16): **copy it and adapt it** rather than re-deriving.

The binding rules live in [`docs/events.md`](../../../docs/events.md#consumer-rules) (consumer rules 1–6, wire format, envelope). If this skill and the docs disagree, the docs win.

## Reference files (booking)

| Role | File |
|---|---|
| Listener: parse and delegate, nothing else | `booking/src/main/java/it/lap/roomflow/booking/room/RoomEventListener.java` |
| Event record + contract check | `…/room/RoomEvent.java`, `RoomEventType.java`, `RoomType.java` |
| Service: transaction, dedup, apply | `…/room/RoomReplicaService.java` |
| Dedup | `…/kafka/ProcessedEvents.java`, `ProcessedEventRepository.java`, `ProcessedEvent.java` |
| Retries + DLT for every listener | `…/kafka/KafkaErrorHandlingConfig.java`, `InvalidEventException.java` |
| Schema | `booking/src/main/resources/db/migration/V2__room_replica_and_processed_event.sql` |
| Config | `booking/src/main/resources/application.yaml` (`spring.kafka.*`, `roomflow.kafka.retry-backoff`) |
| Tests | `booking/src/test/java/it/lap/roomflow/booking/room/` (`RoomEventContractTests`, `RoomReplicaServiceTests`, `RoomEventListenerTests`, `ContractExamples`) |

The `kafka` package (dedup + error handler) is written **once per service**. A second consumer in the same service reuses it and only adds its own listener, event record and service.

## The pattern

1. **Listener** (`@KafkaListener(topics = "...")`, no `groupId`: the fixed group comes from `spring.kafka.consumer.group-id`). Receives the value as `String`, parses it with the injected `JsonMapper` into the event record, calls one service method. No repositories, no logic: `ArchitectureTest.listenersCallServices` enforces the first part.
2. **Event record** with `@JsonIgnoreProperties(ignoreUnknown = true)` on it and on nested records (consumers must ignore unknown fields). Only the fields this service stores. Enums for closed value sets from the contract (`eventType`, room `type`, booking `status`): an unknown value fails parsing and is dead-lettered. A `requireValid()` method throws `InvalidEventException` for missing or invalid required fields.
3. **Service method**, `@Transactional`, in this order:
   ```java
   event.requireValid();
   if (!processedEvents.markProcessed(event.eventId())) {
       log.info("Skipping duplicate eventId={} ...", event.eventId());
       return;
   }
   // apply the change: upsert the snapshot, record the fact, ...
   ```
   The mark and the change commit together; if applying throws, both roll back and the retry starts clean.
4. **Dedup** is `INSERT … ON CONFLICT (event_id) DO NOTHING` and "0 rows inserted" means skip. Never catch a duplicate-key exception instead: in PostgreSQL a failed statement aborts the whole transaction. `ProcessedEvents.markProcessed` is `@Transactional(propagation = MANDATORY)`, so calling it outside the caller's transaction fails loudly.
5. **Error handler**: one `DefaultErrorHandler` bean; Spring Boot attaches it to the default listener container factory, so no custom factory is needed.
   - `FixedBackOff(retryBackoff, 2)`: 1 attempt + 2 retries = 3 attempts.
   - `DeadLetterPublishingRecoverer` with a destination resolver to `record.topic() + ".DLT"`, same partition. Spring Kafka's default is `<topic>-dlt`, which does not exist here (auto-create is off).
   - `addNotRetryableExceptions(JacksonException.class, InvalidEventException.class)`: retrying cannot fix them.
   - Log at `ERROR` with `eventId`, topic, partition, offset and the root cause before publishing to the DLT.
6. **Config** in `application.yaml`: String (de)serializers on both sides (the recoverer re-publishes the raw string, ADR 0009), `auto-offset-reset: earliest`, `acks: all`, `roomflow.kafka.retry-backoff: PT1S`.

## Rules that are easy to get wrong

- **Unknown references are not errors** ([consumer rule 6](../../../docs/events.md#consumer-rules)). A reading or booking for a room you don't know yet is stored or ignored, never thrown: throwing would dead-letter a valid event. No foreign keys between data from different topics.
- **Snapshots replace state**; no "newer than stored" checks. Per-room ordering plus dedup make the last applied snapshot the newest (rule 5). A delete event for an unknown entity still creates the row, marked deleted.
- **Compute cross-topic values at query time**, never at processing time (rule 6).
- **Unknown `eventType` → DLT** and **retry back-off 1 s, no env var** are booking's decisions ([booking.md](../../../docs/services/booking.md#events)), not yet in `events.md`. Follow them unless the team decides otherwise; if it does, `events.md` changes in a contract-change PR and this skill follows.
- **Known risk:** a database outage longer than ~2 s dead-letters valid events (3 attempts, 1 s apart). They are replayed from `<topic>.DLT` by hand.

## Tests every consumer needs

Copy them from booking's `room` test package and adapt; all use the real images through `TestcontainersConfiguration`.

| Test | What it proves |
|---|---|
| Contract test (plain unit test) | Every example for the topic in `contracts/events/` parses and passes `requireValid()`; a missing field → `InvalidEventException`; an unknown enum value → `JacksonException`. Read the files from `../contracts/events` (Maven runs tests in the service folder). |
| Service test (`@SpringBootTest`) | Each event type applied to the real database; the **same event twice changes nothing** and leaves one `processed_event` row; an invalid event leaves neither a row nor a `processed_event` mark. Clean the tables in `@BeforeEach`, because the contract examples have fixed ids. |
| Listener test (`@SpringBootTest` + `@MockitoSpyBean` on the service) | Over real Kafka: an event is applied; invalid JSON reaches `<topic>.DLT` without reaching the service and the next record is still processed; a contract violation reaches the DLT without retry; a service that throws is called **exactly 3 times**, then the record is on the DLT. |

Listener-test details that cost time to find:

- Use a fresh room id as the Kafka key and fresh `eventId`s per test (`ContractExamples.readWithFreshIds`): all tests share one topic and one consumer group.
- Read the DLT with `consumerFactory.createConsumer(uniqueGroup, null, null, props)` and `metadata.max.age.ms=500`: the DLT only appears in the test broker after the first dead letter.
- Stub only the failing event: `doThrow(...).when(service).apply(argThat(e -> id.equals(e.eventId())))`; other events still reach the real method.
- Wait with Awaitility, never `Thread.sleep`. The retry test takes ~2 s because of the back-off.

## Other persistence styles

The dedup SQL is the same everywhere. A service on `JdbcClient` (e.g. analytics) does it directly inside its `@Transactional` service method:

```java
boolean first = jdbc.sql("""
        INSERT INTO processed_event (event_id, processed_at) VALUES (:id, :at)
        ON CONFLICT (event_id) DO NOTHING
        """).param("id", eventId).param("at", Instant.now(clock)).update() == 1;
```

The simulator has no database and is exempt from dedup ([ADR 0006](../../../docs/adr/0006-simulator-consumes-events.md)), but still uses the same error handler.

## Verify

```bash
cd <svc> && ./mvnw -B verify && cd ..
```

Then on a local stack you are about to reset, produce a contract example with a fresh `eventId` (command in the [`spring-service` skill](../spring-service/SKILL.md#verify-before-committing)), check the change in the service's database, send the **same** record again and check that the log says `Skipping duplicate`, then `docker compose down -v`.
