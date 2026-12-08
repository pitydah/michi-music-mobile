package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9AeroActionAuthorityComposeTest {
    @get:Rule val compose = createComposeRule()
    @Test fun oneNativeTapAndOneSemanticActionEachDispatchOnce() {
        var calls = 0
        compose.setContent { AeroTheme { UI9TouchScope {
            AeroActionButton("Guardar", { calls++ }, testTag = "action")
        } } }
        compose.onNodeWithTag("action").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, calls) }
        compose.onNodeWithTag("action").performClick()
        compose.runOnIdle { assertEquals(2, calls) }
    }
    @Test fun replacementDuringContactDoesNotCommitNewOwner() {
        val owner = mutableStateOf("a"); val calls = mutableListOf<String>()
        compose.setContent { AeroTheme { UI9TouchScope {
            val captured = owner.value
            AeroActionButton("Guardar", { calls.add(captured) }, testTag = "action", gestureIdentity = captured)
        } } }
        compose.onNodeWithTag("action").performTouchInput { down(center) }
        compose.runOnIdle { owner.value = "b" }
        compose.waitForIdle()
        compose.onNodeWithTag("action").performTouchInput { up() }
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        compose.onNodeWithTag("action").performClick()
        compose.runOnIdle { assertEquals(listOf("b"), calls) }
    }
    @Test fun inactiveDeckActionHasDisabledSemantics() {
        var calls = 0
        compose.setContent { AeroTheme { UI9TouchScope {
            UI9DeckContentAdmission(allowed = { false }) {
                AeroActionButton("Abrir", { calls++ }, testTag = "action", modifier = Modifier.width(120.dp))
            }
        } } }
        compose.onNodeWithTag("action").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(0, calls) }
    }
}
