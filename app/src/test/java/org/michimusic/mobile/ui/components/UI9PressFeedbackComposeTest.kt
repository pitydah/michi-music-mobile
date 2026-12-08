package org.michimusic.mobile.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9PressFeedbackComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun nativePressReleaseAndCancelAreDifferentVisualPhases() {
        val source = MutableInteractionSource()
        var observed = UI9PressPhase.IDLE
        rule.setContent {
            val phase = rememberUI9PressPhase(source, true)
            SideEffect { observed = phase }
        }
        fun emit(event: PressInteraction, expected: UI9PressPhase) {
            rule.runOnIdle { assertTrue(source.tryEmit(event)) }
            rule.waitForIdle()
            rule.runOnIdle { assertEquals(expected, observed) }
        }
        val first = PressInteraction.Press(Offset.Zero)
        emit(first, UI9PressPhase.PRESSED)
        emit(PressInteraction.Release(first), UI9PressPhase.RELEASED)
        val second = PressInteraction.Press(Offset.Zero)
        emit(second, UI9PressPhase.PRESSED)
        emit(PressInteraction.Cancel(second), UI9PressPhase.CANCELLED)
    }

    @Test fun disableReenableCannotReviveOldPressToken() {
        val source = MutableInteractionSource()
        val enabled = mutableStateOf(true)
        var observed = UI9PressPhase.IDLE
        rule.setContent {
            val phase = rememberUI9PressPhase(source, enabled.value)
            SideEffect { observed = phase }
        }
        val old = PressInteraction.Press(Offset.Zero)
        rule.runOnIdle { assertTrue(source.tryEmit(old)) }
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(UI9PressPhase.PRESSED, observed); enabled.value = false }
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(UI9PressPhase.CANCELLED, observed); enabled.value = true }
        rule.waitForIdle()
        rule.runOnIdle { assertTrue(source.tryEmit(PressInteraction.Release(old))) }
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(UI9PressPhase.CANCELLED, observed) }
    }
}
