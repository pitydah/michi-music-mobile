# R1.7.3.2 — Mobile Cross-Repo Certification (FINAL CLOSURE)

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
| AirCat cancel/resume | PASS JVM | PASS harness v2.1 | v1 | Mobile UI NOT_RUN |
| Control | PASS JVM | PASS harness v2.1 (output simulado) | v1 | Mobile UI NOT_RUN |
| SSE | PASS | PASS | — | connect/event/revoke + reconnect/restart harness PASS |
| WSS | no usado | PASS | — | NOT_RUN |
| Discovery | PASS JVM | PASS servidor | v1 | físico NOT_RUN |

## 4. Honestidad de certificación

- **Certificación cruzada de laboratorio:** sí para QR legacy, Home
  enrollment/auth/revoke, PIN real con negativos, TLS Android, AirCat
  manifest/grant/download con integridad y SSE connect/revoke.
- **AirCat:** el harness v2.1 certificó en el servidor congelado TCP drop,
  Range 206 exacto, revocación en vuelo, rechazo de reanudación y TOCTOU 409.
  La UI Mobile de cancelación/resume en vivo sigue **NOT_RUN**.
- **Control:** el harness v2.1 certificó la matriz de 8 casos con output
  simulado (409 OUTPUT_REQUIRED, offline 500, latencia, cambio de output,
  play/seek/pause/resume/next/volume/queue/stop). La UI Mobile remota sigue
  **NOT_RUN**.
- **SSE:** el harness v2.1 certificó TCP drop+reconnect, rotación R15-09 y
  restart con identidad/catálogo/revocaciones preservados. La reconexión de la
  UI Mobile en red real sigue **NOT_RUN**.
- **Físico:** no. Contenedor host network, no ZimaOS; teléfono ausente.
- La CA de laboratorio no está en release; no se usó trust-all ni `curl -k`.
- CI final del código/tests `3ae175ee`: run `46927259186` 9/9. CI del APK
  `7d818a1b`: run `46915016713` 9/9. CI documental: run `46920679811` 9/9.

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
- Físico y UI Mobile adversarial: **NOT_RUN**; harness contractual AirCat/Control/SSE: **PASS**.
