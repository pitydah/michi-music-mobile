package org.michimusic.mobile.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9ReachActionsComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun utilityActionsWrapRatherThanOverlapAtNarrowWidths() {
        val width = mutableStateOf(320.dp)
        val calls = mutableListOf<Int>()
        compose.setContent {
            MichiTheme {
                Box(Modifier.width(width.value)) {
                    UI9ReachActions {
                        repeat(5) { index ->
                            MichiIconAction(icon = Icons.Filled.ExpandMore,
                                contentDescription = "Acción $index", onClick = { calls += index },
                                testTag = "reach_$index")
                        }
                    }
                }
            }
        }
        for (w in listOf(320.dp, 200.dp)) {
            compose.runOnIdle { width.value = w }
            val bounds = (0 until 5).map { i ->
                compose.onNodeWithTag("reach_$i").assertHeightIsAtLeast(48.dp)
                    .assertWidthIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
            }
            for (i in bounds.indices) for (j in i+1 until bounds.size) {
                val a = bounds[i]; val b = bounds[j]
                assertFalse(a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom)
            }
            for (i in 0 until 5) compose.onNodeWithTag("reach_$i").performClick()
        }
        assertEquals((0 until 5).toList() + (0 until 5).toList(), calls)
    }

    @Test fun shortSplitWindowUsesActualWidthAndKeepsLastDestinationReachable() {
        val destinations = mutableListOf<String>()
        val config = Configuration().apply { screenWidthDp = 900; screenHeightDp = 240; fontScale = 2f }
        compose.setContent {
            CompositionLocalProvider(LocalConfiguration provides config,
                LocalDensity provides Density(1f, 2f)) {
                MichiTheme {
                    Box(Modifier.width(320.dp).height(240.dp)) {
                        BottomNavBar(currentRoute = "home", onTabSelected = { destinations += it })
                    }
                }
            }
        }
        compose.onNodeWithTag("ui9_dock_scroll").fetchSemanticsNode()
        compose.onNodeWithTag("nav_tab_devices").performScrollTo()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("devices"), destinations)
    }
}
