# MS-PH10.3 — Multi-Version Differential Matrix

Mobile revision for every row: `4257549c` (functional code `2cc0f07d`) on
`fix/r1732-physical-pairing-recovery`. Contract: `v1+r1.7.2+ml006-locked`.
Results are environment-specific; none is extrapolated to another server or to
H20.

## Environments

| Env | Revision | Reachability / evidence | Status |
|---|---|---|---|
| Frozen lab | `3511ecbdececd58ef68d1035aa75838cf807d1dd` | Docker `michi-micro-server:r1.7.3.2-3511ecbdec`, `https://127.0.0.1:19743`, pinned CA, healthy | USED |
| Physical ZimaOS | `9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6` | `https://192.168.31.69:19443`, `/server/info` read on 2026-12-06 (api v1, 23 features, `pair_start_v1` absent) | READ-ONLY PROBE |
| K20.1 image | `9e9ca6a155…` | Image `michi-micro-server:wui-k201-stage-9e9ca6a155` present locally; not executed | AVAILABLE, NOT RUN |
| K202 candidate | `3ae87ea40e…` | Image `michi-micro-server:wui-k202-stage-3ae87ea40e` present locally; not executed | AVAILABLE, NOT RUN |

## Matrix

| Area | Frozen `3511ecbd` | Physical `9e9ca6a1` | Evidence / limitation |
|---|---|---|---|
| Discovery / server info | PASS by lab tests and `R1732PairingViewModelLabTest` | `/server/info` reachable, identity/commit match, Whisker+mDNS advertised | Physical was probed over HTTPS only; no LAN discovery packet capture today |
| `features.pair_start_v1` | ABSENT → UNKNOWN (attemptable, explicit choice) | ABSENT → UNKNOWN | `ServerFeatureTruthTest` 7/7; both servers have the same 23 feature keys; SB-01 remains external |
| TLS/SPKI | PASS (pinned lab CA) | PASS on 2026-12-06 APK 945/952: displayed pin equals computed SPKI | No new physical run this sprint (no ADB) |
| PIN start / confirm / wrong PIN / 429 | PASS (production ViewModel + real client) | NOT_RUN | Lab evidence only; physical PIN path is separate from Home |
| PIN cancel / expiry / revoke | PASS (expiry, admin cancel, revocation terminal) | NOT_RUN | `R1732PinLabTest`, `R1732PairingViewModelLabTest` |
| PIN ambiguous confirm | Mobile does not blind-retry; unknown-result copy | NOT_RUN | Remote reconciliation is BLOCKED_CONTRACT (F04) |
| Home QR scan / anchor | PASS (in-memory + production lab) | PASS 2026-12-06: anchor persisted, no crash | Physical repetition BLOCKED_DEVICE |
| Home membership request | PASS: request visible to admin, persisted pending | NOT_RUN: operator did not press the button in the observed session | Frozen `R1732HomeMembershipLabTest` 2/2; physical server-side ledger not inspected |
| Home approval / rejection | PASS: approved membership verified; rejection terminal | NOT_RUN | Same lab suite |
| Home authentication + protected read | PASS: real pinned `/playback/state` read | NOT_RUN | Same lab suite; token alone is not accepted as evidence |
| Home revocation | PASS (authority/store tests) | NOT_RUN | — |
| Persistence / restart | PASS: pending and membership survive controller recreation and process-model restart | NOT_RUN | `MichiLinkTrustControllerTest` 32; registry durability 8/8 |
| SSE | PASS (handshake, reconnect, no replay, malformed events) | NOT_RUN | `EventClientTest`; physical SSE requires an authenticated session |
| Remote control | PASS (authority, reauth, queue, late-response fencing) | NOT_RUN | `PlaybackSessionManagerTest` 38; instrumented lab exists but no device |
| AirCat authorized | PASS (eligibility, token binding, trusted enrollment, grants) | NOT_RUN | `:aircat-transfer` 34 suites green |
| AirCat unauthorized | PASS (implicit roles rejected, revoked/HTTP rejected, PIN-only rejected) | NOT_RUN | Same suites |
| Capability/contract errors | PASS (true/false/absent/null/invalid; service/strategy gates) | ABSENT capability verified | `ServerPinCapabilityPolicyTest` 7; `ServerFeatureTruthTest` 7 |

## Conclusions

1. There is no Mobile-side divergence in the frozen environment on the executed
   rows; the physical server exposes the same contract surface as the frozen one
   for `/server/info` and lacks the same optional capability.
2. The physical Home membership divergence remains unattributed: the observed
   session did not include a membership request. It is not evidence that the
   server accepted and lost a request.
3. No result here certifies the physical server, the phone, or H20.
