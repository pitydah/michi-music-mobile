# MS-PH10 Mobile — Final Report

Sprint: MS-PH10.4 — KILLCRITIC final hardening and interoperability
convergence, continuing the existing branch and PR.

Baseline: `7f98a046` / APK 967 / CI `47738953449` 9/9.
Delivery code head: `27e479ab` (functional `2e6cce12`).
Consolidated APK: 976.
Exact-HEAD CI: run `47948051366` on `27e479ab`, 9/9 success.

Verdicts:

- `MS_PH104_LOCAL_IMPLEMENTATION_COMPLETE`
- `MS_PH104_AUTOMATED_CERTIFICATION_PASS`
- `MS_PH104_BLOCKED_EXTERNAL_DEPENDENCIES` (SB-01, ambiguous PIN
  reconciliation, physical Micro Server evidence)
- `MS_PH104_PHYSICAL_CERTIFICATION_BLOCKED` (no ADB device)
- `INTEROPERABILITY_H20_NO_GO`

No physical or H20 certification is claimed.

## A. Initial vs final state

| Item | Initial (`7f98a046`, code `4257549c`) | Final (`27e479ab`, code `2e6cce12`) |
|---|---|---|
| Scope | MS-PH10.3 delivery closed; ten new KR-15–KR-24 findings unaddressed | KR-15–KR-24 reproduced, fixed or classified; G03 equivalent paths closed |
| Sprint commits | 0 | 7 (`5d55996b`, `31d4c5ce`, `dffdd24d`, `95cd7491`, `8b64b126`, `2e6cce12`, `27e479ab`) |
| Diff | baseline | 22 files, +1,144 / −365 across the sprint |
| APK | 967 from `4257549c` | 976 from `27e479ab` (functional `2e6cce12`) |
| CI | `47738953449` 9/9 on `7f98a046` | `47948051366` 9/9 on `27e479ab` |
| WBS | 39.0 denominator, 38 realizable | 43.0 denominator, 42 realizable (A07/A08/B05/F05 added) |
| Reopened criteria | Closed on prior evidence | Re-earned on the MS-PH10.4 revision |

## B. Development totals

Frozen WBS v2 denominator: 43.0 atomic obligations. Realizable denominator:
42.0 (H03 is physical-only). Reopened rows A01, A07, A08, B05, C06, D02,
D03, D04, D06, D07, F01, F02, G02–G04, H01/H02 were re-evaluated exactly
once; prior closure is retained as history, not double-counted.

- Realizable development: 42/42 (100%).
- Global development including contractual/physical certification: not 100%.
  External obligations remain SB-01, ambiguous PIN confirmation
  reconciliation (`BLOCKED_CONTRACT`) and physical Micro Server membership
  evidence.
- Automated certification: exact-HEAD CI 9/9 plus the regression suites below.
- Physical certification: 0/1; `adb devices` empty, H03 `BLOCKED_DEVICE`.
- Integral certification: NOT CLAIMED; H20 NO-GO.

## C. Defect register

D-001–D-036 are recorded in `DEFECT_REGISTER.md`. This sprint added and fixed
D-026–D-036:

| Defect | Finding | Fix |
|---|---|---|
| D-026 | Late PIN confirmation activated the server after cancel | Persistence split from activation; epoch/current-transport fence |
| D-027 | Late callbacks could notify a newer dialog | No callback or `_error` mutation from a stale operation |
| D-028 | Canonical feature truth accepted quoted strings | `featureDeclaration` and `verifiedFeatures` accept JSON booleans only |
| D-029 | `LinkClient.close()` ownership and post-close SSE | Single engine owner, repeated close no-op, SSE rejected after close |
| D-030 | Registry read-modify-write races | Process-wide mutation lock; concurrent two-instance test |
| D-031 | Corrupt registry read looked empty | Typed `Ready/Corrupt/Unavailable`; last snapshot preserved |
| D-032 | Pairing errors classified by message substrings | Structured typed/`code` mapping; bare 404 and 500-with-"410" stay ERROR |
| D-033 | K20.1/K20.2 images inventoried but never run | Isolated labs executed with real PIN and Home flows |
| D-034 | Diagnostics accepted unknown paths/codes | Semantic allowlists, canonical `op_` ids, terminal-event guard |
| D-035 | Docs contradicted the delivery state | WBS v2, handoffs, matrices and this report reconciled |
| D-036 | Legacy PIN and canonical QR could activate after cancel; roster treated corrupt storage as empty | Epoch-fenced persistence/activation, structured QR failures, temporary client close, typed readState suppression |

D-002 remains a physical-only hypothesis (Home request not observed on the
physical server). No open reproduced P0/P1 defect remains. C05 remains
`DONE_LOCAL` with remote reconciliation `BLOCKED_CONTRACT`.

## D. KR-15–KR-24

| KR | State | Evidence |
|---|---|---|
| KR-15 | DONE | `5d55996b`, `31d4c5ce`, `95cd7491`; stale confirmation persists only; A-after-B, stale-persistence and legacy/QR regressions |
| KR-16 | DONE | No stale callback, `_error`, connection or flow mutation; `SyncViewModelTest` 50/50 |
| KR-17 | DONE | `5d55996b` canonical declarations, `2e6cce12` strict `verifiedFeatures`; strings/null/numbers/objects/arrays never enabled |
| KR-18 | DONE | `LinkClientTest` 46/46: repeated close, injected engine stays open, SSE rejected after close, no redirect |
| KR-19 | DONE | `PairedDeviceRegistryTest` 10/10: concurrent two-instance saves, commit failure, atomic read-modify-write |
| KR-20 | DONE | Corrupt/unavailable registry never becomes empty; roster and all consumers fail closed |
| KR-21 | DONE | Typed error mapping; KR21 bare-404 and 500-with-"410" tests; no substring classification |
| KR-22 | DONE | K20.1 `9e9ca6a1` and K20.2 `3ae87ea4` isolated labs: real PIN 1/1 and Home membership 2/2 each |
| KR-23 | DONE | Semantic path/code allowlists, `op_` ids, terminal guard, adversarial tests 8/8 |
| KR-24 | DONE | WBS v2, checkpoint, register, matrices, handoffs, APK delivery and this report |

## E. D-002–D-007

| ID | State |
|---|---|
| D-002 | HYPOTHESIS: physical Home request not observed; frozen and K20 labs prove the production flow; blocked by H03 |
| D-003 | FIXED: anchor validation precedes pending lookup; invalid anchor returns `INVALID_ANCHOR` |
| D-004 | FIXED: sanitized `MichiInterop` phases and ADB procedure; no secrets logged |
| D-005 | FIXED: actionable Spanish failure copy; ambiguous recovery blocks a duplicate request |
| D-006 | FIXED: poll-window truth and live-pending reuse; no duplicate request after local cancel |
| D-007 | FIXED: discovery ledger is concurrency-safe; duplicate/stale announcements do not create peers |

## F. MP00–MP20

`MASTER_PLAN.md` records MP00–MP20. Summary of the final state: MP00–MP13 and
MP15–MP19 are DONE with the evidence in this report and `WBS.md`; MP14 is DONE
within available environments; MP20 is `BLOCKED_DEVICE`; H20 is NO-GO.
`WBS.md` remains the authoritative atomic decomposition and denominator.

## G. Tests

All counts are from the MS-PH10.4 workflow
`7038d466b88d628faa337bba7dea027b`. Historical 10.3 runs are not reused as
certification of the new SHA.

| Suite | Result |
|---|---|
| `SyncViewModelTest` | 50/50 |
| `LinkClientTest` | 46/46 |
| `ServerFeatureTruthTest` | 7/7 |
| `PairedDeviceRegistryTest` | 10/10 |
| `PairingDiagnosticsTest` | 8/8 |
| `MichiLinkTrustControllerTest` | 33/33 |
| `HomeEnrollmentCoordinatorTest` | 23/23 |
| `LinkDeviceRosterProjectorTest` | 20/20 |
| `R16DiscoveryContractTest` | 8/8 |
| `HomeSessionAuthorityTest` | 27/27 |
| `HomePairingDecisionTest` | 7/7 |
| `AirCatExperienceContentTest` | 18/18 |
| `PlaybackSessionManagerTest` | 38/38 |
| `AirCatEligibilityPolicyTest` | 14/14 |
| `AirCatSecurityTokenBindingTest` | 6/6 |
| `R1732PinLabTest` | 1/1 on K20.1 and 1/1 on K20.2 |
| `R1732HomeMembershipLabTest` | 2/2 on K20.1 and 2/2 on K20.2 |
| `:aircat-transfer` | 34 suites green |

Broad `./gradlew test` (run 0017) and the full app-normal rerun (run 0019)
passed every executed suite; the only failure in both was
`R1732PinLabTest > pairStart` returning the real frozen lab's
`RateLimited(retryAfterSeconds=60)`. This is an environment rate limit, not a
product failure; the isolated test passes outside the window. No test was
disabled or weakened.

## H. Adversarial audits

- G01 reviewed the full MS-PH10.3 diff and closed a terminal-diagnostic gap.
- G03 found the equivalent stale-activation paths in legacy PIN and canonical
  QR, plus the corrupt-registry roster. All were reproduced, fixed in
  `95cd7491`, and covered by `SyncViewModelTest` 50/50 and
  `LinkDeviceRosterProjectorTest` 20/20.
- The strict-`verifiedFeatures` gap found during G02 was fixed in `2e6cce12`
  and verified by run 0018.
- No unfixed reproduced P0/P1 finding remains.

## I. Interoperability convergence

- Frozen Micro Server `3511ecbd` and physical `9e9ca6a1` expose api v1 and 23
  features; neither advertises `pair_start_v1`, so Mobile keeps the capability
  UNKNOWN and never degrades Home to PIN.
- K20.1 (`9e9ca6a1`) and K20.2 (`3ae87ea4`) were executed as isolated labs with
  distinct identities, config, cache and music. Real PIN and Home membership
  flows pass on both. These are lab results, not physical certification.
- `MICRO_SERVER_HANDOFF.md` requests one sanitized physical request-arrival
  trace; `MICHI_LINK_HANDOFF.md` records the boolean-capability semantics,
  cancellation authority and ambiguous-confirmation reconciliation request.
  No contract wire change was adopted unilaterally.

## J. Delivery

APK 976, directory `build/verification/ms-ph104-976/`, versionCode 976,
package `org.michimusic.mobile.debug`, signer SHA-256
`ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.

| Variant | SHA-256 |
|---|---|
| Normal | `0ba684b4c3e3a2c377796a76a47a09afe2162b069495b78fc49f63fb8aacfe19` |
| F-Droid | `c4b7e0384bd7d744d0c53a3f2a0bbc0d97f593ca54d7b54b6cbaadde4a5a9dc7` |
| Normal + ZimaOS CA | `d5362861f88a989c3a367caa0f09f828179b7e4aa6bda7f047762ef5d0d541b9` |
| Normal + frozen-lab CA | `6f3ced4b8da935d4f2d9b92185f43b9d6d457a61e609eec00de463e1eeb59d44` |

Normal and F-Droid embed no lab CA. The CA variants embed exactly the named
CA (`43f51795…1438` for ZimaOS, `71cb5fef…1164` for the frozen lab). APK 967
and earlier artifacts are preserved; `adb install -r` preserves app data.

PR #36 remains OPEN, draft and unmerged on
`fix/r1732-physical-pairing-recovery`. No force-push, branch deletion or
release publication was performed.

## K. Verdict

`MS_PH104_LOCAL_IMPLEMENTATION_COMPLETE` and
`MS_PH104_AUTOMATED_CERTIFICATION_PASS` are claimed on the evidence above.
`MS_PH104_BLOCKED_EXTERNAL_DEPENDENCIES` records SB-01, ambiguous PIN
reconciliation and the physical request trace.
`MS_PH104_PHYSICAL_CERTIFICATION_BLOCKED` and `INTEROPERABILITY_H20_NO_GO`
remain in force until a real device and server evidence are available.

---

# MS-PH10.5 / Master Bunker 01 — incremental report

Updated 2026-12-08. This section supersedes the MS-PH10.4 delivery claim only for
the changes listed here; the earlier report remains historical evidence.

## A. Consolidation

- Master baseline: `983a28c5`; backup tag `backup/master-before-bunker-01`.
- PR #36 integrated with a normal merge `be8bd6c5` (42 commits, 64 files).
- UI8 docs cherry-picked `cc81b3e4`.
- Master Bunker policy/state/matrix/manifest/evidence and capture automation
  committed in `370d4b3e`.
- Historical Playlists branches are `EQUIVALENT_ALREADY_INTEGRATED`; the audio
  import change is superseded by the modern playlist/replay-gain code.
- Local exclusive refs audited; no unique patch remained (`--cherry-pick` empty).
- No historical branch deleted.

## B. Mega Wave

> **Amendment 2026-12-08:** the owner authorized Mega Wave integration into `master`. The snapshot below records the pre-authorization audit state and is kept for history.

`feat/mega-wave-integration` remains `50e046ac…`; `feat/mega-wave-r28.18-baseline`
remains `fa1497f4…`; PR #35 untouched. No Mega Wave commit or file is present in
the `983a28c5..HEAD` diff.

## C. Corrections KR-25–KR-32

| Finding | State | Evidence |
|---|---|---|
| KR-25 late credential revision | DONE | per-server revision + CAS; PIN/QR/legacy paths; `6fa90ddc` |
| KR-26 durable SharedPreferences truth | DONE | failed commit never reports success; memory-mutation model; `6fa90ddc` |
| KR-27 authorization truth | DONE | `getAuthorizedDevice`; historical snapshots cannot authorize; `b423b80c` |
| KR-28 transport jobs | DONE_LOCAL | live EventClients disconnected before close; injected engine untouched; `6fa90ddc` |
| KR-29 observability | DONE | `HOME_REQUEST_REUSED`; no SIGNED event for reuse; `01de1a32` |
| KR-30 exact-head labs | DONE | K20.1 and K20.2 real PIN + Home membership passed on master |
| KR-31 reproducible labs | DONE_LOCAL | isolated K20.1/K20.2 labs plus clean exact-HEAD master CI; no cross-variant rate-limit contamination |
| KR-32 canonical docs | DONE | master policy/state/WBS/APK/final report reconciled on the exact CI head |

## D. Verification

- Targeted KR-25/26/27/28/29 suites: exit 0.
- K20.1: real PIN 1/1 and Home membership 2/2.
- K20.2: real PIN 1/1 and Home membership 2/2.
- Master CI exact head: pending verification for `01de1a32` at the time of this
  section.
- APK 990: four variants, versionCode 990, signer `ffc9339e…`, Normal/F-Droid
  contain no lab CA.

## E. Security

TLS/SPKI/Ed25519 were not weakened. Late credentials cannot overwrite a newer or
revoked revision; unreadable/corrupt storage fails closed for authorization;
diagnostics do not log PIN, tokens, QR payloads or secret exceptions.

## F. Delivery

APK 990 is in `build/verification/ms-ph105-990/` with hashes in
`APK_DELIVERY.md`; 945/952/967/976 remain preserved. Install Normal with
`adb install -r` to preserve data.

## G. Verdicts

- `MASTER_BUNKER_CANONICAL_ESTABLISHED`
- `MASTER_BUNKER_CI_VERIFIED` (master `50187816`, run `47986526020`, 9/9)
- `MEGA_WAVE_EXCLUDED_AND_PRESERVED`
- `MS_PH105_CORRECTIVE_IMPLEMENTATION_COMPLETE`
- `MS_PH105_AUTOMATED_CERTIFICATION_PASS` (master `a741d974`, run `47989359874`, 9/9)
- `INTEROPERABILITY_H20_NO_GO`

`MS_PH105_AUTOMATED_CERTIFICATION_PASS` is not claimed until the exact-HEAD
master CI is verified. H20 is not claimed without physical evidence.
