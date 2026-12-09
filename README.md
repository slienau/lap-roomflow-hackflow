# RoomFlow

A microservice system that lets a university campus manage its rooms, book them, and see how they are actually used. Occupancy sensors (simulated) report how many people are in each room; RoomFlow compares bookings with real usage and shows the result on a live dashboard.

> **Status: walking skeleton (M0).** All containers start and talk to each other; no domain features yet. This README will be completed for the hand-in (architecture, topics and events, how to run the demo).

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
| http://localhost:8025 | MailHog (e-mails of the notification extension) |
| http://localhost:8180 | Keycloak admin console, user `admin` (extension; tokens for the demo users in [keycloak.md](docs/services/keycloak.md#keycloak-setup)) |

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
