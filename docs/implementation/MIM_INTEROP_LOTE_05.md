# MIM LOTE 05 — Final Integration, Interoperability & Production Readiness

**Fecha:** 2026-11-28
**Base Mobile:** `bebba958f1e6bcf979ced3804e31d2a9958af57d` + commits Lote 05 `6231a8c3215fac13f36b3ea65927013359d7ed1c` y `98c3ff17b99a0fb7a555a3dd86d6358741d79695` (rama `master`).
**CI:** [run `46201374203`](https://github.com/pitydah/michi-music-mobile/actions/runs/46201374203) — **9/9 PASS**, `TECHNICAL_INTEGRATION_GO`; UI7 `RELEASE_CERTIFIED_GO` (artwork), release unsigned no publicable.
**Convergencia externa (read-only):** Micro `b8146eb6b30fe30f367f79186ac0bde8996aeda8`; Link `29694930925a423d87912810759f4275da707e41` (R1.7 publicado). R1.7 es convergencia, no blocker (D029). No se modificó Micro/Link/Player/Stream.
**Estado:** IMPLEMENTATION_COMPLETE; INTEGRATION_TESTED (JVM/Robolectric/instrumentado local). `PHYSICAL_E2E_CERTIFIED` **no** declarado.
**Avance:** Lote 05 84.0/100; global MIM 95.0/100 conservado sin doble conteo.

## Estado por área

| Área | Implementación | Verificación |
|---|---|---|
| Discovery continuo | `LinkDiscoveryCoordinator` separa bootstrap visible (10 s) de recepción continua; refresh manual no duplica sockets y envía el probe R1.7; stop/close liberan socket, NSD y lock. | JVM: bootstrap >10 s, recepción continua, refresh sin listener duplicado, teardown. |
| Caché de verificación | `MichiVerificationCache` keyed por `michiId+host+port+boot+publicKeyHint`; pending/in-progress/verified/mismatch, TTL, single-flight por contexto, token de request y rechazo de respuestas tardías. `SyncViewModel` ya no borra verificaciones al omitir un peer. | JVM: no-loop, TTL, cambio IP/puerto/boot/key, late response, mismo Michi ID multi-endpoint, mismatch. |
| NSD lifecycle | Generación por `start`, listener por generación, cola acotada (32), timeout 5 s, `finishResolve` exactamente una vez, unregister, callbacks tardíos y `NetworkCallback` único. | Robolectric API 33: resolución, stop, late callback, restart con listener nuevo, unregister. |
| Registro universal | `DeviceIdentityEvidence` distingue anunciada/autoconsistente/firmada/legacy/posesión/Home; `/server/info` con public key se etiqueta autoconsistente, no posesión. Endpoint PoP R1.7 (`POST /api/v1/identity/prove`, dominio `michi-link-endpoint-proof-v1`) se exige cuando la capability está anunciada. | JVM `LinkDeviceRosterProjectorTest`, vectores R16/R17 y prueba dorada R1.7. Bidireccional Mobile no implementado: ticket `ML-006` (announce exige host/port de servidor que Mobile no ejecuta). |
| Home Session Authority | `stateLock` coordina generación y publicación de lease con `invalidate`/`revoke`; un auth viejo no revive sesión. Single-flight existente, sin fallback legacy. | JVM: invalidación concurrente → `STALE_SESSION`, sin lease, cliente cerrado; origen/SPKI/expiración/revocación/dos servidores del mismo Home. |
| AirCat | Transportes derivados llevan `authorityGuard` ligado al lease principal; tras invalidación, `HOME_SESSION` falla cerrado. | JVM `MichiAuthPolicyTest` guard; E2E real/resume no ejecutado. |
| Enrollment/UX | `HomeEnrollmentSurfacePhase` compartido proyecta detectado/no vinculado/TLS/QR/ancla/pending/aprobado/autenticando/autenticado/reconectando/rechazado/revocado/identidad cambiada/error. Devices, AirCat y `SyncViewModel` muestran la acción faltante; `ConnectionManager` no publica CONNECTED para un ancla Home sin lease verificado. Ningún dispositivo solo descubierto se muestra conectado; no hay autoaprobación ni credenciales admin en Mobile. | JVM: proyección pura, aprobación persistida tras reinicio, fallo de persistencia de pending/membership, revocación/identidad, UI Robolectric pending vs autenticado. E2E físico NOT_RUN. |
| Michi Control | Precondiciones de `queue_version == 0` separadas de ausencia; jump remoto sin fallback por índice (UNSUPPORTED si no hay item id). | JVM playback/queue; servidor real NOT_RUN. |
| Handoff recovery | La transferencia exige identidad de track por `content_hash` o firma metadata normalizada exacta; prohíbe IDs MediaStore/SAF como IDs remotos y elimina el match laxo por título. Espera acotada de track+lifecycle en el destino; si no confirma o el controlador cambia, pausa el destino huérfano y conserva el audio local. La cola/posición no se destruyen. | JVM: destino que nunca confirma, cola vacía, track ausente, transferencia fallida, cambio rápido de controlador. No se declara atomicidad distribuida. |
| Eventos/reconexión | SSE sin replay entre generaciones; bearer releído por reconnect; handshake 401/no-SSE no es CONNECTED; backoff existente; `PlaybackSessionManager` filtra eventos por binding y generación Home. | JVM: reinicio de servidor, cambio de bearer, evento malformado, IP nueva, host offline y recuperación; sin listeners duplicados. Suspensión/físico NOT_RUN. |
| Integración/artefactos | Pruebas JVM atraviesan `HomeEnrollmentCoordinator`+`LinkClient`, `PlaybackSessionManager` y `ConnectionManager`. APK Normal/F-Droid debug y release unsigned regenerados. | Gates JVM/lint/instrumentado/APK; SHA-256 en `09_MIM_ANDROID_INSTALLATION.md`. MockEngine no certifica TLS real. |
| Documentación/handoff | Este informe, cinco archivos persistentes, ledger y 07–11 actualizados con commits y CI; sin certificación física. | Documentación cerrada; E2E físico NOT_RUN. |

## Cambios de código principales

- `app/.../devices/home/HomeEnrollmentProjection.kt`: fases y acción siguiente, proyección pura.
- `app/.../devices/aircat/experience/AirCatExperienceHost.kt` + `AirCatExperienceModels.kt`: fase Home real, `canExplore` sólo con lease autenticado, acción visible.
- `app/.../sync/SyncViewModel.kt`: `homeSessionState` + `homeEnrollmentPhases` (lectura cifrada en IO), provider de usabilidad para `ConnectionManager`.
- `app/.../ui/screens/DevicesScreen.kt` + `devices/DeviceUiModels.kt`: fase Home, acción faltante y bloqueo de “Conectado” cuando el lease no está autenticado.
- `app/.../playback/PlaybackSessionManager.kt`: confirmación acotada, rollback, matching exacto, guard de epoch.
- `michi-link-client/.../EventClient.kt`: transport tests de restart/reconnect; sin cambio de contrato.
- `michi-link-client/.../ConnectionManager.kt`: gate de sesión Home y seam determinista de factory para rotación/recovery.
- `michi-link-client/.../LinkClient.kt`: endpoint PoP R1.7 con nonce inyectable en test.
- `app/.../devices/link/LinkDiscoveryCoordinator.kt`, `MichiVerificationCache.kt`, `MichiNsdDiscovery.kt`, `HomeSessionAuthority.kt`: cambios previos del lote preservados.

## Límites

- **REAL_NETWORK / PHYSICAL_ANDROID / ZIMAOS_PHYSICAL = NOT_RUN**: no hay servidor autorizado vivo ni hardware.
- **Bidirectional Mobile presence**: gap contractual `ML-006`; no se inventó endpoint ni servidor HTTP permanente.
- **Handoff Player/Stream**: sin contrato de recuperación certificado; ticket `MP-001`/`MSTR-001`; no se modificaron esos repos.
- **Release**: unsigned; no publicable sin firma autorizada.
- No se declara `PHYSICAL_E2E_CERTIFIED`; `IMPLEMENTATION_COMPLETE` e `INTEGRATION_TESTED` se reportan por separado.
- No commit/push/merge/force.

## Evidencia JVM/Android (working tree)

- `./gradlew test` repo-wide: **PASS** (run 0102, 505 s, pre-fix), link 269, app normal/fdroid 3000, core 1095, data 1073, player 234, aircat 414.
- Tras el fix SSE: `:michi-link-client:testDebugUnitTest` **PASS** (run 0109, 269 tests) y app Normal/F-Droid **PASS** (run 0110, 3000/3000).
- CI `'+ci+'`: **9/9 PASS** (Lint, Unit Normal, Unit F-Droid, Room, Build Normal, Build F-Droid, Instrumented API 36, UI7, Quality Gate). Primer run `46199616828` falló en `EventClientTest` no-SSE; corregido en `'+fix+'`.
- `./gradlew lint`: **PASS** (run 0103); `:app:connectedNormalDebugAndroidTest` API 36: **PASS** 232 tests, 0 fallos, 25 skipped (run 0104).
- APK post-fix: debug **PASS** (run 0111); release Normal **PASS** (run 0112); release F-Droid **PASS** (run 0113). Release unsigned no publicable.
- `python3 tools/check_settings_architecture.py` + `git diff --check`: **PASS**.
- `REAL_NETWORK`/`PHYSICAL_ANDROID`/`ZIMAOS_PHYSICAL`: **NOT_RUN**.
