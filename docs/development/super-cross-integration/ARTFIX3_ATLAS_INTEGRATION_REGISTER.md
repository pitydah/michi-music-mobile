# Integration register — ARTFIX3 D35 + Michi Atlas K57-AERO03 FINAL

> **Nota de conservación (2026-12-16):** registro incorporado a `master` como evidencia documental de la integración ARTFIX3 D35 + Michi Atlas K57-AERO03 FINAL. Los estados pre-convergencia («sin push, sin merge a master, sin CI remoto») quedan superados por la convergencia MASTER DEVELOPMENT BUNKER — MASTER ONLY; ver `MASTER_BUNKER_STATE.md` y `MASTER_BUNKER_EVIDENCE.md`.

- Repository: /home/cristian/michi-music-mobile (untouched dirty working tree preserved)
- Integration worktree: /home/cristian/michi-mobile-artfix3-atlas
- Branch: integration/artfix3-atlas-k57-aero03
- Base HEAD: 9e6b41d884237f2f9b0dd90ab3dd451083a2e389 (includes origin/master 425a2207 + SCI-R3 + AERO-NP-01)
- Package: /tmp/opencode/artfix3-atlas/MICHI_MOBILE_ARTFIX3_ATLAS_ENTREGA_CONJUNTA.zip (SHA-256 verified 1f7de02c...7058)
- ARTFIX3 patch SHA-256 23d9ec16...5f89 verified, manifest-only PASS 154 sections
- Atlas patch SHA-256 c5d95d3f...bb9b verified
- ARTFIX3 base 614ab7ff: 132 new absent in HEAD, 22 modified; 19 preimages match HEAD, 3 hosts diverged (AlbumsScreen, ArtistDetailSections, ArtistDetailScreen) due UI9/other changes.
- ARTFIX3 applied to integration worktree: 154/154 paths, staged; divergence reconciliation:
  - ArtistDetailScreen.kt: merged ARTFIX3 D35 context/ticket/profile/artwork/fixture changes onto current UI9 file, preserving UI9 anchored scroll memory, track evidence identity, ambiguity guard, UI9 hide confirmation flow and actions. Rebuilt from ARTFIX3 postimage plus UI9 overlays.
  - ArtistDetailSections.kt: applied ARTFIX3 hero layout plus captured BoxWithConstraints maxWidth to satisfy Kotlin scope rules; preserves UI9 row guard.
  - AlbumsScreen.kt: applied ARTFIX3 patch cleanly on HEAD (preserves HEAD ContentObserver/testTag).
  - MichiNavHost.kt (additional host adaptation): restored UI9-compatible exact-membership and review routes/callbacks removed by UI9 mass-import; added rootReviewGuard state and UI9 lease/CompositionLocal wrappers.
  - ArtistContextManagementPanel.kt: added missing authorizedScope import (compile fix).
  - ArtistEditorialHeroLayoutTest.kt: added missing androidx.compose.ui.unit.height import (compile fix).
  - ArtistBatchCatalogueObservationTest.kt: corrected two invalid fixtures that violated documented D32 structuralValid rule (same album replicated across owners must have same occurrence set); assertions unchanged.
  - ArtistBatchIncrementalQueueTest.kt: corrected FAILED fixtures to carry documented retryable reason PROVIDER_OR_PERSISTENCE_ERROR per ARTFIX3 D35 §D14 contract; assertions unchanged.
- Compile checks: :app:compileNormalDebugKotlin PASS; :app:compileNormalDebugUnitTestKotlin + :app:compileNormalDebugAndroidTestKotlin PASS.
- Targeted JVM artist/library/navigation/UI packages: 3 failures found (2 observation fixtures + 1 queue fixture), fixed and focused rerun PASS (CatalogueObservation + IncrementalQueue + D32Contracts).
- Seven gates verified all closed in production source.
- Checkpoint ARTFIX3 commit: 36091bb4 (155 paths = 154 manifest + MichiNavHost host adaptation).

## Atlas K57-AERO03 FINAL
- Applied cleanly on 36091bb4 (40/40 paths, 38 new + 2 hosts). Manifest §77: 40 blob hashes and 38 full-file SHA-256 verified 0 mismatches.
- Hosts GenreDetailHeader.kt and GenreLibraryPanel.kt matched base blobs exactly; patch applied without conflict (shared scope key/generation, detailListState, Atlas route, Back priority, playback permission preserved).
- Compile fixes: MichiAtlasGenreScreen.kt capture availableWidth for nested BoxWithConstraints scope; MichiAtlasNavigationComposeTest.kt remove invalid imports of member functions assertExists/assertDoesNotExist.
- Checks: :app:compileNormalDebugKotlin, :app:compileNormalDebugUnitTestKotlin, :app:compileNormalDebugAndroidTestKotlin PASS; MichiAtlas JVM tests 168/168 PASS (10 classes); Python tools/atlas tests 24/24 PASS; existing Genre* unit tests PASS.
- Atlas checkpoint pending commit.

## Convergencia final (2026-12-15/16)
- Commit local de convergencia: fdb7fb110d4fc67ac327ba2f96a3340df24b4dea `fix(atlas): converge ARTFIX3 D35 and Atlas K57-AERO03` (sin push, sin merge a master, sin CI remoto).
- Base: 9e6b41d884237f2f9b0dd90ab3dd451083a2e389; commits locales: 36091bb4 (ARTFIX3), 5f7fa8ca (Atlas), fdb7fb11 (convergencia).
- Inventario final: 154/154 ARTFIX3 + 40/40 Atlas = 194/194 rutas presentes, 0 faltantes. `git diff --name-only 9e6b41d8` = 198 rutas = 194 manifiesto + 4 adaptaciones de anfitrion/pruebas:
  - `app/src/main/java/org/michimusic/mobile/navigation/MichiNavHost.kt` (anfitrion UI9/rutas).
  - `app/src/androidTest/java/org/michimusic/mobile/ui/screens/GenreDetailHeaderCropComposeTest.kt` (muestreo del guard excluye controles superpuestos del header).
  - `app/src/androidTest/java/org/michimusic/mobile/ui/screens/GenreLibraryPanelComposeTest.kt` (scroll a chip editorial y reintento acotado ante carrera de layout Espresso).
  - `app/src/test/java/org/michimusic/mobile/library/VerifiedArtistIdentityPresentationTest.kt` (fixture alineado a D35: identidades de pista únicas por credito; D35 rechaza pistas duplicadas para fusionar identidad).
- Correcciones funcionales de convergencia:
  - `GenreLibraryPanel.kt`: `rememberSaveable(scopeKey, scopeGeneration)` y `remember(...) { LazyListState() }` en lugar de `key(...)` envolviendo estado; elimina corrupcion de slots Compose/ClassCastException y conserva reset por scope/detalle.
  - `MichiAtlasGenreScreen.kt`: `dispatchAlive` declarado antes de productores clave; sustitucion de todos los `key(...) { produceState(...) }` por `keyedProduceState(initialValue, keys)` con `remember(*keys)` + `LaunchedEffect(*keys)` y `ProduceStateScope`, conservando reset sincrono a `null` y cancelacion; evita capturas obsoletas de lambdas y disposicion durante recomposicion. Lecturas de `StateFlow.value` fuera de composicion encapsuladas en `atlasEvidenceEpochMatches`; `collectAsStateWithLifecycle` en los tres flujos UI.
  - `ArtistContextManagementPanel.kt`, `MichiAtlasImportDialog.kt`: `collectAsStateWithLifecycle()`.
  - Pruebas Atlas/Genre: scroll/wait deterministas para nodos dentro de items LazyColumn y busqueda con debounce; scroll al inicio real (sticky toolbar no sirve para volver arriba); espera a que el Mosaico real este montado antes de click; aserciones conservadas sin desactivar ni rebajar comprobaciones.
- Evidencia de comandos (todos via gradle-run, workflow 3183f2b0a0910318026e180fb1849717, cerrado con finish):
  - `./gradlew :data:testDebugUnitTest :app:testNormalDebugUnitTest :app:testFdroidDebugUnitTest` PASS (log 0056): data 1117/1117, app normal 5012 con 10 skipped, app fdroid 5012 con 10 skipped, 0 failures.
  - `./gradlew :app:lintNormalDebug` PASS (logs 0055 y 0063 final).
  - `./gradlew :app:compileFdroidDebugAndroidTestKotlin` PASS (log 0064 final).
  - `./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug :app:assemblePlaystoreDebug` PASS (log 0055); APKs normal/fdroid/playstore debug generados.
  - `./gradlew :app:connectedNormalDebugAndroidTest` focalizado 15 clases ARTFIX3/Atlas/Genre/Artist PASS (log 0062, AVD API31 1080x1920@420dpi): XML tests=95, failures=0, errors=0, skipped=1 (`captureMosaicoAndEditorialEvidence`, evidencia opcional).
  - `MichiAtlasNavigationComposeTest` PASS 25/25 (log 0059) y `GenreLibraryPanelComposeTest` PASS 15/16 con 1 skipped opcional; `MichiAtlasNavigationComposeTest` aislado PASS.
  - `tools/atlas`: `PYTHONPATH=. python3 -m unittest -v test_maip_review.py test_release_preflight.py` 24/24 OK.
  - `git -c core.whitespace=cr-at-eol diff --check` PASS; 0 `.rej`/`.orig`/marcadores de conflicto.
- Gates D35 (7) verificados `const val certified = false`: ArtistBatchDownloadControls, ArtistVariantConfirmation, ArtistIndividualCandidateReview, ArtistContextProfile/ProfileCommit, ArtistContextMembershipCommit, ArtistContextAssociationCommit, ArtistContextDeleteCommit. Ska permanece candidato no empaquetado; catalogo Atlas no contiene `ska`.
- Estados finales:
  - DRIVE_PREPARED: GO (hashes 1f7de0...7058, ARTFIX3 23d9ec...5f89, Atlas c5d95d...bb9b).
  - ARTFIX3_INTEGRATED: GO (154/154 + reconciliaciones).
  - ATLAS_CORE_INTEGRATED: GO (40/40, nucleo autonomo; Kitty/editorial inertes).
  - COMBINED_BUILD_PASS: GO (compilacion normal/fdroid/androidTest, lint y 3 APKs debug).
  - COMBINED_TESTED: GO para JVM completo + Python + suite instrumentada focalizada 15 clases; no se ejecuto la suite instrumentada completa de todas las clases del repo.
  - EDITORIAL_READY: NO-GO / pendiente externo (registro autentico T4, pins, revision bibliografica/licencias, aprobacion y firma; sin autoridad de produccion configurada).
  - KITTY_READY: NO-GO / diferido (KA-01-07; contrato y gateway inertes, sin runtime Kitty cargado).
  - PHYSICAL_CERTIFIED: NO-GO / no acreditado (solo emulador API31; sin dispositivo fisico, audio real, rendimiento, TalkBack ni M0-M6).
  - RELEASE_GO: NO-GO (sin autorizacion de push/merge/CI/release y evidencia externa pendiente).
- Bloqueos externos reales: insumos editoriales autenticos/firma T4; Kitty KA-01-07; certificacion fisica/QA M0-M6; autorizacion de publicacion. No hay bloqueo tecnico interno pendiente en el alcance integrado.
- Rollback selectivo: `git revert fdb7fb11` (convergencia), `git revert 5f7fa8ca` (Atlas), `git revert 36091bb4` (ARTFIX3) o volver a `9e6b41d8`; el worktree principal `/home/cristian/michi-music-mobile` (HEAD ae66a4f8, WIP preservado) y `/home/cristian/michi-mobile-sci-r3` no fueron modificados.
- Riesgos: P0 ninguno conocido en alcance integrado; P1 gates editoriales/fisicos y release abiertos por diseno; P2 suite instrumentada focalizada en emulador y carreras de harness mitigadas con esperas/retry acotado.

## Actualización 2026-12-16 — Sprint terminal ARTFIX3 + Atlas R2

- Base de ejecución: `master` `00da47e019696a94f836e7055b0c6a45edc5b652`; commit de código del sprint `1588292dea8ac8945d97917df4068bd3175f6fad`.
- Los siete gates de Artist Enrichment quedan activados en producción (`certified = true`): G01 descarga masiva, G02 variantes, G03 individual, G04 perfil, G05 membresía, G06 asociación y G07 eliminación contextual. La evidencia individual y los residuales externos viven en `docs/development/MASTER_BUNKER_TECHNICAL_DEBT.md` (`ARTFIX3-GATES-01..07`, `ARTFIX3-LIVE-PROVIDER`) y `docs/development/MASTER_BUNKER_EVIDENCE.md`.
- D08: `ArtistBatchCenterHost` es la entrada única; `ArtistBulkPreviewHost`/`ArtistBulkPermissionPanel` inalcanzables fueron retirados y los recibos históricos Room se consultan localmente de forma idempotente y no accionable, sin migración destructiva ni autoridad de red.
- Atlas: puente K04 desde la proyección del género al destino artístico verificado exacto (sin inferir MBID por nombre; homónimos/agregados ambiguos no navegan); K02 preparó 12 candidatos trazables sin empaquetar semillas nuevas; K03 sigue sin autoridad productiva por faltar insumos auténticos T4; K05 gateway inerte verificado por contrato; K06 conserva presupuesto lógico 24+6+2 MiB.
- La nota histórica de esta sección sobre `certified = false` describe el snapshot previo al sprint; el estado vigente es el de esta actualización y el ledger.
