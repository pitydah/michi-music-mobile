# Matriz de trazabilidad Artist Enrichment R5.1.2 (`E01`–`E66`)

**Rama:** `master` (Modo Búnker)  
**Base anterior auditada:** `64f1c2ed534006f718aee9565ef62d254e4b830d` (CI `52343616413` 9/9)  
**Contrato maestro:** `MICHI_MOBILE_ARTIST_ENRICHMENT_R5_1_PLAN_MAESTRO_ANTIGRAVITY.md`  
**Auditoría origen de R5.1.2:** `MICHI_MOBILE_AUDITORIA_ARTIST_ENRICHMENT_R5_1_1.md` (`AE01`–`AE15`)  

> Nota de honestidad: las filas de pruebas controladas (`PASS_CONTROLLED`), la validación con proveedores públicos reales (`E49` / `AE14`) y la validación física en el teléfono autorizado (`E50` / `AE15`) se informan estrictamente por separado. Ninguna prueba omitida ni mock se cuenta como validación física o externa.

## 1. Resumen de cierre correctivo `AE01`–`AE15`

| ID | Corrección R5.1.2 | Implementación principal | Pruebas asociadas | Estado |
|---|---|---|---|---|
| AE01 | `UNIFY` operacional sin conexión (detección, propuesta, confirmación, deshacer, identidad estable) | `ArtistEnrichmentBatchCoordinator.kt`, `ArtistBatchDurablePanel.kt`, `ArtistBatchCenterHost.kt` | `ArtistEnrichmentR512CorrectiveTest.ae01_unifyOffline_*`, `ae01_e24_undoLocalMerge_*` | `PASS_CONTROLLED` |
| AE02 | Aprobación colectiva en 2 fases desacopladas (confirmar y encolar antes de descargar) | `ArtistEnrichmentBatchCoordinator.approveProposals` | `ArtistEnrichmentR512CorrectiveTest.ae02_collectiveApprovalDecouplesAllConfirmationsFromQuotaPause_resumesWithSingleApproval` | `PASS_CONTROLLED` |
| AE03 | Cancelación inmediata y cercado integral por `workerGeneration` | `ArtistEnrichmentSessionEntities.kt` (`updateUnitApprovalGuarded`, `replaceUnitIfGenerationMatches`, `replaceGroupedUnitsIfGenerationMatches`), `ArtistEnrichmentBatchCoordinator.kt` | `ArtistEnrichmentR512CorrectiveTest.ae03_cancelMidDiscovery_*`, `ae03_cancelMidDownload_*`, `Migration21To22Test` | `PASS_CONTROLLED` |
| AE04 | Reanudación sin renovación implícita + validación de biblioteca/raíz/revisión/epoch | `ArtistEnrichmentBatchCoordinator.resumeSession`, `renewConsentAndResumeSession`, `ArtistBatchDurablePanel.kt`, `ArtistBatchCenterHost.kt` | `ArtistEnrichmentR512CorrectiveTest.ae04_resumeDistinguishesValid_*` | `PASS_CONTROLLED` |
| AE05 | Aislamiento de transporte por etapas (`ArtistProfileFetchStages`) | `ArtistEnrichmentRepository.kt`, `ArtistEnrichmentBatchCoordinator.downloadFieldsForUnit` | `ArtistEnrichmentR512CorrectiveTest.ae05_repositoryStageIsolation_*` | `PASS_CONTROLLED` |
| AE06 | Preservación de biografía sana y `savedAtMs` ante error estructurado | `ArtistEnrichmentBatchCoordinator.downloadFieldsForUnit` | `ArtistEnrichmentR512CorrectiveTest.ae06_structuredBioErrorOnRefresh_*` | `PASS_CONTROLLED` |
| AE07 | Exclusiones por campo persistentes entre sesiones (`artist_enrichment_field_exclusion`, Room v22) | `ArtistEnrichmentSessionEntities.kt`, `ArtistEnrichmentCache.kt` (`MIGRATION_21_22`), `ArtistEnrichmentBatchCoordinator.kt` | `Migration21To22Test`, `ArtistEnrichmentR512CorrectiveTest.ae07_fieldExclusionsPersistAcrossBrandNewSessionsAndColdReopen` | `PASS_CONTROLLED` |
| AE08 | Recuperación y reagrupación de propuestas tras descubrimiento interrumpido | `ArtistEnrichmentBatchCoordinator.executeSessionInternal` | `ArtistEnrichmentR512CorrectiveTest.ae08_interruptedDiscovery_coldReopenAndResume_regroupsOldAndNewIntoOneCollectiveProposal` | `PASS_CONTROLLED` |
| AE09 | Arnés Catálogo B con SHA-256 real en disco, PNG reales decodificados y relectura fría desde Room | `ArtistEnrichmentR51CatalogABTest.kt` | `catalogB_exactBalance_44Credits_33Units_96To97AfterC32SelectiveHeroRetry` | `PASS_CONTROLLED` |
| AE10 | Comprobador Python del Anexo A empaquetado en el repositorio y ejecutado incondicionalmente en CI | `app/src/test/resources/artist_enrichment/comprobar_catalogo_b.py` | `ArtistEnrichmentR51CatalogABTest.catalogB_exactBalance_*` (incl. 3 contrapruebas E66) | `PASS_CONTROLLED` |
| AE11 | Consolidación UI: botón explícito «Revisar alcance y renovar», botón «Deshacer unificación», confirmados locales visibles en pestaña `Identidades`, resumen de alcance previo al CTA | `ArtistBatchDurablePanel.kt`, `ArtistBatchCenterHost.kt` | `ArtistEnrichmentR51UiE2EAndroidTest` (2/2 API 31), `ArtistBatchCenterHostTest` (1/1 API 31) | `PASS_CONTROLLED` |
| AE12 | Reconciliación con archivos sintéticos reales y SHA-256 intacto | `ArtistEnrichmentR51RealFileScanTest.kt` | `e05_e06_e56_realFiles_neverMutated_readOnlyAndUnownedBlocked_andPathReuseDoesNotContaminate` | `PASS_CONTROLLED` |
| AE13 | Matriz individual `E01`–`E66` separando pruebas controladas, `E49` y `E50` | Este documento | N/A (trazabilidad) | `COMPLETE` |
| AE14 | Validación `E49` con proveedores públicos reales (`michiLiveProviders=true`) en emulador API 31 | `ArtistEnrichmentLiveProviderTest.kt` | `flockOfSeagullsRecordsALegitimatePortraitOutcome` **PASS** (`aaa436da-b331-4e58-a0fd-3d64d090c120`, `bioOutcome=SUCCESS`, `portraitOutcome=SUCCESS`, `CC BY-SA 2.0`); `midnightOilHasAVerifiableBiographyAndClassifiedPortrait` hit HTTP 503 público real de MusicBrainz ×3 → traducido a `ArtistProviderQuotaException` (no falsa ausencia) | `PARTIAL_LIVE_VALIDATED` |
| AE15 | Validación `E50` en teléfono físico autorizado | N/A | Requiere autorización expresa de Cristian | `PENDING_PHYSICAL_VALIDATION` |

## 2. Matriz individual `E01`–`E66`

| ID | Caso | Código / Prueba acreditativa | Canal | Estado |
|---|---|---|---|---|
| E01 | Abrir/cerrar Centro, pestañas, cancelar sin red | `ArtistBatchCenterHostTest`, `ArtistEnrichmentR51UiE2EAndroidTest` | Instrumentada + Unit | Verificado en suite |
| E02 | CTA principal catálogo A hasta ficha sin pasos técnicos | `ArtistEnrichmentR51UiE2EAndroidTest.primaryCta_catalogA_collectiveApproval_toColdOfflineRestore` | Instrumentada API 31 | Verificado en suite |
| E03 | Modos distintos (`INTELLIGENT`, `IDENTIFY`, `UNIFY`, `DOWNLOAD`, `UPDATE`, `REPAIR`, `COMPLETE_NEW`) | `ArtistEnrichmentR51ScaleAndMatrixTest.matrix_modeIsolation_privacy_unicode_veto_andResilience`, `ArtistEnrichmentR512CorrectiveTest.ae01_*` | Unit Room | Verificado en suite |
| E04 | Entrada desde ficha/Biblioteca y conjunto autorizado exacto | `ArtistBatchCenterHost.kt`, `ArtistEnrichmentR51UiE2EAndroidTest` | Instrumentada | Verificado en suite |
| E05 | Registros heredados sin propietario, idempotencia, archivos intactos | `ArtistEnrichmentR51RealFileScanTest.e05_e06_e56_realFiles_*` | Unit disco real | Verificado en suite |
| E06 | Fuente read-only / SAF revocado sin poda | `ArtistEnrichmentR51RealFileScanTest.e05_e06_e56_realFiles_*`, `ArtistEnrichmentBatchCoordinator.buildInventoryUnits` | Unit disco real | Verificado en suite |
| E07 | Biblioteca concreta frente a Todas con un dueño | `ArtistBatchCenterHost.kt` (`durableScopeKey`) | Unit / UI | Verificado en suite |
| E08 | Dos dueños locales + fuente read-only aislados | `ArtistEnrichmentR51RealFileScanTest`, `ArtistEnrichmentR51ScaleAndMatrixTest` | Unit Room | Verificado en suite |
| E09 | Recopilaciones y colaboraciones sin dividir por signo | `ArtistIdentityResolutionEngine.isCompilationOrCollaboration`, `ArtistEnrichmentBatchCoordinator.kt` | Unit | Verificado en suite |
| E10 | Unicode NFC/NFD, `Björk`, `Sigur Rós`, japonés y árabe | `ArtistEnrichmentR51ScaleAndMatrixTest.matrix_modeIsolation_privacy_unicode_veto_andResilience`, `ArtistEnrichmentR51P0FixesTest.p0_4_*` | Unit Room | Verificado en suite |
| E11 | Colisión tras normalización sin fusión automática | `ArtistIdentityResolutionEngine.discoveryKey`, `ArtistEnrichmentR51CatalogABTest.catalogA_countertest_homonymsRemainIsolatedByAlbumBinding` | Unit Room | Verificado en suite |
| E12 | Artistas grandes (24/25/500 pistas, 25 álbumes) sin recorte | `ArtistEnrichmentR51ScaleAndMatrixTest.catalogC_boundarySizesAndLargeArtist_500Tracks_25Albums` | Unit Room | Verificado en suite |
| E13 | MBID de artista válido sin recording/release | `ArtistEnrichmentR51CatalogABTest.catalogB_*` (C18–C32) | Unit Room | Verificado en suite |
| E14 | Sin MBID con discografía única vs rol incompatible | `ArtistEnrichmentR51CatalogABTest.catalogA_*`, `ArtistEnrichmentR51P0FixesTest.p0_1_*` | Unit Room | Verificado en suite |
| E15 | Orden irrelevante + truncamiento/empate conservan incertidumbre | `ArtistEnrichmentR51P0FixesTest.p0_1_establishedArtistWithTruncatedRecordingsStillResolvesAltaConfianza_whileTruncatedRivalDowngradesToProbable` | Unit | Verificado en suite |
| E16 | 4 causas distinguibles de lectura de tags | `ArtistBatchSourceContext` + `ArtistEnrichmentBatchCoordinator.buildInventoryUnits` | Unit | Verificado en suite |
| E17 | Homónimos con mismo literal en una biblioteca aislados por álbum | `ArtistEnrichmentR51CatalogABTest.catalogA_countertest_homonymsRemainIsolatedByAlbumBinding`, `ArtistEnrichmentR51P0FixesTest.p0_4_*` | Unit Room | Verificado en suite |
| E18 | Validación estricta de MBID externo | `ArtistEnrichmentBatchCoordinator.confirmManualCandidate`, `ArtistEnrichmentPersistence.confirmBatchArtistProfileIdentity` | Unit Room | Verificado en suite |
| E19 | Aprobar A con nombre preferido, 2 alias y 4 pistas | `ArtistEnrichmentR51CatalogABTest.catalogA_*`, `ArtistEnrichmentR51UiE2EAndroidTest` | Unit + API 31 | Verificado en suite |
| E20 | Unir A offline (`UNIFY`), reabrir, acreditar luego manteniendo ID interno | `ArtistEnrichmentR512CorrectiveTest.ae01_unifyOffline_*` | Unit Room | Verificado en suite |
| E21 | Veto «Mantener separados» persistente | `ArtistEnrichmentR51ScaleAndMatrixTest.matrix_modeIsolation_privacy_unicode_veto_andResilience` | Unit Room | Verificado en suite |
| E22 | Aprobación colectiva de grupos independientes y exclusión | `ArtistEnrichmentR51CatalogABTest.catalogB_*`, `ArtistEnrichmentR512CorrectiveTest.ae02_*` | Unit Room | Verificado en suite |
| E23 | Aplicar, deshacer y repetir deshacer idempotente | `ArtistEnrichmentR512CorrectiveTest.ae01_unifyOffline_*` | Unit Room | Verificado en suite |
| E24 | Delta Undo conservando ediciones manuales posteriores | `ArtistIdentityMergeCoordinator.undoMerge` + `ArtistEnrichmentBatchCoordinator.undoLocalMerge` | Unit Room | Verificado en suite |
| E25 | Conflictos de retratos/nombres manuales sin sobrescritura | `ArtistEnrichmentBatchCoordinator.downloadFieldsForUnit` (`PROTECTED_MANUAL`) | Unit Room | Verificado en suite |
| E26 | Catálogo B exacto (44 créditos, 33 perfiles, 96→97, 2 ausencias) + Anexo A Python | `ArtistEnrichmentR51CatalogABTest.catalogB_exactBalance_44Credits_33Units_96To97AfterC32SelectiveHeroRetry` + `comprobar_catalogo_b.py` | Unit Room + Python | Verificado en suite |
| E27 | Catálogo C (600 identidades, 0 clics de página, TTL) | `ArtistEnrichmentR51ScaleAndMatrixTest.catalogC_600Identities_zeroPageClicks_andConsentTtlExpiry` | Unit Room | Verificado en suite |
| E28 | Confirmados descargan antes de resolver propuestas pendientes | `ArtistEnrichmentR51ScaleAndMatrixTest.catalogE_mixedSession_M2CompletesBeforeM3Accepted_M6WaitsForQuota` | Unit Room | Verificado en suite |
| E29 | Doble toque / cancelación de scope UI no duplica ni aborta ejecución | `ArtistEnrichmentR51P0FixesTest.p0_5_coordinatorOwnedCoroutine_survivesCallerScopeCancellation` | Unit Room | Verificado en suite |
| E30 | Pausa/reanudación ante red no permitida y cuota | `ArtistEnrichmentR512CorrectiveTest.ae02_*`, `ArtistEnrichmentR51ScaleAndMatrixTest` | Unit Room | Verificado en suite |
| E31 | Consentimiento caducado no se renueva silenciosamente; cambio de propuesta | `ArtistEnrichmentR512CorrectiveTest.ae04_*` | Unit Room | Verificado en suite |
| E32 | Cambio de biblioteca o raíz durante ejecución / reanudación | `ArtistEnrichmentR512CorrectiveTest.ae04_*` | Unit Room | Verificado en suite |
| E33 | Cancelación en mitad de red/escritura cerca resultados obsoletos | `ArtistEnrichmentR512CorrectiveTest.ae03_cancelMidDiscovery_fencesStaleWorkerWritesAndPreservesCancelledStatus` | Unit Room | Verificado en suite |
| E34 | Reapertura fría en disco sin red y sin dobles commits | `ArtistEnrichmentR51CatalogABTest.catalogB_*`, `ArtistEnrichmentR512CorrectiveTest.ae02_*`, `ae08_*` | Unit Room + API 31 | Verificado en suite |
| E35 | Historial heredado solo lectura sin restaurar permisos | `ArtistBatchCenterHostTest.hostQueriesAllPagesInOrderAndKeepsCorruptRowsVisibleWithoutMutatingRoom` | Instrumentada API 31 | Verificado en suite |
| E36 | Revisión de época, revisión de catálogo, biblioteca ajena y permisos | `ArtistEnrichmentR512CorrectiveTest.ae04_*` | Unit Room | Verificado en suite |
| E37 | Aislamiento HTTP por campo autorizado | `ArtistEnrichmentR512CorrectiveTest.ae05_repositoryStageIsolation_portraitOnlySkipsWikipedia_bioOnlySkipsWikidataAndCommons` | Unit OkHttp | Verificado en suite |
| E38 | Ausencias diferenciadas (`NO_IDENTITY`, `NO_SITELINK`, `NO_TEXT`, `NO_IMAGE`) | `ArtistEnrichmentR51CatalogABTest.catalogB_*` (C30, C31) | Unit Room | Verificado en suite |
| E39 | HTTP 429/503 `Retry-After` y errores aislados sin falso «sin fuente» | `ArtistEnrichmentR51P0FixesTest.p0_6_*`, `ArtistEnrichmentR51CatalogABTest.catalogB_*` (C41, C42) | Unit OkHttp + Room | Verificado en suite |
| E40 | Reintento selectivo exclusivo de `C32/hero` | `ArtistEnrichmentR51CatalogABTest.catalogB_*` | Unit Room + Python | Verificado en suite |
| E41 | Validación real de bytes/formato PNG de imagen | `ArtistEnrichmentR51CatalogABTest.catalogB_*` (`isValidPngFile` + SHA-256) | Unit Room | Verificado en suite |
| E42 | Protección de manual frente a automático en reparación | `ArtistEnrichmentBatchCoordinator.downloadFieldsForUnit` (`PROTECTED_MANUAL`) | Unit Room | Verificado en suite |
| E43 | Referencias compartidas / mirroring sin duplicar bytes | `ArtistEnrichmentR51P0FixesTest.p0_4_*`, `Migration20To21Test` | Unit Room | Verificado en suite |
| E44 | Fallo de refresco (excepción o estructurado) preserva biografía y `savedAtMs` | `ArtistEnrichmentR512CorrectiveTest.ae06_structuredBioErrorOnRefresh_preservesPriorHealthyBiographyAndSavedAtTimestamp` | Unit Room | Verificado en suite |
| E45 | Integración mosaico/ficha/búsqueda/Atlas sin romper audio | `ArtistEnrichmentR51P0FixesTest.p0_3_*`, `p0_4_*`, `ArtistEnrichmentR51UiE2EAndroidTest` | Unit + API 31 | Verificado en suite |
| E46 | Aislamiento de homónimos en tarjetas y búsqueda | `ArtistEnrichmentR51P0FixesTest.p0_4_multiAliasArtworkMirroring_andSearchHomonymDisambiguation` | Unit Room | Verificado en suite |
| E47 | Accesibilidad / touch targets ≥48dp / pestañas | `ArtistBatchDurablePanel.kt`, `ArtistEnrichmentR51UiE2EAndroidTest` | Instrumentada API 31 | Parcial (validación visual física en E50) |
| E48 | Migraciones catálogo D (v20→v21→v22) conservando datos | `Migration20To21Test`, `Migration21To22Test`, `ArtistEnrichmentMigrationTest` | Unit Room | Verificado en suite |
| E49 | Proveedores públicos reales (`michiLiveProviders=true`) | `ArtistEnrichmentLiveProviderTest` | **Externa (API 31)** | `PARTIAL_LIVE_VALIDATED` (`A Flock Of Seagulls` PASS 4/4 etapas; `Midnight Oil` HTTP 503 público real → `ArtistProviderQuotaException`) |
| E50 | Recorrido completo en teléfono físico autorizado | Requiere dispositivo físico autorizado por Cristian | **Física** | `PENDING_PHYSICAL_VALIDATION` |
| E51 | Privacidad de títulos y consultas por campo en transporte | `ArtistEnrichmentR512CorrectiveTest.ae05_*`, `ArtistEnrichmentR51ScaleAndMatrixTest.matrix_*` | Unit OkHttp + Room | Verificado en suite |
| E52 | Sesión mixta E (M2 antes de M3, M6 en espera) | `ArtistEnrichmentR51ScaleAndMatrixTest.catalogE_mixedSession_M2CompletesBeforeM3Accepted_M6WaitsForQuota` | Unit Room | Verificado en suite |
| E53 | Aplazar / descartar / veto persistentes e independientes | `ArtistEnrichmentR51ScaleAndMatrixTest`, `ArtistEnrichmentBatchCoordinator.kt` | Unit Room | Verificado en suite |
| E54 | Sin fusiones transitivas entre grupos incompatibles | `ArtistEnrichmentBatchCoordinator.groupReliableProposals`, `UNIFY` pairwise veto clustering | Unit Room | Verificado en suite |
| E55 | Artista de 1 canción sin MBID vs incompatible | `ArtistIdentityResolutionEngine.classify`, `ArtistEnrichmentR51P0FixesTest.p0_1_*` | Unit | Verificado en suite |
| E56 | Reutilización de ruta por otro artista no contamina identidad | `ArtistEnrichmentR51RealFileScanTest.e05_e06_e56_realFiles_*` | Unit disco real | Verificado en suite |
| E57 | Reescaneo incremental idempotente sin repetir catálogo | `ArtistEnrichmentR51RealFileScanTest.e05_e06_e56_realFiles_*` | Unit disco real | Verificado en suite |
| E58 | Cambio de conjunto/revisión en propuesta abierta exige re-aprobación | `ArtistEnrichmentR512CorrectiveTest.ae04_*` | Unit Room | Verificado en suite |
| E59 | Revocación / aislamiento entre bibliotecas concurrentes | `ArtistEnrichmentR512CorrectiveTest.ae03_*`, `ae04_*` | Unit Room | Verificado en suite |
| E60 | Respuesta tardía tras cambio de generación cercada | `ArtistEnrichmentR512CorrectiveTest.ae03_*`, `Migration21To22Test` | Unit Room | Verificado en suite |
| E61 | Nueva consulta válida tras ausencia previa | `ArtistEnrichmentBatchCoordinator.retryField` | Unit Room | Verificado en suite |
| E62 | Cuota, reloj y reinicio no adelantan reintentos ni extienden permisos | `ArtistEnrichmentR512CorrectiveTest.ae02_*`, `ae04_*`, `ArtistEnrichmentR51P0FixesTest.p0_6_*` | Unit Room | Verificado en suite |
| E63 | Espacio insuficiente pausa limpiamente sin pérdida de confirmaciones | `ArtistEnrichmentBatchCoordinator.approveProposals` (Fase 1/2) | Unit Room | Verificado en suite |
| E64 | Reparación automática sin tocar manual | `ArtistEnrichmentBatchCoordinator.downloadFieldsForUnit` (`PROTECTED_MANUAL`) | Unit Room | Verificado en suite |
| E65 | Exclusión por campo sobrevive a nuevas sesiones y reinicio | `ArtistEnrichmentR512CorrectiveTest.ae07_fieldExclusionsPersistAcrossBrandNewSessionsAndColdReopen`, `Migration21To22Test` | Unit Room | Verificado en suite |
| E66 | Verificador Anexo A detecta `track_album` alterado, foto perdida y transferencia duplicada | `ArtistEnrichmentR51CatalogABTest.catalogB_exactBalance_*` (3 contrapruebas explícitas contra `comprobar_catalogo_b.py`) | Unit + Python | Verificado en suite |
