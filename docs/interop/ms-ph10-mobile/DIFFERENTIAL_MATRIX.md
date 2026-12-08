# MS-PH10.4 — Multi-Version Differential Matrix

Mobile revision for every row: `5d55996b` on
`fix/r1732-physical-pairing-recovery`. Contract: `v1+r1.7.2+ml006-locked`.
Results are environment-specific; none is extrapolated to another server or to
H20.

## Environments

| Env | Revision | Reachability / evidence | Status |
|---|---|---|---|
| Frozen lab | `3511ecbdececd58ef68d1035aa75838cf807d1dd` | Docker `michi-micro-server:r1.7.3.2-3511ecbdec`, `https://127.0.0.1:19743`, pinned CA, healthy | USED |
| K20.1 lab | `9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6` | Docker `michi-micro-server:wui-k201-stage-9e9ca6a155`, isolated container `ms-ph104-k201`, `https://127.0.0.1:19744`, separate identity/config/cache | USED |
| K20.2 lab | `3ae87ea40e0be2e153d6481e75c66679b0da9367` | Docker `michi-micro-server:wui-k202-stage-3ae87ea40e`, isolated container `ms-ph104-k202`, `https://127.0.0.1:19745`, separate identity/config/cache | USED |
| Physical ZimaOS | `9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6` | `https://192.168.31.69:19443`, `/server/info` read on 2026-12-06 (api v1, 23 features, `pair_start_v1` absent) | READ-ONLY PROBE |

K20.1 and K20.2 were started on separate ports, mounts, databases, JWT secrets
and identities. Their `/server/info` responses carry distinct `server_id` and
`michi_id` values, so no state was shared. The frozen container and the physical
server were not stopped or modified.

## Matrix

| Area | Frozen `3511ecbd` | K20.1 `9e9ca6a1` | K20.2 `3ae87ea4` | Physical `9e9ca6a1` | Evidence / limitation |
|---|---|---|---|---|---|
| Discovery / server info | PASS by lab tests and `R1732PairingViewModelLabTest` | PASS: exact commit, api v1, 23 features, distinct identity | PASS: exact commit, api v1, 23 features, distinct identity | `/server/info` reachable, identity/commit match, Whisker+mDNS advertised | Physical was probed over HTTPS only; no LAN discovery packet capture today |
| `features.pair_start_v1` | ABSENT → UNKNOWN (attemptable, explicit choice) | ABSENT → UNKNOWN | ABSENT → UNKNOWN | ABSENT → UNKNOWN | `ServerFeatureTruthTest` 7/7; all servers expose the same 23 feature keys; SB-01 remains external |
| TLS/SPKI | PASS (pinned lab CA) | PASS: real pinned client completed the PIN and Home flows | PASS: real pinned client completed the PIN and Home flows | PASS on 2026-12-06 APK 945/952: displayed pin equals computed SPKI | No new physical run this sprint (no ADB) |
| PIN start / confirm / wrong PIN / 429 | PASS (production ViewModel + real client) | PASS: `R1732PinLabTest` 1/1, real Ed25519 start, admin PIN, wrong rejection, correct confirm, replay rejection, typed 429 | PASS: `R1732PinLabTest` 1/1 | NOT_RUN | Lab evidence only; physical PIN path is separate from Home |
| PIN cancel / expiry / revoke | PASS (expiry, admin cancel, revocation terminal) | Unit-covered only; not rerun against this server | Unit-covered only; not rerun against this server | NOT_RUN | `R1732PairingViewModelLabTest`; no extrapolation from unit tests |
| PIN ambiguous confirm | Mobile does not blind-retry; unknown-result copy | NOT_RUN | NOT_RUN | NOT_RUN | Remote reconciliation is BLOCKED_CONTRACT (F04) |
| Home QR scan / anchor | PASS (in-memory + production lab) | Unit-covered only; not rerun against this server | Unit-covered only; not rerun against this server | PASS 2026-12-06: anchor persisted, no crash | Physical repetition BLOCKED_DEVICE |
| Home membership request | PASS: request visible to admin, persisted pending | PASS: `R1732HomeMembershipLabTest` 2/2 | PASS: `R1732HomeMembershipLabTest` 2/2 | NOT_RUN: operator did not press the button in the observed session | Real production coordinator against each lab; physical server-side ledger not inspected |
| Home approval / rejection | PASS: approved membership verified; rejection terminal | PASS: approval, authentication and protected read; rejection terminal | PASS: approval, authentication and protected read; rejection terminal | NOT_RUN | Same lab suite |
| Home authentication + protected read | PASS: real pinned `/playback/state` read | PASS: real pinned protected read | PASS: real pinned protected read | NOT_RUN | Token alone is not accepted as evidence |
| Home revocation | PASS (authority/store tests) | Unit-covered only; not rerun against this server | Unit-covered only; not rerun against this server | NOT_RUN | — |
| Persistence / restart | PASS: pending and membership survive controller recreation and process-model restart | Unit-covered only; not rerun against this server | Unit-covered only; not rerun against this server | NOT_RUN | `MichiLinkTrustControllerTest` 33; registry durability 10/10 |
| SSE | PASS (handshake, reconnect, no replay, malformed events) | NOT_RUN | NOT_RUN | NOT_RUN | `EventClientTest`; physical SSE requires an authenticated session |
| Remote control | PASS (authority, reauth, queue, late-response fencing) | NOT_RUN | NOT_RUN | NOT_RUN | `PlaybackSessionManagerTest` 38; instrumented lab exists but no device |
| AirCat authorized | PASS (eligibility, token binding, trusted enrollment, grants) | NOT_RUN | NOT_RUN | NOT_RUN | `:aircat-transfer` suites green; not a real transfer against K20.x |
| AirCat unauthorized | PASS (implicit roles rejected, revoked/HTTP rejected, PIN-only rejected) | NOT_RUN | NOT_RUN | NOT_RUN | Same suites |
| Capability/contract errors | PASS (true/false/absent/null/invalid; service/strategy gates) | PASS: canonical booleans are strict; `pair_start_v1` absent | PASS: canonical booleans are strict; `pair_start_v1` absent | ABSENT capability verified | `ServerPinCapabilityPolicyTest` 7; `ServerFeatureTruthTest` 7; invalid string values are now CONTRACT_MISMATCH |

## Conclusions

1. K20.1 and K20.2 both complete the real PIN and Home membership flows with the
   production client and pinned TLS. The earlier "available, not run" state is
   closed for those rows.
2. The physical Home membership divergence remains unattributed: the observed
   session did not include a membership request. It is not evidence that the
   server accepted and lost a request.
3. No result here certifies the physical server, the phone, or H20. Rows marked
   NOT_RUN are limitations, not passes.
