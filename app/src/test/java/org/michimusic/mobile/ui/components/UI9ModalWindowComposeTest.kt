package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9ModalWindowComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun activeContactCannotBeClaimedBySiblingSemanticAction() {
        var firstCalls = 0; var secondCalls = 0
        lateinit var second: UI9RowGuard
        compose.setContent {
            UI9TouchScope {
                Column(Modifier.size(240.dp,128.dp).testTag("gesture_group")) {
                    Box(Modifier.size(240.dp,64.dp).ui9RowClickable("first") { firstCalls++ }.testTag("first"))
                    second = rememberUI9RowGuard("second")
                    Box(Modifier.size(240.dp,64.dp).then(second.modifier).testTag("second"))
                }
            }
        }
        compose.onNodeWithTag("first").performTouchInput { down(center) }
        compose.runOnIdle { second.dispatch { secondCalls++ }; assertEquals(0, secondCalls) }
        compose.onNodeWithTag("first").performTouchInput { up() }
        compose.runOnIdle { assertEquals(1, firstCalls); second.dispatch { secondCalls++ }; assertEquals(1, secondCalls) }
    }

    @Test fun independentDialogLeaseBlocksParentAndRestoresAfterDismissal() {
        val visible = mutableStateOf(true)
        var rootCalls = 0; var modalCalls = 0
        lateinit var rootGuard: UI9RowGuard
        compose.setContent {
            UI9TouchScope {
                rootGuard = rememberUI9RowGuard("root")
                Box(Modifier.size(100.dp).then(rootGuard.modifier))
                if (visible.value) UI9ScopedDialog(onDismissRequest = { visible.value = false }) {
                    Box(Modifier.size(120.dp).ui9RowClickable("modal") { modalCalls++ }.testTag("modal"))
                }
            }
        }
        compose.runOnIdle { rootGuard.dispatch { rootCalls++ }; assertEquals(0,rootCalls) }
        compose.onNodeWithTag("modal").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1,modalCalls); visible.value = false }
        compose.waitForIdle()
        compose.runOnIdle { rootGuard.dispatch { rootCalls++ }; assertEquals(1,rootCalls) }
    }

    @Test fun twoModalActionsCannotBothDispatchFromOneContactGroup() {
        var a = 0; var b = 0
        compose.setContent {
            UI9TouchScope {
                UI9ScopedDialog(onDismissRequest = {}) {
                    Column(Modifier.size(240.dp,128.dp).testTag("modal_group")) {
                        Box(Modifier.size(240.dp,64.dp).ui9RowClickable("a") { a++ }.testTag("a"))
                        Box(Modifier.size(240.dp,64.dp).ui9RowClickable("b") { b++ }.testTag("b"))
                    }
                }
            }
        }
        compose.onNodeWithTag("modal_group").performTouchInput {
            down(0,Offset(width*.5f,height*.25f)); down(1,Offset(width*.5f,height*.75f)); up(0); up(1)
        }
        compose.runOnIdle { assertEquals(0,a); assertEquals(0,b) }
        compose.onNodeWithTag("b").performClick()
        compose.runOnIdle { assertEquals(0,a); assertEquals(1,b) }
    }

    @Test fun dismissedModalGuardCannotActOnReplacementDialog() {
        val shown = mutableStateOf(true)
        var calls = 0
        lateinit var stale: UI9RowGuard
        compose.setContent {
            UI9TouchScope {
                if (shown.value) UI9ScopedDialog(onDismissRequest = {}) {
                    stale = rememberUI9RowGuard("same")
                    Box(Modifier.size(100.dp).then(stale.modifier))
                }
            }
        }
        val old = compose.runOnIdle { stale }
        compose.runOnIdle { shown.value = false }; compose.waitForIdle()
        compose.runOnIdle { shown.value = true }; compose.waitForIdle()
        compose.runOnIdle { old.dispatch { calls++ }; assertEquals(0,calls); stale.dispatch { calls++ }; assertEquals(1,calls) }
    }
    @Test fun topSiblingOwnsSemanticDispatchUntilItCloses() {
        val secondVisible = mutableStateOf(false)
        lateinit var first: UI9RowGuard
        lateinit var second: UI9RowGuard
        var firstCalls = 0; var secondCalls = 0
        compose.setContent {
            UI9TouchScope {
                UI9ScopedDialog(onDismissRequest = {}) {
                    first = rememberUI9RowGuard("first")
                    Box(Modifier.size(100.dp).then(first.modifier))
                }
                if (secondVisible.value) UI9ScopedDialog(onDismissRequest = {}) {
                    second = rememberUI9RowGuard("second")
                    Box(Modifier.size(100.dp).then(second.modifier))
                }
            }
        }
        compose.runOnIdle { secondVisible.value = true }; compose.waitForIdle()
        compose.runOnIdle {
            first.dispatch { firstCalls++ }; second.dispatch { secondCalls++ }
            assertEquals(0, firstCalls); assertEquals(1, secondCalls)
            secondVisible.value = false
        }
        compose.waitForIdle()
        compose.runOnIdle {
            first.dispatch { firstCalls++ }; second.dispatch { secondCalls++ }
            assertEquals(1, firstCalls); assertEquals(1, secondCalls)
        }
    }
}
