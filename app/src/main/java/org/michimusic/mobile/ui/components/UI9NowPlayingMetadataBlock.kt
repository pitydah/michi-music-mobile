package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.ui.motion.AeroTrackTitleMotion
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.PureWhite

private const val UI9_NOW_PLAYING_INDEXED_NOTICE =
    "Índice local · archivo no revalidado"

internal data class UI9NowPlayingMetadataTypography(
    val titleStyle: TextStyle,
    val artistStyle: TextStyle,
    val noticeStyle: TextStyle,
)

internal fun ui9NowPlayingMetadataTypography(compact: Boolean): UI9NowPlayingMetadataTypography =
    UI9NowPlayingMetadataTypography(
        titleStyle = MichiTypography.screenTitle.copy(
            fontSize = if (compact) 22.sp else 25.sp,
            lineHeight = if (compact) 27.sp else 30.sp,
            fontWeight = FontWeight.SemiBold,
        ),
        artistStyle = MichiTypography.sectionTitle.copy(
            fontSize = if (compact) 16.sp else 18.sp,
            lineHeight = if (compact) 22.sp else 24.sp,
            fontWeight = FontWeight.Normal,
        ),
        noticeStyle = MichiTypography.microLabel,
    )

private fun measuredTextHeightPx(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    maxWidthPx: Int,
    maxLines: Int,
): Int {
    if (maxWidthPx <= 0) return 0
    return measurer.measure(
        text = AnnotatedString(text),
        style = style,
        overflow = TextOverflow.Ellipsis,
        softWrap = true,
        maxLines = maxLines,
        constraints = Constraints(maxWidth = maxWidthPx),
    ).size.height
}

/** Used only by the outer adaptive layout to choose a profile before composing
 * the real metadata block once (no duplicate interactive favorite target). */
internal fun ui9NowPlayingMetadataEstimatedHeightPx(
    measurer: TextMeasurer,
    title: String,
    artist: String,
    showIndexedNotice: Boolean,
    blockWidthPx: Int,
    compact: Boolean,
    fontScale: Float,
    density: Density,
): Int {
    val width = blockWidthPx.coerceAtLeast(0)
    if (width == 0) return 0
    val typography = ui9NowPlayingMetadataTypography(compact)
    val favoritePx = with(density) { 48.dp.roundToPx() }
    val gapPx = with(density) { 4.dp.roundToPx() }
    val titleWidthPx = (width - favoritePx * 2).coerceAtLeast(0)
    val titleHeightPx = measuredTextHeightPx(
        measurer, title, typography.titleStyle, titleWidthPx, maxLines = 2,
    )
    val titleRowHeightPx = maxOf(favoritePx, titleHeightPx)
    val artistWidthPx = (width * 0.86f).toInt().coerceAtLeast(0)
    val artistHeightPx = measuredTextHeightPx(
        measurer, artist, typography.artistStyle, artistWidthPx, maxLines = 1,
    )
    val noticeHeightPx = if (showIndexedNotice) {
        val noticeWidthPx = (width * 0.9f).toInt().coerceAtLeast(0)
        measuredTextHeightPx(
            measurer,
            UI9_NOW_PLAYING_INDEXED_NOTICE,
            typography.noticeStyle,
            noticeWidthPx,
            maxLines = if (!fontScale.isFinite() || fontScale >= 1.3f) 2 else 1,
        )
    } else 0
    return titleRowHeightPx + gapPx + artistHeightPx +
        if (showIndexedNotice) gapPx + noticeHeightPx else 0
}

/**
 * Compact, measured metadata block.
 *
 * The title row is max(real title text, 48dp favorite target); the title is
 * bottom-aligned so its optical gap to the artist stays 4dp even when a short
 * title sits above the favorite button. No empty notice slot is composed when
 * [showIndexedNotice] is false. Long titles measure up to two lines and the
 * flexible artwork absorbs the measured increase.
 */
@Composable
internal fun UI9NowPlayingMetadataBlock(
    trackId: String?,
    title: String,
    artist: String,
    showIndexedNotice: Boolean,
    compact: Boolean,
    favorite: @Composable () -> Unit,
) {
    val typography = ui9NowPlayingMetadataTypography(compact)
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val measurer = rememberTextMeasurer()
    val noticeLines = if (!fontScale.isFinite() || fontScale >= 1.3f) 2 else 1
    val favoritePx = with(density) { 48.dp.roundToPx() }
    val gapPx = with(density) { 4.dp.roundToPx() }

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().testTag("now_playing_metadata_block"),
    ) {
        val widthPx = constraints.maxWidth
        val titleWidthPx = (widthPx - favoritePx * 2).coerceAtLeast(0)
        val titleHeightPx = measuredTextHeightPx(
            measurer, title, typography.titleStyle, titleWidthPx, maxLines = 2,
        )
        val titleRowHeightPx = maxOf(favoritePx, titleHeightPx)
        val titleHeight = with(density) { titleHeightPx.toDp() }
        val titleRowHeight = with(density) { titleRowHeightPx.toDp() }
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(with(density) { gapPx.toDp() }),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(titleRowHeight),
                verticalAlignment = Alignment.Bottom,
            ) {
                Spacer(Modifier.width(48.dp))
                Box(
                    modifier = Modifier.weight(1f).height(titleHeight)
                        .testTag("now_playing_title_slot"),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    AeroTrackTitleMotion(
                        trackId = trackId,
                        title = title,
                        style = typography.titleStyle,
                        color = PureWhite,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box(
                    modifier = Modifier.align(Alignment.CenterVertically).size(48.dp),
                    contentAlignment = Alignment.Center,
                ) { favorite() }
            }
            Box(
                modifier = Modifier.fillMaxWidth().testTag("now_playing_artist_slot"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = artist,
                    style = typography.artistStyle,
                    color = Color(0xCCFFFFFF),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(0.86f),
                )
            }
            if (showIndexedNotice) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = UI9_NOW_PLAYING_INDEXED_NOTICE,
                        style = typography.noticeStyle,
                        color = Color(0x99FFFFFF),
                        maxLines = noticeLines,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(0.9f)
                            .testTag("now_playing_indexed_people_notice"),
                    )
                }
            }
        }
    }
}
