package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** The slot is reserved from the outer window policy, never from Column's
 * remaining height or the intrinsic size of an image/title/technical notice. */
@Composable
internal fun UI9NowPlayingArtworkSlot(
    viewport: UI9PlayerViewport,
    content: @Composable (Modifier) -> Unit,
) {
    val padding = if (viewport.compact) 2.dp else 6.dp
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().height(viewport.artworkHeightDp.dp)
            .padding(vertical = padding),
        contentAlignment = Alignment.Center,
    ) {
        val side = aeroArtworkSideDp(maxWidth.value, maxHeight.value, viewport.compact).dp
        content(Modifier.size(side).testTag("now_playing_artwork_frame"))
    }
}
