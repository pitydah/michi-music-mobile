# MS-PH10 Mobile — Execution State

Updated: 2026-12-06 (D-008 implementation)

## Active phase

MP00 complete. MP01 audit active, MP06 physical Home/membership investigation
active in parallel because it is the operator-reported divergence. D-008 is
implemented and green, pending commit and exact-head CI.

## Git

- Branch: `fix/r1732-physical-pairing-recovery`
- Local HEAD: `cef2f985f9c66062122bc6d8f1538c1b7bb5dc7c`
- Remote HEAD: `cef2f985` (before this sprint's commits)
- Base master: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
- Last functional commit: `7993ad5d` (`fix(pairing): terminalize administratively cancelled PIN sessions`)
- PR #36: OPEN, draft, MERGEABLE, not merged
- Working tree at preflight: clean

## Completed this sprint

- Preflight baseline verified (git, PR, ADB, lab, Link/Server revisions).
- Incident report absence recorded.
- Persistent ledger created under `docs/interop/ms-ph10-mobile/`.
- D-008 confirmed and fixed: per-source enrollment restoration from the durable
  store, source-scoped follow-up intents, no first-source fallback.
- Regressions green: `MichiLinkTrustControllerTest` 18/18 and the whole
  `devices.aircat.experience.*` package 70/70.

## Next executable task

1. Commit D-008 (functional + ledger), push, and verify exact-head 9/9 CI.
2. Build APK 946 from the functional commit with the project's natural
   versionCode; preserve 945.
3. Continue MP01 audit of `SyncViewModel`, `LinkClient`, discovery and trust
   persistence for confirmed findings.
4. Reproduce the physical Home membership request path when the device is
   attached; until then use component and unit evidence.

## Tests

- Executed and green at baseline: `SyncViewModelTest` 43/43,
  `R1732PairingViewModelLabTest` 6/6 (676.6 s), broad JVM regression from TH01.
- Executed this sprint: `MichiLinkTrustControllerTest` 18/18 and
  `devices.aircat.experience.*` 70/70 (D-008).
- Executed physical (2026-12-06): Home QR enrollment, Home anchor persistence,
  pinned TLS/SPKI against ZimaOS `9e9ca6a`; membership not requested by the
  tester; server-side membership state not exercised.
- Failed: none outstanding from baseline.
- Not executed: MP06 membership request/approval, MP20 physical matrix.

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

## Files modified this sprint

- `docs/interop/ms-ph10-mobile/*` (new ledger).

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
