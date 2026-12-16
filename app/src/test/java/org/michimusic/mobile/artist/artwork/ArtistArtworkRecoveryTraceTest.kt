package org.michimusic.mobile.artist.artwork

import org.junit.Assert.*
import org.junit.Test

class ArtistArtworkRecoveryTraceTest {
    private val thumb=ArtworkSlot.ARTIST_THUMB
    private val hero=ArtworkSlot.ARTIST_HERO
    private fun report(status:ArtworkLoadStatus, vararg issues:Pair<ArtworkSlot,ArtworkRecoveryIssue>) =
        ArtworkResolutionReport(status,emptyList(),slotIssues=issues.toMap())
    @Test fun recoveredSlotRemovesEarlierFailures() {
        val trace=ArtistArtworkRecoveryTrace();trace.record(listOf(thumb,hero),ArtworkRecoveryIssue.PROVIDER_RETRYABLE)
        assertEquals(mapOf(hero to ArtworkRecoveryIssue.PROVIDER_RETRYABLE),trace.finish(setOf(hero)))
        assertTrue(trace.finish(emptySet()).isEmpty())
    }
    @Test fun strongestCauseSurvivesNoMatchFromLaterProvider() {
        val trace=ArtistArtworkRecoveryTrace();trace.record(listOf(hero),ArtworkRecoveryIssue.DOWNLOAD_ERROR)
        trace.record(listOf(hero),ArtworkRecoveryIssue.NO_MATCH)
        assertEquals(ArtworkRecoveryIssue.DOWNLOAD_ERROR,trace.finish(setOf(hero))[hero])
    }
    @Test fun independentSlotsDoNotInheritFailures() {
        val trace=ArtistArtworkRecoveryTrace();trace.record(listOf(thumb),ArtworkRecoveryIssue.REJECTED)
        trace.record(listOf(hero),ArtworkRecoveryIssue.PROVIDER_FAILURE)
        assertEquals(mapOf(thumb to ArtworkRecoveryIssue.REJECTED,hero to ArtworkRecoveryIssue.PROVIDER_FAILURE),trace.finish(setOf(thumb,hero)))
    }
    @Test fun pendingReadbackOverridesReportStatus() {
        assertEquals("ARTWORK_PROVIDER_RETRYABLE",artistArtworkRecoveryReason(report(ArtworkLoadStatus.PARTIAL,hero to ArtworkRecoveryIssue.PROVIDER_RETRYABLE),setOf(hero)))
        assertNull(artistArtworkRecoveryReason(report(ArtworkLoadStatus.PROVIDER_ERROR,hero to ArtworkRecoveryIssue.PROVIDER_RETRYABLE),emptySet()))
    }
    @Test fun fulfilledSlotDoesNotCreateRetryForOtherSlot() {
        assertEquals("ARTWORK_NO_MATCH",artistArtworkRecoveryReason(report(ArtworkLoadStatus.PARTIAL,thumb to ArtworkRecoveryIssue.DOWNLOAD_ERROR,hero to ArtworkRecoveryIssue.NO_MATCH),setOf(hero)))
    }
    @Test fun aggregateStatusCannotBorrowFailureFromDifferentSlot() {
        val reason=artistArtworkRecoveryReason(report(ArtworkLoadStatus.CACHE_ERROR,thumb to ArtworkRecoveryIssue.CACHE_ERROR),setOf(hero))
        assertEquals("ARTWORK_READBACK_UNVERIFIED",reason);assertFalse(artistRetryableDownloadReason(reason))
    }
    @Test fun insufficientQualityIsNotATransientFailure() {
        val trace=ArtistArtworkRecoveryTrace()
        trace.record(listOf(hero),ArtworkRecoveryIssue.INSUFFICIENT_QUALITY)
        trace.record(listOf(hero),ArtworkRecoveryIssue.NO_MATCH)
        val reason=artistArtworkRecoveryReason(report(ArtworkLoadStatus.PARTIAL,*trace.finish(setOf(hero)).toList().toTypedArray()),setOf(hero))
        assertEquals("ARTWORK_QUALITY_INSUFFICIENT",reason)
        assertFalse(artistRetryableDownloadReason(reason))
    }
    @Test fun noMatchAndRejectionAreNotRetryable() {
        for ((status,reason) in listOf(ArtworkLoadStatus.NO_IMAGE to "ARTWORK_NO_MATCH",ArtworkLoadStatus.REJECTED to "ARTWORK_REJECTED",ArtworkLoadStatus.PROVIDER_ERROR to "ARTWORK_PROVIDER_FAILURE")) {
            assertEquals(reason,artistArtworkRecoveryReason(report(status),setOf(hero)));assertFalse(artistRetryableDownloadReason(reason))
        }
    }
    @Test fun cacheReadFailureIsRetryableButNeverComplete() {
        val reason=artistArtworkRecoveryReason(report(ArtworkLoadStatus.CACHE_ERROR),setOf(hero))
        assertEquals("ARTWORK_CACHE_ERROR",reason);assertTrue(artistRetryableDownloadReason(reason))
    }
    @Test fun readyClaimWithoutReadbackIsUnverified() {
        val reason=artistArtworkRecoveryReason(report(ArtworkLoadStatus.READY),setOf(hero))
        assertEquals("ARTWORK_READBACK_UNVERIFIED",reason);assertFalse(artistRetryableDownloadReason(reason))
    }
    @Test fun onlyExplicitRecoverableCodesEligible() {
        for (reason in listOf("PROVIDER_OR_PERSISTENCE_ERROR","ARTWORK_PROVIDER_RETRYABLE","ARTWORK_DOWNLOAD_ERROR","ARTWORK_CACHE_ERROR")) assertTrue(artistRetryableDownloadReason(reason))
        for (reason in listOf(null,"WORK_NOT_AUTHORIZED","MISSING_OR_PROTECTED_FIELDS","ARTWORK_REJECTED","ARTWORK_PROVIDER_FAILURE","ARTWORK_NO_MATCH","ARTWORK_READBACK_UNVERIFIED")) assertFalse(artistRetryableDownloadReason(reason))
    }
    @Test fun traceOutputIsIndependentSnapshot() {
        val trace=ArtistArtworkRecoveryTrace();trace.record(listOf(hero),ArtworkRecoveryIssue.NO_MATCH)
        val previous=trace.finish(setOf(hero));trace.record(listOf(hero),ArtworkRecoveryIssue.CACHE_ERROR)
        assertEquals(ArtworkRecoveryIssue.NO_MATCH,previous[hero]);assertEquals(ArtworkRecoveryIssue.CACHE_ERROR,trace.finish(setOf(hero))[hero])
    }
}
