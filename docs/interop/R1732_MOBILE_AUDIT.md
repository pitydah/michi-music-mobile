# R1.7.3.2 — Mobile Interoperability Audit

**Fecha:** 30 de noviembre de 2026
**Mobile:** `97a327d6` + commits `62a4e6d0` (stale) / `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (PIN lab); PR #33.
**Micro definitivo:** `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920` (R1.7.3.1 final, imagen `r1.7.3.1-6b2dc75e02`).
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (`v1+r1.7.2+ml006-locked`, solo lectura).
**CI Mobile:** run `46544195795` (intento 2), 9/9 PASS; PR #33 draft.

## 1. Hallazgos P0–P3

| ID | Prioridad | Hallazgo | Estado 07.3.2 |
|---|---|---|---|
| R1732-P0-01 | **P0** | El Micro definitivo añade anti-rollback de membership (`serial` monotónico, `403 MEMBERSHIP_STALE`). Mobile no distinguía stale de revocación y conservaba el certificado viejo. | **Corregido:** `HomeSessionPhase.MEMBERSHIP_STALE`, limpieza del certificado/pending, proyección `STALE`, re-enrollment QR; no se etiqueta como revocación. Test de autoridad y proyección. |
| R1732-P0-02 | **P0** | El Micro definitivo sólo es válido si `/server/info` anuncia `6b2dc75…`; una imagen/tag stale no certifica. | **Verificado:** lab con imagen `r1.7.3.1-6b2dc75e02` y commit exacto antes de QR/Home/PIN/TLS. |
| R1732-P0-03 | P0 | PIN Ed25519 debía abrir sesión, mostrar PIN real y confirmar la misma sesión contra el Micro final. | **PASS real:** `R1732PinLabTest` leyó el PIN del endpoint admin HTTPS y confirmó una sola vez; replay falló. |
| R1732-P1-01 | P1 | `MEMBERSHIP_STORE_UNAVAILABLE` no debía tratarse como revocación. | **Corregido:** mapeado a BACKOFF no permanente; la revocación sólo se declara con `MEMBER_REVOKED`. |
| R1732-P1-02 | P1 | El servidor final expone WSS/live PIN push; Mobile usa SSE. | **Delimitado:** no se añade un segundo cliente WSS; el PIN se obtiene del servidor y la UI lo pide. WSS real **NOT_RUN** en Mobile. |
| R1732-P2-01 | P2 | `QrClaimRequest.client_device_id` frente a `QrClaimBody.device_name/device_type`. | **Documentado:** `device_id` del servidor es autoritativo, el campo desconocido se ignora; no se modifica Link sin ticket. |
| R1732-P2-02 | P2 | `/pair/start` legacy helper conserva body antiguo. | Sólo para `PLAYER_PASSWORD/LEGACY` no-Micro; no se usa en Micro. |
| R1732-P3-01 | P3 | Sin teléfono/ZimaOS físico. | **BLOCKED_HARDWARE / NOT_RUN**. |

## 2. Fase A — preservación

No se revirtió ninguna corrección 07/07.1/07.3.1. El working tree parte de `97a327d6` (docs) y código `26e46e2f`; los únicos cambios nuevos son el manejo stale, tests y documentación. No se tocaron Metadata Editor, Artist Enrichment, Intelligence, Music Atlas, UI7/UI8/UI9, Kitty, Signal Truth, Media3, biblioteca, playlists ni playback.

## 3. Fase B — convergencia real

El Micro auditado es `6b2dc75`, no `a1d04ec7`. La imagen Docker `michi-micro-server:r1.7.3.1-6b2dc75e02` se arrancó en red host con TLS 19443/CA lab; `/api/v1/server/info` devolvió commit `6b2dc75…`. Se ejecutaron QR legacy claim, Home enrollment/aprobación/auth/revocación, PIN Ed25519 real y TLS Android contra ese commit.

## 4. Fase C — PIN/pairing

- `pair/start` final: challenge Ed25519, anti-replay, rate limit, PIN nunca en la respuesta.
- Mobile: `beginChallengePairing` abre sesión; `WAITING_FOR_PIN`; la UI pide el PIN; `confirmCanonicalSession` reutiliza `session_id`; no hay PIN sintético ni persistido.
- `R1732PinLabTest` contra Micro final: sesión real, PIN leído del admin HTTPS, confirm único, replay rechazado.
- Cobertura negativa local: PIN vacío/incorrecto, 429/Retry-After, expiración, cancelación, taps duplicados, respuestas tardías y cambio de servidor (tests existentes + epoch).
- Home-capable nunca cae a PIN automático; la prueba PIN se hizo sobre el protocolo legacy explícito, no sobre la ruta Home.

## 5. Fase D — Home/revocación

- Membership + lease + `/playback/state` protegido PASS en lab final.
- Revocación admin: lectura protegida falla (`INVALID_TOKEN`), no se reutiliza token.
- `MEMBERSHIP_STALE`: certificado local eliminado, estado distinto, QR nuevo; no resurrección.
- `MEMBERSHIP_STORE_UNAVAILABLE`: BACKOFF no permanente, sin borrar membership.
- `MEMBER_REVOKED`: borra membership/lease y UI revocada.
- `HOME_SESSION_REQUIRED` se conserva como límite de token legacy; AirCat/Home no aceptan token SERVER_CODE.

## 6. Fase E — divergencia QR

El campo `client_device_id` no es el nombre contractual de Micro 3.1; el servidor ignora el desconocido y devuelve `device_id`. El claim real funciona. Cambiar el DTO sin Link sería un protocolo paralelo; queda como ticket P2.

## 7. Fases F/G — TLS/SSE/discovery

- HTTPS real con CA lab, SAN y SPKI; TLS Android contra 6b2 PASS.
- SSE `/api/v1/events/sse` es el canal Mobile; WSS `/api/v1/events` del servidor no se consume (no se añade cliente especulativo).
- mDNS/Whisker sin cambios; descubrimiento multicast físico **NOT_RUN**; la identidad no se deriva de IP.
- Release/estándar sin CA lab; CA sólo debug.

## 8. Fases H/I/J

- AirCat/Control: contrato y tests JVM existentes; transferencia real y revocación en vuelo **NOT_RUN**.
- JVM: 3046 app + 296 Link + 416 AirCat = **3758**, 0 fallos, 2 skips opt-in; instrumentado 208/0/26; lint/F-Droid/Room/arquitectura PASS.
- APK versionCode **841**, firmas compatibles; hashes en `R1732_MOBILE_APK_DELIVERY.md`.

## 9. Fases K/L

Documentos R1732 completos; estado/ledger actualizados. `ZIMAOS_PHYSICAL` y `26dfb91d` siguen **NOT_RUN / BLOCKED_HARDWARE**. Sin commit/push por mandato.

## 10. Riesgos residuales

1. WSS no usado ni probado desde Mobile.
2. AirCat/Control real y revocación en transferencia no ejecutados.
3. `client_device_id` tolerado por serde; si Micro endurece el body, requiere ticket Link.
4. Certificación física y upgrade ZimaOS no ejecutados.
