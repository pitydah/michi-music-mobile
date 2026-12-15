package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp

/** Exact square reservation from the adaptive budget: the slot contains only the
 * artwork square, without invisible vertical padding or width percentages. */
@Composable
internal fun UI9NowPlayingArtworkSlot(
    artworkSide: Dp,
    content: @Composable (Modifier) -> Unit,
) {
    Box(Modifier.size(artworkSide), contentAlignment = Alignment.Center) {
        content(Modifier.fillMaxSize().testTag("now_playing_artwork_frame"))
    }
}
