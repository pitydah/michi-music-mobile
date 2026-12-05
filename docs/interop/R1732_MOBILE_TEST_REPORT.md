# R1.7.3.2 — Mobile Test Report (FINAL CLOSURE)

## T5-HARDENING-01 — 2026-12-05

> **CURRENT_STATE — MERGED.** PR #34 se fusionó en `master` mediante el merge ordinario `fe781c08a26761f9dbde9ef2d0e2686f8d2146aa` (padres `043a5178` + `79aadcd6`; árbol `2543e097`, idéntico al candidato). Head funcional `e4a13617`. Servidor definitivo `3511ecbdececd58ef68d1035aa75838cf807d1dd`, imagen `michi-micro-server:r1.7.3.2-3511ecbdec`. El parche externo T5 se verificó (SHA-256 `2836fe4c…`) y se aplicó sobre `d37e31d9`; después se corrigieron dos defectos reales: el manager ignoraba `queue_transferred` (el servidor definitivo no emite `queue_changed`) y la cancelación de recuperación persistente debía escribir el tombstone antes de borrar el parcial. Evidencia Gradle/lab: política 13/13, publication fence 8/8, manager 40/40, AirCat unit; Control real **9/9** (run 0042), AirCat real **10/10** (run 0043, incluida f03 de cancelación persistente), Koin graph PASS (run 0044), regresión JVM completa PASS (run 0047, 206 s). CI funcional `47459895725` PASS 9/9 (attempt 1) en `e4a13617`; CI post-merge de `master` `47475497498` PASS 9/9 en attempt 2 (Job C se reintentó tras un NPE de orden en una sola suite que pasa aislada) y regresión JVM local post-merge PASS (211.5 s).
- **versionCode:** **933**; `versionName` `0.1.0-alpha` / `0.1.0-alpha-fdroid`.
- **APK:** Normal `48a30c8b…`, F-Droid `42cede44…`, ZimaOS-CA `aa97bc88…`, Frozen-lab `4d9b8bbd…`; firmante `ffc9339e…`; install/launch PASS (PID 19418).
- **Histórico:** **19/20 (95 %)**; H20 físico BLOCKED_HARDWARE; 19/19 realizable sin hardware.

## Final Ascension IV — 2026-12-04 (HISTORICAL_ONLY)

> **CURRENT_STATE.** Candidato de producción en `fix/r1732-post-merge-final-convergence`, HEAD funcional `43a04f71`, PR #34 DRAFT. Servidor definitivo `3511ecbdececd58ef68d1035aa75838cf807d1dd`, imagen `michi-micro-server:r1.7.3.2-3511ecbdec`. P01 corrige el binding Koin real (`AirCatHomeEnrollmentStore` es `HomeEndpointRebinder`; `PlayerModule` usa `get()`); P02 añade reintentos con backoff/cooldown; P04 ordena snapshots y confirma la pista efectivamente reproducida; P05 añade la barrera de epoch tras `transferQueue` para que un handoff superado nunca envíe `play`; P06 clase AirCat completa 7/7; P07 CI definitivo **47383671524 9/9 PASS**. Control real 7/7 (run 0008) y AirCat real 7/7 (run 0010) en lab `19b8f6d5`; descubrimiento→rebind automático por el manager Koin (run 0022); cambio real de IP (run 0019). APK **926** Normal/F-Droid/ZimaOS-CA/Frozen-lab, firmante `ffc9339e…`, install/launch PASS (PID 7994). Histórico **19/20 (95 %)**; físicos BLOCKED_HARDWARE.
- **versionCode:** **926**; `versionName` `0.1.0-alpha` / `0.1.0-alpha-fdroid`.

## Final Ascension III — 2026-12-04 (HISTORICAL_ONLY)

> **CURRENT_STATE.** Candidato final en `fix/r1732-post-merge-final-convergence`, HEAD funcional `aac187ba` (docs `d3d6a1ff`), PR #34 DRAFT. Servidor definitivo `3511ecbdececd58ef68d1035aa75838cf807d1dd`, imagen `michi-micro-server:r1.7.3.2-3511ecbdec`, CI Micro `47003289233` 23/23 PASS. AirCat real 0101/0103/0105/0106/0107 y F01 0166/0168; Control/SSE/handoff/restart/endpoint real 0188 7/7. Regresión JVM 0189 PASS (214 s). APK 914 Normal/F-Droid/ZimaOS-CA/Frozen-lab, firmante `ffc9339e…`, install/launch PASS (PID 5621). Histórico actual **19/20 (95 %)**; físicos siguen BLOCKED_HARDWARE. CI final pendiente en el cierre de este informe.

## Integrated master — 2026-12-02 (HISTORICAL_ONLY)

> **HISTORICAL_ONLY.** Las secciones siguientes describen el cierre de `16f2d63b` y no el candidato final.

- **master:** `16f2d63b7a48b1b1d8d5d92e51560c3160439f8a`; merge commit de PR #33 con padres `55ab42bc` + `18da49e3`.
- **PR #33:** MERGED el `2026-12-02T21:30:06Z`; 45 commits, 96 files.
- **CI master:** run `46975008809`, intento 2, **9/9 PASS**.
- **APK 868:** compilado desde checkout limpio de `16f2d63b`; frozen-lab `7bc0afd9…` (CA `2b3fb172…`), ZimaOS `2901d717…` (CA `43f51795…`), Normal `474e376a…`, F-Droid `236d35e2…`; releases unsigned `e536fac4…`/`d09884d4…`.
- **Regresión:** app Normal 3068 + F-Droid 3068 + core 1095 + data 1073 + player 234 + Link 297 + AirCat 416 = **6183 JVM / 0 fallos / 4 skips opt-in**; instrumentado API 36 **236/210/26/0**; lint, arquitectura, Room y builds PASS.
- **Preservado:** Metadata Editor, Artist Enrichment, Michi Intelligence, Music Atlas, Kitty AI, UI7/UI8/UI9, Signal Truth, Media3, library/playlists. `d223eb74` ≡ cherry-pick `e20de417`, ya ancestro de `master`.
- **Micro:** `BLOCKED_WAITING_SERVER_FREEZE`. `origin/main` sigue en `9f198504`; PR #27 `a9df2bf6` open/draft; PR #26 `be9785c` open. El handoff `d8b9aaaf` es histórico, no se asume final.
- **NOT_RUN:** cliente Mobile adversarial en UI, ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE). Certificación física separada.
- **Estado:** `MASTER_INTEGRATED_CI_PASS — BLOCKED_WAITING_SERVER_FREEZE`.


**Fecha:** 1 de diciembre de 2026
**Código:** `a3bced8a02d5fbf587665e6b89e10339e776ca69` (`03df176f`, `cfd1d8fa`, `a3bced8a`), sobre `c01631d9` (funcional `b5c9af5f`).
**Docs:** `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`; **Docs CI:** run `46757233378` (intento 2) 9/9 PASS.
**CI código:** run `46746783142`, intento 3 **9/9 PASS**; intentos 1/2 fallaron en tests instrumentados no relacionados y pasaron localmente. CI documental: run `46757233378` (intento 2) **9/9 PASS** en `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`.
**Micro definitivo:** `64d831a1425ae7dfeb70c2094a0172502c9984f9`,
imagen `r1.7.3.2-64d831a142`, tarball `318df524…`.

## 1. JVM

| Suite | Ejecutados | Fallos | Errores | Skipped | Nota |
|---|---:|---:|---:|---:|---|
| `:app:testNormalDebugUnitTest` | 3051 | 0 | 0 | 0 | lab activo; incluye Home/AirCat/SSE/PIN |
| `:michi-link-client:testDebugUnitTest` | 296 | 0 | 0 | 1 | TLS JVM opt-in |
| `:aircat-transfer:testDebugUnitTest` | 416 | 0 | 0 | 0 | contrato/negativas |
| **Total** | **3763** | **0** | **0** | **1** | — |
| `:app:testFdroidDebugUnitTest` | 3051 | 0 | 0 | 0 | lab activo |

El skip de Link es opt-in (TLS JVM) en esa corrida; no es un fallo. La corrida
JVM con lab activo ejecutó `M71HomeLabTest` y `R1732PinLabTest` (0 skips en app).

## 2. Instrumentado Android

- `:app:connectedNormalDebugAndroidTest` API 36:
  **234 tests, 208 ejecutados, 26 skipped, 0 failed**.
- TLS Android real con CA debug y SPKI contra Micro `64d831a1`
  (`https://10.0.2.2:19443`): `M71LabTlsInstrumentedTest` **1/1 PASS**.
- El crash de `GenreDetailHeaderComposeTest` de una corrida CI anterior no se
  reprodujo: la suite completa y el test focalizado pasaron.

## 3. Laboratorio real definitivo

| Prueba | Resultado |
|---|---|
| `/server/info` commit `64d831a1` | PASS |
| QR legacy real + claim + protected read | PASS |
| Home enrollment → approve → membership | PASS |
| Home auth + `/playback/state` | PASS |
| Home revocación | PASS |
| AirCat manifest/authorize/download + SHA-256 (2 pistas) | PASS |
| AirCat nonce replay | PASS (rechazado) |
| AirCat post-revocación | PASS (falla) |
| SSE connect + evento real | PASS |
| SSE cierre por revocación | PASS |
| PIN real: wrong PIN, misma sesión, replay | PASS |
| PIN 429 + `Retry-After: 60` | PASS |
| Control play | **NOT_RUN** (`NO_OUTPUT_SELECTED`) |
| Control volume/stop | PASS |
| WSS Mobile | **NOT_RUN** |
| AirCat cancel/resume/interrupción/mid-stream | **NOT_RUN** |
| SSE reconnect/reauth/IP/restart | **NOT_RUN** |
| Discovery multicast físico | **NOT_RUN** |

## 4. Tests nuevos

- `HomeSessionAuthorityTest`: corrupt store, session store unavailable, stale CAS,
  revocación tardía CAS.
- `HomeEnrollmentProjectionTest`: `STORE_CORRUPT` y diagnóstico.
- `M71HomeLabTest`: AirCat real con integridad, nonce replay, SSE real/revocación,
  Control precondition y AirCat post-revocación.
- `R1732PinLabTest`: PIN incorrecto + 429/Retry-After real.

## 5. Gates

| Gate | Resultado |
|---|---|
| JVM app/Link/AirCat | **PASS** 3763/0, 1 skip |
| F-Droid unit | **PASS** 3051/0, 0 skip |
| Lint | **PASS** |
| Room 3→4/10→11/11→12 | **PASS** |
| Arquitectura Settings | **PASS** |
| Instrumentado API 36 | **PASS** 208/0/26 |
| TLS Android `64d831a1` | **PASS** 1/1 |
| APK debug/release | **PASS**; release unsigned |
| CA lab sólo debug; release sin CA | **PASS** |
| CI del código `a3bced8a` | **PASS 9/9**, run `46746783142` (intento 3) |
| CI intentos 1/2 | fallos instrumentados no relacionados (`GenreLibraryPanelComposeTest`, `MetadataEditor...`), local PASS, sin cambio de código |
| CI documental | **PASS 9/9**, run `46757233378` (intento 2), commit `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb` |
| ZimaOS / `26dfb91d` | **NOT_RUN / BLOCKED_HARDWARE** |

## 6. No ejecutado y causa

- Control: el harness v2.1 ejecutó la matriz de 8 casos con output simulado. La
  UI Mobile remota sigue **NOT_RUN**.
- AirCat: el harness v2.1 ejecutó TCP drop, Range 206, revocación en vuelo y
  TOCTOU 409 contra el servidor congelado. La UI Mobile de cancelación/resume en
  vivo sigue **NOT_RUN**.
- SSE: el harness v2.1 ejecutó TCP drop+reconnect, rotación R15-09 y restart.
  La reconexión de la UI Mobile en red real sigue **NOT_RUN**.
- `MEMBERSHIP_STORE_CORRUPT`/`SESSION_STORE_UNAVAILABLE` reales: no se corrompió
  SQLite ni se envenenó el lock del servidor; tests deterministas por código.
- Físico: teléfono ausente y ZimaOS no desplegado.

---

## Cierre 2026-12-02 — regresión local y CI

| Suite | Resultado |
|---|---:|
| `:app:testNormalDebugUnitTest` | 3063 / 0 fallos / 2 skip (lab ausente) |
| `:michi-link-client:testDebugUnitTest` | 297 / 0 fallos / 2 skip (lab ausente) |
| `:aircat-transfer:testDebugUnitTest` | 416 / 0 fallos / 0 |
| **Total JVM** | **3776 / 0 / 4 skip** |
| `:app:testFdroidDebugUnitTest` | 3063 / 0 / 2 |
| Instrumentado API 36 | 236 / 210 ejecutados / 26 skip / 0 fallos |
| Lint / Room / Arquitectura | PASS |

- CI final del código/tests `3ae175ee`: run `46927259186` **9/9**. CI del APK
  `7d818a1b`: run `46915016713` **9/9**. El run de `02ff75f1` falló en
  `UI8PlaylistGeometryParityTest` por una carrera de orden con `Dispatchers.IO`;
  el test se corrigió en `3ae175ee` y la suite completa pasó.
- El fallo previo de `TrackAvailabilityCheckerTest`/`MavenArtifactFetcher` fue
  infraestructura Robolectric (`IOException` de artefacto), rerun verde.
- Freeze `d8b9aaaf` validado: PIN/QR/Home/TLS/AirCat original/SSE event+revoke/
  Control commands **PASS**. `64d831a1` queda histórico. El harness v2.1
  certificó AirCat adversarial, Control handoff/8 casos y SSE restart; la UI
  Mobile adversarial/reconnect sigue **NOT_RUN**.
