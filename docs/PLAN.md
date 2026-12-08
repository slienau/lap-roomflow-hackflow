# RoomFlow Team Plan

5 people, 3 days, Spring Boot + Kafka. Goal: the full required scope, rock solid, plus two extensions (Notification + MailHog, Keycloak at the gateway). SSE live updates are out of scope unless everything else is done.

## What is graded

| Criterion | Weight | Where it lives |
|---|---|---|
| CRUD APIs, validation, business rules | 25 % | [catalog](./services/catalog.md), [booking](./services/booking.md), [api.md](./api.md) |
| Asynchronous messaging (event design, idempotency, recovery) | 25 % | [events.md](./events.md) |
| Analytics dashboard | 20 % | [analytics](./services/analytics.md), [dashboard](./services/dashboard.md) |
| Microservice decomposition, Docker Compose deployment | 20 % | [architecture.md](./architecture.md), [infrastructure](./services/infrastructure.md) |
| Code quality, README, demo | 10 % | README, [demo script](./services/dashboard.md#demo-script) |

Extensions carry no explicit weight. They never get priority over a red required item.

## Team and ownership

| Person | Name | Work packages | Notes |
|---|---|---|---|
| P1 | _tbd_ | [catalog](./services/catalog.md), [gateway + auth](./services/gateway-auth.md) | Catalog is small; gateway routing day 1, Keycloak day 2. |
| P2 | _tbd_ | [booking](./services/booking.md) | Critical path, most business rules. Strongest backend dev. |
| P3 | _tbd_ | [analytics](./services/analytics.md) | Helps P2 with check-in/no-show tests on day 2 if ahead. |
| P4 | _tbd_ | [dashboard + demo script](./services/dashboard.md) | Works against mock JSON until analytics is up. |
| P5 | _tbd_ | [infrastructure](./services/infrastructure.md), [simulator](./services/simulator.md), [notification](./services/notification.md) | Infrastructure is the critical path on day 1 morning. |

Each owner is responsible for their package's acceptance criteria. Anyone may implement in any folder after talking to the owner.

## Timeline

Times assume 09:00–18:00. Stand-ups (10 min) at **09:00, 13:30, 17:00**; each one starts with merging to `main` and running `docker compose down -v && docker compose up --build`.

### Day 1: contracts, skeleton, core CRUD

| When | What | Done when |
|---|---|---|
| 09:00–10:30 | **Phase 0a: kickoff.** Everyone reads [architecture.md](./architecture.md) and their work package. Walk through the [open decisions](#open-decisions) and the proposed ADRs; accept, change, or reject each. Fill in names above. | All ADRs `accepted` or rewritten; open decisions answered in the docs. |
| 10:30–13:00 | **Phase 0b: walking skeleton.** Each owner scaffolds their service (Spring Boot, actuator, Flyway, Dockerfile). P5 builds compose with Kafka, `kafka-init`, databases, healthchecks. P1 sets up gateway routes. Write the shared `.claude/settings.json`. | **M0:** `docker compose up --build` brings every container to healthy; a dummy event travels catalog → Kafka → booking/analytics logs. |
| 13:00–18:00 | Core CRUD with validation and Problem Details. Outbox in catalog; room replica in booking; analytics consumes all three topics; simulator publishes readings; dashboard renders mock data. Turn the first working consumer and endpoint into project skills ([claude-code.md](./claude-code.md#project-skills)). | **M1:** buildings/rooms/bookings CRUD through the gateway; 409 rules work; seed rooms visible in booking's replica. |

### Day 2: business rules, analytics, extensions

| When | What | Done when |
|---|---|---|
| 09:00–13:30 | Check-in/no-show, room-delete cascade, DLT and idempotency tests, analytics KPIs, dashboard on live data, notification service. | All required acceptance criteria green per package. |
| 13:30–17:00 | Keycloak (behind `AUTH_ENABLED`), demo script, restart tests for every service. Decide on the demo-history stretch ([simulator](./services/simulator.md#stretch-demo-history)). | |
| 17:00 | **M2: feature freeze for required scope.** `demo/demo.sh` runs all 6 spec steps on a clean `docker compose up --build`. | If not green: day 3 morning fixes it before any extension work. |

### Day 3: hardening and hand-in

| When | What | Done when |
|---|---|---|
| 09:00–12:00 | Finish extensions, optional demo history, more tests, dashboard polish. | |
| 12:00 | **M3: code freeze.** Only bug fixes after this. | |
| 12:00–15:00 | README (architecture, topics, events, how to run the demo), OpenAPI export, cleanup. | README reviewed by someone who did not write it. |
| 15:00–17:00 | Demo rehearsal twice on a **clean clone** on a different laptop; timebox to 5 minutes. | **M4:** hand-in. |

## Working agreement

- **Branches:** `<service>/<short-topic>` (e.g. `booking/overlap-rule`). One branch per Claude Code session (worktrees, see [claude-code.md](./claude-code.md)).
- **PRs:** small, one reviewer, merged by the author. `main` must always build and start.
- **Contract changes** (anything in [events.md](./events.md), `contracts/`, [api.md](./api.md), or a public endpoint shape): one PR that updates docs + examples, reviewed by the owner of every affected service. Announce in the team chat.
- **Docs are the source of truth.** If code and docs disagree, fix whichever is wrong in the same PR.
- **Decisions** that are hard to reverse go into a new ADR in `docs/adr/`.

## Definition of done (per feature)

- [ ] Works through the gateway inside `docker compose`, not only locally.
- [ ] Input validated; errors are Problem Details ([api.md](./api.md)).
- [ ] Endpoint documented in OpenAPI with error responses.
- [ ] Business rule or consumer behaviour covered by at least one test.
- [ ] No hard-coded URLs, credentials, or intervals.
- [ ] Docs updated if behaviour differs from them.
- [ ] Reviewed (`/code-review` plus one human).

## Risks

| Risk | Mitigation |
|---|---|
| Integration problems discovered late | Walking skeleton by 13:00 on day 1; merge + clean start at every stand-up. |
| Booking (P2) becomes the bottleneck | Booking rules written test-first; P3 helps on day 2; Catalog owner reviews early. |
| Keycloak eats a day (issuer/hostname, healthchecks) | Started only after gateway routing works; `AUTH_ENABLED=false` fallback; known gotchas in [gateway-auth](./services/gateway-auth.md). |
| 15-minute check-in window breaks the 5-minute demo | `CHECKIN_WINDOW=PT1M` for the demo; `[attend]`/`[no-show]` title hints. |
| Empty charts in the demo | Demo-history stretch on day 3, or create bookings early on demo day. |
| Five Claude sessions produce five styles | Root `CLAUDE.md`, shared docs, project skills from the first reference implementation. |
| Rate limits / one person's Claude account blocked | Everyone uses their own account; keep sessions focused, `/clear` between tasks. |

## Open decisions

Resolve at the day 1 kickoff and update the linked doc.

1. Accept, change, or reject proposed ADRs [0003](./adr/0003-contracts-as-json-examples.md)–[0008](./adr/0008-delete-booking-means-cancel.md).
2. Java LTS version and Spring Boot version (pin both in [ADR 0002](./adr/0002-spring-boot-for-all-services.md)).
3. Overlap blocks `CONFIRMED` **and** `CHECKED_IN` bookings (proposal; the spec only says "confirmed"). See [booking](./services/booking.md).
4. Deleting a building with rooms returns 409 (proposal). See [catalog](./services/catalog.md).
5. "Most booked" by count, and utilisation counts only occupancy inside bookings (proposal). See [analytics](./services/analytics.md#open-questions).
6. May `PUT /bookings/{id}` move a booking to another room? See [booking](./services/booking.md#open-questions).
7. Demo history: do it or not (decide day 2). See [simulator](./services/simulator.md#stretch-demo-history).
