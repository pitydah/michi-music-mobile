# MS-PH10 Mobile — Security Invariants

These invariants are release blockers. Any change that weakens one is rejected
regardless of test convenience.

## Transport

1. Sensitive operations require HTTPS. No cleartext fallback for pairing,
   Home enrollment, membership, tokens, or authenticated control.
2. Hostname verification stays enabled. No permissive `HostnameVerifier`.
3. Only an authorized private CA may be trusted, plus the debug lab CA injected
   through the existing `michiLabCa` Gradle property. Standard variants never
   embed the lab CA.
4. SPKI pinning stays mandatory for endpoints that advertise it. A pin mismatch
   is a terminal secure error, never a silent bypass.
5. No trust-all `TrustManager`, no disabling certificate validation, no
   accepting expired/revoked certificates.

## Identity and authorization

6. Pairing proves possession of the local Ed25519 identity; the server identity
   is verified against `michi_id`/`public_key` before a token is trusted.
7. A PIN-confirmed device token authorizes only the SERVER_CODE device role. It
   must not validate as a Home session, create Home membership, or grant AirCat
   authorization.
8. Home membership requires an approved, signed certificate rooted at the Home
   authority. A persisted anchor alone is not authentication.
9. Admin actions (PIN display, session cancel, device revoke, membership
   approval) require an admin session over HTTPS; Mobile must never obtain the
   admin PIN through an unauthorized path.
10. Revocation is terminal for the revoked credential. No silent re-pair, no
    cached-token resurrection, no fallback to another modality.
11. Responses from another server, endpoint, identity or expired pairing epoch
    are rejected before any state or persistence write.

## Storage and logs

12. Tokens, PINs, claim tokens, private keys and full enrollment QR payloads are
    never written to Git, logs, analytics or crash reports.
13. Identity keys live in the Android Keystore/encrypted storage; membership
    and device registry writes are atomic and fail closed.
14. Diagnostic identifiers are pseudonymized (hashed/truncated session or
    request ids); no personal data beyond what the contract requires.

## Verification

- `rg` audit for `trustAll`, `ALLOW_ALL`, `HostnameVerifier`, empty pin,
  cleartext base URLs, and secret logging is part of MP08.
- Pinned-CA debug variants are recorded by SHA-256 of the embedded PEM.
- Physical TLS evidence must name the exact server commit and SPKI value.
