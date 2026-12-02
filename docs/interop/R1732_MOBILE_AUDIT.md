# R1.7.3.2 — Mobile Interoperability Audit (FINAL CLOSURE)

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
**Mobile:** `a3bced8a02d5fbf587665e6b89e10339e776ca69` (commits `03df176f`, `cfd1d8fa`, `a3bced8a`); docs `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`.
**Docs:** `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`; **Docs CI:** run `46757233378` (intento 2) 9/9 PASS.
**CI Mobile:** run `46746783142`, intento 3 **9/9 PASS**.
**Micro funcional definitivo:** `64d831a1425ae7dfeb70c2094a0172502c9984f9`.
**Micro doc HEAD:** `6c65f7ca92061f7615176e0b687d33bc0f4efdd9`.
**Imagen:** `michi-micro-server:r1.7.3.2-64d831a142`,
`sha256:56134e4f06e3488ed8c0a7a128ac5339a528cf4c053a28f9f567f3541fd69349`.
**Tarball:** `318df52493131ce35bd1374ce84a57e354c1f9dcab42c999d68d4a4a6cc211cf`.
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff`, contrato `v1+r1.7.2+ml006-locked`.

## 1. Hallazgos P0–P3

| ID | Prioridad | Hallazgo | Estado |
|---|---|---|---|
| R1732-C01 | **P0** | El Micro `64d831a1` añade `503 MEMBERSHIP_STORE_CORRUPT` para un serial durable negativo. Mobile lo trataba como `ERROR` genérico, sin estado propio ni backoff no agresivo. | **CORREGIDO:** `HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT`, sin lease, membresía local conservada, backoff de 60 s, proyección `STORE_CORRUPT` y superficie AirCat. Test determinista. |
| R1732-C02 | **P1** | `503 SESSION_STORE_UNAVAILABLE` (lock del store de sesiones) caía en `ERROR`; no era explícitamente retryable. | **CORREGIDO:** mapeado a `BACKOFF` acotado, sin borrar membresía/pending. Test determinista. |
| R1732-C03 | **P0** | La limpieza de `MEMBERSHIP_STALE` podía borrar una membresía más reciente guardada por un reenrollment concurrente. | **CORREGIDO:** compare-and-clear atómico en `HomeMembershipStore.clearMembershipIf`; si cambió, `MEMBERSHIP_SUPERSEDED` y no se borra nada. Test concurrente. |
| R1732-C04 | **P1** | Una respuesta tardía `MEMBER_REVOKED` podía borrar una membresía nueva y marcar el Home revocado. | **CORREGIDO:** misma comparación; si la membresía ya cambió, se conserva y se reintenta con la nueva. Test concurrente. |
| R1732-B01 | **P0** | La certificación anterior usaba Micro `6b2dc75`, no el definitivo `64d831a1`; el `/server/info` debe anunciar el commit exacto. | **REVALIDADO:** lab real contra `64d831a1`, commit comprobado en vivo. Evidencia de `6b2dc75` queda histórica y no certifica esta fase. |
| R1732-B02 | **P1** | APK 839 y documentación de CI pendiente estaban obsoletos. | **CORREGIDO:** APK versionCode 843, hashes nuevos; CI del código `a3bced8a` **9/9** (run `46746783142`, intento 3). |
| R1732-A01 | P1 | El PIN real sólo tenía camino feliz + replay. | **AMPLIADO:** PIN incorrecto rechazado, misma sesión confirmada una vez, replay rechazado y 429 + `Retry-After: 60` real. |
| R1732-A02 | P1 | AirCat/SSE reales no estaban certificados. | **PARCIAL:** AirCat manifest→grant→download de 2 pistas con SHA-256, nonce replay y denegación post-revocación **PASS**; SSE autenticado con evento y cierre por revocación **PASS**. Control real bloqueado por `NO_OUTPUT_SELECTED`. |
| R1732-P3-01 | P3 | Teléfono/ZimaOS físico ausente. | **NOT_RUN / BLOCKED_HARDWARE**. |

## 2. Fase A — preservación

El delta parte de `c01631d9` (código funcional `b5c9af5f`, Home fix `62a4e6d0`).
No se revirtió ninguna corrección 07/07.1/07.3.1. No se tocaron UI7/UI8/UI9,
Metadata Editor, Artist Enrichment, Michi Intelligence, Music Atlas, Kitty AI,
Signal Truth, Media3 general, Player, Stream, biblioteca, playlists ni playback
local. Los únicos cambios son estados Home, CAS de persistencia, superficies
mínimas de interop y tests de laboratorio.

## 3. Fase B — convergencia exacta

- Micro doc `6c65f7ca`, funcional `64d831a1`; repo local limpio.
- Imagen canónica `r1.7.3.2-64d831a142`, digest `sha256:56134e4f…`.
- Tarball OCI `318df524…`, tamaño `224,882,176` bytes; `sha256sum -c` PASS.
- `/api/v1/server/info` devolvió `commit=64d831a1425ae7dfeb70c2094a0172502c9984f9`,
  `tls_ready=true`, versión `1.0.0-rc.4`.
- Laboratorio aislado con host network, HTTP 19090/HTTPS 19443, CA privada de
  laboratorio y SAN para `127.0.0.1`, `192.168.31.224` y `10.0.2.2`.
- Se rechazaron como certificación los artefactos `6b2dc75`/`a1d04ec7`.

## 4. Fase C — nuevos errores Home

- `MEMBERSHIP_STORE_CORRUPT`: fail-closed, sin lease, sin `CONNECTED`;
  `HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT`; membresía y pending se conservan;
  `retryAt` 60 s; UI `STORE_CORRUPT` con acción de diagnóstico, no de reenrollment.
- `SESSION_STORE_UNAVAILABLE`: `BACKOFF` (500 ms→30 s con jitter), sin borrar
  credenciales; no se declara revocación.
- `MEMBERSHIP_STORE_UNAVAILABLE` y `REVOCATION_STORE_UNAVAILABLE` siguen el mismo
  camino retryable.
- `MEMBERSHIP_STALE`: limpia sólo el certificado observado y pending; si hay una
  membresía más nueva, no la toca y devuelve `MEMBERSHIP_SUPERSEDED`.
- `MEMBER_REVOKED`: sólo revoca el certificado exacto rechazado; una respuesta
  tardía no borra una membresía más nueva. La revocación vigente sigue sin
  resucitar por reinicio/rollback/token viejo.

## 5. Fases D/E — persistencia, PIN y QR

- `clearMembershipIf` compara el DTO completo (serial/firma/roles) y ejecuta la
  limpieza bajo el lock de persistencia; no hay ventana load→remove en producción.
- Tests de dos auth concurrentes, invalidación durante auth, expiración,
  identidad cambiada, membresía reemplazada y 401 tardío siguen verdes.
- PIN real: challenge Ed25519, PIN leído del admin HTTPS, PIN incorrecto,
  confirmación única de la misma sesión, replay y 429/`Retry-After: 60` PASS.
- QR legacy real `michi/v1` con claim single-use y lectura protegida PASS.
- Home QR/enrollment/aprobación/auth/revoke PASS; la divergencia
  `client_device_id` vs `device_name/device_type` sigue documentada, con
  `device_id` autoritativo del servidor. Sin cambio unilateral de Link.

## 6. Fases F/G/H — TLS, SSE, AirCat, Control

- TLS Android real con CA debug PASS; sin CA en estándar/release.
- SSE autenticado real: conexión, evento de scan y cierre del stream al revocar
  PASS. Reconnect/reauth/cambio IP/restart real **NOT_RUN** (tests JVM existentes).
- AirCat real con cliente Kotlin de producción: manifest de 2 pistas, grant
  Ed25519 verificado, download de bytes originales, SHA-256 por archivo,
  rechazo de nonce duplicado y denegación post-revocación PASS.
- AirCat cancelación/interrupción/resume/archivo modificado a mitad de stream
  real **NOT_RUN**; cubierto por tests JVM deterministas.
- Control: el servidor real devolvió `409 NO_OUTPUT_SELECTED` porque el lab no
  tiene receptor/output pareado. Se verificaron `set_volume=35` y `stop`; la
  convergencia play/pause/resume/seek/queue/handoff real queda **NOT_RUN** por
  ausencia de output, no por un fallo de Mobile.
- Descubrimiento multicast físico **NOT_RUN**; mDNS/Whisker JVM sin cambios.

## 7. Fase I/J — regresión y artefactos

- JVM: app `3051`, Link `296` (1 skip opt-in), AirCat `416` = **3763**, 0 fallos,
  1 skip; F-Droid `3051/0/0`; instrumentado API 36 `234` (208/0/26).
- Lint, Room 3→4/10→11/11→12, arquitectura Settings y builds PASS.
- APK versionCode **843**, misma firma/applicationId, CA lab sólo debug, release
  unsigned sin CA; hashes reales en `R1732_MOBILE_APK_DELIVERY.md`.
- CI del código `a3bced8a`: run `46746783142`, intento 3 **9/9 PASS**. Los intentos 1/2 fallaron en tests instrumentados no relacionados; ambos pasaron enfocados/localmente y la suite completa local, sin cambios de código. CI documental: run `46757233378` (intento 2) **9/9 PASS** en `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`.

## 8. Fase K/L y veredicto

Documentación R1732 corregida; estado/ledger/Desktop actualizados. `ZIMAOS_PHYSICAL`
y `26dfb91d` siguen **NOT_RUN / BLOCKED_HARDWARE**. Veredicto: **GO técnico local
para revisión**; **CONDITIONAL GO** para commit/CI autorizado; **NO-GO físico**
hasta ejecutar ZimaOS/teléfono y un output de Control real.
