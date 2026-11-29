# MIM LOTE 07 — Pairing Recovery (implementación)

**Fecha:** 29 de noviembre de 2026
**Rama:** `fix/lote07-pairing-recovery`
**Base:** `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e`
**Commits:** `02c60262` (clasificación QR), `fac276a9` (pairing), `904c08ec`
(CA debug) + documentación.
**Estado:** `IMPLEMENTED_TESTED_JVM`; físico **NOT_RUN**.

## Implementado

1. **Máquina de estados explícita** (`PairingFlowModels`, `SyncViewModel`):
   verificación de identidad y PoP, prioridad Home, TLS no configurado vs
   certificado no confiable, QR legacy, PIN de receptor, confirmación y terminales
   de cancelación/expiración/rechazo/error.
2. **Eliminación del PIN circular:** `startCodePairing` ya no existe; Micro
   `SERVER_CODE` no llama `/pair/start` anónimo. El receptor abre la sesión antes
   de pedir el código y confirma esa misma sesión, con deduplicación y reintento
   acotado.
3. **QR legacy:** clasificador Home/canónico/legacy/inválido; claim público
   `POST /pair/qr/{uuid}/claim`; persistencia sólo tras claim válido; `CONNECTED`
   sólo tras operación protegida.
4. **Home prioritario:** servidores con `michi_home_id` o
   `home_tls_spki_pinned` van al escáner Home existente; si TLS no está listo se
   muestra un diagnóstico, sin degradar a PIN.
5. **UX:** `PairingFlowStatusCard` con estado real, “Cancelar”/“Cerrar” y mensajes
   accionables; los bloqueos no abren diálogos de credenciales ajenos.
6. **TLS de laboratorio:** `-PmichiLabCa` sólo en debug, con X.509/hostname/SPKI
   intactos; release y F-Droid release sin el ancla.
7. **Pruebas:** 11 tests nuevos de `SyncViewModel`, 4 del clasificador, 3 Compose
   del estado y el escáner actualizado; suites JVM e instrumentado API 36 verdes.

## Evidencia

- `docs/interop/LOTE07_TEST_EVIDENCE.md`: matriz MM01–MM18, runs y SHA-256.
- `docs/interop/LOTE07_ZIMAOS_VALIDATION.md`: protocolo físico y estado real.
- `docs/interop/LOTE07_PAIRING_RECOVERY.md`: diseño y contrato.

## Porcentajes separados

| Dimensión | Avance | Base |
|---|---:|---|
| Implementación correctiva | **85%** | Flujos M1–M5 completos; falta coordinación R1.7.3 y validación física |
| Pruebas automatizadas | **85%** | 14/18 MM PASS, 4 PARTIAL (429, TLS real, Home/revocación E2E); 3930 tests verdes |
| Build / empaquetado | **100%** | 3 APK debug, firma compatible, CA lab verificada, lint PASS |
| Validación física / ZimaOS | **0%** | BLOCKED_HARDWARE: `26dfb91d` ausente |
| **Global MIM** | **95.0/100** | Conservado; LOTE 07 no se suma al denominador histórico |

## Límites

- No se declara PASS físico ni certificación ZimaOS.
- Home enrollment real, claim real y TLS desde Android quedan NOT_RUN.
- Release sin firma autorizada; no se publicó, mergeó ni hizo push.
- No se modificó Micro Server, Link, Player ni Stream.
