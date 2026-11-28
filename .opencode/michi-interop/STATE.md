# Estado MIM

## Checkpoint actual — LOTE 05 en working tree (2026-11-28)

- **Estado global:** LOTE 04 publicado en `bebba958`; LOTE 05 implementado en `6231a8c3215fac13f36b3ea65927013359d7ed1c` y corregido en `98c3ff17b99a0fb7a555a3dd86d6358741d79695` (rama `master`). CI [run `46201374203`](https://github.com/pitydah/michi-music-mobile/actions/runs/46201374203) **9/9 PASS**. No reinstalar ni repetir Lotes 01–04.
- **Baselines externos (convergencia, no blocker):** Micro `b8146eb` y Link `2969493` (R1.7 publicado), read-only; `vendor/michi-link` = `2969493`. Se adoptaron endpoint PoP y fast discovery probe como extensiones aditivas negociadas por capability.
- **Avance Lote 05:** 84.0/100 del sprint (Discovery 10/10, caché 8/8, NSD 8/8, registro 7/10, Home 11/12, AirCat 10/12, enrollment 6/8, Control 7/8, handoff/eventos 7/8, integración 7/12, docs 3/4). Implementación con diff/wiring y tests JVM; **no** certificación física.
- **Avance global MIM (implementación):** 95.0/100 conservado; Lote 05 se mide aparte y no se suma al denominador histórico para evitar doble conteo.
- **Verificación JVM Lote 05:** link 269 PASS; app normal 3000 PASS; app fdroid 3000 PASS; core 1095; data 1073; player 234; aircat 414; `./gradlew test` repo-wide PASS (run 0102, 505 s). Lint completo PASS (run 0103); instrumentado API 36 PASS (232/0/25, run 0104). Tras el fix SSE: link 269 PASS (run 0109), app normal/fdroid 3000/3000 PASS (run 0110). CI `46201374203`: **9/9 PASS**, incluido instrumentado API 36 y `TECHNICAL_INTEGRATION_GO`; UI7 `RELEASE_CERTIFIED_GO` (artwork), release unsigned no publicable. APK post-fix: runs 0111/0112/0113.
- **Lint/APK:** `./gradlew lint` PASS (run 0103); APK post-fix debug/release PASS (runs 0111/0112/0113). SHA-256 en `09_MIM_ANDROID_INSTALLATION.md`. **Arquitectura:** PASS.
- **Instrumentado local:** `:app:connectedNormalDebugAndroidTest` API 36 — **PASS**, 232 tests, 0 fallos, 25 skipped, 5m04s (run 0104).
- **Red real, AirCat E2E, Home E2E, físico y ZimaOS:** **NOT_RUN** (sin servidor autorizado vivo ni hardware físico). R1.7 ya publicado se adoptó de forma aditiva; la falta de entorno no es blocker de código.
- **Trabajo pendiente exacto:** presencia bidireccional Mobile (ticket `ML-006`, sin endpoint ficticio), certificación `REAL_NETWORK`/`PHYSICAL_ANDROID`/`ZIMAOS_PHYSICAL` y artefactos firmados autorizados. Después, laboratorio A–O con Micro R1.7 (`b8146eb`).
- **Repo:** `/home/cristian/michi-music-mobile`; solo Mobile modificado, **sin commit**. Micro/Link/Player/Stream intactos.
- **Bloqueos reales:** ninguno P0 reproducido en Mobile. Límite de certificación: sin servidor LAN/ZimaOS ni físico (`REAL_NETWORK`/`PHYSICAL_ANDROID`/`ZIMAOS_PHYSICAL` = NOT_RUN). Sin commit/push/merge/force.

## Cambios principales LOTE 05

1. Discovery continuo con bootstrap visible de 10 s y recepción Whisker/mDNS mientras Devices está visible.
2. `MichiVerificationCache` contextual (michi_id/host/port/boot/public key) con TTL, single-flight y late-response fencing.
3. NSD generacional con listener por sesión, timeout 5 s, cola 32 y unregister exacto.
4. `DeviceIdentityEvidence`; endpoint PoP R1.7 verificado cuando `endpoint_identity_proof_v1` está anunciado.
5. `HomeSessionAuthority` publica lease bajo `stateLock` atómico.
6. Transportes AirCat derivados con `authorityGuard`.
7. Fast discovery probe R1.7 y `queue_version=0`; jump remoto sin fallback por índice.
8. `HomeEnrollmentSurfacePhase` compartido: Devices/AirCat/SyncViewModel proyectan la acción faltante y `ConnectionManager` no publica CONNECTED sin lease Home verificado.
9. Handoff con confirmación acotada de track/lifecycle, rollback del destino huérfano, audio local preservado y matching exacto (hash o firma metadata normalizada).
10. `EventClient` con tests de reinicio/reconexión, bearer releído y handshake no-SSE rechazado.
11. `ConnectionManager` con seam determinista para rotación IP y recuperación offline.

## Cambios principales LOTE 04

1. **Whisker:** BLAKE3 directo, rate limit por fuente, replay/TTL/dedup, selección de interfaz multicast, TTL 1 y lock/lifecycle.
2. **mDNS:** `MichiNsdDiscovery` con `NsdManager` actual (callback API 34), IPv4/IPv6, TXT, lost, restart por `ConnectivityManager`.
3. **Registro/convergencia:** `MichiDiscoveryConvergence` agrupa por `michi_id`; `MichiDiscoveryVerifier` exige `/server/info` antes de `SERVER_VERIFIED`; `server_id`/`server_boot_id`/`home_id`/`receiver_id` separados.
4. **UI:** `MichiDevicePhase` con estados honestos; diagnóstico técnico oculto hasta verificar/vincular.
5. **Home auth:** política explícita `PUBLIC/LEGACY_DEVICE/HOME_SESSION/ADMIN`; lease con `homeId`+`clientMichiId`+`serverMichiId`+origen+SPKI+generación; sin fallback Home→legacy; `/server/info` público.
6. **AirCat:** `pinnedAirCatSession` hereda el bearer Home verificado (bug de pérdida corregido).
7. **R1.5:** jump por `queue_item_id`, `queue_id`, `expected_queue_version`, `server_boot_id`; add-next atómico; 409 tipados; lifecycle/nullable/mute; `reconcileQueue`.
8. **SSE:** rebinding por generación Home, cierre de listeners viejos, refresco playback+queue, rechazo de eventos tardíos.
9. **Control/handoff:** comandos canónicos y guard de IDs MediaStore/SAF.

## Qué no repetir

- No reinstalar, resetear, borrar memoria ni rehacer Lote 02/03.
- No commit/push/merge/force sin autorización.
- No escribir en Micro/Link/Player/Stream.
