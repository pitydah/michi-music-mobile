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

---

## 5. Cierre Residual `P01`–`P07` (Delta `ca44fdab` — R5.1.5 E4)

**Base de auditoría:** `ca44fdabbe34387f9e5815e8882065ff380b9e72` (CI `52631524639` 9/9 `success`)
**Room Schema:** `ArtistEnrichmentCacheDatabase` **v22** (`git diff data/schemas/` = **0 líneas**, solo `@Query activeOrRecoverableSessions` añadido en `ArtistEnrichmentSessionDao`)
**Seguridad estática:** `MAIN_SRC_FIXTURE_HITS=0`, `APK_FIXTURE_HITS=0` en `normalDebug` / `fdroidDebug` / `playstoreDebug`, `git diff --check` limpio, `actionlint` limpio, `gitleaks stdin` 0 leaks (~186 KB escaneados).

### 5.1 Trazabilidad `P01`–`P07`

| ID | Prioridad | Corrección aplicada | Pruebas acreditativas | Estado |
|---|---|---|---|---|
| `P01` | P0 | `buildScopedArtistBatchSources` (`ArtistBatchSourceBuilder.kt`) + `startOrReuseScopedComparisonUnit` / `launchScopedComparisonDiscovery` (`ArtistEnrichmentBatchCoordinator.kt`) + `ae_standalone_search_confirm` (`ArtistBatchCenterHost.kt`): búsqueda en MusicBrainz desde Comparador estrictamente acotada al par/grupo, sin ampliar al catálogo, sin mutar `selectedRunMode`, respetando `allowSendTitlesForDisambiguation` y abortando con 0 red si cambió el catálogo. | `ArtistEnrichmentP01P05ClosureTest.t01_*`, `t02_*`; `ArtistEnrichmentP06P07ClosureTest.ds04_ds07_ds10_*`. | `PASS_CONTROLLED` |
| `P02` | P0 | Compuerta única `authorizeDiscoveryRetry(...)` en `retryFailedDiscoveryUnits`, `retrySingleDiscoveryUnit` y defensa en profundidad dentro de `discoverAndClassifySingleCredit`; evaluación multi-crédito `discoverUnitAcrossCredits(...)` preservando exclusiones y rechazando `CONTEXT_INVALIDATED` / `allowIdentifyPending = false` / `UNIFY` / raíz o TTL vencido. | `ArtistEnrichmentP01P05ClosureTest.t03_t04_t05_*`, `t06_*`; `ArtistEnrichmentP06P07ClosureTest.ds03_ds05_*`. | `PASS_CONTROLLED` |
| `P03` | P0 | `confirmManualCandidateWithOutcome` con paridad estricta `sourceReadOnly \|\| !hasVerifiedLocalOwner`, rechazo de vetos por pares en grupos 3+, `userManualUnverified = true` en `ArtistEnrichmentPersistence.kt` (`origin/provenance = USER_MANUAL_SELECTION`, `evidenceLevel = NONE` cuando falta corroboración independiente; sin promoción falsa a verificado). | `ArtistEnrichmentP01P05ClosureTest.t07_t08_*`; `ArtistEnrichmentP06P07ClosureTest.r2_02_r2_03_*`. | `PASS_CONTROLLED` |
| `P04` | P0 | Resultado tipado `ArtistDecisionCommitOutcome` (`Persisted` / `Rejected` / `Uncertain`); `launchConfirmManualCandidate` y `launchConfirmLocalOnly` notifican fuera de `finally` (`CancellationException` propagada); el Comparador cierra solo en `Persisted`; acciones standalone `onDefer` / `onDismissSuggestion` persisten vía `persistStandalonePairDecision` sin escaneo ni red. | `ArtistEnrichmentP01P05ClosureTest.t09_t10_*`, `t20_*`; `ArtistBatchCenterHost.kt`. | `PASS_CONTROLLED` |
| `P05` | P0 | `@Query activeOrRecoverableSessions(terminalStatuses)` sin `LIMIT 20`; detección de solapamiento cross-mode/cross-scope (`All` ↔ `One`) con `ArtistPendingScopeConflict` y diálogo `"Continuar revisión"` / `"Revisar el cambio de alcance"`; confirmación explícita para `"Iniciar nueva revisión"` con retiro limpio (`CANCELLED`) preservando identidades ya aplicadas. | `ArtistEnrichmentP01P05ClosureTest.t11_t12_t13_*`. | `PASS_CONTROLLED` |
| `P06` | P0 | `openResult` revalida **todos** los recibos de `UnifiedGroup`; `openUnitArtist` recibe `resolvePartitionedEntryKey` desde `ArtistLibraryBulkEnrichmentHost` y abre Comparador en grupos provisionales multi-crédito sin confirmar; `resolveArtistDetailProfileScopes(...)` extraído fuera del Composable (corrige `VerifyError` ART >256 registros en API 31!) y habilita `profileScopes` solo lectura para tickets exactos de 1 crédito en `LibraryScope.One` con `libraryId = null` y cero autoridad de escritura/enriquecimiento en `exactMembershipTicketId != null`. | `ArtistEnrichmentP06P07ClosureTest.t14_t15_*`, `t14b_*`; `ArtistEnrichmentR515JourneyAndroidTest` 2-PID (`normalDebug` + `fdroidDebug`, flujo Comparador → avatar individual → ficha → regreso). | `PASS_AVD` |
| `P07` | P1 | Retratos aislados estrictamente por `(libraryId, credit)` en Comparador (cero retrato compartido entre créditos sin identidad confirmada); eliminada cadena técnica `(valid=... busy=... fg=... live=...)` y `MBID:` renombrado a `Identificador MusicBrainz:`; semántica única `Row.selectable(Role.RadioButton)` + `RadioButton(onClick = null)` en `CompareScreen` y `OptionsScreen`; selector explícito de par para `"Mantener separados"` cuando `credits.size > 2`; virtualización de 600 resultados (`artistEnrichmentResultadosItems`). | `ArtistEnrichmentP06P07UiAndroidTest` **6/6** en `normalDebug` y `fdroidDebug` (`T17`, `T18`, `T19` 320/360/412 dp, `fontScale 1.0/2.0`, 600 artistas). | `PASS_AVD` |

### 5.2 Auditorías DeepSeek Delegate (`--mode readonly`)

- **Revisión #1 (F1–F3):** sesión `ses_d3b3a7e30ffeLolcALbzkSvl5k`, run `20261229-232647-1d2ce5`, costo `$0.047048`, `NO P0 blockers`, 5 P1 + 5 P2 (`DS-01..DS-10`) — **10/10 corregidos** (serializador canónico de vetos `canonicalAlbumScope`/`hasActivePairVeto`, vetos en merge local/standalone, `CONTEXT_INVALIDATED` en reintento, aislamiento de modo en búsqueda acotada, limpieza `DISMISSED`, `Uncertain` en commit parcial, mapeo 1:1 `literalCredit`, `persistStandalonePairDecision` seguro, cancelación `mergeBusy`, `decodeLocalEvidence` fail-closed).
- **Revisión #2 (F4–F5 + DS fixes):** sesión `ses_d3b346659ffev1yMft8Lwu0fgK`, run `20261229-233326-8a6f85`, costo `$0.070719`, 3 P1 + 4 P2 (`R2-01..R2-07`) — **7/7 corregidos** (`ArtistDetailScreen.kt:410` scope read-only inalcanzable, claves legacy `|` no ordenadas `"a2|a1"`, JSON válido `"{}"` sin `hasVerifiedLocalOwner` fail-closed, `CONTEXT_INVALIDATED` en `explicitScopedConsent`, limpieza de flags de cuota/deferred en `DISMISSED`/`DEFERRED`, fallback `creditAlbums`).

### 5.3 Matriz de verificación API 31 / API 36 · Normal / F-Droid (§8.9.3)

| Suite / Artefacto | API 31 `normalDebug` | API 31 `fdroidDebug` | API 36 CI (`normalDebug`) |
|---|---|---|---|
| Suite unitaria JVM (`:core`, `:data`, `:app`) | `PASS` (workflow `b84cc68c`, logs `0009`/`0010`) | `PASS` (logs `0009`/`0010`) | CI Job exact-HEAD |
| `:app:lintNormalDebug` | `PASS` (`0014.log`, 0 errores) | — | CI |
| APKs ensamblados (0 fixtures) | `PASS` (`0016.log`, `APK_FIXTURE_HITS=0`) | `PASS` (`APK_FIXTURE_HITS=0`) | `playstoreDebug`: `PASS` (`APK_FIXTURE_HITS=0`) |
| Recorrido A two-PID (`verifyCachedArtwork` real + `verificar_recorrido_ae.py`) | `PASS_AVD` (PID `30674 → 30837`, exit `0`, `net_reopen=0`) | `PASS_AVD` (PID `31236 → 31383`, exit `0`, `net_reopen=0`) | CI Job G exact-HEAD (pendiente de push) |
| `controlNegativoObservadorTransporte` | `PASS_AVD` (1/1) | `PASS_AVD` (1/1) | — |
| Catálogo B two-PID (`comprobar_catalogo_b.py` + 5/5 mutaciones negativas) | `PASS_AVD` (44/33/70/62, `96→97`, exit `0`, 5/5 mutaciones rechazadas) | No re-ejecutado (mismo motor común) | — |
| `ArtistEnrichmentP06P07UiAndroidTest` (`T17–T19`, 320/360/412 dp, `fontScale 2.0`, 600 artistas) | `PASS_AVD` (6/6) | `PASS_AVD` (6/6) | — |
| `E49` sonda proveedores reales (`-e michiLiveProviders true`) | `PENDING_EXTERNAL_PROVIDER` (`ArtistProviderQuotaException` en ambos tests — 0 falsos verdes) | — | — |
| Validación física Xiaomi `26dfb91d` / estética del propietario | `PENDING_PHYSICAL_VALIDATION` (no tocado sin autorización) | `PENDING_PHYSICAL_VALIDATION` | `PENDING_PHYSICAL_VALIDATION` |

### 5.4 Progreso recalculado (§8.11)

- **Alcance de software programable `P01–P07` / `DS-01..DS-10` / `R2-01..R2-07`:** **7/7 `P`, 17/17 hallazgos DeepSeek cerrados**, 0 defectos P0/P1/P2 conocidos abiertos en software.
- **Validaciones externas / físicas pendientes (fuera de alcance automatizable sin hardware/autoridad):** `E49` (`PENDING_EXTERNAL_PROVIDER`, cuota temporal real de proveedor), `E47`/`E50` físico (Xiaomi `26dfb91d`), aceptación visual estética final del propietario sobre capturas/dispositivo real.
- **Veredicto de distribución:** **`RELEASE_GO=NO_GO`**.
- **`T23–T27`:** `PASS_AVD` (`ArtistEnrichmentR514ScannerLabAndroidTest`).
- **`T28–T32`:** `PENDING_EXTERNAL_PROVIDER` (dependen de ventana libre de cuota de MusicBrainz).
- **`UI01–UI24` & `UI15.a–f`:** `PASS_AVD` en el alcance de `ArtistEnrichmentR51UiE2EAndroidTest` (4/4 Normal y F-Droid), `ArtistBatchCenterHostTest` (1/1) y `ArtistEnrichmentR515JourneyAndroidTest` (2/2 Normal y F-Droid, `ae_proposal_toggle_*` vs `ae_proposal_avatar_*`, sin selección inicial, 0 acciones duplicadas en `Resultados` y `Comparar`). TalkBack físico, escalas reales y 90/120 Hz quedan en `E47` físico / `E50`.
- **`E01–E66`:** Heredadas intactas y revalidadas por la suite amplia de `13.184` tests (0 fail / 0 err), **salvo**: `E47` (`PARTIAL`: `PASS_AVD` + validación física pendiente), `E49` (`PENDING_EXTERNAL_PROVIDER` en esta ventana), y `E50` (`PENDING_PHYSICAL_VALIDATION`).

---

## 5. Cierre del delta de auditoría `D01`–`D07` (sobre `7540c8d7`)

**Base:** `7540c8d796ea3c6878627c03b19984207466982b` (CI `52587451051` 9/9) · **Rama:** `master` (Modo Búnker) · **Room:** `ArtistEnrichmentCacheDatabase` v22 (**0 líneas** en `data/schemas/`).

| ID | Prioridad | Hallazgo en `7540c8d7` | Solución productiva y verificación | Estado |
|---|---|---|---|---|
| D01 | P0 | «Revisar coincidencias» desde Biblioteca no abría el centro cuando `!opened` | `ArtistBatchCenterEntryIntent` (`None` / `OpenCenter` / `OpenVariants`) consumido sobre `if (!opened) return`; extraído `ArtistLibraryBulkEnrichmentHost.kt` (elimina `VerifyError` ART en `AlbumsScreenKt.AlbumsScreen`); fila `Completar artistas` y botón `Revisar N coincidencia(s)` apilados sin solapamiento táctil. | `PASS_AVD` |
| D02 | P0 | Grupos unificados y navegación multipágina fallaban / cerraban el centro / perdían estado al volver | `ArtistCenterDestination` tipado + `resolveArtistCenterDestination` / `resolveArtistCenterEntryKey` (cobertura 100 %, sin fallback alfabético, `.toSet()` en `albumIds`); `openResult` lanzado en `Dispatchers.Main.immediate` (corrige `IllegalStateException: Method setCurrentState must be called on the main thread` + crash `NavBackStackEntry INITIALIZED→DESTROYED`); `durableScopeKey` derivado de `scoped.scope` (evita wipe a `IDLE` al volver); `capturedCatalogue` solo congela `Ready`/`Paged` (evita envenenamiento con `NotReady`); `centerListState`/sesión elevados sobre `if (!suspendedForNavigation)`; `navigationCards` proyectado con `ArtistIdentityProjectionMap` alineado a `AlbumsScreen` (incluye `!identityPartitioned && (mbid == null || mbid == group.externalMbid)`); biografía de solo lectura mostrada en `ArtistDetailScreen` para tickets exactos verificados con `effectiveProfile != null` (`item("artist_bio_readonly")`, sin autoridad de escritura). | `PASS_CONTROLLED` + `PASS_AVD` |
| D03 | P0 | Comparador mostraba evidencia errónea, `localImagePath=null`, no abría álbumes y cerraba sin persistir veto | Aislamiento exacto `(albumId, trackId)` con soporte `Unique`/`Multiple` en `All`; conteo corroborado real (`creditTracks`); retrato real `artworkStore`; picker de álbumes real (`onNavigateToAlbum`); búsqueda standalone con consentimiento; `confirmStandaloneLocalMerge` en transacción Room con journal/rollback; veto/defer/dismiss retornan `Boolean` durable antes de cerrar. | `PASS_CONTROLLED` + `PASS_AVD` |
| D04 | P0 | Sesiones duplicadas al expirar consentimiento, `REVIEW_SCOPE_CHANGE` sin handler, `START_IDENTIFY_ONLY` cambiaba modo | `when (uiProjection.primaryAction)` exhaustivo (`REVIEW_DECISIONS`, `REVIEW_SCOPE_CHANGE`, `RETRY_FAILED_DISCOVERY` para todas las fallidas, `START_IDENTIFY_ONLY` preserva `selectedRunMode`); `startSession` reutiliza misma `sessionId` para renovación; tick de reloj en `PAUSED_QUOTA`. | `PASS_CONTROLLED` + `PASS_AVD` |
| D05 | P0 | Alias compartían `associationId` y fallo de `mirrorVerifiedSelection` podía marcar `READY` | Resolución individual de `identityAssociationId` / `aliasAlbums` por alias; rethrow de `CancellationException`; `ERROR` con `ALIAS_BIO_REPAIR_PENDING` / `MIRROR_REPAIR_PENDING` si falla; `confirmManualCandidate` con guardas de revisión/epoch/scope; `keepSeparate`/`deferUnit`/`dismissUnit` recalculan estado terminal. | `PASS_CONTROLLED` + `PASS_AVD` |
| D06 | P1 | Doble acceso TopBar, bloque legado en `Resumen`, `Resultados` no virtualizado, KPI asimétricos | Retirado icono duplicado de TopBar en `AlbumsScreen`; diagnóstico/recibos movidos a sección plegable en `ArtistEnrichmentOptionsScreen`; retiradas 290 líneas `if (false && ...)`; `artistEnrichmentResultadosItems` virtualizado (`itemsIndexed`) con retratos/hero reales; `KpiCard` igualados con `height(IntrinsicSize.Max)` + `fillMaxHeight()`. | `PASS_AVD` |
| D07 | P0 | Journey A corría componente aislado, stubs y captura 64×64; CI lo omitía | `ArtistEnrichmentR515ComponentPersistenceAndroidTest` separado; `ArtistEnrichmentR515JourneyAndroidTest` sobre **`MainActivity` real**, 4 FLAC reales en MediaStore (`app/src/androidTest/assets/r515_journey_a/`), `Room` y `artist-artwork/` reales, `uiAutomation.takeScreenshot()` real (0 fallback sintético), hash SHA-256 real de bytes de audio, verificación de desaparición de tiles literales `a-ha`/`A-ha` y apertura de `artist_mosaic_tile_unified:<id>` offline en PID 2. Etapa serial two-PID añadida a `.github/workflows/ci.yml` (`pm clear` solo antes de Phase 1, `am force-stop` entre fases, rechazo estricto de `SKIPPED`/`ASSUMPTION_FAILED`/`FAILURES!!!`). | `PASS_AVD` (`normalDebug` + `fdroidDebug`) + `CI` |

### Evidencia verificada del delta
- **Unit tests nuevos:** `ArtistEnrichmentR515DeltaContractTest` (**7/7 PASS**, incluye `d02_resolveArtistCenterEntryKey_matchesConfirmedUnifiedGroupCard` y `d02_resolveArtistCenterEntryKey_matchesLocalLiteralEvenWithMultipleTracksInOneAlbum`).
- **Suite amplia (`gradle-run` `96ef619000e0391085f16c56d638a58b`, `0040.log` `2342.7s`, `0041.log` `202.393s`, `exit_status=0`):**
  - `:data`: **181 suites / 1.166 tests / 0 fail / 0 err / 0 skip**
  - `:core`: **132 suites / 1.190 tests / 0 fail / 0 err / 0 skip**
  - `:app:normal`: **695 suites / 5.421 tests / 0 fail / 0 err / 10 skip**
  - `:app:fdroid`: **695 suites / 5.421 tests / 0 fail / 0 err / 10 skip**
  - **TOTAL:** **1.703 suites / 13.198 tests / 0 fail / 0 err / 20 opt-in skip**
  - `:app:lintNormalDebug`, `:app:assemble{Normal,Fdroid,Playstore}Debug`, `:app:compile{Normal,Fdroid}DebugAndroidTestKotlin`: **PASS**
- **APKs debug (0 fixtures `r514_scanner_lab`/`r515_journey_a`, `MAIN_SRC_FIXTURE_HITS=0`):**
  - `app-normal-debug.apk`: `280,446,028` B (`sha256=e3520545ddca17dd8b95565be952fe812abd4b4778132433dfa2b86e8a4d324b`)
  - `app-fdroid-debug.apk`: `280,465,012` B (`sha256=d46abfd9abd33ec6eb24ff9ae4776994613daddbff8aa51783eaa55c876437e3`)
  - `app-playstore-debug.apk`: `273,780,802` B (`sha256=954d4a019670caf5a0af4839c6db8dc6480de938e388617fc19071cd1033e067`)
- **AVD `SciR3Api31` (API 31, `ro.kernel.qemu=1`, detenido limpiamente):**
  - `normalDebug`: Journey A **2/2** (`PID 26759 → 26919`, `inv=8ceb92a9f1ca`, `net=0`, `verificar_recorrido_ae.py` **exit 0**), `ArtistBatchCenterHostTest` **1/1**, `ArtistEnrichmentR515ComponentPersistenceAndroidTest` **1/1**, `ArtistEnrichmentR51UiE2EAndroidTest` **4/4**.
  - `fdroidDebug`: Journey A **2/2** (`PID 27430 → 27573`, `inv=511b0c2c68af`, `net=0`, `verificar_recorrido_ae.py` **exit 0**), `ArtistEnrichmentR515ComponentPersistenceAndroidTest` **1/1**, `ArtistEnrichmentR51UiE2EAndroidTest` **4/4**.
  - Capturas reales inspeccionadas: `vista_antes.png` y `vista_despues.png` idénticas en ambas variantes (muestran `a-ha` unificado, 3 álbumes, 4 canciones, biografía y fuente Wikipedia).
- **Auditorías DeepSeek readonly (`changed_files` sin ediciones de DeepSeek):**
  - `#1` `20261229-181443-7a1388` (`$0.024466`): 2 hallazgos P1 (DS-01/DS-02) → corregidos.
  - `#2` `20261229-181644-808c8d` (`$0.055156`): 10 hallazgos P1/P2 → corregidos.
  - `#3` `20261229-190643-048a4e` (`$0.049572`): alineación de `identityPartitioned`/`mbid` entre `AlbumsScreen` y `ArtistLibraryBulkEnrichmentHost` corregida; gate serial CI confirmado correcto; hallazgos preexistentes de tickets exactos de crédito único documentados sin alterar comportamiento previo.
- **Sonda honesta `E49` (`-e michiLiveProviders true`):** `1/3` (`l02` PASS; `l01` `status=PAUSED_QUOTA` por límite real de MusicBrainz; `l03` depende de `l01`) → se mantiene `PENDING_EXTERNAL_PROVIDER` (nunca marcado PASS).
- **Validaciones físicas pendientes:** `E47` físico y `E50` en Xiaomi `26dfb91d` (`PENDING_PHYSICAL_VALIDATION`, dispositivo no tocado).
- **Estáticos:** `check_settings_architecture.py` PASS, `actionlint` OK, `git diff --check` OK, `gitleaks stdin` sobre diff sin fugas (250.69 KB, 0 leaks), `git diff 3ae930b5..HEAD -- data/schemas/` vacío.
