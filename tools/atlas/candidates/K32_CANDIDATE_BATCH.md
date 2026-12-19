# K32 — Lote candidato 1 (12 géneros, NO APROBADO, no empaquetar)

Estado: propuesta de trabajo para el custodio editorial. Ninguna ficha de este lote está aprobada
ni publicada; las 19 semillas del catálogo permanecen intactas. Las claves candidatas provienen del
archivo histórico de auditoría `app/src/test/resources/ui7/mi26_genres_audited.csv`; **no** son un
export MARG autenticado ni un pin del HEAD vigente. Antes de cualquier `preflight`/MAIP debe
obtenerse el export real de Genre Fix y su SHA-256 independiente (`ATLAS-T4-INPUTS`).

## Inventario y cobertura

- Fichas publicadas verificadas: **19** (`MichiAtlasEditorialCatalog.curatedKeys()`).
- Claves canónicas elegibles inciertas hasta disponer del MARG auténtico.
- Candidatos con expediente estructuralmente completo preparado para revisión: **12**. Todos
  permanecen en estado `CANDIDATE_DOSSIER_PREPARED_REVIEW_PENDING`; ninguno es autoridad editorial
  ni se importa al APK.
- Candidatos incompletos por falta de contenido en este lote: **0**. La revisión humana, los
  derechos/atribución, la inclusión en MARG y la firma del custodio siguen pendientes.
- Las fuentes fueron consultadas mediante búsqueda y lectura de sus páginas o extractos públicos el
  2026-12-18; cada expediente cita la institución, título y URL exacta. Las paráfrasis son
  originales en español. No se copiaron textos extensos, imágenes, audio ni material sujeto a
  licencia no revisada.

## Lote

| # clave candidata | Nombre visible | Estado | Contenido/afirmaciones | Fuente consultada |
|---|---|---|---|---|
| `ska` | Ska | Expediente preparado; revisión humana pendiente | Resumen original y relación `ska → reggae` (INFLUENCES) sustentados en UNESCO 13.COM 10.B.18; sin fechas ni escenas inventadas | UNESCO — Decision 13.COM 10.B.18 (2018): https://ich.unesco.org/en/decisions/13.COM/10.B.18 |
| `jazz` | Jazz | Expediente preparado; revisión humana pendiente | Panorama y un hito sobre Nueva Orleans y las primeras grabaciones de 1917; sin relaciones | Smithsonian NMAH — What is Jazz?: https://americanhistory.si.edu/explore/projects/smithsonian-jazz/education/what-is-jazz |
| `blues` | Blues | Expediente preparado; revisión humana pendiente | Panorama del blues rural/urbano y hito de 1912 sobre «Memphis Blues»; sin relaciones | Smithsonian Folkways — The Country Blues: https://folkways.si.edu/country-blues-rural-soul-southern-usa/music/article/smithsonian ; Smithsonian — Jazz and Blues: https://www.si.edu/spotlight/african-american-music/jazz-blues |
| `funk` | Funk | Expediente preparado; revisión humana pendiente | Panorama y hito sobre el «funk beat» y la consolidación del género; sin relaciones | Carnegie Hall — Timeline of African American Music: Funk: https://timeline.carnegiehall.org/genres/funk |
| `soul` | Soul | Expediente preparado; revisión humana pendiente | Panorama y hito sobre la transformación del gospel en soul; sin relaciones | Carnegie Hall — Timeline of African American Music: Soul: https://timeline.carnegiehall.org/genres/soul |
| `disco` | Disco | Expediente preparado; revisión humana pendiente | Panorama y hito sobre su auge entre comienzos de los setenta y comienzos de los ochenta; sin relaciones | The Canadian Encyclopedia — Disco: https://thecanadianencyclopedia.ca/en/article/disco-emc |
| `house` | House | Expediente preparado; revisión humana pendiente | Panorama y hito sobre The Warehouse (1977–1982) y Frankie Knuckles; sin relaciones | Carnegie Hall — Timeline of African American Music: House: https://timeline.carnegiehall.org/genres/house ; City of Chicago — Birthplace of House Music Designated as Chicago Landmark: https://www.chicago.gov/city/en/depts/dcd/provdrs/hist/news/2023/june/landmark-status-approved-for--the-warehouse--building--known-as-.html |
| `dub` | Dub | Expediente preparado; revisión humana pendiente | Panorama, hito sobre la consola como instrumento y escena de los sound systems jamaicanos; sin relaciones | Jamaica Information Service — Dub: https://jis.gov.jm/jamaica/dub/ ; EREA — A New Chapter of Dub: https://journals.openedition.org/erea/19279 |
| `reggaeton` | Reggaetón | Expediente preparado; revisión humana pendiente | Panorama, hito sobre reggae en español/underground y hito de 2004 sobre «Gasolina»; sin relaciones | Oxford Bibliographies — Reggaetón: https://academic.oup.com/reference/62380/reference-article-abstract/571454745 |
| `samba` | Samba | Expediente preparado; revisión humana pendiente | Panorama, hito urbano en Río de Janeiro y hito de 1929 sobre las primeras escuelas de samba; sin relaciones | Universidade de São Paulo — Portal Contemporâneo da América Latina e Caribe: Samba: https://sites.usp.br/portalatinoamericano/espanol-samba |
| `merengue` | Merengue | Expediente preparado; revisión humana pendiente | Panorama y hito sobre la contradanza y el merengue cibaeño; sin relaciones | Ministerio de Relaciones Exteriores de la República Dominicana — Música: Orígenes del Merengue: https://mirex.gob.do/cultura/musica |
| `flamenco` | Flamenco | Expediente preparado; revisión humana pendiente | Panorama y hito de 2010 sobre la inscripción UNESCO; sin relaciones | UNESCO — Flamenco: https://www.unesco.org/en/intangible-cultural-heritage/flamenco |

## Procedencia y reglas de uso

- Manifiesto legible por máquina: `tools/atlas/candidates/k32_batch1_manifest.json`.
- Expedientes: `k30_ska_next.json` y `k32_<clave>_next.json` (cada uno con revisión MAIP propuesta y
  hashes registrados en el manifiesto). Son entradas para revisión humana y preflight, no paquetes
  firmados.
- Las claves candidatas deben cotejarse contra el export MARG auténtico del HEAD; si alguna no existe o
  colisiona con una semilla, se descarta o reconcilia sin inventar alias de taxonomía.
- La revisión humana agrupada debe comprobar, por cada hecho: lectura de la fuente citada, fidelidad
  de la paráfrasis, ausencia de estereotipos o atribuciones absolutas, alcance de la afirmación,
  decisión de derechos/atribución y ausencia de relaciones no sustentadas. Cualquier cambio de datos
  obliga a regenerar el expediente y la revisión.
- No se añaden relaciones, hitos, fechas, escenas, artistas, enlaces ni imágenes sin fuente
  consultada y atribución revisada. Una URL pública no implica licencia de redistribución.
- Cualquier candidato que el custodio complete debe seguir el expediente MAIP/MARG existente
  (`maip_editor.py draft-review`, `prepare`, `sign`) y el `release_preflight.py`; este archivo no
  constituye aprobación, firma, ni autorización de importación en Android.
