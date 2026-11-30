# Repository rulesets

`main-branch.json` is the reference copy of the `main branch` ruleset (Settings → Rules → Rulesets) that protects the
default branch. GitHub does not read this file; the live ruleset is kept in sync with it by hand.

## What it enforces

- `main` cannot be deleted or force-pushed.
- Every change goes through a pull request; no approvals are required.
- One status check must pass: `CI gate` from `.github/workflows/ci.yml`. `ci.yml` runs on every pull request, its
  `changes` job turns on only the jobs whose paths changed, and `CI gate` fails if any job failed or was cancelled
  (a skipped job counts as passed). A new CI job goes into `CI gate`'s `needs`; the ruleset does not change.
- Only merge commits are allowed (squash and rebase are off in the ruleset and in the repository settings), so a
  pull request keeps its commit history. No bypass actors.

Repository settings that go with it (Settings → General → Pull Requests; not part of the ruleset): merge commits only,
auto-merge allowed, "Always suggest updating pull request branches" on (needed by `gh pr update-branch`), head
branches deleted after merge.

## Why "Require branches to be up to date" is off

With it on, every merge makes all other open pull requests out of date. Each then needs a manual "Update branch" before
it can merge, so pull requests opened by automation cannot merge on their own. A personal-account repository has no
merge queue.

Accepted risk: two pull requests that pass separately can break the build or tests once both are merged. Two things
narrow it. Automation runs `gh pr update-branch --rebase` once before `gh pr merge --auto --merge`, so a pull request is
tested against a recent `main`. And `ci.yml` runs again on every merge into `main` (the same jobs for the same paths), so
a broken combination shows up as a red `main` right away; fix it with a revert pull request.

`require_extra_approval_for_unattributed_changes` is also off. Its exact effect is not documented, and it may require an
approval that automation cannot give. Do not turn it back on.

## Applying a change

- Preferred: edit this file, then apply it to the existing ruleset:
  `gh api -X PUT repos/torminen/toriwords/rulesets/27927378 --input .github/rulesets/main-branch.json`.
  Or edit the ruleset in the UI and update this file to match.
- Importing this file (Rulesets → New ruleset → Import) creates a second ruleset. Active rulesets add up, so delete the
  old one afterwards. Exactly one active ruleset must target the default branch.
