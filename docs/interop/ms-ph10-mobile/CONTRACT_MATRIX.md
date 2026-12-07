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

### Feature value matrix (Mobile interpretation)

| Wire value | `featureDeclaration` | `verifiedFeatures` | PIN policy |
|---|---|---|---|
| boolean `true` | ENABLED | included | SUPPORTED (after service/strategy gates) |
| boolean `false` | DISABLED | excluded | UNSUPPORTED |
| string `"true"` | INVALID (canonical) | excluded (strict booleans only) | CONTRACT_MISMATCH |
| string `"false"` | INVALID (canonical) | excluded (strict booleans only) | CONTRACT_MISMATCH |
| absent key | ABSENT | excluded | UNKNOWN, attemptable |
| explicit JSON `null` | INVALID | excluded | CONTRACT_MISMATCH |
| number / object / array / other string | INVALID | excluded | CONTRACT_MISMATCH |

`effectiveTokenRefresh` keeps historical precedence: `auth.token_refresh == true`
wins; otherwise the feature value is parsed strictly, so `"false"` or an invalid
declaration can never enable refresh. `verifiedFeatures` accepts only non-string
JSON primitives whose value is `true`; quoted strings never enter the effective
feature cache. It is `null` only when the `features` object is absent; an explicit
empty object clears cached features.

Home and AirCat capabilities are evaluated independently (`home_tls_spki_pinned`,
`aircat_authorize_v1`, `aircat_original_v1`). A PIN capability never grants Home
membership or AirCat permission.

## Error mapping invariants

- `401 PAIRING_PIN_MISMATCH` / `INVALID_PIN` → rejected, retry allowed while
  attempts remain; `429` → rate limited with Retry-After; `404 PAIRING_NOT_FOUND`
  (admin-cancelled) and `410 PAIRING_EXPIRED` → terminal EXPIRED; `409` already
  consumed → terminal; network/timeout → recoverable ERROR, no blind retry of
  non-idempotent confirm.
- PIN confirmation is single-flight; one session, one confirmation.
- PIN does not create Home membership or AirCat authorization.
- Home enrollment: `ENROLLMENT_NOT_FOUND`/`NOT_FOUND` on refresh → terminal
  expired; invalid anchor/name/roles → `INVALID_ARGUMENT` before any network;
  a live pending request with the same device name and roles is reused locally
  without a second `request` call; expired/malformed pending is never reused.
- Local cancellation cancels the Mobile wait/transport. It does not assert a
  remote cancellation: a server-confirmed PIN credential is still persisted to
  avoid an orphan, but the cancelled flow is not revived. No cancel endpoint is
  invented for Home enrollment.
- Pairing failure after sending confirm is ambiguous by contract: Mobile never
  auto-retries and reports that the server may hold an orphan pairing.
- Pairing errors are classified from typed exceptions and structural fields
  (`ServerError.code`, `RateLimited`, `SessionConflict`, `InvalidCredentials`,
  `PairingRequired`), never from substrings of a message. A bare HTTP 404 or a
  500 containing "410" is not a terminal pairing expiry.

## Mobile-observed server truth (2026-12-06)

| Environment | Revision | api_version | Features | `pair_start_v1` |
|---|---|---|---|---|
| Frozen lab | `3511ecbd` | v1 | 23 | absent |
| Physical ZimaOS | `9e9ca6a1` | v1 | 23 | absent |

Both advertise `aircat_original_v1`, `home_tls_spki_pinned` and
`aircat_authorize_v1` as true. Absence is not treated as incompatibility; PIN
remains attemptable only after explicit user choice.

## Pending contract questions

1. Home QR enrollment remains an explicit two-step flow (anchor, then
   membership request) in Mobile. Physical operator feedback is consistent with
   the anchor being mistaken for completed pairing, but no server-side request
   was observed. This is an interoperability/UX question, not a wire change.
2. `pair_start_v1` publication and server adoption (SB-01). Both observed
   servers omit it; Mobile keeps UNKNOWN and never degrades automatically.
3. Reconciliation semantics for an ambiguous PIN confirm after network loss and
   for a local credential-persist failure after server confirmation. Mobile
   fails closed and documents the orphan; a server-side lookup/idempotency
   contract is required (`BLOCKED_CONTRACT`).
4. Redirects: Mobile never follows a 3xx on bearer transports (SSE/raw
   downloads); server endpoints must answer directly. No contract change
   requested.
