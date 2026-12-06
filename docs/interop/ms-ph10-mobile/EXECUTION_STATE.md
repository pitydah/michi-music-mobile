# MS-PH10 Mobile — Execution State

Updated: 2026-12-06 (D-009/D-010 green, uncommitted; CI rerun pending)

## Active phase

MP00 complete. MP01 audit active, MP06 physical Home/membership investigation
active in parallel because it is the operator-reported divergence. D-008 and
the Home membership lab proof are pushed at `481ffb2e`; D-009/D-010 are
implemented and green but uncommitted while the pushed-head CI runs.

## Git

- Branch: `fix/r1732-physical-pairing-recovery`
- Local HEAD: `481ffb2e` (Home membership lab test)
- Remote HEAD: `481ffb2e`
- Base master: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
- Last functional commit: `2e6e7872` (`fix(home): restore per-source enrollment truth on the trust screen`)
- PR #36: OPEN, draft, MERGEABLE, not merged
- Working tree: D-009/D-010 source+tests and ledger edits in progress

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
  administrative rejection. Committed and pushed at `481ffb2e`.
- D-009 fixed and green: persistence failure after a server-confirmed pairing
  now publishes ERROR with an actionable message instead of staying in
  CONFIRMING_PAIRING; WorkManager scheduling failure no longer fails a stored
  pairing (`SyncViewModelTest.MM10`).
- D-010 fixed and green: `installClient` installs the client being paired and
  closes the replaced one; second-server pairing no longer leaves sync pointed
  at the old endpoint (`SyncViewModelTest.MM11`).
- CI run `47683167848` on `2e6e7872`: Job B failed before tests because Maven
  Central returned HTTP 429 for BouncyCastle; infrastructure, not code. Rerun
  pending workflow completion. Run `47684103577` on `481ffb2e` still in
  progress.

## Next executable task

1. Wait for the in-flight runs to complete; verify `481ffb2e` exact-head 9/9,
   rerunning only infrastructure-failed jobs if needed.
2. Commit D-009/D-010 with tests and ledger (Conventional, explicit paths),
   push, and verify the new exact-head 9/9.
3. Build APK 948 from that functional commit (four variants, natural
   versionCode 948; preserve 945/947).
4. Continue MP01 audit of discovery, persistence and trust paths for confirmed
   findings; physical membership remains BLOCKED_DEVICE.

## Tests

- Executed and green at baseline: `R1732PairingViewModelLabTest` 6/6
  (676.6 s), broad JVM regression from TH01; `SyncViewModelTest` now 45/45.
- Executed this sprint: `MichiLinkTrustControllerTest` 18/18 and
  `devices.aircat.experience.*` 70/70 (D-008); `R1732HomeMembershipLabTest`
  2/2 against the frozen lab (MP06 membership lifecycle); `SyncViewModelTest`
  45/45 including `MM10` (D-009) and `MM11` (D-010).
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
