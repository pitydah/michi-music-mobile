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
import androidx.compose.ui.test.assertDoesNotExist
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w800dp-h1000dp")
class UI9NowPlayingMetadataBlockComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingMetadataAndProvenanceKeepsSeekerAndControlsAnchored() {
        val title = mutableStateOf("Burn")
        val artist = mutableStateOf("Ellie Goulding")
        val indexed = mutableStateOf(false)
        compose.setContent {
            MichiTheme {
                Column(Modifier.width(360.dp)) {
                    UI9NowPlayingMetadataBlock(title.value, title.value, artist.value, indexed.value, false) {
                        Box(Modifier.size(48.dp).testTag("favorite"))
                    }
                    Box(Modifier.fillMaxWidth().height(32.dp).testTag("seeker"))
                    Box(Modifier.fillMaxWidth().height(48.dp).testTag("transport"))
                }
            }
        }
        fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val tags = listOf("now_playing_title_slot", "now_playing_artist_slot", "now_playing_metadata_block", "favorite", "seeker", "transport")
        val original = tags.associateWith(::bounds)
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertDoesNotExist()
        compose.runOnIdle {
            title.value = "Life's What You Make\nIt"
            artist.value = "A very long artist credit with many contributing musicians"
            indexed.value = true
        }
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertIsDisplayed()
        tags.forEach { assertEquals(original.getValue(it), bounds(it)) }
        compose.runOnIdle { title.value = "Sin reproducción activa"; artist.value = "Selecciona una canción"; indexed.value = false }
        tags.forEach { assertEquals(original.getValue(it), bounds(it)) }
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertDoesNotExist()
    }

    @Test fun largeFontHasStableReservationAndReachableControls() {
        val title = mutableStateOf("Cry")
        val indexed = mutableStateOf(false)
        compose.setContent {
            MichiTheme {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                    Column(Modifier.width(320.dp).height(240.dp).verticalScroll(rememberScrollState())) {
                        UI9NowPlayingMetadataBlock(title.value, title.value, "Artist", indexed.value, true) {
                            Box(Modifier.size(48.dp))
                        }
                        Box(Modifier.fillMaxWidth().height(48.dp).testTag("transport"))
                    }
                }
            }
        }
        fun titleHeight() = compose.onNodeWithTag("now_playing_title_slot", useUnmergedTree = true).fetchSemanticsNode().size.height
        val initial = titleHeight()
        assertTrue(initial > 0)
        compose.runOnIdle { title.value = "Two very long\nlines of title"; indexed.value = true }
        assertEquals(initial, titleHeight())
        compose.onNodeWithTag("transport").performScrollTo().assertIsDisplayed()
    }
}
