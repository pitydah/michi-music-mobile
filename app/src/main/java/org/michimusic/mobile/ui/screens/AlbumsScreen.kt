package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import org.michimusic.mobile.playback.resolvePlaybackPresentation
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.pluralStringResource
import org.michimusic.mobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.michimusic.core.models.Track
import org.michimusic.data.repository.FavoritesRepository
import org.michimusic.mobile.screens.AlbumsViewModel
import org.michimusic.mobile.screens.GenreLibraryViewModel
import org.michimusic.mobile.ui.components.AddToPlaylistDialog
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.AlbumMosaicGrid
import org.michimusic.mobile.ui.components.EqualizerWaveBars
import org.michimusic.mobile.ui.components.LibraryScopeStatus
import org.michimusic.mobile.ui.components.AeroCard
import org.michimusic.mobile.ui.components.TrackActionBottomSheet
import org.michimusic.mobile.ui.components.AeroPremiumBackdrop
import org.michimusic.mobile.ui.components.AeroActionButton
import org.michimusic.mobile.ui.components.AeroActionKind
import org.michimusic.mobile.ui.components.AeroEmptyEditorial
import org.michimusic.mobile.ui.components.AeroFilterChip
import org.michimusic.mobile.ui.components.AeroSegmentedChoice
import org.michimusic.mobile.ui.components.AeroSegmentRail
import org.michimusic.mobile.ui.components.AeroSegmentStack
import org.michimusic.mobile.ui.components.aeroSegmentStacking
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import org.michimusic.mobile.artist.ArtistMembershipOccurrence
import org.michimusic.mobile.artist.planArtistMemberships
import org.michimusic.mobile.ui.components.ArtistMosaicEntry
import org.michimusic.mobile.artist.artwork.ArtistArtworkPersistence
import org.michimusic.mobile.ui.components.ArtistMosaicGrid
import org.michimusic.mobile.ui.components.MichiCardDeck
import org.michimusic.mobile.library.authority
import org.michimusic.mobile.library.authorizedScope
import org.michimusic.mobile.library.rememberArtistScopedCollection
import org.michimusic.mobile.library.rememberArtistIdentityMemberships
import org.michimusic.mobile.library.rememberVerifiedArtistMbids
import org.michimusic.mobile.ui.components.coverStyleFor
import org.michimusic.mobile.ui.components.formatTimeMillis
import org.michimusic.mobile.ui.coverflow.MichiCoverFlowHost
import org.michimusic.mobile.ui.coverflow.coverFlowPositionLabel
import org.michimusic.mobile.ui.coverflow.coverFlowStageHeightDp
import org.michimusic.mobile.ui.theme.GlassBorderHigh
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.GlassFillHigh
import org.michimusic.mobile.ui.theme.GlassFillLow
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiShapes
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceContainer
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextMuted
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.player.AudioController

enum class LibraryTab(val displayName: String) {
    SONGS("Canciones"),
    ALBUMS("Álbumes"),
    ARTISTS("Artistas"),
    GENRES("Géneros"),
}

enum class LibraryFilter(val displayName: String) {
    ALL("Todo"),
    LOSSLESS("Lossless"),
    DOWNLOADED("Descargadas"),
}

@Composable
fun AlbumsScreen(
    onNavigateToPlaylists: () -> Unit = {},
    onNavigateToArtist: (String) -> Unit = {},
    sessionManager: org.michimusic.mobile.playback.PlaybackSessionManager = koinInject(),
    modifier: Modifier = Modifier,
    onNavigateToAlbum: (String) -> Unit = {},
    onNavigateToArtistEnrichment: (String) -> Unit = {},
    onNavigateToArtistExact: (String) -> Unit = {},
    onNavigateToArtistReview: (org.michimusic.mobile.artist.ArtistVariantReviewChoice) -> Unit = {},
) {
    val viewModel: AlbumsViewModel = koinViewModel()
    val genreLibraryViewModel: GenreLibraryViewModel = koinViewModel()
    val context = androidx.compose.ui.platform.LocalContext.current
    val allTracks by viewModel.allTracks.collectAsStateWithLifecycle()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val mediaState by viewModel.mediaState.collectAsStateWithLifecycle()
    org.michimusic.mobile.ui.components.MediaPermissionWatcher(mediaState) {
        viewModel.loadMedia(forceRefresh = true)
    }
    // A media provider insert, update or delete must reach the already-composed
    // library. Invalidate and reload instead of keeping the snapshot captured at
    // first composition; the ViewModel cancels the previous load by epoch.
    DisposableEffect(context, viewModel) {
        val observer = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper()),
        ) {
            override fun onChange(selfChange: Boolean, uri: android.net.Uri?) {
                viewModel.loadMedia(forceRefresh = true)
            }
        }
        context.contentResolver.registerContentObserver(
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            true,
            observer,
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(viewModel) {
        org.michimusic.mobile.ui.metadata.MetadataLibraryRefreshSignal.changes.collect {
            viewModel.applyMetadataChange(it)
        }
    }

    val audioController: AudioController = koinInject()
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()
    val playerState by audioController.state.collectAsStateWithLifecycle()
    val presentation = resolvePlaybackPresentation(sessionState, playerState)
    val currentTrack = presentation.currentTrack
    val isPlaying = presentation.isPlaying

    fun playQueueSafe(tracks: List<Track>, index: Int) {
        sessionManager.playQueue(tracks, index)
    }

    val libraryScopeStore: org.michimusic.mobile.library.LibraryScopeStore = koinInject()
    val musicLibraryRepo: org.michimusic.data.repository.MusicLibraryRepository = koinInject()
    val database: org.michimusic.data.cache.MichiDatabase = koinInject()
    val libraryScopeSnapshot by libraryScopeStore.snapshot.collectAsStateWithLifecycle()
    val activeScope = libraryScopeSnapshot.authorizedScope() ?: org.michimusic.core.models.LibraryScope.All
    // K48-R12-02 / R22-AUD-12: `activeScope` is a placeholder until the store verifies it,
    // and reading resolution/epoch from a single atomic snapshot prevents torn reads.
    val scopeResolution = libraryScopeSnapshot.resolution
    val authorizedScope = libraryScopeSnapshot.authorizedScope()
    val availableLibraries by musicLibraryRepo.observeLibraries().collectAsStateWithLifecycle(initialValue = emptyList())

    // S4: opening the library is the only activation. Receipts are bounded and
    // private; a missing or conflicting row stays pending instead of being forced.
    LaunchedEffect(authorizedScope) {
        val expectedScope = authorizedScope ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                org.michimusic.data.metadata.MetadataIndexReconciler(
                    context.applicationContext, database,
                ).reconcileAll(
                    ownerStillCurrent = {
                        libraryScopeStore.currentSnapshot().authorizedScope() == expectedScope
                    },
                    playbackDescriptorClosed = { currentTrack == null },
                )
            }
        }
    }

    var selectedTab by rememberSaveable { mutableStateOf(LibraryTab.SONGS) }
    var selectedFilter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var viewMode by rememberSaveable { mutableStateOf(LibraryViewMode.MOSAIC) }
    var artistCardsMode by rememberSaveable { mutableStateOf(false) }
    var selectedArtistCard by rememberSaveable(activeScope) { mutableStateOf<String?>(null) }
    // D32: a tap is a one-shot local-review intent, never an HTTP consent.
    var artistBulkOpenRequest by remember(activeScope) { mutableIntStateOf(0) }
    LaunchedEffect(selectedTab) {
        if (selectedTab != LibraryTab.ARTISTS) artistBulkOpenRequest = 0
    }
    // Keep genre exploration state while switching Biblioteca tabs, but reset it
    // when the owning library scope changes (never bleed another owner's state).
    val genreViewState = key(activeScope) { androidx.compose.runtime.saveable.rememberSaveableStateHolder() }
    // A library change must never inherit another scope's scroll index.
    val albumGridState = key(activeScope) { rememberLazyGridState() }
    val albumListState = key(activeScope) { rememberLazyListState() }
    var selectedAlbumId by rememberSaveable(activeScope) { mutableStateOf<String?>(null) }
    var selectedAlbumContinuityKey by rememberSaveable(activeScope) { mutableStateOf<String?>(null) }

    var albumToAddToPlaylist by remember { mutableStateOf<org.michimusic.data.repository.LocalMediaRepository.LocalAlbum?>(null) }
    var selectedTrackForMenu by remember { mutableStateOf<Track?>(null) }
    var trackToAddToPlaylist by remember { mutableStateOf<Track?>(null) }
    val rootAuthority: org.michimusic.mobile.library.MusicRootAuthority = koinInject()
    val favoritesRepo: FavoritesRepository = koinInject()
    val favoriteIds by favoritesRepo.observeFavoriteTrackIds().collectAsStateWithLifecycle(initialValue = emptySet())
    val coroutineScope = rememberCoroutineScope()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()

    // Only observe the full canonical library graph when Artistas is visible.
    // This also supports synced/registered artists when MediaStore is empty.
    var artistScopeRetry by remember { mutableIntStateOf(0) }
    val artistProjectionRoot by rootAuthority.reviewStamp.collectAsStateWithLifecycle()
    val artistProjectionRevision by rootAuthority.revision.collectAsStateWithLifecycle()
    val artistProjectionEpoch = libraryScopeSnapshot.selectionEpoch
    val scopedArtistCollection = if (
        authorizedScope != null && (
            selectedTab == LibraryTab.ARTISTS ||
                selectedTab == LibraryTab.ALBUMS ||
                selectedTab == LibraryTab.GENRES
            )
    ) {
        androidx.compose.runtime.key(authorizedScope, artistProjectionRoot, artistProjectionRevision,
            artistProjectionEpoch, artistScopeRetry) {
            rememberArtistScopedCollection(
                localAlbums = albums,
                scope = authorizedScope,
                libraries = availableLibraries,
                repository = musicLibraryRepo,
                retryKey = artistScopeRetry,
            )
        }
    } else null

    LaunchedEffect(Unit) {
        viewModel.loadMedia()
    }

    val scopedAlbums = scopedArtistCollection?.takeIf { it.ready }?.albums.orEmpty()
    val identityCounts = remember(scopedAlbums, activeScope) { albumNavigationIdentityCounts(scopedAlbums, activeScope) }
    // Ambiguous duplicate identities fail closed: a carousel selection must always
    // map back to exactly one album and must never persist an index as identity.
    val coverFlowPresentation = remember(scopedAlbums, activeScope) {
        albumCoverFlowPresentation(scopedAlbums, activeScope)
    }
    val albumByToken = coverFlowPresentation.albumById
    val coverFlowAlbums = coverFlowPresentation.albums
    LaunchedEffect(
        activeScope,
        selectedTab,
        coverFlowPresentation,
        isLoading,
        scopedArtistCollection?.ready,
        scopedArtistCollection?.errorMessage,
    ) {
        if (selectedTab != LibraryTab.ALBUMS) return@LaunchedEffect
        val selection = selectedAlbumId?.let { CoverFlowSelection(it, selectedAlbumContinuityKey) }
        val reconciled = reconcileCoverFlowSelection(
            selection = selection,
            presentation = coverFlowPresentation,
            refreshInProgress = isLoading ||
                (scopedArtistCollection?.ready != true && scopedArtistCollection?.errorMessage == null),
        )
        selectedAlbumId = reconciled?.id
        selectedAlbumContinuityKey = reconciled?.continuityKey
    }

    val filteredTracks = remember(allTracks, selectedFilter, downloadedTrackIds) {
        allTracks.filter { track ->
            when (selectedFilter) {
                LibraryFilter.ALL -> true
                LibraryFilter.LOSSLESS -> track.isLossless
                LibraryFilter.DOWNLOADED -> track.id in downloadedTrackIds
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SurfaceObsidian),
    ) {
        AeroPremiumBackdrop(accent = PrimaryPinkContainer)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // Header
            LibraryHeaderLayout(
                titleContent = { titleModifier ->
                    Column(modifier = titleModifier) {
                        Text(
                            text = "BIBLIOTECA",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryPink,
                            letterSpacing = 2.sp,
                        )
                        Text(
                            text = "Tu biblioteca",
                            style = MichiTypography.screenTitle.copy(fontSize = 22.sp, lineHeight = 27.sp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("library_title"),
                        )
                        if (scopedArtistCollection?.ready == true || (!isLoading && allTracks.isNotEmpty())) {
                            val displayTracks = if (scopedArtistCollection?.ready == true)
                                scopedArtistCollection.albums.sumOf { it.tracks.size } else allTracks.size
                            val displayAlbums = if (scopedArtistCollection?.ready == true)
                                scopedArtistCollection.albums.size else albums.size
                            Text(
                                text = pluralStringResource(R.plurals.track_count, displayTracks, displayTracks) +
                                    "  ·  " +
                                    pluralStringResource(R.plurals.album_count, displayAlbums, displayAlbums),
                                style = MichiTypography.microLabel,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 5.dp).testTag("library_real_count"),
                            )
                        }
                    }
                },
                actionsContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (selectedTab == LibraryTab.ALBUMS && scopedAlbums.isNotEmpty()) {
                            AlbumViewModeToggle(
                                viewMode = viewMode,
                                onViewModeChange = { viewMode = it },
                            )
                        } else if (selectedTab == LibraryTab.ARTISTS && scopedAlbums.isNotEmpty()) {
                            // D32: left of the ArtistViewModeToggle; 48 dp touch target,
                            // no Room read, network or session merely from composition.
                            IconButton(
                                onClick = { artistBulkOpenRequest += 1 },
                                modifier = Modifier.size(48.dp).testTag("library_artist_bulk_enrichment"),
                            ) {
                                Icon(Icons.Filled.LibraryMusic,
                                    contentDescription = "Enriquecimiento general de artistas",
                                    tint = TertiaryCyan)
                            }
                            ArtistViewModeToggle(
                                cardsMode = artistCardsMode,
                                onCardsModeChange = { artistCardsMode = it },
                            )
                        }

                        // Playlist creation belongs to the Playlists destination.
                        // The library header keeps only browsing controls.
                    }
                },
            )

            // Library Scope Selector (Todas / Este teléfono / etc.)
            if (shouldShowLibraryScopeSelector(availableLibraries.size, activeScope is org.michimusic.core.models.LibraryScope.All)) LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Option "Todas"
                val isAllSelected = activeScope is org.michimusic.core.models.LibraryScope.All
                item {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isAllSelected) PrimaryPinkContainer.copy(alpha = 0.11f) else GlassFillLow)
                            .border(0.65.dp, if (isAllSelected) PrimaryPinkContainer.copy(alpha = 0.4f) else GlassBorderLow, RoundedCornerShape(8.dp))
                            .selectable(selected = isAllSelected, role = Role.Tab) {
                                libraryScopeStore.setScope(org.michimusic.core.models.LibraryScope.All)
                            }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("library_scope_all"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Todas",
                            color = if (isAllSelected) PureWhite else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (isAllSelected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }

                // Existing libraries in repository
                items(availableLibraries) { lib ->
                    val isSelected = (activeScope as? org.michimusic.core.models.LibraryScope.One)?.libraryId == lib.id
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) PrimaryPinkContainer.copy(alpha = 0.11f) else GlassFillLow)
                            .border(0.65.dp, if (isSelected) PrimaryPinkContainer.copy(alpha = 0.4f) else GlassBorderLow, RoundedCornerShape(8.dp))
                            .selectable(selected = isSelected, role = Role.Tab) {
                                libraryScopeStore.setScope(org.michimusic.core.models.LibraryScope.One(lib.id))
                            }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("library_scope_${lib.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = lib.name,
                            color = if (isSelected) PureWhite else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }

            // K48-R02: a failed restore or an unsaved selection is visible even when the
            // selector itself is hidden, and its retry re-runs that exact operation.
            LibraryScopeStatus(store = libraryScopeStore)

            // M60: content type is the dominant library navigation level.
            // Collection scope above is omitted if there is no scope choice.
            val libraryConfiguration = androidx.compose.ui.platform.LocalConfiguration.current
            if (aeroSegmentStacking(
                    libraryConfiguration.screenWidthDp.toFloat(),
                    libraryConfiguration.fontScale,
                )
            ) {
                AeroSegmentStack(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 3.dp),
                    compact = true,
                ) {
                    // Four content categories form two rows on narrow screens and
                    // large font scales. A four-item vertical stack hides the library.
                    LibraryTab.values().toList().chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            pair.forEach { tab ->
                                AeroSegmentedChoice(
                                    label = tab.displayName,
                                    selected = selectedTab == tab,
                                    onClick = { selectedTab = tab },
                                    modifier = Modifier.weight(1f),
                                    compact = true,
                                    librarySection = true,
                                    testTag = "library_tab_${tab.name.lowercase()}",
                                )
                            }
                        }
                    }
                }
            } else {
                AeroSegmentRail(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 3.dp),
                    compact = true,
                ) {
                    LibraryTab.values().forEach { tab ->
                        AeroSegmentedChoice(
                            label = tab.displayName,
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            modifier = Modifier.weight(1f),
                            compact = true,
                            librarySection = true,
                            testTag = "library_tab_${tab.name.lowercase()}",
                        )
                    }
                }
            }

            if (selectedTab == LibraryTab.SONGS) {
                LazyRow(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 3.dp)
                        .testTag("library_filter_row"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(LibraryFilter.values()) { filter ->
                        AeroFilterChip(
                            label = filter.displayName,
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            testTag = "library_filter_${filter.name.lowercase()}",
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Main Content Area
            if (selectedTab == LibraryTab.SONGS && isLoading && allTracks.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(36.dp),
                        color = PrimaryPink,
                        strokeWidth = 3.dp,
                    )
                }
            } else if (selectedTab == LibraryTab.SONGS &&
                (mediaState == org.michimusic.mobile.screens.MediaLibraryState.PERMISSION_DENIED ||
                    mediaState == org.michimusic.mobile.screens.MediaLibraryState.QUERY_ERROR)
            ) {
                // Media truth in the library tab: the permission/query panel replaces the
                // editorial empty state, which is only valid after a successful query.
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    org.michimusic.mobile.ui.components.MediaTruthPanel(
                        state = mediaState,
                        onPermissionAvailable = { viewModel.loadMedia(forceRefresh = true) },
                        onRetry = { viewModel.loadMedia(forceRefresh = true) },
                    )
                }
            } else if (selectedTab == LibraryTab.SONGS && allTracks.isEmpty()) {
                // M55: one editorial empty state, with a real rescan action and no fake data.
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AeroEmptyEditorial(
                        eyebrow = "TU COLECCIÓN",
                        title = "Sin música disponible",
                        description = "Comprueba los permisos multimedia y las fuentes de tu biblioteca."
                            + " También puedes volver a buscar archivos de audio.",
                        icon = Icons.Filled.LibraryMusic,
                    ) {
                        AeroActionButton(
                            label = "Volver a escanear",
                            onClick = { viewModel.loadMedia() },
                            icon = Icons.Filled.Refresh,
                            kind = AeroActionKind.Primary,
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "library_rescan_button",
                        )
                    }
                }
            } else {
                when (selectedTab) {
                    LibraryTab.SONGS -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().testTag("library_songs_list"),
                            contentPadding = PaddingValues(start = 20.dp, end = 12.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (filteredTracks.isEmpty()) {
                                item(key = "library_filter_empty") {
                                    AeroEmptyEditorial(
                                        eyebrow = "FILTRO ACTIVO",
                                        title = "No hay coincidencias",
                                        description = "No encontramos pistas con este filtro en tu biblioteca.",
                                        icon = Icons.Filled.LibraryMusic,
                                    ) {
                                        AeroActionButton(
                                            label = "Mostrar todas",
                                            onClick = { selectedFilter = LibraryFilter.ALL },
                                            kind = AeroActionKind.Secondary,
                                            modifier = Modifier.fillMaxWidth(),
                                            testTag = "library_clear_filter",
                                        )
                                    }
                                }
                            }
                            items(filteredTracks, key = { it.id }) { track ->
                                val isCurrent = currentTrack?.id == track.id
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MichiShapes.sm)
                                        .background(if (isCurrent) TertiaryCyan.copy(alpha = 0.075f) else androidx.compose.ui.graphics.Color.Transparent)
                                        .clickable(role = Role.Button) {
                                            // The list can change under an open row; a -1 coerced to 0
                                            // would play the first track instead of the tapped one.
                                            indexOfTrackOrNull(filteredTracks, track.id)?.let { idx ->
                                                playQueueSafe(filteredTracks, idx)
                                            }
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        AlbumArtView(
                                            coverStyle = coverStyleFor(track.coverId.ifEmpty { track.title }),
                                            imageModel = track.coverId,
                                            fallbackMediaUri = track.filepath,
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(8.dp)),
                                        )

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = track.title,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isCurrent) TertiaryCyan else PureWhite,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "${track.artist} • ${track.album}",
                                                fontSize = 12.sp,
                                                color = TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }

                                        if (isCurrent && isPlaying) {
                                            EqualizerWaveBars(isPlaying = true, barCount = 3, color = TertiaryCyan)
                                        } else {
                                            Text(
                                                text = formatTimeMillis(track.duration),
                                                fontSize = 11.sp,
                                                color = TextMuted,
                                            )
                                        }

                                        MichiIconAction(
                                            icon = Icons.Default.MoreVert,
                                            contentDescription = "Opciones para ${track.title}",
                                            onClick = { selectedTrackForMenu = track },
                                            tint = TextSecondary,
                                            iconSize = 20.dp,
                                            minTargetSize = MichiSpacing.minTouchTarget,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    LibraryTab.ALBUMS -> {
                        if (scopedArtistCollection?.errorMessage != null) {
                            Column(Modifier.fillMaxSize().padding(20.dp)) {
                                Text(scopedArtistCollection?.errorMessage.orEmpty(), color = TextSecondary)
                                AeroActionButton("Reintentar biblioteca", onClick = { artistScopeRetry++ })
                            }
                        } else if (scopedArtistCollection?.ready != true) {
                            Box(Modifier.fillMaxSize().testTag("album_scope_loading"),
                                contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = PrimaryPink)
                            }
                        } else if (scopedAlbums.isEmpty() &&
                            (mediaState == org.michimusic.mobile.screens.MediaLibraryState.PERMISSION_DENIED ||
                                mediaState == org.michimusic.mobile.screens.MediaLibraryState.QUERY_ERROR)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                org.michimusic.mobile.ui.components.MediaTruthPanel(
                                    state = mediaState,
                                    onPermissionAvailable = { artistScopeRetry++; viewModel.loadMedia(forceRefresh = true) },
                                    onRetry = { artistScopeRetry++; viewModel.loadMedia(forceRefresh = true) },
                                )
                            }
                        } else if (scopedAlbums.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                AeroEmptyEditorial(
                                    eyebrow = "TU COLECCIÓN",
                                    title = "No hay álbumes disponibles",
                                    description = "No hay álbumes en la biblioteca seleccionada. Comprueba el origen o cambia de biblioteca.",
                                    icon = Icons.Filled.LibraryMusic,
                                ) {
                                    AeroActionButton(
                                        label = "Reintentar biblioteca",
                                        onClick = {
                                            artistScopeRetry++
                                            viewModel.loadMedia(forceRefresh = true)
                                        },
                                        kind = AeroActionKind.Primary,
                                        modifier = Modifier.fillMaxWidth(),
                                        testTag = "album_scope_empty_retry",
                                    )
                                }
                            }
                        } else {
                            AlbumPresentationContent(
                                viewMode = viewMode,
                                mosaicContent = {
                                    AlbumMosaicGrid(
                                        albums = scopedAlbums,
                                        scope = activeScope,
                                        onOpenAlbum = onNavigateToAlbum,
                                        modifier = Modifier.fillMaxSize(),
                                        state = albumGridState,
                                    )
                                },
                                cardsContent = {
                                    if (coverFlowAlbums.isEmpty()) {
                                        Box(
                                            modifier = Modifier.fillMaxSize().padding(20.dp)
                                                .testTag("album_cards_identity_empty"),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                "No hay álbumes con identidad única para esta vista.",
                                                color = TextSecondary,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                            )
                                        }
                                    } else Column(
                                        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        key(activeScope) {
                                            org.michimusic.mobile.ui.components.MichiVinylCrate(
                                                items = coverFlowAlbums,
                                                itemKey = { it.id },
                                                itemLabel = { it.title },
                                                selectedKey = selectedAlbumId,
                                                onSelect = { id ->
                                                    val selection = coverFlowSelection(id, coverFlowPresentation)
                                                    selectedAlbumId = selection?.id
                                                    selectedAlbumContinuityKey = selection?.continuityKey
                                                },
                                                onOpenSelected = { card -> onNavigateToAlbum(card.id) },
                                                modifier = Modifier.fillMaxWidth().weight(1f)
                                                    .testTag("album_cards_deck"),
                                            ) { card ->
                                                AlbumArtView(
                                                    coverStyle = coverStyleFor(card.coverUri.ifBlank { card.title }),
                                                    imageModel = card.coverUri,
                                                    fallbackMediaUri = card.sourceAudioUri,
                                                    modifier = Modifier.fillMaxSize(),
                                                    cornerRadius = 12.dp,
                                                )
                                            }
                                        }
                                        val currentAlbum = selectedAlbumId?.let(albumByToken::get)
                                        if (currentAlbum == null) {
                                            Text(
                                                "Selecciona una tarjeta válida para ver las acciones del álbum.",
                                                color = TextSecondary,
                                                modifier = Modifier.padding(horizontal = 20.dp),
                                            )
                                        } else {
                                            val playableAlbumTracks = remember(
                                                currentAlbum.tracks,
                                                scopedArtistCollection.playableTrackIds,
                                            ) {
                                                canonicalPlayableAlbumTracks(
                                                    currentAlbum.tracks,
                                                    scopedArtistCollection.playableTrackIds,
                                                )
                                            }
                                            Column(
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                                                    .testTag("album_vinyl_editorial"),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Text(
                                                    currentAlbum.album.title,
                                                    style = MichiTypography.sectionTitle,
                                                    color = PureWhite,
                                                    maxLines = if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) 3 else 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                )
                                                Text(
                                                    listOfNotNull(
                                                        currentAlbum.album.artist,
                                                        currentAlbum.album.year.takeIf { it > 0 }?.toString(),
                                                        "${currentAlbum.tracks.size} pistas",
                                                    ).joinToString(" · "),
                                                    style = MichiTypography.metadata,
                                                    color = TextSecondary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                )
                                            }
                                            CoverFlowAlbumActions(
                                                albumTitle = currentAlbum.album.title,
                                                hasPlayableTracks = playableAlbumTracks.isNotEmpty(),
                                                onPlay = {
                                                    if (playableAlbumTracks.isNotEmpty()) {
                                                        playQueueSafe(playableAlbumTracks, 0)
                                                    }
                                                },
                                                onShuffle = {
                                                    if (playableAlbumTracks.isNotEmpty()) {
                                                        playQueueSafe(playableAlbumTracks.shuffled(), 0)
                                                    }
                                                },
                                                onAddToPlaylist = { albumToAddToPlaylist = currentAlbum },
                                            )
                                        }
                                        Spacer(Modifier.height(12.dp))
                                    }
                                },
                                coverFlowContent = {
                            if (coverFlowAlbums.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxSize().padding(20.dp)
                                        .testTag("coverflow_identity_empty"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "CoverFlow no puede mostrar álbumes con identidad ambigua.",
                                        color = TextSecondary,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                }
                            } else {
                                val currentAlbum = selectedAlbumId?.let(albumByToken::get)
                                val currentPresentation = remember(currentAlbum?.tracks) {
                                    currentAlbum?.let { albumTrackPresentation(it.tracks) }
                                }
                                val playableAlbumTracks = remember(
                                    currentAlbum?.tracks, scopedArtistCollection.playableTrackIds,
                                ) {
                                    currentAlbum?.let {
                                        canonicalPlayableAlbumTracks(
                                            it.tracks, scopedArtistCollection.playableTrackIds,
                                        )
                                    } ?: emptyList()
                                }
                                val coverFlowScrollState = rememberLazyListState()
                                LaunchedEffect(selectedAlbumId, activeScope) {
                                    coverFlowScrollState.scrollToItem(0)
                                }
                                LazyColumn(
                                    state = coverFlowScrollState,
                                    modifier = Modifier.fillMaxSize().testTag("coverflow_page_scroll"),
                                    contentPadding = PaddingValues(bottom = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    item(key = "coverflow_stage") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(
                                        coverFlowStageHeightDp(
                                            androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat(),
                                        ).dp,
                                    ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MichiCoverFlowHost(
                                        albums = coverFlowAlbums,
                                        selectedAlbumId = selectedAlbumId,
                                        onAlbumSelected = { id ->
                                            val selection = coverFlowSelection(id, coverFlowPresentation)
                                            selectedAlbumId = selection?.id
                                            selectedAlbumContinuityKey = selection?.continuityKey
                                        },
                                        onAlbumClick = { index ->
                                            val selected = coverFlowAlbums.getOrNull(index)
                                            if (selected != null && identityCounts[selected.id] == 1) {
                                                onNavigateToAlbum(selected.id)
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                    }
                                    item(key = "coverflow_album_details") {
                                Spacer(Modifier.height(8.dp))
                                if (currentAlbum == null) {
                                    Text(
                                        "Selecciona una portada válida para ver las acciones del álbum.",
                                        color = TextSecondary,
                                        modifier = Modifier.padding(horizontal = 20.dp),
                                    )
                                } else {
                                    val currentIdentity = albumNavigationIdentity(currentAlbum, activeScope)
                                    val positionLabel = coverFlowPositionLabel(
                                        coverFlowAlbums.indexOfFirst { it.id == currentIdentity },
                                        coverFlowAlbums.size,
                                    )
                                    Text(
                                        text = if (positionLabel != null) "$positionLabel · Toca la portada para abrir"
                                        else "Toca la portada para abrir",
                                        style = MichiTypography.microLabel,
                                        color = TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp)
                                            .testTag("coverflow_position_hint"),
                                    )
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            currentAlbum.album.title,
                                            style = MichiTypography.sectionTitle.copy(fontSize = 18.sp),
                                            fontWeight = FontWeight.Bold,
                                            color = PureWhite,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        )
                                        Text(
                                            listOfNotNull(
                                                currentAlbum.album.artist,
                                                currentAlbum.album.year.takeIf { it > 0 }?.toString(),
                                                pluralStringResource(
                                                    R.plurals.track_count,
                                                    currentAlbum.tracks.size,
                                                    currentAlbum.tracks.size,
                                                ),
                                            ).joinToString(" · "),
                                            style = MichiTypography.metadata,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        )
                                        CoverFlowAlbumActions(
                                            albumTitle = currentAlbum.album.title,
                                            hasPlayableTracks = playableAlbumTracks.isNotEmpty(),
                                            onPlay = {
                                                if (playableAlbumTracks.isNotEmpty()) playQueueSafe(playableAlbumTracks, 0)
                                            },
                                            onShuffle = {
                                                if (playableAlbumTracks.isNotEmpty()) {
                                                    playQueueSafe(playableAlbumTracks.shuffled(), 0)
                                                }
                                            },
                                            onAddToPlaylist = { albumToAddToPlaylist = currentAlbum },
                                        )
                                    }

                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "PISTAS · ${currentAlbum.tracks.size}",
                                        style = MichiTypography.microLabel,
                                        color = TextSecondary,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                                    )
                                }
                                    }
                                    if (currentPresentation != null) {
                                        itemsIndexed(
                                            currentPresentation.tracks,
                                            key = { _, presented -> presented.track.id },
                                        ) { index, presented ->
                                            val track = presented.track
                                            val available = track.id in scopedArtistCollection.playableTrackIds
                                            val isCurrentPlaying = presentation.currentTrack?.id == track.id
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                val disc = presented.position?.discNumber
                                                val previousDisc = currentPresentation.tracks
                                                    .getOrNull(index - 1)?.position?.discNumber
                                                if (currentPresentation.showDiscHeaders && disc != null && disc != previousDisc) {
                                                    Text(
                                                        "Disco $disc",
                                                        color = TextSecondary,
                                                        style = MichiTypography.microLabel,
                                                        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                                                    )
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                                                        .clip(MichiShapes.sm)
                                                        .heightIn(min = 52.dp).background(GlassFillLow, MichiShapes.sm)
                                                        .clickable(enabled = available) {
                                                            val exact = playableAlbumTracks.indexOfFirst { it.id == track.id }
                                                            if (exact >= 0) playQueueSafe(playableAlbumTracks, exact)
                                                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    if (isCurrentPlaying) {
                                                        Box(Modifier.width(36.dp), contentAlignment = Alignment.CenterStart) {
                                                            EqualizerWaveBars(
                                                                isPlaying = isPlaying,
                                                                modifier = Modifier.size(16.dp),
                                                                color = PrimaryPinkContainer,
                                                            )
                                                        }
                                                    } else {
                                                        Text(
                                                            presented.position?.trackNumber?.toString() ?: "—",
                                                            style = MichiTypography.metadata,
                                                            color = TextMuted,
                                                            modifier = Modifier.width(36.dp),
                                                        )
                                                    }
                                                    Column(Modifier.weight(1f)) {
                                                        Text(
                                                            track.title,
                                                            style = MichiTypography.trackTitle,
                                                            color = if (isCurrentPlaying) PrimaryPinkContainer else PureWhite,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Text(
                                                            listOf(track.artist, formatTimeMillis(track.duration))
                                                                .filter { it.isNotBlank() }.joinToString(" · "),
                                                            style = MichiTypography.microLabel,
                                                            color = TextSecondary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                    if (!available) {
                                                        Text("No disponible", style = MichiTypography.microLabel, color = TextMuted)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                                },
                                listContent = {
                            LazyColumn(
                                state = albumListState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                itemsIndexed(scopedAlbums, key = { index, group -> "${albumNavigationIdentity(group, activeScope)}#$index" }) { _, localAlbum ->
                                    val identity = albumNavigationIdentity(localAlbum, activeScope)
                                    val uniqueAlbum = identityCounts[identity] == 1
                                    val playableTracks = canonicalPlayableAlbumTracks(
                                        localAlbum.tracks,
                                        scopedArtistCollection.playableTrackIds,
                                    )
                                    // Dense scrolling album rows use the canonical Plain finish.
                                    AeroCard(
                                        modifier = Modifier.fillMaxWidth(),
                                        // Tocar la fila abre la ficha; reproducir es acción separada.
                                        onClick = if (uniqueAlbum) ({ onNavigateToAlbum(identity) }) else null,
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            org.michimusic.mobile.ui.components.AeroArtworkMat(
                                                modifier = Modifier.size(58.dp),
                                                cornerRadius = 10.dp,
                                                inset = 3.dp,
                                            ) {
                                                AlbumArtView(
                                                    coverStyle = coverStyleFor(localAlbum.album.coverId ?: localAlbum.album.title),
                                                    imageModel = localAlbum.album.coverId,
                                                    fallbackMediaUri = localAlbum.tracks.firstOrNull()?.filepath,
                                                    modifier = Modifier.fillMaxSize(),
                                                    cornerRadius = 10.dp,
                                                    borderWidth = 0.dp,
                                                )
                                            }

                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = localAlbum.album.title,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = PureWhite,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = listOfNotNull(
                                                        localAlbum.album.artist,
                                                        localAlbum.album.year.takeIf { it > 0 }?.toString(),
                                                        pluralStringResource(R.plurals.track_count, localAlbum.tracks.size, localAlbum.tracks.size),
                                                    ).joinToString(" · "),
                                                    fontSize = 12.sp,
                                                    color = TextSecondary,
                                                )
                                                if (!uniqueAlbum) {
                                                    Text("Identidad de álbum duplicada", color = TextMuted, fontSize = 11.sp)
                                                }
                                            }

                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                MichiIconAction(
                                                    icon = Icons.Default.Add,
                                                     contentDescription = "Añadir ${localAlbum.album.title} a playlist",
                                                     onClick = { albumToAddToPlaylist = localAlbum },
                                                     enabled = playableTracks.isNotEmpty(),
                                                     tint = TextSecondary,
                                                    iconSize = 20.dp,
                                                    minTargetSize = MichiSpacing.minTouchTarget,
                                                )
                                                MichiIconAction(
                                                    icon = Icons.Default.PlayArrow,
                                                    contentDescription = "Reproducir ${localAlbum.album.title}",
                                                    onClick = {
                                                        if (playableTracks.isNotEmpty()) playQueueSafe(playableTracks, 0)
                                                    },
                                                    enabled = playableTracks.isNotEmpty(),
                                                    tint = PureWhite,
                                                    iconSize = 24.dp,
                                                    minTargetSize = MichiSpacing.minTouchTarget,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                                },
                            )
                        }
                    }

                    LibraryTab.ARTISTS -> {
                        // Membership, albums and profile identity share a SINGLE scope source.
                        // The new scope starts empty instead of flashing old library artists.
                        val scoped = scopedArtistCollection
                        if (scoped?.errorMessage != null) {
                            Column(Modifier.fillMaxSize().padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(scoped.errorMessage, color = TextSecondary)
                                AeroActionButton("Reintentar biblioteca", onClick = { artistScopeRetry++ },
                                    testTag = "artist_scope_retry")
                            }
                        } else if (scoped == null || !scoped.ready) {
                            Box(Modifier.fillMaxSize().testTag("artist_scope_loading"),
                                contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = TertiaryCyan)
                            }
                        } else {
                            val multiMemberships = rememberArtistIdentityMemberships(
                                aggregate = scoped,
                                localAlbums = albums,
                                libraries = availableLibraries,
                                repository = musicLibraryRepo,
                                rootAuthority = rootAuthority,
                                scopeStore = libraryScopeStore,
                                retryKey = artistScopeRetry,
                            )
                            // K48-R01: presentation is built from real memberships. Every
                            // album and every distinct track identity is conserved; grouping
                            // by literal credit can never drop a later album that repeats a
                            // credit (three A-ha albums stay three albums, thirty tracks).
                            // Identity resolution stays separate: a merge needs corroborated
                            // MusicBrainz evidence, which this screen never invents.
                            val occurrences = remember(scoped.albums, scoped.identityLibraryId) {
                                scoped.albums.flatMap { album ->
                                    val albumCredit = album.album.artist
                                    if (album.tracks.isEmpty()) {
                                        listOf(
                                            ArtistMembershipOccurrence(
                                                libraryId = scoped.identityLibraryId,
                                                albumId = album.album.id,
                                                literalCredit = albumCredit,
                                                trackIdentity = "${album.album.id}#album",
                                            ),
                                        )
                                    } else {
                                        album.tracks.map { track ->
                                            ArtistMembershipOccurrence(
                                                libraryId = scoped.identityLibraryId,
                                                albumId = album.album.id,
                                                literalCredit = track.artist.ifBlank { albumCredit },
                                                trackIdentity = "${track.sourceId}\u0000${track.id}\u0000${track.filepath}",
                                            )
                                        }
                                    }
                                }
                            }
                            // K48-R12-03: identities come from this device, scoped to this
                            // library, and only where two credits look alike. No provider is
                            // consulted to open the grid.
                            val identityStore = remember(context) {
                                ArtistEnrichmentPersistence.from(context)
                            }
                            // D48: only explicit local revalidations in the current UI
                            // session can resolve missing catalogue hashes. No audio scan.
                            val proofRoot by rootAuthority.reviewStamp.collectAsStateWithLifecycle()
                            val proofRevision by rootAuthority.revision.collectAsStateWithLifecycle()
                            var artistSessionProofs by remember(activeScope, proofRoot, proofRevision) {
                                mutableStateOf<Map<org.michimusic.mobile.library.ArtistExactOccurrenceKey,
                                    org.michimusic.mobile.library.ArtistTrackSessionProof>>(emptyMap())
                            }
                            val exactCollectionLibrary = scoped.identityLibraryId?.takeIf { id ->
                                (activeScope as? org.michimusic.core.models.LibraryScope.One)?.libraryId == id ||
                                    (activeScope is org.michimusic.core.models.LibraryScope.All &&
                                        multiMemberships.uniqueCollectionLibraryId(
                                            org.michimusic.mobile.library.artistContextEpoch(rootAuthority, libraryScopeStore)) == id)
                            }
                            // D36: bounded, durable exact album/track evidence read through its repository.
                            // Unlike legacy by-name lookup, distinct Alex MBIDs survive grouping.
                            val verifiedIdentities = org.michimusic.mobile.library.rememberArtistExactOccurrenceIdentities(
                                libraryId = scoped.identityLibraryId,
                                albums = scoped.albums,
                                rootAuthority = rootAuthority,
                                exactOneLibrary = exactCollectionLibrary != null,
                                retryKey = artistScopeRetry,
                                sessionProofs = artistSessionProofs.values.toList(),
                            )
                            if (!verifiedIdentities.ready) {
                                Box(
                                    Modifier.fillMaxWidth().testTag("artist_identity_loading"),
                                    contentAlignment = Alignment.Center,
                                ) { CircularProgressIndicator(color = TertiaryCyan) }
                            }
                            val verifiedRows = remember(occurrences, verifiedIdentities.result) {
                                verifiedIdentities.applyTo(occurrences)
                            }
                            val presentation = remember(verifiedRows) {
                                planArtistMemberships(verifiedRows)
                            }
                            val presentationEpoch = org.michimusic.mobile.library.ArtistContextEpoch(
                                proofRoot.sourceId, proofRoot.epoch, proofRevision, artistProjectionEpoch)
                            val completeLiteralAlbums = remember(scoped) {
                                org.michimusic.mobile.library.artistCompleteLiteralAlbums(scoped)
                            }
                            val aggregateProfileScopes = remember(scoped, multiMemberships, presentationEpoch, completeLiteralAlbums) {
                                org.michimusic.mobile.library.artistAggregatePresentationScopes(scoped, multiMemberships,
                                    presentationEpoch, completeLiteralAlbums)
                            }
                            val unifiedIdentityDao = remember(context) {
                                runCatching {
                                    org.michimusic.mobile.artist.ArtistEnrichmentPersistence.database(context).artistIdentityDao()
                                }.getOrNull()
                            }
                            val unifiedGroups by remember(unifiedIdentityDao, scoped.identityLibraryId) {
                                val libId = scoped.identityLibraryId
                                if (unifiedIdentityDao != null && !libId.isNullOrBlank()) {
                                    unifiedIdentityDao.observeGroups(libId)
                                } else {
                                    kotlinx.coroutines.flow.flowOf(emptyList())
                                }
                            }.collectAsStateWithLifecycle(initialValue = emptyList())
                            val unifiedAliases by remember(unifiedIdentityDao, scoped.identityLibraryId) {
                                val libId = scoped.identityLibraryId
                                if (unifiedIdentityDao != null && !libId.isNullOrBlank()) {
                                    unifiedIdentityDao.observeAliases(libId)
                                } else {
                                    kotlinx.coroutines.flow.flowOf(emptyList())
                                }
                            }.collectAsStateWithLifecycle(initialValue = emptyList())
                            val unifiedAlbumBindings by remember(unifiedIdentityDao, scoped.identityLibraryId) {
                                val libId = scoped.identityLibraryId
                                if (unifiedIdentityDao != null && !libId.isNullOrBlank()) {
                                    unifiedIdentityDao.observeAlbumBindings(libId)
                                } else {
                                    kotlinx.coroutines.flow.flowOf(emptyList())
                                }
                            }.collectAsStateWithLifecycle(initialValue = emptyList())
                            val artistEntries = remember(presentation, aggregateProfileScopes, completeLiteralAlbums,
                                verifiedIdentities.ready, verifiedIdentities.error, activeScope, scoped, verifiedRows,
                                exactCollectionLibrary, multiMemberships, presentationEpoch, unifiedGroups, unifiedAliases,
                                unifiedAlbumBindings) {
                                val baseEntries = presentation.entries.map { entry ->
                                    val groups = completeLiteralAlbums[entry.credit].orEmpty()
                                    val wholeLiteral = entry.mergedCredits == listOf(entry.credit) && !entry.identityPartitioned &&
                                        groups.isNotEmpty() && groups.map { it.album.id }.toSet() == entry.albumIds.toSet() &&
                                        groups.sumOf { it.tracks.size } == entry.trackCount
                                    val variantScope = if (exactCollectionLibrary != null && verifiedIdentities.ready && !verifiedIdentities.error &&
                                        !entry.identityPartitioned && entry.mergedCredits.size > 1) {
                                        (org.michimusic.mobile.artist.ArtistExactMembershipProjection.prepare(
                                            entry, verifiedRows, exactCollectionLibrary) as?
                                            org.michimusic.mobile.artist.ArtistExactMembershipResult.Ready)?.snapshot?.let {
                                            org.michimusic.mobile.library.artistVariantPresentationScope(it, scoped, completeLiteralAlbums,
                                                multiMemberships, presentationEpoch)
                                        }
                                    } else null
                                    ArtistMosaicEntry(
                                        credit = entry.credit,
                                        albumIds = entry.albumIds,
                                        albumCount = entry.albumIds.size,
                                        trackCount = entry.trackCount,
                                        entryKey = entry.presentationKey ?: entry.credit,
                                        identityMbid = if (entry.identityPartitioned) entry.mbid else null,
                                        suppressArtwork = (!wholeLiteral && variantScope == null) ||
                                            (activeScope is org.michimusic.core.models.LibraryScope.One &&
                                                (!verifiedIdentities.ready || verifiedIdentities.error)),
                                        profileScopes = variantScope?.let { listOf(it) }
                                            ?: if (wholeLiteral) aggregateProfileScopes[entry.credit].orEmpty() else emptyList(),
                                    )
                                }
                                if (unifiedGroups.isEmpty() || (unifiedAliases.isEmpty() && unifiedAlbumBindings.isEmpty())) {
                                    baseEntries
                                } else {
                                    // DeepSeek #15: reuse ArtistIdentityProjectionMap for ambiguity fail-closed merging.
                                    val unifiedProj = org.michimusic.mobile.artist.ArtistIdentityProjectionMap.from(
                                        groups = unifiedGroups,
                                        aliases = unifiedAliases,
                                        ownerLibraryId = scoped.identityLibraryId,
                                        albumBindings = unifiedAlbumBindings,
                                    )
                                    val merged = mutableListOf<ArtistMosaicEntry>()
                                    val bucketByIdentity = linkedMapOf<String, MutableList<ArtistMosaicEntry>>()
                                    baseEntries.forEach { item ->
                                        val literalKey = item.credit.trim()
                                        val albumMatchedIds = item.albumIds
                                            .mapNotNull { unifiedProj.albumCreditToIdentityId[it to literalKey] }
                                            .distinct()
                                        val group = when {
                                            albumMatchedIds.size == 1 -> unifiedProj.groupsById[albumMatchedIds.single()]
                                            albumMatchedIds.size > 1 -> null // homonyms on separate albums stay split
                                            literalKey in unifiedProj.ambiguousCreditKeys -> null // fail closed
                                            else -> unifiedProj.resolveGroup(literalKey)
                                        }
                                        val id = group?.identityId
                                        // Group both local-only AND externally accredited identities matching MBID (R5.1).
                                        if (group != null &&
                                            (item.identityMbid == null || item.identityMbid == group.externalMbid)
                                        ) {
                                            bucketByIdentity.getOrPut(id!!) { mutableListOf() }.add(item)
                                        } else {
                                            merged.add(item)
                                        }
                                    }
                                    bucketByIdentity.forEach { (id, items) ->
                                        val group = unifiedProj.groupsById.getValue(id)
                                        val allAlbumIds = items.flatMap { it.albumIds }.distinct().sorted()
                                        val libId = scoped.identityLibraryId
                                        val mergedScopes = if (libId != null && allAlbumIds.isNotEmpty() && group.externalMbid != null) {
                                            listOf(
                                                org.michimusic.mobile.artist.ArtistProfileScope(
                                                    libraryId = libId,
                                                    // Audit #9: use real persisted literal credit key, never display preferredName!
                                                    credit = items.first().credit,
                                                    albumIds = allAlbumIds,
                                                    expectedMbid = group.externalMbid,
                                                ),
                                            )
                                        } else {
                                            items.flatMap { it.profileScopes }.distinct()
                                        }
                                        merged.add(
                                            items.first().copy(
                                                credit = group.preferredName,
                                                albumIds = allAlbumIds,
                                                albumCount = allAlbumIds.size,
                                                trackCount = items.sumOf { it.trackCount },
                                                entryKey = "unified:$id",
                                                identityMbid = group.externalMbid,
                                                suppressArtwork = if (group.externalMbid != null) false else items.all { it.suppressArtwork },
                                                profileScopes = mergedScopes,
                                            ),
                                        )
                                    }
                                    merged
                                }
                            }
                            if (artistEntries.isEmpty()) {
                                Box(Modifier.fillMaxSize().testTag("artist_scope_empty"),
                                    contentAlignment = Alignment.Center) {
                                    Text("Esta biblioteca no contiene artistas disponibles.",
                                        color = TextSecondary, modifier = Modifier.padding(20.dp))
                                }
                            } else {
                                val artworkStore = remember(context) {
                                    ArtistArtworkPersistence.from(context)
                                }
                                var variantReviewWarning by remember(scoped.identityLibraryId) {
                                    mutableStateOf<String?>(null)
                                }
                                Column(modifier = Modifier.fillMaxSize()) {
                                    if (activeScope is org.michimusic.core.models.LibraryScope.One &&
                                        verifiedIdentities.ready && verifiedIdentities.error) {
                                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                                            .testTag("artist_exact_identity_read_error"),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("No se pudieron verificar las pertenencias exactas. " +
                                                "Las fotografías quedan ocultas hasta una lectura válida.",
                                                color = TextSecondary, fontSize = 12.sp)
                                            AeroActionButton("Reintentar identidades",
                                                onClick = { artistScopeRetry++ })
                                        }
                                    }
                                    // D19 S4-A2: the exact track/album occurrences, not the
                                    // visually merged mosaic cards, feed the read-only preview.
                                    val blockedBulkCredits = presentation.variantHints
                                        .filter { it.credits.size == 1 &&
                                            it.reason == org.michimusic.mobile.artist.ArtistVariantReason.IDENTITY_CONFLICT }
                                        .flatMap { it.credits }.toSet()
                                    // D03: preserve the exact card projection, not a name-only navigation.
                                    val observedSelectionEpoch = artistProjectionEpoch
                                    fun openExactArtist(credit: String, entryKey: String? = null): Boolean {
                                        val lib = scoped.identityLibraryId
                                        val isOne = activeScope is org.michimusic.core.models.LibraryScope.One
                                        val isAll = activeScope is org.michimusic.core.models.LibraryScope.All
                                        val liveSnap = libraryScopeStore.currentSnapshot()
                                        val liveRoot = rootAuthority.currentReviewStamp()
                                        val contextEpoch = org.michimusic.mobile.library.ArtistContextEpoch(
                                            liveRoot.sourceId, liveRoot.epoch, rootAuthority.revision.value, liveSnap.selectionEpoch,
                                        )
                                        if (liveSnap.authorizedScope() != activeScope ||
                                            contextEpoch.selectionEpoch != observedSelectionEpoch ||
                                            liveRoot != proofRoot || rootAuthority.revision.value != proofRevision ||
                                            proofRoot != artistProjectionRoot || proofRevision != artistProjectionRevision) {
                                            variantReviewWarning = "La biblioteca cambió. Vuelve a abrir la tarjeta."
                                            return false
                                        }
                                        if (isAll) {
                                            val allUnifiedId = entryKey?.removePrefix("unified:")?.takeIf { entryKey.startsWith("unified:") }
                                            val allUnifiedGroup = allUnifiedId?.let { id -> unifiedGroups.firstOrNull { it.identityId == id } }
                                            val allUnifiedAliasKeys = if (allUnifiedId != null) {
                                                (unifiedAliases.filter { it.identityId == allUnifiedId }.map { it.creditKey } +
                                                    unifiedAlbumBindings.filter { it.identityId == allUnifiedId }.map { it.creditKey }).toSet()
                                            } else emptySet()
                                            val allBoundAlbumIds = if (allUnifiedId != null) {
                                                unifiedAlbumBindings.filter { it.identityId == allUnifiedId }.map { it.albumKey }.toSet()
                                            } else emptySet()
                                            val candidate = if (allUnifiedId != null && allUnifiedAliasKeys.isNotEmpty()) {
                                                val matched = presentation.entries.filter {
                                                    it.libraryId == lib &&
                                                        (it.mbid == null || (allUnifiedGroup?.externalMbid != null && it.mbid == allUnifiedGroup.externalMbid)) &&
                                                        it.credit.trim() in allUnifiedAliasKeys
                                                }
                                                val albumFiltered = if (allBoundAlbumIds.isNotEmpty()) {
                                                    matched.filter { entry -> entry.albumIds.any { it in allBoundAlbumIds } }.ifEmpty { matched }
                                                } else matched
                                                albumFiltered.firstOrNull { it.credit == credit } ?: albumFiltered.firstOrNull()
                                            } else {
                                                presentation.entries.singleOrNull {
                                                    it.credit == credit && it.libraryId == lib &&
                                                        (entryKey == null || (it.presentationKey ?: it.credit) == entryKey)
                                                }
                                            }
                                            if (candidate == null || (credit in blockedBulkCredits && !candidate.identityPartitioned)) {
                                                variantReviewWarning = "No se pudo identificar la tarjeta. Revisa sus créditos."
                                                return false
                                            }
                                            // Keep the editable D02 path only for the already proven complete owner.
                                            val contextualOwner = (multiMemberships.resolveContext(
                                                credit, entryKey ?: credit, contextEpoch) as? org.michimusic.mobile.artist.ArtistContextResolution.Unique)?.libraryId
                                            val standard = lib != null && exactCollectionLibrary == lib &&
                                                multiMemberships.uniqueCollectionLibraryId(contextEpoch) == lib && contextualOwner == lib &&
                                                verifiedIdentities.ready && !verifiedIdentities.error && !candidate.identityPartitioned &&
                                                org.michimusic.mobile.artist.ArtistExactNavigationPolicy.canUseStandardDetail(candidate, scoped.albums) &&
                                                org.michimusic.mobile.artist.ArtistExactMembershipProjection.prepare(candidate, verifiedRows, lib) is
                                                    org.michimusic.mobile.artist.ArtistExactMembershipResult.Ready
                                            if (standard) {
                                                variantReviewWarning = null
                                                onNavigateToArtist(candidate.credit)
                                                return true
                                            }
                                            // All is read-only here: no owner, no profile grant, no scope switch.
                                            val ticket = org.michimusic.mobile.navigation.ArtistExactMembershipTickets.issue(
                                                org.michimusic.mobile.navigation.ArtistReviewRootGuard(proofRoot, proofRevision),
                                                lib, candidate, verifiedRows, artistSessionProofs.values,
                                                aggregateScopeEpoch = contextEpoch.selectionEpoch,
                                            )
                                            if (ticket != null) {
                                                variantReviewWarning = null
                                                onNavigateToArtistExact(ticket)
                                            } else variantReviewWarning = "No se pudo verificar esta tarjeta. Actualiza la biblioteca e inténtalo de nuevo."
                                            return ticket != null
                                        }
                                        if (!isOne || lib == null || exactCollectionLibrary != lib) {
                                            variantReviewWarning = "No se pudo verificar la pertenencia de este artista."
                                            return false
                                        }
                                        if (!verifiedIdentities.ready || verifiedIdentities.error) {
                                            variantReviewWarning = "La identidad exacta aún no está disponible o cambió la biblioteca."
                                            return false
                                        }
                                        val unifiedId = entryKey?.removePrefix("unified:")?.takeIf { entryKey.startsWith("unified:") }
                                        val unifiedGroup = unifiedId?.let { id -> unifiedGroups.firstOrNull { it.identityId == id } }
                                        val unifiedAliasKeys = if (unifiedId != null) {
                                            (unifiedAliases.filter { it.identityId == unifiedId }.map { it.creditKey } +
                                                unifiedAlbumBindings.filter { it.identityId == unifiedId }.map { it.creditKey }).toSet()
                                        } else emptySet()
                                        val boundAlbumIds = if (unifiedId != null) {
                                            unifiedAlbumBindings.filter { it.identityId == unifiedId }.map { it.albumKey }.toSet()
                                        } else emptySet()
                                        val candidates = if (unifiedId != null && unifiedAliasKeys.isNotEmpty()) {
                                            val matched = presentation.entries.filter {
                                                it.libraryId == lib &&
                                                    (it.mbid == null || (unifiedGroup?.externalMbid != null && it.mbid == unifiedGroup.externalMbid)) &&
                                                    it.credit.trim() in unifiedAliasKeys
                                            }
                                            val albumFiltered = if (boundAlbumIds.isNotEmpty()) {
                                                matched.filter { entry -> entry.albumIds.any { it in boundAlbumIds } }.ifEmpty { matched }
                                            } else matched
                                            listOfNotNull(albumFiltered.firstOrNull { it.credit == credit } ?: albumFiltered.firstOrNull())
                                        } else {
                                            presentation.entries.filter {
                                                it.credit == credit && it.libraryId == lib &&
                                                    (entryKey == null || (it.presentationKey ?: it.credit) == entryKey)
                                            }
                                        }
                                        if (credit in blockedBulkCredits &&
                                            candidates.singleOrNull()?.identityPartitioned != true) {
                                            variantReviewWarning = "Identidades contradictorias sin pertenencias separables."
                                            return false
                                        }
                                        if (candidates.size != 1) {
                                            variantReviewWarning = "La tarjeta no identifica una pertenencia única."
                                            return false
                                        }
                                        val observed = verifiedRows
                                        val outcome = org.michimusic.mobile.artist.ArtistExactMembershipProjection
                                            .prepare(candidates.single(), observed, lib)
                                        if (outcome is org.michimusic.mobile.artist.ArtistExactMembershipResult.Ready) {
                                            variantReviewWarning = null
                                            if (!candidates.single().identityPartitioned &&
                                                org.michimusic.mobile.artist.ArtistExactNavigationPolicy.canUseStandardDetail(
                                                    candidates.single(), scoped.albums)) {
                                                // Full exact albums keep the existing editable enrichment flow.
                                                onNavigateToArtist(candidates.single().credit)
                                                return true
                                            } else {
                                                // Verified aliases and guest credits stay presentation-only.
                                                val ticket = org.michimusic.mobile.navigation.ArtistExactMembershipTickets.issue(
                                                    org.michimusic.mobile.navigation.ArtistReviewRootGuard(
                                                        rootAuthority.currentReviewStamp(), rootAuthority.revision.value),
                                                    lib, candidates.single(), observed, artistSessionProofs.values,
                                                )
                                                if (ticket != null) {
                                                    onNavigateToArtistExact(ticket)
                                                    return true
                                                }
                                                variantReviewWarning = "No se pudo abrir la pertenencia exacta. Vuelve a revisarla."
                                            }
                                        } else {
                                            variantReviewWarning = "La pertenencia de este artista cambió o presenta pruebas insuficientes. " +
                                                "Vuelve a comprobar sus álbumes; no se transfirió ninguna identidad."
                                        }
                                        return false
                                    }
                                    val variantAlbumLabels = remember(scoped.albums) {
                                        scoped.albums.groupBy { it.album.id }.mapNotNull { (id, groups) ->
                                            groups.singleOrNull()?.let { id to it.album.title }
                                        }.toMap()
                                    }
                                    var artistVariantOpenRequest by remember(presentationEpoch, presentation.variantHints) { mutableIntStateOf(0) }
                                    org.michimusic.mobile.ui.components.ArtistBatchCenterHost(
                                        openRequestId = artistBulkOpenRequest,
                                        onOpenRequestConsumed = { artistBulkOpenRequest = 0 },
                                        scoped = scoped,
                                        memberships = multiMemberships,
                                        epoch = presentationEpoch,
                                        contextCurrent = {
                                            val liveSnap = libraryScopeStore.currentSnapshot()
                                            liveSnap.authorizedScope() == activeScope &&
                                                liveSnap.selectionEpoch == observedSelectionEpoch &&
                                                rootAuthority.currentReviewStamp() == proofRoot &&
                                                rootAuthority.revision.value == proofRevision &&
                                                proofRoot == artistProjectionRoot && proofRevision == artistProjectionRevision
                                        },
                                        selectionStore = identityStore,
                                        artworkStore = artworkStore,
                                        libraryNames = availableLibraries.associate { it.id to it.name },
                                        revalidateDestination = { receipt ->
                                            org.michimusic.mobile.library.verifyArtistResearchDestination(receipt, albums, musicLibraryRepo)
                                        },
                                        onOpenArtist = { receipt ->
                                            val currentPlan = org.michimusic.mobile.library.planArtistContextDestinations(
                                                receipt.credit, receipt.plan.snapshot.entryKey, scoped,
                                                scoped.albums.filter { it.album.artist == receipt.credit }, multiMemberships, presentationEpoch)
                                            val scopeKey = (activeScope as? org.michimusic.core.models.LibraryScope.One)
                                                ?.let { "one:${it.libraryId}" } ?: "all"
                                            val key = org.michimusic.mobile.artist.artistBatchResultEntryKey(
                                                receipt, currentPlan, scopeKey, presentation.entries.map {
                                                    org.michimusic.mobile.artist.ArtistBatchNavigationCard(
                                                        it.presentationKey ?: it.credit, it.credit, it.mergedCredits,
                                                        it.albumIds, it.trackCount, it.libraryId, it.identityPartitioned)
                                                })
                                            key != null && openExactArtist(receipt.credit, key)
                                        },
                                        variantCount = presentation.variantHints.size,
                                        variantHints = presentation.variantHints,
                                        variantAlbumLabels = variantAlbumLabels,
                                        openCompareRequestId = artistVariantOpenRequest,
                                        onOpenCompareRequestConsumed = { artistVariantOpenRequest = 0 },
                                        onOpenVariants = { artistVariantOpenRequest++ },
                                        musicDatabase = database,
                                        sourceAlbums = albums,
                                        musicRepository = musicLibraryRepo,
                                    )
                                    // R5.1.5 E4 UI01/UI02: Single clean entry row above artist grid opening the centre or comparator.
                                    if (scopedAlbums.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 20.dp, vertical = 6.dp)
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(SurfaceContainer)
                                                .clickable { artistBulkOpenRequest += 1 }
                                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                                .testTag("library_artist_bulk_enrichment_row"),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.LibraryMusic,
                                                contentDescription = null,
                                                tint = TertiaryCyan,
                                                modifier = Modifier.size(22.dp),
                                            )
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = "Completar artistas",
                                                    color = PureWhite,
                                                    fontFamily = InterFontFamily,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                )
                                                Text(
                                                    text = "Biografías, retratos e identidades",
                                                    color = TextSecondary,
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                )
                                            }
                                            if (presentation.variantHints.isNotEmpty()) {
                                                val reviewLabel = if (presentation.variantHints.size == 1) {
                                                    "Revisar 1 coincidencia"
                                                } else {
                                                    "Revisar ${presentation.variantHints.size} coincidencias"
                                                }
                                                TextButton(
                                                    onClick = { artistVariantOpenRequest += 1 },
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("library_artist_compare_variants_btn"),
                                                ) {
                                                    Text(reviewLabel, color = TertiaryCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                    }
                                    variantReviewWarning?.let { warning ->
                                        Text(warning, color = TextSecondary,
                                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                                                .testTag("artist_variant_scope_warning"),
                                            fontSize = 12.sp)
                                    }
                                    val ambiguousLiteralCredits = presentation.variantHints
                                        .filter { it.credits.size == 1 &&
                                            it.reason == org.michimusic.mobile.artist.ArtistVariantReason.IDENTITY_CONFLICT }
                                        .flatMap { it.credits }.toSet()
                                    org.michimusic.mobile.library.ArtistSameAlbumTrackReviewHost(
                                        libraryId = scoped.identityLibraryId,
                                        albums = scoped.albums,
                                        identities = verifiedIdentities.result,
                                        rootAuthority = rootAuthority,
                                        onConfirmed = { artistScopeRetry++ },
                                        onSessionProof = { proof ->
                                            val root = rootAuthority.currentReviewStamp()
                                            val lib = scoped.identityLibraryId
                                            val current = lib?.let {
                                                org.michimusic.mobile.library.ArtistTrackChoiceAuthority(
                                                    it, root.sourceId, root.epoch, rootAuthority.revision.value)
                                            }
                                            val accepted = current?.let {
                                                org.michimusic.mobile.library.ArtistTrackSessionProofBudget.add(
                                                    artistSessionProofs, proof, it)
                                            }
                                            if (accepted == null) false else {
                                                artistSessionProofs = accepted
                                                true
                                            }
                                        },
                                    )
                                    ArtistMosaicGrid(
                                        artists = artistEntries,
                                        libraryId = (activeScope as? org.michimusic.core.models.LibraryScope.One)?.libraryId,
                                        refreshToken = 0,
                                        onOpenArtist = { credit -> openExactArtist(credit) },
                                        onOpenArtistEntry = { item -> openExactArtist(item.credit, item.entryKey) },
                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                        artworkStore = artworkStore,
                                        cardsMode = artistCardsMode,
                                        selectedArtistCredit = selectedArtistCard,
                                        onSelectArtistCard = { selectedArtistCard = it },
                                        libraryScopeKey = Triple(activeScope, artistProjectionEpoch,
                                            artistProjectionRoot to artistProjectionRevision),
                                    )
                                }
                            }
                        }
                    }

                    LibraryTab.GENRES -> {
                        val scoped = scopedArtistCollection
                        if (scoped?.errorMessage != null) {
                            Column(Modifier.fillMaxSize().padding(20.dp)) {
                                Text(scoped.errorMessage, color = TextSecondary)
                                AeroActionButton("Reintentar biblioteca", onClick = { artistScopeRetry++ })
                            }
                        } else if (scoped == null || !scoped.ready) {
                            Box(Modifier.fillMaxSize().testTag("genre_scope_loading"),
                                contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = PrimaryPink)
                            }
                        } else if (scoped.albums.isEmpty() &&
                            // Local MediaStore permissions cannot explain an empty remote ONE scope.
                            // Only ALL or the canonical device library may display this panel.
                            shouldShowGenreMediaStoreFailure(
                                allScope = activeScope is org.michimusic.core.models.LibraryScope.All,
                                selectedLibraryId = (activeScope as? org.michimusic.core.models.LibraryScope.One)?.libraryId,
                                deviceLibraryId = org.michimusic.data.cache.MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                            ) &&
                            (mediaState == org.michimusic.mobile.screens.MediaLibraryState.PERMISSION_DENIED ||
                                mediaState == org.michimusic.mobile.screens.MediaLibraryState.QUERY_ERROR)
                        ) {
                            Box(Modifier.fillMaxWidth().padding(20.dp)) {
                                org.michimusic.mobile.ui.components.MediaTruthPanel(
                                    state = mediaState,
                                    onPermissionAvailable = { artistScopeRetry++; viewModel.loadMedia(forceRefresh = true) },
                                    onRetry = { artistScopeRetry++; viewModel.loadMedia(forceRefresh = true) },
                                )
                            }
                        } else {
                            // Scope ownership is decisive: a different library cannot
                            // inherit an old genre index while the new index is building.
                            key(activeScope) {
                                // A single cold Room flow prevents transient authorization
                                // with an empty collision list while genre rows are loading.
                                val activeLibrary = activeScope as? org.michimusic.core.models.LibraryScope.One
                                val activeLibraryId = activeLibrary?.libraryId
                                val scopeOwner = activeLibrary
                                    ?.let { selected -> availableLibraries.firstOrNull { it.id == selected.libraryId }?.ownerId }
                                val isAllScope = activeScope is org.michimusic.core.models.LibraryScope.All
                                val expectedScopeKey = genreScopeKey(activeLibraryId, scopeOwner, isAllScope)
                                DisposableEffect(Unit) {
                                    onDispose { genreLibraryViewModel.clear() }
                                }
                                val genreLoad by genreLibraryViewModel.state.collectAsStateWithLifecycle()
                                LaunchedEffect(scoped.albums, activeScope, scopeOwner, artistScopeRetry) {
                                    genreLibraryViewModel.load(
                                        tracks = scoped.albums.flatMap { it.tracks },
                                        scopeOwnerId = scopeOwner,
                                        isAllScope = isAllScope,
                                        libraryId = activeLibraryId,
                                    )
                                }
                                when (val current = genreLoad) {
                                    GenreIndexLoad.Loading -> {
                                        Box(Modifier.fillMaxSize().testTag("genres_indexing"),
                                            contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(color = PrimaryPink)
                                        }
                                    }
                                    GenreIndexLoad.Failed -> {
                                        Column(Modifier.fillMaxSize().padding(20.dp)) {
                                            Text("No se pudo leer el índice de géneros.", color = TextSecondary)
                                            AeroActionButton("Reintentar géneros", onClick = { artistScopeRetry++ })
                                        }
                                    }
                                    is GenreIndexLoad.Ready -> {
                                        if (current.scopeKey == expectedScopeKey) {
                                            // Capture the UI7 scope receipt by value: a stale
                                            // callback cannot authorize a different library.
                                            val renderedScope = activeScope
                                            // K04: expose exact destinations only when the
                                            // scoped catalogue and identity projection agree.
                                            val atlasMemberships = rememberArtistIdentityMemberships(
                                                aggregate = scoped,
                                                localAlbums = albums,
                                                libraries = availableLibraries,
                                                repository = musicLibraryRepo,
                                                rootAuthority = rootAuthority,
                                                scopeStore = libraryScopeStore,
                                                retryKey = artistScopeRetry,
                                            )
                                            val atlasOccurrences = remember(scoped.albums, scoped.identityLibraryId) {
                                                org.michimusic.mobile.artist.exactArtistCatalogOccurrences(
                                                    scoped.albums, scoped.identityLibraryId)
                                            }
                                            val atlasRoot = artistProjectionRoot
                                            val atlasRevision = artistProjectionRevision
                                            val atlasSelectionEpoch = artistProjectionEpoch
                                            val atlasContextEpoch = org.michimusic.mobile.library.ArtistContextEpoch(
                                                atlasRoot.sourceId, atlasRoot.epoch, atlasRevision, atlasSelectionEpoch,
                                            )
                                            val atlasExactCollectionLibrary = scoped.identityLibraryId?.takeIf { id ->
                                                (renderedScope as? org.michimusic.core.models.LibraryScope.One)?.libraryId == id ||
                                                    (renderedScope is org.michimusic.core.models.LibraryScope.All &&
                                                        atlasMemberships.uniqueCollectionLibraryId(
                                                            org.michimusic.mobile.library.artistContextEpoch(
                                                                rootAuthority, libraryScopeStore)) == id)
                                            }
                                            var atlasSessionProofs by remember(renderedScope, atlasRoot, atlasRevision) {
                                                mutableStateOf<Map<org.michimusic.mobile.library.ArtistExactOccurrenceKey,
                                                    org.michimusic.mobile.library.ArtistTrackSessionProof>>(emptyMap())
                                            }
                                            val atlasVerified = org.michimusic.mobile.library.rememberArtistExactOccurrenceIdentities(
                                                libraryId = scoped.identityLibraryId,
                                                albums = scoped.albums,
                                                rootAuthority = rootAuthority,
                                                exactOneLibrary = atlasExactCollectionLibrary != null,
                                                retryKey = artistScopeRetry,
                                                sessionProofs = atlasSessionProofs.values.toList(),
                                            )
                                            val atlasVerifiedRows = remember(atlasOccurrences, atlasVerified.result) {
                                                atlasVerified.applyTo(atlasOccurrences)
                                            }
                                            val atlasPresentation = remember(atlasVerifiedRows) {
                                                org.michimusic.mobile.artist.planArtistMemberships(atlasVerifiedRows)
                                            }
                                            val atlasRouteCache = remember(atlasVerifiedRows, atlasPresentation,
                                                scoped, renderedScope, atlasMemberships, atlasContextEpoch,
                                                atlasExactCollectionLibrary, atlasVerified.ready, atlasVerified.error) {
                                                HashMap<AtlasArtistProjection, AtlasArtistRoute?>()
                                            }
                                            fun atlasRoute(projection: AtlasArtistProjection): AtlasArtistRoute? {
                                                if (atlasRouteCache.containsKey(projection)) return atlasRouteCache[projection]
                                                val resolved = resolveAtlasArtistRoute(
                                                    projection = projection,
                                                    verifiedRows = atlasVerifiedRows,
                                                    presentationEntries = atlasPresentation.entries,
                                                    scopedAlbums = scoped.albums,
                                                    libraryId = scoped.identityLibraryId,
                                                    scope = renderedScope,
                                                    memberships = atlasMemberships,
                                                    currentEpoch = atlasContextEpoch,
                                                    exactCollectionLibrary = atlasExactCollectionLibrary,
                                                    verifiedReady = atlasVerified.ready,
                                                    verifiedError = atlasVerified.error,
                                                )
                                                if (atlasRouteCache.size >= 64) atlasRouteCache.clear()
                                                atlasRouteCache[projection] = resolved
                                                return resolved
                                            }
                                            val atlasNavigation = AtlasArtistNavigation(
                                                canOpen = { projection -> atlasRoute(projection) != null },
                                                open = { projection ->
                                                    val currentRoot = rootAuthority.currentReviewStamp()
                                                    val currentRevision = rootAuthority.revision.value
                                                    val liveSnap = libraryScopeStore.currentSnapshot()
                                                    val currentEpoch = liveSnap.selectionEpoch
                                                    val authorized = liveSnap.authorizedScope()
                                                    if (currentRoot != atlasRoot || currentRevision != atlasRevision ||
                                                        currentEpoch != atlasSelectionEpoch || authorized != renderedScope) {
                                                        false
                                                    } else {
                                                        when (val route = atlasRoute(projection)) {
                                                            null -> false
                                                            is AtlasArtistRoute.StandardDetail -> {
                                                                onNavigateToArtist(route.entry.credit); true
                                                            }
                                                            is AtlasArtistRoute.ExactMembership -> {
                                                                val liveEpoch = org.michimusic.mobile.library.artistContextEpoch(
                                                                    rootAuthority, libraryScopeStore)
                                                                val ticket = org.michimusic.mobile.navigation.ArtistExactMembershipTickets.issue(
                                                                    org.michimusic.mobile.navigation.ArtistReviewRootGuard(
                                                                        currentRoot, currentRevision),
                                                                    scoped.identityLibraryId, route.entry, atlasVerifiedRows,
                                                                    atlasSessionProofs.values,
                                                                    aggregateScopeEpoch = if (renderedScope is org.michimusic.core.models.LibraryScope.All)
                                                                        liveEpoch.selectionEpoch else null,
                                                                )
                                                                if (ticket == null) false
                                                                else { onNavigateToArtistExact(ticket); true }
                                                            }
                                                        }
                                                    }
                                                },
                                            )
                                            genreViewState.SaveableStateProvider("genre_panel") {
                                                GenreLibraryPanel(
                                                    genres = current.index.genres,
                                                    playableTrackIds = scoped.playableTrackIds,
                                                    globallyBlockedTrackIds = current.index.blockedTrackIds,
                                                    currentTrack = currentTrack,
                                                    isPlaying = isPlaying,
                                                    scopeKey = current.scopeKey,
                                                    scopeGeneration = current.generation,
                                                    editorScopeGeneration = rootAuthority.revision.value,
                                                    captureIntelligenceTicket = {
                                                        sessionManager.intelligenceQueueTicket()
                                                    },
                                                    playIntelligenceQueue = { tracks, index, ticket ->
                                                        sessionManager.playIntelligenceQueue(tracks, index, ticket)
                                                    },
                                                    canPlayLocally = {
                                                        val liveIndex = genreLibraryViewModel.state.value
                                                        val liveOwner = sessionManager.sessionState.value
                                                        libraryScopeStore.currentSnapshot().authorizedScope() == renderedScope &&
                                                            org.michimusic.core.intelligence.MichiLocalPlaybackGate.permits(
                                                                liveOwner.activeEndpoint.id,
                                                                liveOwner.activeEndpoint.isLocal,
                                                                liveOwner.isRemoteActive,
                                                                (liveOwner.handoffState == org.michimusic.mobile.playback.HandoffState.IDLE ||
                                                                    liveOwner.handoffState == org.michimusic.mobile.playback.HandoffState.LOCAL_PLAYING)) &&
                                                            liveIndex is GenreIndexLoad.Ready &&
                                                            liveIndex.scopeKey == current.scopeKey &&
                                                            liveIndex.generation == current.generation
                                                    },
                                                    onPlay = ::playQueueSafe,
                                                    artistNavigation = atlasNavigation,
                                                )
                                            }
                                        } else {
                                            Box(Modifier.fillMaxSize().testTag("genres_indexing"),
                                                contentAlignment = Alignment.Center) {
                                                CircularProgressIndicator(color = PrimaryPink)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        albumToAddToPlaylist?.let { targetAlbum ->
            val tracksToAdd = remember(targetAlbum.tracks, scopedArtistCollection?.playableTrackIds) {
                canonicalPlayableAlbumTracks(
                    targetAlbum.tracks,
                    scopedArtistCollection?.playableTrackIds.orEmpty(),
                )
            }
            var isAddingToPlaylist by remember { mutableStateOf(false) }
            var addError by remember { mutableStateOf<String?>(null) }

            androidx.compose.ui.window.Dialog(onDismissRequest = {
                if (!isAddingToPlaylist) {
                    albumToAddToPlaylist = null
                }
            }) {
                androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = SurfaceObsidian,
                    border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderHigh),
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Añadir a playlist",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = PureWhite,
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.select_playlist_for_album,
                                tracksToAdd.size,
                                targetAlbum.album.title,
                                tracksToAdd.size,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )

                        if (addError != null) {
                            Text(
                                text = addError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                            )
                        }

                        if (isAddingToPlaylist) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    color = PrimaryPink,
                                    strokeWidth = 2.dp,
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = "Añadiendo canciones...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                            }
                        } else if (playlists.isEmpty()) {
                            Text(
                                text = "Todavía no tienes playlists. Puedes crear una desde la sección Playlists.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextMuted,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((playlists.size * 56).coerceAtMost(240).dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(playlists, key = { it.id }) { pl ->
                                    AeroCard(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            if (!isAddingToPlaylist) {
                                                isAddingToPlaylist = true
                                                addError = null
                                                viewModel.addAlbumToPlaylist(pl.id, tracksToAdd) { success ->
                                                    isAddingToPlaylist = false
                                                    if (success) {
                                                        albumToAddToPlaylist = null
                                                    } else {
                                                        addError = "No se pudieron añadir las canciones a la playlist"
                                                    }
                                                }
                                            }
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = pl.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = PureWhite,
                                            )
                                            Text(
                                                text = pluralStringResource(R.plurals.themes_count, pl.trackCount, pl.trackCount),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TextSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            androidx.compose.material3.TextButton(
                                onClick = { albumToAddToPlaylist = null },
                                enabled = !isAddingToPlaylist,
                            ) {
                                Text("Cancelar", color = TextSecondary)
                            }
                        }
                    }
                }
            }
        }

        selectedTrackForMenu?.let { track ->
            TrackActionBottomSheet(
                track = track,
                isFavorite = favoriteIds.contains(track.id),
                onDismiss = { selectedTrackForMenu = null },
                onPlayNow = {
                    // "Play now" must not fall back to the first track when the filter changed
                    // while the sheet was open and the song is no longer in that list.
                    indexOfTrackOrNull(filteredTracks, track.id)?.let { idx ->
                        playQueueSafe(filteredTracks, idx)
                    }
                },
                onPlayNext = {
                    sessionManager.playNext(track)
                },
                onAddToQueue = {
                    sessionManager.addToQueue(track)
                },
                onAddToPlaylist = {
                    trackToAddToPlaylist = track
                },
                onHideFromLibrary = if (track.id.startsWith("local_") || track.id.startsWith("safroot_")) ({
                    rootAuthority.hideLocalTrack(track.id, track.filepath,
                        org.michimusic.data.repository.libraryVisibilityFingerprint(track))
                }) else null,
                onHideSuccess = { viewModel.loadMedia(forceRefresh = true) },
                onToggleFavorite = {
                    // The write can fail; an unhandled throw here would take the screen
                    // scope down with it and the sheet would stay open with a stale heart.
                    coroutineScope.launch {
                        try {
                            favoritesRepo.toggleFavorite(track.id)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            android.util.Log.w("AlbumsScreen", "Favorite update failed", error)
                        }
                    }
                },
            )
        }

        trackToAddToPlaylist?.let { track ->
            AddToPlaylistDialog(
                tracks = listOf(track),
                onDismiss = { trackToAddToPlaylist = null },
            )
        }
    }
}
/** Scope chooser is useful only with multiple libraries or for orphan-scope recovery. */
internal fun shouldShowLibraryScopeSelector(availableCount: Int, allSelected: Boolean): Boolean =
    availableCount > 1 || !allSelected
