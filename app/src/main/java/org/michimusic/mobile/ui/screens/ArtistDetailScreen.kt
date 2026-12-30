package org.michimusic.mobile.ui.screens

import kotlinx.coroutines.flow.flatMapLatest

import org.michimusic.mobile.ui.components.UI9AnchoredLazyColumn
import org.michimusic.mobile.ui.components.rememberUI9ScrollMemory
import org.michimusic.mobile.ui.components.ui9AlbumScrollKeys
import org.michimusic.mobile.ui.components.UI9ScrollKeys
import org.michimusic.mobile.ui.components.rememberUI9AnchoredListState
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import org.michimusic.mobile.library.presentationScopes
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.michimusic.core.models.TrackSource
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.artist.ArtistEnrichmentPanel
import org.michimusic.mobile.artist.ArtistEnrichmentController
import org.michimusic.mobile.artist.ArtistEnrichmentOrchestrator
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import org.michimusic.mobile.artist.PersistedArtistProfile
import org.michimusic.mobile.artist.ArtistProfileStatus
import org.michimusic.mobile.artist.resolveArtistProfileConsensus
import org.michimusic.mobile.artist.allowedCommonsPortrait
import org.michimusic.mobile.artist.artwork.ArtistArtworkPersistence
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkService
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor
import org.michimusic.mobile.artist.artwork.verifyCachedArtwork
import org.michimusic.mobile.artist.scopedArtistCreditKey
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.navigation.ArtistReviewContext
import org.michimusic.mobile.navigation.ArtistReviewRootGuard
import org.michimusic.mobile.navigation.ArtistExactMembershipTickets
import org.michimusic.mobile.library.authority
import org.michimusic.mobile.library.authorizedScope
import org.michimusic.mobile.library.noAuthorizedScope
import org.michimusic.mobile.library.rememberArtistScopedCollection
import org.michimusic.mobile.library.rememberArtistIdentityMemberships
import org.michimusic.mobile.library.artistQueueSelection
import org.michimusic.mobile.library.artistFirstPlayableSelection
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.screens.AlbumsViewModel
import org.michimusic.mobile.ui.components.AeroActionButton
import org.michimusic.mobile.ui.components.AeroActionKind
import org.michimusic.mobile.ui.components.AeroArtworkEmphasis
import org.michimusic.mobile.ui.components.AeroArtworkMat
import org.michimusic.mobile.ui.components.AeroPremiumBackdrop
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.coverStyleFor
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import org.michimusic.mobile.ui.motion.aeroArtistHeroReveal
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * Artist detail is a navigation destination, never a Dialog. It presents only albums and
 * tracks that belong to the visible local credit. Enrichment is opt-in and cannot change
 * playback metadata or silently associate homonymous performers.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Composable
fun ArtistDetailScreen(
    artistCredit: String,
    onBack: () -> Unit,
    initialEnrichment: Boolean = false,
    sessionManager: PlaybackSessionManager = koinInject(),
    modifier: Modifier = Modifier,
    onNavigateToAlbum: (String) -> Unit = {},
    reviewContext: ArtistReviewContext? = null,
    /** Read-only opaque route; never grants enrich/delete authority. */
    exactMembershipTicketId: String? = null,
) {
    val viewModel: AlbumsViewModel = koinViewModel()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val mediaLoadError by viewModel.error.collectAsStateWithLifecycle()
    val reducedMotion = LocalVisualPreferences.current.reducedMotion
    val scopeStore: LibraryScopeStore = koinInject()
    val rootAuthority: org.michimusic.mobile.library.MusicRootAuthority = koinInject()
    val libraryRepo: MusicLibraryRepository = koinInject()
    val scopeSnapshot by scopeStore.snapshot.collectAsStateWithLifecycle()
    val scopeResolution = scopeSnapshot.resolution
    val authorizedScope = scopeSnapshot.authorizedScope()
    val activeScope = authorizedScope ?: org.michimusic.core.models.LibraryScope.All
    val availableLibraries by libraryRepo.observeLibraries().collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(viewModel) { viewModel.loadMedia() }

    // EXACT source used by Library's artist mosaic: visible tracks, albums and
    // enrichment key all belong to the same snapshot / membership set.
    var scopeRetry by remember { mutableIntStateOf(0) }
    val detailProjectionRoot by rootAuthority.reviewStamp.collectAsStateWithLifecycle()
    val detailProjectionRevision by rootAuthority.revision.collectAsStateWithLifecycle()
    val detailProjectionEpoch = scopeSnapshot.selectionEpoch
    val scoped = if (authorizedScope != null) {
        androidx.compose.runtime.key(authorizedScope, detailProjectionRoot, detailProjectionRevision,
            detailProjectionEpoch, scopeRetry) {
            rememberArtistScopedCollection(
                localAlbums = albums,
                scope = authorizedScope,
                libraries = availableLibraries,
                repository = libraryRepo,
                retryKey = scopeRetry,
            )
        }
    } else {
        noAuthorizedScope()
    }
    var membershipRetry by remember { mutableIntStateOf(0) }
    val memberships = rememberArtistIdentityMemberships(
        aggregate = scoped, localAlbums = albums, libraries = availableLibraries,
        repository = libraryRepo, rootAuthority = rootAuthority, scopeStore = scopeStore,
        retryKey = membershipRetry,
    )
    // All is a read filter, not an owner. Re-establish the same proof at destination.
    val contextualLibraryId = if (authorizedScope is org.michimusic.core.models.LibraryScope.All) {
        scoped.identityLibraryId?.takeIf { id -> memberships.uniqueCollectionLibraryId(
            org.michimusic.mobile.library.artistContextEpoch(rootAuthority, scopeStore)) == id }
    } else scoped.identityLibraryId
    // D34: a ticket carries only a random token; reconstruct all evidence at destination.
    // Provider names, photos, and a representative credit can never expand membership.
    val ticketVersion by ArtistExactMembershipTickets.validityChanges.collectAsStateWithLifecycle()
    val ticketRootStamp by rootAuthority.reviewStamp.collectAsStateWithLifecycle()
    val ticketCatalogRevision by rootAuthority.revision.collectAsStateWithLifecycle()
    val ticketRoot = ArtistReviewRootGuard(ticketRootStamp, ticketCatalogRevision)
    val ticketLifecycle = LocalLifecycleOwner.current.lifecycle
    var ticketResumeRevision by remember(exactMembershipTicketId) { mutableIntStateOf(0) }
    DisposableEffect(ticketLifecycle, exactMembershipTicketId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) ticketResumeRevision++
        }
        if (exactMembershipTicketId != null) ticketLifecycle.addObserver(observer)
        onDispose { ticketLifecycle.removeObserver(observer) }
    }
    val ticketRemaining = remember(exactMembershipTicketId, ticketRoot, ticketVersion, ticketResumeRevision) {
        exactMembershipTicketId?.let { ArtistExactMembershipTickets.remainingLifetimeMs(it, ticketRoot) }
    }
    var exactTicketExpired by remember(exactMembershipTicketId, ticketRoot, ticketVersion, ticketResumeRevision) {
        mutableStateOf(ticketRemaining == 0L)
    }
    LaunchedEffect(exactMembershipTicketId, ticketRoot, ticketVersion, ticketResumeRevision) {
        val token = exactMembershipTicketId ?: return@LaunchedEffect
        val remaining = ArtistExactMembershipTickets.remainingLifetimeMs(token, ticketRoot)
        if (remaining > 0L) delay(remaining)
        ArtistExactMembershipTickets.revoke(token)
        exactTicketExpired = true
    }
    val ticketPreview = exactMembershipTicketId?.let { ArtistExactMembershipTickets.preview(it, ticketRoot) }
    val aggregateTicket = ticketPreview?.let { it.libraryId == null } == true
    val selectionEpoch = detailProjectionEpoch
    val aggregateAllowed = aggregateTicket && authorizedScope is org.michimusic.core.models.LibraryScope.All &&
        exactMembershipTicketId != null && ArtistExactMembershipTickets.aggregateContextCurrent(
            exactMembershipTicketId, ticketRoot, selectionEpoch)
    val oneAllowed = authorizedScope is org.michimusic.core.models.LibraryScope.One &&
        scoped.identityLibraryId == authorizedScope.libraryId && !aggregateTicket
    val exactRoute = if (exactMembershipTicketId != null && !exactTicketExpired && scoped.ready &&
        ticketRootStamp == detailProjectionRoot && ticketCatalogRevision == detailProjectionRevision &&
        (aggregateAllowed || oneAllowed)) {
        val projectionLibrary = scoped.identityLibraryId
        val baseRows = remember(scoped.albums, projectionLibrary) {
            org.michimusic.mobile.artist.exactArtistCatalogOccurrences(scoped.albums, projectionLibrary)
        }
        // Rebuild exactly the current presentation, not an album-artist/name lookup.
        // A missing One-owner proof is expected in mixed/legacy All, not a read error.
        val hasExactEvidenceContext = oneAllowed || (aggregateAllowed && contextualLibraryId != null)
        val evidence = org.michimusic.mobile.library.rememberArtistExactOccurrenceIdentities(
            libraryId = projectionLibrary,
            albums = scoped.albums,
            rootAuthority = rootAuthority,
            exactOneLibrary = hasExactEvidenceContext,
            retryKey = membershipRetry,
            sessionProofs = projectionLibrary?.let {
                ArtistExactMembershipTickets.sessionProofs(exactMembershipTicketId, ticketRoot, it,
                    aggregateScopeEpoch = selectionEpoch.takeIf { aggregateAllowed })
            }.orEmpty(),
        )
        // A verified alias/partition ticket must wait for real evidence, never
        // degrade into a union of literal credits if that evidence is unavailable.
        if (!evidence.ready || (aggregateAllowed && ticketPreview?.verifiedMbid != null && !memberships.ready)) Pair(null, true)
        else if (evidence.error && (!aggregateAllowed || ticketPreview?.verifiedMbid != null)) Pair(null, false)
        else {
            val verifiedRows = evidence.applyTo(baseRows)
            val currentEntries = org.michimusic.mobile.artist.planArtistMemberships(verifiedRows).entries
            val accepted = ArtistExactMembershipTickets.resolveAgainstCatalog(
                exactMembershipTicketId, ticketRoot, projectionLibrary,
                currentEntries, verifiedRows, aggregateScopeEpoch = selectionEpoch.takeIf { aggregateAllowed },
            )
            Pair(accepted?.let { snapshot ->
                org.michimusic.mobile.artist.exactArtistCatalogAlbums(scoped.albums, snapshot)
            }, false)
        }
    } else null
    val exactRouteLoading = exactRoute?.second == true
    val exactRouteBlocked = exactMembershipTicketId != null && scoped.ready &&
        !exactRouteLoading && exactRoute?.first == null
    // Room v20 unified identity projection (only for direct non-ticket routes with one proven local owner).
    val unifiedOwnerLib = remember(authorizedScope, scoped.identityLibraryId, scoped.albums, contextualLibraryId, exactMembershipTicketId, reviewContext) {
        when {
            exactMembershipTicketId != null || reviewContext != null -> null
            authorizedScope is org.michimusic.core.models.LibraryScope.One &&
                scoped.identityLibraryId == authorizedScope.libraryId -> authorizedScope.libraryId
            authorizedScope is org.michimusic.core.models.LibraryScope.All &&
                contextualLibraryId != null &&
                scoped.albums.flatMap { it.tracks }.all { it.source == TrackSource.LOCAL } -> contextualLibraryId
            else -> null
        }
    }
    val unifiedContext = androidx.compose.ui.platform.LocalContext.current
    val unifiedIdentityDao = remember(unifiedContext) {
        runCatching {
            org.michimusic.mobile.artist.ArtistEnrichmentPersistence.database(unifiedContext).artistIdentityDao()
        }.getOrNull()
    }
    val taggedUnifiedProjection by remember(unifiedIdentityDao, unifiedOwnerLib, detailProjectionRoot, detailProjectionEpoch, detailProjectionRevision) {
        if (unifiedIdentityDao != null && unifiedOwnerLib != null) {
            kotlinx.coroutines.flow.combine(
                unifiedIdentityDao.observeGroups(unifiedOwnerLib),
                unifiedIdentityDao.observeAliases(unifiedOwnerLib),
                unifiedIdentityDao.observeAlbumBindings(unifiedOwnerLib),
            ) { _, _, _ -> Unit }
                .flatMapLatest {
                    kotlinx.coroutines.flow.flow<Pair<Triple<String, org.michimusic.data.repository.MusicRootStamp, Pair<Long, Long>>, org.michimusic.mobile.artist.ArtistIdentityProjectionMap>?> {
                        val (groups, aliases, albumBindings) = try {
                            unifiedIdentityDao.getFullIdentitySnapshot(unifiedOwnerLib)
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            emit(null)
                            return@flow
                        }
                        emit(
                            Triple(
                                unifiedOwnerLib,
                                detailProjectionRoot,
                                detailProjectionEpoch to detailProjectionRevision,
                            ) to org.michimusic.mobile.artist.ArtistIdentityProjectionMap.from(
                                groups = groups,
                                aliases = aliases,
                                ownerLibraryId = unifiedOwnerLib,
                                scopeEpoch = detailProjectionEpoch,
                                projectionRevision = detailProjectionRevision,
                                albumBindings = albumBindings,
                            ),
                        )
                    }
                }
        } else {
            kotlinx.coroutines.flow.flowOf<Pair<Triple<String, org.michimusic.data.repository.MusicRootStamp, Pair<Long, Long>>, org.michimusic.mobile.artist.ArtistIdentityProjectionMap>?>(null)
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    val unifiedDetail = remember(artistCredit, unifiedOwnerLib, detailProjectionRoot, detailProjectionEpoch, detailProjectionRevision, taggedUnifiedProjection) {
        val current = taggedUnifiedProjection
        val expectedTag = unifiedOwnerLib?.let { Triple(it, detailProjectionRoot, detailProjectionEpoch to detailProjectionRevision) }
        if (expectedTag == null || current == null || current.first != expectedTag) null
        else org.michimusic.mobile.artist.resolveUnifiedArtistDetailProjection(
            artistCredit = artistCredit,
            projection = current.second,
        )
    }
    val localAlbums = remember(scoped, artistCredit, exactMembershipTicketId, exactRoute, unifiedDetail) {
        when {
            !scoped.ready -> emptyList()
            exactMembershipTicketId != null -> exactRoute?.first.orEmpty()
            unifiedDetail != null -> {
                val boundIds = unifiedDetail.boundAlbumIds
                val aliasKeys = unifiedDetail.aliasCredits.toSet()
                if (boundIds.isNotEmpty()) {
                    // DeepSeek #14: restrict unified detail strictly to bound album IDs (homonym-safe).
                    scoped.albums
                        .filter { entry ->
                            entry.album.id in boundIds &&
                                entry.album.artist.trim() in aliasKeys &&
                                entry.tracks.all { it.source == TrackSource.LOCAL }
                        }
                        .distinctBy { it.album.id }
                } else {
                    val merged = scoped.albums
                        .filter { entry ->
                            entry.album.artist.trim() in aliasKeys &&
                                entry.tracks.all { it.source == TrackSource.LOCAL }
                        }
                        .distinctBy { it.album.id }
                    merged.ifEmpty { scoped.albums.filter { it.album.artist == artistCredit } }
                }
            }
            else -> scoped.albums.filter { it.album.artist == artistCredit }
        }
    }
    val rawTracks = remember(localAlbums) { localAlbums.flatMap { it.tracks } }
    val tracks = remember(rawTracks) { rawTracks.distinctBy(::ui9RenderedTrackEvidence) }
    val detailScrollMemory = rememberUI9ScrollMemory("artist-detail:$activeScope:$artistCredit")
    val discographyMemory = rememberUI9ScrollMemory("artist-discography:$activeScope:$artistCredit")
    val ambiguousArtistIds = remember(tracks) { tracks.groupingBy { it.id }.eachCount().filterValues { it != 1 }.keys }
    val playableTrackIds = remember(scoped.playableTrackIds, ambiguousArtistIds) { scoped.playableTrackIds - ambiguousArtistIds }
    val liveRaw by androidx.compose.runtime.rememberUpdatedState(rawTracks)
    val liveTracks by androidx.compose.runtime.rememberUpdatedState(tracks)
    val livePlayableIds by androidx.compose.runtime.rememberUpdatedState(playableTrackIds)
    val unavailableCount = tracks.count { it.id !in playableTrackIds }
    val collectionPhase = artistDetailCollectionPhase(
        scopeReady = scoped.ready, scopeError = scoped.errorMessage,
        mediaLoading = isLoading, mediaError = mediaLoadError,
        hasAlbums = localAlbums.isNotEmpty(),
    )
    var playbackNotice by remember(artistCredit, activeScope) { mutableStateOf<String?>(null) }
    var artistHideRequest by remember(artistCredit, activeScope) {
        mutableStateOf<org.michimusic.mobile.ui.components.UI9CollectionHideRequest?>(null)
    }
    var artistHideRunning by remember(artistCredit, activeScope) { mutableStateOf(false) }

    fun playEligible(selection: org.michimusic.mobile.library.ArtistQueueSelection?) {
        val liveSnap = scopeStore.currentSnapshot()
        val liveRootGuard = ArtistReviewRootGuard(rootAuthority.currentReviewStamp(), rootAuthority.revision.value)
        if (exactMembershipTicketId != null &&
            (exactRouteBlocked || exactRouteLoading || ArtistExactMembershipTickets.preview(
                exactMembershipTicketId,
                liveRootGuard,
            ) == null || liveSnap.authorizedScope() != authorizedScope ||
                liveSnap.selectionEpoch != detailProjectionEpoch ||
                (aggregateTicket && !ArtistExactMembershipTickets.aggregateContextCurrent(exactMembershipTicketId,
                    liveRootGuard,
                    liveSnap.selectionEpoch)))) {
            playbackNotice = "La biblioteca cambió; vuelve a abrir la ficha desde Artistas."
            return
        }
        if (selection == null) {
            playbackNotice = "No hay audio accesible para esta selección. Conecta el origen o revisa los permisos."
            return
        }
        playbackNotice = null
        // A failed engine/remote command is reported by PlaybackSessionManager;
        // never claim successful playback merely because we submitted the queue.
        try {
            sessionManager.playQueue(selection.tracks, selection.index)
        } catch (_: Exception) {
            playbackNotice = "No se pudo enviar la cola. Comprueba el destino de reproducción."
        }
    }
    val trackToAlbumTitle = remember(localAlbums) {
        localAlbums.flatMap { group -> group.tracks.map { it.id to group.album.title } }.toMap()
    }
    val libraryId = contextualLibraryId.takeIf { exactMembershipTicketId == null }
    val albumIds = remember(localAlbums) { localAlbums.map { it.album.id } }
    // D16: expiration and root generation are independent of album membership. A review
    // cannot silently regain authority when the user switches A -> B -> A.
    val currentRootReviewStamp by rootAuthority.reviewStamp.collectAsStateWithLifecycle()
    val currentCatalogRevision by rootAuthority.revision.collectAsStateWithLifecycle()
    val reviewRootGuard = ArtistReviewRootGuard(currentRootReviewStamp, currentCatalogRevision)
    // D38: presentation-only credits; a ticket never grants profile or write authority.
    val exactAttribution = remember(exactMembershipTicketId, reviewRootGuard, scoped.albums, localAlbums) {
        if (exactMembershipTicketId == null || !scoped.ready || exactRouteBlocked) null
        else {
            val credits = ArtistExactMembershipTickets.preview(exactMembershipTicketId, reviewRootGuard)
                ?.mergedCredits.orEmpty()
            val sources = scoped.albums.groupBy { it.album.id }
            org.michimusic.mobile.artist.ArtistDetailAttributionPolicy.summarize(
                creditedNames = credits,
                albums = localAlbums.map { group ->
                    val source = sources[group.album.id]?.singleOrNull()
                    org.michimusic.mobile.artist.ArtistDetailAlbumCreditRow(
                        albumId = group.album.id,
                        albumCredit = group.album.artist,
                        visibleTrackKeys = group.tracks.map {
                            org.michimusic.mobile.artist.exactArtistTrackIdentity(it)
                        },
                        sourceTrackKeys = source?.tracks?.map {
                            org.michimusic.mobile.artist.exactArtistTrackIdentity(it)
                        },
                    )
                },
            )
        }
    }
    var reviewExpired by remember(reviewContext) { mutableStateOf(false) }
    LaunchedEffect(reviewContext) {
        val expires = reviewContext?.expiresAtMs ?: return@LaunchedEffect
        val remaining = (expires - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        if (remaining > 0L) delay(remaining)
        reviewExpired = true
    }
    // The ticket is a local navigation hint, never permission to assign a MBID.
    val reviewScopeValid = reviewContext?.permits(
        artistCredit, libraryId, albumIds, reviewRootGuard,
    )?.let { it && !reviewExpired } ?: true
    val reviewPending = reviewContext != null && !scoped.ready && scoped.errorMessage == null
    val albumIdentityCounts = remember(localAlbums, activeScope) { albumNavigationIdentityCounts(localAlbums, activeScope) }
    val context = LocalContext.current
    val store = remember(context) { ArtistEnrichmentPersistence.from(context) }
    val artworkStore = remember(context) { ArtistArtworkPersistence.from(context) }
    var showEnrichment by rememberSaveable(artistCredit, reviewContext?.libraryId,
        reviewContext?.albumIds, exactMembershipTicketId) {
        mutableStateOf(initialEnrichment && exactMembershipTicketId == null)
    }
    // A management session cannot follow a later global selection silently.
    var managementEpoch by rememberSaveable(artistCredit, exactMembershipTicketId) {
        mutableStateOf(detailProjectionEpoch)
    }
    var managementRootSource by rememberSaveable(artistCredit, exactMembershipTicketId) { mutableStateOf(detailProjectionRoot.sourceId) }
    var managementRootEpoch by rememberSaveable(artistCredit, exactMembershipTicketId) { mutableStateOf(detailProjectionRoot.epoch) }
    var managementRevision by rememberSaveable(artistCredit, exactMembershipTicketId) { mutableStateOf(detailProjectionRevision) }
    val observedManagementStamp = org.michimusic.mobile.artist.ArtistManagementRouteStamp(detailProjectionRoot.sourceId,
        detailProjectionRoot.epoch, detailProjectionRevision, detailProjectionEpoch)
    fun liveManagementStamp(): org.michimusic.mobile.artist.ArtistManagementRouteStamp {
        val root = rootAuthority.currentReviewStamp()
        val liveSnap = scopeStore.currentSnapshot()
        return org.michimusic.mobile.artist.ArtistManagementRouteStamp(root.sourceId, root.epoch,
            rootAuthority.revision.value, liveSnap.selectionEpoch)
    }
    val capturedManagementStamp = org.michimusic.mobile.artist.ArtistManagementRouteStamp(managementRootSource,
        managementRootEpoch, managementRevision, managementEpoch)
    var cacheRevision by remember { mutableIntStateOf(0) }
    val presentationEpoch = org.michimusic.mobile.library.ArtistContextEpoch(detailProjectionRoot.sourceId,
        detailProjectionRoot.epoch, detailProjectionRevision, detailProjectionEpoch)
    val profileScopes = remember(authorizedScope, scoped, memberships, localAlbums, artistCredit,
        exactMembershipTicketId, aggregateAllowed, ticketPreview, presentationEpoch, reviewScopeValid, libraryId, albumIds,
        exactRouteBlocked, exactRouteLoading, unifiedDetail) {
        resolveArtistDetailProfileScopes(
            authorizedScope = authorizedScope,
            scoped = scoped,
            memberships = memberships,
            localAlbums = localAlbums,
            artistCredit = artistCredit,
            exactMembershipTicketId = exactMembershipTicketId,
            aggregateAllowed = aggregateAllowed,
            ticketPreview = ticketPreview,
            presentationEpoch = presentationEpoch,
            reviewScopeValid = reviewScopeValid,
            libraryId = libraryId,
            albumIds = albumIds,
            exactRouteBlocked = exactRouteBlocked,
            exactRouteLoading = exactRouteLoading,
            unifiedDetail = unifiedDetail,
        )
    }
    var profileRevision by remember(store, cacheRevision) { mutableStateOf<Long?>(null) }
    var profileObserverError by remember(store, cacheRevision) { mutableStateOf(false) }
    LaunchedEffect(store, cacheRevision) {
        try {
            store.observePresentationInvalidations().collect { profileRevision = (profileRevision ?: 0L) + 1L }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { profileRevision = null; profileObserverError = true }
    }
    val artworkLibraries = remember(profileScopes) { profileScopes.map { it.libraryId }.distinct().sorted() }
    var artworkRevision by remember(artworkStore, artworkLibraries, presentationEpoch, cacheRevision) { mutableStateOf<Long?>(null) }
    var artworkObserverError by remember(artworkStore, artworkLibraries, presentationEpoch, cacheRevision) { mutableStateOf(false) }
    LaunchedEffect(artworkStore, artworkLibraries, presentationEpoch, cacheRevision) {
        try {
            artworkStore.observePresentationArtworkInvalidations(artworkLibraries).collect {
                artworkRevision = (artworkRevision ?: 0L) + 1L
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { artworkRevision = null; artworkObserverError = true }
    }
    val profileReadKey = listOf(store, profileScopes, presentationEpoch, profileRevision, cacheRevision, profileObserverError)
    var consensus by remember(profileReadKey) { mutableStateOf<org.michimusic.mobile.artist.ArtistProfileConsensus?>(null) }
    var profileStatus by remember(profileReadKey) { mutableStateOf(ArtistProfileStatus.UNRESOLVED) }
    var profileReadError by remember(profileReadKey) { mutableStateOf(profileObserverError) }
    var profileReading by remember(profileReadKey) { mutableStateOf(profileScopes.isNotEmpty() && !profileObserverError) }
    LaunchedEffect(profileReadKey) {
        if (profileScopes.isEmpty() || profileRevision == null) return@LaunchedEffect
        try {
            val result = org.michimusic.mobile.artist.artistPresentationReadGate.read {
                resolveArtistProfileConsensus(profileScopes, store)
            }
            currentCoroutineContext().ensureActive()
            consensus = result
            profileStatus = result.status
            profileReadError = result.status == ArtistProfileStatus.ERROR
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { profileReadError = true }
        finally { profileReading = false }
    }
    val savedProfile = consensus?.saved?.profile
    val cachedProfileIsStale = consensus?.saved?.stale == true
    val heroReadKey = listOf(profileReadKey, consensus, artworkRevision != null, artworkStore, artworkObserverError)
    var heroState by remember(heroReadKey) {
        mutableStateOf(org.michimusic.mobile.artist.ArtistArtworkPresentationState())
    }
    LaunchedEffect(heroReadKey, artworkRevision) {
        if (artworkRevision == null) return@LaunchedEffect
        val confirmed = consensus ?: return@LaunchedEffect
        heroState = org.michimusic.mobile.artist.refreshArtistArtworkPresentation(confirmed, artworkStore,
            ArtworkSlot.ARTIST_HERO, heroState,
            onInvalidated = { heroState = org.michimusic.mobile.artist.ArtistArtworkPresentationState() },
            verifySelection = { verifyCachedArtwork(context, it) })
    }
    val heroArtwork = heroState.read.selection
    val artworkReadError = artworkObserverError || (heroState.read.cacheError && heroArtwork == null)
    // One controller owns identity, biography and artwork for both this ficha and
    // the Enriquecer panel. The cached profile stays visible while it refreshes.
    val controllerScope = rememberCoroutineScope()
    val enrichmentController = remember(context, store, artworkStore, artistCredit, libraryId,
        albumIds, reviewRootGuard, detailProjectionEpoch, cacheRevision) {
        ArtistEnrichmentController(
            orchestrator = ArtistEnrichmentOrchestrator(
                artwork = ArtistArtworkService.from(context),
                store = store,
            ),
            profileStore = store,
            artworkStore = artworkStore,
            verifySelection = { verifyCachedArtwork(context, it) },
            scope = controllerScope,
        )
    }
    LaunchedEffect(enrichmentController, artistCredit, libraryId, albumIds, reviewScopeValid,
        exactMembershipTicketId) {
        if (exactMembershipTicketId != null) return@LaunchedEffect
        enrichmentController.bind(
            if (reviewScopeValid) libraryId else null, artistCredit,
            if (reviewScopeValid) albumIds else emptyList(),
        )
    }
    DisposableEffect(enrichmentController) {
        onDispose { enrichmentController.release() }
    }
    // The musical overview is a durable read model. A stale controller cannot resurrect
    // a deleted/replaced association; contextual management publishes through Room too.
    val effectiveProfile = savedProfile
    val effectiveStale = cachedProfileIsStale
    val effectivePortrait = effectiveProfile?.portrait?.takeIf(::allowedCommonsPortrait)
    val effectiveHeroArtwork = heroArtwork
    // State lives above LazyColumn so every remote discography row is its own lazy item.
    fun retryLibrary() {
        scopeRetry++
        membershipRetry++
        viewModel.loadMedia()
    }
    fun returnToOverview() {
        showEnrichment = false
        cacheRevision++ // A confirmed portrait or deleted association is reflected on return.
    }
    fun handleBack() {
        if (reviewContext != null && !reviewScopeValid) {
            onBack()
            return
        }
        when (artistDetailBackDestination(showEnrichment)) {
            ArtistDetailBackDestination.OVERVIEW -> returnToOverview()
            ArtistDetailBackDestination.LIBRARY -> onBack()
        }
    }
    BackHandler(onBack = ::handleBack)

    Box(modifier = modifier.fillMaxSize().background(SurfaceObsidian).testTag("artist_detail_screen")) {
        AeroPremiumBackdrop(accent = PrimaryPinkContainer)
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MichiIconAction(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = if (showEnrichment) "Volver a la ficha" else "Volver a artistas",
                    onClick = ::handleBack,
                    tint = PureWhite,
                    iconSize = 22.dp,
                    minTargetSize = MichiSpacing.minTouchTarget,
                    testTag = "artist_detail_back",
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("BIBLIOTECA / ARTISTA", color = PrimaryPinkContainer, fontSize = 10.sp,
                        fontFamily = InterFontFamily, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    Text(unifiedDetail?.preferredName ?: artistCredit.ifBlank { "Artista desconocido" }, color = PureWhite,
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (showEnrichment) {
                    TextButton(onClick = ::returnToOverview,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("artist_detail_enrichment_toggle")) {
                        Text("Ver ficha", color = TertiaryCyan, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (showEnrichment) {
                if (!capturedManagementStamp.matches(observedManagementStamp, liveManagementStamp()) ||
                    (exactMembershipTicketId != null && (!aggregateAllowed || exactRouteBlocked))) {
                    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("La pertenencia o la selección de biblioteca cambió. Vuelve a abrir la ficha antes de continuar.",
                            color = TextSecondary, modifier = Modifier.testTag("artist_context_route_changed"))
                        AeroActionButton("Volver a la ficha", onClick = ::returnToOverview,
                            testTag = "artist_context_return")
                    }
                } else if (exactRouteLoading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = TertiaryCyan)
                    }
                } else if (reviewPending) {
                    Box(Modifier.fillMaxSize().testTag("artist_review_waiting"),
                        contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = TertiaryCyan)
                    }
                } else if (reviewContext != null && !reviewScopeValid) {
                    Column(Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Esta revisión expiró o cambió su raíz, biblioteca o álbumes. " +
                            "Vuelve a elegir el artista desde Biblioteca. No se modificó ninguna identidad.",
                            color = TextSecondary, modifier = Modifier.testTag("artist_review_scope_mismatch"))
                        AeroActionButton("Volver a Biblioteca", onClick = onBack,
                            testTag = "artist_review_return")
                    }
                } else if (collectionPhase == ArtistDetailCollectionPhase.SOURCE_ERROR) {
                    Column(Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(scoped.errorMessage.orEmpty(), color = TextSecondary)
                        AeroActionButton("Reintentar biblioteca", onClick = ::retryLibrary,
                            testTag = "artist_detail_scope_retry")
                    }
                } else if (collectionPhase == ArtistDetailCollectionPhase.LOADING) {
                    Column(Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(color = TertiaryCyan)
                        AeroActionButton("Reintentar carga", onClick = ::retryLibrary,
                            testTag = "artist_enrichment_wait_retry")
                    }
                } else if (collectionPhase == ArtistDetailCollectionPhase.MEDIA_ERROR) {
                    Column(Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("No se pudieron cargar los datos locales. " + mediaLoadError.orEmpty(),
                            color = TextSecondary, modifier = Modifier.testTag("artist_media_error"))
                        AeroActionButton("Reintentar carga local", onClick = ::retryLibrary,
                            testTag = "artist_media_retry")
                    }
                } else if (authorizedScope != null && reviewContext == null && exactMembershipTicketId == null) {
                    ArtistContextManagementPanel(
                        credit = artistCredit,
                        entryKey = exactMembershipTicketId ?: "literal:$artistCredit",
                        aggregate = scoped, visibleAlbums = localAlbums, sourceAlbums = albums,
                        memberships = memberships, libraries = availableLibraries, repository = libraryRepo,
                        rootAuthority = rootAuthority, scopeStore = scopeStore,
                        epoch = org.michimusic.mobile.library.ArtistContextEpoch(detailProjectionRoot.sourceId,
                            detailProjectionRoot.epoch, detailProjectionRevision, detailProjectionEpoch),
                        readContextCurrent = {
                            val liveSnap = scopeStore.currentSnapshot()
                            exactMembershipTicketId == null || ArtistExactMembershipTickets.aggregateContextCurrent(
                                exactMembershipTicketId,
                                ArtistReviewRootGuard(rootAuthority.currentReviewStamp(), rootAuthority.revision.value),
                                liveSnap.selectionEpoch,
                            )
                        },
                        onRetry = { membershipRetry++ },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                } else if (libraryId == null) {
                    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("No se pudo verificar el destino de este artista. Tu música sigue disponible.", color = TextSecondary)
                        AeroActionButton("Reintentar pertenencias", onClick = ::retryLibrary,
                            testTag = "artist_memberships_retry")
                    }
                } else if (localAlbums.isEmpty()) {
                    Box(Modifier.fillMaxSize().testTag("artist_enrichment_missing_collection"),
                        contentAlignment = Alignment.Center) {
                        Text("Este artista no pertenece a la biblioteca seleccionada.",
                            color = TextSecondary, modifier = Modifier.padding(20.dp))
                    }
                } else {
                    // The enrichment key must NEVER be generated before the selected
                    // library and its album fingerprint are both stable and observed.
                    val localTracks = remember(tracks) {
                        tracks.filter { it.source == TrackSource.LOCAL && it.filepath.isNotBlank() }
                    }
                    ArtistEnrichmentPanel(
                        artistCredit = artistCredit,
                        libraryId = libraryId,
                        albumIds = albumIds,
                        albumLabels = remember(localAlbums) {
                            localAlbums.associate { entry ->
                                entry.album.id to listOfNotNull(
                                    entry.album.title.takeIf(String::isNotBlank),
                                    entry.album.year.takeIf { it > 0 }?.toString(),
                                ).joinToString(" · ")
                            }
                        },
                        controller = enrichmentController,
                        artworkStore = artworkStore,
                        localAudioUris = localTracks.map { it.filepath },
                        localTrackIds = localTracks.map { it.id },
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp),
                    )
                }
            } else if (exactRouteLoading) {
                Box(Modifier.fillMaxSize().testTag("artist_exact_evidence_loading"),
                    contentAlignment = Alignment.Center) { CircularProgressIndicator(color = TertiaryCyan) }
            } else if (exactRouteBlocked) {
                Column(Modifier.fillMaxSize().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("La pertenencia ya no corresponde a esta biblioteca o perdió su evidencia. " +
                        "Regresa a Artistas y abre la tarjeta nuevamente.", color = TextSecondary,
                        modifier = Modifier.testTag("artist_exact_scope_mismatch"))
                    AeroActionButton("Volver a Artistas", onClick = onBack,
                        testTag = "artist_exact_scope_back")
                }
            } else if (reviewContext != null && !reviewScopeValid) {
                Box(Modifier.fillMaxSize().testTag("artist_review_scope_mismatch_overview"),
                    contentAlignment = Alignment.Center) {
                    Text("La revisión ya no coincide con la biblioteca seleccionada.",
                        color = TextSecondary)
                }
            } else {
                UI9AnchoredLazyColumn(
                    memory = detailScrollMemory,
                    ready = scoped.ready && localAlbums.isNotEmpty(),
                    modifier = Modifier.fillMaxSize().testTag("artist_detail_collection"),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    if (collectionPhase == ArtistDetailCollectionPhase.SOURCE_ERROR) {
                        item("artist_scope_error") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(scoped.errorMessage.orEmpty(), color = TextSecondary)
                                AeroActionButton("Reintentar biblioteca", onClick = ::retryLibrary,
                                    testTag = "artist_detail_scope_retry")
                            }
                        }
                    } else if (collectionPhase == ArtistDetailCollectionPhase.LOADING) {
                        item("artist_loading") {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = TertiaryCyan)
                                }
                                AeroActionButton("Reintentar carga", onClick = ::retryLibrary,
                                    testTag = "artist_scope_wait_retry")
                            }
                        }
                    } else if (collectionPhase == ArtistDetailCollectionPhase.EMPTY ||
                        collectionPhase == ArtistDetailCollectionPhase.MEDIA_ERROR) {
                        item("artist_missing") {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(if (mediaLoadError != null)
                                    "No se pudo cargar la colección local. ${mediaLoadError}"
                                    else "Este artista ya no está disponible en la biblioteca seleccionada.",
                                    color = TextSecondary, modifier = Modifier.padding(vertical = 12.dp))
                                AeroActionButton("Reintentar", onClick = ::retryLibrary,
                                    testTag = "artist_missing_retry")
                            }
                        }
                    } else {
                        if (mediaLoadError != null) {
                            item("artist_media_warning") {
                                Text("No fue posible actualizar la música local. Los archivos ya registrados siguen visibles.",
                                    color = TextSecondary, modifier = Modifier.testTag("artist_media_warning"))
                            }
                        }
                        if (playbackNotice != null) {
                            item("artist_playback_notice") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(requireNotNull(playbackNotice), color = TextSecondary,
                                        modifier = Modifier.testTag("artist_playback_notice"))
                                    AeroActionButton("Actualizar disponibilidad", onClick = ::retryLibrary,
                                        testTag = "artist_playback_refresh")
                                }
                            }
                        }
                        item("artist_hero") {
                            Box(Modifier.fillMaxWidth().aeroArtistHeroReveal(artistCredit)) {
                                ArtistDetailHero(
                                    artistCredit = artistCredit,
                                    portrait = effectivePortrait,
                                    albumCount = localAlbums.size,
                                    trackCount = tracks.size,
                                    artwork = effectiveHeroArtwork,
                                )
                            }
                        }
                        item("artist_music_actions") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AeroActionButton(
                                    label = "Reproducir todo",
                                    onClick = { playEligible(artistFirstPlayableSelection(tracks, playableTrackIds)) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                    icon = Icons.Filled.PlayArrow,
                                    kind = AeroActionKind.Primary,
                                    enabled = tracks.any { it.id in playableTrackIds },
                                    testTag = "artist_detail_play_all",
                                )
                                if (exactMembershipTicketId == null) {
                                    TextButton(onClick = {
                                        if (observedManagementStamp.matches(observedManagementStamp, liveManagementStamp())) {
                                            managementEpoch = detailProjectionEpoch
                                            managementRootSource = detailProjectionRoot.sourceId
                                            managementRootEpoch = detailProjectionRoot.epoch
                                            managementRevision = detailProjectionRevision
                                            showEnrichment = true
                                        }
                                    }, enabled = reviewScopeValid,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .testTag("artist_detail_enrichment_toggle")) {
                                        Text("Completar información", color = TertiaryCyan,
                                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                } else {
                                    Text("Créditos en tu biblioteca · solo consulta", color = TextSecondary,
                                        fontSize = 12.sp, modifier = Modifier.testTag("artist_exact_read_only"))
                                }
                            }
                        }
                        // Discography is exactly the albums present in the local library.
                        // Catalogue-only releases are not shown here: this list must reflect
                        // the files the user actually has, not what MusicBrainz published.
                        if (exactMembershipTicketId != null) {
                            item("artist_exact_membership_notice") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.testTag("artist_exact_membership_notice")) {
                                    Text("Créditos en tu biblioteca", color = PureWhite,
                                        fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text(exactAttribution?.displaySummary ?:
                                        "No es posible distinguir los créditos; vuelve a abrir la tarjeta desde Artistas.",
                                        color = TextSecondary, fontSize = 12.sp)
                                    Text("Solo se muestran pistas acreditadas. " +
                                        "Una participación no convierte el álbum completo en discografía propia.",
                                        color = TextSecondary, fontSize = 12.sp)
                                }
                            }
                        }
                        item("artist_discography_heading") {
                            ArtistDetailSectionHeader(if (exactMembershipTicketId == null) "Tus álbumes" else "Álbumes acreditados")
                        }
                        item("artist_discography_row") {
                            val scrollKeys = remember(localAlbums, activeScope) { ui9AlbumScrollKeys(localAlbums, activeScope) }
                            LazyRow(
                                state = rememberUI9AnchoredListState(discographyMemory,
                                    remember(scrollKeys) { UI9ScrollKeys.from(scrollKeys) }),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                contentPadding = PaddingValues(end = 4.dp),
                                modifier = Modifier.fillMaxWidth().testTag("artist_discography"),
                            ) {
                                itemsIndexed(localAlbums, key = { index, _ -> scrollKeys[index] }) { _, group ->
                                    val identity = albumNavigationIdentity(group, activeScope)
                                    val uniqueAlbum = albumIdentityCounts[identity] == 1
                                    Column(
                                        modifier = Modifier
                                            .then(if (reducedMotion) Modifier else Modifier.animateItem())
                                            .width(142.dp)
                                            .clip(RoundedCornerShape(13.dp))
                                            .clickable(role = Role.Button,
                                                enabled = uniqueAlbum) {
                                                onNavigateToAlbum(identity)
                                            }
                                            .semantics(mergeDescendants = true) {
                                                contentDescription = if (uniqueAlbum)
                                                    "Abrir álbum ${group.album.title}. " +
                                                        exactAttribution?.albumLabels?.get(group.album.id)?.displayLabel.orEmpty()
                                                else "Álbum ${group.album.title}, identidad duplicada"
                                            }
                                            .padding(bottom = 6.dp)
                                            .testTag("artist_discography_album_${group.album.id}"),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        AeroArtworkMat(
                                            modifier = Modifier.size(142.dp),
                                            cornerRadius = 13.dp,
                                            inset = 3.dp,
                                            emphasis = AeroArtworkEmphasis.Featured,
                                        ) {
                                            AlbumArtView(
                                                coverStyle = coverStyleFor(group.album.coverId.ifBlank { group.album.title }),
                                                imageModel = group.album.coverId,
                                                fallbackMediaUri = group.tracks.firstOrNull()?.filepath,
                                                modifier = Modifier.fillMaxSize(),
                                                cornerRadius = 13.dp,
                                                borderWidth = 0.dp,
                                            )
                                        }
                                        Text(group.album.title, color = PureWhite, fontSize = 13.sp,
                                            fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        val songCount = if (group.tracks.size == 1) "1 canción" else "${group.tracks.size} canciones"
                                        Text(
                                            if (group.album.year > 0) "${group.album.year} · $songCount" else songCount,
                                            color = TextSecondary, fontSize = 11.sp,
                                        )
                                        exactAttribution?.albumLabels?.get(group.album.id)?.let { role ->
                                            Text(role.displayLabel, color = TertiaryCyan,
                                                fontSize = 11.sp, maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.testTag("artist_album_credit_${group.album.id}"))
                                        }
                                    }
                                }
                            }
                        }
                        item("artist_tracks_heading") {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                ArtistDetailSectionHeader(if (exactMembershipTicketId == null)
                                    "Tus canciones" else "Canciones acreditadas", tracks.size)
                                if (unavailableCount > 0) {
                                    Text("$unavailableCount ${if (unavailableCount == 1) "pista no disponible" else "pistas no disponibles"}. " +
                                        "Se omitirán al reproducir.", color = TextSecondary,
                                        fontSize = 12.sp, modifier = Modifier.testTag("artist_unavailable_count"))
                                }
                                if (exactMembershipTicketId == null && tracks.isNotEmpty() && tracks.all {
                                    it.source == TrackSource.LOCAL && it.filepath.isNotBlank()
                                }) {
                                    org.michimusic.mobile.ui.components.UI9ModalTextAction(
                                        identity = listOf("hide_artist", artistCredit, activeScope, tracks),
                                        modifier = Modifier.fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("artist_hide_collection_action"),
                                        onClick = {
                                            if (artistHideRequest == null && !artistHideRunning) {
                                                artistHideRequest = org.michimusic.mobile.ui.components.UI9CollectionHideRequest(
                                                    tracks.map(org.michimusic.data.repository.LocalVisibilitySelection::capture),
                                                    rootAuthority.currentLocalVisibilitySource(),
                                                    rootAuthority.revision.value,
                                                )
                                            } else if (artistHideRunning) playbackNotice = "Hay una ocultación en curso; revisa la biblioteca cuando termine."
                                        },
                                    ) {
                                        Text("Quitar artista de biblioteca", color = TextSecondary)
                                    }
                                }
                            }
                        }
                        itemsIndexed(tracks, key = { _, track -> org.michimusic.mobile.playback.ui9ActionIdentity(track).stableKey() + ":${track.size}:${track.contentHash}" }) { index, track ->
                            ArtistDetailTrackRow(
                                track = track,
                                albumTitle = trackToAlbumTitle[track.id].orEmpty(),
                                isPlayable = track.id in playableTrackIds &&
                                    track.id !in ambiguousArtistIds,
                                onClick = {
                                    val current = org.michimusic.mobile.playback.ui9ExactActionTrack(liveRaw, liveTracks, track)
                                    val selection = current?.let { artistQueueSelection(liveTracks, it.id, livePlayableIds) }
                                    playEligible(selection?.takeIf {
                                        current != null && ui9RenderedTrackEvidence(current) == ui9RenderedTrackEvidence(it.tracks[it.index])
                                    })
                                },
                            )
                        }
                        if (exactMembershipTicketId == null) {
                            if (profileStatus == ArtistProfileStatus.CONFLICT) {
                                item("artist_profile_ambiguous") {
                                    Text("Hay identidades MusicBrainz diferentes para este crédito " +
                                        "en las bibliotecas seleccionadas. Revisa la identidad " +
                                        "antes de mostrar su fotografía.",
                                        color = TextSecondary,
                                        modifier = Modifier.testTag("artist_identity_conflict"))
                                }
                            }
                            if (profileReadError) {
                                item("artist_profile_cache_error") {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("No se pudieron cargar los datos enriquecidos. Tu colección está disponible.",
                                            color = TextSecondary,
                                            modifier = Modifier.testTag("artist_profile_cache_error"))
                                        AeroActionButton("Reintentar datos del artista",
                                            onClick = { cacheRevision++ },
                                            testTag = "artist_profile_cache_retry")
                                    }
                                }
                            } else if (profileReading) {
                                item("artist_profile_loading") {
                                    Text("Consultando datos guardados del artista…", color = TextSecondary,
                                        modifier = Modifier.testTag("artist_profile_loading"))
                                }
                            }
                            if (memberships.error && libraryId == null) {
                                item("artist_memberships_error") {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("No se pudieron verificar identidades de todas las bibliotecas. " +
                                            "Se ocultan retratos ambiguos.", color = TextSecondary)
                                        AeroActionButton("Reintentar identidades",
                                            onClick = { membershipRetry++ }, testTag = "artist_memberships_retry")
                                    }
                                }
                            }
                            item("artist_bio") {
                                ArtistBiographySection(
                                    artistCredit = artistCredit,
                                    profile = effectiveProfile,
                                    isStale = effectiveStale,
                                    portrait = effectivePortrait,
                                    artwork = effectiveHeroArtwork,
                                )
                            }
                            if (artworkReadError) {
                                item("artist_artwork_cache_error") {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("No se pudo leer la caché local de retratos. La biografía y tu colección siguen disponibles.",
                                            color = TextSecondary,
                                            modifier = Modifier.testTag("artist_artwork_cache_error"))
                                        AeroActionButton("Reintentar retratos",
                                            onClick = { cacheRevision++ },
                                            testTag = "artist_artwork_cache_retry")
                                    }
                                }
                            }
                        } else if (!exactRouteBlocked && !exactRouteLoading &&
                            profileStatus != ArtistProfileStatus.CONFLICT &&
                            !profileReadError &&
                            effectiveProfile != null
                        ) {
                            // Read-only biography matches the verified hero/portrait already shown above;
                            // never grants write/edit authority on exact-membership tickets.
                            item("artist_bio_readonly") {
                                ArtistBiographySection(
                                    artistCredit = artistCredit,
                                    profile = effectiveProfile,
                                    isStale = effectiveStale,
                                    portrait = effectivePortrait,
                                    artwork = effectiveHeroArtwork,
                                )
                            }
                        }
                    }
                }
            }
        }
        artistHideRequest?.let { request ->
            org.michimusic.mobile.ui.components.UI9OwnedLibraryHideConfirmationSheet(
                request = request, collectionLabel = "artista", scope = controllerScope,
                isCurrentOwner = { artistHideRequest === request },
                running = { artistHideRunning },
                onRunningChanged = { artistHideRunning = it },
                hide = { rootAuthority.hideLocalSelection(request.selection, request.source, request.revision) },
                onDismiss = { if (artistHideRequest === request) artistHideRequest = null },
                onSuccess = {
                    if (artistHideRequest === request) {
                        artistHideRequest = null
                        viewModel.loadMedia(forceRefresh = true)
                        onBack()
                    }
                },
            )
        }
    }
}

/**
 * Extracted from `ArtistDetailScreen` to keep ART/Dalvik bytecode register count under 256
 * (prevents API 31 VerifyError) while preserving exact read-only scope rules for single-credit
 * exact-membership tickets in `LibraryScope.One` (R5.1.5 P06 / R2-01).
 */
private fun resolveArtistDetailProfileScopes(
    authorizedScope: org.michimusic.core.models.LibraryScope?,
    scoped: org.michimusic.mobile.library.ArtistScopedCollection,
    memberships: org.michimusic.mobile.library.ArtistIdentityMemberships,
    localAlbums: List<org.michimusic.data.repository.LocalMediaRepository.LocalAlbum>,
    artistCredit: String,
    exactMembershipTicketId: String?,
    aggregateAllowed: Boolean,
    ticketPreview: org.michimusic.mobile.artist.ArtistExactMembershipSnapshot?,
    presentationEpoch: org.michimusic.mobile.library.ArtistContextEpoch,
    reviewScopeValid: Boolean,
    libraryId: String?,
    albumIds: List<String>,
    exactRouteBlocked: Boolean,
    exactRouteLoading: Boolean,
    unifiedDetail: org.michimusic.mobile.artist.UnifiedArtistDetailProjection?,
): List<org.michimusic.mobile.artist.ArtistProfileScope> = when {
    !reviewScopeValid || !scoped.ready -> emptyList()
    (authorizedScope is org.michimusic.core.models.LibraryScope.One || aggregateAllowed) &&
        exactMembershipTicketId != null && !exactRouteBlocked && !exactRouteLoading &&
        ticketPreview?.mergedCredits?.size?.let { it > 1 } == true &&
        ticketPreview.albumIds == albumIds.sorted() ->
        ticketPreview.let {
            org.michimusic.mobile.library.artistVariantPresentationScope(
                it, scoped, memberships = memberships, epoch = presentationEpoch,
            )
        }?.let { listOf(it) }.orEmpty()
    authorizedScope is org.michimusic.core.models.LibraryScope.One &&
        exactMembershipTicketId != null && !exactRouteBlocked && !exactRouteLoading &&
        albumIds.isNotEmpty() &&
        ticketPreview?.mergedCredits?.size == 1 &&
        ticketPreview.mergedCredits.firstOrNull() == artistCredit &&
        ticketPreview.verifiedMbid != null &&
        ticketPreview.albumIds == albumIds.sorted() -> {
        val readOnlyOwner = authorizedScope.libraryId
        if (readOnlyOwner.isNotBlank() && scoped.identityLibraryId == readOnlyOwner) {
            listOf(
                org.michimusic.mobile.artist.ArtistProfileScope(
                    libraryId = readOnlyOwner,
                    credit = artistCredit,
                    albumIds = albumIds,
                    expectedMbid = ticketPreview.verifiedMbid,
                ),
            )
        } else {
            emptyList()
        }
    }
    authorizedScope is org.michimusic.core.models.LibraryScope.All &&
        unifiedDetail == null &&
        (exactMembershipTicketId == null || (aggregateAllowed && ticketPreview?.verifiedMbid == null)) ->
        org.michimusic.mobile.library.planArtistContextDestinations(
            artistCredit, exactMembershipTicketId ?: "literal:$artistCredit",
            scoped, localAlbums, memberships, presentationEpoch,
        ).presentationScopes(artistCredit)
    libraryId != null && exactMembershipTicketId == null && unifiedDetail != null -> {
        val unifiedAlbumIds = localAlbums.map { it.album.id }.distinct().sorted()
        val anchorIds = if (unifiedAlbumIds.isNotEmpty()) unifiedAlbumIds else {
            org.michimusic.mobile.library.artistCompleteLiteralAlbums(scoped)[artistCredit].orEmpty()
                .map { it.album.id }.distinct().sorted()
        }
        if (anchorIds.isEmpty()) emptyList()
        else listOf(
            org.michimusic.mobile.artist.ArtistProfileScope(
                libraryId = libraryId,
                credit = artistCredit,
                albumIds = anchorIds,
                expectedMbid = unifiedDetail.externalMbid,
            ),
        )
    }
    libraryId != null && exactMembershipTicketId == null && albumIds.isNotEmpty() &&
        org.michimusic.mobile.library.artistCompleteLiteralAlbums(scoped)[artistCredit]?.let {
            org.michimusic.mobile.library.artistContextAlbumShape(it) ==
                org.michimusic.mobile.library.artistContextAlbumShape(localAlbums)
        } == true -> listOf(org.michimusic.mobile.artist.ArtistProfileScope(libraryId, artistCredit, albumIds))
    else -> emptyList()
}
