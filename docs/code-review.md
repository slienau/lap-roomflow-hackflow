# Code Reviews

Every PR gets **an automated review on every push**, unless it changes only [documents that are not review-critical](#the-flow). It is merged only when that review is green and every review comment is resolved; a human review is optional, except for [a few kinds of PR](#prs-that-still-need-a-human-review). Reviews are how five parallel Claude sessions stay one system: the reviewer checks the change against the docs, not against personal taste.

## The flow

1. **Automated review.** When the PR is opened or marked *Ready for review*, the workflow **Roomflow review** runs the `/roomflow-review` skill on it, and again on every push. The skill checks the change against this page, the grading rubric and the demo steps, adds a bug review (the built-in `/code-review high` on the first run), and posts all findings as one comment-only review. The first run reviews the whole PR; later runs review only what changed since the last posted review, re-check the open findings, post only new findings that cost points for CRUD, messaging, dashboard or decomposition (code-quality findings get their one round in the first review) and list each resolved one once. A run that finds nothing changed posts nothing. Minor quality notes (the reviewer's `nit:` and `question:` on code quality) are counted but not posted, and a PR that changes only Markdown outside `.claude/` gets the rubric review without the bug review. After a force-push or a merge of `main` into the branch, the next run is a full review again. A PR that changes nothing but these documents is not reviewed, and the check passes at once: `README.md`, `CONTRIBUTING.md`, the `CLAUDE.md` of the repository and of each service, `docs/PLAN.md` and `docs/claude-code.md`. They describe the project and how the team works. The root `CLAUDE.md` also holds the architecture invariants: a PR that changes those is not reviewed automatically either, so ask a teammate for a review. Every other doc is reviewed, and so is a PR that changes one of these files together with anything else. Check such a PR yourself against the code; to get the findings anyway, run `/roomflow-review` on the branch in Claude Code. A draft PR is not reviewed, so keep the PR a draft while you still push a lot: on a draft the check passes at once without a review (a draft can't be merged anyway), and converting a PR back to draft does not stop a review that is already running. A push while a review runs cancels it and starts a new one. If a run fails for another reason than its findings (outage, usage limit), repeat it with *Re-run jobs* on the PR's **latest** run in the Actions tab or `gh run rerun <run-id>`; a re-run always reviews the PR's current head, so re-running an older run would attach the result to the wrong commit. The check is **required**: it turns red on a tier-1 finding (a broken demo step or hand-in item) and when it can't review the PR ([infrastructure.md](./services/infrastructure.md#ci)), and the PR can't be merged while it is red, running or missing. Read your own diff on GitHub once. To see the findings before opening the PR, run `/roomflow-review` in Claude Code on your branch; without a PR it only prints them.
2. **Author: address every finding and resolve its thread.** Every inline finding is a review thread, and GitHub blocks the merge while one is open. Fix the finding, or reply in the thread why not; then resolve the thread (*Resolve conversation*, or let your Claude session do it). The author resolves the threads of the **Roomflow review**; resolve only what you fixed or answered. A finding of tier 2 to 4 that you answered and resolved is not posted again, even when a later push moves its line or a merge of `main` starts a full review. Resolving a thread does not clear a tier-1 finding: the check stays red until a later run no longer finds it in the code, and the finding is posted again when its comment is outdated. Findings in the review body (those without a line) have no thread, so GitHub can't check them; address them the same way.
3. **Human review: optional, with exceptions.** No approval is needed. Ask a teammate when you want a second pair of eyes: the owner of the service you touched ([PLAN.md](./PLAN.md#team-and-ownership)), or, if you *are* the owner, whoever works on the closest neighbour (e.g. booking ↔ analytics, catalog ↔ booking). A reviewer who wants a change writes an inline comment. The reviewer who opened a thread resolves it, so the merge waits until they are satisfied with the fix or the answer; only a `nit:` or `question:` thread may be resolved by the author after answering it. Some PRs [still need a human review](#prs-that-still-need-a-human-review).
4. **Author: merge** with *Create a merge commit* (the repository allows no other merge method) once CI and the **Roomflow review** check are green, every thread is resolved and, where one is needed, the human review is recorded.

**When the check is wrong or can't run.** A run that failed for another reason than its findings is re-run (step 1). If it keeps failing (outage, usage limit), or you are sure a tier-1 finding is wrong and have replied why in its thread, ask the admin (slienau): the admin can merge a PR with a bypass of the ruleset ([infrastructure.md](./services/infrastructure.md#ci)).

At the 09:00, 13:30 and 17:00 stand-ups, open PRs are looked at and merged first.

### PRs that still need a human review

The ruleset requires no approval, so these are team agreements. The review is recorded as an *Approve* review on the PR from each required reviewer, before the merge:

| PR | Reviewed by |
|---|---|
| Contract change: `docs/events.md`, `contracts/`, `docs/api.md` or a public endpoint shape ([CONTRIBUTING.md](../CONTRIBUTING.md#pull-requests), [ADR 0003](./adr/0003-contracts-as-json-examples.md)) | the owner of every affected service |
| New or changed ADR ([guidelines.md](./guidelines.md)) | one teammate; the ADR stays `proposed` until then |
| Change to an architecture check ([infrastructure.md](./services/infrastructure.md#architecture-checks)) | P5 |
| The hand-in README ([PLAN.md](./PLAN.md#timeline)); a README-only PR gets no automated review, so this is its only one | someone who did not write it |
| Change to the review gate itself: `.github/workflows/`, the scripts CI runs in `scripts/`, `.claude/skills/roomflow-review/`, or the rules on this page | one teammate who is not the author |

The last row exists because GitHub runs a PR's workflows from the PR itself: a PR could switch off its own required check, and without an approval nobody would have to see it.

## What the reviewer checks

The automated review and a human reviewer work through this list top to bottom; the first items matter most. Point to the doc that defines the rule in your comment.

### 1. Does it do what the issue and work package say?

- Every acceptance criterion the PR claims to close is met (`docs/services/<service>.md`).
- Behaviour matches [`events.md`](./events.md), [`api.md`](./api.md) and the [glossary](../GLOSSARY.md); terms are used as defined there.
- No silent contract change: event fields, topics, endpoint paths, request/response shapes and error codes are unchanged unless this is a `contract-change` PR. That includes a rule written into a work package or another doc that narrows what `api.md` or `events.md` promise, e.g. a validation order under which `errors` no longer lists every invalid field.

### 2. Architecture invariants ([CLAUDE.md](../CLAUDE.md#architecture-invariants))

CI already fails on HTTP clients outside the gateway, `System.getenv`, `@Autowired` fields, Kafka listeners that access data directly, event examples without a valid envelope ([architecture checks](./services/infrastructure.md#architecture-checks)), and hard-coded URLs, hosts, credentials or intervals ([`check-hardcoded-config.sh`](./services/infrastructure.md#ci)). Don't spend review time on those; check what a test can't see:

- The service only touches its own database and its own entities.
- Services talk to each other only through Kafka; no HTTP calls between services.
- Consumers: idempotent via `processed_event` in the same transaction, fixed consumer group, dead-letter after 3 attempts, keyed by `roomId`.
- Producers: events go through the transactional outbox where the work package says so ([ADR 0004](./adr/0004-transactional-outbox.md)).

### 3. Correctness

- Edge cases: overlaps at exact boundaries, time zones (UTC in, UTC stored), empty lists, unknown IDs, duplicate events, events arriving out of order.
- Errors: expected failures are 4xx Problem Details with the codes from `api.md`; nothing expected ends in a 500.
- Transactions: what happens if the service crashes between two writes, or a Kafka message is redelivered?

### 4. Tests

- Each new business rule or consumer behaviour has a test; the test would fail without the change.
- Integration tests use Testcontainers, not H2 or embedded Kafka.
- Tests are deterministic: no `Thread.sleep` for timing, no dependency on wall-clock time where a `Clock` can be injected.

### 5. Configuration, docs and hygiene

- No hard-coded URLs, credentials, ports, intervals or durations in Java/TypeScript; new settings are env vars with a default in `application.yaml`, compose and `.env.example`.
- Docs that describe the changed behaviour are updated in the same PR, and every sentence the PR adds to a doc holds in the code, for invalid input too.
- New dependencies or image tags are pinned and listed in [infrastructure.md](./services/infrastructure.md#pinned-versions).
- No leftovers: debug logging, commented-out code, unused classes, TODOs without an issue number.

### 6. Readability

Only after the above. Naming, structure and duplication per the [guidelines](./guidelines.md). Mark taste-level remarks as `nit:` so the author knows they are optional.

## Writing review comments

- **Prefix non-blocking comments** with `nit:` (style, optional) or `question:` (you want to understand, not change). Everything else is blocking. GitHub blocks the merge on every open thread, whatever its prefix, so the author resolves a `nit:` or `question:` thread after answering it; a blocking thread is resolved by the reviewer who opened it ([the flow](#the-flow), step 3).
- **Be concrete:** say what is wrong, why, and what you'd do instead. Use GitHub's *suggestion* blocks for small fixes.
- **Review the code, not the person**, and say what is good too.
- **Big disagreements** go to a 5-minute call, not a 20-comment thread. Write the outcome into the PR (and into the docs or an ADR if it's a rule).

## Reviewing Claude-written code

Most code here is written with Claude Code, so look out for its typical failure modes:

- **Outdated APIs:** Spring Boot 4, Spring Kafka 4 and Jackson 3 changed a lot. If something looks like Boot 2/3 (`spring-boot-starter-web`, `com.fasterxml.jackson` in new code, deprecated Kafka config), ask for a check against current docs.
- **Invented behaviour:** rules, fields or status codes that are in no doc. Either they go into the docs in this PR, or they come out.
- **Over-building:** abstractions, config options or "future-proofing" the issue didn't ask for.
- **Tests that test the mock:** a test that passes regardless of the implementation.
- **Scope creep:** unrelated refactors or reformatting mixed into the diff. Ask to move them to their own PR.

## Definition of done

A PR is ready to merge when:

- [ ] Works through the gateway inside `docker compose`, not only locally.
- [ ] Input validated; errors are Problem Details ([api.md](./api.md)).
- [ ] Endpoint documented in OpenAPI with error responses.
- [ ] Business rule or consumer behaviour covered by at least one test; integration tests use Testcontainers (PostgreSQL, Kafka), never H2 or embedded Kafka.
- [ ] No hard-coded URLs, credentials, or intervals.
- [ ] Docs updated if behaviour differs from them, the [README](../README.md) included: it states the containers and URLs, the topics and their producers and consumers, the demo steps and the team's interpretations of the spec.
- [ ] CI green.
- [ ] Reviewed: the **Roomflow review** check is green, every review thread is resolved (fixed or answered), and a PR that [still needs a human review](#prs-that-still-need-a-human-review) has its approval.
