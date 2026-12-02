# R1.7.3.2 — Mobile Contract Matrix (FINAL CLOSURE)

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
