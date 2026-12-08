# Micro Server Handoff — MS-PH10 Mobile

Read-only observations. No server change is requested until a divergence is
reproduced from the Mobile side and attributed with evidence.

## Frozen reference

- Commit `3511ecbdececd58ef68d1035aa75838cf807d1dd`
- Image `michi-micro-server:r1.7.3.2-3511ecbdec`
- Lab `https://127.0.0.1:19743`, CA pinned; healthy 26 h at sprint preflight.

## Physical reference

- Commit `9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6`, ZimaOS,
  `https://192.168.31.69:19443`.
- `michi_id u-dgNXvsXBBf8d_aG9yl9nSvndNzat699lBJzte58JY`,
  `michi_home_id re2mWIDTQeIcidXf3Cs4hP5ell7sAJksz9XN7Yv28is`.
- SPKI `0PuN3hPVTvr+mG0DQPHYna+lhNJJLjoYSRKc0m0dnXs=`.
- Home QR enrollment from Mobile succeeded locally (anchor persisted); no
  membership request was observed because the tester did not press the button.
  Server-side membership state was not inspected.

## Findings / asks

| ID | Priority | Observation | Mobile evidence | Requested server evidence |
|---|---|---|---|---|
| SB-01 | Medium | `/server/info` has no `features.pair_start_v1`; Mobile maps absence to UNKNOWN, not UNSUPPORTED. | `ServerPinCapabilityPolicyTest` | Publish the capability when adopted; confirm semantics of `true`/`false` |
| SB-02 | Low | PIN only appears in `/pair/sessions` for pending+unexpired sessions; empty list before a real pair/start. | Lab runs | Optional WebUI copy explaining the window |
| SB-03 | None | No confirmed defect in the frozen pairing contract; start/confirm/wrong PIN/replay/429 behaved as specified. | `R1732PinLabTest`, `R1732PairingViewModelLabTest` | None |
| SB-04 | Info | Per-identity cap 4 and per-source cap 8 surface as generic 429 `Too many pairing requests. Please wait.` | `R1732PairingViewModelLabTest.test06` design | Document the caps in the public error contract; no code change required |

## Open question (D-002)

If the physical operator pressed «Solicitar membresía» and the server did not
show a pending request, capture on the server: request timestamp, path
`/api/v1/home/enrollment/request`, source IP, response status/code, and whether
the Home enrollment ledger contains the `client_michi_id`. Until then this
remains a Mobile-side investigation with a server-side evidence request, not a
blame assignment.

## Update 2026-12-06 (MS-PH10.3)

- Both the frozen server and the physical ZimaOS server expose 23 features and
  do **not** advertise `features.pair_start_v1`; `api_version` is `v1` and the
  identity scheme is `ed25519-blake3-v1`. Mobile therefore stays at UNKNOWN,
  never UNSUPPORTED, and never degrades automatically from Home to PIN.
- The physical server is reachable and reports commit `9e9ca6a1…`, exactly the
  frozen physical reference; the probe was read-only `/server/info`.
- Home enrollment is implemented by Mobile as two distinct operations:
  `POST /home/enrollment/request` and `GET /home/enrollment/{id}/status`.
  Mobile now emits sanitized `MichiInterop` events for start, response,
  persistence, approval, reconciliation and cancellation, correlated by a local
  operation id and pseudonymized origin. To locate the first divergent
  transition, correlate those timestamps with the server's request log.
- Concrete server evidence requested for the next physical attempt: request
  arrival (yes/no), HTTP status/code, whether a pending record was created, its
  `request_id`, and whether admin approval changed it. A request that never
  arrived and a request rejected by the server must not be conflated.
- No server change is requested from this repository. The server remains the
  authority for PIN display, membership approval and revocation.

## 2026-12-07 — MS-PH10.4 multiversion execution

Executed isolated K20.1 (`9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6`) and
K20.2 (`3ae87ea40e0be2e153d6481e75c66679b0da9367`) containers with separate
config/cache/music and fresh identities. Both report api v1, 23 features and no
`pair_start_v1`; Mobile treats the capability as UNKNOWN.

Real PIN flows passed against both: Ed25519 challenge start, admin PIN read,
wrong PIN rejection, correct confirmation, replay rejection, and typed 429.
Real Home flows also passed against both: enrollment request, admin approval,
membership persistence, authentication, and a protected playback read. Mobile
revision `5d55996b`; evidence in `DIFFERENTIAL_MATRIX.md` and
`EVIDENCE_INDEX.md`.

The physical Home divergence remains unattributed. The 2026-12-06 incident
still needs the server-side evidence listed above, especially whether
`/home/enrollment/request` arrived and which status/code was returned. Mobile now
persists a server-confirmed PIN credential without activating a cancelled
server selection; a late confirmation cannot change the active connection.

No server change is requested for this sprint. The next server-side evidence
requested is a sanitized request-arrival trace for one physical Home attempt.
