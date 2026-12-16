package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistProfileRefreshPolicyTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val previous = ArtistExternalProfile(id, "Artist", biography = "Verified text",
        biographySourceUrl = "https://en.wikipedia.org/wiki/Artist")
    @Test fun timeoutDoesNotEraseBiography() {
        assertEquals(ArtistProfileRefreshIssue.TRANSIENT_STAGE, artistProfileRefreshIssue(previous,
            previous.copy(biography = null, biographySourceUrl = null, biographyOutcome = ArtistMetadataOutcome.TIMEOUT)))
    }
    @Test fun allTransientOutcomesBlockBothFields() {
        listOf(ArtistMetadataOutcome.HTTP_ERROR, ArtistMetadataOutcome.TIMEOUT, ArtistMetadataOutcome.NETWORK_ERROR,
            ArtistMetadataOutcome.DECODE_ERROR, ArtistMetadataOutcome.CACHE_ERROR).forEach { outcome ->
            assertEquals(ArtistProfileRefreshIssue.TRANSIENT_STAGE, artistProfileRefreshIssue(previous, previous.copy(biographyOutcome = outcome)))
            assertEquals(ArtistProfileRefreshIssue.TRANSIENT_STAGE, artistProfileRefreshIssue(previous, previous.copy(portraitOutcome = outcome)))
        }
    }
    @Test fun legacySilentLossBlocked() {
        assertEquals(ArtistProfileRefreshIssue.INCOMPLETE_RESPONSE, artistProfileRefreshIssue(previous, previous.copy(biography = null)))
    }
    @Test fun successfulEmptyFieldRejected() {
        assertEquals(ArtistProfileRefreshIssue.INCOMPLETE_RESPONSE, artistProfileRefreshIssue(previous,
            previous.copy(biography = " ", biographyOutcome = ArtistMetadataOutcome.SUCCESS)))
        assertEquals(ArtistProfileRefreshIssue.INCOMPLETE_RESPONSE, artistProfileRefreshIssue(previous,
            previous.copy(portraitOutcome = ArtistMetadataOutcome.SUCCESS)))
    }
    @Test fun authoritativeAbsenceRemainsAbsence() {
        assertNull(artistProfileRefreshIssue(previous, previous.copy(biography = null, biographySourceUrl = null,
            biographyOutcome = ArtistMetadataOutcome.NO_TEXT, portraitOutcome = ArtistMetadataOutcome.NO_ALLOWED_LICENSE)))
    }
    @Test fun verifiedUpdateAccepted() {
        assertNull(artistProfileRefreshIssue(previous, previous.copy(biography = "New", biographyOutcome = ArtistMetadataOutcome.SUCCESS)))
    }
    @Test fun differentIdentityRejected() {
        assertEquals(ArtistProfileRefreshIssue.IDENTITY, artistProfileRefreshIssue(previous,
            previous.copy(mbid = "22222222-2222-4222-8222-222222222222")))
    }
    @Test fun knownQidCannotBeSilentlyReplacedOrLost() {
        val old = previous.copy(wikidataQid = "Q123")
        assertEquals(ArtistProfileRefreshIssue.IDENTITY, artistProfileRefreshIssue(old, old.copy(wikidataQid = "Q456")))
        assertEquals(ArtistProfileRefreshIssue.INCOMPLETE_RESPONSE, artistProfileRefreshIssue(old, old.copy(wikidataQid = null)))
        assertEquals(ArtistProfileRefreshIssue.TRANSIENT_STAGE, artistProfileRefreshIssue(old, old.copy(wikidataQid = null,
            biographyOutcome = ArtistMetadataOutcome.TIMEOUT)))
        assertFalse(artistExactProfileReplacementAllowed(old, old.copy(wikidataQid = "Q456")))
        assertNull(artistProfileRefreshIssue(previous, previous.copy(wikidataQid = "Q123")))
        assertEquals(ArtistProfileRefreshIssue.IDENTITY, artistProfileRefreshIssue(previous, previous.copy(wikidataQid = "not-a-qid")))
    }
    @Test fun malformedIdentityRejected() {
        val invalid = previous.copy(mbid = "not-a-uuid")
        assertEquals(ArtistProfileRefreshIssue.IDENTITY, artistProfileRefreshIssue(invalid, invalid))
    }
    @Test fun initialIdentityOnlyCanAcceptAuthoritativeEmptyResponse() {
        val initial = ArtistExternalProfile(id, "Artist")
        assertNull(artistProfileRefreshIssue(initial, initial.copy(biographyOutcome = ArtistMetadataOutcome.NO_SITELINK,
            portraitOutcome = ArtistMetadataOutcome.NO_P18)))
    }
    @Test fun transientResponseNotMemoized() {
        val memo = ArtistBatchProfileMemo()
        val fetched = previous.copy(portraitOutcome = ArtistMetadataOutcome.NETWORK_ERROR)
        memo.remember(id, fetched, PersistedArtistProfile(fetched, false, "identity"))
        assertNull(memo.get(id))
    }
    @Test fun validResponseMemoized() {
        val memo = ArtistBatchProfileMemo()
        memo.remember(id, previous, PersistedArtistProfile(previous, false, "identity"))
        assertEquals(previous, memo.get(id))
    }
    @Test fun independentlyVerifiedBiographySurvivesPortraitTimeout() {
        val fetched = previous.copy(biography = "New verified text", biographyOutcome = ArtistMetadataOutcome.SUCCESS,
            portraitOutcome = ArtistMetadataOutcome.TIMEOUT)
        val merged = requireNotNull(artistPartialProfileReplacement(previous, fetched))
        assertEquals("New verified text", merged.biography)
        assertEquals(previous.portrait, merged.portrait)
        assertTrue(artistProfileReplacementPartial(merged))
        assertTrue(artistExactProfileReplacementAllowed(previous, merged))
    }
    @Test fun partialCannotAcceptUnverifiedSourceOrDifferentQid() {
        val fetched = previous.copy(biography = "New", biographyOutcome = ArtistMetadataOutcome.SUCCESS,
            portraitOutcome = ArtistMetadataOutcome.TIMEOUT)
        assertNull(artistPartialProfileReplacement(previous, fetched.copy(biographySourceUrl = "https://example.org/wiki/Artist")))
        assertNull(artistPartialProfileReplacement(previous, fetched.copy(wikidataQid = "Q123")))
        assertNull(artistPartialProfileReplacement(previous, fetched.copy(biography = previous.biography)))
    }
    @Test fun verifiedPortraitRetainsBiographyDuringTimeout() {
        val old = previous.copy(wikidataQid = "Q123")
        val portrait = CommonsPortrait("https://upload.wikimedia.org/image.jpg", "https://commons.wikimedia.org/wiki/File:Image.jpg",
            "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/", "Author")
        val fetched = old.copy(biography = null, biographySourceUrl = null, biographyOutcome = ArtistMetadataOutcome.TIMEOUT,
            portrait = portrait, portraitOutcome = ArtistMetadataOutcome.SUCCESS)
        val merged = requireNotNull(artistPartialProfileReplacement(old, fetched))
        assertEquals(old.biography, merged.biography); assertEquals(old.biographySourceUrl, merged.biographySourceUrl)
        assertEquals(portrait, merged.portrait); assertTrue(artistExactProfileReplacementAllowed(old, merged))
        assertNull(artistPartialProfileReplacement(old, fetched.copy(portrait = portrait.copy(license = "unknown"))))
        assertFalse(artistExactProfileReplacementAllowed(old, merged.copy(biography = "Changed failed field")))
    }

}
