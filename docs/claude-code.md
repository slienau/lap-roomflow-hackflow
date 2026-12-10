# Working with Claude Code

How the five of us use Claude Code so that five parallel sessions produce one consistent system.

## One-time setup (everyone)

1. Install Claude Code and sign in with **your own** account (one shared account hits rate limits).
2. Install the plugins from the official marketplace (`claude-plugins-official`):

   ```
   /plugin install feature-dev@claude-plugins-official
   /plugin install mattpocock-skills@claude-plugins-official
   /plugin install context7@claude-plugins-official
   ```

   P4 additionally: `/plugin install frontend-design@claude-plugins-official`.
3. Clone the repo. The committed `.claude/settings.json` pre-approves the build commands; put personal settings in `.claude/settings.local.json` (git-ignored).

## How Claude gets its context

- The root [`CLAUDE.md`](../CLAUDE.md) is loaded in every session. It holds the architecture invariants and points to the docs.
- When a service is scaffolded, its folder gets a short `CLAUDE.md` with the build/test commands and a pointer to its work package in `docs/services/`.
- Everything else is reached through pointers: Claude reads `docs/events.md` when it touches messaging, `docs/api.md` when it touches endpoints, and so on. Keep those docs current, because they steer every session.

## The session loop

**One task = one issue = one branch = one session.** Branches are named `<service>/<issue#>-<topic>` ([PLAN.md](./PLAN.md#working-agreement)). Use a separate worktree per session (the desktop app does this automatically; on the CLI use `claude --worktree`), so parallel sessions never edit the same checkout.

1. **Start with the issue and its work package.** Example prompt:
   > Read issue #14, `docs/services/booking.md` and `docs/events.md`. Implement the overlap and capacity rules for `POST /bookings`. Plan first.
2. **Plan mode** (Shift+Tab). Check the plan against the acceptance criteria before accepting. For bigger features, `/feature-dev` runs a guided explore → architect → implement → review flow.
3. **Test first for business rules.** The `tdd` skill works well for the booking rules and consumer idempotency.
4. **Verify in Docker**, not just with `mvn test`: `docker compose up --build <service>` and call it through the gateway.
5. **Review:** optionally run `/roomflow-review` locally first (rubric, issue and contracts, plus `/code-review high` for bugs). Open the PR; the **Roomflow review** workflow runs the same skill and posts its findings on the PR, again on every push. The check is required: fix what is real, reply to the rest and resolve the review's threads, then merge once every thread is resolved. No human approval is needed, with [a few exceptions](./code-review.md#prs-that-still-need-a-human-review) ([code-review.md](./code-review.md)).
6. `/clear` before the next task. Long sessions drift.

## Project skills

Shared skills in `.claude/skills/` make every session reproduce the same patterns. They are written on day 1 afternoon, **after** the first working implementation exists, by turning that implementation into a skill (use the `skill-creator` skill):

| Skill | Captures | Written by | From |
|---|---|---|---|
| `kafka-consumer` | Listener + `processed_event` dedup in one transaction, error handler with 3 attempts and DLT, contract test against `contracts/events/` | P2 | booking's `catalog.rooms` consumer |
| `outbox-producer` | Outbox table, relay, key = `roomId`, envelope fields | P1 | catalog's room events |
| `rest-endpoint` | Controller + Bean Validation + Problem Details advice + springdoc annotations | P1 | catalog's building endpoints |
| `spring-service` | Dockerfile, healthcheck, env-based config, Flyway, compose entry | P5 | the walking skeleton |
| `roomflow-review` | Review of a PR against the grading rubric, its issue, the contracts and the demo steps, plus `/code-review high` on the first run (later runs: a bug review of the new commits only; docs-only PRs: none); posts its findings as a review on the PR. Runs on every non-draft PR and on every push to it (`.github/workflows/roomflow-review.yml`). `--handin` audits the whole repo, checks every requirement of the spec PDF against the code (`spec.md` in the skill folder) and runs `demo/demo.sh` live twice on a throwaway compose project, timing each run against the spec's 5 minutes, settling the requirements only a running system proves, and checking the data behind the dashboard's five elements and the building filter | P2 | the spec's evaluation section and [code-review.md](./code-review.md) |

## Other useful skills

| When | Use |
|---|---|
| Stress-testing a design before building it | `grilling` |
| A new domain term or a hard-to-reverse decision | `domain-modeling` (updates `GLOSSARY.md`, writes ADRs) |
| Designing a feature across several files | `feature-dev` (`code-architect` agent) |
| Library questions (Spring Kafka, Spring Cloud Gateway, Keycloak, Chart.js) | `context7`: APIs changed a lot between versions, so let Claude fetch current docs instead of guessing |
| Hard bug | `diagnosing-bugs` |
| Before merging gateway/Keycloak work | `/security-review` |

## Ground rules for prompts

- Name the doc that defines the behaviour. "Implement check-in as described in `docs/services/booking.md`" beats a paraphrase.
- When Claude proposes changing an event field, an endpoint shape, or anything in `contracts/`, stop and turn it into a contract-change PR ([PLAN.md](./PLAN.md#working-agreement)).
- When you and Claude settle a new rule, write it into the right doc in the same PR, so the other four sessions learn it too.
