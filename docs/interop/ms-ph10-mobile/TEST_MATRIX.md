# MS-PH10 Mobile — Test Matrix

Legend: PASS / PASS_HISTORICAL / FAIL / NOT_RUN / BLOCKED_DEVICE /
BLOCKED_SERVER / BLOCKED_CONTRACT / NOT_APPLICABLE.

## Automated (executed at baseline)

| Area | Test | Status | Evidence |
|---|---|---|---|
| PIN production path | `R1732PairingViewModelLabTest` 6/6 | PASS (2026-12-06) | 676.6 s; real SyncViewModel + real LinkClient vs frozen `3511ecb`; XML under `app/build/test-results/testNormalDebugUnitTest/` |
| PIN unit/state | `SyncViewModelTest` 45/45 | PASS (2026-12-06) | includes `MM05` cancelled-session terminal, `MM10` persistence failure visible, `MM11` second-server active transport; workflow `af2a78a753b1f166a4dfa2bcecabdd7c` run 0011 |
| PIN transport | `R1732PinLabTest` | PASS_HISTORICAL | LinkClient-level lab evidence, pre-ViewModel suite |
| PIN capability policy | `ServerPinCapabilityPolicyTest` | PASS | SUPPORTED/UNKNOWN/UNSUPPORTED/CONTRACT_MISMATCH |
| Home trust restoration | `MichiLinkTrustControllerTest` 18/18 | PASS (2026-12-06) | workflow `af2a78a753b1f166a4dfa2bcecabdd7c`; four new D-008 tests |
| Home membership lifecycle | `R1732HomeMembershipLabTest` 2/2 | PASS (2026-12-06) | production coordinator vs frozen `3511ecb`; request→admin approve→refresh→authenticated protected read; admin reject terminal; workflow `af2a78a753b1f166a4dfa2bcecabdd7c` |
| Home experience package | `devices.aircat.experience.*` 70/70 | PASS (2026-12-06) | same workflow; no failures/errors |
| QR delivery | `QrScannerDeliveryTest` 6/6 | PASS | CameraX main-thread delivery and late-frame rejection |
| Broad JVM regression | all modules JVM | PASS_HISTORICAL | TH01 certified run |

## Lab cases mapped to obligations

| Case | Scenario | Status |
|---|---|---|
| PIN-07 | 5-minute expiry → terminal EXPIRED | PASS (production ViewModel) |
| PIN-08 | Admin cancellation → terminal EXPIRED | PASS (production ViewModel; physical UI cancel BLOCKED_DEVICE) |
| PIN-09 | Two concurrent identities isolated | PASS (production ViewModel) |
| PIN-10 | Start limiter 10 admitted, 11th typed 429; confirm limiter | PASS |
| PIN-11 | Exact nonce replay rejected | PASS (LinkClient production transport) |
| PIN-12 | PIN never exposed by pair/start | PASS |
| PIN-13 | PIN token is not a Home session | PASS (production ViewModel) |
| PIN-14 | Admin revocation → protected read unauthorized, no silent re-pair | PASS (production ViewModel) |

## Physical (2026-12-06, APK 945, ZimaOS `9e9ca6a`)

| Case | Status | Notes |
|---|---|---|
| Install/upgrade preserving data | PASS | Installed base.apk SHA-256 equals repo ZimaOS-CA 945 variant |
| Home QR scan + anchor persistence | PASS | `michi_aircat_home_anchors_secure.xml` written; no crash |
| TLS/SPKI pin match | PASS | Displayed pin `0PuN3hPVTvr+m…` equals computed SPKI |
| Home membership request | NOT_RUN | Button not pressed by tester; open obligation |
| Membership approval + authenticated session | NOT_RUN | Depends on previous |
| Protected operation with Home session | NOT_RUN | Depends on approval |
| PIN pairing physical | NOT_RUN | Separate path; APK capability available |
| PIN wrong/correct/expiry/revocation physical | NOT_RUN | Lab PASS only |
| Home revocation physical | NOT_RUN | |
| CameraX 3 scans / 3 cancels / 3 reopenings | NOT_RUN | |
| Process death / reboot persistence | NOT_RUN | |
| ADB presence | BLOCKED_DEVICE at sprint preflight | phone 26dfb91d absent |

## H20

NO-GO. No physical certification; automated evidence cannot promote it.

## MP03 capability negotiation (D-011)

| Check | Result | Evidence |
|---|---|---|
| `pair_start_v1: true` → SUPPORTED | PASS | `ServerPinCapabilityPolicyTest` 7/7 |
| `pair_start_v1: false` → UNSUPPORTED, not attemptable | PASS | same suite |
| capability absent → UNKNOWN, attemptable | PASS | same suite |
| invalid declaration → CONTRACT_MISMATCH, not attemptable | PASS | same suite |
| service/strategy gates win over declaration | PASS | same suite |
| feature truth rejects `"false"`, `"yes"`, numbers, objects, arrays | PASS | `ServerFeatureTruthTest` 6/6 |
| `effectiveTokenRefresh` accepts only boolean/string true | PASS | same suite |

## C01 / KR-01 — enrollment cancellation isolation

| Case | Result | Evidence |
|---|---|---|
| Wrong-source cancel does not cancel the active request | PASS | `MichiLinkTrustControllerTest` 21/21 |
| Active-source cancel clears only that source and global busy | PASS | same |
| Late result from a cancelled source cannot overwrite a newer source | PASS | same |
