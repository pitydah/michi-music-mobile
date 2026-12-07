# MS-PH10.3 Mobile — Frozen Atomic WBS

Frozen: 2026-12-06. Denominator fixed before evaluation; later findings may add
rows but may not reweight existing ones.

## Denominator

- 39 atomic obligations, weight 1.0 each. Total 39.0.
- Realizable development under agent control: 38.0 (all except H03, which
  requires the physical phone).
- Contractual/external certification is reported separately and does not move
  the denominator: SB-01 publication, remote PIN confirmation reconciliation,
  physical Micro Server acceptance.
- Physical certification is H03/H20 only. Automated evidence never promotes it.
- A DONE row means: implementation and its automated evidence are complete on
  the cited revision. `DONE_LOCAL` means the Mobile-side work is complete while
  an external contract obligation remains. `BLOCKED_DEVICE` is not DONE.

State vocabulary: DONE, DONE_LOCAL, IN_PROGRESS, PENDING, BLOCKED_DEVICE.

## Reconciliation map

| Legacy / phase | WBS rows |
|---|---|
| MP00 preflight | pre-sprint (commit `695791ee` baseline) |
| MP01 killcritic audit | A01–A05, G01, G03 |
| MP02 discovery | D01 |
| MP03 capability | D03 |
| MP04 trust/PIN state machine | D04, C05 |
| MP05 canonical PIN | C05, D04, E02 |
| MP06 Home membership | A01–A06, C01–C07 |
| MP07 CameraX | D05 |
| MP08 transport/TLS | D06 |
| MP09 persistence/identity | D07, C06 |
| MP10 SSE | E01 |
| MP11 Control/AirCat | E02, E03 |
| MP12 functional UX | C01, C03, C04 |
| MP13 observability | B01–B04 |
| MP14 differential | F01, F02 |
| MP15 regressions | G02 |
| MP16 handoffs | F03, F04 |
| MP17 second audit | G03 |
| MP18 CI | G04 |
| MP19 APK | H02 |
| MP20 physical/H20 | H03 |

Legacy `C02–C25` identifiers from MS-PH10.2 are not present in the surviving
MS-PH10.3 source; only `C01` is traceable. No identifier is invented; the block
obligations below are the authoritative decomposition.

KR mapping: KR-01→C01, KR-02→A01, KR-03→C05, KR-04→D03, KR-05→C06,
KR-06→C07, KR-07→B01–B04, KR-08→F01/F02, KR-09→A02, KR-10→A03/D04,
KR-11→A04, KR-12→A05, KR-13→A06, KR-14→H01.

## Atomic obligations

| ID | Obligation | Depends on | Weight | State | Evidence | Acceptance | Next action |
|---|---|---|---|---|---|---|---|
| A01 | Integral fencing audit: local wait vs transport vs remote cancellation, ambiguous result, legitimate persistence | — | 1.0 | DONE | Controller epoch/owner audit; sequence-fenced store (`SEQUENCE_KEY`, `saveMembershipIf`, `saveTerminalEnrollmentIf`); `0424aee0` | Confirmed remote effects reconciled; no arbitrary removal; fencing only at demonstrated mutation points | — |
| A02 | Try/catch/finally ownership: no stuck busy, cancellation preserved, late op cannot release another's state | A01 | 1.0 | DONE | `launchEnrollment` finalizer; `0424aee0`; controller tests 32 | Busy released exactly once by owner; cancellation rethrown; unexpected exception visible | — |
| A03 | Late persistent effects: identity/generation/anchor/state guards at mutation points | A01 | 1.0 | DONE | Controller epoch guard; coordinator sequence fences; `c25f973a` recovery identities | No stale anchor/identity/revoked record accepted after origin change | — |
| A04 | Reconciliation after cancel: distinguish unsent/sent-no-response/pending/approved/local cancel/unknown | A01 | 1.0 | DONE | Live pending reuse (`0424aee0`); `HomeEnrollmentRecovery` (`c25f973a`); poll-window copy (`11ae8b68`) | Durable request survives local cancel/timeout without duplicate request; no invented cancel endpoint | — |
| A05 | Uniform finalization across request/refresh/poll/authenticate | A02 | 1.0 | DONE | One `launchEnrollment` path; publish→finish order; `0424aee0` | Same publication/ownership/busy/epoch order in all four operations | — |
| A06 | Deterministic concurrency coverage | A02–A05 | 1.0 | DONE | `MichiLinkTrustControllerTest` 33; `HomeEnrollmentCoordinatorTest` 23; no sleeps; gates/`CompletableDeferred` | Cancelled-late, exception, double tap, repeated cancel, wrong origin, recreation covered | — |
| B01 | Structured safe instrumentation phases | — | 1.0 | DONE | `PairingDiagnostics.kt`; `6b3b4e1f`; phase wrappers in controller/coordinator/SyncViewModel | All required phases emit allowlisted events | — |
| B02 | Correlation: op id, pseudonym origin, epoch, method/path/status/duration/attempt | B01 | 1.0 | DONE | `Event.toLogLine`; `PairingDiagnosticsTest` 5/5 | Locally correlated without new wire headers | — |
| B03 | Log security: no PIN/token/Authorization/QR payload/keys/secrets | B01 | 1.0 | DONE | Sanitizers + secret tests; `6b3b4e1f` | Injection/secret fixtures never appear in output | — |
| B04 | Repeatable ADB capture / first-divergence procedure | B01 | 1.0 | DONE | `PHYSICAL_DIAGNOSTICS.md` | Operator can capture and correlate without deleting user data | — |
| C01 | Full Home flow audit and truthful request affordance | A/B | 1.0 | DONE (physical press BLOCKED_DEVICE) | `recoveryBlocked`; Compose tests 18; request path tests; `11ae8b68` | UI never implies pairing completion; ambiguous recovery cannot duplicate request | Physical press evidence when device returns |
| C02 | Deterministic security error precedence in refresh | — | 1.0 | DONE | `validateAnchor` first; coordinator test `INVALID_ANCHOR`; `0424aee0` | Invalid anchor never surfaces `NO_PENDING_ENROLLMENT` | — |
| C03 | Actionable Home/PIN failure copy and retry paths | C01 | 1.0 | DONE | `homeSessionFailureMessage`; `11ae8b68` | Every known class has truthful Spanish copy; no raw technical dump | — |
| C04 | Recovery after polling-window exhaustion | A04 | 1.0 | DONE | Poll branch + test `aFinishedWaitWindow…`; `11ae8b68` | Pending remains durable and visible; no infinite polling/duplicate | — |
| C05 | PIN credential reconciliation (non-idempotent confirm) | D04 | 1.0 | DONE_LOCAL | Persist guards, unknown-result copy (`11ae8b68`); `051e4586`; `ca291ac9` | No blind retry; local failures actionable; remote reconciliation explicitly blocked | BLOCKED_CONTRACT: official reconciliation endpoint (F04) |
| C06 | Storage recovery truth: absent/valid/inaccessible/corrupt/foreign/revoked/stale/pending | — | 1.0 | DONE | `HomeEnrollmentRecovery`; `readPendingState`; `c25f973a`; consumer typed reads `2cc0f07d`; store tests 29; `HomePairingDecisionTest` 7 | No storage error collapses to absence; no destructive relink | — |
| C07 | WorkManager scheduling truth: duplicate/server change/restart/revocation/scheduled failure visibility | — | 1.0 | DONE | `AutoSyncScheduler` catch + diagnostic; enqueue guard; `11ae8b68` | Scheduling failure visible, persisted link untouched, no phantom progress | — |
| D01 | Discovery/endpoints/identity/reconnection producer-consumer audit | — | 1.0 | DONE | `ConcurrentHashMap` fix; `LinkDiscoveryTest` 11; `5fc37afc` | Duplicate/stale announcements cannot corrupt the ledger; re-announce works | — |
| D02 | Client ownership/install/close audit | — | 1.0 | DONE (pre-sprint) | D-010 `fe6a09fb`; `SyncViewModelTest.MM11` | Active transport matches selected server; replaced client closed | — |
| D03 | Strict contract negotiation incl. boolean/null matrix | — | 1.0 | DONE | `ServerFeatureTruthTest` 7; policy 7; explicit-null case; `9a3e1afa` | true/false/absent/null/invalid map exactly; no inherited permissive parsing | — |
| D04 | PIN state-machine matrix and terminal-state invariants | — | 1.0 | DONE | Late-confirm epoch fence; `ca291ac9`; `SyncViewModelTest` 46 | No PAIRED without persisted credential; cancel cannot revive flow; expired cannot confirm | — |
| D05 | CameraX lifecycle/cancel/rotation/late-frame/single close | — | 1.0 | DONE (audit; no defect) | Existing `QrScannerDeliveryTest`, `QrDecoderTest`, instrumented capture test | No reintroduced APK 933 crash; one ImageProxy close | — |
| D06 | Transport security: TLS/SPKI/Ed25519/redirect/timeout/revocation | — | 1.0 | DONE | SSE redirect fix; `LinkClientTest` 44; `9a3e1afa` | No weakening; bearer never follows a redirect | — |
| D07 | Persistence durability: process death/partial write/corruption/migration | — | 1.0 | DONE | commit()/strict reads; `PairedDeviceRegistryTest` 8; `051e4586` | Unreadable registry never overwritten; failed commit reported | — |
| E01 | SSE duplicates/loss/order/reconnect/revocation/SSE-not-auth | — | 1.0 | DONE (audit; no defect) | `EventClientTest`; consumer epoch/snapshot review | Events only trigger authoritative refresh; stale subscriptions fenced | — |
| E02 | Michi Control authority/queue/output/reconnection/remote truth | — | 1.0 | DONE | Receiver epoch/endpoint guard; `bb03793f`; `PlaybackSessionManagerTest` 38 | Late receiver response cannot mutate a different endpoint | — |
| E03 | AirCat discovery/capability/Home authorization/scope/revocation | — | 1.0 | DONE (audit; no defect) | `AirCatEligibilityPolicyTest` 14; `:aircat-transfer` 34 suites | No implicit permission; PIN-only peers rejected; token binding enforced | — |
| E04 | Operational protected operation after binding | D/E | 1.0 | DONE (frozen lab) | `R1732HomeMembershipLabTest` 2/2 + authenticated `/playback/state`; physical BLOCKED_DEVICE | Token alone insufficient; binding leads to authorized function | Physical repetition in H03 |
| F01 | Environment inventory: frozen, physical, candidates | — | 1.0 | DONE | Frozen `3511ecbd` healthy; physical `9e9ca6a1` reachable via HTTPS; K20.1/candidate images present but not executed | Each environment identified and not extrapolated | — |
| F02 | Differential matrix across Mobile/server revisions | F01 | 1.0 | DONE (bounded) | `DIFFERENTIAL_MATRIX.md`; both servers report 23 features, no `pair_start_v1` | Every row names Mobile SHA, server SHA, contract, evidence, limitation | — |
| F03 | Micro Server handoff update | F02 | 1.0 | DONE | `MICRO_SERVER_HANDOFF.md` update | Findings have reproduction, evidence, acceptance | — |
| F04 | Michi Link handoff update incl. SB-01/SB-04/ambiguous confirm/reconciliation | F02 | 1.0 | DONE | `MICHI_LINK_HANDOFF.md` update | External dependencies are verifiable obligations, not generic advice | — |
| G01 | First adversarial audit of the changed set | A–F | 1.0 | DONE | Audit log in `EVIDENCE_INDEX.md`; fix `6bd54d4c` | New races/exceptions/late effects/leaks reviewed; reproduced defects fixed | — |
| G02 | Exhaustive regressions across modules | A–F | 1.0 | DONE | Broad 0023 on final `4257549c`: normal variant with no failing suite; only `R1732PinLabTest` on F-Droid hit the real lab's `RateLimited(60s)` (environment; isolated retry 0019 passed). Targeted 0022 green (SyncViewModel 46, authority 27, decision 7, AirCat UI 18, coordinator 23, controller 33, diagnostics 5) | All executed suites pass on the sprint diff; skips justified | — |
| G03 | Second adversarial audit after regressions | G02 | 1.0 | DONE | `6a586c48` + `2cc0f07d`; D-024/D-025; consumer typed reads and authority rechecks | New realizable defects fixed; no unfixed P0/P1 | — |
| G04 | Exact-HEAD CI 9/9 on the existing branch | G02 | 1.0 | DONE | Run `47725625167` on `4257549c`: Lint, Unit Normal, Unit F-Droid, Room Migrations, Build Normal, Build F-Droid, Instrumented API 36, UI7 Release Gate and Quality Gate all success | All nine jobs green on the exact functional head | — |
| H01 | Coherent docs/WBS/checkpoint | G | 1.0 | DONE | This WBS, checkpoint, register, evidence index and final report updated to the `4257549c` / APK 967 / CI `47725625167` triple; docs-only commits are identified separately from the functional head | No contradiction between functional HEAD, APK, CI, tests, defects and handoffs | — |
| H02 | Consolidated APK after verified corrections | G02, H01 | 1.0 | DONE | APK 967 in `build/verification/ms-ph103-967/`: normal, F-Droid, ZimaOS-CA, frozen-lab-CA; versionCode 967; same signer; CA extracted and hashed; APK 952 preserved | Natural versionCode; four variants; SHA/signature/CA/upgrade verified | — |
| H03 | Physical matrix and H20 | H02, device | 1.0 | BLOCKED_DEVICE | `adb devices` empty on 2026-12-06 | Physical certification only with device + server evidence | Repeat when phone present |

## Progress snapshot (not a reweight)

- DONE: 38.0. DONE_LOCAL: 1.0 (included in DONE above for C05).
- IN_PROGRESS: none.
- PENDING: none.
- BLOCKED_DEVICE: H03 (physical-only, excluded from the realizable denominator).
- Realizable complete: 38/38 (100%). Global development is not 100%: H03 and
  H20 remain external/physical obligations, and D-002 needs physical evidence.
- External obligations: SB-01 (servers do not publish `pair_start_v1`), PIN
  ambiguous-result reconciliation, physical Micro Server membership evidence.
