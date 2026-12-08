package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.components.premium.MichiPlaybackControls
import org.michimusic.mobile.ui.components.premium.PlaybackControlUiState
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9AdaptiveTouchComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun resizedTransportRetainsAllTargetsAndExactActions() {
        val available = mutableStateOf(320.dp)
        val calls = mutableListOf<String>()
        compose.setContent {
            MichiTheme {
                Box(Modifier.width(available.value)) {
                    MichiPlaybackControls(
                        state = PlaybackControlUiState(isPlaying = false, canSkipPrevious = true,
                            canSkipNext = true, canPlayPause = true, isShuffleEnabled = false,
                            repeatMode = 0, isLoading = false),
                        onPlayPause = { calls.add("play") }, onSkipPrevious = { calls.add("previous") },
                        onSkipNext = { calls.add("next") }, onToggleShuffle = { calls.add("shuffle") },
                        onCycleRepeat = { calls.add("repeat") },
                        secondaryButtonSize = 88.dp, // must fit actual slots, not just requested size
                    )
                }
            }
        }
        val names = listOf("prev", "play_pause", "next", "repeat", "shuffle")
        for (width in listOf(320.dp, 240.dp)) {
            compose.runOnIdle { available.value = width }
            names.forEach { name ->
                compose.onNodeWithTag("controls_$name").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    .performTouchInput { click(center) }
            }
        }
        compose.runOnIdle { assertEquals(List(2) { listOf("previous", "play", "next", "repeat", "shuffle") }.flatten(), calls) }
    }

    @Test fun projectionDoesNotInvalidateForPositionTicks() {
        val snapshot = mutableStateOf(Triple("a", true, 0L))
        var count = 0
        compose.setContent {
            val marker by rememberUI9CollectionProjection(snapshot, snapshot) { current, _ ->
                current.first to current.second
            }
            // Same derived-state boundary used by the library; observe only the marker.
            Box(Modifier.testTag(marker.first)) { SideEffect { count++ } }
        }
        compose.waitForIdle()
        val initial = compose.runOnIdle { count }
        repeat(5) { tick ->
            compose.runOnIdle { snapshot.value = Triple("a", true, tick + 1L) }
            compose.waitForIdle()
        }
        compose.runOnIdle { assertEquals(initial, count); snapshot.value = Triple("b", true, 5L) }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(count > initial) }
    }
}
