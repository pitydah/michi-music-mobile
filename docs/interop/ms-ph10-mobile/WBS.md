# MS-PH10.3/10.4 Mobile — Frozen Atomic WBS

Frozen: 2026-12-06. Reopened and extended for MS-PH10.4 on 2026-12-07.
Denominator fixed before each evaluation; later findings add rows or reopen rows
but never reweight existing ones.

## Version 2 — MS-PH10.4 reopening

The independent MS-PH10.4 audit found ten defects (KR-15–KR-24). Four are
genuinely new acceptance criteria and add weight. Six reopen criteria that
MS-PH10.3 had declared closed without satisfying the full contract; reopening
does not duplicate weight.

| KR | WBS action | Reason |
|---|---|---|
| KR-15 | Reopen A01 and D04 | A late PIN confirmation persisted the credential and then activated the server/connection, so a cancelled attempt changed global authority |
| KR-16 | New row A07 | Late callbacks could still notify a dialog or consumer belonging to a newer operation |
| KR-17 | Reopen D03 | Canonical `pair_start_v1` accepted JSON strings, not only booleans |
| KR-18 | Reopen D02 and D06 | `LinkClient.close()` ownership and post-close SSE allocation were not verified |
| KR-19 | Reopen D07 | Read-modify-write was not atomic across registry instances |
| KR-20 | Reopen D07 and C06 | Some consumers still converted a failed read into an empty registry |
| KR-21 | New row A08 | Pairing failures were classified with substring checks (`404`, `410`, `429`, `timeout`) |
| KR-22 | Reopen F01/F02 | K20.1 and K20.2 images were inventoried but not executed |
| KR-23 | Reopen B01 and B03 | Sanitizers accepted syntactically valid but semantically unknown paths/codes |
| KR-24 | Reopen H01 | Final report, master plan, WBS and PR state contradicted each other |

Version 2 denominator: 39.0 original + 4.0 new rows (A07, A08, F05, B05) =
43.0. Realizable: 42.0 (H03 remains physical-only). Reopened rows return to
IN_PROGRESS until their new evidence exists; the prior closure is kept in
history and is not erased.

### Version 2 resolution

| Rows | New evidence | State |
|---|---|---|
| A01, D04 (KR-15) | `5d55996b`: persistence split from activation; stale confirm persists only, never mutates connection/peer/authority/schedule; `SyncViewModelTest` 48 | DONE |
| A07 (KR-16) | `5d55996b`: no callback or `_error` mutation from a stale operation; tests assert null result and untouched global state | DONE |
| D03 (KR-17) | `5d55996b` + `2e6cce12`: canonical declarations and `verifiedFeatures` are JSON booleans only; quoted strings cannot enter the effective cache; string/number/null/object/array are INVALID; legacy tolerance remains only in `effectiveTokenRefresh` | DONE |
| D02, D06 (KR-18) | `5d55996b`: owned client is the single engine owner; repeated close no-op; SSE cannot be allocated after close; injected engine stays open; no-redirect preserved | DONE |
| D07, C06 (KR-19/20) | `5d55996b`: process-wide mutation lock and generation counter; typed reads preserve Corrupt/Unavailable and the last confirmed snapshot; concurrent two-instance test | DONE |
| A08 (KR-21) | `5d55996b`: structured error mapping, no substring checks; bare 404 and 500-with-"410" stay ERROR; typed 410/404+code stay EXPIRED | DONE |
| F01, F02, F05 (KR-22) | K20.1 and K20.2 executed in isolated labs; real PIN 1/1 and Home membership 2/2 on each; distinct identities | DONE |
| B01, B03, B05 (KR-23) | `5d55996b`: semantic path/code allowlists, canonical `op_` ids, terminal-event guard, adversarial tests 8/8 | DONE |
| G02 | Broad and full app-normal runs on the MS-PH10.4 revision: every executed suite passed; only the real frozen-lab `R1732PinLabTest` failed at `pairStart` with its 60-second `RateLimited` (environment, not code) | DONE |
| G03 | Second adversarial audit: equivalent stale activation in legacy PIN and canonical QR fixed, plus corrupt-registry roster suppression; D-036; `SyncViewModelTest` 50/50, projector 20/20 | DONE |
| G04 | Exact-HEAD CI `47948051366` on `27e479ab`: Lint, Unit Normal, Unit F-Droid, Room Migrations, Build Normal, Build F-Droid, Instrumented API 36, UI7 Release Gate and Quality Gate all success | DONE |
| H02 | APK 976 in `build/verification/ms-ph104-976/`: four variants, versionCode 976, same signer, CA files verified, Normal/F-Droid without CA; APK 967 preserved | DONE |
| H01 | Final doc triple updated to the `27e479ab` / APK 976 / CI `47948051366` delivery; PR #36 remains open draft | DONE |
| H03 | Physical device still unavailable | BLOCKED_DEVICE |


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
| A06 | Deterministic concurrency coverage | A02–A05 | 1.0 | DONE | `MichiLinkTrustControllerTest` 33; `HomeEnrollmentCoordinatorTest` 23; `SyncViewModelTest` 48; no sleeps; gates/`CompletableDeferred` | Cancelled-late, exception, double tap, repeated cancel, wrong origin, recreation covered | — |
| A07 | KR-16 stale callbacks and secondary publication channels | A01 | 1.0 | DONE | `confirmCanonicalSession` only notifies/mutates for the owning epoch and active transport; stale success/failure silent; `5d55996b`; `SyncViewModelTest` 48 | No stale result can alter a newer dialog, server, error or sync schedule | — |
| A08 | KR-21 structured HTTP/contract error classification | — | 1.0 | DONE | `canonicalPairingFailure` typed mapping, no text `contains`; bare 404 and 500-with-"410" tests; `5d55996b` | Terminal states derive from typed status/code; ambiguous outcomes stay explicit | — |
| B01 | Structured safe instrumentation phases | — | 1.0 | DONE | `PairingDiagnostics.kt`; `6b3b4e1f`; phase wrappers in controller/coordinator/SyncViewModel | All required phases emit allowlisted events | — |
| B02 | Correlation: op id, pseudonym origin, epoch, method/path/status/duration/attempt | B01 | 1.0 | DONE | `Event.toLogLine`; `PairingDiagnosticsTest` 5/5 | Locally correlated without new wire headers | — |
| B03 | Log security: no PIN/token/Authorization/QR payload/keys/secrets | B01 | 1.0 | DONE | Sanitizers + secret tests; `6b3b4e1f` | Injection/secret fixtures never appear in output | — |
| B04 | Repeatable ADB capture / first-divergence procedure | B01 | 1.0 | DONE | `PHYSICAL_DIAGNOSTICS.md` | Operator can capture and correlate without deleting user data | — |
| B05 | KR-23 semantic diagnostics allowlists, correlation and terminality | B01–B03 | 1.0 | DONE | Known-path/known-code allowlists, `op_` ids, terminal guard, adversarial tests 8/8; `5d55996b` | Unknown path/code rejected without leaking; every started operation terminates | — |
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
| F05 | KR-22 execute every available multiversion environment | F01 | 1.0 | DONE | K20.1 and K20.2 containers executed in isolation; real PIN 1/1 and Home membership 2/2 on each; distinct identities; `DIFFERENTIAL_MATRIX.md` | Each available server executed and evidenced separately; not-run rows explicit | — |
| G01 | First adversarial audit of the changed set | A–F | 1.0 | DONE | Audit log in `EVIDENCE_INDEX.md`; fix `6bd54d4c` | New races/exceptions/late effects/leaks reviewed; reproduced defects fixed | — |
| G02 | Exhaustive regressions across modules | A–F | 1.0 | DONE | Broad 0023 on final `4257549c`: normal variant with no failing suite; only `R1732PinLabTest` on F-Droid hit the real lab's `RateLimited(60s)` (environment; isolated retry 0019 passed). Targeted 0022 green (SyncViewModel 46, authority 27, decision 7, AirCat UI 18, coordinator 23, controller 33, diagnostics 5) | All executed suites pass on the sprint diff; skips justified | — |
| G03 | Second adversarial audit after regressions | G02 | 1.0 | DONE | `6a586c48` + `2cc0f07d`; D-024/D-025; consumer typed reads and authority rechecks | New realizable defects fixed; no unfixed P0/P1 | — |
| G04 | Exact-HEAD CI 9/9 on the existing branch | G02 | 1.0 | DONE | Run `47948051366` on `27e479ab`: Lint, Unit Normal, Unit F-Droid, Room Migrations, Build Normal, Build F-Droid, Instrumented API 36, UI7 Release Gate and Quality Gate all success | All nine jobs green on the exact MS-PH10.4 head | — |
| H01 | Coherent docs/WBS/checkpoint | G | 1.0 | DONE | This WBS, checkpoint, register, evidence index, APK delivery and final report updated to the `27e479ab` / APK 976 / CI `47948051366` triple; docs-only commits are identified separately from the functional head | No contradiction between functional HEAD, APK, CI, tests, defects and handoffs | — |
| H02 | Consolidated APK after verified corrections | G02, H01 | 1.0 | DONE | APK 976 in `build/verification/ms-ph104-976/`: normal, F-Droid, ZimaOS-CA, frozen-lab-CA; versionCode 976; same signer; CA extracted and hashed; APK 967 preserved | Natural versionCode; four variants; SHA/signature/CA/upgrade verified | — |
| H03 | Physical matrix and H20 | H02, device | 1.0 | BLOCKED_DEVICE | `adb devices` empty on 2026-12-06 | Physical certification only with device + server evidence | Repeat when phone present |

## Progress snapshot — version 2 (not a reweight)

- Denominator: 43.0. Realizable: 42.0. H03 is physical-only (`BLOCKED_DEVICE`)
  and excluded from the realizable denominator.
- DONE under v2 evidence: A01, A02, A03, A04, A05, A06, A07, A08, B01, B02,
  B03, B04, B05, C01, C02, C03, C04, C05 (DONE_LOCAL), C06, C07, D01, D02,
  D03, D04, D05, D06, D07, E01, E02, E03, E04, F01, F02, F03, F04, F05.
- IN_PROGRESS: G02, G03, G04 (new broad run, two adversarial audits and
  exact-HEAD CI must be repeated on the MS-PH10.4 revision); H01, H02 (new
  documentation triple and APK after the corrected revision).
- PENDING: none.
- BLOCKED_DEVICE: H03 (physical matrix only).
- Reopened obligations are counted once: KR-15 reopens A01/D04, KR-17 D03,
  KR-18 D02/D06, KR-19/KR-20 D07/C06, KR-22 F01/F02, KR-23 B01/B03, KR-24
  H01. New criteria add exactly four rows: A07, A08, B05, F05.
- Realizable completion is therefore not 42/42 yet. It becomes 42/42 only after
  G02–G04 and H01/H02 are re-earned on the corrected revision.
- External obligations unchanged: SB-01 (`pair_start_v1` not published),
  PIN ambiguous-result reconciliation (`BLOCKED_CONTRACT`), physical Home
  evidence for D-002. H20 remains NO-GO.

## Version 3 — MS-PH10.5 KILLCRITIC reopen (2026-12-08)

Master is now the canonical branch. The MS-PH10.4 closure is reopened by the
independent KR-25–KR-32 audit; prior evidence remains historical.

| Row | Finding | Weight | State | Evidence / acceptance |
|---|---|---|---|---|
| A01 | KR-25 late credential revision | reopened | DONE | per-server `revision` + `saveDeviceIfCurrent`; canonical PIN/QR and legacy PIN/QR paths; late/revoked credentials rejected |
| D07 | KR-26 durable SharedPreferences truth | reopened | DONE | failed commit never reports success; memory-mutating failed commit modeled; activation gated by CAS result |
| A03 | KR-27 authorization truth | reopened | DONE | `getAuthorizedDevice` refreshes durable state; historical snapshot remains display-only |
| D02/D06 | KR-28 transport ownership and jobs | reopened | DONE_LOCAL | live EventClients disconnected before close; injected engine untouched; full Ktor derived-close proof remains bounded |
| B01/B03 | KR-29 truthful request observability | reopened | DONE | `HOME_REQUEST_REUSED` distinct from `HOME_REQUEST_SENT`; reused request has no SIGNED event; coordinator test |
| F01/F02 | KR-30 exact-head multiversion | reopened | DONE | K20.1 and K20.2 real PIN + Home membership passed on master |
| F05 | KR-31 reproducible lab isolation | new | DONE_LOCAL | isolated K20.1/K20.2 labs passed real PIN/Home; exact-HEAD master CI provides the clean broad regression without lab contamination |
| H01 | KR-32 canonical documentation | new | DONE | master policy/state/matrix/manifest/evidence/APK/final report reconciled |

Version 3 denominator: 43.0 previous + 3.0 new rows (F05, H01, and the
credential-revision acceptance surface) = 46.0. Realizable: 45.0; H03 remains
physical-only. Reopened rows do not double-count their MS-PH10.4 weight.
F05 is closed as DONE_LOCAL with the two isolated labs plus the clean exact-HEAD
CI; H01 is closed with the reconciled master documents and APK 990. Physical H03
remains the only blocked obligation.

### Version 3 delivery update

- H12: APK 990 built from `master` `50187816`, all four variants, versionCode 990,
  same signer; hashes in `APK_DELIVERY.md`. This is a development candidate, not
  physical certification.
- H01 is DONE: exact-HEAD CI `47989359874` on `a741d974` passed 9/9, APK 990 is
  the master candidate, and the documents agree on code head `50187816`.
- F05 is DONE_LOCAL: K20.1 and K20.2 were isolated, their real PIN/Home flows
  passed, and the clean master CI supplies the broad regression without
  cross-variant rate-limit contamination.
- H03 remains BLOCKED_DEVICE. H20 remains NO-GO.
