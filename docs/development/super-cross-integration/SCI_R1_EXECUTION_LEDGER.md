# SCI-R1 execution ledger

## Baseline

- Worktree: `/tmp/opencode/mb2/merge-wt`
- Branch: `fix/sci-r1-unified-playback-authority`
- Base commit: `425a22074d4e5c550791470930269f0eca379ae5`
- Published APK preserved: versionCode 1052 at `apk-a9cf5b57`
- Gradle wrapped workflow: `dffb4ad05de3df1d351520d485b5a819`

## Confirmed defects and actions

| ID | Defect | Action | State |
|---|---|---|---|
| MW-UI9-01 | UI9 local commits called raw engine Play without Mega Wave admission | `UI9LocalQueueCommit` injects non-consuming mutation preflight and final Play admission | IMPLEMENTED / TESTED |
| MW-UI9-02 | Legacy media-key path cast session player directly to the gate | Declared `Wave2SessionPlayerBinding`; `wave2SessionGate()` resolves direct or wrapped gate | IMPLEMENTED / TESTED |
| MW-UI9-02b | Error-skip fence compared the session player to the inner gate | Compare `mediaLibrarySession.player === sessionQueuePlayer` | IMPLEMENTED / TESTED |
| MW-UI9-01b | Automatic receiver resume could claim an in-app human gesture | Explicit `PlayCommandOrigin` propagated through transport/controller; PSM endpoint/receiver/handoff/format resumes use `resumeAutomatically()`; prepared handoff is automatic; sensitive lease accepts only explicit human origins | IMPLEMENTED / TESTED |
| MW-UI9-03 | ReceiverLite delete without exact token could clear a newer session | Exact-token deletion; private token setter; structured `ReceiverSessionTokenRequired` | ALREADY CLOSED IN MB4-R4 / RE-AUDITED |
| MW-UI9-04 | Authority may change across remote suspensions | Pre-dispatch and post-suspension client/command fences in legacy Play Now/Repeat/Remove/Seek | ALREADY CLOSED IN MB4-R4 / RE-AUDITED |
| MW-UI9-05 | Malformed modern wire fields could look legacy | Typed rejection of malformed `queue_version` / `current_index`; no manufactured zero | ALREADY CLOSED IN MB4-R4 / RE-AUDITED |
| SCI-05A (new) | Direct UI9 seek/jump bypass the MediaSession gate hooks that invalidate controller-owned manual-stall context | `UI9LocalQueueCommit` now calls `onInterruption` before direct seek, jump, relative skip, pause, clear, cancel, insert, mutation and explicit replacement dispatch; `PlayerController.playQueue` and its local CUE projection invalidate before engine work; production service injects `controller::invalidateManualStallTicket`; three regression tests | IMPLEMENTED / TESTED; broad suite run 0120 PASS; exact-HEAD CI `48714809549` PASS 9/9; app CUE replacement through MediaSession remains a disclosed residual |

## Files changed in this sprint

- `player/src/main/java/org/michimusic/player/PlayerController.kt`
- `player/src/main/java/org/michimusic/player/UI9LocalQueueCommit.kt`
- `player/src/main/java/org/michimusic/player/UI9ObservedResume.kt`
- `player/src/main/java/org/michimusic/player/UI9PreparedHandoff.kt`
- `player/src/main/java/org/michimusic/player/UI9SessionPlayer.kt`
- `player/src/main/java/org/michimusic/player/Wave2MediaSessionPlayGatePlayer.kt`
- `player/src/main/java/org/michimusic/player/Wave2LocalPlayAuthority.kt`
- `player/src/main/java/org/michimusic/player/MichiMediaLibrarySessionCallback.kt`
- `player/src/main/java/org/michimusic/player/MichiPlaybackService.kt`
- `player/src/main/java/org/michimusic/player/AudioController.kt`
- Player tests: `UI9LocalQueueCommitTest`, `Wave2SessionGateTest`,
  `Wave2LocalPlayAuthorityTest`, `MichiMediaLibrarySessionCallbackTest`

## Verification log

| Run | Command / scope | Result |
|---|---|---|
| targeted | `:player:compileDebugKotlin :player:testDebugUnitTest --tests UI9LocalQueueCommitTest` | PASS |
| targeted | `:player:testDebugUnitTest --tests MichiMediaLibrarySessionCallbackTest --tests Wave2SessionGateTest` | PASS |
| targeted | `:player:testDebugUnitTest --tests Wave2LocalPlayAuthorityTest --tests UI9LocalQueueCommitTest` | PASS |
| targeted | player admission/origin/gate/API tests + `:app:compileNormalDebugKotlin` (run 0112) | PASS |
| targeted | five PSM suites after automatic-origin conversion (run 0113) | PASS |
| broad | full five-module unit suite before automatic-origin conversion (run 0111) | PASS |
| broad | full five-module unit suite at final automatic-origin source (run 0114) | PASS |
| targeted | `:player:testDebugUnitTest --tests UI9LocalQueueCommitTest` after SCI-05A hook (run 0117) | PASS |
| targeted | `:player:testDebugUnitTest --tests UI9LocalQueueCommitTest --tests PlayerControllerTest` after explicit-replacement invalidation (run 0119) | PASS |
| broad | five-module suite before explicit-replacement edit (run 0118) | PASS |
| broad | five-module suite after explicit-replacement edit (run 0120) | PASS |
| lint | player + app Normal + metadata-fixture + F-Droid detector rerun (runs 0121/0122/0123) | PASS |
| AndroidTest compile | Normal + F-Droid (runs 0121/0123) | PASS |
| settings gate | `tools/check_settings_architecture.py` | PASS |
| exact-HEAD CI | PR #37 run `48700002576` for `28282f72` (after Maven-429 rerun) | PASS 9/9 |
| exact-HEAD CI | PR #37 run `48714809549` for `7937071b` (all nine jobs) | PASS 9/9 |

## Residual risks

- API 36 cannot run under the installed Robolectric SDK set. The API branch is
  tested as a pure matrix (`31/32` handled, `33/35/36` delegated); CI runs
  instrumented tests on an API 36 emulator but that is not physical hardware.
- Local mutation preflight is intentionally non-consuming. A concurrent route
  change after preflight is caught by the post-mutation, pre-prepare preflight,
  the final Play admission and UI9 `current()` checks.
- No physical H20/D5 certification exists.

## Next executable action

Complete the broad unit suite, lint, AndroidTest compile and adversarial
regressions, then commit the branch and open a draft PR only if authorized.
