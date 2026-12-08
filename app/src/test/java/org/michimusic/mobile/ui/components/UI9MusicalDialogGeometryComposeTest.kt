package org.michimusic.mobile.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.data.repository.UI9PlaylistEditResult
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w640dp-h360dp-land")
class UI9MusicalDialogGeometryComposeTest {
    @get:Rule val compose = createComposeRule()
    private val tracks = (0..99).map { Track(id = "ui9-$it", title = "Pista UI9 $it", artist = "Artista", filepath = "content://ui9/$it") }

    @Test fun addTracksKeepsExactSelectionAndConfirmationReachableAtLargeFont() {
        val selected = mutableListOf<String>()
        var dismissed = false
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                MichiTheme {
                    AddTracksDialog(tracks, false, false, onConfirm = { items, done ->
                        selected.addAll(items.map { it.id }); done(UI9PlaylistEditResult.APPLIED)
                    }, onDismiss = { dismissed = true })
                }
            }
        }
        compose.onNodeWithTag("add_tracks_dialog_list")
            .performScrollToNode(hasTestTag("add_tracks_dialog_track_ui9-99"))
        compose.onNodeWithTag("add_tracks_dialog_track_ui9-99")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("add_tracks_dialog_confirm_button")
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("ui9-99"), selected)
        assertTrue(dismissed)
    }

    @Test fun queueDialogScrollsWithoutChangingOccurrenceIndex() {
        val selected = mutableListOf<Int>()
        val queue = tracks + tracks[1]
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                MichiTheme { QueueDialog(queue, tracks[0], onTrackSelect = { selected += it }, onDismiss = {}, currentIndex = 0) }
            }
        }
        compose.onNodeWithTag("ui9_queue_dialog_list").performScrollToNode(hasText("Pista UI9 99"))
        compose.onNodeWithText("Pista UI9 99").assertIsDisplayed().performClick()
        assertEquals(listOf(99), selected)
    }
}
