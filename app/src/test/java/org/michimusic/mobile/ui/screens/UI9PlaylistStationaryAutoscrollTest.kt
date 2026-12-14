package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TOUCH-02: while the pointer stays stationary at a viewport edge, the
 * productive drag must keep recalculating its destination instead of freezing
 * the pre-hold row. These tests drive the real PlaylistTracksList gesture and
 * only advance the Compose clock; no second move event is sent during the hold.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9PlaylistStationaryAutoscrollTest {
    @get:Rule val compose = createComposeRule()

    private val tracks = (0..39).map {
        Track(id = "stationary-$it", title = "Track $it", filepath = "content://ui9/stationary/$it")
    }
    private val moves = mutableListOf<Triple<String, Int, Int>>()
    private val clicks = mutableListOf<String>()

    private fun setUpList(header: Boolean = false) {
        compose.setContent {
            AeroTheme {
                Box(Modifier.size(300.dp, 260.dp)) {
                    PlaylistTracksList(
                        tracks, PlaylistTrackDensity.COMPACT, null, false,
                        removeEnabled = true, moveEnabled = true, onRemoveClick = {},
                        onTrackClick = { _, track -> clicks.add(track.id) },
                        onReorder = { id, from, to, expected ->
                            assertEquals(tracks.map { it.id }, expected)
                            moves.add(Triple(id, from, to))
                        },
                        headerContent = if (header) {
                            { Box(Modifier.fillMaxWidth().height(40.dp)) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }

    /**
     * Long-presses row 0, moves once to [yFraction] and then holds without any
     * further pointer event for [holdMs] of test time.
     */
    private fun dragAndHold(
        yFraction: Float,
        holdMs: Long,
        cancel: Boolean = false,
        pressFraction: Float = 0.12f,
        beforeRelease: () -> Unit = {},
    ): Triple<String, Int, Int>? {
        val before = moves.size
        val list = compose.onNodeWithTag("playlist_detail_track_list")
        list.performTouchInput {
            down(Offset(width * .35f, height * pressFraction))
            advanceEventTime(700L)
        }
        compose.mainClock.advanceTimeBy(750L)
        list.performTouchInput { moveTo(Offset(width * .35f, height * yFraction)) }
        compose.mainClock.advanceTimeBy(holdMs)
        beforeRelease()
        list.performTouchInput { if (cancel) cancel() else up() }
        compose.mainClock.advanceTimeBy(250L)
        return if (moves.size == before + 1) moves.last() else null
    }

    @Test
    fun stationaryHoldAtBottomEdgeRecomputesDestinationWithoutFurtherPointerEvents() {
        setUpList()
        compose.mainClock.autoAdvance = false
        try {
            val shortHold = dragAndHold(yFraction = 0.99f, holdMs = 420L)
            val longHold = dragAndHold(yFraction = 0.99f, holdMs = 1_800L)
            val shortHoldAgain = dragAndHold(yFraction = 0.99f, holdMs = 420L)

            assertTrue(clicks.isEmpty())
            assertEquals("stationary-0", shortHold?.first)
            assertEquals("stationary-0", longHold?.first)
            assertEquals(0, shortHold?.second)
            assertEquals(0, longHold?.second)
            val shortTo = requireNotNull(shortHold?.third)
            val longTo = requireNotNull(longHold?.third)
            assertTrue(
                "a stationary hold must keep advancing the destination: short=$shortTo long=$longTo",
                longTo > shortTo,
            )
            assertTrue("short hold must leave the origin row", shortTo > 0)
            assertEquals(
                "each new gesture restarts its hold counter",
                shortTo,
                requireNotNull(shortHoldAgain?.third),
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun stationaryHoldAwayFromTheEdgeDoesNotDriftTheDestination() {
        setUpList()
        compose.mainClock.autoAdvance = false
        try {
            val shortHold = dragAndHold(yFraction = 0.5f, holdMs = 420L)
            val longHold = dragAndHold(yFraction = 0.5f, holdMs = 1_800L)

            assertTrue(clicks.isEmpty())
            assertEquals("stationary-0", shortHold?.first)
            assertEquals("stationary-0", longHold?.first)
            assertEquals(shortHold?.third, longHold?.third)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun longStationaryHoldClampsAtTheLastVisibleOccurrence() {
        setUpList()
        compose.mainClock.autoAdvance = false
        try {
            val hold = dragAndHold(yFraction = 0.99f, holdMs = 8_000L)

            assertTrue(clicks.isEmpty())
            assertEquals("stationary-0", hold?.first)
            assertEquals(0, hold?.second)
            assertEquals(tracks.lastIndex, hold?.third)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun releaseDoesNotAdvanceAnExtraAutoscrollTick() {
        setUpList()
        compose.mainClock.autoAdvance = false
        try {
            // The hold only projects one row per 12 ticks (~192 ms). With the
            // productive 16 ms cadence, 160 ms and 176 ms straddle that boundary.
            val justBeforeBoundary = dragAndHold(yFraction = 0.99f, holdMs = 160L)
            val justAfterBoundary = dragAndHold(yFraction = 0.99f, holdMs = 176L)
            val releaseOnly = dragAndHold(yFraction = 0.99f, holdMs = 0L)

            assertEquals(releaseOnly?.third, justBeforeBoundary?.third)
            assertEquals(
                "release must commit the target the hold already reached, not one tick later",
                requireNotNull(justBeforeBoundary?.third) + 1,
                justAfterBoundary?.third,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun theRowAReleaseWillCommitIsShownWhenTheHoldOutrunsTheViewport() {
        setUpList()
        compose.mainClock.autoAdvance = false
        try {
            var shown = ""
            val committed = dragAndHold(yFraction = 0.99f, holdMs = 1_800L, beforeRelease = {
                val nodes = compose.onAllNodesWithTag("playlist_detail_drop_destination")
                    .fetchSemanticsNodes()
                assertEquals(1, nodes.size)
                shown = nodes.single().config[SemanticsProperties.Text].joinToString("")
            })

            assertTrue("unexpected label: $shown", shown.startsWith("Soltar en: Track "))
            val shownIndex = shown.removePrefix("Soltar en: Track ").toInt()
            assertEquals(shownIndex, committed?.third)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun headerChromeKeepsTheShownDestinationEqualToTheCommittedRow() {
        setUpList(header = true)
        compose.mainClock.autoAdvance = false
        try {
            var shown = ""
            val committed = dragAndHold(
                yFraction = 0.99f,
                holdMs = 1_800L,
                pressFraction = 0.35f,
                beforeRelease = {
                    val nodes = compose.onAllNodesWithTag("playlist_detail_drop_destination")
                        .fetchSemanticsNodes()
                    assertEquals(1, nodes.size)
                    shown = nodes.single().config[SemanticsProperties.Text].joinToString("")
                },
            )

            assertTrue("unexpected label: $shown", shown.startsWith("Soltar en: Track "))
            val shownIndex = shown.removePrefix("Soltar en: Track ").toInt()
            assertTrue(requireNotNull(committed).third > 0)
            assertEquals(shownIndex, committed.third)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun aComposedDestinationDoesNotShowThePinnedLabel() {
        setUpList()
        compose.mainClock.autoAdvance = false
        try {
            var labels = -1
            val committed = dragAndHold(yFraction = 0.99f, holdMs = 0L, beforeRelease = {
                labels = compose.onAllNodesWithTag("playlist_detail_drop_destination")
                    .fetchSemanticsNodes().size
            })

            assertEquals(0, labels)
            assertTrue(requireNotNull(committed).third in tracks.indices)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun cancelAfterStationaryHoldCommitsNothingAndStopsTheHold() {
        setUpList()
        compose.mainClock.autoAdvance = false
        try {
            val cancelled = dragAndHold(yFraction = 0.99f, holdMs = 1_800L, cancel = true)
            assertNull(cancelled)
            assertTrue(moves.isEmpty())

            val next = dragAndHold(yFraction = 0.99f, holdMs = 420L)
            assertEquals(1, moves.size)
            assertEquals("stationary-0", next?.first)
            assertEquals(0, next?.second)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
