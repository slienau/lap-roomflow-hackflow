# RoomFlow

A microservice system that lets a university campus manage its rooms, book them, and see how they are actually used. Occupancy sensors (simulated) report how many people are in each room; RoomFlow compares bookings with real usage and shows the result on a live dashboard.

## Quick start

Needs Docker (Docker Desktop, OrbStack, …). No `.env` is required: every setting has a default; copy `.env.example` to `.env` to override.

```bash
docker compose up --build -d --wait   # returns once every container is healthy
docker compose ps -a                  # kafka-init exited 0, everything else healthy
```

On Windows, run the scripts below in Git Bash (they need `bash`, `curl` and `jq`).

Build and test all services (Java 21, Docker for Testcontainers): `./mvnw verify`.

| URL | What |
|---|---|
| http://localhost:8080 | Dashboard |
| http://localhost:8000/api | API gateway |
| http://localhost:8000/swagger-ui.html | Swagger UI for catalog, booking and analytics (writes: *Authorize* with a `demo-admin` token, see [keycloak.md](docs/services/keycloak.md#keycloak-setup)) |
| http://localhost:8090 | Kafka UI (topics, consumer groups, DLTs) |
| http://localhost:8025 | MailHog (e-mails from notification-service, extension) |
| http://localhost:8180 | Keycloak admin console, user `admin` (extension; tokens for the demo users in [keycloak.md](docs/services/keycloak.md#keycloak-setup)) |

## Architecture

Six Spring Boot services (one of them the notification extension), a dashboard, Kafka, MailHog and Keycloak (extension: the gateway checks its tokens), all started by one `docker compose up`. Full picture, flows and configuration: [docs/architecture.md](docs/architecture.md).

```mermaid
flowchart LR
    user([Browser / demo script])
    dash[dashboard<br/>:8080]
    gw[gateway<br/>:8000]
    cat[catalog-service]
    book[booking-service]
    ana[analytics-service]
    sim[sensor-simulator]
    notif[notification-service]
    mail[(MailHog)]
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
    kafka -- consume --> notif -- SMTP --> mail
```

| Service | Owns | Database | Publishes | Consumes |
|---|---|---|---|---|
| catalog-service | Buildings, rooms | catalog-db | `catalog.rooms` | — |
| booking-service | Bookings, check-in and no-show decisions | booking-db | `bookings.events` | `catalog.rooms` (room replica), `sensors.occupancy` |
| analytics-service | KPIs and chart data (read model) | analytics-db | — | all three topics |
| sensor-simulator | — (in-memory state) | none | `sensors.occupancy` | `catalog.rooms`, `bookings.events` |
| notification-service (extension) | Room-name replica, processed events | notification-db | — (e-mails to MailHog) | `catalog.rooms` (room names), `bookings.events` |
| gateway | — | none | — | — (routes `/api/*`, the only synchronous entry point) |
| dashboard | — | none | — | — (polls the gateway; with live updates on, also holds analytics' change-signal stream open) |

The rules the system is built on:

1. **One owner per entity, one database per service.** No service reads another service's database.
2. **Services talk only through Kafka.** The gateway is the single synchronous path for the dashboard and API clients.
3. **State another service needs travels as an event.** Booking checks rooms against its own replica of `catalog.rooms`; analytics builds everything from events.
4. **Consumers are idempotent, ordered per room, durable and dead-letter after 3 attempts** (below).
5. **Catalog and Booking publish through a transactional outbox** ([ADR 0004](docs/adr/0004-transactional-outbox.md)): the change and its event commit together, so no event is lost and none is published for a rolled-back change. The simulator has no database and sends its readings to Kafka directly.

## Topics and events

Every topic is keyed by `roomId` (all events about one room stay in order) and has 3 partitions. `kafka-init` creates all topics, including the dead-letter topics, before any service starts. Full contract: [docs/events.md](docs/events.md); one example payload per event type in [contracts/events/](contracts/events/).

| Topic | Producer | Consumers | Event types |
|---|---|---|---|
| `catalog.rooms` | catalog-service | booking-service, analytics-service, sensor-simulator, notification-service | `ROOM_CREATED`, `ROOM_UPDATED`, `ROOM_DELETED` |
| `bookings.events` | booking-service | analytics-service, sensor-simulator, notification-service | `BOOKING_CREATED`, `BOOKING_UPDATED`, `BOOKING_CANCELLED`, `BOOKING_CHECKED_IN`, `BOOKING_NO_SHOW` |
| `sensors.occupancy` | sensor-simulator | booking-service, analytics-service | `SENSOR_READING` |
| `<topic>.DLT` | Spring Kafka dead-letter recoverer | — (inspected in Kafka UI) | failed records, unchanged |

- **Envelope:** every event is a JSON string with `eventId` (UUID), `eventType` and `timestamp` (UTC instant of the change), plus the body: a full snapshot of the room or booking after the change, or `roomId` and `peopleCount` for a reading.
- **Idempotent:** each consumer stores processed `eventId`s in a `processed_event` table in the same transaction as the change, so a redelivered event changes nothing. The simulator, which has no database, rebuilds its state from the topics on every start instead ([ADR 0006](docs/adr/0006-simulator-consumes-events.md)).
- **Durable:** fixed consumer groups (the service name), offsets committed after processing, `auto.offset.reset=earliest`. A restarted service resumes where it stopped.
- **Dead letters:** a failing record is tried 3 times, then published unchanged to `<topic>.DLT` and logged with its `eventId`. Invalid JSON goes there after the first attempt. Processing continues with the next record.

## Running the demo

The demo walks the six steps of the assignment with [`demo/demo.sh`](demo/demo.sh). It needs Docker, `curl` and `jq`, and a short check-in window so step 4 takes a minute instead of a quarter of an hour:

```bash
export CHECKIN_WINDOW=PT1M                # or set it in .env
docker compose up --build -d --wait       # step 1; open http://localhost:8080
demo/warmup.sh                            # optional, before the demo: fills the charts (about 6 minutes)
demo/demo.sh                              # steps 1-6, pausing for Enter between them
```

With `AUTH_ENABLED=true` (the default) the script sends a Keycloak token of `demo-admin` with every write, so step 1 needs a healthy `keycloak` container. If Keycloak does not start, switch the checks off with `AUTH_ENABLED=false docker compose up -d --wait --no-deps gateway` and run the script again: it then sends no tokens. `--no-deps` recreates only the gateway; without it, a shell that does not have `CHECKIN_WINDOW` set would also recreate booking-service with the 15-minute default.

Each step checks its own result and the script stops at the first one that is not green. Lines starting with `LOOK` say what to show on the dashboard or in MailHog. The e-mails of the notification extension are checked too, but a missing one only prints `WARN`: it never stops the required steps. `demo/demo.sh --no-pause` runs straight through (about 2 minutes), and every run creates its own building, so it can be repeated without a clean start.

| Step | What the script does | Where to look |
|---|---|---|
| 1 | Checks that the gateway answers, every service is healthy and booking-service runs with a short check-in window. Finds out whether the gateway checks tokens and, if so, fetches a token of `demo-admin` from Keycloak | Dashboard, `docker compose ps` |
| 2 | Creates building `Demo Hall <n>` (run *n* on this stack) and room `D<n>-101`, then a booking for it. It retries `400 UNKNOWN_ROOM` for up to 5 s (see eventual consistency below) | Building filter, live occupancy, MailHog ("Booking confirmed") |
| 3 | Books `D<n>-101`, then an overlapping slot: rejected with `409 BOOKING_OVERLAP`. Then the other business rules: 31 attendees for the room of 30 get `409 CAPACITY_EXCEEDED`, and a booking with `end` before `start` and an invalid `organizer` gets `400` listing both fields in `errors` | Problem Details bodies printed by the script |
| 4 | Books `[attend]` in `D<n>-101` and `[no-show]` in a second room `D<n>-102`, both starting 30 s later, and waits: the first turns `CHECKED_IN`, the second `NO_SHOW` | Live occupancy, KPIs (rooms occupied, no-show rate), MailHog ("No-show warning") |
| 5 | `docker compose stop analytics-service`, three more bookings, `docker compose start analytics-service`; passes when analytics counts exactly the bookings the script created | Banner while analytics is down, bookings over time |
| 6 | Deletes `D<n>-101`: its two future bookings turn `CANCELLED`, the checked-in `[attend]` booking keeps its status | Script output, dashboard |

**Presenter notes:** two places where the demo departs from the assignment on purpose. Be ready to explain them.

- `CHECKIN_WINDOW=PT1M` shortens the assignment's 15-minute check-in rule to one minute, so step 4 fits in the demo. The window is configurable, and without the variable it stays `PT15M` (`docker-compose.yml`, `.env.example`).
- Live Occupancy draws a bar only for rooms in use. Empty rooms are compact rows below them that still show `0 / capacity`. The assignment suggests a bar for every room, but with many empty rooms the few bars that matter got lost ([layout decisions](docs/design/README.md#layout-decisions)).

**Charts on demo day:** there is no seeded history ([decision](docs/services/simulator.md#stretch-demo-history)), so a fresh stack starts with an empty no-show rate and empty 7-day charts, and step 6 deletes the room of the demo's only checked-in booking, which would leave the no-show rate at 100 %. [`demo/warmup.sh`](demo/warmup.sh) gives the dashboard a few minutes of real use first: run after the last `docker compose down -v` and before the demo, it books five `[attend]` bookings and one `[no-show]` booking in seed rooms, which the demo never deletes, and waits until all of them have ended (`--minutes N` makes the longest one last N minutes instead of 5). It books through the gateway with the demo's own helpers ([`demo/lib.sh`](demo/lib.sh)), so every number on the dashboard still comes from the simulator, Booking and Analytics. Bookings over time shows only today, because it counts bookings by the day they were created ([details](docs/services/dashboard.md#demo-warm-up)).

Every request goes through the gateway at `http://localhost:8000/api`. The OpenAPI specification of each service is in [openapi/](openapi/) (exported with `scripts/export-openapi.sh`), the live spec of each service is served at `http://localhost:8000/api/docs/<service>`, and Swagger UI at `http://localhost:8000/swagger-ui.html` lets you browse and try all three.

## How we interpreted the specification

Where the assignment leaves room, the team decided as follows. The binding version is [docs/architecture.md](docs/architecture.md), the work packages in [docs/services/](docs/services/) and the [ADRs](docs/adr/).

- **`DELETE /bookings/{id}` cancels** the booking (status `CANCELLED`, `reason = USER`, 204) instead of removing it. Analytics and the demo need the history, and the status model already has `CANCELLED` ([ADR 0008](docs/adr/0008-delete-booking-means-cancel.md)).
- **Check-in window:** a booking is checked in when a reading with at least one person arrives in `[start, min(start + CHECKIN_WINDOW, end))`. `CHECKIN_WINDOW` defaults to 15 minutes ("within 15 minutes of the start"). Readings before the start never count, and the window never reaches into a back-to-back booking.
- **No-show** is decided by Booking, not by the simulator: once the window has ended and Booking has processed a reading of that room from after the window, so a lagging consumer never marks an attended booking as no-show. If no readings arrive at all, the booking turns `NO_SHOW` after `NO_SHOW_GRACE` ([ADR 0005](docs/adr/0005-check-in-evaluated-by-booking.md)).
- **Eventual consistency of the room replica:** Booking never calls Catalog. A room created a moment ago reaches Booking's replica through `catalog.rooms` shortly afterwards; until then a booking for it is rejected with `400 UNKNOWN_ROOM`, and the demo script retries. This is the deliberate price of rule 2 above.
- **Deleting a room** cancels its bookings that have not checked in yet and have not ended (`reason = ROOM_DELETED`); checked-in bookings stay as they are.
- **Catalog input:** room `type` is written in upper case, `LECTURE`, `LAB` or `MEETING`, in request bodies, the `?type=` filter and events alike; `lab` is rejected with `400`. `equipment` is required: a list of strings, `[]` for none. `capacity` is 1 to 1000. Room names are unique within a building (`409`). A building that still has rooms cannot be deleted (`409 BUILDING_NOT_EMPTY`): its rooms are deleted first, so each room's future bookings are cancelled through that room's own `ROOM_DELETED` event.
- **Booking input:** `organizer` is the organizer's e-mail address (the notification extension writes to it). `start` and `end` are instants with `Z` or an offset (`2026-12-09T10:00:00Z`, `2026-12-09T11:00:00+01:00`); a time without one is rejected with `400`. `start` may lie at most 1 minute in the past (on `PUT` only when it changes, so an ongoing booking can still be edited). A booking keeps its room: to move it, cancel it and create a new one. `PUT` accepts `status` only as `CANCELLED`, which cancels like `DELETE`, or `CONFIRMED`, which keeps it. Anything else is rejected with `400`. Only a `CONFIRMED` booking can be changed or cancelled: any other status, an already cancelled booking included, gets `409 ILLEGAL_STATUS_TRANSITION`.
- **Only active bookings block a room:** overlap is checked only against `CONFIRMED` and `CHECKED_IN` bookings, and capacity compares a booking's `expectedAttendees` with the room's capacity. Intervals include their start and exclude their end, so back-to-back bookings are allowed.
- **The simulator learns rooms and bookings from events** and plans plausible readings: zero outside bookings (with occasional passers-by), 70–100 % of the expected attendees for attended bookings, zero for no-shows. `[attend]` and `[no-show]` in a booking's title force the outcome for the demo ([ADR 0006](docs/adr/0006-simulator-consumes-events.md)).
- **Events:** every event carries the envelope `eventId`, `eventType` and `timestamp`, sensor readings included: a reading is `eventId`, `eventType` (`SENSOR_READING`), `timestamp`, `roomId` and `peopleCount`, and one without `eventType` ends in the dead-letter topic. "After 3 attempts" holds for every record that can be parsed; one that cannot, such as invalid JSON, goes to the dead-letter topic after the first attempt, because a retry cannot repair it.
- **Analytics numbers** ([GLOSSARY.md](GLOSSARY.md)): bookings per day count created bookings, cancelled ones included; utilisation is occupied time inside non-cancelled bookings divided by booked time, so it never exceeds 100 %; day buckets use `CAMPUS_TIMEZONE`. Bookings today counts the non-cancelled bookings that start today. The no-show rate is `NO_SHOW / (CHECKED_IN + NO_SHOW)` over the bookings that started in the last 7 days. Top rooms ranks by the non-cancelled bookings that started in the last 7 days, so upcoming bookings do not count yet. A deleted room leaves every figure except bookings per day, and its bookings with it.
- **Authentication** (extension): per [ADR 0007](docs/adr/0007-auth-at-the-gateway.md) it happens only at the gateway, with reads public. With `AUTH_ENABLED=true` (the default) the gateway checks Keycloak tokens: creating, changing or deleting buildings and rooms needs the realm role `admin`, booking writes need `user` or `admin`; without a token it answers `401`, with the wrong role `403` ([keycloak.md](docs/services/keycloak.md#how-the-gateway-checks-tokens)). The demo script fetches a token of `demo-admin` by itself. `AUTH_ENABLED=false` accepts every request without a token, so a broken Keycloak never blocks the demo: restarting the gateway with it is enough.
- **Live updates** (extension): analytics sends a data-free change signal ("bookings changed", "occupancy changed", "rooms changed") on a Server-Sent Events stream after it commits an event, and the dashboard reloads only the widgets that show that kind of data, through the same REST endpoints. While the stream is connected the full poll slows to `DASHBOARD_LIVE_REFRESH_INTERVAL` (30 s); without it (analytics down, or `LIVE_UPDATES_ENABLED=false`) the dashboard polls every `DASHBOARD_REFRESH_INTERVAL` as before ([ADR 0010](docs/adr/0010-live-updates-as-change-signals.md), [live-updates.md](docs/services/live-updates.md)).

## Verifying it

- CI runs `./mvnw verify` for every service (unit tests and Testcontainers integration tests against real PostgreSQL and Kafka), the dashboard build, `docker compose config`, and checks for event contracts and hard-coded configuration.
- `CHECKIN_WINDOW=PT1M scripts/restart-test.sh --strict --fresh-images` builds every image without cache, starts the stack from scratch twice, then restarts every container in turn while producing events. It checks that nothing is lost: all consumer groups are back at lag 0, there are no new dead letters, and an attended booking whose check-in window ends while booking-service is down still ends `CHECKED_IN` ([infrastructure.md](docs/services/infrastructure.md#restart-tests)). It ran green at M2 and again before the hand-in (2026-12-10, last on `main` at ceeffb1: 114 passed, 0 failed, 0 skipped).
- `demo/demo.sh --no-pause` is the end-to-end check of the six demo steps.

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
