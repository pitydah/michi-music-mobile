# MS-PH10 Mobile — Contract Matrix

## Frozen references

| Component | Revision | Notes |
|---|---|---|
| Michi Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` | Contract `v1+r1.7.2+ml006-locked`; must not be changed unilaterally |
| Micro Server frozen | `3511ecbdececd58ef68d1035aa75838cf807d1dd` | Docker `michi-micro-server:r1.7.3.2-3511ecbdec`; lab only |
| Micro Server physical | `9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6` | ZimaOS 192.168.31.69:19443; not modifiable here |

## Endpoints used by Mobile

| Method | Path | Auth | Expected semantics |
|---|---|---|---|
| GET | `/api/v1/server/info` | public | service/name/server_id/michi_id/public_key/auth/features |
| POST | `/api/v1/pair/start` | none (Ed25519 challenge) | 201 session_id/expires_at/attempts/server identity; 400 replay; 403 closed; 429 |
| POST | `/api/v1/pair/confirm` | none (session + PIN + identity) | 200 token/device_id; 401 wrong PIN; 403 key mismatch; 404 not found/cancelled; 409 consumed; 410 expired; 429 |
| GET | `/api/v1/pair/status` | public | pending/confirmed/expired/locked |
| GET | `/api/v1/pair/sessions` | admin HTTPS | PIN only for pending+unexpired; never exposed to pairing client |
| POST | `/api/v1/pair/sessions/{id}/cancel` | admin HTTPS | 200 cancelled; 409 if consumed |
| POST | `/api/v1/devices/revoke` | admin | `{device_id}`; revokes tokens and AirCat member |
| POST | `/api/v1/home/enrollment/challenge` | public + Home proof | Home-issued challenge bound to home_id/client identity |
| POST | `/api/v1/home/enrollment/request` | challenge PoP | 202 `{status:"pending", request_id, claim_token, expires_at}` |
| GET | `/api/v1/home/enrollment/{id}/status` | request id + claim token | pending/approved/rejected/expired; approved carries certificate |
| POST | `/api/v1/auth/challenge` | public + Home proof | device authentication challenge |
| POST | `/api/v1/auth/session` | membership + challenge PoP | verified Home session token; never over cleartext |
| GET | `/api/v1/playback/state` | device token or Home session | protected read used as the post-pairing proof |

## Capability negotiation (SB-01)

- Proposed new feature: `features.pair_start_v1: true|false`.
- Mobile mapping: `true → SUPPORTED`, `false → UNSUPPORTED`, absent → `UNKNOWN`,
  invalid/contradictory → `CONTRACT_MISMATCH`.
- UNKNOWN is attemptable only after an explicit user choice; absence is never
  proof of incompatibility and never triggers automatic Home→PIN degradation.
- TLS/SPKI/identity failure never falls back to PIN.

## Error mapping invariants

- `401 PAIRING_PIN_MISMATCH` / `INVALID_PIN` → rejected, retry allowed while
  attempts remain; `429` → rate limited with Retry-After; `404 PAIRING_NOT_FOUND`
  (admin-cancelled) and `410 PAIRING_EXPIRED` → terminal EXPIRED; `409` already
  consumed → terminal; network/timeout → recoverable ERROR, no blind retry of
  non-idempotent confirm.
- PIN confirmation is single-flight; one session, one confirmation.
- PIN does not create Home membership or AirCat authorization.

## Pending contract questions

1. Should Home QR enrollment automatically create a membership request, or is
   the explicit second step the intended contract? Current Mobile requires the
   explicit request; physical operator perceived it as incomplete pairing.
2. `pair_start_v1` publication and server adoption.
3. Reconciliation semantics for an ambiguous PIN confirm after network loss.
