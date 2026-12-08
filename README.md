# RoomFlow

A microservice system that lets a university campus manage its rooms, book them, and see how they are actually used. Occupancy sensors (simulated) report how many people are in each room; RoomFlow compares bookings with real usage and shows the result on a live dashboard.

> **Status: planning (Phase 0).** No code yet. This README will be completed for the hand-in (architecture, topics and events, how to run the demo).

## Quick start (target)

```bash
docker compose up --build
```

| URL | What |
|---|---|
| http://localhost:8080 | Dashboard |
| http://localhost:8000/api | API gateway |
| http://localhost:8025 | MailHog (e-mails, extension after M2) |
| http://localhost:8180 | Keycloak (extension after M2) |

## Documentation

| Document | Contents |
|---|---|
| [docs/PLAN.md](docs/PLAN.md) | Team plan: ownership, timeline, working agreement, open decisions |
| [docs/architecture.md](docs/architecture.md) | Containers, invariants, key flows, booking lifecycle, configuration |
| [docs/events.md](docs/events.md) | Topics, event envelope and bodies, consumer and producer rules |
| [docs/api.md](docs/api.md) | REST conventions, status codes, error format, OpenAPI |
| [docs/services/](docs/services/) | One work package per service with acceptance criteria |
| [docs/adr/](docs/adr/) | Architecture decision records |
| [docs/claude-code.md](docs/claude-code.md) | How the team works with Claude Code |
| [GLOSSARY.md](GLOSSARY.md) | Domain language |
| [contracts/events/](contracts/events/) | Example payload for every event type |
| [Specification (PDF)](docs/RoomFlow%20—%20Hackathon%20System%20Specification%20%28LAP%29.pdf) | The original assignment |
