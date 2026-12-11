# SCI-R1 final report

Status: **IN PROGRESS — NOT COMPLETE**

## A. Repository state

- Worktree: `/tmp/opencode/mb2/merge-wt`
- Branch: `fix/sci-r1-unified-playback-authority`
- Base: `425a22074d4e5c550791470930269f0eca379ae5`
- Commits on branch at report creation: none (changes uncommitted)
- Remote: `origin/master` unchanged at the base
- Draft PR: not created

## B. Metrics

Weights are frozen (see `SCI_INTEGRATION_MATRIX.md`). A weighted percentage is
not reported because broad regression and exact-HEAD CI are incomplete.

| Metric | Value |
|---|---:|
| Shared paths audited | 19 |
| UI9-only changed paths reconstructed | 490 |
| Mega Wave-only changed paths reconstructed | 643 |
| Confirmed P0 defects addressed | 2 |
| Re-audited residual hypotheses | 3 |
| New targeted tests added | 17 |
| Targeted tests PASS | yes |
| Full suites PASS | yes (five-module run 0114) |
| Lint PASS | yes (run 0115) |
| Instrumented PASS | compile PASS; execution pending CI |
| Physical certification | not performed |

## C. KILLCRITIC table

| ID | Finding | Resolution | State |
|---|---|---|---|
| MW-UI9-01 | Local UI9 engine Play bypassed Mega Wave authority | Preflight mutation + final admission; denied tests | FIXED / TESTED |
| MW-UI9-02 | Session wrapper broke legacy media-key gate cast | Declared binding + resolver; API matrix tests | FIXED / TESTED |
| MW-UI9-02b | Error-skip `serviceAlive` compared the wrong player | Compare `UI9SessionPlayer` | FIXED / TESTED |
| MW-UI9-01b | Automatic resume could claim in-app gesture | Explicit/automatic propagation; automatic resume cannot consume the human lease | FIXED / TESTED |
| MW-UI9-03 | ReceiverLite stale-token deletion | MB4-R4 exact-token contract | CLOSED |
| MW-UI9-04 | Authority changes during remote suspension | MB4-R4 client/command fences | CLOSED |
| MW-UI9-05 | Malformed modern wire fields treated as legacy | MB4-R4 typed rejection | CLOSED |

## D. Unified authority

`PlayerController` owns the engine and the Mega Wave authority. `UI9LocalQueueCommit`
performs UI9 identity/vector/catalog checks and asks the controller for a
non-consuming mutation preflight before replacing the queue, then for the final
Play admission. `UI9SessionPlayer` fences external MediaSession queue edits and
declares its exact gate; `Wave2MediaSessionPlayGatePlayer` classifies origin and
owns USB/manual-stall recovery. No second player exists.

Known residual follow-up: direct UI9 seek/jump operations do not pass through the
MediaSession gate hooks that invalidate controller-owned manual-stall context.
Pause/stop/clear invalidations were audited; the seek/jump case is recorded as
`SCI-05A` and is not claimed fixed.

## E. Twelve-block matrix

See `SCI_INTEGRATION_MATRIX.md`. The strongest evidence is SCI-03/SCI-04 targeted
tests. SCI-01/02 are audited but not exhaustively line-classified. Physical blocks
remain incomplete.

## F. Verification

Targeted Gradle commands and results are recorded in `SCI_REGRESSION_EVIDENCE.md`.
No exact-HEAD CI run exists for this branch yet.

## G. Original Mega Wave backlog

Deferred items are listed separately in `SCI_ORIGINAL_MEGA_WAVE_BACKLOG.md` and are
not claimed as SCI-R1 completion.

## H. Physical certification

Required cases and evidence are in `SCI_PHYSICAL_VALIDATION_PROTOCOL.md`. No
physical H20/D5 certification is claimed.

## I. Verdicts

| Verdict | Value |
|---|---|
| `STRUCTURAL_INTEGRATION_GO` | not yet evaluated on a committed tree |
| `SEMANTIC_INTEGRATION_GO` | not yet |
| `LOCAL_PLAYBACK_AUTHORITY_GO` | targeted GO, broad pending |
| `MEDIASESSION_INTEGRATION_GO` | targeted GO, broad pending |
| `CROSS_INTEGRATION_AUTOMATED_GO` | pending full suites/CI |
| `PHYSICAL_CERTIFICATION` | PENDING |
| `RELEASE_GO` | NO-GO |

`SCI_INTEGRATION_COMPLETE = FALSE`.

## Required next actions

1. Complete the five-module unit suite and fix any regression.
2. Run player/app Normal/app F-Droid lint and AndroidTest compile.
3. Add the remaining adversarial matrix cases (authority change between preflight
   and Play, stale prepared handoff, API 31/32 callback on instrumented hardware).
4. Commit by coherent blocks and run exact-HEAD CI on the branch.
5. Only after those gates, reassess this report. Do not merge without explicit
   owner authorization.
