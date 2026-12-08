package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w800dp-h1000dp")
class UI9NowPlayingArtworkSlotComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingTitleArtworkAndTechnicalNoticeKeepsSameSquare() {
        val title = mutableStateOf("Burn")
        val hasArtwork = mutableStateOf(true)
        val notice = mutableStateOf(false)
        compose.setContent {
            BoxWithConstraints(Modifier.width(400.dp).height(800.dp)) {
                val viewport = ui9PlayerViewport(maxWidth.value, maxHeight.value, 1f, 400, 800)
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                    UI9NowPlayingArtworkSlot(viewport) { frame ->
                        Box(frame) { if (!hasArtwork.value) Text("Sin portada") }
                    }
                    Text(title.value, maxLines = 2)
                    if (notice.value) Text("PCM interno no observado;\nla salida física no está verificada.")
                }
            }
        }
        fun bounds() = compose.onNodeWithTag("now_playing_artwork_frame")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val initial = bounds()
        assertTrue(initial.width > 0f)
        assertEquals(initial.width, initial.height, 1f)
        compose.runOnIdle {
            title.value = "Life's What You Make\nIt"
            hasArtwork.value = false
            notice.value = true
        }
        val changed = bounds()
        assertEquals(initial.width, changed.width, 1f)
        assertEquals(initial.height, changed.height, 1f)
        assertEquals(initial.top, changed.top, 1f)
        compose.runOnIdle { title.value = "Cry"; hasArtwork.value = true; notice.value = false }
        assertEquals(initial.width, bounds().width, 1f)
    }

    @Test fun compactViewportRetainsSquareAndFooterRemainsReachable() {
        val height = mutableStateOf(800.dp)
        compose.setContent {
            BoxWithConstraints(Modifier.width(320.dp).height(height.value)) {
                val viewport = ui9PlayerViewport(maxWidth.value, maxHeight.value, 1f, 320, 800)
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
                    UI9NowPlayingArtworkSlot(viewport) { Box(it) }
                    Box(Modifier.fillMaxWidth().height(380.dp))
                    Box(Modifier.fillMaxWidth().height(48.dp).testTag("footer"))
                }
            }
        }
        val initial = compose.onNodeWithTag("now_playing_artwork_frame").fetchSemanticsNode().boundsInRoot.width
        compose.runOnIdle { height.value = 420.dp }
        val compact = compose.onNodeWithTag("now_playing_artwork_frame").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(compact.width > 0f && compact.width < initial)
        assertEquals(compact.width, compact.height, 1f)
        compose.onNodeWithTag("footer").performScrollTo().assertIsDisplayed()
    }
}
