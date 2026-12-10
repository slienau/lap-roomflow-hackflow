# Spec requirements

Every requirement of the assignment, [`docs/RoomFlow — Hackathon System Specification (LAP).pdf`](../../../docs/RoomFlow%20—%20Hackathon%20System%20Specification%20%28LAP%29.pdf), one row each, in the spec's own words and values. The hand-in audit ([handin.md](handin.md)) gives every row a status. The PDF is the source; this list exists so that every run checks the same rows. The criteria and weights, the six demo steps and the hand-in items are in [rubric.md](rubric.md) and are not repeated here.

Each section names the rubric criterion its rows count for.

## Scenario (Decomposition)

| ID | Requirement |
|---|---|
| SC-1 | Buildings, rooms and bookings are managed through REST APIs with full CRUD. |
| SC-2 | Services exchange events asynchronously through a message broker. |
| SC-3 | The system ingests a simulated stream of occupancy readings from room sensors. |
| SC-4 | It computes a small set of usage KPIs and displays them on a web dashboard. |
| SC-5 | It starts from scratch with a single `docker compose up`. |
| SC-6 | Every service runs in its own container. |

## Entities (CRUD)

Each entity belongs to exactly one service, which owns its database. The spec lists the *main* fields: more fields are allowed, these must exist under these names.

| ID | Entity | Owner | Main fields | Endpoints |
|---|---|---|---|---|
| EN-1 | Building | Catalog | `id`, `name`, `address` | `GET/POST /buildings`, `GET/PUT/DELETE /buildings/{id}` |
| EN-2 | Room | Catalog | `id`, `buildingId`, `name`, `capacity`, `type` (lecture, lab, meeting), `equipment` | `GET/POST /rooms`, `GET/PUT/DELETE /rooms/{id}`, filters `?buildingId=&minCapacity=&type=` |
| EN-3 | Booking | Booking | `id`, `roomId`, `organizer`, `title`, `start`, `end`, `expectedAttendees`, `status` (`CONFIRMED`, `CANCELLED`, `CHECKED_IN`, `NO_SHOW`) | `GET/POST /bookings`, `GET/PUT/DELETE /bookings/{id}`, filters `?roomId=&from=&to=` |

## Business rules (CRUD)

| ID | Requirement |
|---|---|
| BR-1a | A booking is rejected with HTTP 409 if it overlaps another confirmed booking of the same room. |
| BR-1b | A booking is rejected with HTTP 409 if `expectedAttendees` exceeds the room capacity. |
| BR-2 | Booking never calls Catalog synchronously to validate a room: it keeps a local read-only replica of rooms, updated from Catalog events. |
| BR-3 | Deleting a room cancels all its future bookings, through events, not through a shared database. |
| BR-4 | A booking becomes `CHECKED_IN` when the room's sensor reports at least one person within 15 minutes of the start; otherwise it becomes `NO_SHOW`. |
| BR-5a | All APIs return JSON. |
| BR-5b | All APIs validate input: HTTP 400 with an error message. |
| BR-5c | All APIs are documented with OpenAPI. |

## Architecture (Decomposition)

| ID | Requirement |
|---|---|
| AR-1 | The gateway is the only synchronous path, from the dashboard and API clients to the services; single entry point `/api/*`. |
| AR-2 | Services never call each other. |
| AR-3 | Services never read another service's database. |
| AR-4 | All coordination goes through the three broker topics `catalog.rooms`, `bookings.events`, `sensors.occupancy`. |
| AR-5 | Four services (Catalog, Booking, Analytics, Sensor Simulator), a gateway, a dashboard and a broker. |

## Messaging (Messaging)

| ID | Requirement |
|---|---|
| MS-0 | Every change of state that another service cares about is published as an event; every consumer gets its own copy. |
| MS-T1 | `catalog.rooms`: produced by Catalog; consumed by Booking and Analytics; payload `eventType` (`ROOM_CREATED`, `ROOM_UPDATED`, `ROOM_DELETED`), room snapshot, `timestamp`. |
| MS-T2 | `bookings.events`: produced by Booking; consumed by Analytics and Notification; payload `eventType` (`BOOKING_CREATED`, `BOOKING_UPDATED`, `BOOKING_CANCELLED`, `BOOKING_CHECKED_IN`, `BOOKING_NO_SHOW`), booking snapshot, `timestamp`. |
| MS-T3 | `sensors.occupancy`: produced by the Sensor Simulator; consumed by Booking and Analytics; payload `roomId`, `peopleCount`, `timestamp`. |
| MS-1a | Every event carries an `eventId` (UUID). |
| MS-1b | Consumers are idempotent: processing the same event twice has no extra effect. |
| MS-2 | Events about the same room are processed in order (Kafka: `roomId` as the message key). |
| MS-3 | A consumer that was down catches up on missed events when it restarts (Kafka consumer groups). |
| MS-4 | A message that cannot be processed after 3 attempts goes to a dead-letter topic and is logged, not lost. |
| MS-5a | The Sensor Simulator publishes one reading per room every 5 seconds, configurable. |
| MS-5b | Its values are plausible: mostly zero outside bookings, close to `expectedAttendees` during them, with some random no-shows. |

## Dashboard (Dashboard)

The visual of each element is the spec's suggestion; what it shows is required.

| ID | Requirement |
|---|---|
| DA-1 | Analytics builds its own read model purely from events (no queries to other services' databases) and exposes it through `GET /analytics/...` endpoints. |
| DA-2 | A single-page web dashboard calls those endpoints and refreshes every 5 to 10 seconds (polling, or WebSocket/SSE as an extension). |
| DA-3 | KPI tiles: rooms, bookings today, rooms occupied now, no-show rate (last 7 days). Suggested: four number tiles. |
| DA-4 | Live occupancy: current `peopleCount` / capacity for each room. Suggested: horizontal bars, colour by level. |
| DA-5 | Bookings over time: bookings created per day, last 14 days. Suggested: line chart. |
| DA-6 | Booked vs used: per room, booked hours vs hours with occupancy > 0, last 7 days. Suggested: grouped bars. |
| DA-7 | Top rooms: the 5 most booked rooms, with utilisation %. Suggested: table. |
| DA-8 | A filter by building. |

## Deployment (Decomposition)

| ID | Requirement |
|---|---|
| DP-0 | The whole system starts on a clean machine with `docker compose up --build`, with no manual step in between. |
| DP-C1 | Container `broker`: Kafka (KRaft mode), ActiveMQ Artemis or RabbitMQ; topics created at start-up (init container or auto-create). |
| DP-C2 | Container `catalog-service`, built from `./catalog`, own database `catalog-db`. |
| DP-C3 | Container `booking-service`, built from `./booking`, own database `booking-db`. |
| DP-C4 | Container `analytics-service`, built from `./analytics`, own database `analytics-db` (any type). |
| DP-C5 | Container `sensor-simulator`, built from `./simulator`; reading interval set by an environment variable. |
| DP-C6 | Container `dashboard`, built from `./dashboard`, served by Nginx, port 8080 on the host. |
| DP-C7 | Container `gateway`: Nginx or Spring Cloud Gateway; single entry point `/api/*` towards the services. |
| DP-C8 | Containers `catalog-db`, `booking-db`, `analytics-db`: PostgreSQL, MySQL or MongoDB (`analytics-db`: any type), with named volumes. |
| DP-1 | Every service has a multi-stage Dockerfile: build stage, then a slim runtime image. |
| DP-2 | Configuration (URLs, credentials, intervals) comes from environment variables or a `.env` file, never hard-coded. |
| DP-3 | Services declare healthchecks; `depends_on` uses `condition: service_healthy` for the broker and the databases. |
| DP-4 | Catalog loads seed data at first start: 2 buildings and at least 10 rooms. |
| DP-5 | Stopping and restarting a single service (`docker compose restart booking-service`) loses no events. |

## Demo and hand-in (Quality)

| ID | Requirement |
|---|---|
| DE-1 | The demo scenario runs live in 5 minutes. Its six steps: [rubric.md](rubric.md#demo-scenario). |
| DE-2 | The repository contains every hand-in item: [rubric.md](rubric.md#hand-in-items). |

## Extensions (Quality)

Optional in the spec; the team builds all three ([`docs/PLAN.md`](../../../docs/PLAN.md#extensions)).

| ID | Requirement |
|---|---|
| EX-1 | A Notification service consumes `bookings.events` and sends e-mails to a local MailHog container: booking confirmed, no-show warning. |
| EX-2 | Authentication with Keycloak (JWT) at the gateway, with roles `admin` and `user`. |
| EX-3 | Live dashboard updates through WebSocket or Server-Sent Events. |
