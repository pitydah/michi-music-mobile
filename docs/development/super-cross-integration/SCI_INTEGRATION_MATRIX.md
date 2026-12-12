# SCI integration matrix

Weights are frozen by the SCI-R1 mandate. A percentage is not reported because
semantic reconciliation remains partial and physical certification is absent.
SCI-R2 automated unit, lint, AndroidTest-compile and exact-HEAD CI gates are
green at `871d31aa` (run `48849436343` 9/9 after a documented Maven-429
infrastructure rerun). Partial
blocks receive no full credit.

| Block | Weight | Current state | Evidence | Remaining |
|---|---:|---|---|---|
| SCI-01 Preservation | 5% | AUDITED | 19 shared paths reconstructed; 490 UI9-only and 643 Mega-Wave-only paths identified; historical refs preserved | Full path-level classification |
| SCI-02 Semantic reconciliation | 10% | AUDITED / PARTIAL | 19 shared files reviewed; adaptations sampled by risk | Remaining unsampled files |
| SCI-03 Joint playback authority | 15% | IMPLEMENTED / TESTED | preflight + final admission; typed `Allowed/Rejected/PlaybackHandled/Revoked`; post-admission revalidation; `PlaybackHandled` keeps exact queue installed and unblocks the replacement epoch; five-module suite and exact-HEAD CI PASS | Physical run |
| SCI-04 MediaSession compatibility | 10% | IMPLEMENTED / TESTED | gate-binding resolver; API 31/32/33 branch tests; legacy key joint admission and post-admission current recheck bound to `UI9ExternalQueueAuthority`; five-module suite and exact-HEAD CI PASS | Physical AVRCP/API31/32 device |
| SCI-05 USB/HAL/recovery | 10% | AUDITED / PARTIAL | explicit/automatic origin separation; direct UI9 seek/jump/pause/clear/cancel/insert/replacement invalidate manual-stall context; external MediaSession installs and admitted seeks now invalidate through the service callback; five-module suite and exact-HEAD CI PASS | External-CUE semantic matrix; physical DAC/hotplug |
| SCI-06 Queue/identity/CUE | 10% | AUDITED / TESTED | CUE queue mutation and receipt tests; UI9 identity suites | Full regression |
| SCI-07 DSP/Precision Sink | 10% | AUDITED / TESTED | existing DSP suites; lint; service owns MW DSP graph | Physical output certification |
| SCI-08 Now Playing/Aero/Signal Truth | 8% | AUDITED / TESTED | Signal Truth projector/coordinator suites; full app Normal and F-Droid suites PASS (run 0120); no UI redesign | Physical UI/Aero run |
| SCI-09 Persistence/SAF/history | 5% | AUDITED / TESTED | PlaybackStateStore identity tests; SAF restore path; full app suites PASS | Physical process-death/SAF run |
| SCI-10 Control/AirCat/RTP/handoff | 7% | AUDITED / TESTED | MB4-R4 remote authority and handoff suites; full app suites PASS | Lab/hardware |
| SCI-11 Concurrency/performance | 5% | PARTIAL | queue generations, leases, command fences, scope isolation, post-admission revocation, handled-epoch, retired-client remove fence and ReceiverLite A/B tests; five-module suite and exact-HEAD CI PASS | Remaining A-B-A and race matrix rows |
| SCI-12 Regressions/certification | 5% | PARTIAL | five-module suite run 0139, multi-flavor lint run 0140, AndroidTest compile, both debug assemblies, settings gate and KILLCRITIC PASS locally; exact-HEAD CI `48849436343` 9/9 PASS | Physical certification |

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
