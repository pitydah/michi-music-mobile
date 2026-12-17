# K32 — Lote candidato 1 (12 géneros, NO APROBADO, no empaquetar)

Estado: propuesta de trabajo para el custodio editorial. Ninguna ficha de este lote está aprobada
ni publicada; las 19 semillas del catálogo permanecen intactas. Las claves candidatas provienen del
archivo histórico de auditoría `app/src/test/resources/ui7/mi26_genres_audited.csv`; **no** son un
export MARG autenticado ni un pin del HEAD vigente. Antes de cualquier `preflight`/MAIP debe
obtenerse el export real de Genre Fix y su SHA-256 independiente (`ATLAS-T4-INPUTS`).

## Inventario y cobertura

- Fichas publicadas verificadas: **19** (`MichiAtlasEditorialCatalog.curatedKeys()`).
- Claves canónicas elegibles inciertas hasta disponer del MARG auténtico.
- Candidatos preparados: **12** claves de la auditoría histórica, sin duplicados y ninguna coincide con las 19 semillas.
- Expediente con contenido original preparado para revisión: **1** (`ska`, ver `K30_REVIEW.md` y `k30_ska_next.json`).
- Candidatos incompletos por falta de acceso/verificación de fuentes: **11**.

## Lote

| # clave candidata | Nombre visible | Estado | Contenido/afirmaciones | Fuente y derechos |
|---|---|---|---|---|
| `ska` | Ska | Expediente candidato preparado; revisión humana pendiente | Resumen original y relación `ska → reggae` (INFLUENCES) sustentados en UNESCO 13.COM 10.B.18; sin fechas ni escenas inventadas | Redacción propia propuesta; términos generales UNESCO consultados 2026-12-10; dictamen de distribución/atribución y aprobación independientes pendientes |
| `jazz` | Jazz | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `blues` | Blues | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `soul` | Soul | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `funk` | Funk | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `disco` | Disco | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `house` | House | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `dub` | Dub | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `reggaeton` | Reggaetón | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `samba` | Samba | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `merengue` | Merengue | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |
| `flamenco` | Flamenco | Incompleto: sin acceso verificado a fuente en este lote | Sin overview, hitos, escenas ni relaciones afirmadas | No evaluado; no se copió material |

## Procedencia y reglas de uso

- Manifiesto legible por máquina: `tools/atlas/candidates/k32_batch1_manifest.json`.
- Las claves candidatas deben cotejarse contra el export MARG auténtico del HEAD; si alguna no existe o
  colisiona con una semilla, se descarta o reconcilia sin inventar alias de taxonomía.
- No se añaden hitos, fechas, escenas, artistas, enlaces ni relaciones sin fuente consultada y
  atribución revisada. Una URL pública no implica licencia de redistribución.
- Cualquier candidato que el custodio complete debe seguir el expediente MAIP/MARG existente
  (`maip_editor.py draft-review`, `prepare`, `sign`) y el `release_preflight.py`; este archivo no
  constituye aprobación, firma, ni autorización de importación en Android.
