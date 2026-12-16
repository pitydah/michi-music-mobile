package org.michimusic.mobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9MiniPlayerSlotsComposeTest {
    @get:Rule val compose = createComposeRule()
    @Test fun eachActionRetainsIndependentBoundsAndDispatchWhenWindowChanges() {
        val width = mutableStateOf(320.dp)
        val scale = mutableStateOf(1f)
        val calls = mutableListOf<String>()
        compose.setContent {
            Box(Modifier.width(width.value)) {
                UI9MiniPlayerSlots(ui9MiniPlayerLayout(width.value.value, scale.value),
                    opening = { modifier -> Box(modifier.heightIn(min = 48.dp)
                        .testTag("open").clickable { calls += "open" }) },
                    transport = {
                        Box(Modifier.size(48.dp).testTag("play").clickable { calls += "play" })
                        Box(Modifier.size(48.dp).testTag("next").clickable { calls += "next" })
                    })
            }
        }
        val tags = listOf("open", "play", "next")
        val cases = listOf(320 to 1f, 320 to 2f, 240 to 1f, 240 to 2f, 180 to 1f, 180 to 2f, 80 to 1f, 80 to 2f,
            210 to 1f, 239 to 1f, 269 to 1f, 270 to 1f, 315 to 1f, 316 to 1f, 210 to 1.3f, 316 to 1.3f)
        for ((w, s) in cases) {
            compose.runOnIdle { width.value = w.dp; scale.value = s }
            val bounds = tags.map { tag -> compose.onNodeWithTag(tag)
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode().boundsInRoot }
            for (i in bounds.indices) for (j in i+1 until bounds.size) {
                val a = bounds[i]; val b = bounds[j]
                assertFalse("w=$w s=$s tags=${tags[i]}/${tags[j]}", a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom)
            }
            tags.forEach { compose.onNodeWithTag(it).performClick() }
        }
        assertEquals(List(cases.size) { tags }.flatten(), calls)
    }
}
