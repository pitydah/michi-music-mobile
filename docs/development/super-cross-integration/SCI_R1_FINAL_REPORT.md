# SCI-R1 final report

Status: **AUTOMATED GATES GREEN — NOT COMPLETE (semantic reconciliation and physical certification still partial)**

## A. Repository state

- Worktree: `/tmp/opencode/mb2/merge-wt`
- Branch: `fix/sci-r1-unified-playback-authority`
- Base: `425a22074d4e5c550791470930269f0eca379ae5`
- Commits on branch: `9f617ebb` (playback authority), `28282f72` (SCI docs),
  `513d7d8a` (manual-stall interruption hardening)
- Remote: branch `origin/fix/sci-r1-unified-playback-authority` published;
  `origin/master` unchanged at the base
- Draft PR: [#37](https://github.com/pitydah/michi-music-mobile/pull/37), open,
  not merged
- Exact-HEAD CI for `7937071b`: run
  [`48714809549`](https://github.com/pitydah/michi-music-mobile/actions/runs/48714809549),
  **9/9 jobs PASS**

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
| New targeted tests added | 20 |
| Targeted tests PASS | yes |
| Full suites PASS | yes (run 0120, five modules, exit 0) |
| Lint PASS | yes (runs 0121/0122/0123; F-Droid detector flake rerun) |
| Instrumented PASS | yes, API 36 emulator job (`48714809549`) |
| Exact-HEAD CI PASS | yes, 9/9 for `7937071b` |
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

`SCI-05A` hardening: direct UI9 seek, jump, relative skip, pause, clear, cancel,
insert, mutation and explicit queue replacement paths now invoke the
controller-owned interruption callback before raw engine dispatch, so a direct
UI9 command cannot leave a one-shot manual-stall ticket alive.
`PlayerController.playQueue` and its local CUE projection do the same before
engine work. App CUE replacement through MediaSession is not claimed as fixed;
it remains a disclosed residual in the external queue-authority path. This is
implemented, targeted-tested and covered by the green five-module suite (run
0120); the new exact-head CI remains the closure gate.

## E. Twelve-block matrix

See `SCI_INTEGRATION_MATRIX.md`. The strongest evidence is SCI-03/SCI-04 targeted
tests. SCI-01/02 are audited but not exhaustively line-classified. Physical blocks
remain incomplete.

## F. Verification

Targeted Gradle commands and results are recorded in `SCI_REGRESSION_EVIDENCE.md`.
The five-module unit suite passed after the final explicit-replacement edit
(run 0120, exit 0, `failed_tasks=[]`). Multi-flavor lint and AndroidTest
compilation passed (runs 0121/0122/0123; the first F-Droid lint attempt hit a
nondeterministic `GradleDetector` `ConcurrentModificationException` and passed on
the isolated rerun). The settings architecture gate and `git diff --check` pass.
KILLCRITIC responsive and wiring audits both pass 14/14.
Draft PR #37 exact-head CI run `48700002576` passed 9/9 after a Maven Central
429 retry of the instrumented job. The interruption-hardening head `7937071b`
passed its own exact-HEAD CI run `48714809549` **9/9**: Lint, Unit Normal, Unit
F-Droid, Room, Build Normal, Build F-Droid, Instrumented API 36, UI7 Release Gate
and Quality Gate. This closes the automated gate; semantic reconciliation and
physical certification remain open.

## G. Original Mega Wave backlog

Deferred items are listed separately in `SCI_ORIGINAL_MEGA_WAVE_BACKLOG.md` and are
not claimed as SCI-R1 completion.

## H. Physical certification

Required cases and evidence are in `SCI_PHYSICAL_VALIDATION_PROTOCOL.md`. No
physical H20/D5 certification is claimed.

## I. Verdicts

| Verdict | Value |
|---|---|
| `STRUCTURAL_INTEGRATION_GO` | GO on this branch (single engine, 19 shared paths) |
| `SEMANTIC_INTEGRATION_GO` | not yet (SCI-02 remains partial) |
| `LOCAL_PLAYBACK_AUTHORITY_GO` | GO in automated tests (targeted + five-module suite) |
| `MEDIASESSION_INTEGRATION_GO` | GO in automated tests (unit matrix + compiled instrumentation) |
| `CROSS_INTEGRATION_AUTOMATED_GO` | GO (exact-HEAD CI 9/9, run `48714809549`) |
| `PHYSICAL_CERTIFICATION` | PENDING |
| `RELEASE_GO` | NO-GO |

`SCI_INTEGRATION_COMPLETE = FALSE`: automated integration and exact-HEAD CI are
green, but semantic reconciliation is partial and no physical certification
exists. The flag does not deny the completed automated work.

## Required next actions

1. Finish semantic reconciliation of the unsampled UI9/Mega Wave adaptations
   (SCI-02) and the remaining SCI-11 adversarial matrix cases (stale prepared
   handoff, physical API 31/32 callback, A-B-A route/USB sequences).
2. Run the physical validation protocol on real Android hardware, DAC, USB and
   Bluetooth before any physical or release verdict.
3. Do not merge PR #37 without explicit owner authorization. No release signing
   or H20/D5 certification is claimed.
