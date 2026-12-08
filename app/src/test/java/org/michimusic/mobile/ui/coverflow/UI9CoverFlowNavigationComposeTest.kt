package org.michimusic.mobile.ui.coverflow

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.library.coverflow.CoverFlowAlbum
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h720dp")
@OptIn(ExperimentalTestApi::class)
class UI9CoverFlowNavigationComposeTest {
    @get:Rule val compose = createComposeRule()
    @Test fun keyboardSelectionUsesSameRevisionAndNeverOpensAlbum() {
        val albums = listOf(
            CoverFlowAlbum(id = "a", title = "A", artist = "Artist", year = 2020, trackCount = 1),
            CoverFlowAlbum(id = "b", title = "B", artist = "Artist", year = 2020, trackCount = 1),
        )
        var selected by mutableStateOf("a")
        var opens = 0
        compose.setContent {
            MichiCoverFlowHost(albums = albums, selectedAlbumId = selected,
                onAlbumSelected = { selected = it }, onAlbumClick = { opens++ })
        }
        compose.onNodeWithTag("ui9_coverflow_nav_previous").assertIsNotEnabled()
        compose.onNodeWithTag("ui9_coverflow_nav_next").assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp).performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("b", selected); assertEquals(0, opens) }
        compose.onNodeWithTag("ui9_coverflow_nav_next").assertIsNotEnabled()
    }
}
