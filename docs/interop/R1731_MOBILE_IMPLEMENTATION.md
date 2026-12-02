# R1.7.3.1 — Mobile Implementation

**Fecha:** 30 de noviembre de 2026
**Base:** `a427f22f3c1f17db7a69ec4a9ff1a2945091a727` (Lote 07.1, PR #33)
**Estado:** commits `2a4d31a9` y `26e46e2f39f3fa235b9bd766b8382361ba5ab140` en `fix/lote07-pairing-recovery`; CI de código y docs se registra al cerrar.
**Micro:** R1.7.3.1 `a1d04ec7...`; **Link:** `c21692c8...`.

## 1. Corrección P0: PIN en Ed25519

Micro R1.7.3.1:

```text
POST /api/v1/pair/start  -> session_id + attempts_remaining (PIN nunca en la respuesta)
POST /api/v1/pair/confirm -> {session_id, pin: String, michi_id, public_key}
```

Mobile anterior hacía `pairStart` y `pairConfirm` con `pin=null` para
`ED25519_CHALLENGE`, y la UI confirmaba sin pedir código. Eso no puede funcionar
contra el contrato real.

Cambios:

- `PairConfirmRequestDto.pin` pasa de `String?` a `String` (Micro lo exige).
- `beginChallengePairing(peer)` abre la sesión Ed25519 y deja el flujo en
  `WAITING_FOR_PIN`; no confirma automáticamente.
- `confirmCanonicalSession` exige `pin: String` y confirma exactamente la sesión
  iniciada, con single-flight y fencing de epoch.
- `confirmPairing(ED25519)` ahora confirma la sesión existente; no crea otra.
- DevicesScreen y SyncScreen enrutan ED25519 al diálogo PIN real.
- Se conserva `RECEIVER_BUTTON` con la misma máquina de sesión.
- No se sintetiza PIN, no se registra, no se persiste.

Archivos:

- `michi-link-client/.../dto/PairStartDto.kt`
- `app/.../sync/SyncViewModel.kt`
- `app/.../ui/screens/DevicesScreen.kt`
- `app/.../ui/screens/SyncScreen.kt`
- `michi-link-client/src/test/.../LinkClientTest.kt`
- `app/src/test/.../SyncViewModelTest.kt`

## 2. Fixtures canónicos R1.7.3.1

Se incorporaron como tests, no como protocolo nuevo:

- `michi-link-client/.../R1731ContractFixtureTest.kt`: server-info real, QR legacy
  real, serialización de pair/start y pair/confirm, defaults de membership Home.
- `aircat-transfer/.../R1731HomeQrFixtureTest.kt`: los 10 campos camelCase del QR
  Home y rechazo de nonce/PIN inválidos.
- `M71LabMicroTest`: commit esperado configurable para verificar R1.7.3 o 3.1.
- `M71LabTlsInstrumentedTest`: commit esperado opcional para TLS Android 3.1.

## 3. Compatibilidad preservada

No se revirtió ninguna corrección 07/07.1:

- QR legacy `michi/v1` estricto y URL no confiable.
- Home-first, membership/lease reuse, operación protegida, revocación.
- CA incremental debug-only.
- 429 + Retry-After.
- Serialización `purpose`, `membership.version`, `roles`.
- Epoch y cancelación de pairing/claim.

No se modificó Micro, Link, Player ni Stream. No se cambió el contrato Link.

## 4. Matriz de estrategia

| Servidor | Acción |
|---|---|
| Home-capable + TLS | Home QR si no hay membership; reutiliza sesión existente; nunca PIN automático |
| Home-capable sin TLS | Diagnóstico TLS; bloqueado |
| Micro sin Home, legacy autorizado | QR legacy; claim público; nunca PIN |
| Receptor | `pairStart` challenge → PIN → confirm misma sesión |
| Ed25519 challenge no-Home | `pairStart` challenge → PIN visible → confirm misma sesión |
| Stream preprovisionado | Guía; sin botón pairing |

## 5. Límites

- CI del código: run `46522797740` 9/9 PASS; el HEAD documental se valida al publicar.
- No se ejecutó upgrade del ZimaOS físico; el lab fue un contenedor R1.7.3.1.
- El teléfono `26dfb91d` no está disponible.
- La revocación real se verificó por REST; la UI de reautenticación posterior a
  `INVALID_TOKEN` no se ejerció en dispositivo.
