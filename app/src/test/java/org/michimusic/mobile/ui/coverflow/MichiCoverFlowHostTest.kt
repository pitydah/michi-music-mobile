package org.michimusic.mobile.ui.coverflow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.library.coverflow.CoverFlowAlbum
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.ui.screens.albumCoverFlowPresentation
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w412dp-h915dp")
class MichiCoverFlowHostTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleAlbums = listOf(
        CoverFlowAlbum(id = "album_1", title = "Album One", artist = "Artist One", year = 2021, trackCount = 10),
        CoverFlowAlbum(id = "album_2", title = "Album Two", artist = "Artist Two", year = 2022, trackCount = 12),
        CoverFlowAlbum(id = "album_3", title = "Album Three", artist = "Artist Three", year = 2023, trackCount = 8),
    )

    @Test
    fun settledCollectorUsesLatestCallbacksWithoutRestartingPager() {
        var version by mutableStateOf(0)
        var selectedId by mutableStateOf("album_1")
        val selectedCalls = mutableListOf<Pair<Int, String>>()
        val currentCalls = mutableListOf<Pair<Int, Int>>()
        composeTestRule.setContent {
            val capturedVersion = version
            MichiCoverFlowHost(
                albums = sampleAlbums,
                selectedAlbumId = selectedId,
                onCurrentChanged = { currentCalls.add(capturedVersion to it) },
                onAlbumSelected = { selectedCalls.add(capturedVersion to it); selectedId = it },
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            selectedCalls.clear()
            currentCalls.clear()
            version = 1
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("coverflow_album_album_2").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            assertEquals("album_2", selectedId)
            assertEquals(true, selectedCalls.contains(1 to "album_2"))
            assertEquals(true, currentCalls.contains(1 to 1))
            assertEquals(false, selectedCalls.any { it.first == 0 })
            assertEquals(false, currentCalls.any { it.first == 0 })
        }
    }

    @Test
    fun ui9ReorderKeepsSelectedAlbumAndOpensOpaqueId() {
        var current by mutableStateOf(sampleAlbums)
        var opened: String? = null
        composeTestRule.setContent {
            MichiCoverFlowHost(albums = current, selectedAlbumId = "album_2",
                onAlbumClickById = { opened = it })
        }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle { current = listOf(sampleAlbums[2], sampleAlbums[0], sampleAlbums[1]) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("coverflow_album_album_2").assertIsSelected().performClick()
        composeTestRule.runOnIdle { assertEquals("album_2", opened) }
    }

    @Test
    fun ui9ExternalSelectionWinsOverUnreleasedNativeDrag() {
        var selected by mutableStateOf("album_1")
        val published = mutableListOf<String>()
        var opened = 0
        composeTestRule.setContent {
            MichiCoverFlowHost(albums = sampleAlbums, selectedAlbumId = selected,
                onAlbumSelected = { published.add(it); selected = it }, onAlbumClickById = { opened++ })
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("michi_coverflow_compose").performTouchInput {
            down(center)
            moveBy(Offset(-width * .3f, 0f))
        }
        composeTestRule.runOnIdle { published.clear(); selected = "album_3" }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("michi_coverflow_compose").performTouchInput { cancel() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("coverflow_album_album_3").assertIsSelected()
        composeTestRule.runOnIdle { assertEquals(emptyList<String>(), published); assertEquals(0, opened) }
    }

    @Test
    fun ui9ExternalSelectionCancelsOldSideAnimation() {
        var selected by mutableStateOf("album_1")
        val published = mutableListOf<String>()
        var opened = 0
        composeTestRule.setContent {
            MichiCoverFlowHost(albums = sampleAlbums, selectedAlbumId = selected,
                onAlbumSelected = { published.add(it); selected = it }, onAlbumClickById = { opened++ })
        }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.autoAdvance = false
        try {
            composeTestRule.onNodeWithTag("coverflow_album_album_2").performClick()
            composeTestRule.mainClock.advanceTimeByFrame()
            composeTestRule.runOnIdle { published.clear(); selected = "album_3" }
        } finally { composeTestRule.mainClock.autoAdvance = true }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("coverflow_album_album_3").assertIsSelected()
        composeTestRule.runOnIdle { assertEquals(emptyList<String>(), published); assertEquals(0, opened) }
    }

    @Test
    fun ui9CatalogReorderDuringSideAnimationKeepsExternalIdentity() {
        var albums by mutableStateOf(sampleAlbums)
        var selected by mutableStateOf("album_1")
        var opened: String? = null
        composeTestRule.setContent {
            MichiCoverFlowHost(albums = albums, selectedAlbumId = selected,
                onAlbumSelected = { selected = it }, onAlbumClickById = { opened = it })
        }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.autoAdvance = false
        try {
            composeTestRule.onNodeWithTag("coverflow_album_album_2").performClick()
            composeTestRule.mainClock.advanceTimeByFrame()
            composeTestRule.runOnIdle { albums = listOf(sampleAlbums[2], sampleAlbums[1], sampleAlbums[0]) }
        } finally { composeTestRule.mainClock.autoAdvance = true }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("coverflow_album_album_1").assertIsSelected().performClick()
        composeTestRule.runOnIdle { assertEquals("album_1", selected); assertEquals("album_1", opened) }
    }

    @Test
    fun coverFlowHost_initialState_centersInitialAlbum() {
        var clickedIndex: Int? = null
        var selectedId: String? = null

        composeTestRule.setContent {
            MichiCoverFlowHost(
                albums = sampleAlbums,
                initialPage = 0,
                selectedAlbumId = "album_1",
                onAlbumClick = { clickedIndex = it },
                onAlbumSelected = { selectedId = it },
            )
        }

        composeTestRule.onNodeWithTag("coverflow_album_album_1")
            .assertIsDisplayed()
            .assertIsSelected()

        // Clicking centered album triggers onAlbumClick
        composeTestRule.onNodeWithTag("coverflow_album_album_1").performClick()
        assertEquals(0, clickedIndex)
    }

    @Test
    fun coverFlowHost_clickingSideAlbum_scrollsAndSelectsTarget() {
        var clickedIndex: Int? = null
        var currentSelectedId = "album_1"

        composeTestRule.setContent {
            var selected by androidx.compose.runtime.remember { mutableStateOf(currentSelectedId) }
            MichiCoverFlowHost(
                albums = sampleAlbums,
                initialPage = 0,
                selectedAlbumId = selected,
                onAlbumClick = { clickedIndex = it },
                onAlbumSelected = {
                    selected = it
                    currentSelectedId = it
                },
            )
        }

        // Tap album 2 which is adjacent
        composeTestRule.onNodeWithTag("coverflow_album_album_2").performClick()
        composeTestRule.waitForIdle()

        assertEquals("album_2", currentSelectedId)
        composeTestRule.onNodeWithTag("coverflow_album_album_2")
            .assertIsDisplayed()
            .assertIsSelected()
    }

    @Test
    fun scopedAlbumPresentation_selectsSideThenOpensSettledOpaqueIdentity() {
        val scopedAlbums = listOf(
            LocalAlbum(Album(id = "raw-1", title = "First", artist = "Artist"),
                listOf(Track(id = "track-1", title = "One"))),
            LocalAlbum(Album(id = "raw-2", title = "Second", artist = "Artist"),
                listOf(Track(id = "track-2", title = "Two"))),
        )
        val presentation = albumCoverFlowPresentation(scopedAlbums, LibraryScope.One("phone"))
        var selectedId by mutableStateOf(presentation.albums.first().id)
        var openedId: String? = null

        composeTestRule.setContent {
            MichiCoverFlowHost(
                albums = presentation.albums,
                selectedAlbumId = selectedId,
                onAlbumSelected = { selectedId = it },
                onAlbumClick = { index -> openedId = presentation.albums[index].id },
            )
        }

        composeTestRule.onNodeWithTag("coverflow_album_${presentation.albums[1].id}").performClick()
        composeTestRule.waitForIdle()
        assertEquals(presentation.albums[1].id, selectedId)
        assertEquals(null, openedId)

        composeTestRule.onNodeWithTag("coverflow_album_${presentation.albums[1].id}").performClick()
        composeTestRule.waitForIdle()
        assertEquals(presentation.albums[1].id, openedId)
    }

    @Test
    fun coverFlowHost_whenSelectedAlbumDeleted_recoversGracefullyWithoutCrash() {
        var currentSelectedId = "non_existent_deleted_album"

        composeTestRule.setContent {
            var selected by androidx.compose.runtime.remember { mutableStateOf(currentSelectedId) }
            MichiCoverFlowHost(
                albums = sampleAlbums,
                initialPage = 0,
                selectedAlbumId = selected,
                onAlbumSelected = {
                    selected = it
                    currentSelectedId = it
                },
            )
        }

        composeTestRule.waitForIdle()

        // Recovery contract: missing ID must be replaced by a valid album in the list
        assertEquals("album_1", currentSelectedId)
        composeTestRule.onNodeWithTag("coverflow_album_album_1")
            .assertIsDisplayed()
            .assertIsSelected()
    }

    @Test
    fun coverFlowHost_whenAlbumListShrinks_clampsToLastValidIndex() {
        var albumsState by mutableStateOf(sampleAlbums)
        var selectedId by mutableStateOf("album_3")

        composeTestRule.setContent {
            MichiCoverFlowHost(
                albums = albumsState,
                initialPage = 2,
                selectedAlbumId = selectedId,
                onAlbumSelected = { selectedId = it },
            )
        }

        composeTestRule.waitForIdle()
        assertEquals("album_3", selectedId)

        // Drop album_3 and album_2 so only album_1 remains
        albumsState = listOf(sampleAlbums[0])
        composeTestRule.waitForIdle()

        assertEquals("album_1", selectedId)
        composeTestRule.onNodeWithTag("coverflow_album_album_1")
            .assertIsDisplayed()
            .assertIsSelected()
    }
}
