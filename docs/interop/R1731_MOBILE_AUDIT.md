# R1.7.3.1 — Mobile Interoperability Audit

**Fecha:** 30 de noviembre de 2026
**Mobile:** `a427f22f` + commits `2a4d31a9`/`26e46e2f39f3fa235b9bd766b8382361ba5ab140` (base Lote 07.1).
**Micro auditado:** `a1d04ec7a696521452f5c5069e4bc82fd43dc5bb` (R1.7.3.1, solo lectura).
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (`v1+r1.7.2+ml006-locked`, solo lectura).
**Método:** lectura del código y fixtures R1.7.3.1, diff `9c6232c..a1d04ec7`, matriz de endpoints, tests canónicos y ejecución real en lab aislado.

## 1. Hallazgos P0–P3

| ID | Prioridad | Hallazgo | Resolución 07.3.1 |
|---|---|---|---|
| R1731-P0-01 | **P0** | `PairConfirmRequestDto.pin` era nullable y el flujo `ED25519_CHALLENGE` hacía `pairStart` + `pairConfirm(pin=null)` automáticamente. Micro R1.7.3.1 exige `pin: String` y el PIN mostrado por el servidor para **todas** las estrategias. | **Corregido:** sesión primero, PIN después; `pin` no nullable; UI pide el código; confirm reutiliza la sesión. Test `R1731 Ed25519 challenge...`. |
| R1731-P1-01 | P1 | `QrClaimRequest` envía `client_device_id`; `QrClaimBody` R1.7.3.1 declara `device_name`/`device_type` opcionales y el servidor ignora el campo desconocido, registrando el default. | **Documentado, no inventado:** el servidor devuelve `device_id` autoritativo; Mobile lo persiste. No se modifica el contrato Link. |
| R1731-P1-02 | P1 | Mobile no implementa WebSocket `/api/ws`; usa SSE `/api/v1/events/sse`. Micro expone ambos. | **Documentado:** SSE es el canal vigente; `https`→`wss` no aplica a una ruta no usada. WSS real **NOT_RUN**. |
| R1731-P1-03 | P1 | Revocación Home real devuelve `INVALID_TOKEN` en la lectura protegida (no `MEMBER_REVOKED`). | **Evidenciado en lab 3.1:** la lectura falla; la reautenticación es el camino para limpiar membership. La UI no declara CONNECTED. |
| R1731-P2-01 | P2 | El helper `pairStartLegacy` conserva el body legacy (`alias/device_model/client_device_id`), incompatible con el `PairStartRequest` canónico de Micro. | **Delimitado:** sólo se usa para `PLAYER_PASSWORD/LEGACY` fuera de Micro. Micro usa QR/Home; no se toca un flujo legacy ajeno. |
| R1731-P2-02 | P2 | El diálogo PIN de ED25519 reutiliza el diálogo existente, con texto genérico de código. | Aceptable funcionalmente; no se hizo refactor visual. |
| R1731-P2-03 | P2 | Primer run instrumentado completo falló en un test visual no relacionado (`GenreDetailHeaderCropComposeTest`) por emulador inestable; en emulador reiniciado pasó. | Re-ejecutado: 208/0/26 PASS. No se ocultó el fallo. |
| R1731-P3-01 | P3 | Documentación de fases y handoff físico. | Ver docs R1731. |

## 2. Fase A — contrato

La matriz completa está en `R1731_MOBILE_CONTRACT_MATRIX.md`. Fixtures canónicos
R1.7.3.1 incorporados como tests:

- `R1731ContractFixtureTest`: server-info (Home/TLS/features), QR legacy real,
  serialización snake_case de pair/start y pair/confirm, y defaults Home
  (`version`, `roles`).
- `R1731HomeQrFixtureTest`: los 10 campos camelCase del QR Home.
- `PairingQrClassifierTest` / `QrPairingParserTest`: gramática `michi/v1`.

## 3. Fase B — discovery/identidad

- Whisker (`224.0.0.167:53318`) y mDNS (`_michi-link._tcp.local.`) son los únicos
  canales; no hay protocolo paralelo.
- IP no es identidad: convergencia por `michi_id`, evidencia por endpoint/contexto,
  `server_boot_id`, `public_key`, generación y TTL; IP change/boot/restart cubiertos
  por `MichiVerificationCache`, `LinkDiscoveryCoordinator` y tests existentes.
- Duplicados Whisker/mDNS se convergen; multi-interfaz se selecciona en el socket.
- Límite: no se hizo discovery multicast desde un dispositivo físico; emulador no
  certifica LAN.

## 4. Fase C — TLS/HTTPS/WebSocket

- No se encontró TrustManager permisivo, hostname bypass, downgrade HTTPS→HTTP ni
  CA universal en producción.
- `generateMichiLabTrust` es opt-in debug, con `debug-overrides`, PEM validado y
  contenido como input (07.1).
- `AirCatTrustedEnrollmentPolicy` exige HTTPS, SPKI, autoridad Home y vigencia.
- `EventClient` usa SSE over HTTPS; `/api/ws` no se consume. WSS real **NOT_RUN**.
- Matriz TLS JVM y Android real 3.1: PASS (ver test report).

## 5. Fase D — pairing/PIN

- Micro `pair/start` es público con challenge Ed25519 y anti-replay; siempre crea
  PIN de sesión y el PIN no viaja en la respuesta.
- Mobile crea sesión antes de pedir PIN, confirma la misma sesión, maneja 429,
  expiración, cancelación, duplicados y respuestas tardías.
- No hay PIN sintetizado, ni log/persistencia de PIN.
- `pair/confirm` usa `pin: String` obligatorio, alineado con Micro.

## 6. Fase E — Home/epochs/rollback

- Membership + lease + operación protegida se reutilizan sin re-enrollment;
  membership sin operación no publica CONNECTED.
- Revocación real 3.1: lectura protegida falla, sin resurrección.
- Persistencia atómica y recuperación tras proceso: tests existentes de
  `HomeEnrollmentCoordinator`/`HomeSessionAuthority`; no se reescribió la autoridad.
- Rollback de epoch/credenciales: `invalidateIfGeneration` y tests existentes.

## 7. Fase F — AirCat

- Rutas canónicas `/api/v1/aircat/{manifest,authorize,download,status}`;
  Micro 3.1 rechaza tokens legacy en AirCat (`403 HOME_SESSION_REQUIRED`).
- Mobile deriva el transporte del lease Home; no convierte Stream en servidor.
- Integridad, cancelación, resume y cleanup están cubiertos por tests JVM
  existentes; **no hay certificación AirCat física** en este lote.

## 8. Fase G — UI/estados

- Devices/Sync convergen en `preparePairingDetailed`; el estado muestra Home, QR
  legacy, PIN, TLS no confiable, revocación y error real.
- ED25519 ahora pide el PIN tras abrir sesión; no hay “waiting” falso.
- No se alteró el diseño ni Metadata Editor, Intelligence, Artist Enrichment,
  Music Atlas, UI7/UI8/UI9, biblioteca, playlists, Media3 o Signal Truth.

## 9. Fase H — verificación

Ver `R1731_MOBILE_TEST_REPORT.md`. Certificación física ZimaOS y teléfono
`26dfb91d` continúan **NOT_RUN / BLOCKED_HARDWARE**.

## 10. Riesgos residuales

1. `QrClaimBody`/`client_device_id` es una divergencia nominal tolerada por serde;
   si Micro endurece `deny_unknown_fields`, el claim fallará. Recomendación:
   acordar campos en Link antes de ese cambio.
2. Revocación vía `INVALID_TOKEN` requiere reautenticación para limpiar membership
   persistida; el lab no ejercitó la UI de reautenticación posterior.
3. WSS no se usa; si una función futura lo requiere, falta prueba real.
4. AirCat y Home no se certificaron en hardware físico.
