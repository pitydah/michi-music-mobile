# MIM LOTE 07 — Killcritic Physical Interoperability & Pairing Recovery

**Estado:** M0 completado; M1–M6 en ejecución.
**Rama:** `fix/lote07-pairing-recovery`
**HEAD base:** `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e` (Lote 06 publicado)
**Árbol:** limpio al crear la rama; sin commits ni push de Lote 07.

## Mandato del operador

Se requiere código real, compilación, pruebas y APK instalable. No detenerse en un plan.
Preservar Metadata Editor, Artist Enrichment, Michi Intelligence, Music Atlas, UI7/UI8/UI9,
Kitty AI, biblioteca, reproducción local y playlists. Solo Mobile es escribible.
Micro Server, Link, Player y Stream son de solo lectura. Sin git destructivo, sin push/merge
de cambios incompletos, sin una segunda autoridad criptográfica ni protocolos inventados.

## Contexto físico

- Michi Micro Server R1.7.2, versión `1.0.0-rc.4`, commit `be9785cac5d1a464a9405d18d8516dc5f264e94a`.
- Michi Link `c21692c8a47e6d141df8d3a26fed619a1cc531ff`, contrato `v1+r1.7.2+ml006-locked`.
- Mobile de referencia: `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e`.
- ZimaOS `192.168.31.69`; HTTP 19090; HTTPS 19443; Whisker `224.0.0.167:53318`;
  mDNS `_michi-link._tcp.local.`.
- Resultados físicos: auto-discovery PASS, listener HTTPS PASS, cadena TLS con curl PASS,
  persistencia de identidad Micro PASS; pairing PIN FAIL; pairing QR FAIL.

## Evidencia real de Micro (solo lectura)

`/api/v1/server/info` responde 200 por HTTP y HTTPS. Campos relevantes:
`service=michi-micro-server`, `server_id=73b64c64-34f9-4d4f-8998-92ddbca43a17`,
`server_boot_id=5d9e1050-f8aa-471f-9bda-8129a1c8183f`, `device_type=server`,
`ready=true`, `tls_ready=true`, `tls_port=19443`, `version=1.0.0-rc.4`,
`deployment_platform=zimaos`, `commit=be9785c...`, `identity_scheme=ed25519-blake3-v1`,
`michi_id=FmGWJIXvU8JDHAZSC7G4Nv8h6If_4EmcyLR5IWK_B8M`,
`public_key=vQ2WodhdkqbZ5eMUUrHDIuI7hpfKbSEojXGG0If04ZA`,
`michi_home_id=480pF7XZH_9vDXIYq3wWgIefqA5E2SaqCU48xJy5bwE`,
roles `music_server/library_host/playback_host`; features incluyen
`home_tls_spki_pinned`, `aircat_manifest_v1`, `aircat_authorize_v1`,
`aircat_original_download_v1`, `endpoint_identity_proof_v1`; auth `SERVER_CODE`,
`token_refresh=true`.

- `GET /api/v1/pair/start` anónimo devuelve **401**. `crates/michi-api/src/auth.rs`
  `is_admin_route()` incluye `/pair/start` y `/pair/qr`: requieren sesión admin.
  **pairStart es admin-only en R1.7.2**. No introducir credenciales admin en Mobile.
  Servidores Home-capable deben rutar a Home; el flujo legacy SERVER_CODE usa QR
  generado por admin o un token existente.
- `GET /pair/qr` devuelve 401 (admin-only). `qr_start_handler` devuelve
  `qr_code` UUID, `qr_protocol=legacy_server_code_v1`, `expires_at`, `server_url`,
  `svg_url`. `GET /pair/qr/{uuid}/svg` y `POST /pair/qr/{uuid}/claim` son públicos;
  claim crea LinkDevice y devuelve device token. El payload legacy es un UUID crudo,
  incompatible con `QrPairingParser`.
- `/home/enrollment/challenge` por HTTP devuelve **403 TLS_REQUIRED**; por HTTPS
  responde 405 a GET (se espera POST). `/aircat/enrollment-qr` por HTTP 403; por
  HTTPS genera `michi.aircat.home.enrollment.v1` con home_id, authority_michi_id,
  authority_public_key_base64_url, source_michi_id, pinned_base_url,
  tls_spki_sha256, nonce, issued_at_millis, expires_at_millis (+10 min), admin+TLS.
- CA de laboratorio: `~/MICHI-R172-TLS/ca.crt`, CN `Michi Lab Root CA`, válida
  2026-11-29 a 2027-11-29. HTTPS `/server/info` funciona con `--cacert`.
- `/api/v1/discovery/status` es público 200; eth0 `192.168.31.69`,
  `advertised_addresses=[192.168.31.69]`, bridge false, zimaos; loopback excluido.

## Hallazgos de código

- `SyncViewModel.preparePairing` (613–687): detiene discovery, crea
  `LinkClient("http://${peer.ip}:${peer.port}")`, consulta `/server/info`, resuelve
  estrategia, pone `PAIRING_REQUIRED` y llama al callback; **no** llama pairStart.
  Si existe token y `getServerInfo().isSuccess`, puede marcar `CONNECTED` sin una
  operación protegida (candidato MM17).
- `confirmPairing` (695–736): HOME devuelve `LINK_HOME_AUTH_NOT_IMPLEMENTED`;
  SERVER_CODE llama `startCodePairing`; ED25519/RECEIVER_BUTTON usan
  `startCanonicalChallengePairing` (810–895), que sí inicia sesión antes del confirm.
- `startCodePairing` (898–983): llama `pairStart` con el PIN ya introducido y luego
  `pairConfirm` con el mismo PIN; defecto circular.
- `DevicesScreen` (~292 y ~984) abre el diálogo PIN para SERVER_CODE sin sesión;
  `SyncScreen` (~337 y ~473) replica el flujo. HOME solo muestra un aviso.
- `QrPairingParser` solo acepta `michi://pair` v1 con `server_michi_id`,
  `server_public_key`, `session_id`, `endpoint`, `expires_at`.
- `QrPairingDto`: `pairQr` es admin-only; `claimQr` es público.
- `ServerInfoDto` expone `michiHomeId`, `auth`, `effectiveAuthStrategy`;
  `PairingStrategy` = PLAYER_PASSWORD, SERVER_CODE, ED25519_CHALLENGE,
  RECEIVER_BUTTON, HOME_MEMBERSHIP, LEGACY.

## Fases

### M0 — Protección del trabajo
Inspeccionar HEAD/ramas/worktrees/status; proteger trabajo no comprometido; crear rama
correctiva desde el baseline correcto; comprobar fixes parciales; suite de regresión
inicial. Sin `reset --hard`, clean destructivo ni force push. **Hecho:** rama
`fix/lote07-pairing-recovery` desde `55ab42bc`, árbol limpio.

### M1 — PIN circular
Implementar una máquina de estados explícita SERVER_CODE:
`DISCOVERED → VERIFYING_IDENTITY → STARTING_PAIRING → WAITING_FOR_PIN →
CONFIRMING_PAIRING → AUTHENTICATED`, más terminales de cancelación, expiración,
error y rechazo. `pairStart` antes de pedir PIN solo donde el contrato lo permita;
validar identidad criptográfica del servidor; reutilizar la sesión exacta devuelta
para `pairConfirm`; no crear otra sesión al introducir el PIN; evitar solicitudes
duplicadas por recomposición o taps; manejar expiración, cancelación, reintentos y
límite de intentos; no persistir PIN ni sesiones expiradas; no registrar PIN/tokens;
no declarar CONNECTED desde un endpoint público; sin fallback que degrade seguridad.
En R1.7.2 `pairStart` es admin-only: respetarlo y no introducir credenciales admin.

### M2 — Prioridad Home
Auditar `HomeEnrollmentCoordinator`, `HomeEnrollmentService`,
`HomeEnrollmentProjection`, `AirCatHomeEnrollmentStore`,
`AirCatTrustedEnrollmentPolicy`, `LinkAuthStrategyGate` y la integración Home de
DevicesScreen. Reutilizar los mecanismos existentes; el botón Vincular debe rutar
según capacidades reales. Si Home está disponible: explicar autorización admin,
abrir el escáner QR Home, mostrar servidor/identidad/fingerprint/solicitud, manejar
aprobación/rechazo/expiración/recuperación y autenticar con el contrato Home actual.
Nunca presentar SERVER_CODE como sustituto Home. Si TLS no está configurado, mostrar
diagnóstico específico y no llevar a una operación imposible.

### M3 — Compatibilidad QR
Distinguir: (A) Home admin QR `michi.aircat.home.enrollment.v1`; (B) Michi Link
canónico `michi://pair`; (C) SERVER_CODE legacy / UUID crudo `legacy_server_code_v1`
solo si está autorizado. Validar tipo/versión, identidad del emisor, clave pública,
endpoint, SPKI, validez, prueba criptográfica y correspondencia sesión-dispositivo.
Rechazar QR incompatible con mensaje claro; sin transformaciones improvisadas ni
fallback inseguro.

### M4 — TLS de laboratorio
CA privada `~/MICHI-R172-TLS/ca.crt`, endpoint `https://192.168.31.69:19443`.
Añadir confianza **solo debug** para esa CA, preservando validación X.509,
hostname/SAN y pinning SPKI. El discovery HTTP se mantiene; ninguna operación Home
sobre HTTP; sin TrustManager permisivo, sin desactivar HostnameVerifier, sin trust-all,
sin CA/llaves privadas en release/F-Droid release/GitHub. Config local excluida del
repo; verificar que todos los clientes Home HTTPS usan la confianza prevista.

### M5 — UX de pairing
Integrar con Aero/Michi. Estados visibles: servidor descubierto, verificando identidad,
pairing disponible, HTTPS no configurado, certificado no confiable, esperando PIN,
esperando aprobación admin, QR expirado, pairing rechazado, vinculado/autenticado.
Errores accionables, sin excepciones crudas, flujo coherente desde Michi Devices.

### M6 — Pruebas MM01–MM18
MM01 pairStart antes del PIN; MM02 pairConfirm reutiliza la sesión; MM03 introducir
PIN no crea sesión nueva; MM04 taps duplicados no crean sesiones concurrentes;
MM05 expiración/cancelación; MM06 PIN incorrecto/rate limit; MM07 detección y proceso
del QR Home; MM08 rechazo de QR incompatible; MM09 certificado no confiable;
MM10 SPKI incorrecto; MM11 TLS válido con CA debug; MM12 Home pending y luego
approved; MM13 autenticación Home real; MM14 revocación; MM15 recuperación tras
reinicio de Mobile; MM16 regresión de auto-discovery; MM17 no CONNECTED sin
autenticación; MM18 sin CA de laboratorio en artefactos release. Ejecutar JVM,
unitarias, integración, Compose e instrumentadas donde existan; no sustituir pruebas
reales por mocks que oculten el defecto.

### M7 — Interoperabilidad real
Coordinar con Micro R1.7.3; usar el servidor físico de forma no destructiva si está
accesible; si no, preparar laboratorio Micro reproducible y marcar las pruebas físicas
como pendientes. Nunca simular evidencia ni declarar PASS físico sin ejecución.

## Entregables

- Código correctivo.
- Commits pequeños y trazables (solo si el operador autoriza publicar; por defecto
  quedan en la rama local).
- Pruebas automatizadas.
- APK Normal Debug y F-Droid Debug si aplica.
- `docs/interop/LOTE07_PAIRING_RECOVERY.md`,
  `docs/interop/LOTE07_TEST_EVIDENCE.md`,
  `docs/interop/LOTE07_ZIMAOS_VALIDATION.md`.
- SHA-256 de artefactos.
- Verificar compatibilidad de firma debug con el APK instalado; nunca recomendar
  desinstalar/perder datos como primera solución.

## Criterios de cierre

No detenerse tras el diagnóstico; iterar compilación/pruebas/regresiones hasta agotar
lo alcanzable localmente. Reportar porcentajes separados: implementación correctiva,
pruebas automatizadas, build/empaquetado, validación física y progreso global.
Implementación local 100% ≠ interoperabilidad física 100%. Mantener PASS/FAIL/BLOCKED/
NOT RUN distintos. No modificar el contrato Link sin necesidad probada y coordinación.
No abrir otro mega sprint. No publicar/mergear cambios incompletos.

## Estado actual

- Rama correctiva creada; sin ediciones todavía.
- Siguiente: inspeccionar el flujo Home/trust de DevicesScreen y la configuración de
  network security; implementar M1–M6, pruebas MM01–MM18, documentación y APK.
- No hay push/merge.
