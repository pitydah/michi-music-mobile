package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.ui.components.rememberUI9RowGuard
import org.michimusic.mobile.ui.components.UI9BoundRowAction
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import org.michimusic.mobile.ui.theme.MichiShapes
import org.michimusic.mobile.ui.components.ui9RowClickable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalConfiguration
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.components.AeroScreen
import org.michimusic.mobile.ui.components.AeroActionButton
import org.michimusic.mobile.ui.components.AeroActionKind
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import androidx.compose.material.icons.filled.Explore
import androidx.compose.ui.semantics.selected
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.ui.theme.TertiaryCyan
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.ProduceStateScope
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.michimusic.core.models.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TextSecondary

/** K04: exact, current-state navigation to an already verified local artist destination. */
class AtlasArtistNavigation(
    val canOpen: (AtlasArtistProjection) -> Boolean,
    val open: (AtlasArtistProjection) -> Boolean,
)

/**
 * K03: bounded offline cultural traversal inside the existing UI7 genre panel.
 * Every historical assertion comes from a small source-audited static catalog;
 * unknown genres retain their honest local library projection.
 * No NavHost, network, model, scanner, history harvesting or Media3 mutation.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MichiAtlasGenreScreen(
    genre: LibraryGenre,
    viewMode: GenreViewMode,
    poster: EditorialPosterAsset?,
    mosaic: MosaicArtworkAsset?,
    scopedGenres: List<LibraryGenre>,
    playableTrackIds: Set<String>,
    globallyBlockedTrackIds: Set<String>,
    editorialAssets: Map<String, EditorialPosterAsset>,
    mosaicAssets: Map<String, MosaicArtworkAsset>,
    scopeIdentity: String,
    onBack: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onOpenLibraryGenre: ((String) -> Unit)? = null,
    canPlayLocally: () -> Boolean = { true },
    knowledgeProvider: AtlasKnowledgeEvidenceProvider? = null,
    importVerifier: AtlasEvidenceImportVerifier? = null,
    artistNavigation: AtlasArtistNavigation? = null,
) {
    if (!atlasGenreIsEligible(genre)) return
    val reducedMotion = LocalVisualPreferences.current.reducedMotion
    val highContrast = LocalVisualPreferences.current.highContrast
    val originId = genre.id
    val originTitle = genre.title
    // Keep a single live dispatch fence even when a row callback was captured
    // before recomposition. A changed scope, queue or route rejects the old tap.
    // Declared before keyed producers so its effect cannot be relocated by their
    // key changes during recomposition.
    var dispatchAlive by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        dispatchAlive = true
        onDispose { dispatchAlive = false }
    }
    val trailSaver = remember(originId, scopeIdentity) {
        listSaver<ArrayList<String>, String>(
            save = { atlasEncodeSavedTrail(scopeIdentity, originId, it) },
            restore = { atlasRestoreSavedTrail(scopeIdentity, originId, it) },
        )
    }
    var trail by rememberSaveable(originId, scopeIdentity, stateSaver = trailSaver) {
        mutableStateOf(arrayListOf(originId))
    }
    val scopeGenreIndex = remember(scopeIdentity, scopedGenres) {
        AtlasScopedGenreIndex.build(scopedGenres)
    }
    val atlasPresentGenreIds = scopeGenreIndex.presentIds
    val cardSession = remember(scopeIdentity, originId, atlasPresentGenreIds) { AtlasCardCacheSession() }
    DisposableEffect(cardSession) { onDispose { cardSession.close() } }
    val knowledgeContext = LocalContext.current.applicationContext
    // Explicit injection is retained for isolated tests; production inherits
    // only the trusted release authority supplied by the Mobile host.
    val effectiveImportVerifier = importVerifier ?: LocalAtlasEditorialAuthority.current?.verifier
    val activeKnowledgeProvider = remember(knowledgeContext, knowledgeProvider, effectiveImportVerifier) {
        knowledgeProvider ?: AtlasLocalKnowledgeProvider(knowledgeContext, effectiveImportVerifier)
    }
    if (knowledgeProvider == null) {
        DisposableEffect(activeKnowledgeProvider) {
            val lease = MichiAtlasEvidenceStore.openReadSession()
            onDispose { lease.close() }
        }
    }
    val collectedEvidenceEpoch by activeKnowledgeProvider.changes.collectAsStateWithLifecycle()
    val evidenceEpoch = collectedEvidenceEpoch
    // K55: route and holder versions advance together. Old unbound state is
    // discarded once; new routes restore only after scope and evidence checks.
    val stateHolder = key(scopeIdentity, originId, "atlas-route-state-v3") { rememberSaveableStateHolder() }
    fun replaceTrail(next: List<String>) {
        if (next == trail) return
        // removeState also marks an active provider not to save on disposal.
        // Do this before switching route, so popped pages cannot be retained.
        atlasDiscardedRouteIds(trail, next).forEach { id ->
            stateHolder.removeState("$scopeIdentity|$id")
        }
        trail = ArrayList(next)
    }
    // K07: compute the potentially expensive collision index only once per scope.
    // Every visited cultural page shares the result. A new library starts as null:
    // no former owner's playback index can authorize a tap during computation.
    val ambiguousIds by keyedProduceState<Set<String>?>(null,
        arrayOf(scopeIdentity, scopedGenres)) {
            value = withContext(Dispatchers.Default) {
                val context = coroutineContext
                atlasAmbiguousTrackIds(scopedGenres) { context.ensureActive() }
            }
    }
    // Saved IDs are only a navigation proposal, never proof of current authority.
    val proposedTrail = trail.toList()
    val validatedTrail by keyedProduceState<List<String>?>(null,
        arrayOf(originId, scopeIdentity, proposedTrail, atlasPresentGenreIds,
            activeKnowledgeProvider, evidenceEpoch)) {
            if (proposedTrail == listOf(originId)) {
                value = proposedTrail
            } else if (!evidenceEpoch.updating) {
                val result = try {
                    withContext(Dispatchers.IO) {
                        atlasValidateDocumentedTrail(originId, proposedTrail, atlasPresentGenreIds,
                            activeKnowledgeProvider, evidenceEpoch)
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { listOf(originId) }
                if (activeKnowledgeProvider.changes.value == evidenceEpoch) value = result
            }
    }
    val validated = validatedTrail
    LaunchedEffect(validated, proposedTrail, evidenceEpoch, activeKnowledgeProvider, scopeIdentity, originId) {
        if (validated != null && validated != proposedTrail && trail == proposedTrail &&
            !evidenceEpoch.updating && activeKnowledgeProvider.changes.value == evidenceEpoch) {
            replaceTrail(validated)
        }
    }
    // No controls from a former route are exposed while validating a restored
    // path. The holder stays alive, preserving scroll of valid visited pages.
    if (proposedTrail != listOf(originId) && (validated != proposedTrail ||
            evidenceEpoch.updating ||
            !atlasEvidenceEpochMatches(activeKnowledgeProvider, evidenceEpoch))) {
        var pendingAlive by remember(originId, scopeIdentity, proposedTrail, activeKnowledgeProvider, evidenceEpoch) {
            mutableStateOf(true)
        }
        DisposableEffect(originId, scopeIdentity, proposedTrail, activeKnowledgeProvider, evidenceEpoch) {
            pendingAlive = true
            onDispose { pendingAlive = false }
        }
        val pendingBack by rememberUpdatedState(onBack)
        val leavePending = {
            if (pendingAlive && trail == proposedTrail) {
                val back = atlasPreviousRoute(proposedTrail)
                if (back == null) pendingBack() else replaceTrail(back)
            }
        }
        BackHandler { leavePending() }
        AeroScreen {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text("Verificando recorrido Atlas…", style = MichiTypography.metadata, color = PureWhite)
                AeroActionButton(label = "Volver", onClick = leavePending,
                    kind = AeroActionKind.Quiet, gestureIdentity = proposedTrail)
            }
        }
        return
    }
    val currentId = proposedTrail.lastOrNull() ?: originId
    val isOrigin = currentId == originId
    val editorial = remember(currentId) { MichiAtlasEditorialCatalog.find(currentId) }
    val currentScopedGenre = scopeGenreIndex[currentId]
    val snapshotResult by keyedProduceState<AtlasGenreSnapshot?>(null,
        arrayOf(currentId, scopeIdentity, currentScopedGenre)) {
            value = withContext(Dispatchers.Default) {
                val context = coroutineContext
                currentScopedGenre?.let { atlasGenreSnapshot(it) { context.ensureActive() } }
            }
    }
    val currentSnapshot = snapshotResult
    val knowledgeState by keyedProduceState<AtlasKnowledgeState?>(null,
        arrayOf(currentId, scopeIdentity, atlasPresentGenreIds,
            activeKnowledgeProvider, evidenceEpoch)) {
            val requestedEpoch = evidenceEpoch
            if (!requestedEpoch.updating) {
                val result = MichiAtlasKnowledgeStore.loadOrCompose(knowledgeContext, scopeIdentity,
                    currentId, atlasPresentGenreIds, activeKnowledgeProvider, requestedEpoch)
                if (activeKnowledgeProvider.changes.value == requestedEpoch) value = result
            }
    }
    val currentKnowledge = knowledgeState.takeIf {
        !evidenceEpoch.updating && activeKnowledgeProvider.changes.value == evidenceEpoch
    }
    val generatedKnowledge = (currentKnowledge as? AtlasKnowledgeState.Ready)?.evidence
        ?.takeIf { it.genreId == currentId && currentId in atlasPresentGenreIds }
    // Keep a distinct NOT-READY projection on every scope, page or permission change.
    val playbackState by keyedProduceState<AtlasPlaybackSnapshot?>(null,
        arrayOf(currentId, scopeIdentity, scopedGenres,
            playableTrackIds, globallyBlockedTrackIds, ambiguousIds)) {
            val authorizedCollisions = ambiguousIds ?: return@keyedProduceState
            value = withContext(Dispatchers.Default) {
                val context = coroutineContext
                atlasBuildPlaybackSnapshot(currentId, scopedGenres,
                    playableTrackIds, globallyBlockedTrackIds, authorizedCollisions,
                    includeLegacyPreviews = false) { context.ensureActive() }
            }
    }
    // Kotlin cannot smart-cast a Compose delegated property. Capture a stable,
    // page-identity-checked snapshot before exposing any queue to the UI.
    val readySnapshot = playbackState?.takeIf { it.genreId == currentId }
    val playableTracks = readySnapshot?.tracks.orEmpty()
    val playbackReady = readySnapshot != null
    // UI availability is a projection; dispatch still checks the live host callback.
    val localPlaybackAllowed = canPlayLocally() && (isOrigin ||
        (!evidenceEpoch.updating && atlasEvidenceEpochMatches(activeKnowledgeProvider, evidenceEpoch)))
    val activeTitle = currentScopedGenre?.title ?: editorial?.displayName ?: if (isOrigin) originTitle else currentId
    // Even the root must resolve uniquely in the active scope before it can
    // inherit library artwork. Ambiguous roots retain only documentary content.
    val activePoster = currentScopedGenre?.let {
        if (isOrigin) poster else editorialPosterForTitle(it.title, editorialAssets)
    }
    val activeMosaic = currentScopedGenre?.let {
        if (isOrigin) mosaic else mosaicArtworkForGenre(it.id, mosaicAssets)
    }
    val relations = remember(currentId, editorial, generatedKnowledge) {
        atlasAcceptedRelations(currentId, editorial?.relations ?: generatedKnowledge?.relations.orEmpty())
    }
    // K09: one explicit, provenance-bounded cross-genre queue prepared off-main.
    // A library/scope switch resets it to null; no old owner can be played.
    val listeningRoute by keyedProduceState<AtlasListeningRoute?>(null,
        arrayOf(currentId, scopeIdentity, scopedGenres,
            playableTrackIds, globallyBlockedTrackIds, ambiguousIds, relations,
            activeKnowledgeProvider, evidenceEpoch)) {
            val verifiedCollisions = ambiguousIds ?: return@keyedProduceState
            value = withContext(Dispatchers.Default) {
                val context = coroutineContext
                atlasBuildListeningRoute(currentId, scopeGenreIndex, playableTrackIds,
                    globallyBlockedTrackIds, verifiedCollisions, relations) { context.ensureActive() }
            }
    }
    val readyListeningRoute = listeningRoute?.takeIf { it.originGenreId == currentId }
    // Distinct generation tokens are deliberately referential. Compose may
    // retain an equal data-class value in rememberUpdatedState; equality of
    // values is not proof that an old callback belongs to the current visit.
    val pageGeneration = remember(currentId, proposedTrail, scopeIdentity, scopedGenres,
        activeKnowledgeProvider, evidenceEpoch) { Any() }
    val livePageGeneration by rememberUpdatedState(pageGeneration)
    val queueGeneration = remember(pageGeneration, readySnapshot, readyListeningRoute,
        playableTrackIds, globallyBlockedTrackIds, ambiguousIds) { Any() }
    val liveQueueGeneration by rememberUpdatedState(queueGeneration)
    fun pageIsCurrent(): Boolean = dispatchAlive && livePageGeneration === pageGeneration &&
        trail == proposedTrail
    fun queueIsCurrent(): Boolean = pageIsCurrent() && liveQueueGeneration === queueGeneration
    val dispatchScope by rememberUpdatedState(scopeIdentity)
    val dispatchGenre by rememberUpdatedState(currentId)
    val dispatchSnapshot by rememberUpdatedState(readySnapshot)
    val dispatchRoute by rememberUpdatedState(readyListeningRoute)
    val dispatchCollisions by rememberUpdatedState(ambiguousIds)
    val dispatchCanPlay by rememberUpdatedState(canPlayLocally)
    val dispatchPlay by rememberUpdatedState(onPlay)
    val dispatchBack by rememberUpdatedState(onBack)
    val dispatchOpenLibrary by rememberUpdatedState(onOpenLibraryGenre)
    val dispatchLocalGenre by rememberUpdatedState(currentScopedGenre)
    val dispatchPermittedIds by rememberUpdatedState(playableTrackIds)
    val dispatchBlockedIds by rememberUpdatedState(globallyBlockedTrackIds)
    val dispatchKnowledge by rememberUpdatedState(generatedKnowledge)
    val dispatchKnowledgeProvider by rememberUpdatedState(activeKnowledgeProvider)
    val dispatchEvidenceEpoch by rememberUpdatedState(evidenceEpoch)
    fun mayOpenGeneratedSource(evidence: AtlasKnowledgeEvidence, source: AtlasSource): Boolean =
        pageIsCurrent() && trail.lastOrNull() == currentId && dispatchGenre == currentId &&
            dispatchScope == scopeIdentity && dispatchKnowledge == evidence &&
            dispatchKnowledgeProvider === activeKnowledgeProvider && dispatchEvidenceEpoch == evidenceEpoch &&
            atlasKnowledgeSourceIsCurrent(evidence, source, evidenceEpoch,
                activeKnowledgeProvider.changes.value, currentId)
    fun evidenceContextIsCurrent(): Boolean = pageIsCurrent() && trail.lastOrNull() == currentId &&
        dispatchGenre == currentId && dispatchScope == scopeIdentity &&
        dispatchKnowledgeProvider === activeKnowledgeProvider && dispatchEvidenceEpoch == evidenceEpoch &&
        !evidenceEpoch.updating && activeKnowledgeProvider.changes.value == evidenceEpoch
    fun mayOpenPageSource(source: AtlasSource): Boolean = evidenceContextIsCurrent() &&
        (if (editorial != null) atlasSourceIsSafe(source) else
            generatedKnowledge?.let { mayOpenGeneratedSource(it, source) } == true)
    val uriHandler = LocalUriHandler.current
    val previousTrail = atlasPreviousRoute(trail)
    val handleBack = {
        if (pageIsCurrent() && dispatchScope == scopeIdentity) {
            if (previousTrail == null) dispatchBack()
            else replaceTrail(previousTrail)
        }
    }
    // Parent GenreLibraryPanel handles back only at the root Atlas page.
    BackHandler(enabled = previousTrail != null) { handleBack() }

    // Corpus is device-wide; only the root using the local authoritative store
    // may present the importer. No production verifier is supplied by default.
    val canImport = isOrigin && knowledgeProvider == null &&
        effectiveImportVerifier?.let { it.isPersistentPolicy && it.isConfigured } == true
    var showImport by remember(originId, scopeIdentity, currentId, effectiveImportVerifier, knowledgeProvider) {
        mutableStateOf(false)
    }
    var importGeneration by remember(originId, scopeIdentity, currentId, effectiveImportVerifier, knowledgeProvider) {
        mutableStateOf(Any())
    }
    val renderedImportGeneration = importGeneration
    if (showImport && canImport && effectiveImportVerifier != null) {
        key(originId, scopeIdentity, currentId, effectiveImportVerifier, renderedImportGeneration) {
            MichiAtlasImportDialog(effectiveImportVerifier) {
                if (importGeneration === renderedImportGeneration) {
                    showImport = false
                    importGeneration = Any()
                }
            }
        }
    }


    // Active trail ancestors keep their scroll and selection. Popped pages
    // are intentionally reset if visited again; no global navigation stack.
    stateHolder.SaveableStateProvider("$scopeIdentity|$currentId") {
        val listState = rememberLazyListState()
        val navScope = rememberCoroutineScope()
        var selectedRelationId by rememberSaveable { mutableStateOf<String?>(null) }
        // Compare only the relationship explicitly selected on this exact page.
        // A different selection cannot reuse a previous comparison panel.
        var comparedRelationId by remember(selectedRelationId, activeKnowledgeProvider, evidenceEpoch) {
            mutableStateOf<String?>(null)
        }
        var availableOnly by rememberSaveable { mutableStateOf(false) }
        var songQuery by rememberSaveable { mutableStateOf("") }
        var songPage by rememberSaveable { mutableStateOf(0) }
        var localRelationsOnly by rememberSaveable { mutableStateOf(false) }
        // K10: diagram is a visual layer only. The former list stays available.
        var relationViewGraph by rememberSaveable { mutableStateOf(true) }
        // K08: obtain exactly one bounded page off the main thread; page zero is
        // not a special case and the active queue remains the same authorized queue.
        // K09: key the composition itself, not only the producer coroutine.
        // Old filter/genre/scope results must never flash or be clickable while
        // a new bounded search page is being prepared on Dispatchers.Default.
        // A new query invalidates the entire projection; retained pages never start a new scan.
        val indexedSongs by keyedProduceState<AtlasTrackQuery?>(null,
            arrayOf(currentId, scopeIdentity, currentScopedGenre,
                readySnapshot, availableOnly, songQuery)) {
                val snapshot = readySnapshot ?: return@keyedProduceState
                val query = songQuery
                val filter = if (availableOnly) AtlasPreviewFilter.PLAYABLE_ONLY else AtlasPreviewFilter.ALL
                if (query.isNotBlank()) delay(120)
                value = withContext(Dispatchers.Default) {
                    val context = coroutineContext
                    AtlasTrackQuery.build(currentScopedGenre, snapshot.tracks, filter, query) {
                        context.ensureActive()
                    }
                }
        }
        val queryProjection = indexedSongs
        val indexedPage = remember(queryProjection, songPage) { queryProjection?.page(songPage) }
        // Rare pages beyond the retained prefix keep the original bounded scan.
        val overflowPage = if (queryProjection != null && indexedPage == null) {
                val result by keyedProduceState<AtlasTrackPage?>(null,
                    arrayOf(queryProjection, songPage, readySnapshot)) {
                    val snapshot = readySnapshot ?: return@keyedProduceState
                    val query = songQuery
                    val page = songPage
                    val filter = if (availableOnly) AtlasPreviewFilter.PLAYABLE_ONLY else AtlasPreviewFilter.ALL
                    value = withContext(Dispatchers.Default) {
                        val context = coroutineContext
                        atlasTrackPage(currentScopedGenre, snapshot.tracks, filter, page, query) {
                            context.ensureActive()
                        }
                    }
                }
                result
        } else null
        val songResults = indexedPage ?: overflowPage
        // Restored page may no longer exist after tracks were removed.
        LaunchedEffect(songResults, songPage) {
            val result = songResults ?: return@LaunchedEffect
            if (songPage != result.pageIndex) songPage = result.pageIndex
            else if (songPage > 0 && result.rows.isEmpty()) songPage = 0
        }
        val displayedSongResults = songResults
        val liveSongResults by rememberUpdatedState(displayedSongResults)
        val rowGeneration = remember(queueGeneration, displayedSongResults, songQuery,
            songPage, availableOnly) { Any() }
        val liveRowGeneration by rememberUpdatedState(rowGeneration)
        val renderedQuery = songQuery
        val renderedPage = songPage
        val renderedFilter = availableOnly
        fun libraryControlsAreCurrent() = queueIsCurrent() && (isOrigin || evidenceContextIsCurrent())
        fun songResultsAreCurrent() = libraryControlsAreCurrent() &&
            liveRowGeneration === rowGeneration && displayedSongResults == liveSongResults &&
            songQuery == renderedQuery && songPage == renderedPage && availableOnly == renderedFilter
        val previews = displayedSongResults?.rows.orEmpty()
        val visibleRelations = if (localRelationsOnly) relations.filter { edge ->
            scopeGenreIndex[edge.toGenreId]?.tracks?.isNotEmpty() == true
        } else relations
        val graphGeneration = remember(pageGeneration, visibleRelations, localRelationsOnly,
            relationViewGraph) { Any() }
        val liveGraphGeneration by rememberUpdatedState(graphGeneration)
        val renderedLocalRelationsOnly = localRelationsOnly
        val renderedRelationViewGraph = relationViewGraph
        fun graphIsCurrent() = evidenceContextIsCurrent() && liveGraphGeneration === graphGeneration &&
            localRelationsOnly == renderedLocalRelationsOnly && relationViewGraph == renderedRelationViewGraph
        val selectedRelation = visibleRelations.firstOrNull {
            atlasRelationSelectionKey(it) == selectedRelationId
        }
        LaunchedEffect(selectedRelation, selectedRelationId) {
            if (selectedRelation == null && selectedRelationId != null) {
                selectedRelationId = null
                comparedRelationId = null
            }
        }
        val selectedTargetId = selectedRelation?.toGenreId
        // Read only the selected destination, without generating or saving its card.
        val targetEvidence by keyedProduceState<AtlasKnowledgeEvidence?>(null,
            arrayOf(selectedTargetId, scopeIdentity, atlasPresentGenreIds,
                activeKnowledgeProvider, evidenceEpoch)) {
                val id = selectedTargetId ?: return@keyedProduceState
                if (id !in atlasPresentGenreIds || evidenceEpoch.updating ||
                    MichiAtlasEditorialCatalog.find(id) != null) return@keyedProduceState
                val candidate = try {
                    withContext(Dispatchers.IO) {
                        activeKnowledgeProvider.findApprovedEvidence(id)?.let { atlasKnowledgeSnapshot(id, it) }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { null }
                if (activeKnowledgeProvider.changes.value == evidenceEpoch && candidate != null) value = candidate
        }
        val targetReady = targetEvidence?.takeIf {
            !evidenceEpoch.updating && activeKnowledgeProvider.changes.value == evidenceEpoch
        }
        val targetPage = remember(selectedTargetId, scopeGenreIndex, targetReady) {
            selectedTargetId?.let { id -> atlasEvidencePage(id,
                scopeGenreIndex[id]?.title ?: id, targetReady) }
        }
        val comparisonResult by keyedProduceState<AtlasDocumentedComparison?>(null,
            arrayOf(currentId, selectedRelation, comparedRelationId,
                scopeIdentity, scopedGenres, generatedKnowledge, targetReady,
                activeKnowledgeProvider, evidenceEpoch)) {
                if (evidenceEpoch.updating || activeKnowledgeProvider.changes.value != evidenceEpoch)
                    return@keyedProduceState
                val edge = selectedRelation ?: return@keyedProduceState
                if (comparedRelationId != atlasRelationSelectionKey(edge)) return@keyedProduceState
                val result = withContext(Dispatchers.Default) {
                    val context = coroutineContext
                    atlasDocumentedComparison(currentId, edge, scopeGenreIndex, generatedKnowledge, targetReady) { context.ensureActive() }
                }
                if (activeKnowledgeProvider.changes.value == evidenceEpoch) value = result
        }
        val relationGeneration = remember(pageGeneration, selectedRelation, comparedRelationId,
            targetReady, localRelationsOnly, relationViewGraph) { Any() }
        val liveRelationGeneration by rememberUpdatedState(relationGeneration)
        val liveSelectedRelation by rememberUpdatedState(selectedRelation)
        val liveTargetEvidence by rememberUpdatedState(targetReady)
        val liveComparedRelation by rememberUpdatedState(comparedRelationId)
        fun relationIsCurrent(): Boolean = graphIsCurrent() &&
            liveRelationGeneration === relationGeneration && selectedRelation != null &&
            selectedRelation == liveSelectedRelation &&
            selectedRelationId == atlasRelationSelectionKey(selectedRelation) &&
            (editorial != null || dispatchKnowledge == generatedKnowledge)
        fun comparisonSourceIsCurrent(source: AtlasSource): Boolean = relationIsCurrent() &&
            liveComparedRelation == selectedRelation?.let(::atlasRelationSelectionKey) &&
            comparedRelationId == liveComparedRelation &&
            liveTargetEvidence == targetReady && atlasSourceIsSafe(source) &&
            (source in selectedRelation?.sources.orEmpty() ||
                source == editorial?.overviewSource || source == generatedKnowledge?.source ||
                source == targetPage?.overviewSource)

        AeroScreen {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val stickyToolbar = atlasStickyToolbarAllowed(maxHeight.value,
            LocalConfiguration.current.fontScale, trail.size)
        var toolbarHeightPx by remember(listState) { mutableIntStateOf(0) }
        val sectionGapPx = with(LocalDensity.current) { 14.dp.roundToPx() }
        val toolbarContent: @Composable () -> Unit = {
            AeroSurface(role = AeroSurfaceRole.Content, finish = AeroFinish.Plain,
                modifier = Modifier.fillMaxWidth().onSizeChanged { toolbarHeightPx = it.height },
                contentPadding = 4.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.testTag("michi_atlas_toolbar"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MichiIconAction(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (isOrigin) "Volver a ${originTitle}"
                            else "Volver al Atlas anterior",
                        onClick = handleBack,
                        gestureIdentity = listOf(pageGeneration, "atlas-back"),
                        tint = PureWhite,
                        minTargetSize = MichiSpacing.minTouchTarget,
                    )
                    Column(Modifier.weight(1f)) {
                        Text("MICHI ATLAS", style = MichiTypography.microLabel,
                            color = if (highContrast) PureWhite else PrimaryPinkContainer)
                        Text("Explorando $activeTitle", style = MichiTypography.cardTitle,
                            color = PureWhite, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (trail.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.testTag("michi_atlas_route_breadcrumbs")) {
                        items(trail, key = { it }) { id ->
                            val title = if (id == originId) originTitle
                                else MichiAtlasEditorialCatalog.find(id)?.displayName
                                    ?: scopeGenreIndex[id]?.title ?: id
                            AeroActionButton(label = title,
                                onClick = {
                                    if (pageIsCurrent() && dispatchScope == scopeIdentity) {
                                        atlasRewindRoute(trail, id)?.let { replaceTrail(it) }
                                    }
                                },
                                kind = if (id == currentId) AeroActionKind.Secondary else AeroActionKind.Quiet,
                                modifier = Modifier.semantics { selected = id == currentId },
                                gestureIdentity = listOf(pageGeneration, id),
                                accessibilityLabel = "Volver a $title en el recorrido",
                                testTag = "michi_atlas_route_stop_$id")
                        }
                    }
                }
            }
            }
        }
        val atlasContext = androidx.compose.ui.platform.LocalContext.current
        val atlasIdentityDao = remember(atlasContext) {
            runCatching {
                org.michimusic.mobile.artist.ArtistEnrichmentPersistence.database(atlasContext).artistIdentityDao()
            }.getOrNull()
        }
        val atlasLibId = remember(scopeIdentity) {
            val base = scopeIdentity.substringBefore('|')
            if (base.startsWith("ONE:")) {
                base.removePrefix("ONE:").substringBefore(':').takeIf { it.isNotBlank() }
            } else null
        }
        val atlasGroups by remember(atlasIdentityDao, atlasLibId) {
            if (atlasIdentityDao != null && atlasLibId != null) atlasIdentityDao.observeGroups(atlasLibId)
            else kotlinx.coroutines.flow.flowOf(emptyList())
        }.collectAsStateWithLifecycle(initialValue = emptyList())
        val atlasAliases by remember(atlasIdentityDao, atlasLibId) {
            if (atlasIdentityDao != null && atlasLibId != null) atlasIdentityDao.observeAliases(atlasLibId)
            else kotlinx.coroutines.flow.flowOf(emptyList())
        }.collectAsStateWithLifecycle(initialValue = emptyList())
        val canonicalNameByCredit = remember(atlasGroups, atlasAliases) {
            if (atlasGroups.isEmpty() || atlasAliases.isEmpty()) emptyMap()
            else {
                val groupsById = atlasGroups.associateBy { it.identityId }
                atlasAliases.mapNotNull { alias ->
                    groupsById[alias.identityId]?.preferredName?.let { alias.creditKey to it }
                }.toMap()
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 880.dp).fillMaxSize()
                .testTag("michi_atlas_genre_screen"),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
        if (stickyToolbar) stickyHeader(key = "atlas_toolbar") { toolbarContent() }
        else item(key = "atlas_toolbar") { toolbarContent() }
        item(key = "atlas_hero") {
            AtlasEditorialPair(minWidth = 600.dp, spacing = 16.dp,
                first = {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val availableWidth = maxWidth
                    val artworkHeight = (availableWidth * 0.56f).coerceIn(144.dp, 240.dp)
                    AeroSurface(role = AeroSurfaceRole.Raised, finish = AeroFinish.Anodized,
                        modifier = Modifier.fillMaxWidth().height(artworkHeight)
                            .testTag("michi_atlas_genre_hero")) {
                    // OMEGA R1 / F06: Prefer approved UI7 editorial/mosaic genre art in the Atlas hero
                    // so Rock and other recognized genres show their iconic artwork instead of an
                    // abstract dark slab. MichiAtlasGeneratedCard serves strictly as fallback when
                    // no approved asset exists.
                    val hasApprovedAsset = when (viewMode) {
                        GenreViewMode.EDITORIAL -> activePoster != null
                        GenreViewMode.FEATURED -> activeMosaic != null
                    }
                    if (hasApprovedAsset) {
                        GenreArtworkPlaceholder(currentScopedGenre?.let(::genreAccent)
                            ?: PrimaryPinkContainer)
                        when (viewMode) {
                            GenreViewMode.EDITORIAL -> if (activePoster != null) {
                                GenreEditorialPosterArtwork(
                                    poster = activePoster, modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                    alignment = Alignment.TopCenter,
                                )
                                val guard = editorialTitleGuardDp(activePoster.ratio,
                                    availableWidth.value, artworkHeight.value)
                                if (guard > 0.5f) {
                                    Box(Modifier.fillMaxWidth().height(guard.dp)
                                        .background(SurfaceObsidian))
                                }
                            }
                            GenreViewMode.FEATURED -> if (activeMosaic != null) {
                                GenreHeaderMosaicArtwork(asset = activeMosaic)
                            }
                        }
                    } else if (currentId in atlasPresentGenreIds) {
                        MichiAtlasGeneratedCard(
                            canonicalGenreId = currentId,
                            scopeIdentity = scopeIdentity,
                            presentGenreIds = atlasPresentGenreIds,
                            session = cardSession,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        GenreArtworkPlaceholder(currentScopedGenre?.let(::genreAccent)
                            ?: PrimaryPinkContainer)
                    }
                    }
                }
                }, second = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("GUÍA MUSICAL", style = MichiTypography.microLabel,
                    color = TextSecondary)
                Text(activeTitle, style = MichiTypography.sectionTitle,
                    color = PureWhite, modifier = Modifier.testTag("michi_atlas_genre_title")
                        .semantics { heading() })
                Text(
                    editorial?.overview ?: generatedKnowledge?.overview ?: "Todavía no hay una ficha histórica revisada " +
                        "para este género. Puedes explorar tu colección local sin conexión.",
                    style = MichiTypography.metadata, color = TextSecondary,
                    modifier = Modifier.testTag("michi_atlas_overview"),
                )
                }
                })
        }
        // Stable item indexes: 0 toolbar, 1 hero, 2 jumps, 3 map,
        // 4 library, 5 history, 6 scenes, 7 sources.
        item(key = "atlas_section_jumps") {
            LazyRow(
                modifier = Modifier.fillMaxWidth().testTag("michi_atlas_section_jumps"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(listOf(
                    Triple("map", "Mapa", 3),
                    Triple("library", "Biblioteca", 4),
                    Triple("history", "Historia", 5),
                    Triple("scenes", "Escenas", 6),
                    Triple("sources", "Fuentes", 7),
                ), key = { it.first }) { shortcut ->
                    AeroActionButton(
                        label = shortcut.second,
                        onClick = {
                            if (pageIsCurrent()) navScope.launch {
                                if (pageIsCurrent()) {
                                    val offset = if (stickyToolbar) -(toolbarHeightPx + sectionGapPx) else 0
                                    if (reducedMotion) listState.scrollToItem(shortcut.third, offset)
                                    else listState.animateScrollToItem(shortcut.third, offset)
                                }
                            }
                        },
                        kind = AeroActionKind.Quiet,
                        gestureIdentity = listOf(pageGeneration, shortcut.first),
                        testTag = "michi_atlas_jump_${shortcut.first}",
                    )
                }
            }
        }
        item(key = "atlas_connections") {
            AtlasSection(Modifier.testTag("michi_atlas_connections_section")) {
                Text("Mapa musical", style = MichiTypography.sectionTitle, color = PureWhite,
                    modifier = Modifier.semantics { heading() })
                Text("Conexiones documentadas, no recomendaciones calculadas desde artistas.",
                    style = MichiTypography.metadata, color = TextSecondary)
                AeroSurface(role = AeroSurfaceRole.Content,
                    modifier = Modifier.fillMaxWidth(), finish = AeroFinish.Plain,
                    contentPadding = 12.dp,
                ) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!relationViewGraph || relations.isEmpty()) {
                            AeroSurface(role = AeroSurfaceRole.Raised, finish = AeroFinish.Anodized,
                                borderStroke = BorderStroke(1.dp, if (highContrast) PureWhite else PrimaryPinkContainer),
                                contentPadding = 12.dp) {
                                Text(activeTitle, style = MichiTypography.cardTitle,
                                    color = PureWhite)
                            }
                        }
                        if (relations.isEmpty()) {
                            Box(Modifier.fillMaxWidth().testTag("michi_atlas_connections_empty")) {
                                if (editorial == null && generatedKnowledge == null) {
                                    Text(
                                        "Sin conexiones históricas publicadas todavía.",
                                        style = MichiTypography.metadata,
                                        color = TextSecondary,
                                    )
                                } else {
                                    AtlasEmptyNotice(eyebrow = "MAPA MUSICAL",
                                        title = "Sin conexiones verificadas",
                                        description = "Todavía no hay relaciones documentadas para este género.",
                                        icon = Icons.Filled.Explore)
                                }
                            }
                        } else {
                            Text("Selecciona una conexión para conocer su fundamento",
                                style = MichiTypography.microLabel, color = TextSecondary)
                            AtlasEditorialPair(minWidth = 300.dp, spacing = 6.dp, first = {
                                AtlasChoiceButton(label = "Todas", checked = !localRelationsOnly,
                                    onClick = { if (graphIsCurrent()) { localRelationsOnly = false; selectedRelationId = null; comparedRelationId = null } },
                                    tag = "michi_atlas_relations_all", identity = pageGeneration)
                            }, second = {
                                AtlasChoiceButton(label = "En mi biblioteca", checked = localRelationsOnly,
                                    onClick = { if (graphIsCurrent()) { localRelationsOnly = true; selectedRelationId = null; comparedRelationId = null } },
                                    tag = "michi_atlas_relations_local", identity = pageGeneration)
                            })
                            AtlasEditorialPair(minWidth = 300.dp, spacing = 6.dp, first = {
                                AtlasChoiceButton(label = "Diagrama", checked = relationViewGraph,
                                    onClick = { if (graphIsCurrent()) { relationViewGraph = true; selectedRelationId = null; comparedRelationId = null } },
                                    tag = "michi_atlas_view_diagram", identity = pageGeneration)
                            }, second = {
                                AtlasChoiceButton(label = "Lista", checked = !relationViewGraph,
                                    onClick = { if (graphIsCurrent()) { relationViewGraph = false; selectedRelationId = null; comparedRelationId = null } },
                                    tag = "michi_atlas_view_list", identity = pageGeneration)
                            })
                            if (visibleRelations.isEmpty()) {
                                Text("No hay conexiones documentadas con música en tu biblioteca.",
                                    style = MichiTypography.metadata, color = TextSecondary,
                                    modifier = Modifier.padding(12.dp)
                                        .testTag("michi_atlas_relations_local_empty"))
                            }
                            if (visibleRelations.isNotEmpty()) {
                                if (relationViewGraph) {
                                    MichiAtlasRelationGraph(
                                        centreTitle = activeTitle,
                                        relations = visibleRelations,
                                        selectedRelationId = selectedRelationId,
                                        hasLocalTracks = { id ->
                                            scopeGenreIndex[id]?.tracks?.isNotEmpty() == true
                                        },
                                        onSelect = { id ->
                                            if (graphIsCurrent() && visibleRelations.any { atlasRelationSelectionKey(it) == id }) {
                                                comparedRelationId = null
                                                selectedRelationId = if (selectedRelationId == id) null else id
                                            }
                                        },
                                        onPageChange = { if (graphIsCurrent()) { selectedRelationId = null; comparedRelationId = null } },
                                        isCurrent = ::graphIsCurrent,
                                    )
                                } else {
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    items(visibleRelations, key = { "${it.toGenreId}:${it.kind}" }) { edge ->
                                        val highlighted = atlasRelationSelectionKey(edge) == selectedRelationId
                                        val target = edge.targetDisplayName.ifBlank { edge.toGenreId }
                                        val edgeGuard = rememberUI9RowGuard(listOf(graphGeneration, edge, highlighted))
                                        AeroSurface(role = AeroSurfaceRole.Raised,
                                            finish = AeroFinish.Satin,
                                            modifier = Modifier.widthIn(min = 124.dp, max = 184.dp)
                                                .heightIn(min = MichiSpacing.minTouchTarget)
                                                .testTag("michi_atlas_relation_${edge.toGenreId}")
                                                .semantics {
                                                    contentDescription = "$target: ${atlasRelationLabel(edge.kind)}"
                                                    selected = highlighted
                                                },
                                            contentPadding = 12.dp,
                                            onClick = UI9BoundRowAction(edgeGuard) {
                                                if (graphIsCurrent()) {
                                                    val id = atlasRelationSelectionKey(edge)
                                                    comparedRelationId = null
                                                    selectedRelationId = if (selectedRelationId == id) null else id
                                                }
                                            },
                                        ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(if (highlighted) "✓ $target" else target, style = MichiTypography.cardTitle,
                                                color = PureWhite, maxLines = if (LocalConfiguration.current.fontScale >= 1.3f) Int.MAX_VALUE else 2)
                                            Text(atlasRelationLabel(edge.kind),
                                                style = MichiTypography.microLabel,
                                                color = if (highlighted && !highContrast) PrimaryPinkContainer else TextSecondary,
                                                maxLines = 2)
                                            val destination = scopeGenreIndex[edge.toGenreId]
                                            Text(
                                                if (destination != null)
                                                    "${destination.tracks.size} pistas locales"
                                                else "Sin pistas locales",
                                                style = MichiTypography.microLabel,
                                                color = if (destination != null && !highContrast) PrimaryPinkContainer else TextSecondary,
                                                maxLines = 1,
                                            )
                                        }
                                        }
                                    }
                                }
                                }
                            }
                            if (selectedRelation != null) {
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                                        .testTag("michi_atlas_relation_detail"),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(atlasRelationLabel(selectedRelation.kind),
                                        style = MichiTypography.microLabel, color = if (highContrast) PureWhite else PrimaryPinkContainer)
                                    Text(selectedRelation.explanation,
                                        style = MichiTypography.metadata, color = PureWhite)
                                    Text("Fuentes de esta conexión", style = MichiTypography.microLabel,
                                        color = TextSecondary)
                                    selectedRelation.sources.take(3)
                                        .filter(::atlasSourceIsSafe)
                                        .forEachIndexed { sourceIndex, source ->
                                            AtlasTextAction(label = source.title, external = true,
                                                identity = listOf(relationGeneration, source),
                                                modifier = Modifier.testTag("michi_atlas_relation_source_" +
                                                    "${selectedRelation.toGenreId}_$sourceIndex"),
                                                onClick = {
                                                    if (relationIsCurrent() && mayOpenPageSource(source)) {
                                                        runCatching { uriHandler.openUri(source.url) }
                                                    }
                                                })
                                        }
                                    if (targetPage != null) {
                                        // K12: compare two PUBLISHED editorial pages, never raw tags.
                                        // Only the selected, source-backed relation may open comparison.
                                        AtlasTextAction(label = "Comparar con ${targetPage.displayName}",
                                            identity = relationGeneration,
                                            modifier = Modifier.testTag("michi_atlas_compare_open"),
                                            onClick = {
                                                if (!relationIsCurrent()) return@AtlasTextAction
                                                val id = atlasRelationSelectionKey(selectedRelation)
                                                comparedRelationId = if (comparedRelationId == id) null else id
                                            })
                                        if (comparedRelationId ==
                                                atlasRelationSelectionKey(selectedRelation)) {
                                            comparisonResult?.takeIf { relationIsCurrent() }?.let { comparison ->
                                                MichiAtlasGenreComparePanel(
                                                    comparison = comparison,
                                                    onDismiss = { if (relationIsCurrent()) comparedRelationId = null },
                                                    onOpenSource = { source ->
                                                        if (comparisonSourceIsCurrent(source)) {
                                                            runCatching { uriHandler.openUri(source.url) }
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                        AtlasTextAction(label = "Explorar ${targetPage.displayName}",
                                            identity = listOf(relationGeneration, targetReady),
                                            modifier = Modifier.testTag("michi_atlas_explore_${selectedRelation.toGenreId}"),
                                            onClick = {
                                                if (!relationIsCurrent() || liveTargetEvidence != targetReady) return@AtlasTextAction
                                                val next = atlasAdvanceRoute(
                                                    trail, currentId, selectedRelation,
                                                    destinationPublished = targetPage.genreId == selectedRelation.toGenreId,
                                                )
                                                if (next != null) replaceTrail(next)
                                            })
                                    } else {
                                        Text("Ficha de destino en preparación. La relación puede " +
                                            "consultarse, pero aún no abre otra pantalla.",
                                            style = MichiTypography.microLabel,
                                            color = TextSecondary,
                                            modifier = Modifier.testTag("michi_atlas_target_not_published"))
                                    }
                                }
                            }
                        }
                    }
                }
                // K09: a listening route is built from verified directed edges,
                // yet each recording remains only a LOCAL example of its genre.
                AeroSurface(
                    role = AeroSurfaceRole.Content,
                    finish = AeroFinish.Plain,
                    borderStroke = BorderStroke(
                        1.dp,
                        if (highContrast) PureWhite else TertiaryCyan.copy(alpha = 0.42f),
                    ),
                    contentPadding = 12.dp,
                    modifier = Modifier.fillMaxWidth().testTag("michi_atlas_listening_route"),
                ) {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "RECORRIDO EN TU BIBLIOTECA",
                            style = MichiTypography.microLabel,
                            color = if (highContrast) PureWhite else TertiaryCyan,
                        )
                        Text("Ruta de escucha Atlas", style = MichiTypography.cardTitle,
                            color = PureWhite)
                        Text("Comienza en el género actual y continúa por sus conexiones directas. Las relaciones " +
                            "son históricas; las canciones elegidas no prueban influencias.",
                            style = MichiTypography.metadata, color = TextSecondary)
                        when {
                            readyListeningRoute == null -> Text("Preparando ruta local…",
                                style = MichiTypography.microLabel, color = TextSecondary,
                                modifier = Modifier.testTag("michi_atlas_route_loading"))
                            readyListeningRoute.stops.size < 2 -> Text(
                                "No hay dos géneros conectados con canciones reproducibles " +
                                    "en esta biblioteca.",
                                style = MichiTypography.microLabel, color = TextSecondary,
                                modifier = Modifier.testTag("michi_atlas_route_empty"))
                            else -> {
                                readyListeningRoute.stops.forEachIndexed { index, stop ->
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("${index + 1}. ${stop.displayName} · " +
                                            stop.track.title.ifBlank { "Canción sin título" },
                                            style = MichiTypography.metadata, color = PureWhite,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (stop.relationKind != null) {
                                            Text(atlasRelationLabel(stop.relationKind),
                                                style = MichiTypography.microLabel,
                                                color = TextSecondary)
                                        }
                                    }
                                }
                            }
                        }
                        AeroActionButton(
                            label = if (LocalConfiguration.current.fontScale >= 1.5f) "Escuchar" else "Escuchar recorrido",
                            accessibilityLabel = "Escuchar recorrido",
                            kind = AeroActionKind.Primary,
                            gestureIdentity = queueGeneration,
                            onClick = {
                                val route = dispatchRoute
                                if (queueIsCurrent() && evidenceContextIsCurrent() &&
                                    (editorial != null || dispatchKnowledge == generatedKnowledge) &&
                                    route == readyListeningRoute &&
                                    atlasMayDispatchListeningRoute(route, dispatchGenre,
                                        dispatchCanPlay(), dispatchCollisions) &&
                                    route?.tracks?.all { it.id in dispatchPermittedIds &&
                                        it.id !in dispatchBlockedIds } == true) {
                                    dispatchPlay(requireNotNull(route).tracks, 0)
                                }
                            },
                            enabled = atlasMayDispatchListeningRoute(readyListeningRoute,
                                currentId, localPlaybackAllowed && evidenceContextIsCurrent(), ambiguousIds),
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "michi_atlas_route_play",
                        )
                    }
                }
            }
        }
        item(key = "atlas_library") {
            AtlasSection(Modifier.testTag("michi_atlas_library_section")) {
                Text("TU BIBLIOTECA", style = MichiTypography.microLabel,
                    color = if (highContrast) PureWhite else PrimaryPinkContainer,
                    modifier = Modifier.semantics { heading() })
                if (currentSnapshot == null && currentScopedGenre != null) {
                    Text("Preparando información de tu biblioteca…", color = TextSecondary)
                } else if (currentSnapshot == null) {
                    Box(Modifier.fillMaxWidth().testTag("michi_atlas_external_library_notice")) {
                        AtlasEmptyNotice(eyebrow = "BIBLIOTECA ACTIVA", title = "Sin música local",
                            description = "No tienes pistas clasificadas en $activeTitle dentro de esta biblioteca. Puedes explorar su historia igualmente.",
                            icon = Icons.Filled.LibraryMusic)
                    }
                } else {
                    Text("${currentSnapshot.songCount} " +
                        "${if (currentSnapshot.songCount == 1) "canción" else "canciones"}" +
                        " · ${currentSnapshot.albumCount} " +
                        "${if (currentSnapshot.albumCount == 1) "álbum" else "álbumes"}",
                        style = MichiTypography.cardTitle, color = PureWhite,
                        modifier = Modifier.testTag("michi_atlas_library_count"))
                    if (currentSnapshot.artists.isEmpty()) {
                        Text("No hay artistas identificados en este género.",
                            style = MichiTypography.metadata, color = TextSecondary)
                    } else {
                        Text("Artistas de tus archivos para $activeTitle",
                            style = MichiTypography.metadata, color = TextSecondary)
                        val projections = currentSnapshot.artistProjections.ifEmpty {
                            currentSnapshot.artists.map { AtlasArtistProjection(it, emptyList(), emptyList()) }
                        }
                        projections.forEach { artist ->
                            key(scopeIdentity, currentId, artist) {
                                val displayName = canonicalNameByCredit[artist.credit.trim()] ?: artist.credit
                                val navigation = artistNavigation
                                val canOpen = navigation != null && try {
                                    navigation.canOpen(artist)
                                } catch (_: Exception) { false }
                                val limited = artist.projectionLimitExceeded && !artist.ambiguous
                                val needsReview = artist.ambiguous ||
                                    (!limited && !canOpen && artist.occurrences.map { it.literalCredit }.distinct().size > 1)
                                val label = when {
                                    needsReview -> "• $displayName · Identidad por revisar"
                                    limited -> "• $displayName · Proyección demasiado grande"
                                    else -> "• $displayName"
                                }
                                if (canOpen && navigation != null) {
                                    val rowGuard = rememberUI9RowGuard(
                                        listOf(scopeIdentity, pageGeneration, artist),
                                        canOpen && dispatchAlive && pageIsCurrent(),
                                    )
                                    TextButton(
                                        onClick = {
                                            rowGuard.dispatch {
                                                if (pageIsCurrent() && navigation.canOpen(artist)) navigation.open(artist)
                                            }
                                        },
                                        enabled = dispatchAlive && pageIsCurrent(),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .then(rowGuard.modifier)
                                            .testTag("michi_atlas_artist_${artist.credit}"),
                                    ) {
                                        Text(label, style = MichiTypography.metadata,
                                            color = PureWhite, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                    }
                                } else {
                                    Text(label, style = MichiTypography.metadata,
                                        color = PureWhite, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("michi_atlas_artist_${artist.credit}"))
                                }
                            }
                        }
                    }
                    if (!playbackReady) {
                        Text("Verificando las pistas disponibles…",
                            style = MichiTypography.microLabel, color = TextSecondary,
                            modifier = Modifier.testTag("michi_atlas_playability_loading"))
                    }
                    AeroActionButton(label = if (LocalConfiguration.current.fontScale >= 1.5f) {
                        if (playableTracks.isNotEmpty()) "Escuchar" else "Sin pistas"
                    } else if (playableTracks.isNotEmpty()) "Escuchar este género" else "Sin pistas reproducibles",
                        icon = Icons.Filled.PlayArrow, kind = AeroActionKind.Primary,
                        gestureIdentity = queueGeneration, modifier = Modifier.fillMaxWidth(),
                        accessibilityLabel = "Reproducir música de $activeTitle desde Atlas",
                            onClick = {
                                val snapshot = dispatchSnapshot
                                if (queueIsCurrent() && trail.lastOrNull() == currentId &&
                                    dispatchScope == scopeIdentity && dispatchGenre == currentId &&
                                    (isOrigin || evidenceContextIsCurrent()) && snapshot == readySnapshot &&
                                    dispatchPermittedIds == playableTrackIds && dispatchBlockedIds == globallyBlockedTrackIds &&
                                    atlasMayDispatch(snapshot, dispatchGenre, 0, dispatchCanPlay())) {
                                    dispatchPlay(requireNotNull(snapshot).tracks, 0)
                                }
                            },
                        enabled = localPlaybackAllowed && playbackReady && playableTracks.isNotEmpty())
                    if (playbackReady) {
                        Text("Canciones de tu colección", style = MichiTypography.cardTitle,
                            color = PureWhite)
                        OutlinedTextField(
                            value = songQuery,
                            onValueChange = { next ->
                                if (libraryControlsAreCurrent()) {
                                    songQuery = next.take(96)
                                    songPage = 0
                                }
                            },
                            label = { Text("Buscar en el género", style = MichiTypography.microLabel) },
                            placeholder = { Text("Canción, artista o álbum", style = MichiTypography.metadata) },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = if (songQuery.isNotEmpty()) ({
                                MichiIconAction(icon = Icons.Filled.Close,
                                    contentDescription = "Limpiar búsqueda Atlas",
                                    gestureIdentity = listOf(pageGeneration, songQuery),
                                    onClick = { if (libraryControlsAreCurrent()) { songQuery = ""; songPage = 0 } },
                                    tint = PureWhite, minTargetSize = MichiSpacing.minTouchTarget)
                            }) else null,
                            textStyle = MichiTypography.metadata,
                            shape = MichiShapes.md,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = if (highContrast) PureWhite else PrimaryPinkContainer,
                                unfocusedBorderColor = if (highContrast) PureWhite else TextSecondary,
                                focusedTextColor = PureWhite, unfocusedTextColor = PureWhite,
                                focusedLabelColor = PureWhite, unfocusedLabelColor = TextSecondary,
                            ),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                                .testTag("michi_atlas_song_search"),
                        )
                        AtlasEditorialPair(minWidth = 300.dp, spacing = 6.dp, first = {
                            AtlasChoiceButton(label = "Todas", checked = !availableOnly,
                                onClick = { if (libraryControlsAreCurrent()) { availableOnly = false; songPage = 0 } },
                                tag = "michi_atlas_filter_all", identity = pageGeneration)
                        }, second = {
                            AtlasChoiceButton(label = "Reproducibles", checked = availableOnly,
                                onClick = { if (libraryControlsAreCurrent()) { availableOnly = true; songPage = 0 } },
                                tag = "michi_atlas_filter_playable", identity = pageGeneration)
                        })
                        if (songResults == null) {
                            Text("Preparando resultados…", style = MichiTypography.microLabel,
                                color = TextSecondary,
                                modifier = Modifier.testTag("michi_atlas_song_search_loading"))
                        } else if (previews.isEmpty()) {
                            Text("No hay canciones que coincidan con este filtro.",
                                style = MichiTypography.metadata, color = TextSecondary,
                                modifier = Modifier.testTag("michi_atlas_playable_empty"))
                        }
                        previews.forEachIndexed { position, preview ->
                            val playableIndex = preview.playbackIndex
                            val title = preview.track.title.ifBlank { "Canción sin título" }
                            val artist = preview.track.artist.ifBlank { "Artista desconocido" }
                            if (position > 0) HorizontalDivider(color = TextSecondary.copy(alpha = if (highContrast) 0.8f else 0.18f))
                            Row(
                                Modifier.fillMaxWidth()
                                    .ui9RowClickable(listOf(rowGeneration, preview.track.id, preview.track.sourceId, preview.track.filepath),
                                        enabled = localPlaybackAllowed && playableIndex != null, role = Role.Button) {
                                        val snapshot = dispatchSnapshot
                                        if (queueIsCurrent() && trail.lastOrNull() == currentId &&
                                            dispatchScope == scopeIdentity && dispatchGenre == currentId &&
                                            (isOrigin || evidenceContextIsCurrent()) && snapshot == readySnapshot &&
                                            songResultsAreCurrent() &&
                                            preview.track.id in dispatchPermittedIds && preview.track.id !in dispatchBlockedIds &&
                                            dispatchPermittedIds == playableTrackIds && dispatchBlockedIds == globallyBlockedTrackIds &&
                                            atlasMayDispatchTrack(snapshot, dispatchGenre, preview,
                                                dispatchCanPlay())) {
                                            dispatchPlay(requireNotNull(snapshot).tracks,
                                                requireNotNull(playableIndex))
                                        }
                                    }
                                    .heightIn(min = MichiSpacing.minTouchTarget)
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("michi_atlas_track_$position")
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "$title, $artist"
                                        if (playableIndex == null || !localPlaybackAllowed) stateDescription = "No disponible"
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null,
                                    tint = if (localPlaybackAllowed && playableIndex != null && !highContrast)
                                        PrimaryPinkContainer else TextSecondary)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(title, style = MichiTypography.cardTitle,
                                    color = if (playableIndex == null) TextSecondary else PureWhite,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(artist, style = MichiTypography.microLabel,
                                    color = TextSecondary, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                if (playableIndex == null || !localPlaybackAllowed) {
                                    Text("No disponible", style = MichiTypography.microLabel, color = TextSecondary)
                                }
                                }
                            }
                        }
                        songResults?.let { page ->
                            if (page.matchingTracks > ATLAS_TRACK_PREVIEW_LIMIT) {
                                AtlasPager(summary = "Página ${page.pageIndex + 1} · ${page.matchingTracks} resultados",
                                    identity = rowGeneration,
                                    previousTag = "michi_atlas_song_previous", nextTag = "michi_atlas_song_next",
                                    canPrevious = atlasTrackPageStep(page, songPage, -1) != null,
                                    canNext = atlasTrackPageStep(page, songPage, 1) != null,
                                    onPrevious = { if (songResultsAreCurrent()) atlasTrackPageStep(page, songPage, -1)?.let { songPage = it } },
                                    onNext = { if (songResultsAreCurrent()) atlasTrackPageStep(page, songPage, 1)?.let { songPage = it } })
                            }
                        }
                    }
                    if (onOpenLibraryGenre != null) {
                        AtlasTextAction(label = "Ver canciones en Biblioteca", identity = pageGeneration,
                            modifier = Modifier.testTag("michi_atlas_open_library_${currentId}"),
                            onClick = {
                                // The panel is the only authority allowed to switch library detail.
                                if (pageIsCurrent() && dispatchScope == scopeIdentity &&
                                    dispatchGenre == currentId && (isOrigin || evidenceContextIsCurrent()) &&
                                    currentScopedGenre != null && dispatchLocalGenre == currentScopedGenre) {
                                    dispatchOpenLibrary?.invoke(currentId)
                                }
                            })
                    }
                }
            }
        }
        item(key = "atlas_history") {
            AtlasSection(Modifier.testTag("michi_atlas_history_section")) {
                Text("Historia y evolución", style = MichiTypography.sectionTitle, color = PureWhite,
                    modifier = Modifier.semantics { heading() })
                if (editorial == null && generatedKnowledge != null) {
                    generatedKnowledge.milestones.forEach { milestone ->
                        Text("${milestone.period} · ${milestone.title}",
                            style = MichiTypography.cardTitle, color = PureWhite)
                        Text(milestone.description, style = MichiTypography.metadata, color = TextSecondary)
                        AtlasTextAction(label = milestone.source.title, external = true,
                            identity = listOf(pageGeneration, generatedKnowledge, milestone.source),
                            onClick = {
                                if (mayOpenGeneratedSource(generatedKnowledge, milestone.source)) {
                                    runCatching { uriHandler.openUri(milestone.source.url) }
                                }
                            })
                    }
                    if (generatedKnowledge.milestones.isEmpty()) Text("Sin hitos documentados adicionales.",
                        style = MichiTypography.metadata, color = TextSecondary)
                } else if (editorial == null && generatedKnowledge == null) {
                    Text("Cronología pendiente de revisión editorial.",
                        style = MichiTypography.microLabel, color = TextSecondary)
                } else if (editorial == null || editorial.milestones.isEmpty()) {
                    Text("Aún no hay una cronología revisada para este género.",
                        style = MichiTypography.metadata, color = TextSecondary)
                } else {
                    editorial.milestones.forEachIndexed { index, milestone ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(milestone.period, style = MichiTypography.microLabel,
                                color = if (highContrast) PureWhite else PrimaryPinkContainer)
                            Text(milestone.title, style = MichiTypography.cardTitle,
                                color = PureWhite)
                            Text(milestone.description, style = MichiTypography.metadata,
                                color = TextSecondary)
                            if (atlasSourceIsSafe(milestone.source)) {
                                AtlasTextAction(label = "Consultar fuente · ${milestone.source.title}", external = true,
                                    identity = listOf(pageGeneration, milestone.source),
                                    accessibilityLabel = "Abrir fuente de hito: ${milestone.source.title}",
                                    modifier = Modifier.testTag("michi_atlas_milestone_source_$index"),
                                    onClick = { if (mayOpenPageSource(milestone.source)) runCatching { uriHandler.openUri(milestone.source.url) } })
                            }
                        }
                    }
                }
            }
        }
        item(key = "atlas_scenes") {
            AtlasSection(Modifier.testTag("michi_atlas_scenes_section")) {
                Text("Escenas musicales", style = MichiTypography.sectionTitle, color = PureWhite,
                    modifier = Modifier.semantics { heading() })
                val scenes = editorial?.scenes ?: generatedKnowledge?.scenes.orEmpty()
                if (scenes.isEmpty()) {
                    Text(
                        if (editorial == null && generatedKnowledge == null) "Escenas pendientes de revisión editorial."
                        else "No se han documentado escenas geográficas para esta ficha.",
                        style = if (editorial == null && generatedKnowledge == null) MichiTypography.microLabel else MichiTypography.metadata,
                        color = TextSecondary,
                    )
                } else {
                    scenes.forEachIndexed { index, scene ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(scene.place, style = MichiTypography.cardTitle, color = PureWhite)
                            Text(scene.period, style = MichiTypography.microLabel,
                                color = if (highContrast) PureWhite else PrimaryPinkContainer)
                            Text(scene.context, style = MichiTypography.metadata,
                                color = TextSecondary)
                            if (atlasSourceIsSafe(scene.source)) {
                                AtlasTextAction(label = "Consultar fuente · ${scene.source.title}", external = true,
                                    identity = listOf(pageGeneration, scene.source),
                                    accessibilityLabel = "Abrir fuente de la escena: ${scene.source.title}",
                                    modifier = Modifier.testTag("michi_atlas_scene_source_$index"),
                                    onClick = { if (mayOpenPageSource(scene.source)) runCatching { uriHandler.openUri(scene.source.url) } })
                            }
                        }
                    }
                }
            }
        }
        item(key = "atlas_sources") {
            AtlasSection(Modifier.testTag("michi_atlas_sources_section")) {
                Text("Fuentes y procedencia", style = MichiTypography.sectionTitle,
                    color = PureWhite, modifier = Modifier.semantics { heading() })
                if (knowledgeProvider == null) {
                    // Diagnostic is loaded only while this section is composed;
                    // the visible result is fenced by provider and epoch.
                    val editorialStatus by keyedProduceState<AtlasEditorialStatus?>(null,
                        arrayOf(activeKnowledgeProvider, evidenceEpoch)) {
                            if (!evidenceEpoch.updating) {
                                val result = MichiAtlasEvidenceStore.inspect(knowledgeContext, effectiveImportVerifier)
                                if (activeKnowledgeProvider.changes.value == evidenceEpoch) value = result
                            }
                    }
                    val status = editorialStatus.takeIf { evidenceContextIsCurrent() }
                    Text(status?.let(::atlasEditorialStatusText) ?: "Comprobando conocimiento documental…",
                        style = MichiTypography.metadata, color = TextSecondary,
                        modifier = Modifier.testTag("michi_atlas_editorial_status"))
                }
                if (canImport) {
                    AeroActionButton(label = if (LocalConfiguration.current.fontScale >= 1.5f) "Actualizar" else "Actualizar conocimiento",
                        accessibilityLabel = "Actualizar conocimiento", kind = AeroActionKind.Secondary,
                        modifier = Modifier.fillMaxWidth(), gestureIdentity = renderedImportGeneration,
                        enabled = !evidenceEpoch.updating, testTag = "michi_atlas_import_open",
                        onClick = {
                        if (evidenceContextIsCurrent() && dispatchGenre == originId &&
                            trail == proposedTrail && !showImport &&
                            importGeneration === renderedImportGeneration) {
                            importGeneration = Any()
                            showImport = true
                        }
                    })
                }

                // K12 coverage is computed from THIS library's canonical keys.
                // A drafted editorial page is not a measure of world genre coverage.
                val coverage = remember(scopeGenreIndex) {
                    atlasScopedEditorialCoverage(scopeGenreIndex)
                }
                Text(
                    "Cobertura del catálogo inicial en tu biblioteca: " +
                        "${coverage.withEditorialPage} de ${coverage.unambiguousGenreCount} " +
                        "géneros identificables.",
                    style = MichiTypography.metadata,
                    color = TextSecondary,
                    modifier = Modifier.testTag("michi_atlas_editorial_coverage"),
                )
                if (coverage.duplicateCanonicalIds > 0) {
                    Text("${coverage.duplicateCanonicalIds} identidades duplicadas " +
                        "se excluyen del recuento de géneros identificables.",
                        style = MichiTypography.microLabel,
                        color = TextSecondary)
                }
                val knowledgeReady = currentKnowledge as? AtlasKnowledgeState.Ready
                if (currentId in atlasPresentGenreIds && knowledgeReady != null) {
                    Text(if (knowledgeReady.saved) "Ficha documental local guardada."
                        else "Ficha documental disponible; no se pudo guardar.",
                        style = MichiTypography.microLabel, color = TextSecondary,
                        modifier = Modifier.testTag("michi_atlas_knowledge_status"))
                }
                if (editorial == null && evidenceEpoch.updating) {
                    Text("Actualizando evidencia documental…", style = MichiTypography.metadata,
                        color = TextSecondary)
                } else if (editorial == null && currentKnowledge == AtlasKnowledgeState.Unavailable) {
                    Text("La evidencia local no está disponible. No se mostrarán fichas antiguas.",
                        style = MichiTypography.metadata, color = TextSecondary)
                }
                if (editorial == null && generatedKnowledge != null) {
                    generatedKnowledge.reviews.forEachIndexed { index, review ->
                        val section = when {
                            index == 0 -> "Resumen"
                            index <= generatedKnowledge.milestones.size -> "Hito $index"
                            index <= generatedKnowledge.milestones.size + generatedKnowledge.scenes.size ->
                                "Escena ${index - generatedKnowledge.milestones.size}"
                            else -> "Relación ${index - generatedKnowledge.milestones.size - generatedKnowledge.scenes.size}"
                        }
                        Text("$section: " +
                            "revisión ${review.approvalId} · licencia ${review.licenseRef}",
                            style = MichiTypography.microLabel, color = TextSecondary)
                    }
                    atlasEvidenceSources(generatedKnowledge).forEach { source ->
                            AtlasTextAction(label = source.title, external = true,
                                identity = listOf(pageGeneration, generatedKnowledge, source),
                                onClick = {
                                    if (mayOpenGeneratedSource(generatedKnowledge, source)) {
                                        runCatching { uriHandler.openUri(source.url) }
                                    }
                                })
                        }
                } else if (editorial == null) {
                    Text("Todavía no hay referencias editoriales para esta clasificación.",
                        style = MichiTypography.metadata, color = TextSecondary)
                } else {
                    Text("Fichas originales y fuentes consultables. " +
                        "La biblioteca musical no se envía a estos sitios.",
                        style = MichiTypography.metadata, color = TextSecondary)
                    atlasPageSources(editorial).forEachIndexed { index, source ->
                        AtlasTextAction(label = source.title, external = true,
                            identity = listOf(pageGeneration, source),
                            modifier = Modifier.testTag("michi_atlas_source_$index"),
                            onClick = {
                                if (mayOpenPageSource(source)) {
                                    // System browser only after an explicit tap. No implicit fetch.
                                    runCatching { uriHandler.openUri(source.url) }
                                }
                            })
                    }
                }
            }
        }
        }
        } // bounded reading column
        } // AeroScreen
    }
}

private fun atlasEvidenceEpochMatches(
    provider: AtlasKnowledgeEvidenceProvider,
    expected: AtlasEvidenceEpoch,
): Boolean = provider.changes.value == expected

private class KeyedProduceStateScope<T>(
    private val state: MutableState<T>,
    override val coroutineContext: CoroutineContext,
) : ProduceStateScope<T>, MutableState<T> by state {
    override suspend fun awaitDispose(onDispose: () -> Unit): Nothing {
        try {
            awaitCancellation()
        } finally {
            onDispose()
        }
    }
}

/**
 * Equivalent to `key(*keys) { produceState(...) }` without a movable key group.
 * A changed key synchronously resets the state to [initialValue] and cancels
 * the previous producer, avoiding stale scope projections and slot drift.
 */
@Composable
private fun <T> keyedProduceState(
    initialValue: T,
    keys: Array<Any?>,
    producer: suspend ProduceStateScope<T>.() -> Unit,
): State<T> {
    val state = remember(*keys) { mutableStateOf(initialValue) }
    LaunchedEffect(*keys) {
        KeyedProduceStateScope(state, coroutineContext).producer()
    }
    return state
}

@Composable
private fun AtlasSection(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    AeroSurface(role = AeroSurfaceRole.Content, modifier = modifier.fillMaxWidth(),
        finish = AeroFinish.Satin, contentPadding = 16.dp) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content)
    }
}

/** Single explicit compact banner pill CTA (32–36dp visual inside >=48dp touch target);
 *  does NOT alter global AeroActionButton. */
@Composable
internal fun AtlasBannerAction(genre: LibraryGenre, compact: Boolean, gestureIdentity: Any = genre.id, onOpenAtlas: () -> Unit) {
    if (!atlasGenreIsEligible(genre)) return
    val label = "Atlas"
    val touchMod = Modifier
        .heightIn(min = 48.dp)
        .widthIn(min = 88.dp, max = if (compact) 104.dp else 112.dp)
        .testTag("michi_atlas_open_${genre.id}")
        .semantics(mergeDescendants = true) {
            contentDescription = "Explorar Atlas de ${genre.title}"
            role = Role.Button
        }
        .ui9RowClickable(listOf(gestureIdentity, genre.id, "atlas-banner")) { onOpenAtlas() }
    Box(modifier = touchMod, contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = SurfaceObsidian.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, PureWhite.copy(alpha = 0.28f)),
            modifier = Modifier.heightIn(min = 34.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Explore,
                    contentDescription = null,
                    tint = TertiaryCyan,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = label,
                    color = PureWhite,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Width is the available content width, not the physical device category. */
internal fun atlasUsesEditorialPair(widthDp: Float, fontScale: Float, minWidthDp: Float): Boolean =
    widthDp.isFinite() && fontScale.isFinite() && minWidthDp.isFinite() &&
        minWidthDp > 0f && widthDp >= minWidthDp && fontScale >= 0.5f && fontScale < 1.3f

/** Same two content slots and callbacks in either layout. Never duplicate a provider or list. */
@Composable
internal fun AtlasEditorialPair(
    minWidth: Dp,
    spacing: Dp,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (atlasUsesEditorialPair(maxWidth.value, LocalConfiguration.current.fontScale, minWidth.value)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalAlignment = Alignment.Top) {
                Box(Modifier.weight(1f)) { first() }
                Box(Modifier.weight(1f)) { second() }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
                first()
                second()
            }
        }
    }
}

@Composable
private fun AtlasChoiceButton(label: String, checked: Boolean, tag: String, identity: Any, onClick: () -> Unit) {
    AeroActionButton(label = if (checked) "✓ $label" else label,
        onClick = onClick, kind = if (checked) AeroActionKind.Secondary else AeroActionKind.Quiet,
        modifier = Modifier.fillMaxWidth().semantics { selected = checked },
        accessibilityLabel = label, testTag = tag, gestureIdentity = listOf(identity, tag, checked))
}

/** Multiline editorial links: shared typography and UI9 row admission, no extra material layer. */
@Composable
internal fun AtlasTextAction(
    label: String, identity: Any, onClick: () -> Unit,
    modifier: Modifier = Modifier, external: Boolean = false,
    accessibilityLabel: String = if (external) "Abrir fuente externa: $label" else label,
) {
    val ink = if (LocalVisualPreferences.current.highContrast) PureWhite else PrimaryPinkContainer
    Row(modifier.fillMaxWidth().clip(MichiShapes.sm)
        .ui9RowClickable(identity, enabled = true, role = Role.Button, onClick = onClick)
        .heightIn(min = MichiSpacing.minTouchTarget)
        .semantics(mergeDescendants = true) { contentDescription = accessibilityLabel }
        .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MichiTypography.metadata, color = ink, modifier = Modifier.weight(1f))
        Text(if (external) "↗" else "›", style = MichiTypography.cardTitle, color = ink,
            modifier = Modifier.clearAndSetSemantics {})
    }
}

/** Stable previous/next actions with readable summary above, never squeezed between buttons. */
@Composable
internal fun AtlasPager(summary: String, identity: Any, canPrevious: Boolean, canNext: Boolean,
    previousTag: String, nextTag: String, onPrevious: () -> Unit, onNext: () -> Unit,
    modifier: Modifier = Modifier, directAction: Boolean = false) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(summary, style = MichiTypography.microLabel, color = TextSecondary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        AtlasEditorialPair(minWidth = 280.dp, spacing = 6.dp,
            first = { AeroActionButton(label = "Anterior", onClick = onPrevious, enabled = canPrevious,
                kind = AeroActionKind.Quiet, modifier = Modifier.fillMaxWidth(), testTag = previousTag,
                gestureIdentity = listOf(identity, previousTag), directAction = directAction) },
            second = { AeroActionButton(label = "Siguiente", onClick = onNext, enabled = canNext,
                kind = AeroActionKind.Quiet, modifier = Modifier.fillMaxWidth(), testTag = nextTag,
                gestureIdentity = listOf(identity, nextTag), directAction = directAction) })
    }
}

/** A short window keeps the entire vertical viewport scrollable, especially at large type. */
internal fun atlasStickyToolbarAllowed(heightDp: Float, fontScale: Float, routeDepth: Int): Boolean =
    heightDp.isFinite() && fontScale.isFinite() && fontScale >= 0.5f && routeDepth in 1..8 &&
        heightDp >= (if (routeDepth > 1 || fontScale >= 1.5f) 480f else 360f)

/** Atlas uses the same Aero surface and type, without the technical-cyan accent
 * of the host's general AeroEmptyEditorial. It is an editorial, not audio status. */
@Composable
private fun AtlasEmptyNotice(eyebrow: String, title: String, description: String, icon: ImageVector) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = PureWhite)
            Text(eyebrow, style = MichiTypography.microLabel, color = TextSecondary)
        }
        Text(title, style = MichiTypography.cardTitle, color = PureWhite,
            modifier = Modifier.semantics { heading() })
        Text(description, style = MichiTypography.metadata, color = TextSecondary)
    }
}
