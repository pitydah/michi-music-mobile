# MIM04-11 — Laboratorio de interoperabilidad real (LOTE 04)

**Fecha:** 2026-11-28
**Regla:** `UNIT_JVM` y `CONTRACT_FIXTURE` no son certificación Android/red/física. Un escenario sin servidor/red/hardware se reporta **NOT_RUN**, nunca PASS.

## Niveles de evidencia

| Nivel | Qué prueba | Estado LOTE 04 |
|---|---|---|
| `UNIT_JVM` | Lógica pura, DTOs, firmas, convergencia, autoridades | **PASS** (ver EVIDENCE) |
| `CONTRACT_FIXTURE` | Vectores R1.5 y schemas del pin `ea76ee0e` | **PASS** (JVM) |
| `ANDROID_EMULATOR` | `NsdManager`, multicast lock, Compose/estados en API 36 | **PASS local** — 232 tests, 0 fallos, 25 skipped (API 36) |
| `REAL_NETWORK` | UDP multicast/mDNS/TCP/HTTPS en LAN real | **NOT_RUN** (sin servidor autorizado vivo) |
| `PHYSICAL_ANDROID` | Teléfono físico en LAN/ZimaOS | **NOT_RUN** |
| `ZIMAOS_PHYSICAL` | Contenedor ZimaOS con `network_mode: host` | **NOT_RUN** |

## Matriz A–O

| ID | Escenario | Evidencia mínima | Estado |
|---|---|---|---|
| A | Arrancar Micro → announce automático sin QR/token/IP manual | `michi_interop_lab_probe.py` + captura de log | NOT_RUN |
| B | Mobile muestra **una** card Micro por `michi_id` | UI + snapshot de convergencia | NOT_RUN |
| C | Sólo mDNS → card `Detectado/Verificando`, sin roles ni AirCat | TXT + `/server/info` | NOT_RUN |
| D | Announce firmado válido; firma/replay/host incoherente rechazado | paquete real + log | NOT_RUN |
| E | Cambio de IP/puerto mantiene la misma identidad y una card | dos announces + UI | NOT_RUN |
| F | QR administrativo Home fija `home_id`, origen y SPKI | QR + trust store | NOT_RUN |
| G | Home auth challenge/session, token sólo HTTPS | headers reales | NOT_RUN |
| H | Control play/pause/resume/stop/next/prev/seek/repeat/shuffle | `/playback/control` + state | NOT_RUN |
| I | Jump por `queue_item_id`, add-next y precondiciones 409 | queue real | NOT_RUN |
| J | AirCat manifest → authorize → grant → download Range → SHA-256 → library | archivo real + hash | NOT_RUN |
| K | Reinicio Micro → re-detección, sin re-pair si la identidad es válida | logs + UI | NOT_RUN |
| L | Revocación/expiración durante transferencia | 403 + estado terminal | NOT_RUN |
| M | Pérdida Wi-Fi / cambio de red / NSD restart | `ConnectivityManager` + UI | NOT_RUN |
| N | Rotación de transporte Home → SSE viejo cerrado, sin eventos tardíos | EventClient + logs | NOT_RUN |
| O | Dos servidores del mismo Home → leases separados por origen/SPKI | dos anchors + headers | NOT_RUN |

## Medición de detección (objetivo, no garantía)

Objetivo de producto: **<10 s en LAN normal** con bootstrap `0/2/5 s` del productor. No es un SLA: AP isolation, Docker bridge, ahorro de energía y multicast bloqueado pueden impedirlo. El probe calcula `p50/p95` desde el inicio de la ventana hasta el primer announce válido por `michi_id`; los paquetes loopback se excluyen y no cuentan como evidencia LAN.

```bash
python3 scripts/michi_interop_lab_probe.py --seconds 30
```

Resultado de este lote: **NOT_RUN** (sin servidor/red autorizada). No se inventa `p50/p95`.

## Protocolo mínimo para promover a PASS

1. Micro R1.5 (`e0c552a`) en `network_mode: host` o `MICHI_ADVERTISE_HOST` con IP LAN real.
2. Ejecutar A, B, E, K y el probe; guardar JSON crudo y `p50/p95`.
3. Con teléfono físico y QR administrativo: F, G, H, I, J, L.
4. Para TLS real: certificado válido + SPKI del QR; nunca `trust-all`.
5. Añadir captura de `adb logcat` y del estado UI; no certificar con mocks.
