# Hand-in audit (`--handin`)

Audits the whole repository on the current checkout as the graders will receive it: every requirement of the spec ([spec.md](spec.md)), every rubric criterion, every hand-in item, every demo step ([rubric.md](rubric.md)). Run it on an up-to-date `main` before M2 and before the hand-in. The report goes to chat; nothing is posted to GitHub.

A PR review checks the code against the team's docs, and there the docs win. The hand-in is graded against the **spec**, so this audit also checks the code against the spec itself: a requirement that was lost or narrowed on its way into the docs is invisible to every other check.

## 1. Four audits in parallel

Send four Agent calls in one message, in the foreground (`run_in_background: false`; the report needs all four), each `subagent_type: general-purpose`, `model: opus`, `effort: high`, each given [rubric.md](rubric.md) and `docs/code-review.md`. Each reports findings as `path:line` (or "no line"), criterion, tier, evidence, fix, and a status per item it owns: **green** (verified in code or docs), **yellow** (present but incomplete or unverified), **red** (missing or broken).

- **Hand-in items.** Every item under "Hand-in items" in rubric.md: a service folder with Dockerfile per container in `docs/architecture.md`; README sections for architecture, topics and events, and running the demo, matching `docs/events.md`; `openapi/<service>.yaml` for every REST service, current with the controllers (`scripts/export-openapi.sh`); `demo/demo.sh` covering all six steps as `docs/services/dashboard.md#demo-script` requires.
- **Demo steps, traced in code.** For each of the six steps, follow the path from the request (`demo/demo.sh` or the dashboard) through the gateway route, the owning service, the events it publishes and consumes, to what the dashboard shows. Status per step; for red or yellow, the exact break.
- **System-wide rules.** Every service against the `CLAUDE.md` invariants, the consumer and producer rules in `docs/events.md`, `docs/api.md`, and the acceptance criteria of every work package in `docs/services/` (extensions only if their folders exist). Status per criterion of the rubric.
- **Spec conformance.** Also given [spec.md](spec.md) and the path of the spec PDF. Its brief:
  > Audit the repository against the assignment itself. Read the PDF first and compare it with spec.md: a requirement the PDF states and spec.md lacks is a finding, and you check it like a row.
  > Then give every row of spec.md one status, judged on the code, `docker-compose.yml` and configuration, with the spec's literal names and values as a grader would type them (paths, field names, enum values, container names, ports):
  > - **met**: the system does what the row says. Evidence: `path:line`.
  > - **interpreted**: the system does something narrower or different, and the README section "How we interpreted the specification", or an ADR it links, says so. Quote the sentence.
  > - **deviates**: narrower or different, and the README does not say so. A finding.
  > - **missing**: not built. A finding.
  > - **live**: the code looks right, but only a running system proves it. Name the request (method, path, body, expected status) or the observation that would. The gateway checks tokens by default (`AUTH_ENABLED=true`): the live run sends writes with a `demo-admin` token, so a `401` on a write without one is EX-2 at work, not a deviation.
  >
  > The team's docs (`docs/`, work packages, `PLAN.md`) explain why the code is as it is; they never make a row met. A decision recorded only there is **deviates**.
  > Each finding: row ID, `path:line`, the spec's sentence, what the system does instead, criterion (spec.md names it per section) and tier, and the cheaper of the two fixes: change the code, or add the interpretation to the README.
  > Done when every row has a status with evidence.

## 2. Run the demo live

Skip with a note in the report when `docker info` fails or `demo/demo.sh` is missing (that is already a tier-1 finding).

The graders start from a clean clone, so the demo runs on a **throwaway compose project** with fresh volumes. That catches clean-start failures (empty topics and databases, first Flyway run, seed order) and never touches the team's own volumes.

1. `docker compose ps --status running -q` (the team's default project): if anything runs, ask the user whether to stop it for the audit (`docker compose stop`; the host ports are shared); on no, skip the live run.
2. Start the throwaway project. From here to step 5, **every** `docker compose` command and every `demo/demo.sh` run carries `COMPOSE_PROJECT_NAME=roomflow-handin` as a prefix on its own command line: a variable exported in one Bash call is gone in the next, and without it `demo.sh`'s own `docker compose stop/start` and step 5's `down -v` hit the team's project and its volumes.
   ```bash
   COMPOSE_PROJECT_NAME=roomflow-handin CHECKIN_WINDOW=PT1M docker compose up --build -d --wait
   ```
3. Run the script **twice in a row** (the acceptance criterion in `docs/services/dashboard.md`), each in the foreground with a 10-minute timeout (step 4 and the report need its output), answering its pauses and timing it: `time (yes '' | COMPOSE_PROJECT_NAME=roomflow-handin demo/demo.sh)`. Grade each step of each run against the six steps in rubric.md: expected status codes, the 409 Problem Details body, `CHECKED_IN` and `NO_SHOW` reached, bookings visible after the analytics restart, `CANCELLED` after the room delete. A step that passes only in the second run is yellow. Report each run's wall time: the spec allows 5 minutes for the live demo (DE-1), so a run over 5 minutes is red, and the rest is what the presenter has for talking.
4. With the stack still up, settle what only a running system shows:
   - every row the spec-conformance audit marked **live**, with the request it named, sent through the gateway (`http://localhost:8000/api`); the row turns met or becomes a finding. Writes need a token while the gateway checks them, so send them with the demo's own helpers, all in one Bash call: `say() { echo "$@"; }; die() { echo "$@" >&2; exit 1; }; . demo/lib.sh; detect_auth; api POST /api/bookings '<json>'; echo "$STATUS $BODY"`. `api` attaches a `demo-admin` token to every write once `detect_auth` has seen a `401`;
   - the dashboard (20 % of the grade, and `demo.sh` never looks at it): `http://localhost:8080/` serves the page, and the analytics endpoint behind each of the five elements (DA-3 to DA-7) answers through the dashboard's own origin (`http://localhost:8080/api/analytics/...`) with data from the two runs, and so does `http://localhost:8080/api/buildings`, which fills the filter. For the building filter (DA-8), take the id of `Demo Hall 1` from that list: the runs booked only rooms of their own demo buildings, so with its `buildingId` their bookings must appear, and with the `buildingId` of a seed building they must be absent and the `rooms` KPI must change. A filter that returns the same numbers for both is broken. When the session has a browser tool, open the page and check that all five elements render and the building filter changes them; without one, list "dashboard rendering" under **Check by hand** in the report.
5. `COMPOSE_PROJECT_NAME=roomflow-handin docker compose down -v`: removes the throwaway project and only its volumes. Without the prefix this deletes the team's volumes. If step 1 stopped the team's stack, tell the user it is stopped (`docker compose start` brings it back).

## 3. Report

- A status table: the five rubric criteria and the six demo steps, each green, yellow or red, with live and traced results side by side for the steps, and the wall time of each demo run.
- The spec table: the number of rows per status, then every row that is not **met**, with its ID. An **interpreted** row carries the README sentence that discloses it, so the team can read the list as "what we tell the graders we did differently". **Deviates** and **missing** are red; a row still **live** (the live run was skipped) is yellow.
- Findings ordered by tier, then file, each with its fix. A problem two audits found is one finding, naming both sources (the doc rule and the spec row).
- **Check by hand:** what this run could not look at.
- For each red or yellow item, the open issue that covers it (`gh issue list --state open --search "<keywords>"`), or "no issue".

Done when every spec row, every criterion, every hand-in item and every demo step has a status with evidence.
