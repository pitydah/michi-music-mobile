# R1.7.3.2 — Mobile Test Report (FINAL CLOSURE)

## Terminal certification — 2026-12-02

- **Build/funcional:** `7d818a1bc6d852b87c06e5af44734f8f94a02455`.
- **CI código:** run `46915016713`, intento 1, **9/9 PASS**.
- **Local:** 3062 app + 297 Link + 416 AirCat = **3775/0/4**; F-Droid 3062/0/2; instrumentado **236/210/26**; lint/Room/arquitectura PASS.
- **APK 859:** frozen-lab `627feea6…` (CA `95a4c8fd…`), ZimaOS `ccc54794…` (CA `43f51795…`), Normal `34f8ca82…`, F-Droid `aa6caf8a…`; releases unsigned `d800243f…`/`beaed9e9…`.
- **Freeze:** `d8b9aaaf` validado (handoff `ab747a1d…`, CI 23/23); ZimaOS endpoint `be9785c`, TLS APK PASS pero versión no frozen.
- **PASS:** CAS, pending preservation, read FOUND/ABSENT/CORRUPT/UNAVAILABLE, PIN/QR/Home/TLS/AirCat original/SSE event+revoke/Control commands.
- **NOT_RUN:** AirCat cancel/resume/mid-stream, Control handoff, SSE reconnect/restart, ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE).


> **ESTADO ACTUAL — 2026-12-02 (FROZEN CANDIDATE `d8b9aaaf`):** build `7d818a1b` (clean checkout), docs `c3d9cc24be27f1dc06768a12c7a9b69d8ca12d06`; docs CI `46801215905` intento 2 **9/9**, APK versionCode **859** (freeze CA `95a4c8fd…`, ZimaOS CA `43f51795…`). Freeze `FROZEN_CANDIDATE` validado: funcional `d8b9aaafa6`, doc `dccb9f2`, CI `46766172279` 23/23, imagen `r1.7.3.2-d8b9aaafa6` (`sha256:48598dbe…`), tarball `0e2cdc67…`. Lab real contra ese freeze: PIN/QR/Home/TLS Android/AirCat original/SSE event+revoke/Control commands **PASS**. Local: 3062 app + 297 Link + 416 AirCat = **3775 JVM/0 fallas/4 skips opt-in**; F-Droid 3062/0/2; instrumentado **236/210/26**. AirCat cancel/resume/mid-stream, Control handoff, SSE reconnect y físico = **NOT_RUN**.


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

- Control play/pause/resume/seek/queue/handoff real: el servidor no tiene output
  pareado y devuelve `409 NO_OUTPUT_SELECTED`.
- AirCat cancelación/resume/archivo modificado/mid-stream real: el lab sólo
  ejecutó descargas completas de 2 archivos pequeños; los bordes quedan en JVM.
- SSE reconnect/reauth/cambio IP/restart real: sólo connect/event/revoke real.
- `MEMBERSHIP_STORE_CORRUPT`/`SESSION_STORE_UNAVAILABLE` reales: no se corrompió
  SQLite ni se envenenó el lock del servidor; tests deterministas por código.
- Físico: teléfono ausente y ZimaOS no desplegado.

---

## Cierre 2026-12-02 — regresión local y CI

| Suite | Resultado |
|---|---:|
| `:app:testNormalDebugUnitTest` | 3062 / 0 fallos / 2 skip (lab ausente) |
| `:michi-link-client:testDebugUnitTest` | 297 / 0 fallos / 2 skip (lab ausente) |
| `:aircat-transfer:testDebugUnitTest` | 416 / 0 fallos / 0 |
| **Total JVM** | **3775 / 0 / 4 skip** |
| `:app:testFdroidDebugUnitTest` | 3062 / 0 / 2 |
| Instrumentado API 36 | 234 / 208 ejecutados / 26 skip / 0 fallos |
| Lint / Room / Arquitectura | PASS |

- CI código `46776539577` intento 2 **9/9** en `00203c82`; intento 1 falló en
  `UI8PlaylistCatalogAppearanceTest` tanto en Normal como F-Droid, no relacionado
  con interop. La suite completa local pasó y el rerun quedó verde.
- El fallo previo de `TrackAvailabilityCheckerTest`/`MavenArtifactFetcher` fue
  infraestructura Robolectric (`IOException` de artefacto), rerun verde.
- Freeze `d8b9aaaf` validado: PIN/QR/Home/TLS/AirCat original/SSE event+revoke/
  Control commands **PASS**. `64d831a1` queda histórico. Bordes AirCat/Control handoff/
  SSE reconnect/restart permanecen NOT_RUN.
