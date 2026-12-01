# MIM — R1.7.3.2 FINAL CONVERGENCE (KILLCRITIC)

## Baseline

- Mobile branch `fix/lote07-pairing-recovery`; last known HEAD `97a327d619f12d9f4a2574934e6844525e1b19d6`; functional code `26e46e2f39f3fa235b9bd766b8382361ba5ab140`; CI `46526759256` 9/9; PR #33 draft.
- Micro Server read-only reference: `6b2dc75e02dc1889c8b9a7e24f9557f4920` (use later R1.7.3.2 HEAD if published).
- Michi Link read-only: `c21692c8a47e6d141df8d3a26fed619a1cc531ff`; contract `v1+r1.7.2+ml006-locked`.
- Verify real HEADs/branches/status before edits. Do not assume two green CIs equal certified interoperability.

## Scope and protections

Only `michi-music-mobile` is writable. Micro/Link/Player/Stream are read-only. No force-push, destructive reset/clean, branch deletion, automatic merge, push or publication without authorization. Preserve all Lote 07/07.1/07.3.1 fixes: Ed25519 PIN mandatory, legacy QR, Home QR, TLS/SPKI, debug-only CA, endpoint identity, cancellation/confirmation, HTTP 429, epoch fencing, revocation, AirCat, SSE, handoff. Do not touch Metadata Editor, Artist Enrichment, Michi Intelligence, Music Atlas, UI7/UI8/UI9, Kitty AI, Signal Truth, Media3, library, playlists, local playback or unrelated refactors. Minimal Android UI changes only when required to show real interoperability state.

Use available skills for systematic debugging, TDD, verification, plan execution, Kotlin/Android, security/code review, concurrency and networking. Record actual skills used; never claim an unavailable skill.

## Phases

- **A — Preservation.** Inspect status/HEAD/commits, read STATE and R1731 reports, inventory tests/gates, protect unrelated work.
- **B — Cross-repo convergence (P0).** Close the gap between Mobile's previous lab Micro `a1d04ec7` and final Micro `6b2dc75e`/R1.7.3.2. Build a matrix with full Mobile/Micro/Link SHAs, Docker image and digest, contract version, endpoints, auth, JSON, states and errors. Run the real lab against the definitive server; verify `/api/v1/server/info` announces the expected commit. Reject stale/ambiguous images.
- **C — PIN/pairing Ed25519 (P0).** Do not reimplement unnecessarily. Verify session start, `WAITING_FOR_PIN`, same-session confirm, user PIN delivery, wrong/empty/expired PIN, retries, cancel, duplicate confirm, 429/Retry-After, late responses, server switch, restart, connectivity loss, screen destruction, process death. Audit `beginCanonicalPairing`, `beginChallengePairing`, `requestCanonicalPairStart`, `confirmCanonicalSession`. No synthetic/persisted/logged PIN, no indefinite loading, no orphan sessions. Keep Home QR separate and preferred for Home-capable servers.
- **D — Home revocation/recovery (P1).** Audit `HomeEnrollmentCoordinator`, `HomeSessionAuthority`, `HomeMembershipStore`, leases, tokens, epochs, membership serial, session generations, reauth, Devices/Control/AirCat projection. Distinguish `INVALID_TOKEN`, `MEMBER_REVOKED`, `MEMBERSHIP_STALE`, `MEMBERSHIP_STORE_UNAVAILABLE`, `HOME_SESSION_REQUIRED`; never treat temporary unavailability as revocation. Revoked membership cannot regain validity via restart, rollback, late response, cache, session restore, token reuse or old endpoint. Invalidate corresponding authorizations without deleting unrelated legitimate data; allow re-enrollment only when contract permits. Add concurrency/persistence/process-death tests.
- **E — Legacy QR divergence (P2).** Investigate Mobile `client_device_id` vs Micro `QrClaimBody` (`device_name/device_type`), contract status and whether server-assigned identity is authoritative. Only correct DTO with contractual evidence; add strict serialization tests. If Link change is required, record a ticket; no private incompatible protocol. Keep legitimate legacy QR working.
- **F — TLS/SSE/transport (P0/P1).** Preserve current architecture; no extra WebSocket client merely because Micro supports WSS. Verify real HTTPS, private CA, SPKI, SAN/chain, identity, authenticated SSE, reconnect, reauth, expiry, revocation, backoff, IP changes, legitimate identity/cert rotation. No permissive TrustManager/HostnameVerifier, no silent downgrade, no lab CA in release, no universal self-signed trust, no insecure token storage, no hidden transport errors. Lab CA only in explicitly authorized debug builds.
- **G — Discovery.** Revalidate mDNS `_michi-link._tcp.local`, Whisker `224.0.0.167:53318`, Link ID, endpoint identity/PoP, generation/TTL, IP change, mDNS/Whisker dedup, server restart, temporary disappearance, reconnect, multiple interfaces. Never confuse IP with identity or add parallel discovery. `192.168.31.69` is lab-only. Separate lab-proven from physically certified multicast discovery.
- **H — AirCat and Michi Control.** Verify capability negotiation, Home auth/lease, destination identity, protected requests, file integrity, original download, cancel, resume if supported, revocation during transfer, cleanup, reconnect, handoff/destination confirmation, local audio preservation. No legacy unauthorized AirCat, no new capabilities, no Stream-as-file-server, no second transfer protocol. Real lab transfer with SHA-256 comparison where possible.
- **I — Verification/regression.** Run Normal/F-Droid JVM, Link client, AirCat, contract/negative/concurrency/persistence tests, Room migrations, lint, APK builds, API 36 instrumented, real TLS/Home/PIN/QR/AirCat labs, cross-certification against definitive Micro. Do not weaken/remove/skip tests to get green; record skipped tests and reasons. Investigate regressions vs 3,755 JVM and 208 instrumented. A skipped test is not passed.
- **J — Definitive artifacts.** `build/verification/lote0732-apk/`: Normal debug lab-CA, Normal debug standard, F-Droid debug, release when appropriate. Monotonic versionCode vs last distributed, same applicationId/signature, upgrade without uninstall/data loss. Manifest with name, SHA-256, commit, versionCode/versionName, applicationId, signing fingerprint, CA presence, build date/verification. Standard/release must not contain lab CA. Unsigned releases are not publishable.
- **K — Documentation/state.** Create `R1732_MOBILE_AUDIT.md`, `R1732_MOBILE_IMPLEMENTATION.md`, `R1732_MOBILE_CONTRACT_MATRIX.md`, `R1732_MOBILE_CROSS_REPO_CERTIFICATION.md`, `R1732_MOBILE_TEST_REPORT.md`, `R1732_MOBILE_APK_DELIVERY.md`, `R1732_MOBILE_E2E_HANDOFF.md`. Update `.opencode/michi-interop/STATE.md`, ledger and persistent baseline. Correct stale R1.7.3.1 references without altering historical evidence. Clearly separate code CI from docs HEAD CI.
- **L — Physical certification.** Execute only if authorized phone and physical server are available. Known lab: ZimaOS, Docker host network, HTTPS 19443, HTTP 19090, private CA, Android phone. Never `pm clear`, uninstall or wipe data without authorization; no ZimaOS deployment/modification from Mobile. Cover discovery, identity, secure connection, Home QR, authorization, protected operation, PIN where contractual, reconnect, remote control, AirCat, revocation, authorized recovery. Mark unexecuted as NOT_RUN.

## Deliverables and final report

Code/tests/docs/APKs as above. Report initial/final HEAD, certified Micro/Link SHAs, modified files, bugs fixed, residual P0–P3, executed and skipped tests, CI, TLS/SSE, PIN/QR, Home, revocation, AirCat, Control, artifacts/hashes, install procedure, residual risks and GO/CONDITIONAL GO/NO-GO.

Separate percentages: (1) realizable interoperability development, (2) realizable automated tests, (3) cross-repo lab certification, (4) physical certification, (5) artifact preparation. Do not count physical tasks impossible from OpenCode. Do not alter historical global percentages of other projects.

## Closure

Target 100% of technically realizable R1.7.3.2 development. Never declare 100% from green CI, never physical certification from mocks. Execute, correct, verify and document until local work is exhausted. Finish with Mobile prepared for the definitive Micro Server and reproducible convergence evidence.

---

## R1.7.3.2 FINAL CLOSURE — actualización vigente 2026-12-01

El baseline anterior (`6b2dc75`, APK 839) queda histórico. El cierre se ejecuta
contra Micro funcional `64d831a1425ae7dfeb70c2094a0172502c9984f9` (doc
`6c65f7ca92061f7615176e0b687d33bc0f4efdd9`), imagen
`michi-micro-server:r1.7.3.2-64d831a142` (`sha256:56134e4f…`) y tarball
`318df52493131ce35bd1374ce84a57e354c1f9dcab42c999d68d4a4a6cc211cf`. Link sigue
`c21692c8…` (`v1+r1.7.2+ml006-locked`).

Alcance residual obligatorio: `MEMBERSHIP_STORE_CORRUPT` fail-closed y
recuperable; `SESSION_STORE_UNAVAILABLE` backoff sin borrar credenciales;
`MEMBERSHIP_STALE` con compare-and-clear para no borrar una membresía nueva;
revocación tardía sin resurrección ni borrado de una membresía nueva;
certificación real PIN/QR/Home/TLS/AirCat/SSE; Control real sólo con output
pareado; APK versionCode >841; documentación/estado/ledger/Desktop actualizados.
Sin commit/push/merge/force. Físico `ZIMAOS_PHYSICAL` NOT_RUN y `26dfb91d`
BLOCKED_HARDWARE.

**Publicación 2026-12-01:** código `a3bced8a` (`03df176f`, `cfd1d8fa`,
`a3bced8a`), CI `46746783142` intento 3 **9/9 PASS**. Documentación en commit
posterior. PR #33 sigue draft; sin merge.
