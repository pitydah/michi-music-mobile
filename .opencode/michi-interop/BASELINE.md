# Baseline

## Última verificación: 2026-11-28 (LOTE 04, sin commit)

| Repositorio | Rama | HEAD verificado | Árbol | Rol |
|---|---|---|---|---|
| `pitydah/michi-music-mobile` | `master` | implementación `526b6920`, fix `64aca708` + commit docs de evidencia (HEAD) | publicado; CI `46173665896` verde | Único repo de desarrollo |
| `pitydah/michi-micro-server` | `refactor/killcritic-interop-r1` (PR #26) | **`6607bb4654f441482e9b95343ce5bf04daa02be4`** (R1.6 + WebUI action registry; pin 710cc17) | limpio | Referencia SOLO LECTURA |
| `pitydah/michi-link` | `main` | **`710cc1753ed2534883469d72981dbaf7f99b766f`** (R1.6) | limpio | Referencia SOLO LECTURA / norma |

- **R1.5 publicado al inicio del lote:** Micro `e0c552a` con `vendor/michi-link` = `ea76ee0e`; Link `main` = `ea76ee0e`.
- **R1.6 publicado durante el lote (Antigravity concurrente):** Micro pasó a `6607bb4` (`db4a000` R1.6 discovery + `db7a2b6` pin docs + `6607bb4` WebUI action registry) y Link a `710cc17` (R1.6 universal discovery contract, mDNS TXT schema, diagnostics). `git rev-parse HEAD:vendor/michi-link` de Micro = `710cc1753ed2534883469d72981dbaf7f99b766f`. Mobile adopta los campos TXT R1.6 de forma aditiva; no se reescribió el código R1.5.
- **CONVERGENCIA registrada (no blocker):** los reports de auditoría citan `e0c552a`/`ea76ee0e` como baseline leído al inicio; el estado final externo es `6607bb4`/`710cc17`, que es la línea de convergencia vigente. No se modificó ninguno. Un SHA upstream nuevo se compara contra Mobile; no se trata como bloqueo.
- Micro PR #26 sigue **OPEN**; la rama de interoperabilidad no es `main`.
- Mobile parte de `31fd1477` (CI `46104446846`/`46105945553` verde). LOTE 04 se publicó en `526b6920` + fix `64aca708`; CI `46173665896` 9/9 verde. El commit docs de evidencia es el HEAD final.
- No se ejecutó `fetch`, `pull`, `checkout`, build ni escritura en Micro/Link durante la auditoría de LOTE 04.

## Compatibilidad fijada

- Contratos: Link `ea76ee0e` (R1.5) + R1.6 aditivo `710cc17` (`mdns-txt-record.schema.json`, `discovery-diagnostics.schema.json`, `r16-universal-discovery-vectors.json`).
- Productor: Micro `e0c552a` (R1.5), `db7a2b6` (R1.6 discovery) y `6607bb4` (WebUI action registry) inspeccionados, no sólo documentación.
- Mobile: cliente implementado contra ambos; las divergencias documentales nuevas son MS-006..MS-008 y ML-005 (ver `docs/devices/DISCOVERY_INTEROP_AUDIT_LOTE04.md`).

## Comandos de verificación usados

```bash
git -C <repo> rev-parse HEAD
git -C <repo> rev-parse --abbrev-ref HEAD
git --no-optional-locks -C <repo> status --porcelain
git -C /home/cristian/michi-micro-server rev-parse HEAD:vendor/michi-link
```

No se ejecutó `fetch`, `pull`, `checkout`, build ni escritura en los repos de referencia.
