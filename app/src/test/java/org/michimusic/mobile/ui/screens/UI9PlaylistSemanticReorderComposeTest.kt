package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.ui.theme.AeroTheme
import org.michimusic.mobile.ui.components.UI9ScrollMemory
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9PlaylistSemanticReorderComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun menuAndAccessibilityUseSameFrozenOrderAndRejectStaleCallback() {
        val a = Track(id = "a", title = "A", filepath = "content://a")
        val b = Track(id = "b", title = "B", filepath = "content://b")
        val c = Track(id = "c", title = "C", filepath = "content://c")
        val tracks = mutableStateOf(listOf(a, b, c))
        val owner = mutableStateOf(UI9ScrollMemory("playlist-a"))
        val calls = mutableListOf<Triple<String, Int, Int>>()
        val playing = mutableListOf<String>()
        compose.setContent {
            AeroTheme {
                Box(Modifier.size(300.dp, 400.dp)) {
                    PlaylistTracksList(tracks.value, PlaylistTrackDensity.COMPACT, null, false,
                        removeEnabled = true, moveEnabled = true, onRemoveClick = {},
                        onTrackClick = { _, track -> playing.add(track.id) },
                        onReorder = { id, from, to, expected ->
                            assertEquals(tracks.value.map { it.id }, expected)
                            calls.add(Triple(id, from, to))
                        }, scrollMemory = owner.value)
                }
            }
        }
        val old = compose.onNodeWithTag("playlist_detail_track_b").fetchSemanticsNode()
            .config.getOrNull(SemanticsActions.CustomActions)!!.single { it.label == "Mover B arriba" }
        compose.runOnIdle { assertTrue(old.action()) }
        compose.onNodeWithTag("playlist_detail_track_options_b").performClick()
        compose.onNodeWithTag("playlist_detail_move_up_b").performClick()
        compose.runOnIdle {
            assertEquals(listOf(Triple("b", 1, 0), Triple("b", 1, 0)), calls)
            assertTrue(playing.isEmpty())
            owner.value = UI9ScrollMemory("playlist-b")
        }
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(old.action()); assertEquals(2, calls.size) }
        val secondOwner = compose.onNodeWithTag("playlist_detail_track_b").fetchSemanticsNode()
            .config.getOrNull(SemanticsActions.CustomActions)!!.single { it.label == "Mover B arriba" }
        compose.runOnIdle { tracks.value = listOf(b, a, c) }
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(secondOwner.action()); assertEquals(2, calls.size) }
        val first = compose.onNodeWithTag("playlist_detail_track_b").fetchSemanticsNode()
            .config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertTrue(first.none { it.label == "Mover B arriba" })
    }
}
