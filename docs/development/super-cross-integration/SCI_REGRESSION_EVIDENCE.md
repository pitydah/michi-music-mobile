# SCI regression evidence

## Targeted — GREEN

Gradle wrapper workflow `dffb4ad05de3df1d351520d485b5a819`, worktree
`/tmp/opencode/mb2/merge-wt`.

| Scope | Result |
|---|---|
| `:player:compileDebugKotlin :player:testDebugUnitTest --tests UI9LocalQueueCommitTest` | PASS |
| `:player:testDebugUnitTest --tests MichiMediaLibrarySessionCallbackTest --tests Wave2SessionGateTest` | PASS |
| `:player:testDebugUnitTest --tests Wave2LocalPlayAuthorityTest --tests UI9LocalQueueCommitTest` | PASS |
| `:player:testDebugUnitTest --tests UI9LocalQueueCommitTest --tests UI9ServiceEvidenceTest --tests MichiMediaLibrarySessionCallbackTest --tests Wave2SessionGateTest --tests Wave2LocalPlayAuthorityTest :app:compileNormalDebugKotlin` (run 0112) | PASS |
| `:app:testNormalDebugUnitTest` for the five PSM suites after automatic-origin conversion (run 0113) | PASS |
| `:player:testDebugUnitTest --tests UI9LocalQueueCommitTest` after SCI-05A interruption hook (run 0117) | PASS |
| `:player:testDebugUnitTest --tests UI9LocalQueueCommitTest --tests PlayerControllerTest` after explicit-replacement invalidation (run 0119) | PASS |

## New regression tests

- `UI9LocalQueueCommitTest.deniedQueueMutationAuthorityNeverTouchesTheEngine`
- `UI9LocalQueueCommitTest.lostQueueMutationAuthorityBeforePrepareNeverPreparesOrPlays`
- `UI9LocalQueueCommitTest.deniedInstallAdmissionPreparesButNeverPlays`
- `UI9LocalQueueCommitTest.deniedObservedResumeAdmissionNeverPlays`
- `UI9LocalQueueCommitTest.deniedPreparedResumeAdmissionNeverPlays`
- `Wave2SessionGateTest.directGateIsBound`
- `Wave2SessionGateTest.ui9SessionWrapperDeclaresItsExactGate`
- `Wave2SessionGateTest.unrelatedPlayerIsNotAccepted`
- `Wave2LocalPlayAuthorityTest.nonSensitiveLocalMutationRequiresTheLocalOwnerAndPermittedIntent`
- `Wave2LocalPlayAuthorityTest.sensitiveMutationAcceptsOnlyExplicitHumanOrigins`
- `Wave2LocalPlayAuthorityTest.sensitivePlayLeaseIsReservedForExplicitHumanOrigins`
- `UI9LocalQueueCommitTest.automaticResumeAdmissionReceivesTheAutomaticOrigin`
- `UI9LocalQueueCommitTest.preparedResumeAdmissionReceivesTheSuppliedOrigin`
- `MichiMediaLibrarySessionCallbackTest.wrapped session resolves the declared gate for a legacy media key`
- `MichiMediaLibrarySessionCallbackTest.legacy media key gate is active on API 31`
- `MichiMediaLibrarySessionCallbackTest.API 33 delegates media button events to MediaSession instead of the legacy gate`
- `MichiMediaLibrarySessionCallbackTest.legacy media key API matrix is limited to Android 12 and 12L`
- `UI9LocalQueueCommitTest.directSeekInvalidatesManualStallContextBeforeDispatch`
- `UI9LocalQueueCommitTest.directPauseInvalidatesManualStallContextBeforeDispatch`
- `UI9LocalQueueCommitTest.explicitReplacementInvalidatesManualStallContextBeforeResolution`

## Broad gate — GREEN

The five-module unit suite passed at the final automatic-origin source
(`:player:testDebugUnitTest :data:testDebugUnitTest :michi-link-client:testDebugUnitTest :app:testNormalDebugUnitTest :app:testFdroidDebugUnitTest`, gradle-run run 0114, exit 0, no failed tasks). The same five-module suite passed again after explicit-replacement invalidation (run 0120, exit 0, `failed_tasks=[]`, 1476s).

## Lint / AndroidTest gate — GREEN

- `:player:lintDebug`, `:metadata-fixture:lintDebug` and `:app:lintAnalyzeNormalDebug`: PASS in run 0121. The same run hit a known nondeterministic `GradleDetector` `ConcurrentModificationException` in `:app:lintAnalyzeFdroidDebug`.
- `:app:lintFdroidDebug` rerun alone: PASS (run 0122, exit 0).
- `:app:lintNormalDebug :app:compileFdroidDebugAndroidTestKotlin`: PASS (run 0123, exit 0). `:app:compileNormalDebugAndroidTestKotlin` also completed in run 0121.
- `python3 tools/check_settings_architecture.py`: PASS.
- `git diff --check`: clean.
- KILLCRITIC responsive/wiring audit: `KILLCRITIC_RESPONSIVE=14/14 PASS`, `KILLCRITIC_WIRING=14/14 PASS` after the interruption changes.

## Exact-HEAD CI — GREEN

- PR #37 head `7937071b`: run
  [`48714809549`](https://github.com/pitydah/michi-music-mobile/actions/runs/48714809549)
  passed **9/9** jobs (Lint, Unit Normal, Unit F-Droid, Room, Build Normal,
  Build F-Droid, Instrumented API 36, UI7 Release Gate, Quality Gate). The
  earlier head `28282f72` passed run `48700002576` after an instrumented-job
  Maven-429 retry.

## Not run

- Physical Android/DAC/Bluetooth/CUE tests.
- Remaining semantic reconciliation and adversarial matrix rows listed in the
  final report.

## Evidence rules

- A rejected command must be verified as not reaching the engine.
- A successful engine install is not playback confirmation.
- Tests must reach the audited branch; early exits do not count.
- Emulator results are not physical certification.
