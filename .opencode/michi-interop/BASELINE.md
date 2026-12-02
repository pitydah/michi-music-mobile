# Baseline

## R1.7.3.2 INTEGRATED MASTER — 2026-12-02

| Campo | Valor |
|---|---|
| Mobile master HEAD | `254721fca2b12d30c7fba95f2328ec20b51049e9` |
| Mobile merge SHA | `16f2d63b7a48b1b1d8d5d92e51560c3160439f8a` |
| PR #33 | MERGED; head `18da49e3`; padres `55ab42bc` + `18da49e3` |
| CI master | run `46984230388` intento 2 **9/9 PASS** |
| APK | versionCode **868**; frozen-lab `7bc0afd9…`, ZimaOS `2901d717…` |
| Micro | `BLOCKED_WAITING_SERVER_FREEZE`; main `9f198504`; PR #27 `a9df2bf6` open/draft |
| Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` |
| Estado | `MASTER_INTEGRATED_CI_PASS — BLOCKED_WAITING_SERVER_FREEZE`; físico separado NOT_RUN |

## LOTE 07.3.2 FINAL CERTIFICATION — 2026-12-02

| Campo | Valor |
|---|---|
| Mobile build/functional (APK) | `7d818a1b0aae09e1fd6b7d3b5a19666df626dded` |
| Mobile HEAD final (código+tests) | `3ae175ee8223730f9c6c6d00513c5d4e6422c586` |
| Mobile docs | `69a6f3ad12277cc0c37a96463b50ad973728f88c`; CI `46930857776` **9/9** |
| CI código | run `46927259186` **9/9 PASS** |
| APK | versionCode **859**; frozen-lab `f1f4c38e…`, ZimaOS `87e50131…` |
| Server freeze | **FROZEN_CANDIDATE `d8b9aaaf`**; handoff `ab747a1d…`; CI 23/23 |
| Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` / `v1+r1.7.2+ml006-locked` |
| Estado | `LOCAL_GO_WITH_GAPS`; harness v2.1 PASS adversarial/Control/SSE; Mobile UI adversarial y físico NOT_RUN |

## LOTE 07.3.2 FINAL CLOSURE — Publicado (2026-12-01, docs pendientes)

| Campo | Valor |
|---|---|
| Mobile código | `a3bced8a02d5fbf587665e6b89e10339e776ca69` (`03df176f`, `cfd1d8fa`, `a3bced8a`) |
| Mobile docs | commit posterior; CI pendiente |
| Código funcional | `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`; Home fix `62a4e6d0` |
| Micro funcional | `64d831a1425ae7dfeb70c2094a0172502c9984f9`; doc `6c65f7ca` |
| Imagen | `michi-micro-server:r1.7.3.2-64d831a142` (`sha256:56134e4f…`) |
| Tarball | `318df52493131ce35bd1374ce84a57e354c1f9dcab42c999d68d4a4a6cc211cf` |
| Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (`v1+r1.7.2+ml006-locked`) |
| Rama / PR | `fix/lote07-pairing-recovery` / #33 draft |
| Estado | LAB PASS parcial; CI código 9/9 (run `46746783142`, intento 3); CI docs pendiente; físico NOT_RUN |

## LOTE 07.3.2 — Publicado (2026-11-30, histórico; ver FINAL CLOSURE 2026-12-01)

| Campo | Valor |
|---|---|
| Mobile base | `97a327d6` + commits `62a4e6d0`/`b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` |
| Micro final | `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920` (imagen `r1.7.3.1-6b2dc75e02`) |
| Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` read-only |
| Rama / PR | `fix/lote07-pairing-recovery` / #33 draft |
| Docs HEAD | `26355cfb1f0fcf21b0e802233bed1a56b086f968` |
| Estado | IMPLEMENTED_TESTED_REAL_LAB; físico NOT_RUN; CI código y docs PASS 9/9 (runs `46544195795`/`46548541776`, intento 2) |


## LOTE 07.3.1 — Working tree (2026-11-30)

| Campo | Valor |
|---|---|
| Mobile base | `a427f22f3c1f17db7a69ec4a9ff1a2945091a727` (07.1) + cambios locales sin commit |
| Micro | R1.7.3.1 `a1d04ec7a696521452f5c5069e4bc82fd43dc5bb` (read-only) |
| Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (read-only) |
| Rama / PR | `fix/lote07-pairing-recovery` / PR #33 draft, sin merge |
| Estado | IMPLEMENTED_TESTED_REAL_LAB; físico NOT_RUN; CI al cierre |


## LOTE 07.1 — Cierre correctivo (2026-11-30)

| Campo | Valor |
|---|---|
| Mobile base | `b49b2b48e5fb40a025e93561e71e753d66cb6ec1` (LOTE 07) |
| Mobile HEAD código | `69ed438b` + documentación |
| Rama / PR | `fix/lote07-pairing-recovery` / PR #33 draft, sin merge |
| Micro auditado | R1.7.3 `9c6232c5e7fea4584e6590476c38aa5311b84e16` (read-only) |
| Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (read-only) |
| Estado | IMPLEMENTED_TESTED_REAL_LAB; `ZIMAOS_PHYSICAL` NOT_RUN; `26dfb91d` BLOCKED_HARDWARE |

## LOTE 07 — Rama correctiva (2026-11-29)

| Campo | Valor |
|---|---|
| Mobile | `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e` + `02c60262` / `fac276a9` / `904c08ec` + docs |
| Rama | `fix/lote07-pairing-recovery` publicada; PR draft #33 (https://github.com/pitydah/michi-music-mobile/pull/33); sin merge |
| Micro | R1.7.2 `be9785cac5d1a464a9405d18d8516dc5f264e94a` (solo lectura) |
| Link | R1.7.2 `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (solo lectura) |
| HEAD código | `a5e340234a18539383e0809ccdeded7ff94a0e3e`; CI run `46328202852` **9/9 PASS** |
| Estado | PUSHED_CI_GREEN; `ZIMAOS_PHYSICAL` NOT_RUN; instalación física BLOCKED_HARDWARE |

No se modificó ningún repositorio externo ni se consumió R1.7.3.

## Última verificación LOTE 06: 2026-11-29 (working tree)

| Repositorio | Rama | HEAD verificado | Árbol | Rol |
|---|---|---|---|---|
| `pitydah/michi-music-mobile` | `master` | `f07e53e8e07d84e25cf63e962f837842ed6cd3c1` + LOTE 06 `8e27cf57d5fbcabc9c0174f7241b0412d43a6d1b` + docs `727bfdfd39e5618c96f8beb665a8ca13512731d0` | LOTE 06 publicado; CI `46215626283` 9/9 PASS | Único repo de desarrollo |
| `pitydah/michi-micro-server` | `refactor/killcritic-interop-r1` (PR #26) | **`f7d0923e1dcb388e8450b89a49702f81e2704c99`** (R1.7.1; pin 3dcf34a) | modificado por upstream al cierre; no tocado por Mobile | Referencia SOLO LECTURA |
| `pitydah/michi-link` | `main` | **`c21692c8a47e6d141df8d3a26fed619a1cc531ff`** (R1.7.2; contrato ML-006 base `3dcf34a`) | limpio; avance upstream durante Lote 06 | Referencia SOLO LECTURA / norma |

- **R1.5 publicado al inicio del lote:** Micro `e0c552a` con `vendor/michi-link` = `ea76ee0e`; Link `main` = `ea76ee0e`.
- **R1.6 publicado durante el lote (Antigravity concurrente):** Micro pasó a `6607bb4` (`db4a000` R1.6 discovery + `db7a2b6` pin docs + `6607bb4` WebUI action registry) y Link a `710cc17` (R1.6 universal discovery contract, mDNS TXT schema, diagnostics). `git rev-parse HEAD:vendor/michi-link` de Micro = `710cc1753ed2534883469d72981dbaf7f99b766f`. Mobile adopta los campos TXT R1.6 de forma aditiva; no se reescribió el código R1.5.
- **CONVERGENCIA registrada (no blocker):** los reports de auditoría citan `e0c552a`/`ea76ee0e` como baseline leído al inicio; el estado final externo es `f7d0923`/`c21692c` (R1.7.2 en Link; Micro vendoriza `3dcf34a`), que es la línea de convergencia vigente. R1.7 añadió PoP/probe; R1.7.1 añade ML-006; R1.7.2 añade orden temporal y vectores Unicode, no consumidos aún por Mobile. Mobile adoptó PoP/probe y ML-006. Link CI `46201544017` 6/6 PASS; Micro R1.7.1 CI `46202484333` es la referencia upstream. No se modificó ninguno.
- Micro PR #26 sigue **OPEN**; la rama de interoperabilidad no es `main`.
- Mobile parte de `bebba958` (Lote 04 publicado, CI `46175477719` 9/9 verde). LOTE 05 quedó implementado en `6231a8c3215fac13f36b3ea65927013359d7ed1c` y corregido en `98c3ff17b99a0fb7a555a3dd86d6358741d79695`; el CI `46201374203` quedó verde. El SHA del commit docs posterior se registra en `STATE.md`/`EVIDENCE.md`.
- No se ejecutó `fetch`, `pull`, `checkout`, build ni escritura en Micro/Link durante la auditoría de LOTE 04.

## Compatibilidad fijada

- Contratos: Link `c21692c` (R1.7.2 al cierre; ML-006 base `3dcf34a`), que incluye R1.5/R1.6/R1.7 y añade `client-presence.schema.json`, `ml006-client-presence-vectors.json`, PoP y probe. R1.7.2 añade orden temporal/Unicode y no se consumió.
- Productor: Micro `f7d0923` (R1.7.1) con `vendor/michi-link` = `3dcf34a`; inspeccionado, no sólo documentación.
- Mobile: cliente implementado contra R1.7.1 de forma aditiva; PoP se exige si la capability está anunciada. ML-006 se implementó serverless; no se crea host/port ni receptor.

## Comandos de verificación usados

```bash
git -C <repo> rev-parse HEAD
git -C <repo> rev-parse --abbrev-ref HEAD
git --no-optional-locks -C <repo> status --porcelain
git -C /home/cristian/michi-micro-server rev-parse HEAD:vendor/michi-link
```

No se ejecutó `fetch`, `pull`, `checkout`, build ni escritura en los repos de referencia.
