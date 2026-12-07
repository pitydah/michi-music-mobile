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

## Response ownership and late effects

15. Bearer-bearing transports (SSE, raw downloads, authenticated APIs) never
    follow HTTP redirects. A 3xx on these paths is a failed handshake, not a new
    origin to trust with the Authorization header.
16. Only one PIN confirmation may be in flight. A confirmation response that
    arrives after cancellation may persist the already-confirmed credential to
    avoid a server-side orphan, but it must not revive the cancelled flow,
    overwrite a newer session, or clear another operation's state. A late
    receiver command is dropped when the session epoch or active endpoint
    changed.

## Storage and recovery

17. Registry and membership writes must be committed (`commit()`, not
    fire-and-forget `apply()`) before the UI claims success. An unreadable or
    corrupt registry is preserved and reported; it is never read as empty and
    then overwritten by a save or migration.
18. Recovery distinguishes absent, valid, corrupt, unreadable, foreign-identity,
    stale and pending states. It never deletes credentials, never re-links
    automatically, and never offers a new membership request while a durable
    record may still exist but cannot be read.

## Diagnostics

19. Pairing diagnostics use an allowlist: operation id, pseudonymized origin,
    phase, epoch, result, HTTP method, sanitized path, status, contract code,
    duration, attempt, persistence and crypto results. PINs, tokens,
    Authorization headers, cookies, passwords, private keys, full QR payloads
    and raw response bodies are never emitted; exception messages are classified,
    not serialized.
20. Diagnostic paths and contract codes are semantic allowlists, not shape
    checks. Unknown paths become `/{unrecognized}`, unknown codes
    `UNRECOGNIZED_CODE`, malformed operation ids `invalid-op`; the rejected
    value is never logged. A terminal event closes its operation id.
21. `LinkClient` has one engine owner. Closing a derived transport must not close
    an injected engine; repeated close is a no-op; no SSE client may be created
    after close; bearer transports never follow redirects.
22. Paired-device read-modify-write is serialized process-wide, and a generation
    counter prevents a stale in-memory snapshot after another instance writes.
    A corrupt or unavailable registry preserves the last confirmed snapshot and
    is never reported as empty or overwritten.

## Verification

- `rg` audit for `trustAll`, `ALLOW_ALL`, `HostnameVerifier`, empty pin,
  cleartext base URLs, and secret logging is part of MP08.
- Pinned-CA debug variants are recorded by SHA-256 of the embedded PEM.
- Physical TLS evidence must name the exact server commit and SPKI value.
- Regression tests: `LinkClientTest.eventClient_doesNotFollowARedirectWithTheBearer`,
  `PairedDeviceRegistryTest` failed-commit/corrupt-registry/migration cases,
  `SyncViewModelTest` late-confirm-after-cancel, `MichiLinkTrustControllerTest`
  cancelled-auth/poll/refresh late results, `PairingDiagnosticsTest`
  secret/injection sanitization.
