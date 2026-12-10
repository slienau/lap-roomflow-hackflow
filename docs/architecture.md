# RoomFlow Architecture

RoomFlow lets a campus manage rooms, book them, and compare bookings with real occupancy measured by (simulated) sensors. The full assignment is in [`RoomFlow — Hackathon System Specification (LAP).pdf`](./RoomFlow%20—%20Hackathon%20System%20Specification%20%28LAP%29.pdf). This document is the team's binding interpretation of it. Terms are defined in [`GLOSSARY.md`](../GLOSSARY.md).

## Invariants

These rules are graded and non-negotiable:

1. **One owner per entity.** Catalog owns Buildings and Rooms. Booking owns Bookings. Each service owns exactly one database and is the only process that connects to it.
2. **The gateway is the only synchronous path.** Dashboard and API clients call `/api/*` on the gateway. Services talk to each other exclusively through Kafka events.
3. **State that another service needs travels as an event.** Booking keeps a local Room replica built from `catalog.rooms`; Analytics builds its read model purely from events.
4. **Consumers are idempotent, ordered per room, durable, and dead-letter after 3 attempts.** Details in [`events.md`](./events.md).
5. **`docker compose up --build` on a clean machine starts everything** with no manual step.

## Containers

```mermaid
flowchart TB
    user([Browser / demo script])
    dash[dashboard<br/>Nginx + SPA<br/>:8080]
    gw[gateway<br/>Spring Cloud Gateway<br/>:8000]
    kc[keycloak<br/>:8180<br/>extension]
    cat[catalog-service]
    book[booking-service]
    ana[analytics-service]
    notif[notification-service<br/>extension]
    sim[sensor-simulator]
    mail[mailhog<br/>:8025<br/>extension]
    kafka[(Kafka KRaft<br/>catalog.rooms · bookings.events · sensors.occupancy)]
    catdb[(catalog-db)]
    bookdb[(booking-db)]
    anadb[(analytics-db)]
    notifdb[(notification-db<br/>extension)]

    user --> dash
    user --> gw
    dash -- "/api/* (proxied)" --> gw
    gw -. JWT validation .-> kc
    gw --> cat & book & ana
    cat --- catdb
    book --- bookdb
    ana --- anadb
    notif --- notifdb
    cat -- publish --> kafka
    book <-- publish + consume --> kafka
    kafka -- consume --> ana
    kafka -- consume --> notif
    sim <-- publish readings / consume rooms + bookings --> kafka
    notif -- SMTP --> mail
```

| Container | Built from / image | Host port | Owner (work package) |
|---|---|---|---|
| `broker` | Kafka, KRaft mode, named volume | — | [infrastructure](./services/infrastructure.md) |
| `kafka-init` | Kafka image, creates topics then exits | — | [infrastructure](./services/infrastructure.md) |
| `catalog-service` | `./catalog` | — | [catalog](./services/catalog.md) |
| `booking-service` | `./booking` | — | [booking](./services/booking.md) |
| `analytics-service` | `./analytics` | — | [analytics](./services/analytics.md) |
| `sensor-simulator` | `./simulator` | — | [simulator](./services/simulator.md) |
| `notification-service` | `./notification` | — | [notification](./services/notification.md) (extension) |
| `dashboard` | `./dashboard`, served by Nginx | 8080 | [dashboard](./services/dashboard.md) |
| `gateway` | `./gateway`, Spring Cloud Gateway (Server Web MVC) | 8000 | [gateway](./services/gateway.md) |
| `keycloak` | Keycloak, realm imported at start | 8180 | [keycloak](./services/keycloak.md) (extension) |
| `mailhog` | MailHog | 8025 (UI) | [notification](./services/notification.md) (extension) |
| `catalog-db`, `booking-db`, `analytics-db` | PostgreSQL, named volumes | — | [infrastructure](./services/infrastructure.md) |
| `notification-db` | PostgreSQL, named volume | — | [notification](./services/notification.md) (extension) |
| `kafka-ui` (optional) | Kafka UI, for debugging and showing the DLT in the demo | 8090 | [infrastructure](./services/infrastructure.md) |

Containers marked *extension* are added to `docker-compose.yml` when their extension is built ([PLAN.md](./PLAN.md#extensions)).

Services expose no host ports. Everything goes through the gateway, which keeps invariant 2 visible in `docker-compose.yml`.

**Container ports:** every Spring service, the gateway included, listens on Spring's default `8080` inside its container. Host ports in the table are mappings onto that, e.g. gateway `8000:8080`. Containers address each other by service name and container port: `http://gateway:8080`, `http://catalog-service:8080`, `http://keycloak:8080`.

## Key flows

### Create a booking

1. Client `POST /api/bookings` → gateway → booking-service.
2. Booking validates the input (400), looks up the room in its **Room replica** (unknown or deleted room → 400), checks capacity and overlap (409).
3. Booking stores the booking as `CONFIRMED` and an outbox row in one transaction ([ADR 0004](./adr/0004-transactional-outbox.md)).
4. The outbox relay publishes `BOOKING_CREATED` on `bookings.events` (key = `roomId`).
5. Analytics updates its read model; the simulator starts planning readings for it; Notification (extension) sends the confirmation e-mail.

### Delete a room

1. `DELETE /api/rooms/{id}` → catalog deletes the room and publishes `ROOM_DELETED`.
2. Booking marks the replica entry as deleted and cancels every `CONFIRMED` booking of that room whose `end` is after the event's timestamp (upcoming ones and ongoing ones not yet checked in), publishing `BOOKING_CANCELLED` with `reason = ROOM_DELETED` for each.
3. Analytics removes the room from live views; the cancelled bookings drop out of booked hours.

### Check-in or no-show

1. The simulator publishes one `SENSOR_READING` per room every `SIMULATOR_INTERVAL`.
2. Booking consumes readings. A reading with `peopleCount ≥ 1` inside the **check-in window** of a `CONFIRMED` booking turns it `CHECKED_IN`. The window starts at the booking's start and lasts `CHECKIN_WINDOW`, but never past the booking's end.
3. A scheduler in Booking turns every `CONFIRMED` booking whose check-in window has ended into `NO_SHOW`, once Booking has processed a reading of that room from after the window (or `NO_SHOW_GRACE` has passed without any) ([ADR 0005](./adr/0005-check-in-evaluated-by-booking.md)).
4. Each transition is published as `BOOKING_CHECKED_IN` / `BOOKING_NO_SHOW`.

### Analytics catches up after downtime

Analytics commits Kafka offsets only after it has processed an event. When it restarts, its consumer group resumes from the last committed offset, and the processed-events table makes redelivered events harmless.

### Live dashboard update (extension)

1. Analytics applies an event to its read model and, after the commit, marks that kind of data (rooms, bookings or occupancy) as changed.
2. At most once per `STREAM_SIGNAL_INTERVAL`, analytics sends a change signal for every marked kind on `GET /api/analytics/stream`, a Server-Sent Events stream that passes the gateway like every other request.
3. The dashboard reloads the widgets that show that kind of data through the REST endpoints it already uses. The signal carries no data.
4. Without the stream (switched off, or analytics down) the dashboard polls as before.

Details: [live-updates](./services/live-updates.md), [ADR 0010](./adr/0010-live-updates-as-change-signals.md).

## Booking lifecycle

```mermaid
stateDiagram-v2
    [*] --> CONFIRMED: POST /bookings
    CONFIRMED --> CHECKED_IN: occupancy ≥ 1 within check-in window
    CONFIRMED --> NO_SHOW: check-in window ended without occupancy
    CONFIRMED --> CANCELLED: DELETE /bookings/{id}, PUT status=CANCELLED, or room deleted
    CHECKED_IN --> [*]
    NO_SHOW --> [*]
    CANCELLED --> [*]
```

Only Booking changes a booking's status. Clients may only set `CANCELLED`; `CHECKED_IN` and `NO_SHOW` are set by the system.

## Cross-cutting conventions

- **Stack:** Java 21, Spring Boot 4, Maven; one standalone Maven project per service, `groupId` `it.lap.roomflow`, base package `it.lap.roomflow.<service>` ([ADR 0002](./adr/0002-spring-boot-for-all-services.md)).
- **One instance per service.** Every service runs as exactly one container. The outbox relay and the no-show scheduler rely on this and use no distributed locking.
- **IDs** are UUIDs generated by the owning service. Seed data uses fixed UUIDs so the demo script can reference them.
- **Time** is stored and transmitted as UTC ISO-8601 instants (`2026-12-09T09:00:00Z`). Day buckets ("today", "per day") use `CAMPUS_TIMEZONE` (default `Europe/Berlin`).
- **Configuration** comes only from environment variables (`.env` + `docker-compose.yml`). Every env var a service reads appears as `${VAR:default}` in its `application.yaml`, so that file lists the service's whole configuration; Java code never reads env vars directly. Secrets default to empty there; compose supplies the test values. `.env.example` documents every variable.
- **Durations** in configuration use ISO-8601 (`PT15M`, `PT5S`).
- **REST conventions** (error format, status codes, OpenAPI) are in [`api.md`](./api.md).

### Shared configuration variables

| Variable | Default | Used by | Meaning |
|---|---|---|---|
| `CHECKIN_WINDOW` | `PT15M` | booking | Length of the check-in window after a booking's start. Set to `PT1M` for the live demo. |
| `NO_SHOW_SWEEP_INTERVAL` | `PT10S` | booking | How often the no-show scheduler runs. |
| `NO_SHOW_GRACE` | `PT2M` | booking | How long after a check-in window ends the scheduler waits for a reading before it decides `NO_SHOW` anyway (matters when no readings arrive, or when Booking's readings consumer lags more than this). |
| `SIMULATOR_INTERVAL` | `PT5S` | simulator, analytics, dashboard | Interval between two readings of the same room. The dashboard shows a reading older than 3 intervals as No Signal. |
| `NO_SHOW_PROBABILITY` | `0.2` | simulator | Chance that a booking gets no occupancy at all. |
| `CAMPUS_TIMEZONE` | `Europe/Berlin` | analytics, dashboard, notification | Time zone for day buckets and notification e-mail timestamps. |
| `DASHBOARD_REFRESH_INTERVAL` | `PT5S` | dashboard | How often the dashboard polls the API; clamped to 5 to 10 s. |
| `KAFKA_RETRY_BACKOFF` | `PT2S` | booking, analytics, notification, simulator | Pause before the 2nd attempt of a failing record; booking, analytics and notification wait 5× as long before the 3rd, the simulator the same pause again. After the 3rd failed attempt the record goes to `<topic>.DLT`. |
| `OUTBOX_POLL_INTERVAL` | `PT0.5S` | catalog, booking | How often the outbox relay looks for unsent events ([ADR 0004](./adr/0004-transactional-outbox.md)). |
| `AUTH_ENABLED` | `true` | gateway | Turns JWT checks at the gateway on or off ([ADR 0007](./adr/0007-auth-at-the-gateway.md), [Keycloak extension](./services/keycloak.md)). `false` makes every request pass without a token. |
| `KEYCLOAK_PUBLIC_URL` | `http://localhost:8180` | keycloak, gateway | Keycloak's public address: Keycloak puts it into every token as issuer, the gateway accepts only that issuer. |
| `STREAM_SIGNAL_INTERVAL` | `PT1S` | analytics | At most one change signal per kind is sent in this interval. |
| `STREAM_HEARTBEAT_INTERVAL` | `PT15S` | analytics | How often an open stream gets a heartbeat comment. |
| `LIVE_UPDATES_ENABLED` | `true` | dashboard | `false` keeps the dashboard from opening the stream; it then only polls. |
| `DASHBOARD_LIVE_REFRESH_INTERVAL` | `PT30S` | dashboard | How often the dashboard reloads everything while the stream is connected. |
