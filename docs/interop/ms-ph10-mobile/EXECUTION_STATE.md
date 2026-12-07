# MS-PH10 Mobile — Execution State

Updated: 2026-12-06 (MS-PH10.3 blocks A–H complete for all realizable work;
final docs delivered on the branch; exact-HEAD CI `47725625167` on functional
head `4257549c` is 9/9; APK 967 verified; physical H03 BLOCKED_DEVICE and H20
NO-GO)

## Active phase

MS-PH10.3 delivery complete for the realizable denominator: Blocks A–G are
implemented, tested and committed; H01/H02 documentation and the consolidated
APK 967 are ready; G04 exact-HEAD CI is 9/9. Only H03 physical certification
remains blocked by device availability, and H20 retains NO-GO.

## Git

- Branch: `fix/r1732-physical-pairing-recovery`
- Local HEAD: functional head `4257549c`; final documentation commit on the branch
- Remote HEAD: functional head `4257549c`; final documentation commit pushed with user approval
- Base master: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
- PR #36: OPEN, draft, not merged
- Working tree: clean; documentation and APK evidence committed
- Sprint commits: `0424aee0`, `c25f973a`, `6b3b4e1f`, `11ae8b68`,
  `ca291ac9`, `5fc37afc`, `9a3e1afa`, `051e4586`, `bb03793f`, `6bd54d4c`,
  `6a586c48`, `2cc0f07d`, `4257549c`

## Completed this sprint

- A02/A05/A04/C02 (`0424aee0`): one ownership-checked enrollment finalizer,
  uniform publication order, live pending reuse, deterministic INVALID_ANCHOR
  precedence, exception-safe load/confirm, `HomeSessionAuthenticator` seam.
- C06 (`c25f973a`): typed storage recovery (`PendingRead`,
  `HomeEnrollmentRecovery`); corrupt/unavailable/foreign identity stay explicit
  and non-destructive; ambiguous states cannot offer a duplicate request.
- B (`6b3b4e1f`): `PairingDiagnostics` allowlist logger, correlation fields,
  secret sanitizers, phase instrumentation in controller/coordinator/PIN flow,
  `PHYSICAL_DIAGNOSTICS.md` ADB procedure.
- C (`11ae8b68`): truthful request affordance, actionable Home auth copy,
  poll-window recovery, orphan-pairing messaging, enqueue/scheduler failure
  visibility.
- D04 (`ca291ac9`): late PIN confirm after cancel is persisted without reviving
  the cancelled flow; single-flight confirm ownership.
- D01 (`5fc37afc`): concurrency-safe discovery ledger; duplicate/stale tests.
- D03/D06 (`9a3e1afa`): explicit-null feature truth; SSE client cannot follow a
  bearer redirect; policy/transport tests.
- D07 (`051e4586`): paired-device registry commits, strict reads, fail-closed
  migration and writes; orphan-pairing surfaced in every pairing path.
- E02 (`bb03793f`): receiver commands fenced by session epoch and active
  endpoint.
- G01 (`6bd54d4c`): every enrollment diagnostic closes on cancellation or
  unexpected exception.
- G03 (`6a586c48`): request dedupe, refresh and authenticate read pending and
  membership state with typed results; unreadable/corrupt/foreign records fail
  closed before any network call and keep the request action blocked.
- G03 consumer follow-up (`2cc0f07d`): the pairing route, enrollment projections
  and post-auth authority rechecks use typed membership reads; corrupt or
  unreadable storage can never be presented as an absent membership, so the UI
  cannot recommend a new QR or destructive re-link. Recovery verifies the
  record it already read; a replaced certificate is reported as an identity
  change before signature judgement.

## Completion state

1. Broad 0023 on final `4257549c` is recorded: normal variant had no failing
   suite; only `R1732PinLabTest` on F-Droid hit the real lab's `RateLimited(60s)`
   (environment; isolated retry 0019 passed). G02 is closed with that caveat.
2. Exact-head CI `47725625167` on `4257549c` is 9/9 success (Lint, Unit Normal,
   Unit F-Droid, Room, Build Normal, Build F-Droid, Instrumented API 36, UI7
   Release Gate, Quality Gate). PR #36 remains draft and unmerged.
3. Consolidated APK 967 built and verified (natural versionCode 967, four
   variants), SHA-256/signature/CA/upgrade checked; APK 952 and earlier preserved.
4. Final docs reconciliation (WBS progress, evidence index, APK delivery,
   final report) completed with the exact functional HEAD/CI/APK triple.
5. Physical matrix remains BLOCKED_DEVICE; H20 remains NO-GO.

## Tests

- `MichiLinkTrustControllerTest` 33/33, `HomeEnrollmentCoordinatorTest` 23/23,
  `HomeMembershipStoreStateTest` 29/29, `SyncViewModelTest` 46/46,
  `HomeSessionAuthorityTest` 27/27, `HomePairingDecisionTest` 7/7,
  `R1732PairingViewModelLabTest` 6/6, `PairedDeviceRegistryTest` 8/8,
  `LinkDiscoveryTest` 11/11, `LinkClientTest` 44/44,
  `ServerFeatureTruthTest` 7/7, `ServerPinCapabilityPolicyTest` 7/7,
  `PairingDiagnosticsTest` 5/5, `AirCatExperienceContentTest` 18/18,
  `PlaybackSessionManagerTest` 38/38, `AirCatEligibilityPolicyTest` 14/14,
  `AirCatSecurityTokenBindingTest` 6/6, `R1732HomeMembershipLabTest` 2/2,
  `:aircat-transfer` 34 suites green.
- Broad 0020 compiled the G03 consumer diff and failed one stale
  `HomeSessionAuthorityTest` fixture (the fake overrode `loadMembership`, now
  replaced by typed reads; fixed) plus `R1732PinLabTest` hitting a real-server
  429. Targeted 0022 then passed SyncViewModel 46, authority 27, decision 7,
  AirCat UI 18, coordinator 23, controller 33, diagnostics 5. Broad 0023 on
  final `4257549c`: the normal variant had no failing suite; the only failing
  suite was `R1732PinLabTest` on the F-Droid task with the real lab's
  `RateLimited(60s)` — lab state, not code, and exact-HEAD CI is the
  authoritative variant gate.
- Physical: 2026-12-06 Home QR + anchor + TLS/SPKI passed on APK 945; membership
  request/approval/authenticated operation NOT_RUN (operator did not press the
  button in the observed session). ADB empty today.

## Blockers

- `BLOCKED_DEVICE`: `adb devices` empty; phone 26dfb91d absent.
- `BLOCKED_CONTRACT`: `features.pair_start_v1` is not published by either
  observed server (SB-01); remote reconciliation of an ambiguous PIN confirm is
  not defined.
- `BLOCKED_SERVER`: physical Micro Server `9e9ca6a1` is read-only; physical
  membership evidence depends on its admin ledger and operator action.
- No blocker prevents G02/G04/H02 work.

## Architectural decisions

- Keep canonical PIN and Home membership distinct; never fall back between
  them on TLS/SPKI/identity failure.
- Persist a server-confirmed credential even when the local wait was cancelled
  (avoid orphan pairing), but never revive the cancelled flow or overwrite a
  newer attempt.
- Treat storage ambiguity as explicit truth, never as absence; no destructive
  relink.
- Diagnostics are allowlist-only local events; no new wire headers.
- The physical device and server are never promoted from automated evidence.

## Open risks

- D-002 remains unattributed: the physical Home membership request was never
  observed server-side; Mobile now emits correlated phases to locate the first
  divergence on the next attempt.
- The frozen lab and the physical server are different revisions; results are
  not mixed.
- `removeDevice` callers outside the pairing flow still ignore the Boolean; the
  device remains visible and no data is destroyed, but the caller cannot show a
  persistence failure. Low risk, tracked for a later pass.

## H20 gate

NO-GO. Automated/frozen-lab evidence cannot promote physical certification.

## History (preserved)

- TH01 closure HEAD `cef2f985`; APK 945; CI 9/9.
- D-008 `2e6e7872`; D-009/D-010 `fe6a09fb`; D-011 `7208745f`; C01/KR-01
  `695791ee`; APK 950/952; Home membership lab `481ffb2e`.
- Baseline for this sprint: HEAD `695791ee`, APK 952, PR #36 draft, CI
  `47693969964` 9/9 on the exact baseline.
