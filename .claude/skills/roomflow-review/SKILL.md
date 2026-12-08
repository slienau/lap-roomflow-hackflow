---
name: roomflow-review
description: Review a PR or branch against the RoomFlow grading rubric, its issue and the contracts, plus /code-review for bugs, and post the findings on the PR. `--handin` audits the whole repo for the hand-in and runs the demo live.
argument-hint: "[<pr-number>|<branch>] [--handin]"
disable-model-invocation: true
effort: high
---

# roomflow-review

Arguments: `$ARGUMENTS`

Reviews work the way the graders will see it: every **finding** is ranked by the **tier** it costs in the grade ([rubric.md](rubric.md)). The checks are the reviewer checklist in [`docs/code-review.md`](../../../docs/code-review.md#what-the-reviewer-checks) and the docs it links to; when a finding and a doc disagree, the doc wins.

If the arguments contain `--handin`, follow [handin.md](handin.md) instead of the steps below.

## 1. Pin the target

- A number → PR mode for that PR: `gh pr view <n> --json number,headRefName,headRefOid,baseRefName,body,labels,url`. Fetch its head without checking it out: `git fetch origin pull/<n>/head:refs/roomflow-review/pr-<n>`; read files with `git show refs/roomflow-review/pr-<n>:<path>`.
- A branch name, or nothing → that branch (default: the current one) against `main`, diff `git diff main...<branch>`. Then look for its PR (`gh pr view <branch>`); if one exists, continue in PR mode for it.

Done when the diff is non-empty and you know whether a PR exists. An empty diff ends the skill with a one-line note.

## 2. Gather the context

- **Issue:** the number from the branch name (`<service>/<issue#>-<topic>`) or from `Closes #n` in the PR body; `gh issue view <n>`. No issue found → note it as a tier-4 finding (CONTRIBUTING: one issue per PR) and review against the work package alone.
- **Work package:** `docs/services/<service>.md`, service from the branch prefix or the PR label (`infra` → `infrastructure.md`).
- **Contract docs** for what the diff touches: Kafka code or `contracts/` → `docs/events.md` and the matching `contracts/events/*.json`; controllers, DTOs, error handling → `docs/api.md`; compose, Dockerfiles, config → `docs/architecture.md` and `docs/services/infrastructure.md`.

## 3. Run both reviews in parallel

Send both in one message.

- **Rubric review:** an Agent call, `subagent_type: general-purpose`, `effort: high`. Give it the diff command, the PR head ref (if any), the issue text, the paths of the work package and contract docs, [rubric.md](rubric.md) and `docs/code-review.md`. Its brief:
  > Review this diff against `docs/code-review.md` sections 1–5 and the rubric. Report every:
  > (a) acceptance criterion from the issue or work package that the diff claims or should close but misses, quoting the criterion;
  > (b) violation of a documented rule, citing the doc and rule;
  > (c) demo step (rubric.md) that the diff touches, and whether it still works afterwards;
  > (d) change to `docs/events.md`, `contracts/`, `docs/api.md` or a public endpoint shape when the PR is not labelled `contract-change`;
  > (e) behaviour change without the matching doc change.
  > Each finding: `path:line` on the new side of the diff (or "no line"), criterion, tier, evidence, fix. Verify each one against the code before reporting it. Report "no findings" per item when there are none.
- **Bug review:** invoke the built-in `code-review` skill with args `high <pr-number>` in PR mode, or `high` for a local branch. No `--comment`: its findings are posted with the rest in step 5.

## 4. Merge the findings

- Assign each bug from `/code-review` a criterion and tier (rubric.md); drop duplicates, keeping the better-evidenced one.
- Order by tier, then file. Each finding: `path:line`, `Tier n · <criterion>`, what is wrong and why (with the doc that defines the rule), the fix.
- Add the **summary**: acceptance criteria met / open, demo steps touched and their state, the definition of done from `docs/code-review.md` checked item by item (unknown items marked as unverified).

## 5. Post on the PR

No PR → print the report in chat and stop.

With a PR, post everything as **one** review with event `COMMENT`. The human reviewer gives the verdict, as `docs/code-review.md` describes.

1. **Dedupe against earlier runs.** Every inline comment ends with a fingerprint `<!-- roomflow-review:<criterion>:<path>:<slug> -->` (slug = 2–4 words naming the problem, stable across runs). Read the existing ones: `gh api --paginate repos/{owner}/{repo}/pulls/<n>/comments --jq '.[].body'`. Drop findings whose fingerprint is already there; list the earlier fingerprints that no longer apply as resolved in the review body.
2. **Inline comments** for findings on a line in the diff's new side; every other finding goes into the body. Comment text: prefix per rubric.md (`nit:`, `question:`, or none), `**Tier n · <criterion>**`, the problem, the doc link, the fix; a GitHub `suggestion` block for a small, certain fix.
3. **Body:** starts with `<!-- roomflow-review -->` and `## roomflow-review`, then the summary from step 4, then the findings without a line, then resolved fingerprints.
4. Write the payload to a file in the scratchpad and post it:
   ```bash
   gh api repos/{owner}/{repo}/pulls/<n>/reviews --method POST --input <payload.json>
   ```
   Payload: `{"commit_id": "<headRefOid>", "event": "COMMENT", "body": "...", "comments": [{"path": "...", "line": <n>, "side": "RIGHT", "body": "..."}]}`. A `422` names a line outside the diff: move that finding into the body and post again.
5. In chat: the counts per tier, the worst finding, and the review URL.

Done when the review is posted (or printed, without a PR) and every finding from both reviews appears in it exactly once.
