# R1.7.3.1 — Mobile ↔ Micro ↔ Link Contract Matrix

**Mobile:** base `a427f22f` + delta local 07.3.1.
**Micro:** `a1d04ec7a696521452f5c5069e4bc82fd43dc5bb` (R1.7.3.1).
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff`.
**Fuente:** código Micro/Link y fixtures `docs/interop/fixtures/r1731_*`.

## 1. Endpoints utilizados por Mobile

| Área | Mobile | Método / ruta | Micro R1.7.3.1 | Estado |
|---|---|---|---|---|
| Discovery | `LinkDiscovery` | UDP Whisker `224.0.0.167:53318` | `discovery.status` / announce | Alineado |
| Discovery | `MichiNsdDiscovery` | mDNS `_michi-link._tcp.local.` | `discovery.mdns_enabled` | Alineado |
| Identidad | `LinkClient.getServerInfo` | `GET /api/v1/server/info` | público | Alineado; fixture |
| PoP | `requestEndpointIdentityProof` | `POST /api/v1/identity/prove` | `endpoint_identity_proof_v1` | Alineado; lab |
| QR Home | `PairingQrClassifier` + policy | payload `michi.aircat.home.enrollment.v1` | 10 campos camelCase | Alineado; fixture |
| Home challenge | `homeEnrollmentChallenge` | `POST /api/v1/home/enrollment/challenge` | challenge 120 s | Alineado; lab |
| Home request | `homeEnrollmentRequest` | `POST /api/v1/home/enrollment/request` | pending + claim token | Alineado; lab |
| Home status | `homeEnrollmentStatus` | `GET /api/v1/home/enrollment/{id}/status` | `X-Michi-Enrollment-Claim` | Alineado; lab |
| Home auth | `homeAuthChallenge` / `homeAuthSession` | `POST /api/v1/auth/challenge` / `session` | membership firmada | Alineado; lab |
| Home QR admin | `HomeEnrollmentCoordinator` (no llama admin) | generación fuera de Mobile | `GET /aircat/enrollment-qr` + SVG | Delimitado |
| Legacy QR | `PairingQrClassifier` | payload `{michi,url,code}` | `POST /pair/qr` / SVG / claim | Alineado; fixture + lab |
| SERVER_CODE start | `LinkClient.pairStart` | `POST /api/v1/pair/start` | público, challenge Ed25519, anti-replay | Alineado |
| SERVER_CODE confirm | `LinkClient.pairConfirm` | `POST /api/v1/pair/confirm` | pin String, sesión única | **Corregido 07.3.1** |
| Playback | `getPlaybackState` | `GET /api/v1/playback/state` | requiere token | Alineado |
| SSE | `EventClient` | `GET /api/v1/events/sse` | eventos Home | Alineado |
| WebSocket | no usado | `/api/ws` | existe | No aplica / NOT_RUN |
| AirCat | `LinkClient` / coordinator | `/api/v1/aircat/{manifest,authorize,download,status}` | Home session only | Alineado contractual |
| Revocación | `devices/revoke` admin; lease invalidation | `/api/v1/devices/revoke`, `/home/revoke(s)` | revoca token/sesión | Alineado; lab REST |
| Link devices | roster projector | `/api/v1/link/devices` | Home/admin scope | Alineado |

## 2. Pairing JSON exacto

`POST /api/v1/pair/start` (canónico):

```json
{
  "device_name": "…", "device_type": "mobile",
  "roles": ["remote_controller"],
  "auth_strategy": "ED25519_CHALLENGE",
  "michi_id": "…43…", "public_key": "…43…",
  "challenge_nonce": "…>=16B base64url…",
  "challenge_signature": "…"
}
```

`POST /api/v1/pair/confirm`:

```json
{"session_id":"UUID","pin":"string","michi_id":"…","public_key":"…"}
```

Micro exige `pin` aun con `ED25519_CHALLENGE`; Mobile ya lo envía y la UI lo pide.

## 3. QR legacy exacto

```json
{"michi":"v1","url":"https://host:19443","code":"UUID"}
```

- versión `v1`, UUID, URL HTTP(S) sin credenciales/fragmento/query, path vacío o `/`;
- la URL se compara con el peer descubierto, no se usa como destino;
- identidad/PoP antes del claim;
- Home-capable → rechazo;
- claim público, single-use, 5 min; servidor devuelve `ALREADY_USED` en replay.

## 4. Home serialization

Micro R1.7.3.1 exige:

- challenge `purpose: "home_enrollment"`;
- membership `version`, `roles` (aunque tengan defaults);
- `home_id`, `client_michi_id`, `client_public_key`, `challenge_id`,
  `client_signature`.

Mobile los serializa explícitamente (`@EncodeDefault` en 07.1). El lab 3.1
completó enrollment/aprobación/auth.

## 5. Errores

| HTTP/código | Mobile |
|---|---|
| 400 `INVALID_REQUEST` replay/challenge | sesión rechazada; no reintento ciego |
| 401 `PAIRING_PIN_MISMATCH` | PIN rechazado; sesión conserva intentos |
| 403 `PAIRING_KEY_MISMATCH`, `HOME_SESSION_REQUIRED`, `TLS_REQUIRED` | estado específico, sin fallback a PIN/HTTP |
| 404 `PAIRING_NOT_FOUND` | cancelada/inexistente; sesión descartada |
| 409 `PAIRING_ALREADY_CONSUMED` / `CONCURRENT_CLAIM` | no duplicar; QR/sesión consumida |
| 410 `PAIRING_EXPIRED`, `ALREADY_USED` | expirado; nuevo QR |
| 429 `RATE_LIMITED` + Retry-After | mensaje con espera; un solo request |
| 503 `TLS_NOT_CONFIGURED` | diagnóstico TLS; no HTTP |

## 6. Divergencias silenciosas

| # | Divergencia | Impacto | Acción |
|---|---|---|---|
| D1 | `QrClaimRequest` envía `client_device_id`; Micro espera `device_name/device_type` opcionales e ignora el desconocido | Server usa defaults `QR-Paired Device/mobile`; `device_id` devuelto es autoritativo | Documentado; no se cambia Link sin coordinación |
| D2 | `pairStartLegacy` usa body legacy contra `/pair/start` | Incompatible con Micro R1.7.3.1; SÓLO se usa en `PLAYER_PASSWORD/LEGACY` no-Micro | Delimitado; no se usa para Micro |
| D3 | Mobile usa SSE; Micro también ofrece `/api/ws` | No hay WSS en Mobile; no bloquea funciones actuales | WSS real NOT_RUN |
| D4 | Revocación Home puede responder `INVALID_TOKEN` en vez de `MEMBER_REVOKED` | La lectura falla; la limpieza durable requiere reautenticación | Lab evidencia; UI no declara CONNECTED |
| D5 | `PairConfirmRequestDto.pin` era nullable | Micro rechazaba/null semantics | **Corregido** en 07.3.1 |

## 7. IDs, nonces y epochs

- `michi_id`/`public_key`: 43 chars base64url; identidad BLAKE3.
- `server_boot_id`: distingue reinicio/proceso; PoP ligado al endpoint.
- `challenge_nonce`: >=16 bytes base64url, firma Ed25519; Micro anti-replay 600 s.
- `home_id`: autoridad Home; debe derivar de `authorityPublicKey`.
- `room/queue/generation/epoch`: no se reinterpretan; `HomeSessionAuthority`
  invalida leases por generación.
- `server_id`/`device_id`: IDs del servidor, no IP.

## 8. Capabilities

Micro fixture anuncia: `tls_ready`, `tls_port`, `home_tls_spki_pinned`,
`endpoint_identity_proof_v1`, `aircat_manifest_v1`, `aircat_authorize_v1`,
`aircat_original_download_v1`, `playback`, `queue`, `events`, `token_refresh`.
Mobile las consume desde `features` booleanas; una capability ausente no se
fabrica.
