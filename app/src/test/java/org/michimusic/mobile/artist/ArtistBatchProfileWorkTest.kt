package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchProfileWorkTest {
    private val profile=ArtistExternalProfile("bd6d4f63-5cd0-4d78-a292-167997794c21","A")
    @Test fun absenceIsNotTransportFailure() {
        for(outcome in listOf(ArtistMetadataOutcome.NO_IDENTITY,ArtistMetadataOutcome.NO_SITELINK,ArtistMetadataOutcome.NO_TEXT)) {
            val evidence=artistProfileWorkEvidence(profile.copy(biographyOutcome=outcome))
            assertTrue(evidence.biographyAbsenceKnown);assertFalse(evidence.needsRepair)
        }
        assertFalse(artistProfileWorkEvidence(profile).biographyAbsenceKnown)
        assertFalse(artistProfileWorkEvidence(profile.copy(biography="Bio",biographyOutcome=ArtistMetadataOutcome.NO_TEXT)).biographyAbsenceKnown)
    }
    @Test fun malformedSuccessAndTransientRequireRepair() {
        assertTrue(artistProfileWorkEvidence(profile.copy(biographyOutcome=ArtistMetadataOutcome.SUCCESS)).needsRepair)
        assertTrue(artistProfileWorkEvidence(profile.copy(portraitOutcome=ArtistMetadataOutcome.SUCCESS)).needsRepair)
        for(outcome in listOf(ArtistMetadataOutcome.TIMEOUT,ArtistMetadataOutcome.HTTP_ERROR,ArtistMetadataOutcome.NETWORK_ERROR,ArtistMetadataOutcome.DECODE_ERROR,ArtistMetadataOutcome.CACHE_ERROR)) {
            assertTrue(artistProfileWorkEvidence(profile.copy(biographyOutcome=outcome)).needsRepair)
            assertTrue(artistProfileWorkEvidence(profile.copy(portraitOutcome=outcome)).needsRepair)
        }
    }
    @Test fun currentAbsenceRespectsModeAndForce() {
        for(mode in ArtistBatchMode.entries) {
            assertFalse(artistBatchWorkPolicy(mode,true,false,false,false,biographyAbsenceKnown=true).refreshProfile)
        }
        assertTrue(artistBatchWorkPolicy(ArtistBatchMode.COMPLETE,true,false,false,false,forceRefreshAuthorized=true,biographyAbsenceKnown=true).refreshProfile)
        assertFalse(artistBatchWorkPolicy(ArtistBatchMode.INTELLIGENT,true,false,false,false,forceRefreshAuthorized=true,biographyAbsenceKnown=true).refreshProfile)
        assertTrue(artistBatchWorkPolicy(ArtistBatchMode.INTELLIGENT,true,true,false,false,biographyAbsenceKnown=true).refreshProfile)
    }
    @Test fun repairIsNotGeneralStaleRefresh() {
        assertFalse(artistBatchWorkPolicy(ArtistBatchMode.REPAIR,true,true,false,false).refreshProfile)
        assertTrue(artistBatchWorkPolicy(ArtistBatchMode.REPAIR,true,false,true,false,profileNeedsRepair=true).refreshProfile)
        assertTrue(artistBatchWorkPolicy(ArtistBatchMode.REPAIR,false,false,false,false).refreshProfile)
    }
    @Test fun retryFieldsDoNotExpandGrant() {
        val p=artistBatchRetryFields("PROFILE_PROVIDER_RETRYABLE");val a=artistBatchRetryFields("ARTWORK_CACHE_ERROR")
        assertTrue(p.permitted(ArtistBatchDownloadGrants(true,false)));assertFalse(p.permitted(ArtistBatchDownloadGrants(false,true)))
        assertTrue(a.permitted(ArtistBatchDownloadGrants(false,true)));assertFalse(a.permitted(ArtistBatchDownloadGrants(true,false)))
        assertEquals(ArtistBatchRetryFields(true,true),artistBatchRetryFields("PROFILE_AND_ARTWORK_RETRYABLE"))
    }
    @Test fun bothFailuresRemainRecoverableButUncertainMutationWins() {
        assertEquals("PROFILE_AND_ARTWORK_RETRYABLE",artistBatchTerminalFailure("PROFILE_PROVIDER_RETRYABLE","ARTWORK_CACHE_ERROR",false))
        assertEquals("PROFILE_COMMIT_UNCERTAIN",artistBatchTerminalFailure("PROFILE_COMMIT_UNCERTAIN","ARTWORK_CACHE_ERROR",false))
        assertEquals("ARTWORK_READBACK_UNVERIFIED",artistBatchTerminalFailure("PROFILE_PROVIDER_RETRYABLE","ARTWORK_READBACK_UNVERIFIED",false))
        assertEquals("PROFILE_RESPONSE_REJECTED",artistBatchTerminalFailure("PROFILE_RESPONSE_REJECTED","ARTWORK_CACHE_ERROR",false))
    }
}
