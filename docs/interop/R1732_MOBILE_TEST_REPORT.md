# R1.7.3.2 — Mobile Test Report (FINAL CLOSURE)

## Terminal certification — 2026-12-02

- **Build/APK:** `7d818a1b0aae09e1fd6b7d3b5a19666df626dded`; **HEAD final (código+tests):** `3ae175ee8223730f9c6c6d00513c5d4e6422c586`.
- **CI código:** run `46927259186` (workflow_dispatch), **9/9 PASS**.
- **Local:** 3063 app + 297 Link + 416 AirCat = **3776/0/4**; F-Droid 3063/0/2; instrumentado **236/210/26**; lint/Room/arquitectura PASS.
- **APK 859:** frozen-lab `f1f4c38e…` (CA `95a4c8fd…`), ZimaOS `87e50131…` (CA `43f51795…`), Normal `357bf1e8…`, F-Droid `7a39eae4…`; releases unsigned `78be9929…`/`e82461fa…`.
- **Freeze:** `d8b9aaaf` validado (handoff `ab747a1d…`, CI 23/23); ZimaOS endpoint `be9785c`, TLS APK PASS pero versión no frozen.
- **PASS:** CAS, pending preservation, read FOUND/ABSENT/CORRUPT/UNAVAILABLE, PIN/QR/Home/TLS/AirCat original/SSE event+revoke/Control commands; harness v2.1 AirCat adversarial/Control handoff/SSE restart PASS.
- **NOT_RUN:** cliente Mobile adversarial en UI (cancel/resume/red), ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE).


> **ESTADO ACTUAL — 2026-12-02 (FROZEN CANDIDATE `d8b9aaaf`):** build/APK `7d818a1b` (clean checkout), HEAD `3ae175ee`, docs `4e7d51b036a630047840ba270231809fabf968cf`; docs CI `46920679811` **9/9**, CI final `46927259186` **9/9**, APK versionCode **859** (freeze CA `95a4c8fd…`, ZimaOS CA `43f51795…`). Freeze `FROZEN_CANDIDATE` validado: funcional `d8b9aaafa6`, doc `dccb9f2`, CI `46766172279` 23/23, imagen `r1.7.3.2-d8b9aaafa6` (`sha256:48598dbe…`), tarball `0e2cdc67…`. Lab real contra ese freeze: PIN/QR/Home/TLS Android/AirCat original/SSE event+revoke/Control commands **PASS**. Local: 3063 app + 297 Link + 416 AirCat = **3776 JVM/0 fallas/4 skips opt-in**; F-Droid 3063/0/2; instrumentado **236/210/26**. Contrato AirCat adversarial/Control handoff/SSE restart = **PASS** en harness v2.1; cliente Mobile adversarial en UI y físico = **NOT_RUN**.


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
