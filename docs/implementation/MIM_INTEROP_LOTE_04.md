# MIM Interop — LOTE 04 (R1.5 + convergencia R1.6)

**Fecha:** 2026-11-28
**Base Mobile:** `31fd1477e54242e2fbe0fd40ce4aadda8774166c`; publicado en `526b6920` + fix `64aca708` + commit docs de evidencia.
**Convergencia externa:** Micro `6607bb4654f441482e9b95343ce5bf04daa02be4` (R1.6 + WebUI action registry); Link `710cc1753ed2534883469d72981dbaf7f99b766f`; `vendor/michi-link` de Micro = `710cc17`. R1.6 es la línea vigente; su evolución es convergencia, **no** blocker (D029).

## 1. Qué se implementó

### Discovery R1.6

- `MichiDiscoveryStatus` en `:core`: modelo exacto de `GET /api/v1/discovery/status` (`ready`, `http_port`, `tls_port`, `tls_ready`, `deployment_platform`, `bridge_isolation_detected`, `whisker`, `mdns`, `interfaces`, `advertised_addresses`, `warnings`). Los campos requeridos no tienen default: un payload parcial falla a parsear en vez de inventar un estado vacío.
- `LinkClient.getDiscoveryStatus()` público (sin bearer) con tipos/nullabilidad del schema.
- `MichiDiscoveryVerifier` consulta `/server/info` y, si existe, `/discovery/status`; la ausencia del endpoint en R1.5 no invalida identidad.
- `MichiDiscoveryConvergence` conserva `serverTlsReady`, `serverTlsPort`, `serverReady`, `deploymentPlatform`, `discoveryStatus`; el estado del servidor no se deriva de un TXT.
- `DeviceDetailSheet` muestra Whisker/mDNS/interfaces/avisos/bridge isolation solo cuando la identidad/capacidades están verificadas.

### `/server/info` R1.6

- `ServerInfoDto`: `device_type`, `ready`, `tls_ready`, `tls_port`, `deployment_platform`, `commit`, `discovery{...}` como opcionales/nullable; R1.5 sigue funcionando.
- `ServerDiscoverySummaryDto` no convierte un campo ausente en lista/booleano falso.
- `MichiDiscoveryVerifier` prefiere `server/info` sobre `discovery/status` y mantiene `michi_id`/`public_key`/`home_id` coherentes.
- `UnifiedDevice` y `DiscoveredPeer` separan `serverTlsReady` (info) de `tlsReady` (TXT hint).

### TLS no configurado / UX honesta

- Nueva fase `MichiDevicePhase.TLS_NOT_CONFIGURED` (“TLS no configurado”).
- `DeviceActionResolver` no ofrece Control/AirCat/Biblioteca cuando `serverTlsReady == false`; permite inspeccionar/vincular/desconectar, nunca presentar Home/Control operativo.
- La tarjeta y el detalle omiten “Conectado” cuando la fase es TLS no configurado, TLS error, protocolo incompatible, identidad cambiada o revocado.
- `TLS_ERROR` y `PROTOCOL_ERROR` siguen siendo estados distintos de red/identidad.

### Reauth 401 y boot change

- `HomeSessionAuthority` sigue siendo la única autoridad single-flight.
- `PlaybackSessionManager.refreshRemotePlayback` detecta `401` en una lectura Home, invalida una vez, reautentica y reintenta **solo la lectura segura**; no degrada a legacy.
- Fallo `401` en una mutación: se reautentica en segundo plano y se reporta la mutación como no confirmada; **no se reintenta** una mutación ambigua.
- `SERVER_BOOT_MISMATCH`/`QUEUE_ID_MISMATCH`/`QUEUE_VERSION_CONFLICT` refrescan el snapshot autoritativo y no reintentan a ciegas.
- La reproducción local no se pausa durante la reautenticación.

### Queue degraded / 409

- `PlaybackSessionManager.reconcileRemoteQueue()` ejecuta `POST /queue/reconcile {}` y refresca playback+queue.
- `QueueScreen` muestra una acción “Reconciliar cola remota” cuando `queue_degraded`.
- Los 409 y `QUEUE_ITEM_NOT_FOUND`/`CONFLICTING_SELECTORS` siguen tipados y visibles; no hay fallback legacy tras conflicto R1.5.

### Vectores y pruebas

- `r16-universal-discovery-vectors.json` (Link `710cc17`) vendorizado en `michi-link-client/src/test/resources/contracts/` y `app/src/test/resources/contracts/`.
- `R16DiscoveryStatusTest`: endpoint público, parseo de diagnostics, ausencia no fabricada, `server/info` opcional.
- `R16DiscoveryContractTest`: TXT válidos/secretos, diagnostics, `server/info` R1.6, convergencia Whisker+mDNS por `michi_id`, endpoints IPv4+IPv6, identidad cambiada, fase TLS y bloqueo de acciones.
- `PlaybackReauthTest`: 401 → invalidate → una reautenticación single-flight → solo snapshot fresco.
- `RemoteCommandAuthorityTest`: conflicto de versión refresca snapshot y ejecuta una sola mutación; reconcile explícito.

## 2. Archivos principales

- `core/.../MichiDiscoveryStatus.kt`, `SyncModels.kt`
- `michi-link-client/.../LinkClient.kt`, `dto/ServerInfoDto.kt`, `EventClient.kt`, `MichiNsdDiscovery.kt`, `MichiAuthPolicy.kt`
- `app/.../devices/link/MichiDiscoveryConvergence.kt`, `MichiDiscoveryVerifier.kt`, `LinkDeviceRosterProjector.kt`
- `app/.../playback/PlaybackSessionManager.kt`, `PlaybackSessionState.kt`, `RemoteCommandModels.kt`
- `app/.../ui/screens/QueueScreen.kt`, `DevicesScreen.kt`, `devices/DeviceDetailSheet.kt`, `DeviceUiModels.kt`
- tests: `R16DiscoveryStatusTest`, `R16DiscoveryContractTest`, `PlaybackReauthTest`, `MichiAuthPolicyTest`, `R15QueuePlaybackContractTest`, `HomeSessionAuthorityTest`, `MichiDiscoveryConvergenceTest`.

## 3. Verificación

| Gate | Resultado |
|---|---|
| Link JVM | **PASS** — 255 tests |
| App normalDebug | **PASS** — 2969 tests |
| App fdroidDebug | **PASS** — 2969 tests |
| Core / AirCat / Player | **PASS** — 1095 / 414 / 234 |
| `./gradlew test` repo-wide | **PASS** — 618 s (run 0037) |
| Lint normalDebug | **PASS** (run 0041) |
| APK Normal/F-Droid debug+release | **PASS** (runs 0050/0051/0052; los intentos conjuntos 0043/0049 fallaron dentro de `lintVitalAnalyzeNormalRelease` y pasaron al reintento individual) |
| Instrumentado Android API 36 | **PASS** — 232 tests, 0 fallos, 25 skipped |
| Arquitectura / `git diff --check` | **PASS** |
| CI `46173665896` (head `64aca708`) | **PASS 9/9** — A lint, B unit normal, C unit F-Droid, D Room, E/F builds, G instrumentado API 36, H UI7, Quality Gate |
| Red real / Home E2E / AirCat E2E / físico / ZimaOS | **NOT_RUN** |

JVM/contratos e instrumentación local se reportan por separado; ningún PASS de CI/JVM se presenta como certificación de red/física.

## 4. Límites y blockers reales

- **No hay blocker de código por evolución upstream.** R1.6 se adoptó de forma aditiva; un SHA nuevo se compara, no se espera.
- **Único límite:** ausencia de servidor Micro vivo en LAN/ZimaOS y dispositivo físico para certificación real.
- MS-006/MS-007/MS-008/ML-005 quedaron resueltos en R1.6; no son blockers de Mobile.

## 5. Siguiente paso

Ejecutar el laboratorio A–O (`docs/devices/INTEROP_LAB_LOTE04.md`) contra Micro R1.6 `db7a2b6` en LAN/ZimaOS y un Android físico; medir `p50/p95` de detección y registrar evidencia. No repetir Lote 02/03.
