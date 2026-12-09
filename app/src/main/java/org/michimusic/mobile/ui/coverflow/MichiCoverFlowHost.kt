package org.michimusic.mobile.ui.coverflow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import org.michimusic.mobile.ui.theme.PureWhite
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.MutatePriority
import org.michimusic.mobile.ui.components.ui9RowClickable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.michimusic.mobile.library.coverflow.CoverFlowAlbum
import org.michimusic.mobile.ui.components.aeroCoverFlowShouldAnimate
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.coverStyleFor
import org.michimusic.mobile.ui.theme.aeroCoverFlowFrame
import org.michimusic.mobile.ui.theme.LocalVisualPreferences

/**
 * Native Compose CoverFlow; carátulas reales, perspectiva sobria y sin reflejos ficticios.
 * Los laterales seleccionan; tocar la portada central ABRE el detalle del álbum.
 * Reproducción y cola permanecen acciones explícitas fuera de este componente.
 */
@Composable
fun MichiCoverFlowHost(
    albums: List<CoverFlowAlbum>,
    onCurrentChanged: (Int) -> Unit = {},
    onAlbumClick: (Int) -> Unit = {},
    initialPage: Int = 0,
    selectedAlbumId: String? = null,
    onAlbumSelected: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onAlbumClickById: ((String) -> Unit)? = null,
) {
    if (albums.isEmpty()) return
    val initialTargetPage = if (selectedAlbumId != null) {
        val found = albums.indexOfFirst { it.id == selectedAlbumId }
        if (found >= 0) found else initialPage
    } else initialPage

    val state = rememberPagerState(
        initialPage = safeCoverFlowIndex(initialTargetPage, albums.size),
        pageCount = { albums.size },
    )
    val visualPrefs = LocalVisualPreferences.current
    val reducedMotion = visualPrefs.reducedMotion
    val highContrast = visualPrefs.highContrast
    val density = LocalDensity.current.density
    val latestCurrentChanged = rememberUpdatedState(onCurrentChanged)
    val latestAlbumSelected = rememberUpdatedState(onAlbumSelected)
    val latestAlbumClick = rememberUpdatedState(onAlbumClick)
    val latestOpenById = rememberUpdatedState(onAlbumClickById)
    val latestSelectedAlbumId = rememberUpdatedState(selectedAlbumId)
    val latestReducedMotion = rememberUpdatedState(reducedMotion)
    val latestAlbums = rememberUpdatedState(albums)
    val albumIds = remember(albums) { albums.map { it.id } }
    val revision = remember(albumIds, selectedAlbumId) { Any() }
    val latestRevision = rememberUpdatedState(revision)
    val aligned = remember(revision) { mutableStateOf(false) }
    val sideRequest = remember(revision) { mutableStateOf<UI9CoverFlowIntent?>(null) }
    val pageKeys = remember(albumIds) { coverFlowStablePageKeys(albumIds) }
    val lastNotified = remember(state) { mutableStateOf<Pair<String, Int>?>(null) }

    fun centeredIndex(): Int? {
        val index = state.currentPage
        val key = pageKeys.getOrNull(index)
        return ui9CoverFlowCenteredIndex(index, state.settledPage, state.currentPageOffsetFraction,
            state.isScrollInProgress, key != null && state.layoutInfo.visiblePagesInfo.any {
                it.index == index && it.key == key
            }, albumIds.size)
    }

    // Both external alignment and side-cover animation belong to this one revision.
    // PreventUserInput revokes a native drag/fling before external alignment can publish.
    LaunchedEffect(state, revision) {
        fun current() = latestRevision.value === revision
        suspend fun snapAuthoritatively(target: Int) {
            if (!current()) return
            state.scroll(MutatePriority.PreventUserInput) {
                with(state) {
                    updateTargetPage(target)
                    updateCurrentPage(target, 0f)
                }
            }
        }
        val target = org.michimusic.mobile.ui.components.ui9RestoredPage(
            albumIds, selectedAlbumId ?: lastNotified.value?.first, state.currentPage,
        ) ?: return@LaunchedEffect
        // For a changed catalog, pin the index to the newly requested key and await measured evidence.
        // Unlike a side tap, an external revision deliberately snaps instead of racing a fling.
        if (centeredIndex() != target) snapAuthoritatively(target)
        snapshotFlow { centeredIndex() == target }.first { it }
        if (!current()) return@LaunchedEffect
        aligned.value = true
        var lastSelectedPublication: Pair<String, Int>? = null
        snapshotFlow {
            val request = sideRequest.value
            ui9CoverFlowEvent(request, if (request == null) centeredIndex() else null)
        }
            .filterNotNull().collect { event ->
            if (!current()) return@collect
            when (event) {
                is UI9CoverFlowEvent.Select -> {
                    val request = event.intent
                    try {
                        if (!request.matches(latestRevision.value, latestAlbums.value.map { it.id })) return@collect
                        // Pager mutation can cancel the animation's child Job. The revision owner
                        // survives only that cancellation, never cancellation by a newer revision.
                        if (aeroCoverFlowShouldAnimate(latestReducedMotion.value)) {
                            coroutineScope { launch { state.animateScrollToPage(request.index) }.join() }
                        }
                        if (!current() || !request.matches(latestRevision.value, latestAlbums.value.map { it.id })) return@collect
                        if (centeredIndex() != request.index) snapAuthoritatively(request.index)
                        snapshotFlow { centeredIndex() == request.index }.first { it }
                    } finally {
                        if (sideRequest.value === request) sideRequest.value = null
                    }
                }
                is UI9CoverFlowEvent.Centered -> {
                    val index = event.index
                    if (sideRequest.value != null || centeredIndex() != index) return@collect
                    val live = latestAlbums.value
                    val id = live.getOrNull(index)?.id ?: return@collect
                    if (org.michimusic.mobile.ui.components.ui9UniquePageIndex(live.map { it.id }, id) != index) return@collect
                    val observation = id to index
                    if (lastSelectedPublication != observation) lastSelectedPublication = null
                    if (lastNotified.value != observation) {
                        lastNotified.value = observation
                        latestCurrentChanged.value(index)
                    }
                    if (current() && latestAlbums.value.getOrNull(index)?.id == id &&
                        sideRequest.value == null && centeredIndex() == index &&
                        id != latestSelectedAlbumId.value && lastSelectedPublication != observation) {
                        lastSelectedPublication = observation
                        latestAlbumSelected.value?.invoke(id)
                    }
                    // A parent may decline a selection; allow a genuinely later departure/return.
                    if (id == latestSelectedAlbumId.value) lastSelectedPublication = null
                }
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Capture the BoxWithConstraints receiver once: nested lambdas lose the
        // implicit scope and must not re-resolve an unrelated Dp property.
        val containerWidth = maxWidth
        val containerHeight = maxHeight
        // Avoid invalid pager sizes during zero-constraint measurement.
        if (containerWidth <= 0.dp || containerHeight <= 0.dp) return@BoxWithConstraints
        // Reserve the navigation strip before sizing the artwork; do not crop it in landscape.
        val navigationHeight = if (albumIds.size > 1)
            org.michimusic.mobile.ui.components.ui9DeckNavigationGeometry(containerWidth.value.coerceAtMost(420f)).heightDp.dp
            else 0.dp
        val availableArtHeight = (containerHeight - navigationHeight - 20.dp).coerceAtLeast(1.dp)
        // No fake floor mirror: intensity only changes the static frame and contact elevation.
        val pageWidth = minOf(coverFlowPageWidthDp(containerWidth.value).dp, availableArtHeight)
        val sidePadding = ((containerWidth - pageWidth) / 2).coerceAtLeast(0.dp)
        val navigationPosition = remember(revision, state) {
            androidx.compose.runtime.derivedStateOf { centeredIndex() }
        }.value
        val authority = org.michimusic.mobile.ui.components.rememberUI9GestureAuthority()
        fun requestStep(step: Int) {
            if (authority.captureLifetime() == null || !aligned.value || sideRequest.value != null ||
                latestRevision.value !== revision) return
            val expected = navigationPosition ?: return
            val live = latestAlbums.value.map { it.id }
            sideRequest.value = ui9CoverFlowStepIntent(revision, albumIds, live, expected, centeredIndex(), step)
                ?: return
        }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(
            state = state,
            userScrollEnabled = aligned.value && sideRequest.value == null,
            modifier = Modifier.fillMaxWidth().then(if (containerHeight.value.isFinite()) Modifier.weight(1f)
                else Modifier.height(pageWidth + 20.dp)).testTag("michi_coverflow_compose"),
            pageSize = PageSize.Fixed(pageWidth),
            contentPadding = PaddingValues(horizontal = sidePadding),
            pageSpacing = if (containerWidth < 350.dp) 8.dp else 12.dp,
            key = { index -> pageKeys[index] },
        ) { page ->
            val album = albums.getOrNull(page) ?: return@HorizontalPager
            val offset = remember(state, page) { { (state.currentPage - page) + state.currentPageOffsetFraction } }
            val frame = rememberUI9CoverFlowFrame(offset, visualPrefs.coverFlowReflection, reducedMotion, highContrast)
            // Only the discrete frame is read in composition. Continuous geometry is read in the layer.
            val reflection = frame.value
            androidx.compose.runtime.key(revision, album) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                        .graphicsLayer {
                            val visual = coverFlowGeometry(offset(), reducedMotion)
                            rotationY = if (highContrast) 0f else visual.rotationY
                            cameraDistance = 24f * density
                            scaleX = visual.scale
                            scaleY = visual.scale
                            alpha = if (highContrast) 1f else visual.opacity
                            shadowElevation = frame.value.shadowElevationDp * density
                        }
                        .clip(RoundedCornerShape(16.dp))
                        .then(
                            if (reflection.borderAlpha > 0f) {
                                Modifier.border(
                                    reflection.borderWidthDp.dp,
                                    Color.White.copy(alpha = reflection.borderAlpha),
                                    RoundedCornerShape(16.dp),
                                )
                            } else Modifier
                        )
                        .ui9RowClickable(
                            identity = listOf(revision, album.id, page, page == state.settledPage),
                            enabled = aligned.value && sideRequest.value == null && !state.isScrollInProgress &&
                                org.michimusic.mobile.ui.components.ui9UniquePageIndex(albumIds, album.id) == page,
                        ) {
                            if (latestRevision.value !== revision || !aligned.value || sideRequest.value != null) return@ui9RowClickable
                            val centered = centeredIndex() ?: return@ui9RowClickable
                            val request = UI9CoverFlowIntent(revision, album.id, page)
                            if (!request.matches(latestRevision.value, latestAlbums.value.map { it.id })) return@ui9RowClickable
                            if (page == centered) {
                                val openById = latestOpenById.value
                                if (openById != null) openById(album.id) else latestAlbumClick.value(page)
                            } else {
                                // Synchronous reservation; no independent coroutine can outlive the revision.
                                sideRequest.value = request
                            }
                        }
                        .semantics(mergeDescendants = true) {
                            selected = aligned.value && sideRequest.value == null && page == state.settledPage && !state.isScrollInProgress
                            contentDescription = "${album.title}, ${album.artist}. " +
                                (if (page == state.settledPage && !state.isScrollInProgress)
                                    "Toca para abrir la ficha del álbum" else "Toca para seleccionar esta portada")
                        }
                        .testTag("coverflow_album_${album.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    AlbumArtView(
                        coverStyle = coverStyleFor(album.coverUri.ifBlank { album.id }),
                        imageModel = album.coverUri,
                        fallbackMediaUri = album.sourceAudioUri,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                        cornerRadius = 16.dp,
                    )
                }
            }
        }
        if (albumIds.size > 1) {
            val available = aligned.value && sideRequest.value == null && navigationPosition != null
            val index = navigationPosition ?: state.settledPage.coerceIn(0, albumIds.lastIndex)
            org.michimusic.mobile.ui.components.UI9DeckNavigationControls(
                identity = listOf(revision, index), position = index + 1, count = albumIds.size,
                label = "Álbum", previousLabel = "Álbum anterior", nextLabel = "Álbum siguiente",
                enabled = available, tag = "ui9_coverflow_nav", onPrevious = { requestStep(-1) },
                onNext = { requestStep(1) }, previousEnabled = index > 0,
                nextEnabled = index < albumIds.lastIndex,
            )
        }
        }
    }
}
