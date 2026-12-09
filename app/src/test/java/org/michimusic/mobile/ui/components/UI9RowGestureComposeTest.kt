package org.michimusic.mobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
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
class UI9RowGestureComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun physicalTapAndSemanticClickEachDispatchExactlyOnce() {
        var calls = 0
        compose.setContent { Box(Modifier.size(240.dp, 64.dp).ui9RowClickable("a") { calls++ }.testTag("row")) }
        compose.onNodeWithTag("row").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, calls) }
        compose.onNodeWithTag("row").performClick()
        compose.runOnIdle { assertEquals(2, calls) }
    }

    @Test fun changingIdentityMidPressCannotPlayReplacementOrAba() {
        val identity = mutableStateOf("a")
        val calls = mutableListOf<String>()
        compose.setContent {
            val displayed = identity.value
            Box(Modifier.size(240.dp, 64.dp).ui9RowClickable(displayed) { calls.add(displayed) }.testTag("row"))
        }
        val row = compose.onNodeWithTag("row")
        row.performTouchInput { down(center) }
        compose.runOnIdle { identity.value = "b" }; compose.waitForIdle()
        compose.runOnIdle { identity.value = "a" }; compose.waitForIdle()
        row.performTouchInput { up() }
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        row.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("a"), calls) }
    }

    @Test fun secondFingerAndCancelNeverPlayAndNextTapRecovers() {
        var calls = 0
        compose.setContent { Box(Modifier.size(240.dp, 64.dp).ui9RowClickable("a") { calls++ }.testTag("row")) }
        val row = compose.onNodeWithTag("row")
        row.performTouchInput { down(0, center); down(1, Offset(width * .2f, height * .5f)); up(1); up(0) }
        row.performTouchInput { down(center); cancel() }
        compose.runOnIdle { assertEquals(0, calls) }
        row.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, calls) }
    }

    @Test fun scrollDoesNotPlayAndParentStillScrolls() {
        var calls = 0
        var offset = { 0 }
        compose.setContent {
            val scroll = rememberScrollState()
            offset = { scroll.value }
            Column(Modifier.size(240.dp, 220.dp).verticalScroll(scroll)) {
                Box(Modifier.size(240.dp, 100.dp).ui9RowClickable("a") { calls++ }.testTag("row"))
                Box(Modifier.height(600.dp))
            }
        }
        compose.onNodeWithTag("row").performTouchInput {
            down(Offset(width * .5f, height * .8f)); moveTo(Offset(width * .5f, height * .1f), delayMillis = 160); up()
        }
        compose.runOnIdle { assertEquals(0, calls); assertTrue(offset() > 0) }
    }

    @Test fun nestedMenuAndRowHaveSeparatePhysicalTargets() {
        var plays = 0
        var menus = 0
        compose.setContent {
            Box(Modifier.size(240.dp, 64.dp).ui9RowClickable("a") { plays++ }.testTag("row")) {
                Box(Modifier.align(Alignment.CenterEnd).size(48.dp).clickable { menus++ }.testTag("menu"))
            }
        }
        compose.onNodeWithTag("menu", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, menus); assertEquals(0, plays) }
        compose.onNodeWithTag("row").performTouchInput { click(Offset(width * .25f, height * .5f)) }
        compose.runOnIdle { assertEquals(1, menus); assertEquals(1, plays) }
    }

    @Test fun disabledRowRejectsPhysicalAndReenabledRowAcceptsNewGesture() {
        val enabled = mutableStateOf(false)
        var calls = 0
        compose.setContent { Box(Modifier.size(240.dp, 64.dp).ui9RowClickable("a", enabled.value) { calls++ }.testTag("row")) }
        compose.onNodeWithTag("row").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0, calls); enabled.value = true }
        compose.onNodeWithTag("row").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, calls) }
    }
    @Test fun canonicalAeroCardUsesSameGuardAndChildTarget() {
        var plays = 0
        var menus = 0
        compose.setContent {
            AeroTheme {
                val guard = rememberUI9RowGuard("a")
                AeroCard(Modifier.size(240.dp, 64.dp).testTag("card"),
                    onClick = guard.bind { plays++ }) {
                    Box(Modifier.align(Alignment.CenterEnd).size(48.dp).clickable { menus++ }.testTag("child"))
                }
            }
        }
        compose.onNodeWithTag("child", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, menus); assertEquals(0, plays) }
        compose.onNodeWithTag("card").performTouchInput { click(Offset(width * .25f, height * .5f)) }
        compose.runOnIdle { assertEquals(1, menus); assertEquals(1, plays) }
    }

    @Test fun siblingRowsCannotBothDispatchFromOneContactGroup() {
        val calls = mutableListOf<String>()
        compose.setContent {
            UI9TouchScope(Modifier.size(240.dp, 128.dp).testTag("scope")) {
                Column {
                    Box(Modifier.size(240.dp,64.dp).ui9RowClickable("a") { calls.add("a") }.testTag("a"))
                    Box(Modifier.size(240.dp,64.dp).ui9RowClickable("b") { calls.add("b") }.testTag("b"))
                }
            }
        }
        compose.onNodeWithTag("scope").performTouchInput {
            down(0, Offset(width*.5f,height*.25f)); down(1, Offset(width*.5f,height*.75f)); up(1); up(0)
        }
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        compose.onNodeWithTag("b").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("b"), calls) }
    }

    @Test fun canonicalIconAndRowCannotDispatchSimultaneously() {
        var plays = 0; var menus = 0
        compose.setContent {
            AeroTheme {
                UI9TouchScope(Modifier.size(240.dp,64.dp).testTag("scope")) {
                    Box(Modifier.matchParentSize().ui9RowClickable("a") { plays++ }) {
                        org.michimusic.mobile.ui.components.premium.MichiIconAction(
                            icon = androidx.compose.material.icons.Icons.Default.MoreVert,
                            contentDescription = "Opciones", onClick = { menus++ },
                            modifier = Modifier.align(Alignment.CenterEnd), testTag = "icon",
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("scope").performTouchInput {
            down(0, Offset(width*.2f,height*.5f)); down(1, Offset(width*.9f,height*.5f)); up(0); up(1)
        }
        compose.runOnIdle { assertEquals(0, plays); assertEquals(0, menus) }
        compose.onNodeWithTag("icon", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0, plays); assertEquals(1, menus) }
    }

    @Test fun canonicalIconRejectsChangedActionDuringContact() {
        val identity = mutableStateOf("a")
        val calls = mutableListOf<String>()
        compose.setContent {
            AeroTheme {
                val displayed = identity.value
                org.michimusic.mobile.ui.components.premium.MichiIconAction(
                    icon = androidx.compose.material.icons.Icons.Default.MoreVert,
                    contentDescription = "Opciones", onClick = { calls.add(displayed) },
                    gestureIdentity = displayed, testTag = "icon",
                )
            }
        }
        val icon = compose.onNodeWithTag("icon")
        icon.performTouchInput { down(center) }
        compose.runOnIdle { identity.value = "b" }; compose.waitForIdle()
        icon.performTouchInput { up() }
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        icon.performClick()
        compose.runOnIdle { assertEquals(listOf("b"), calls) }
    }

    @Test fun transportButtonsRejectSimultaneousPressAndRecoverForNextTap() {
        var previous = 0; var next = 0; var play = 0
        compose.setContent {
            AeroTheme {
                UI9TouchScope(Modifier.size(320.dp,76.dp).testTag("transport")) {
                    org.michimusic.mobile.ui.components.premium.MichiPlaybackControls(
                        state = org.michimusic.mobile.ui.components.premium.PlaybackControlUiState(
                            isPlaying = false, canSkipPrevious = true, canSkipNext = true,
                            canPlayPause = true, isShuffleEnabled = false, repeatMode = 0, isLoading = false,
                        ),
                        onPlayPause = { play++ }, onSkipPrevious = { previous++ }, onSkipNext = { next++ },
                        onToggleShuffle = {}, onCycleRepeat = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("transport").performTouchInput {
            down(0, Offset(width*.5f,height*.5f)); down(1, Offset(width*.72f,height*.5f)); up(1); up(0)
        }
        compose.runOnIdle { assertEquals(0, previous); assertEquals(0, next); assertEquals(0, play) }
        compose.onNodeWithTag("controls_next").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, next); assertEquals(0, play) }
    }
    @Test fun canonicalTrackRowRejectsFileReplacementWithSameTitle() {
        val file = mutableStateOf(listOf("file", "root", "100"))
        var calls = 0
        compose.setContent {
            AeroTheme {
                UI9TouchScope {
                    TrackRow(title = "Same", artist = "Same", duration = 100L,
                        gestureIdentity = file.value, onPlay = { calls++ }, modifier = Modifier.testTag("exact"))
                }
            }
        }
        val row = compose.onNodeWithTag("exact")
        row.performTouchInput { down(center) }
        compose.runOnIdle { file.value = listOf("file", "root", "101") }
        compose.waitForIdle()
        row.performTouchInput { up() }
        compose.runOnIdle { assertEquals(0, calls) }
        row.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, calls) }
    }
    @Test fun excursionReturningToDownPositionIsNotTap() {
        var calls = 0
        compose.setContent {
            UI9TouchScope {
                Box(Modifier.size(240.dp,100.dp).ui9RowClickable("a") { calls++ }.testTag("row"))
            }
        }
        val row = compose.onNodeWithTag("row")
        row.performTouchInput { down(center); moveTo(Offset(width*.85f, center.y)); moveTo(center); up() }
        compose.runOnIdle { assertEquals(0,calls) }
        row.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1,calls) }
    }
    @Test fun semanticClickCannotStealAnotherRowsPhysicalContact() {
        val calls = mutableListOf<String>()
        compose.setContent {
            UI9TouchScope {
                Column {
                    Box(Modifier.size(200.dp,64.dp).ui9RowClickable("a") { calls.add("a") }.testTag("a"))
                    Box(Modifier.size(200.dp,64.dp).ui9RowClickable("b") { calls.add("b") }.testTag("b"))
                }
            }
        }
        val a = compose.onNodeWithTag("a")
        a.performTouchInput { down(center) }
        compose.onNodeWithTag("b").performSemanticsAction(SemanticsActions.OnClick)
        a.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf("a"),calls) }
    }
    @Test fun resizingPhysicalTargetAndRestoringItCancelsOldPress() {
        val widthDp = mutableStateOf(240)
        var calls = 0
        compose.setContent {
            Box(Modifier.size(widthDp.value.dp, 64.dp).ui9RowClickable("a") { calls++ }.testTag("resized_row"))
        }
        val row = compose.onNodeWithTag("resized_row")
        row.performTouchInput { down(center) }
        compose.runOnIdle { widthDp.value = 200 }; compose.waitForIdle()
        compose.runOnIdle { widthDp.value = 240 }; compose.waitForIdle()
        row.performTouchInput { up() }
        compose.runOnIdle { assertEquals(0, calls) }
        row.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, calls) }
    }
    @Test fun disabledGuardedChildDoesNotPlayParentAndNextTapWorks() {
        val enabled = mutableStateOf(false); var plays = 0; var menus = 0
        compose.setContent {
            UI9TouchScope {
                Box(Modifier.size(240.dp,64.dp).ui9RowClickable("parent") { plays++ }.testTag("parent")) {
                    Box(Modifier.align(Alignment.CenterEnd).size(48.dp).ui9RowClickable("child", enabled.value) { menus++ }.testTag("disabled_child"))
                }
            }
        }
        compose.onNodeWithTag("disabled_child", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0, plays); assertEquals(0, menus); enabled.value = true }
        compose.onNodeWithTag("disabled_child", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0, plays); assertEquals(1, menus) }
        compose.onNodeWithTag("parent").performTouchInput { click(Offset(width * .25f, height * .5f)) }
        compose.runOnIdle { assertEquals(1, plays); assertEquals(1, menus) }
    }
    @Test fun adjacentGuardedTargetsUseMeasuredEdgesNotExpandedTouchArea() {
        var left = 0; var right = 0
        compose.setContent {
            UI9TouchScope(Modifier.size(120.dp,64.dp).testTag("adjacent_scope")) {
                androidx.compose.foundation.layout.Row {
                    Box(Modifier.size(60.dp,64.dp).ui9RowClickable("left") { left++ }.testTag("left"))
                    Box(Modifier.size(60.dp,64.dp).ui9RowClickable("right") { right++ }.testTag("right"))
                }
            }
        }
        val scope = compose.onNodeWithTag("adjacent_scope")
        scope.performTouchInput { click(Offset(width*.5f-1f, center.y)) }
        scope.performTouchInput { click(Offset(width*.5f+1f, center.y)) }
        compose.runOnIdle { assertEquals(1,left); assertEquals(1,right) }
    }
    @Test fun releaseJustOutsideActualTargetDoesNotActivate() {
        var calls = 0
        compose.setContent {
            UI9TouchScope(Modifier.size(120.dp,80.dp).testTag("edge_scope")) {
                Box(Modifier.align(Alignment.Center).size(48.dp).ui9RowClickable("menu") { calls++ }.testTag("edge_menu"))
            }
        }
        val menu = compose.onNodeWithTag("edge_menu")
        menu.performTouchInput { down(Offset(width-1f,center.y)); moveTo(Offset(width+1f,center.y)); up() }
        compose.runOnIdle { assertEquals(0,calls) }
        menu.performClick()
        compose.runOnIdle { assertEquals(1,calls) }
    }
    @Test fun pressDrawingDoesNotMoveTheInteractiveHitbox() {
        val factor = mutableStateOf(1f); var calls = 0
        compose.setContent {
            UI9TouchScope {
                Box(Modifier.size(120.dp,64.dp).ui9PressDrawing { factor.value }
                    .ui9RowClickable("row") { calls++ }.testTag("draw_only"))
            }
        }
        val row = compose.onNodeWithTag("draw_only")
        row.performTouchInput { down(center) }
        compose.runOnIdle { factor.value = .92f }; compose.waitForIdle()
        row.performTouchInput { up() }
        compose.runOnIdle { assertEquals(1,calls) }
    }
    @Test fun clippingChangeDuringPressCancelsAndNextValidTapWorks() {
        val parentWidth = mutableStateOf(160); var calls = 0
        compose.setContent {
            UI9TouchScope {
                Box(Modifier.size(parentWidth.value.dp, 80.dp).clipToBounds()) {
                    Box(Modifier.requiredSize(160.dp, 64.dp).ui9RowClickable("row") { calls++ }.testTag("clipped_row"))
                }
            }
        }
        val row = compose.onNodeWithTag("clipped_row")
        row.performTouchInput { down(center) }
        compose.runOnIdle { parentWidth.value = 120 }; compose.waitForIdle()
        compose.runOnIdle { parentWidth.value = 160 }; compose.waitForIdle()
        row.performTouchInput { up() }
        compose.runOnIdle { assertEquals(0,calls) }
        row.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1,calls) }
    }

    @Test fun boundAeroCardAndDisabledChildShareExactlyOneAuthority() {
        var plays = 0; var childCalls = 0
        compose.setContent {
            AeroTheme {
                UI9TouchScope {
                    val guard = rememberUI9RowGuard("parent")
                    AeroCard(Modifier.size(240.dp,64.dp).testTag("bound_card"), onClick = guard.bind { plays++ }) {
                        Box(Modifier.align(Alignment.CenterEnd).size(48.dp)
                            .ui9RowClickable("child", enabled = false) { childCalls++ }.testTag("bound_child"))
                    }
                }
            }
        }
        compose.onNodeWithTag("bound_child", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0, plays); assertEquals(0, childCalls) }
        compose.onNodeWithTag("bound_card").performTouchInput { click(Offset(width*.25f, center.y)) }
        compose.runOnIdle { assertEquals(1, plays); assertEquals(0, childCalls) }
    }

    @Test fun specializedGlassCardUsesSameContactAuthority() {
        var plays = 0; var childCalls = 0
        compose.setContent {
            AeroTheme {
                UI9TouchScope {
                    val guard = rememberUI9RowGuard("parent")
                    GlassCard(Modifier.size(240.dp,64.dp).testTag("glass_card"),
                        backgroundColor = org.michimusic.mobile.ui.theme.GlassFillHigh,
                        onClick = guard.bind { plays++ }) {
                        Box(Modifier.align(Alignment.CenterEnd).size(48.dp)
                            .ui9RowClickable("child", enabled = false) { childCalls++ }.testTag("glass_child"))
                    }
                }
            }
        }
        compose.onNodeWithTag("glass_child", useUnmergedTree = true).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0, plays); assertEquals(0, childCalls) }
        compose.onNodeWithTag("glass_card").performTouchInput { click(Offset(width*.25f, center.y)) }
        compose.runOnIdle { assertEquals(1, plays); assertEquals(0, childCalls) }
    }

    @Test fun removingOverlappingDisabledTargetCannotFallThroughToLowerCard() {
        val showOverlay = mutableStateOf(true); var lower = 0; var upper = 0
        compose.setContent {
            UI9TouchScope(Modifier.size(200.dp,80.dp).testTag("overlap_scope")) {
                Box(Modifier.size(200.dp,80.dp).ui9RowClickable("lower") { lower++ }.testTag("lower_card"))
                if (showOverlay.value) {
                    Box(Modifier.size(200.dp,80.dp).zIndex(1f)
                        .ui9RowClickable("upper", enabled = false) { upper++ }.testTag("upper_card"))
                }
            }
        }
        val area = compose.onNodeWithTag("overlap_scope")
        area.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0,lower); assertEquals(0,upper) }
        area.performTouchInput { down(center) }
        compose.runOnIdle { showOverlay.value = false }; compose.waitForIdle()
        area.performTouchInput { up() }
        compose.runOnIdle { assertEquals(0,lower); assertEquals(0,upper) }
        area.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1,lower); assertEquals(0,upper) }
    }

}
