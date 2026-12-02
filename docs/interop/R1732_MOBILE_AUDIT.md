# R1.7.3.2 — Mobile Interoperability Audit (FINAL CLOSURE)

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
  PASS. El harness v2.1 certificó TCP drop+reconnect, rotación R15-09 y restart;
  la reconexión de la UI Mobile en red real sigue **NOT_RUN**.
- AirCat real con cliente Kotlin de producción: manifest de 2 pistas, grant
  Ed25519 verificado, download de bytes originales, SHA-256 por archivo,
  rechazo de nonce duplicado y denegación post-revocación PASS.
- AirCat: el harness v2.1 certificó TCP drop, Range 206 exacto, revocación en
  vuelo, rechazo de reanudación y TOCTOU 409. La UI Mobile de cancelación/resume
  en vivo sigue **NOT_RUN**.
- Control: el harness v2.1 certificó la matriz de 8 casos con output simulado
  (409 OUTPUT_REQUIRED, offline 500, latencia, cambio de output y comandos
  play/seek/pause/resume/next/volume/queue/stop). La UI Mobile remota sigue
  **NOT_RUN**.
- Descubrimiento multicast físico **NOT_RUN**; mDNS/Whisker JVM sin cambios.

## 7. Fase I/J — regresión y artefactos

- JVM final: app `3063`, Link `297` (2 skip opt-in), AirCat `416` = **3776**,
  0 fallos, 4 skip; F-Droid `3063/0/2`; instrumentado API 36 `236` (210/0/26).
- Lint, Room 3→4/10→11/11→12, arquitectura Settings y builds PASS.
- APK versionCode **843**, misma firma/applicationId, CA lab sólo debug, release
  unsigned sin CA; hashes reales en `R1732_MOBILE_APK_DELIVERY.md`.
- CI final del código/tests `3ae175ee`: run `46927259186` **9/9 PASS**. CI del
  APK `7d818a1b`: run `46915016713` **9/9**. CI documental: run `46930857776`
  **9/9**. El run de `02ff75f1` falló por el flake de orden de playlist,
  corregido en `3ae175ee`.

## 8. Fase K/L y veredicto

Documentación R1732 corregida; estado/ledger/Desktop actualizados. `ZIMAOS_PHYSICAL`
y `26dfb91d` siguen **NOT_RUN / BLOCKED_HARDWARE**. Veredicto: **GO técnico local
para revisión**; **CONDITIONAL GO** para commit/CI autorizado; **NO-GO físico**
hasta ejecutar ZimaOS/teléfono y un output de Control real.
