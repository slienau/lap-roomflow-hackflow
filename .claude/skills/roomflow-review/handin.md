# Hand-in audit (`--handin`)

Audits the whole repository on the current checkout as the graders will receive it: every rubric criterion, every hand-in item, every demo step ([rubric.md](rubric.md)). Run it on an up-to-date `main` before M2 and before the hand-in. The report goes to chat; nothing is posted to GitHub.

## 1. Three audits in parallel

Send three Agent calls in one message, each `subagent_type: general-purpose`, `model: opus`, `effort: high`, each given [rubric.md](rubric.md) and `docs/code-review.md`. Each reports findings as `path:line` (or "no line"), criterion, tier, evidence, fix, and a status per item it owns: **green** (verified in code or docs), **yellow** (present but incomplete or unverified), **red** (missing or broken).

- **Hand-in items.** Every item under "Hand-in items" in rubric.md: a service folder with Dockerfile per container in `docs/architecture.md`; README sections for architecture, topics and events, and running the demo, matching `docs/events.md`; `openapi/<service>.yaml` for every REST service, current with the controllers (`scripts/export-openapi.sh`); `demo/demo.sh` covering all six steps as `docs/services/dashboard.md#demo-script` requires.
- **Demo steps, traced in code.** For each of the six steps, follow the path from the request (`demo/demo.sh` or the dashboard) through the gateway route, the owning service, the events it publishes and consumes, to what the dashboard shows. Status per step; for red or yellow, the exact break.
- **System-wide rules.** Every service against the `CLAUDE.md` invariants, the consumer and producer rules in `docs/events.md`, `docs/api.md`, and the acceptance criteria of every work package in `docs/services/` (extensions only if their folders exist). Status per criterion of the rubric.

## 2. Run the demo live

Skip with a note in the report when `docker info` fails or `demo/demo.sh` is missing (that is already a tier-1 finding).

1. `docker compose ps --status running -q`: if anything runs, ask the user whether to restart it for the audit; on no, skip the live run.
2. Start fresh images with the short check-in window the demo needs, and remember that this skill started the stack:
   ```bash
   CHECKIN_WINDOW=PT1M docker compose up --build -d --wait
   ```
3. Run the script in the background with a 10-minute timeout, answering its pauses: `yes '' | demo/demo.sh`. Grade each step from its output against the six steps in rubric.md: expected status codes, the 409 Problem Details body, `CHECKED_IN` and `NO_SHOW` reached, bookings visible after the analytics restart, `CANCELLED` after the room delete.
4. Stop the stack this skill started with `docker compose down`. Volumes stay; the report says when they existed before the run, since the graders start from a clean clone (`docker compose down -v` is the user's call).

## 3. Report

- A status table: the five rubric criteria and the six demo steps, each green, yellow or red, with live and traced results side by side for the steps.
- Findings ordered by tier, then file, each with its fix.
- For each red or yellow item, the open issue that covers it (`gh issue list --state open --search "<keywords>"`), or "no issue".

Done when every criterion, every hand-in item and every demo step has a status with evidence.
