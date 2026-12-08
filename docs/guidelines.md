# Coding Guidelines

How code in RoomFlow is written. The **binding rules** live in the docs this page links to; this page collects them in one place and adds the conventions that keep five people's code looking like one codebase. If this page and a linked doc disagree, the linked doc wins; fix this page.

The short version: copy the closest existing code, follow the docs, keep it simple.

## Architecture rules (non-negotiable)

From [CLAUDE.md](../CLAUDE.md#architecture-invariants) and [architecture.md](./architecture.md#invariants):

- **One owner per entity, one database per service.** A service never reads or writes another service's database.
- **Services talk only through Kafka.** No HTTP calls between services. The gateway is the only synchronous entry point.
- **Every service runs as exactly one instance.** No distributed locks; the outbox relay and the no-show scheduler rely on this.
- **No shared code between services.** Each service is a standalone Maven project; event shapes are shared as JSON examples in `contracts/`, not as a library ([ADR 0003](./adr/0003-contracts-as-json-examples.md)).

## Java and Spring

- **Java 21, Spring Boot 4.** Spring Boot 4 changed many APIs (Jackson 3, Spring Kafka 4, starter names). Check current docs (Context7 in Claude Code) before writing code against Boot, Spring Kafka or Spring Cloud Gateway; don't trust memory of Boot 2/3.
- **Packages:** base package `it.lap.roomflow.<service>`, then **by feature**, not by layer: `…booking.booking`, `…booking.room`, `…booking.checkin`, not `…controller`, `…service`, `…repository`.
- **Structure inside a feature:** controller (HTTP only) → service (business rules, transactions) → repository. Kafka listeners call a service; they don't contain business logic.
- **Constructor injection** only; no `@Autowired` on fields. Make dependencies `private final`.
- **Records** for DTOs, request/response bodies and event payloads. JPA entities stay classes.
- **Types:** IDs are `UUID`, times are `Instant` (UTC), durations are `Duration`. Never `LocalDateTime` or `Date` for stored or transmitted times. Convert to `CAMPUS_TIMEZONE` only for day buckets.
- **Time is injected:** use an injected `java.time.Clock` instead of `Instant.now()`, so time-dependent rules (check-in window, no-show) can be tested without sleeping.
- **Transactions** on service methods (`@Transactional`), never on controllers.
- **Null handling:** don't return `null` from public methods; use `Optional` for "may not exist" lookups, empty lists for "none".
- **No Lombok.** Records and IDE generation cover what we need, and it keeps the projects dependency-light.
- **Logging** via SLF4J. `INFO` for lifecycle and business events worth seeing in the demo (`Booking {} checked in`), `WARN` for handled problems, `ERROR` for dead-lettered events and bugs. Always log IDs (`eventId`, `bookingId`, `roomId`), never full payloads with personal data or secrets.

## Configuration

From [architecture.md](./architecture.md#cross-cutting-conventions):

- Every setting a deployment may change is an env var, read **only** in `application.yaml` as `${VAR:default}`. Java code injects properties (`@ConfigurationProperties` or `@Value`), never `System.getenv`.
- No hard-coded URLs, hostnames, ports, credentials, intervals or durations in Java or TypeScript. CI enforces this with `scripts/check-hardcoded-config.sh`; a line that really needs a literal (e.g. a fixed protocol constant) ends with a comment `config-check: ok <reason>`.
- Durations are ISO-8601 (`PT15M`).
- A new env var is added in the same PR to `application.yaml`, `docker-compose.yml`, `.env.example` (with a comment), and to [the shared variables table](./architecture.md#shared-configuration-variables) if more than one service uses it.

## REST endpoints

Follow [api.md](./api.md):

- JSON, `camelCase` fields, `UPPER_SNAKE_CASE` enums, paths without the `/api` prefix.
- Validate input with Bean Validation (`@Valid`, `@NotNull`, …) on request records.
- Errors are RFC 9457 Problem Details with the error codes listed in `api.md`, produced by one `@RestControllerAdvice` per service. Expected failures are never `500`.
- Every endpoint has springdoc annotations including its error responses.
- Changing a path, field, status or error code is a [contract change](../CONTRIBUTING.md#pull-requests).

## Kafka

Follow [events.md](./events.md); the essentials:

- Events are JSON strings with the common [envelope](./events.md#envelope); key is always the `roomId` ([ADR 0009](./adr/0009-events-as-json-strings.md)).
- **Producers** (catalog, booking) publish through the transactional outbox ([ADR 0004](./adr/0004-transactional-outbox.md)); never call `KafkaTemplate.send` inside a business transaction.
- **Consumers** follow the [consumer rules](./events.md#consumer-rules): `processed_event` dedup in the same transaction, fixed group id, `earliest`, 3 attempts then `<topic>.DLT`, tolerate unknown references and out-of-order topics.
- Topics are created by `kafka-init` in compose; auto-create is off. A new topic is a contract change.

## Database

- PostgreSQL per service; schema only through **Flyway** migrations in `src/main/resources/db/migration`.
- **Never edit a migration that is on `main`**; add `V<n>__<description>.sql`. If two PRs pick the same version number, the second to merge renumbers.
- With JPA: `ddl-auto: validate`, `open-in-view: false`.
- No foreign keys between data that comes from different topics ([consumer rule 6](./events.md#consumer-rules)).
- Table and column names in `snake_case`, tables singular (`booking`, `processed_event`).

## Tests

- **Business rules get unit tests**, written test-first where practical (booking rules, check-in, no-show, KPI calculations).
- **Integration tests use Testcontainers** (PostgreSQL, Kafka) via the service's `TestcontainersConfiguration`, with the same image tags as compose. Never H2, never embedded Kafka.
- Every consumer has a test that feeds it the example from `contracts/events/`, and one that feeds the same event twice (idempotency).
- Tests are deterministic: inject a fixed `Clock`; wait for async results with Awaitility, not `Thread.sleep`.
- Test names say the behaviour: `rejectsOverlappingBooking()`, `skipsDuplicateEvent()`.
- `./mvnw -B verify` must pass before you push.

## Dashboard (TypeScript)

From [dashboard.md](./services/dashboard.md):

- Vite + plain TypeScript + Chart.js, no framework. No `any` without a comment explaining why; `tsc` must pass without errors or unused code.
- Only relative `/api/...` URLs; Nginx (container) or the Vite dev proxy forwards them to the gateway.
- Types for API responses live in one place and mirror `api.md` / the OpenAPI docs.
- Render times in `CAMPUS_TIMEZONE`; send and receive UTC.
- `npm run build` (type-check + build) must pass.

## Docker and dependencies

- Follow the [spring-service skill](../.claude/skills/spring-service/SKILL.md) and [infrastructure.md](./services/infrastructure.md) for Dockerfiles, healthchecks and compose entries.
- **Pin every version** (images, Maven plugins, npm packages); no `latest`. A version bump happens in every project at once and updates the [pinned versions table](./services/infrastructure.md#pinned-versions).
- Don't add a dependency for something a few lines of code or Spring already do. A new library is mentioned in the PR body.

## Formatting and style

There is no auto-formatter; keep the diff clean instead:

- **Java:** 4 spaces, standard IntelliJ defaults, no wildcard imports, line length ~120.
- **TypeScript:** 2 spaces, single quotes, no semicolons (as in the existing dashboard code).
- **YAML, JSON:** 2 spaces.
- Files end with a newline; LF line endings (see `.gitattributes`).
- Don't reformat code you didn't otherwise change; it hides the real diff.
- Comments explain *why*, not *what*. Reference the doc or ADR when code follows a non-obvious rule.

## Naming and language

- Everything in the repo (code, comments, docs, commits, PRs) is **English**.
- Use the domain terms from the [glossary](../GLOSSARY.md) exactly (booking, check-in, no-show, utilisation, …). A new term goes into the glossary in the same PR.
- Classes by role: `BookingController`, `BookingService`, `BookingRepository`, `RoomEventListener`, `OutboxRelay`. Avoid `Manager`, `Helper`, `Util`.

## Docs

- Docs are the source of truth. When a PR decides or changes behaviour, it updates the doc that describes it.
- Hard-to-reverse decisions get an ADR in [`docs/adr/`](./adr/) (next free number, status `proposed` until reviewed).
- Each service folder keeps its `CLAUDE.md` current: build, test and run commands, and where its work package is.
