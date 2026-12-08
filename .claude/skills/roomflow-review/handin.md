# Hand-in audit (`--handin`)

Audits the whole repository on the current checkout as the graders will receive it: every rubric criterion, every hand-in item, every demo step ([rubric.md](rubric.md)). Run it on an up-to-date `main` before M2 and before the hand-in. The report goes to chat; nothing is posted to GitHub.

## 1. Three audits in parallel

Send three Agent calls in one message, in the foreground (`run_in_background: false`; the report needs all three), each `subagent_type: general-purpose`, `model: opus`, `effort: high`, each given [rubric.md](rubric.md) and `docs/code-review.md`. Each reports findings as `path:line` (or "no line"), criterion, tier, evidence, fix, and a status per item it owns: **green** (verified in code or docs), **yellow** (present but incomplete or unverified), **red** (missing or broken).

- **Hand-in items.** Every item under "Hand-in items" in rubric.md: a service folder with Dockerfile per container in `docs/architecture.md`; README sections for architecture, topics and events, and running the demo, matching `docs/events.md`; `openapi/<service>.yaml` for every REST service, current with the controllers (`scripts/export-openapi.sh`); `demo/demo.sh` covering all six steps as `docs/services/dashboard.md#demo-script` requires.
- **Demo steps, traced in code.** For each of the six steps, follow the path from the request (`demo/demo.sh` or the dashboard) through the gateway route, the owning service, the events it publishes and consumes, to what the dashboard shows. Status per step; for red or yellow, the exact break.
- **System-wide rules.** Every service against the `CLAUDE.md` invariants, the consumer and producer rules in `docs/events.md`, `docs/api.md`, and the acceptance criteria of every work package in `docs/services/` (extensions only if their folders exist). Status per criterion of the rubric.

## 2. Run the demo live

Skip with a note in the report when `docker info` fails or `demo/demo.sh` is missing (that is already a tier-1 finding).

The graders start from a clean clone, so the demo runs on a **throwaway compose project** with fresh volumes. That catches clean-start failures (empty topics and databases, first Flyway run, seed order) and never touches the team's own volumes.

1. `docker compose ps --status running -q` (the team's default project): if anything runs, ask the user whether to stop it for the audit (`docker compose stop`; the host ports are shared); on no, skip the live run.
2. In one shell for steps 2–4, so that `demo.sh`'s own `docker compose stop/start` hit the throwaway project too:
   ```bash
   export COMPOSE_PROJECT_NAME=roomflow-handin CHECKIN_WINDOW=PT1M
   docker compose up --build -d --wait
   ```
3. Run the script **twice in a row** (the acceptance criterion in `docs/services/dashboard.md`), each in the foreground with a 10-minute timeout (step 4 and the report need its output), answering its pauses: `yes '' | demo/demo.sh`. Grade each step of each run against the six steps in rubric.md: expected status codes, the 409 Problem Details body, `CHECKED_IN` and `NO_SHOW` reached, bookings visible after the analytics restart, `CANCELLED` after the room delete. A step that passes only in the second run is yellow.
4. `docker compose down -v` with `COMPOSE_PROJECT_NAME=roomflow-handin` still set: removes the throwaway project and only its volumes. If step 1 stopped the team's stack, tell the user it is stopped (`docker compose start` brings it back).

## 3. Report

- A status table: the five rubric criteria and the six demo steps, each green, yellow or red, with live and traced results side by side for the steps.
- Findings ordered by tier, then file, each with its fix.
- For each red or yellow item, the open issue that covers it (`gh issue list --state open --search "<keywords>"`), or "no issue".

Done when every criterion, every hand-in item and every demo step has a status with evidence.
