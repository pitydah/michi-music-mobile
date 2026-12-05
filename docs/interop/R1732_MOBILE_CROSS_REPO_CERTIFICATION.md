# R1.7.3.2 — Mobile Cross-Repo Certification (FINAL CLOSURE)

## T5-HARDENING-01 — 2026-12-05

> **CURRENT_STATE — MERGED.** PR #34 MERGED como `fe781c08a26761f9dbde9ef2d0e2686f8d2146aa` (padres `043a5178` + `79aadcd6`; árbol `2543e097`, idéntico al candidato). Candidato funcional `e4a13617`; servidor definitivo `3511ecbd` (imagen `michi-micro-server:r1.7.3.2-3511ecbdec`), Link `c21692c8`. El endurecimiento T5 cierra la publicación de endpoint (selección + CAS local bajo una barrera), la reconciliación de candidatos, la reautenticación de snapshots y la cancelación persistente de AirCat. Defecto real corregido: el manager ignoraba `queue_transferred`, el único evento de cola que emite el servidor definitivo. Evidencia: Control real 9/9 (run 0042), AirCat real 10/10 (run 0043), Koin graph PASS (run 0044), regresión JVM PASS (run 0047), publicación fence 8/8 y política 13/13. CI funcional `47459895725` PASS 9/9 (attempt 1); CI post-merge `47475497498` PASS 9/9 (attempt 2); regresión JVM local post-merge PASS (211.5 s). Histórico **19/20 (95 %)**; H20 físico BLOCKED_HARDWARE.

## Integrated master — 2026-12-02

> **CURRENT_STATE.** Las secciones siguientes son `HISTORICAL_ONLY`.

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

> Actualización 2026-12-04: resultados definitivos contra `michi-micro-server:r1.7.3.2-3511ecbdec` (commit `3511ecbdececd58ef68d1035aa75838cf807d1dd`) y el cliente Android real (`M71RealClientAirCatLabTest`, `M71RealClientControlLabTest`). Las filas históricas de `64d831a1` se conservan como evidencia previa; esta tabla refleja el candidato final.

| Prueba | Resultado | Evidencia |
|---|---|---|
| `/server/info` commit `3511ecbd` | PASS | commit exacto en vivo (`michi-micro-server:r1.7.3.2-3511ecbdec`) |
| TLS Android CA debug + SPKI | PASS | `M71LabTlsInstrumentedTest` 1/1, `10.0.2.2:19443` |
| QR legacy `michi/v1` + claim + protected read | PASS | `M71LabMicroTest`, QR fresco |
| PIN Ed25519, PIN incorrecto, misma sesión, replay | PASS | `R1732PinLabTest` |
| PIN 429 + `Retry-After: 60` | PASS | `R1732PinLabTest`, gate por IP |
| Home enrollment → aprobación → auth → protected read | PASS | `M71HomeLabTest` + `M71RealClientControlLabTest` |
| Home revocación | PASS | AirCat y SSE denegados después |
| AirCat manifest de 2 pistas | PASS | `fetchAirCatManifest` |
| AirCat authorize + grant Ed25519 | PASS | grant verificado contra Home root; 0166/0168 consecutivos |
| AirCat download original + SHA-256 | PASS | MP3 + FLAC, bytes idénticos |
| AirCat nonce replay | PASS | segundo authorize rechazado; F01 corrigió la serialización de `expiresAt` |
| AirCat post-revocación | PASS | descarga falla |
| SSE autenticado + evento real | PASS | evento real; drop TCP y reconexión automática 0114/0188 |
| SSE cierre por revocación | PASS | estado `ERROR`/`DISCONNECTED` |
| Control play | PASS | `M71RealClientControlLabTest` a05/0188, estado autoritativo del servidor |
| Control volume/stop | PASS | `setRemoteVolume` + `stop` reales, 0188 |
| WSS Mobile | **NOT_APPLICABLE** | Mobile usa SSE por contrato |
| AirCat cancel/resume/interrupción/mid-stream | PASS | 0105 cancelación, 0106 TCP cut + Range 206 resume, 0107 revocación |
| SSE reconnect/reauth/IP/restart | PASS | a02 reconexión, a03 reauth, z05 restart, a06 endpoint identity proof, 0188 7/7 |
| Handoff Mobile → Server | PASS | a01 0181, pista y posición exactas, `play` confirmado |
| Handoff Server → Mobile | PASS | a04 0136, cola autoritativa y reproducción local |
| Endpoint/IP change | PASS | a06 0186 (endpoint) + run 0019: cambio real de host `192.168.31.224 → 10.0.2.2` con SPKI + michi_id + home_id probados antes del re-pin; origen sin identidad rechazado |
| Discovery multicast físico | **NOT_RUN** | emulador no certifica LAN |
| ZimaOS/teléfono físico | **NOT_RUN / BLOCKED_HARDWARE** | sin hardware |

## 3. Matriz de certificación

| Capacidad | Mobile | Micro `3511ecbd` | Link | Certificación |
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
  `7d818a1b`: run `46915016713` 9/9. CI documental: run `46930857776` 9/9.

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
