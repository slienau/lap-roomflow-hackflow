# Work package: infrastructure and integration

**Owner:** Person 5 (also owns [simulator](./simulator.md)) · **Files:** `docker-compose.yml`, `.env.example`, `kafka/`, root `pom.xml`, `openapi/`, `.github/workflows/`

Deployment is 20 % of the grade and everybody's integration point. The walking skeleton is built by all five together on day 1 ([PLAN.md](../PLAN.md#timeline)); afterwards P5 owns compose and CI.

## Walking skeleton

Built together on one screen with one Claude Code session, on branch `infra/<issue#>-walking-skeleton`. Deliberately minimal: no domain code, no outbox, no idempotency pattern (those are built by their owners and then turned into project skills).

- `docker-compose.yml` with `broker`, `kafka-init`, `catalog-db`, `booking-db`, `analytics-db`, `catalog-service`, `booking-service`, `analytics-service`, `sensor-simulator`, `gateway`, `dashboard`, and the optional `kafka-ui`. The extensions add `notification-service`, `notification-db`, `mailhog` and `keycloak`.
- Every Spring service: an empty Spring Boot 4 app with actuator health, a Flyway baseline (services with a database), a multi-stage Dockerfile with healthcheck, env-based config, and a short per-service `CLAUDE.md`.
- Every consuming service (booking, analytics, simulator): one logging `@KafkaListener` on its topics with its fixed consumer group id.
- Gateway routes with `/api` prefix stripping ([gateway](./gateway.md)).
- Dashboard: Vite project with a placeholder page, served by Nginx with the `/api` proxy.
- Root aggregator `pom.xml` and the CI workflow.

**M0:** `docker compose up --build` brings every container to healthy; a message produced with `kafka-console-producer.sh` appears in the log of every consumer; CI is green.

## Build layout

- Each service folder is a **standalone Maven project** with its own Maven wrapper; it is its own Docker build context, and nothing is shared across folders ([ADR 0003](../adr/0003-contracts-as-json-examples.md)).
- `groupId` `it.lap.roomflow`, `artifactId` = service name (`catalog`, `booking`, `analytics`, `simulator`, `gateway`, `notification`), base package `it.lap.roomflow.<service>` ([ADR 0002](../adr/0002-spring-boot-for-all-services.md)).
- A root `pom.xml` with `packaging pom` lists the services as modules, so `./mvnw verify` at the root (or in CI) builds and tests everything. It is an aggregator only: no shared parent, no shared dependencies.

## docker-compose.yml

- One service per container listed in [`architecture.md`](../architecture.md#containers), with named volumes for every database and for the broker.
- **Healthchecks everywhere.** Spring services expose `/actuator/health`; databases use `pg_isready`; Kafka uses a broker API call from its own CLI tools.
- `depends_on` with `condition: service_healthy` for broker and databases, and `condition: service_completed_successfully` for `kafka-init`.
- Only dashboard (8080), gateway (8000), optional Kafka UI (8090) and the extensions' MailHog UI (8025) and Keycloak (8180) get host ports. Spring services listen on `8080` inside their container, so the gateway is mapped `8000:8080` ([container ports](../architecture.md#containers)).
- `restart: unless-stopped` for services, so a service that starts before Kafka is fully ready recovers by itself.

## Kafka

- Single broker in KRaft mode (no ZooKeeper), official Apache Kafka image. Its log dir is the named volume `kafka-data` (fixed `CLUSTER_ID`), so topics and consumer offsets survive `docker compose down` just like the databases built from them; `docker compose down -v` resets both together.
- `kafka-init`: a one-shot container from the same image that runs [`kafka/create-topics.sh`](../../kafka/create-topics.sh) (`kafka-topics.sh --create --if-not-exists` for the 3 topics and their 3 `.DLT` topics, 3 partitions each), then exits 0. Topic list: [`events.md`](../events.md#topics).
- `kafka-ui` ([kafbat/kafka-ui](https://github.com/kafbat/kafka-ui), the maintained fork) on host port 8090.
- `auto.create.topics.enable=false`.

## Configuration

- `.env.example` is committed and documents every variable; `.env` is git-ignored. Compose reads `.env` automatically, and every variable has a working default in `docker-compose.yml` (`${VAR:-default}`), so a clean clone starts without creating `.env`.
- Shared variables: [`architecture.md`](../architecture.md#shared-configuration-variables). Credentials (DB passwords, Keycloak admin and demo users) are test values.

## Dockerfiles (convention for all Spring services)

- Multi-stage: Maven + JDK 21 build stage (dependency layer cached via `./mvnw dependency:go-offline` before copying `src`), then a slim JRE 21 runtime stage running as a non-root user.
- The runtime image must contain whatever the healthcheck calls (`curl` or `wget`); slim JRE images often ship without them.
- Docker builds skip tests (`-DskipTests`); tests run in CI and locally.
- The `HEALTHCHECK` lives in the Dockerfile (busybox `wget` on `/actuator/health`, present in the Alpine JRE image), so compose's `service_healthy` needs no repetition.

## Pinned versions

Set by the walking skeleton ([ADR 0002](../adr/0002-spring-boot-for-all-services.md)); change them in every project at once.

| What | Version |
|---|---|
| Spring Boot parent | 4.2.0 (manages Spring Kafka 4.2.0, Kafka clients 4.4.0, Flyway 12.11.0, Testcontainers 2.0.5, PostgreSQL driver 42.7.14) |
| Spring Cloud BOM (gateway) | 2026.0.0 |
| springdoc-openapi | 3.2.1 |
| ArchUnit (`archunit-junit6`, test) | 1.5.1 |
| Maven / wrapper | 3.10.2 / 3.3.4 (`only-script`) |
| Dashboard npm packages | `vite` 8.4.2, `typescript` 7.0.2, `@fontsource-variable/inter` 5.3.1 (the Inter typeface, bundled so the page loads no font from outside), `chart.js` 4.6.3 (line and bar charts) |
| Images | `apache/kafka:4.4.0`, `postgres:18.7-alpine`, `kafbat/kafka-ui:v1.5.1`, `mailhog/mailhog:v1.0.1`, `quay.io/keycloak/keycloak:26.8.2`, `eclipse-temurin:21.0.13_9-jdk` (build), `eclipse-temurin:21.0.13_9-jre-alpine` (runtime), `node:26.14.0-alpine`, `nginx:1.30.8-alpine` |

Testcontainers uses the same image tags as compose.

## Tests

Integration tests use **Testcontainers** (PostgreSQL, Kafka) so they behave like production; H2 and embedded Kafka are not used. Pure business rules get plain unit tests.

## CI

Part of the walking skeleton. A GitHub Actions workflow runs on every PR and on `main`:

- `scripts/check-event-contracts.sh`: every file in `contracts/events/` is a JSON object with the [envelope](../events.md#envelope) fields: `eventId` a UUID, `eventType` one of the types in `events.md` and matching the file name (`room-created.json` → `ROOM_CREATED`), `timestamp` an ISO-8601 UTC instant;
- `scripts/check-hardcoded-config.sh`: no URL, host:port, JDBC URL, credential literal or literal interval (`Duration.ofSeconds(5)`, `fixedRate = 5000`, `cron = "…"`, `plusSeconds(900)`, `new FixedBackOff(1000L, …)`, `Thread.sleep`, dashboard timers) in the main Java and TypeScript sources. It is a line-based grep, so it catches the usual forms, not every possible one. Not flagged on purpose: `plusDays`/`minusDays` (calendar logic, not an interval), dashboard timers under 100 ms, and `cron = "${…}"` read from configuration. Comment lines are skipped, and a line that really needs a literal ends with `config-check: ok <reason>`;
- `./mvnw verify` through the root aggregator (Testcontainers works on GitHub's Ubuntu runners), including the architecture checks below. It runs only when the change can affect its result: a file in a Maven module (the `<module>` entries of the root `pom.xml`) other than Markdown, `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/`, `contracts/` (the tests read the event examples) or `ci.yml` itself. A PR is compared with its base branch, a push to `main` with the commit `main` was on before; when the changed files can't be listed, it runs. Otherwise the job **Maven verify (all services)** ends green after the two scripts above. Every push to `main` gets a run of its own that a later push neither cancels nor replaces (on a PR, a new push cancels the run of the previous commit), so no merge that changed a module goes unbuilt;
- `npm ci && npm run build` for the dashboard;
- `docker compose config` to validate the compose file.

A second workflow, `.github/workflows/roomflow-review.yml` (check **Roomflow review**), runs the `/roomflow-review` project skill with `anthropics/claude-code-action` on every non-draft PR: when it is opened, reopened or marked ready for review, and on every push to it. One run takes several minutes on Opus at high effort and is billed to the plan behind the secret, so a push while a review runs cancels that run, and PRs that still change a lot stay drafts. A failed run is repeated with *Re-run jobs* on the PR's latest run in the Actions tab. On a draft PR the job passes after its first step, without a review. The same holds for a PR that changes only documents that are not review-critical ([code-review.md](../code-review.md#the-flow)); the list is `NOT_REVIEWED` in the workflow. It posts its findings as one comment-only review as `github-actions[bot]`. It turns red on tier-1 findings and when it can't review the PR: a fork or Dependabot PR, no secret, or no result file from the skill ([code-review.md](../code-review.md#the-flow)).

- **Secret:** `CLAUDE_CODE_OAUTH_TOKEN` (from `claude setup-token`, billed to that person's Claude plan) or `ANTHROPIC_API_KEY`; without one the check fails with a message saying so. PRs from forks and from Dependabot never receive secrets, so they can't be reviewed: the check fails with a message saying so, unless the PR is a draft or changes only documents that are not review-critical and so gets no review anyway. It is not skipped, because a skipped job counts as passed for a required check. Push such a branch to this repository, or let the admin merge it with a bypass.
- **Skill version:** `claude-code-action` replaces `.claude/` with the base branch's copy before it runs, so a PR is always reviewed by the skill as it is on `main`; a PR that changes the skill sees its own version only after the merge.

It is a **required check** (decided 2026-12-09; it replaces the human approval the ruleset required before): a PR merges only when the check is green and every review conversation is resolved. Its result depends on a model run and on one plan's usage limit, so a run can fail without a finding and block the merge. Re-run it first; if it keeps failing, the admin merges with the ruleset's bypass. On a draft PR the check passes without a review, which is harmless: a draft can't be merged, and marking it ready starts the review. The job reads the draft state and the changed files live from GitHub in its first step and has no job-level `if`: a skipped job counts as passed, and a re-run reuses the event payload of its first attempt, so re-running a run that started on a draft would otherwise be skipped again and replace a red result on the same commit.

Neither workflow uses a `paths` or `paths-ignore` filter: a workflow that such a filter skips leaves its required check pending, and the PR could never merge. Both decide in a step and end green instead.

A PR's workflows run from the PR itself (only `.claude/` comes from `main`), so a PR can change its own required checks. The ruleset can't prevent that; a PR that touches the review gate therefore needs a human review ([code-review.md](../code-review.md#prs-that-still-need-a-human-review)).

### Architecture checks

Every Spring service has an `ArchitectureTest` ([ArchUnit](https://www.archunit.org/)) next to its other tests, so the mechanical rules of [CLAUDE.md](../../CLAUDE.md#architecture-invariants) and the [guidelines](../guidelines.md) fail the build instead of waiting for a review. Each service keeps its own copy (no shared code, [ADR 0003](../adr/0003-contracts-as-json-examples.md)); a new service copies the class from the closest existing one. Only production code is checked, not tests.

| Rule | Services |
|---|---|
| No `RestClient`, `RestTemplate`, `WebClient` or `java.net.http.HttpClient`: services talk only through Kafka | catalog, booking, analytics, simulator, notification (not the gateway) |
| No `System.getenv`: configuration is read only in `application.yaml` | all |
| No `@Autowired` fields: constructor injection only | all |
| A class with a `@KafkaListener` does not use a Spring Data repository, `JdbcClient`, `JdbcTemplate`/`NamedParameterJdbcTemplate` or `EntityManager` directly; it calls a service | catalog, booking, analytics, simulator, notification |

When a rule fails, the test output names the class, the rule and the doc it comes from. Fix the code; change a rule only in a PR to this section, reviewed by P5 ([code-review.md](../code-review.md#prs-that-still-need-a-human-review)).

Once the workflow is on `main`, `main` is protected: changes only through a PR with green checks and resolved review conversations, no direct pushes.

This is the repository ruleset **Protect main** (Settings → Rules → Rulesets), applying to the default branch. The repository admin role can bypass it on a pull request (merge although a rule is not met), not with a direct push; nobody else can bypass it:

- pull request required, 0 approvals; every review conversation must be resolved before merging (inline comments of the **Roomflow review** and of humans alike); the Copilot-only setting "extra approval for unattributed changes" is on but has no effect with 0 approvals;
- required checks, from GitHub Actions: `Maven verify (all services)`, `Dashboard build`, `Compose config` (the job `name`s in `.github/workflows/ci.yml`) and `Roomflow review` (the job `name` in `.github/workflows/roomflow-review.yml`);
- the branch need not be up to date with `main` before merging;
- no force pushes, no deletion.

**Renaming a CI job.** The ruleset lives in GitHub, not in the repo, and only the repo admin (slienau) can edit it. A PR that renames a job never reports the old check name, so it would wait forever. Order: the admin first removes the old name from the required checks, the rename PR is merged, then the admin adds the new name. In between, that check is not enforced.

**Visibility (temporary).** Rulesets on a private repository need GitHub Pro, so the repository is public for now. The owner (slienau) is applying for Pro through the GitHub Student Developer Pack; once it is active, the repository goes back to private and the ruleset stays. Until then, everything in the repo, including the assignment PDF, is publicly visible.

## Restart tests

`scripts/restart-test.sh` checks the deployment criteria below against the real stack. CI can't run it (it builds every image), so it runs locally before M2 and before the hand-in, from the repo root. It needs `docker compose`, `curl` and `jq`.

- **Checkout:** warns if `.env` exists or the working tree has uncommitted changes, because then the run does not test what a fresh clone gets.
- **Clean start**, twice by default: `docker compose down -v`, `docker compose up --build -d`, then every long-running service must become healthy (or running, if it has no healthcheck) and `kafka-init` must exit 0. `--fresh-images` also removes the images and rebuilds without the BuildKit cache.
- **Topics:** all six topics exist with 3 partitions.
- **Restarts:** each long-running service in turn is stopped for `DOWNTIME` seconds (default 15). Meanwhile the script creates events on every topic that service consumes: a `SENSOR_READING` for an unknown room (consumers tolerate unknown references) and a room with a unique `restart-test-…` name and a booking in an existing room through the gateway (`POST /api/rooms`, `POST /api/bookings`; the booking is for one attendee in a room that is not a `restart-test-…` room, so booking-service already knows it and it has capacity; a just-created room may not have reached its replica yet). After the start the whole stack must be healthy again, those topics must have new events, every consumer group (`booking-service`, `analytics-service`, `sensor-simulator`, `notification-service`) must reach lag 0 within `LAG_TIMEOUT` seconds (default 120), meaning it consumed what was published while it was down, and no `.DLT` topic may have grown.

- **Check-in across a booking-service restart:** when the running `booking-service` has a `CHECKIN_WINDOW` of at most 2 minutes, written as `PTnM` or `PTnS` (e.g. `PT1M`, as for the demo; the script reads it from the container, so start the stack with `CHECKIN_WINDOW=PT1M` in the shell), before stopping `booking-service` the script books a `restart-test [attend]` booking that starts 25 s later in an existing room. It keeps `booking-service` down until that booking's check-in window has ended (plus 10 s), and after the start the booking must reach `CHECKED_IN` within `LAG_TIMEOUT`; `NO_SHOW` is a failure ([booking.md acceptance criteria](./booking.md#acceptance-criteria)). With any other window this check is a SKIP (a FAIL with `--strict`).

Before M2, a consumer group that does not exist yet or an endpoint that is still missing is a SKIP. **At M2 and before the hand-in, run `CHECKIN_WINDOW=PT1M scripts/restart-test.sh --strict`**: then those, and a local `.env` or uncommitted changes, are failures, and issue #5 is done when that run is green. A group that can't be read for another reason (e.g. the coordinator still loading after a broker restart) is retried until `LAG_TIMEOUT` and then fails.

`down -v` deletes all RoomFlow volumes. Use `--skip-clean-start` to test restarts against the running stack, and pass service names to restart only those.

## OpenAPI export

A script `scripts/export-openapi.sh` fetches `/api/docs/{service}` from the running stack and writes `openapi/{catalog,booking,analytics}.yaml` for the hand-in.

- Run it against the running stack (`docker compose up --build -d`) from the repo root. `GATEWAY` overrides the default `http://localhost:8000`. It needs `curl`, `jq`, and Python 3 with PyYAML or mikefarah `yq` v4 to turn springdoc's JSON into YAML (the gateway route serves JSON). It tries `python3`, `python` and `py -3` in that order, because on Windows `python3` is often only the Microsoft Store alias; there, install PyYAML with `py -m pip install --user pyyaml`.
- springdoc in the services generates the service's internal address as `servers` entry; the gateway replaces it with the relative `/api` and adds an optional bearer scheme for Swagger UI's *Authorize* ([api.md](../api.md#openapi)), so the exported specs also show that writes take a token. The script replaces the server with `http://localhost:8000/api`, the gateway's `/api` prefix as seen from the host, whatever `GATEWAY` was, so the paths in the exported specs work as written.
- It fails if a service doesn't answer within 30 s, returns no OpenAPI document or its spec has no paths yet. `openapi/` is replaced only when all three were exported, so a failed run never leaves a mix of fresh and stale specs. Commit `openapi/` only after a run that exports all three completely, at M3 and again if an endpoint changes before M4.

## Acceptance criteria

- [x] `git clone` + `docker compose up --build` on a machine without any images starts everything healthy, with no manual step.
- [x] `docker compose down -v && docker compose up --build` works repeatedly.
- [x] `docker compose restart booking-service` (and every other service) loses no events.
- [x] All six topics exist with 3 partitions before any service starts.
- [x] `grep` finds no URL, password or interval hard-coded in service code.
- [x] CI runs on every PR, and `main` accepts changes only through a PR with green CI.

Verified at M2 (2026-12-09) with `CHECKIN_WINDOW=PT1M scripts/restart-test.sh --strict --fresh-images` on `main` at 359cf2f: 0 failed, 0 skipped ([#5](https://github.com/slienau/lap-roomflow-hackflow/issues/5)). That run did not check the `notification-service` group yet; the restart of notification-service with that group checked was run separately afterwards with this script on the same stack (`--strict --skip-clean-start notification-service`: 0 failed, 0 skipped, [result](https://github.com/slienau/lap-roomflow-hackflow/issues/5#issuecomment-7555206163)). Re-run before the hand-in on 2026-12-10, on `main` at acb9d24 (Keycloak with token checks, live updates and the notification group included): `CHECKIN_WINDOW=PT1M scripts/restart-test.sh --strict --fresh-images` gave 114 passed, 0 failed, 0 skipped, and `demo/demo.sh --no-pause` ran all 6 steps green twice in a row on the same stack. Run once more later that day on `main` at ceeffb1 (after the Problem Details, simulator retry and Swagger UI changes), with the same two commands on a throwaway compose project: 114 passed, 0 failed, 0 skipped, and the demo green twice in a row (1:58 and 2:01).
