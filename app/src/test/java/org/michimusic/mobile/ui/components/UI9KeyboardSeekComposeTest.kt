package org.michimusic.mobile.ui.components

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@OptIn(ExperimentalTestApi::class)
class UI9KeyboardSeekComposeTest {
    @get:Rule val compose = createComposeRule()
    @Test fun keyboardDispatchesOncePerReleaseFromObservedPosition() {
        val seeks = mutableListOf<Float>()
        compose.setContent {
            AeroTheme { GradientProgressBar(currentValue = 10f, maxValue = 60f,
                onSeek = { seeks += it }, testTag = "keyboard_seeker") }
        }
        compose.onNodeWithTag("keyboard_seeker").performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(listOf(15f), seeks) }
        compose.onNodeWithTag("keyboard_seeker").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.runOnIdle { assertEquals(listOf(15f, 5f), seeks) }
    }
}
