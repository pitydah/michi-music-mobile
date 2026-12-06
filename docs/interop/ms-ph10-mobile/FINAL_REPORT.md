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
- Defects: 1 verified/fixed (D-001), 1 fixed pending release CI (D-008), 5 open
  hypotheses, 0 open confirmed.
- Tests executed this sprint: baseline suites re-used; D-008
  `MichiLinkTrustControllerTest` 18/18, `devices.aircat.experience.*` 70/70,
  and MP06 `R1732HomeMembershipLabTest` 2/2 against the frozen lab.
  New runs recorded in `TEST_MATRIX.md`.
- PASS / FAIL / NOT_RUN / BLOCKED are reported from executed evidence only.

## C. Technical changes

| ID | Root cause | File / symbol | Fix | Test | Commit |
|---|---|---|---|---|---|
| D-001 | `PAIRING_NOT_FOUND` not in terminal set | `SyncViewModel.canonicalPairingFailure` | add code to EXPIRED set, clear session | `MM05`, lab `test02` | `7993ad5d` |
| D-008 | Trust screen rebuilt enrollment from defaults, single slot, first-source fallback | `MichiLinkTrustController.load` / models / content | hydrate durable pending/membership per source, source-scoped intents | `MichiLinkTrustControllerTest` 18/18 | `2e6e7872` |

## D. Git state

- Branch `fix/r1732-physical-pairing-recovery`, base `983a28c5`.
- Functional HEAD `2e6e7872` (D-008); previous functional `7993ad5d`; docs
  HEAD `cef2f985` plus this ledger commit.
- PR #36 OPEN, draft, not merged. No master change. No force-push.

## E. APK delivery

Candidate 947 (four variants, versionCode 947) built from `2e6e7872`; 945, 943
and 941 preserved. Hashes and install procedure in `APK_DELIVERY.md`.

## F. Inter-repository handoff

See `MICRO_SERVER_HANDOFF.md` and `MICHI_LINK_HANDOFF.md`. Open items: SB-01
capability, D-002 membership request evidence, ambiguous-confirm reconciliation,
documented per-identity/per-source caps.

## G. Verdict

`MOBILE_MS_PH10_DEVELOPMENT_IN_PROGRESS`. H20 NO-GO. Do not read automated
evidence as physical certification.
