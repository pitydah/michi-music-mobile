# Matriz de trazabilidad Artist Enrichment R5.1.3 (`E01`–`E66`)

**Rama:** `master` (Modo Búnker)  
**Base anterior auditada:** `fab99850c1e04fb08663e5c382321ec4101a7291` (CI `52404428798` 9/9)  
**Contrato maestro:** `MICHI_MOBILE_ARTIST_ENRICHMENT_R5_1_PLAN_MAESTRO_ANTIGRAVITY.md`  
**Auditoría origen de R5.1.3:** `MICHI_MOBILE_AUDITORIA_ARTIST_ENRICHMENT_R5_1_2.md` (`R512-AUD01`–`R512-AUD07`, §6.1–§6.3, `R513-01`–`R513-13`)  
**Room Schema:** `ArtistEnrichmentCacheDatabase` **v22** (sin bump de esquema)

> Nota de honestidad: las filas de pruebas controladas (`PASS_CONTROLLED`), la validación con proveedores públicos reales (`E49` / `R513-12`) y la validación física en el teléfono autorizado (`E50` / `R513-13`) se informan estrictamente por separado. Ninguna prueba omitida ni mock se cuenta como validación física o externa.

## 1. Resumen de cierre correctivo `R513-01`–`R513-13`

| ID | Corrección R5.1.3 | Origen | Implementación principal | Pruebas acreditativas | Estado |
|---|---|---|---|---|---|
| R513-01 | Restauración real de permisos previos + guarda `allowBroadening` explícita + restauración de `requiresConsentRenewal` | `R512-AUD01` | `ArtistBatchCenterHost.kt`, `ArtistBatchDurablePanel.kt` (`toggleable` `Role.Checkbox`), `ArtistEnrichmentBatchCoordinator.kt` (`renewConsentAndResumeSession`, `restoreSession`) | `ArtistEnrichmentR513CorrectiveTest.r513_01_*`, `ArtistEnrichmentR51UiE2EAndroidTest.expiredConsentRenewal_restoresRestrictedPermissions_andRequiresBroadeningOptIn` (API 31) | `PASS_CONTROLLED` |
| R513-02 | Intención colectiva atómica `APPROVED`/`EXCLUDED` antes de confirmar #1 + recuperación idempotente post-crash + rollback `BatchConfirmationAbort` | `R512-AUD02` | `ArtistEnrichmentSessionEntities.kt` (`persistCollectiveApprovalIntent`), `ArtistEnrichmentBatchCoordinator.kt` (`applyApprovedUnits`, `beforeApplyApprovedUnit`), `ArtistEnrichmentPersistence.kt` (`BatchConfirmationAbort`, reutilización idempotente mismo MBID) | `ArtistEnrichmentR513CorrectiveTest.r513_02_*`, `r513_02b_crashAfterConfirmBatchIdentity_recoversIdempotentlyWithoutOrphanGroups` | `PASS_CONTROLLED` |
| R513-03 | Exclusiones con ámbito contextual `ctx:<norm>:<albumScopeHash>` (cero `credit:` desnudo), migración y desactivación al confirmar, limpieza total al reactivar | `R512-AUD03` | `ArtistEnrichmentBatchCoordinator.kt` (`contextExclusionKeys`, `identityExclusionKeys`, `propagateCtxExclusionsToIdentity`, `setFieldExcludedByUser`) | `ArtistEnrichmentR513CorrectiveTest.r513_03_*` | `PASS_CONTROLLED` |
| R513-04 | Bindings de álbum atómicos en `commitMergeAtomic` (con CAS `expectedAlbumBindingRevisions`) y Delta Undo en `undoMergeAtomic` (sin loops separados) | `R512-AUD04` | `ArtistIdentityMergeCoordinator.kt`, `ArtistIdentityEntities.kt`, `ArtistEnrichmentBatchCoordinator.kt` (`applyApprovedUnits`, `undoLocalMerge`, `confirmLocalOnly`) | `ArtistEnrichmentR513CorrectiveTest.r513_04_*`, `ArtistManualSlotJournalTest`, `ArtistIdentityResolutionAndMergeTest` | `PASS_CONTROLLED` |
| R513-05 | Cuotas centralizadas por etapa/proveedor (`discoveryQuotaUntilMs`, `profileQuotaUntilMs`, `artworkQuotaUntilMs`) en todas las rutas | `R512-AUD05` | `ArtistEnrichmentBatchCoordinator.kt` | `ArtistEnrichmentR513CorrectiveTest.r513_05_*`, `ArtistEnrichmentR51ScaleAndMatrixTest.catalogE_*` | `PASS_CONTROLLED` |
| R513-06 | `creditTracks` exactos por crédito al reagrupar + fail-closed y `protectedLegacyMbids` para grupos legacy sin `creditTracks` | `R512-AUD06` | `ArtistEnrichmentBatchCoordinator.kt` (`ArtistUnitLocalEvidencePayload`, `executeSessionInternal`, `groupReliableProposals`) | `ArtistEnrichmentR513CorrectiveTest.r513_06_*` | `PASS_CONTROLLED` |
| R513-07 | Cancelación cercada por `(sessionId, workerGeneration)` con `ActiveWorkerHandle` registrado en todas las operaciones | `R512-AUD07` | `ArtistEnrichmentBatchCoordinator.kt` (`withRegisteredWorker`, `cancelSession`, `undoLocalMerge` con `singleFlight`) | `ArtistEnrichmentR513CorrectiveTest.r513_07_*` | `PASS_CONTROLLED` |
| R513-08 | Escaneo real con contenedores FLAC binarios válidos (`fLaC` + `STREAMINFO` RFC 9639 + `VORBIS_COMMENT`) parseados por `ArtistEmbeddedTagCodec.parse` | §6.1 | `ArtistEnrichmentR51RealFileScanTest.kt` | `e05_e06_e56_realFlacFiles_parsedByCodecAndSeekableReader_neverMutated_andPathReuseIsolated` (nota: `SeekableEmbeddedTags` se valida en `:data:SeekableFlacId3v1Test`) | `PASS_CONTROLLED` |
| R513-09 | Prueba real two-PID en Android con `am force-stop` entre Fase 1 y Fase 2 verificando `Process.myPid() != phase1Pid` y SHA-256 de PNG real | §6.2 | `ArtistEnrichmentR513ProcessKillAndroidTest.kt` | Ejecutada en `SciR3Api31`: Fase 1 PID `20201` (`0.128s`, PNG SHA-256 `02a3e298...fb0fb8`) → `am force-stop` (`pidof` vacío) → Fase 2 nuevo PID (`0.059s`, `OK`) | `PASS_CONTROLLED_AVD` |
| R513-10 | `recordPageClick()` atómico (`AtomicInteger`) cableado en `selectPage(index)` | §6.3 | `ArtistBatchCenterHost.kt`, `ArtistEnrichmentBatchCoordinator.kt` | `ArtistEnrichmentR513CorrectiveTest.r513_10_*` | `PASS_CONTROLLED` |
| R513-11 | Revalidación y conciliación documental `E01`–`E66` + suites broad + CI 9/9 | §6.4 | Este documento, `MASTER_BUNKER_*.md` | Ver §2 y `gradle-run` `e5f2bdd94357d98b9eb7afc83140a120` | `COMPLETE` |
| R513-12 | Validación `E49` con proveedores públicos reales (`michiLiveProviders=true`, espaciado 15 s) en API 31 | §7 | `ArtistEnrichmentLiveProviderTest.kt` | `midnightOilHasAVerifiableBiographyAndClassifiedPortrait` **PASS** (`7.558s`, `0010.log`, `skip=False`); `flockOfSeagullsRecordsALegitimatePortraitOutcome` **PASS** (`3.782s`, `0011.log`, `skip=False`) | `LIVE_VALIDATED` |
| R513-13 | Validación `E50` en teléfono físico autorizado | §7–§9 | Requiere autorización expresa de Cristian | No ejecutada (sin instalación no autorizada en teléfono personal) | `PENDING_PHYSICAL_VALIDATION` |

## 2. Auditorías independientes DeepSeek readonly

- **Auditoría #1 (`20261228-211354-25800a`, `deepseek/deepseek-flash`, `$0.050777`, `changed_files: none`):** detectó 2 P1 y 7 P2 (rollback en `confirmBatchArtistProfileIdentity`, cuota `discovery`, orden consent-before-quota, compensaciones `undoMerge`, desactivación `ctx:`, CAS en `albumBindings`, `singleFlight` en `undoLocalMerge`, check `generation` en `cancelSession`, `protectedLegacyMbids`). **Todos resueltos.**
- **Re-auditoría delta #2 (`20261228-212223-bba67d`, `deepseek/deepseek-flash`, `$0.011417`, `changed_files: none`):** **PASS** — los 9 puntos P1/P2 verificados en código, sin nuevos P0/P1. Riesgo residual menor documentado: en `applyApprovedUnits` local, si `replaceUnitIfGenerationMatches` fallara tras `applyUnitIdentityGuarded`, una generación obsoleta podría dejar `APPLIED` con `mergeJournalId` deshecho.

## 3. Cambios clave en la matriz `E01`–`E66` respecto de R5.1.2

Las 66 filas base de `ARTIST_ENRICHMENT_R5_1_2_E01_E66_MATRIX.md` se mantienen vigentes y se fortalecen en los siguientes IDs:

| ID | Mejora / Cambio de estado en R5.1.3 | Evidencia |
|---|---|---|
| E05, E06, E56, E57 | Contenedores FLAC binarios reales (RFC 9639 `STREAMINFO` + `VORBIS_COMMENT`) parseados por `ArtistEmbeddedTagCodec.parse` + SHA-256 sin mutación | `ArtistEnrichmentR51RealFileScanTest` (PASS) |
| E20, E22, E23, E24, E26 | Intención colectiva atómica (`persistCollectiveApprovalIntent`), recuperación post-crash a mitad de Fase 1 (`r513_02`, `r513_02b`), rollback `BatchConfirmationAbort` y bindings de álbum atómicos con CAS y Delta Undo (`r513_04`) | `ArtistEnrichmentR513CorrectiveTest`, `ArtistEnrichmentR51CatalogABTest` |
| E27 | `recordPageClick()` atómico cableado realmente desde `selectPage(index)` | `ArtistBatchCenterHost.kt`, `r513_10` |
| E30, E39, E62 | Cuotas centralizadas por proveedor/etapa (`discovery`, `profile`, `artwork`) respetando política `Retry-After` sin bloquear proveedores independientes (`catalogE` 9/9) | `r513_05`, `catalogE` |
| E31, E36 | Restauración real de permisos en UI + advertencia y checkbox obligatorio `toggleable` (`Role.Checkbox`) para ampliar alcance (`allowBroadening`) | `r513_01`, `ArtistEnrichmentR51UiE2EAndroidTest` (3/3 API 31) |
| E33, E60 | `ActiveWorkerHandle(sessionId, generation, job)` verificado en cancelación + `singleFlight` en `undoLocalMerge` | `r513_07` |
| E34 | Prueba real **two-PID** en Android con `am force-stop` entre Fase 1 y Fase 2 + SHA-256 real de PNG | `ArtistEnrichmentR513ProcessKillAndroidTest` (`SciR3Api31`, OK 2/2 fases) |
| E49 | **De `PARTIAL_LIVE_VALIDATED` → `LIVE_VALIDATED` (2/2)** en ejecución espaciada de 15 s | `ArtistEnrichmentLiveProviderTest` (`0010.log` `7.558s` + `0011.log` `3.782s`, `skip=False`) |
| E50 | Mantiene `PENDING_PHYSICAL_VALIDATION` (sin instalación no autorizada en teléfono personal) | Pendiente de autorización de Cristian |
| E65 | Exclusiones por campo con ámbito contextual `ctx:<norm>:<albumScopeHash>` sin fuga entre homónimos, migración/desactivación al confirmar y limpieza al reactivar | `r513_03` |
