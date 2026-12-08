package org.michimusic.mobile.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroSeekerStyle
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** UI4+UI5 host contract: exactly one seek semantics node for every visual style. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class AeroSeekerCompositionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun wavyKeepsOneTouchTargetAndOneSeekCallback() {
        var selected = -1f
        compose.setContent {
            MichiTheme {
                GradientProgressBar(currentValue = 25f, maxValue = 100f,
                    onSeek = { selected = it }, aeroStyle = AeroSeekerStyle.WAVY,
                    testTag = "now_playing_seeker")
            }
        }
        compose.onNodeWithTag("now_playing_seeker").assertExists().performTouchInput { click() }
        assertEquals(1, compose.onAllNodesWithTag("now_playing_seeker").fetchSemanticsNodes().size)
        assertEquals(50f, selected, 4f)
    }

    @Test fun waveformWithoutSamplesExplainsFallbackInSameHost() {
        compose.setContent {
            MichiTheme {
                GradientProgressBar(currentValue = 50f, maxValue = 100f,
                    onSeek = {}, aeroStyle = AeroSeekerStyle.WAVEFORM_CONTINUOUS,
                    waveformAmplitudes = null, testTag = "now_playing_seeker")
            }
        }
        compose.onNodeWithTag("now_playing_seeker")
            .assertContentDescriptionEquals("Forma de onda no disponible; barra de progreso original")
        assertEquals(1, compose.onAllNodesWithTag("now_playing_seeker").fetchSemanticsNodes().size)
    }

    @Test fun everyVisualStyleKeepsExactlyOneSemanticSeekControl() {
        var style by mutableStateOf(AeroSeekerStyle.ORIGINAL)
        var selected = -1f
        compose.setContent {
            MichiTheme {
                GradientProgressBar(currentValue = 25f, maxValue = 100f,
                    onSeek = { selected = it }, aeroStyle = style,
                    waveformAmplitudes = List(64) { 0.5f },
                    testTag = "now_playing_seeker")
            }
        }
        AeroSeekerStyle.entries.forEach { requested ->
            compose.runOnIdle {
                style = requested
                selected = -1f
            }
            compose.waitForIdle()
            compose.onNodeWithTag("now_playing_seeker").assertExists()
                .performTouchInput { click() }
            assertEquals("One host for $requested", 1,
                compose.onAllNodesWithTag("now_playing_seeker").fetchSemanticsNodes().size)
            assertEquals("Gesture kept for $requested", 50f, selected, 4f)
        }
    }

    @Test fun dragSendsOnlyReleaseAndCancelSendsNothing() {
        val calls = mutableListOf<Float>()
        compose.setContent { MichiTheme {
            GradientProgressBar(currentValue = 25f, maxValue = 100f, onSeek = { calls.add(it) }, testTag = "scrub")
        } }
        compose.onNodeWithTag("scrub").performTouchInput {
            down(centerLeft + androidx.compose.ui.geometry.Offset(width * .2f, 0f))
            moveTo(center)
            moveTo(centerLeft + androidx.compose.ui.geometry.Offset(width * .8f, 0f))
            up()
        }
        compose.runOnIdle { assertEquals(1, calls.size); assertEquals(80f, calls.single(), 4f) }
        compose.onNodeWithTag("scrub").performTouchInput {
            down(center); moveTo(centerRight); cancel()
        }
        compose.runOnIdle { assertEquals(1, calls.size) }
    }

    @Test fun secondPointerCancelsSeek() {
        var calls = 0
        compose.setContent { MichiTheme {
            GradientProgressBar(currentValue = 25f, maxValue = 100f, onSeek = { calls++ }, testTag = "scrub")
        } }
        compose.onNodeWithTag("scrub").performTouchInput {
            down(0, center); down(1, centerLeft); up(1); up(0)
        }
        compose.runOnIdle { assertEquals(0, calls) }
    }

    @Test fun changedIdentityCancelsAnInProgressGesture() {
        var identity by mutableStateOf("a")
        var calls = 0
        compose.setContent { MichiTheme {
            GradientProgressBar(currentValue = 25f, maxValue = 100f, onSeek = { calls++ },
                gestureIdentity = identity, testTag = "scrub")
        } }
        compose.onNodeWithTag("scrub").performTouchInput { down(center); moveTo(centerRight) }
        compose.runOnIdle { identity = "b" }
        compose.waitForIdle()
        compose.onNodeWithTag("scrub").performTouchInput { up() }
        compose.runOnIdle { assertEquals(0, calls) }
    }

    @Test fun invalidDurationOrAuthorityDoesNotSeek() {
        var duration by mutableStateOf(0f)
        var enabled by mutableStateOf(true)
        var calls = 0
        compose.setContent { MichiTheme {
            GradientProgressBar(currentValue = 0f, maxValue = duration, onSeek = { calls++ },
                seekEnabled = enabled, testTag = "scrub")
        } }
        compose.onNodeWithTag("scrub").performTouchInput { click() }
        compose.runOnIdle { duration = 100f; enabled = false }
        compose.onNodeWithTag("scrub").performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, calls) }
    }

    @Test fun rtlKeepsMediaTimeChronologicalForWaveformAndOriginal() {
        var selected = -1f
        var style by mutableStateOf(AeroSeekerStyle.ORIGINAL)
        compose.setContent { MichiTheme {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl
            ) {
                GradientProgressBar(currentValue = 25f, maxValue = 100f, onSeek = { selected = it },
                    aeroStyle = style, waveformAmplitudes = List(64) { .5f }, testTag = "scrub")
            }
        } }
        listOf(AeroSeekerStyle.ORIGINAL, AeroSeekerStyle.WAVEFORM_CONTINUOUS).forEach { requested ->
            compose.runOnIdle { style = requested }
            compose.onNodeWithTag("scrub").performTouchInput { click(centerLeft + androidx.compose.ui.geometry.Offset(width * .2f, 0f)) }
            compose.runOnIdle { assertEquals(20f, selected, 4f) }
        }
    }
}
