package org.michimusic.mobile.ui.motion

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.ActivePlaybackPresentation
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.components.MiniPlayerContent
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.VisualPreferences

/**
 * Emulator evidence for 20 open/close cycles: one surface at a time, no ghost
 * layer, no dimensional jump and no intercepted controls. Saves representative
 * frames and a bounds manifest in the authorized emulator external files dir.
 */
@RunWith(AndroidJUnit4::class)
class MpxCycleVisualEvidenceTest {
    @get:Rule val rule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val outRoot by lazy { File(context.getExternalFilesDir(null), "mpx-r3-cycles").apply { mkdirs() } }
    private val manifest by lazy {
        File(outRoot, "manifest.tsv").also { file ->
            if (!file.exists()) file.writeText("cycle\tphase\tbarWpx\tbarHpx\tbarPresence\tnowPlayingNodes\tartNodes\n")
        }
    }

    private val track = Track(
        id = "mpx-cycle", title = "Aero Cycle", artist = "Michi Artist", duration = 180_000L,
    )

    private fun presentation(current: Track?) = ActivePlaybackPresentation(
        currentTrack = current, isPlaying = true, position = 43_000L, duration = 180_000L,
        queue = listOfNotNull(current), queueIndex = if (current == null) -1 else 0,
        repeatMode = 0, shuffleMode = 0, endpoint = PlaybackEndpoint.LocalPhone,
        isRemoteActive = false, isStreamReceiver = false, endpointDescription = "Este teléfono",
        occurrenceId = if (current == null) null else "entry-a",
    )

    private fun save(name: String, bitmap: Bitmap) {
        FileOutputStream(File(outRoot, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun twentyCyclesKeepSingleVisibleSurfaceAndStableBounds() {
        var nowPlaying by mutableStateOf(false)
        rule.setContent {
            MichiTheme(visualPreferences = VisualPreferences(reducedMotion = true)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Box(
                        modifier = Modifier.width(360.dp).fillMaxWidth().testTag("mpx_cycle_root"),
                    ) {
                        MiniPlayerContent(
                            presentation = presentation(track),
                            visible = !nowPlaying,
                            onClick = { nowPlaying = true },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (nowPlaying) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .testTag("mpx_cycle_nowplaying")
                                    .clickable { nowPlaying = false },
                                contentAlignment = Alignment.Center,
                            ) {
                                AeroTrackArtworkMotion(
                                    track = track,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("mpx_cycle_nowplaying_art"),
                                )
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        var baselineBar: androidx.compose.ui.geometry.Rect? = null

        repeat(20) { index ->
            val cycle = index + 1
            rule.onNodeWithTag("mini_player_open").performClick()
            rule.waitForIdle()
            assertEquals(0, rule.onAllNodesWithTag("mini_player_bar", useUnmergedTree = true).fetchSemanticsNodes().size)
            assertEquals(1, rule.onAllNodesWithTag("mpx_cycle_nowplaying").fetchSemanticsNodes().size)
            assertEquals(1, rule.onAllNodesWithTag("mpx_cycle_nowplaying_art", useUnmergedTree = true).fetchSemanticsNodes().size)
            if (cycle == 1 || cycle == 20) {
                val img = rule.onNodeWithTag("mpx_cycle_root").captureToImage().asAndroidBitmap()
                save("cycle-${cycle.toString().padStart(2, '0')}-open", img)
                manifest.appendText("$cycle\topen\t-\t-\t0\t1\t1\n")
            }
            rule.onNodeWithTag("mpx_cycle_nowplaying").performClick()
            rule.waitForIdle()
            assertEquals(1, rule.onAllNodesWithTag("mini_player_bar", useUnmergedTree = true).fetchSemanticsNodes().size)
            assertEquals(0, rule.onAllNodesWithTag("mpx_cycle_nowplaying").fetchSemanticsNodes().size)
            val bar = rule.onNodeWithTag("mini_player_bar", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            if (baselineBar == null) baselineBar = bar else assertEquals("cycle $cycle bar bounds changed", baselineBar, bar)
            assertTrue("permanent bar has expected 66dp surface at density",
                bar.height >= 66f * context.resources.displayMetrics.density - 4f)
            if (cycle == 1 || cycle == 20) {
                val root = rule.onNodeWithTag("mpx_cycle_root").captureToImage().asAndroidBitmap()
                save("cycle-${cycle.toString().padStart(2, '0')}-closed", root)
                val barBitmap = rule.onNodeWithTag("mini_player_occupancy", useUnmergedTree = true)
                    .captureToImage().asAndroidBitmap()
                manifest.appendText(
                    "$cycle\tclosed\t${barBitmap.width}\t${barBitmap.height}\t1\t0\t0\n",
                )
            }
        }
        val finalClosed = rule.onNodeWithTag("mini_player_bar", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(baselineBar, finalClosed)
    }

    @Test
    fun immersiveReturnAfterTrackChangeShowsFreshTrackWithoutGhost() {
        val trackB = Track(
            id = "mpx-cycle-b", title = "Aero Return B", artist = "Michi Artist B", duration = 180_000L,
        )
        var nowPlaying by mutableStateOf(false)
        var current by mutableStateOf(track)
        rule.setContent {
            MichiTheme(visualPreferences = VisualPreferences(reducedMotion = true)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Box(
                        modifier = Modifier.width(360.dp).fillMaxWidth().testTag("mpx_cycle_root"),
                    ) {
                        MiniPlayerContent(
                            presentation = presentation(current),
                            visible = !nowPlaying,
                            onClick = { nowPlaying = true },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (nowPlaying) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .testTag("mpx_cycle_nowplaying")
                                    .clickable { nowPlaying = false },
                                contentAlignment = Alignment.Center,
                            ) {
                                AeroTrackArtworkMotion(
                                    track = current,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("mpx_cycle_nowplaying_art"),
                                )
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        val manifest = File(outRoot, "return-b-manifest.tsv").also {
            it.writeText("phase\ttrackId\ttitle\tbarPresence\tbarWpx\tbarHpx\tnowPlayingNodes\tartNodes\n")
        }
        val baselineBar = rule.onNodeWithTag("mini_player_bar", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val baselineOccupancy = rule.onNodeWithTag("mini_player_occupancy", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        rule.onNodeWithText("Aero Cycle", useUnmergedTree = true).assertExists()
        save("return-a-closed", rule.onNodeWithTag("mpx_cycle_root").captureToImage().asAndroidBitmap())
        manifest.appendText(
            "a-closed\t${track.id}\t${track.title}\t1\t${baselineOccupancy.width.toInt()}\t" +
                "${baselineOccupancy.height.toInt()}\t0\t0\n",
        )

        rule.onNodeWithTag("mini_player_open").performClick()
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithTag("mini_player_bar", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithTag("mpx_cycle_nowplaying").fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithTag("mpx_cycle_nowplaying_art", useUnmergedTree = true).fetchSemanticsNodes().size)
        save("return-a-open", rule.onNodeWithTag("mpx_cycle_root").captureToImage().asAndroidBitmap())
        manifest.appendText("a-open\t${track.id}\t${track.title}\t0\t-\t-\t1\t1\n")

        rule.runOnIdle { current = trackB }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithTag("mini_player_bar", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithTag("mpx_cycle_nowplaying").fetchSemanticsNodes().size)

        rule.onNodeWithTag("mpx_cycle_nowplaying").performClick()
        rule.waitForIdle()
        assertEquals(1, rule.onAllNodesWithTag("mini_player_bar", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithTag("mpx_cycle_nowplaying").fetchSemanticsNodes().size)
        rule.onNodeWithText("Aero Return B", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Aero Cycle", useUnmergedTree = true).assertDoesNotExist()
        val afterBar = rule.onNodeWithTag("mini_player_bar", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(baselineBar, afterBar)
        val afterOccupancy = rule.onNodeWithTag("mini_player_occupancy", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(baselineOccupancy, afterOccupancy)
        save("return-b-closed", rule.onNodeWithTag("mpx_cycle_root").captureToImage().asAndroidBitmap())
        manifest.appendText(
            "b-closed\t${trackB.id}\t${trackB.title}\t1\t${afterOccupancy.width.toInt()}\t" +
                "${afterOccupancy.height.toInt()}\t0\t0\n",
        )
    }
}
