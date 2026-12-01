# R1.7.3.2 — Mobile Contract Matrix

**Mobile:** `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (commits `62a4e6d0`, `b5c9af5f`) sobre `97a327d6`; PR #33 draft.
**Micro:** `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920` (imagen `r1.7.3.1-6b2dc75e02`).
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (`v1+r1.7.2+ml006-locked`).
**CI Mobile:** run `46544195795` (intento 2), 9/9 PASS.

## 1. Endpoints

| Área | Mobile | Micro final | Estado |
|---|---|---|---|
| `/server/info` | `LinkClient.getServerInfo` | público, anuncia commit/capacidades | Alineado; verificado commit 6b2 |
| Discovery | Whisker/mDNS | `224.0.0.167:53318`, `_michi-link._tcp.local.` | Alineado JVM; físico NOT_RUN |
| PoP | `/identity/prove` | Ed25519 challenge | Alineado |
| Home QR | policy 10 campos | `/aircat/enrollment-qr` + SVG | Alineado |
| Home enrollment | challenge/request/status | HTTPS, PoP, admin approve | Alineado; lab PASS |
| Home auth | `/auth/challenge`, `/auth/session` | membership + serial anti-rollback | Alineado; `MEMBERSHIP_STALE` añadido |
| Home revoke | `/home/revoke(s)` | durable + mid-stream abort | Alineado; lab PASS |
| PIN start | `/pair/start` challenge Ed25519 | público, anti-replay, 429+Retry-After | Alineado; lab PIN PASS |
| PIN confirm | `/pair/confirm` `pin: String` | sesión única, 409/410/429 | Alineado; replay FAIL esperado |
| Pair admin | `/pair/sessions` | HTTPS admin, PIN live | Sólo lectura en test lab |
| Legacy QR | classifier `michi/v1` | `/pair/qr`, SVG, claim | Alineado; lab PASS |
| Legacy claim | `/pair/qr/{uuid}/claim` | público, single-use, `device_id` autoritativo | Alineado; divergencia nominal P2 |
| Playback | `/playback/state` | protegido | Alineado; lab PASS |
| SSE | `/events/sse` | HTTPS stream | Alineado; WSS no usado |
| WSS | no usado | `/events` / `/api/ws` | **NOT_RUN** en Mobile |
| AirCat | manifest/authorize/download/status | Home lease only | Contrato alineado; transfer real NOT_RUN |
| Control | queue/playback | Home/lease | Contrato existente; real NOT_RUN |

## 2. Home anti-rollback

| Caso | Micro final | Mobile |
|---|---|---|
| `serial` actual | auth OK | lease publicada |
| `serial` viejo | `403 MEMBERSHIP_STALE` | limpia certificado, fase STALE, QR nuevo |
| membership revocada | `403 MEMBER_REVOKED` | limpia membership/lease, REVOKED |
| store temporal no disponible | `503 MEMBERSHIP_STORE_UNAVAILABLE` | BACKOFF, no revoca |
| token Home revocado | `INVALID_TOKEN` en operación | falla; reauth resuelve MEMBER_REVOKED |
| token legacy en AirCat | `403 HOME_SESSION_REQUIRED` | no se usa legacy para AirCat |

## 3. QR legacy exacto

```json
{"michi":"v1","url":"https://host:19443","code":"UUID"}
```

Versión `v1`, UUID estándar, URL HTTP(S) sin credenciales/fragmento/query, path
vacío o `/`; la URL se compara con el peer descubierto y nunca se dialoga. Home
capable rechaza. Claim público de un solo uso, 5 min. `device_name/device_type`
del `QrClaimBody` son opcionales; Mobile envía `client_device_id` (desconocido
para Micro) y el `device_id` del servidor es la identidad autoritativa.

## 4. Errores

`400 INVALID_REQUEST`, `401 PAIRING_PIN_MISMATCH`, `403 PAIRING_KEY_MISMATCH`,
`MEMBERSHIP_STALE`, `MEMBER_REVOKED`, `HOME_SESSION_REQUIRED`, `TLS_REQUIRED`,
`404 PAIRING_NOT_FOUND`, `409 PAIRING_ALREADY_CONSUMED`, `410 EXPIRED/ALREADY_USED`,
`429 RATE_LIMITED` + `Retry-After: 60`, `503` TLS/store temporal.

## 5. Version/IDs

- `michi_id`/`public_key`: 43 chars base64url, Ed25519/BLAKE3.
- `server_boot_id` distingue proceso; `server_id` estable.
- `home_id` deriva de la raíz Home; `membership.serial` monotónico.
- `challenge_nonce` >=16 bytes, replay guard 600 s.
- `queue_version`, `generation`, `server_boot_id` no se reinterpretan.
- `commit` de `/server/info` debe ser `6b2dc75…`; una imagen distinta no certifica.

## 6. Capabilities finales

`home_tls_spki_pinned`, `endpoint_identity_proof_v1`, `aircat_manifest_v1`,
`aircat_authorize_v1`, `aircat_original_download_v1`, `playback`, `queue`,
`events`, `token_refresh`. Las ausentes no se inventan.

## 7. Divergencias silenciosas

| # | Divergencia | Decisión |
|---|---|---|
| D1 | `client_device_id` vs `device_name/device_type` | P2 documentado; sin cambio Link unilateral |
| D2 | legacy `pairStartLegacy` body antiguo | sólo `PLAYER_PASSWORD/LEGACY` no-Micro |
| D3 | Mobile SSE, Micro también WSS | WSS NOT_RUN; no se añade cliente |
| D4 | Revocación puede llegar como `INVALID_TOKEN` antes de `MEMBER_REVOKED` | reauth resolutiva; no resurrecta |
