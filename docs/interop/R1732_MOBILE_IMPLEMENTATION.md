# R1.7.3.2 — Mobile Implementation

**Fecha:** 30 de noviembre de 2026
**Base:** `97a327d6` (docs 07.3.1) / código `26e46e2f`.
**Micro definitivo:** `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920`.
**Estado:** commits `62a4e6d0`, `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` y docs `26355cfb1f0fcf21b0e802233bed1a56b086f968` en `fix/lote07-pairing-recovery`; CI código run [46544195795](https://github.com/pitydah/michi-music-mobile/actions/runs/46544195795) y docs run [46548541776](https://github.com/pitydah/michi-music-mobile/actions/runs/46548541776), ambos 9/9 PASS (intento 2).

## 1. Cambio de convergencia

El único cambio de producción nuevo de 07.3.2 es el tratamiento explícito del
anti-rollback de membership introducido por el Micro final:

- `HomeSessionPhase.MEMBERSHIP_STALE`.
- `HomeSessionAuthority` mapea `MEMBERSHIP_STALE` a ese estado, limpia el
  certificado/pending local y no publica lease. No lo etiqueta como revocado.
- `MEMBERSHIP_STORE_UNAVAILABLE` se trata como BACKOFF temporal, no como
  revocación.
- `HomeEnrollmentSurfacePhase.STALE` + `DeviceUiModels`/AirCat status muestran
  “membresía desactualizada; reenrolá” sin falso CONNECTED.
- Re-enrollment queda disponible sólo vía QR administrativo; el certificado
  viejo no puede reintentarse.

Esto evita que un certificado con `serial` menor al del servidor quede en un
bucle de auth o se reutilice tras reinicio/rollback.

## 2. Prueba real de PIN final

Se añadió `R1732PinLabTest`:

1. `/server/info` debe anunciar `6b2dc75…`.
2. `pair/start` con challenge Ed25519 real.
3. Lee el PIN del endpoint admin HTTPS `/api/v1/pair/sessions`.
4. `pair/confirm` con **la misma sesión** y el PIN real.
5. Segundo `pair/confirm` falla (single-use).

No hay PIN sintético, ni log, ni almacenamiento. Es una prueba opt-in; CI sin
lab la marca skipped.

## 3. Compatibilidad preservada

- Home QR/Home auth/lease/reuse de 07.1/07.3.1.
- QR legacy `michi/v1`, URL no confiable, binding a peer, PoP.
- TLS/SPKI, CA debug incremental, 429/Retry-After, epoch fencing.
- Revocación y `INVALID_TOKEN`; AirCat/SSE sin cambios.
- No se modificó Micro, Link, Player ni Stream.

## 4. Matriz de estrategia

| Servidor | Acción |
|---|---|
| Micro Home-capable + TLS | Home QR; membership/lease reutilizable; nunca PIN automático |
| Home sin TLS | Diagnóstico bloqueado |
| Micro sin Home / legacy autorizado | QR legacy o PIN explícito; nunca Home |
| Ed25519 challenge | Sesión → PIN visible → misma sesión |
| Receiver | Sesión → código → misma sesión |
| Stream preprovisionado | Guía, sin pairing por botón |

## 5. Límites

- CI del código **PASS 9/9** (run `46544195795`, intento 2); HEAD documental se valida en su propio push.
- WSS no se consume desde Mobile.
- AirCat/Control real y transferencia no certificados.
- Físico ZimaOS/teléfono **NOT_RUN / BLOCKED_HARDWARE**.
- Release unsigned; no publicable.
