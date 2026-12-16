package org.michimusic.mobile.ui.components

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.artist.ArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.PersistedArtistProfile
import org.michimusic.mobile.artist.artwork.*

/** An artwork-only signal must not restart profile IO in the composed mosaic. */
@RunWith(AndroidJUnit4::class)
class ArtistScopedMosaicObservationTest {
    @get:Rule val compose = createComposeRule()
    @Test fun artworkChangeDoesNotRereadBiographicalProfile() {
        val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
        val profileReads = AtomicInteger()
        val artworkReads = AtomicInteger()
        val revision = MutableStateFlow(0L)
        val profiles = object : ArtistEnrichmentSelectionStore {
            override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile {
                profileReads.incrementAndGet()
                return PersistedArtistProfile(ArtistExternalProfile(mbid, credit), false, associationGroupKey = "group")
            }
            override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) = Unit
            override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) = Unit
        }
        val images = object : ArtistArtworkStore {
            override fun observeLibraryRevision(libraryId: String) = revision
            override suspend fun load(anchor: ArtistIdentityAnchor): List<ArtistArtworkSelection> {
                artworkReads.incrementAndGet()
                return emptyList()
            }
            override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? = null
            override suspend fun save(anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate, slot: ArtworkSlot,
                downloaded: DownloadedArtwork, focus: ArtworkFocus, manuallyChosen: Boolean): ArtistArtworkSelection = error("read-only")
            override suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus) = false
            override suspend fun clear(anchor: ArtistIdentityAnchor) = Unit
            override suspend fun counts() = 0 to 0
        }
        compose.setContent {
            ArtistMosaicGrid(listOf(ArtistMosaicEntry("Artist", listOf("a"), 1, 1)), "phone", 0, {},
                selectionStore = profiles, artworkStore = images)
        }
        compose.waitUntil(5_000) { profileReads.get() > 0 && artworkReads.get() > 0 }
        val beforeProfiles = profileReads.get()
        val beforeArtwork = artworkReads.get()
        compose.runOnIdle { revision.value++ }
        compose.waitUntil(5_000) { artworkReads.get() > beforeArtwork }
        compose.runOnIdle { assertEquals(beforeProfiles, profileReads.get()) }
    }
}
