# MIM LOTE 06 — FINAL CORRECTIVE CLOSURE & ZIMAOS READINESS

Mandato operativo. No sustituye `STATE.md`, `BACKLOG.md`, `BASELINE.md`,
`DECISIONS.md` ni `EVIDENCE.md`. Solo `pitydah/michi-music-mobile` es escribible.

## 0. Baseline real

- Mobile: `master` = `f07e53e8e07d84e25cf63e962f837842ed6cd3c1`, Lote 05 publicado,
  CI `46203961122` 9/9. El mandato histórico cita `1e6ddac0`; el HEAD real incluye
  `98c3ff17` (fix SSE) y `f07e53e8` (evidencia).
- Micro: `f7d0923e1dcb388e8450b89a49702f81e2704c99` (R1.7.1, read-only, vendor
  Link `3dcf34a`), limpio.
- Link: `3dcf34a5f5dff6dcdf256a33769e801a04572f19` (R1.7.1, read-only), limpio;
  CI `46201544017` 6/6.
- Lote 05: 84.0/100. Global MIM: 95.0/100 (sin doble conteo).
- `REAL_NETWORK` / `PHYSICAL_ANDROID` / `ZIMAOS_PHYSICAL`: NOT_RUN hasta ejecutar
  laboratorio autorizado. La evolución upstream es convergencia, no blocker (D029).
- **Actualización al cierre:** Link avanzó a `c21692c` (R1.7.2, orden temporal
  ML-006/Unicode); Micro mantiene HEAD `f7d0923` con cambios upstream en su
  working tree. No se consumió R1.7.2. El emisor ML-006 de Mobile usa la base
  normativa R1.7.1 `3dcf34a`.

## 1. Alcance y pesos (suma 100)

| ID | Área | Peso | Done mínimo |
|---|---|---:|---|
| MIM06-01 | Caché de verificación y convergencia por endpoint | 15 | Contexto completo; evidence separada; tests por flujo `SyncViewModel` |
| MIM06-02 | Discovery productivo + presencia ML-006 | 15 | `client_presence` R1.7.1 firmado, foreground-only, vectores; tests de lifecycle |
| MIM06-03 | `HomeSessionAuthority` final | 15 | Lease revalidada contra identidad/membership/ancla/generaciones; tests concurrentes |
| MIM06-04 | AirCat strictly pinned | 10 | SPKI autorizado por lease, guard, cierre de derivados; tests de fallo |
| MIM06-05 | Michi Control intención inmutable | 10 | Snapshot de gesto y postcondiciones; sin fallback por índice; tests de carrera |
| MIM06-06 | Enrollment/biblioteca/UX/reconexión | 10 | Recorrido real sin simular servicios; estados y errores cubiertos |
| MIM06-07 | Integración Micro real / laboratorio | 20 | Solo con entorno autorizado; si no, NOT_RUN honesto |
| MIM06-08 | Docs, porcentajes y APK | 5 | Reconciliación, SHAs, informes 12–15 |

## 2. Reglas transversales

- No segunda autoridad de identidad, ni segundo discovery, ni reemplazo de Media3,
  ni reconstrucción de AirCat.
- Preservar Media3, UI9, Metadata Editor, Artist Enrichment, Michi Intelligence,
  Kitty AI, bibliotecas locales, offline, playlists y settings.
- Micro/Link/Player/Stream/Big Server: solo lectura. No modificar.
- `gradle-run` exclusivamente; nunca `./gradlew` directo.
- Sin commit/push/merge/force sin autorización explícita.
- PASS/FAIL/BLOCKED/NOT_RUN explícitos. No inflar por clases, planes o CI verde.
- Separar implementación, JVM, Android, red real, físico y distribución.

## 3. MIM06-01 — caché/convergencia

- Separar observación, identidad y entidad; conservar evidencia por endpoint/contexto:
  `scheme + host + port + network/discovery generation + server_boot_id hint +
  public_key hint`.
- `MichiVerificationCache.snapshot()` no debe reducir la evidencia a un único
  `michi_id` antes de proyectar la entidad.
- `SyncViewModel` debe mezclar observaciones originales (Whisker + mDNS) con la
  verificación correspondiente, no reutilizar un resultado de otro endpoint.
- TTL monotónico, backoff acotado, límite de concurrencia, cancelación, rechazo de
  respuestas viejas. Un boot ID nuevo no debe causar bucle. mDNS contradictorio no
  equivale a announce firmado.
- Tests por flujo productivo: Whisker+mDNS, múltiples endpoints, identidad falsa,
  IP/puerto/esquema/red/boot, respuesta tardía, fallos, 429, reconexión.

## 4. MIM06-02 — discovery + ML-006

- Conservar bootstrap 10 s, recepción continua, probe R1.7, Whisker, NSD, locks y
  lifecycle sin duplicados.
- Adoptar `schemas/client-presence.schema.json` y
  `ml006-client-presence-vectors.json` de Link `3dcf34a`.
- Datagrama firmado `client_presence`, `224.0.0.167:53318`, IPv4 TTL 2, ≤2048 B.
- Serverless Mobile: sin `host`/`port` (nunca null/0/vacío/inventado), sin servidor
  HTTP, sin `audio_receiver`, roles `mobile_player|remote_controller|sync_client`,
  `service=michi-mobile`, `device_type=mobile`, TTL 60, emisión 20–30 s,
  `presence_generation` incrementada, foreground-only.
- Firma: `michi-link-client-presence-v1\n` + JSON compacto ordenado sin `signature`,
  Ed25519 Base64URL sin padding.
- Micro debe ver `reachable=false`, `receiver_available=false`, `home_member=false`;
  nunca autoriza Home.
- Tests: vector dorado byte-exacto, schema negativos, lifecycle foreground/background,
  generación, TTL, ausencia de host/port, no receptor.

## 5. MIM06-03 — HomeSessionAuthority

- `ensureAuthenticated()` revalida client Michi ID actual, server Michi ID, Home ID,
  origen HTTPS canónico, SPKI, trust generation, session generation, vigencia
  monotónica y membership vigente.
- Identidad local regenerada/recuperada no hereda sesión.
- `activeLease`/`activeClient`/`activeAnchor`/generación/revocación/backoff bajo
  `stateLock`; auth viejo no revive sesión; varios 401 no invalidan una sesión nueva;
  single-flight; tokens solo en memoria.
- Tests: rotación/recuperación de identidad, revocación concurrente, auth tardío,
  cambio de ancla, expiración, 401 concurrentes, dos servidores mismo Home, cambio
  rápido, reinicio Micro.

## 6. MIM06-04 — AirCat

- SPKI del transporte derivado exactamente igual al autorizado por la sesión Home;
  verificar origen/esquema/identidad servidor/cliente/pin/generación/vigencia/revocación.
- No aceptar un pin solo por parámetro. Cerrar clientes si falla creación/importación.
- El transporte derivado no conserva autorización tras invalidar la autoridad.
- Revisar `pinnedAirCatSession`, `importVerifiedHomeSessionFrom`,
  `pinnedOriginalFileSource`, `authorityGuard`, `AirCatOperationCoordinator`,
  `AirCatTransferClient`, `AirCatEligibilityPolicy`, `AirCatRecoveryJournal`.
- E2E real solo en laboratorio: manifest, authorize, grant, download,
  Range/If-Range/ETag/SHA-256, resume, revocación; longitud+hash antes de promover.
  Sin música real.

## 7. MIM06-05 — Control

- Snapshot inmutable en el gesto: endpoint, server Michi ID, queue ID/item ID,
  track ID esperado, expected queue version, server boot ID, session generation,
  command ID, posición/ancla.
- Cero es versión válida; sin fallback por índice en R1.5+; sin sustituir por estado
  posterior. Cubrir jump/reorder/delete/add-next/clear/transfer/multi.
- Distinguir ACCEPTED/CONFIRMED/CONFLICT/UNKNOWN_OUTCOME/REJECTED/UNSUPPORTED;
  HTTP 200 no confirma postcondición; no reintentar mutaciones ambiguas.
- Escenarios: duplicados, cambio de cola, reorder externo, borrado, reinicio, cambio
  de sesión, dos controladores, cola degradada, reconcile, sink failure.
- MS-009 corregido upstream; Mobile interpreta sin fabricar éxito.

## 8. MIM06-06 — enrollment/biblioteca/UX

- Recorrido real por `DevicesScreen`, `DeviceDetailSheet`, `SyncViewModel`,
  `MichiLinkTrustController/Host`, `HomeEnrollmentCoordinator`,
  `HomeEnrollmentSurfacePhase`, `ConnectionManager`, `PlaybackSessionManager`,
  `AirCatExperienceHost`.
- Estados: detectar→TLS→QR→confianza→membership→pending→aprobación→auth→biblioteca→
  Control→AirCat. Paginación, track IDs, carátulas, listas, vacío y errores.
- No simular servicios, no pedir credenciales admin, no reenrollment tras reinicio
  normal, no bloquear reproducción local.

## 9. MIM06-07 — TLS real/laboratorio

- Solo entorno autorizado de Antigravity, biblioteca sintética, identidades/
  certificados/volúmenes de laboratorio. No CA privada de usuario; NSC/OkHttp por
  flavor; CA debug/test únicamente; sin trust-all, sin hostname verification off,
  sin HTTP Home.
- Escenarios: discovery real, PoP, enrollment, mutual auth, biblioteca, playback,
  queue, AirCat, reinicio, reauth, revocación.
- Emulador: multicast puede fallar; `10.0.2.2` manual no certifica discovery.
- Sin entorno → NOT_RUN, sin inventar.

## 10. MIM06-08 — Docs/porcentajes/APK

- Reconciliar los cinco persistentes: sin “working tree”, “CI pendiente” ni
  `IMPLEMENTATION_COMPLETE` con integraciones no desarrolladas.
- Separar implementación/JVM/Android/red/física/distribución. MP-001/MSTR-001 fuera
  de alcance; ML-006 obligatorio.
- APK Normal Debug, F-Droid Debug y Release solo con firma autorizada; documentar
  SHA-256, applicationId, versionCode/Name, commit, baselines, instalación y
  compatibilidad de firma. No declarar APK inexistente.
- Informes nuevos Escritorio: `12_MIM06_FINAL_CORRECTIONS.md`,
  `13_MIM06_LAB_RESULTS.md`, `14_MIM06_APK_DELIVERY.md`,
  `15_MIM06_ZIMAOS_ANDROID_ACCEPTANCE.md`. No sobrescribir informes de Antigravity.

## 11. Gates

`michi-link-client`, `core`, `data`, `player`, `aircat-transfer`, app Normal/F-Droid,
lint, Room, arquitectura, instrumentación Android, Quality Gate, regresión de
reproducción local y tests MIM06. No deshabilitar/alterar tests. CI del commit exacto
solo si se autoriza publicación.

## 12. Orden

1. Leer/reconciliar estado.
2. MIM06-01 + tests.
3. MIM06-02 + ML-006 + vectores.
4. MIM06-03.
5. MIM06-04.
6. MIM06-05.
7. MIM06-06.
8. MIM06-07 si hay entorno.
9. MIM06-08, APK, gates, informes.

Sin commit/push. Checkpoint final con archivos, tests, gates, blockers, porcentajes y
siguiente paso exacto.
