# LOTE 07.1 — Micro R1.7.3 Compatibility

**Micro:** `9c6232c5e7fea4584e6590476c38aa5311b84e16` (`fix/r173-pairing-recovery`)
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (`v1+r1.7.2+ml006-locked`)
**Mobile:** `69ed438b` sobre `b49b2b48`
**Imagen lab:** `michi-micro-server:r1.7.3-9c6232c5e7`
**Resultado:** legacy QR + Home enrollment/auth/revocation reales **PASS**; ZimaOS físico **NOT_RUN**.

## 1. QR legacy real

`GET /api/v1/pair/qr` (admin, HTTPS) devuelve `qr_code` UUID, `server_url`,
`qr_protocol=legacy_server_code_v1`. `GET /api/v1/pair/qr/{uuid}/svg` (público)
genera un SVG con:

```json
{"michi":"v1","url":"https://192.168.31.224:19443","code":"660b5c0c-4026-4318-a58b-00f97181dadd"}
```

Mobile 07.1 acepta exactamente esta forma con:

- `michi` exactamente `v1`;
- `code` UUID estándar;
- `url` HTTP(S), host presente, sin userinfo/fragmento/query, path vacío o `/`,
  puerto válido;
- la URL se compara con el peer descubierto (host, esquema y puerto TLS/HTTP); no
  se usa como endpoint de red;
- identidad Ed25519 y PoP del peer antes del claim;
- rechazo si el servidor anuncia Home.

`POST /api/v1/pair/qr/{uuid}/claim` es público, consume el QR una sola vez y
devuelve `device_token`, `device_id`, `server_id`; no devuelve refresh token. Mobile
persiste sólo tras el claim y sólo marca `CONNECTED` si `/playback/state` responde.

**Lab:** `M71LabMicroTest` PASS con payload real, CA de laboratorio y
`LinkClient` de producción. El segundo claim devuelve `ALREADY_USED`.

## 2. `POST /api/v1/pair/start` R1.7.3

R1.7.3 rehabilitó `pair/start` sin token previo, pero:

- exige challenge Ed25519 coherente (`michi_id`/`public_key`/nonce/firma);
- aplica rate limit por IP;
- crea una sesión con PIN que sólo se muestra en el canal admin HTTPS;
- `pair/confirm` exige esa sesión y el PIN, con intentos/expiración/cancelación.

Mobile no usa este flujo para Micro Home ni como fallback de `SERVER_CODE`. Se usa
sólo para receptores compatibles, donde la sesión se abre antes de pedir el código.
No se añaden credenciales admin a Android.

## 3. Home R1.7.3

QR real (admin, HTTPS):

```json
{
  "type": "michi.aircat.home.enrollment.v1",
  "homeId": "mB5kG4EknalwnR_BAz6TMqqLa_gjzznubnYmVImz43A",
  "authorityMichiId": "mB5kG4EknalwnR_BAz6TMqqLa_gjzznubnYmVImz43A",
  "authorityPublicKeyBase64Url": "GJzPM2Uwu_e5TnwwehCaVlHhvNC31AH205JbCHVs3W0",
  "sourceMichiId": "5Kk2i9FjGkLT8cN6aCwTsi9jPXpHle1sgoNxrxMfmBw",
  "pinnedBaseUrl": "https://192.168.31.224:19443",
  "tlsSpkiSha256": "sha256/RKj2NWDubBUZ4xjBdIMPXxTbG3U2nXDFgvqUmJxXDf0="
}
```

Flujo ejecutado en lab con el coordinador de producción:

1. `POST /api/v1/home/enrollment/challenge` (HTTPS, `purpose=home_enrollment`).
2. PoP Ed25519 y `POST /api/v1/home/enrollment/request` → `pending`.
3. Aprobación admin `POST /api/v1/home/enrollment/{id}/approve`.
4. `GET .../{id}/status` → membership firmada por la raíz Home.
5. `POST /api/v1/auth/challenge` + `POST /api/v1/auth/session` → token Home.
6. `/api/v1/playback/state` protegido → PASS.
7. `POST /api/v1/home/revoke` → lectura protegida falla con
   `INVALID_TOKEN`.

Dos incompatibilidades reales corregidas en Mobile:

- `purpose` no se serializaba (default omitido por kotlinx);
- `membership.version` y `roles` no se serializaban al autenticar.

## 4. Matriz compartida

| Caso | Micro R1.7.3 | Mobile 07.1 | Evidencia |
|---|---|---|---|
| `/server/info` HTTP/HTTPS | 200 | identidad + PoP | lab |
| QR legacy `michi/v1` | UUID/url | parser estricto + claim vinculado | lab PASS |
| QR legacy en Home | Home ID presente | rechazo, sin claim | test/local |
| `pair/start` anónimo | challenge + PIN admin | sólo receptor; no Home | código/tests |
| Home QR | schema v1 | policy + coordinador | lab PASS |
| Home pending/approval | estado durable | polling/aprobación | lab PASS |
| Home auth | challenge + membership | verificación de firma | lab PASS |
| Revocación | `home/revoke` | token inválido, sin reuso | lab PASS |
| TLS/SPKI | cert + pin | CA debug + pin | lab Android/JVM PASS |
| Físico ZimaOS | pendiente | NOT_RUN | — |

## 5. Límites

El lab es un contenedor aislado, no el ZimaOS físico. No se modificó Micro ni Link;
no se cambió el contrato. `ZIMAOS_PHYSICAL` y la instalación en `26dfb91d` siguen
pendientes (BLOCKED_HARDWARE).
