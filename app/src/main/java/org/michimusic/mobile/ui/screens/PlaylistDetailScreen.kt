package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koin.androidx.compose.koinViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.michimusic.core.models.Track
import org.michimusic.data.repository.MoveDirection
import org.michimusic.mobile.screens.PlaylistDetailUiState
import org.michimusic.mobile.screens.PlaylistsViewModel
import org.michimusic.mobile.ui.components.AddTracksDialog
import org.michimusic.mobile.ui.components.AddTracksDialogLegacy
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.DeletePlaylistDialog
import org.michimusic.mobile.ui.components.GlassCard
import org.michimusic.mobile.ui.components.AeroActionButton
import org.michimusic.mobile.ui.components.AeroActionKind
import androidx.compose.foundation.clickable
import androidx.compose.material3.HorizontalDivider
import org.michimusic.mobile.ui.theme.AeroHairline
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.components.RemoveTrackFromPlaylistDialog
import org.michimusic.mobile.ui.components.RenamePlaylistDialog
import org.michimusic.mobile.ui.components.aeroMenuTopLight
import org.michimusic.mobile.ui.components.coverStyleFor
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.GlassFillLow
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SecondaryPurple
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextMuted
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.AeroGraphite
import org.michimusic.player.AudioController

@Composable
fun PlaylistDetailScreen(
    playlistId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlaylistsViewModel = koinViewModel(),
    audioController: AudioController = koinInject(),
    sessionManager: org.michimusic.mobile.playback.PlaybackSessionManager? = null,
) {
    val uiState by viewModel.selectedPlaylistState.collectAsStateWithLifecycle()
    val availableTracks by viewModel.availableTracks.collectAsStateWithLifecycle()
    val isLoadingAvailableTracks by viewModel.isLoadingAvailableTracks.collectAsStateWithLifecycle()
    val isAddingTracks by viewModel.isAddingTracks.collectAsStateWithLifecycle()
    val addTracksError by viewModel.addTracksError.collectAsStateWithLifecycle()
    val isRemovingTrack by viewModel.isRemovingTrack.collectAsStateWithLifecycle()
    val isDeletingPlaylist by viewModel.isDeletingPlaylist.collectAsStateWithLifecycle()
    val isRenamingPlaylist by viewModel.isRenamingPlaylist.collectAsStateWithLifecycle()
    val isReorderingTrack by viewModel.isReorderingTrack.collectAsStateWithLifecycle()

    var showAddTracksDialog by remember { mutableStateOf(false) }
    var trackPendingRemoval by remember { mutableStateOf<Track?>(null) }
    var showDeletePlaylistDialog by remember { mutableStateOf(false) }
    var showRenamePlaylistDialog by remember { mutableStateOf(false) }

    // UI9 selection receipt: a direct tap reports the verified outcome instead of
    // an optimistic playQueue dispatch.
    val selectionAttempt = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    fun playPlaylistSelection(tracks: List<Track>, index: Int) {
        if (index !in tracks.indices) return
        if (sessionManager != null) {
            sessionManager.playQueue(tracks, index)
            return
        }
        val attempt = selectionAttempt.incrementAndGet()
        audioController.playQueueWithFeedback(tracks, index) { receipt ->
            // A superseded selection must not confirm or observe an older outcome.
            if (selectionAttempt.get() == attempt) receipt.isCurrent()
        }
    }
    var showOptionsMenu by remember { mutableStateOf(false) }
    var showVisualEditor by remember { mutableStateOf(false) }
    var isSavingVisual by remember { mutableStateOf(false) }
    var visualEditError by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val appContext = LocalContext.current.applicationContext
    val visualStore = remember(appContext) { PlaylistVisualStore(appContext) }
    val visualScope = rememberCoroutineScope()
    var visualState by remember(playlistId) { mutableStateOf(PlaylistVisualState()) }
    var trackDensity by remember { mutableStateOf(PlaylistTrackDensity.COMPACT) }
    // Observability, not the last tap: the row marker follows the real player/session.
    val activePlayback = if (sessionManager != null) {
        val session by sessionManager.sessionState.collectAsStateWithLifecycle()
        val local by audioController.state.collectAsStateWithLifecycle()
        org.michimusic.mobile.playback.resolvePlaybackPresentation(session, local)
    } else null
    val activeTrackId = activePlayback?.currentTrack?.id
    LaunchedEffect(playlistId) { visualState = visualStore.read(playlistId) }
    LaunchedEffect(Unit) {
        trackDensity = visualStore.readDensity()
        visualStore.pruneOrphanPrivateImages()
    }

    LaunchedEffect(playlistId) {
        viewModel.loadPlaylistDetail(playlistId)
    }

    LaunchedEffect(addTracksError) {
        addTracksError?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.clearAddTracksError()
        }
    }

    val existingTrackIds = remember(uiState) {
        (uiState as? PlaylistDetailUiState.Found)?.playlist?.trackIds?.toSet() ?: emptySet()
    }
    val pickableTracks = remember(availableTracks, existingTrackIds) {
        availableTracks.filterNot { it.id in existingTrackIds }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(SurfaceObsidian)
            .testTag("playlist_detail_screen"),
    ) {
        // Measure the real viewport, not the device's nominal display: tests,
        // split-screen and small windows all need the compact chrome.
        val compactHeight = maxHeight < 640.dp
        // Below this height the fixed chrome can consume the whole viewport
        // (landscape, split-screen, IME or a 2x font). The chrome then becomes
        // the first item of the single list so it can scroll away while the
        // tracks remain reachable.
        val veryCompact = maxHeight < 520.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = MichiSpacing.screenHorizontal),
        ) {
            Spacer(Modifier.height(if (compactHeight) 8.dp else 16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MichiIconAction(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Volver",
                    onClick = onBack,
                    tint = PureWhite,
                    iconSize = 24.dp,
                    minTargetSize = MichiSpacing.minTouchTarget,
                    testTag = "playlist_detail_back_button",
                )

                Spacer(Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    // The found playlist's PLAYLIST capsule, title and count live
                    // in the continuous hero below; keep fallback labels and
                    // semantics for loading/not-found/error.
                    if (uiState !is PlaylistDetailUiState.Found) {
                        Text("PLAYLIST", style = MichiTypography.screenEyebrow)
                        Text(
                            text = when (uiState) {
                                PlaylistDetailUiState.NotFound -> "Playlist no encontrada"
                                is PlaylistDetailUiState.Error -> "Error"
                                else -> "Cargando..."
                            },
                            style = MichiTypography.sectionTitle,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("playlist_detail_title"),
                        )
                    }
                }

                if (uiState !is PlaylistDetailUiState.NotFound) {
                    Box {
                        MichiIconAction(
                            icon = Icons.Filled.MoreVert,
                            contentDescription = "Más opciones",
                            onClick = { showOptionsMenu = true },
                            tint = PureWhite,
                            iconSize = 22.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "playlist_detail_options_button",
                        )

                        DropdownMenu(
                            expanded = showOptionsMenu,
                            onDismissRequest = { showOptionsMenu = false },
                            modifier = Modifier
                                .aeroMenuTopLight(LocalVisualPreferences.current.highContrast)
                                .testTag("playlist_detail_options_menu"),
                        ) {
                            DropdownMenuItem(
                                text = { Text("Renombrar") },
                                leadingIcon = {
                                    Icon(Icons.Filled.Edit, contentDescription = null, tint = TextMuted)
                                },
                                onClick = {
                                    showOptionsMenu = false
                                    showRenamePlaylistDialog = true
                                },
                                modifier = Modifier.testTag("playlist_detail_rename_menu_item"),
                            )
                            DropdownMenuItem(
                                text = { Text("Editar apariencia de playlist") },
                                leadingIcon = {
                                    Icon(Icons.Filled.Tune, contentDescription = null, tint = TextMuted)
                                },
                                onClick = {
                                    showOptionsMenu = false
                                    visualEditError = null
                                    showVisualEditor = true
                                },
                                modifier = Modifier.testTag("playlist_detail_edit_visual"),
                            )

                            DropdownMenuItem(
                                text = { Text(if (visualState.pinned) "Quitar fijación" else "Fijar playlist") },
                                onClick = {
                                    showOptionsMenu = false
                                    visualScope.launch {
                                        visualStore.setPinned(playlistId, !visualState.pinned)
                                        visualState = visualStore.read(playlistId)
                                    }
                                },
                                modifier = Modifier.testTag("playlist_detail_pin"),
                            )

                            DropdownMenuItem(
                                text = { Text("Eliminar playlist") },
                                leadingIcon = {
                                    Icon(Icons.Filled.Delete, contentDescription = null, tint = TextMuted)
                                },
                                onClick = {
                                    showOptionsMenu = false
                                    showDeletePlaylistDialog = true
                                },
                                modifier = Modifier.testTag("playlist_detail_delete_menu_item"),
                            )
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    MichiIconAction(
                        icon = Icons.Filled.Add,
                        contentDescription = "Añadir canciones",
                        onClick = {
                            viewModel.loadAvailableTracks()
                            showAddTracksDialog = true
                        },
                        tint = PureWhite,
                        iconSize = 24.dp,
                        minTargetSize = MichiSpacing.minTouchTarget,
                        testTag = "playlist_detail_add_tracks_button",
                    )
                }
            }

            Spacer(Modifier.height(if (compactHeight) 8.dp else 12.dp))

            when (val state = uiState) {
                PlaylistDetailUiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("playlist_detail_loading"),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = org.michimusic.mobile.ui.theme.PrimaryPinkContainer)
                    }
                }

                is PlaylistDetailUiState.Found -> {
                    val playableQueue = state.playlist.tracks
    fun moveVisibleTrack(track: Track, up: Boolean) {
        val from = playableQueue.indexOfFirst { it.id == track.id }
        val to = if (up) from - 1 else from + 1
        if (from < 0 || to !in playableQueue.indices) return
        viewModel.moveTrackToPosition(playlistId, track.id, from, to, playableQueue.map { it.id })
    }
                    val hasTracks = playableQueue.isNotEmpty()
                    val detailChrome: @Composable () -> Unit = {
                        PlaylistVisualHero(
                            id = playlistId,
                            title = state.playlist.name,
                            trackCount = playableQueue.size,
                            coverIds = state.playlist.coverIds,
                            visual = visualState,
                            modifier = Modifier.testTag("playlist_detail_visual_identity"),
                            minHeight = when {
                                veryCompact -> 120.dp
                                compactHeight -> 140.dp
                                else -> 220.dp
                            },
                        )
                        if (hasTracks) {
                            PlaylistPrimaryActions(
                                modifier = Modifier.fillMaxWidth().padding(
                                    top = if (compactHeight) 8.dp else 12.dp,
                                    bottom = if (compactHeight) 4.dp else 8.dp,
                                ),
                                onPlay = {
                                    if (sessionManager != null) sessionManager.playQueue(playableQueue, 0)
                                    else audioController.playQueue(playableQueue, 0)
                                },
                                onShuffle = {
                                    val shuffled = playableQueue.shuffled()
                                    if (sessionManager != null) sessionManager.playQueue(shuffled, 0)
                                    else audioController.playQueue(shuffled, 0)
                                },
                            )
                            PlaylistCollectionHeader(
                                density = trackDensity,
                                compactHeight = compactHeight || veryCompact,
                                onToggleDensity = {
                                    val next = if (trackDensity == PlaylistTrackDensity.COMPACT)
                                        PlaylistTrackDensity.EXPANDED else PlaylistTrackDensity.COMPACT
                                    trackDensity = next
                                    visualScope.launch { visualStore.setDensity(next) }
                                },
                            )
                        } else {
                            // The empty state sits close to the hero, hides density and play
                            // affordances, and keeps one obvious primary action.
                            Box(modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .testTag("ui9_empty_playlist_viewport")) {
                                EmptyPlaylistState(
                                    onAddTracks = {
                                        viewModel.loadAvailableTracks()
                                        showAddTracksDialog = true
                                    },
                                )
                            }
                        }
                    }

                    if (!hasTracks) {
                        detailChrome()
                    } else if (veryCompact) {
                        // One scroll authority: the chrome scrolls away as the
                        // first list item, so even landscape + 2x font keeps the
                        // tracks and their controls reachable.
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            PlaylistTracksListLegacy(
                                tracks = playableQueue,
                                density = trackDensity,
                                activeTrackId = activeTrackId,
                                activeTrackPlaying = activePlayback?.isPlaying == true,
                                removeEnabled = !isRemovingTrack,
                                moveEnabled = !isReorderingTrack,
                                onRemoveClick = { track -> trackPendingRemoval = track },
                                onTrackClick = { track ->
                                    playPlaylistSelection(playableQueue, playableQueue.indexOfFirst { it.id == track.id })
                                },
                                onMoveUp = { track -> moveVisibleTrack(track, up = true) },
                                onReorder = { trackId, from, to, visibleIds ->
                                    viewModel.moveTrackToPosition(playlistId, trackId, from, to, visibleIds)
                                },
                                onMoveDown = { track -> moveVisibleTrack(track, up = false) },
                                headerContent = detailChrome,
                            )
                        }
                    } else {
                        detailChrome()
                        // The hero, primary actions and collection header are
                        // fixed-height siblings. The list owns the remaining
                        // viewport instead of being measured against the full
                        // column and pushed below the visible area.
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            PlaylistTracksListLegacy(
                                tracks = playableQueue,
                                density = trackDensity,
                                activeTrackId = activeTrackId,
                                activeTrackPlaying = activePlayback?.isPlaying == true,
                                removeEnabled = !isRemovingTrack,
                                moveEnabled = !isReorderingTrack,
                                onRemoveClick = { track -> trackPendingRemoval = track },
                                onTrackClick = { track ->
                                    playPlaylistSelection(playableQueue, playableQueue.indexOfFirst { it.id == track.id })
                                },
                                onMoveUp = { track -> moveVisibleTrack(track, up = true) },
                                onReorder = { trackId, from, to, visibleIds ->
                                    viewModel.moveTrackToPosition(playlistId, trackId, from, to, visibleIds)
                                },
                                onMoveDown = { track -> moveVisibleTrack(track, up = false) },
                            )
                        }
                    }
                }

                PlaylistDetailUiState.NotFound -> {
                    PlaylistNotFoundState()
                }

                is PlaylistDetailUiState.Error -> {
                    PlaylistErrorState(
                        message = state.message,
                        onRetry = { viewModel.loadPlaylistDetail(playlistId) },
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        if (showVisualEditor) {
            PlaylistVisualEditorDialog(
                visual = visualState,
                isSaving = isSavingVisual,
                errorMessage = visualEditError,
                onDismiss = {
                    if (!isSavingVisual) {
                        showVisualEditor = false
                        visualEditError = null
                    }
                },
                onConfirm = { request ->
                    if (!isSavingVisual) {
                        isSavingVisual = true
                        visualEditError = null
                        visualScope.launch {
                            when (val result = visualStore.applyVisualEdit(playlistId, request)) {
                                PlaylistVisualEditResult.Success -> {
                                    visualState = visualStore.read(playlistId)
                                    showVisualEditor = false
                                    isSavingVisual = false
                                    snackbarHostState.showSnackbar("Apariencia actualizada")
                                }
                                PlaylistVisualEditResult.Conflict -> {
                                    visualEditError = "La apariencia cambió en otra pantalla. " +
                                        "Cierra y vuelve a abrir el editor para revisar los cambios."
                                    isSavingVisual = false
                                    snackbarHostState.showSnackbar("No se sobrescribieron cambios recientes")
                                }
                                is PlaylistVisualEditResult.Rejected -> {
                                    val fieldLabel = if (result.field == "banner") "Banner" else "Portada"
                                    visualEditError = "$fieldLabel: ${playlistImageImportErrorMessage(result.reason)}"
                                    isSavingVisual = false
                                    snackbarHostState.showSnackbar(
                                        "$fieldLabel sin cambios. ${playlistImageImportErrorMessage(result.reason)}",
                                    )
                                }
                            }
                        }
                    }
                },
            )
        }

        if (showAddTracksDialog) {
            AddTracksDialog(
                // Catalog rows without a playback URI still have a stable identity
                // for the selector; the append operation persists only the track id.
                availableTracks = pickableTracks,
                isLoadingTracks = isLoadingAvailableTracks,
                isSaving = isAddingTracks,
                onConfirm = { selection, complete ->
                    viewModel.addTracksToPlaylist(playlistId, selection.map { it.id }) { success ->
                        val result = if (success)
                            org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED
                        else org.michimusic.data.repository.UI9PlaylistEditResult.FAILED
                        if (complete(result) && result == org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED) {
                            showAddTracksDialog = false
                        }
                    }
                },
                onDismiss = { if (!isAddingTracks) showAddTracksDialog = false },
            )
        }

        trackPendingRemoval?.let { track ->
            RemoveTrackFromPlaylistDialog(
                trackTitle = track.title,
                onConfirm = {
                    viewModel.removeTrackFromPlaylist(playlistId, track.id)
                    trackPendingRemoval = null
                },
                onDismiss = { trackPendingRemoval = null },
            )
        }

        if (showDeletePlaylistDialog) {
            DeletePlaylistDialog(
                isDeleting = isDeletingPlaylist,
                onConfirm = {
                    viewModel.deletePlaylist(playlistId) { success ->
                        if (success) {
                            showDeletePlaylistDialog = false
                            visualScope.launch {
                                visualStore.clear(playlistId)
                                onBack()
                            }
                        }
                    }
                },
                onDismiss = { showDeletePlaylistDialog = false },
            )
        }

        if (showRenamePlaylistDialog) {
            val currentName = (uiState as? PlaylistDetailUiState.Found)?.playlist?.name.orEmpty()
            RenamePlaylistDialog(
                currentName = currentName,
                isSaving = isRenamingPlaylist,
                onConfirm = { newName ->
                    viewModel.renamePlaylist(playlistId, newName) { success ->
                        if (success) showRenamePlaylistDialog = false
                    }
                },
                onDismiss = { showRenamePlaylistDialog = false },
            )
        }
    }
}

/**
 * UI9 public surface: the caller passes the visible active track and receives the
 * tapped row index, so occurrence identity is never re-derived from track id alone.
 */
@androidx.compose.runtime.Composable
internal fun PlaylistTracksList(
    tracks: List<Track>,
    density: PlaylistTrackDensity,
    activeTrack: Track?,
    activeTrackPlaying: Boolean,
    removeEnabled: Boolean,
    moveEnabled: Boolean,
    onRemoveClick: (Track) -> Unit,
    onTrackClick: (Int, Track) -> Unit,
    onReorder: (String, Int, Int, List<String>) -> Unit,
    headerContent: (@androidx.compose.runtime.Composable () -> Unit)? = null,
    scrollMemory: org.michimusic.mobile.ui.components.UI9ScrollMemory =
        org.michimusic.mobile.ui.components.rememberUI9ScrollMemory("playlist-tracks"),
) {
    PlaylistTracksListLegacy(
        tracks = tracks,
        density = density,
        activeTrackId = activeTrack?.id,
        activeTrackPlaying = activeTrackPlaying,
        removeEnabled = removeEnabled,
        moveEnabled = moveEnabled,
        onRemoveClick = onRemoveClick,
        onTrackClick = { track -> onTrackClick(tracks.indexOf(track).coerceAtLeast(0), track) },
        onMoveUp = { track ->
            val from = tracks.indexOfFirst { it.id == track.id }
            if (from > 0) onReorder(track.id, from, from - 1, tracks.map { it.id })
        },
        onMoveDown = { track ->
            val from = tracks.indexOfFirst { it.id == track.id }
            if (from in 0 until tracks.lastIndex) onReorder(track.id, from, from + 1, tracks.map { it.id })
        },
        onReorder = onReorder,
        headerContent = headerContent,
        semanticScrollMemory = scrollMemory,
    )
}

@Composable
private fun PlaylistTracksListLegacy(
    tracks: List<Track>,
    density: PlaylistTrackDensity,
    activeTrackId: String?,
    activeTrackPlaying: Boolean,
    removeEnabled: Boolean,
    moveEnabled: Boolean,
    onRemoveClick: (Track) -> Unit,
    onTrackClick: (Track) -> Unit,
    onMoveUp: (Track) -> Unit,
    onMoveDown: (Track) -> Unit,
    onReorder: (String, Int, Int, List<String>) -> Unit,
    headerContent: (@Composable () -> Unit)? = null,
    semanticScrollMemory: org.michimusic.mobile.ui.components.UI9ScrollMemory? = null,
) {
    val headerItemCount = if (headerContent != null) 1 else 0
    val listState = rememberLazyListState()
    val visibleIds = remember(tracks) { tracks.map { it.id } }
    // Local CachedPlaylist persists distinct trackIds; this is a defensive UI key,
    // not a fake PlaylistEntryEntity.entryId or permission to reorder duplicates.
    val rowKeys = remember(tracks) { playlistVisualOccurrenceKeys(tracks) }
    val uniqueVisibleIds = remember(visibleIds) { visibleIds.size == visibleIds.toSet().size }
    var activeId by remember(visibleIds) { mutableStateOf<String?>(null) }
    var fromIndex by remember(visibleIds) { mutableIntStateOf(-1) }
    var targetIndex by remember(visibleIds) { mutableIntStateOf(-1) }
    var verticalShift by remember(visibleIds) { mutableFloatStateOf(0f) }
    var dragViewportY by remember(visibleIds) { mutableFloatStateOf(0f) }
    var dragStartCenter by remember(visibleIds) { mutableFloatStateOf(0f) }
    var dragEdge by remember(visibleIds) { mutableIntStateOf(0) }
    var autoscrollTicks by remember(visibleIds) { mutableIntStateOf(0) }
    val thresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
    val autoscrollStepPx = with(LocalDensity.current) { 8.dp.toPx() }

    val dragScope = androidx.compose.runtime.rememberCoroutineScope()
    var autoscrollJob by remember(visibleIds) { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun resetDrag() {
        activeId = null
        fromIndex = -1
        targetIndex = -1
        verticalShift = 0f
        dragEdge = 0
        autoscrollTicks = 0
        autoscrollJob?.cancel()
        autoscrollJob = null
    }

    fun recomputeDragTarget() {
        if (activeId == null) return
        val layout = listState.layoutInfo
        val center = dragViewportY
        val destination = layout.visibleItemsInfo
            .filter { it.key != "playlist_detail_chrome" }
            .minByOrNull { kotlin.math.abs(it.offset + it.size / 2f - center) }
        val destinationIndex = destination?.index?.minus(headerItemCount)
        dragEdge = when {
            center < layout.viewportStartOffset + thresholdPx -> -1
            center > layout.viewportEndOffset - thresholdPx -> 1
            else -> 0
        }
        if (destinationIndex != null && destinationIndex in tracks.indices) {
            // Project the hold duration into rows without scrolling the list:
            // scrolling during the press disposes the row that owns the pointer.
            val projected = (autoscrollTicks / 12) * dragEdge
            targetIndex = (destinationIndex + projected).coerceIn(0, tracks.lastIndex)
        }
    }

    fun startAutoscrollIfNeeded() {
        if (dragEdge == 0 || autoscrollJob?.isActive == true) return
        autoscrollJob = dragScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            while (isActive && activeId != null) {
                if (dragEdge == 0) break
                autoscrollTicks += 1
                recomputeDragTarget()
                kotlinx.coroutines.delay(16L)
            }
        }
    }

    // Recompute the destination while autoscroll advances without new pointer
    // events; otherwise the commit targets a stale pre-scroll row.
    fun updateDragTarget() {
        recomputeDragTarget()
        startAutoscrollIfNeeded()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("playlist_detail_track_list"),
            verticalArrangement = Arrangement.spacedBy(playlistTrackLayout(density).gapDp.dp),
        ) {
            if (headerContent != null) {
                item(key = "playlist_detail_chrome") {
                    headerContent()
                }
            }
            itemsIndexed(tracks, key = { index, _ -> rowKeys[index] }) { index, track ->
                val rowKey = rowKeys[index]
                val draggingThis = activeId == track.id
                val dragModifier = if (moveEnabled && tracks.size > 1 && uniqueVisibleIds) {
                    Modifier.pointerInput(track.id, visibleIds) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                if (activeId == null) {
                                    activeId = track.id
                                    fromIndex = index
                                    targetIndex = index
                                    verticalShift = 0f
                                    val info = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == rowKey }
                                    dragStartCenter = info?.let { it.offset + it.size / 2f } ?: 0f
                                    dragViewportY = dragStartCenter
                                }
                            },
                            onDrag = { change, amount ->
                                if (activeId != track.id) return@detectDragGesturesAfterLongPress
                                change.consume()
                                verticalShift += amount.y
                                val rowInfo = listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.key == rowKey }
                                dragViewportY = rowInfo?.let { it.offset + change.position.y }
                                    ?: (dragViewportY + amount.y)
                                updateDragTarget()
                            },
                            onDragEnd = {
                                // Recompute with the ticks already observed. Never start
                                // autoscroll here: even if a resize or IME change flipped
                                // the edge state after the last loop iteration, the commit
                                // must not gain a tick after the pointer is gone.
                                recomputeDragTarget()
                                val origin = fromIndex
                                val destination = targetIndex
                                val id = activeId
                                resetDrag()
                                if (id == track.id && origin in tracks.indices &&
                                    destination in tracks.indices && origin != destination
                                ) onReorder(id, origin, destination, visibleIds)
                            },
                            onDragCancel = { resetDrag() },
                        )
                    }
                } else Modifier
                PlaylistTrackRow(
                    track,
                    density = density,
                    isObservedActive = track.id == activeTrackId,
                    isObservedPlaying = track.id == activeTrackId && activeTrackPlaying,
                    removeEnabled = removeEnabled,
                    moveEnabled = moveEnabled,
                    canMoveUp = index > 0,
                    canMoveDown = index < tracks.lastIndex,
                    onRemoveClick = { onRemoveClick(track) },
                    onClick = { if (activeId == null) onTrackClick(track) },
                    onMoveUp = { onMoveUp(track) },
                    onMoveDown = { onMoveDown(track) },
                    semanticScrollMemory = semanticScrollMemory,
                    semanticOrder = visibleIds,
                    dragModifier = dragModifier
                        .graphicsLayer {
                            scaleX = if (draggingThis) 1.018f else 1f
                            scaleY = if (draggingThis) 1.018f else 1f
                            alpha = if (draggingThis) 0.97f else 1f
                            shadowElevation = if (draggingThis) 12.dp.toPx() else 0f
                            shape = RoundedCornerShape(16.dp)
                        }
                        .zIndex(if (draggingThis) 2f else 0f),
                    dropTarget = activeId != null && targetIndex == index && !draggingThis,
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }

        // Read layoutInfo only while a drag is active: a composition-level read
        // during ordinary scrolling would recompose this list on every frame.
        val shownDestination = if (activeId == null) {
            null
        } else {
            val composedTrackIndices = listState.layoutInfo.visibleItemsInfo
                .filter { it.key != "playlist_detail_chrome" }
                .map { it.index - headerItemCount }
                .toSet()
            targetIndex.takeIf { it in tracks.indices && it !in composedTrackIndices }
        }
        if (shownDestination != null) {
            // The projected hold can outrun the composed rows: show the row a
            // release will actually commit instead of an invisible target.
            Text(
                text = "Soltar en: ${tracks[shownDestination].title}",
                color = PureWhite,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .background(AeroGraphite, RoundedCornerShape(12.dp))
                    .border(0.65.dp, GlassBorderLow, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("playlist_detail_drop_destination"),
            )
        }
    }
}

@Composable
private fun PlaylistTrackRow(
    track: Track,
    density: PlaylistTrackDensity,
    isObservedActive: Boolean,
    isObservedPlaying: Boolean,
    removeEnabled: Boolean,
    moveEnabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onRemoveClick: () -> Unit,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    semanticScrollMemory: org.michimusic.mobile.ui.components.UI9ScrollMemory?,
    semanticOrder: List<String>,
    dragModifier: Modifier = Modifier,
    dropTarget: Boolean = false,
) {
    var showTrackMenu by remember { mutableStateOf(false) }
    val rowLayout = playlistTrackLayout(density)
    val emphasis = playlistRowEmphasis(isObservedActive, isObservedPlaying, dropTarget)
    val dropOutline = if (emphasis == PlaylistRowEmphasis.DROP_TARGET) {
        playlistRowOutline(emphasis, highContrast = LocalVisualPreferences.current.highContrast)
    } else null
    val latestSemanticOwner = androidx.compose.runtime.rememberUpdatedState(semanticScrollMemory)
    val latestSemanticOrder = androidx.compose.runtime.rememberUpdatedState(semanticOrder)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(dragModifier)
            .semantics {
                if (moveEnabled && (canMoveUp || canMoveDown)) {
                    customActions = buildList {
                        if (canMoveUp) add(CustomAccessibilityAction("Mover ${track.title} arriba") {
                            if (latestSemanticOwner.value !== semanticScrollMemory ||
                                latestSemanticOrder.value != semanticOrder) {
                                false
                            } else {
                                onMoveUp()
                                true
                            }
                        })
                        if (canMoveDown) add(CustomAccessibilityAction("Mover ${track.title} abajo") {
                            if (latestSemanticOwner.value !== semanticScrollMemory ||
                                latestSemanticOrder.value != semanticOrder) {
                                false
                            } else {
                                onMoveDown()
                                true
                            }
                        })
                    }
                }
            }
            .then(
                dropOutline?.let { outline ->
                    Modifier.border(
                        outline.widthDp.dp,
                        outline.tint,
                        RoundedCornerShape(12.dp),
                    )
                } ?: Modifier,
            )
            // Only the active row gets a faint surface; the list remains a
            // musical list, not a stack of independent cards.
            .background(
                if (emphasis != PlaylistRowEmphasis.NONE) {
                    AeroGraphite.copy(alpha = 0.52f)
                } else {
                    Color.Transparent
                },
            )
            .clickable(onClick = onClick)
            .testTag("playlist_detail_track_${track.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = rowLayout.verticalPaddingDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isObservedActive) {
                Box(
                    Modifier
                        .width(2.dp)
                        .height(38.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(
                            TertiaryCyan.copy(alpha = if (isObservedPlaying) 1f else 0.55f),
                        ),
                )
            }
            AlbumArtView(
                coverStyle = coverStyleFor(track.coverId.ifEmpty { track.title }),
                imageModel = track.coverId,
                fallbackMediaUri = track.filepath,
                modifier = Modifier
                    .size(rowLayout.artworkDp.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = PureWhite,
                    maxLines = if (density == PlaylistTrackDensity.EXPANDED) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = if (density == PlaylistTrackDensity.EXPANDED) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (density == PlaylistTrackDensity.EXPANDED &&
                    (track.album.isNotBlank() || track.format.isNotBlank())) {
                    Text(
                        listOfNotNull(track.album.takeIf { it.isNotBlank() },
                            track.format.takeIf { it.isNotBlank() }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isObservedActive) {
                Icon(
                    Icons.Filled.GraphicEq,
                    contentDescription = if (isObservedPlaying) {
                        "Sonando ahora: ${track.title}"
                    } else {
                        "Pista actual en pausa: ${track.title}"
                    },
                    tint = TertiaryCyan,
                    modifier = Modifier.size(16.dp)
                        .testTag("playlist_detail_track_active_${track.id}"),
                )
            }

            // Secondary reorder action, tucked behind a small overflow menu so it doesn't
            // compete visually with tap-to-play or the existing remove action.
            Box {
                MichiIconAction(
                    icon = Icons.Filled.MoreVert,
                    contentDescription = "Más opciones para ${track.title}",
                    onClick = { showTrackMenu = true },
                    tint = TextMuted,
                    iconSize = 18.dp,
                    minTargetSize = MichiSpacing.minTouchTarget,
                    testTag = "playlist_detail_track_options_${track.id}",
                )

                DropdownMenu(
                    expanded = showTrackMenu,
                    onDismissRequest = { showTrackMenu = false },
                    modifier = Modifier
                        .aeroMenuTopLight(LocalVisualPreferences.current.highContrast)
                        .testTag("playlist_detail_track_menu_${track.id}"),
                ) {
                    DropdownMenuItem(
                        text = { Text("Mover arriba") },
                        leadingIcon = {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = TextMuted)
                        },
                        enabled = canMoveUp && moveEnabled,
                        onClick = {
                            showTrackMenu = false
                            onMoveUp()
                        },
                        modifier = Modifier.testTag("playlist_detail_move_up_${track.id}"),
                    )
                    DropdownMenuItem(
                        text = { Text("Mover abajo") },
                        leadingIcon = {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = TextMuted)
                        },
                        enabled = canMoveDown && moveEnabled,
                        onClick = {
                            showTrackMenu = false
                            onMoveDown()
                        },
                        modifier = Modifier.testTag("playlist_detail_move_down_${track.id}"),
                    )
                    // UI5: one 48dp overflow target instead of two trailing targets.
                    // Removing still invokes the original confirmation dialog callback.
                    DropdownMenuItem(
                        text = { Text("Quitar de la playlist") },
                        leadingIcon = {
                            Icon(Icons.Filled.Delete, contentDescription = null, tint = TextMuted)
                        },
                        enabled = removeEnabled,
                        onClick = {
                            showTrackMenu = false
                            onRemoveClick()
                        },
                        modifier = Modifier.testTag("playlist_detail_remove_track_${track.id}"),
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.75.dp, color = AeroHairline)
    }
}

@Composable
private fun EmptyPlaylistState(onAddTracks: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp)
            .testTag("playlist_detail_empty_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.QueueMusic,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Esta playlist todavía no tiene canciones",
            style = MaterialTheme.typography.titleMedium,
            color = PureWhite,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Añade canciones de tu biblioteca para empezar.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(16.dp))
        AeroActionButton(
            label = "Añadir canciones",
            onClick = onAddTracks,
            icon = Icons.Filled.Add,
            kind = AeroActionKind.Primary,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("playlist_detail_empty_add_tracks"),
        )
    }
}

@Composable
private fun PlaylistNotFoundState() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("playlist_detail_not_found_state"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Filled.SearchOff,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "No pudimos encontrar esta playlist",
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite,
            )
            Text(
                text = "Puede que haya sido eliminada",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
        }
    }
}

@Composable
private fun PlaylistErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("playlist_detail_error_state"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Filled.SearchOff,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Error al cargar la playlist",
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            Spacer(Modifier.height(16.dp))
            androidx.compose.material3.Button(
                onClick = onRetry,
                modifier = Modifier.testTag("playlist_detail_retry_button"),
            ) {
                Text("Reintentar")
            }
        }
    }
}
