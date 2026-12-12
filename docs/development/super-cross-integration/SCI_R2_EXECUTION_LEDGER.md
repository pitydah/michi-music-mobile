# SCI-R2 execution ledger

Status: **AUTOMATED GATES GREEN — NOT TERMINAL**

## Baseline

- Branch: `fix/sci-r1-unified-playback-authority`
- Baseline commit: `8d14c26a520e5c9911be817b5f900f4d5d7e0fa7`
- SCI-R2 commits: `4e121d4a`, `e4250ad3`, `126f1b88`, `871d31aa`
- `origin/master`: `425a22074d4e5c550791470930269f0eca379ae5`
- PR: #37, draft, open, unmerged
- Worktree: `/tmp/opencode/mb2/merge-wt`
- Preserved: SCI-R1 commits `9f617ebb`, `28282f72`, `513d7d8a`, `8d14c26a`

## Confirmed findings and implementation

| ID | Finding | Implementation | Evidence |
|---|---|---|---|
| MW-UI9-06 | API 31/32 legacy media keys could start recovery/manual stall without UI9 queue authority | Gate exposes `legacyPlayAdmission` and `legacyPlayCurrent`; service binds both to `UI9ExternalQueueAuthority.admitExplicitPlay`/`mayPlay`; denial consumes the event before recovery | `Wave2MediaSessionPlayGatePlayerTest` 6 tests; joint admission uses the real authority |
| MW-UI9-07 | Boolean admission followed by unconditional `play()` was not atomic | `LocalPlayAdmission`; post-admission exact revalidation before the single Play in install, observed resume and prepared resume | `admissionThatRevokesTheGenerationCannotPlay`; gate current recheck |
| MW-UI9-08 | Boolean admission conflated rejection, recovery pending and another owner of Play | Typed `Allowed` / `Rejected` / `PlaybackHandled` / `Revoked`; `PlaybackHandled` returns installed success without a second Play and lets the replacement epoch complete | `handledInstallAdmissionDoesNotIssueASecondPlay`, `handledObservedResumeAdmissionDoesNotIssueSecondPlay`, `handledPreparedResumeAdmissionDoesNotIssueSecondPlay`, `handledSubmitConfirmsTheReplacementWithoutPermanentBlock` |
| MW-UI9-09 | Implicit human-origin defaults on production boundaries | `UI9LocalQueueCommit` requires preflight/admission/interruption; `AudioController.resumeObserved`, prepared/observed resume and transport require explicit origin; production call sites pass `IN_APP_UI_BUTTON` or `AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK` | Automatic admission/origin tests; compile of production call sites |
| MW-UI9-10 | External MediaSession replacements/seeks bypassed manual-stall invalidation | `UI9ExternalQueueAuthority` accepts `onInterruption` and calls it before install mutation and after admitted external seek; `MichiMediaLibrarySessionCallback` passes the service-owned invalidation | `verifiedExternalInstallInvalidatesManualStallBeforeEngineMutation`, `admittedExternalSeekInvalidatesManualStall` |
| MW-UI9-03 | Old ReceiverLite deletion advanced the creation claim and invalidated a newer pending creation | Delete no longer advances the claim; exact-token deletion only clears its own token | `deletingAnOldTokenDoesNotSupersedeANewerPendingCreation` |
| MW-UI9-04 | Legacy remove could spend a second request after authority changed between `getPlaybackState` and `getQueue` | Client/command fence inserted between the two suspensions and before Main publication | `remotePlayback_removeFromQueue_neverReadsAQueueFromARetiredClient` |
| MW-UI9-05 | Incomplete malformed wire matrix | Present malformed `queue_version` and non-integer `current_index` fail closed; negative/out-of-range index produces no revision but preserves display ids | 20 `UI9VersionedQueueWireTest` tests |

## Files changed in SCI-R2

- Player main: `LocalPlayAdmission.kt`, `Wave2MediaSessionPlayGatePlayer.kt`, `MichiPlaybackService.kt`, `MichiMediaLibrarySessionCallback.kt`, `PlayerController.kt`, `UI9LocalQueueCommit.kt`, `UI9PreparedHandoff.kt`, `UI9ObservedResume.kt`, `UI9ExternalQueueAuthority.kt`, `AudioController.kt`
- Player tests: `Wave2MediaSessionPlayGatePlayerTest.kt`, `UI9LocalQueueCommitTest.kt`, `UI9ExternalQueueAuthorityTest.kt`, `UI9ServiceEvidenceTest.kt`
- App: `PlaybackSessionManager.kt`, `RemoteCommandAuthorityTest.kt`
- Michi Link: `LinkClient.kt`, `LinkClientTest.kt`, `UI9VersionedQueueWireTest.kt`

## Verification log

| Scope | Command | Result |
|---|---|---|
| Compile | `:player:compileDebugKotlin :player:compileDebugUnitTestKotlin :app:compileNormalDebugKotlin` (0129) | PASS |
| Joint target | player gate/admission/install/resume/controller/audio + PSM five suites + Link receiver/wire classes (0138) | PASS |
| Full units | `:player:testDebugUnitTest :data:testDebugUnitTest :michi-link-client:testDebugUnitTest :app:testNormalDebugUnitTest :app:testFdroidDebugUnitTest` (0139) | PASS, 1530s |
| Lint / AndroidTest | player + app Normal + app F-Droid + metadata lint; AndroidTest compile both flavors (0140) | PASS, 148s |
| Assemble | `:app:assembleNormalDebug :app:assembleFdroidDebug` (0141) | PASS, 20s |
| Settings gate | `python3 tools/check_settings_architecture.py` | PASS |
| KILLCRITIC | `/tmp/opencode/mb2/kc.sh` | 14/14 responsive, 14/14 wiring |
| Legacy key policy | `Wave2LegacyMediaKeyGateTest` (0142) | PASS, API 30/31/32/33/36 matrix |
| Diff hygiene | `git diff --check` | clean |
| Exact-HEAD CI | PR #37 run `48849436343` for `871d31aa` | PASS 9/9 after documented Maven-429 rerun; Job G 21m28s |

New tests added in SCI-R2: 19 (11 in tracked test files, 6 in
`Wave2MediaSessionPlayGatePlayerTest`, and 2 in `Wave2LegacyMediaKeyGateTest`).
The policy matrix in run 0142 covers API 30/31/32/33/36 and fail-closed malformed
legacy keys.

## Not closed by this ledger

The mandate's historical reconciliation, UI9 78-criterion matrix, Mega Wave
92-criterion matrix, 170-row traceability, complete 85-scenario adversarial
matrix and physical H20/D5 validation are not completed. External Google Docs
were not available as a source. The software defects above are fixed and
automated-tested; that does not authorize `SCI_INTEGRATION_COMPLETE` or release.
