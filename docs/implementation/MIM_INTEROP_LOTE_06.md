# MIM LOTE 06 — Final Corrective Closure & ZimaOS Readiness

**Fecha:** 2026-11-29
**Base Mobile:** `f07e53e8e07d84e25cf63e962f837842ed6cd3c1` (Lote 05 publicado) + commit Lote 06 `8e27cf57d5fbcabc9c0174f7241b0412d43a6d1b` + docs `727bfdfd39e5618c96f8beb665a8ca13512731d0`.
**CI:** [run `46215626283`](https://github.com/pitydah/michi-music-mobile/actions/runs/46215626283) — **9/9 PASS**.
**Micro (read-only):** `f7d0923e1dcb388e8450b89a49702f81e2704c99` (R1.7.1, vendor Link `3dcf34a`).
**Link (read-only):** `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (R1.7.2 al cierre; contrato ML-006 base `3dcf34a`, CI `46201544017` 6/6).
**Alcance:** MIM06-01..08. Solo Mobile escribible; Micro/Link/Player/Stream/Big Server read-only.

## Estado por área

| Área | Implementación | Verificación |
|---|---|---|
| MIM06-01 caché/convergencia | Evidencia por `scheme+host+port+discoveryGeneration+boot+publicKeyHint`; `snapshot()` por endpoint; `SyncViewModel` converge observaciones originales, no la lista reducida. TTL monotónico, backoff exponencial acotado, límite de 4 requests por pasada, cancelación y fencing de respuestas tardías. | JVM: Whisker+mDNS, dos endpoints, boot nuevo sin loop, fallo/429 con backoff, late response, contradicción mDNS vs Whisker firmado. |
| MIM06-02 discovery + ML-006 | `MichiClientPresence` firmado sobre Whisker (`client_presence`, `serverless_client`, sin host/port, roles Mobile, TTL 60); `LinkDiscovery` TTL IPv4 2 y emisión cada 25 s; publisher foreground-only con generación persistida. | Vector dorado byte-exacto y firma `GjS-...`; validaciones negativas; lifecycle foreground/background; sin `audio_receiver`, `host` ni `port`. Micro real con presencia no ejecutado. |
| MIM06-03 HomeSessionAuthority | `ensureAuthenticated` revalida identidad local actual, membership, ancla, origen HTTPS, SPKI, trust epoch, generación, vigencia y rol. `invalidateIfGeneration` impide que 401 viejos maten una sesión nueva. | JVM: identidad regenerada, membership reemplazada, 401 de generación vieja, invalidación concurrente, single-flight, expiración. |
| MIM06-04 AirCat | Transporte derivado exige pin/origen/servidor/cliente del lease; import de bearer falla si falta SPKI o cambia contexto. `authorityGuard` continúa cerrando derivados. | JVM: pin distinto, cliente distinto, lease invalidada. E2E manifest/grant/download/resume/revoke NO-RUN. |
| MIM06-05 Control | Snapshot de gesto para jump/remove/reorder/add/clear/repeat/shuffle; versión 0 y boot/queue/item/track/session generation capturados; handoff captura cola/posición antes de suspender. | JVM de cola, duplicados, reorder y handoff; sin servidor real. |
| MIM06-06 Enrollment/biblioteca/UX | Proyección compartida de enrollment y superficies existentes preservadas; no se simulan servicios ni se piden credenciales admin. | Tests de proyección/UI; biblioteca remota real, aprobación WebUI y lifecycle Android **NOT_RUN**. |
| MIM06-07 Integración Micro real | Laboratorio aislado R1.7.1 en `/tmp/opencode` con imagen canónica, CA/SPKI de laboratorio y biblioteca sintética. TLS real y PoP verificados con `LinkClient` de producción. | TLS/SPKI/server-info/PoP **PASS**; Home/AirCat/Control/biblioteca/Android/ZimaOS **NOT_RUN**. |
| MIM06-08 Docs/APK | Cinco persistentes, informe Lote 06, ledger y 12–15; APK debug/release unsigned. | JVM/lint/arquitectura/instrumentado/APK PASS; certificación física NOT_RUN. |

## Cambios de código

- `app/.../devices/link/MichiVerificationCache.kt`: contexto completo, evidence por endpoint, backoff y cancelación.
- `app/.../devices/link/MichiDiscoveryConvergence.kt`: overload por observación y selección de endpoint verificado.
- `app/.../sync/SyncViewModel.kt`: converge observaciones originales, hook de test y provider ML-006.
- `michi-link-client/.../presence/MichiClientPresence.kt`: DTO canónico/firma ML-006.
- `michi-link-client/.../LinkDiscovery.kt`: emisión `client_presence` TTL 2/25 s.
- `app/.../devices/link/ClientPresencePublisher.kt`: sesión foreground, generación persistida, sin endpoint.
- `app/.../devices/home/HomeSessionAuthority.kt`: revalidación de lease, trust epoch e invalidación por generación.
- `michi-link-client/.../LinkClient.kt`: pin/origen/cliente/servidor AirCat estrictos.
- `app/.../playback/PlaybackSessionManager.kt` y `RemoteCommandModels.kt`: snapshot de gesto y precondiciones inmutables.
- `app/.../devices/link/LinkDiscoveryCoordinator.kt`: generación de discovery expuesta.

## Límites

- **`REAL_NETWORK`/`PHYSICAL_ANDROID`/`ZIMAOS_PHYSICAL`: NOT_RUN** como certificación E2E. Solo TLS/PoP del servidor de laboratorio está verificado.
- El emulador no certifica multicast/LAN; `10.0.2.2` manual no es discovery.
- AirCat/Home/biblioteca/Control E2E requieren enrollment y aprobación WebUI reales; no se simulan.
- Release sin firma autorizada; APK release no publicable.
- No commit/push/merge/force.

## Porcentajes

| Medida | Valor |
|---|---:|
| Lote 06 | **73.5/100** |
| Núcleo MIM06-01..06 | **63.5/75 (84.7%)** |
| Global MIM | **95.0/100** conservado, sin doble conteo |
| Laboratorio/físico | **NOT_RUN / 0 certificado** |

## Gates

- `./gradlew test`: **PASS** (run 0141, 497 s); link re-run 0152 = 277 (1 skipped lab opt-in), app 3013/3013, core 1095, data 1073, player 234, aircat 414.
- `./gradlew lint`: **PASS** (run 0151).
- Lab TLS/PoP con `LinkClient`: **PASS** (run 0146).
- `:app:connectedNormalDebugAndroidTest` API 36: **PASS** 232/0/25 (run 0147).
- APK debug **PASS** (run 0148); release Normal/F-Droid unsigned **PASS** (runs 0149/0150); SHA-256 en `14_MIM06_APK_DELIVERY.md`.
