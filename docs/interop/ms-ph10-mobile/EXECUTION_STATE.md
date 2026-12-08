# MS-PH10 Mobile — Execution State

> **Master Bunker 01 (2026-12-08):** `master` is now the canonical development
> branch. The `fix/r1732-physical-pairing-recovery` and PR #36 references below
> are historical; MS-PH10.5 work, APK 990 and the current state live in
> `docs/development/MASTER_BUNKER_STATE.md` and `APK_DELIVERY.md`.

Updated: 2026-12-07 (MS-PH10.4 corrective sprint in progress; the MS-PH10.3
"complete" declaration is reopened by KR-15–KR-24 and will only be replaced by
evidence on the new revision)

## Active phase

MS-PH10.4 KILLCRITIC final hardening. KR-15–KR-24 are implemented and verified
by targeted suites; KR-22 also has real K20.1/K20.2 differential evidence.
The second adversarial audit found and fixed the equivalent stale-activation
paths (legacy PIN, canonical QR) and the corrupt-registry roster. The broad
regression on `95cd7491` and the full app-normal revalidation on the strict
`verifiedFeatures` head (`2e6cce12`) both failed only the real frozen-lab
`R1732PinLabTest` 60-second rate limit at `pairStart`; every other executed
suite passed. Exact-HEAD CI `47948051366` passed 9/9 on `27e479ab`; APK 976 is
built and hash-verified. The certification-documentation tip `f755f26b` also
passed 9/9 in CI `47951636782`; any later state-only correction changes no
code and no APK.

## Git

- Branch: `fix/r1732-physical-pairing-recovery`
- Certified delivery tip: `f755f26b` (9/9 in CI `47951636782`)
- Code head: `2e6cce12` (strict verifiedFeatures; 9/9 in CI `47948051366`)
- Functional commit: `5d55996b` (KR-15–21 + KR-23)
- Remote branch: `fix/r1732-physical-pairing-recovery`, draft PR #36
- Base master: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
- Working tree: clean before the certification-documentation commit
- MS-PH10.4 commits: `5d55996b` (production), `31d4c5ce` (tests/KR-22
  evidence/WBS v2), `dffdd24d` (docs), `95cd7491` (G03 legacy/QR/roster),
  `8b64b126` (G03 docs), `2e6cce12` (strict verifiedFeatures + docs),
  `27e479ab` (regression evidence + WBS), plus the certification-docs tip

## Completed this sprint

- KR-15/KR-16/A07 (`5d55996b`): `persistCanonicalPairing` now only persists a
  server-confirmed credential. `activateCanonicalPairing` is a separate
  owner-and-transport-checked step; a stale confirmation cannot set
  `_connectedPeer`, `PAIRED`, the active client token or periodic sync. Stale
  results never call back or mutate `_error`. New regressions prove A-after-B
  and stale persisence-failure isolation; `SyncViewModelTest` 50/50.
- KR-17/D03 (`5d55996b`): canonical `featureDeclaration` accepts JSON booleans
  only; strings, numbers, null, object and array are `INVALID`.
  `verifiedFeatures` also requires non-string JSON `true`; legacy tolerant
  parsing remains only in the explicit `effectiveTokenRefresh` fallback.
- KR-18/D02/D06 (`5d55996b`): one engine owner; repeated close is a no-op;
  SS­E transports are rejected after close; an injected engine stays open;
  bearer redirects remain disabled.
- KR-19/KR-20/D07/C06 (`5d55996b`): process-wide mutation lock and generation
  counter; read-modify-write is serialized across instances; typed
  `PairedDeviceRead` distinguishes Ready/Corrupt/Unavailable; a failed read
  preserves the last snapshot instead of becoming an empty registry.
- KR-21/A08 (`5d55996b`): pairing failures use structured exception/code
  classification; no textual `contains("404"/"410"/"429")`.
- KR-23/B05 (`5d55996b`): semantic path/code/operation allowlists and terminal
  event guard; adversarial sanitization tests 8/8.
- KR-22/F05 (`31d4c5ce`): isolated K20.1 and K20.2 labs executed. Real PIN flow
  1/1 and real Home membership/authentication/protected read 2/2 on each lab.
  Identities are distinct; frozen container and physical ZimaOS untouched.
- WBS version 2: 43.0 denominator (39 original + A07, A08, B05, F05), 42.0
  realizable, H03 physical-only. Prior closures preserved as history.

## Tests

- `SyncViewModelTest` 50/50 (KR-15/16, KR-21)
- `LinkClientTest` 46/46 (KR-18)
- `PairedDeviceRegistryTest` 10/10 (KR-19/20)
- `ServerFeatureTruthTest` 7/7 (KR-17)
- `PairingDiagnosticsTest` 8/8 (KR-23)
- `MichiLinkTrustControllerTest` 33/33; `HomeEnrollmentCoordinatorTest` 23/23
- `R1732PinLabTest` 1/1 on K20.1 and 1/1 on K20.2
- `R1732HomeMembershipLabTest` 2/2 on K20.1 and 2/2 on K20.2
- Broad `./gradlew test` on the MS-PH10.4 revision: IN_FLIGHT (workflow
  `7038d466b88d628faa337bba7dea027b`); result must be appended.

## Reopened / blocked

- MS-PH10.3 rows A01, D04, D03, D02, D06, D07, C06, F01/F02, B01/B03, H01 were
  reopened and re-earned by the new evidence (A07/A08/B05/F05 added).
- G02/G03/G04 and H01/H02 remain IN_PROGRESS until the new revision passes the
  broad run, the second adversarial audit, exact-HEAD CI and the consolidated
  APK.
- H03 is BLOCKED_DEVICE (`adb devices` empty). H20 remains NO-GO.
- External: SB-01 (`pair_start_v1` still absent on all observed servers),
  ambiguous PIN confirm reconciliation (BLOCKED_CONTRACT), physical Micro Server
  Home evidence.

## Next executable action

1. Read the broad `./gradlew test` result; fix real failures and classify any
   external rate-limit failure without weakening the test.
2. Finish KR-24 docs (`EXECUTION_STATE`, `TEST_MATRIX`, `EVIDENCE_INDEX`,
   handoffs, `MASTER_PLAN`, `FINAL_REPORT`, `APK_DELIVERY`, PR description).
3. Run the second adversarial audit (G03) over the MS-PH10.4 diff; fix findings.
4. Push the existing branch; verify exact-HEAD CI 9/9.
5. Build the consolidated APK after the verified set; preserve APK 967.
6. Deliver the MS-PH10.4 report with `MS_PH104_*` verdicts.
