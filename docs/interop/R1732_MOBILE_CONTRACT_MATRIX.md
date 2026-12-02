# R1.7.3.2 — Mobile Contract Matrix (FINAL CLOSURE)

> **ESTADO ACTUAL — 2026-12-02 (FROZEN CANDIDATE `d8b9aaaf`):** build/APK `7d818a1b` (clean checkout), HEAD `3ae175ee`, docs `69a6f3ad12277cc0c37a96463b50ad973728f88c`; docs CI `46930857776` **9/9**, CI final `46927259186` **9/9**, APK versionCode **859** (freeze CA `95a4c8fd…`, ZimaOS CA `43f51795…`). Freeze `FROZEN_CANDIDATE` validado: funcional `d8b9aaafa6`, doc `dccb9f2`, CI `46766172279` 23/23, imagen `r1.7.3.2-d8b9aaafa6` (`sha256:48598dbe…`), tarball `0e2cdc67…`. Lab real contra ese freeze: PIN/QR/Home/TLS Android/AirCat original/SSE event+revoke/Control commands **PASS**. Local: 3063 app + 297 Link + 416 AirCat = **3776 JVM/0 fallas/4 skips opt-in**; F-Droid 3063/0/2; instrumentado **236/210/26**. Contrato AirCat adversarial/Control handoff/SSE restart = **PASS** en harness v2.1; cliente Mobile adversarial en UI y físico = **NOT_RUN**.


**Mobile:** `a3bced8a02d5fbf587665e6b89e10339e776ca69` (commits `03df176f`, `cfd1d8fa`, `a3bced8a`); CI `46746783142` 9/9 (intento 3).
**Micro funcional:** `64d831a1425ae7dfeb70c2094a0172502c9984f9`.
**Micro doc:** `6c65f7ca92061f7615176e0b687d33bc0f4efdd9`.
**Imagen:** `michi-micro-server:r1.7.3.2-64d831a142` (`sha256:56134e4f…`).
**Tarball:** `318df52493131ce35bd1374ce84a57e354c1f9dcab42c999d68d4a4a6cc211cf`.
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff`, `v1+r1.7.2+ml006-locked`.

## 1. Procedencia y endpoints

| Componente | Mobile | Micro `64d831a1` | Estado |
|---|---|---|---|
| `/server/info` | `getServerInfo` | commit real, `tls_ready`, features | Alineado; lab verificó `64d831a1` |
| Discovery | Whisker/mDNS | `224.0.0.167:53318`, `_michi-link._tcp.local.` | JVM alineado; físico NOT_RUN |
| PoP | `/identity/prove` | Ed25519 + boot | Alineado |
| Home QR | 10 campos | `/aircat/enrollment-qr` + SVG | Alineado |
| Home enrollment | challenge/request/status | HTTPS + PoP + admin approve | Lab PASS |
| Home auth | `/auth/challenge`, `/auth/session` | membership + serial + sesión atómica | Lab PASS |
| Home revoke | `/home/revoke(s)` | durable + corte inmediato | Lab PASS |
| PIN start | `/pair/start` Ed25519 | anti-replay, 429 | Lab PASS |
| PIN confirm | `/pair/confirm` `pin: String` | single-use, PIN real, 429 | Lab PASS (wrong/replay/429) |
| Legacy QR | `michi/v1` classifier | `/pair/qr`, claim público | Lab PASS |
| Legacy claim | `/pair/qr/:code/claim` | `device_id` servidor autoritativo | Lab PASS; divergencia nominal P2 |
| AirCat manifest | `fetchAirCatManifest` | original size + SHA-256 | Lab PASS (2 pistas) |
| AirCat authorize | `requestAirCatAuthorization` | grant Ed25519, nonce, ACL | Lab PASS; replay rechazado |
| AirCat download | `pinnedOriginalFileSource` | original bytes, ETag, grant | Lab PASS; SHA-256 verificado |
| AirCat status | `/aircat/status` | Home only | Cubierto por contrato; no usado en Mobile lab |
| Control | `/playback/*`, `/queue/*` | Home/Device | Lab: `NO_OUTPUT_SELECTED`; sin output real |
| SSE | `/events/sse` | bearer + revalidación + revocación | Lab PASS connect/event/revoke |
| WSS | no usado | `/events`, `/api/ws` | **NOT_RUN** en Mobile |
| TLS | CA lab debug + SPKI | HTTPS real | Android PASS |

## 2. Home anti-rollback y errores nuevos

| Caso | Micro `64d831a1` | Mobile |
|---|---|---|
| serial actual | auth OK | lease publicada |
| serial viejo | `403 MEMBERSHIP_STALE` | compare-and-clear; `STALE`; QR nuevo |
| limpieza y membresía nueva concurrente | — | `MEMBERSHIP_SUPERSEDED`, no borra la nueva |
| membership revocada | `403 MEMBER_REVOKED` | CAS; `REVOKED`; sin resurrección |
| revocación tardía con membresía nueva | — | conserva la nueva, `MEMBERSHIP_SUPERSEDED` |
| serial durable negativo | `503 MEMBERSHIP_STORE_CORRUPT` | fase propia, sin lease, membresía conservada, backoff 60 s |
| store de membresía temporal | `503 MEMBERSHIP_STORE_UNAVAILABLE` | BACKOFF, sin borrar |
| lock de sesiones | `503 SESSION_STORE_UNAVAILABLE` | BACKOFF, sin borrar |
| store de revocación temporal | `503 REVOCATION_STORE_UNAVAILABLE` | BACKOFF |
| token Home revocado | `INVALID_TOKEN` en operación | falla; reauth resuelve `MEMBER_REVOKED` |
| token legacy en AirCat | `403 HOME_SESSION_REQUIRED` | no se usa legacy para AirCat |

## 3. Errores

`400 INVALID_REQUEST`, `401 PAIRING_PIN_MISMATCH`,
`403 PAIRING_KEY_MISMATCH / MEMBERSHIP_STALE / MEMBER_REVOKED /
HOME_SESSION_REQUIRED`, `404 PAIRING_NOT_FOUND`,
`409 PAIRING_ALREADY_CONSUMED / NONCE_REPLAY / ORIGINAL_BYTES_MISMATCH`,
`410 EXPIRED/ALREADY_USED`, `429 RATE_LIMITED` + `Retry-After: 60`,
`503 TLS_NOT_CONFIGURED / REVOCATION_STORE_UNAVAILABLE /
MEMBERSHIP_STORE_UNAVAILABLE / MEMBERSHIP_STORE_CORRUPT /
SESSION_STORE_UNAVAILABLE`.

## 4. AirCat/Control

- AirCat exige sesión Home, HTTPS, SPKI pin, grant firmado y bytes originales;
  no se acepta token legacy ni `/stream` transcodificado.
- `fetchAirCatManifest` exige schema/version, tamaño, checksum SHA-256 y totales.
- `requestAirCatAuthorization` envía nonce fresco; el grant se verifica contra la
  Home root antes de descargar.
- Control con output pareado no pudo certificarse en el lab: el servidor real
  devolvió `409 NO_OUTPUT_SELECTED`. `set_volume` y `stop` respondieron; no se
  declara convergencia de play/pause/seek/queue/handoff.

## 5. Divergencias silenciosas

| # | Divergencia | Decisión |
|---|---|---|
| D1 | `client_device_id` vs `device_name/device_type` | P2 documentado; `device_id` del servidor es autoritativo; sin cambio Link unilateral |
| D2 | `pairStartLegacy` body antiguo | sólo `PLAYER_PASSWORD/LEGACY` no-Micro |
| D3 | Mobile SSE, Micro también WSS | WSS NOT_RUN; no se añade cliente |
| D4 | Revocación puede aparecer como `INVALID_TOKEN` | reauth resolutiva; no resurrecta |
| D5 | Control | harness v2.1 simula output y PASS; UI Mobile remota NOT_RUN |
