package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.ui.components.ui9RowClickable
import org.michimusic.mobile.ui.components.UI9AnchoredLazyColumn
import org.michimusic.mobile.ui.components.rememberUI9ScrollMemory
import org.michimusic.mobile.ui.components.ui9StableKeys
import org.michimusic.mobile.ui.components.ui9TrackScrollKeys
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import org.michimusic.mobile.playback.resolvePlaybackPresentation
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import org.michimusic.mobile.R
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.michimusic.core.models.Track
import org.michimusic.data.repository.PlaylistRepository
import org.michimusic.mobile.screens.SearchAlbumResult
import org.michimusic.mobile.screens.SearchArtistResult
import org.michimusic.mobile.screens.SearchFilter
import org.michimusic.mobile.screens.SearchTrackResult
import org.michimusic.mobile.screens.SearchViewModel
import org.michimusic.mobile.screens.StructuredSearchResults
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.EqualizerWaveBars
import org.michimusic.mobile.ui.components.GlassCard
import org.michimusic.mobile.ui.components.AeroCard
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.components.AeroEmptyEditorial
import org.michimusic.mobile.ui.components.AeroPremiumBackdrop
import org.michimusic.mobile.ui.components.AeroSegmentedChoice
import org.michimusic.mobile.ui.components.AeroSegmentTreatment
import org.michimusic.mobile.ui.components.coverStyleFor
import org.michimusic.mobile.ui.components.formatTimeMillis
import org.michimusic.mobile.ui.theme.AeroGraphiteRaised
import org.michimusic.mobile.ui.theme.AeroHairline
import org.michimusic.mobile.ui.theme.GlassBorderHigh
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.GlassFillHigh
import org.michimusic.mobile.ui.theme.GlassFillLow
import org.michimusic.mobile.ui.theme.MichiShapes
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceContainer
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextMuted
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.UI8VisualSpec
import org.michimusic.player.AudioController

@Composable
fun SearchScreen(
    sessionManager: org.michimusic.mobile.playback.PlaybackSessionManager = koinInject(),
    viewModel: SearchViewModel = koinViewModel(),
    onNavigateToPlaylist: (String) -> Unit = {},
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val structuredResults by viewModel.structuredResults.collectAsStateWithLifecycle()
    // The real playlist repository is the only authority for playlist IDs/names.
    // Keep its Flow stable across recompositions; never invent "smart" lists in search.
    val playlistRepository: PlaylistRepository = koinInject()
    val playlistFlow = remember(playlistRepository) { playlistRepository.observePlaylists() }
    val searchablePlaylists by playlistFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val playlistEntries = remember(searchablePlaylists) {
        searchablePlaylists.map { SearchPlaylistEntry(it.id, it.name, it.trackCount) }
    }
    // Use StateFlow.value inside click handlers. rememberUpdatedState still lags
    // until recomposition and can replay a stale queue between two emissions.
    // The ViewModel stamps each emission with its query, filter and generation.
    // Text matching alone cannot reject an older response when users type A->B->A.
    fun currentResults(): StructuredSearchResults = viewModel.structuredResults.value.let { snapshot ->
        if (searchSnapshotCurrent(
                snapshot.requestQuery, snapshot.requestFilter.name, snapshot.requestGeneration,
                viewModel.query.value, viewModel.selectedFilter.value.name, viewModel.currentSearchGeneration,
            )) snapshot
        else StructuredSearchResults()
    }
    fun actionAllowed(kind: String, label: String): Boolean =
        currentResults().requestGeneration >= 0L && searchActionPermitted(
            viewModel.query.value, viewModel.selectedFilter.value.name, kind, label,
        )
    fun artistActionAllowed(artist: SearchArtistResult): Boolean {
        val current = currentResults()
        if (current.requestGeneration < 0L) return false
        if (artist.scopeEpoch != viewModel.currentScopeEpoch) return false
        if (artist.projectionRevision != current.projectionRevision) return false
        if (artist.projectionRevision != viewModel.currentProjectionRevision) return false
        if (artist.ownerLibraryId != null && artist.ownerLibraryId != current.ownerLibraryId) return false
        return (listOf(artist.artist) + artist.aliasCredits).any { label ->
            searchActionPermitted(
                viewModel.query.value, viewModel.selectedFilter.value.name, "ARTIST", label,
            )
        }
    }
    fun findCurrentArtist(snapshot: SearchArtistResult): SearchArtistResult? =
        currentResults().artists.firstOrNull {
            it.identityKey == snapshot.identityKey &&
                it.ownerLibraryId == snapshot.ownerLibraryId &&
                it.scopeEpoch == snapshot.scopeEpoch &&
                it.projectionRevision == snapshot.projectionRevision
        }
    fun artistMatchesLive(artist: SearchArtistResult, liveQuery: String, liveFilter: String): Boolean =
        (listOf(artist.artist) + artist.aliasCredits).any { label ->
            searchActionPermitted(liveQuery, liveFilter, "ARTIST", label)
        }
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val searchError by viewModel.error.collectAsStateWithLifecycle()
    // A retry must not restart the catalog scan twice: the second request cancels
    // the first one and would briefly clear the loading state it still owns.
    var retryPending by remember { mutableStateOf(false) }
    LaunchedEffect(isSearching, searchError) {
        if (isSearching || searchError == null) retryPending = false
    }
    val keyboardController = LocalSoftwareKeyboardController.current
    var fieldFocused by remember { mutableStateOf(false) }
    val visualPreferences = LocalVisualPreferences.current
    val filterRailState = androidx.compose.foundation.lazy.rememberLazyListState()
    var playbackNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selectedFilter, visualPreferences.reducedMotion) {
        val selectedIndex = SearchFilter.entries.indexOf(selectedFilter)
        if (selectedIndex >= 0) {
            if (visualPreferences.reducedMotion) filterRailState.scrollToItem(selectedIndex)
            else filterRailState.animateScrollToItem(selectedIndex)
        }
        playbackNotice = null
    }
    val focusBorder by animateColorAsState(
        targetValue = when {
            visualPreferences.highContrast -> Color.White.copy(alpha = 0.85f)
            fieldFocused -> PrimaryPinkContainer
            query.isNotEmpty() -> PrimaryPinkContainer.copy(alpha = 0.62f)
            else -> GlassBorderLow
        },
        animationSpec = tween(durationMillis = if (visualPreferences.reducedMotion) 0
            else UI8VisualSpec.searchFocusMillis),
        label = "UI8SearchFocusBorder",
    )
    val audioController: AudioController = koinInject()
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()
    val playerState by audioController.state.collectAsStateWithLifecycle()
    val presentation = resolvePlaybackPresentation(sessionState, playerState)

    // SearchViewModel debounces input: its previous results can remain visible
    // for 250 ms after query/filter changes. Never render or activate rows that
    // no longer satisfy the LIVE query/filter, even before its next emission.
    // Use the observed snapshot for rendering; the same generation guard governs
    // the click path. Avoid caching against a non-observable generation field.
    val displayResults = structuredResults.takeIf { snapshot ->
        searchSnapshotCurrent(
            snapshot.requestQuery, snapshot.requestFilter.name, snapshot.requestGeneration,
            query, selectedFilter.name, viewModel.currentSearchGeneration,
        )
    } ?: StructuredSearchResults()
    val visibleArtists = displayResults.artists.filter {
        artistMatchesLive(it, query, selectedFilter.name)
    }
    val visibleAlbums = displayResults.albums.filter {
        searchActionPermitted(query, selectedFilter.name, "ALBUM", it.album)
    }
    val visibleTracks = displayResults.tracks.filter { item ->
        // Same semantic predicate as production and live-click validation.
        // DOWNLOADED membership is resolved on IO by SearchViewModel, never in composition.
        searchTrackActionPermitted(query, selectedFilter.name, item.track) &&
            (selectedFilter != SearchFilter.LOSSLESS || item.track.isLossless)
    }
    // Playlist matching is on the current query, not a debounced music snapshot.
    val visiblePlaylists = remember(playlistEntries, query, selectedFilter) {
        if (selectedFilter == SearchFilter.ALL || selectedFilter == SearchFilter.PLAYLISTS)
            rankedPlaylistSearch(playlistEntries, query)
        else emptyList()
    }

    val searchScrollMemory = rememberUI9ScrollMemory("search:${query.length}:$query:${selectedFilter.name}")
    val artistScrollKeys = remember(visibleArtists) { ui9StableKeys("search-artist", visibleArtists.map { it.identityKey }) }
    val albumScrollKeys = remember(visibleAlbums) {
        ui9StableKeys("search-album", visibleAlbums.map { "${it.artist.length}:${it.artist}${it.album}" })
    }
    val trackScrollKeys = remember(visibleTracks) { ui9TrackScrollKeys(visibleTracks.map { it.track }) }

    fun playQueueSafe(tracks: List<Track>, index: Int) {
        val validIndex = safeSearchQueueIndex(index, tracks.size) ?: return
        sessionManager.playQueue(tracks, validIndex)
    }

    fun playCurrentTrack(tracks: List<Track>, selected: Track) {
        val index = safeSearchQueueTrackIndex(tracks, selected)
        if (index == null) {
            // Never guess between two different sources with the same local ID.
            playbackNotice = "No se pudo verificar esta pista. Actualiza la búsqueda e inténtalo nuevamente."
            return
        }
        playbackNotice = null
        sessionManager.playQueue(tracks, index)
    }

    var selectedArtistForDetail by remember { mutableStateOf<SearchArtistResult?>(null) }
    var selectedAlbumForDetail by remember { mutableStateOf<SearchAlbumResult?>(null) }

    // A hidden stale snapshot must not reopen when a future search happens to match.
    LaunchedEffect(
        query,
        selectedFilter,
        structuredResults,
        selectedArtistForDetail?.identityKey,
        selectedArtistForDetail?.ownerLibraryId,
        selectedArtistForDetail?.scopeEpoch,
        selectedArtistForDetail?.projectionRevision,
        selectedAlbumForDetail?.artist,
        selectedAlbumForDetail?.album,
    ) {
        selectedArtistForDetail?.let { snapshot ->
            if (!artistActionAllowed(snapshot) ||
                findCurrentArtist(snapshot) == null
            ) selectedArtistForDetail = null
        }
        selectedAlbumForDetail?.let { snapshot ->
            if (!actionAllowed("ALBUM", snapshot.album) ||
                currentResults().albums.none { it.artist == snapshot.artist && it.album == snapshot.album }) {
                selectedAlbumForDetail = null
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.loadLocalTracks()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceObsidian)
            .testTag("search_screen"),
    ) {
        AeroPremiumBackdrop(accent = TertiaryCyan)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .padding(horizontal = MichiSpacing.screenHorizontal),
        ) {
            Spacer(Modifier.height(MichiSpacing.md))

            // Header
            org.michimusic.mobile.ui.components.AeroSectionHeading(
                eyebrow = "CATÁLOGO LOCAL Y SINCRONIZADO",
                title = "Encontrar música",
            )

            Spacer(Modifier.height(MichiSpacing.md))

            // The actual input is the sole inset instrument on this screen.
            // Keep the IME, BasicTextField and clear action untouched.
            AeroSurface(
                role = AeroSurfaceRole.Content,
                finish = AeroFinish.Inset,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .testTag("search_inset_surface"),
                shape = MichiShapes.md,
                borderStroke = BorderStroke(
                    width = if (visualPreferences.highContrast) 1.2.dp else 0.65.dp,
                    color = focusBorder,
                ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null, // Text field provides the actual accessible label.
                        tint = if (query.isNotEmpty()) PrimaryPinkContainer else TextMuted,
                        modifier = Modifier.size(20.dp),
                    )

                    BasicTextField(
                        value = query,
                        onValueChange = viewModel::setQuery,
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { fieldFocused = it.isFocused }
                            .semantics { contentDescription = "Buscar en la biblioteca" }
                            .testTag("search_text_field"),
                        textStyle = TextStyle(
                            color = PureWhite,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        cursorBrush = SolidColor(PrimaryPinkContainer),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
                        decorationBox = { innerTextField ->
                            if (query.isEmpty()) {
                                Text(
                                    text = "Canciones, artistas, álbumes...",
                                    color = TextMuted,
                                    fontSize = 14.sp,
                                )
                            }
                            innerTextField()
                        },
                    )

                    if (query.isNotEmpty()) {
                        MichiIconAction(
                            icon = Icons.Default.Clear,
                            contentDescription = "Limpiar Búsqueda",
                            onClick = { viewModel.clearSearch() },
                            tint = TextSecondary,
                            iconSize = 18.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "search_clear_button",
                        )
                    }
                }
            }

            Spacer(Modifier.height(MichiSpacing.md))

            // M55: shared selection policy, contrast and responsive targets.
            LazyRow(
                state = filterRailState,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 24.dp),
                modifier = Modifier.testTag("m60_search_filter_rail"),
            ) {
                items(SearchFilter.entries) { filter ->
                    AeroSegmentedChoice(
                        label = filter.displayName,
                        selected = filter == selectedFilter,
                        onClick = { viewModel.setFilter(filter) },
                        treatment = AeroSegmentTreatment.Filter,
                        testTag = "search_filter_${filter.name.lowercase()}",
                    )
                }
            }

            if (filterRailState.canScrollBackward || filterRailState.canScrollForward) {
                Text(
                    text = "Desliza para explorar más filtros",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 5.dp).testTag("search_filter_scroll_hint"),
                )
            }
            // Explicit user action; never reload/scans on every keystroke or timer.
            androidx.compose.material3.TextButton(
                onClick = { viewModel.loadLocalTracks(force = true); playbackNotice = null },
                modifier = Modifier.testTag("search_refresh_catalog"),
            ) { Text("Actualizar resultados", color = TertiaryCyan) }
            playbackNotice?.let { notice ->
                Text(
                    text = notice,
                    color = PrimaryPinkContainer,
                    style = MichiTypography.metadata,
                    modifier = Modifier.testTag("search_playback_notice").semantics {
                        liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                    },
                )
            }

            Spacer(Modifier.height(MichiSpacing.md))

            // Results State
            if (selectedFilter != SearchFilter.PLAYLISTS && searchError != null && !isSearching) {
                Box(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 24.dp), contentAlignment = Alignment.TopCenter) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MichiShapes.lg)
                            .background(
                                org.michimusic.mobile.ui.theme.aeroVerticalGradientBrush(
                                    org.michimusic.mobile.ui.theme.AeroGradientRole.Inset,
                                    LocalVisualPreferences.current.highContrast,
                                ),
                            )
                            .border(0.8.dp, PrimaryPinkContainer.copy(alpha = 0.32f), MichiShapes.lg)
                            .padding(horizontal = 20.dp, vertical = 22.dp)
                            .testTag("search_error_panel"),
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("TU BIBLIOTECA", color = PrimaryPinkContainer,
                            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
                        Text("No se pudo completar la búsqueda", color = PureWhite,
                            style = MichiTypography.cardTitle, fontWeight = FontWeight.SemiBold)
                        Text(searchError.orEmpty(), style = MichiTypography.metadata,
                            color = PureWhite.copy(alpha = 0.84f))
                        Button(
                            onClick = {
                                if (!isSearching && !retryPending) {
                                    retryPending = true
                                    viewModel.loadLocalTracks()
                                }
                            },
                            enabled = !isSearching && !retryPending,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("search_retry_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PrimaryPinkContainer,
                                contentColor = SurfaceObsidian,
                                disabledContainerColor = PrimaryPinkContainer.copy(alpha = 0.32f),
                                disabledContentColor = SurfaceObsidian.copy(alpha = 0.6f),
                            ),
                            shape = MichiShapes.md,
                        ) {
                            Text("Volver a cargar la biblioteca", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (selectedFilter != SearchFilter.PLAYLISTS &&
                (isSearching || (query.length >= 2 && currentResults().requestGeneration < 0L))) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(top = 24.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp).testTag("search_loading_indicator"),
                            color = PrimaryPinkContainer,
                            strokeWidth = 2.dp,
                        )
                        Text("Buscando en tu biblioteca", color = TextSecondary,
                            style = MichiTypography.metadata,
                            modifier = Modifier.testTag("search_loading_label"))
                    }
                }
            } else if (query.isBlank()) {
                SearchEmptyGuidance()
            } else if (query.trim().length < 2) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) {
                    Text("Escribe al menos 2 caracteres para buscar", color = TextSecondary,
                        style = MichiTypography.metadata, modifier = Modifier.testTag("search_minimum_query_hint"))
                }
            } else if (visibleArtists.isEmpty() && visibleAlbums.isEmpty() && visibleTracks.isEmpty() && visiblePlaylists.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(top = 24.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = "Sin coincidencias en ${selectedFilter.displayName}",
                            style = MichiTypography.cardTitle,
                            color = PureWhite,
                            modifier = Modifier.testTag("search_no_results_title"),
                        )
                        Text(
                            text = when (selectedFilter) {
                                SearchFilter.LOSSLESS -> "Prueba otra canción, artista o álbum con archivos Lossless."
                                SearchFilter.DOWNLOADED -> "No hay coincidencias descargadas; revisa Todo."
                                else -> "Prueba otra búsqueda o cambia a Todo para explorar tu biblioteca."
                            },
                            style = MichiTypography.metadata,
                            color = TextSecondary,
                        )
                    }
                }
            } else {
                // Animate only the verified new result snapshot; never keep stale rows interactive.
                val resultReveal = remember(displayResults.requestGeneration, selectedFilter) { Animatable(0f) }
                LaunchedEffect(resultReveal, visualPreferences.reducedMotion) {
                    if (visualPreferences.reducedMotion) resultReveal.snapTo(1f)
                    else resultReveal.animateTo(1f, tween(UI8VisualSpec.searchResultMillis))
                }
                UI9AnchoredLazyColumn(
                    memory = searchScrollMemory,
                    ready = !isSearching,
                    modifier = Modifier.fillMaxSize()
                        .graphicsLayer {
                            alpha = resultReveal.value
                            translationY = (1f - resultReveal.value) * 6.dp.toPx()
                        }
                        .testTag("search_results_list"),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(MichiSpacing.lg),
                ) {
                    // Playlist IDs are live, stable navigation destinations.
                    if (visiblePlaylists.isNotEmpty()) {
                        item(key = "search_playlists_heading") {
                            Text("Playlists", style = MichiTypography.sectionTitle,
                                modifier = Modifier.testTag("search_playlists_heading"))
                        }
                        items(visiblePlaylists, key = { "playlist_${it.id}" }) { playlist ->
                            SearchPlaylistRow(playlist) {
                                val liveQuery = viewModel.query.value
                                val liveFilter = viewModel.selectedFilter.value.name
                                if (playlistSearchNavigationAllowed(playlist.id, liveQuery, liveFilter, playlistEntries)) {
                                    onNavigateToPlaylist(playlist.id)
                                }
                            }
                        }
                    }
                    // 1. Artistas
                    if (visibleArtists.isNotEmpty()) {
                        item(key = "search_artists_heading") {
                            Text(
                                text = "Artistas",
                                style = MichiTypography.sectionTitle,
                            )
                        }
                        items(count = visibleArtists.size, key = { artistScrollKeys[it] }) { index ->
                            val artist = visibleArtists[index]
                            ArtistSearchRow(
                                artist = artist,
                                onClick = {
                                    if (artistActionAllowed(artist)) selectedArtistForDetail = artist
                                },
                            )
                        }
                    }

                    // 2. Álbumes
                    if (visibleAlbums.isNotEmpty()) {
                        item(key = "search_albums_heading") {
                            Text(
                                text = "Álbumes",
                                style = MichiTypography.sectionTitle,
                            )
                        }
                        items(count = visibleAlbums.size, key = { albumScrollKeys[it] }) { index ->
                            val album = visibleAlbums[index]
                            AlbumSearchRow(
                                album = album,
                                onClick = {
                                    if (actionAllowed("ALBUM", album.album)) selectedAlbumForDetail = album
                                },
                            )
                        }
                    }

                    // 3. Canciones
                    if (visibleTracks.isNotEmpty()) {
                        item(key = "search_tracks_heading") {
                            Text(
                                text = "Canciones",
                                style = MichiTypography.sectionTitle,
                            )
                        }
                        items(count = visibleTracks.size, key = { trackScrollKeys[it] }) { index ->
                            val item = visibleTracks[index]
                            val activeTrack = presentation.currentTrack
                            val isAudioPlaying = presentation.isPlaying
                            val isPlayingThis = sameSearchTrackIdentity(activeTrack, item.track)
                            TrackSearchRow(
                                track = item.track,
                                source = item.source,
                                isPlayingThis = isPlayingThis,
                                isAudioPlaying = isAudioPlaying,
                                onClick = {
                                    // Live query and filter can change during the 250ms debounce.
                                    // Recheck against the current StateFlow before playing.
                                    val currentTracks = currentResults().tracks.map { it.track }
                                    val selected = safeSearchQueueTrackIndex(currentTracks, item.track)
                                        ?.let { currentTracks[it] }
                                    if (selected != null && searchTrackActionPermitted(
                                            viewModel.query.value, viewModel.selectedFilter.value.name, selected,
                                        ) && (viewModel.selectedFilter.value != SearchFilter.LOSSLESS || selected.isLossless)) {
                                        // No synchronous disk I/O on the Compose click thread.
                                        // DOWNLOADED membership was checked in SearchViewModel.
                                        playCurrentTrack(currentTracks, selected)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // Artist Detail Dialog
        selectedArtistForDetail?.let { snapshot ->
            // Never queue captured artist tracks after a search refresh/removal/owner/revision change.
            val artistResult = if (artistActionAllowed(snapshot)) findCurrentArtist(snapshot) else null
            if (artistResult == null) {
                selectedArtistForDetail = null
            } else {
                ArtistDetailDialog(
                    artist = artistResult,
                    onDismiss = { selectedArtistForDetail = null },
                    onPlayAll = {
                        if (artistActionAllowed(snapshot)) findCurrentArtist(snapshot)
                            ?.tracks?.takeIf { it.isNotEmpty() }?.let { playQueueSafe(it, 0) }
                        selectedArtistForDetail = null
                    },
                    onShuffle = {
                        if (artistActionAllowed(snapshot)) findCurrentArtist(snapshot)
                            ?.tracks?.takeIf { it.isNotEmpty() }?.shuffled()?.let { playQueueSafe(it, 0) }
                        selectedArtistForDetail = null
                    },
                    onTrackClick = { track ->
                        if (!artistActionAllowed(snapshot)) {
                            selectedArtistForDetail = null
                            return@ArtistDetailDialog
                        }
                        val currentTracks = findCurrentArtist(snapshot)?.tracks.orEmpty()
                        playCurrentTrack(currentTracks, track)
                    },
                )
            }
        }

        // Album Detail Dialog: both artist and album identify the visible collection.
        selectedAlbumForDetail?.let { snapshot ->
            currentResults().albums.firstOrNull { it.artist == snapshot.artist && it.album == snapshot.album }?.let { albumResult ->
                AlbumDetailDialog(
                    album = albumResult,
                    onDismiss = { selectedAlbumForDetail = null },
                    onPlayAll = {
                        if (actionAllowed("ALBUM", snapshot.album)) currentResults().albums.firstOrNull { it.artist == snapshot.artist && it.album == snapshot.album }
                            ?.tracks?.takeIf { it.isNotEmpty() }?.let { playQueueSafe(it, 0) }
                        selectedAlbumForDetail = null
                    },
                    onShuffle = {
                        if (actionAllowed("ALBUM", snapshot.album)) currentResults().albums.firstOrNull { it.artist == snapshot.artist && it.album == snapshot.album }
                            ?.tracks?.takeIf { it.isNotEmpty() }?.shuffled()?.let { playQueueSafe(it, 0) }
                        selectedAlbumForDetail = null
                    },
                    onTrackClick = { track ->
                        if (!actionAllowed("ALBUM", snapshot.album)) return@AlbumDetailDialog
                        val currentTracks = currentResults().albums.firstOrNull { it.artist == snapshot.artist && it.album == snapshot.album }
                            ?.tracks.orEmpty()
                        playCurrentTrack(currentTracks, track)
                    },
                )
            }
        }
    }
}

@Composable
private fun SearchPlaylistRow(playlist: SearchPlaylistEntry, onClick: () -> Unit) {
    val guard = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf("search_playlist", playlist))
    AeroCard(
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .testTag("search_playlist_${playlist.id}"),
        onClick = guard.bind(onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null,
                tint = PrimaryPinkContainer, modifier = Modifier.size(28.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(playlist.name, color = PureWhite, style = MichiTypography.trackTitle,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    text = if (playlist.trackCount == 1) "1 pista registrada"
                        else "${playlist.trackCount} pistas registradas",
                    style = MichiTypography.metadata, color = TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun SearchEmptyGuidance() {
    AeroEmptyEditorial(
        eyebrow = "EXPLORACIÓN PERSONAL",
        title = "Toda tu música, a una búsqueda.",
        description = "Encuentra canciones, artistas, álbumes y playlists de tu biblioteca. Empieza escribiendo arriba.",
        icon = Icons.Default.Search,
        modifier = Modifier.padding(top = 20.dp).testTag("search_empty_editorial"),
    )
}

@Composable
private fun ArtistSearchRow(
    artist: SearchArtistResult,
    onClick: () -> Unit,
) {
    // One click target, no per-result texture or heavy raised glass.
    AeroCard(
        modifier = Modifier
            .fillMaxWidth()
            .ui9RowClickable(listOf("search_artist", artist), onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val representative = artist.sampleTrack
            // Album cover is a representative visual, NOT an asserted artist portrait.
            if (representative != null && (representative.coverId.isNotBlank() ||
                    representative.filepath.isNotBlank())) {
                AlbumArtView(
                    coverStyle = coverStyleFor(representative.coverId.ifEmpty { artist.artist }),
                    imageModel = representative.coverId,
                    fallbackMediaUri = representative.filepath,
                    modifier = Modifier.size(48.dp).clip(CircleShape),
                )
            } else {
                Box(
                    modifier = Modifier.size(48.dp).clip(CircleShape)
                        .background(TertiaryCyan.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = TertiaryCyan,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            val secondaryAliases = artist.aliasCredits.filter { it.isNotBlank() && it != artist.artist }.distinct()
            val aliasSuffix = if (secondaryAliases.isNotEmpty()) " · ${secondaryAliases.joinToString(", ")}" else ""
            Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(
                    text = artist.artist,
                    style = MichiTypography.cardTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = pluralStringResource(R.plurals.songs_in_library, artist.trackCount, artist.trackCount) + aliasSuffix,
                    style = MichiTypography.metadata,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AlbumSearchRow(
    album: SearchAlbumResult,
    onClick: () -> Unit,
) {
    AeroCard(
        modifier = Modifier
            .fillMaxWidth()
            .ui9RowClickable(listOf("search_album", album), onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlbumArtView(
                coverStyle = coverStyleFor(album.sampleTrack?.coverId?.ifEmpty { album.album } ?: album.album),
                imageModel = album.sampleTrack?.coverId,
                fallbackMediaUri = album.sampleTrack?.filepath,
                modifier = Modifier
                    .size(44.dp)
                    .clip(MichiShapes.xs),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = album.album,
                    style = MichiTypography.cardTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = album.artist + " · " + pluralStringResource(
                        R.plurals.themes_count, album.trackCount, album.trackCount,
                    ),
                    style = MichiTypography.metadata,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TrackSearchRow(
    track: Track,
    source: String,
    isPlayingThis: Boolean,
    isAudioPlaying: Boolean,
    onClick: () -> Unit,
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .ui9RowClickable(ui9RenderedTrackEvidence(track), onClick = onClick)
            .testTag("search_track_${track.id}"),
        backgroundColor = if (isPlayingThis) GlassFillHigh else GlassFillLow,
        borderColor = if (isPlayingThis) PrimaryPinkContainer.copy(alpha = 0.4f) else GlassBorderLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlbumArtView(
                coverStyle = coverStyleFor(track.coverId.ifEmpty { track.title }),
                imageModel = track.coverId,
                fallbackMediaUri = track.filepath,
                modifier = Modifier
                    .size(44.dp)
                    .clip(MichiShapes.xs),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = if (isPlayingThis) PrimaryPinkContainer else PureWhite,
                    style = MichiTypography.trackTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(track.artist.takeIf { it.isNotBlank() },
                        track.album.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = MichiTypography.metadata,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        source.takeIf { it.isNotBlank() },
                        track.format.takeIf { it.isNotBlank() },
                    ).joinToString(" · "),
                    style = MichiTypography.metadata,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("search_track_origin_${track.id}"),
                )
            }

            Text(
                text = formatTimeMillis(track.duration),
                style = MichiTypography.metadata,
            )

            if (isPlayingThis && isAudioPlaying) {
                EqualizerWaveBars(
                    isPlaying = true,
                    color = PrimaryPinkContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ArtistDetailDialog(
    artist: SearchArtistResult,
    onDismiss: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onTrackClick: (Track) -> Unit,
) {
    UI8SearchDetailDialog(onDismiss = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = SurfaceContainer,
            border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderHigh),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = artist.artist,
                            color = PureWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = pluralStringResource(R.plurals.themes_in_library, artist.trackCount, artist.trackCount),
                            color = TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    MichiIconAction(
                        icon = Icons.Filled.Close,
                        contentDescription = "Cerrar",
                        onClick = onDismiss,
                        tint = TextSecondary,
                        iconSize = 18.dp,
                        minTargetSize = MichiSpacing.minTouchTarget,
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val revision = remember(artist.tracks) { Any() }
                    val playGuard = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(revision, "play"))
                    val shuffleGuard = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(revision, "shuffle"))
                    Button(
                        onClick = { playGuard.dispatch(onPlayAll) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp).then(playGuard.modifier),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                        shape = MichiShapes.sm,
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reproducir", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = { shuffleGuard.dispatch(onShuffle) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp).then(shuffleGuard.modifier),
                        shape = MichiShapes.sm,
                    ) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp), tint = PureWhite)
                        Spacer(Modifier.width(4.dp))
                        Text("Aleatorio", fontSize = 12.sp, color = PureWhite)
                    }
                }

                Spacer(Modifier.height(14.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(searchDetailHeight(artist.tracks.size,
                            LocalDensity.current.fontScale, hasSubtitle = true,
                            availableViewport = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp)),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(artist.tracks) { track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MichiShapes.xs)
                                .heightIn(min = 48.dp)
                                .ui9RowClickable(ui9RenderedTrackEvidence(track)) { onTrackClick(track) }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    color = PureWhite,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.album,
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = formatTimeMillis(track.duration),
                                color = TextMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumDetailDialog(
    album: SearchAlbumResult,
    onDismiss: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onTrackClick: (Track) -> Unit,
) {
    UI8SearchDetailDialog(onDismiss = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = SurfaceContainer,
            border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderHigh),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AlbumArtView(
                            coverStyle = coverStyleFor(album.sampleTrack?.coverId?.ifEmpty { album.album } ?: album.album),
                            imageModel = album.sampleTrack?.coverId,
                fallbackMediaUri = album.sampleTrack?.filepath,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(MichiShapes.xs),
                        )
                        Column {
                            Text(
                                text = album.album,
                                color = PureWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = album.artist + " · " + pluralStringResource(
                        R.plurals.themes_count, album.trackCount, album.trackCount,
                    ),
                                color = TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    MichiIconAction(
                        icon = Icons.Filled.Close,
                        contentDescription = "Cerrar",
                        onClick = onDismiss,
                        tint = TextSecondary,
                        iconSize = 18.dp,
                        minTargetSize = MichiSpacing.minTouchTarget,
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val revision = remember(album.tracks) { Any() }
                    val playGuard = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(revision, "play"))
                    val shuffleGuard = org.michimusic.mobile.ui.components.rememberUI9RowGuard(listOf(revision, "shuffle"))
                    Button(
                        onClick = { playGuard.dispatch(onPlayAll) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp).then(playGuard.modifier),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                        shape = MichiShapes.sm,
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reproducir", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = { shuffleGuard.dispatch(onShuffle) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp).then(shuffleGuard.modifier),
                        shape = MichiShapes.sm,
                    ) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp), tint = PureWhite)
                        Spacer(Modifier.width(4.dp))
                        Text("Aleatorio", fontSize = 12.sp, color = PureWhite)
                    }
                }

                Spacer(Modifier.height(14.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(searchDetailHeight(album.tracks.size,
                            LocalDensity.current.fontScale, hasSubtitle = false,
                            availableViewport = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp)),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(album.tracks) { track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MichiShapes.xs)
                                .heightIn(min = 48.dp)
                                .ui9RowClickable(ui9RenderedTrackEvidence(track)) { onTrackClick(track) }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = track.title,
                                color = PureWhite,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = formatTimeMillis(track.duration),
                                color = TextMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}
