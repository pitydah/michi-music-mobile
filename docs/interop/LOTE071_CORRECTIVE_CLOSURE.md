# LOTE 07.1 KILLCRITIC — Pairing Recovery Corrective Closure

**Fecha:** 30 de noviembre de 2026
**Rama:** `fix/lote07-pairing-recovery` (PR #33)
**Base Lote 07:** `b49b2b48e5fb40a025e93561e71e753d66cb6ec1`
**HEAD de código:** `69ed438b` (+ documentación)
**Micro R1.7.3 auditado:** `9c6232c5e7fea4584e6590476c38aa5311b84e16`
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (`v1+r1.7.2+ml006-locked`)
**Estado:** `IMPLEMENTED + TESTED + REAL R1.7.3 LAB`; físico **NOT_RUN**.
**CI código:** run `46339744461` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46339744461); PR #33 draft, sin merge.

## 1. Defectos corregidos

1. **QR legacy R1.7.3 no reconocido.** Micro genera
   `{"michi":"v1","url":"https://servidor:19443","code":"UUID"}`. El
   clasificador solo aceptaba UUID crudo o `legacy_server_code_v1`. Ahora valida
   versión `v1`, UUID y URL sintáctica (HTTP(S), host, sin credenciales/fragmento/
   query, path vacío o `/`). `QrPairingParser.parseLegacyServerCodeV1` comparte el
   mismo dueño de gramática.
2. **URL del QR como destino de red.** La URL declarada nunca se dialoga. El claim
   sólo se envía al peer ya descubierto, con identidad Ed25519 verificada y prueba
   de posesión cuando `endpoint_identity_proof_v1` está anunciado. Un host/puerto/
   esquema distinto se rechaza antes del claim. Un servidor Home-capable rechaza el
   QR legacy; no hay downgrade.
3. **Home forzaba un QR nuevo aunque existiera membresía.** `resolveHomePairingRoute`
   consulta anchor + membership + lease Home y exige una operación protegida. Con
   sesión válida no se abre el escáner; sin operación verificada no se publica
   `CONNECTED`; revocación es explícita.
4. **Serialización Home incompatible con R1.7.3.** El servidor rechazaba
   `purpose` ausente y `membership.version`/`roles` ausentes (kotlinx omitía
   defaults). Se marcaron con `@EncodeDefault`; el flujo real de enrollment/auth
   pasó contra Micro R1.7.3.
5. **CA incremental incompleta.** El task sólo declaraba la ruta, no el contenido.
   `MichiLabCaPolicy` valida PEM/X.509, rechaza claves privadas y archivos
   inválidos, y el task declara el archivo como input. Cambiar el contenido en la
   misma ruta re-ejecuta; quitar la propiedad borra el ancla.
6. **429 sin Retry-After tipado.** `LinkException.RateLimited(retryAfterSeconds)`
   permite mensajes accionables y evita reintentos agresivos.
7. **Respuestas tardías de pairing.** Un epoch monotónico impide que una
   preparación/claim viejo marque `CONNECTED` o pise al servidor nuevo. Cancelar
   incrementa el epoch; el claim se cancela/fencea.

## 2. Matriz SERVER_CODE / R1.7.3

| Servidor | Capacidad | Acción Mobile | `pair/start` |
|---|---|---|---|
| Micro Home-capable + TLS | `michi_home_id`, `home_tls_spki_pinned` | Home QR si no hay membership; reutiliza sesión si la hay | Nunca |
| Micro Home-capable sin TLS | `tls_ready=false` | Diagnóstico TLS; no QR/PIN | Nunca |
| Micro sin Home, legado autorizado | `SERVER_CODE` sin Home | UUID/`michi/v1` reclamado por endpoint público | Nunca |
| Receptor compatible | `RECEIVER_BUTTON` | `pairStart` con challenge → código → confirm misma sesión | Sí, con challenge |
| Stream preprovisionado | `STREAM` | Guía de provisioning; sin pairing por botón | No |
| Home membership existente | anchor + membership | Auth Home; `CONNECTED` sólo con operación protegida | Nunca |

`POST /api/v1/pair/start` de R1.7.3 sigue siendo un flujo con challenge Ed25519 y
PIN administrativo. No se usa para Micro Home ni como fallback; no se introducen
credenciales admin en Android.

## 3. Invariantes de seguridad

- La URL del QR es dato declarativo, no destino.
- Home precede a `SERVER_CODE`; un QR legacy no salta Home.
- `CONNECTED` exige operación protegida (`/playback/state`).
- La CA extra sólo existe en debug, con X.509/hostname/SAN y pin SPKI activos.
- No se registran PIN, códigos ni tokens; el claim se persiste sólo tras un token.
- Claim y preparación quedan fencing por epoch; el QR es de un solo uso en servidor.
- No se modificó el contrato Link ni la criptografía Home.

## 4. Preservación

Metadata Editor, Artist Enrichment, Michi Intelligence, Music Atlas, UI7/UI8/UI9,
Kitty AI, biblioteca, reproducción local y playlists no se tocaron. Sólo se
modificaron pairing, Home routing, serialización Home, TLS debug y tests.

## 5. Límites

- `ZIMAOS_PHYSICAL` sigue **NOT_RUN**: el teléfono `26dfb91d` no estaba disponible.
- El lab R1.7.3 se ejecutó en contenedor aislado con volúmenes efímeros; no es el
  ZimaOS físico.
- Release sigue sin firma autorizada; no se publica release.
- PR #33 sigue draft; no se mergea sin autorización.
