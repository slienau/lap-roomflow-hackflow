# Rubric

How a finding is ranked by what it costs in the grade. The checks themselves are the reviewer checklist in [`docs/code-review.md`](../../../docs/code-review.md#what-the-reviewer-checks) and the rules it links to; this file only adds the grading view and the parts of the spec that live nowhere else in the repo. The spec's other requirements, row by row, are in [spec.md](spec.md); only the hand-in audit checks against them.

## Criteria and weights

From the spec's "Deliverables and evaluation" (also in [`docs/PLAN.md`](../../../docs/PLAN.md#what-is-graded)):

| Criterion | Weight | Typical evidence |
|---|---|---|
| **CRUD** — CRUD APIs, validation and business rules | 25 % | Bean Validation, Problem Details codes from `api.md`, 409 rules and acceptance criteria in `docs/services/<svc>.md` |
| **Messaging** — event design, idempotency, recovery | 25 % | `events.md` consumer and producer rules, outbox (ADR 0004), JSON-string payloads (ADR 0009), fields match `contracts/events/`, DLT, catch-up after downtime |
| **Dashboard** — analytics dashboard | 20 % | `analytics.md` KPIs, `dashboard.md` polling 5–10 s, error banner, recovery after analytics restarts |
| **Decomposition** — microservices and Docker Compose | 20 % | `CLAUDE.md` invariants, own DB only, no HTTP between services, env-only config, healthchecks, clean `docker compose up --build` |
| **Quality** — code quality, README, demo | 10 % | `guidelines.md`, tests with Testcontainers, OpenAPI with error responses, README, `demo/demo.sh` |

## Tiers

Every finding gets exactly one tier; the report is ordered by tier, then by file.

1. **Tier 1 — demo or hand-in breaker.** Makes one of the six demo steps fail or look wrong, or removes or breaks a hand-in item. Graded live, so it costs across every criterion it touches.
2. **Tier 2 — CRUD or Messaging** (25 % each).
3. **Tier 3 — Dashboard or Decomposition** (20 % each).
4. **Tier 4 — Quality** (10 %).

Within a comment, follow the prefixes of `docs/code-review.md`: tiers 1–3 are blocking (no prefix); a tier-4 finding is blocking only when it breaks a documented rule or an acceptance criterion, otherwise `nit:`. Use `question:` when the evidence is uncertain. Tier-4 `nit:` and `question:` findings are counted but **not posted** on a PR: they cost the author more time than they are worth in the grade. Follow-up runs on a PR post no new tier-4 findings at all (SKILL.md, step 5.1). `--handin` still lists them.

## Demo scenario

The six steps run live in 5 minutes (spec, "Demo scenario"). `demo/demo.sh` walks them ([`dashboard.md`](../../../docs/services/dashboard.md#demo-script)).

1. `docker compose up` starts the system; the dashboard opens.
2. Create a building and a room; Booking accepts bookings for it.
3. Two bookings, one overlapping: the second is rejected with 409.
4. With the simulator running, one booking becomes `CHECKED_IN`, another `NO_SHOW`, and the dashboard updates.
5. Stop Analytics, create more bookings, restart it: the dashboard catches up.
6. Delete the room: its future bookings are cancelled.

## Hand-in items

The repository handed in must contain (spec, "Deliverables and evaluation"):

- source code of every service, the Dockerfiles and `docker-compose.yml`;
- a README with the architecture, the list of topics and events, and how to run the demo;
- the OpenAPI specification of each REST service (exported to `openapi/<service>.yaml`, [`api.md`](../../../docs/api.md#openapi));
- a script or Postman/Bruno collection that runs the demo scenario (`demo/demo.sh`).
