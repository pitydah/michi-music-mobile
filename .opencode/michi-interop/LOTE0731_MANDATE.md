# LOTE 07.3.1 — R1.7.3.1 Interoperability Final Closure (KILLCRITIC)

Operative mandate persisted 2026-11-30 from the operator request. This file is the source for the active sprint; do not replace it with memory or paraphrase.

## Baseline to verify, never assume

- Mobile: `a427f22f` (branch `fix/lote07-pairing-recovery` from Lote 07.1; PR #33 draft, unmerged).
- Micro Server: `a1d04ec7` (R1.7.3.1 reference, read-only).
- Michi Link: `c21692c8…` (`ml006-locked`, read-only).
- Known lab endpoint: `https://192.168.31.69:19443` (ZimaOS/Docker). Never hardcode it in the app.
- Inspect real HEADs, branches, worktrees, status and CI before editing. Preserve all existing Lote 07/07.1 corrections. Do not return to master or lose the eight Lote 07 commits.
- Only Mobile is writable. Micro Server, Michi Link, Player and Stream are read-only. Do not modify Link contracts unilaterally.
- Do not push, merge, force, reset destructively, clean destructively, delete branches or commit automatically without authorization.

## Existing corrections to preserve

Legacy QR `michi/v1`; Home membership and session reuse; CA/Gradle incremental input; HTTP 429 typing and `Retry-After`; identity epochs; explicit serialization of `purpose`, `membership.version` and `roles`; membership revocation; pairing/claim session fencing. Do not undo or duplicate them.

## Goal

Effective interoperability between Mobile and Micro Server through the canonical Michi Link contract:
discovery → server identity → secure transport → authorization/PIN → pairing confirmation → Home membership → secure persistence → reconnection → authorized remote control → AirCat transfers → revocation/recovery.

## Mandatory phases

### A. Cross-contract audit
Compare production Mobile code with Micro and Link. Build a matrix of endpoints, HTTP methods, JSON structures, required/optional fields, types, enum values, error codes, versions, identifiers, nonces, epochs, tokens, pairing states, expirations, advertised capabilities, authorization rules, WebSocket messages and AirCat contract. Find silent divergences where both repos' local tests pass but they fail against each other. Add shared canonical fixtures or faithful reproductions; do not invent alternate protocols.

### B. Discovery and identity
Audit/fix mDNS `_michi-link._tcp.local`, Whisker `224.0.0.167:53318`, address resolution, local-network discovery, IP changes, duplicate devices, persistent identity (Link ID), certificate changes, legitimate epoch changes, server restart recovery, multi-interface networks. Auto-detect a newly installed Micro when network/device capabilities permit. IP is not identity. No parallel discovery mechanism.

### C. TLS/HTTPS/WebSocket
Audit `https://`→`wss://` normalization where applicable, real WebSocket-over-TLS, certificate validation, trust stores, server identity, SANs, local certificates per contract, reconnect, expiry, timeouts, resource release. Fix any dependency/configuration blocking secure connections.
Absolutely forbidden: permissive TrustManager; disabled hostname verification; automatic HTTPS→HTTP downgrade; lab CA as universal production trust; hiding TLS exceptions; hardcoded IPs/certs/tokens/credentials. Distinguish TLS errors from discovery/pairing/auth errors.

### D. Pairing and PIN delivery
Audit the complete client state machine. Verify valid pairing request, session ID, session visibility in Micro, pending state, challenge representation, PIN generated/shown only by the authorized component per contract, secure confirmation, expiry, cancellation, retries, HTTP 429, replay protection, duplicate confirmations, late responses, app restart, connectivity loss, concurrent cancel, orphan tokens. Fix any “waiting for authorization” state when Micro has no valid/visible session. Never synthesize a PIN in Mobile. Never log/store PIN or secrets in production.

### E. Home, epochs and rollback
Close P1 risks: controlled legacy-epoch compatibility, rollback after membership transition, partial identity changes, invalidation of old credentials, Home version desync, out-of-order responses, revoked-session reuse, atomic credential persistence, recovery after Android process death. Add negative/concurrency tests. Revoked credentials must not regain validity by local rollback.

### F. AirCat
Verify against existing contract: capability negotiation, prior authorization, destination selection, source/destination identity, transfer start, progress, cancel, resume when supported, integrity, terminal confirmation, disconnect, duplicate files, temp-state cleanup. No physical AirCat certification from mocks. Do not turn Stream into a file server. No second transfer protocol.

### G. UI/UX and diagnostics
Show real state: searching, found, establishing secure connection, TLS error, requesting authorization, waiting PIN, authorized, interrupted, revoked, incompatible server. Remove indefinite loaders and false success. Preserve the existing design and Metadata Editor, Michi Intelligence, Artist Enrichment, Music Atlas, UI7/UI8/UI9, library, playlists, Media3, Signal Truth and canonical visual identity. No unrelated aesthetic/architecture refactors.

### H. Mandatory verification
Run unit, integration, contract, serialization, concurrency, security, regression, Gradle, lint, APK build and instrumented Android tests where available. Build an E2E matrix against Micro R1.7.3.1. If physical server access exists, execute real tests; otherwise prepare reproducible commands/procedures and mark NOT_RUN. Never conflate unit PASS, contract PASS, CI PASS, build PASS, emulator PASS and physical E2E PASS.

## Required concrete work

1. Verify the real R1.7.3.1 pairing contract, especially whether `POST /api/v1/pair/start` is anonymous with Ed25519 challenge. Reconcile it with the current Home-first policy and a single strategy matrix:
   - Home-capable + TLS → Home QR.
   - Home-capable without TLS → blocked with diagnosis.
   - No Home + authorized legacy → legacy QR or normative strategy.
   - Compatible receiver → session before code.
   - Provisioned Stream → no button pairing.
   No automatic PIN fallback for Home-capable Micro. No admin credentials in Android.
2. If the real Micro legacy QR is `{"michi":"v1","url":"https://host:19443","code":"UUID"}`, support it strictly: version, UUID, syntactic endpoint, reject credentials/fragments/unsupported schemes, never trust the embedded URL as the endpoint, bind to a verified identified server, require crypto identity/PoP where applicable, prevent cross-server credential redirection, preserve expiry/single-use, and reject it for Home-capable servers.
3. Verify Home login reuse: existing membership + valid Home lease + protected operation must not force re-enrollment. Discovery is not CONNECTED; CONNECTED requires a protected operation. Distinguish membership from authenticated session. Explicitly handle revoked membership.
4. Ensure all Devices/Sync navigation routes converge on the same pairing/Home mechanisms; no contradictory dialogs; no stale CONNECTED after local/admin cancellation.
5. Audit concurrency: coroutine cancellation, late responses, server change during pairing, dialog reopen, duplicate QR scans, connectivity loss, IP change, certificate rotation, identity change, revocation during connection, process death. Old responses must not mutate a new pairing.
6. Deliver APKs with real SHA-256, signing certificate, applicationId, versionCode, exact commit, embedded-CA check. Do not reuse old hashes. Verify debug signing compatibility with the installed app; never recommend uninstall/data loss first.
7. Deliver docs: `R1731_MOBILE_AUDIT.md`, `R1731_MOBILE_IMPLEMENTATION.md`, `R1731_MOBILE_CONTRACT_MATRIX.md`, `R1731_MOBILE_TEST_REPORT.md`, `R1731_MOBILE_E2E_HANDOFF.md` under the appropriate documentation structure. Update persistent `.opencode/michi-interop/` state/evidence/backlog/baseline/decisions and the implementation ledger.
8. Final report: branch, initial/final HEAD, modified files, bugs found/fixed, P0–P3 findings, tests run, real results, APK SHA-256, contract compatibility, pending blockers, residual risks, install instructions, global percentage, per-phase percentages, verdict GO/CONDITIONAL GO/NO-GO. Separate OpenCode-realizable development from external physical certification. Never invent results, percentages or evidence. Do not stop after a plan.

## Skills

Use available skills for systematic debugging, TDD, verification-before-completion, plan execution, Android/Kotlin, security, contract audit, code review and race conditions. If a skill is unavailable, record it and apply the equivalent methodology manually.

## Environment note

The physical phone `26dfb91d` was absent at the last checkpoint (`BLOCKED_HARDWARE`); `ZIMAOS_PHYSICAL` remains NOT_RUN. Do not treat that as a code blocker and do not claim physical certification. Continue all locally achievable work.
