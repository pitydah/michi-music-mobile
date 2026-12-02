# MIM LOTE 07 — Pairing Recovery (implementación)

**Fecha:** 29 de noviembre de 2026
**Rama:** `fix/lote07-pairing-recovery`
**Base:** `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e`
**Commits:** `02c60262` (clasificación QR), `fac276a9` (pairing), `904c08ec`
(CA debug) + documentación.
**Estado:** `PUSHED_CI_GREEN` (código); físico **NOT_RUN**.
**CI:** run `46328202852` sobre `a5e340234a18539383e0809ccdeded7ff94a0e3e` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46328202852). PR draft: https://github.com/pitydah/michi-music-mobile/pull/33.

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


## Publicación

- Rama `fix/lote07-pairing-recovery` empujada a `origin` sin force.
- PR draft #33 contra `master`, sólo para disparar CI; **no mergeado**.
- Run `46328202852` sobre `a5e340234a18539383e0809ccdeded7ff94a0e3e`: **9/9 PASS**
  (Lint, Unit Normal, Unit F-Droid, Room, Build Normal, Build F-Droid,
  Instrumented API 36, UI7 Release Gate, Quality Gate).
- Sin cambios de código tras el run; el commit documental se valida con el mismo
  workflow al actualizar el PR.

---

## LOTE 07.1 — Corrective closure (2026-11-30)

**Base:** `b49b2b48` · **HEAD código:** `69ed438b` · **Micro:** R1.7.3 `9c6232c5…` (read-only).

- QR legacy real `michi/v1` aceptado con validación estricta; URL no confiable y claim atado al peer descubierto, identidad y PoP; Home rechaza el atajo legacy.
- Home membership existente se reutiliza antes de pedir un QR; `CONNECTED` sólo con operación protegida; revocación explícita.
- Serialización Home corregida (`purpose`, `membership.version/roles`) tras el rechazo real de Micro R1.7.3.
- `429` tipado con Retry-After; epoch de pairing/claim contra respuestas tardías.
- CA lab como input de contenido/X.509, sólo debug; release sin ancla.
- Lab real: QR claim, Home enrollment/aprobación/auth/revocación y TLS Android PASS. Físico `26dfb91d` **BLOCKED_HARDWARE**; `ZIMAOS_PHYSICAL` **NOT_RUN**.
- CI código: run `46339744461` **9/9 PASS** sobre `69ed438b496674cdab81ce80f34425d3f1379a6d`; PR #33 draft, sin merge.
