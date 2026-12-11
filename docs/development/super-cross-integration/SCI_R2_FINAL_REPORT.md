# SCI-R2 final report

Status: **AUTOMATED GATES GREEN — EXACT-HEAD CI 9/9; TERMINAL CERTIFICATION NOT CLAIMED**

## A. Repository state

- Branch: `fix/sci-r1-unified-playback-authority`
- Baseline: `8d14c26a520e5c9911be817b5f900f4d5d7e0fa7`
- `origin/master`: `425a22074d4e5c550791470930269f0eca379ae5`
- PR: [#37](https://github.com/pitydah/michi-music-mobile/pull/37), draft, open,
  unmerged
- SCI-R2 commits: `4e121d4a` (legacy/typed local admission), `e4250ad3`
  (ReceiverLite and retired-read fences), `126f1b88` (SCI-R2 docs),
  `871d31aa` (legacy media-key API policy matrix).
  SCI-R1 commits `9f617ebb`, `28282f72`, `513d7d8a`, `8d14c26a` remain.
- No new branch, no master push, no force-push, no history rewrite.

## B. Metrics

| Metric | Value |
|---|---:|
| Original shared paths | 17 |
| Post-base shared paths | 19 |
| UI9 repaired delta | 403 |
| UI9 post-base paths | 509 |
| Mega Wave paths | 662 |
| Union at base | 1152 |
| SCI-R2 findings fixed | 8 (`MW-UI9-03..10`) |
| New SCI-R2 tests | 19 |
| Full unit suites | PASS (run 0139, 1530s) |
| Lint | PASS (run 0140) |
| AndroidTest compile | PASS, both flavors |
| Debug assemblies | PASS, Normal and F-Droid (run 0141) |
| KILLCRITIC | 14/14 responsive, 14/14 wiring |
| Instrumented execution | PASS on CI API 36 emulator, Job G 21m28s |
| Physical H20/D5 | not performed |
| Weighted percentage | not reported; 78/92/170 matrix blocked |

## C. KILLCRITIC results

| ID | Original state | Fix | Evidence | State |
|---|---|---|---|---|
| MW-UI9-06 | Legacy API 31/32 key bypassed UI9 authority | Gate joint admission + current recheck bound to external queue authority | 6 gate tests | FIXED / AUTOMATED-TESTED |
| MW-UI9-07 | Boolean admission followed by unconditional Play | Typed admission + post-admission exact revalidation | Revoked-generation test; install/resume tests | FIXED / AUTOMATED-TESTED |
| MW-UI9-08 | Boolean conflated recovery with success; blocked epoch | `Allowed` / `Rejected` / `PlaybackHandled` / `Revoked`; handled confirms installed queue without second Play | 4 handled tests including full submit | FIXED / AUTOMATED-TESTED |
| MW-UI9-09 | Implicit human-origin defaults | Explicit origins and required production callbacks; lease limited to explicit human origins | Origin propagation tests; automatic cannot consume lease | FIXED AT PRODUCTION BOUNDARIES; low-level test defaults disclosed |
| MW-UI9-10 | External MediaSession install/seek left stale recovery context | External interruption callback before install mutation and after admitted seek | 2 external authority tests | FIXED / AUTOMATED-TESTED; CUE semantic matrix pending |
| MW-UI9-03 | Old token deletion superseded newer pending ReceiverLite creation | Delete no longer advances creation claim; exact-token clear | LinkClientTest | FIXED / AUTOMATED-TESTED |
| MW-UI9-04 | Retired client could read queue after authority change | Client/command fence between suspensions and before publication | RemoteCommandAuthorityTest | FIXED / AUTOMATED-TESTED |
| MW-UI9-05 | Incomplete malformed wire matrix | Fail-closed version/index validation; 20 wire tests | UI9VersionedQueueWireTest | FIXED / AUTOMATED-TESTED |

## D. Architecture

One ExoPlayer engine owned by `PlayerController`. `UI9LocalQueueCommit` performs
UI9 identity/vector/catalog checks, non-consuming route preflight, installation,
preparation and typed final admission. `LocalPlayAdmission` removes the false
success/denial ambiguity. `UI9ExternalQueueAuthority` fences external
MediaSession queue edits and now invalidates stale manual-stall context.
`UI9SessionPlayer` and the legacy-key gate share the same authority. CUE and
external replacements use the same queue epoch; physical CUE semantic coverage
remains incomplete.

## E. Historical inventory

Verified: 403 repaired-UI9 delta, 509 post-base UI9, 662 Mega Wave, 17/19 shared,
1152 union, current `871d31aa` delta 1211 (+59 SCI-R1/R2 paths). The historical
78/92 criterion tables are not available; `SCI_ORIGINAL_CRITERIA_TRACEABILITY.md`
is `BLOCKED_EXTERNAL`, not a 170-row claim.

## F. Verification

- Joint targeted run 0138: player gate/admission/install/resume/controller/audio,
  PSM five suites, Link receiver/wire classes — PASS.
- Full units run 0139: player, Data, Link, app Normal, app F-Droid — PASS.
- Lint/AndroidTest run 0140: player, app Normal, app F-Droid, metadata lint,
  AndroidTest compile both flavors — PASS.
- Settings architecture gate PASS; `git diff --check` clean.
- KILLCRITIC 14/14 responsive, 14/14 wiring.
- Legacy media-key policy matrix run 0142 PASS (API 30/31/32/33/36).
- Exact-HEAD PR CI run `48849436343` for `871d31aa`: 9/9 PASS. Job G
  instrumented initially failed on Maven Central HTTP 429 dependency
  resolution (`kotlin-stdlib`, `auto-service`, `dagger`, `protobuf`,
  `atomicfu`, and related UTP resolution); no test assertion ran. A
  `gh run rerun --failed` pass completed Job G in 21m28s and Quality Gate
  in 4s. This is automated emulator evidence, not physical certification.

## G. Original Mega Wave backlog

FMT07, FMT08, FMT10, DIAG04, DIAG05, DIAG07, UI08, USB12, RTP05, RTP06 remain
original-scope backlog, not SCI-R2 integration claims.

## H. Physical certification

Not performed. Required: real Android devices, USB DAC, hotplug/recovery,
Bluetooth AVRCP, H20/D5 hardware. Emulator/API 36 CI is not physical evidence.

## I. Verdicts

| Verdict | Value |
|---|---|
| `STRUCTURAL_INTEGRATION_GO` | GO for the 19 shared paths and verified counts |
| `SEMANTIC_INTEGRATION_GO` | NOT YET (78/92/170 blocked) |
| `LOCAL_PLAYBACK_AUTHORITY_GO` | GO for automated SCI-R2 tests |
| `MEDIASESSION_INTEGRATION_GO` | GO for automated joint admission/external interruption |
| `REMOTE_AUTHORITY_GO` | GO for tested ReceiverLite/remove/wire defects |
| `CROSS_INTEGRATION_AUTOMATED_GO` | GO on exact-HEAD CI `48849436343` 9/9 |
| `SOFTWARE_INTEGRATION_COMPLETE` | FALSE |
| `SCI_INTEGRATION_COMPLETE` | FALSE |
| `PHYSICAL_CERTIFICATION` | PENDING |
| `RELEASE_GO` | NO-GO |

## Next actions

1. Exact-HEAD PR #37 CI for `871d31aa` is verified: run `48849436343` 9/9
   after the documented Maven-429 rerun. Do not merge without owner
   authorization.
2. Obtain the original 78/92 criterion tables and build the 170-row matrix.
3. Complete the 85-scenario adversarial matrix, external-CUE semantics, and
   API 31/32 instrumented execution.
4. Run physical H20/D5 validation. Do not merge PR #37 without owner authorization.
