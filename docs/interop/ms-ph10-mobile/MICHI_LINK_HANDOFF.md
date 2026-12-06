# Michi Link Handoff — MS-PH10 Mobile

Contract reference: `v1+r1.7.2+ml006-locked`
Frozen revision: `c21692c8a47e6d141df8d3a26fed619a1cc531ff`

## Canonical pairing semantics used by Mobile

- `pair/start` returns the session id, expiry, attempts, server `michi_id` and
  public key. Mobile verifies the server identity against the expected peer
  before showing the PIN prompt.
- `pair/confirm` is single-use. `401 PAIRING_PIN_MISMATCH` is retryable while
  attempts remain. `404 PAIRING_NOT_FOUND` (administratively cancelled) and
  `410 PAIRING_EXPIRED` are terminal; Mobile clears the session and requires a
  new start.
- `429` carries `Retry-After` where the server emits it; UI copy shows the
  retry window.
- PIN is never returned to the pairing client; only the admin HTTPS session
  listing exposes it for pending, unexpired sessions.

## Capability negotiation (SB-01)

Proposed additive feature: `features.pair_start_v1: boolean`.

| Advertised | Mobile state | Behavior |
|---|---|---|
| `true` | SUPPORTED | canonical pairing allowed |
| `false` | UNSUPPORTED | canonical pairing not offered |
| absent | UNKNOWN | explicit user choice only; never automatic fallback |
| invalid/contradictory | CONTRACT_MISMATCH | fail closed, explain |

This preserves backward compatibility: absence does not mean the server lacks
the endpoint; it means the capability is not negotiated.

## Questions for the Link contract owner

1. Confirm that `PAIRING_NOT_FOUND` from an admin cancellation is terminal and
   distinct from a transient 404.
2. Define reconciliation for an ambiguous confirm (response lost after server
   commit). Mobile currently does not blind-retry; it directs the user to
   restart pairing. Is a status/poll reconciliation authorized?
3. Confirm Home enrollment is intentionally a two-step flow (anchor → explicit
   membership request → admin approval) and document the operator-facing
   sequence so clients do not present enrollment as completed pairing.
4. Document device roles accepted at enrollment; Mobile requests
   `mobile_player`, `remote_controller`, `sync_client`.

No contract mutation is performed from this repository.
