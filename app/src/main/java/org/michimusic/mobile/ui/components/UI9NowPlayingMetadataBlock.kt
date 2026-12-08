package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.ui.motion.AeroTrackTitleMotion
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.PureWhite

/** Stable reservation based on typography and density, not the current text.
 * The extra 4dp allow font metrics breathing room. Text stays bounded and
 * ellipsizes; the enclosing player scrolls on short windows. */
@Composable
private fun UI9NowPlayingTextSlot(
    style: TextStyle,
    lines: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    Box(modifier.height(lineHeight * lines + 4.dp), contentAlignment = Alignment.Center) {
        content()
    }
}

/** Reserve the same two title lines, one artist line and provenance slot even
 * when the actual metadata is short, absent or arriving asynchronously. */
@Composable
internal fun UI9NowPlayingMetadataBlock(
    trackId: String?,
    title: String,
    artist: String,
    showIndexedNotice: Boolean,
    compact: Boolean,
    favorite: @Composable () -> Unit,
) {
    val titleStyle = MichiTypography.screenTitle.copy(
        fontSize = if (compact) 22.sp else 25.sp,
        lineHeight = if (compact) 27.sp else 30.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val artistStyle = MichiTypography.sectionTitle.copy(
        fontSize = if (compact) 16.sp else 18.sp,
        lineHeight = if (compact) 22.sp else 24.sp,
        fontWeight = FontWeight.Normal,
    )
    val noticeStyle = MichiTypography.microLabel
    val noticeLines = if (LocalDensity.current.fontScale >= 1.3f) 2 else 1
    Column(
        modifier = Modifier.fillMaxWidth().testTag("now_playing_metadata_block"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(48.dp))
            UI9NowPlayingTextSlot(titleStyle, 2, Modifier.weight(1f).testTag("now_playing_title_slot")) {
                AeroTrackTitleMotion(
                    trackId = trackId,
                    title = title,
                    style = titleStyle,
                    color = PureWhite,
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            favorite()
        }
        UI9NowPlayingTextSlot(artistStyle, 1, Modifier.fillMaxWidth(0.86f).testTag("now_playing_artist_slot")) {
            Text(
                text = artist,
                style = artistStyle,
                color = Color(0xCCFFFFFF),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        UI9NowPlayingTextSlot(noticeStyle, noticeLines, Modifier.fillMaxWidth(0.9f)) {
            if (showIndexedNotice) Text(
                text = "Índice local · archivo no revalidado",
                style = noticeStyle,
                color = Color(0x99FFFFFF),
                maxLines = noticeLines,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("now_playing_indexed_people_notice"),
            )
        }
    }
}
