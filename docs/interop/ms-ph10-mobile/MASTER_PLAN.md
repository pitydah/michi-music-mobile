# MS-PH10 Mobile — Master Plan

Status: ACTIVE
Owner: OpenCode persistent executor
Branch: `fix/r1732-physical-pairing-recovery` (PR #36, do not merge)
Baseline master: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
Sprint baseline HEAD: `cef2f985f9c66062122bc6d8f1538c1b7bb5dc7c`
Functional baseline: `7993ad5d4a8a52e912aa6024445c4d2aad518cba`
APK baseline: versionCode 945 (four variants, preserved)

## Mission

Recover, audit, correct and harden Michi Music Mobile interoperability with
Michi Micro Server through the Michi Link contract. Implementation authority is
limited to this repository. Micro Server and Michi Link are read-only
references. H20 remains NO-GO until physical certification.

## Rules of evidence

- Only an executed run on the exact cited revision counts as PASS.
- Historical results stay labelled `PASS_HISTORICAL`.
- Not executed is `NOT_RUN`; hardware unavailable is `BLOCKED_DEVICE`;
  external server/contract dependency is `BLOCKED_SERVER` / `BLOCKED_CONTRACT`.
- A local unit or Robolectric result never equals physical certification.
- No secret, PIN, token, cookie, private key or enrollment QR is committed.
- Every functional fix needs a regression test that fails before and passes
  after, or a documented reason why a retrospective reproduction is impossible.

## Phase backlog (MP00–MP20)

| Phase | Scope | Status |
|---|---|---|
| MP00 | Preflight, baseline, persistent ledger | DONE |
| MP01 | Killcritic audit of the pairing/interop chain | DONE (G01 + G03; D-022, D-024–D-036 fixed) |
| MP02 | Discovery and server selection | DONE |
| MP03 | SB-01 capability convergence (`pair_start_v1`) | DONE Mobile-side; SB-01 external |
| MP04 | Trust/pairing state machine hardening | DONE |
| MP05 | Canonical PIN pairing end to end | DONE automated; physical NOT_RUN |
| MP06 | Home QR, membership request, approval, session | DONE automated + frozen lab; physical press BLOCKED_DEVICE |
| MP07 | CameraX and QR lifecycle | DONE (audit; no defect) |
| MP08 | Transport, TLS, SPKI, revocation security | DONE |
| MP09 | Persistence, identity, crash recovery | DONE |
| MP10 | SSE, reconciliation, continuous connectivity | DONE (audit; no defect) |
| MP11 | Michi Control, remote playback, AirCat authorization | DONE automated |
| MP12 | Functional pairing UX | DONE |
| MP13 | Correlated, secret-free observability | DONE |
| MP14 | Multi-version differential matrix | DONE: K20.1 `9e9ca6a1` and K20.2 `3ae87ea4` executed; physical `9e9ca6a1` read-only probe |
| MP15 | Exhaustive regressions | DONE: broad 0017 and app-normal 0019 only real-lab 429; all other suites pass |
| MP16 | Micro Server / Michi Link handoffs | DONE (K20.1/K20.2 evidence, SB-01 and ambiguous-confirm requests) |
| MP17 | Adversarial second audit | DONE (G03; `95cd7491`, `2e6cce12`; D-036) |
| MP18 | Local gates and exact-HEAD CI | DONE (run `47948051366`, 9/9 on `27e479ab`) |
| MP19 | APK candidate generation | DONE (APK 976, four variants, hashes verified) |
| MP20 | Physical certification / H20 | BLOCKED_DEVICE until phone present; H20 NO-GO |

The authoritative atomic decomposition and frozen denominator are in
`WBS.md`; phase status here is a summary, not a second denominator.

Execution order is risk-first, not strictly numeric: MP06 and MP04 take
precedence because the operator observed a physical divergence. All phases stay
tracked.

## Known external references

- Michi Link frozen revision: `c21692c8a47e6d141df8d3a26fed619a1cc531ff`
- Contract label: `v1+r1.7.2+ml006-locked`
- Frozen Micro Server: `3511ecbdececd58ef68d1035aa75838cf807d1dd`
  (`michi-micro-server:r1.7.3.2-3511ecbdec`, lab container healthy)
- Physical Micro Server observed: `9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6`
  (ZimaOS, HTTPS 192.168.31.69:19443)
- Incident report `MS-PH10_PHYSICAL_PAIRING_INCIDENT_REPORT_R2.md` is not
  present in the workspace. The limitation is recorded; work proceeds from the
  operator report and observable evidence.

## Definitions of done

- Audit: finding has ID, severity, file/symbol, evidence, reproduction,
  root-cause status and acceptance test.
- Fix: regression test green, affected suites green, no security invariant
  weakened, committed on the authorized branch.
- Certification: evidence tied to the exact APK/commit and, where required, to
  the physical device and server.
- Sprint: all hardware-independent obligations closed; external blockers
  enumerated with the exact missing artifact or authorization.
