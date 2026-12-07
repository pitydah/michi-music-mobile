# MS-PH10 Mobile — Final Report

Sprint: MS-PH10.3 — persistent completion, corrective hardening and
interoperability closure.
Status: local implementation and automated certification complete; physical
certification remains blocked by device availability.
Verdict: `MS_PH103_LOCAL_IMPLEMENTATION_COMPLETE` and
`MS_PH103_AUTOMATED_CERTIFICATION_PASS` (exact-HEAD CI run `47725625167`).
`MS_PH103_PHYSICAL_CERTIFICATION_PASS` and `INTEROPERABILITY_H20_PASS` are NOT
claimed.

## A. Initial vs final state

| Item | Initial (`695791ee`) | Final (`4257549c`) |
|---|---|---|
| Functional scope | C01/KR-01 cancellation isolation plus partial KR-02 | Blocks A–G implemented; Block H delivery |
| Sprint commits | 0 | 13 (12 code/docs + baseline C01 already pushed) |
| Diff | 17 commits / 37 files vs master | +13 commits / 42 files, +3,292/−340 |
| APK | 952 from `7208745f` | 967 from `4257549c` (`2cc0f07d` code) |
| CI | run `47693969964` 9/9 on `695791ee` | run `47725625167` on `4257549c`, 9/9 |
| Defects | D-001 verified; D-002–D-007 hypotheses | 20 fixed, 4 verified, 1 hypothesis (D-002 physical-only) |
| WBS | none | `WBS.md`: 39 obligations, 39.0 denominator, 35 DONE + C05 DONE_LOCAL |

## B. Development totals

Frozen WBS denominator: 39 atomic obligations. Realizable denominator: 38
(everything except H03, physical-only). Completed: 35 + C05 local protection
(DONE_LOCAL). Remaining at report time: G04/H01/H02, all executed in this
delivery; H03 is `BLOCKED_DEVICE`.

- Realizable development: 38/38 after delivery (100%).
- Global development including contractual/physical certification: not 100%.
  Open external obligations: SB-01 (servers do not publish `pair_start_v1`),
  PIN ambiguous-result reconciliation (`BLOCKED_CONTRACT`), physical Micro
  Server membership evidence.
- Automated certification: exact-HEAD CI 9/9 plus 39 new regression tests.
- Physical certification: 0/1 (no ADB device).
- Integral certification: NOT CLAIMED; H20 NO-GO.

## C. Defect register

`DEFECT_REGISTER.md` contains 25 entries: 20 FIXED, 4 VERIFIED, 1 HYPOTHESIS
(D-002, physical Home request not observed). Reproduced defects were fixed and
covered by tests; D-002 stays a hypothesis because the physical press/request
was never observed and H03 is blocked.

| ID | Result |
|---|---|
| D-001 | VERIFIED (terminal `PAIRING_NOT_FOUND` handling, APK 945) |
| D-002 | HYPOTHESIS — physical Home request not observed; frozen-lab flow proves the production path |
| D-003 | FIXED — anchor validation precedence before pending lookup |
| D-004 | FIXED — sanitized pairing diagnostics and ADB procedure |
| D-005 | FIXED — actionable Home/PIN failure copy |
| D-006 | FIXED — polling-window truth and durable pending reuse |
| D-007 | FIXED — concurrency-safe discovery ledger |
| D-008–D-011 | VERIFIED in APK 952 / CI `47693969964` |
| D-012 | FIXED — exception/cancellation could leave enrollment busy stuck |
| D-013 | FIXED — late canceled result could overwrite a newer operation |
| D-014 | FIXED — recovery collapsed corrupt/unreadable storage into absence |
| D-015 | FIXED — late PIN confirm could revive a cancelled flow |
| D-016 | FIXED — SSE bearer transport followed redirects |
| D-017 | FIXED — `apply()`/corrupt registry could lose paired devices |
| D-018 | FIXED — discovery map race |
| D-019 | FIXED — stale receiver command after endpoint change |
| D-020 | FIXED — scheduling failure crashed or left phantom progress |
| D-021 | FIXED — duplicate Home pending request |
| D-022 | FIXED — STARTED diagnostic without terminal event |
| D-023 | FIXED — request action offered in ambiguous recovery |
| D-024 | FIXED — fail-open pending/membership reads before network |
| D-025 | FIXED — corrupt store routed to a new QR (destructive re-link) |

## D. KR-01–KR-14

| KR | State | Evidence |
|---|---|---|
| KR-01 C01 cancellation isolation | DONE | controller ownership tests; `695791ee`, `0424aee0` |
| KR-02 integral fencing | DONE | A01 audit + finalizer; `0424aee0` |
| KR-03 PIN credential reconciliation | DONE_LOCAL / BLOCKED_CONTRACT | persist and late-confirm protections; remote reconciliation handoff |
| KR-04 strict contract negotiation | DONE | D-011 + explicit-null test; `9a3e1afa` |
| KR-05 storage error classification | DONE | `c25f973a`, `2cc0f07d`; typed reads everywhere |
| KR-06 WorkManager scheduling | DONE | `11ae8b68`; enqueue guard + diagnostics |
| KR-07 structured observability | DONE | `6b3b4e1f`, `6bd54d4c`; allowlist logger |
| KR-08 multi-version convergence | DONE (bounded) | `DIFFERENTIAL_MATRIX.md`; frozen + physical probe |
| KR-09 exception/busy safety | DONE | `0424aee0`; `launchEnrollment` finalizer |
| KR-10 late persistent effects | DONE | `0424aee0`, `ca291ac9`, `bb03793f` |
| KR-11 post-cancel reconciliation | DONE | pending reuse/recovery; no invented cancel endpoint |
| KR-12 uniform finalization | DONE | publish→finish uniformly; `0424aee0` |
| KR-13 concurrency coverage | DONE | 39 new tests; deterministic gates/barriers |
| KR-14 coherent final docs | DONE | this report + WBS/checkpoint/evidence |

## E. D-002–D-007

Table above. D-002 remains the only open hypothesis; all others are fixed with
regression tests. D-002 can only be resolved with the physical phone and server
evidence (H03).

## F. MP00–MP20

See `MASTER_PLAN.md` and `WBS.md`. MP00–MP14, MP16–MP19 are DONE; MP15 is
physical/integral and remains BLOCKED_DEVICE; MP20 NO-GO. No phase is marked
DONE on documentary evidence alone.

## G. Tests

- 39 new `@Test` methods across controller, coordinator, authority, decision,
  diagnostics, registry, discovery, transport and UI suites.
- Counts: controller 33, coordinator 23, membership store 29, SyncViewModel 46,
  authority 27, decision 7, diagnostics 5, AirCat UI 18, PlaybackSessionManager
  38, eligibility 14, token binding 6, registry 8, discovery 11, LinkClient 44,
  feature truth 7, PIN policy 7, pairing lab 6, Home membership lab 2 (real
  frozen server), `:aircat-transfer` 34 suites.
- Broad 0023 on final `4257549c`: normal variant had no failing suite; only
  `R1732PinLabTest` on the F-Droid task hit the real lab's `RateLimited(60s)`.
  Isolated retry 0019 passed; classified environment, not code.
- Exact-HEAD CI `47725625167`: all nine jobs success (Lint, Unit Normal, Unit
  F-Droid, Room Migrations, Build Normal, Build F-Droid, Instrumented API 36,
  UI7 Release Gate, Quality Gate).
- MISSING/BLOCKED: physical matrix (H03), H20 integral certification.

## H. Adversarial audits

G01 reviewed the full `695791ee..HEAD` production diff and found one
terminal-diagnostic gap (D-022, fixed `6bd54d4c`). G03 reviewed consumers and
producers and found fail-open pending/membership reads (D-024, `6a586c48`) and a
destructive re-link route (D-025, `2cc0f07d`). D05 CameraX, E01 SSE and E03
AirCat audits found no additional realizable defect; only the SSE redirect
hardening was applied (`9a3e1afa`).

## I. Interoperability convergence

- Frozen Micro Server `3511ecbd`, K20.1 `9e9ca6a1`, Michi Link `c21692c8`,
  contract `v1+r1.7.2+ml006-locked`; external repositories read-only.
- Both observed servers expose api v1 and 23 features; `pair_start_v1` is absent
  on both, so UNKNOWN/attemptable behavior is correct.
- `MICRO_SERVER_HANDOFF.md` requests request-arrival evidence, status/code and
  pending record for the physical divergence.
- `MICHI_LINK_HANDOFF.md` asks for ambiguous-confirm reconciliation, local vs
  remote cancellation authority, terminal 404/410 semantics and capability
  publication. No wire change was adopted unilaterally.
- `DIFFERENTIAL_MATRIX.md` records each row's Mobile SHA, server SHA, contract,
  result and limitation; no extrapolation across environments.

## J. Delivery

- Branch `fix/r1732-physical-pairing-recovery`; PR #36 OPEN draft, not merged.
- Local/remote HEAD `4257549c` plus this documentation update.
- APK 967 in `build/verification/ms-ph103-967/`: Normal
  `aa5f75ca…93d3a` (264,257,958), F-Droid `9bfbeba3…5279`
  (259,419,424), ZimaOS-CA `2cf017e7…0bbeb` (264,258,028), frozen-lab-CA
  `50241b5d…f170b` (264,258,028). Signer
  `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- APK 952 and earlier remain preserved.
- Install: `adb install -r` (preserves data); exact commands in
  `APK_DELIVERY.md`.

## K. Verdict and residual obligations

`MS_PH103_LOCAL_IMPLEMENTATION_COMPLETE` and
`MS_PH103_AUTOMATED_CERTIFICATION_PASS`. `MS_PH103_PHYSICAL_RETEST_FAILED` is
NOT claimed (no retest was possible); `MS_PH103_PHYSICAL_CERTIFICATION_PASS`,
`MS_PH103_BLOCKED_EXTERNAL_DEPENDENCIES` as a global verdict, and
`INTEROPERABILITY_H20_PASS` are NOT claimed.

Residual obligations: H03 physical matrix (`BLOCKED_DEVICE`), physical Micro
Server membership evidence (D-002), PIN ambiguous-result reconciliation
(`BLOCKED_CONTRACT`), SB-01 capability publication, and H20 integral
certification. These are external/physical, not local development gaps.
