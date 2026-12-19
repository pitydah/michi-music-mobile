package org.michimusic.mobile.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Now Playing adaptive vertical composition with a pinned header.
 *
 * The header (close + Michi Control) is measured once and stays outside the
 * body scroll viewport. Only artwork is flexible; every other block is measured
 * from its real Compose height. On exceptional font sizes or short landscape
 * viewports the body scrolls while close and control remain reachable.
 */
@Composable
internal fun UI9NowPlayingAdaptiveLayout(
    safeHeight: Dp,
    trackId: String?,
    title: String,
    artist: String,
    showIndexedNotice: Boolean,
    header: @Composable () -> Unit,
    artwork: @Composable (Dp) -> Unit,
    favorite: @Composable () -> Unit,
    seeker: @Composable () -> Unit,
    transport: @Composable () -> Unit,
    actions: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
) {
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val textMeasurer = rememberTextMeasurer()
    val safeHeightPx = with(density) { safeHeight.roundToPx() }.coerceAtLeast(0)
    var headerHeightPx by remember { mutableStateOf(0) }
    var compactChosen by remember { mutableStateOf<Boolean?>(null) }
    val topMargin = if (compactChosen == true) {
        UI9_NOW_PLAYING_COMPACT_SPACING.topMarginDp
    } else UI9_NOW_PLAYING_NORMAL_SPACING.topMarginDp
    val horizontalMargin = UI9_NOW_PLAYING_NORMAL_SPACING.horizontalMarginDp.dp

    Column(
        modifier = modifier.fillMaxWidth().height(safeHeight)
            .testTag("now_playing_adaptive_layout"),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth()
                .padding(top = topMargin.dp, start = horizontalMargin, end = horizontalMargin),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .onSizeChanged { if (it.height != headerHeightPx) headerHeightPx = it.height },
            ) {
                header()
            }
        }
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f)
                .verticalScroll(scrollState)
                .testTag("now_playing_adaptive_scroll"),
        ) {
            SubcomposeLayout(
                modifier = Modifier.fillMaxWidth().testTag("now_playing_adaptive_layout_body"),
            ) { constraints ->
                val safeWidthPx = constraints.maxWidth
                if (safeWidthPx <= 0 || safeHeightPx <= 0) {
                    return@SubcomposeLayout layout(safeWidthPx.coerceAtLeast(0), 0) {}
                }
                val densityScale = density.density
                val safeWidthDp = safeWidthPx / densityScale
                val safeHeightDp = safeHeightPx / densityScale
                val horizontalMarginPx = with(density) { horizontalMargin.roundToPx() }
                val contentWidthPx = (safeWidthPx - horizontalMarginPx * 2).coerceAtLeast(0)
                val infiniteHeight = Constraints.Infinity

                fun measureSlot(slotId: String, content: @Composable () -> Unit): Placeable =
                    subcompose(slotId, content).first().measure(
                        Constraints(
                            minWidth = 0,
                            maxWidth = contentWidthPx,
                            minHeight = 0,
                            maxHeight = infiniteHeight,
                        ),
                    )

                val headerHeightDp = headerHeightPx / densityScale
                val seekerPlaceable = measureSlot("seeker", seeker)
                val transportPlaceable = measureSlot("transport", transport)
                val actionsPlaceable = measureSlot("actions", actions)
                val footerPlaceable = measureSlot("footer", footer)

                fun pxToDp(px: Int): Float = px / densityScale
                val provisional = UI9NowPlayingLayoutInput(
                    safeWidthDp = safeWidthDp,
                    safeHeightDp = safeHeightDp,
                    fontScale = fontScale,
                    headerHeightDp = headerHeightDp,
                    metadataNormalHeightDp = pxToDp(
                        ui9NowPlayingMetadataEstimatedHeightPx(
                            textMeasurer, title, artist, showIndexedNotice, contentWidthPx,
                            compact = false, fontScale = fontScale, density = density,
                        ),
                    ),
                    metadataCompactHeightDp = pxToDp(
                        ui9NowPlayingMetadataEstimatedHeightPx(
                            textMeasurer, title, artist, showIndexedNotice, contentWidthPx,
                            compact = true, fontScale = fontScale, density = density,
                        ),
                    ),
                    seekerHeightDp = pxToDp(seekerPlaceable.height),
                    transportHeightDp = pxToDp(transportPlaceable.height),
                    actionsHeightDp = pxToDp(actionsPlaceable.height),
                    footerHeightDp = pxToDp(footerPlaceable.height),
                )
                val compact = ui9NowPlayingLayoutMetrics(provisional).compact
                val metadataPlaceable = subcompose("metadata") {
                    UI9NowPlayingMetadataBlock(
                        trackId = trackId,
                        title = title,
                        artist = artist,
                        showIndexedNotice = showIndexedNotice,
                        compact = compact,
                        favorite = favorite,
                    )
                }.first().measure(
                    Constraints(
                        minWidth = contentWidthPx,
                        maxWidth = contentWidthPx,
                        minHeight = 0,
                        maxHeight = infiniteHeight,
                    ),
                )
                val actualMetadataDp = pxToDp(metadataPlaceable.height)
                val measuredInput = provisional.copy(
                    metadataNormalHeightDp = if (compact) provisional.metadataNormalHeightDp else actualMetadataDp,
                    metadataCompactHeightDp = if (compact) actualMetadataDp else provisional.metadataCompactHeightDp,
                )
                val metrics = ui9NowPlayingLayoutMetrics(measuredInput, forcedCompact = compact)
                if (compactChosen != compact) compactChosen = compact
                val spacing = metrics.spacing
                val gapsPx = spacing.externalGapsDp.map { gap ->
                    with(density) { gap.dp.roundToPx() }
                }
                val bottomMarginPx = with(density) { spacing.bottomMarginDp.dp.roundToPx() }
                val minimumFitArtworkPx = with(density) {
                    minOf(UI9_NOW_PLAYING_MIN_FIT_ARTWORK_DP, metrics.contentWidthDp)
                        .dp.roundToPx()
                }.coerceAtLeast(0)
                // Use the same pixel-accurate fixed budget as the header/margins:
                val fixedHeightPx = with(density) { spacing.topMarginDp.dp.roundToPx() } +
                    bottomMarginPx + gapsPx.sum() +
                    headerHeightPx + metadataPlaceable.height +
                    seekerPlaceable.height + transportPlaceable.height +
                    actionsPlaceable.height + footerPlaceable.height
                val exactRemainingPx = safeHeightPx - fixedHeightPx
                val scrollable = exactRemainingPx < minimumFitArtworkPx
                val artworkSidePx = if (scrollable) {
                    val preferredPx = with(density) { UI9_NOW_PLAYING_PREFERRED_ARTWORK_DP.dp.roundToPx() }
                    minOf(contentWidthPx, maxOf(preferredPx, minimumFitArtworkPx))
                } else {
                    minOf(contentWidthPx, exactRemainingPx.coerceAtLeast(0))
                }
                val artworkSideDp = with(density) { artworkSidePx.toDp() }
                val artworkPlaceable = subcompose("artwork") {
                    artwork(artworkSideDp)
                }.first().measure(
                    Constraints(
                        minWidth = 0,
                        maxWidth = contentWidthPx,
                        minHeight = 0,
                        maxHeight = infiniteHeight,
                    ),
                )

                var cursorY = gapsPx[0]
                val placements = mutableListOf<Pair<Placeable, Pair<Int, Int>>>()
                fun add(placeable: Placeable, gapAfterPx: Int) {
                    val x = ((safeWidthPx - placeable.width) / 2).coerceAtLeast(0)
                    placements += placeable to (x to cursorY)
                    cursorY += placeable.height + gapAfterPx
                }
                add(artworkPlaceable, gapsPx[1])
                add(metadataPlaceable, gapsPx[2])
                add(seekerPlaceable, gapsPx[3])
                add(transportPlaceable, gapsPx[4])
                add(actionsPlaceable, gapsPx[5])
                add(footerPlaceable, bottomMarginPx)
                val contentHeightPx = cursorY
                layout(safeWidthPx, contentHeightPx) {
                    placements.forEach { (placeable, coordinates) ->
                        placeable.placeRelative(coordinates.first, coordinates.second)
                    }
                }
            }
        }
    }
}
