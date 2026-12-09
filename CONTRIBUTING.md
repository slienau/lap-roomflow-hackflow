# Contributing to RoomFlow

How to set up your machine, pick up work, and get it merged. Five people work in parallel for three days, so the rules here exist to keep `main` always runnable and the five services consistent.

- **Coding guidelines:** [docs/guidelines.md](docs/guidelines.md)
- **Code reviews:** [docs/code-review.md](docs/code-review.md)
- **Working with Claude Code:** [docs/claude-code.md](docs/claude-code.md)
- **Team plan, ownership, timeline:** [docs/PLAN.md](docs/PLAN.md)

## Prerequisites

| Tool | Version | Needed for | Check |
|---|---|---|---|
| Docker with Compose v2 | Docker 29+, Compose v2+ (Docker Desktop or OrbStack) | Running the stack, and Testcontainers in every `./mvnw verify` | `docker --version`, `docker compose version` |
| JDK | **21** (Temurin recommended, same as CI and the images) | Building and testing the Spring services | `java -version` |
| Node.js + npm | **26** (images use `26.14.0`) | Only for working on the dashboard outside Docker | `node -v` |
| Git | any recent | | `git --version` |
| GitHub CLI | any recent, signed in (`gh auth login`) | Issues and PRs from the terminal and from Claude Code | `gh auth status` |
| curl, jq; python3 + PyYAML or yq v4 | any recent | Only for the scripts in `scripts/` (restart test, OpenAPI export) | `jq --version` |
| Claude Code | latest, your own account | See [docs/claude-code.md](docs/claude-code.md#one-time-setup-everyone) | `claude --version` |

You do **not** need to install Maven: every project ships the Maven wrapper (`./mvnw`, Maven 3.10.2), which downloads the right version. You also don't need Kafka or PostgreSQL locally; they run in Docker. All other versions (Spring Boot, images, libraries) are pinned in [infrastructure.md](docs/services/infrastructure.md#pinned-versions).

Ports used on your machine: `8000` (gateway), `8080` (dashboard), `8090` (Kafka UI), `8025` (MailHog), `8180` (Keycloak). Stop anything else listening there.

## First run

```bash
git clone https://github.com/slienau/lap-roomflow-hackflow.git
cd lap-roomflow-hackflow
docker compose up --build -d
docker compose ps        # every container (healthy), kafka-init exited 0
./mvnw -B verify         # builds and tests all services (needs Docker running)
```

No `.env` is needed; copy `.env.example` to `.env` only to override a default. Never commit `.env`.

Each service folder has a `CLAUDE.md` with its own build, test and log commands.

## Workflow

**One task = one issue = one branch = one PR.**

1. **Pick an issue** from the [project board](https://github.com/users/slienau/projects/2), assign yourself, move it to *In progress*. The board does neither for you; from the PR on it moves the card itself ([PLAN.md](docs/PLAN.md#tracking-work-with-github-issues)). No issue yet? Create one first ([PLAN.md](docs/PLAN.md#tracking-work-with-github-issues)).
2. **Branch from fresh `main`:** `<service>/<issue#>-<short-topic>`, e.g. `booking/14-overlap-rule`. Use `infra` for compose/CI and `docs` for docs-only work. One Claude Code session per branch, in its own worktree.
3. **Read the work package** in `docs/services/<service>.md` and the docs it links to before writing code. If the issue and the docs disagree, the docs win.
4. **Build it** following the [guidelines](docs/guidelines.md). Update the docs in the same branch whenever behaviour is decided or changed.
5. **Verify locally** (see [Before you open a PR](#before-you-open-a-pr)).
6. **Open a PR** against `main` (see [Pull requests](#pull-requests)).
7. **Get the review green** ([code-review.md](docs/code-review.md)): fix or answer the findings of the **Roomflow review** check and resolve their threads; a human reviewer resolves their own. Then **you merge** your own PR once CI is green too and every thread is resolved. No human approval is needed, except for contract changes, ADRs, changes to the architecture checks, and changes to the review gate itself ([which PRs](docs/code-review.md#prs-that-still-need-a-human-review)).
8. Delete the branch, close the Claude session (`/clear` before the next task).

### Commits

- Small, focused commits with an imperative subject line of at most ~72 characters: `Add overlap rule to POST /bookings`, not `fixed stuff`.
- The body explains *why* when it isn't obvious, and references the issue: `Refs #14`.
- Don't commit secrets, `.env`, build output (`target/`, `dist/`, `node_modules/`) or `.claude/settings.local.json`.
- Keep the branch up to date by merging or rebasing `main`; resolve conflicts on your branch, never on `main`.

### Before you open a PR

Run what CI runs, plus the stack check CI can't do:

```bash
./mvnw -B verify                                  # all services, Testcontainers
(cd dashboard && npm ci && npm run build)         # only if you touched the dashboard
docker compose config -q
docker compose up --build -d && docker compose ps # everything (healthy)
```

Then try your change **through the gateway** (`http://localhost:8000/api/...`) or the dashboard, not only in tests. Once the PR is ready for review, the **Roomflow review** check reviews it automatically, and again on every push, unless it changes only documents that are not review-critical such as the README ([code-review.md](docs/code-review.md#the-flow)); keep the PR a draft while you still push a lot; run `/roomflow-review` in Claude Code to see its findings earlier.

### Pull requests

- **Small:** one issue, ideally under ~400 changed lines. Split bigger work into sub-issues.
- **Title:** what the PR does, in the imperative (`Add check-in and no-show sweep`). It becomes the subject of the merge commit on `main`.
- **Body:** what and why in a few lines, how you tested it, anything the reviewer should look at closely, and `Closes #<issue>`.
- **`Closes #<issue>` is required in every PR body**, naming the sub-issue the PR implements. Only `Closes`, `Fixes` or `Resolves` link the PR to the issue; the link is what moves the card to *In review* and closes the issue on merge. `Part of #<n>` or `Refs #<n>` link nothing: use them only in addition, for the parent issue or related work. A PR that finishes only part of its issue still needs an issue of its own to close: split off a sub-issue.
- **Draft PRs** are welcome for early feedback; mark *Ready for review* when you want the review.
- **Contract changes** (anything in [`docs/events.md`](docs/events.md), [`contracts/`](contracts/), [`docs/api.md`](docs/api.md), or a public endpoint shape) go into their own PR labelled `contract-change`, reviewed by the owner of every affected service, and announced in the team chat.
- **Merge with "Create a merge commit"**: the repository allows no squash or rebase merges. GitHub deletes the branch after the merge.

`main` must always build and start. The repository ruleset **Protect main** enforces this: changes land only through a PR, the three CI checks and the **Roomflow review** check must pass, every review conversation must be resolved, and nobody (admins included) can push or force-push to `main` directly ([infrastructure.md](docs/services/infrastructure.md#ci)). The ruleset requires no approval.

## Getting help

- Blocked by another service or person: label the issue `blocked`, say what you need in the team chat, and pick something else meanwhile.
- Unsure where a rule lives: start at [CLAUDE.md](CLAUDE.md#where-to-look).
- Hard-to-reverse decision: write an ADR in [`docs/adr/`](docs/adr/) and get it reviewed like code.
