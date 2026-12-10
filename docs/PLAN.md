# RoomFlow Team Plan

5 people, 3 days, Spring Boot + Kafka. Goal: the full required scope, rock solid. The assignment's three extensions (Notification + MailHog, Keycloak at the gateway, live dashboard updates) are separate work packages ([Extensions](#extensions)).

## What is graded

| Criterion | Weight | Where it lives |
|---|---|---|
| CRUD APIs, validation, business rules | 25 % | [catalog](./services/catalog.md), [booking](./services/booking.md), [api.md](./api.md) |
| Asynchronous messaging (event design, idempotency, recovery) | 25 % | [events.md](./events.md) |
| Analytics dashboard | 20 % | [analytics](./services/analytics.md), [dashboard](./services/dashboard.md) |
| Microservice decomposition, Docker Compose deployment | 20 % | [architecture.md](./architecture.md), [infrastructure](./services/infrastructure.md) |
| Code quality, README, demo | 10 % | README, [demo script](./services/dashboard.md#demo-script) |

## Extensions

The assignment lists three extensions for large teams. Each one is its own work package:

| Extension | Work package | Owner |
|---|---|---|
| Notification service with MailHog | [notification](./services/notification.md) | P3 (Niladri) |
| Keycloak authentication at the gateway | [keycloak](./services/keycloak.md) | _tbd_ |
| Live dashboard updates over Server-Sent Events | [live-updates](./services/live-updates.md) | P3 (Niladri) |

- **Start:** an extension issue can start as soon as the issues it depends on are closed. No milestone has to be reached first.
- **Priority:** extensions carry no explicit weight. They never get priority over a red required item.
- **Safety:** an extension must not be able to break the required demo. `AUTH_ENABLED=false` and `LIVE_UPDATES_ENABLED=false` switch Keycloak checks and live updates off.

## Team and ownership

| Person | Name | Work packages | Notes |
|---|---|---|---|
| P1 | Julia | [catalog](./services/catalog.md), [gateway](./services/gateway.md) | Catalog is small; gateway routing is part of the walking skeleton. |
| P2 | Sebastian | [booking](./services/booking.md) | Critical path, most business rules. Strongest backend dev. |
| P3 | Niladri | [analytics](./services/analytics.md), [notification](./services/notification.md), [live-updates](./services/live-updates.md) | Helps P2 with check-in/no-show tests on day 2 if ahead. |
| P4 | Magnus | [dashboard + demo script](./services/dashboard.md) | Works against mock JSON until analytics is up. |
| P5 | Matheus | [infrastructure](./services/infrastructure.md), [simulator](./services/simulator.md) | Owns compose and CI after the skeleton. |
| _tbd_ | _tbd_ | **Extensions:** [keycloak](./services/keycloak.md) | [Notification](./services/notification.md) and [live-updates](./services/live-updates.md) are owned by P3 (Niladri). Start rule: [Extensions](#extensions). |

Names were assigned after the walking skeleton (M0). Each owner is responsible for their package's acceptance criteria. Anyone may implement in any folder after talking to the owner.

## Tracking work with GitHub Issues

- Every work package has a **parent issue**; its tasks are **sub-issues** of at most half a day each. The walking skeleton is a sub-issue of infrastructure.
- Each issue holds a 2–3 line scope, a link to the exact section of its work package, and the acceptance criteria it closes as a checklist. **The docs stay the source of truth:** if an issue and a doc disagree, the doc wins and the issue is corrected.
- The [GitHub Project board](https://github.com/users/slienau/projects/2) (Todo → In progress → In review → Done) shows who does what. Its built-in workflows do this on their own:
  - A new issue in the repository is added to the board as *Todo*.
  - A card moves to *In review* when a PR is linked to its issue, which needs `Closes #<issue>` in the PR body ([CONTRIBUTING.md](../CONTRIBUTING.md#pull-requests)).
  - A card moves to *Done* when its issue closes, which the merge of the linked PR does.
- The board does not do these, so you do them by hand: assigning the issue, moving it to *In progress*, and closing a parent issue. The owner closes the parent issue once its last sub-issue is closed.
- Milestones: M0–M4 from the timeline below, plus an undated `Extensions` milestone.
- Labels: one per service (`catalog`, `booking`, `analytics`, `dashboard`, `simulator`, `gateway`, `infra`, `keycloak`, `notification`, `live-updates`), plus `extension`, `contract-change`, `bug`, `blocked`.
- To pick up a sub-issue, assign yourself and move it to *In progress*.

## Timeline

Times assume 09:00–18:00. Stand-ups (10 min) at **09:00, 13:30, 17:00**; each one starts with merging to `main` and running `docker compose down -v && docker compose up --build`.

### Day 1 (Tue 2026-12-08): decisions, skeleton, core CRUD

| When | What | Done when |
|---|---|---|
| Morning | **Phase 0: decisions.** Open decisions and proposed ADRs settled ([Decisions](#decisions)) and written into the docs. GitHub labels, milestones, board and issues created. | Phase 0 PR merged; every ADR `accepted`. |
| Next ~2–3 h | **Walking skeleton, built by all five together** on one screen with one Claude Code session, so everyone shares the same picture of the infrastructure and architecture. Contents: [infrastructure](./services/infrastructure.md#walking-skeleton). | **M0:** `docker compose up --build` brings every container to healthy; a message produced with the Kafka CLI appears in the log of every consumer; CI green. |
| After M0 | Assign issues. Core CRUD with validation and Problem Details. Outbox in catalog; room replica in booking; analytics consumes all three topics; simulator publishes readings; dashboard renders mock data. Turn the first working consumer and endpoint into project skills ([claude-code.md](./claude-code.md#project-skills)). | **M1 (end of day 1):** buildings/rooms/bookings CRUD through the gateway; 409 rules work; seed rooms visible in booking's replica. |

### Day 2: business rules, analytics, demo

| When | What | Done when |
|---|---|---|
| 09:00–13:30 | Check-in/no-show, room-delete cascade, DLT and idempotency tests, analytics KPIs, dashboard on live data. | All required acceptance criteria green per package. |
| 13:30–17:00 | Demo script, restart tests for every service, fixes. Decide on the demo-history stretch ([simulator](./services/simulator.md#stretch-demo-history)). | |
| 17:00 | **M2: feature freeze for required scope.** `demo/demo.sh` runs all 6 spec steps on a clean `docker compose up --build`; `/roomflow-review --handin` lists what is still red. | If not green: day 3 morning fixes it first; a red required item comes before extension work. |

### Day 3: extensions, hardening, hand-in

| When | What | Done when |
|---|---|---|
| 09:00–12:00 | Open [extension](#extensions) issues ([keycloak](./services/keycloak.md), [live-updates](./services/live-updates.md)); optional demo history; more tests; dashboard polish. | |
| 12:00 | **M3: code freeze.** Only bug fixes after this. | |
| 12:00–15:00 | Final pass over the README ([#126](https://github.com/slienau/lap-roomflow-hackflow/issues/126); the complete version is on `main` since day 2 and every PR keeps it current), OpenAPI export, cleanup. `/roomflow-review --handin` on `main`. | README reviewed by someone who did not write it; `/roomflow-review --handin` shows no red item. |
| 15:00–17:00 | Demo rehearsal twice on a **clean clone** on a different laptop; timebox to 5 minutes. | **M4:** hand-in. |

## Working agreement

The full workflow (issues, branches, commits, PRs, merging) is in [CONTRIBUTING.md](../CONTRIBUTING.md); reviews and the definition of done are in [code-review.md](./code-review.md); coding conventions are in [guidelines.md](./guidelines.md). The essentials:

- **Issues first:** every piece of work has a GitHub issue ([above](#tracking-work-with-github-issues)).
- **Branches:** `<service>/<issue#>-<short-topic>` (e.g. `booking/14-overlap-rule`). One branch per Claude Code session (worktrees, see [claude-code.md](./claude-code.md)).
- **PRs:** small, merged by the author once CI and the automated **Roomflow review** are green and every review comment is resolved (enforced); no human approval is needed, with [a few exceptions](./code-review.md#prs-that-still-need-a-human-review). The PR body says `Closes #<issue>`. `main` is protected: changes land only through a PR with green checks and resolved review comments.
- **Contract changes** (anything in [events.md](./events.md), `contracts/`, [api.md](./api.md), or a public endpoint shape): one PR labelled `contract-change` that updates docs + examples, reviewed by the owner of every affected service. Announce in the team chat.
- **Docs are the source of truth.** If code and docs disagree, fix whichever is wrong in the same PR.
- **Decisions** that are hard to reverse go into a new ADR in `docs/adr/`.

## Risks

| Risk | Mitigation |
|---|---|
| Integration problems discovered late | Walking skeleton first, built together; merge + clean start at every stand-up; CI on every PR. |
| The skeleton, built by five people, takes too long | One driver, one Claude session; the skeleton stays minimal (no domain code). |
| Booking (P2) becomes the bottleneck | Booking rules written test-first; P3 helps on day 2; Catalog owner reviews early. |
| Keycloak eats a day (issuer/hostname, healthchecks) | Its own extension package; `AUTH_ENABLED=false` switches all checks off (the default is `true` since #40); known gotchas in [keycloak](./services/keycloak.md). |
| Spring Boot 4 APIs differ from what people (and Claude) remember | Check Spring Kafka, Gateway and Boot APIs through Context7 ([ADR 0002](./adr/0002-spring-boot-for-all-services.md)). |
| 15-minute check-in window breaks the 5-minute demo | `CHECKIN_WINDOW=PT1M` for the demo; `[attend]`/`[no-show]` title hints. |
| Empty charts in the demo | Demo-history stretch: no-go at M2, then built after the code freeze in #162 ([simulator](./services/simulator.md#stretch-demo-history)): a fresh stack starts with 10 days of seeded history. `demo/warmup.sh` adds real use today ([dashboard](./services/dashboard.md#demo-warm-up)). |
| Five Claude sessions produce five styles | Root `CLAUDE.md`, shared docs, project skills from the first reference implementation. |
| Rate limits / one person's Claude account blocked | Everyone uses their own account; keep sessions focused, `/clear` between tasks. |

## Decisions

Settled on day 1 (2026-12-08) and written into the linked docs.

1. ADRs [0003](./adr/0003-contracts-as-json-examples.md)–[0008](./adr/0008-delete-booking-means-cancel.md) accepted; [ADR 0009](./adr/0009-events-as-json-strings.md) added (events travel as JSON strings without type headers).
2. Java 21 LTS and Spring Boot 4, Maven, packages `it.lap.roomflow.<service>` ([ADR 0002](./adr/0002-spring-boot-for-all-services.md)).
3. Overlap blocks `CONFIRMED` **and** `CHECKED_IN` bookings ([booking](./services/booking.md)).
4. Deleting a building that still has rooms returns `409 BUILDING_NOT_EMPTY`; rooms must be deleted first ([catalog](./services/catalog.md)).
5. "Most booked" ranks by booking count (tie-break: booked hours); utilisation counts only occupancy inside bookings ([analytics](./services/analytics.md)).
6. `PUT /bookings/{id}` cannot change `roomId` (400). Events are keyed by `roomId`, so a move would put snapshots of one booking on two partitions and break per-booking ordering. To move a booking, cancel it and create a new one ([booking](./services/booking.md)).
7. The check-in window starts at the booking's start; readings before the start never count ([booking](./services/booking.md#check-in-and-no-show)).
8. `DELETE /bookings/{id}` cancels the booking; nothing is hard-deleted ([ADR 0008](./adr/0008-delete-booking-means-cancel.md)).
9. Keycloak and Notification are an extensions package that starts after M2 (the M2 gate was dropped on day 2, see 14); their containers join compose as they are built, and `AUTH_ENABLED` defaults to `false` until the gateway checks tokens.
10. Every service runs as exactly one instance ([architecture](./architecture.md#cross-cutting-conventions)).
11. The demo script retries `400 UNKNOWN_ROOM` for up to 5 s after creating a room ([dashboard](./services/dashboard.md#demo-script)).
12. Demo history: no-go at M2; bookings are created early on demo day instead. Reversed on day 3 (#162, after the code freeze): booking seeds 10 days of `[history]` bookings and the simulator backfills their readings ([simulator](./services/simulator.md#stretch-demo-history)).
13. Work is tracked in GitHub Issues with a project board ([above](#tracking-work-with-github-issues)).

Settled on day 2 (2026-12-09):

14. An extension issue can start as soon as the issues it depends on are closed; the rule "extensions start only after M2" is dropped. Extensions still never get priority over a red required item ([Extensions](#extensions)).
15. Live dashboard updates become the third extension: change signals over Server-Sent Events from analytics, with the data still loaded over REST ([ADR 0010](./adr/0010-live-updates-as-change-signals.md), [live-updates](./services/live-updates.md)).
