# Matriz de trazabilidad Artist Enrichment R5.1.4 (`E01`–`E66`)

**Rama:** `master` (Modo Búnker)  
**Base anterior auditada:** `eb792b74945616c201ebbc2963b7149b10f3b0cd` (CI `52422192578` 9/9 `success`)  
**Contrato maestro:** `MICHI_MOBILE_ARTIST_ENRICHMENT_R5_1_3_AUDITORIA_Y_SPRINT_R5_1_4_ANTIGRAVITY.md` (`R514-AUD01`–`R514-AUD05`, `Q01–Q14`, `M01–M14`, `X01–X12`, `S01–S10`, `L01–L03`)  
**Contrato base vigente:** `MICHI_MOBILE_ARTIST_ENRICHMENT_R5_1_PLAN_MAESTRO_ANTIGRAVITY.md`  
**Room Schema:** `ArtistEnrichmentCacheDatabase` **v22** (`git diff eb792b74 -- data/schemas/` = **0 líneas**, sin bump de esquema)

> **Política de honestidad y estados normalizados:**  
> `PASS_CONTROLLED` (ejecución determinista real acreditada) · `PASS_AVD` (instrumentación real en emulador `SciR3Api31`, no teléfono físico) · `LIVE_VALIDATED` (E49 con los tres escenarios externos completos `L01–L03` ejecutados sin skips) · `PENDING_PHYSICAL_VALIDATION` (E47 físico / E50 requieren teléfono autorizado por Cristian) · `PARTIAL` (acreditado parcialmente según alcance indicado). Ninguna prueba omitida ni mock se cuenta como validación física o externa. No se declara porcentaje global ni `RELEASE_GO`.

---

## 1. Expediente de cierre `R514-AUD01`–`R514-AUD05`

| ID | Severidad | Causa raíz en `eb792b74` | Solución productiva implementada | Pruebas acreditativas | Estado |
|---|---|---|---|---|---|
| R514-AUD01 | P1 | Fechas de cuota volátiles (`discoveryQuotaUntilMs`, `profileQuotaUntilMs`, `artworkQuotaUntilMs`) en memoria, `effectiveQuotaUntil` global y omisión de descubrimiento que podía caer en `COMPLETED`; sin autoridad compartida en transporte `ArtistEnrichmentRepository` / `ArtworkHttp`. | Nueva autoridad durable `ArtistProviderQuotaAuthority.kt` (`ArtistProviderQuotaScope`: `MusicBrainz`, `Wikidata`, `Wikipedia`, `Commons`, `Openverse`, `Fanart`, `Host(canonicalHost)`), `parseExplicitRetryAfterMs` + `parseDurableRetryAfterMs` (RFC 9110 §5.6.7: delta-seconds, RFC 1123, RFC 850, ANSI C `asctime`; guarda overflow y salto atrás de reloj), `RoomArtistProviderQuotaAuthority` sobre `artist_bulk_provider_quota` (Room v22). `ArtistBulkProviderLease.kt` agrega `quotasWithPrefix`, `raiseQuotaFloor`, `@Transaction recordQuotaFloor`, `deleteExpiredQuota`. Reintento en línea separado de cooldown durable en `ArtistEnrichmentRepository.kt` y `ArtworkHttp.kt` (evita romper reintentos de `Retry-After: 0` / ausente). Coordinador elimina campos volátiles, chequea `MusicBrainz`/`Wikipedia`/`Wikidata` en `confirmedProfile`/`refreshProfile`/`retryField`, deriva `PAUSED_QUOTA` en `computeTerminalOrWaitingStatus` y expone `artist_batch_quota_status` en UI. | `ArtistEnrichmentR514QuotaTest` (11 tests, `Q01–Q14`), `ArtistEnrichmentNetworkTest` (7/7), `ArtistEnrichmentR51ScaleAndMatrixTest.catalogE_*` (4/4), `ArtistEnrichmentR51UiE2EAndroidTest.r514_q14_and_x12_*` (`PASS_AVD`). | `PASS_CONTROLLED` |
| R514-AUD02 | P1 | Ventana entre `commitMerge`, propagación de exclusiones `ctx:`, `applyUnitIdentityGuarded(APPLIED)` y `replaceUnitIfGenerationMatches(mergeJournalId)` en unificación local: un crash o fallo CAS podía dejar `APPLIED` sin journal válido o inconsistente. | Transacción única `database.withTransaction` en `applyApprovedUnits` y `confirmLocalOnly` (`beforeCommitLocalMerge`, `commitMerge` con `localMergeOperationId` en `ArtistManualSlotsJournalV2` schema v2, `propagateCtxExclusionsToIdentity`, `applyUnitIdentityGuarded`, `afterLocalMergeBeforeBookkeeping`, `replaceUnitIfGenerationMatches`, rollback vía `LocalMergeTransactionAbort`). `undoLocalMerge` atómico con validación estricta de `localMergeOperationId` + Delta Undo selectivo de exclusiones (`PropagatedExclusionUndoSnapshot`). `reconcileLocalMergeUnits` valida `localMergeOperationId` incluso cuando existe `mergeJournalId` y degrada a `PENDING` limpiando `mergeJournalId` ante conflicto/mismatch. | `ArtistEnrichmentR514LocalMergeTest` (11 tests: `M01–M05`, `M07–M14`), `ArtistEnrichmentR514ProcessKillLocalMergeAndroidTest` (**two-PID `M06`**, `PASS_AVD`), `ArtistEnrichmentR513ProcessKillAndroidTest` (**two-PID `R513-09`**, `PASS_AVD`). | `PASS_CONTROLLED` + `PASS_AVD` |
| R514-AUD03 | P1 | Al dejar de leer claves globales `credit:<norm>` en R5.1.3, preferencias históricas sin identidad confirmada podían quedar invisibles; además, cambios en el conjunto de álbumes alteraban el hash contextual `ctx:`. | `ArtistEnrichmentSessionEntities.kt` agrega `getFieldExclusionStatesForTargets`, `getActiveLegacyCreditExclusions`, `getAllFieldExclusionsForLibrary`, `getUnitsForLibrary`, `getUnitsForSessionTx`. `ArtistEnrichmentBatchCoordinator.kt` implementa `reconcileLegacyCreditExclusions` (estrictamente exige que todas las unidades coincidentes pertenezcan a una sola identidad; nunca asigna si hay ambigüedad o identidad nula), continuidad `ctx:` por solapamiento real de `trackIds`, prevalencia de reactivación explícita `active=1, excluded=0`, `resolveLegacyExclusionToUnit`, `dismissLegacyExclusion`, `preloadUnitsByNormCredit` en ambos `buildInventoryUnits` y `downloadFieldsForUnit`. UI discreta `ArtistBatchLegacyExclusionsCard` en `ArtistBatchDurablePanel.kt` / `ArtistBatchCenterHost.kt`. | `ArtistEnrichmentR514LegacyExclusionsTest` (9 tests: `X01–X12`, incl. escala 200 créditos), `ArtistEnrichmentR51UiE2EAndroidTest.r514_q14_and_x12_*` (`PASS_AVD`). | `PASS_CONTROLLED` + `PASS_AVD` |
| R514-AUD04 | P2 | `ArtistEnrichmentR51RealFileScanTest` validaba solo cabeceras FLAC + parser directo con `ArtistBatchSourceContext` manual, sin acreditar audio decodificable ni el recorrido real de `MediaStore` / escáner / Room. | Nuevo laboratorio `ArtistEnrichmentR514ScannerLabAndroidTest` con 7 fixtures decodificables bajo `app/src/androidTest/assets/r514_scanner_lab/` (6 FLAC + 1 MP3 ID3v2.4 `TXXX` con audio real validado por `flac -t` + `ffprobe` y `manifest.json` SHA-256). Usa `MediaStore.Audio.Media.EXTERNAL_CONTENT_URI` real, `LocalMediaRepository.fetchTracksResult()` sin modificar, `groupAlbumsFromTracks`, `planArtistBatchCatalogue`, `buildRealArtistBatchSources` (nuevo helper compartido en `ArtistBatchSourceBuilder.kt`), `LocalArtistTagProbe`, `ArtistEnrichmentBatchCoordinator` y Room v22. **Bug real P1 encontrado y corregido durante `S08`:** `buildInventoryUnits()` ahora ejecuta `verifySelection(sel)` sobre artwork en caché cargado de Room para que archivos corruptos/borrados pasen a `PENDING` y sean reparados por `REPAIR`. Cero fixtures en `app/src/main` ni en los 3 APKs (`normal`/`fdroid`/`playstore`). | `ArtistEnrichmentR514ScannerLabAndroidTest` (`s01_to_s10_fullRealMediaStoreScannerLabEndToEnd`, `0.374s`, `PASS_AVD`); `ArtistEnrichmentR51RealFileScanTest` conservado como unit complementaria (`1/1`). | `PASS_AVD` |
| R514-AUD05 | P2 | `ArtistEnrichmentLiveProviderTest` consultaba directamente el gateway (sin flujo coordinado, sin `ArtworkStore`, sin caso negativo estricto y sin `REPAIR` real). | Nueva suite opt-in `ArtistEnrichmentR514LiveE2EAndroidTest` (`-e michiLiveProviders true`, DB aislada `r514_e49_live.db` + `ArtistArtworkCoordinator` aislado) con los 3 escenarios completos `L01` (`Midnight Oil`), `L02` (`Talk Talk` — estricto `NO_P18`, ya que `A Flock Of Seagulls` ahora devuelve `bio=SUCCESS, portrait=SUCCESS` en vivo), y `L03` (corrupción controlada del JPEG de `Midnight Oil` a 4 bytes → `REPAIR` real). Nota honesta: el smoke `ArtistEnrichmentLiveProviderTest` corrido 15 s después dio 1/2 (`A Flock Of Seagulls` PASS, `Midnight Oil` HTTP 503 transitorio real de MusicBrainz → `ArtistProviderQuotaException`). | `L01` PASS (`12.828s`, `mbid=05072650-4b05-4e8b-83d0-dba2576e306a`, `480,729B` JPEG, `sha256=75f5e502...beef65`), `L02` PASS (`6.399s`, `mbid=a74f43e4-50c4-4b19-a2ce-c05ce9bccb03`, `NO_P18`), `L03` PASS (`2.813s`, JPEG restaurado exacto `sha256=75f5e502...beef65`). | `LIVE_VALIDATED` (3/3 `L01–L03`; smoke 1/2 MB 503 transitorio documentado) |

---

## 2. Evidencia de pruebas `Q01–Q14`, `M01–M14`, `X01–X12`, `S01–S10`, `L01–L03`

### 2.1 Gate A — Cuotas (`Q01–Q14`, `ArtistEnrichmentR514QuotaTest` 11/11 + UI AVD)
| ID | Prueba | Resultado | Estado |
|---|---|---|---|
| Q01 | `q01_discoveryInQuota_unifyRunsWithZeroNetworkCalls` | UNIFY completa con 0 llamadas de red aunque `MusicBrainz` esté en cooldown | `PASS_CONTROLLED` |
| Q02 | `q02_wikipediaLimited_artworkContinuesIndependently` | Artwork avanza con `Wikipedia` en espera | `PASS_CONTROLLED` |
| Q03 | `q03_twoRoutesSharingMusicBrainzBudget_bothRespectSameBlock` | OkHttp real 429 + `Retry-After: 90` bloquea segunda llamada antes del interceptor y ambas sesiones | `PASS_CONTROLLED` |
| Q04 | `q04_discoverySkippedByQuota_neverMarkedCompleted` | Estado `PAUSED_QUOTA`, `deferredTasksCount=1`, nunca falso `COMPLETED` | `PASS_CONTROLLED` |
| Q05 | `q05_q12_partialDeferredWork_resumesOnlyPendingAfterExpiry` | Resumen parcial honesto (`QUOTA_WAIT` en A, `READY` en B) | `PASS_CONTROLLED` |
| Q06 | `q06_q11_newInstanceAfterProcessDeath_zeroPrematureCallsAndRepeatedResumeSafe` | Reapertura fría con nueva instancia DB/coordinador: 0 llamadas prematuras | `PASS_CONTROLLED` |
| Q07 | `q07_parseRetryAfter_seconds_httpDate_invalid_overflow_andClockRegressionGuard` | Delta-seconds, overflow, inválidos, RFC 1123/850/`asctime`, salto atrás de reloj, OkHttp `ArtworkHttp` 503 | `PASS_CONTROLLED` |
| Q08 | `q08_concurrentRecordQuota_keepsMonotonicMaximum` | Conserva piso máximo concurrente (`now + 120_000ms`) | `PASS_CONTROLLED` |
| Q09 | `q09_quotaExpiresButConsentExpiredOrRootChanged_doesNotCallNetwork` | Cuota vencida no salta puertas de consentimiento o raíz | `PASS_CONTROLLED` |
| Q10 | `q10_healthyProfileRefreshHitsQuota_preservesPriorBio` | Biografía sana previa preservada | `PASS_CONTROLLED` |
| Q11 | `q06_q11_newInstanceAfterProcessDeath_zeroPrematureCallsAndRepeatedResumeSafe` | Reanudaciones manuales repetidas antes del plazo: 0 llamadas extra | `PASS_CONTROLLED` |
| Q12 | `q05_q12_partialDeferredWork_resumesOnlyPendingAfterExpiry` | Tras expirar cuota, ejecuta solo pendiente (A), no repite B | `PASS_CONTROLLED` |
| Q13 | `q13_q14_retryFieldAndSnapshotFieldsReflectDurableQuotaAndKeepLocalEnabled` | `retryField` respeta la misma autoridad durable | `PASS_CONTROLLED` |
| Q14 | `q13_q14_*` + `ArtistEnrichmentR51UiE2EAndroidTest.r514_q14_and_x12_quotaBannerAndAmbiguousLegacyExclusionCardUi` | Banner `artist_batch_quota_status` visible con progreso y acciones locales activas | `PASS_AVD` |

### 2.2 Gate B — Integridad de unificación local (`M01–M14`, `ArtistEnrichmentR514LocalMergeTest` 11/11 + 2-PID AVD)
| ID | Prueba | Resultado | Estado |
|---|---|---|---|
| M01 | `m01_cancelBeforeMutation_zeroIdentityChanges` | 0 cambios de identidad al cancelar antes de mutar | `PASS_CONTROLLED` |
| M02 | `m02_interruptAfterApprovedBeforeMerge_resumesWithoutSecondApproval` | Reanuda sin segunda aprobación colectiva | `PASS_CONTROLLED` |
| M03 | `m03_m04_failAfterMergeBeforeBookkeeping_singleTxRollsBackAtomically` | Rollback atómico en transacción única sin merge duplicado | `PASS_CONTROLLED` |
| M04 | `m03_m04_failAfterMergeBeforeBookkeeping_singleTxRollsBackAtomically` | No sobrevive `APPLIED` sin journal aplicado | `PASS_CONTROLLED` |
| M05 | `m05_generationChangeDuringCommit_abortsAtomically` | Generación obsoleta aborta atómicamente | `PASS_CONTROLLED` |
| M06 | `ArtistEnrichmentR514ProcessKillLocalMergeAndroidTest` (API 31) | Sesión `aes_b6954256-07a9-4085-bc12-960fb048f1a1`, unidad `lgrp_b2afdc39d85b153a`, `PID1=20961` → `am force-stop` (`pidof` vacío) → Fase 2 nuevo PID (`0.104s`), reconciliado `APPROVED` → `APPLIED` + undo reversible | `PASS_AVD` |
| M07 | `m07_repeatResumeAndRestoreThreeTimes_idempotentSingleMerge` | 3× reanudación/restore = 1 solo merge efectivo | `PASS_CONTROLLED` |
| M08 | `m08_m14_undoWithoutValidJournalOrAfterConflict_neverReportsUndone` | Fallo/conflicto/mismatch `localMergeOperationId` nunca reporta revertido | `PASS_CONTROLLED` |
| M09 | `m09_deltaUndo_preservesSubsequentIndependentBindingEdit` | Delta Undo conserva edición independiente posterior | `PASS_CONTROLLED` |
| M10 | `m10_mergeWithCtxExclusion_failRollsBackAndUndoRestoresCtx` | Fallo revierte propagación `ctx:`; undo restaura `ctx:` | `PASS_CONTROLLED` |
| M11 | `m11_twoSessions_lateCancelOfFirstDoesNotAlterSecond` | Cancelación tardía de sesión 1 no altera sesión 2 | `PASS_CONTROLLED` |
| M12 | `m12_externalMbidApprovalAfterInterruption_noDuplicateGroups` | Sin grupos huérfanos ni duplicados en ruta externa | `PASS_CONTROLLED` |
| M13 | `m13_historicalInconsistentAppliedUnit_reconcilesByOperationIdOrFlagsConflict` | Reconciliación determinista o degradación explícita a `PENDING` sin `mergeJournalId` | `PASS_CONTROLLED` |
| M14 | `m08_m14_*` + UI `ArtistBatchDurablePanel` | Contadores y botón de deshacer coherentes con Room | `PASS_CONTROLLED` |

Regresión adicional two-PID `R513-09`: `ArtistEnrichmentR513ProcessKillAndroidTest` (`SciR3Api31`) — sesión `aes_0d4d40fd-ed66-4e04-866d-4e14c081ceeb`, `PID1=21093` → `am force-stop` (`pidof` vacío) → Fase 2 nuevo PID (`0.061s`), PNG SHA-256 `02a3e298f1533f62558c58e4c70edcab9af5a50d62d925fd5390942020fb0fb8` preservado (`PASS_AVD`).

### 2.3 Gate C — Exclusiones históricas y homónimos (`X01–X12`, `ArtistEnrichmentR514LegacyExclusionsTest` 9/9 + UI AVD)
| ID | Prueba | Estado |
|---|---|---|
| X01 | `x01_existingIdMbidExclusionsPreservedAcrossNewSession` | `PASS_CONTROLLED` |
| X02 | `x02_unambiguousLegacyCreditMigratesToIdAndDeactivatesGlobalRow` | `PASS_CONTROLLED` |
| X03 | `x03_x12_ambiguousHomonymsStayUnresolved_andUiResolvesOnlySelectedUnit` | `PASS_CONTROLLED` |
| X04 | `x04_orphanLegacyCreditWithoutHistory_notGuessedOrDeleted` | `PASS_CONTROLLED` |
| X05 | `x05_x06_ctxTrackOverlapContinuityPreservesSameArtist_andIsolatesReusedPath` | `PASS_CONTROLLED` |
| X06 | `x05_x06_ctxTrackOverlapContinuityPreservesSameArtist_andIsolatesReusedPath` | `PASS_CONTROLLED` |
| X07 | `x07_librariesAAndB_strictlyIsolated` | `PASS_CONTROLLED` |
| X08 | `x08_x09_explicitReenableBeatsOlderExclusion_andReconcileIsIdempotent` | `PASS_CONTROLLED` |
| X09 | `x08_x09_explicitReenableBeatsOlderExclusion_andReconcileIsIdempotent` | `PASS_CONTROLLED` |
| X10 | `x10_mergeWithOldCtxExclusion_undoRestoresUntouchedCtxAndPreservesNewerHeroEdit` | `PASS_CONTROLLED` |
| X11 | `x11_scale200Credits_reconcilesQuicklyWithoutCrossLeaks` | `PASS_CONTROLLED` |
| X12 | `x03_x12_*` + `ArtistEnrichmentR51UiE2EAndroidTest.r514_q14_and_x12_quotaBannerAndAmbiguousLegacyExclusionCardUi` | `PASS_AVD` |

### 2.4 Gate D — Laboratorio real del escáner MediaStore (`S01–S10`, `ArtistEnrichmentR514ScannerLabAndroidTest` 1/1 en `0.374s`)
Fixtures bajo `app/src/androidTest/assets/r514_scanner_lab/` (manifest SHA-256 verificado, 100 % decodificables por `flac -t` / `ffprobe`): `local_verified_a.flac`, `variant_plain.flac`, `variant_accent.flac`, `homonym_uk.flac`, `homonym_us.flac`, `swap_replacement.flac`, `multi_credit_id3.mp3` (ID3v2.4 `TXXX`).
- `S01`–`S10` ejecutados extremo a extremo sobre `MediaStore.Audio.Media.EXTERNAL_CONTENT_URI`, `LocalMediaRepository.fetchTracksResult()` sin modificar, `groupAlbumsFromTracks`, `planArtistBatchCatalogue`, `buildRealArtistBatchSources`, `LocalArtistTagProbe`, `ArtistEnrichmentBatchCoordinator` y Room v22: **`PASS_AVD`**.
- `S08` detectó y motivó el fix real en `ArtistEnrichmentBatchCoordinator.buildInventoryUnits()` (`verifySelection(sel)`).
- `S10` limpió fixtures MediaStore y validó reescaneo con instancia fresca `LocalMediaRepository(context)` sin residuos.
- Higiene de distribución: `app-normal-debug.apk`, `app-fdroid-debug.apk`, `app-playstore-debug.apk` reportan **0** entradas `r514_scanner_lab`; `app/src/main` reporta **0** coincidencias.

### 2.5 Gate E — Proveedores externos reales `E49` (`L01–L03`, `ArtistEnrichmentR514LiveE2EAndroidTest`, `skip=false`)
| ID | Caso | Evidencia | Estado |
|---|---|---|---|
| L01 | `l01_positiveVerifiedPublicArtist_midnightOil` (`Midnight Oil`) | `12.828s`, `mbid=05072650-4b05-4e8b-83d0-dba2576e306a`, `bioStatus=READY` (399 chars), `portraitStatus=READY` (`COMMONS_P18`, `480,729B` JPEG, `sha256=75f5e502861482e67f827569229eabe8394b3affa4d4e3187ab68851c9beef65`), captura `l01_positive_midnight_oil.png` (`42,822B`). | `LIVE_VALIDATED` |
| L02 | `l02_strictVerifiedNegativeOutcome_mustFailOnSuccessOrTransientError` (`Talk Talk`) | `6.399s`, `mbid=a74f43e4-50c4-4b19-a2ce-c05ce9bccb03`, `bioOutcome=SUCCESS`, `portraitOutcome=NO_P18` (cambio documentado: `A Flock Of Seagulls` devolvió `bio=SUCCESS, portrait=SUCCESS` el 2026-12-28 y falló estrictamente el control L02). Captura `l02_verified_negative_talk_talk.png` (`43,038B`). | `LIVE_VALIDATED` |
| L03 | `l03_realRepairAfterCorruptingCachedArtwork` | `2.813s`, JPEG de `Midnight Oil` truncado a 4 bytes → `REPAIR` real del coordinador restauró exacto `480,729B` JPEG (`sha256=75f5e502861482e67f827569229eabe8394b3affa4d4e3187ab68851c9beef65`), bio intacta. Captura `l03_repaired_midnight_oil.png` (`42,822B`). | `LIVE_VALIDATED` |
| Smoke | `ArtistEnrichmentLiveProviderTest` (espaciado 15 s tras L02) | **1/2 PASS**: `flockOfSeagullsRecordsALegitimatePortraitOutcome` PASS; `midnightOilHasAVerifiableBiographyAndClassifiedPortrait` hit HTTP 503 transitorio real de MusicBrainz (`ArtistProviderQuotaException`). No reintentado para respetar cuota. | `PARTIAL` (transitorio externo) |

---

## 3. Auditorías independientes DeepSeek readonly

- **#1 Diseño Fase 0 (`20261228-230612-637ced`, `deepseek/deepseek-flash`, `$0.016988`, `changed_files: none`):** revisión previa a escritura sobre `eb792b74`.
- **#2 Auditoría delta final (`20261228-234217-4b148e`, `deepseek/deepseek-flash`, `$0.033708`, `changed_files: none`):** reportó 1 P1 (`reconcileLocalMergeUnits` debía comprobar `localMergeOperationId` incluso con `mergeJournalId` presente y degradar `APPLIED` ante conflicto) y 4 P2/INFO (check `opId` en `undoLocalMerge`, `preloadUnitsByNormCredit` en `downloadFieldsForUnit`, estrictez de identidad nula en `reconcileLegacyCreditExclusions`, y fechas HTTP RFC 850/`asctime`). **Los 5 hallazgos fueron corregidos** y cubiertos por tests (`DEFAULT_QUOTA_FALLBACK_MS=15_000L` se preserva como cooldown conservador cuando falta `Retry-After`, separado en R5.1.4 final del reintento en línea vía `parseExplicitRetryAfterMs`).

---

## 4. Validación amplia final (`gradle-run` `d36ae76a05d631448e88abe790e70b8d`, run `0027.log`)

- `:data:testDebugUnitTest`: **181 suites / 1.166 tests / 0 fail / 0 err / 0 skip**
- `:core:testDebugUnitTest`: **132 suites / 1.190 tests / 0 fail / 0 err / 0 skip**
- `:app:testNormalDebugUnitTest`: **693 suites / 5.399 tests / 0 fail / 0 err / 10 skip** (exclusivamente labs opt-in Home/Pairing)
- `:app:testFdroidDebugUnitTest`: **693 suites / 5.399 tests / 0 fail / 0 err / 10 skip** (exclusivamente labs opt-in Home/Pairing)
- **TOTAL:** **1.699 suites / 13.154 tests / 0 fail / 0 err / 20 skip opt-in** (0 skips en Artist Enrichment)
- `lintNormalDebug`, `assembleNormalDebug`, `assembleFdroidDebug`, `assemblePlaystoreDebug`, `compileNormalDebugAndroidTestKotlin`, `compileFdroidDebugAndroidTestKotlin`: **PASS** (`exit_status=0`, `1999.666s`, 0 warnings Kotlin).
- Checks estáticos: `git diff --check` OK, `data/schemas/` diff **0 líneas**, `tools/check_settings_architecture.py` PASS.

---

## 5. Matriz consolidada `E01`–`E66`

Las 66 filas base de `ARTIST_ENRICHMENT_R5_1_2_E01_E66_MATRIX.md` + deltas `R5.1.3` permanecen vigentes y se actualizan con evidencia R5.1.4:

| ID | Caso | Estado R5.1.4 | Evidencia principal |
|---|---|---|---|
| E01 | Abrir/cerrar Centro, pestañas, cancelar sin red | `PASS_AVD` | `ArtistBatchCenterHostTest`, `ArtistEnrichmentR51UiE2EAndroidTest` |
| E02 | CTA principal catálogo A hasta ficha | `PASS_AVD` | `ArtistEnrichmentR51UiE2EAndroidTest.primaryCta_catalogA_*` |
| E03 | Modos distintos (`INTELLIGENT`, `IDENTIFY`, `UNIFY`, `DOWNLOAD`, `UPDATE`, `REPAIR`, `COMPLETE_NEW`) | `PASS_CONTROLLED` | `ArtistEnrichmentR51ScaleAndMatrixTest`, `R512CorrectiveTest`, `R514QuotaTest.q01_*` |
| E04 | Entrada desde ficha/Biblioteca y conjunto autorizado exacto | `PASS_AVD` | `ArtistBatchCenterHost.kt`, `ArtistEnrichmentR51UiE2EAndroidTest` |
| E05 | Registros heredados sin propietario, idempotencia, archivos intactos | `PASS_AVD` | `ArtistEnrichmentR514ScannerLabAndroidTest` (`S01–S10`) + `R51RealFileScanTest` |
| E06 | Fuente read-only / SAF revocado sin poda | `PASS_AVD` | `ArtistEnrichmentR514ScannerLabAndroidTest` (`S03`) + `R51RealFileScanTest` |
| E07 | Biblioteca concreta frente a Todas con un dueño | `PASS_AVD` | `ArtistBatchCenterHost.kt` (`durableScopeKey`) |
| E08 | Dos dueños locales + fuente read-only aislados | `PASS_AVD` | `R514ScannerLabAndroidTest`, `R51ScaleAndMatrixTest` |
| E09 | Recopilaciones y colaboraciones sin dividir por signo | `PASS_CONTROLLED` | `ArtistIdentityResolutionEngine`, `R51ScaleAndMatrixTest` |
| E10 | Unicode NFC/NFD, `Björk`, `Sigur Rós`, japonés y árabe | `PASS_CONTROLLED` | `R51ScaleAndMatrixTest`, `R51P0FixesTest.p0_4_*` |
| E11 | Colisión tras normalización sin fusión automática | `PASS_CONTROLLED` | `R51CatalogABTest.catalogA_countertest_*` |
| E12 | Artistas grandes (24/25/500 pistas, 25 álbumes) sin recorte | `PASS_CONTROLLED` | `R51ScaleAndMatrixTest.catalogC_boundarySizesAndLargeArtist_*` |
| E13 | MBID de artista válido sin recording/release | `PASS_CONTROLLED` | `R51CatalogABTest.catalogB_*` |
| E14 | Sin MBID con discografía única vs rol incompatible | `PASS_CONTROLLED` | `R51CatalogABTest`, `R51P0FixesTest.p0_1_*` |
| E15 | Orden irrelevante + truncamiento/empate conservan incertidumbre | `PASS_CONTROLLED` | `R51P0FixesTest.p0_1_*` |
| E16 | 4 causas distinguibles de lectura de tags | `PASS_CONTROLLED` | `ArtistBatchSourceBuilder.kt`, `ArtistEnrichmentBatchCoordinator.kt` |
| E17 | Homónimos con mismo literal en una biblioteca aislados por álbum | `PASS_AVD` | `R514ScannerLabAndroidTest` (`S04`), `R51CatalogABTest`, `R51P0FixesTest` |
| E18 | Validación estricta de MBID externo | `PASS_CONTROLLED` | `ArtistEnrichmentBatchCoordinator.confirmManualCandidate` |
| E19 | Aprobar A con nombre preferido, 2 alias y 4 pistas | `PASS_AVD` | `R51CatalogABTest`, `ArtistEnrichmentR51UiE2EAndroidTest` |
| E20 | Unir A offline (`UNIFY`), reabrir, acreditar luego manteniendo ID interno | `PASS_CONTROLLED` | `R512CorrectiveTest.ae01_*`, `R514LocalMergeTest` |
| E21 | Veto «Mantener separados» persistente | `PASS_CONTROLLED` | `R51ScaleAndMatrixTest.matrix_*` |
| E22 | Aprobación colectiva de grupos independientes y exclusión | `PASS_CONTROLLED` | `R512CorrectiveTest.ae02_*`, `R513CorrectiveTest.r513_02_*` |
| E23 | Aplicar, deshacer y repetir deshacer idempotente | `PASS_CONTROLLED` | `R514LocalMergeTest.m07_*`, `R512CorrectiveTest.ae01_*` |
| E24 | Delta Undo conservando ediciones manuales posteriores | `PASS_CONTROLLED` | `R514LocalMergeTest.m09_*`, `R514LegacyExclusionsTest.x10_*`, `R513CorrectiveTest.r513_04_*` |
| E25 | Conflictos de retratos/nombres manuales sin sobrescritura | `PASS_CONTROLLED` | `ArtistEnrichmentBatchCoordinator.downloadFieldsForUnit` (`PROTECTED_MANUAL`) |
| E26 | Catálogo B exacto (44 créditos, 33 perfiles, 96→97, 2 ausencias) + Anexo A Python | `PASS_CONTROLLED` | `R51CatalogABTest` + `comprobar_catalogo_b.py` |
| E27 | Catálogo C (600 identidades, 0 clics de página, TTL) | `PASS_CONTROLLED` | `R51ScaleAndMatrixTest.catalogC_600Identities_*`, `R513CorrectiveTest.r513_10_*` |
| E28 | Confirmados descargan antes de resolver propuestas pendientes | `PASS_CONTROLLED` | `R51ScaleAndMatrixTest.catalogE_*` |
| E29 | Doble toque / cancelación de scope UI no duplica ni aborta ejecución | `PASS_CONTROLLED` | `R51P0FixesTest.p0_5_*` |
| E30 | Pausa/reanudación ante red no permitida y cuota | `PASS_CONTROLLED` | `R514QuotaTest.q01_*`–`q13_*`, `R512CorrectiveTest.ae02_*` |
| E31 | Consentimiento caducado no se renueva silenciosamente; cambio de propuesta | `PASS_AVD` | `R513CorrectiveTest.r513_01_*`, `R514QuotaTest.q09_*`, `R51UiE2EAndroidTest` |
| E32 | Cambio de biblioteca o raíz durante ejecución / reanudación | `PASS_CONTROLLED` | `R512CorrectiveTest.ae04_*`, `R514QuotaTest.q09_*` |
| E33 | Cancelación en mitad de red/escritura cerca resultados obsoletos | `PASS_CONTROLLED` | `R513CorrectiveTest.r513_07_*`, `R514LocalMergeTest.m01_*`, `m05_*`, `m11_*` |
| E34 | Reapertura fría en disco sin red y sin dobles commits (two-PID) | `PASS_AVD` | `R514ProcessKillLocalMergeAndroidTest` (`M06`) + `R513ProcessKillAndroidTest` (`R513-09`) |
| E35 | Historial heredado solo lectura sin restaurar permisos | `PASS_AVD` | `ArtistBatchCenterHostTest` |
| E36 | Revisión de época, revisión de catálogo, biblioteca ajena y permisos | `PASS_CONTROLLED` | `R512CorrectiveTest.ae04_*`, `R513CorrectiveTest.r513_01_*` |
| E37 | Aislamiento HTTP por campo autorizado | `PASS_CONTROLLED` | `R512CorrectiveTest.ae05_*` |
| E38 | Ausencias diferenciadas (`NO_IDENTITY`, `NO_SITELINK`, `NO_TEXT`, `NO_IMAGE`) | `PASS_CONTROLLED` | `R51CatalogABTest`, `R514LiveE2EAndroidTest.l02_*` (`NO_P18`) |
| E39 | HTTP 429/503 `Retry-After` y errores aislados sin falso «sin fuente» | `PASS_CONTROLLED` | `R514QuotaTest.q03_*`, `q07_*`, `ArtistEnrichmentNetworkTest` (7/7) |
| E40 | Reintento selectivo exclusivo de `C32/hero` | `PASS_CONTROLLED` | `R51CatalogABTest` + `comprobar_catalogo_b.py` |
| E41 | Validación real de bytes/formato PNG/JPEG de imagen | `PASS_CONTROLLED` | `R51CatalogABTest`, `R514LiveE2EAndroidTest` (`480,729B` SHA-256) |
| E42 | Protección de manual frente a automático en reparación | `PASS_CONTROLLED` | `ArtistEnrichmentBatchCoordinator.downloadFieldsForUnit` (`PROTECTED_MANUAL`) |
| E43 | Referencias compartidas / mirroring sin duplicar bytes | `PASS_CONTROLLED` | `R51P0FixesTest.p0_4_*`, `Migration20To21Test` |
| E44 | Fallo de refresco (excepción o estructurado) preserva biografía y `savedAtMs` | `PASS_CONTROLLED` | `R514QuotaTest.q10_*`, `R512CorrectiveTest.ae06_*` |
| E45 | Integración mosaico/ficha/búsqueda/Atlas sin romper audio | `PASS_AVD` | `R51P0FixesTest`, `R51UiE2EAndroidTest` |
| E46 | Aislamiento de homónimos en tarjetas y búsqueda | `PASS_CONTROLLED` | `R51P0FixesTest.p0_4_*`, `R514LegacyExclusionsTest.x03_*` |
| E47 | Accesibilidad / touch targets ≥48dp / pestañas | `PARTIAL` (`PASS_AVD` controlado; validación física en `E50`) | `ArtistBatchDurablePanel.kt`, `R51UiE2EAndroidTest` |
| E48 | Migraciones catálogo D (v20→v21→v22) conservando datos | `PASS_CONTROLLED` | `Migration20To21Test`, `Migration21To22Test` (sin bump v22) |
| E49 | Proveedores públicos reales (`michiLiveProviders=true`) | `LIVE_VALIDATED` (`L01–L03` 3/3; smoke `1/2` transitorio MB 503) | `ArtistEnrichmentR514LiveE2EAndroidTest` (`skip=false`) |
| E50 | Recorrido completo en teléfono físico autorizado | `PENDING_PHYSICAL_VALIDATION` | Protocolo §6 (requiere autorización de Cristian) |
| E51 | Privacidad de títulos y consultas por campo en transporte | `PASS_CONTROLLED` | `R512CorrectiveTest.ae05_*`, `R51ScaleAndMatrixTest` |
| E52 | Sesión mixta E (M2 antes de M3, M3 bio espera cuota MB, M6 en espera) | `PASS_CONTROLLED` | `R51ScaleAndMatrixTest.catalogE_*` (alineado a R5.1 §15.5 + Q03) |
| E53 | Aplazar / descartar / veto persistentes e independientes | `PASS_CONTROLLED` | `R51ScaleAndMatrixTest` |
| E54 | Sin fusiones transitivas entre grupos incompatibles | `PASS_CONTROLLED` | `ArtistEnrichmentBatchCoordinator.groupReliableProposals` |
| E55 | Artista de 1 canción sin MBID vs incompatible | `PASS_CONTROLLED` | `ArtistIdentityResolutionEngine.classify`, `R51P0FixesTest.p0_1_*` |
| E56 | Reutilización de ruta/URI por otro artista no contamina identidad | `PASS_AVD` | `R514ScannerLabAndroidTest` (`S07`), `R514LegacyExclusionsTest.x06_*` |
| E57 | Reescaneo incremental idempotente sin repetir catálogo | `PASS_AVD` | `R514ScannerLabAndroidTest` (`S06`, `S10`) |
| E58 | Cambio de conjunto/revisión en propuesta abierta exige re-aprobación | `PASS_CONTROLLED` | `R512CorrectiveTest.ae04_*` |
| E59 | Revocación / aislamiento entre bibliotecas concurrentes | `PASS_CONTROLLED` | `R514LegacyExclusionsTest.x07_*`, `R514LocalMergeTest.m11_*` |
| E60 | Respuesta tardía tras cambio de generación cercada | `PASS_CONTROLLED` | `R514LocalMergeTest.m05_*`, `R513CorrectiveTest.r513_07_*` |
| E61 | Nueva consulta válida tras ausencia previa | `PASS_CONTROLLED` | `ArtistEnrichmentBatchCoordinator.retryField` |
| E62 | Cuota, reloj y reinicio no adelantan reintentos ni extienden permisos | `PASS_CONTROLLED` | `R514QuotaTest.q06_*`, `q07_*`, `q09_*`, `R51ScaleAndMatrixTest.catalogE_*` |
| E63 | Espacio insuficiente pausa limpiamente sin pérdida de confirmaciones | `PASS_CONTROLLED` | `R51ScaleAndMatrixTest.matrix_*` |
| E64 | Reparación automática sin tocar manual | `PASS_AVD` | `R514ScannerLabAndroidTest` (`S08`), `R514LiveE2EAndroidTest.l03_*` |
| E65 | Exclusión por campo sobrevive a nuevas sesiones, reinicio, merge/undo y ambigüedad | `PASS_CONTROLLED` | `R514LegacyExclusionsTest` (`X01–X12`) + `R51UiE2EAndroidTest` (`X12`) |
| E66 | Verificador Anexo A detecta `track_album` alterado, foto perdida y transferencia duplicada | `PASS_CONTROLLED` | `R51CatalogABTest` + `comprobar_catalogo_b.py` |

**Resumen numérico honesto (66 filas):**
- **64/66** filas con acreditación de software / AVD / live (`PASS_CONTROLLED`, `PASS_AVD`, `LIVE_VALIDATED`).
- **1/66** `PARTIAL` (`E47`: controles y layout verificados en AVD; falta validación física con escala de texto y TalkBack real).
- **1/66** `PENDING_PHYSICAL_VALIDATION` (`E50`: requiere autorización expresa para el teléfono de Cristian).

---

## 6. Protocolo de validación física `E50` (pendiente de autorización de Cristian)

1. Confirmar autorización expresa del propietario antes de instalar o tocar el Xiaomi personal.
2. Instalar únicamente el APK correspondiente al SHA final de `master` con `CI 9/9 success` (verificando checksum SHA-256).
3. Seleccionar una biblioteca de prueba o biblioteca real en modo lectura de diagnóstico, incluyendo artistas ya confirmados, nuevos, homónimos y con campos incompletos.
4. Ejecutar: inicio → aprobación colectiva → exclusiones → enriquecimiento real → interrupción/cierre y reapertura → navegación a ficha → reparación → progreso → cancelación → deshacer unificación local.
5. Validar `E47` en pantalla física: TalkBack, targets ≥48dp, escalado tipográfico del sistema y contraste del banner de cuotas / tarjeta de exclusiones históricas ambiguas.
6. Confirmar integridad: 0 canciones duplicadas, 0 fixtures `r514_scanner_lab`, archivos musicales originales intactos (sin modificación de tags ni bytes) y cero redescargas de retratos sanos.
7. Registrar resultado, fecha, SHA/checksum de APK, capturas redactadas y cualquier defecto reproducible.
