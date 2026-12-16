package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.artist.ArtistDiscographyGateway
import org.michimusic.mobile.artist.ArtistDiscographyPage
import org.michimusic.mobile.artist.ArtistEnrichmentGateway
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.ArtistLookupCandidate
import org.michimusic.mobile.artist.ArtistPublicAlbum
import org.michimusic.mobile.artist.ArtistVariantDiscovery
import org.michimusic.mobile.artist.ArtistVariantSearchCredit
import org.michimusic.mobile.artist.ArtistContextOccurrence
import org.michimusic.mobile.artist.ArtistVariantTrackReport
import org.michimusic.mobile.artist.ArtistVariantTrackReview
import org.michimusic.mobile.artist.ArtistVariantTrackStatus

@RunWith(AndroidJUnit4::class)
class ArtistVariantDiscoveryPanelTest {
    @get:Rule val compose = createComposeRule()
    private val artistId = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val releaseId = "05072650-4b05-4e8b-83d0-dba2576e306b"
    private val credits = listOf(ArtistVariantSearchCredit("a-ha", listOf("Hunting High and Low")),
        ArtistVariantSearchCredit("A-ha", listOf("Scoundrel Days")))

    private class Gateway(private val artist: String, private val release: String,
        private val suspendSearch: Boolean = false) : ArtistEnrichmentGateway, ArtistDiscographyGateway {
        val lookups = AtomicInteger()
        val cancellations = AtomicInteger()
        override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
            lookups.incrementAndGet()
            if (suspendSearch) try { awaitCancellation() } finally { cancellations.incrementAndGet() }
            return listOf(ArtistLookupCandidate(artist, "a-ha"))
        }
        override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile = error("No profile request")
        override suspend fun fetchAlbumGroups(confirmedMbid: String, offset: Int) =
            ArtistDiscographyPage(listOf(ArtistPublicAlbum(release, "Scoundrel Days", 1986, "Album")), offset, offset + 1, 1)
    }
    @Test fun lookupRequiresAnExplicitTapAndShowsCandidate() {
        val gateway = Gateway(artistId, releaseId)
        val engine = ArtistVariantDiscovery(gateway, gateway)
        compose.setContent { ArtistVariantDiscoveryPanel(credits, 0, { true }, true, engine) }
        compose.waitForIdle()
        assertEquals(0, gateway.lookups.get())
        compose.onNodeWithTag("artist_variant_external_search").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_variant_external_candidate_0").assertExists()
        assertEquals(2, gateway.lookups.get())
    }
    @Test fun changingGenerationCancelsSearchWithoutPublishingAnOldResult() {
        val gateway = Gateway(artistId, releaseId, suspendSearch = true)
        val engine = ArtistVariantDiscovery(gateway, gateway)
        var generation by mutableStateOf(0)
        compose.setContent { ArtistVariantDiscoveryPanel(credits, generation, { true }, true, engine) }
        compose.onNodeWithTag("artist_variant_external_search").performClick()
        compose.waitUntil(5000) { gateway.lookups.get() == 1 }
        compose.runOnIdle { generation++ }
        compose.waitUntil(5000) { gateway.cancellations.get() == 1 }
        compose.onNodeWithTag("artist_variant_external_candidate_0").assertDoesNotExist()
        assertEquals(1, gateway.lookups.get())
    }
    @Test fun corroborationRequiresSeparateConsentAndPublishesPerTrackEvidence() {
        val gateway = Gateway(artistId, releaseId)
        val engine = ArtistVariantDiscovery(gateway, gateway)
        val proofs = AtomicInteger()
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ArtistVariantDiscoveryPanel(credits, 0, { true }, true, engine,
                    trackReview = { selected, offered ->
                        assertEquals(artistId, selected)
                        assertEquals(setOf(artistId), offered)
                        proofs.incrementAndGet()
                        ArtistVariantTrackReport(selected, listOf(
                            ArtistVariantTrackReview(ArtistContextOccurrence("a", "t"), "a-ha",
                                ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW)), 1)
                    })
            }
        }
        compose.onNodeWithTag("artist_variant_external_search").performClick()
        compose.waitForIdle()
        assertEquals(0, proofs.get())
        compose.onNodeWithTag("artist_variant_track_verify_0").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_variant_track_report").assertExists()
        assertEquals(1, proofs.get())
    }
}
