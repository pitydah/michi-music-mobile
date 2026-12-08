# MS-PH10 Mobile — Test Matrix

Legend: PASS / PASS_HISTORICAL / FAIL / NOT_RUN / BLOCKED_DEVICE /
BLOCKED_SERVER / BLOCKED_CONTRACT / NOT_APPLICABLE / IN_FLIGHT.

All new counts below were executed on the sprint diff; none are inherited from
the baseline. Gradle runs use the managed wrapper. MS-PH10.3 runs belong to
workflow `c784510de5d156567dfb041ecbc0de7d`; MS-PH10.4 runs belong to
workflow `7038d466b88d628faa337bba7dea027b`.

## MS-PH10.4 (KR-15–KR-24)

| Area | Test | Status | Evidence |
|---|---|---|---|
| Stale confirmation cannot activate newer server | `SyncViewModelTest` 50/50 | PASS | run 0014; A-after-B and stale-persistence-failure regressions, no callback/global mutation |
| Structured PIN error classification | `SyncViewModelTest` KR21 cases | PASS | run 0003; bare 404 and 500-with-“410” stay ERROR; typed 410/404+code stay EXPIRED |
| Canonical boolean negotiation | `ServerFeatureTruthTest` 7/7 | PASS | run 0003; strings/numbers/null/object/array INVALID, only JSON booleans canonical |
| Transport lifecycle | `LinkClientTest` 46/46 | PASS | run 0003; double close no-op, injected engine stays open, SSE rejected after close, no redirect |
| Registry atomicity/read truth | `PairedDeviceRegistryTest` 10/10 | PASS | run 0003; concurrent two-instance saves keep both, corrupt blob never becomes empty |
| Diagnostics allowlists/terminality | `PairingDiagnosticsTest` 8/8 | PASS | runs 0005/0006; semantic paths/codes, injected secrets rejected, terminal event closes operation |
| K20.1 real PIN | `R1732PinLabTest` 1/1 | PASS | run 0008; Ed25519 start, admin PIN, wrong/correct/replay, typed 429 |
| K20.2 real PIN | `R1732PinLabTest` 1/1 | PASS | run 0010; same flow, isolated identity and rate-limit state |
| K20.1 Home membership | `R1732HomeMembershipLabTest` 2/2 | PASS | run 0012; request→approval→membership→authentication→protected read |
| K20.2 Home membership | `R1732HomeMembershipLabTest` 2/2 | PASS | run 0011; same flow, isolated identity |
| Broad JVM regression | all modules `./gradlew test` | PASS (environment-caveated) | Run 0017 on `95cd7491` and full app-normal run 0019 on `2e6cce12`: every executed suite passed; only `R1732PinLabTest > pairStart` hit the real frozen lab's `RateLimited(60s)`. Exact-HEAD CI `47948051366` on `27e479ab` passed all nine jobs. |

K20.1/K20.2 are disposable isolated containers on ports 19744/19745 with
distinct identities; frozen `3511ecbd` and physical ZimaOS were not modified.

## Automated (sprint, executed)

| Area | Test | Status | Evidence |
|---|---|---|---|
| PIN production path | `R1732PairingViewModelLabTest` 6/6 | PASS | run 0013, 675 s; real SyncViewModel + real LinkClient against frozen `3511ecb` |
| PIN unit/state | `SyncViewModelTest` 46/46 | PASS | run 0013; adds late-confirm-after-cancel persistence fence (`ca291ac9`) and D-009/MM10 persistence-failure copy |
| PIN transport | `R1732PinLabTest` 1/1 | PASS | run 0019 against the real lab; `pair/start` with the displayed PIN, server rate-limit respected (one transient 429 cleared by cooldown) |
| PIN capability policy | `ServerPinCapabilityPolicyTest` 7/7 | PASS | run 0011 |
| Feature truth | `ServerFeatureTruthTest` 7/7 | PASS | run 0011; adds explicit `null` → INVALID and excluded from verified features |
| Link transport | `LinkClientTest` 44/44 | PASS | run 0011; adds SSE redirect-no-follow |
| Discovery | `LinkDiscoveryTest` 11/11 | PASS | run 0010; duplicate announcement/expiry/re-announcement |
| Paired-device storage | `PairedDeviceRegistryTest` 8/8 | PASS | run 0013; failed commit, corrupt registry, migration preservation |
| Home trust controller | `MichiLinkTrustControllerTest` 33/33 | PASS | run 0018; cancellation, exception, late-result, pending reuse, typed recovery, poll window, UI-block truth, refresh-storage blocking |
| Home enrollment coordinator | `HomeEnrollmentCoordinatorTest` 23/23 | PASS | run 0018; anchor precedence, pending reuse, typed recovery, terminal diagnostics, fail-closed unreadable pending/membership |
| Home session authority | `HomeSessionAuthorityTest` 27/27 | PASS | run 0022; post-auth corrupt/unavailable store publishes no token; replaced certificate never keeps a lease |
| Home pairing route | `HomePairingDecisionTest` 7/7 | PASS | run 0022; corrupt/unreadable store routes to retry, never a new QR; absent still requires QR |
| Home membership store | `HomeMembershipStoreStateTest` 29/29 | PASS | run 0002; storage-state and sequence semantics |
| Home experience UI | `AirCatExperienceContentTest` 18/18 | PASS | run 0005; ambiguous recovery disables request, repairable error keeps it enabled |
| Diagnostics | `PairingDiagnosticsTest` 5/5 | PASS | run 0016; sanitization, pseudonymization, ring buffer |
| Remote playback | `PlaybackSessionManagerTest` 38/38 | PASS | run 0014; receiver epoch/endpoint fence |
| AirCat eligibility | `AirCatEligibilityPolicyTest` 14/14 | PASS | run 0014 |
| AirCat token binding | `AirCatSecurityTokenBindingTest` 6/6 | PASS | run 0014 |
| AirCat transfer module | 34 suites | PASS | run 0015; includes `AirCatTrustedEnrollmentPolicyTest` 16/16, `AirCatContractTest` 32/32, `AirCatSignedGrantSecurityTest` 42/42, `AirCatRecoveryAuthorizationPolicyTest` 15/15, `AirCatHomeSessionPeerTest` 5/5 |
| Home membership lifecycle (real server) | `R1732HomeMembershipLabTest` 2/2 | PASS | run 0014; request→admin approve→refresh→verified membership→authenticated protected playback read, plus terminal admin rejection; frozen `3511ecbd` |
| QR delivery | `QrScannerDeliveryTest` 6/6 | PASS_HISTORICAL | CameraX main-thread delivery and late-frame rejection; D05 audit found no regression |
| Broad JVM regression | all modules `./gradlew test` | PASS (environment-caveated) | sequence 0023 on final `4257549c`: normal variant had no failing suite; the only failing suite was `R1732PinLabTest` on the F-Droid task due to the real lab's `RateLimited(60s)`. Isolated retry 0019 passed; this is lab state, not code. Exact-HEAD CI is the authoritative variant gate. |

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
| Home membership request | NOT_RUN | Button not pressed by tester; open obligation (H03) |
| Membership approval + authenticated session | NOT_RUN | Depends on previous |
| Protected operation with Home session | NOT_RUN | Depends on approval |
| PIN pairing physical | NOT_RUN | Separate path; APK capability available |
| PIN wrong/correct/expiry/revocation physical | NOT_RUN | Lab PASS only |
| Home revocation physical | NOT_RUN | |
| CameraX 3 scans / 3 cancels / 3 reopenings | NOT_RUN | |
| Process death / reboot persistence | NOT_RUN | |
| Server reachability probe (read-only) | PASS | `GET /api/v1/server/info` at `9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6`, api v1, 23 features, `pair_start_v1` absent |
| ADB presence | BLOCKED_DEVICE | `adb devices` empty at sprint preflight and closeout; phone 26dfb91d absent |

## H20

NO-GO. No physical certification; automated evidence cannot promote it.

## MP03 capability negotiation (D-011 + D03)

| Check | Result | Evidence |
|---|---|---|
| `pair_start_v1: true` → SUPPORTED | PASS | `ServerPinCapabilityPolicyTest` 7/7 |
| `pair_start_v1: false` → UNSUPPORTED, not attemptable | PASS | same suite |
| capability absent → UNKNOWN, attemptable | PASS | same suite |
| invalid declaration → CONTRACT_MISMATCH, not attemptable | PASS | same suite |
| service/strategy gates win over declaration | PASS | same suite |
| feature truth rejects `"false"`, `"yes"`, numbers, objects, arrays | PASS | `ServerFeatureTruthTest` 7/7 |
| explicit `null` → INVALID, never verified | PASS | same suite |
| `verifiedFeatures` never includes quoted strings | PASS | same suite, `setOf("bool_true")` |
| `effectiveTokenRefresh` accepts only boolean/string true | PASS | same suite |

## C01 / KR-01 — enrollment cancellation and finalization

| Case | Result | Evidence |
|---|---|---|
| Wrong-source cancel does not cancel the active request | PASS | `MichiLinkTrustControllerTest` 33/33 |
| Active-source cancel clears only that source and global busy | PASS | same |
| Late result from a cancelled source cannot overwrite a newer source | PASS | same |
| Exception before response releases busy and next operation starts | PASS | same |
| Cancelled refresh/poll/auth cannot publish a late result | PASS | same |
| Repeated cancel is a no-op; double tap sends one request | PASS | same |
| Poll window exhaustion keeps durable pending visible | PASS | same |
| Ambiguous recovery states surface as explicit errors and no mutation | PASS | same |

## G01 adversarial audit

| Scope | Result | Evidence |
|---|---|---|
| Full sprint diff `695791ee..HEAD` (production files) | No blocking defect; one diagnostic gap fixed | `6bd54d4c`; this register D-012–D-023 |
| Consumers/producers review (controller, coordinator, ViewModel, registry, SSE, discovery, playback) | No new authorization or late-write defect beyond those fixed | WBS G01 row |
