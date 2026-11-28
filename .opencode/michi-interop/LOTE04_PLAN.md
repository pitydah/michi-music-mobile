# LOTE 04 — Execution plan (conversation mode)

> **Nota histórica:** este plan se escribió antes de la publicación R1.6. El estado final, la convergencia R1.6 y la evidencia están en `STATE.md`, `EVIDENCE.md` y `docs/implementation/MIM_INTEROP_LOTE_04.md`. Se conserva como artefacto de ejecución.

**Baseline (verified 2026-11-28):**

| Repo | HEAD | Branch | Write |
|---|---|---|---|
| Mobile | `31fd1477e54242e2fbe0fd40ce4aadda8774166c` | `master`, clean | yes, working tree only |
| Micro | `e0c552a661ef8d9b83e185a02583fa2a5dd36649` (PR #26) | `refactor/killcritic-interop-r1`, clean | read-only |
| Link | `ea76ee0e3ffabf23c921db71454cd6294b7ae960` | `main`, clean | read-only |

R1.5 is published: Micro `e0c552a` pins `vendor/michi-link` to `ea76ee0e`. `r15-queue-playback-vectors.json` is normative. No commits/pushes/merges/external writes in this lot.

**Scope / isolation:** only `pitydah/michi-music-mobile`. Preserve Media3, UI9, Artist Enrichment, Metadata Editor, Michi Intelligence, Kitty AI. No reinstall, reset, wipe, or Lote 02/03 rework.

**Failure cases to prevent:**
- Discovery creates a second card per identity or trusts an unsigned/partial announce.
- mDNS endpoint used as Home authority or as a silent TLS pin.
- Home bearer lost when a pinned AirCat client is created, or sent over HTTP/cross-server.
- Legacy `SERVER_CODE` token substituted for a missing Home session.
- Stale auth/SSE generation revives a revoked/expired session.
- Queue jump by stale index / blind retry after 409.
- Event listener survives a transport rotation or replays late events.

**Acceptance (per MIM04 item):** real Kotlin diff + wiring + JVM tests where deterministic; Android instrumented/network/physical evidence only when actually run. PASS/FAIL/BLOCKED/NOT_RUN separated. No 100% from CI alone.

**Planned slices:**
1. MIM04-01 audit doc + MS/ML divergences.
2. MIM04-06/07 auth policy + Home bearer propagation (18+10).
3. MIM04-08 R1.5 queue/playback adoption (12).
4. MIM04-02/03/04/05 Whisker, NSD, registry, Devices UI (12+12+10+8).
5. MIM04-09/10 SSE/control/handoff (7+5).
6. MIM04-11 lab evidence and final state files (6).
