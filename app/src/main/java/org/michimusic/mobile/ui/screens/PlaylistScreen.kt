package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.ui.components.UI9AnchoredLazyColumn
import org.michimusic.mobile.ui.components.rememberUI9ScrollMemory
import org.michimusic.mobile.ui.components.UI9MenuLease
import org.michimusic.mobile.ui.components.UI9PlaylistMenuIdentity
import org.michimusic.mobile.ui.components.ui9OpenMenu
import org.michimusic.mobile.ui.components.ui9MenuCanClaim
import org.michimusic.mobile.ui.components.UI9TouchScope
import org.michimusic.mobile.ui.components.rememberUI9RowGuard
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import org.michimusic.mobile.ui.components.AeroPremiumBackdrop
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import org.michimusic.mobile.ui.components.AeroActionButton
import org.michimusic.mobile.ui.components.AeroActionKind
import org.michimusic.mobile.ui.components.AeroFilterChip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koin.androidx.compose.koinViewModel
import org.michimusic.mobile.screens.PlaylistItem
import org.michimusic.mobile.screens.PlaylistsViewModel
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.CreatePlaylistDialog
import org.michimusic.mobile.ui.components.DeletePlaylistDialog
import org.michimusic.mobile.ui.components.RenamePlaylistDialog
import org.michimusic.mobile.ui.components.AeroCard
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.AeroGraphiteRaised

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistScreen(
    onNavigateToPlaylist: (String) -> Unit = {},
    viewModel: PlaylistsViewModel = koinViewModel(),
    audioController: org.michimusic.player.AudioController = org.koin.compose.koinInject(),
    sessionManager: org.michimusic.mobile.playback.PlaybackSessionManager? = null,
    historyDao: org.michimusic.data.cache.AppDao = org.koin.compose.koinInject(),
) {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isCreatingPlaylist by viewModel.isCreatingPlaylist.collectAsStateWithLifecycle()
    val createPlaylistError by viewModel.createPlaylistError.collectAsStateWithLifecycle()
    val isRenamingPlaylist by viewModel.isRenamingPlaylist.collectAsStateWithLifecycle()
    val isDeletingPlaylist by viewModel.isDeletingPlaylist.collectAsStateWithLifecycle()
    var createOwner by remember { mutableStateOf<org.michimusic.mobile.ui.components.UI9ModalGate?>(null) }
    var menuPlaylist by remember { mutableStateOf<UI9MenuLease<UI9PlaylistMenuIdentity>?>(null) }
    var editPrompt by remember { mutableStateOf<UI9PlaylistEditPrompt?>(null) }
    var appearanceTarget by remember { mutableStateOf<UI9VisualEditSession?>(null) }
    val appContext = LocalContext.current.applicationContext
    val visualStore = remember(appContext) { PlaylistVisualStore(appContext) }
    val visualRevision by PlaylistVisualStore.revision.collectAsStateWithLifecycle()
    var visualById by remember { mutableStateOf<Map<String, PlaylistVisualState>>(emptyMap()) }
    var catalogSort by remember { mutableStateOf(PlaylistCatalogSort.NAME) }
    // One visual preference only: classic stays the default, deck is opt-in.
    var cardsMode by rememberSaveable { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    val visualScope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(Unit) { viewModel.loadPlaylists() }
    LaunchedEffect(Unit) {
        catalogSort = visualStore.readCatalogSort()
        visualStore.pruneOrphanPrivateImages()
    }
    LaunchedEffect(playlists, visualRevision) {
        visualById = visualStore.readMany(playlists.map { it.id })
    }
    val indexed = remember(playlists) { playlists.associateBy { it.id } }
    val orderedPlaylists = remember(playlists, visualById, catalogSort) {
        orderedPlaylistCatalog(
            entries = playlists.map { PlaylistCatalogEntry(it.id, it.name, it.trackCount) },
            pinnedIds = visualById.filterValues { it.pinned }.keys,
            sort = catalogSort,
        ).mapNotNull { indexed[it.id] }
    }

    fun menuIdentity(item: PlaylistItem) = UI9PlaylistMenuIdentity(item.id, item.name, item.trackCount, item.trackIds.toList())
    fun currentPlaylist(identity: UI9PlaylistMenuIdentity): PlaylistItem? =
        viewModel.playlists.value.filter { it.id == identity.id }.singleOrNull()
            ?.takeIf { menuIdentity(it) == identity }
    fun claimMenu(expected: UI9MenuLease<UI9PlaylistMenuIdentity>?): PlaylistItem? {
        if (!ui9MenuCanClaim(menuPlaylist, expected)) return null
        menuPlaylist = null
        return expected?.identity?.let(::currentPlaylist)
    }
    LaunchedEffect(playlists, menuPlaylist) {
        val lease = menuPlaylist
        if (lease != null && currentPlaylist(lease.identity) == null && ui9MenuCanClaim(menuPlaylist, lease)) menuPlaylist = null
    }
    val catalogScrollMemory = rememberUI9ScrollMemory("playlist-catalog")
    val launchHistoryStore = remember(appContext) { PlaylistLaunchHistoryStore(appContext) }

    androidx.compose.runtime.DisposableEffect(viewModel) {
        onDispose { viewModel.cancelPlaylistPlayback() }
    }
    val reservePlaylistPlaybackFeedback = org.michimusic.mobile.ui.components.rememberUI9OutcomeAdmission()
    val playbackNoticeOwner = remember(viewModel) { org.michimusic.mobile.playback.UI9NoticeLease() }
    androidx.compose.runtime.DisposableEffect(playbackNoticeOwner) {
        onDispose { playbackNoticeOwner.retire() }
    }
    val playlistActions: @Composable RowScope.(PlaylistItem) -> Unit = { playlist ->
        val isPinned = visualById[playlist.id]?.pinned == true
        MichiIconAction(
            icon = Icons.Default.PlayArrow,
            contentDescription = "Reproducir ${playlist.name}",
            gestureIdentity = playlist.trackIds,
            onClick = {
                val attempt = playbackNoticeOwner.begin()
                val finish = reservePlaylistPlaybackFeedback()
                viewModel.playPlaylist(
                    playlist.id, audioController = audioController,
                    sessionManager = sessionManager,
                    expectedTrackIds = playlist.trackIds,
                    onPlaybackReceipt = if (sessionManager != null) null else { receipt ->
                        if (playbackNoticeOwner.finish(attempt) && receipt.isCurrent()) {
                            finish(org.michimusic.mobile.playback.ui9SelectionReceiptFeedback(receipt.result))
                            android.widget.Toast.makeText(appContext,
                                org.michimusic.mobile.playback.ui9SelectionReceiptNotice(receipt.result),
                                android.widget.Toast.LENGTH_SHORT).show()
                        } else finish(null)
                    },
                    onResult = { result ->
                        val message = when (result) {
                            is org.michimusic.mobile.screens.PlayPlaylistResult.Error -> result.message
                            is org.michimusic.mobile.screens.PlayPlaylistResult.Cancelled -> result.reason
                            org.michimusic.mobile.screens.PlayPlaylistResult.Empty -> "La playlist está vacía"
                            org.michimusic.mobile.screens.PlayPlaylistResult.NotFound -> "La playlist ya no está disponible"
                            else -> null
                        }
                        if (message != null && playbackNoticeOwner.current(attempt)) android.widget.Toast.makeText(appContext, message,
                            android.widget.Toast.LENGTH_SHORT).show()
                        if (sessionManager != null && result is org.michimusic.mobile.screens.PlayPlaylistResult.Success) {
                            visualScope.launch {
                                // Queue acceptance is not evidence that a song was heard.
                                val allowed = runCatching {
                                    historyDao.getSetting("listening_history_enabled") != "false"
                                }.getOrDefault(false)
                                if (!allowed) launchHistoryStore.clear()
                                else launchHistoryStore.recordAccepted(playlist.id, result.trackCount)
                            }
                        }
                    },
                )
            },
            tint = PureWhite,
            iconSize = 22.dp,
            minTargetSize = MichiSpacing.minTouchTarget,
            testTag = "playlist_play_${playlist.id}",
        )
        Box {
            val identity = remember(playlist.id, playlist.name, playlist.trackCount, playlist.trackIds) { menuIdentity(playlist) }
            MichiIconAction(
                icon = Icons.Default.MoreVert,
                contentDescription = "Más opciones de ${playlist.name}",
                gestureIdentity = identity,
                onClick = {
                    if (currentPlaylist(identity) != null) menuPlaylist = ui9OpenMenu(menuPlaylist, identity)
                },
                tint = TextSecondary,
                iconSize = 20.dp,
                minTargetSize = MichiSpacing.minTouchTarget,
                testTag = "playlist_more_${playlist.id}",
            )
            val lease = menuPlaylist?.takeIf { it.identity == identity }
            // A new lease is a new popup owner. Remove a consumed owner immediately;
            // an exiting native Popup must not act on a reopened menu for the same ID.
            if (lease != null) androidx.compose.runtime.key(lease) {
                androidx.compose.runtime.DisposableEffect(lease) {
                    onDispose { if (ui9MenuCanClaim(menuPlaylist, lease)) menuPlaylist = null }
                }
                DropdownMenu(
                    expanded = true,
                    onDismissRequest = { if (ui9MenuCanClaim(menuPlaylist, lease)) menuPlaylist = null },
                ) {
                    UI9TouchScope {
                        androidx.compose.foundation.layout.Column {
                            val rename = rememberUI9RowGuard(listOf(lease, "rename"))
                            val pin = rememberUI9RowGuard(listOf(lease, "pin", isPinned))
                            val appearance = rememberUI9RowGuard(listOf(lease, "appearance"))
                            val manage = rememberUI9RowGuard(listOf(lease, "manage"))
                            val delete = rememberUI9RowGuard(listOf(lease, "delete"))
                            DropdownMenuItem(
                                text = { Text("Renombrar") },
                                onClick = { rename.dispatch { claimMenu(lease)?.let { if (editPrompt == null && createOwner == null && appearanceTarget == null) editPrompt = UI9PlaylistEditPrompt(it, UI9PlaylistEditKind.RENAME) } } },
                                modifier = Modifier.then(rename.modifier).testTag("playlist_menu_rename_${playlist.id}"),
                            )
                            DropdownMenuItem(
                                text = { Text(if (isPinned) "Desfijar" else "Fijar") },
                                onClick = { pin.dispatch {
                                    claimMenu(lease)?.let { live ->
                                        visualScope.launch { visualStore.setPinned(live.id, !isPinned) }
                                    }
                                } },
                                modifier = Modifier.then(pin.modifier).testTag("playlist_menu_pin_${playlist.id}"),
                            )
                            DropdownMenuItem(
                                text = { Text("Editar apariencia") },
                                onClick = { appearance.dispatch {
                                    claimMenu(lease)?.let { item ->
                                        if (appearanceTarget == null && createOwner == null && editPrompt == null) {
                                            val baseline = visualById[item.id]
                                            if (baseline != null) appearanceTarget = UI9VisualEditSession(item, baseline)
                                            else android.widget.Toast.makeText(appContext, "La apariencia todavía no está disponible", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                } },
                                modifier = Modifier.then(appearance.modifier).testTag("playlist_menu_appearance_${playlist.id}"),
                            )
                            DropdownMenuItem(
                                text = { Text("Gestionar canciones") },
                                onClick = { manage.dispatch { claimMenu(lease)?.let { onNavigateToPlaylist(it.id) } } },
                                modifier = Modifier.then(manage.modifier).testTag("playlist_menu_manage_${playlist.id}"),
                            )
                            DropdownMenuItem(
                                text = { Text("Eliminar playlist") },
                                onClick = { delete.dispatch { claimMenu(lease)?.let { if (editPrompt == null && createOwner == null && appearanceTarget == null) editPrompt = UI9PlaylistEditPrompt(it, UI9PlaylistEditKind.DELETE) } } },
                                modifier = Modifier.then(delete.modifier).testTag("playlist_menu_delete_${playlist.id}"),
                            )
                        }
                    }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceObsidian)
    ) {
        // Fifth primary destination: same top-chrome surface as the other tabs.
        // The background now reaches physical y=0 while content keeps the inset.
        AeroPremiumBackdrop(accent = PrimaryPinkContainer)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = MichiSpacing.screenHorizontal),
        ) {
            Spacer(Modifier.height(16.dp))

            // UI8-KILLCRITIC (post-merge): the mode selector belongs to the header, next to
            // the create button — never on a full-width row of its own. FlowRow keeps the
            // pair together: they sit to the right of the title when they fit, and the whole
            // group drops to a second line when they do not. The title is never truncated and
            // the selector is never separated from "+".
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "COLECCIONES",
                        style = MichiTypography.screenEyebrow,
                    )
                    Text(
                        text = "Tus Playlists",
                        style = MichiTypography.screenTitle.copy(
                            fontSize = 28.sp,
                            lineHeight = 34.sp,
                        ),
                    )
                }

                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(
                        10.dp,
                        Alignment.End,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (playlists.isNotEmpty() && !isLoading) {
                        PlaylistViewModeToggle(
                            cardsMode = cardsMode,
                            onModeChange = { cards ->
                                cardsMode = cards
                                menuPlaylist = null
                            },
                        )
                    }
                    // Add Playlist Button
                    MichiIconAction(
                        icon = Icons.Default.Add,
                        contentDescription = "Nueva Playlist",
                        onClick = { if (createOwner == null && appearanceTarget == null && editPrompt == null) createOwner = org.michimusic.mobile.ui.components.UI9ModalGate() },
                        tint = PureWhite,
                        iconSize = 24.dp,
                        minTargetSize = MichiSpacing.minTouchTarget,
                    )
                }
            }

            if (playlists.isNotEmpty() && !isLoading) {
                val pinnedCount = orderedPlaylists.count { visualById[it.id]?.pinned == true }
                val summary = playlistCatalogSummary(orderedPlaylists.size, pinnedCount)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = summary,
                        style = MichiTypography.metadata,
                        color = TextSecondary,
                        modifier = Modifier.testTag("playlist_catalog_summary"),
                    )
                    Box(modifier = Modifier.testTag("playlist_catalog_sort")) {
                        AeroFilterChip(
                            label = (if (catalogSort == PlaylistCatalogSort.NAME) "Nombre" else "Más canciones") + "  ▾",
                            selected = false,
                            onClick = { showSortMenu = true },
                            testTag = "playlist_sort_trigger",
                        )
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Nombre") },
                                onClick = {
                                    showSortMenu = false
                                    catalogSort = PlaylistCatalogSort.NAME
                                    visualScope.launch { visualStore.setCatalogSort(catalogSort) }
                                },
                                modifier = Modifier.testTag("playlist_sort_name"),
                            )
                            DropdownMenuItem(
                                text = { Text("Más canciones") },
                                onClick = {
                                    showSortMenu = false
                                    catalogSort = PlaylistCatalogSort.TRACKS
                                    visualScope.launch { visualStore.setCatalogSort(catalogSort) }
                                },
                                modifier = Modifier.testTag("playlist_sort_tracks"),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Cargando playlists...", color = TextSecondary)
                }
            } else if (playlists.isEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    AeroCard(
                        modifier = Modifier.fillMaxWidth().testTag("playlist_empty_card"),
                        finish = AeroFinish.Satin,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = null,
                                tint = PrimaryPinkContainer,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = "Crea tu primera playlist",
                                style = MichiTypography.cardTitle,
                                color = PureWhite,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Agrupa canciones de tu biblioteca. También puedes crear listas desde cero y añadir música después.",
                                style = MichiTypography.metadata,
                                color = TextSecondary,
                            )
                            AeroActionButton(
                                label = "Crear playlist",
                                onClick = { if (createOwner == null && appearanceTarget == null && editPrompt == null) createOwner = org.michimusic.mobile.ui.components.UI9ModalGate() },
                                icon = Icons.Default.Add,
                                kind = AeroActionKind.Primary,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "playlist_empty_create",
                            )
                        }
                    }
                }
            } else if (cardsMode) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .testTag("playlist_catalog_cards"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = if (orderedPlaylists.size == 1)
                            "Una playlist · toca para abrirla"
                        else "Desliza las tarjetas para explorar tus playlists",
                        style = MichiTypography.metadata,
                        color = TextSecondary,
                    )
                    PlaylistSwipingDeck(
                        cards = orderedPlaylists,
                        key = { it.id },
                        // UI8-KILLCRITIC: no fixed height and no horizontal inset of its
                        // own. The front card owns the geometry, so the deck is exactly as
                        // wide and as tall as the Lista hero. The bottom space is drawing
                        // room for the stacked cards, not part of the card.
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 26.dp),
                        maxVisibleCards = minOf(3, orderedPlaylists.size),
                        isSwipeEnabled = orderedPlaylists.size > 1 && menuPlaylist == null,
                        // Swipe cycles; it never plays, deletes or changes the data order.
                    ) { playlist ->
                        PlaylistCatalogSpotlight(
                            playlist = playlist,
                            visual = visualById[playlist.id] ?: PlaylistVisualState(),
                            onOpen = { onNavigateToPlaylist(playlist.id) },
                            actions = { playlistActions(playlist) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(
                        text = "Toca una tarjeta para abrirla. Usa Lista para ver todas en lista.",
                        style = MichiTypography.metadata,
                        color = TextSecondary,
                    )
                }
            } else {
                // UI8-KILLCRITIC (post-merge): Lista is the same card as the front of the
                // deck, repeated for every playlist. A first hero plus compact rows made the
                // same playlist change shape just by being second, so position no longer
                // selects a different design: one measured component, one geometry.
                UI9AnchoredLazyColumn(
                    memory = catalogScrollMemory,
                    ready = orderedPlaylists.isNotEmpty(),
                    modifier = Modifier.fillMaxSize().testTag("playlist_catalog_list"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = orderedPlaylists,
                        key = { it.id },
                        contentType = { "playlist_spotlight" },
                    ) { playlist ->
                        PlaylistCatalogSpotlight(
                            playlist = playlist,
                            visual = visualById[playlist.id] ?: PlaylistVisualState(),
                            onOpen = { onNavigateToPlaylist(playlist.id) },
                            actions = { playlistActions(playlist) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    item(key = "catalog_bottom") {
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }

        editPrompt?.let { prompt ->
            UI9PlaylistEditDialog(prompt,
                current = { editPrompt === prompt && prompt.matches(viewModel.playlists.value.singleOrNull { it.id == prompt.expected.id }) },
                ownerCurrent = { editPrompt === prompt },
                submit = { edit, result -> viewModel.confirmPlaylistEdit(prompt.expected, edit, result) },
                onDismiss = { if (editPrompt === prompt) editPrompt = null },
                onSuccess = { if (editPrompt === prompt) editPrompt = null })
        }

        appearanceTarget?.let { session ->
            UI9OwnedPlaylistVisualEditor(
                session = session,
                store = visualStore,
                isCurrentOwner = { appearanceTarget === session },
                isTargetCurrent = { session.matches(viewModel.playlists.value.singleOrNull { it.id == session.target.id }) },
                targetPresent = session.matches(playlists.singleOrNull { it.id == session.target.id }),
                onDismiss = { if (appearanceTarget === session) appearanceTarget = null },
                onSuccess = { android.widget.Toast.makeText(appContext, "Apariencia actualizada", android.widget.Toast.LENGTH_SHORT).show() },
            )
        }

        createOwner?.let { owner -> androidx.compose.runtime.key(owner) {
            var busy by remember { mutableStateOf(false) }
            var deadline by remember { mutableStateOf<org.michimusic.mobile.ui.components.UI9ModalOutcomeDeadline?>(null) }
            org.michimusic.mobile.ui.components.UI9ModalOutcomeDeadlineEffect(deadline)
            var error by remember { mutableStateOf<String?>(null) }
            androidx.compose.runtime.DisposableEffect(owner) { onDispose { owner.invalidate() } }
            CreatePlaylistDialog(
                isCreating = busy || (isCreatingPlaylist && !owner.requiresReview),
                errorMessage = error,
                canSubmit = owner.isOpen,
                onCreate = {},
                onCreateWithReceipt = create@{ name, receipt ->
                    if (createOwner !== owner || viewModel.isCreatingPlaylist.value) return@create
                    val token = owner.begin() ?: return@create
                    busy = true
                    error = null
                    fun uncertain() {
                        if (createOwner === owner && owner.finishUncertain(token)) {
                            deadline = null
                            busy = false
                            receipt(null)
                            error = "No se pudo verificar la creación. Cierra y revisa tus playlists."
                        }
                    }
                    deadline = org.michimusic.mobile.ui.components.UI9ModalOutcomeDeadline(::uncertain)
                    try { viewModel.createPlaylist(name) { result ->
                        val applied = result is org.michimusic.mobile.screens.CreatePlaylistResult.Success
                        val finished = if (createOwner !== owner) false
                            else if (result is org.michimusic.mobile.screens.CreatePlaylistResult.Error) owner.finishUncertain(token)
                            else owner.finish(token, applied)
                        if (finished) {
                            deadline = null
                            busy = false
                            receipt(when (result) {
                                is org.michimusic.mobile.screens.CreatePlaylistResult.Success -> true
                                org.michimusic.mobile.screens.CreatePlaylistResult.BlankName,
                                org.michimusic.mobile.screens.CreatePlaylistResult.AlreadyInProgress -> false
                                else -> null
                            })
                            when (result) {
                                is org.michimusic.mobile.screens.CreatePlaylistResult.Success -> {
                                    createOwner = null
                                    android.widget.Toast.makeText(appContext, "Playlist creada", android.widget.Toast.LENGTH_SHORT).show()
                                }
                                org.michimusic.mobile.screens.CreatePlaylistResult.BlankName -> error = "Ingresa un nombre"
                                org.michimusic.mobile.screens.CreatePlaylistResult.AlreadyInProgress -> error = "Hay una creación en curso"
                                is org.michimusic.mobile.screens.CreatePlaylistResult.Error -> error = "No se pudo verificar la creación. Cierra y revisa tus playlists. " + result.message
                            }
                        }
                    } } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        uncertain()
                        throw cancelled
                    } catch (failure: Exception) {
                        if (!owner.isBusy) throw failure
                        uncertain()
                    }
                },
                onDismiss = { if (createOwner === owner && owner.tryClose(externalBusy = viewModel.isCreatingPlaylist.value)) createOwner = null },
            )
        } }
    }
}

/**
 * UI8-KILLCRITIC: one icon for the two-mode switch, matching `ArtistViewModeToggle`.
 *
 * The segmented capsule was rejected after two rounds of measurement: even at 118 dp it
 * read as a second control competing with the title. A single icon carries the same
 * two modes with no surface of its own.
 */
@Composable
private fun PlaylistViewModeToggle(
    cardsMode: Boolean,
    onModeChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // UI8-KILLCRITIC: Playlists has two modes, so it gets the same single-icon switch
    // Artists already uses instead of a segmented capsule. The icon announces the mode
    // the button will switch to, and the transparent 48 dp target keeps the header light.
    MichiIconAction(
        icon = if (cardsMode) {
            Icons.AutoMirrored.Filled.ViewList
        } else {
            Icons.Default.Style
        },
        contentDescription = if (cardsMode) {
            "Vista tarjetas de playlists. Cambiar a lista"
        } else {
            "Vista lista de playlists. Cambiar a tarjetas"
        },
        onClick = { onModeChange(!cardsMode) },
        modifier = modifier,
        tint = if (cardsMode) PrimaryPinkContainer else PureWhite,
        iconSize = 22.dp,
        minTargetSize = MichiSpacing.minTouchTarget,
        testTag = "playlist_view_mode_toggle",
    )
}

