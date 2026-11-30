# LOTE 07 — Pairing Recovery (Mobile)

**Fecha:** 29 de noviembre de 2026
**Rama:** `fix/lote07-pairing-recovery`
**Base:** `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e` (LOTE 06 publicado)
**Implementación:** `fac276a9` · **Build debug-only CA:** `904c08ec`
**Estado:** `PUSHED_CI_GREEN` (código); `ZIMAOS_PHYSICAL` = **NOT_RUN**.
**CI:** run `46328202852` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46328202852). **PR draft:** https://github.com/pitydah/michi-music-mobile/pull/33 (sin merge).

## 1. Defecto reproducido

El servidor físico ZimaOS ejecuta Micro R1.7.2 (`1.0.0-rc.4`,
`be9785cac5d1a464a9405d18d8516dc5f264e94a`). Su `/api/v1/server/info` anuncia
`auth.strategy=SERVER_CODE`, `michi_home_id` no vacío, `home_tls_spki_pinned` y
`endpoint_identity_proof_v1`. En R1.7.2 `GET /api/v1/pair/start` y `GET /pair/qr`
son **admin-only** (401 anónimo); sólo `POST /api/v1/pair/qr/{uuid}/claim` es público.

Mobile intentaba dos cosas incompatibles con ese contrato:

1. `preparePairing` podía declarar `CONNECTED` con un token guardado y el
   `/server/info` público, sin una operación protegida.
2. `startCodePairing` llamaba `pairStart` con el PIN ya introducido y después
   `pairConfirm` con el mismo PIN: una sesión circular que además exigía una
   credencial administrativa inexistente.
3. `DevicesScreen` y `SyncScreen` abrían un diálogo PIN para `SERVER_CODE`.
4. El QR legacy de Micro es un UUID crudo (`legacy_server_code_v1`), que
   `QrPairingParser` rechazaba por no ser `michi://pair`.

Ningún cambio de este lote introduce credenciales admin en Mobile.

## 2. Flujo implementado

### 2.1 Preparación explícita (M1/M2)

`PairingFlowModels.kt` define fases observables (`VERIFYING_IDENTITY`,
`WAITING_FOR_LEGACY_QR`, `WAITING_FOR_HOME_QR`, `WAITING_FOR_PIN`,
`STARTING_PAIRING`, `CONFIRMING_PAIRING`, `PAIRED`, `AUTHENTICATED`, `REJECTED`,
`EXPIRED`, `CANCELLED`, `ERROR`) y la acción exacta que debe ofrecer la UI
(`LEGACY_ADMIN_QR`, `HOME_ENROLLMENT_QR`, `SERVER_PIN`, `RECEIVER_BUTTON`,
`BLOCKED_TLS_UNTRUSTED`, etc.).

`SyncViewModel.preparePairingDetailed` ahora:

- verifica la identidad Ed25519 del servidor y, si anuncia
  `endpoint_identity_proof_v1`, exige la prueba de posesión;
- prioriza Home cuando `michi_home_id` no está vacío,
  `home_tls_spki_pinned` está presente o la estrategia es `HOME_MEMBERSHIP`;
- distingue TLS no configurado (`BLOCKED_TLS_NOT_CONFIGURED`) de certificado no
  confiable (`BLOCKED_TLS_UNTRUSTED`, derivado de un fallo TLS real);
- sólo marca `CONNECTED` tras una operación protegida (`/playback/state`), nunca
  con `/server/info`;
- para `SERVER_CODE` de Micro devuelve `LEGACY_ADMIN_QR`, sin llamar `pairStart`.

`startCodePairing` se eliminó. El PIN ya no se envía a `/pair/start`.

### 2.2 Sesión de receptor (M1)

`beginReceiverPairing` abre la sesión con prueba de challenge **antes** de pedir el
código; `confirmReceiverPairing` confirma exactamente esa sesión. Un flag de inicio
y otro de confirmación serializan taps duplicados; la sesión se consume al
confirmar, se conserva ante un código incorrecto para usar los intentos restantes
y se descarta al expirar. Un 401 se traduce a “código rechazado”; 410/404 y
`PAIRING_EXPIRED` a `EXPIRED`; 429 a un mensaje de espera.

### 2.3 QR legacy y Home (M2/M3)

`PairingQrClassifier` distingue, sin otorgar confianza:

| Payload | Forma | Destino |
|---|---|---|
| Home | JSON `michi.aircat.home.enrollment.v1` | enrollment Home existente |
| Canónico | `michi://pair?...` | `QrPairingParser` estricto |
| Legacy | UUID crudo o JSON `legacy_server_code_v1` con UUID | claim público |
| Inválido | cualquier otra cosa | rechazo con mensaje |

`claimLegacyServerQr` verifica `/server/info` + identidad antes del claim, vuelve a
comprobar que el servidor no se volvió Home, llama
`POST /api/v1/pair/qr/{uuid}/claim`, persiste el token **sólo** después de un claim
válido y sólo declara `CONNECTED` si una lectura protegida funciona; en caso
contrario queda `PAIRED`. El UUID no se combina con PIN ni con `pairStart`.

`DevicesScreen` y `SyncScreen` enrutan `SERVER_CODE` al escáner QR, Home al escáner
administrativo Home (o a un diagnóstico TLS específico), y ya no muestran el
diálogo PIN para Micro. Un `PairingFlowStatusCard` muestra el estado real con
“Cancelar” o “Cerrar”, sin placebos.

### 2.4 TLS de laboratorio (M4)

`app/build.gradle.kts` acepta `-PmichiLabCa=/ruta/ca.crt`. Sólo el source set
**debug** recibe `res/raw/michi_lab_ca.pem` y un `network_security_config.xml` con
`debug-overrides` que suma la CA al sistema. La validación X.509, hostname/SAN y el
pin SPKI siguen activos; no hay `TrustManager` permisivo ni `HostnameVerifier`
desactivado. Sin la propiedad, la tarea borra el ancla generada (la propiedad es un
`input`, no sólo un `output`). Release Normal/F-Droid no incluye ni el archivo ni
la configuración.

## 3. Contrato y seguridad

- R1.7.2 respetado: `pair/start` y `pair/qr` admin-only; Mobile no pide ni guarda
  credenciales admin.
- El claim legacy usa el endpoint público canónico; no se inventó payload.
- Home nunca degrada a `SERVER_CODE`/PIN.
- `CONNECTED` exige operación protegida; un token + `/server/info` no alcanza.
- El PIN/código no se registra ni se persiste; tampoco los tokens en logs.
- El QR legacy se clasifica antes de cualquier llamada de red.
- El CA de laboratorio es público y sólo entra en debug; no se commitea.

## 4. Preservación

No se tocaron Metadata Editor, Artist Enrichment, Michi Intelligence, Music Atlas,
UI7/UI8/UI9, Kitty AI, biblioteca, reproducción local ni playlists. Los cambios se
limitan a pairing/QR/TLS debug y a su UI.

## 5. Publicación

La rama se empujó a `origin` sin force. El PR draft #33 contra `master` existe sólo
para disparar CI, porque el workflow no corre en push a ramas de trabajo. El run
`46328202852` sobre `a5e34023` quedó **9/9 PASS**; no se mergeó ni se usó admin
bypass. El commit documental posterior se valida con el mismo workflow.

## 6. Límites honestos

- La instalación y re-prueba física en `25010PN30G` (`26dfb91d`) no se ejecutó:
  el dispositivo no estaba en `adb devices` al cerrar el lote. Estado:
  `BLOCKED_HARDWARE`, no PASS.
- El enrollment Home real, el claim QR real y la cadena TLS desde Android quedan
  `NOT_RUN`.
- La coordinación con Micro R1.7.3 (M7) sigue pendiente.
- La rama está publicada y el PR draft abierto; no se mergeó ni se publicó release.
