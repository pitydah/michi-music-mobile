package org.michimusic.mobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w800dp-h600dp")
class UI9ModalListViewportComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longListAndPinnedActionSurviveWindowAndFontChanges() {
        val width = mutableStateOf(320.dp)
        val height = mutableStateOf(320.dp)
        val scale = mutableStateOf(1f)
        val calls = mutableListOf<Int>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale.value)) {
                Box(Modifier.width(width.value).height(height.value)) {
                    UI9ModalListViewport("viewport", header = { Text("Añadir canciones", modifier = Modifier.testTag("heading")) },
                        footer = {
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("confirm")
                                .clickable { calls += -1 }) { Text("Confirmar selección") }
                        }) {
                        items((0..99).toList(), key = { "track:$it" }) { i ->
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("track_$i")
                                .clickable { calls += i }) { Text("Canción $i") }
                        }
                    }
                }
            }
        }
        for ((w,h,s) in listOf(Triple(320,320,1f), Triple(320,180,2f), Triple(720,240,2f))) {
            compose.runOnIdle { width.value = w.dp; height.value = h.dp; scale.value = s }
            val confirm = compose.onNodeWithTag("confirm").assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            compose.onNodeWithTag("viewport").performScrollToNode(hasTestTag("track_99"))
            val row = compose.onNodeWithTag("track_99").assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            assertTrue(row.fetchSemanticsNode().boundsInRoot.bottom <= confirm.fetchSemanticsNode().boundsInRoot.top)
            row.performClick(); confirm.performClick()
        }
        assertEquals(listOf(99,-1,99,-1,99,-1), calls)
    }

    @Test fun veryShortViewportScrollsToFooterInsteadOfClippingIt() {
        var calls = 0
        compose.setContent {
            Box(Modifier.width(320.dp).height(112.dp)) {
                UI9ModalListViewport("tiny", header = { Text("Cola") }, footer = {
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("done").clickable { calls++ })
                }) { items(20) { Text("Pista $it", modifier = Modifier.heightIn(min = 48.dp)) } }
            }
        }
        compose.onNodeWithTag("tiny").performScrollToNode(hasTestTag("done"))
        compose.onNodeWithTag("done").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, calls)
    }
}
