package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w800dp-h1000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UI9NowPlayingMetadataBlockComposeTest {
    @get:Rule val compose = createComposeRule()

    private fun setBlock(
        title: androidx.compose.runtime.MutableState<String>,
        artist: androidx.compose.runtime.MutableState<String>,
        indexed: androidx.compose.runtime.MutableState<Boolean>,
        compact: Boolean = false,
        fontScale: Float = 1f,
        scrollable: Boolean = false,
    ) {
        compose.setContent {
            MichiTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                    val content: @androidx.compose.runtime.Composable () -> Unit = {
                        UI9NowPlayingMetadataBlock(
                            trackId = title.value,
                            title = title.value,
                            artist = artist.value,
                            showIndexedNotice = indexed.value,
                            compact = compact,
                        ) {
                            Box(Modifier.size(48.dp).testTag("favorite"))
                        }
                    }
                    if (scrollable) {
                        Column(Modifier.width(320.dp).height(240.dp).verticalScroll(rememberScrollState())) {
                            content()
                            Box(Modifier.fillMaxWidth().height(48.dp).testTag("transport"))
                        }
                    } else {
                        Box(Modifier.width(360.dp)) { content() }
                    }
                }
            }
        }
    }

    private fun bounds(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Test fun shortTitleDoesNotReserveSecondLineNorAbsentNotice() {
        val title = mutableStateOf("Das Modell")
        val artist = mutableStateOf("Kraftwerk")
        val indexed = mutableStateOf(false)
        setBlock(title, artist, indexed)

        val titleSlot = bounds("now_playing_title_slot")
        val artistSlot = bounds("now_playing_artist_slot")
        val favorite = bounds("favorite")
        val block = bounds("now_playing_metadata_block")

        assertTrue("Short title must not reserve two lines: ${titleSlot.height}", titleSlot.height in 24f..36f)
        assertEquals("Title→artist optical gap", 4f, artistSlot.top - titleSlot.bottom, 1f)
        assertEquals(48f, favorite.width, 1f)
        assertEquals(48f, favorite.height, 1f)
        // 48dp title target + 4dp title→artist + actual one-line artist.
        assertTrue("Short metadata should not carry a fixed 2-line reserve: ${block.height}",
            block.height < 88f)
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertDoesNotExist()
    }

    @Test fun longTitleAddsMeasuredLinesAndMeasuredNoticeOnlyWhenPresent() {
        val title = mutableStateOf("Das Modell")
        val artist = mutableStateOf("Kraftwerk")
        val indexed = mutableStateOf(false)
        setBlock(title, artist, indexed)

        val shortTitle = bounds("now_playing_title_slot").height
        val shortBlock = bounds("now_playing_metadata_block").height
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertDoesNotExist()

        compose.runOnIdle { title.value = "Life's What You Make\nIt" }
        compose.waitForIdle()
        val longTitle = bounds("now_playing_title_slot").height
        val longBlock = bounds("now_playing_metadata_block").height
        assertTrue("Two-line title must grow by measured lines", longTitle > shortTitle + 8f)
        assertTrue("Long title growth must be absorbed dynamically", longBlock > shortBlock + 8f)
        assertEquals("Optical gap stays 4dp for long titles", 4f,
            bounds("now_playing_artist_slot").top - bounds("now_playing_title_slot").bottom, 1f)
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertDoesNotExist()

        compose.runOnIdle { indexed.value = true }
        compose.waitForIdle()
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertIsDisplayed()
        val withNotice = bounds("now_playing_metadata_block").height
        val notice = bounds("now_playing_indexed_people_notice").height
        assertTrue("Visible notice must be measured and reserved", notice in 10f..40f)
        assertTrue("Notice adds its real height plus 4dp gap",
            withNotice >= longBlock + notice + 2f)

        compose.runOnIdle {
            indexed.value = false
            title.value = "Das Modell"
        }
        compose.waitForIdle()
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertDoesNotExist()
        assertEquals(shortBlock, bounds("now_playing_metadata_block").height, 1f)
    }

    @Test fun largeFontMeasuresScaledTextAndKeepsReachableControls() {
        val title = mutableStateOf("Cry")
        val artist = mutableStateOf("Artist")
        val indexed = mutableStateOf(true)
        setBlock(title, artist, indexed, compact = true, fontScale = 2f, scrollable = true)

        val titleSlot = bounds("now_playing_title_slot").height
        val favorite = bounds("favorite")
        assertTrue(titleSlot > 40f)
        assertTrue(favorite.width >= 48f && favorite.height >= 48f)
        val shortHeight = titleSlot

        compose.runOnIdle { title.value = "Two very long\nlines of title" }
        compose.waitForIdle()
        assertTrue("Scaled two-line title is measured, not capped", bounds("now_playing_title_slot").height > shortHeight)
        compose.onNodeWithTag("transport").performScrollTo().assertIsDisplayed()
    }


}
