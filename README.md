# RoomFlow

A microservice system that lets a university campus manage its rooms, book them, and see how they are actually used. Occupancy sensors (simulated) report how many people are in each room; RoomFlow compares bookings with real usage and shows the result on a live dashboard.

## Quick start

Needs Docker (Docker Desktop, OrbStack, …). No `.env` is required: every setting has a default; copy `.env.example` to `.env` to override.

```bash
docker compose up --build -d
docker compose ps          # every container healthy, kafka-init exited 0
```

Build and test all services (Java 21, Docker for Testcontainers): `./mvnw verify`.

| URL | What |
|---|---|
| http://localhost:8080 | Dashboard |
| http://localhost:8000/api | API gateway |
| http://localhost:8090 | Kafka UI (topics, consumer groups, DLTs) |
| http://localhost:8025 | MailHog (e-mails, extension after M2) |
| http://localhost:8180 | Keycloak (extension after M2) |

## Architecture

Six Spring Boot services, a dashboard and Kafka, all started by one `docker compose up`. Full picture, flows and configuration: [docs/architecture.md](docs/architecture.md).

```mermaid
flowchart LR
    user([Browser / demo script])
    dash[dashboard<br/>:8080]
    gw[gateway<br/>:8000]
    cat[catalog-service]
    book[booking-service]
    ana[analytics-service]
    sim[sensor-simulator]
    kafka[(Kafka<br/>catalog.rooms<br/>bookings.events<br/>sensors.occupancy)]
    catdb[(catalog-db)]
    bookdb[(booking-db)]
    anadb[(analytics-db)]

    user --> dash -- /api/* --> gw
    user --> gw
    gw --> cat & book & ana
    cat --- catdb
    book --- bookdb
    ana --- anadb
    cat -- publish --> kafka
    book <-- publish + consume --> kafka
    kafka -- consume --> ana
    sim <-- consume rooms + bookings / publish readings --> kafka
```

| Service | Owns | Database | Publishes | Consumes |
|---|---|---|---|---|
| catalog-service | Buildings, rooms | catalog-db | `catalog.rooms` | — |
| booking-service | Bookings, check-in and no-show decisions | booking-db | `bookings.events` | `catalog.rooms` (room replica), `sensors.occupancy` |
| analytics-service | KPIs and chart data (read model) | analytics-db | — | all three topics |
| sensor-simulator | — (in-memory state) | none | `sensors.occupancy` | `catalog.rooms`, `bookings.events` |
| gateway | — | none | — | — (routes `/api/*`, the only synchronous entry point) |
| dashboard | — | none | — | — (polls the gateway) |

The rules the system is built on:

1. **One owner per entity, one database per service.** No service reads another service's database.
2. **Services talk only through Kafka.** The gateway is the single synchronous path for the dashboard and API clients.
3. **State another service needs travels as an event.** Booking checks rooms against its own replica of `catalog.rooms`; analytics builds everything from events.
4. **Consumers are idempotent, ordered per room, durable and dead-letter after 3 attempts** (below).
5. **Producers use a transactional outbox** ([ADR 0004](docs/adr/0004-transactional-outbox.md)): the change and its event commit together, so no event is lost and none is published for a rolled-back change.

## Topics and events

Every topic is keyed by `roomId` (all events about one room stay in order) and has 3 partitions. `kafka-init` creates all topics, including the dead-letter topics, before any service starts. Full contract: [docs/events.md](docs/events.md); one example payload per event type in [contracts/events/](contracts/events/).

| Topic | Producer | Consumers | Event types |
|---|---|---|---|
| `catalog.rooms` | catalog-service | booking-service, analytics-service, sensor-simulator | `ROOM_CREATED`, `ROOM_UPDATED`, `ROOM_DELETED` |
| `bookings.events` | booking-service | analytics-service, sensor-simulator | `BOOKING_CREATED`, `BOOKING_UPDATED`, `BOOKING_CANCELLED`, `BOOKING_CHECKED_IN`, `BOOKING_NO_SHOW` |
| `sensors.occupancy` | sensor-simulator | booking-service, analytics-service | `SENSOR_READING` |
| `<topic>.DLT` | Spring Kafka dead-letter recoverer | — (inspected in Kafka UI) | failed records, unchanged |

- **Envelope:** every event is a JSON string with `eventId` (UUID), `eventType` and `timestamp` (UTC instant of the change), plus the body: a full snapshot of the room or booking after the change, or `roomId` and `peopleCount` for a reading.
- **Idempotent:** each consumer stores processed `eventId`s in a `processed_event` table in the same transaction as the change, so a redelivered event changes nothing. The simulator, which has no database, rebuilds its state from the topics on every start instead ([ADR 0006](docs/adr/0006-simulator-consumes-events.md)).
- **Durable:** fixed consumer groups (the service name), offsets committed after processing, `auto.offset.reset=earliest`. A restarted service resumes where it stopped.
- **Dead letters:** a failing record is tried 3 times, then published unchanged to `<topic>.DLT` and logged with its `eventId`. Invalid JSON goes there after the first attempt. Processing continues with the next record.

## Running the demo

The demo walks the six steps of the assignment. It needs Docker, `curl` and `jq`, and a short check-in window so step 4 takes a minute instead of a quarter of an hour:

```bash
export CHECKIN_WINDOW=PT1M       # or set it in .env
docker compose up --build -d     # step 1; open http://localhost:8080
./demo/demo.sh                   # walks steps 2-6, pausing between them
```

| Step | What happens | Where to look |
|---|---|---|
| 1 | `docker compose up` starts everything; seed data: 2 buildings, 12 rooms | Dashboard, `docker compose ps` |
| 2 | Create a building and a room; Booking accepts a booking for the new room | Dashboard KPIs |
| 3 | Two bookings for the same room, the second overlapping: it is rejected with `409 BOOKING_OVERLAP` | Problem Details body printed by the script |
| 4 | One `[attend]` and one `[no-show]` booking start about 30 s later: the first turns `CHECKED_IN`, the second `NO_SHOW` | Live occupancy, no-show rate |
| 5 | `docker compose stop analytics-service`, more bookings, `docker compose start analytics-service`: the dashboard catches up | Bookings per day, KPIs |
| 6 | Delete the room: its bookings that have not checked in turn `CANCELLED` | Script output, dashboard |

Every request goes through the gateway at `http://localhost:8000/api`. The OpenAPI specification of each service is in [openapi/](openapi/) (exported with `scripts/export-openapi.sh`), and the live spec of each service is served at `http://localhost:8000/api/docs/<service>`.

## How we interpreted the specification

Where the assignment leaves room, the team decided as follows. The binding version is [docs/architecture.md](docs/architecture.md), the work packages in [docs/services/](docs/services/) and the [ADRs](docs/adr/).

- **`DELETE /bookings/{id}` cancels** the booking (status `CANCELLED`, `reason = USER`, 204) instead of removing it. Analytics and the demo need the history, and the status model already has `CANCELLED` ([ADR 0008](docs/adr/0008-delete-booking-means-cancel.md)).
- **Check-in window:** a booking is checked in when a reading with at least one person arrives in `[start, min(start + CHECKIN_WINDOW, end))`. `CHECKIN_WINDOW` defaults to 15 minutes ("within 15 minutes of the start"). Readings before the start never count, and the window never reaches into a back-to-back booking.
- **No-show** is decided by Booking, not by the simulator: once the window has ended and Booking has processed a reading of that room from after the window, so a lagging consumer never marks an attended booking as no-show. If no readings arrive at all, the booking turns `NO_SHOW` after `NO_SHOW_GRACE` ([ADR 0005](docs/adr/0005-check-in-evaluated-by-booking.md)).
- **Eventual consistency of the room replica:** Booking never calls Catalog. A room created a moment ago reaches Booking's replica through `catalog.rooms` shortly afterwards; until then a booking for it is rejected with `400 UNKNOWN_ROOM`, and the demo script retries. This is the deliberate price of rule 2 above.
- **Deleting a room** cancels its bookings that have not checked in yet and have not ended (`reason = ROOM_DELETED`); checked-in bookings stay as they are.
- **Only active bookings block a room:** overlap and capacity are checked against `CONFIRMED` and `CHECKED_IN` bookings. Intervals include their start and exclude their end, so back-to-back bookings are allowed.
- **The simulator learns rooms and bookings from events** and plans plausible readings: zero outside bookings (with occasional passers-by), 70–100 % of the expected attendees for attended bookings, zero for no-shows. `[attend]` and `[no-show]` in a booking's title force the outcome for the demo ([ADR 0006](docs/adr/0006-simulator-consumes-events.md)).
- **Analytics numbers** ([GLOSSARY.md](GLOSSARY.md)): bookings per day count created bookings, cancelled ones included; utilisation is occupied time inside non-cancelled bookings divided by booked time, so it never exceeds 100 %; day buckets use `CAMPUS_TIMEZONE`.
- **Authentication** (extension) happens only at the gateway, and reads are public ([ADR 0007](docs/adr/0007-auth-at-the-gateway.md)).

## Verifying it

- CI runs `./mvnw verify` for every service (unit tests and Testcontainers integration tests against real PostgreSQL and Kafka), the dashboard build, `docker compose config`, and checks for event contracts and hard-coded configuration.
- `scripts/restart-test.sh --strict` starts the stack from scratch, restarts every service in turn while producing events, and checks that nothing is lost: all consumer groups back at lag 0 and no new dead letters ([infrastructure.md](docs/services/infrastructure.md#restart-tests)).

## Documentation

| Document | Contents |
|---|---|
| [docs/PLAN.md](docs/PLAN.md) | Team plan: ownership, timeline, working agreement, open decisions |
| [docs/architecture.md](docs/architecture.md) | Containers, invariants, key flows, booking lifecycle, configuration |
| [docs/events.md](docs/events.md) | Topics, event envelope and bodies, consumer and producer rules |
| [docs/api.md](docs/api.md) | REST conventions, status codes, error format, OpenAPI |
| [docs/services/](docs/services/) | One work package per service with acceptance criteria |
| [docs/adr/](docs/adr/) | Architecture decision records |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Prerequisites (versions to install), first run, workflow from issue to merged PR |
| [docs/code-review.md](docs/code-review.md) | How code reviews work, reviewer checklist, definition of done |
| [docs/guidelines.md](docs/guidelines.md) | Coding guidelines for Java/Spring, Kafka, REST, tests, dashboard |
| [docs/claude-code.md](docs/claude-code.md) | How the team works with Claude Code |
| [GLOSSARY.md](GLOSSARY.md) | Domain language |
| [contracts/events/](contracts/events/) | Example payload for every event type |
| [Specification (PDF)](docs/RoomFlow%20—%20Hackathon%20System%20Specification%20%28LAP%29.pdf) | The original assignment |
