# Evidencia

## R1.7.3.2 MASTER INTEGRATED — 2026-12-02

- **Merge:** PR #33 MERGED `2026-12-02T21:30:06Z`; merge SHA `16f2d63b7a48b1b1d8d5d92e51560c3160439f8a`; parents `55ab42bc` + `18da49e3`; master CI `46984230388` intento 2 **9/9**.
- **Pre-merge audit:** 94-file PR diff classified; no protected production file modified; `d223eb74` cherry-picked as `e20de417` already in master; UI8 appearance/geometry changes test-only.
- **Residual risks:** late approval overwrite, stale lease generation and split sequence writes reproduced, then fixed with `saveMembershipIf`, serial/role-bound leases and one-commit sequence write; regression tests pass.
- **APK 868:** built from clean master checkout; exact APK verified on API 36: launch PASS, frozen-lab TLS PASS, ZimaOS TLS PASS, CA separation and v2 signature `ffc9339e…1fcf`; integrated-Micro E2E `BLOCKED_WAITING_SERVER_FREEZE`.
- **Micro:** `origin/main` `9f198504`, PR #27 `a9df2bf6` open/draft, PR #26 `be9785c` open; handoff `d8b9aaaf` is `HISTORICAL_ONLY`.
- **Physical:** ZimaOS/teléfono `NOT_RUN`; no physical certification claim.

## R1.7.3.2 PRODUCTION FIX — 2026-12-02 (supersede el cierre nominal)

- **APK build:** `7d818a1b0aae09e1fd6b7d3b5a19666df626dded`; **HEAD final:** `3ae175ee8223730f9c6c6d00513c5d4e6422c586`; CI final `46927259186` **9/9**.
- **P0 corregidos:** reads tipados FOUND/ABSENT/CORRUPT/STORAGE_UNAVAILABLE; secuencia causal persistente en vez de timestamps; `clearPendingIf` por request id; Keystore transitorio ya no borra prefs; recuperación explícita; lease cerrada ante fallo local.
- **Tests:** 3063 app + 297 Link + 416 AirCat = **3776/0/4**; F-Droid 3063/0/2; instrumentado **236/210/26**; lint/Room/arquitectura PASS.
- **Harness v2.1** (`r1.7.3.2-freeze-guard-v2.1`, imagen `r1.7.3.2-d8b9aaafa6`): FASE D AirCat adversarial, FASE E Control + matriz 8 casos, FASE F SSE drop/reconnect/rotación/restart **PASS 100%**; log SHA-256 `eff4f6342f62deeaa1123b992e9935b8175c9d249c5c08871eb6385ba4f1773a`.
- **NOT_RUN:** cliente Mobile adversarial en UI (cancel/resume/red), ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE).
- **APK 859:** frozen-lab `f1f4c38e…` (CA `95a4c8fd…`), ZimaOS `87e50131…` (CA `43f51795…`), Normal `357bf1e8…`, F-Droid `7a39eae4…`; releases unsigned `78be9929…`/`e82461fa…`.

## Lote 2026-11-27 — MIM-01..08 (parcial 09..11)

- **Commits publicados:** `d4082d6f` (implementación MIM), `c8036bc4` (evidencia), `af03ca41` (fix checker D57), `972795f4` (fix probes D57).
- **Baseline anterior:** `a737eb9f`.
- **SHA de código+CI verificado:** `f8a37cf3`.
- **CI:** GitHub Actions run `46068074299` (head `f8a37cf3`), intento 3 **SUCCESS** (Job A Lint, Job B/C unit, Job D migraciones, Job E/F builds, Job G instrumentado API 36, Job H release gate, Quality Gate). Los intentos 1 y 2 de Job F fallaron por HTTP 429 de Maven Central y pasaron al tercer intento; no fue un fallo de código. Run previo `46064991170` (`972795f4`) también verde.

### Baseline

- Mobile `a737eb9f5675e9cd3d4022446096ba240b0b4bfe` (`master`).
- Micro `b507b47ebd9dec17740ca26d9da8ddb8b045735b` (`refactor/killcritic-interop-r1`), limpio.
- Link `8dad0fb51128df98422bd74968e75f0ae8f85ccf` (`main`), limpio.
- Pin `vendor/michi-link` = `8dad0fb5` (coincide).
- Sin drift al cierre.

### Tooling

- Skills OpenCode usados: `using-chrisbanes-skills`, `to-plan`, `gradle-run`, `kotlin-api-design`, `kotlin-concurrency-and-flow`, `tdd`.
- Todos los comandos Gradle se ejecutaron con `gradle-run` (workflow `6ee55d197bec82d07c4be05028a3dd15`). Cero `./gradlew` directo.
- `git diff --check` sin errores.

### Comandos y resultados

| Comando | Resultado |
|---|---|
| `:michi-link-client:testDebugUnitTest` | PASS — 229 tests, 0 fallos |
| `:app:testNormalDebugUnitTest` | PASS — 2930 tests, 0 fallos |
| `:app:testFdroidDebugUnitTest` | PASS — 2930 tests, 0 fallos |
| `:app:lintNormalDebug` | PASS — BUILD SUCCESSFUL |
| `test` (repo-wide) | PASS — todas las unidades de `:core`, `:data`, `:player`, `:michi-link-client`, `:aircat-transfer`, `:app` |
| `python3 tools/check_settings_architecture.py` | PASS — gate D57 corregido (comentarios ignorados) |
| `:app:connectedNormalDebugAndroidTest` filtrado `ArtistEmbeddedTagsUiTest` | PASS en emulador API 36 |
| `:app:connectedNormalDebugAndroidTest` filtrado `K48R12SurfacePerformanceProbeTest` | PASS (2 tests) en emulador API 36 |
| CI run `46068074299` intento 3 | PASS — todos los jobs verdes |
| `:core:testDebugUnitTest --tests AirCatCapabilityPolicyTest` | PASS |
| `--tests HomeAuthCryptoTest` | PASS — 10 tests |
| `--tests HomeQueueContractTest` | PASS — 14 tests |
| `--tests HomeEnrollmentCoordinatorTest` | PASS — 7 tests |

Conteos obtenidos de `build/test-results/*.xml` (no estimados).

### Archivos nuevos (Mobile)

- `michi-link-client/src/main/java/org/michimusic/link/home/HomeAuthCrypto.kt`
- `michi-link-client/src/main/java/org/michimusic/link/home/HomeAuthDto.kt`
- `michi-link-client/src/main/java/org/michimusic/link/identity/MichiSigner.kt`
- `michi-link-client/src/main/java/org/michimusic/link/identity/ServerIdentityPolicy.kt`
- `michi-link-client/src/test/java/org/michimusic/link/home/HomeAuthCryptoTest.kt`
- `michi-link-client/src/test/java/org/michimusic/link/HomeQueueContractTest.kt`
- `app/src/main/java/org/michimusic/mobile/devices/home/HomeEnrollmentCoordinator.kt`
- `app/src/main/java/org/michimusic/mobile/devices/home/HomeMembershipStore.kt`
- `app/src/main/java/org/michimusic/mobile/devices/home/HomeMembershipPersistence.kt`
- `app/src/test/java/org/michimusic/mobile/devices/home/HomeEnrollmentCoordinatorTest.kt`

### Archivos modificados (Mobile, sin commit)

28 archivos versionados, +940/−230; además archivos nuevos sin seguimiento listados abajo (ver `git diff --stat` al cierre). Incluye `LinkClient.kt`, `QueueDto.kt`, `PlaybackSessionManager.kt`, `PlaybackSessionState.kt`, `QueueScreen.kt`, `SyncModule.kt`, `AirCatCapabilityPolicy.kt`, reglas de backup y tests.

### Evidencia criptográfica

Firmas comparadas byte a byte con `michi-link/tests/vectors/interop/micro-mobile-interop-vectors.json`:

- enrollment: `aPjc7KhYzS5WiexMph2QLGAtZkGEmZDw62i1Xip203XgSYlZpaFcsHxkZ_5iBp25yatLRlQ4T0ptaguS925FDQ`
- device auth: `BJtkvwhY-jRK_uM1wKGOSWZuG7ocJ9eukBdrkHYS5vSlTWCQEkG_1qNvv9Ni8dq03mWQmcrlukbmONrQ7oUjAg`
- server confirm: `9dc8fk0sVb3TdZdqElA72asiPDhAW8tDcz7HbnlnLtxoV4-K_SUvEp6GCca5yotTK7TewjYeP_0FBb9W2wLjAw`

### NO-RUN

- Android instrumentado: sin emulador/dispositivo.
- E2E red real/ZimaOS: sin servidor autorizado.
- TLS real, AirCat real, handoff físico, multicast real: NOT_RUN.

### Referencias de solo lectura

- Micro y Link permanecen limpios y en el mismo HEAD.
- No se ejecutó build, fetch, checkout ni escritura en ellos.

## LOTE 02 — 2026-11-27 (working tree, sin commit)

- **Base publicada:** `64db675e` (CI `46071123540` verde). LOTE 02 no se ha commiteado.
- **Skills cargados en esta sesión:** `using-chrisbanes-skills`, `to-plan`, `deliver-spec`, `kotlin-concurrency-and-flow`, `kotlin-api-design`, `kotlin-control-flow`, `compose-state-and-effects`, `compose-component-design`, `compose-ui-testing-patterns`, `gradle-run`, `tdd`, `systematic-debugging`, `code-review`.
- **Workflow gradle-run:** `730b654f01c862f8e98ad6face0b80c4`; cero `./gradlew` directo.

### Comandos y resultados

| Comando | Resultado |
|---|---|
| `:michi-link-client:testDebugUnitTest` | PASS — 237 tests |
| `:core:testDebugUnitTest` | PASS — 1095 tests |
| `:aircat-transfer:testDebugUnitTest` | PASS — 414 tests |
| `:player:testDebugUnitTest` | PASS — 234 tests |
| `:app:testNormalDebugUnitTest` | PASS — 2942 tests |
| `:app:testFdroidDebugUnitTest` | PASS — 2942 tests |
| `:app:lintNormalDebug` | PASS |
| `python3 tools/check_settings_architecture.py` | PASS |
| `git diff --check` | PASS |
| Instrumentado LOTE 02 | **NOT_RUN** (emulador disponible, pero no se ejecutó la suite conectada completa en este lote) |

### Evidencia de MIM-07

- `HomeSessionAuthorityTest`: single-flight (dos llamadas concurrentes, un challenge), TTL/lease, `MEMBER_REVOKED` limpia membership y no reintenta, `REVOCATION_STORE_UNAVAILABLE` entra en BACKOFF y no genera tormenta, `invalidate` permite reauth con nueva generación.
- `LinkClient.acceptVerifiedHomeSession` sólo acepta `VerifiedHomeSession` producido por `HomeServerSessionVerifier`; ya no hay instalación por prefijo. `isHomeSessionValid` exige contexto Home y TTL.
- `EventClient`: replay 0 y `CancellationException` rethrow.

### Evidencia de MIM-05.5

- `HomeEnrollmentService` desacopla el controlador de la implementación; `MichiLinkTrustControllerTest` prueba request explícito, pending, approved→ENROLLED_OFFLINE (no conectado) y ausencia de coordinador.
- `MichiLinkTrustHost`/`DevicesScreen` reciben coordinador y autoridad por Koin; el QR existente sigue siendo el ancla.

### Evidencia de MIM-03/MIM-08/MIM-10

- `ServerFeatureTruthTest`: ausente ≠ `{}` ≠ `false`; `mergeServerFeatures` conserva histórico sólo si falta el campo.
- `PlaybackStateTruthTest`: lifecycle `stopped`/`ended`/`failed` no se convierte en `paused`; `generation_id` modelado.
- `RemoteCommandAuthorityTest`: delete/jump/reorder por `queue_item_id` con pistas duplicadas; postcondición exacta; `CONFLICT` cuando la instancia cambió.
- `AirCatOperationCoordinator` resuelve la sesión Home antes de `deviceToken`; falla cerrado sin lease.
- `HomeQueueContractTest`: `addQueueItems` conserva duplicados intencionales.

### NO-RUN / límites

- Suite instrumentada completa y pruebas de UI nuevas en emulador: **NOT_RUN** en este lote.
- E2E red real Micro Server/ZimaOS, TLS real, AirCat real, revocación real y handoff físico: **NOT_RUN**.
- Micro/Link no se modificaron; siguen limpios.


### DRIFT externo al cierre de LOTE 02

- Link local `main` pasó de `8dad0fb51128df98422bd74968e75f0ae8f85ccf` a `ea76ee0e3ffabf23c921db71454cd6294b7ae960` (R1.5, commits `7060b61` + `ea76ee0`). Árbol limpio.
- Micro HEAD sigue `b507b47ebd9dec17740ca26d9da8ddb8b045735b`, pero al cierre su working tree tiene 24 entradas R1.5 (docs/handoff, tests `interop_r1_5_*` y `vendor/michi-link` → `ea76ee0e`). No fue escrito por MIM.
- R1.5 schemas incluyen `queue_item_id`, `expected_queue_version`, `server_boot_id`, `position: next/after_item_id`, `desktop` en membership, roster completo, `lifecycle`/`generation_id`, `repeat_mode`/`shuffle_enabled`, `previous_volume` y `unmute` con volumen previo.
- **No se adopta R1.5 en Mobile** hasta que Micro commitee esos cambios y fije el pin; LOTE 02 sigue certificado contra R1.4 `8dad0fb5`.

## LOTE 03 — 2026-11-27 (commit `49a0109c`)

- **Workflow gradle-run:** `4b4e7dba90c9bcaab4a40a308eef50e8`; cero `./gradlew` directo.
- **Skills cargados:** `using-chrisbanes-skills`, `to-plan`, `deliver-spec`, `kotlin-concurrency-and-flow`, `kotlin-api-design`, `kotlin-control-flow`, `compose-state-and-effects`, `compose-component-design`, `compose-ui-testing-patterns`, `gradle-run`, `tdd`, `systematic-debugging`, `code-review`.

### Comandos y resultados

| Comando | Resultado |
|---|---|
| `:michi-link-client:testDebugUnitTest` | PASS — 237 tests |
| `:core:testDebugUnitTest` | PASS — 1095 |
| `:aircat-transfer:testDebugUnitTest` | PASS — 414 |
| `:player:testDebugUnitTest` | PASS — 234 |
| `:app:testNormalDebugUnitTest` | PASS — 2948 |
| `:app:testFdroidDebugUnitTest` | PASS — 2948 |
| `:app:lintNormalDebug` | PASS |
| `python3 tools/check_settings_architecture.py` | PASS |
| `git diff --check` | PASS |
| Instrumentado LOTE 03 | **NOT_RUN** |

### Evidencia MIM-03

- `DeviceAccessState` en `core/.../DeviceAccessState.kt`; `UnifiedDevice.accessState`.
- `LinkDeviceRosterProjectorTest`: legacy reachable ≠ Home authorized, Home enrolled sin lease ≠ authenticated, Home authenticated, discovery verified only identity, unsigned none, revoked terminal.
- `AirCatEligibilityPolicy` y `DeviceActionResolver` bloquean AirCat si `homeAuthorized && !authenticated`.
- `DeviceUiModels` distingue `HOME_ENROLLED`/`HOME_AUTHENTICATED`; `DeviceDetailSheet` muestra badge.
- `LinkDiscovery` deduplica por `michiId` verificado; auditoría en `docs/devices/DISCOVERY_AUTH_STATE_AUDIT.md` (mDNS/Tailscale no implementados).

### Evidencia MIM-09/MIM-07/MIM-11

- Handoff `PlaybackSessionManager`: confirma `playing`, track e índice observados antes de pausar el origen; normaliza índice -1; el audio local sigue si no confirma.
- Reauth Home desde el polling (`refreshRemotePlayback`/`refreshRemoteQueue`) y `EventClient` con `tokenProvider` que relee el bearer en cada reconnect.
- Runbook `docs/runbooks/HOME_ENROLLMENT.md`; badges Home en UI.

### DRIFT

- Link `main` `ea76ee0e` (R1.5, limpio); Micro HEAD `b507b47` con 12 archivos R1.5 y vendor a `ea76ee0e` (sin commit). No adoptado; Mobile sigue R1.4 `8dad0fb5`.

## CI remoto y corrección — 2026-11-28

- **Push:** `64db675e..1edbf73f` a `origin/master`, sin force; no hubo rechazo de protección.
- **Run `46099034554` (head `1edbf73f`):**
  - Attempt 1: PASS en Job A (lint), C (fdroid), D (Room), E (build normal), F (build fdroid) y H (UI7 gate). FAIL en Job B (un test de `PlaybackSessionManagerTest` que pasa en aislamiento y pasó en el rerun) y en Job G.
  - Attempt 2 (`--failed`): Job B PASS. Job G FAIL de forma determinista en `MetadataEditorLibraryReopenInstrumentedTest`.
  - Quality Gate FAIL por Job G.
- **Causa raíz (Job G):** `NoDefinitionFoundException: No definition found for type 'HomeMembershipPersistence'` al crear `PlaybackSessionManager` desde `SyncModule.kt:65`. `HomeEnrollmentCoordinator` y `HomeSessionAuthority` ya dependían de la interfaz, pero el módulo sólo registraba el `HomeMembershipStore` concreto. Era un fallo de arranque real, no un test defectuoso.
- **Fix:** `single<HomeMembershipPersistence> { get<HomeMembershipStore>() }` en `SyncModule`; una sola instancia del store. Ningún test fue modificado, debilitado ni eliminado.
- **Validación local (mediaStore limpio, emulador API 36):**
  - `:app:connectedNormalDebugAndroidTest` PASS — 232 tests, 0 fallos, 25 skipped, 4m45s.
  - El test original de Metadata Editor pasa en 15 s ejecutado solo.
  - El "track missing" observado en el AVD era estado residual: 31 filas de audio de ejecuciones previas en `MediaStore`. Al vaciarlas, el mismo test y toda la suite pasan; no es una regresión de producto.
- **Re-run de CI:** run `46104446846` (head `6003e582`) **SUCCESS**. Job A (lint), B (unit normal), C (unit F-Droid), D (Room), E (build normal), F (build F-Droid), G (instrumentado normal API 36) y H (UI7 gate) verdes; Quality Gate verde. Ningún test fue modificado.

## LOTE 04 — 2026-11-28 (publicado)

- **Base:** `31fd1477` (CI `46105945553` verde). Al inicio: Micro `e0c552a` (R1.5, PR #26) con `vendor/michi-link` = `ea76ee0e`; Link `ea76ee0e`. Durante el lote Antigravity publicó R1.6: Micro `6607bb4` (R1.6 + WebUI action registry), Link `710cc17`, pin `710cc17`. Mobile adoptó R1.5 y la convergencia R1.6. R1.6 es la línea de convergencia, no un blocker (D029).
- **Workflow gradle-run:** `a4606b507140139a83cf9b3771264ce6`; cero `./gradlew` directo.
- **Skills cargados:** `using-chrisbanes-skills`, `to-plan`, `gradle-run`, `kotlin-api-design`, `kotlin-concurrency-and-flow` (más los de LOTE 02/03 ya documentados).
- **Alcance:** MIM04-01..11. Solo Mobile; Micro/Link/Player/Stream intactos.
- **Commits:** `526b6920` implementación; `64aca708` fix de lint NSD; commit docs de evidencia final.
- **CI:** run `46172782783` (head `526b6920`) FAIL en Job A por `MissingPermission`/`NewApi` en `MichiNsdDiscovery`; fix `64aca708`; run `46173665896` (head `64aca708`) **SUCCESS 9/9** (A lint, B unit normal, C unit F-Droid, D Room, E build normal, F build F-Droid, G instrumentado API 36, H UI7, Quality Gate).

### Evidencia y límites

- **Commit de implementación:** `8e27cf57d5fbcabc9c0174f7241b0412d43a6d1b` (`feat(interop): close LOTE 06 verification and presence gaps`).
- **Workflow gradle-run:** `a4606b507140139a83cf9b3771264ce6`.
- **Comandos/resultados:**
  - `:michi-link-client:testDebugUnitTest` — **PASS**, 255 tests, 0 fallos.
  - `:app:testNormalDebugUnitTest` — **PASS**, 2970 tests, 0 fallos (run 0047).
  - `:app:testFdroidDebugUnitTest` — **PASS**, 2970 tests, 0 fallos (run 0047).
  - `:core:testDebugUnitTest` — **PASS**, 1095 tests.
  - `:aircat-transfer:testDebugUnitTest` — **PASS**, 414 tests.
  - `:player:testDebugUnitTest` — **PASS**, 234 tests.
  - `./gradlew test` repo-wide (normal/fdroid/playstore debug+release) — **PASS** (618 s, run 0037); re-ejecuciones dirigidas link/app normal — **PASS** (runs 0036/0033/0034).
  - `:app:lintNormalDebug` — **PASS** (run 0047).
  - `assembleNormalDebug assembleFdroidDebug assembleNormalRelease assembleFdroidRelease` — **PASS** (runs 0050/0051/0052; los intentos conjuntos 0043/0049 fallaron dentro de `lintVitalAnalyzeNormalRelease` y pasaron al reintento individual, sin cambio de código).
  - `python3 tools/check_settings_architecture.py` — **PASS**.
  - `git diff --check` — **PASS**.
- **Instrumentado Android:** local `:app:connectedNormalDebugAndroidTest` API 36 — **PASS**, 232 tests, 0 fallos, 25 skipped, 5m04s (run 0048); CI Job G PASS en `46173665896`.
- **NO-RUN:** `REAL_NETWORK`, `PHYSICAL_ANDROID`, `ZIMAOS_PHYSICAL`, AirCat E2E real, Home E2E real. No hay servidor autorizado vivo ni hardware físico en esta sesión. La evolución R1.6 no es blocker (D029).
- **No se declara certificación** de discovery real, Home E2E, AirCat E2E, handoff físico ni Docker/ZimaOS por pasar JVM/CI.

### Evidencia específica MIM04

- `MichiAuthPolicyTest` (7 tests): legacy-only conserva su bearer; Home-anchored sobre HTTP falla con `TlsRequired` sin request; lease verificada es el único bearer HTTPS; expiración/limpieza falla cerrado; `pinnedAirCatSession` hereda servidor/origen/SPKI; servidor fijado distinto rechaza la sesión.
- `HomeSessionAuthorityTest`: dos orígenes/pines del mismo Home no reutilizan lease; expiración monotónica fuerza reauth; revocación limpia membership; single-flight.
- `R15QueuePlaybackContractTest` (8 tests): jump atómico, add-next con duplicados, precondiciones, `QUEUE_VERSION_CONFLICT`/`SERVER_BOOT_MISMATCH`/`CONFLICTING_SELECTORS` tipados, queue items y playback nullable.
- `MichiDiscoveryConvergenceTest`: convergencia Whisker+mDNS por `michi_id`, endpoints alternativos, provisional sin capabilities, promoción `SERVER_VERIFIED`, mismatch, TTL y TXT sin `public_key`.
- `R16DiscoveryStatusTest` (4 tests): `/discovery/status` público, parseo de campos requeridos, ausencia no fabricada, `server/info` R1.6 nullable.
- `R16DiscoveryContractTest`: vectores R1.6 válidos/secretos, diagnostics, `server/info` sin TLS, convergencia identidad/endpoints IPv4+IPv6, identidad cambiada y bloqueo de acciones TLS/identidad.
- `PlaybackReauthTest`: 401 en lectura Home → invalidate + una reautenticación single-flight + solo snapshot fresco.
- `RemoteCommandAuthorityTest`: `QUEUE_VERSION_CONFLICT` refresca snapshot sin reintentar la mutación; reconcile explícito de `QUEUE_DEGRADED`.
- `HomeQueueContractTest` actualizado al jump atómico R1.5 y a los 409 tipados.
- `PlaybackSessionManagerTest`/`RemoteCommandAuthorityTest`: add-next atómico, rebinding y precondiciones de repeat/shuffle.

### Divergencias nuevas

- MS-006, MS-007, MS-008, ML-005 documentadas en `docs/devices/DISCOVERY_INTEROP_AUDIT_LOTE04.md` y `07_LOTE04_HALLAZGOS_ANTIGRAVITY.md`; Antigravity las cerró en origen en R1.6.
- No son bloqueos: mDNS es provisional y `server/info` es la verdad de identidad/capacidades. La convergencia con R1.6 se continúa en Mobile; el único límite es la ausencia de entorno real para certificar.

## LOTE 05 — 2026-11-28 (working tree, sin commit)

- **Base:** `bebba958` (Lote 04 publicado, CI `46175477719` verde). Micro `b8146eb`, Link `2969493` (R1.7), read-only. R1.7 adoptado aditivamente.
- **Commits Lote 05:** `6231a8c3215fac13f36b3ea65927013359d7ed1c` (`feat(interop): close LOTE 05 discovery, identity and handoff gaps`) y `98c3ff17b99a0fb7a555a3dd86d6358741d79695` (`fix(link): keep SSE failure observable during reconnect backoff`).
- **Workflow gradle-run:** `a4606b507140139a83cf9b3771264ce6`; sin `./gradlew` directo.
- **Cambios:** discovery continuo con bootstrap 10 s; caché contextual de verificación; NSD generacional; evidencia de identidad; publicación atómica de lease Home; guard de autoridad AirCat; `queue_version=0` y jump sin índice legacy.
- **Tests JVM:** link 269; app normal/fdroid 3000; core 1095; data 1073; player 234; aircat 414; `./gradlew test` repo-wide **PASS** (run 0102, 505 s, pre-fix). Tras el fix: link 269 **PASS** (run 0109) y app normal/fdroid 3000/3000 **PASS** (run 0110). CI `46201374203` **9/9 PASS**; Job B primero falló en `EventClientTest` (timeout no-SSE) y quedó corregido. 27 tests nuevos.
- **Tests P1:** `HomeEnrollmentProjectionTest` (7), `HomeEnrollmentCoordinatorTest` ampliado (10), `PlaybackSessionManagerTest` ampliado (handoff sin confirmación/cola vacía/track ausente/controlador superado), `DevicesScreenTest` (pending no conectado, autenticado sí), `ConnectionManagerTest` (IP nueva, offline/recovery, gate Home), `EventClientTest` (blank bearer, non-SSE, bearer releído, restart sin replay, evento malformado).
- **Lint/instrumentado/APK:** `./gradlew lint` **PASS** (run 0103); instrumentado API 36 **PASS** 232/0/25 (run 0104) y también en CI. APK post-fix debug **PASS** (run 0111), release Normal/F-Droid **PASS** (runs 0112/0113); SHA-256 en `09_MIM_ANDROID_INSTALLATION.md`. Release sin firma no publicable.
- **NO-RUN:** REAL_NETWORK, PHYSICAL_ANDROID, ZIMAOS_PHYSICAL, E2E Home/AirCat real, TLS real.
- **Límites:** bidirectional presence sigue gap contractual `ML-006`; handoff Player/Stream sin contrato (MP-001/MSTR-001). Enrollment/handoff tienen implementación y JVM, no certificación física.

## LOTE 06 — 2026-11-29 (publicado)

- **Commits:** `8e27cf57d5fbcabc9c0174f7241b0412d43a6d1b` implementación; `727bfdfd39e5618c96f8beb665a8ca13512731d0` evidencia.
- **CI:** [run `46215626283`](https://github.com/pitydah/michi-music-mobile/actions/runs/46215626283) **9/9 PASS**.

- **Base:** `f07e53e8` (Lote 05 publicado, CI `46203961122` 9/9). Micro `f7d0923` (R1.7.1, vendor `3dcf34a`), Link `3dcf34a`, read-only.
- **Workflow gradle-run:** `a4606b507140139a83cf9b3771264ce6`.
- **MIM06-01:** `MichiVerificationCache` por contexto completo (scheme/host/port/generation/boot/key), snapshot por endpoint, backoff y límite de concurrencia. `SyncViewModel` converge observaciones originales; tests Whisker+mDNS, dos endpoints, boot nuevo, fallo/429, late response y contradicción mDNS vs Whisker.
- **MIM06-02:** ML-006 `MichiClientPresence` con vector dorado byte-exacto (seed 0x44, firma `GjS-...`), sin host/port, `serverless_client`; `LinkDiscovery` TTL 2 y emisión 25 s; `ClientPresencePublisher` foreground-only y generación persistida.
- **MIM06-03:** lease revalidada contra identidad/membership/ancla/SPKI/origen/trust epoch; tests de identidad regenerada, membership reemplazada y 401 de generación vieja.
- **MIM06-04:** pin/origen/servidor/cliente del transporte AirCat ligados al lease; tests de pin/cliente distintos. E2E AirCat real NO-RUN.
- **MIM06-05:** precondiciones capturadas en el gesto para jump/remove/reorder/add/clear/repeat/shuffle y handoff; tests de cola/gesto y reorder con `expectedQueueVersion` capturado.
- **MIM06-06:** proyección enrollment y UI existentes preservadas; sin E2E real de biblioteca/Control.
- **Tests JVM:** link 277 (1 skipped lab opt-in), app normal/fdroid 3013/3013, core 1095, data 1073, player 234, aircat 414; `./gradlew test` **PASS** (run 0141, 497 s); link re-run 0152 = 277 (1 skipped lab opt-in).
- **Lint:** **PASS** (run 0151).
- **Laboratorio real (TLS):** Micro R1.7.1 `f7d0923` en contenedor aislado `/tmp/opencode`, volúmenes sintéticos; `/health/ready`, `/server/info` con `commit=f7d0923...`, `tls_ready=true`; TLS con CA de laboratorio + SPKI pin **PASS**; `POST /api/v1/identity/prove` **PASS** (nonce/firma). `LinkClient` de producción contra TLS real: **PASS** (run 0146, test opt-in `Michi06LabTlsTest`). Contenedor detenido tras la evidencia.
- **Instrumentado Android:** API 36 **PASS** 232/0/25 (run 0147).
- **APK:** Normal/F-Droid debug **PASS** (run 0148), release Normal/F-Droid unsigned **PASS** (runs 0149/0150); SHA en `14_MIM06_APK_DELIVERY.md`.
- **NO-RUN:** Home enrollment/approval real, biblioteca remota, Control, AirCat, Android físico, ZimaOS, suspensión real y revocación E2E. El emulador no certifica multicast/LAN.

- **R1.7.2 observado al cierre:** Link avanzó de `3dcf34a` a `c21692c` (orden temporal ML-006 y vectores Unicode). Micro sigue vendorizando `3dcf34a`. No se consumió R1.7.2; el emisor ML-006 de Mobile mantiene el formato firmado R1.7.1. Convergencia, no blocker.

- **Árboles externos al cierre:** Link avanzó a `c21692c` (R1.7.2) y quedó limpio; Micro conserva HEAD `f7d0923` pero su working tree tiene cambios upstream (events/discovery/scent/engine/vendor). No fueron realizados ni consumidos por Mobile; el laboratorio usó la imagen canónica construida desde `f7d0923`, no el working tree modificado.


## LOTE 07 — 2026-11-29 (publicada, PR #33)

- **Base:** `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e`. Micro R1.7.2 `be9785cac5d1a464a9405d18d8516dc5f264e94a`; Link `c21692c8a47e6d141df8d3a26fed619a1cc531ff`; solo lectura.
- **Commits:** `02c60262` (`feat(link): classify Home, canonical and legacy pairing QR payloads`), `fac276a9` (`feat(sync): replace anonymous PIN pairing with explicit recovery flows`), `904c08ec` (`build(app): add debug-only lab CA trust for ZimaOS validation`).
- **Workflow gradle-run:** `a5615292173a231d298ccef17b151600`; sin `./gradlew` directo.
- **Publicación:** `origin/fix/lote07-pairing-recovery` en `a5e340234a18539383e0809ccdeded7ff94a0e3e`; PR draft https://github.com/pitydah/michi-music-mobile/pull/33; sin merge.
- **CI:** run `46328202852` sobre `a5e340234a18539383e0809ccdeded7ff94a0e3e` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46328202852). Jobs: Lint, Unit Normal, Unit F-Droid, Room, Build Normal, Build F-Droid, Instrumented API 36, UI7 Release Gate, Quality Gate.
- **Implementación:** `PairingQrClassifier`; `PairingFlowModels`; `preparePairingDetailed` con identidad/PoP/Home/TLS; `claimLegacyServerQr` sobre el endpoint público; sesión de receptor `begin/confirm` con single-flight y reintento; `PairingFlowStatusCard`; guardas de bloqueo; CA debug `-PmichiLabCa`.
- **Tests finales (run 0042):** app `3028/0/0/0`, Link `281/0/0/1` (skip opt-in de laboratorio), AirCat `414/0/0/0`; total **3723 JVM**, 0 fallos. Instrumentado API 36 `208/0/26` **PASS** (run 0046). Lint `:app:lintNormalDebug` **PASS** (run 0043).
- **Tests nuevos:** 11 en `SyncViewModelTest` (MM01–MM06, MM08, MM09, MM17), 4 en `PairingQrClassifierTest`, 3 en `PairingFlowStatusCardTest`, actualización de `QrScannerDialogTest`/`QrPairingParserTest`.
- **APK:** `app-normal-debug-labca.apk` `97c71225031697c222554f9766b51d0e6b1fa9e12bf166e6e48e4192c4c76de6` (CA `43f51795…` exacta); `app-normal-debug.apk` `5bb348d4a64e8e7e1e29fac9001b9fced5ef0a5dd54a2a610496de8ae8d36f1e`; `app-fdroid-debug.apk` `54a96e122ed8aa6b3fc6463d95a969e2b56ec5ae612e42de4a9b4fe1e65173c6`. Firma `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`, `applicationId org.michimusic.mobile.debug`, versionCode 822.
- **Release:** `mergeNormalReleaseResources` y ambos debug estándar sin `res/raw/michi_lab_ca.pem`. La tarea borra el ancla al quitar la propiedad.
- **NO-RUN:** `ZIMAOS_PHYSICAL`, `PHYSICAL_ANDROID`, `REAL_NETWORK`, Home/claim/TLS reales desde Android. Instalación en `25010PN30G` (`26dfb91d`): **BLOCKED_HARDWARE** (sólo emulador en `adb devices`).
- **Docs:** `docs/interop/LOTE07_*.md` y `docs/implementation/MIM_INTEROP_LOTE_07.md`.


## LOTE 07.1 — 2026-11-30 (código `69ed438b`, PR #33)

- **Base:** `b49b2b48e5fb40a025e93561e71e753d66cb6ec1`. Micro R1.7.3 `9c6232c5e7fea4584e6590476c38aa5311b84e16`; Link `c21692c8a47e6d141df8d3a26fed619a1cc531ff`; solo lectura.
- **Commits:** `b4697305` (QR v1/rate limit), `bd580881` (claim/Home reuse/epoch), `a22b2b53` (CA input), `b783161c` (TLS/R1.7.3 lab tests), `69ed438b` (fence stale Home/prep).
- **Tests JVM:** app `3042/0/0/0`, Link `292/0/0/2`, AirCat `414/0/0/0`; total **3748**, 0 fallos (run 0063). `:app:lint` **PASS** (0055), arquitectura PASS, Room 3→4/10→11/11→12 PASS (0050).
- **Instrumentado:** API 36 234 tests, 208 ejecutados, 26 skipped, 0 fallos (run 0066). **TLS Android** con APK lab: `M71LabTlsInstrumentedTest` **1/1 PASS** contra `https://10.0.2.2:19443` y CA debug (sin bypass de hostname/SPKI).
- **Micro R1.7.3 real:** QR real `0x660b5c0c…` reclamado por `LinkClient` y lectura protegida **PASS**; `M71HomeLabTest` enrollment→aprobación→membership→auth→`/playback/state` **PASS**; revocación admin → `INVALID_TOKEN` **PASS**.
- **Defectos R1.7.3 descubiertos:** `purpose` y `membership.version/roles` se omitían por serialización; corregidos con `@EncodeDefault`.
- **CA:** mismo path con contenido cambiado re-ejecuta (0014/0015); quitar propiedad borra (0016); private key falla explícito (0017); release y debug estándar sin `michi_lab_ca.pem`.
- **APK:** `app-normal-debug-labca.apk` `f7b4173abbdabc67579a02a02ac56d38dd69268312eabf8d47abb835bb17ce90`; `app-normal-debug.apk` `1f60d26f8df389cc87b8fc1a2553e1c7e4abc68d82eb2a2f8a8249eb3438f25b`; `app-fdroid-debug.apk` `fe051bc0f165ebd7b4a6e4788c5d8f9d44dce1afd81c383cc816e84e44653317`; versionCode 835; firma `ffc9339e…`.
- **CI:** run `46339744461` sobre `69ed438b496674cdab81ce80f34425d3f1379a6d` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46339744461): Lint, Unit Normal/F-Droid, Room, Build Normal/F-Droid, Instrumented API 36, UI7 Release Gate, Quality Gate.
- **NO-RUN/BLOCKED:** `ZIMAOS_PHYSICAL`, `PHYSICAL_ANDROID`, instalación en `26dfb91d` BLOCKED_HARDWARE. Release unsigned. HEAD documental se valida al publicar.


## LOTE 07.3.1 — 2026-11-30 (commits publicados)

- **Base:** `a427f22f3c1f17db7a69ec4a9ff1a2945091a727`; Micro R1.7.3.1 `a1d04ec7a696521452f5c5069e4bc82fd43dc5bb`; Link `c21692c8…`, solo lectura.
- **P0 corregido:** `ED25519_CHALLENGE` ya no confirma con `pin=null`; abre sesión (`pairStart`) y la UI pide el PIN del servidor; `PairConfirmRequestDto.pin` es `String` obligatorio. Test `R1731 Ed25519 challenge opens a PIN session...`.
- **Fixtures:** `R1731ContractFixtureTest` (server-info/QR legacy/serialización/Home defaults), `R1731HomeQrFixtureTest` (10 campos Home), `M71LabMicroTest`/`M71LabTlsInstrumentedTest` con commit 3.1 configurable.
- **JVM run 0028/0027:** app `3043/0/0/1`, Link `296/0/0/1`, AirCat `416/0/0/0`; total **3755**, 0 fallos.
- **Instrumentado run 0021:** 234 tests, 208 ejecutados, 26 skipped, 0 fallos. El primer run 0018 falló en un test visual ajeno por emulador; aislado y rerun PASS.
- **Lab R1.7.3.1 imagen `r1.7.3.1-a1d04ec7a6`:** QR legacy claim + protected read PASS; Home enrollment/aprobación/auth/revocación PASS (lectura revocada `INVALID_TOKEN`); TLS Android 3.1 PASS.
- **Gates:** lint 0017 PASS; F-Droid 0022 PASS; Room 0026 PASS; arquitectura PASS; builds 0023/0024 PASS.
- **APK:** versionCode 838; lab-CA `2121bc88fddbcd1d882f31c42b169b4ba5df3c5dfa252adb68f17e17b57d2193`; Normal `bc2809ff4ace911b79ef17fa4523e1e37d768cf1d048543fae5fc4712d44c703`; F-Droid `fe6784186ba2a1532044cbc252f5fcc34c18202284e3d048739eea0220c0d445`; release unsigned sin CA.
- **CI código:** run `46522797740` sobre `26e46e2f39f3fa235b9bd766b8382361ba5ab140` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46522797740): Lint, Unit Normal/F-Droid, Room, Build Normal/F-Droid, Instrumented API 36, UI7 Release Gate y Quality Gate.
- **NO-RUN/BLOCKED:** `ZIMAOS_PHYSICAL`, `PHYSICAL_ANDROID`, WSS, AirCat físico, instalación `26dfb91d`; HEAD documental CI al publicar.


## LOTE 07.3.2 — 2026-11-30 (histórico; ver FINAL CLOSURE 2026-12-01)

- **Base:** `97a327d6`; **commits:** `62a4e6d0`, `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`; Micro final `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920`; Link `c21692c8…`.
- **P1 corregido:** `MEMBERSHIP_STALE` deja de ser ERROR genérico: limpia membership/pending local, fase `MEMBERSHIP_STALE`, proyección `STALE`, re-enrollment QR; `MEMBERSHIP_STORE_UNAVAILABLE` BACKOFF. Tests `HomeSessionAuthorityTest`/`HomeEnrollmentProjectionTest`.
- **Lab Micro final** (imagen `r1.7.3.1-6b2dc75e02`, commit verificado): QR legacy claim PASS; Home enrollment/aprobación/auth PASS; PIN Ed25519 real (`R1732PinLabTest`, PIN admin HTTPS, misma sesión, replay FAIL) PASS; revocación PASS; TLS Android PASS.
- **JVM:** app `3046/0/0/2`, Link `296/0/0/2`, AirCat `416/0/0/0` = **3758**, 0 fallos, 4 skips opt-in sin lab; con lab activo `R1732PinLabTest` PASS. Instrumentado API 36 `234` (208/0/26) run 0011; Lint 0006, F-Droid 0007, Room 0012.
- **APK:** versionCode 841; lab `09bdb91f4f23b09ea7b29d0d5035790702d7a25838e3d58ffb26d63624ed52d3`; Normal `1cfae87c12e7561c870397a976f0f88b1e775d737406b3a9d49fef55e57c2c8d`; F-Droid `40f75d31e6c20a9e1292239d01f5706c206e6bd8aa796e6e9890cf0734dec067`; release unsigned sin CA.
- **CI:** código run `46544195795` (intento 2) **9/9 PASS**. Docs commit `26355cfb1f0fcf21b0e802233bed1a56b086f968` con run `46548541776` (intento 2) **9/9 PASS**; intento 1 Job G falló por timeout de `GenreDetailHeaderComposeTest`, que pasó 5/5 en emulador local y en el rerun.
- **NO-RUN/BLOCKED:** WSS Mobile, AirCat/Control real, discovery multicast físico, `ZIMAOS_PHYSICAL`, `26dfb91d`.


## LOTE 07.3.2 FINAL CLOSURE — 2026-12-01 (código publicado, docs pendientes)

- **Base:** `c01631d9`; **código:** `a3bced8a` (`03df176f`, `cfd1d8fa`, `a3bced8a`); **Micro:** doc `6c65f7ca`, funcional `64d831a1`; **imagen:** `r1.7.3.2-64d831a142`, digest `sha256:56134e4f06e3488ed8c0a7a128ac5339a528cf4c053a28f9f567f3541fd69349`; **tarball:** `318df52493131ce35bd1374ce84a57e354c1f9dcab42c999d68d4a4a6cc211cf` (224,882,176 bytes, `sha256sum -c` PASS); **Link:** `c21692c8…`.
- **`/server/info`:** `commit=64d831a1425ae7dfeb70c2094a0172502c9984f9`, `tls_ready=true`, `1.0.0-rc.4`.
- **Home nuevos errores:** `MEMBERSHIP_STORE_CORRUPT` sin lease/backoff 60 s/membresía conservada; `SESSION_STORE_UNAVAILABLE` BACKOFF; `MEMBERSHIP_STALE` y revocación tardía con CAS; tests deterministas PASS.
- **Lab real:** QR legacy fresh PASS; Home enrollment/approve/auth/protected read/revoke PASS; PIN wrong + same-session + replay + 429/Retry-After PASS; TLS Android 1/1 PASS; AirCat 2 pistas manifest/authorize/download/SHA-256 + nonce replay + post-revocación PASS; SSE connect/event/revoke PASS.
- **Control:** `NO_OUTPUT_SELECTED` real; `set_volume=35` y `stop` PASS; play/pause/seek/queue/handoff NOT_RUN por falta de output pareado.
- **JVM:** app `3051/0/0/0`, Link `296/0/0/1`, AirCat `416/0/0/0` = **3763**, 0 fallos; F-Droid `3051/0/0/0`; instrumentado API 36 `234` (208/0/26); lint/Room/arquitectura PASS.
- **APK:** versionCode 843; lab `5ff682d3…`, Normal `a9002d21…`, F-Droid `3cd6dcd3…`; release unsigned `79d70a36…`/`37c5f4d2…`; firma debug `ffc9339e…`; CA `43f51795…` sólo lab.
- **CI:** código `a3bced8a` run `46746783142` (intento 3) 9/9; intentos 1/2 fallaron en tests instrumentados no relacionados (`GenreLibraryPanelComposeTest`, `MetadataEditorLibraryReopenInstrumentedTest`), local PASS, sin cambio de código. CI documental: run `46757233378` (intento 2) **9/9 PASS** en `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`.
- **NO-RUN/BLOCKED:** Control play real, AirCat cancel/resume/mid-stream, SSE reconnect/reauth/IP/restart, `ZIMAOS_PHYSICAL`, `26dfb91d`.


## R1.7.3.2 FINAL CERTIFICATION — 2026-12-02

- **Build:** APK `7d818a1b`; HEAD final `3ae175ee`; CI final `46927259186` 9/9; docs `69a6f3ad`/CI `46930857776`; APK 859 desde worktree detached limpio.
- **CAS:** `clearMembershipIf` abstracto con `MembershipClearResult` (`CLEARED`/`SUPERSEDED`/`STORAGE_FAILED`); `HomeMembershipStore` bajo lock estático, sólo `CLEARED` con commit durable; `STORAGE_FAILED` no autoriza.
- **Tests:** app 3063/0/2, Link 297/0/2, AirCat 416/0/0 = **3776/0/4**; F-Droid 3063/0/2; instrumentado 236/210/26; lint/Room/arquitectura PASS.
- **AirCat seam:** `createForTest` con `@MichiTestOnly` (`RequiresOptIn ERROR`) + `@JvmSynthetic`; negativos cleartext/SPKI y matriz CA/hostname/expiración PASS.
- **Freeze:** inicialmente ausente; luego apareció `FROZEN_CANDIDATE d8b9aaaf` y se validó (ver sección FREEZE ARRIVED). `64d831a1` no se certifica.
- **APK:** 859 frozen-lab `f1f4c38e…` (CA `95a4c8fd…`), ZimaOS `87e50131…` (CA `43f51795…`), Normal `357bf1e8…`, F-Droid `7a39eae4…`; release unsigned `78be9929…`/`e82461fa…`; TLS PASS en emulador.
- **NO-RUN:** cliente Mobile adversarial en UI, ZimaOS físico, teléfono. Harness v2.1 cubrió AirCat edges/Control/SSE restart a nivel contrato.


## R1.7.3.2 FREEZE ARRIVED — 2026-12-02

- Handoff validado `docs/interop/R1732_SERVER_FREEZE_HANDOFF.json` SHA-256 `ab747a1d…`, status `FROZEN_CANDIDATE`, funcional `d8b9aaafa64b78b347ea49a86d1515c9db75d760`, doc `dccb9f2`, CI `46766172279` 23/23, imagen `r1.7.3.2-d8b9aaafa6` (`sha256:48598dbe…`), tarball `0e2cdc67…`, SQLite 517 resuelto.
- Lab real Mobile contra freeze: QR legacy, PIN wrong/replay/429, Home enrollment/auth/revoke, TLS Android, AirCat original/SHA/nonce replay/post-revoke, SSE event/revoke, Control play/pause/resume/seek/volume/queue/stop **PASS**.
- Pendiente/ NOT_RUN: AirCat cancel/resume/mid-stream, Control handoff, SSE reconnect/reauth/IP/restart, físico.
- APK 859 frozen-lab `f1f4c38e…` (CA `95a4c8fd…`) y ZimaOS `87e50131…` (CA `43f51795…`); TLS PASS en emulador.
