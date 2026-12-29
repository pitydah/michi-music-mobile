package org.michimusic.mobile.ui.components

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.michimusic.mobile.artist.ArtistBatchHistory
import org.michimusic.mobile.artist.ArtistBatchSourceContext
import org.michimusic.mobile.artist.ArtistEnrichmentBatchCoordinator
import org.michimusic.mobile.artist.ArtistEnrichmentPermissions
import org.michimusic.mobile.artist.ArtistEnrichmentRunMode
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistBulkDurableSessionStore
import org.michimusic.mobile.artist.ArtistBulkHistoricalEntry
import org.michimusic.mobile.artist.ArtistBulkHistoryCursor
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import org.michimusic.mobile.artist.ArtistCatalogueObservation
import org.michimusic.mobile.artist.ArtistCatalogueObservationPolicy
import org.michimusic.mobile.artist.ArtistCatalogueObservationStorage
import org.michimusic.mobile.artist.ArtistCatalogueChanges
import org.michimusic.mobile.artist.ArtistAuditChanges
import org.michimusic.mobile.artist.compareArtistAuditHistory
import org.michimusic.mobile.artist.artistAuditPending
import org.michimusic.mobile.artist.ArtistBatchDownloadHistoryPolicy
import org.michimusic.mobile.artist.ArtistBatchRow
import org.michimusic.mobile.artist.ArtistBatchKey
import org.michimusic.mobile.artist.retryableDownload
import org.michimusic.mobile.artist.artistBatchRetryFields
import org.michimusic.mobile.artist.ArtistPostDownloadCoverage
import org.michimusic.mobile.artist.readArtistPostDownloadCoverage
import org.michimusic.mobile.artist.artistPresentationReadGate
import org.michimusic.mobile.artist.ArtistIndividualCandidateRequest
import org.michimusic.mobile.artist.ArtistIndividualConfirmationRelease
import org.michimusic.mobile.artist.ArtistMembershipOccurrence
import org.michimusic.mobile.artist.ArtistVariantConfirmationPlan
import org.michimusic.mobile.artist.ArtistVariantConfirmationConsent
import org.michimusic.mobile.artist.ArtistVariantConfirmationResult
import org.michimusic.mobile.artist.ArtistIndividualIdentityCommitStore
import org.michimusic.mobile.artist.ArtistVariantTrackCorroboration
import org.michimusic.mobile.artist.ArtistVariantTrackReport
import org.michimusic.mobile.artist.ArtistVariantTrackStatus
import org.michimusic.mobile.artist.LocalArtistTagProbe
import org.michimusic.mobile.artist.exactArtistTrackIdentity
import org.michimusic.mobile.artist.prepareArtistIndividualCandidate
import org.michimusic.mobile.artist.prepareArtistIndividualConfirmation
import org.michimusic.mobile.artist.runArtistIndividualConfirmation
import org.michimusic.mobile.library.readIndividualCandidateAlbums
import org.michimusic.mobile.library.readArtistVariantLocalEvidence
import org.michimusic.mobile.library.readVariantConfirmationAlbums
import org.michimusic.mobile.library.captureIndividualConfirmationLease
import org.michimusic.mobile.artist.verifyArtistIndividualIdentityReadback
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.artist.ArtistBatchDownloadRelease
import org.michimusic.mobile.artist.ArtistDownloadOptions
import org.michimusic.mobile.artist.ArtistBatchDownloadConsent
import org.michimusic.mobile.artist.artistDownloadControls
import org.michimusic.mobile.artist.mergeArtistDownload
import org.michimusic.mobile.artist.runArtistBatchDownload
import org.michimusic.mobile.artist.batchResolver
import org.michimusic.mobile.artist.artwork.ArtistArtworkService
import org.michimusic.mobile.artist.artwork.ArtistArtworkAutoNetwork
import org.michimusic.mobile.library.ArtistRoomBatchCommitLeaseFactory
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.mobile.artist.ArtistBatchHistoryPolicy
import org.michimusic.mobile.artist.ArtistBatchHistoryStorage
import org.michimusic.mobile.artist.ArtistBatchHistoryRead
import org.michimusic.mobile.artist.ArtistBatchResearchConsent
import org.michimusic.mobile.artist.ArtistDestinationReceipt
import org.michimusic.mobile.artist.ArtistEnrichmentService
import org.michimusic.mobile.artist.artistResearchPage
import org.michimusic.mobile.artist.artistResearchRetry
import org.michimusic.mobile.artist.mergeArtistResearch
import org.michimusic.mobile.artist.runArtistBatchResearch
import org.michimusic.mobile.artist.ArtistAuditFilter
import org.michimusic.mobile.artist.artistAuditVisibleRows
import org.michimusic.mobile.artist.artistAuditReason
import org.michimusic.mobile.artist.ArtistBatchAdmission
import org.michimusic.mobile.artist.ArtistBatchAuditReadback
import org.michimusic.mobile.artist.ArtistBatchConsent
import org.michimusic.mobile.artist.ArtistBatchMode
import org.michimusic.mobile.artist.ArtistBatchPhase
import org.michimusic.mobile.artist.ArtistBatchPlan
import org.michimusic.mobile.artist.ArtistBatchPlanning
import org.michimusic.mobile.artist.ArtistBatchRowStatus
import org.michimusic.mobile.artist.ArtistBatchState
import org.michimusic.mobile.artist.ArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.ArtistForegroundBatch
import org.michimusic.mobile.artist.artistAuditRetryPlan
import org.michimusic.mobile.artist.auditTotals
import org.michimusic.mobile.artist.mergeArtistAuditRetry
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.verifyCachedArtwork
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.library.planArtistBatchCatalogue
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceContainer
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary

// Process-wide admission: local audit and network research never overlap another shutdown.
internal val artistAuditAdmission = Mutex()

private data class ArtistIndividualReviewUi(val request: ArtistIndividualCandidateRequest,
    val report: ArtistVariantTrackReport, val proposal: ArtistVariantConfirmationPlan?,
    val rows: List<ArtistMembershipOccurrence>, val proofAt: Long)

/** A03/A04: local audit and separately consented, read-only candidate research.
 * No automatic selection, profile or artwork mutation. Confirmed download worker remains gated. */
@Composable
internal fun ArtistBatchCenterHost(
    openRequestId: Int,
    onOpenRequestConsumed: () -> Unit,
    scoped: ArtistScopedCollection,
    memberships: ArtistIdentityMemberships,
    epoch: ArtistContextEpoch,
    contextCurrent: () -> Boolean,
    selectionStore: ArtistEnrichmentSelectionStore,
    artworkStore: ArtistArtworkStore,
    libraryNames: Map<String, String>,
    revalidateDestination: suspend (ArtistDestinationReceipt) -> Boolean,
    onOpenArtist: (ArtistDestinationReceipt) -> Boolean,
    variantCount: Int = 0,
    onOpenVariants: (() -> Unit)? = null,
    musicDatabase: MichiDatabase? = null,
    sourceAlbums: List<LocalAlbum>? = null,
    musicRepository: MusicLibraryRepository? = null,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val liveContext by rememberUpdatedState(contextCurrent)
    val liveRevalidate by rememberUpdatedState(revalidateDestination)
    val liveOpenArtist by rememberUpdatedState(onOpenArtist)
    val liveScoped by rememberUpdatedState(scoped)
    val liveMemberships by rememberUpdatedState(memberships)
    val liveEpoch by rememberUpdatedState(epoch)
    var opened by remember { mutableStateOf(false) }
    var planning by remember { mutableStateOf<ArtistBatchPlanning?>(null) }
    var capturedPlan by remember { mutableStateOf<ArtistBatchPlan?>(null) }
    var capturedCatalogue by remember { mutableStateOf<ArtistBatchPlanning?>(null) }
    var pageIndex by remember { mutableStateOf(0) }
    // Live observations are in-memory only, scoped to this complete catalogue.
    var pageResults by remember { mutableStateOf<Map<Int, Pair<ArtistBatchState, ArtistBatchState>>>(emptyMap()) }
    val catalogueStore = remember(context) { ArtistCatalogueObservationStorage(context) }
    var catalogueBaseline by remember { mutableStateOf<ArtistCatalogueObservationStorage.Read?>(null) }
    var catalogueObservation by remember { mutableStateOf<ArtistCatalogueObservation?>(null) }
    var catalogueChanges by remember { mutableStateOf<ArtistCatalogueChanges?>(null) }
    var auditChanges by remember { mutableStateOf<Map<Int, ArtistAuditChanges>>(emptyMap()) }
    var history by remember { mutableStateOf<ArtistBatchHistory?>(null) }
    var historyRevision by remember { mutableStateOf(0) }
    var historyUnreadable by remember { mutableStateOf(false) }
    var historyBusy by remember { mutableStateOf(false) }
    var historyDetails by remember { mutableStateOf(false) }
    val historyStore = remember(context) { ArtistBatchHistoryStorage(context) }
    val storedDownloadStore = remember(context) { ArtistBatchHistoryStorage.downloads(context) }
    var storedDownloadHistory by remember { mutableStateOf<ArtistBatchHistory?>(null) }
    var storedDownloadUnreadable by remember { mutableStateOf(false) }
    var storedDownloadDetails by remember { mutableStateOf(false) }
    var legacyRows by remember { mutableStateOf<List<ArtistBulkHistoricalEntry>>(emptyList()) }
    var legacyCursor by remember { mutableStateOf<ArtistBulkHistoryCursor?>(null) }
    var legacyMore by remember { mutableStateOf(false) }
    var legacyUnattributed by remember { mutableStateOf(0) }
    var legacyQueried by remember { mutableStateOf(false) }
    var legacyUnreadable by remember { mutableStateOf(false) }
    var legacyReceiptsBusy by remember { mutableStateOf(false) }
    var legacyGeneration by remember { mutableStateOf(0) }
    var legacyJob by remember { mutableStateOf<Job?>(null) }
    // D08: do not even obtain the legacy Room database until the explicit local query.
    val legacyReceiptStore = remember(context) {
        lazy { ArtistBulkDurableSessionStore(ArtistEnrichmentPersistence.database(context)) }
    }
    var singleReview by remember { mutableStateOf<ArtistIndividualReviewUi?>(null) }
    var singleReviewConsent by remember { mutableStateOf(false) }
    fun clearSingleReview() { singleReview = null; singleReviewConsent = false }
    var result by remember { mutableStateOf(ArtistBatchState()) }
    var research by remember { mutableStateOf(ArtistBatchState()) }
    var researching by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var download by remember { mutableStateOf(ArtistBatchState()) }
    // Observations of completed blocks of the current live audit page; never admission/history.
    var postDownloadCoverage by remember { mutableStateOf<ArtistPostDownloadCoverage?>(null) }
    var pageCoverage by remember { mutableStateOf<Map<Int, ArtistPostDownloadCoverage>>(emptyMap()) }
    var downloadOptions by remember { mutableStateOf(ArtistDownloadOptions()) }
    var downloadHistory by remember { mutableStateOf<Map<Int, ArtistBatchState>>(emptyMap()) }
    var auditRequiredPages by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var downloadSeriesOptions by remember { mutableStateOf<Map<Int, ArtistDownloadOptions>>(emptyMap()) }
    fun resetLegacyHistory() {
        legacyGeneration++
        legacyJob?.cancel()
        legacyJob = null
        legacyReceiptsBusy = false
        legacyRows = emptyList()
        legacyCursor = null
        legacyMore = false
        legacyUnattributed = 0
        legacyQueried = false
        legacyUnreadable = false
    }
    fun clearDownloads() {
        download = ArtistBatchState(); downloadHistory = emptyMap(); auditRequiredPages = emptySet()
        postDownloadCoverage = null; pageCoverage = emptyMap()
        downloadSeriesOptions = emptyMap(); downloadOptions = ArtistDownloadOptions()
        storedDownloadHistory = null; storedDownloadDetails = false; storedDownloadUnreadable = false
        resetLegacyHistory()
        clearSingleReview()
        auditChanges = emptyMap()
    }
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var stale by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var filter by remember { mutableStateOf(ArtistAuditFilter.ALL) }
    var query by remember { mutableStateOf("") }
    val foreground = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
    LaunchedEffect(scoped, memberships, epoch) { resetLegacyHistory() }
    fun queryLegacyReceipts(loadMore: Boolean = false) {
        if (legacyReceiptsBusy || busy || historyBusy || !foreground() || !liveContext()) return
        if (loadMore && (!legacyMore || legacyCursor == null)) return
        val expectedScoped = scoped
        val expectedMemberships = memberships
        val expectedEpoch = epoch
        val owner = expectedScoped.identityLibraryId.orEmpty()
        val cursor = if (loadMore) legacyCursor else null
        val token = ++legacyGeneration
        if (!loadMore) {
            legacyRows = emptyList()
            legacyCursor = null
            legacyMore = false
            legacyUnattributed = 0
            legacyQueried = false
            legacyUnreadable = false
        }
        legacyReceiptsBusy = true
        val running = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val page = withContext(Dispatchers.IO) {
                    legacyReceiptStore.value.queryHistoricalPage(owner, cursor)
                }
                val current = token == legacyGeneration && foreground() && liveContext() &&
                    expectedScoped == liveScoped && expectedMemberships == liveMemberships &&
                    expectedEpoch == liveEpoch
                if (current) {
                    legacyRows = if (loadMore) (legacyRows + page.entries).distinctBy { it.sessionId }
                        else page.entries
                    legacyCursor = page.nextCursor
                    legacyMore = page.nextCursor != null
                    legacyUnattributed = page.unattributedCount
                    legacyQueried = true
                    legacyUnreadable = false
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (token == legacyGeneration && foreground() && liveContext() &&
                    expectedScoped == liveScoped && expectedMemberships == liveMemberships &&
                    expectedEpoch == liveEpoch) {
                    legacyQueried = true
                    legacyUnreadable = true
                }
            } finally {
                if (token == legacyGeneration) {
                    legacyReceiptsBusy = false
                    legacyJob = null
                }
            }
        }
        legacyJob = running
        running.start()
    }
    LaunchedEffect(openRequestId) {
        if (openRequestId > 0) {
            onOpenRequestConsumed()
            if (!opened) {
                opened = true; stale = false; result = ArtistBatchState(); research = ArtistBatchState()
                pageIndex = 0; pageResults = emptyMap(); clearDownloads(); capturedCatalogue = null; capturedPlan = null; refresh++
            }
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                job?.cancel()
                legacyGeneration++
                legacyJob?.cancel()
                legacyJob = null
                legacyReceiptsBusy = false
                clearSingleReview()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            job?.cancel()
            legacyGeneration++
            legacyJob?.cancel()
            legacyJob = null
            legacyReceiptsBusy = false
        }
    }
    LaunchedEffect(opened, scoped, memberships, epoch, refresh) {
        if (!opened) return@LaunchedEffect
        // The plan must not silently change under an existing result or running session.
        if (busy) {
            stale = true
            clearSingleReview()
            job?.cancel()
            return@LaunchedEffect
        }
        planning = null
        catalogueObservation = null; catalogueBaseline = null; catalogueChanges = null
        val expected = withContext(Dispatchers.Default) { planArtistBatchCatalogue(scoped, memberships, epoch) }
        if (!liveContext() || scoped != liveScoped || memberships != liveMemberships || epoch != liveEpoch) {
            clearSingleReview()
            stale = true
            return@LaunchedEffect
        }
        // An observed catalogue change invalidates every page, even the currently idle page.
        if (capturedCatalogue != null && capturedCatalogue != expected) {
            clearSingleReview()
            stale = true
            return@LaunchedEffect
        }
        val pages = when (expected) {
            is ArtistBatchPlanning.Ready -> listOf(expected.plan)
            is ArtistBatchPlanning.Paged -> expected.pages
            else -> emptyList()
        }
        // Comparison is informational only; never feed the historical snapshot into admission.
        val observation = withContext(Dispatchers.Default) {
            ArtistCatalogueObservationPolicy.capture(expected, System.currentTimeMillis())
        }
        val baseline = if (observation != null) withContext(Dispatchers.IO) { catalogueStore.read() } else null
        val changes = if (baseline is ArtistCatalogueObservationStorage.Read.Found && observation != null)
            withContext(Dispatchers.Default) { ArtistCatalogueObservationPolicy.compare(baseline.record, observation) } else null
        if (!liveContext() || scoped != liveScoped || memberships != liveMemberships || epoch != liveEpoch) {
            stale = true; return@LaunchedEffect
        }
        catalogueBaseline = baseline; catalogueObservation = observation; catalogueChanges = changes
        planning = expected
        capturedCatalogue = expected
        capturedPlan = pages.getOrNull(pageIndex)
        stale = false
    }
    if (!opened) return
    val pages = when (val p = planning) {
        is ArtistBatchPlanning.Ready -> listOf(p.plan)
        is ArtistBatchPlanning.Paged -> p.pages
        else -> emptyList()
    }
    val plan = pages.getOrNull(pageIndex)
    val valid = !stale && liveContext() && plan != null && plan == capturedPlan && plan.valid()
    LaunchedEffect(plan, historyRevision, stale) {
        history = null
        historyUnreadable = false
        historyDetails = false
        storedDownloadHistory = null
        storedDownloadUnreadable = false
        storedDownloadDetails = false
        if (plan != null && valid && plan.tasks.isNotEmpty()) {
            val key = withContext(Dispatchers.Default) { ArtistBatchHistoryPolicy.key(plan) }
            val found = withContext(Dispatchers.IO) { historyStore.read(key) }
            if (!stale && liveContext() && capturedPlan == plan) when (found) {
                is ArtistBatchHistoryRead.Found -> if (found.history.rows.size == plan.tasks.size) history = found.history
                ArtistBatchHistoryRead.Missing -> Unit
                ArtistBatchHistoryRead.Unreadable -> historyUnreadable = true
            }
            val downloadKey = withContext(Dispatchers.Default) { ArtistBatchDownloadHistoryPolicy.key(plan) }
            val downloaded = withContext(Dispatchers.IO) { storedDownloadStore.read(downloadKey) }
            if (!stale && liveContext() && capturedPlan == plan) when (downloaded) {
                is ArtistBatchHistoryRead.Found -> if (ArtistBatchDownloadHistoryPolicy.matches(plan, downloaded.history))
                    storedDownloadHistory = downloaded.history else storedDownloadUnreadable = true
                ArtistBatchHistoryRead.Missing -> Unit
                ArtistBatchHistoryRead.Unreadable -> storedDownloadUnreadable = true
            }
        }
    }
    fun selectPage(index: Int) {
        if (!valid || busy || historyBusy || index == pageIndex || index !in pages.indices) return
        pageResults = pageResults + (pageIndex to (result to research))
        downloadHistory = downloadHistory + (pageIndex to download)
        pageCoverage = if (postDownloadCoverage == null) pageCoverage - pageIndex
            else pageCoverage + (pageIndex to requireNotNull(postDownloadCoverage))
        pageIndex = index
        capturedPlan = pages[index]
        result = pageResults[index]?.first ?: ArtistBatchState()
        research = pageResults[index]?.second ?: ArtistBatchState()
        download = downloadHistory[index] ?: ArtistBatchState()
        postDownloadCoverage = pageCoverage[index]
        downloadOptions = downloadSeriesOptions[index] ?: ArtistDownloadOptions()
        clearSingleReview()
        storedDownloadHistory = null; storedDownloadDetails = false
        history = null
        notice = null
        filter = ArtistAuditFilter.ALL
        query = ""
        ArtistEnrichmentBatchCoordinator.from(context).recordPageClick()
    }
    suspend fun persistHistory(full: ArtistBatchPlan) {
        // Bounded local terminal observation only. Cancellation never resumes a session.
        val audit = result
        val findings = research
        // Keep the terminal cleanup on the original dispatcher. Nest the IO switch
        // inside NonCancellable so returning from IO cannot skip the cleanup.
        val stored = withContext(NonCancellable) {
            withContext(Dispatchers.IO) {
                try {
                    val record = ArtistBatchHistoryPolicy.capture(full, audit, findings, System.currentTimeMillis())
                    record == null || historyStore.save(record)
                } catch (_: Exception) { false }
            }
        }
        if (!stored) notice = "No se pudo guardar el historial local; la comprobación sigue visible."
        historyRevision++
    }
    suspend fun persistDownloadHistory(full: ArtistBatchPlan, audit: ArtistBatchState, final: ArtistBatchState) {
        // Bounded local terminal observation, no session recovery or provider calls.
        val stored = withContext(NonCancellable) {
            withContext(Dispatchers.IO) {
                try {
                    val record = ArtistBatchDownloadHistoryPolicy.capture(full, audit, final, System.currentTimeMillis())
                    record != null && storedDownloadStore.save(record)
                } catch (_: Exception) { false }
            }
        }
        if (!stored) notice = "No se pudo guardar el historial de descargas; comprueba el estado local antes de repetir."
        historyRevision++
    }
    fun removeHistory(reset: Boolean, downloads: Boolean = false) {
        val full = plan ?: return
        if (busy || historyBusy || !valid) return
        historyBusy = true
        scope.launch {
            try {
                val removed = withContext(Dispatchers.IO) {
                    val store = if (downloads) storedDownloadStore else historyStore
                    if (reset) store.resetUnreadable() else store.clear(
                        if (downloads) ArtistBatchDownloadHistoryPolicy.key(full) else ArtistBatchHistoryPolicy.key(full))
                }
                if (!removed) notice = "No se pudo borrar el historial local."
                historyRevision++
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = "No se pudo borrar el historial local." }
            finally { historyBusy = false }
        }
    }
    fun clearCatalogueReference() {
        val expected = catalogueBaseline ?: return
        if (busy || historyBusy || !valid || !foreground()) return
        historyBusy = true
        scope.launch {
            try {
                val cleared = withContext(Dispatchers.IO) { catalogueStore.clear(expected) }
                if (cleared && catalogueBaseline == expected) {
                    catalogueBaseline = ArtistCatalogueObservationStorage.Read.Missing
                    catalogueChanges = null
                } else if (!cleared) notice = "La referencia cambió; actualiza el catálogo."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = "No se pudo borrar la referencia del catálogo." }
            finally { historyBusy = false }
        }
    }
    fun closeOrCancel() {
        if (historyBusy) return
        if (busy) { cancelling = true; job?.cancel(); return }
        opened = false
        capturedPlan = null
        capturedCatalogue = null
        planning = null
        catalogueBaseline = null; catalogueObservation = null; catalogueChanges = null
        pageIndex = 0
        pageResults = emptyMap()
        clearDownloads()
        history = null
        result = ArtistBatchState()
        research = ArtistBatchState()
        notice = null
        filter = ArtistAuditFilter.ALL
        query = ""
    }
    fun openResult(receipt: ArtistDestinationReceipt) {
        val full = plan ?: return
        if (!valid || busy || historyBusy || !foreground() || !liveContext() ||
            full.tasks.count { it.receipt == receipt } != 1) return
        val expectedScoped = scoped
        val expectedMemberships = memberships
        val expectedEpoch = epoch
        fun current() = opened && !stale && liveContext() && foreground() && capturedPlan == full &&
            expectedScoped == liveScoped && expectedMemberships == liveMemberships && expectedEpoch == liveEpoch
        busy = true
        cancelling = false
        notice = null
        val running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var dispatched = false
            try {
                dispatched = org.michimusic.mobile.artist.dispatchVerifiedArtistDestination(
                    ::current, { liveRevalidate(receipt) }, { liveOpenArtist(receipt) })
                if (!dispatched) notice = "No se pudo abrir la ficha exacta. Vuelve a comprobar la biblioteca."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = "No se pudo verificar el destino de la ficha." }
            finally { busy = false; cancelling = false }
            if (dispatched) closeOrCancel()
        }
        job = running
    }
    fun start(retry: Boolean) {
        val full = plan ?: return
        if (!valid || busy || historyBusy || !foreground() || !liveContext()) return
        val previous = result
        val observation = catalogueObservation
        val baseline = catalogueBaseline
        val auditPageIndex = pageIndex
        val selected = if (retry) artistAuditRetryPlan(full, full, previous) ?: return else full
        val consent = ArtistBatchConsent.explicit(selected, ArtistBatchMode.INTELLIGENT, true, SystemClock.elapsedRealtime()) ?: return
        if (!artistAuditAdmission.tryLock()) { notice = "Otra comprobación está terminando."; return }
        // Enter the coroutine before it can be cancelled; completion releases the process gate.
        busy = true
        researching = false
        research = ArtistBatchState()
        // A fresh full audit, not a retry of old audit rows, resets write admission.
        clearSingleReview()
        if (retry) {
            val selectedKeys = selected.tasks.map { it.key }.toSet()
            postDownloadCoverage = postDownloadCoverage?.let { previousCoverage ->
                ArtistPostDownloadCoverage(previousCoverage.rows.filterNot { it.key in selectedKeys })
                    .takeIf { it.rows.isNotEmpty() }
            }
        } else {
            postDownloadCoverage = null
            auditChanges = auditChanges - auditPageIndex
            download = ArtistBatchState(); auditRequiredPages = auditRequiredPages + pageIndex
            downloadSeriesOptions = downloadSeriesOptions - pageIndex
        }
        cancelling = false
        notice = null
        val expectedScoped = scoped
        val expectedMemberships = memberships
        val expectedEpoch = epoch
        val batch = ArtistForegroundBatch(SystemClock::elapsedRealtime)
        fun current(): Boolean = liveContext() && expectedScoped == liveScoped &&
            expectedMemberships == liveMemberships && expectedEpoch == liveEpoch
        // The job completion handler releases even if cancellation precedes the coroutine body.
        val running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val collector = launch {
                batch.state.collect { state ->
                    if (state.phase != ArtistBatchPhase.IDLE) {
                        result = if (retry) mergeArtistAuditRetry(previous, selected, state) ?: previous else state
                    }
                }
            }
            var priorHistory: ArtistBatchHistory? = null
            try {
                // Read before replacing the history; only an exact matching page may be compared.
                if (!retry) priorHistory = withContext(Dispatchers.IO) {
                    (historyStore.read(ArtistBatchHistoryPolicy.key(full)) as? ArtistBatchHistoryRead.Found)?.history
                }
                val admitted = withContext(Dispatchers.IO) {
                    batch.run(selected, consent, foreground,
                        { withContext(Dispatchers.Main.immediate) { full.stamp.takeIf { current() } } },
                        { receipt -> withContext(Dispatchers.Main.immediate) { current() && selected.tasks.any { it.receipt == receipt } } },
                        ArtistBatchAuditReadback(selectionStore, artworkStore) { verifyCachedArtwork(context, it) })
                }
                if (admitted != ArtistBatchAdmission.STARTED) notice = "No se pudo admitir la comprobación. Actualiza el catálogo."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = "No se pudo completar la comprobación local." }
            finally {
                collector.cancel()
                val final = batch.state.value
                if (final.phase != ArtistBatchPhase.IDLE) result = if (retry) mergeArtistAuditRetry(previous, selected, final) ?: previous else final
                try {
                    if (!current()) stale = true
                    else if (final.phase != ArtistBatchPhase.IDLE) {
                        if (!retry && final.phase == ArtistBatchPhase.FINISHED) {
                            auditRequiredPages = auditRequiredPages - auditPageIndex
                            val delta = priorHistory?.let { old -> withContext(NonCancellable) {
                                withContext(Dispatchers.Default) { compareArtistAuditHistory(full, old, final) }
                            } }
                            if (delta != null && current()) auditChanges = auditChanges + (auditPageIndex to delta)
                            // A complete read of the catalogue (not a complete audit of every page)
                            // can be remembered after an explicit finished audit. Never resume from it.
                            if (observation != null && baseline != null && baseline != ArtistCatalogueObservationStorage.Read.Unreadable &&
                                catalogueObservation == observation && catalogueBaseline == baseline && current()) {
                                val saved = withContext(NonCancellable) {
                                    withContext(Dispatchers.IO) {
                                        try { catalogueStore.save(baseline, observation) } catch (_: Exception) { false }
                                    }
                                }
                                if (saved && current()) catalogueBaseline = ArtistCatalogueObservationStorage.Read.Found(observation)
                                else if (!saved) notice = "No se pudo guardar la referencia del catálogo. La auditoría sigue disponible."
                            }
                        }
                        persistHistory(full)
                    }
                } finally {
                    busy = false
                    cancelling = false
                }
            }
        }
        job = running
        running.invokeOnCompletion { artistAuditAdmission.unlock() }
    }
    fun networkPermitted(): Boolean = try {
        ArtistArtworkAutoNetwork.snapshot(context).let { it.connected && it.unmetered }
    } catch (_: Exception) { false }
    fun startResearch(retry: Boolean, onlyRetry: ArtistBatchKey? = null) {
        if (onlyRetry != null && !retry) return
        val full = plan ?: return
        if (!valid || busy || historyBusy || !foreground() || !liveContext()) return
        if (!networkPermitted()) { notice = "Se requiere una conexión validada y no medida para consultar candidatos."; return }
        val previous = research
        val page = (if (retry) artistResearchRetry(full, result, previous, onlyRetry) else artistResearchPage(full, result, previous)) ?: return
        val consent = ArtistBatchResearchConsent.explicit(page, true, SystemClock.elapsedRealtime()) ?: return
        if (!artistAuditAdmission.tryLock()) { notice = "Otra comprobación está terminando."; return }
        busy = true
        researching = true
        clearSingleReview()
        cancelling = false
        notice = null
        val expectedScoped = scoped
        val expectedMemberships = memberships
        val expectedEpoch = epoch
        val batch = ArtistForegroundBatch(SystemClock::elapsedRealtime)
        fun current(): Boolean = liveContext() && expectedScoped == liveScoped &&
            expectedMemberships == liveMemberships && expectedEpoch == liveEpoch
        val running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val collector = launch {
                batch.state.collect { state ->
                    if (state.phase != ArtistBatchPhase.IDLE && current()) {
                        research = mergeArtistResearch(full, previous, page, state) ?: previous
                    }
                }
            }
            try {
                val admitted = withContext(Dispatchers.IO) {
                    runArtistBatchResearch(batch, page, consent, SystemClock::elapsedRealtime, foreground,
                        { withContext(Dispatchers.Main.immediate) { full.stamp.takeIf { current() } } },
                        { receipt -> withContext(Dispatchers.Main.immediate) { current() && page.plan.tasks.any { it.receipt == receipt } } },
                        selectionStore, { ArtistEnrichmentService.repository.findCandidates(it) },
                        { receipt ->
                            val validate = withContext(Dispatchers.Main.immediate) { liveRevalidate.takeIf { current() } }
                            validate != null && validate(receipt) && withContext(Dispatchers.Main.immediate) { current() }
                        }, networkPermitted = ::networkPermitted)
                }
                if (admitted != ArtistBatchAdmission.STARTED) notice = "No se pudo admitir la consulta externa."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = "No se pudo completar la búsqueda externa." }
            finally {
                collector.cancel()
                try {
                    if (current()) {
                        val final = batch.state.value
                        if (final.phase != ArtistBatchPhase.IDLE) {
                            research = mergeArtistResearch(full, previous, page, final) ?: previous
                            persistHistory(full)
                        }
                    } else stale = true
                } finally {
                    busy = false
                    researching = false
                    cancelling = false
                }
            }
        }
        job = running
        running.invokeOnCompletion { artistAuditAdmission.unlock() }
    }
    fun startSingleReview(row: ArtistBatchRow, mbid: String) {
        val full = plan ?: return
        val catalogue = capturedCatalogue ?: return
        val source = sourceAlbums ?: return
        val repository = musicRepository ?: return
        if (!valid || busy || historyBusy || !foreground() || !liveContext() || row !in research.rows) return
        val request = prepareArtistIndividualCandidate(catalogue, full, result, row, mbid) ?: run {
            notice = "Este contexto no admite una confirmación individual acotada. Revisa las variantes o abre su ficha."; return
        }
        if (!networkPermitted()) { notice = "Se requiere una conexión validada y no medida para corroborar las pistas."; return }
        if (!artistAuditAdmission.tryLock()) { notice = "Otra sesión está terminando."; return }
        val expectedScoped = scoped
        val expectedMemberships = memberships
        val expectedEpoch = epoch
        val proofAt = SystemClock.elapsedRealtime()
        fun current(): Boolean = liveContext() && expectedScoped == liveScoped && expectedMemberships == liveMemberships &&
            expectedEpoch == liveEpoch && capturedPlan == full && row in research.rows && !stale && foreground()
        clearSingleReview()
        busy = true; researching = true; cancelling = false; notice = null
        val running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val reviewed = withContext(Dispatchers.IO) {
                    suspend fun guard(): Boolean = withContext(Dispatchers.Main.immediate) { current() && networkPermitted() }
                    suspend fun unconfirmed(): Boolean {
                        val destination = request.receipt.destination
                        val credit = request.receipt.credit
                        if (!guard() || selectionStore.load(destination.libraryId, credit, destination.albumIds) != null) return false
                        for (album in destination.albumIds) {
                            if (!guard() || selectionStore.load(destination.libraryId, credit, listOf(album)) != null) return false
                        }
                        return guard() && selectionStore.load(destination.libraryId, credit, destination.albumIds) == null
                    }
                    if (!unconfirmed()) return@withContext null
                    val selected = readIndividualCandidateAlbums(request.receipt, source, repository) ?: return@withContext null
                    val rows = selected.flatMap { group -> group.tracks.map { track ->
                        ArtistMembershipOccurrence(request.receipt.destination.libraryId, group.album.id, request.receipt.credit,
                            exactArtistTrackIdentity(track))
                    } }
                    val inputs = readArtistVariantLocalEvidence(rows, selected, LocalArtistTagProbe(context.applicationContext), ::guard)
                    val report = ArtistVariantTrackCorroboration(ArtistEnrichmentService.repository).review(
                        request.mbid, setOf(request.mbid), request.expected, inputs, true, ::guard)
                    if (!unconfirmed()) return@withContext null
                    ArtistIndividualReviewUi(request, report, prepareArtistIndividualConfirmation(request, report), rows, proofAt)
                }
                if (current() && reviewed != null) singleReview = reviewed
                else notice = "No se pudo verificar la pertenencia exacta del candidato."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = "No se pudo corroborar este candidato. No se ha modificado la identidad." }
            finally { busy = false; researching = false; cancelling = false }
        }
        job = running
        running.invokeOnCompletion { artistAuditAdmission.unlock() }
    }
    fun confirmSingleReview() {
        val reviewed = singleReview ?: return
        val proposal = reviewed.proposal ?: return
        val full = plan ?: return
        val catalogue = capturedCatalogue ?: return
        val source = sourceAlbums ?: return
        val repository = musicRepository ?: return
        val db = musicDatabase ?: return
        val store = selectionStore as? ArtistIndividualIdentityCommitStore ?: return
        val key = reviewed.request.receipt.let { org.michimusic.mobile.artist.ArtistBatchKey(it.credit, it.destination.libraryId) }
        val row = research.rows.singleOrNull { it.key == key } ?: return
        if (!ArtistIndividualConfirmationRelease.certified || !valid || busy || historyBusy || !foreground() || !liveContext() ||
            prepareArtistIndividualCandidate(catalogue, full, result, row, reviewed.request.mbid) != reviewed.request ||
            prepareArtistIndividualConfirmation(reviewed.request, reviewed.report) != proposal) return
        val grant = ArtistVariantConfirmationConsent.explicit(proposal, reviewed.proofAt, SystemClock.elapsedRealtime(), singleReviewConsent) ?: run {
            clearSingleReview(); notice = "La evidencia caducó o falta consentimiento. Vuelve a corroborar."; return
        }
        if (!artistAuditAdmission.tryLock()) { notice = "Otra sesión está terminando."; return }
        val expectedScoped = scoped
        val expectedMemberships = memberships
        val expectedEpoch = epoch
        val capturedCurrent = contextCurrent
        val alive = java.util.concurrent.atomic.AtomicBoolean(true)
        val index = pageIndex
        fun permission(): Boolean = alive.get() && foreground() && capturedCurrent() && liveContext() &&
            expectedScoped == liveScoped && expectedMemberships == liveMemberships && expectedEpoch == liveEpoch
        singleReviewConsent = false; busy = true; cancelling = false
        notice = "Confirmando identidad…"
        val running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val status = withContext(Dispatchers.IO) {
                    var selected: List<LocalAlbum>? = null
                    runArtistIndividualConfirmation(proposal, grant, SystemClock::elapsedRealtime, ::permission,
                        capture = {
                            selected = readVariantConfirmationAlbums(proposal, source, repository)
                            selected?.let { captureIndividualConfirmationLease(proposal, db, it, ::permission) }
                        }, reread = {
                            readArtistVariantLocalEvidence(reviewed.rows, requireNotNull(selected), LocalArtistTagProbe(context.applicationContext), { permission() })
                        }, store = store, readback = { committed -> verifyArtistIndividualIdentityReadback(proposal, committed, selectionStore) },
                        releaseCertified = ArtistIndividualConfirmationRelease.certified)
                }
                notice = when (status) {
                    ArtistVariantConfirmationResult.BLOCKED -> "No se autorizó la confirmación. Comprueba el contexto nuevamente."
                    ArtistVariantConfirmationResult.RECHECK -> "No se verificó el resultado; comprueba el estado local antes de repetir."
                    ArtistVariantConfirmationResult.CONFIRMED -> "Identidad guardada y comprobada. Realiza una nueva comprobación de cobertura."
                }
            } catch (cancelled: CancellationException) {
                notice = "Confirmación interrumpida. Comprueba la cobertura antes de repetir."; throw cancelled
            } catch (_: Exception) { notice = "No se pudo verificar la confirmación. Comprueba la ficha." }
            finally {
                alive.set(false)
                // No reuse of audit, research or consent even if persistence finished during cancellation.
                clearSingleReview(); result = ArtistBatchState(); research = ArtistBatchState()
                postDownloadCoverage = null
                auditRequiredPages = auditRequiredPages + index
                busy = false; cancelling = false
            }
        }
        job = running
        running.invokeOnCompletion { alive.set(false); artistAuditAdmission.unlock() }
    }
    fun startDownload(retry: Boolean, onlyRetry: ArtistBatchKey? = null) {
        if (onlyRetry != null && !retry) return
        val full = plan ?: return
        val db = musicDatabase ?: return
        val options = downloadOptions
        val controls = artistDownloadControls(full, result, download, options, valid && liveContext(),
            !busy && !historyBusy && foreground(), pageIndex in auditRequiredPages,
            ArtistBatchDownloadRelease.certified, ArtistBatchDownloadRelease.certified && networkPermitted(),
            downloadSeriesOptions[pageIndex], onlyRetry)
        val page = (if (retry) controls.retry else controls.next) ?: return
        if (!controls.canStart) return
        val consent = ArtistBatchDownloadConsent.explicit(page, options.mode, options.grants(), true, SystemClock.elapsedRealtime()) ?: return
        if (!artistAuditAdmission.tryLock()) { notice = "Otra sesión está terminando."; return }
        val previous = download
        val audit = result
        val downloadPageIndex = pageIndex
        clearSingleReview()
        val expectedScoped = scoped
        val expectedMemberships = memberships
        val expectedEpoch = epoch
        val batch = ArtistForegroundBatch(SystemClock::elapsedRealtime)
        // Do not call Flow/Room or switch dispatcher from this synchronous predicate inside CAS.
        val capturedCurrent = contextCurrent
        val alive = java.util.concurrent.atomic.AtomicBoolean(true)
        fun current(): Boolean = liveContext() && expectedScoped == liveScoped &&
            expectedMemberships == liveMemberships && expectedEpoch == liveEpoch
        val permissionGuard = org.michimusic.mobile.artist.ArtistDownloadPermissionGuard {
            alive.get() && foreground() && capturedCurrent() && networkPermitted()
        }
        fun permission(): Boolean = permissionGuard.current()
        postDownloadCoverage = org.michimusic.mobile.artist.mergeArtistPostDownloadObservations(full, postDownloadCoverage, page, null)
        var blockVerified = false
        busy = true; downloading = true; cancelling = false; notice = null
        val running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val collector = launch {
                batch.state.collect { state ->
                    if (state.phase != ArtistBatchPhase.IDLE && current())
                        download = mergeArtistDownload(full, previous, page, state) ?: previous
                }
            }
            try {
                val admitted = withContext(Dispatchers.IO) {
                    runArtistBatchDownload(batch, full, audit, previous, page, retry, consent, SystemClock::elapsedRealtime,
                        { permission() },
                        { withContext(Dispatchers.Main.immediate) { full.stamp.takeIf { current() } } },
                        { receipt ->
                            val validate = withContext(Dispatchers.Main.immediate) { liveRevalidate.takeIf { current() && page.plan.tasks.any { it.receipt == receipt } } }
                            validate != null && validate(receipt) && withContext(Dispatchers.Main.immediate) { current() }
                        }, selectionStore, ArtistEnrichmentService.repository,
                        ArtistArtworkService.from(context).batchResolver(), artworkStore, { verifyCachedArtwork(context, it) },
                        ArtistRoomBatchCommitLeaseFactory(db, expectedScoped.albums) { receipt ->
                            permission() && page.plan.tasks.any { it.receipt == receipt }
                        }, ::permission, ::permission, { ArtistBatchDownloadRelease.certified })
                }
                if (admitted != ArtistBatchAdmission.STARTED) notice = "No se pudo admitir la descarga. Comprueba cobertura y permisos."
                else if (batch.state.value.phase == ArtistBatchPhase.FINISHED && current() && foreground() &&
                    mergeArtistDownload(full, previous, page, batch.state.value) != null) {
                    // Writes have ended. Keep the process admission and lifecycle job, but
                    // do not extend provider consent or publish download flags as coverage.
                    alive.set(false)
                    downloading = false
                    auditRequiredPages = auditRequiredPages + downloadPageIndex
                    val terminal = batch.state.value
                    val reader = ArtistBatchAuditReadback(selectionStore, artworkStore) { verifyCachedArtwork(context, it) }
                    val checked = withContext(Dispatchers.IO) {
                        readArtistPostDownloadCoverage(full, page, terminal,
                            current = { withContext(Dispatchers.Main.immediate) { current() && foreground() && opened && capturedPlan == full } },
                            revalidate = { receipt ->
                                val validate = withContext(Dispatchers.Main.immediate) { liveRevalidate.takeIf { current() && foreground() } }
                                validate != null && validate(receipt)
                            },
                            read = { receipt, checkpoint -> artistPresentationReadGate.read {
                                reader.execute(receipt, ArtistBatchMode.INTELLIGENT, checkpoint)
                            } })
                    }
                    if (current() && foreground() && opened && capturedPlan == full) {
                        postDownloadCoverage = org.michimusic.mobile.artist.mergeArtistPostDownloadObservations(full, postDownloadCoverage, page, checked)
                        blockVerified = postDownloadCoverage != null && checked != null && !checked.requiresNewAudit
                        if (blockVerified)
                            auditRequiredPages = auditRequiredPages - downloadPageIndex
                        else notice = "No se pudo verificar todo el último bloque. Comprueba la cobertura antes de continuar."
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = "No se pudo completar la descarga." }
            finally {
                alive.set(false)
                collector.cancel()
                val final = batch.state.value
                try {
                    if (!current()) stale = true
                    else if (final.phase != ArtistBatchPhase.IDLE) {
                        val merged = mergeArtistDownload(full, previous, page, final)
                        if (merged != null) {
                            download = merged
                            downloadSeriesOptions = downloadSeriesOptions + (downloadPageIndex to options)
                            if (final.phase != ArtistBatchPhase.CONTEXT_CHANGED)
                                persistDownloadHistory(full, audit, merged)
                        } else {
                            postDownloadCoverage = null
                            notice = "El resultado no coincide con el grupo autorizado; vuelve a comprobar."
                            auditRequiredPages = auditRequiredPages + downloadPageIndex
                        }
                    }
                    if (final.phase in setOf(ArtistBatchPhase.CANCELLED, ArtistBatchPhase.CONTEXT_CHANGED, ArtistBatchPhase.FAILED) ||
                        (final.phase == ArtistBatchPhase.FINISHED && !blockVerified))
                        auditRequiredPages = auditRequiredPages + downloadPageIndex
                } finally { busy = false; downloading = false; cancelling = false }
            }
        }
        job = running
        running.invokeOnCompletion { alive.set(false); artistAuditAdmission.unlock() }
    }
    Dialog(onDismissRequest = ::closeOrCancel, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false, dismissOnBackPress = true)) {
        val liveRows = remember(plan, result, download, postDownloadCoverage, valid) {
            if (valid && result.rows.isNotEmpty() && result.phase != ArtistBatchPhase.RUNNING)
                org.michimusic.mobile.artist.artistLivePageRows(plan,
                    org.michimusic.mobile.artist.ArtistLivePageEvidence(result, download, postDownloadCoverage))
            else null
        }
        val displayResult = when {
            !valid -> ArtistBatchState()
            liveRows != null -> result.copy(rows = liveRows)
            else -> result
        }
        val catalogueCoverage = remember(pages, pageResults, downloadHistory, pageCoverage,
            result, download, postDownloadCoverage, pageIndex, valid, busy) {
            if (!valid || busy) null else {
                val evidence = pageResults.filterKeys { it != pageIndex }.mapValues { (index, pair) ->
                    org.michimusic.mobile.artist.ArtistLivePageEvidence(pair.first,
                        downloadHistory[index] ?: ArtistBatchState(), pageCoverage[index])
                } + (pageIndex to org.michimusic.mobile.artist.ArtistLivePageEvidence(result, download, postDownloadCoverage))
                org.michimusic.mobile.artist.artistLiveCatalogueCoverage(pages, evidence)
            }
        }
        val totals = displayResult.auditTotals()
        val pendingCoverage = remember(plan, result) { plan?.let { artistAuditPending(it, result) } }
        val visible = remember(displayResult, filter, query, libraryNames) { artistAuditVisibleRows(displayResult, filter, query, libraryNames) }
        var centreTab by rememberSaveable { mutableStateOf("resumen") }
        val activeLibraryId = scoped.identityLibraryId
        val identityDb = remember(context) {
            runCatching { org.michimusic.mobile.artist.ArtistEnrichmentPersistence.database(context) }.getOrNull()
        }
        val identityDao = remember(identityDb) { identityDb?.artistIdentityDao() }
        val enrichmentDao = remember(identityDb) { identityDb?.artistEnrichmentDao() }
        val identityCoordinator = remember(identityDao, enrichmentDao) {
            identityDao?.let {
                org.michimusic.mobile.artist.ArtistIdentityMergeCoordinator(
                    dao = it,
                    enrichmentDao = enrichmentDao,
                )
            }
        }
        var identityGroups by remember(activeLibraryId) { mutableStateOf<List<org.michimusic.data.artist.ArtistIdentityGroupRecord>>(emptyList()) }
        var identityAliases by remember(activeLibraryId) { mutableStateOf<List<org.michimusic.data.artist.ArtistIdentityAliasRecord>>(emptyList()) }
        var identityJournals by remember(activeLibraryId) { mutableStateOf<List<org.michimusic.data.artist.ArtistIdentityMergeJournalRecord>>(emptyList()) }
        var identityUndoNotice by remember(activeLibraryId) { mutableStateOf<String?>(null) }
        var pendingMergePreview by remember(activeLibraryId, epoch.catalogueRevision) { mutableStateOf<org.michimusic.mobile.artist.ArtistMergePreview?>(null) }
        var mergeBusy by remember(activeLibraryId) { mutableStateOf(false) }
        var identityRefresh by remember(activeLibraryId) { mutableStateOf(0) }
        LaunchedEffect(centreTab, activeLibraryId, identityDao, identityRefresh) {
            if (centreTab == "identidades" && identityDao != null && !activeLibraryId.isNullOrBlank()) {
                val (groups, aliases, journals) = withContext(Dispatchers.IO) {
                    runCatching {
                        Triple(
                            identityDao.getGroups(activeLibraryId),
                            identityDao.getAliases(activeLibraryId),
                            identityDao.getJournalForLibrary(activeLibraryId).filter { it.status == "APPLIED" },
                        )
                    }.getOrDefault(Triple(emptyList(), emptyList(), emptyList()))
                }
                identityGroups = groups
                identityAliases = aliases
                identityJournals = journals
            }
        }
        val discoverableVariantGroups = remember(scoped.albums, identityAliases, activeLibraryId) {
            if (activeLibraryId.isNullOrBlank()) emptyList()
            else {
                val aliasGroupByCredit = identityAliases.associate { it.creditKey to it.identityId }
                val countsByLiteral = linkedMapOf<String, Int>()
                scoped.albums.forEach { album ->
                    album.tracks.forEach { track ->
                        val literal = track.artist.trim().ifBlank { album.album.artist.trim() }
                        if (literal.isNotEmpty()) {
                            countsByLiteral[literal] = (countsByLiteral[literal] ?: 0) + 1
                        }
                    }
                }
                countsByLiteral.entries
                    .groupBy { org.michimusic.mobile.artist.ArtistIdentityResolutionEngine.discoveryKey(it.key) }
                    .filter { (key, entries) ->
                        key.isNotEmpty() && entries.size >= 2 &&
                            entries.mapNotNull { aliasGroupByCredit[it.key] }.distinct().size.let { existingGroups ->
                                existingGroups != 1 || entries.any { it.key !in aliasGroupByCredit }
                            }
                    }
                    .values
                    .map { entries ->
                        entries.sortedByDescending { it.value }
                            .map { org.michimusic.mobile.artist.ArtistMergeCreditInput(it.key, it.value) }
                    }
                    .sortedByDescending { group -> group.sumOf { it.occurrenceCount } }
            }
        }
        Column(Modifier.fillMaxSize().background(SurfaceObsidian)
            .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)
            .padding(16.dp).testTag("artist_batch_center"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = ::closeOrCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (busy) "Cancelar" else "Volver", color = TertiaryCyan)
                }
                Column(Modifier.weight(1f)) {
                    Text("Artist Enrichment", color = PureWhite, fontFamily = InterFontFamily,
                        fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    val scopeLabel = plan?.stamp?.scope
                    Text(if (scopeLabel == "all") "Todas las bibliotecas" else
                        scopeLabel?.removePrefix("one:")?.let { libraryNames[it] } ?: "Biblioteca seleccionada",
                        color = TextSecondary, fontSize = 12.sp, maxLines = 1)
                }
            }
            // Annex C R4.2 / F05: unified 3-tab Aero Enrichment Centre sharing one runner/state.
            // Annex C R4.2 / F05 & R5.1: durable coordinator bound to the real scope.
            val durableCoordinator = remember(context) { ArtistEnrichmentBatchCoordinator.from(context) }
            val durableSnapshot by durableCoordinator.state.collectAsStateWithLifecycle()
            var selectedRunMode by rememberSaveable { mutableStateOf(ArtistEnrichmentRunMode.INTELLIGENT) }
            var durablePermissions by remember { mutableStateOf(ArtistEnrichmentPermissions()) }
            var selectedProposalIds by remember(durableSnapshot.sessionId, durableSnapshot.reliableProposals) {
                mutableStateOf(durableSnapshot.reliableProposals.map { it.unitId }.toSet())
            }
            var preferredNamesByUnit by remember(durableSnapshot.sessionId, durableSnapshot.reliableProposals) {
                mutableStateOf<Map<String, String>>(emptyMap())
            }
            val durableScopeKey = remember(plan, scoped.identityLibraryId) {
                plan?.stamp?.scope ?: scoped.identityLibraryId?.let { "one:$it" } ?: "all"
            }
            LaunchedEffect(opened, durableScopeKey) {
                if (opened && !durableCoordinator.state.value.isBusy) {
                    durableCoordinator.restoreSession(durableScopeKey)
                }
            }
            // R513-01: Restore persisted session permissions so renewing consent never defaults back to all-true.
            LaunchedEffect(durableSnapshot.sessionId, durableSnapshot.permissions) {
                if (durableSnapshot.sessionId != null) {
                    durablePermissions = durableSnapshot.permissions
                }
            }
            fun buildRealBatchSources(): List<ArtistBatchSourceContext> {
                val allTasks = pages.flatMap { it.tasks }.ifEmpty { plan?.tasks.orEmpty() }
                if (allTasks.isEmpty()) return emptyList()
                val albumsById = scoped.albums.associateBy { it.album.id }
                return allTasks.map { task ->
                    val receipt = task.receipt
                    val libId = receipt?.destination?.libraryId ?: task.key.libraryId
                    val albumIds = receipt?.destination?.albumIds.orEmpty()
                    val groups = albumIds.mapNotNull { albumsById[it] }
                    val matchingTracks = groups.flatMap { g ->
                        g.tracks.filter {
                            it.artist.trim().ifBlank { g.album.artist.trim() } == task.key.credit
                        }
                    }
                    ArtistBatchSourceContext(
                        libraryId = libId,
                        literalCredit = task.key.credit,
                        albumIds = albumIds,
                        albumTitles = groups.map { it.album.title }.filter { it.isNotBlank() }.toSet(),
                        trackIds = receipt?.destination?.trackIds?.toList()
                            ?: matchingTracks.map { it.id }.distinct(),
                        trackTitles = matchingTracks.map { it.title }.filter { it.isNotBlank() }.toSet(),
                        trackDurationsMs = matchingTracks.map { it.duration },
                        hasVerifiedLocalOwner = libId != null && receipt != null,
                        sourceReadOnly = matchingTracks.isNotEmpty() &&
                            matchingTracks.all { it.source != org.michimusic.core.models.TrackSource.LOCAL },
                        trackUris = matchingTracks.map { it.filepath }.filter { it.isNotBlank() }.distinct(),
                    )
                }
            }
            fun launchDurableRun(runMode: ArtistEnrichmentRunMode) {
                if (plan == null || !valid || durableSnapshot.isBusy) return
                selectedRunMode = runMode
                val sources = buildRealBatchSources()
                durableCoordinator.launchStartSession(
                    scopeKey = durableScopeKey,
                    mode = runMode,
                    permissions = durablePermissions,
                    sources = sources,
                    catalogueRevision = epoch.catalogueRevision,
                    selectionEpoch = epoch.selectionEpoch,
                )
            }
            fun openConfirmedUnitArtist(unit: org.michimusic.mobile.artist.ArtistEnrichmentUnitState) {
                val activePlan = plan ?: return
                val receipt = activePlan.tasks.firstOrNull { task ->
                    task.key.libraryId == unit.libraryId && task.key.credit in unit.credits
                }?.receipt ?: return
                openResult(receipt)
            }

            Row(
                Modifier.fillMaxWidth().testTag("artist_centre_tabs"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    "resumen" to "Resumen",
                    "identidades" to "Identidades",
                    "descargas" to "Descargas",
                ).forEach { (tabId, tabLabel) ->
                    AeroSegmentedChoice(
                        label = tabLabel,
                        selected = centreTab == tabId,
                        onClick = { centreTab = tabId },
                        treatment = AeroSegmentTreatment.Filter,
                        testTag = "artist_centre_tab_$tabId",
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    )
                }
            }
            // R5.1 primary CTA: drives the full durable enrichment workflow end-to-end.
            if (centreTab == "resumen") {
                val scopeCredits = plan?.tasks?.size ?: 0
                val scopeAlbums = scoped.albums.size
                val scopeTracks = scoped.albums.sumOf { it.tracks.size }
                if (scopeCredits > 0 || scopeAlbums > 0) {
                    Text(
                        "Alcance seleccionado: $scopeCredits créditos · $scopeAlbums álbumes · $scopeTracks pistas",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("artist_batch_scope_summary"),
                    )
                }
                Button(
                    onClick = { launchDurableRun(selectedRunMode) },
                    enabled = valid && !busy && !durableSnapshot.isBusy && !historyBusy && plan?.tasks?.isNotEmpty() == true,
                    colors = ButtonDefaults.buttonColors(containerColor = org.michimusic.mobile.ui.theme.PrimaryPinkContainer, contentColor = SurfaceObsidian),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("artist_batch_primary_cta"),
                ) {
                    Text(
                        if (durableSnapshot.isBusy || busy) "Enriquecimiento en curso…" else "Identificar y enriquecer biblioteca",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            launchDurableRun(ArtistEnrichmentRunMode.IDENTIFY)
                            centreTab = "identidades"
                        },
                        enabled = valid && !durableSnapshot.isBusy && plan?.tasks?.isNotEmpty() == true,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("artist_batch_action_identify"),
                    ) {
                        Text("Identificar", color = TertiaryCyan, fontSize = 13.sp)
                    }
                    TextButton(
                        onClick = {
                            launchDurableRun(ArtistEnrichmentRunMode.UNIFY)
                            centreTab = "identidades"
                        },
                        enabled = valid && !durableSnapshot.isBusy && plan?.tasks?.isNotEmpty() == true,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("artist_batch_action_unify"),
                    ) {
                        Text("Unificar", color = TertiaryCyan, fontSize = 13.sp)
                    }
                    TextButton(
                        onClick = {
                            launchDurableRun(ArtistEnrichmentRunMode.DOWNLOAD)
                            centreTab = "descargas"
                        },
                        enabled = valid && !durableSnapshot.isBusy && plan?.tasks?.isNotEmpty() == true,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("artist_batch_action_download"),
                    ) {
                        Text("Descargar", color = TertiaryCyan, fontSize = 13.sp)
                    }
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("artist_batch_center_list"), contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // P1-2: keep durable progress visible across ALL 3 tabs so tapping Identificar/Unificar/Descargar
                // never hides the live run behind legacy sections.
                if (durableSnapshot.status != ArtistEnrichmentSessionStatus.IDLE) {
                    item {
                        ArtistBatchDurableProgressCard(
                            snapshot = durableSnapshot,
                            requestedPermissions = durablePermissions,
                            onResume = {
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchDurableProgressCard
                                durableCoordinator.launchResumeSession(
                                    sessionId = id,
                                    renewConsentIfExpired = false,
                                    expectedScopeKey = durableScopeKey,
                                    expectedCatalogRevision = epoch.catalogueRevision,
                                    expectedSelectionEpoch = epoch.selectionEpoch,
                                )
                            },
                            onRenewConsent = { allowBroadening ->
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchDurableProgressCard
                                durableCoordinator.launchRenewConsentAndResumeSession(
                                    sessionId = id,
                                    permissions = durablePermissions,
                                    expectedScopeKey = durableScopeKey,
                                    expectedCatalogRevision = epoch.catalogueRevision,
                                    expectedSelectionEpoch = epoch.selectionEpoch,
                                    allowBroadening = allowBroadening,
                                )
                            },
                            onCancel = {
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchDurableProgressCard
                                durableCoordinator.launchCancelSession(id)
                            },
                        )
                    }
                }
                if ((centreTab == "resumen" || centreTab == "identidades") && durableSnapshot.reliableProposals.isNotEmpty()) {
                    item {
                        ArtistBatchProposalsCard(
                            proposals = durableSnapshot.reliableProposals,
                            selectedIds = selectedProposalIds,
                            preferredNames = preferredNamesByUnit,
                            enabled = !durableSnapshot.isBusy && !busy,
                            onToggleSelection = { id, checked ->
                                selectedProposalIds = if (checked) selectedProposalIds + id else selectedProposalIds - id
                            },
                            onSelectPreferredName = { id, name ->
                                preferredNamesByUnit = preferredNamesByUnit + (id to name)
                            },
                            onApproveSelected = {
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchProposalsCard
                                durableCoordinator.launchApproveProposals(
                                    sessionId = id,
                                    approvedUnitIds = selectedProposalIds,
                                    preferredNames = preferredNamesByUnit,
                                    expectedCatalogRevision = epoch.catalogueRevision,
                                    expectedSelectionEpoch = epoch.selectionEpoch,
                                    expectedScopeKey = durableScopeKey,
                                ) {
                                    identityRefresh++
                                }
                            },
                            onRejectAll = {
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchProposalsCard
                                durableCoordinator.launchRejectAllPendingProposals(id)
                            },
                        )
                    }
                }
                val showConfirmedHere = (centreTab == "resumen" || centreTab == "descargas" ||
                    (centreTab == "identidades" && durableSnapshot.confirmedUnits.any { it.mergeJournalId != null })) &&
                    durableSnapshot.confirmedUnits.isNotEmpty()
                val showExceptionsHere = (centreTab == "resumen" || centreTab == "identidades") && durableSnapshot.reviewUnits.isNotEmpty()
                if (showConfirmedHere || showExceptionsHere) {
                    item {
                        ArtistBatchUnitResultsSection(
                            confirmed = durableSnapshot.confirmedUnits,
                            exceptions = durableSnapshot.reviewUnits,
                            enabled = !durableSnapshot.isBusy && !busy,
                            showConfirmed = showConfirmedHere,
                            showExceptions = showExceptionsHere,
                            onRetryField = { unit, field ->
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchUnitResultsSection
                                durableCoordinator.launchRetryField(id, unit.unitId, field)
                            },
                            onToggleFieldExcluded = { unit, field, excluded ->
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchUnitResultsSection
                                durableCoordinator.launchSetFieldExcluded(id, unit.unitId, field, excluded)
                            },
                            onOpenArtist = ::openConfirmedUnitArtist,
                            onUndoLocalMerge = { unit ->
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchUnitResultsSection
                                durableCoordinator.launchUndoLocalMerge(id, unit.unitId) {
                                    identityRefresh++
                                }
                            },
                            onChooseCandidate = { unit, cand ->
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchUnitResultsSection
                                durableCoordinator.launchConfirmManualCandidate(id, unit.unitId, cand.mbid, cand.name) {
                                    identityRefresh++
                                }
                            },
                            onConfirmLocalOnly = { unit ->
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchUnitResultsSection
                                durableCoordinator.launchConfirmLocalOnly(id, unit.unitId) {
                                    identityRefresh++
                                }
                            },
                            onKeepSeparate = { unit ->
                                val libId = unit.libraryId ?: return@ArtistBatchUnitResultsSection
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchUnitResultsSection
                                val left = unit.credits.firstOrNull().orEmpty()
                                val right = unit.credits.getOrNull(1)
                                    ?: unit.candidates.firstOrNull { !it.name.equals(left, ignoreCase = false) }?.mbid
                                    ?: unit.proposedMbid
                                    ?: return@ArtistBatchUnitResultsSection
                                durableCoordinator.launchKeepSeparate(
                                    libraryId = libId,
                                    leftCredit = left,
                                    rightCredit = right,
                                    leftAlbumScope = unit.albumIds.sorted().joinToString(","),
                                    sessionId = id,
                                    unitId = unit.unitId,
                                )
                            },
                            onDefer = { unit ->
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchUnitResultsSection
                                durableCoordinator.launchDeferUnit(id, unit.unitId)
                            },
                            onDismiss = { unit ->
                                val id = durableSnapshot.sessionId ?: return@ArtistBatchUnitResultsSection
                                durableCoordinator.launchDismissUnit(id, unit.unitId)
                            },
                        )
                    }
                }
                if (centreTab == "resumen") {
                item {
                    ArtistBatchDurableControlsCard(
                        mode = selectedRunMode,
                        permissions = durablePermissions,
                        enabled = !durableSnapshot.isBusy && !busy,
                        onSelectMode = { selectedRunMode = it },
                        onPermissionsChange = { durablePermissions = it },
                    )
                }
                item {
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (download.rows.isEmpty()) "Cobertura local heredada (solo lectura)" else "Última cobertura comprobada", color = PureWhite, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (stale) "El catálogo cambió; los resultados anteriores ya no son actuales."
                            else if (cancelling) "Cancelando…"
                            else if (downloading) "Descarga de información en curso…"
                            else if (busy && !researching) "Comprobando información guardada…"
                            else if (result.phase == ArtistBatchPhase.IDLE) "Comprueba identidades, biografías y fotografías sin conectarte a internet."
                            else if (result.phase == ArtistBatchPhase.CANCELLED || result.phase == ArtistBatchPhase.CONTEXT_CHANGED)
                                "Comprobación detenida · ${totals.processed} de ${totals.total}"
                            else "${totals.processed} de ${totals.total} contextos comprobados", color = TextSecondary)
                        if (totals.total > 0) {
                            LinearProgressIndicator(progress = { totals.processed.toFloat() / totals.total },
                                modifier = Modifier.fillMaxWidth(), color = TertiaryCyan)
                            listOf("Identidades" to totals.identities, "Biografías" to totals.biographies,
                                "Retratos" to totals.portraits, "Portadas" to totals.covers, "Ambas fotografías" to totals.bothPhotos).forEach { (label, count) ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(label, color = TextSecondary); Text("$count/${totals.total}", color = PureWhite)
                                }
                            }
                            Text("${totals.complete} completos · ${totals.partial} parciales · ${totals.review} por revisar · ${totals.failed} fallidos · ${totals.notExecuted} no ejecutados", color = TextSecondary)
                        }
                    }
                }
                item {
                    when (val p = planning) {
                        null -> Text("Preparando catálogo…", color = TextSecondary)
                        ArtistBatchPlanning.NotReady -> Text("Las pertenencias aún no están disponibles. Actualiza el catálogo.", color = TextSecondary)
                        is ArtistBatchPlanning.Limit -> Text("${p.contexts} contextos superan el presupuesto de 8.192. Selecciona una biblioteca más acotada; no se omitió ninguno.", color = TextSecondary)
                        is ArtistBatchPlanning.Ready -> Text("${p.plan.tasks.size} contextos del catálogo", color = TextSecondary)
                        is ArtistBatchPlanning.Paged -> {
                            val pageSize = plan?.tasks?.size ?: 0
                            val global = catalogueCoverage
                            Text("${p.contexts} contextos del catálogo", color = TextSecondary)
                            if (global != null) {
                                Text("${global.observed} observados · ${global.unknown} por comprobar · ${global.complete} completos", color = PureWhite)
                                Text("Biografías ${global.biographies} · retratos ${global.portraits} · portadas ${global.covers}", color = TextSecondary)
                                Text("Últimas observaciones por contexto, no una lectura simultánea del catálogo.", color = TextSecondary, fontSize = 12.sp)
                            }
                            Text("Bloque ${pageIndex + 1} de ${p.pages.size} · $pageSize contextos", color = PureWhite)
                            Text("Cada bloque requiere una comprobación explícita. Los contadores y filtros de abajo corresponden al bloque seleccionado.", color = TextSecondary, fontSize = 12.sp)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(p.pages.indices.toList()) { index ->
                                    FilterChip(selected = pageIndex == index, onClick = { selectPage(index) },
                                        enabled = valid && !busy && !historyBusy, label = { Text("Bloque ${index + 1}") },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_page_$index"))
                                }
                            }
                        }
                    }
                    notice?.let { Text(it, color = TextSecondary) }
                }
                if (valid && catalogueObservation != null) item {
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Cambios del catálogo indexado", color = PureWhite, fontWeight = FontWeight.SemiBold)
                        val changes = catalogueChanges
                        if (changes != null) {
                            Text("${changes.added} nuevos · ${changes.changed} modificados · ${changes.removed} retirados", color = PureWhite)
                            Text("${changes.unchanged} sin cambios de pertenencia · ${changes.unverifiable} sin comparación exacta", color = TextSecondary)
                        } else Text(if (catalogueBaseline == ArtistCatalogueObservationStorage.Read.Unreadable)
                            "Referencia local ilegible." else "Sin referencia comparable de esta raíz y ámbito.", color = TextSecondary)
                        Text("Compara contextos (artista y biblioteca), no archivos ni identidad externa. Guarda solo la última referencia tras una auditoría explícita. No sustituye la comprobación de cobertura.", color = TextSecondary, fontSize = 12.sp)
                        if (catalogueBaseline is ArtistCatalogueObservationStorage.Read.Found || catalogueBaseline == ArtistCatalogueObservationStorage.Read.Unreadable)
                            TextButton(onClick = ::clearCatalogueReference, enabled = !busy && !historyBusy,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_catalogue_reference_clear")) {
                                Text("Borrar referencia del catálogo", color = TextSecondary)
                            }
                    }
                }
                if (valid && !busy && download.rows.isEmpty()) {
                    val pending = pendingCoverage
                    val delta = auditChanges[pageIndex]
                    if (pending != null) item {
                        Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Cobertura pendiente del bloque", color = PureWhite, fontWeight = FontWeight.SemiBold)
                            Text("${pending.missingAny} con campos faltantes · ${pending.complete} con cobertura completa · ${pending.unknown} por verificar", color = PureWhite)
                            Text("Biografías ${pending.missingBiography} · Retratos ${pending.missingThumb} · Portadas ${pending.missingHero}", color = TextSecondary)
                            if (delta != null) Text("Respecto de la última auditoría comparable: ${delta.improved} mejoraron · ${delta.regressed} perdieron cobertura · ${delta.mixed} cambiaron en ambos sentidos · ${delta.unchanged} sin cambios · ${delta.incomparable} no comparables", color = TextSecondary, fontSize = 12.sp)
                            Text("La cobertura completa puede estar obsoleta. La descarga vuelve a comprobar identidad, vigencia y permisos.", color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
                item {
                    Button(onClick = { start(false) }, enabled = valid && !busy && !historyBusy && plan?.tasks?.isNotEmpty() == true,
                        colors = ButtonDefaults.buttonColors(containerColor = TertiaryCyan, contentColor = SurfaceObsidian),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("artist_batch_audit_start")) { Text(if (download.rows.isEmpty()) "Comprobar cobertura" else "Volver a comprobar cobertura") }
                    if (!busy && !historyBusy && valid && artistAuditRetryPlan(plan, plan, result) != null) {
                        TextButton(onClick = { start(true) }, modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_audit_retry")) { Text("Reintentar fallidos y no ejecutados", color = TertiaryCyan) }
                    }
                    if (!busy && !historyBusy && (stale || plan == null)) {
                        TextButton(onClick = {
                            result = ArtistBatchState(); research = ArtistBatchState(); capturedPlan = null; capturedCatalogue = null
                            pageIndex = 0; pageResults = emptyMap(); clearDownloads(); history = null; stale = false; refresh++
                        },
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("Actualizar catálogo", color = TertiaryCyan) }
                    }
                }
                item {
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp)
                        .testTag("artist_batch_legacy_receipts_section"),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Recibos históricos locales", color = PureWhite, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("Historial local paginado y de solo lectura del formulario anterior: no restaura permisos ni autoriza red, confirmación, descargas o cambios.", color = TextSecondary, fontSize = 12.sp)
                        TextButton(onClick = { queryLegacyReceipts(false) },
                            enabled = !legacyReceiptsBusy && !busy && !historyBusy && foreground() && liveContext(),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_legacy_receipts_query")) {
                            Text(if (legacyReceiptsBusy) "Consultando recibos locales…" else "Consultar recibos históricos", color = TertiaryCyan)
                        }
                        if (legacyQueried || legacyRows.isNotEmpty() || legacyUnattributed > 0 || legacyUnreadable) {
                            Column(Modifier.fillMaxWidth().testTag("artist_batch_legacy_receipts"),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (legacyUnattributed > 0) Text("$legacyUnattributed recibos históricos sin propietario verificable. Se muestran solo como históricos no accionables.", color = TextSecondary, fontSize = 12.sp)
                                if (legacyUnreadable) Text("Los recibos históricos no se pudieron consultar. No se modificó ningún dato.", color = TextSecondary, fontSize = 12.sp)
                                if (legacyQueried && legacyRows.isEmpty() && !legacyUnreadable) Text("No hay recibos históricos guardados para esta biblioteca.", color = TextSecondary, fontSize = 12.sp)
                                legacyRows.forEachIndexed { index, entry ->
                                    when (entry) {
                                        is ArtistBulkHistoricalEntry.Valid -> {
                                            val session = entry.session
                                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                                .testTag("artist_batch_legacy_session_${session.sessionId}"),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(if (index == 0) "Último recibo histórico" else "Sesión histórica anterior",
                                                    color = PureWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                                Text("Sesión ${session.sessionId.take(8)}", color = TextSecondary, fontSize = 12.sp)
                                                Text(libraryNames[session.snapshot.libraryId] ?: "Biblioteca registrada", color = TextSecondary, fontSize = 12.sp)
                                                Text("${session.receipts.size} recibos · ${if (session.cancelled) "cancelado antes de ejecutar" else "preparado sin ejecutar"}", color = TextSecondary, fontSize = 12.sp)
                                                Text("Fecha: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(session.createdAtEpochMs))}", color = TextSecondary, fontSize = 12.sp)
                                            }
                                        }
                                        is ArtistBulkHistoricalEntry.Unreadable -> Text(
                                            "Recibo histórico ilegible (sesión ${entry.sessionId.take(8)}): se omite sin modificar ningún dato.",
                                            color = TextSecondary, fontSize = 12.sp,
                                            modifier = Modifier.testTag("artist_batch_legacy_unreadable_${entry.sessionId}"),
                                        )
                                    }
                                }
                                if (legacyQueried && !legacyUnreadable)
                                    Text("Estado histórico no accionable: no restaura permisos ni inicia proveedor o descarga.", color = TextSecondary, fontSize = 12.sp)
                                if (legacyMore && legacyCursor != null) {
                                    TextButton(onClick = { queryLegacyReceipts(true) },
                                        enabled = !legacyReceiptsBusy && !busy && !historyBusy && foreground() && liveContext(),
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_legacy_receipts_more")) {
                                        Text("Cargar más recibos históricos", color = TertiaryCyan)
                                    }
                                }
                            }
                        }
                    }
                }
                if (valid && history != null) item {
                    val saved = history ?: return@item
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Última observación guardada", color = PureWhite, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(saved.recordedAt)), color = TextSecondary, fontSize = 12.sp)
                        Text("${saved.observed}/${saved.rows.size} comprobados · ${saved.complete} completos · ${saved.review} por revisar", color = TextSecondary)
                        Text("${saved.candidateContexts} contextos con candidatos encontrados", color = TextSecondary)
                        Text("Historial de este bloque, no cobertura vigente. No restaura candidatos, permisos ni trabajos. Comprueba nuevamente antes de actuar.", color = TextSecondary, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { historyDetails = !historyDetails }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(if (historyDetails) "Ocultar" else "Ver detalle", color = TertiaryCyan)
                            }
                            TextButton(onClick = { removeHistory(false) }, enabled = !busy && !historyBusy,
                                modifier = Modifier.heightIn(min = 48.dp)) { Text("Borrar historial del bloque", color = TextSecondary) }
                        }
                    }
                }
                if (valid && historyDetails) {
                    val saved = history
                    if (saved != null && saved.rows.size == plan.tasks.size) items(saved.rows.indices.toList(), key = { "history:$it" }) { i ->
                        val row = saved.rows[i]
                        val task = plan.tasks[i]
                        Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(12.dp)) {
                            Text(task.key.credit, color = PureWhite, fontSize = 16.sp)
                            Text(task.key.libraryId?.let { libraryNames[it] ?: "Biblioteca registrada" } ?: "Sin propietario verificable", color = TextSecondary, fontSize = 12.sp)
                            val status = when (row.status) {
                                ArtistBatchRowStatus.COMPLETE -> "Completo"
                                ArtistBatchRowStatus.PARTIAL -> "Parcial"
                                ArtistBatchRowStatus.REVIEW -> "Revisión"
                                ArtistBatchRowStatus.FAILED -> "Error"
                                ArtistBatchRowStatus.SKIPPED -> "Omitido"
                                else -> "No ejecutado"
                            }
                            Text("Observación anterior · $status", color = TextSecondary)
                            row.coverage?.let { c ->
                                Text("Identidad: ${if(c.identity) "sí" else "no"} · Biografía: ${if(c.biography) "sí" else "no"} · Retrato: ${if(c.thumb) "sí" else "no"} · Portada: ${if(c.hero) "sí" else "no"}", color = TextSecondary, fontSize = 12.sp)
                            }
                            row.candidateCount?.let { Text("$it candidatos en la consulta anterior · sin confirmar", color = TextSecondary, fontSize = 12.sp) }
                        }
                    }
                }
                if (valid && historyUnreadable) item {
                    Text("El historial local es ilegible. La biblioteca y las comprobaciones actuales no se han modificado.", color = TextSecondary)
                    TextButton(onClick = { removeHistory(true) }, enabled = !busy && !historyBusy,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Eliminar historial ilegible", color = TertiaryCyan) }
                }
                if (valid && storedDownloadHistory != null) item {
                    val saved = storedDownloadHistory ?: return@item
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Última observación de descarga", color = PureWhite, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("${saved.observed} de ${saved.rows.size} contextos con resultado observado · ${saved.complete} completos", color = TextSecondary)
                        Text("Fecha: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(saved.recordedAt))}", color = TextSecondary, fontSize = 12.sp)
                        Text("Historial de la última serie del bloque. No demuestra el estado actual ni permite reanudar descargas.", color = TextSecondary, fontSize = 12.sp)
                        TextButton(onClick = { storedDownloadDetails = !storedDownloadDetails }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (storedDownloadDetails) "Ocultar" else "Ver resultados anteriores", color = TertiaryCyan)
                        }
                        TextButton(onClick = { removeHistory(false, downloads = true) }, enabled = !busy && !historyBusy,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("Borrar historial de descargas del bloque", color = TextSecondary) }
                    }
                }
                if (valid && storedDownloadDetails) {
                    val saved = storedDownloadHistory
                    if (saved != null && ArtistBatchDownloadHistoryPolicy.matches(plan, saved)) items(saved.rows.indices.toList(), key = { "download-history:$it" }) { i ->
                        val row = saved.rows[i]
                        val task = plan.tasks[i]
                        Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(12.dp)) {
                            Text(task.key.credit, color = PureWhite, fontSize = 16.sp)
                            Text(task.key.libraryId?.let { libraryNames[it] ?: "Biblioteca registrada" } ?: "Sin propietario verificable", color = TextSecondary, fontSize = 12.sp)
                            Text(when (row.status) {
                                ArtistBatchRowStatus.COMPLETE -> "Completo observado"
                                ArtistBatchRowStatus.PARTIAL -> "Parcial observado"
                                ArtistBatchRowStatus.REVIEW -> "Revisión pendiente"
                                ArtistBatchRowStatus.FAILED -> "Error observado · comprobar persistencia"
                                ArtistBatchRowStatus.SKIPPED -> "Omitido"
                                else -> "Sin resultado observado"
                            }, color = TextSecondary)
                            row.coverage?.let { c -> Text("Biografía: ${if(c.biography) "sí" else "no"} · Retrato: ${if(c.thumb) "sí" else "no"} · Portada: ${if(c.hero) "sí" else "no"}", color = TextSecondary, fontSize = 12.sp) }
                        }
                    }
                }
                if (valid && storedDownloadUnreadable) item {
                    Text("El historial de descargas es ilegible; no se ha modificado la biblioteca ni el historial de auditoría.", color = TextSecondary)
                    TextButton(onClick = { removeHistory(true, downloads = true) }, enabled = !busy && !historyBusy,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Eliminar historial de descargas ilegible", color = TertiaryCyan) }
                }
                } // end centreTab == "resumen"
                if (centreTab == "identidades") {
                    if (!activeLibraryId.isNullOrBlank() && identityCoordinator != null && discoverableVariantGroups.isNotEmpty()) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp)
                                    .testTag("artist_identity_variants_section"),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Variantes detectadas para unificar", color = PureWhite, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Se conservan las etiquetas originales y todas las pistas. La unificación es local y reversible hasta acreditar un MBID externo.",
                                    color = TextSecondary, fontSize = 12.sp,
                                )
                                Button(
                                    onClick = {
                                        if (mergeBusy) return@Button
                                        mergeBusy = true
                                        val startedEpoch = liveEpoch.catalogueRevision
                                        scope.launch {
                                            try {
                                                var appliedCount = 0
                                                var skippedCount = 0
                                                withContext(Dispatchers.IO) {
                                                    discoverableVariantGroups.forEach { credits ->
                                                        if (!liveContext() || liveEpoch.catalogueRevision != startedEpoch) {
                                                            skippedCount++
                                                            return@forEach
                                                        }
                                                        val preferred = credits.first().literalCredit
                                                        val creditKeys = credits.map { it.creditKey }.toSet()
                                                        val matchingTracks = liveScoped.albums.flatMap { album ->
                                                            album.tracks.filter {
                                                                it.artist.trim().ifBlank { album.album.artist.trim() } in creditKeys
                                                            }.map { album.album.title to it }
                                                        }
                                                        val decision = org.michimusic.mobile.artist.ArtistIdentityResolutionEngine.classify(
                                                            org.michimusic.mobile.artist.ArtistLocalEvidenceInput(
                                                                libraryId = activeLibraryId,
                                                                literalCredit = preferred,
                                                                albumTitles = matchingTracks.map { it.first }.filter { it.isNotBlank() }.toSet(),
                                                                trackTitles = matchingTracks.map { it.second.title }.filter { it.isNotBlank() }.toSet(),
                                                                trackDurationsMs = matchingTracks.map { it.second.duration },
                                                                embeddedArtistMbids = emptySet(),
                                                                embeddedRecordingMbids = emptySet(),
                                                                embeddedReleaseMbids = emptySet(),
                                                                hasVerifiedLocalOwner = true,
                                                            ),
                                                            candidates = emptyList(),
                                                        )
                                                        if (decision.resolutionClass == org.michimusic.mobile.artist.ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO ||
                                                            decision.resolutionClass == org.michimusic.mobile.artist.ArtistIdentityResolutionClass.BLOQUEADA
                                                        ) {
                                                            skippedCount++
                                                            return@forEach
                                                        }
                                                        val existingGroupId = identityAliases
                                                            .filter { it.creditKey in creditKeys }
                                                            .map { it.identityId }
                                                            .distinct()
                                                            .singleOrNull()
                                                        val preview = identityCoordinator.buildPreview(
                                                            libraryId = activeLibraryId,
                                                            preferredName = preferred,
                                                            credits = credits,
                                                            accreditation = null,
                                                            existingTargetIdentityId = existingGroupId,
                                                            catalogueEpoch = startedEpoch,
                                                        )
                                                        if (preview != null && liveContext() &&
                                                            identityCoordinator.commitMerge(preview, liveEpoch.catalogueRevision) is org.michimusic.mobile.artist.ArtistMergeCommitResult.Applied
                                                        ) {
                                                            appliedCount++
                                                        } else {
                                                            skippedCount++
                                                        }
                                                    }
                                                }
                                                identityUndoNotice = "Unificación por lote: $appliedCount grupo(s) unificado(s)" +
                                                    (if (skippedCount > 0) ", $skippedCount omitido(s) para revisión." else ".")
                                                identityRefresh++
                                            } finally {
                                                mergeBusy = false
                                            }
                                        }
                                    },
                                    enabled = !mergeBusy,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        .testTag("artist_identity_batch_merge"),
                                    colors = ButtonDefaults.buttonColors(containerColor = TertiaryCyan, contentColor = SurfaceObsidian),
                                ) {
                                    Text("Unificar ${discoverableVariantGroups.size} grupo(s) locales")
                                }
                                discoverableVariantGroups.forEach { credits ->
                                    val preferred = credits.first().literalCredit
                                    val totalTracks = credits.sumOf { it.occurrenceCount }
                                    Column(
                                        Modifier.fillMaxWidth().background(SurfaceObsidian.copy(alpha = 0.55f), RoundedCornerShape(12.dp)).padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(credits.joinToString(" · ") { "${it.literalCredit} (${it.occurrenceCount})" },
                                            color = PureWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text("$totalTracks pista(s) conservadas · solo local, reversible",
                                            color = TextSecondary, fontSize = 12.sp)
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    pendingMergePreview = withContext(Dispatchers.IO) {
                                                        identityCoordinator.buildPreview(
                                                            libraryId = activeLibraryId,
                                                            preferredName = preferred,
                                                            credits = credits,
                                                            accreditation = null,
                                                            catalogueEpoch = epoch.catalogueRevision,
                                                        )
                                                    }
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                                .testTag("artist_identity_preview_${preferred}"),
                                        ) {
                                            Text("Revisar y unificar", color = TertiaryCyan)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Column(
                            Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp)
                                .testTag("artist_identity_merges_section"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Identidades unificadas", color = PureWhite, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Las unificaciones locales o confirmadas son reversibles sin modificar archivos, etiquetas ni listas.",
                                color = TextSecondary, fontSize = 12.sp,
                            )
                            identityUndoNotice?.let { Text(it, color = TertiaryCyan, fontSize = 12.sp) }
                            if (activeLibraryId.isNullOrBlank()) {
                                Text("Selecciona una biblioteca concreta para revisar identidades unificadas.", color = TextSecondary, fontSize = 13.sp)
                            } else if (identityGroups.isEmpty()) {
                                Text("Aún no hay identidades unificadas registradas en esta biblioteca.", color = TextSecondary, fontSize = 13.sp)
                            } else {
                                identityGroups.forEach { group ->
                                    val activeJournal = identityJournals.firstOrNull { it.targetIdentityId == group.identityId }
                                    Column(
                                        Modifier.fillMaxWidth().background(SurfaceObsidian.copy(alpha = 0.55f), RoundedCornerShape(12.dp)).padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(group.preferredName, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                        Text(
                                            if (group.externalMbid != null) "Identidad verificada · MBID ${group.externalMbid}"
                                            else "Unificación local reversible (sin MBID externo)",
                                            color = TextSecondary, fontSize = 12.sp,
                                        )
                                        if (activeJournal != null && identityCoordinator != null) {
                                            TextButton(
                                                onClick = {
                                                    scope.launch {
                                                        val undoResult = withContext(Dispatchers.IO) {
                                                            identityCoordinator.undoMerge(activeJournal.journalId)
                                                        }
                                                        identityUndoNotice = when (undoResult) {
                                                            is org.michimusic.mobile.artist.ArtistUndoResult.Undone -> buildString {
                                                                append("Unificación deshecha (${undoResult.restoredCredits} créditos restaurados).")
                                                                if (undoResult.preservedManualEdits > 0) {
                                                                    append(" ${undoResult.preservedManualEdits} edición(es) manual(es) conservada(s).")
                                                                }
                                                                if (undoResult.manualSlotAuditLimited) {
                                                                    append(" Auditoría de arte limitada.")
                                                                }
                                                            }
                                                            is org.michimusic.mobile.artist.ArtistUndoResult.Conflict ->
                                                                undoResult.reasonEs
                                                        }
                                                        identityRefresh++
                                                    }
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_identity_undo_${group.identityId}"),
                                            ) {
                                                Text("Deshacer unificación", color = TertiaryCyan)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                if (valid && result.phase == ArtistBatchPhase.FINISHED) {
                    val nextPage = artistResearchPage(plan, result, research)
                    val retryPage = artistResearchRetry(plan, result, research)
                    if (nextPage != null || retryPage != null || research.rows.isNotEmpty()) item {
                        Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Investigar identidades pendientes", color = PureWhite, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text("MusicBrainz · Solo se enviarán los nombres de los artistas. No se subirá audio, rutas ni álbumes; no se guardarán identidades o fotografías.", color = TextSecondary, fontSize = 13.sp)
                            if (research.rows.isNotEmpty()) {
                                Text("${research.processed} de ${research.total} contextos incluidos en consultas", color = TextSecondary)
                                LinearProgressIndicator(progress = { research.processed.toFloat() / research.total },
                                    modifier = Modifier.fillMaxWidth(), color = TertiaryCyan)
                            }
                            if (researching) Text("Consultando candidatos…", color = TertiaryCyan)
                            if (!busy && !historyBusy && nextPage != null) {
                                Text("${nextPage.remaining} contextos todavía no consultados.", color = TextSecondary)
                                Button(onClick = { startResearch(false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .testTag("artist_batch_research_start"), colors = ButtonDefaults.buttonColors(containerColor = TertiaryCyan, contentColor = SurfaceObsidian)) {
                                    Text("Consultar ${nextPage.plan.tasks.size} contextos en MusicBrainz")
                                }
                            }
                            if (!busy && !historyBusy && retryPage != null) TextButton(onClick = { startResearch(true) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_research_retry")) {
                                Text("Reintentar ${retryPage.plan.tasks.size} consultas", color = TertiaryCyan)
                            }
                        }
                    }
                    items(research.rows, key = { row -> "research:${row.key.credit.length}:${row.key.credit}:${row.key.libraryId.orEmpty()}" }) { row ->
                        Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(row.key.credit, color = PureWhite, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                            Text(row.key.libraryId?.let { libraryNames[it] ?: "Biblioteca registrada" }.orEmpty(), color = TextSecondary, fontSize = 13.sp)
                            Text(when (row.reason) {
                                "RESEARCH_CANDIDATES" -> "Candidatos para revisión · sin confirmar"
                                "RESEARCH_NO_CANDIDATES" -> "Sin candidatos en esta consulta"
                                "RESEARCH_PROVIDER_ERROR" -> "No se pudo consultar MusicBrainz"
                                "RESEARCH_NETWORK_UNAVAILABLE" -> "Conexión no disponible; reintento explícito necesario"
                                "RESEARCH_IDENTITY_CHANGED", "RESEARCH_MEMBERSHIP_CHANGED" -> "La pertenencia o identidad cambió; vuelve a comprobar"
                                else -> when (row.status) {
                                    ArtistBatchRowStatus.QUEUED -> "Pendiente"
                                    ArtistBatchRowStatus.ACTIVE -> "Consultando"
                                    ArtistBatchRowStatus.NOT_EXECUTED -> "No ejecutado"
                                    else -> "Requiere revisión"
                                }
                            }, color = TextSecondary, fontSize = 13.sp)
                            if (!busy && !historyBusy && foreground() && retryPage != null &&
                                row.status in setOf(ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) && row.candidates == null) {
                                TextButton(onClick = { startResearch(true, row.key) }, modifier = Modifier.heightIn(min = 48.dp)
                                    .testTag("artist_batch_research_retry_row")) { Text("Reintentar solo esta consulta", color = TertiaryCyan) }
                            }
                            row.candidates?.candidates.orEmpty().forEach { candidate ->
                                Text(candidate.name, color = TertiaryCyan, fontWeight = FontWeight.Medium)
                                val description = listOf(candidate.type, candidate.area, candidate.disambiguation).filter { it.isNotBlank() }.joinToString(" · ")
                                if (description.isNotBlank()) Text(description, color = TextSecondary, fontSize = 12.sp)
                                Text("MusicBrainz: ${candidate.mbid}", color = TextSecondary, fontSize = 11.sp)
                                if (sourceAlbums != null && musicRepository != null) TextButton(onClick = {
                                    startSingleReview(row, candidate.mbid)
                                }, enabled = valid && !busy && !historyBusy && foreground(), modifier = Modifier.heightIn(min = 48.dp)
                                    .testTag("artist_batch_candidate_corroborate_${candidate.mbid}")) {
                                    Text("Corroborar este candidato", color = TertiaryCyan)
                                }
                            }
                            if (row.candidates?.candidates?.isNotEmpty() == true && sourceAlbums != null && musicRepository != null)
                                Text("La corroboración lee las etiquetas de hasta 24 pistas locales y envía a MusicBrainz sus identificadores de artista, grabación y edición. No envía audio ni confirma identidad.", color = TextSecondary, fontSize = 12.sp)
                            singleReview?.takeIf { it.request.receipt.credit == row.key.credit && it.request.receipt.destination.libraryId == row.key.libraryId }?.let { reviewed ->
                                Text("Evidencia del candidato ${reviewed.request.mbid}", color = PureWhite, fontWeight = FontWeight.SemiBold)
                                Text("${reviewed.report.rows.count { it.status == ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW }} de ${reviewed.report.rows.size} pistas corroboradas", color = TextSecondary)
                                reviewed.report.rows.groupingBy { it.status }.eachCount().forEach { (status, count) ->
                                    Text("$count · " + when(status) {
                                        ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW -> "Corroboradas para revisión"
                                        ArtistVariantTrackStatus.MISSING_TAGS -> "Faltan identificadores"
                                        ArtistVariantTrackStatus.CONFLICT -> "Evidencia conflictiva"
                                        ArtistVariantTrackStatus.PROVIDER_BLOCKED -> "Proveedor no corroboró"
                                        ArtistVariantTrackStatus.FAILED -> "Error de consulta"
                                    }, color = TextSecondary, fontSize = 12.sp)
                                }
                                if (reviewed.proposal != null) {
                                    Text("Destino: ${libraryNames[reviewed.proposal.libraryId] ?: "Biblioteca registrada"} · ${reviewed.proposal.albumIds.size} álbumes. No se sustituirán asociaciones ni fotografías.", color = TextSecondary)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = singleReviewConsent, enabled = ArtistIndividualConfirmationRelease.certified && !busy,
                                            onCheckedChange = { singleReviewConsent = it }, modifier = Modifier.testTag("artist_batch_candidate_identity_consent"))
                                        Text("Confirmo esta identidad para estos álbumes", color = PureWhite)
                                    }
                                    Button(onClick = { confirmSingleReview() }, enabled = ArtistIndividualConfirmationRelease.certified && singleReviewConsent && !busy,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("artist_batch_candidate_confirm")) { Text("Confirmar identidad") }
                                    if (!ArtistIndividualConfirmationRelease.certified) Text("Confirmación individual pendiente de certificación transaccional.", color = TextSecondary, fontSize = 12.sp)
                                } else Text("No hay una propuesta completa. Revisa la ficha sin reutilizar esta evidencia como permiso.", color = TextSecondary)
                                TextButton(onClick = { clearSingleReview() }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cerrar evidencia", color = TertiaryCyan) }
                            }
                            val receipt = plan.tasks.singleOrNull { it.key == row.key }?.receipt
                            if (!busy && !historyBusy && receipt != null && row.candidates?.candidates?.isNotEmpty() == true) TextButton(onClick = {
                                openResult(receipt)
                            }, modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_research_open")) {
                                Text(if (receipt.plan.destinations.size > 1) "Abrir ficha común para revisar" else "Abrir ficha para confirmar", color = TertiaryCyan)
                            }
                        }
                    }
                }
                if (variantCount > 0 && onOpenVariants != null) item {
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Identidades y variantes", color = PureWhite, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("$variantCount grupos de coincidencias del catálogo. La similitud de nombre no confirma una identidad.",
                            color = TextSecondary, fontSize = 13.sp)
                        TextButton(onClick = {
                            if (!busy && !historyBusy && liveContext()) { closeOrCancel(); onOpenVariants() }
                        }, enabled = !busy && !historyBusy && liveContext(), modifier = Modifier.heightIn(min = 48.dp)
                            .testTag("artist_batch_open_variants")) { Text("Comparar variantes", color = TertiaryCyan) }
                    }
                }
                } // end centreTab == "identidades"
                if (centreTab == "descargas") {
                item {
                    val controls = artistDownloadControls(plan, result, download, downloadOptions, valid,
                        !busy && !historyBusy && foreground(), pageIndex in auditRequiredPages,
                        ArtistBatchDownloadRelease.certified && musicDatabase != null, ArtistBatchDownloadRelease.certified && networkPermitted(),
                        downloadSeriesOptions[pageIndex])
                    val editableOptions = !busy && !historyBusy && download.rows.isEmpty()
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Completar artistas", color = PureWhite, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text("Solo identidades confirmadas · perfiles de MusicBrainz y fotografías de Wikimedia Commons. No se envían archivos musicales.", color = TextSecondary, fontSize = 13.sp)
                        for ((mode, label) in listOf(ArtistBatchMode.INTELLIGENT to "Inteligente", ArtistBatchMode.COMPLETE to "Completo", ArtistBatchMode.REPAIR to "Reparación")) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = downloadOptions.mode == mode, enabled = editableOptions,
                                    onClick = { downloadOptions = downloadOptions.withMode(mode) }, modifier = Modifier.testTag("artist_batch_mode_${mode.name}"))
                                Column {
                                    Text(label, color = PureWhite, fontSize = 14.sp)
                                    Text(when (mode) {
                                        ArtistBatchMode.INTELLIGENT -> "Completar faltantes y actualizar perfiles caducados; respetar ausencias ya comprobadas."
                                        ArtistBatchMode.COMPLETE -> "Revalidar los campos seleccionados."
                                        ArtistBatchMode.REPAIR -> "Recuperar perfiles fallidos y recursos dañados, sin reemplazar los manuales."
                                    }, color = TextSecondary, fontSize = 12.sp)
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = downloadOptions.profiles, enabled = editableOptions, onCheckedChange = { downloadOptions = downloadOptions.withProfiles(it) })
                            Text("Perfiles y biografías", color = PureWhite)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = downloadOptions.artwork, enabled = editableOptions, onCheckedChange = { downloadOptions = downloadOptions.copy(artwork = it) })
                            Text("Retratos y portadas", color = PureWhite)
                        }
                        if (downloadOptions.mode == ArtistBatchMode.COMPLETE && downloadOptions.profiles) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = downloadOptions.force, enabled = editableOptions, onCheckedChange = { downloadOptions = downloadOptions.withForce(it) })
                            Text("Actualizar perfiles vigentes", color = PureWhite)
                        }
                        if (download.rows.isNotEmpty()) Text("Modo y campos de esta serie fijos. Realiza una comprobación completa nueva para cambiarlos.", color = TextSecondary, fontSize = 13.sp)
                        Text("Se exige una conexión validada y no medida. Las selecciones manuales permanecen protegidas.", color = TextSecondary, fontSize = 13.sp)
                        controls.next?.let { Text("${it.remaining} contextos elegibles aún no incluidos en descargas.", color = TextSecondary) }
                        Button(onClick = { startDownload(false) }, enabled = controls.canStart && controls.next != null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("artist_batch_download_start"),
                            colors = ButtonDefaults.buttonColors(containerColor = TertiaryCyan, contentColor = SurfaceObsidian)) {
                            Text(controls.next?.let { "Completar ${it.plan.tasks.size} contextos" } ?: "Completar artistas")
                        }
                        if (controls.retry != null) TextButton(onClick = { startDownload(true) }, enabled = controls.canStart,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("Reintentar ${controls.retry.plan.tasks.size} contextos") }
                        if (!ArtistBatchDownloadRelease.certified) Text("Descargas deshabilitadas hasta certificar la escritura en ambas bases de datos.", color = TextSecondary, fontSize = 13.sp)
                        else if (controls.needsAudit) Text("Realiza una comprobación completa nueva antes de continuar.", color = TextSecondary)
                        if (download.rows.isNotEmpty()) {
                            Text("${download.processed} de ${download.total} contextos incluidos en descargas", color = TextSecondary)
                            LinearProgressIndicator(progress = { download.processed.toFloat() / download.total }, modifier = Modifier.fillMaxWidth(), color = TertiaryCyan)
                        }
                    }
                }
                val verifiedBlock = postDownloadCoverage.takeIf { valid && !busy }
                if (verifiedBlock != null) item {
                    val checked = verifiedBlock.totals
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(12.dp)
                        .testTag("artist_batch_post_download_coverage"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Bloques descargados · comprobación posterior", color = PureWhite, fontWeight = FontWeight.SemiBold)
                        Text("${checked.complete} completos · ${checked.partial} parciales · ${checked.review + checked.failed} por verificar", color = TextSecondary)
                        Text("Biografías ${checked.biographies}/${checked.total} · Retratos ${checked.portraits}/${checked.total} · Portadas ${checked.covers}/${checked.total}", color = TextSecondary, fontSize = 12.sp)
                        Text("Lecturas locales al terminar cada bloque de esta página; no son cobertura actual de toda la biblioteca ni permiso de descarga.", color = TextSecondary, fontSize = 12.sp)
                    }
                }
                val checkedRows = verifiedBlock?.rows.orEmpty().associateBy { it.key }
                val retryControls = artistDownloadControls(plan, result, download, downloadOptions, valid && liveContext(),
                    !busy && !historyBusy && foreground(), pageIndex in auditRequiredPages,
                    ArtistBatchDownloadRelease.certified && musicDatabase != null,
                    ArtistBatchDownloadRelease.certified && networkPermitted(), downloadSeriesOptions[pageIndex])
                items(download.rows, key = { row -> "download:${row.key.credit.length}:${row.key.credit}:${row.key.libraryId.orEmpty()}" }) { row ->
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).padding(12.dp)) {
                        Text(row.key.credit, color = PureWhite, fontSize = 16.sp)
                        Text(row.key.libraryId?.let { libraryNames[it] ?: "Biblioteca registrada" }.orEmpty(), color = TextSecondary, fontSize = 13.sp)
                        Text(when (row.status) {
                            ArtistBatchRowStatus.QUEUED -> "Pendiente"
                            ArtistBatchRowStatus.ACTIVE -> "Procesando"
                            ArtistBatchRowStatus.COMPLETE -> "Completo · verificado"
                            ArtistBatchRowStatus.PARTIAL -> "Parcial · quedan campos pendientes"
                            ArtistBatchRowStatus.REVIEW -> "Requiere revisión"
                            ArtistBatchRowStatus.FAILED -> "Error · comprobar estado guardado"
                            ArtistBatchRowStatus.SKIPPED -> "Omitido · sin cambios necesarios"
                            ArtistBatchRowStatus.NOT_EXECUTED -> "No ejecutado · comprobar nuevamente"
                        }, color = TextSecondary)
                        artistAuditReason(row.reason)?.let { Text(it, color = TextSecondary, fontSize = 12.sp) }
                        checkedRows[row.key]?.let { checked ->
                            val c = checked.coverage
                            Text(if (c?.identity == true) "Guardado al comprobar: biografía ${if (c.biography) "sí" else "no"} · retrato ${if (c.thumb) "sí" else "no"} · portada ${if (c.hero) "sí" else "no"}"
                                else "Cobertura posterior no verificada", color = TextSecondary, fontSize = 12.sp)
                        }
                        if (retryControls.canStart && retryControls.retry != null && row.retryableDownload() &&
                            artistBatchRetryFields(row.reason).permitted(downloadOptions.grants())) {
                            TextButton(onClick = { startDownload(true, row.key) }, modifier = Modifier.heightIn(min = 48.dp)
                                .testTag("artist_batch_download_retry_row")) { Text("Reintentar solo este artista", color = TertiaryCyan) }
                        }
                        val receipt = plan?.tasks?.singleOrNull { it.key == row.key }?.receipt
                        if (receipt != null && valid && !busy && !historyBusy && foreground() &&
                            row.status in setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL,
                                ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED)) {
                            TextButton(onClick = { openResult(receipt) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(if (receipt.plan.destinations.size > 1) "Abrir ficha común (Todas)" else "Abrir ficha", color = TertiaryCyan)
                            }
                        }
                    }
                }
                } // end centreTab == "descargas"
                if (centreTab == "resumen") {
                if (result.rows.isNotEmpty()) item {
                    Text("Resultados de la comprobación", color = PureWhite, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = query, onValueChange = { query = it.take(120) }, singleLine = true,
                        label = { Text("Buscar artista o biblioteca") }, modifier = Modifier.fillMaxWidth().testTag("artist_batch_filter_query"))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf(ArtistAuditFilter.ALL to "Todos", ArtistAuditFilter.PENDING to "Pendientes",
                            ArtistAuditFilter.REVIEW to "Revisar", ArtistAuditFilter.ERROR to "Errores",
                            ArtistAuditFilter.COMPLETE to "Completos", ArtistAuditFilter.PARTIAL to "Parciales")) { (value, label) ->
                            FilterChip(selected = filter == value, onClick = { filter = value }, label = { Text(label) },
                                modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                    Text("${visible.size} de ${displayResult.total} contextos · última evidencia local", color = TextSecondary, fontSize = 12.sp)
                    if (visible.isEmpty()) Text("No hay resultados con este filtro.", color = TextSecondary)
                }
                items(visible, key = { row -> "${row.key.credit.length}:${row.key.credit}:${row.key.libraryId.orEmpty()}" }) { row ->
                    Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp)).heightIn(min = 72.dp).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(row.key.credit, color = PureWhite, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text(row.key.libraryId?.let { libraryNames[it] ?: "Biblioteca registrada" } ?: "Sin propietario verificable", color = TextSecondary, fontSize = 13.sp)
                        Text(when (row.status) {
                            ArtistBatchRowStatus.QUEUED -> "Pendiente"
                            ArtistBatchRowStatus.ACTIVE -> "Comprobando"
                            ArtistBatchRowStatus.COMPLETE -> "Completo"
                            ArtistBatchRowStatus.PARTIAL -> "Parcial"
                            ArtistBatchRowStatus.REVIEW -> "Requiere revisión"
                            ArtistBatchRowStatus.FAILED -> "Error de lectura"
                            ArtistBatchRowStatus.SKIPPED -> "Omitido"
                            ArtistBatchRowStatus.NOT_EXECUTED -> "No ejecutado"
                        }, color = if (row.status == ArtistBatchRowStatus.COMPLETE) TertiaryCyan else TextSecondary)
                        row.coverage?.let { coverage ->
                            val fields = listOf("Identidad" to coverage.identity, "Biografía" to coverage.biography,
                                "Retrato" to coverage.thumb, "Portada" to coverage.hero)
                            Text(fields.joinToString(" · ") { (label, present) -> "$label: ${if (present) "sí" else "no"}" },
                                color = TextSecondary, fontSize = 12.sp)
                        }
                        artistAuditReason(row.reason)?.let { Text(it, color = TextSecondary, fontSize = 12.sp) }
                        val receipt = plan?.tasks?.singleOrNull { it.key == row.key }?.receipt
                        if (receipt != null && valid && !busy && !historyBusy && foreground() &&
                            row.status in setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL,
                                ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED)) {
                            TextButton(onClick = { openResult(receipt) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(if (receipt.plan.destinations.size > 1) "Abrir ficha común (Todas)" else "Abrir ficha", color = TertiaryCyan)
                            }
                        }
                    }
                }
                } // end centreTab == "resumen" results
            }
            pendingMergePreview?.let { preview ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { pendingMergePreview = null },
                    title = { Text("Confirmar unificación local") },
                    text = {
                        Text(
                            "${preview.explanationEs}\n\n" +
                                "Nombre preferido: ${preview.preferredName}\n" +
                                "Créditos: ${preview.credits.joinToString(", ") { "${it.literalCredit} (${it.occurrenceCount})" }}",
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                if (mergeBusy) return@TextButton
                                val chosen = preview
                                pendingMergePreview = null
                                if (!liveContext() || liveEpoch.catalogueRevision != chosen.catalogueEpoch) {
                                    identityUndoNotice = "La biblioteca cambió; vuelve a revisar la vista previa."
                                    return@TextButton
                                }
                                mergeBusy = true
                                scope.launch {
                                    try {
                                        val res = withContext(Dispatchers.IO) {
                                            identityCoordinator?.commitMerge(chosen, liveEpoch.catalogueRevision)
                                                ?: org.michimusic.mobile.artist.ArtistMergeCommitResult.Rejected(
                                                    "Coordinador de identidades no disponible.",
                                                )
                                        }
                                        identityUndoNotice = when (res) {
                                            is org.michimusic.mobile.artist.ArtistMergeCommitResult.Applied ->
                                                "Identidad unificada: ${res.mergedCredits} créditos (${res.preservedOccurrences} pistas)."
                                            is org.michimusic.mobile.artist.ArtistMergeCommitResult.Rejected ->
                                                res.reasonEs
                                        }
                                        identityRefresh++
                                    } finally {
                                        mergeBusy = false
                                    }
                                }
                            },
                            enabled = !mergeBusy,
                            modifier = Modifier.testTag("artist_identity_confirm_merge"),
                        ) { Text("Unificar") }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingMergePreview = null }) { Text("Cancelar") }
                    },
                )
            }
        }
    }
}
