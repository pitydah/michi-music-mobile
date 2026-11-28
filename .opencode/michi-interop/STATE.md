# Estado MIM

## Checkpoint actual — LOTE 04 publicado (2026-11-28)

- **Estado global:** LOTE 04 **publicado** en `origin/master`: implementación `526b6920`, fix de lint `64aca708` y commit docs de evidencia (HEAD de `master`). Base anterior `31fd1477e54242e2fbe0fd40ce4aadda8774166c`.
- **Baselines externos (convergencia, no blocker):** al inicio del lote, Micro `e0c552a` (R1.5) y Link `ea76ee0e`; durante el lote Antigravity publicó R1.6: Micro `6607bb4` (R1.6 + WebUI action registry; pin `710cc17`) y Link `710cc17`, con `vendor/michi-link` = `710cc17`. Mobile adoptó R1.5 y la convergencia R1.6 (TXT, `/discovery/status`, `/server/info`, TLS no configurado) de forma aditiva. El objetivo de convergencia es R1.6; su publicación no es un bloqueo.
- **Avance Lote 04:** 97.0/100 del sprint (Whisker 12/12, mDNS 12/12, registro 10/10, UI 8/8, Home auth 17/18, AirCat 9/10, R1.5 12/12, SSE 7/7, Control 5/5, tests/laboratorio 5/6). Es implementación con diff/wiring; **no** certificación.
- **Avance global MIM (implementación):** 95.0/100 (MIM-03 8, MIM-07 9, MIM-08 12, MIM-10 7, MIM-11 4.5); denominador global sin cambios.
- **Verificación JVM:** link 255 tests PASS; app normalDebug 2970 PASS; app fdroidDebug 2970 PASS; core 1095 PASS; aircat 414 PASS; player 234 PASS; `./gradlew test` repo-wide PASS (workflow `a4606b507140139a83cf9b3771264ce6`, run 0037, 618 s; re-run final de app normal/fdroid y lint 0047 PASS). Re-ejecuciones dirigidas link/app normal PASS (runs 0036/0033/0034).
- **Lint/APK:** `:app:lintNormalDebug` PASS (run 0047); `assembleNormalDebug/FdroidDebug/NormalRelease/FdroidRelease` PASS (runs 0050/0051/0052; los intentos conjuntos 0043/0049 fallaron dentro de `lintVitalAnalyzeNormalRelease` y pasaron al reintento individual, sin cambios de código). **Arquitectura:** `python3 tools/check_settings_architecture.py` PASS.
- **Instrumentado local:** `:app:connectedNormalDebugAndroidTest` API 36 — **PASS**, 232 tests, 0 fallos, 25 skipped, 5m04s (run 0048); CI Job G también PASS en `46173665896`.
- **Red real, AirCat E2E, Home E2E, físico y ZimaOS:** **NOT_RUN** (sin servidor autorizado vivo ni hardware físico).
- **Trabajo pendiente exacto:** no quedan tareas de código R1.6 conocidas; ejecutar el laboratorio A–O (`docs/devices/INTEROP_LAB_LOTE04.md`) contra Micro R1.6 en LAN/ZimaOS cuando haya entorno autorizado, con `p50/p95` reales. No repetir Lote 02/03.
- **Repo:** `/home/cristian/michi-music-mobile`; solo Mobile modificado y publicado. Micro/Link/Player/Stream intactos. El commit docs de evidencia es el HEAD final de `master`; su CI docs-only se reporta en el cierre.
- **Bloqueos reales de código:** ninguno. Límite de certificación: no hay servidor Micro vivo en LAN/ZimaOS ni dispositivo físico en esta sesión (`REAL_NETWORK`/`PHYSICAL_ANDROID`/`ZIMAOS_PHYSICAL` = NOT_RUN). La evolución upstream R1.5→R1.6 es convergencia, no blocker (D029).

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
