# R1.7.3.2 — Mobile Cross-Repo Certification (FINAL CLOSURE)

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
**Mobile:** `a3bced8a02d5fbf587665e6b89e10339e776ca69` (commits `03df176f`, `cfd1d8fa`, `a3bced8a`); CI `46746783142` 9/9 (intento 3).
**Micro funcional:** `64d831a1425ae7dfeb70c2094a0172502c9984f9`.
**Micro doc:** `6c65f7ca92061f7615176e0b687d33bc0f4efdd9`.
**Imagen:** `michi-micro-server:r1.7.3.2-64d831a142`,
`sha256:56134e4f06e3488ed8c0a7a128ac5339a528cf4c053a28f9f567f3541fd69349`.
**Tarball OCI:** `318df52493131ce35bd1374ce84a57e354c1f9dcab42c999d68d4a4a6cc211cf`,
224,882,176 bytes.
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff`, `v1+r1.7.2+ml006-locked`.
**Lab:** contenedor aislado, host network, HTTP 19090/HTTPS 19443, CA privada
`Michi Lab Root CA`, SAN `127.0.0.1`, `192.168.31.224` y `10.0.2.2`, SPKI del QR.
**ZimaOS físico:** **NOT_RUN**; `192.168.31.69` no tocado.
**Teléfono:** `26dfb91d` **BLOCKED_HARDWARE**.

## 1. Procedencia verificada

- Repo Micro local en `64d831a1`; docs en `6c65f7ca`.
- `docker image inspect` confirmó la imagen y digest `sha256:56134e4f…`.
- `sha256sum` del tarball coincidió con `318df524…` y con su `.sha256`.
- `/api/v1/server/info` en vivo devolvió
  `commit=64d831a1425ae7dfeb70c2094a0172502c9984f9`, `tls_ready=true`,
  `version=1.0.0-rc.4`.
- Se invalidaron como certificación los resultados de `6b2dc75`/`a1d04ec7`.

## 2. Resultados reales

| Prueba | Resultado | Evidencia |
|---|---|---|
| `/server/info` commit `64d831a1` | PASS | commit exacto en vivo |
| TLS Android CA debug + SPKI | PASS | `M71LabTlsInstrumentedTest` 1/1, `10.0.2.2:19443` |
| QR legacy `michi/v1` + claim + protected read | PASS | `M71LabMicroTest`, QR fresco |
| PIN Ed25519, PIN incorrecto, misma sesión, replay | PASS | `R1732PinLabTest` |
| PIN 429 + `Retry-After: 60` | PASS | `R1732PinLabTest`, gate por IP |
| Home enrollment → aprobación → auth → protected read | PASS | `M71HomeLabTest` |
| Home revocación | PASS | AirCat y SSE denegados después |
| AirCat manifest de 2 pistas | PASS | `fetchAirCatManifest` |
| AirCat authorize + grant Ed25519 | PASS | grant verificado contra Home root |
| AirCat download original + SHA-256 | PASS | MP3 + FLAC, bytes idénticos |
| AirCat nonce replay | PASS | segundo authorize rechazado |
| AirCat post-revocación | PASS | descarga falla |
| SSE autenticado + evento real | PASS | evento `scan_start`/`scan_done` |
| SSE cierre por revocación | PASS | estado `ERROR`/`DISCONNECTED` |
| Control play | **NOT_RUN** | `409 NO_OUTPUT_SELECTED` (sin receptor/output) |
| Control volume/stop | PASS | `set_volume=35`, `stop` aceptados |
| WSS Mobile | **NOT_RUN** | Mobile usa SSE |
| AirCat cancel/resume/interrupción/mid-stream | **NOT_RUN** | tests JVM, no lab real |
| SSE reconnect/reauth/IP/restart | **NOT_RUN** | tests JVM, no lab real |
| Discovery multicast físico | **NOT_RUN** | emulador no certifica LAN |
| ZimaOS/teléfono físico | **NOT_RUN / BLOCKED_HARDWARE** | sin hardware |

## 3. Matriz de certificación

| Capacidad | Mobile | Micro `64d831a1` | Link | Certificación |
|---|---|---|---|---|
| Home priority | PASS | PASS | — | Lab PASS |
| QR legacy | PASS | PASS | delimitado | Lab PASS |
| Ed25519 PIN | PASS | PASS | `PAIRING.md` | Lab PASS |
| Home anti-rollback | PASS | PASS | — | JVM + diseño |
| `MEMBERSHIP_STORE_CORRUPT` | PASS | PASS | — | JVM determinista |
| `SESSION_STORE_UNAVAILABLE` | PASS | PASS | — | JVM determinista |
| Revocación | PASS | PASS | — | Lab PASS + SSE/AirCat |
| TLS/SPKI | PASS | PASS | — | JVM + Android PASS |
| AirCat manifest/authorize/download | PASS | PASS | v1 | Lab PASS (2 pistas) |
| AirCat cancel/resume | PASS JVM | PASS servidor | v1 | real NOT_RUN |
| Control | PASS JVM | PASS servidor | v1 | real NOT_RUN (sin output) |
| SSE | PASS | PASS | — | connect/event/revoke PASS |
| WSS | no usado | PASS | — | NOT_RUN |
| Discovery | PASS JVM | PASS servidor | v1 | físico NOT_RUN |

## 4. Honestidad de certificación

- **Certificación cruzada de laboratorio:** sí para QR legacy, Home
  enrollment/auth/revoke, PIN real con negativos, TLS Android, AirCat
  manifest/grant/download con integridad y SSE connect/revoke.
- **AirCat:** no se certificaron cancelación/resume/mid-stream ni archivo
  modificado en vivo; sólo tests JVM.
- **Control:** no se certificó reproducción remota porque el lab no tiene output
  pareado; `NO_OUTPUT_SELECTED` es un límite del entorno, no un PASS.
- **SSE:** no se certificaron reconnect/reauth/cambio IP/restart reales.
- **Físico:** no. Contenedor host network, no ZimaOS; teléfono ausente.
- La CA de laboratorio no está en release; no se usó trust-all ni `curl -k`.
- CI del código `a3bced8a`: run `46746783142` (intento 3) 9/9. CI documental se valida en el push de docs.

## 5. Reproducción

```bash
docker image inspect michi-micro-server:r1.7.3.2-64d831a142
sha256sum -c target/release-evidence/michi-micro-server-r1.7.3.2-64d831a142-amd64.tar.sha256
curl --cacert "$HOME/MICHI-R172-TLS/ca.crt" \
  https://127.0.0.1:19443/api/v1/server/info
# Propiedades de lab en /tmp/opencode/michi071/lab.properties (no repo)
./gradlew :michi-link-client:testDebugUnitTest --tests '*M71LabMicroTest' --rerun
./gradlew :app:testNormalDebugUnitTest --tests '*R1732PinLabTest' --rerun
./gradlew :app:testNormalDebugUnitTest --tests '*M71HomeLabTest' --rerun
adb shell am instrument -w \
  -e michi071.lab.url https://10.0.2.2:19443 \
  -e michi071.lab.commit 64d831a1425ae7dfeb70c2094a0172502c9984f9 \
  -e class org.michimusic.mobile.devices.link.M71LabTlsInstrumentedTest \
  org.michimusic.mobile.debug.test/androidx.test.runner.AndroidJUnitRunner
```

El lab se detuvo al terminar. No se modificó Micro/Link/Player/Stream.

---

## Cierre 2026-12-02 — freeze ausente

No se encontró `docs/interop/R1732_SERVER_FREEZE_HANDOFF.json` en el repo Micro
(read-only, HEAD `d8b9aaaf`) ni en la entrega local. El manifiesto Micro existente
cita `cb10dc36c6`, no un `FROZEN_CANDIDATE` aprobado con CI 23/23 e imagen/tarball
verificados. Por ello:

- `64d831a1`, `6b2dc75` y `a1d04ec7` **no** se certifican como definitivos.
- PIN/QR/Home/AirCat original/SSE/Control commands contra freeze `d8b9aaaf`: **PASS** (ver matriz común).
- Se certifica localmente CAS atómico, errores Home, seam AirCat, regresión y APK.
- Físico/Control/AirCat edges/SSE reconnect: **NOT_RUN**.
