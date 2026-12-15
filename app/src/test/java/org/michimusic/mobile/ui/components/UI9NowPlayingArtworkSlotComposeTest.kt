package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9NowPlayingArtworkSlotComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun exactSquareHasNoInvisiblePadding() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                UI9NowPlayingArtworkSlot(180.dp) { frame ->
                    Box(frame)
                }
            }
        }
        val bounds = compose.onNodeWithTag("now_playing_artwork_frame", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(180f, bounds.width, 0.5f)
        assertEquals(180f, bounds.height, 0.5f)
    }
}
