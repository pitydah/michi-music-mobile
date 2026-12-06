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
