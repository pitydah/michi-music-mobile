package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9ScrollAnchorComposeTest {
    @get:Rule val compose = createComposeRule()
    private val initial = (0..99).map { "row-$it" }

    @Test fun liveInsertKeepsFirstVisibleKey() {
        val rows = mutableStateOf(initial)
        lateinit var state: LazyListState
        compose.setContent {
            val keys = remember(rows.value) { UI9ScrollKeys.from(rows.value) }
            state = rememberUI9AnchoredListState(rememberUI9ScrollMemory("list"), keys)
            LazyColumn(state = state, modifier = Modifier.height(240.dp).testTag("list")) {
                items(rows.value.size, key = { rows.value[it] }) { index ->
                    Text(rows.value[index], Modifier.fillMaxWidth().height(48.dp))
                }
            }
        }
        compose.onNodeWithTag("list").performScrollToIndex(20)
        compose.runOnIdle { rows.value = listOf("new-1", "new-2") + rows.value }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("row-20", state.layoutInfo.visibleItemsInfo.first().key) }
    }

    @Test fun returnFromDetailRestoresKeyAfterCatalogChanges() {
        val rows = mutableStateOf(initial)
        lateinit var nav: NavHostController
        lateinit var state: LazyListState
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "library") {
                composable("library") {
                    val keys = remember(rows.value) { UI9ScrollKeys.from(rows.value) }
                    state = rememberUI9AnchoredListState(rememberUI9ScrollMemory("library"), keys)
                    LazyColumn(state = state, modifier = Modifier.height(240.dp).testTag("library")) {
                        items(rows.value.size, key = { rows.value[it] }) { index ->
                            Text(rows.value[index], Modifier.height(48.dp))
                        }
                    }
                }
                composable("detail") { Text("detail") }
            }
        }
        compose.onNodeWithTag("library").performScrollToIndex(30)
        compose.runOnIdle { nav.navigate("detail") }
        compose.waitForIdle()
        compose.runOnIdle { rows.value = rows.value.drop(6); nav.popBackStack() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("row-30", state.layoutInfo.visibleItemsInfo.first().key) }
    }

    @Test fun loadingDoesNotReplaceAnchorOnRecreation() {
        val tester = StateRestorationTester(compose)
        val rows = mutableStateOf(initial)
        val ready = mutableStateOf(true)
        lateinit var state: LazyListState
        tester.setContent {
            val keys = remember(rows.value) { UI9ScrollKeys.from(rows.value) }
            state = rememberUI9AnchoredListState(rememberUI9ScrollMemory("restore"), keys, ready.value)
            LazyColumn(state = state, modifier = Modifier.height(240.dp).testTag("restore")) {
                items(rows.value.size, key = { rows.value[it] }) { index ->
                    Text(rows.value[index], Modifier.height(48.dp))
                }
            }
        }
        compose.onNodeWithTag("restore").performScrollToIndex(40)
        compose.runOnIdle { ready.value = false; rows.value = emptyList() }
        tester.emulateSavedInstanceStateRestore()
        compose.runOnIdle { rows.value = listOf("insert") + initial; ready.value = true }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("row-40", state.layoutInfo.visibleItemsInfo.first().key) }
    }

    @Test fun gridUsesNewIndexForSameKey() {
        val rows = mutableStateOf(initial)
        lateinit var state: LazyGridState
        compose.setContent {
            state = rememberUI9AnchoredGridState(rememberUI9ScrollMemory("grid"), rows.value)
            LazyVerticalGrid(GridCells.Fixed(2), state = state,
                modifier = Modifier.height(240.dp).testTag("grid")) {
                items(rows.value.size, key = { rows.value[it] }) { index ->
                    Text(rows.value[index], Modifier.height(48.dp))
                }
            }
        }
        compose.onNodeWithTag("grid").performScrollToIndex(20)
        compose.runOnIdle { rows.value = listOf("new-1", "new-2") + rows.value }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("row-20", state.layoutInfo.visibleItemsInfo.first().key) }
    }

    @Test fun ownerChangeDoesNotInheritOtherScope() {
        val owner = mutableStateOf("A")
        lateinit var state: LazyListState
        compose.setContent {
            val keys = remember { UI9ScrollKeys.from(initial) }
            state = rememberUI9AnchoredListState(rememberUI9ScrollMemory(owner.value), keys)
            LazyColumn(state = state, modifier = Modifier.height(240.dp).testTag("scope")) {
                items(initial.size, key = { initial[it] }) { index -> Text(initial[index], Modifier.height(48.dp)) }
            }
        }
        compose.onNodeWithTag("scope").performScrollToIndex(40)
        compose.runOnIdle { owner.value = "B" }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, state.firstVisibleItemIndex) }
    }

    @Test fun dynamicHeaderUsesSameDslForRenderingAndRestore() {
        val warning = mutableStateOf(false)
        val tester = StateRestorationTester(compose)
        tester.setContent {
            UI9AnchoredLazyColumn(rememberUI9ScrollMemory("sections"),
                modifier = Modifier.height(240.dp).testTag("sections")) {
                if (warning.value) item("warning") { Text("warning", Modifier.height(48.dp)) }
                items(initial.size, key = { initial[it] }) { index ->
                    Text(initial[index], Modifier.height(48.dp).testTag(initial[index]))
                }
            }
        }
        compose.onNodeWithTag("sections").performScrollToIndex(30)
        // Update both the interval map and its rendered content before state restoration.
        compose.runOnIdle { warning.value = true }
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag("row-30").assertExists()
    }
}
