# MS-PH10 Mobile — Final Report (living)

Status: IN_PROGRESS — this file becomes the terminal report at sprint close.
Verdict: `MOBILE_MS_PH10_DEVELOPMENT_IN_PROGRESS`

## A. Executive summary

Initial state: Mobile had a certified hardware-independent TH01 pairing
increment (APK 945, CI 9/9) and one physical Home QR enrollment with a persisted
anchor against ZimaOS `9e9ca6a`, but no membership request/approval, no physical
PIN flow, and an operator report that the server did not reflect the pairing.
H20 was and remains NO-GO.

This sprint is re-auditing the full interoperability chain, prioritizing the
Home membership divergence, then the state machine, discovery, transport and
control paths. Findings and fixes are appended as they are verified.

## B. Metrics (provisional denominators)

- Phases: 21 (MP00–MP20). Completed: MP00 baseline, MP01 in progress.
- Obligations: enumerated in `MASTER_PLAN.md`; denominator will be frozen after
  the MP01 inventory.
- Defects: 1 verified/fixed (D-001), 6 open hypotheses, 0 open confirmed.
- Tests executed this sprint: baseline suites re-used; new runs recorded in
  `TEST_MATRIX.md`.
- PASS / FAIL / NOT_RUN / BLOCKED will be reported from executed evidence only.

## C. Technical changes

| ID | Root cause | File / symbol | Fix | Test | Commit |
|---|---|---|---|---|---|
| D-001 | `PAIRING_NOT_FOUND` not in terminal set | `SyncViewModel.canonicalPairingFailure` | add code to EXPIRED set, clear session | `MM05`, lab `test02` | `7993ad5d` |

## D. Git state

- Branch `fix/r1732-physical-pairing-recovery`, base `983a28c5`.
- Functional HEAD `7993ad5d`; docs HEAD `cef2f985`; this sprint's commits will
  be appended.
- PR #36 OPEN, draft, not merged. No master change. No force-push.

## E. APK delivery

Baseline 945 preserved (four variants). Any new candidate is documented in
`APK_DELIVERY.md` with hashes and install procedure.

## F. Inter-repository handoff

See `MICRO_SERVER_HANDOFF.md` and `MICHI_LINK_HANDOFF.md`. Open items: SB-01
capability, D-002 membership request evidence, ambiguous-confirm reconciliation,
documented per-identity/per-source caps.

## G. Verdict

`MOBILE_MS_PH10_DEVELOPMENT_IN_PROGRESS`. H20 NO-GO. Do not read automated
evidence as physical certification.
