# Master Bunker Policy

Effective: 2026-12-08. This policy is permanent repository working policy.

## MB-01 — Canonical branch

All ordinary development happens on `master`. Do not create development branches, one-off PRs, or long-lived out-of-tree work without an exceptional technical need or an explicit owner instruction.

## MB-02 — Automatic commits

Every coherent verified change ends in a real commit. Do not ask whether to commit. Commit only after the applicable build/tests pass and the diff has been reviewed for secrets, foreign changes, and protected workstreams.

## MB-03 — Automatic push

After a commit or coherent commit set is verified, run `git push origin master` and confirm that `origin/master` equals the local SHA. Never force-push.

## MB-04 — Automatic CI

Every push must trigger the GitHub Actions workflow. Verify the exact-HEAD run with `gh`; all nine gates must pass: Lint, Unit Normal, Unit F-Droid, Room Migrations, Build Normal, Build F-Droid, Instrumented API 36, UI7 Release Gate, Quality Gate. Never weaken a gate to make a push pass. If `master` lacks a trigger, fix the workflow configuration.

## MB-05 — CI recovery

On failure: inspect logs, identify job and root cause, classify infrastructure versus code, implement the fix, run affected regressions, commit, push, and verify the new run. Do not stop with a red CI. Do not declare completion on a failed run.

## MB-06 — Master is integration, not production release

Distinguish development HEAD, CI-approved HEAD, APK candidate, physically validated candidate, and certified release. Integrating into `master` does not certify production or H20.

## MB-07 — History and data protection

Forbidden: force-push, rewriting published history, destructive reset of `master`, deleting others' work, deleting historical branches without authorization, disabling branch protections, publishing secrets, automatic releases, deleting phone data, or changing external production services. Use authorized mechanisms; never bypass a protection.

## MB-08 — Persistence

Before context compaction record: state file, HEAD, last commit, last push, CI, active task, next obligation. On recovery, read `MASTER_BUNKER_STATE.md`, verify Git, and continue without asking for routine confirmation.

## MB-09 — Single active writer

Before editing, verify whether another agent is modifying `master`. Coordinate through checkpoints and differentiated work units. Never overwrite concurrent changes.

## MB-10 — Authorized operations

Standing authorization for repository reads, audits, implementation, justified refactors, tests, builds, authorized integrations, commits, pushes, CI monitoring, CI fixes, documentation updates, APK candidates, and backlog continuation. Only actions outside scope, destructive operations, unavailable permissions, or external production changes need human intervention.

## Mega Wave integration (owner-authorized 2026-12-08)

`feat/mega-wave-integration` (`50e046ac`), `feat/mega-wave-r28.18-baseline` (`fa1497f4`), PR #35, and the R28.18 snapshot are **authorized for integration into `master`** by explicit owner instruction dated 2026-12-08. Integrate through reviewed commits, verify complete preservation of every legitimate local change, and retire the two Mega Wave branches only after that preservation is demonstrated. Preserve the historical references (APK 990 and backup tags) and never rewrite published history.

## Protected workstreams

Metadata Editor, Artist Enrichment, Michi Intelligence, Kitty AI, UI7/UI8/UI9, Library, Playlists, Media3/local playback, Signal Truth, Michi Control, Home, AirCat, SSE, Room, and persistence. Protect legitimate existing functionality while integrating or correcting other work.

## Required evidence

Every cycle closes with `IMPLEMENT → LOCAL TEST → COMMIT → PUSH → CI → VERIFY`. Documentation must distinguish functional HEAD, build HEAD, APK candidate, automated certification, physical certification, and external blockers.
