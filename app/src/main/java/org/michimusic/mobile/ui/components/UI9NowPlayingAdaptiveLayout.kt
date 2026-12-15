package org.michimusic.mobile.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Now Playing adaptive vertical composition.
 *
 * The header, metadata, seeker/times, transport, secondary actions and the
 * complete footer (next track + Signal Truth strip + notice) are measured as
 * real Compose blocks exactly once. Only the square artwork is flexible: it
 * receives `min(content width, Hsafe - fixed measured budget)`. No fixed
 * percentages, no onGloballyPositioned feedback, no duplicated interactive
 * targets. When even the compact profile cannot fit a reasonable square, the
 * measured content grows beyond the viewport and becomes scrollable while the
 * header stays at the top of the content; all controls remain reachable.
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

    Box(
        modifier = modifier.fillMaxWidth().height(safeHeight)
            .verticalScroll(scrollState)
            .testTag("now_playing_adaptive_scroll"),
    ) {
        SubcomposeLayout(
            modifier = Modifier.fillMaxWidth().testTag("now_playing_adaptive_layout"),
        ) { constraints ->
            val safeWidthPx = constraints.maxWidth
            if (safeWidthPx <= 0 || safeHeightPx <= 0) {
                return@SubcomposeLayout layout(safeWidthPx.coerceAtLeast(0), safeHeightPx) {}
            }
            val densityScale = density.density
            val safeWidthDp = safeWidthPx / densityScale
            val safeHeightDp = safeHeightPx / densityScale
            val horizontalMarginPx = with(density) {
                UI9_NOW_PLAYING_NORMAL_SPACING.horizontalMarginDp.dp.roundToPx()
            }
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

            // Interactive siblings are composed and measured once. They never
            // depend on the metadata typography decision below.
            val headerPlaceable = measureSlot("header", header)
            val seekerPlaceable = measureSlot("seeker", seeker)
            val transportPlaceable = measureSlot("transport", transport)
            val actionsPlaceable = measureSlot("actions", actions)
            val footerPlaceable = measureSlot("footer", footer)

            fun pxToDp(px: Int): Float = px / densityScale
            val provisional = UI9NowPlayingLayoutInput(
                safeWidthDp = safeWidthDp,
                safeHeightDp = safeHeightDp,
                fontScale = fontScale,
                headerHeightDp = pxToDp(headerPlaceable.height),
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
            val spacing = metrics.spacing
            val topMarginPx = with(density) { spacing.topMarginDp.dp.roundToPx() }
            val bottomMarginPx = with(density) { spacing.bottomMarginDp.dp.roundToPx() }
            val gapsPx = spacing.externalGapsDp.map { gap ->
                with(density) { gap.dp.roundToPx() }
            }
            // Pixel-accurate budget: gaps and margins round individually, so
            // deriving the artwork from the dp estimate can leave a 1-3px
            // overflow on non-integer densities. Use the real measured pixels.
            val fixedHeightPx = topMarginPx + bottomMarginPx + gapsPx.sum() +
                headerPlaceable.height + metadataPlaceable.height +
                seekerPlaceable.height + transportPlaceable.height +
                actionsPlaceable.height + footerPlaceable.height
            val minimumFitArtworkPx = with(density) {
                minOf(UI9_NOW_PLAYING_MIN_FIT_ARTWORK_DP, metrics.contentWidthDp)
                    .dp.roundToPx()
            }.coerceAtLeast(0)
            val remainingPx = safeHeightPx - fixedHeightPx
            val scrollable = remainingPx < minimumFitArtworkPx
            val artworkSidePx = if (scrollable) {
                val preferredPx = with(density) {
                    UI9_NOW_PLAYING_PREFERRED_ARTWORK_DP.dp.roundToPx()
                }
                minOf(contentWidthPx, maxOf(preferredPx, minimumFitArtworkPx))
            } else {
                minOf(contentWidthPx, remainingPx.coerceAtLeast(0))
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

            var cursorY = topMarginPx
            val placements = mutableListOf<Pair<Placeable, Pair<Int, Int>>>()
            fun add(placeable: Placeable, gapAfterPx: Int) {
                val x = ((safeWidthPx - placeable.width) / 2).coerceAtLeast(0)
                placements += placeable to (x to cursorY)
                cursorY += placeable.height + gapAfterPx
            }
            add(headerPlaceable, gapsPx[0])
            add(artworkPlaceable, gapsPx[1])
            add(metadataPlaceable, gapsPx[2])
            add(seekerPlaceable, gapsPx[3])
            add(transportPlaceable, gapsPx[4])
            add(actionsPlaceable, gapsPx[5])
            add(footerPlaceable, bottomMarginPx)
            val contentHeightPx = cursorY
            val layoutHeightPx = maxOf(safeHeightPx, contentHeightPx)
            layout(safeWidthPx, layoutHeightPx) {
                placements.forEach { (placeable, coordinates) ->
                    placeable.placeRelative(coordinates.first, coordinates.second)
                }
            }
        }
    }
}
