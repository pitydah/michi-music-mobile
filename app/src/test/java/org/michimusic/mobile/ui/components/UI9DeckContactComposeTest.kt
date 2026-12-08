package org.michimusic.mobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w412dp-h915dp")
class UI9DeckContactComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun settlingDownAndFrontReplacementNeverOpenOnRelease() {
        val blocked = mutableStateOf(true)
        var opens = 0
        compose.setContent {
            Box(Modifier.size(240.dp, 160.dp)
                .ui9DeckActivationGuard(blocked = { blocked.value })
                .clickable { opens++ }.testTag("card"))
        }
        val card = compose.onNodeWithTag("card")
        card.performTouchInput { down(center) }
        compose.runOnIdle { blocked.value = false }; compose.waitForIdle()
        card.performTouchInput { up() }
        compose.runOnIdle { assertEquals(0, opens) }
        card.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun rearAndSettlingHitPathsDoNotStealParentScroll() {
        var opens = 0
        var position = { 0 }
        compose.setContent {
            val scroll = rememberScrollState(); position = { scroll.value }
            Column(Modifier.size(240.dp, 220.dp).verticalScroll(scroll)) {
                Box(Modifier.size(240.dp, 180.dp)
                    .ui9DeckActivationGuard(blocked = { true })
                    .clickable { opens++ }.testTag("rear"))
                Box(Modifier.height(600.dp))
            }
        }
        compose.onNodeWithTag("rear").performTouchInput {
            down(Offset(width * .5f, height * .8f))
            moveTo(Offset(width * .5f, height * .15f), delayMillis = 180); up()
        }
        compose.runOnIdle { assertTrue(position() > 0); assertEquals(0, opens) }
    }

    @Test fun childSemanticActionDisabledUntilCardHasAuthority() {
        val allowed = mutableStateOf(false)
        var actions = 0
        compose.setContent {
            UI9DeckContentAdmission({ allowed.value }) {
                Box(Modifier.size(48.dp).ui9RowClickable("child") { actions++ }.testTag("child"))
            }
        }
        val child = compose.onNodeWithTag("child")
        child.assertIsNotEnabled()
        child.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0, actions); allowed.value = true }
        compose.waitForIdle()
        child.performClick()
        compose.runOnIdle { assertEquals(1, actions) }
    }

    @Test fun contactAcrossSiblingTargetsRevokesDeckOpen() {
        var opens = 0
        compose.setContent {
            UI9TouchScope(Modifier.size(240.dp, 160.dp).testTag("root")) {
                Column {
                    Box(Modifier.size(240.dp,80.dp).ui9DeckActivationGuard({ false })
                        .clickable { opens++ }.testTag("deck"))
                    Box(Modifier.size(240.dp,80.dp).ui9RowClickable("other") { opens++ })
                }
            }
        }
        compose.onNodeWithTag("root").performTouchInput {
            down(0, Offset(width*.5f,height*.25f)); down(1, Offset(width*.5f,height*.75f)); up(1); up(0)
        }
        compose.runOnIdle { assertEquals(0, opens) }
        compose.onNodeWithTag("deck").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun exposedRearVinylCannotOpenOrSelectButFrontStillOpens() {
        var opened = 0
        var selected = 0
        compose.setContent {
            MichiVinylCrate(listOf("a", "b", "c"), { it }, { it }, "a",
                { selected++ }, { opened++ }, modifier = Modifier.size(340.dp,360.dp)) {
                Box(Modifier.size(200.dp))
            }
        }
        // 288dp sleeve in a centered 322dp stage: front begins 53dp below
        // the outer top. The exposed rear strip includes y=45dp.
        compose.onNodeWithTag("album_vinyl_stage").performTouchInput {
            click(Offset(width * .5f, height * .125f))
        }
        compose.runOnIdle { assertEquals(0, selected); assertEquals(0, opened) }
        compose.onNodeWithTag("album_vinyl_front").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, opened); assertEquals(0, selected) }
    }

    @Test fun artistDeckSettlingDoesNotClaimNewParentScroll() {
        var opened = 0
        var selections = 0
        var scrollOffset = { 0 }
        val selected = mutableStateOf("a")
        compose.setContent {
            val scroll = rememberScrollState(); scrollOffset = { scroll.value }
            Column(Modifier.size(340.dp,400.dp).verticalScroll(scroll).testTag("parent")) {
                MichiCardDeck(listOf("a", "b", "c"), { it }, selected.value,
                    { selected.value = it; selections++ }, Modifier.size(340.dp,340.dp).testTag("stage")) { item, front ->
                    Box(Modifier.size(180.dp).ui9RowClickable(item, front) { opened++ })
                }
                Box(Modifier.height(600.dp))
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("michi_card_front").performTouchInput {
                down(Offset(width*.8f,height*.5f)); moveTo(Offset(width*.2f,height*.5f), delayMillis = 120); up()
            }
            compose.mainClock.advanceTimeBy(16)
            var before = 0
            compose.runOnIdle { before = scrollOffset() }
            compose.onNodeWithTag("stage").performTouchInput {
                down(Offset(width*.5f,height*.7f)); moveTo(Offset(width*.5f,height*.2f), delayMillis = 120); up()
            }
            compose.mainClock.advanceTimeBy(2000)
            compose.runOnIdle { assertTrue(scrollOffset() > before); assertEquals(0, opened) }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, selections) }
    }

    @Test fun vinylSettlingYieldsSecondVerticalSwipeToParent() {
        var opened = 0
        var selections = 0
        var scrollOffset = { 0 }
        val selected = mutableStateOf("a")
        compose.setContent {
            val scroll = rememberScrollState(); scrollOffset = { scroll.value }
            Column(Modifier.size(340.dp,400.dp).verticalScroll(scroll)) {
                MichiVinylCrate(listOf("a", "b", "c"), { it }, { it }, selected.value,
                    { selected.value = it; selections++ }, { opened++ },
                    modifier = Modifier.size(340.dp,360.dp)) { Box(Modifier.size(200.dp)) }
                Box(Modifier.height(600.dp))
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("album_vinyl_front").performTouchInput {
                down(Offset(width*.5f,height*.8f)); moveTo(Offset(width*.5f,height*.2f), delayMillis = 120); up()
            }
            compose.mainClock.advanceTimeBy(16)
            var before = 0
            compose.runOnIdle { before = scrollOffset() }
            compose.onNodeWithTag("album_vinyl_stage").performTouchInput {
                down(Offset(width*.5f,height*.7f)); moveTo(Offset(width*.5f,height*.2f), delayMillis = 120); up()
            }
            compose.mainClock.advanceTimeBy(2000)
            compose.runOnIdle { assertTrue(scrollOffset() > before); assertEquals(0, opened) }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, selections) }
    }

    @Test fun playlistSettlingYieldsVerticalSwipeAndDoesNotActivateChild() {
        var opened = 0
        var scrollOffset = { 0 }
        compose.setContent {
            val scroll = rememberScrollState(); scrollOffset = { scroll.value }
            Column(Modifier.size(340.dp,400.dp).verticalScroll(scroll)) {
                org.michimusic.mobile.ui.screens.PlaylistSwipingDeck(listOf("a", "b", "c"), { it },
                    Modifier.size(340.dp,300.dp).testTag("playlist_stage")) { item ->
                    Box(Modifier.size(320.dp,260.dp).ui9RowClickable(item) { opened++ }.testTag("playlist_$item"))
                }
                Box(Modifier.height(600.dp))
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("playlist_swiping_front").performTouchInput {
                down(Offset(width*.8f,height*.5f)); moveTo(Offset(width*.2f,height*.5f), delayMillis = 120); up()
            }
            compose.mainClock.advanceTimeBy(16)
            var before = 0
            compose.runOnIdle { before = scrollOffset() }
            compose.onNodeWithTag("playlist_stage").performTouchInput {
                down(Offset(width*.5f,height*.7f)); moveTo(Offset(width*.5f,height*.2f), delayMillis = 120); up()
            }
            compose.mainClock.advanceTimeBy(2000)
            compose.runOnIdle { assertTrue(scrollOffset() > before); assertEquals(0, opened) }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        // The first swipe may rotate once; the second belongs to the parent.
        compose.onNodeWithTag("playlist_b", useUnmergedTree = true).assertExists()
    }
}
