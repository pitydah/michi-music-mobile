# R1.7.3.2 Physical Pairing — Micro Server Backlog

Read-only review against commit `3511ecbdececd58ef68d1035aa75838cf807d1dd`.
No server file was modified. Findings are separated by confidence.

## SB-01 — `/server/info` has no explicit canonical pairing-start capability

- Type: contract/diagnostic gap (not a confirmed server defect)
- Severity: medium
- Examined commit: `3511ecbdececd58ef68d1035aa75838cf807d1dd`
- Expected contract: a client should be able to distinguish a server that
  implements `POST /api/v1/pair/start` from an older `SERVER_CODE` server that
  only supports an administrator-generated legacy QR.
- Observed: `/server/info` advertises `service=michi-micro-server`,
  `api_version=v1`, `auth.strategy=SERVER_CODE`, but no pairing-start flag.
  The route itself is public and works.
- Impact: Mobile can only attempt the canonical PIN flow and keep a legacy QR
  fallback. This is safe but not negotiation-driven.
- Reproduction: read `GET /api/v1/server/info`; inspect `features` and `auth`.
- Proposed correction: add a boolean capability such as
  `features.pair_start_v1` (or a versioned `auth.auth_methods` entry) and
  advertise it only when the route is enabled.
- Acceptance: an older server without the flag is classified as legacy-only;
  a definitive server with the flag is classified as canonical-PIN capable.
- Mobile handling now: `ServerPinCapabilityPolicy` uses
  `service + api_version + SERVER_CODE`, and a failed start keeps legacy QR
  available.

## SB-02 — PIN sessions are empty until the client actually calls pair/start

- Type: observed behavior / diagnostic improvement
- Severity: low
- Expected: `GET /api/v1/pair/sessions` lists sessions started by a client.
- Observed: during the physical test the list was empty because Mobile crashed
  at QR scan / never opened a PIN session. The server route is not at fault;
  after the Mobile fix, the real `pair/start` session appears and its PIN is
  readable through the authorized HTTPS admin endpoint.
- Impact: operators may interpret an empty list as a server failure.
- Proposed correction (optional): WebUI copy that distinguishes "no client has
  started a session" from "session pending" and from "server unavailable".
- Acceptance: the UI states why the list is empty without implying a broken
  PIN generator.

## SB-03 — No confirmed defect in the frozen pairing contract

- `POST /api/v1/pair/start` accepted an Ed25519 challenge and returned
  `session_id`, `expires_at`, `attempts_remaining`, `server_michi_id` and
  `server_public_key`.
- The PIN was not present in the start response.
- The PIN was readable only through the authorized HTTPS admin session list.
- Confirm, wrong PIN, replay rejection and rate limiting behaved as tested by
  `R1732PinLabTest`.
- No server change is requested for this path.
