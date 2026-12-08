package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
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
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9PlaylistFrameComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun explicitAdjustmentOwnsPreviewButInactiveModeScrollsParent() {
        val adjusting = mutableStateOf(true)
        val deltas = mutableListOf<UI9FrameDelta>()
        lateinit var scroll: ScrollState
        compose.setContent {
            AeroTheme {
                scroll = rememberScrollState()
                Column(Modifier.size(300.dp, 320.dp).verticalScroll(scroll)) {
                    PlaylistVisualPreview(android.R.drawable.ic_menu_gallery, adjusting.value, true, Unit,
                        .5f, .5f, 1f, false, "Banner", { x, y -> deltas.add(UI9FrameDelta(x, y)) }, "frame")
                    Spacer(Modifier.height(900.dp))
                }
            }
        }
        compose.onNodeWithTag("frame").performTouchInput {
            down(center); moveBy(Offset(0f, -height * .30f)); up()
        }
        compose.runOnIdle {
            assertTrue(deltas.any { it.y > 0f }); assertEquals(0, scroll.value)
            deltas.clear(); adjusting.value = false
        }
        compose.onNodeWithTag("frame").performTouchInput {
            down(center); moveBy(Offset(0f, -height * .30f)); up()
        }
        compose.runOnIdle { assertTrue(deltas.isEmpty()); assertTrue(scroll.value > 0) }
    }

    @Test fun scaleAndCallbackChangesDoNotRestartActiveDrag() {
        val scale = mutableStateOf(1f)
        val deltas = mutableListOf<Float>()
        compose.setContent {
            AeroTheme {
                Column(Modifier.size(300.dp, 320.dp)) {
                    PlaylistVisualPreview(android.R.drawable.ic_menu_gallery, true, true, Unit,
                        .5f, .5f, scale.value, false, "Banner", { x, _ -> deltas.add(x) }, "frame")
                }
            }
        }
        val frame = compose.onNodeWithTag("frame")
        frame.performTouchInput { down(center); moveBy(Offset(width * .18f, 0f)) }
        var first = 0f
        compose.runOnIdle { first = deltas.sum(); assertTrue(first < 0f); deltas.clear(); scale.value = 2f }
        frame.performTouchInput { moveBy(Offset(width * .10f, 0f)); up() }
        compose.runOnIdle { assertTrue(deltas.sum() < 0f); assertEquals(.05f, abs(deltas.sum()), .015f) }
    }

    @Test fun changingRevisionOrDisablingRevokesInFlightGesture() {
        val revision = mutableStateOf(Any())
        val enabled = mutableStateOf(true)
        val deltas = mutableListOf<UI9FrameDelta>()
        compose.setContent {
            AeroTheme {
                Column(Modifier.size(300.dp, 320.dp)) {
                    PlaylistVisualPreview(android.R.drawable.ic_menu_gallery, true, enabled.value, revision.value,
                        .5f, .5f, 1f, false, "Banner", { x, y -> deltas.add(UI9FrameDelta(x, y)) }, "frame")
                }
            }
        }
        val frame = compose.onNodeWithTag("frame")
        frame.performTouchInput { down(center); moveBy(Offset(width * .15f, 0f)) }
        compose.runOnIdle { assertTrue(deltas.isNotEmpty()); deltas.clear(); revision.value = Any(); enabled.value = false }
        frame.performTouchInput { moveBy(Offset(width * .10f, 0f)); up() }
        compose.runOnIdle { assertTrue(deltas.isEmpty()) }
    }
}
