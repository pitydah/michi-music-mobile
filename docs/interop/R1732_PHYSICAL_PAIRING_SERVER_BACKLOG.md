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
  `R1732PinLabTest` and the production-path `R1732PairingViewModelLabTest`.
- No server change is requested for this path.

## SB-04 — Per-identity/per-source PIN session caps surface as a generic 429

- Type: observed behavior / documentation gap (not a confirmed defect)
- Severity: low
- Examined commit: `3511ecbdececd58ef68d1035aa75838cf807d1dd`
- Observed: `POST /api/v1/pair/start` also enforces
  `MAX_SESSIONS_PER_IDENTITY = 4` and `MAX_SESSIONS_PER_SOURCE = 8` in the
  vendored pairing registry. Reaching either cap returns the same
  `429 RateLimited` and `Retry-After: 60` as the per-IP route limiter, with the
  message `Too many pairing requests. Please wait.` (the route limiter uses a
  different message).
- Impact: a client that starts several sessions without confirming or cancelling
  them can be throttled even below the documented 10 starts/min. This is safe
  server behavior; it complicated the start-limiter lab test until each
  successful session was administratively cancelled.
- Proposed correction (optional): document the caps in the pairing contract or
  expose a distinct error code/message for capacity versus rate limiting.
- Acceptance: a client can distinguish capacity saturation from a per-IP rate
  limit and act accordingly.
- Mobile handling now: no change. The production flow starts one session at a
  time and the lab test cancels each created session.
