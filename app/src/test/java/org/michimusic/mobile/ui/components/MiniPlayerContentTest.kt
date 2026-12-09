package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.ActivePlaybackPresentation
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The mini player used to resolve Koin, both playback authorities and the
 * canonical presentation mapper inside its own body, so it had no test at all.
 * These tests drive the plain content composable with a fixed presentation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class MiniPlayerContentTest {
    @get:Rule val compose = createComposeRule()

    private val track = Track(
        id = "track-1",
        title = "Baby, Come to Me",
        artist = "Patti Austin",
        duration = 215_000,
    )

    private fun presentation(
        current: Track? = track,
        playing: Boolean = true,
        duration: Long = 215_000,
        position: Long = 11_000,
        endpoint: PlaybackEndpoint = PlaybackEndpoint.LocalPhone,
    ) = ActivePlaybackPresentation(
        currentTrack = current,
        isPlaying = playing,
        position = position,
        duration = duration,
        queue = listOfNotNull(current),
        queueIndex = if (current == null) -1 else 0,
        repeatMode = 0,
        shuffleMode = 0,
        endpoint = endpoint,
        isRemoteActive = false,
        isStreamReceiver = false,
        endpointDescription = "Este teléfono",
    )

    @Test
    fun `content renders the track, the endpoint and one accessible opening target`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation())
            }
        }

        compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        compose.onNodeWithText("Baby, Come to Me").assertIsDisplayed()
        compose.onNodeWithText("Patti Austin").assertIsDisplayed()
        compose.onNodeWithText("Este teléfono").assertIsDisplayed()
        compose.onNodeWithContentDescription("Abrir reproductor: Baby, Come to Me, Patti Austin")
            .assertIsDisplayed()
    }

    @Test
    fun `transport buttons dispatch their own intents instead of opening the player`() {
        val opened = mutableListOf<String>()
        val played = mutableListOf<String>()
        val nexted = mutableListOf<String>()

        compose.setContent {
            MichiTheme {
                MiniPlayerContent(
                    presentation = presentation(),
                    onClick = { opened += "open" },
                    onPlayPause = { played += "toggle" },
                    onNext = { nexted += "next" },
                )
            }
        }

        compose.onNodeWithContentDescription("Abrir reproductor: Baby, Come to Me, Patti Austin").performClick()
        assertEquals(listOf("open"), opened)
        assertEquals(emptyList<String>(), played)

        compose.onNodeWithTag("mini_player_play_pause").performClick()
        compose.onNodeWithTag("mini_player_next").performClick()
        assertEquals(listOf("toggle"), played)
        assertEquals(listOf("next"), nexted)
        assertEquals(listOf("open"), opened)
    }

    @Test
    fun `play pause describes the action it will perform`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(playing = true))
            }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertContentDescriptionEquals("Pausar")
    }

    @Test
    fun `paused playback advertises play`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(playing = false))
            }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertContentDescriptionEquals("Reproducir")
    }

    @Test
    fun `nothing is rendered without a track`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(current = null))
            }
        }
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
    }

    @Test
    fun `nothing is rendered when hidden`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(), visible = false)
            }
        }
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
    }

    @Test
    fun `long artist keeps stable artist status and endpoint slots at compact width`() {
        val longTrack = track.copy(
            artist = "Patti Austin con una colaboración extraordinariamente larga",
        )
        compose.setContent {
            MichiTheme {
                Box(Modifier.width(280.dp)) {
                    MiniPlayerContent(presentation = presentation(current = longTrack))
                }
            }
        }

        compose.onNodeWithTag("mini_player_artist", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `metadata slots remain present at two hundred percent font scale`() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                MichiTheme {
                    Box(Modifier.width(320.dp)) {
                        MiniPlayerContent(presentation = presentation())
                    }
                }
            }
        }

        compose.onNodeWithTag("mini_player_artist", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `device changes without changing track keep every metadata slot`() {
        val state = mutableStateOf(presentation())
        compose.setContent {
            MichiTheme { MiniPlayerContent(presentation = state.value) }
        }

        compose.runOnIdle {
            state.value = presentation(
                endpoint = PlaybackEndpoint(
                    id = "receiver-1",
                    name = "Michi Stream del estudio",
                    type = org.michimusic.mobile.playback.EndpointType.STREAM_RECEIVER,
                    isLocal = false,
                    isConnected = true,
                ),
            )
        }

        compose.onNodeWithTag("mini_player_artist", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `stable track does not rebuild metadata slots for playback progress`() {
        val state = mutableStateOf(presentation())
        compose.setContent {
            MichiTheme { MiniPlayerContent(presentation = state.value) }
        }

        compose.runOnIdle {
            state.value = presentation(playing = false, position = 92_000)
        }

        compose.onNodeWithText("Patti Austin").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Este teléfono").assertIsDisplayed()
    }

    @Test fun controlsDisabledDuringPendingAndReenabledAfterConfirmation() {
        val state = mutableStateOf(presentation().copy(transportLoading = true))
        var clicks = 0
        compose.setContent {
            MichiTheme { MiniPlayerContent(state.value, onPlayPause = { clicks++ }, onNext = { clicks++ }) }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsNotEnabled().performTouchInput { click() }
        assertEquals(0, clicks)
        compose.runOnIdle { state.value = state.value.copy(transportLoading = false) }
        compose.onNodeWithTag("mini_player_play_pause").assertIsEnabled().performTouchInput { click() }
        assertEquals(1, clicks)
    }

    @Test fun hidingMiniPlayerDuringPressCancelsTransport() {
        val visible = mutableStateOf(true)
        var opens = 0
        var toggles = 0
        var nexts = 0
        var clicks = 0
        compose.setContent {
            MichiTheme { MiniPlayerContent(presentation(), visible = visible.value,
                onClick = { opens++; clicks++ }, onPlayPause = { toggles++; clicks++ }, onNext = { nexts++; clicks++ }) }
        }
        val next = compose.onNodeWithTag("mini_player_next")
        next.performTouchInput { down(center) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { visible.value = false }
            // One frame is not a recomposition guarantee under Robolectric; wait
            // until the disabled/exit state is actually applied, then deliver the
            // release through the root as an outgoing gesture.
            // With the test clock paused, recomposition is frame-driven; two
            // frames let the hide invalidate the transport before the release.
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            // Up is delivered through the root even if the outgoing target is no longer present.
            compose.onRoot().performTouchInput { up() }
            assertEquals("open=$opens toggle=$toggles next=$nexts", 0, clicks)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
    }

    @Test fun measuredChromeReservesOnlyItsActualHeightAndReleasesSpace() {
        val state = mutableStateOf(presentation())
        compose.setContent {
            MichiTheme {
                Box(Modifier.size(width = 320.dp, height = 400.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth().testTag("ui9_weighted_content"))
                        MiniPlayerContent(presentation = state.value)
                    }
                }
            }
        }
        val content = compose.onNodeWithTag("ui9_weighted_content")
        val before = content.fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(before.bottom <= bar.top + 1f)
        compose.runOnIdle { state.value = presentation(current = null) }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        org.junit.Assert.assertTrue(content.fetchSemanticsNode().boundsInRoot.bottom > before.bottom)
    }

    @Test fun expandedWindowKeepsMiniPlayerAndTransportWithinCentralReach() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(0.5f)) {
                MichiTheme {
                    Box(Modifier.width(640.dp).testTag("ui9_expanded_mini_parent")) {
                        MiniPlayerContent(presentation = presentation())
                    }
                }
            }
        }
        val parent = compose.onNodeWithTag("ui9_expanded_mini_parent").fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(parent.width > 210f)
        org.junit.Assert.assertTrue(bar.width <= 211f)
        for (tag in listOf("mini_player_play_pause", "mini_player_next")) {
            val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue(bounds.width >= 24f && bounds.height >= 24f)
        }
    }
}
