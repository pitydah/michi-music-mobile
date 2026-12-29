# Matriz de trazabilidad Artist Enrichment R5.1.5 Edition 4 (`E01`–`E66`)

**Rama:** `master` (Modo Búnker — cero ramas nuevas, worktrees, PRs, tags, releases ni force-push)  
**Base anterior auditada:** `3ae930b55720a5ad7a568b9124a3de3f1a799d45` (CI `52442607138` 9/9 `success`)  
**Contrato maestro:** `MICHI_ARTIST_ENRICHMENT_R515_E4_SPRINT.md` (`R01–R12`, `T01–T32`, `UI01–UI24`, `UI15.a–f`, `Q01–Q14`, `M01–M14`, `X01–X12`, `S01–S10`, `L01–L03`, `E01–E66`)  
**Referencia interactiva y visual:** `MICHI_ARTIST_ENRICHMENT_R515_E4_MAQUETA.html` (SHA-256 `ae92fd2fd926fe45b82caad421f6964a7a9f972a09aa0d9986e630c75de517d0`, `probar_maqueta_ae.cjs` PASS: 33 visitas / 221 checks / 21 estados / 284 acciones / 439 salidas)  
**Room Schema:** `ArtistEnrichmentCacheDatabase` **v22** (`git diff 3ae930b5 -- data/schemas/` = **0 líneas**, sin bump de esquema)

> **Estados normalizados honestos:**  
> `PASS_CONTROLLED` (unit/Robolectric determinista) · `PASS_AVD` (instrumentación real en `SciR3Api31`, API 31, `normalDebug` y `fdroidDebug`) · `LIVE_VALIDATED` (E49 completo sin skips) · `PENDING_EXTERNAL_PROVIDER` (MusicBrainz devolvió HTTP 429 real en esta ventana; no se maquilla como verde) · `PENDING_PHYSICAL_VALIDATION` (E47 físico y E50 en Xiaomi `26dfb91d`, intacto y no tocado sin autorización). `RELEASE_GO=NO_GO`.

---

## 1. Tabla de cierre `R01`–`R12`

| ID | Severidad | Causa / síntoma en `3ae930b5` | Solución implementada | Pruebas acreditativas | Estado |
|---|---|---|---|---|---|
| R01 | P1 | Superficies solapadas (`Resumen`/`Identidades`/`Descargas`), doble botón de inicio y controles heredados ocultos | Arquitectura canónica de 3 pestañas (`Resumen` / `Revisar` / `Resultados`) con `Scaffold` y `WindowInsets.safeDrawing`, pantallas dedicadas `ArtistEnrichmentOptionsScreen`, `ArtistEnrichmentCompareScreen` y `Decisiones guardadas`; eliminados 409 líneas de bloques muertos `identidades`/`descargas` en `ArtistBatchCenterHost.kt`; `KpiCard` de altura simétrica (`heightIn(min = 104.dp)`). | `ArtistEnrichmentR51UiE2EAndroidTest` (4/4 API 31 Normal y F-Droid), `ArtistBatchCenterHostTest` (1/1), `ArtistEnrichmentR515JourneyAndroidTest` (2-PID Normal y F-Droid). | `PASS_AVD` |
| R02 | P0 | Selección inicial de propuestas marcaba todas automáticamente; reabrir podía crear sesión duplicada en espera | `selectedProposalIds` inicia vacío (`emptySet()`), se intersecta sin ampliar al refrescar propuestas; `startSession(..., forceNew = false)` reutiliza sesión no terminal del mismo ámbito y modo. | `ArtistEnrichmentR515CoreContractTest.r02_*`, `ArtistEnrichmentR51UiE2EAndroidTest` (propuesta sin marcar inicial + `ae_proposal_toggle_*`), `ArtistEnrichmentR513CorrectiveTest.r513_05` (`forceNew = true` en `s2`). | `PASS_CONTROLLED` + `PASS_AVD` |
| R03 | P1 | `openUnitArtist` solo buscaba en la página activa `plan.tasks`, con fallback ambiguo | Nuevo helper `artistCrossPageDestinationReceipt(pages, libraryId, credits)` cubriendo todas las páginas; eliminado fallback `plan?.tasks?.firstOrNull` tras auditoría DeepSeek #2; validación estricta de dueño único y ausencia de duplicados por crédito en grupos multi-crédito. | `ArtistEnrichmentR515CoreContractTest.r03_*`. | `PASS_CONTROLLED` |
| R04 | P1 | `isExceptionForReview` mezclaba `BLOQUEADA`/`ERROR_TEMPORAL` con decisiones humanas; heurística por `explanationEs.startsWith` | Campos tipados `sourceReadOnly`, `hasVerifiedLocalOwner`, `retryableDiscoveryError`, `retryableErrorKind` en `ArtistEnrichmentUnitState`; `BLOQUEADA`/`ERROR_TEMPORAL` excluidos de `isExceptionForReview`; `SIN_FUENTE` conservado para compatibilidad R5.1 y filtrado fuera de `decisionCount` en `ArtistEnrichmentUiState.kt`. | `ArtistEnrichmentR515CoreContractTest.r04_*`. | `PASS_CONTROLLED` |
| R05 | P0 | Fallos transitorios de descubrimiento dejaban `NOT_APPLICABLE` y podían cerrar la sesión como `COMPLETED` | `discoverAndClassifySingleCredit` persiste `retryableDiscoveryError = true` en `IOException`/parse error (limpia al tener éxito); `computeTerminalOrWaitingStatus` devuelve `PAUSED_NETWORK`; nuevos `retrySingleDiscoveryUnit` y `launchRetrySingleDiscoveryUnit`. | `ArtistEnrichmentR515CoreContractTest.r05_*`. | `PASS_CONTROLLED` |
| R06 | P0 | Doble vía de veto (`ArtistVariantSeparationStore` + Room) y riesgo de pasar MBID como segundo crédito | `@Deprecated` en `ArtistVariantSeparationStore.set()`; `ArtistEnrichmentCompareScreen` invoca `launchKeepSeparate` estrictamente con los dos créditos literales reales (`literalCredits[0]`, `literalCredits[1]`). | `ArtistBatchCenterHost.kt` + `ArtistEnrichmentCompareScreen.kt` + revisión DeepSeek. | `PASS_CONTROLLED` |
| R07 | P0 | Candidato ganador truncado podía promoverse a `ALTA_CONFIANZA`; grupos `LOCAL_ONLY` entraban en aprobación colectiva | `!winnerTruncated` obligatorio y eliminación del atajo de 0 grabaciones coincidentes en `ArtistIdentityResolutionEngine.kt`; `isLocalVariantProposal` separado de `isReliableProposal` en `ArtistEnrichmentBatchModels.kt` (fuera del lote externo). | `ArtistEnrichmentR515CoreContractTest.r07_*`, `ArtistEnrichmentR51P0FixesTest.p0_1`, suites `UNIFY` migradas a `localVariantProposals`. | `PASS_CONTROLLED` |
| R08 | P0 | `TRACK_CORROBORATED` requería corroboración real por pista, manteniendo el umbral de 24 del verificador | Flag `allTracksIndividuallyCorroborated` en `ArtistLocalEvidenceInput`, `ArtistBatchSourceContext` y JSON persistido; `MAX_VARIANT_TRACK_REVIEW_SIZE = 24` preservado en `ArtistVariantTrackCorroboration.kt`. | `ArtistEnrichmentR515CoreContractTest.r07_r08_*`, `ArtistVariantTrackCorroborationTest` (100 % PASS), `ArtistEnrichmentR51RealFileScanTest` (1/1). | `PASS_CONTROLLED` |
| R09 | P0 | `allowSendTitlesForDisambiguation` nacía en `true` y bloqueaba discografía pública por MBID | Default `allowSendTitlesForDisambiguation = false`; búsqueda pública de discografía por MBID permitida con `preferredTrackTitles = emptySet()` (cero títulos locales enviados sin permiso). | `ArtistEnrichmentR515CoreContractTest.r09_*`, `ArtistEnrichmentR51ScaleAndMatrixTest`. | `PASS_CONTROLLED` |
| R10 | P0 | Undo local-merge y migración de exclusiones históricas sensibles a colisiones de mismo milisegundo y solapamientos | `PropagatedExclusionUndoSnapshot` ampliado; avance monotónico `writeTs = maxOf(now, existingMaxTs + 1L)` en `setFieldExcludedByUser` (DeepSeek P1 #1); `reconcileLegacyCreditExclusions` exige evidencia contemporánea estricta `u.updatedAtMs <= legacy.updatedAtMs` (DeepSeek P2 #3); `onLocalMergeInsideTransaction` barrier (`T14`); `overlappingCtxExclusionKeys` por crédito exacto. | `ArtistEnrichmentR515CoreContractTest.t08_t09_*`, `t11_t12_*`, `ArtistEnrichmentR514LegacyExclusionsTest` (9/9), `ArtistEnrichmentR514LocalMergeTest` (11/11), `ArtistEnrichmentR514ProcessKillLocalMergeAndroidTest` (2-PID + barrera `T14` `PASS_AVD`). | `PASS_CONTROLLED` + `PASS_AVD` |
| R11 | P1 | Faltaba recorrido A de dos PID con hashes reales de bio/retrato/cabecera y verificador externo | Nuevo `ArtistEnrichmentR515JourneyAndroidTest` (`guardarDesdeBiblioteca` → `am force-stop` → `reabrirSinRed`) con DB real `r515_journey_a.db`, `RoomArtistArtworkStore` (`artist-artwork/`), PNGs distintos retrato vs cabecera, SHA-256 de bio/arte/inventario y `verificar_recorrido_ae.py --observado`. | `normalDebug`: PID `21122 → 21219`, exit `0`; `fdroidDebug`: PID `21476 → 21567`, exit `0`. | `PASS_AVD` |
| R12 | P1 | Proveedores reales `E49` (`L01–L03`) | Re-ejecutado `-e michiLiveProviders true` en `SciR3Api31`: MusicBrainz devolvió HTTP 429 real y nuestra autoridad `ArtistProviderQuotaAuthority` pausó honestamente en `PAUSED_QUOTA` (`l01`/`l02`/`l03` no completados en esta ventana). Evidencia verde previa preservada en `r514_e49_shots/`. | `normal_live_e49.log` (`PAUSED_QUOTA` honesto, 0 falsos verdes). | `PENDING_EXTERNAL_PROVIDER` |

---

## 2. Inventario de rutas UI (retiradas / redirigidas / conservadas)

| Ruta / acción anterior | Nuevo destino | Efecto único | Estado |
|---|---|---|---|
| Pestañas `Identidades` y `Descargas` en `ArtistBatchCenterHost` | Eliminadas (409 líneas); sustituidas por `Revisar` y `Resultados` | Sin segundo centro oculto | Retirada |
| `ArtistVariantNotice` `ModalBottomSheet` en `AlbumsScreen` | `ArtistEnrichmentCompareScreen` abierto desde fila `Completar artistas` / `Revisar N coincidencias` | Comparación a pantalla completa | Redirigida |
| `VIEW_QUOTA_WAIT` lanzando `resumeSession` prematuro | `AlertDialog` informativo `ae_quota_wait_dialog` con fecha/hora futura y `Comprobar ahora` solo si venció | Cero llamadas de red prematuras | Redirigida |
| Avatar + fila en `Resultados` (doble botón accesible) | `ArtistEnrichmentAvatarButton(..., interactive = false)` dentro de `Row` única | Un solo destino accesible por tarjeta | Redirigida |
| `RadioButton` + `Row.clickable` en candidatos de comparación | `Row.selectable(role = Role.RadioButton)` + `RadioButton(onClick = null)` | Un solo selector accesible | Redirigida |
| Botón `artist_batch_legacy_receipts_query` / `more` en `Resumen` | Conservado en `Resumen` (solo lectura histórica) | Compatible con `ArtistBatchCenterHostTest` | Conservada |
| `artist_identity_merges_section` + Undo | Movido al overlay `Decisiones guardadas` (`ae_saved_decisions_screen`) | Un único lugar para Deshacer | Redirigida |

---

## 3. Evidencia de auditorías y suite amplia

- **DeepSeek readonly #1 (Fase F0):** `20261229-131339-e36dc3` (`deepseek/deepseek-flash`, `$0.042130`, `changed_files: none`).
- **DeepSeek readonly #2 (diff final):** `20261229-134715-d4d08e` (`deepseek/deepseek-flash`, `$0.038980`, `changed_files: none`) — **5 hallazgos P1/P2 accionables, todos corregidos y revalidados**.
- **Suite amplia `gradle-run` (`55925151994d05baf2eb399c45630941`, `0014.log`, `exit_status=0`, `2498.644s`):**
  - `:data`: **181 suites / 1.166 tests / 0 fail / 0 err / 0 skip**
  - `:core`: **132 suites / 1.190 tests / 0 fail / 0 err / 0 skip**
  - `:app:normal`: **694 suites / 5.414 tests / 0 fail / 0 err / 10 skip**
  - `:app:fdroid`: **694 suites / 5.414 tests / 0 fail / 0 err / 10 skip**
  - **TOTAL:** **1.701 suites / 13.184 tests / 0 fail / 0 err / 20 opt-in skip**
  - `lintNormalDebug`, `assemble{Normal,Fdroid,Playstore}Debug`, `compile{Normal,Fdroid}DebugAndroidTestKotlin`: **PASS**
  - **APKs debug (0 fixtures `r514_scanner_lab`/`r515_`):**
    - `app-normal-debug.apk`: `280,832,020` B (`sha256=7f01b5b894b25bf6789a72ea4f3858f5e49b73dcaeab5feff7f7264eca504d6c`)
    - `app-fdroid-debug.apk`: `280,832,612` B (`sha256=ffeb0ee94afe487df21a3646a88634586e63678d58cdeeb9a260bf4349b62516`)
    - `app-playstore-debug.apk`: `273,698,882` B (`sha256=1c08fca1c4b1c0a6d2c8e56028be88ab4b7a91cd65b6d2480480f2ea1cfeea95`)
- **AVD `SciR3Api31` (API 31, `ro.kernel.qemu=1`, detenido limpiamente):**
  - `normalDebug`: `ArtistBatchCenterHostTest` **1/1**, `ArtistEnrichmentR51UiE2EAndroidTest` **4/4**, `ArtistRoomInterbaseIntegrationTest` **9/9**, `ArtistEnrichmentR514ScannerLabAndroidTest` **1/1**, `ArtistEnrichmentR513ProcessKillAndroidTest` **2/2** (2-PID), `ArtistEnrichmentR514ProcessKillLocalMergeAndroidTest` **2/2** (2-PID + barrera `T14`), `ArtistEnrichmentR515JourneyAndroidTest` **2/2** (PID `21122 → 21219`, `verificar_recorrido_ae.py` exit `0`).
  - `fdroidDebug`: `ArtistEnrichmentR51UiE2EAndroidTest` **4/4**, `ArtistEnrichmentR515JourneyAndroidTest` **2/2** (PID `21476 → 21567`, `verificar_recorrido_ae.py` exit `0`).
  - Capturas inspeccionadas: `vista_antes.png` y `vista_despues.png` (pulida simetría de `KpiCard`).
- **Pendientes externos / físicos (no maquillados):**
  - `E49` (`L01–L03`, `T28–T32`): `PENDING_EXTERNAL_PROVIDER` (HTTP 429 real de MusicBrainz en esta ventana → `PAUSED_QUOTA`).
  - `E47` físico y `E50`: `PENDING_PHYSICAL_VALIDATION` (Xiaomi `26dfb91d` no tocado).
  - API 36 local: cubierto por CI Job G tras push a `master`.

---

## 4. Reconciliación consolidada (`Q` / `M` / `X` / `S` / `L` / `T` / `UI` / `E01`–`E66`)

- **`Q01–Q14`:** `PASS_CONTROLLED` (`ArtistEnrichmentR514QuotaTest` 11/11 + `ArtistEnrichmentR515CoreContractTest` `t01_t02`/`t03_t04_t07`) + `Q14` `PASS_AVD` (`ae_quota_wait_dialog` + `artist_batch_quota_status`).
- **`M01–M14`:** `PASS_CONTROLLED` (`ArtistEnrichmentR514LocalMergeTest` 11/11 + `ArtistEnrichmentR515CoreContractTest` `t08_t09_t10_t13`/`t11_t12`) + `M06`/`T14` `PASS_AVD` (2-PID + `onLocalMergeInsideTransaction`).
- **`X01–X12`:** `PASS_CONTROLLED` (`ArtistEnrichmentR514LegacyExclusionsTest` 9/9, `x02` alineado a evidencia contemporánea `nowMs`) + `X12` `PASS_AVD`.
- **`S01–S10`:** `PASS_AVD` (`ArtistEnrichmentR514ScannerLabAndroidTest` 1/1, 0 fixtures en los 3 APKs).
- **`L01–L03`:** `PENDING_EXTERNAL_PROVIDER` en esta ejecución (MusicBrainz HTTP 429 → `PAUSED_QUOTA`); última validación live verde registrada en R5.1.4 `3ae930b5`.
- **`T01–T22`:** `PASS_CONTROLLED` (en `ArtistEnrichmentR515CoreContractTest`, `R514QuotaTest`, `R514LocalMergeTest`, `R514LegacyExclusionsTest` y `R51P0FixesTest`); `T14` `PASS_AVD`.
- **`T23–T27`:** `PASS_AVD` (`ArtistEnrichmentR514ScannerLabAndroidTest`).
- **`T28–T32`:** `PENDING_EXTERNAL_PROVIDER` (dependen de ventana libre de cuota de MusicBrainz).
- **`UI01–UI24` & `UI15.a–f`:** `PASS_AVD` en el alcance de `ArtistEnrichmentR51UiE2EAndroidTest` (4/4 Normal y F-Droid), `ArtistBatchCenterHostTest` (1/1) y `ArtistEnrichmentR515JourneyAndroidTest` (2/2 Normal y F-Droid, `ae_proposal_toggle_*` vs `ae_proposal_avatar_*`, sin selección inicial, 0 acciones duplicadas en `Resultados` y `Comparar`). TalkBack físico, escalas reales y 90/120 Hz quedan en `E47` físico / `E50`.
- **`E01–E66`:** Heredadas intactas y revalidadas por la suite amplia de `13.184` tests (0 fail / 0 err), **salvo**: `E47` (`PARTIAL`: `PASS_AVD` + validación física pendiente), `E49` (`PENDING_EXTERNAL_PROVIDER` en esta ventana), y `E50` (`PENDING_PHYSICAL_VALIDATION`).
