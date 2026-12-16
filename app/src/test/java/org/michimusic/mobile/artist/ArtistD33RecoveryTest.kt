package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistD33RecoveryTest {
    private val stamp = ArtistBatchStamp("root", 1, 2, 3, "all")
    private val plan = (ArtistBatchPlanner.prepare(stamp, (1..20).map { i ->
        val credit = "Artist %02d".format(i)
        val destination = ArtistContextDestination("phone", setOf(ArtistContextOccurrence("a$i", "t$i")))
        ArtistBatchCredit(credit, ArtistDestinationPlan.Ready(ArtistContextSnapshot("root", 1, 2, 3, credit), listOf(destination)))
    }) as ArtistBatchPlanning.Ready).plan
    private val partial = ArtistBatchCoverage(true, false, false, true)
    private val audit = ArtistBatchState(ArtistBatchPhase.FINISHED, plan.tasks.map {
        ArtistBatchRow(it.key, ArtistBatchRowStatus.PARTIAL, partial, "MISSING_LOCAL_FIELDS")
    })
    private val failures = ArtistBatchState(ArtistBatchPhase.FINISHED, plan.tasks.map {
        ArtistBatchRow(it.key, ArtistBatchRowStatus.PARTIAL, partial, "PROFILE_PROVIDER_RETRYABLE")
    })
    private val key = plan.tasks.last().key
    private fun retry(previous: ArtistBatchState = failures,
        grants: ArtistBatchDownloadGrants = ArtistBatchDownloadGrants(true, true)) =
        artistDownloadPage(plan, audit, previous, true, grants = grants, onlyRetry = key)

    @Test fun selectedRetryBeyondFirstBlockContainsExactlyOneContext() {
        assertEquals(16, artistDownloadPage(plan, audit, failures, true)!!.plan.tasks.size)
        val p = retry()!!
        assertEquals(listOf(plan.tasks.last()), p.plan.tasks)
        assertEquals(listOf(failures.rows.last()), p.retryBasis)
        assertEquals(1, p.remaining)
        assertNull(artistDownloadPage(plan, audit, failures, false, onlyRetry = key))
    }
    @Test fun selectedRetryCannotExpandToOtherComponentOrOwner() {
        assertNull(retry(grants = ArtistBatchDownloadGrants(false, true)))
        assertNull(artistDownloadPage(plan, audit, failures, true, onlyRetry = key.copy(libraryId = "nas")))
        assertNull(retry(failures.copy(rows = failures.rows.dropLast(1) + failures.rows.last().copy(reason = "ARTWORK_NO_MATCH"))))
    }
    @Test fun consentCannotBeRetargetedToAnotherCauseEvenWithSameKey() {
        val p = retry()!!
        val consent = ArtistBatchDownloadConsent.explicit(p, ArtistBatchMode.INTELLIGENT, ArtistBatchDownloadGrants(true, true), true, 100L)!!
        val changed = failures.copy(rows = failures.rows.dropLast(1) + failures.rows.last().copy(reason = "ARTWORK_PROVIDER_RETRYABLE"))
        assertFalse(consent.consume(retry(changed)!!, 101L))
        assertTrue(consent.consume(p, 101L))
        assertFalse(consent.consume(p, 102L))
    }
    @Test fun mergeOfSelectedRetryPreservesAllSiblingRowsAndRequiresExactPriorResult() {
        val p = retry()!!
        val complete = ArtistBatchRow(key, ArtistBatchRowStatus.COMPLETE, ArtistBatchCoverage(true, true, true, true))
        val latest = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(complete))
        val merged = mergeArtistDownload(plan, failures, p, latest)!!
        assertEquals(failures.rows.dropLast(1), merged.rows.dropLast(1)); assertEquals(complete, merged.rows.last())
        val changed = failures.copy(rows = failures.rows.dropLast(1) + failures.rows.last().copy(coverage = partial.copy(thumb = true)))
        assertNull(mergeArtistDownload(plan, changed, p, latest))
        assertNull(mergeArtistDownload(plan, failures, p.copy(retryBasis = emptyList()), latest))
    }
    @Test fun opaqueOrInterruptedMutationRequiresFreshAuditEvenWithOtherPendingRows() {
        for (row in listOf(
            ArtistBatchRow(key, ArtistBatchRowStatus.FAILED, reason = "RECHECK_PERSISTED_STATE"),
            ArtistBatchRow(key, ArtistBatchRowStatus.NOT_EXECUTED, reason = "INTERRUPTED_RECHECK_PERSISTENCE"),
            ArtistBatchRow(key, ArtistBatchRowStatus.FAILED),
            ArtistBatchRow(key, ArtistBatchRowStatus.FAILED, reason = "UNRECOGNIZED"))) {
            val state = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(row))
            assertTrue(artistDownloadRequiresAudit(state))
            assertNull(retry(state)); assertNull(artistDownloadPage(plan, audit, state))
        }
    }
    @Test fun selectedControlsStillRequireNetworkCurrentSeriesAndRelease() {
        val options = ArtistDownloadOptions()
        fun controls(release: Boolean, current: Boolean, network: Boolean, series: ArtistDownloadOptions?) =
            artistDownloadControls(plan, audit, failures, options, current, true, false, release, network, series, key)
        assertTrue(controls(true, true, true, options).canStart)
        assertNull(controls(true, true, true, options).next)
        assertFalse(controls(false, true, true, options).canStart)
        assertFalse(controls(true, false, true, options).canStart)
        assertFalse(controls(true, true, false, options).canStart)
        assertFalse(controls(true, true, true, null).canStart)
    }
    private val researchAudit = ArtistBatchState(ArtistBatchPhase.FINISHED, plan.tasks.map {
        ArtistBatchRow(it.key, ArtistBatchRowStatus.REVIEW, reason = "IDENTITY_NOT_CONFIRMED")
    })
    private val researchFailures = ArtistBatchState(ArtistBatchPhase.FINISHED, plan.tasks.map {
        ArtistBatchRow(it.key, ArtistBatchRowStatus.FAILED, reason = "RESEARCH_PROVIDER_ERROR")
    })
    @Test fun selectedResearchRetryNeverReplacesSuccessfulFinding() {
        val p = artistResearchRetry(plan, researchAudit, researchFailures, key)!!
        assertEquals(listOf(plan.tasks.last()), p.plan.tasks)
        assertEquals(listOf(researchFailures.rows.last()), p.retryBasis)
        val checked = researchFailures.copy(rows = researchFailures.rows.dropLast(1) + researchFailures.rows.last().copy(
            status = ArtistBatchRowStatus.REVIEW, reason = "RESEARCH_NO_CANDIDATES", candidates = ArtistBatchCandidateFinding(emptyList())))
        assertNull(artistResearchRetry(plan, researchAudit, checked, key))
        assertNull(artistResearchRetry(plan, researchAudit, researchFailures, key.copy(libraryId = "nas")))
    }
    @Test fun researchConsentBindsRetryBasisAndRemainingNotJustPlan() {
        val p = artistResearchRetry(plan, researchAudit, researchFailures, key)!!
        val consent = ArtistBatchResearchConsent.explicit(p, true, 100L)!!
        assertFalse(consent.consume(p.copy(remaining = 2), 101L))
        assertFalse(consent.consume(p.copy(retryBasis = p.retryBasis.map { it.copy(reason = "RESEARCH_NETWORK_UNAVAILABLE") }), 101L))
        assertTrue(consent.consume(p, 101L)); assertFalse(consent.consume(p, 101L))
    }
}
