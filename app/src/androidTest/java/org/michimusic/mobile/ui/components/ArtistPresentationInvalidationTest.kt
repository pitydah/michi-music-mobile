package org.michimusic.mobile.ui.components

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.artist.ArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.PersistedArtistProfile
import org.michimusic.mobile.artist.artwork.*

/** Identity-only invalidation must remove the photo without a navigation or artwork revision. */
@RunWith(AndroidJUnit4::class)
class ArtistPresentationInvalidationTest {
    @get:Rule val compose = createComposeRule()
    @Test fun deletingProfileInvalidatesMosaicEvenWithoutArtworkRevision() {
        val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
        val revision = MutableStateFlow(0)
        val profiles = object : ArtistEnrichmentSelectionStore {
            override fun observePresentationInvalidations() = revision.map { Unit }
            override suspend fun load(libraryId: String, credit: String, albumIds: List<String>) =
                if (revision.value == 0) PersistedArtistProfile(ArtistExternalProfile(mbid, "Artist"), false) else null
            override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) = Unit
            override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) { revision.value++ }
        }
        val images = object : ArtistArtworkStore {
            override suspend fun load(anchor: ArtistIdentityAnchor) = listOf(ArtistArtworkSelection(
                ArtworkSlot.ARTIST_THUMB, "sha256:${"a".repeat(64)}", mbid,
                "/tmp/michi-presentation-test.png", ArtworkFocus(), false, 1L))
            override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? = null
            override suspend fun save(anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate,
                slot: ArtworkSlot, downloaded: DownloadedArtwork, focus: ArtworkFocus,
                manuallyChosen: Boolean): ArtistArtworkSelection = error("not used")
            override suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus) = false
            override suspend fun clear(anchor: ArtistIdentityAnchor) = Unit
            override suspend fun counts() = 0 to 0
        }
        compose.setContent {
            ArtistMosaicGrid(listOf(ArtistMosaicEntry("Artist", listOf("a"), 1, 1)), "phone", 0, {},
                selectionStore = profiles, artworkStore = images)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("artist_mosaic_photo_Artist", useUnmergedTree = true).assertExists()
        compose.runOnIdle { revision.value++ }
        compose.waitForIdle()
        compose.onNodeWithTag("artist_mosaic_photo_Artist", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("artist_mosaic_monogram_Artist", useUnmergedTree = true).assertExists()
    }
}
