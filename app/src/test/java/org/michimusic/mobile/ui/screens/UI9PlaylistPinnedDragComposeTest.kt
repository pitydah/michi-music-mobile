package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9PlaylistPinnedDragComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun autoscrollBeyondInitialViewportKeepsOriginalOccurrenceAndCommitsOnce() {
        verifyDrag(cancel = false)
    }

    @Test fun cancelledOffscreenDragDoesNotCommitAndAllowsAnotherTap() {
        verifyDrag(cancel = true)
    }

    private fun verifyDrag(cancel: Boolean) {
        val tracks = (0..39).map { Track(id = "pin-$it", title = "Track $it", filepath = "content://ui9/pin/$it") }
        val moves = mutableListOf<Triple<String, Int, Int>>()
        val clicks = mutableListOf<String>()
        compose.setContent {
            AeroTheme {
                Box(Modifier.size(300.dp, 260.dp)) {
                    PlaylistTracksList(tracks, PlaylistTrackDensity.COMPACT, null, false,
                        removeEnabled = true, moveEnabled = true, onRemoveClick = {},
                        onTrackClick = { _, track -> clicks.add(track.id) },
                        onReorder = { id, from, to, expected ->
                            assertEquals(tracks.map { it.id }, expected)
                            moves.add(Triple(id, from, to))
                        })
                }
            }
        }
        val list = compose.onNodeWithTag("playlist_detail_track_list")
        compose.mainClock.autoAdvance = false
        try {
            // First row is initially visible. Hold on its body, not the trailing menu.
            list.performTouchInput { down(Offset(width * .35f, height * .12f)); advanceEventTime(700L) }
            compose.mainClock.advanceTimeBy(750L)
            list.performTouchInput { moveTo(Offset(width * .35f, height - 3f)) }
            compose.mainClock.advanceTimeBy(2_000L)
            list.performTouchInput { if (cancel) cancel() else up() }
            compose.mainClock.advanceTimeBy(200L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertTrue(clicks.isEmpty())
        if (cancel) {
            assertTrue(moves.isEmpty())
            list.performTouchInput { down(Offset(width * .35f, height * .48f)); up() }
            compose.runOnIdle { assertEquals(1, clicks.size); assertTrue(moves.isEmpty()) }
        } else {
            assertEquals(1, moves.size)
            val (id, from, to) = moves.single()
            assertEquals("pin-0", id); assertEquals(0, from)
            assertTrue("Origin must remain valid after scrolling beyond initial visible rows: $to", to > 5)
        }
    }
}
