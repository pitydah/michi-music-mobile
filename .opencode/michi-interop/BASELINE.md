# Baseline

## Última verificación: 2026-11-28 (LOTE 05, working tree)

| Repositorio | Rama | HEAD verificado | Árbol | Rol |
|---|---|---|---|---|
| `pitydah/michi-music-mobile` | `master` | `bebba958f1e6bcf979ced3804e31d2a9958af57d` + LOTE 05 `6231a8c3215fac13f36b3ea65927013359d7ed1c` + fix `98c3ff17b99a0fb7a555a3dd86d6358741d79695` | LOTE 05 publicado; CI `46201374203` 9/9 PASS | Único repo de desarrollo |
| `pitydah/michi-micro-server` | `refactor/killcritic-interop-r1` (PR #26) | **`b8146eb6b30fe30f367f79186ac0bde8996aeda8`** (R1.7; pin 2969493) | limpio | Referencia SOLO LECTURA |
| `pitydah/michi-link` | `main` | **`29694930925a423d87912810759f4275da707e41`** (R1.7) | limpio | Referencia SOLO LECTURA / norma |

- **R1.5 publicado al inicio del lote:** Micro `e0c552a` con `vendor/michi-link` = `ea76ee0e`; Link `main` = `ea76ee0e`.
- **R1.6 publicado durante el lote (Antigravity concurrente):** Micro pasó a `6607bb4` (`db4a000` R1.6 discovery + `db7a2b6` pin docs + `6607bb4` WebUI action registry) y Link a `710cc17` (R1.6 universal discovery contract, mDNS TXT schema, diagnostics). `git rev-parse HEAD:vendor/michi-link` de Micro = `710cc1753ed2534883469d72981dbaf7f99b766f`. Mobile adopta los campos TXT R1.6 de forma aditiva; no se reescribió el código R1.5.
- **CONVERGENCIA registrada (no blocker):** los reports de auditoría citan `e0c552a`/`ea76ee0e` como baseline leído al inicio; el estado final externo es `b8146eb`/`2969493` (R1.7), que es la línea de convergencia vigente. R1.7 añade endpoint PoP y fast discovery probe; Mobile los adoptó aditivamente. Link CI `46182646555` 6/6 PASS; Micro R1.7 tenía CI remoto en curso al leer (`b8146eb`, local 100% PASS). No se modificó ninguno.
- Micro PR #26 sigue **OPEN**; la rama de interoperabilidad no es `main`.
- Mobile parte de `bebba958` (Lote 04 publicado, CI `46175477719` 9/9 verde). LOTE 05 quedó implementado en `6231a8c3215fac13f36b3ea65927013359d7ed1c` y corregido en `98c3ff17b99a0fb7a555a3dd86d6358741d79695`; el CI `46201374203` quedó verde. El SHA del commit docs posterior se registra en `STATE.md`/`EVIDENCE.md`.
- No se ejecutó `fetch`, `pull`, `checkout`, build ni escritura en Micro/Link durante la auditoría de LOTE 04.

## Compatibilidad fijada

- Contratos: Link `2969493` (R1.7), que incluye R1.5/R1.6 y añade `endpoint_identity_proof_v1` (`michi-link-endpoint-proof-v1`) y `discover` probe (`r17-closure-vectors.json`).
- Productor: Micro `b8146eb` (R1.7) con `vendor/michi-link` = `2969493`; inspeccionado, no sólo documentación.
- Mobile: cliente implementado contra R1.7 de forma aditiva; PoP se exige sólo si la capability está anunciada. El perfil Mobile serverless sigue como gap `ML-006` (ver `docs/devices/DISCOVERY_INTEROP_AUDIT_LOTE04.md` y `Escritorio/.../ML-006_mobile_foreground_presence.md`).

## Comandos de verificación usados

```bash
git -C <repo> rev-parse HEAD
git -C <repo> rev-parse --abbrev-ref HEAD
git --no-optional-locks -C <repo> status --porcelain
git -C /home/cristian/michi-micro-server rev-parse HEAD:vendor/michi-link
```

No se ejecutó `fetch`, `pull`, `checkout`, build ni escritura en los repos de referencia.
