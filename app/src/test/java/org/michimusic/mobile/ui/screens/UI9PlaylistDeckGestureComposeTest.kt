package org.michimusic.mobile.ui.screens

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class UI9PlaylistDeckGestureComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun tapAndBothPhysicalSwipeDirectionsAreDistinctActions() {
        var opens = 0
        compose.setContent {
            AeroTheme {
                PlaylistSwipingDeck(listOf("a", "b", "c"), { it }, Modifier.size(260.dp, 240.dp)) { id ->
                    Box(Modifier.fillMaxSize().clickable { opens++ }.testTag("ui9_deck_$id"))
                }
            }
        }
        compose.onNodeWithTag("playlist_swiping_front").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, opens) }
        compose.onNodeWithTag("playlist_swiping_front").performTouchInput {
            down(Offset(width * .80f, height * .50f))
            moveTo(Offset(width * .25f, height * .50f), delayMillis = 150)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("ui9_deck_b").assertExists()
        compose.onNodeWithTag("playlist_swiping_front").performTouchInput {
            down(Offset(width * .20f, height * .50f))
            moveTo(Offset(width * .75f, height * .50f), delayMillis = 150)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("ui9_deck_c").assertExists()
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun diagonalAndCancelledDragDoNotRotateOrOpen() {
        var opens = 0
        compose.setContent {
            AeroTheme {
                PlaylistSwipingDeck(listOf("a", "b"), { it }, Modifier.size(260.dp, 240.dp)) { id ->
                    Box(Modifier.fillMaxSize().clickable { opens++ }.testTag("ui9_deck_$id"))
                }
            }
        }
        val node = compose.onNodeWithTag("playlist_swiping_front")
        node.performTouchInput {
            down(Offset(width * .75f, height * .75f))
            moveTo(Offset(width * .35f, height * .25f), delayMillis = 150)
            up()
        }
        node.performTouchInput {
            down(Offset(width * .8f, height * .5f))
            moveTo(Offset(width * .2f, height * .5f), delayMillis = 150)
            cancel()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("ui9_deck_a").assertExists()
        compose.runOnIdle { assertEquals(0, opens) }
    }

    @Test fun verticalScrollKeepsFrontAndDoesNotOpenCard() {
        var opens = 0
        var scrolled = { 0 }
        compose.setContent {
            AeroTheme {
                val scroll = rememberScrollState()
                scrolled = { scroll.value }
                Column(Modifier.size(260.dp, 260.dp).verticalScroll(scroll)) {
                    PlaylistSwipingDeck(listOf("a", "b"), { it }, Modifier.size(260.dp, 240.dp)) { id ->
                        Box(Modifier.fillMaxSize().clickable { opens++ }.testTag("ui9_deck_$id"))
                    }
                    Box(Modifier.height(600.dp))
                }
            }
        }
        compose.onNodeWithTag("playlist_swiping_front").performTouchInput {
            down(Offset(width * .5f, height * .8f))
            moveTo(Offset(width * .5f, height * .15f), delayMillis = 180)
            up()
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(scrolled() > 0); assertEquals(0, opens) }
    }

    @Test fun externalReplacementDuringGestureNeverRotatesReplacement() {
        val cards = mutableStateOf(listOf("a", "b"))
        compose.setContent {
            AeroTheme {
                PlaylistSwipingDeck(cards.value, { it }, Modifier.size(260.dp, 240.dp)) { id ->
                    Box(Modifier.fillMaxSize().testTag("ui9_deck_$id"))
                }
            }
        }
        compose.onNodeWithTag("playlist_swiping_front").performTouchInput {
            down(Offset(width * .8f, height * .5f))
            moveTo(Offset(width * .2f, height * .5f), delayMillis = 100)
        }
        compose.runOnIdle { cards.value = listOf("c", "d") }
        compose.waitForIdle()
        compose.onNodeWithTag("playlist_swiping_front").performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithTag("ui9_deck_c").assertExists()
    }
    @Test fun secondGestureDuringSettleCannotOpenOrRotateTwice() {
        var opens = 0
        compose.setContent {
            AeroTheme {
                PlaylistSwipingDeck(listOf("a", "b", "c"), { it },
                    Modifier.size(260.dp, 240.dp).testTag("ui9_deck_stage")) { id ->
                    Box(Modifier.fillMaxSize().clickable { opens++ }.testTag("ui9_deck_$id"))
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            val stage = compose.onNodeWithTag("ui9_deck_stage")
            stage.performTouchInput {
                down(Offset(width * .80f, height * .50f))
                moveTo(Offset(width * .25f, height * .50f), delayMillis = 150)
                up()
            }
            compose.mainClock.advanceTimeBy(16)
            stage.performTouchInput { click(center) }
            stage.performTouchInput {
                down(Offset(width * .75f, height * .50f))
                moveTo(Offset(width * .25f, height * .50f), delayMillis = 100)
                up()
            }
            compose.mainClock.advanceTimeBy(2000)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        compose.onNodeWithTag("ui9_deck_b").assertExists()
        compose.runOnIdle { assertEquals(0, opens) }
    }
}
