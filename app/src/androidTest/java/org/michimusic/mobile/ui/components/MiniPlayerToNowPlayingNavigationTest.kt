package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.theme.MichiTheme

/**
 * AUD10 coordinate-based pointer test: verifies valid taps on artwork AND
 * metadata open NowPlaying 1:1 (both paused and playing across >=30 cycles),
 * while Play/Pause, Next, and drags never open NowPlaying.
 */
@RunWith(AndroidJUnit4::class)
class MiniPlayerToNowPlayingNavigationTest {
    @get:Rule val rule = createComposeRule()

    private val track = Track(
        id = "aud10-track",
        title = "I Want to Know What Love Is",
        artist = "Foreigner",
        filepath = "/music/foreigner.flac",
        duration = 300,
    )

    @Test
    fun coordinateTapsOpen1To1Across32CyclesWithoutTransportOrDragLeaks() {
        var openCount = 0
        var playPauseCount = 0
        var nextCount = 0
        val playing = mutableStateOf(false)
        val openScope = mutableStateOf(0)

        rule.setContent {
            MichiTheme {
                UI9TouchScope {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.width(328.dp)) {
                            val temporal = remember {
                                mutableStateOf(MpxTemporalSample(positionMs = 10_000L, durationMs = 300_000L, valid = true))
                            }
                            val paletteCache = remember { MpxPaletteCache() }
                            val model = MiniPlayerStableModel(
                                track = track,
                                endpoint = PlaybackEndpoint.LocalPhone,
                                isPlaying = playing.value,
                                canControlTransport = true,
                                canPlayPause = true,
                                canNext = true,
                                isStreamReceiver = false,
                                identityKey = "aud10|${track.id}",
                            )
                            MiniPlayerCard(
                                model = model,
                                layout = ui9MiniPlayerLayout(328f, 1.0f),
                                temporalSample = temporal,
                                paletteCache = paletteCache,
                                modifier = Modifier.fillMaxWidth(),
                                visible = true,
                                onClick = { openCount++ },
                                onPlayPause = { playPauseCount++ },
                                onNext = { nextCount++ },
                                openingScope = openScope.value,
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()

        // 16 cycles paused + 16 cycles playing, alternating artwork (left) and text (center).
        for (cycle in 0 until 32) {
            playing.value = cycle >= 16
            openScope.value = cycle
            rule.waitForIdle()
            rule.onNodeWithTag("mini_player_open").performTouchInput {
                val targetX = if (cycle % 2 == 0) width * 0.12f else width * 0.55f
                click(Offset(targetX, height * 0.50f))
            }
            rule.waitForIdle()
        }
        assertEquals("Every valid tap across 32 cycles must open once", 32, openCount)
        assertEquals(0, playPauseCount)
        assertEquals(0, nextCount)

        // Transport taps must execute ONLY their transport action.
        rule.onNodeWithTag("mini_player_play_pause").performTouchInput { click(center) }
        rule.onNodeWithTag("mini_player_next").performTouchInput { click(center) }
        rule.waitForIdle()
        assertEquals(32, openCount)
        assertEquals(1, playPauseCount)
        assertEquals(1, nextCount)

        // Horizontal drag across opening zone must cancel cleanly without opening.
        rule.onNodeWithTag("mini_player_open").performTouchInput { swipeRight() }
        rule.waitForIdle()
        assertEquals(32, openCount)
    }
}
