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

## Update 2026-12-06 (MS-PH10.3)

### Capability value semantics (verified in Mobile)

| Wire value of `features.pair_start_v1` | Mobile declaration | Policy result |
|---|---|---|
| `true` (JSON boolean) | ENABLED | SUPPORTED |
| `false` (JSON boolean) | DISABLED | UNSUPPORTED |
| `"true"` / `"false"` / `"TRUE"` / `"FALSE"` (string) | INVALID (canonical) | CONTRACT_MISMATCH, fail closed |
| absent | ABSENT | UNKNOWN, attemptable only after explicit user choice |
| `null` | INVALID | CONTRACT_MISMATCH, fail closed |
| number / object / array / other string | INVALID | CONTRACT_MISMATCH, fail closed |

MS-PH10.4/KR-17: `featureDeclaration` (used for `pair_start_v1`) now accepts
only JSON booleans. `verifiedFeatures` also accepts only non-string JSON
primitives whose value is `true`, so a quoted `"true"` cannot enter the effective
feature cache. Legacy string tolerance remains only in the explicit
`effectiveTokenRefresh` fallback; it never enables the canonical PIN capability.
A syntactically valid but unknown diagnostic path or code is replaced by a
placeholder, never logged verbatim.

An explicit `null` never enables anything. `effectiveTokenRefresh` keeps the
historical `auth.token_refresh` precedence and its boolean-or-string parsing for
the feature fallback; it is the only remaining legacy-tolerant field.

### Ambiguous confirmation and cancellation (asks)

1. Confirm whether a lost `pair/confirm` response may be reconciled by a
   read-only status call. Mobile does not blind-retry a non-idempotent confirm;
   it reports that the server may have committed and asks the operator to
   inspect devices. A contract-sanctioned reconciliation endpoint/state would
   remove that ambiguity.
2. Define cancellation authority: a local UI cancel stops the local wait and
   closes the transport, but a server that already committed stays committed.
   Mobile persists such a confirmation when it arrives (no orphan) but does not
   revive the cancelled flow or publish PAIRED over a newer attempt.
3. State whether admin cancellation (`404 PAIRING_NOT_FOUND`) and expiry
   (`410`) are guaranteed terminal and distinct from transient 404.
4. Document the per-identity (4) and per-source (8) pairing caps and the typed
   429 payload; Mobile currently treats a missing `Retry-After` as "wait before
   retrying".
5. Home enrollment is two-step (anchor → request → approval → authentication).
   Confirm this is intentional and publish the operator-facing sequence.
6. `SB-01` remains open: neither the frozen nor the physical server publishes
   `pair_start_v1`. This is a contract/adoption gap, not a Mobile defect.

All asks are additive; no wire change is made by Mobile.
