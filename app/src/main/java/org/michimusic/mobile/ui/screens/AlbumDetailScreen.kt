package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.ui.components.UI9AnchoredLazyColumn
import org.michimusic.mobile.ui.components.rememberUI9ScrollMemory
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.repository.FavoritesRepository
import org.michimusic.mobile.artist.AlbumEnrichmentPanel
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.library.authority
import org.michimusic.mobile.library.authorizedScope
import org.michimusic.mobile.library.noAuthorizedScope
import org.michimusic.mobile.library.rememberArtistScopedCollection
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.resolvePlaybackPresentation
import org.michimusic.mobile.screens.AlbumsViewModel
import org.michimusic.mobile.screens.MediaLibraryState
import org.michimusic.mobile.ui.components.AeroAlbumMicroActions
import org.michimusic.mobile.ui.components.AeroArtworkEmphasis
import org.michimusic.mobile.ui.components.AeroArtworkMat
import org.michimusic.mobile.ui.components.AeroCard
import org.michimusic.mobile.ui.components.AeroPremiumBackdrop
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.TrackActionBottomSheet
import org.michimusic.mobile.ui.components.AddToPlaylistDialog
import org.michimusic.mobile.ui.components.coverStyleFor
import org.michimusic.mobile.ui.components.formatTimeMillis
import org.michimusic.mobile.ui.components.premium.MichiBottomSheet
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import org.michimusic.mobile.ui.motion.aeroAlbumHeroReveal
import org.michimusic.mobile.ui.motion.aeroSharedAlbumArtwork
import org.michimusic.mobile.ui.motion.aeroSharedAlbumAvailable
import org.michimusic.mobile.ui.components.MediaPermissionWatcher
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TextMuted
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.player.AudioController

/** Album detail is a navigation destination; the NavHost owns dock and mini-player. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumDetailScreen(
    albumId: String,
    onBack: () -> Unit,
    backLabel: String = "Volver a álbumes",
    sessionManager: PlaybackSessionManager = koinInject(),
    modifier: Modifier = Modifier,
) {
    val viewModel: AlbumsViewModel = koinViewModel()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val loading by viewModel.isLoading.collectAsStateWithLifecycle()
    val mediaState by viewModel.mediaState.collectAsStateWithLifecycle()
    MediaPermissionWatcher(mediaState) { viewModel.loadMedia(forceRefresh = true) }
    val scopeStore: LibraryScopeStore = koinInject()
    val libraryRepository: MusicLibraryRepository = koinInject()
    val activeScope by scopeStore.activeScope.collectAsStateWithLifecycle()
    // K48-R12-02: this page is entirely scope-dependent. Building it from the
    // provisional placeholder would show another owner's album/artist data, so it
    // waits for a verified selection and shows the restore notice meanwhile.
    val scopeResolution by scopeStore.resolution.collectAsStateWithLifecycle()
    val authorizedScope = scopeResolution.authority().authorizedScope()
    val libraries by libraryRepository.observeLibraries().collectAsStateWithLifecycle(initialValue = emptyList())
    var scopeRetry by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val scoped = if (authorizedScope != null) {
        rememberArtistScopedCollection(
            localAlbums = albums, scope = authorizedScope, libraries = libraries,
            repository = libraryRepository, retryKey = scopeRetry,
        )
    } else {
        noAuthorizedScope()
    }
    val album = if (scoped.ready) resolveNavigationAlbum(scoped.albums, albumId, activeScope) else null
    val reducedMotion = LocalVisualPreferences.current.reducedMotion || LocalVisualPreferences.current.highContrast
    // Animation state is scoped to the resolved album; its real track ordering remains UI3.2's.
    var albumHeroVisible by remember(albumId, activeScope) { mutableStateOf(false) }
    LaunchedEffect(albumId, activeScope, album?.album?.id) {
        if (album != null) albumHeroVisible = true
    }
    val rawTracks = album?.tracks.orEmpty()
    val tracks = remember(rawTracks) { rawTracks.distinctBy { it.id } }
    val trackPresentation = remember(tracks) { albumTrackPresentation(tracks) }
    val detailScrollMemory = rememberUI9ScrollMemory("album-detail:$activeScope:$albumId")
    val orderedTracks = remember(tracks) { canonicalAlbumTracks(tracks) }
    // The batch workbench only stages private candidates for local provider-backed
    // tracks; peer or remote rows stay out of the selection instead of failing later.
    val metadataEditableTracks = remember(tracks) {
        tracks.filter { it.source == TrackSource.LOCAL && it.filepath.startsWith("content://") && it.id.isNotBlank() }
    }
    // Availability belongs to the current library snapshot. Never substitute another track.
    val eligibleTracks = remember(tracks, scoped.playableTrackIds) {
        canonicalPlayableAlbumTracks(tracks, scoped.playableTrackIds)
    }
    val playlistActionState = remember(tracks.size, eligibleTracks.size) {
        albumPlaylistActionState(tracks.size, eligibleTracks.size)
    }
    val audioController: AudioController = koinInject()
    val session by sessionManager.sessionState.collectAsStateWithLifecycle()
    val engine by audioController.state.collectAsStateWithLifecycle()
    val playing = resolvePlaybackPresentation(session, engine)
    val favorites: FavoritesRepository = koinInject()
    val rootAuthority: org.michimusic.mobile.library.MusicRootAuthority = koinInject()
    val editorLauncher = org.michimusic.mobile.ui.metadata.LocalMetadataEditorLauncher.current
    var albumHideRequest by remember(albumId, activeScope) {
        mutableStateOf<org.michimusic.mobile.ui.components.UI9CollectionHideRequest?>(null)
    }
    var albumHideRunning by remember(albumId, activeScope) { mutableStateOf(false) }
    val favoriteIds by favorites.observeFavoriteTrackIds().collectAsStateWithLifecycle(initialValue = emptySet())
    val coroutineScope = rememberCoroutineScope()
    val allFavorite = tracks.isNotEmpty() && tracks.all { it.id in favoriteIds }
    var feedback by remember(albumId, activeScope) { mutableStateOf<String?>(null) }
    var activeModal by remember(albumId, activeScope) { mutableStateOf<AlbumDetailModal?>(null) }
    val configuration = LocalConfiguration.current
    val heroLayout = albumHeroLayout(configuration.screenWidthDp, configuration.fontScale)
    // Pin the original file; a rescan must not silently retarget the menu.
    var selectedTrackMenuId by remember(albumId, activeScope) { mutableStateOf<org.michimusic.mobile.ui.components.UI9MenuLease<Track>?>(null) }
    var trackToAddToPlaylistId by remember(albumId, activeScope) { mutableStateOf<org.michimusic.mobile.ui.components.UI9MenuLease<Track>?>(null) }
    var albumAppend by remember(albumId, activeScope) { mutableStateOf<UI9AlbumAppendRequest?>(null) }
    val liveRaw by androidx.compose.runtime.rememberUpdatedState(rawTracks)
    val liveTracks by androidx.compose.runtime.rememberUpdatedState(tracks)
    val liveOrdered by androidx.compose.runtime.rememberUpdatedState(orderedTracks)
    val livePlayableIds by androidx.compose.runtime.rememberUpdatedState(scoped.playableTrackIds)
    val liveEligible by androidx.compose.runtime.rememberUpdatedState(eligibleTracks)
    val livePlaylistEnabled by androidx.compose.runtime.rememberUpdatedState(playlistActionState.enabled)
    fun albumAppendCurrent(request: UI9AlbumAppendRequest): Boolean = livePlaylistEnabled &&
        scopeStore.activeScope.value == activeScope && request.scopeGeneration == rootAuthority.revision.value &&
        request.matches(albumId, liveEligible)
    fun currentTrack(selected: Track, playable: Boolean = false): Track? =
        org.michimusic.mobile.playback.ui9ExactActionTrack(liveRaw,
            if (playable) liveEligible else liveTracks, selected)
    LaunchedEffect(albumId, activeScope, scoped.ready, album, rawTracks) {
        if (album == null || selectedTrackMenuId?.let { currentTrack(it.identity) } == null) selectedTrackMenuId = null
        if (album == null || trackToAddToPlaylistId?.let { currentTrack(it.identity) } == null) trackToAddToPlaylistId = null
        if (album == null && activeModal != AlbumDetailModal.PLAYLIST) {
            activeModal = null
        }
    }
    LaunchedEffect(activeModal, albumAppend) {
        // A visible picker owns its frozen selection; stale data is reported by the picker.
        if (activeModal == AlbumDetailModal.PLAYLIST && albumAppend == null) activeModal = null
        if (activeModal != AlbumDetailModal.PLAYLIST) albumAppend = null
    }

    LaunchedEffect(albumId) { viewModel.loadMedia() }

    fun playSelection(requestedTrack: Track? = null, shuffle: Boolean = false) {
        // Explicit rows must survive resolution as the exact file, not just its canonical ID.
        val selected = requestedTrack?.let { currentTrack(it, playable = true) }
        val selection = if (requestedTrack != null && selected == null) null else
            albumQueueSelection(liveOrdered, livePlayableIds, selected?.id, shuffle)
        if (selection == null || (selected != null && !sameSearchTrackIdentity(selected, selection.tracks[selection.startIndex]))) {
            feedback = "Esta selección no tiene pistas disponibles en la biblioteca actual."
            return
        }
        feedback = null
        try {
            sessionManager.playQueue(selection.tracks, selection.startIndex)
        } catch (_: Exception) {
            feedback = "No se pudo iniciar la reproducción. Comprueba el origen de audio."
        }
    }

    fun favoriteAlbum() {
        coroutineScope.launch {
            try {
                // Track favorites are the existing canonical model. No fake album-favorite store.
                tracks.forEach { if (allFavorite) favorites.removeFavorite(it.id) else favorites.addFavorite(it.id) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                feedback = "No se pudo actualizar Favoritos."
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AeroPremiumBackdrop(accent = PrimaryPinkContainer)
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MichiIconAction(
                    Icons.AutoMirrored.Filled.ArrowBack, backLabel, onBack,
                    testTag = "album_detail_back",
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MichiIconAction(
                        if (allFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        if (allFavorite) "Quitar álbum de favoritos" else "Añadir álbum a favoritos",
                        onClick = ::favoriteAlbum, enabled = tracks.isNotEmpty(),
                        selected = allFavorite, testTag = "album_favorite_button",
                    )
                    MichiIconAction(
                        Icons.Filled.MoreVert, "Más opciones del álbum",
                        onClick = { activeModal = AlbumDetailModal.MENU }, enabled = album != null,
                        testTag = "album_more_button",
                    )
                }
            }
            if (album == null) {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    if (mediaState == MediaLibraryState.PERMISSION_DENIED || mediaState == MediaLibraryState.QUERY_ERROR) {
                        org.michimusic.mobile.ui.components.MediaTruthPanel(
                            state = mediaState,
                            onPermissionAvailable = { scopeRetry++; viewModel.loadMedia(forceRefresh = true) },
                            onRetry = { scopeRetry++; viewModel.loadMedia(forceRefresh = true) },
                        )
                    } else if (loading || !scoped.ready && scoped.errorMessage == null) {
                        CircularProgressIndicator(color = PrimaryPinkContainer)
                    } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Álbum no disponible", color = PureWhite, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (scoped.errorMessage != null) scoped.errorMessage.orEmpty()
                            else if (mediaState == MediaLibraryState.PERMISSION_DENIED)
                                "Se necesita acceso a los archivos locales de audio."
                            else "El álbum ya no corresponde a la selección original o hay registros idénticos. Vuelve a Biblioteca y selecciónalo de nuevo.",
                            color = TextSecondary,
                        )
                        TextButton(onClick = {
                            scopeRetry++
                            viewModel.loadMedia(forceRefresh = true)
                        }) { Text("Reintentar") }
                    }
                }
            } else {
                UI9AnchoredLazyColumn(
                    memory = detailScrollMemory,
                    modifier = Modifier.fillMaxSize().testTag("album_detail_screen"),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "hero") {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val coverSize = (maxWidth * 0.36f).coerceIn(112.dp, 144.dp)
                            @Composable fun cover() {
                                AeroArtworkMat(
                                    modifier = Modifier.size(coverSize),
                                    cornerRadius = 16.dp,
                                    inset = 2.dp,
                                    emphasis = AeroArtworkEmphasis.Hero,
                                ) {
                                    AlbumArtView(
                                        coverStyle = coverStyleFor(album.album.coverId.ifBlank { album.album.title }),
                                        imageModel = album.album.coverId,
                                        fallbackMediaUri = tracks.firstOrNull()?.filepath,
                                        // Shared artwork owns the spatial animation when the source tile is present.
                                        // The existing one-shot reveal remains a safe fallback for other entry routes.
                                        modifier = Modifier.fillMaxSize()
                                            .then(if (aeroSharedAlbumAvailable(albumId, reducedMotion)) Modifier
                                                else Modifier.aeroAlbumHeroReveal(albumHeroVisible))
                                            .aeroSharedAlbumArtwork(albumId, eligible = true, reducedMotion = reducedMotion),
                                        cornerRadius = 16.dp,
                                    )
                                }
                            }
                            @Composable fun description() {
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(
                                         album.album.title, fontSize = 22.sp, lineHeight = 26.sp,
                                         fontWeight = FontWeight.Bold, color = PureWhite,
                                         maxLines = albumHeroTitleMaxLines(heroLayout),
                                         overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(album.album.artist, fontSize = 15.sp, color = PureWhite,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        album.album.year.takeIf { it in 1800..2100 }?.let { "Año local · $it" } ?: "Año local desconocido",
                                        color = TextSecondary, fontSize = 13.sp,
                                    )
                                    Text(
                                        listOfNotNull(albumTrackCountLabel(tracks.size, tracks.all { it.source == TrackSource.LOCAL }), albumCodecSummary(tracks)).joinToString(" · "),
                                        color = TextSecondary, fontSize = 13.sp,
                                        modifier = Modifier.testTag("album_detail_track_count"),
                                    )
                                }
                            }
                            if (heroLayout == AlbumHeroLayout.STACKED) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    cover()
                                    Box(Modifier.fillMaxWidth()) { description() }
                                }
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    cover()
                                    Box(Modifier.weight(1f)) { description() }
                                }
                            }
                        }
                    }
                    item(key = "actions") {
                        // UI5: a single 156x48dp intrinsic-width strip; the 44/40/40dp
                        // surfaces are visual only and every hit target stays >=48dp.
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AeroAlbumMicroActions(
                                onPlay = { playSelection() },
                                onShuffle = { playSelection(shuffle = true) },
                                onAddToPlaylist = {
                                    if (activeModal == null && albumAppend == null) {
                                        val request = UI9AlbumAppendRequest(albumId, eligibleTracks, rootAuthority.revision.value)
                                        if (albumAppendCurrent(request)) {
                                            albumAppend = request
                                            activeModal = AlbumDetailModal.PLAYLIST
                                        } else feedback = "El álbum cambió o no se puede verificar"
                                    }
                                },
                                playEnabled = eligibleTracks.isNotEmpty(),
                                shuffleEnabled = eligibleTracks.isNotEmpty(),
                                addToPlaylistEnabled = playlistActionState.enabled,
                            )
                            playlistActionState.unavailableMessage?.let {
                                Text(it, modifier = Modifier.fillMaxWidth(),
                                    color = TextSecondary, fontSize = 12.sp)
                            }
                            feedback?.let {
                                Text(it, modifier = Modifier.fillMaxWidth(),
                                    color = PrimaryPinkContainer, fontSize = 12.sp)
                            }
                        }
                    }
                    item(key = "list_heading") {
                        Text(
                            albumDetailTrackHeading(),
                            color = PureWhite,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                        )
                    }
                    itemsIndexed(trackPresentation.tracks, key = { _, presented -> org.michimusic.mobile.playback.ui9ActionIdentity(presented.track).stableKey() }) { index, presented ->
                        val track = presented.track
                        val available = track.id in scoped.playableTrackIds
                        Column(
                            modifier = Modifier
                                .then(if (reducedMotion) Modifier else Modifier.animateItem())
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val disc = presented.position?.discNumber
                            val previousDisc = trackPresentation.tracks.getOrNull(index - 1)?.position?.discNumber
                            if (trackPresentation.showDiscHeaders && disc != null && disc != previousDisc) {
                                Text(
                                    "Disco $disc",
                                    color = TextSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                                        .testTag("album_disc_$disc"),
                                )
                            }
                            val rowGuard = org.michimusic.mobile.ui.components.rememberUI9RowGuard(
                                listOf(activeScope, albumId, ui9RenderedTrackEvidence(track)), available,
                            )
                            AeroCard(
                                modifier = Modifier.fillMaxWidth().then(if (available) Modifier else rowGuard.modifier)
                                    .testTag("album_detail_track_${track.id}"),
                                onClick = if (available) rowGuard.bind { playSelection(requestedTrack = track) } else null,
                            ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    presented.position?.trackNumber?.toString() ?: "—",
                                    fontSize = 13.sp, color = TextMuted, modifier = Modifier.width(36.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        track.title, color = if (sameSearchTrackIdentity(playing.currentTrack, track))
                                            PrimaryPinkContainer else PureWhite,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        listOfNotNull(track.artist.takeIf { it.isNotBlank() },
                                            formatTimeMillis(track.duration), albumCodecLabel(track),
                                            if (available) null else "No disponible").joinToString(" · "),
                                        color = TextSecondary, fontSize = 12.sp, maxLines = 2,
                                    )
                                }
                                MichiIconAction(
                                    if (track.id in favoriteIds) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    if (track.id in favoriteIds) "Quitar ${track.title} de favoritos"
                                    else "Añadir ${track.title} a favoritos",
                                    onClick = {
                                        coroutineScope.launch {
                                            try { favorites.toggleFavorite(track.id) }
                                            catch (cancel: CancellationException) { throw cancel }
                                            catch (_: Exception) { feedback = "No se pudo actualizar Favoritos." }
                                        }
                                    },
                                    selected = track.id in favoriteIds,
                                    testTag = "album_track_favorite_${track.id}",
                                )
                                MichiIconAction(
                                    Icons.Filled.MoreVert, "Opciones de ${track.title}",
                                    gestureIdentity = listOf(activeScope, albumId, ui9RenderedTrackEvidence(track)),
                                    metadataFocusKey = org.michimusic.mobile.navigation.ui9MetadataFocusKey(track, listOf("album", activeScope, albumId)),
                                    onClick = { currentTrack(track)?.let { selectedTrackMenuId = org.michimusic.mobile.ui.components.ui9OpenMenu(selectedTrackMenuId, it) } },
                                    testTag = "album_track_more_${track.id}",
                                )
                            }
                            }
                        }
                    }
                    item(key = "end") { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
        selectedTrackMenuId?.let { menuTrack ->
            val track = currentTrack(menuTrack.identity)
            if (track != null) TrackActionBottomSheet(
                track = track,
                isFavorite = track.id in favoriteIds,
                owner = menuTrack,
                isCurrentOwner = { selectedTrackMenuId === menuTrack && currentTrack(menuTrack.identity) != null },
                onDismiss = { if (selectedTrackMenuId === menuTrack) selectedTrackMenuId = null },
                onPlayNow = {
                    playSelection(requestedTrack = track)
                    selectedTrackMenuId = null
                },
                onPlayNext = {
                    val current = currentTrack(track, playable = true)
                    if (current == null) feedback = "Esta pista no está disponible en la biblioteca seleccionada."
                    else try { sessionManager.playNext(current) }
                    catch (_: Exception) { feedback = "No se pudo añadir la pista como siguiente." }
                    selectedTrackMenuId = null
                },
                onAddToQueue = {
                    val current = currentTrack(track, playable = true)
                    if (current == null) feedback = "Esta pista no está disponible en la biblioteca seleccionada."
                    else try { sessionManager.addToQueue(current) }
                    catch (_: Exception) { feedback = "No se pudo añadir la pista a la cola." }
                    selectedTrackMenuId = null
                },
                onAddToPlaylist = {
                    if (selectedTrackMenuId === menuTrack) {
                        currentTrack(track)?.let { trackToAddToPlaylistId = org.michimusic.mobile.ui.components.ui9OpenMenu(trackToAddToPlaylistId, it) }
                        selectedTrackMenuId = null
                    }
                },
                onHideFromLibrary = if (track.id.startsWith("local_") || track.id.startsWith("safroot_")) ({
                    rootAuthority.hideLocalTrack(
                        track.id,
                        track.filepath,
                        org.michimusic.data.repository.libraryVisibilityFingerprint(track),
                    )
                }) else null,
                onHideSuccess = { viewModel.loadMedia(forceRefresh = true) },
                onToggleFavorite = {
                    coroutineScope.launch {
                        try { favorites.toggleFavorite(track.id) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { feedback = "No se pudo actualizar Favoritos." }
                    }
                },
            )
        }
        trackToAddToPlaylistId?.let { playlistTrackId ->
            val track = currentTrack(playlistTrackId.identity)
            if (track != null) AddToPlaylistDialog(
                tracks = listOf(track),
                owner = playlistTrackId,
                isCurrentOwner = { trackToAddToPlaylistId === playlistTrackId && currentTrack(playlistTrackId.identity) != null },
                onDismiss = { if (trackToAddToPlaylistId === playlistTrackId) trackToAddToPlaylistId = null },
            )
        }
        AlbumDetailMenuSheets(
            activeModal = activeModal,
            tracks = tracks,
            orderedTracks = orderedTracks,
            onModalChange = { activeModal = it },
            onHideAlbum = if (tracks.isNotEmpty() && tracks.all {
                it.source == org.michimusic.core.models.TrackSource.LOCAL && it.filepath.isNotBlank()
            }) ({
                if (albumHideRequest == null && !albumHideRunning) {
                    albumHideRequest = org.michimusic.mobile.ui.components.UI9CollectionHideRequest(
                        tracks.map(org.michimusic.data.repository.LocalVisibilitySelection::capture),
                        rootAuthority.currentLocalVisibilitySource(),
                        rootAuthority.revision.value,
                    )
                } else if (albumHideRunning) feedback = "Hay una ocultación en curso; revisa la biblioteca cuando termine."
                activeModal = null
            }) else null,
            onEditAlbumMetadata = metadataEditableTracks.takeIf { it.isNotEmpty() }?.let { editable ->
                {
                    activeModal = null
                    editorLauncher(
                        org.michimusic.mobile.ui.metadata.MetadataEditorLaunchRequest(
                            sourceId = editable.first().sourceId,
                            trackId = editable.first().id,
                            scopeGeneration = rootAuthority.revision.value,
                            origin = org.michimusic.mobile.ui.metadata.MetadataEditorOrigin.ALBUM,
                            selectionIds = editable.map { it.id },
                        )
                    )
                }
            },
        )
        albumHideRequest?.let { request ->
            org.michimusic.mobile.ui.components.UI9OwnedLibraryHideConfirmationSheet(
                request = request, collectionLabel = "álbum", scope = coroutineScope,
                isCurrentOwner = { albumHideRequest === request },
                running = { albumHideRunning },
                onRunningChanged = { albumHideRunning = it },
                hide = { rootAuthority.hideLocalSelection(request.selection, request.source, request.revision) },
                onDismiss = { if (albumHideRequest === request) albumHideRequest = null },
                onSuccess = {
                    if (albumHideRequest === request) {
                        albumHideRequest = null
                        viewModel.loadMedia(forceRefresh = true)
                        onBack()
                    }
                },
            )
        }
        if (activeModal == AlbumDetailModal.HISTORY && album != null) {
            AlbumEnrichmentPanel(
                localAlbumTitle = album.album.title,
                localArtist = album.album.artist,
                localAlbumId = album.album.id,
                localTrackIds = tracks.map { it.id },
                libraryId = scoped.identityLibraryId,
                onDismiss = { activeModal = null },
            )
        }
        albumAppend?.let { request ->
            if (activeModal == AlbumDetailModal.PLAYLIST) AddToPlaylistDialog(
                tracks = request.tracks,
                owner = request,
                dialogTag = "album_playlist_popup",
                isCurrentOwner = { albumAppend === request && activeModal == AlbumDetailModal.PLAYLIST },
                isSelectionCurrent = { albumAppendCurrent(request) },
                onSuccess = { feedback = "Álbum añadido a playlist" },
                onDismiss = {
                    if (albumAppend === request) {
                        albumAppend = null
                        if (activeModal == AlbumDetailModal.PLAYLIST) activeModal = null
                    }
                },
            )
        }
    }
}
