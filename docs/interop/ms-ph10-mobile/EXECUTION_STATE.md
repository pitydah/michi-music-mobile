# MS-PH10 Mobile — Execution State

Updated: 2026-12-06 (D-008 committed, APK 947, CI rerun pending)

## Active phase

MP00 complete. MP01 audit active, MP06 physical Home/membership investigation
active in parallel because it is the operator-reported divergence. D-008 is
committed and pushed; exact-head CI is rerun-pending after an infrastructure
429 failure.

## Git

- Branch: `fix/r1732-physical-pairing-recovery`
- Local HEAD: `2e6e7872694bc3492e3d69f1a887d9e07904d629`
- Remote HEAD: `2e6e7872`
- Base master: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
- Last functional commit: `2e6e7872` (`fix(home): restore per-source enrollment truth on the trust screen`)
- PR #36: OPEN, draft, MERGEABLE, not merged
- Working tree: docs ledger edits in progress

## Completed this sprint

- Preflight baseline verified (git, PR, ADB, lab, Link/Server revisions).
- Incident report absence recorded.
- Persistent ledger created under `docs/interop/ms-ph10-mobile/`.
- D-008 confirmed and fixed: per-source enrollment restoration from the durable
  store, source-scoped follow-up intents, no first-source fallback.
- Regressions green: `MichiLinkTrustControllerTest` 18/18 and the whole
  `devices.aircat.experience.*` package 70/70.
- D-008 committed as `2e6e7872` and pushed; APK 947 built with natural
  versionCode 947 (four variants, 945 preserved).
- MP06 automated proof added: `R1732HomeMembershipLabTest` 2/2 against the
  frozen lab, covering approval→membership→authenticated protected read and
  administrative rejection. Uncommitted at the time of this ledger update.
- CI run `47683167848` on `2e6e7872`: Job B failed before tests because Maven
  Central returned HTTP 429 for BouncyCastle; infrastructure, not code. Rerun
  pending workflow completion.

## Next executable task

1. When run `47683167848` completes, rerun failed jobs and verify 9/9 on
   `2e6e7872`; record the exact-head result.
2. Commit the ledger updates for D-008/APK 947, push, and verify docs CI.
3. Continue MP01 audit of `SyncViewModel`, `LinkClient`, discovery and trust
   persistence for confirmed findings.
4. Reproduce the physical Home membership request path when the device is
   attached; until then use component and unit evidence.

## Tests

- Executed and green at baseline: `SyncViewModelTest` 43/43,
  `R1732PairingViewModelLabTest` 6/6 (676.6 s), broad JVM regression from TH01.
- Executed this sprint: `MichiLinkTrustControllerTest` 18/18 and
  `devices.aircat.experience.*` 70/70 (D-008); `R1732HomeMembershipLabTest`
  2/2 against the frozen lab (MP06 membership lifecycle).
- Executed physical (2026-12-06): Home QR enrollment, Home anchor persistence,
  pinned TLS/SPKI against ZimaOS `9e9ca6a`; membership not requested by the
  tester; server-side membership state not exercised.
- Failed: none outstanding from the new suites; CI Job B failure was a Maven
  Central HTTP 429 before test execution.
- Not executed: physical membership request/approval, MP20 physical matrix.

## Files modified this sprint

- `docs/interop/ms-ph10-mobile/*` (ledger).
- D-008: `MichiLinkTrustModels.kt`, `MichiLinkTrustController.kt`,
  `AirCatExperienceContent.kt`, `MichiLinkTrustControllerTest.kt`.

## Blockers

- `BLOCKED_DEVICE`: `adb devices` empty at sprint preflight (phone 26dfb91d
  intermittently absent).
- `BLOCKED_SERVER`: physical Micro Server `9e9ca6a` is outside this repo and
  cannot be modified; differential certification depends on its behavior.
- `BLOCKED_CONTRACT`: `pair_start_v1` capability not yet published by Michi
  Link / Micro Server (SB-01).

## Architectural decisions

- Keep the canonical PIN and Home membership paths distinct; never fall back
  between them on TLS/SPKI/identity failure.
- Treat the production `SyncViewModel` + real `LinkClient` as the reference
  path; mocks are audit aids, not certification.
- Record only executed evidence; preserve historical results with qualifiers.

## Open risks

- Home enrollment may persist a local anchor while the server has no membership
  request; the UI must not imply completed pairing. This is under investigation
  (D-002).
- Physical server `9e9ca6a` differs from the frozen lab `3511ecb`; results must
  not be mixed.
- ADB availability is intermittent.

## H20 gate

NO-GO. No physical certification in this sprint yet. Lab and automated evidence
cannot promote H20.
