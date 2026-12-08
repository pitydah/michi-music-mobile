package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.ui.components.ui9RowClickable
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import org.michimusic.mobile.ui.components.UI9ScrollMemory
import org.michimusic.mobile.ui.components.UI9ScrollKeys
import org.michimusic.mobile.ui.components.rememberUI9ScrollMemory
import org.michimusic.mobile.ui.components.rememberUI9AnchoredListState
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val trackScrollMemory = rememberUI9ScrollMemory("playlist-detail:$playlistId")
    val uiState by viewModel.selectedPlaylistState.collectAsStateWithLifecycle()
    val availableTracks by viewModel.availableTracks.collectAsStateWithLifecycle()
    val isLoadingAvailableTracks by viewModel.isLoadingAvailableTracks.collectAsStateWithLifecycle()
    val isAddingTracks by viewModel.isAddingTracks.collectAsStateWithLifecycle()
    val addTracksError by viewModel.addTracksError.collectAsStateWithLifecycle()
    val isRemovingTrack by viewModel.isRemovingTrack.collectAsStateWithLifecycle()
    val isDeletingPlaylist by viewModel.isDeletingPlaylist.collectAsStateWithLifecycle()
    val isRenamingPlaylist by viewModel.isRenamingPlaylist.collectAsStateWithLifecycle()
    val isReorderingTrack by viewModel.isReorderingTrack.collectAsStateWithLifecycle()

    var appendPrompt by remember(playlistId) { mutableStateOf<org.michimusic.data.repository.UI9PlaylistEditSnapshot?>(null) }
    var editPrompt by remember(playlistId) { mutableStateOf<UI9PlaylistEditPrompt?>(null) }
    var visualSession by remember(playlistId) { mutableStateOf<UI9VisualEditSession?>(null) }
    fun currentPlaylist() = (viewModel.selectedPlaylistState.value as? PlaylistDetailUiState.Found)?.playlist
        ?.takeIf { it.id == playlistId }
    fun openAppend() {
        if (appendPrompt != null || editPrompt != null || visualSession != null) return
        val item = currentPlaylist() ?: return
        appendPrompt = org.michimusic.data.repository.UI9PlaylistEditSnapshot(item.id, item.name, item.trackCount, item.trackIds)
        viewModel.loadAvailableTracks()
    }
    fun openEdit(kind: UI9PlaylistEditKind, track: Track? = null) {
        if (editPrompt != null || appendPrompt != null || visualSession != null) return
        val item = currentPlaylist() ?: return
        val prompt = UI9PlaylistEditPrompt(item, kind, track)
        if (prompt.matches(item)) editPrompt = prompt
    }
    var optionsMenu by remember(playlistId) { mutableStateOf<org.michimusic.mobile.ui.components.UI9MenuLease<org.michimusic.mobile.ui.components.UI9PlaylistMenuIdentity>?>(null) }
    fun optionIdentity(item: org.michimusic.mobile.screens.PlaylistItem) = org.michimusic.mobile.ui.components.UI9PlaylistMenuIdentity(
        item.id, item.name, item.trackCount, item.trackIds.toList())
    fun claimOptions(expected: org.michimusic.mobile.ui.components.UI9MenuLease<org.michimusic.mobile.ui.components.UI9PlaylistMenuIdentity>): Boolean {
        if (optionsMenu !== expected) return false
        optionsMenu = null
        return currentPlaylist()?.let(::optionIdentity) == expected.identity
    }
    LaunchedEffect(uiState, optionsMenu) {
        val owner = optionsMenu
        if (owner != null && currentPlaylist()?.let(::optionIdentity) != owner.identity && optionsMenu === owner) optionsMenu = null
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val appContext = LocalContext.current.applicationContext
    val visualStore = remember(appContext) { PlaylistVisualStore(appContext) }
    val visualScope = rememberCoroutineScope()
    val reserveReorderFeedback = org.michimusic.mobile.ui.components.rememberUI9OutcomeAdmission()
    val reserveSelectionFeedback = org.michimusic.mobile.ui.components.rememberUI9OutcomeAdmission()
    val selectionOwner = remember(playlistId) { org.michimusic.mobile.playback.UI9NoticeLease() }
    var selectionNoticeJob by remember(playlistId) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    androidx.compose.runtime.DisposableEffect(selectionOwner) {
        onDispose { selectionOwner.retire(); selectionNoticeJob?.cancel() }
    }
    fun playPlaylistSelection(tracks: List<Track>, index: Int) {
        selectionNoticeJob?.cancel()
        selectionNoticeJob = null
        if (sessionManager != null) {
            selectionOwner.retire()
            sessionManager.playQueue(tracks, index)
            return
        }
        val attempt = selectionOwner.begin()
        val finish = reserveSelectionFeedback()
        audioController.playQueueWithFeedback(tracks, index) { receipt ->
            if (selectionOwner.finish(attempt) && receipt.isCurrent()) {
                finish(org.michimusic.mobile.playback.ui9SelectionReceiptFeedback(receipt.result))
                selectionNoticeJob = visualScope.launch {
                    if (selectionOwner.current(attempt) && receipt.isCurrent())
                        snackbarHostState.showSnackbar(org.michimusic.mobile.playback.ui9SelectionReceiptNotice(receipt.result))
                }
            } else finish(null)
        }
    }
    var reorderAttempt by remember(playlistId) { mutableStateOf<Any?>(null) }
    androidx.compose.runtime.DisposableEffect(playlistId) {
        onDispose { reorderAttempt = null }
    }
    fun reorderWithFeedback(trackId: String, from: Int, to: Int, visibleIds: List<String>) {
        if (reorderAttempt != null || viewModel.isReorderingTrack.value || currentPlaylist() == null) return
        val attempt = Any()
        reorderAttempt = attempt
        val finish = reserveReorderFeedback()
        viewModel.moveTrackToPosition(playlistId, trackId, from, to, visibleIds) { result ->
            if (reorderAttempt !== attempt || currentPlaylist() == null) {
                finish(null)
                return@moveTrackToPosition
            }
            reorderAttempt = null
            finish(org.michimusic.mobile.playback.ui9PlaylistReorderFeedback(result))
            visualScope.launch {
                snackbarHostState.showSnackbar(org.michimusic.mobile.playback.ui9PlaylistReorderNotice(result))
            }
        }
    }
    val visualRevision by PlaylistVisualStore.revision.collectAsStateWithLifecycle()
    var visualLoaded by remember(playlistId) { mutableStateOf(false) }
    var visualState by remember(playlistId) { mutableStateOf(PlaylistVisualState()) }
    var trackDensity by remember { mutableStateOf(PlaylistTrackDensity.COMPACT) }
    // Observability, not the last tap: the row marker follows the real player/session.
    val activePlayback = if (sessionManager != null) {
        val session by sessionManager.sessionState.collectAsStateWithLifecycle()
        val local by audioController.state.collectAsStateWithLifecycle()
        org.michimusic.mobile.playback.resolvePlaybackPresentation(session, local)
    } else null
    val activeTrack = activePlayback?.currentTrack
    LaunchedEffect(playlistId, visualRevision) {
        visualLoaded = false
        try {
            visualState = visualStore.read(playlistId)
            visualLoaded = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            snackbarHostState.showSnackbar("No se pudo leer la apariencia de la playlist")
        }
    }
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
                        val identity = (uiState as? PlaylistDetailUiState.Found)?.playlist?.takeIf { it.id == playlistId }?.let(::optionIdentity)
                        MichiIconAction(
                            icon = Icons.Filled.MoreVert,
                            contentDescription = "Más opciones",
                            enabled = identity != null && editPrompt == null,
                            gestureIdentity = identity,
                            onClick = {
                                if (identity != null && currentPlaylist()?.let(::optionIdentity) == identity) {
                                    optionsMenu = org.michimusic.mobile.ui.components.ui9OpenMenu(optionsMenu, identity)
                                }
                            },
                            tint = PureWhite,
                            iconSize = 22.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "playlist_detail_options_button",
                        )

                        val owner = optionsMenu?.takeIf { it.identity == identity }
                        if (owner != null) androidx.compose.runtime.key(owner) {
                            androidx.compose.runtime.DisposableEffect(owner) {
                                onDispose { if (optionsMenu === owner) optionsMenu = null }
                            }
                            DropdownMenu(
                                expanded = true,
                                onDismissRequest = { if (optionsMenu === owner) optionsMenu = null },
                                modifier = Modifier
                                    .aeroMenuTopLight(LocalVisualPreferences.current.highContrast)
                                    .testTag("playlist_detail_options_menu"),
                            ) {
                                org.michimusic.mobile.ui.components.UI9TouchScope {
                                    Column {
                                        val rename = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(owner, "rename"))
                                        val appearance = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(owner, "appearance"))
                                        val pinned = visualState.pinned
                                        val pin = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(owner, "pin", pinned))
                                        val delete = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(owner, "delete"))
                                        DropdownMenuItem(
                                            text = { Text("Renombrar") },
                                            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null, tint = TextMuted) },
                                            onClick = { rename.dispatch { if (claimOptions(owner)) openEdit(UI9PlaylistEditKind.RENAME) } },
                                            enabled = rename.enabled,
                                            modifier = Modifier.then(rename.modifier).testTag("playlist_detail_rename_menu_item"),
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Editar apariencia de playlist") },
                                            leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null, tint = TextMuted) },
                                            onClick = { appearance.dispatch {
                                                if (claimOptions(owner) && visualSession == null && appendPrompt == null && editPrompt == null) {
                                                    if (visualLoaded) currentPlaylist()?.let { visualSession = UI9VisualEditSession(it, visualState) }
                                                    else visualScope.launch { snackbarHostState.showSnackbar("La apariencia todavía no está disponible") }
                                                }
                                            } },
                                            enabled = appearance.enabled,
                                            modifier = Modifier.then(appearance.modifier).testTag("playlist_detail_edit_visual"),
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (pinned) "Quitar fijación" else "Fijar playlist") },
                                            onClick = { pin.dispatch {
                                                if (claimOptions(owner) && visualState.pinned == pinned) visualScope.launch {
                                                    visualStore.setPinned(playlistId, !pinned)
                                                    visualState = visualStore.read(playlistId)
                                                }
                                            } },
                                            enabled = pin.enabled,
                                            modifier = Modifier.then(pin.modifier).testTag("playlist_detail_pin"),
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Eliminar playlist") },
                                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = TextMuted) },
                                            onClick = { delete.dispatch { if (claimOptions(owner)) openEdit(UI9PlaylistEditKind.DELETE) } },
                                            enabled = delete.enabled,
                                            modifier = Modifier.then(delete.modifier).testTag("playlist_detail_delete_menu_item"),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    MichiIconAction(
                        icon = Icons.Filled.Add,
                        contentDescription = "Añadir canciones",
                        enabled = appendPrompt == null && currentPlaylist() != null,
                        onClick = { openAppend() },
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
                                onPlay = { playPlaylistSelection(playableQueue, 0) },
                                onShuffle = {
                                    val shuffled = playableQueue.shuffled()
                                    playPlaylistSelection(shuffled, 0)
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
                            EmptyPlaylistState(
                                onAddTracks = { openAppend() },
                            )
                        }
                    }

                    if (!hasTracks) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                            .testTag("ui9_empty_playlist_viewport")) { detailChrome() }
                    } else if (veryCompact) {
                        // One scroll authority: the chrome scrolls away as the
                        // first list item, so even landscape + 2x font keeps the
                        // tracks and their controls reachable.
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            PlaylistTracksList(
                                tracks = playableQueue,
                                scrollMemory = trackScrollMemory,
                                density = trackDensity,
                                activeTrack = activeTrack,
                                activeTrackPlaying = activePlayback?.isPlaying == true,
                                removeEnabled = !isRemovingTrack,
                                moveEnabled = !isReorderingTrack,
                                onRemoveClick = { track -> openEdit(UI9PlaylistEditKind.REMOVE, track) },
                                onTrackClick = { rowIndex, track ->
                                    val index = playlistPlaybackIndex(playableQueue, rowIndex, track)
                                    if (index != null) {
                                        playPlaylistSelection(playableQueue, index)
                                    }
                                },
                                onReorder = { trackId, from, to, visibleIds ->
                                    reorderWithFeedback(trackId, from, to, visibleIds)
                                },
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
                            PlaylistTracksList(
                                tracks = playableQueue,
                                scrollMemory = trackScrollMemory,
                                density = trackDensity,
                                activeTrack = activeTrack,
                                activeTrackPlaying = activePlayback?.isPlaying == true,
                                removeEnabled = !isRemovingTrack,
                                moveEnabled = !isReorderingTrack,
                                onRemoveClick = { track -> openEdit(UI9PlaylistEditKind.REMOVE, track) },
                                onTrackClick = { rowIndex, track ->
                                    val index = playlistPlaybackIndex(playableQueue, rowIndex, track)
                                    if (index != null) {
                                        playPlaylistSelection(playableQueue, index)
                                    }
                                },
                                onReorder = { trackId, from, to, visibleIds ->
                                    reorderWithFeedback(trackId, from, to, visibleIds)
                                },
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

        visualSession?.let { editor ->
            UI9OwnedPlaylistVisualEditor(
                session = editor,
                store = visualStore,
                isCurrentOwner = { visualSession === editor },
                isTargetCurrent = { editor.matches(currentPlaylist()) },
                targetPresent = editor.matches((uiState as? PlaylistDetailUiState.Found)?.playlist),
                onDismiss = { if (visualSession === editor) visualSession = null },
                onSuccess = { visualScope.launch { snackbarHostState.showSnackbar("Apariencia actualizada") } },
            )
        }

        appendPrompt?.let { prompt ->
            androidx.compose.runtime.key(prompt) {
            AddTracksDialog(
                availableTracks = pickableTracks,
                isLoadingTracks = isLoadingAvailableTracks,
                isSaving = isAddingTracks,
                onConfirm = { selection, complete ->
                    val live = currentPlaylist()
                    if (appendPrompt !== prompt || live == null || !prompt.matches(live.id, live.name, live.trackCount, live.trackIds)) {
                        complete(org.michimusic.data.repository.UI9PlaylistEditResult.CONFLICT)
                    } else viewModel.confirmPlaylistEdit(prompt, org.michimusic.data.repository.UI9PlaylistEdit.Append(selection)) { result ->
                        if (appendPrompt === prompt) {
                            val delivered = complete(result)
                            if (delivered && result == org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED) {
                                visualScope.launch { snackbarHostState.showSnackbar("Canciones añadidas") }
                            }
                        }
                    }
                },
                onDismiss = { if (appendPrompt === prompt) appendPrompt = null },
            )
            }
        }

        editPrompt?.let { prompt ->
            UI9PlaylistEditDialog(prompt,
                current = { editPrompt === prompt && prompt.matches(currentPlaylist()) },
                ownerCurrent = { editPrompt === prompt },
                submit = { edit, result -> viewModel.confirmPlaylistEdit(prompt.expected, edit, result) },
                onDismiss = { if (editPrompt === prompt) editPrompt = null },
                onSuccess = {
                    if (editPrompt === prompt) {
                        editPrompt = null
                        if (prompt.kind == UI9PlaylistEditKind.DELETE) {
                            visualScope.launch {
                                visualStore.clear(prompt.expected.id)
                                onBack()
                            }
                        }
                    }
                })
        }
    }
}

@Composable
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
    headerContent: (@Composable () -> Unit)? = null,
    scrollMemory: UI9ScrollMemory = rememberUI9ScrollMemory("playlist-tracks"),
) {
    val headerItemCount = if (headerContent != null) 1 else 0
    val visibleIds = remember(tracks) { tracks.map { it.id } }
    // Local CachedPlaylist persists distinct trackIds; visual ordinals are not persistent IDs.
    val rowKeys = remember(tracks) { playlistVisualOccurrenceKeys(tracks) }
    val scrollKeys = remember(rowKeys, headerItemCount) {
        UI9ScrollKeys.from((if (headerItemCount == 1) listOf("playlist_detail_chrome") else emptyList()) +
            rowKeys + "playlist_detail_bottom")
    }
    val listState = rememberUI9AnchoredListState(scrollMemory, scrollKeys, tracks.isNotEmpty())
    val rows = remember(tracks, rowKeys) { ui9PlaylistRows(tracks, rowKeys) }
    val observedIndex = remember(tracks, activeTrack) {
        activeTrack?.let { safeSearchQueueTrackIndex(tracks, it) }
    }
    val uniqueVisibleIds = remember(rows) { ui9PlaylistOrderEligible(rows) }
    val revision = remember(scrollMemory, rows, headerItemCount, density, moveEnabled) { Any() }
    val currentRevision by androidx.compose.runtime.rememberUpdatedState(revision)
    val latestRows by androidx.compose.runtime.rememberUpdatedState(rows)
    val latestClick by androidx.compose.runtime.rememberUpdatedState(onTrackClick)
    val latestReorder by androidx.compose.runtime.rememberUpdatedState(onReorder)
    val latestMoveEnabled by androidx.compose.runtime.rememberUpdatedState(moveEnabled)
    var activeId by remember(revision) { mutableStateOf<String?>(null) }
    var fromIndex by remember(revision) { mutableIntStateOf(-1) }
    var targetIndex by remember(revision) { mutableIntStateOf(-1) }
    var verticalShift by remember(revision) { mutableFloatStateOf(0f) }
    var dragCenter by remember(revision) { mutableFloatStateOf(0f) }
    var dragEdge by remember(revision) { mutableIntStateOf(0) }
    val gestureAuthority = org.michimusic.mobile.ui.components.rememberUI9GestureAuthority()
    var dragPermit by remember(revision) { mutableStateOf<org.michimusic.mobile.ui.components.UI9GesturePermit?>(null) }
    val thresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
    val autoscrollStepPx = with(LocalDensity.current) { 8.dp.toPx() }

    fun resetDrag() {
        dragPermit?.abandon()
        dragPermit = null
        activeId = null
        fromIndex = -1
        targetIndex = -1
        verticalShift = 0f
        dragCenter = 0f
        dragEdge = 0
    }

    fun updateDestination(fallbackShift: Float) {
        val owner = activeId ?: return
        val layout = listState.layoutInfo
        val geometry = layout.visibleItemsInfo.mapNotNull { item ->
            val row = item.index - headerItemCount
            if (row !in rows.indices || item.key != rows[row].key) null
            else UI9PlaylistDragRow(row, rows[row].key, item.offset + item.size / 2f)
        }
        val result = ui9PlaylistDragGeometry(owner, dragCenter, fallbackShift, geometry,
            layout.viewportStartOffset.toFloat(), layout.viewportEndOffset.toFloat(), thresholdPx)
        verticalShift = result.translation
        targetIndex = result.destination ?: -1
        dragEdge = result.edge
    }

    // Re-evaluate the drop target on every consumed scroll, even with a stationary finger.
    LaunchedEffect(revision, activeId, dragEdge, listState) {
        val owner = activeId ?: return@LaunchedEffect
        while (isActive && currentRevision === revision && activeId == owner && dragEdge != 0) {
            if (dragPermit?.current() != true) { resetDrag(); break }
            val consumed = listState.scrollBy(dragEdge * autoscrollStepPx)
            if (currentRevision !== revision || activeId != owner) break
            if (dragPermit?.current() != true) { resetDrag(); break }
            updateDestination(verticalShift + consumed)
            if (consumed == 0f) break
            delay(16)
        }
    }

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
            val row = rows[index]
            val draggingThis = activeId == row.key
            // The long-press owner must remain composed after autoscroll passes it.
            val pinnable = androidx.compose.ui.layout.LocalPinnableContainer.current
            val dragModifier = if (moveEnabled && tracks.size > 1 && uniqueVisibleIds && pinnable != null) {
                Modifier.pointerInput(row, revision, pinnable, gestureAuthority) {
                    var pin: androidx.compose.ui.layout.PinnableContainer.PinnedHandle? = null
                    fun releasePin() {
                        val handle = pin
                        pin = null
                        handle?.release()
                    }
                    try {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                if (activeId == null && currentRevision === revision) {
                                    val origin = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                                        it.key == row.key && it.index - headerItemCount == index
                                    }
                                    val permit = gestureAuthority.capture()
                                    if (origin != null && permit?.reserve() == true) {
                                        dragPermit = permit
                                        pin = pinnable.pin()
                                        activeId = row.key
                                        fromIndex = index
                                        targetIndex = index
                                        verticalShift = 0f
                                        dragCenter = origin.offset + origin.size / 2f
                                    }
                                }
                            },
                            onDrag = { change, amount ->
                                if (pin == null || activeId != row.key || currentRevision !== revision || dragPermit?.current() != true) {
                                    if (pin != null && activeId == row.key) resetDrag()
                                    releasePin()
                                    return@detectDragGesturesAfterLongPress
                                }
                                change.consume()
                                dragCenter += amount.y
                                updateDestination(verticalShift + amount.y)
                            },
                            onDragEnd = {
                                try {
                                    if (pin != null && activeId == row.key) {
                                        // Use the last measured viewport, not a destination cached before scroll.
                                        updateDestination(verticalShift)
                                        val origin = fromIndex
                                        val destination = targetIndex
                                        val committed = dragPermit?.finish() == true
                                        resetDrag()
                                        if (committed && currentRevision === revision && ui9PlaylistDropAllowed(rows, latestRows,
                                                row.key, origin, destination)) {
                                            latestReorder(track.id, origin, destination, visibleIds)
                                        }
                                    }
                                } finally {
                                    releasePin()
                                }
                            },
                            onDragCancel = {
                                if (pin != null && activeId == row.key) resetDrag()
                                releasePin()
                            },
                        )
                    } finally {
                        // pointerInput cancellation/disposal must not leak a pinned lazy item.
                        if (pin != null && activeId == row.key) resetDrag()
                        releasePin()
                    }
                }
            } else Modifier
            // Recreate the clickable node when this occurrence or its index changes.
            // Keep the native clickable semantics, ripple, keyboard and scroll cancellation.
            androidx.compose.runtime.key(row, index) {
                fun moveStep(step: Int, semantic: Boolean): Boolean {
                    if (!latestMoveEnabled || activeId != null || currentRevision !== revision) return false
                    val destination = ui9PlaylistStep(rows, latestRows, row.key, index, step) ?: return false
                    if (semantic && !gestureAuthority.semantic()) return false
                    latestReorder(track.id, index, destination, visibleIds)
                    return true // admitted, not persisted
                }
                PlaylistTrackRow(
                    track,
                    gestureIdentity = listOf(revision, row.key, ui9RenderedTrackEvidence(track)),
                    density = density,
                    isObservedActive = index == observedIndex,
                    isObservedPlaying = index == observedIndex && activeTrackPlaying,
                    removeEnabled = removeEnabled,
                    moveEnabled = moveEnabled && uniqueVisibleIds && activeId == null,
                    canMoveUp = index > 0,
                    canMoveDown = index < rows.lastIndex,
                    onRemoveClick = { if (currentRevision === revision) onRemoveClick(track) },
                    onClick = {
                        if (activeId == null && latestRows.getOrNull(index) == row) latestClick(index, track)
                    },
                    onMoveUp = { moveStep(-1, false) },
                    onMoveDown = { moveStep(1, false) },
                    onSemanticMove = { step -> moveStep(step, true) },
                    dragModifier = dragModifier
                        .graphicsLayer {
                            translationY = if (draggingThis) verticalShift else 0f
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
        }
        item(key = "playlist_detail_bottom") { Spacer(Modifier.height(24.dp)) }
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
    onSemanticMove: (Int) -> Boolean,
    dragModifier: Modifier = Modifier,
    dropTarget: Boolean = false,
    gestureIdentity: Any = ui9RenderedTrackEvidence(track),
) {
    var menu by remember(gestureIdentity) { mutableStateOf<org.michimusic.mobile.ui.components.UI9MenuLease<Any>?>(null) }
    val rowLayout = playlistTrackLayout(density)
    val emphasis = playlistRowEmphasis(isObservedActive, isObservedPlaying, dropTarget)
    val dropOutline = if (emphasis == PlaylistRowEmphasis.DROP_TARGET) {
        playlistRowOutline(emphasis, highContrast = LocalVisualPreferences.current.highContrast)
    } else null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(dragModifier)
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
            .ui9RowClickable(gestureIdentity, onClick = onClick)
            .semantics {
                customActions = buildList {
                    if (moveEnabled && canMoveUp) add(CustomAccessibilityAction("Mover ${track.title} arriba") { onSemanticMove(-1) })
                    if (moveEnabled && canMoveDown) add(CustomAccessibilityAction("Mover ${track.title} abajo") { onSemanticMove(1) })
                }
            }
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
                    gestureIdentity = listOf(gestureIdentity, "more"),
                    onClick = { menu = org.michimusic.mobile.ui.components.ui9OpenMenu(menu, gestureIdentity) },
                    tint = TextMuted,
                    iconSize = 18.dp,
                    minTargetSize = MichiSpacing.minTouchTarget,
                    testTag = "playlist_detail_track_options_${track.id}",
                )

                val lease = menu
                if (lease != null) androidx.compose.runtime.key(lease) {
                fun consume(action: () -> Unit) {
                    if (org.michimusic.mobile.ui.components.ui9MenuCanClaim(menu, lease)) {
                        menu = null
                        action()
                    }
                }
                DropdownMenu(
                    expanded = true,
                    onDismissRequest = { consume {} },
                    modifier = Modifier
                        .aeroMenuTopLight(LocalVisualPreferences.current.highContrast)
                        .testTag("playlist_detail_track_menu_${track.id}"),
                ) {
                    org.michimusic.mobile.ui.components.UI9TouchScope {
                    Column {
                    val up = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(lease, "up"), canMoveUp && moveEnabled)
                    val down = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(lease, "down"), canMoveDown && moveEnabled)
                    val remove = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(lease, "remove"), removeEnabled)
                    DropdownMenuItem(
                        text = { Text("Mover arriba") },
                        leadingIcon = {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = TextMuted)
                        },
                        enabled = canMoveUp && moveEnabled,
                        onClick = { up.dispatch { consume(onMoveUp) } },
                        modifier = Modifier.then(up.modifier).testTag("playlist_detail_move_up_${track.id}"),
                    )
                    DropdownMenuItem(
                        text = { Text("Mover abajo") },
                        leadingIcon = {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = TextMuted)
                        },
                        enabled = canMoveDown && moveEnabled,
                        onClick = { down.dispatch { consume(onMoveDown) } },
                        modifier = Modifier.then(down.modifier).testTag("playlist_detail_move_down_${track.id}"),
                    )
                    // UI5: one 48dp overflow target instead of two trailing targets.
                    // Removing still invokes the original confirmation dialog callback.
                    DropdownMenuItem(
                        text = { Text("Quitar de la playlist") },
                        leadingIcon = {
                            Icon(Icons.Filled.Delete, contentDescription = null, tint = TextMuted)
                        },
                        enabled = removeEnabled,
                        onClick = { remove.dispatch { consume(onRemoveClick) } },
                        modifier = Modifier.then(remove.modifier).testTag("playlist_detail_remove_track_${track.id}"),
                    )
                    }
                    }
                }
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
