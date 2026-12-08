---
name: kafka-consumer
description: How a RoomFlow service consumes a Kafka topic — @KafkaListener that only parses, event record with contract validation, processed_event dedup in the same transaction, DefaultErrorHandler with 3 attempts and <topic>.DLT, only unparseable records dead-lettered without retry, stale snapshots skipped, and the tests every consumer needs (contract examples, duplicate event, retries, DLT). Use this whenever you add or change a consumer of catalog.rooms, bookings.events or sensors.occupancy (booking, analytics, notification), touch a processed_event table or a Kafka error handler, or write consumer tests — even if the request doesn't say "kafka-consumer".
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
| Config | `booking/src/main/resources/application.yaml` (`spring.kafka.*`, `roomflow.kafka.retry-backoff` from `KAFKA_RETRY_BACKOFF`) |
| Tests | `booking/src/test/java/it/lap/roomflow/booking/room/` (`RoomEventContractTests`, `RoomReplicaServiceTests`, `RoomEventListenerTests`, `ContractExamples`) |

The `kafka` package (dedup + error handler) is written **once per service**. A second consumer in the same service reuses it and only adds its own listener, event record and service.

## The pattern

1. **Listener** (`@KafkaListener(topics = "...")`, no `groupId`: the fixed group comes from `spring.kafka.consumer.group-id`). Receives the value as `String`, parses it with the injected `JsonMapper` into the event record, calls one service method. No repositories, no logic: `ArchitectureTest.listenersCallServices` enforces the first part.
2. **Event record** with `@JsonIgnoreProperties(ignoreUnknown = true)` on it and on nested records (consumers must ignore unknown fields). Only the fields this service stores. Enums for closed value sets from the contract (`eventType`, room `type`, booking `status`): an unknown value fails parsing and is dead-lettered without retry, like any value that cannot be bound (malformed UUID or instant). A `requireValid()` method throws `InvalidEventException` for missing or out-of-range required fields; that is retried like any other failure (rule 4 exempts only records that fail parsing).
3. **Service method**, `@Transactional`, in this order:
   ```java
   event.requireValid();
   if (!processedEvents.markProcessed(event.eventId())) {
       log.info("Skipping duplicate eventId={} ...", event.eventId());
       return;
   }
   // skip (but keep the mark) if the event is older than the stored snapshot, then apply the change
   ```
   The mark and the change commit together; if applying throws, both roll back and the retry starts clean.
4. **Dedup** is `INSERT … ON CONFLICT (event_id) DO NOTHING` and "0 rows inserted" means skip. Never catch a duplicate-key exception instead: in PostgreSQL a failed statement aborts the whole transaction. `ProcessedEvents.markProcessed` is `@Transactional(propagation = MANDATORY)`, so calling it outside the caller's transaction fails loudly.
5. **Error handler**: one `DefaultErrorHandler` bean; Spring Boot attaches it to the default listener container factory, so no custom factory is needed.
   - `ExponentialBackOffWithMaxRetries(2)`, initial interval `KAFKA_RETRY_BACKOFF` (default `PT2S`), multiplier 5: 1 attempt + 2 retries = 3 attempts, 2 s and 10 s apart, long enough for a database restart.
   - `DeadLetterPublishingRecoverer` with a destination resolver to `record.topic() + ".DLT"`, same partition. Spring Kafka's default is `<topic>-dlt`, which does not exist here (auto-create is off).
   - `addNotRetryableExceptions(JacksonException.class)` and nothing else: only records that fail parsing (invalid JSON or values that cannot be bound) skip the retries ([rule 4](../../../docs/events.md#consumer-rules)).
   - Log at `ERROR` with `eventId`, topic, partition, offset and the root cause **after** the DLT publish returned; if the publish throws, log that and rethrow, so the log never claims a dead letter that isn't on the DLT.
6. **Config** in `application.yaml`: String (de)serializers on both sides (the recoverer re-publishes the raw string, ADR 0009), `auto-offset-reset: earliest`, `acks: all`, `roomflow.kafka.retry-backoff: ${KAFKA_RETRY_BACKOFF:PT2S}`. The env var also goes into the service's compose entry, `.env.example` and the Configuration section of its work package; once a second service uses it, also into [the shared variables table](../../../docs/architecture.md#shared-configuration-variables) (`guidelines.md` → Configuration).

## Rules that are easy to get wrong

- **Unknown references are not errors** ([consumer rule 6](../../../docs/events.md#consumer-rules)). A reading or booking for a room you don't know yet is stored or ignored, never thrown: throwing would dead-letter a valid event. No foreign keys between data from different topics.
- **Snapshots replace state** (rule 5). A delete event for an unknown entity still creates the row, marked deleted.
- **Two rules beyond `events.md`, decided by booking** ([booking.md](../../../docs/services/booking.md#events)). They are not team rules yet: a consumer that adopts them writes them into its own work package in the same PR (or the team moves them into `events.md` rules 4/5 with a `contract-change` PR, and this note goes away).
  - *Stale snapshots:* skip, but mark processed, an event whose `timestamp` is older than the stored snapshot's, or a non-delete event from the same instant as a stored deletion. Ordering cannot cover a record replayed by hand from the DLT, and that replay would roll the entity back.
  - *Closed value sets as enums:* an unknown `eventType` or enum value fails parsing and goes to the DLT without retry, instead of being stored or upserted. Arguably already covered by rule 4 ("the listener's JSON parse exception").
- **Compute cross-topic values at query time**, never at processing time (rule 6).
- **Known risk:** a database outage longer than ~12 s still dead-letters valid events. They are replayed from `<topic>.DLT` by hand; the stale-snapshot rule above makes that safe.

## Tests every consumer needs

Copy them from booking's `room` test package and adapt; all use the real images through `TestcontainersConfiguration`.

| Test | What it proves |
|---|---|
| Contract test (plain unit test) | Every example for the topic in `contracts/events/` parses and passes `requireValid()`; a missing field → `InvalidEventException`; an unknown enum value → `JacksonException`. Read the files from `../contracts/events` (Maven runs tests in the service folder). |
| Service test (`@SpringBootTest`) | Each event type applied to the real database; the **same event twice changes nothing** and leaves one `processed_event` row; a redelivered `eventId` changes nothing even with a newer snapshot (otherwise the test proves the stale check, not the dedup); an **older event after a newer one** (e.g. created after deleted) changes nothing; an invalid event leaves neither a row nor a `processed_event` mark. Clean the tables in `@BeforeEach`, because the contract examples have fixed ids. |
| Listener test (`@SpringBootTest` + `@MockitoSpyBean` on the service and on `JsonMapper`) | Over real Kafka: an event is applied; invalid JSON and an unknown enum value reach `<topic>.DLT` after being **parsed exactly once** and the next record is still processed; a contract violation (`"capacity": 0`) and a service that throws are each applied **exactly 3 times**, then the record is on the DLT. Each of these fails if the retry classification is wrong. |

Listener-test details that cost time to find:

- Use a fresh room id as the Kafka key and fresh `eventId`s per test (`ContractExamples.readWithFreshIds`): all tests share one topic and one consumer group.
- Read the DLT with `consumerFactory.createConsumer(uniqueGroup, null, null, props)` and `metadata.max.age.ms=500`: the DLT only appears in the test broker after the first dead letter.
- Stub only the failing event: `doThrow(...).when(service).apply(argThat(e -> id.equals(e.eventId())))`; other events still reach the real method.
- Set `roomflow.kafka.retry-backoff=PT0.1S` in the listener test's `@SpringBootTest(properties = …)`: the class has its own context because of the spies anyway, so this costs no extra containers.
- Wait with Awaitility, never `Thread.sleep`.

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
