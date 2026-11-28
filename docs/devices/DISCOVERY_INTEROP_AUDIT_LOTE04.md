# MIM04-01 — Auditoría real discovery → Michi Devices (LOTE 04)

**Fecha:** 2026-11-28
**Baselines leídos:** Mobile `31fd1477`; Micro `e0c552a` (PR #26, R1.5, pin Link `ea76ee0e`); Link `ea76ee0e` (R1.5). Solo Mobile es escribible.

## 1. Camino real auditado

| Capa | Archivo / hecho |
|---|---|
| Multicast | `LinkDiscovery.kt` une `224.0.0.167:53318`, buffer 8 KiB, timeout 1 s, TTL de peer 90 s, ventana de UI 35 s. |
| Firma | `LinkSignedAnnounceSecurity.kt`: grupo Ed25519+BLAKE3 todo-o-nada, firma canónica, `timestamp_ms ±90 s`, nonce `(michi_id,nonce)`, coherencia host/fuente, roles por servicio. |
| Coordinador | `LinkDiscoveryCoordinator.kt`: ventana no reentrante, teardown en scope propio, `stop(preserveResults)`. |
| Roster | `LinkDeviceRosterProjector.kt`: `PairedDevice` + peers; dedup por `michiId`; un peer sólo es `DISCOVERED_IDENTITY` si la identidad está verificada. |
| Estado | `DeviceAccessState` separa availability / identity / Home / authenticated / capabilities / authorization. |
| UI | `SyncViewModel` combina peers + conexiones; `DevicesScreen`/`DeviceDetailSheet` muestran confianza, conexión y (desde LOTE 04) fase honesta. |
| Transporte | `ConnectionManager` usa `LinkClient` HTTP/HTTPS y valida identidad fijada en registry. Home/AirCat usan `HomeSessionAuthority` + `pinnedAirCatSession`. |
| Manifest | `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_WIFI_MULTICAST_STATE`; no había NSD ni `ConnectivityManager` de recuperación. |

## 2. Contrato del productor (Micro R1.5)

- **Whisker UDP**: grupo `224.0.0.167`, puerto `53318`; `crates/michi-connect/src/lib.rs` fija `set_multicast_ttl_v4(2)`, loopback multicast `true`, bootstrap `0/2/5 s` y steady `30 s ±2 s` (R1.6 announcer ya presente en R1.5). El `host`/`port` anunciados son el **API HTTP**, no el listener TLS.
- **Announce firmado**: `device_id = michi_id` (43 chars), `name`, `service`, `roles`, `api_version`, `host`, `port`, `features` booleanos, `michi_id`, `public_key`, `signature`, `timestamp_ms`, `nonce`, `michi_home_id` opcional; `membership_fingerprint` no se emite.
- **mDNS**: `_michi-link._tcp.local.`; instancia `Michi Micro Server (<8 chars>)`; host `<host>.local.`; **puerto = puerto HTTP**; TXT `identity_scheme`, `michi_id`, `public_key`, `api_version`, `service`, `version`, `michi_home_id` opcional.
- **server/info**: `server_id`, `server_boot_id`, `michi_id`, `public_key`, `identity_scheme`, `michi_home_id`, `roles`, `features`, `tls_ready`, `tls_port`, `discovery` (whisker/mdns). Es la fuente de verdad de identidad y capacidades.

## 3. Divergencias y decisiones

| ID | Severidad | Hallazgo | Decisión Mobile |
|---|---:|---|---|
| MS-006 | P2 documental | `michi-link/docs/DISCOVERY.md` describe TXT mínimos con `auth_strategy` y dice que mDNS no lleva material de identidad; `MICHI_INTEROP_CONTRACT.md` exige `michi_id`+`michi_home_id`, y el productor además publica `public_key`/`identity_scheme`. | mDNS se trata como **localizador provisional**; `michi_id` agrupa, `public_key` sólo se usa como comprobación de coherencia si está presente. Ticket MS-006 para alinear la prosa de Link. |
| MS-007 | P2 | El schema describe `device_id` como identificador estable separado, pero Micro lo iguala a `michi_id`. | La identidad canónica es `michi_id`; `device_id` nunca se usa como UUID de servidor ni para deduplicar si hay `michi_id`. |
| ML-005 | P2 | La doc mDNS de Link no menciona `public_key`/`identity_scheme` que el productor sí emite; tampoco el `tls_port`. | No se infiere TLS/Home desde mDNS; `pinnedBaseUrl`/SPKI sólo vienen del QR administrativo Home. Ticket ML-005. |
| MS-008 | P2 operacional | En Docker bridge, mDNS/Whisker pueden anunciar la IP del contenedor; `enable_addr_auto()` no corrige `network_mode: bridge`. | El móvil muestra el peer como provisional y exige `server/info` en la IP anunciada; si falla, permanece `Detectado`/`No disponible`, nunca `Disponible`. Runbook exige `network_mode: host` o `MICHI_ADVERTISE_HOST`. Ticket MS-008 para el runbook de despliegue. |
| Android-NSD | P3 plataforma | `NsdManager.resolveService` y `NsdServiceInfo.host` están deprecados en API 34+; no hay cancelación granular de resolución. | Resolución serializada en una cola, `generation` para descartar callbacks tras `stop`, y `ConnectivityManager` para reiniciar en cambio de red. No se presenta como API no deprecada. |

## 4. Riesgos cerrados en LOTE 04

1. Un announce firmado sólo prueba identidad, no Home ni capacidades: el roster sigue sin asignar roles/features hasta `SERVER_VERIFIED`.
2. Un TXT mDNS con `michi_id` pero sin `public_key` ya no se marca como mismatch: queda `MDNS_HINT` provisional.
3. Un peer mDNS y un announce Whisker del mismo `michi_id` convergen en **una** entidad con dos endpoints; nombre/IP/puerto nunca son clave.
4. La UI distingue `Buscando/Detectado/Verificando/Disponible/No vinculado/Pendiente/Miembro/Autenticando/Conectado/Reconectando/Offline/Revocado/Identidad cambiada/TLS/Protocolo`.
5. Los detalles técnicos se ocultan hasta que la identidad/capacidades estén verificadas o el dispositivo esté vinculado.

## 5. Límites de esta auditoría

- No se ejecutó multicast/mDNS real en LAN ni ZimaOS; el código JVM sí se prueba con vectores y fixtures.
- `NsdManager` no existe en JVM: la decodificación TXT y la convergencia son puras y testeables; el ciclo NSD se valida por compilación/instrumentación.
- El productor no se modificó.

## 6. R1.6 externo (post-auditoría)

Antigravity publicó R1.6 durante este lote: Link `710cc17` añade `mdns-txt-record.schema.json` con `device_type`, `roles`, `server_boot_id`, `tls_ready`, `tls_port`, `capabilities` y prohíbe claves secretas; Micro `db7a2b6` fija ese pin (y `6607bb4` sólo añade registro WebUI) y publica `discovery-diagnostics.schema.json` + probe CLI. Los tickets MS-006, MS-007 y ML-005 quedan **RESUELTOS upstream**; MS-008 (Docker) tiene runbook R1.6. Mobile ya lee esos campos como hints provisionales, rechaza TXT con secretos y sigue sin usar `tls_port` como autoridad Home.
