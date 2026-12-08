package org.michimusic.mobile.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class UI9DeckNativeNavigationComposeTest {
    @get:Rule val compose = createComposeRule()
    @Test fun nativeButtonsNavigateWithoutOpeningAndDisableWhenBlocked() {
        val enabled = mutableStateOf(true)
        compose.setContent {
            AeroTheme {
                PlaylistSwipingDeck(listOf("a", "b", "c"), { it }, Modifier.width(280.dp),
                    isSwipeEnabled = enabled.value) { id ->
                    Box(Modifier.height(140.dp).testTag("native_deck_$id"))
                }
            }
        }
        compose.onNodeWithTag("ui9_playlist_deck_nav_next")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("ui9_playlist_deck_nav_position").assertContentDescriptionEquals("Playlist 2 de 3")
        compose.onNodeWithTag("ui9_playlist_deck_nav_previous").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("ui9_playlist_deck_nav_position").assertContentDescriptionEquals("Playlist 1 de 3")
        compose.runOnIdle { enabled.value = false }
        compose.onNodeWithTag("ui9_playlist_deck_nav_next").assertIsNotEnabled()
    }
}
