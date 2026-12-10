---
name: roomflow-review
description: Review a PR or branch against the RoomFlow grading rubric, its issue and the contracts, plus /code-review for bugs, and post the findings on the PR. `--handin` audits the whole repo against the docs and the spec PDF for the hand-in and runs the demo live.
argument-hint: "[<pr-number>|<branch>] [--handin]"
disable-model-invocation: true
model: opus
effort: high
---

# roomflow-review

Arguments: `$ARGUMENTS`

Reviews work the way the graders will see it: every **finding** is ranked by the **tier** it costs in the grade ([rubric.md](rubric.md)). The checks are the reviewer checklist in [`docs/code-review.md`](../../../docs/code-review.md#what-the-reviewer-checks) and the docs it links to; when a finding and a doc disagree, the doc wins.

If the arguments contain `--handin`, follow [handin.md](handin.md) instead of the steps below.

## 1. Pin the target

Diff against `origin/<base>` after `git fetch origin`, never against a local `main`: other worktrees leave it stale, and the diff then carries commits that are not part of the change.

- A number → PR mode for that PR: `gh pr view <n> --json number,headRefName,headRefOid,baseRefName,body,labels,url`. Fetch its head without checking it out: `git fetch origin <baseRefName> +pull/<n>/head:refs/roomflow-review/pr-<n>` (the `+` overwrites the ref a previous run left, even after a force-push). Diff: `git diff origin/<baseRefName>...refs/roomflow-review/pr-<n>`; read files with `git show refs/roomflow-review/pr-<n>:<path>`.
- A branch name, or nothing → that branch (default: the current one). Look for its PR (`gh pr view <branch>`); if one exists, continue in PR mode for it. Otherwise diff `git diff origin/main...<branch>`.

In PR mode, then decide the **scope**. The workflow runs this skill on every push, so a run reviews only what it has not seen:

- **Full review:** the PR has no earlier review whose body starts with `<!-- roomflow-review -->`. Review the whole PR diff.
- **Follow-up review:** one exists. Read the earlier reviews and findings once, here; steps 3 to 5 use them:
  ```bash
  gh api --paginate repos/{owner}/{repo}/pulls/<n>/reviews | jq -s 'add | map(select(.body | contains("<!-- roomflow-review -->")) | {commit_id, submitted_at, body})'
  gh api --paginate repos/{owner}/{repo}/pulls/<n>/comments | jq -s 'add | map(select(.body | contains("roomflow-review:")) | {path, line, original_line, created_at, body})'
  gh api graphql -F owner='{owner}' -F repo='{repo}' -F n=<n> -f query='query($owner:String!,$repo:String!,$n:Int!){repository(owner:$owner,name:$repo){pullRequest(number:$n){reviewThreads(first:100){nodes{isResolved comments(first:1){nodes{body createdAt}}}}}}}' --jq '[.data.repository.pullRequest.reviewThreads.nodes[] | select(.comments.nodes[0].body | contains("roomflow-review:")) | {isResolved, created_at: .comments.nodes[0].createdAt, body: .comments.nodes[0].body}]'
  ```
  The third command tells which finding threads the author **resolved**: step 5 uses it.
  (`jq -s 'add'` joins the pages first; `--jq` would run once per page.) `<last>` is the `commit_id` of the latest of those reviews. The scope is `git diff <last> refs/roomflow-review/pr-<n>`. Do a **full review instead** when `<last>` is no ancestor of the head (`git merge-base --is-ancestor <last> refs/roomflow-review/pr-<n>` fails: force-push or rebase) or when the base branch was merged in since (`git log --merges <last>..refs/roomflow-review/pr-<n>` is not empty), because that diff would contain other people's changes. A run that posts nothing leaves `<last>` where it was, so the next scope also covers its commits.
- **Light review** (either scope): every file of the PR diff is Markdown (`*.md`) outside `.claude/`. Step 3 then runs only the rubric review; there is no code for the bug review. Workflows, scripts, settings and skill files contain logic and get the bug review.

Done when the PR diff is non-empty and you know whether a PR exists and which scope applies. An empty PR diff ends the skill with a one-line note. An empty follow-up scope skips step 3.

## 2. Gather the context

- **Issue:** the number from the branch name (`<service>/<issue#>-<topic>`) or from `Closes #n` in the PR body; `gh issue view <n>`. No issue found → note it as a tier-4 finding (CONTRIBUTING: one issue per PR) and review against the work package alone.
- **Work package:** `docs/services/<service>.md`, service from the branch prefix or the PR label (`infra` → `infrastructure.md`).
- **Contract docs** for what the diff touches: Kafka code or `contracts/` → `docs/events.md` and the matching `contracts/events/*.json`; controllers, DTOs, error handling → `docs/api.md`; compose, Dockerfiles, config → `docs/architecture.md` and `docs/services/infrastructure.md`.

## 3. Run both reviews in parallel

Both reviews look at the **scope** from step 1, not at more. In a follow-up review, give each the scope's diff command and the list of findings already posted, and tell them to read whole files for context but report only problems the scope adds or exposes.

Send both in one message, both in the foreground (`run_in_background: false` on every Agent call in this step, including the fallback bug review; if the `code-review` skill hands back only a background agent name, wait for its result before step 4): step 4 needs both results, and in CI the session exits as soon as your turn ends, taking a background agent with it.

- **Rubric review:** an Agent call, `subagent_type: general-purpose`, `model: opus`, `effort: high`. Give it the diff command, the PR head ref (if any), the issue text, the paths of the work package and contract docs, [rubric.md](rubric.md), `docs/code-review.md` and `docs/guidelines.md`. Its brief:
  > Review this diff against `docs/code-review.md` sections 1–5, its section "Reviewing Claude-written code", the rules in `docs/guidelines.md`, and the rubric. Report every:
  > (a) acceptance criterion from the issue or work package that the diff claims or should close but misses, quoting the criterion;
  > (b) violation of a documented rule, in production and test code alike, citing the doc and rule;
  > (c) demo step (rubric.md) that the diff touches, and whether it still works afterwards;
  > (d) change to `docs/events.md`, `contracts/`, `docs/api.md` or a public endpoint shape when the PR is not labelled `contract-change`, including a rule the PR writes into another doc (e.g. its work package) that narrows or contradicts one of them;
  > (e) mismatch between code and docs, both ways: behaviour changed without the matching doc change, and any sentence the PR adds to a doc that the code does not hold, checked with invalid and edge-case input too.
  > Each finding: `path:line` on the new side of the diff (or "no line"), criterion, tier, evidence, fix. Verify each one against the code before reporting it. Report "no findings" per item when there are none. Leave out taste, wording and theoretical edge cases that cost nothing in the grade, the demo, a documented rule or an acceptance criterion.
- **Bug review:** invoke the built-in `code-review` skill with args `high <pr-number>` in PR mode, or `high <branch>` for a local branch, so both reviews look at the same code. That skill reviews the whole PR, so use it for a full review only; in a follow-up review send the Agent call described at the end of this item instead, with the scope's diff. No `--comment`: its findings are posted with the rest in step 5. Where that skill is not available (some CI runners), send a second Agent call with the same model and effort instead, brief: "Find every correctness bug this diff adds or re-exposes: wrong conditions, null handling, transactions, concurrency, edge cases. Each: `path:line`, failure scenario, fix."

## 4. Merge the findings

- Assign each bug from `/code-review` a criterion and tier (rubric.md); drop duplicates, keeping the better-evidenced one.
- Re-check every `path:line` against the diff hunks (`@@ -a,b +c,d @@`: new-side lines run from `c`). Subagents miscount; a comment on the wrong line misleads the author.
- Order by tier, then file. Each finding: `path:line`, `Tier n · <criterion>`, what is wrong and why (with the doc that defines the rule), the fix.
- Whenever the PR has earlier findings (a follow-up review, or a full review after a force-push or base merge), re-check every one that is still **open** against the current code: still there → it stays open and is counted; gone → resolved. A fingerprint is open when its most recent mention is a posted finding, and resolved when its most recent mention is a resolved listing (order by `created_at` of the comments and `submitted_at` of the reviews).
- Add the **summary**. Full review: acceptance criteria met / open, demo steps touched and their state, the definition of done from `docs/code-review.md` checked item by item (unknown items marked as unverified). Follow-up review: one line with the counts per tier, plus only the acceptance criteria, demo steps and definition-of-done items whose state changed since the last review.

## 5. Post on the PR

No PR → print the report in chat and stop.

With a PR, post everything as **one** review with event `COMMENT`. The verdict is the check result from step 6: `docs/code-review.md` describes how it and the open threads gate the merge.

1. **Dedupe against earlier runs.** Every finding, inline or in the body, ends with a fingerprint `<!-- roomflow-review:<criterion>:<path or none>:<slug> -->` (slug = 2–4 words naming the problem). Step 1 read the earlier ones for a follow-up review; a full review after a force-push or base merge reads them now, with the same three commands.
   The workflow runs this skill on every push, so most runs find nothing new. Keep them silent:
   - A finding is **already posted** when an earlier comment names the same problem at the same code (the same method or block), even under a different slug or on a different line: a later push moves lines, and GitHub then returns `line: null` for the outdated comment (`original_line` still has the old one). Drop it, and reuse the earlier slug. The same problem at a **new place** is a new finding. When every earlier comment with that fingerprint is outdated and the problem is still there, post it once more at its current line with the same fingerprint, so the open finding stays visible. Exception: a tier 2–4 finding whose most recent thread is resolved was answered by the author; it stays counted, but is never posted again, because every new thread blocks the merge until someone resolves it. A tier-1 finding is posted again whatever its thread says.
   - An earlier finding the current code no longer has is **resolved**. List it once, with its fingerprint. A fingerprint that an earlier review body already lists as resolved is not listed as resolved again. If that problem is back in the current code, it is a new finding: post it again with the same slug.
   - **Minor findings are not posted.** A tier-4 finding that would carry `nit:` or `question:` (rubric.md) is counted in step 6 and nowhere else. A posted review mentions them in one line: "n minor tier-4 notes not posted".
   - **A follow-up review posts new findings of tiers 1–3 only.** Tier 4 gets its one round in the first full review. A new tier-4 finding in a follow-up run is counted like a minor one and not posted, even when it breaks a documented rule: otherwise every fix draws a new round of quality remarks and the PR never settles. Earlier tier-4 findings that are still open stay open, and a full review after a force-push or base merge posts tier 4 again.
   - Follow-up review with nothing new to post and nothing newly resolved → post no review and say so in chat. Step 6 still applies: write the result file, with `review_url` empty. A full review is always posted, even without findings, because it carries the summary.
2. **Inline comments** for findings on a line in the diff's new side; every other finding goes into the body. Comment text: `question:` in front when the evidence for a tier 1–3 finding is uncertain, `**Tier n · <criterion>**`, the problem, the doc link, the fix; a GitHub `suggestion` block for a small, certain fix.
3. **Body:** starts with `<!-- roomflow-review -->` and `## roomflow-review`, then the summary from step 4, then the findings without a line (each with its fingerprint), then the newly resolved ones under `### Resolved since the last run`, each ending with its fingerprint. Link docs as `https://github.com/{owner}/{repo}/blob/main/<path>`.
4. Write the payload to a temporary file (the session's scratchpad, or `$RUNNER_TEMP` in CI) and post it:
   ```bash
   gh api repos/{owner}/{repo}/pulls/<n>/reviews --method POST --input <payload.json>
   ```
   Payload: `{"commit_id": "<headRefOid>", "event": "COMMENT", "body": "...", "comments": [{"path": "...", "line": <n>, "side": "RIGHT", "body": "..."}]}`. A `422` names a line outside the diff: move that finding into the body and post again.
5. In chat: the counts per tier, the worst finding, and the review URL.

## 6. Result for CI

When the environment variable `ROOMFLOW_REVIEW_RESULT` is set (the workflow `.github/workflows/roomflow-review.yml` sets it), write the counts of **all current findings**, including those already posted by earlier runs and still open, to that path (minor tier-4 notes are not posted, so `tier4` counts only those of this run's scope): `{"tier1": n, "tier2": n, "tier3": n, "tier4": n, "review_url": "..."}`. The workflow fails the check when `tier1` is not 0.

Done when the review is posted (or printed, without a PR; or skipped, because nothing changed since the last run), every finding from both reviews that is worth posting appears on the PR exactly once, and, in CI, the result file exists.
