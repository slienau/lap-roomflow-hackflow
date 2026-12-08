---
name: spring-service
description: How a RoomFlow Spring Boot service is built, packaged and wired into the stack — Maven project layout, Dockerfile with healthcheck, env-based config, Flyway, Testcontainers test, docker-compose entry, root pom module, per-service CLAUDE.md. Use this whenever you scaffold a new service (e.g. notification-service), add a database or Kafka to an existing one, touch a service's Dockerfile, healthcheck, application.yaml, pom.xml or compose entry, add an env var, or bump Spring Boot / image versions — even if the request doesn't say "spring-service".
---

# spring-service

Every Spring service in RoomFlow (`catalog`, `booking`, `analytics`, `simulator`, `gateway`) has the same shape, set by the walking skeleton (issue #3). Copying that shape exactly is what lets five people's services start together with one `docker compose up --build`, so prefer copying over re-deriving.

The binding rules live in the docs; this skill is the how-to. If they disagree, the docs win:
- [`docs/services/infrastructure.md`](../../../docs/services/infrastructure.md) — build layout, Dockerfile convention, pinned versions, compose rules
- [`docs/architecture.md`](../../../docs/architecture.md#cross-cutting-conventions) — container ports, configuration convention, shared env vars
- [`docs/events.md`](../../../docs/events.md) — topics, consumer group ids, wire format

## Pick the closest existing service as the source

| New service needs | Copy from |
|---|---|
| Postgres + JPA + Kafka + REST | `catalog/` (producer) or `booking/` (consumer) |
| Postgres + plain SQL (`JdbcClient`) + Kafka consumer | `analytics/` |
| Kafka only, no DB, no REST (actuator only) | `simulator/` |
| HTTP routing, no DB/Kafka | `gateway/` |

Files that are **byte-identical in every service** and are copied unchanged: `Dockerfile`, `.dockerignore`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`. Keep it that way: a fix to one of them is applied to all services in the same PR.

Files that are **adapted**: `pom.xml`, `src/main/resources/application.yaml`, `*Application.java`, the test classes, `CLAUDE.md`. Variants for each are in [`references/templates.md`](references/templates.md).

## Checklist for a new service `<svc>`

1. **Folder and Maven project** `./<svc>/`: `groupId` `it.lap.roomflow`, `artifactId` `<svc>`, version `0.0.1-SNAPSHOT`, parent `spring-boot-starter-parent` at the version pinned in infrastructure.md. Base package `it.lap.roomflow.<svc>`, main class `<Svc>Application`. Standalone: no shared parent, no dependency on another service's code (ADR 0003).
2. **Dependencies** from the template variant that fits. Use Boot 4 starter names (`spring-boot-starter-webmvc`, `-kafka`, `-flyway`, not `-web`), and Testcontainers 2 artifacts (`testcontainers-postgresql`, `testcontainers-kafka`). Don't add versions Boot already manages.
3. **`application.yaml`**: `spring.application.name` = the compose service name. Every value a deployment may change is `${VAR:default}`, default = the compose value; secrets default to empty (`${DB_PASSWORD:}`). Java code never reads env vars or contains URLs, passwords or durations — inject properties instead, so `grep` stays clean.
4. **Flyway** (services with a DB): `src/main/resources/db/migration/V1__baseline.sql` (comment only), plus `flyway-database-postgresql`. With JPA, `ddl-auto: validate` and `open-in-view: false`. Schema changes are new `V<n>__*.sql` files; never edit an applied one.
5. **Kafka** (if used): String (de)serializers only (ADR 0009). Consumers: `group-id` = compose service name as listed in `events.md` (fixed, not an env var), `auto-offset-reset: earliest`. Producers: `acks: all`. This skill covers only the configuration: write the listener with the `kafka-consumer` skill and the publishing side with `outbox-producer` ([`docs/claude-code.md`](../../../docs/claude-code.md#project-skills)); until those exist, follow `events.md` consumer and producer rules directly.
6. **Actuator**: expose `health` only. The Dockerfile's `HEALTHCHECK` calls `/actuator/health` on port 8080 with busybox `wget`, so the service must include `spring-boot-starter-webmvc` even without a REST API.
7. **Tests**: `TestcontainersConfiguration` (`@TestConfiguration` + `@ServiceConnection` beans, **same image tags as compose**) and `<Svc>ApplicationTests` (`@Import(TestcontainersConfiguration.class) @SpringBootTest`, `contextLoads()`). Never H2 or embedded Kafka. This class is the starting point for the service's real integration tests. Copy `ArchitectureTest` from the closest existing service and change its package ([architecture checks](../../../docs/services/infrastructure.md#architecture-checks)).
8. **`CLAUDE.md`** in the folder: one line on what the service owns, link to its work package, build/test/run/log commands, how config works. Template in references.
9. **Root `pom.xml`**: add `<module><svc></module>`, modules kept alphabetical.
10. **`docker-compose.yml`**: service named as in the containers table of `architecture.md` (usually `<svc>-service`; `sensor-simulator` and `gateway` are exceptions), its DB `<svc>-db` if any, per the compose template. That same name is `spring.application.name` and the consumer `group-id`. Then `.env.example`: add every new `${VAR}` the compose entry uses, with a test value and a comment.
11. **Docs**: if the service is new, add it to the containers table in `architecture.md` if missing; record any decided behaviour in its work package.

## Verify before committing

Run from the repo root, in this order (each catches something the previous one doesn't):

```bash
cd <svc> && ./mvnw -B verify && cd ..           # compiles, context loads against real Postgres/Kafka
./mvnw -B verify                                  # root aggregator still builds every service
docker compose config -q                          # compose file valid
docker compose up --build -d --wait <name>       # blocks until (healthy); fails if the healthcheck fails
docker compose logs <name> | grep -E "Started|Successfully applied|partitions assigned|ERROR"
grep -rnE 'https?://|jdbc:|password|PT[0-9]' --include='*.java' <svc>/src/main   # expect no output
```

`<name>` is the compose service name (step 10).

For a consumer, also produce one message and look for it in the log (topic must already exist; auto-create is off).

Do this **only on a local stack you are about to reset**: a record on a topic stays there for the life of the stack, every consumer group that joins later replays it (`earliest`), and the simulator re-reads it on every start. Use a real contract example with a fresh `eventId`, so consumers that already parse events accept it instead of dead-lettering it, then reset:

```bash
EVENT=$(jq -c --arg id "$(uuidgen | tr 'A-Z' 'a-z')" '.eventId = $id' contracts/events/booking-created.json)
KEY=$(jq -r '.booking.roomId' <<<"$EVENT")              # key = roomId (events.md)
printf '%s|%s\n' "$KEY" "$EVENT" | docker compose exec -T broker /opt/kafka/bin/kafka-console-producer.sh \
  --bootstrap-server localhost:9092 --topic bookings.events \
  --reader-property parse.key=true --reader-property key.separator='|'
docker compose logs <name> | grep "$(jq -r .eventId <<<"$EVENT")"
docker compose down -v                                   # drop the test record with the stack
```

## Gotchas (all hit while building the skeleton)

- **Boot 4 renamed things.** `spring-boot-starter-web` is deprecated → `-webmvc`; Kafka/Flyway have their own starters; Jackson is 3.x: core and databind moved to `tools.jackson.*`, but the annotations stay in `com.fasterxml.jackson.annotation` (don't rewrite those imports). Check Context7 before writing code against Boot, Spring Kafka or Spring Cloud Gateway.
- **Testcontainers 2** moved classes: `org.testcontainers.postgresql.PostgreSQLContainer`, `org.testcontainers.kafka.KafkaContainer` (both non-generic).
- **Keep the `:` in secret placeholders** (`${DB_PASSWORD:}`): it makes the empty default explicit, so the property always resolves, e.g. in tests where `@ServiceConnection` supplies the real credentials.
- **PostgreSQL 18 image** keeps data in `/var/lib/postgresql/18/docker`; mount the named volume at `/var/lib/postgresql`, not `/var/lib/postgresql/data`.
- **Testcontainers' Kafka auto-creates topics** (1 partition) — fine for context-load tests, but don't let a test depend on partition count; the real broker has auto-create off and 3 partitions per topic.
- **Healthcheck tool**: the runtime image is `eclipse-temurin:*-jre-alpine`, where busybox `wget` exists and `curl` doesn't. Don't switch base images without checking the healthcheck still runs.
- **Docker builds skip tests** (`-DskipTests`); a green image says nothing about tests — run `./mvnw verify`.
- **New dependency → slow first image build**: the `dependency:go-offline` layer re-downloads when `pom.xml` changes. That's expected; source-only changes reuse it.
