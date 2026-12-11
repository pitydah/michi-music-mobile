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

## Broad gate — GREEN

The five-module unit suite passed at the final automatic-origin source
(`:player:testDebugUnitTest :data:testDebugUnitTest :michi-link-client:testDebugUnitTest :app:testNormalDebugUnitTest :app:testFdroidDebugUnitTest`, gradle-run run 0114, exit 0, no failed tasks).

## Not run

- Multi-flavor lint at final source: PASS (run 0115).
- AndroidTest compilation at final source: PASS (run 0115).
- Exact-HEAD CI.
- Physical Android/DAC/Bluetooth/CUE tests.

## Evidence rules

- A rejected command must be verified as not reaching the engine.
- A successful engine install is not playback confirmation.
- Tests must reach the audited branch; early exits do not count.
- Emulator results are not physical certification.
