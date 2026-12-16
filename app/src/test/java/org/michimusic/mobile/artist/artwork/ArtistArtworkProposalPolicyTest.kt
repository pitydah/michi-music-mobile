package org.michimusic.mobile.artist.artwork

import org.junit.Assert.*
import org.junit.Test

class ArtistArtworkProposalPolicyTest {
    private val a=ArtistArtworkCandidate(ArtworkSource.COMMONS_P18,"id","mbid","Q1","https://commons.wikimedia.org/wiki/File:A.jpg",
        "https://upload.wikimedia.org/A.jpg",1000,800,"image/jpeg","CC BY 4.0","https://creativecommons.org/licenses/by/4.0/","Author","Author",ArtworkEvidence.VERIFIED_QID_REFERENCE,ArtworkRights.VERIFIED_ALLOWED)
    @Test fun repeatedCanonicalProposalKeepsOriginalProvenance() {
        val b=a.copy(source=ArtworkSource.COMMONS_GALLERY)
        val admitted=admitArtistArtworkProposals(mapOf(a.stableAssetId to a),listOf(b,b))
        assertEquals(listOf(a),admitted.accepted);assertEquals(0,admitted.rejected)
    }
    @Test fun conflictingRightsOrUrlAreNotReused() {
        assertTrue(admitArtistArtworkProposals(emptyMap(),listOf(a,a.copy(licenseId="Other"))).accepted.isEmpty())
        assertTrue(admitArtistArtworkProposals(mapOf(a.stableAssetId to a),listOf(a.copy(imageUrl="https://upload.wikimedia.org/B.jpg"))).accepted.isEmpty())
        assertTrue(admitArtistArtworkProposals(mapOf(a.stableAssetId to a),listOf(a.copy(verifiedQid="Q2"))).accepted.isEmpty())
    }
    @Test fun boundedCapacityStillAllowsKnownExactProposal() {
        val b=a.copy(stableAssetId="second")
        val result=admitArtistArtworkProposals(mapOf(a.stableAssetId to a),listOf(b,a),1)
        assertEquals(listOf(a),result.accepted);assertEquals(1,result.rejected)
        assertTrue(admitArtistArtworkProposals(emptyMap(),List(257){a}).accepted.isEmpty())
    }
}
