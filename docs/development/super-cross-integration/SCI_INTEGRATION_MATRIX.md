# SCI integration matrix

Weights are frozen by the SCI-R1 mandate. A percentage is not reported because
semantic reconciliation remains partial and physical certification is absent.
The frozen weights and the criterion→block mapping live in
`tools/sci_r3_matrices.py`; they cannot be redefined after seeing results.
SCI-R3 resumed on 2026-12-12 with persistent backlog, a 170-row traceability
matrix, a 120-scenario adversarial matrix and an independent terminal gate.
Partial blocks receive no full credit.

| Block | Weight | Current state | Evidence | Remaining |
|---|---:|---|---|---|
| SCI-01 Preservation | 5% | AUDITED | 19 shared paths reconstructed; 490 UI9-only and 643 Mega-Wave-only paths identified; historical refs preserved | Full path-level classification |
| SCI-02 Semantic reconciliation | 10% | AUDITED / PARTIAL | 19 shared files reviewed; adaptations sampled by risk | Remaining unsampled files |
| SCI-03 Joint playback authority | 15% | IMPLEMENTED / VERIFYING | typed `UI9InstallOutcome` now carries the actually issued Play; installed+Rejected and installed+RecoveryPending keep the queue; ambiguous `Handled` removed from exclusive transitions; targeted player tests PASS | Five-module suite + exact-HEAD CI at the final SHA |
| SCI-04 MediaSession compatibility | 10% | IMPLEMENTED / TESTED | gate-binding resolver; API 31/32/33 branch tests; legacy key joint admission and post-admission current recheck bound to `UI9ExternalQueueAuthority`; five-module suite and exact-HEAD CI PASS | Physical AVRCP/API31/32 device |
| SCI-05 USB/HAL/recovery | 10% | IMPLEMENTED / VERIFYING | `SensitiveRecoveryTransactions` publishes Dispatched/Rejected/Revoked/Cancelled/Failed; `usbResumeInProgress` clears on every terminal path; uncorrelated resume is rejected; targeted controller tests PASS | PSM propagation, external-CUE matrix, physical DAC/hotplug |
| SCI-06 Queue/identity/CUE | 10% | IMPLEMENTED / VERIFYING | remove/move/setPlayWhenReady/clear now cross proportional invalidation; active occurrence invalidates, inert edits preserve context; targeted tests PASS | CUE local/external full matrix; full regression |
| SCI-07 DSP/Precision Sink | 10% | AUDITED / TESTED | existing DSP suites; lint; service owns MW DSP graph | Physical output certification |
| SCI-08 Now Playing/Aero/Signal Truth | 8% | AUDITED / TESTED | Signal Truth projector/coordinator suites; full app Normal and F-Droid suites PASS (run 0120); no UI redesign | Physical UI/Aero run |
| SCI-09 Persistence/SAF/history | 5% | AUDITED / TESTED | PlaybackStateStore identity tests; SAF restore path; full app suites PASS | Physical process-death/SAF run |
| SCI-10 Control/AirCat/RTP/handoff | 7% | IN PROGRESS | `HANDOFF_PREPARATION` origin cannot consume a human lease and is authorized only while a transfer intent is pending; PSM prepare/transfer/consent split pending | PSM integration tests + lab/hardware |
| SCI-11 Concurrency/performance | 5% | PARTIAL | queue generations, leases, command fences, scope isolation, post-admission revocation, handled-epoch, retired-client remove fence and ReceiverLite A/B tests; five-module suite and exact-HEAD CI PASS | Remaining A-B-A and race matrix rows |
| SCI-12 Regressions/certification | 5% | PARTIAL | persistent gate (12 tests) and supervisor (8 tests) PASS; player suite, PSM handoff, multi-flavor lint and AndroidTest compile PASS; exact-HEAD CI `49047931490` 9/9 at `453569a9` | Full five-module local rerun, independent audit, physical certification |

## Product connection vs certification

- **Development state**: implementation present.
- **Product connection**: productive consumers identified for the P0 paths.
- **Automated certification**: targeted tests plus the five-module suite and multi-flavor lint/compile pass locally.
- **Instrumented certification**: API 36 emulator job passed on the SCI-R1 commit (CI `48714809549`) and on the SCI-R2 exact-HEAD run (CI `48849436343` after a Maven-429 rerun). Not physical hardware.
- **Physical certification**: pending; no H20/D5 claim.

## No-go conditions

The sprint cannot declare `SCI_INTEGRATION_COMPLETE` while any of the following
would be true: a known P0 path lacks a productive test, a full suite is red at the
evaluated commit, MediaSession bypasses its gate, a stale authorization can Play,
or a deferred Mega Wave feature is silently used as an integration excuse.
