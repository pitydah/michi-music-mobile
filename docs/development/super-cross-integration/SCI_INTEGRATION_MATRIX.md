# SCI integration matrix

Weights are frozen by the SCI-R1 mandate. A percentage is not reported because
the full regression and exact-HEAD CI gates are not yet complete. Partial blocks
receive no full credit.

| Block | Weight | Current state | Evidence | Remaining |
|---|---:|---|---|---|
| SCI-01 Preservation | 5% | AUDITED | 19 shared paths reconstructed; 490 UI9-only and 643 Mega-Wave-only paths identified; historical refs preserved | Full path-level classification |
| SCI-02 Semantic reconciliation | 10% | AUDITED / PARTIAL | 19 shared files reviewed; adaptations sampled by risk | Remaining unsampled files |
| SCI-03 Joint playback authority | 15% | IMPLEMENTED / TESTED | preflight + final admission; denied-mutation and denied-play tests | Full suites; adversarial authority-change matrix |
| SCI-04 MediaSession compatibility | 10% | IMPLEMENTED / TESTED | gate-binding unit tests; API 31/32/33/36 branch tests; wrapper callback test | Physical AVRCP |
| SCI-05 USB/HAL/recovery | 10% | AUDITED / PARTIAL | existing policy tests; origin propagation; pause/recovery invalidations audited | Direct UI9 seek/jump stall-ticket invalidation follow-up; device DAC/hotplug tests |
| SCI-06 Queue/identity/CUE | 10% | AUDITED / TESTED | CUE queue mutation and receipt tests; UI9 identity suites | Full regression |
| SCI-07 DSP/Precision Sink | 10% | AUDITED / TESTED | existing DSP suites; lint; service owns MW DSP graph | Physical output certification |
| SCI-08 Now Playing/Aero/Signal Truth | 8% | AUDITED | Signal Truth projector/coordinator suites; no UI redesign | Full UI suites |
| SCI-09 Persistence/SAF/history | 5% | AUDITED / TESTED | PlaybackStateStore identity tests; SAF restore path | Full regression |
| SCI-10 Control/AirCat/RTP/handoff | 7% | AUDITED / TESTED | MB4-R4 remote authority and handoff suites | Lab/hardware |
| SCI-11 Concurrency/performance | 5% | PARTIAL | queue generations, leases, command fences, scope isolation | Adversarial A-B-A and race matrix |
| SCI-12 Regressions/certification | 5% | PARTIAL | targeted tests green; full suite in progress at ledger creation | Full suites, lint, AndroidTest, CI |

## Product connection vs certification

- **Development state**: implementation present.
- **Product connection**: productive consumers identified for the P0 paths.
- **Automated certification**: targeted tests only at matrix creation.
- **Instrumented certification**: pending.
- **Physical certification**: pending; no H20/D5 claim.

## No-go conditions

The sprint cannot declare `SCI_INTEGRATION_COMPLETE` while any of the following
would be true: a known P0 path lacks a productive test, a full suite is red at the
evaluated commit, MediaSession bypasses its gate, a stale authorization can Play,
or a deferred Mega Wave feature is silently used as an integration excuse.
