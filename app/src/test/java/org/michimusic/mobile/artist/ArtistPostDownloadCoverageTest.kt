package org.michimusic.mobile.artist

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtistPostDownloadCoverageTest {
    private val stamp = ArtistBatchStamp("root", 1, 2, 3, "all")
    private val complete = ArtistBatchCoverage(true, true, true, true)
    private fun plan(n: Int = 20): ArtistBatchPlan = (ArtistBatchPlanner.prepare(stamp, (1..n).map { i ->
        val credit = "Artist %03d".format(i)
        val destination = ArtistContextDestination("owner", setOf(ArtistContextOccurrence("a$i", "t$i")))
        ArtistBatchCredit(credit, ArtistDestinationPlan.Ready(ArtistContextSnapshot("root", 1, 2, 3, credit), listOf(destination)))
    }) as ArtistBatchPlanning.Ready).plan
    private val full = plan()
    private val page = ArtistBatchDownloadPage(full.copy(tasks = full.tasks.take(16)), 20)
    private val terminal = ArtistBatchState(ArtistBatchPhase.FINISHED, page.plan.tasks.map {
        ArtistBatchRow(it.key, ArtistBatchRowStatus.COMPLETE, complete)
    })
    private val ready = ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE, complete)
    private suspend fun read(p: ArtistBatchDownloadPage = page, state: ArtistBatchState = terminal,
        current: suspend () -> Boolean = { true }, revalidate: suspend (ArtistDestinationReceipt) -> Boolean = { true },
        timeout: Long = 30_000L, total: Long = 90_000L,
        local: suspend (ArtistDestinationReceipt, suspend () -> Unit) -> ArtistBatchOutcome = { _, guard -> guard(); ready }) =
        readArtistPostDownloadCoverage(full, p, state, current, revalidate, local, timeout, total)

    @Test fun onlyLastPageIsReadAndEachOwnerRevalidatedTwice() = runBlocking {
        val calls = mutableListOf<ArtistDestinationReceipt>(); var checks = 0
        val result = requireNotNull(read(revalidate = { checks++; true }) { receipt, guard -> guard(); calls += receipt; ready })
        assertEquals(page.plan.tasks.map { it.receipt }, calls); assertEquals(32, checks)
        assertEquals(16, result.totals.complete); assertFalse(result.requiresNewAudit)
    }
    @Test fun freshCoverageCanDisagreeWithSuccessfulDownload() = runBlocking {
        val before = terminal.copy()
        val result = requireNotNull(read { _, _ -> ArtistBatchOutcome(ArtistBatchRowStatus.PARTIAL, complete.copy(hero = false), "MISSING_LOCAL_FIELDS") })
        assertEquals(16, result.totals.partial); assertEquals(0, result.totals.covers)
        assertEquals(before, terminal); assertFalse(result.requiresNewAudit)
    }
    @Test fun failedDownloadCanHavePersistedCoverageWithoutRewritingHistory() = runBlocking {
        val failed = terminal.copy(rows = terminal.rows.map { it.copy(status = ArtistBatchRowStatus.FAILED, coverage = null) })
        assertEquals(16, read(state = failed)?.totals?.complete)
        assertTrue(failed.rows.all { it.status == ArtistBatchRowStatus.FAILED })
    }
    @Test fun noReadForInterruptedOrRunningSession() = runBlocking {
        for (phase in ArtistBatchPhase.values().filter { it != ArtistBatchPhase.FINISHED })
            assertNull(read(state = terminal.copy(phase = phase)) { _, _ -> error("must not read") })
    }
    @Test fun rejectReorderedOrForeignPage() = runBlocking {
        assertNull(read(state = terminal.copy(rows = terminal.rows.reversed())))
        assertNull(read(p = page.copy(plan = page.plan.copy(stamp = stamp.copy(selection = 4)))))
        assertNull(read(p = page.copy(plan = full)))
    }
    @Test fun rejectIncompleteFinishedState() = runBlocking {
        for (status in listOf(ArtistBatchRowStatus.QUEUED, ArtistBatchRowStatus.ACTIVE, ArtistBatchRowStatus.NOT_EXECUTED))
            assertNull(read(state = terminal.copy(rows = terminal.rows.map { it.copy(status = status) })))
        assertNull(read(state = terminal.copy(rows = terminal.rows.map { it.copy(coverage = null) })))
    }
    @Test fun unavailableDestinationCannotPublishCoverage() = runBlocking {
        var calls = 0
        val result = requireNotNull(read(revalidate = { it.credit != "Artist 001" }) { _, _ -> calls++; ready })
        assertEquals(15, calls); assertTrue(result.requiresNewAudit)
        assertEquals("POST_DOWNLOAD_DESTINATION_CHANGED", result.rows.first().reason)
        assertNull(result.rows.first().coverage)
    }
    @Test fun destinationChangedDuringReadDiscardsThatObservation() = runBlocking {
        var count = 0
        val result = requireNotNull(read(revalidate = { ++count != 2 }))
        assertEquals(1, result.totals.failed); assertEquals(15, result.totals.complete)
        assertTrue(result.requiresNewAudit)
    }
    @Test fun contextChangeAbortsEntireObservation() = runBlocking {
        var live = true; var reads = 0
        assertNull(read(current = { live }) { _, guard -> guard(); reads++; live = false; ready })
        assertEquals(1, reads)
    }
    @Test fun rejectedContextDoesNoIo() = runBlocking {
        assertNull(read(current = { false }, revalidate = { error("must not validate") }) { _, _ -> error("must not read") })
    }
    @Test fun readExceptionDoesNotHideOtherRows() = runBlocking {
        val result = requireNotNull(read { receipt, _ -> if (receipt.credit == "Artist 001") error("private path") else ready })
        assertEquals("LOCAL_READ_ERROR", result.rows.first().reason); assertEquals(15, result.totals.complete)
    }
    @Test fun reviewNeverCountsAsVerifiedCoverage() = runBlocking {
        val result = requireNotNull(read { _, _ -> ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = "AMBIGUOUS_ASSOCIATION") })
        assertEquals(16, result.totals.review); assertEquals(0, result.totals.identities); assertTrue(result.requiresNewAudit)
    }
    @Test fun invalidWorkerOutcomeCannotBecomeCoverage() = runBlocking {
        val result = requireNotNull(read { _, _ -> ArtistBatchOutcome(ArtistBatchRowStatus.SKIPPED, complete, "CACHED") })
        assertEquals(16, result.totals.failed); assertTrue(result.rows.all { it.coverage == null })
    }
    @Test fun timeoutMarksOnlyAffectedContextUnknown() = runBlocking {
        val result = requireNotNull(read(timeout = 30, total = 3000) { receipt, _ ->
            if (receipt.credit == "Artist 001") delay(1000); ready
        })
        assertEquals("POST_DOWNLOAD_READ_TIMEOUT", result.rows.first().reason); assertEquals(15, result.totals.complete)
    }
    @Test fun totalTimeoutDoesNotPublishPartialSnapshot() = runBlocking {
        assertNull(read(timeout = 1000, total = 30) { _, _ -> delay(1000); ready })
    }
    @Test fun parentCancellationPropagates() = runBlocking {
        val entered = CompletableDeferred<Unit>(); var published = false
        val job = launch { read { _, _ -> entered.complete(Unit); delay(10000); ready }; published = true }
        entered.await(); job.cancelAndJoin(); assertFalse(published)
    }
    @Test fun freshObservationCannotChangeAdmissionAuditOrSeries() = runBlocking {
        val audit = ArtistBatchState(ArtistBatchPhase.FINISHED, full.tasks.map { ArtistBatchRow(it.key, ArtistBatchRowStatus.COMPLETE, complete) })
        val options = ArtistDownloadOptions()
        val result = requireNotNull(read { _, _ -> ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = "MIXED_ALBUM_BINDINGS") })
        assertNull(artistDownloadControls(full, audit, terminal, options, true, true, result.requiresNewAudit, true, true, options).next)
        assertEquals(20, audit.rows.size); assertEquals(16, terminal.rows.size)
        assertTrue(ArtistBatchDownloadRelease.certified)
        assertNull(artistDownloadControls(full, audit, terminal, options, true, true, result.requiresNewAudit, false, true, options).next)
    }
    @Test fun accumulatedBlocksRetainIndependentObservationsAndInvalidateRetry() = runBlocking {
        val first = requireNotNull(read())
        val secondPage = ArtistBatchDownloadPage(full.copy(tasks=full.tasks.drop(16)), 4)
        val secondState = terminal.copy(rows=secondPage.plan.tasks.map { ArtistBatchRow(it.key, ArtistBatchRowStatus.COMPLETE, complete) })
        val second = requireNotNull(read(secondPage, secondState))
        val merged = requireNotNull(mergeArtistPostDownloadObservations(full, first, secondPage, second))
        assertEquals(20, merged.totals.complete)
        assertEquals(full.tasks.map { it.key }, merged.rows.map { it.key })
        val invalidated = requireNotNull(mergeArtistPostDownloadObservations(full, merged, page, null))
        assertEquals(4, invalidated.totals.complete)
        assertEquals(second.rows, invalidated.rows)
    }
    @Test fun malformedCoverageCannotBeAggregated() = runBlocking {
        val first = requireNotNull(read())
        assertNull(mergeArtistPostDownloadObservations(full, null, page, first.copy(rows=first.rows.reversed())))
        assertFalse(artistObservedCoverageValid(ArtistBatchRowStatus.PARTIAL, complete))
        assertFalse(artistObservedCoverageValid(ArtistBatchRowStatus.COMPLETE, complete.copy(hero=false)))
        assertFalse(artistObservedCoverageValid(ArtistBatchRowStatus.FAILED, complete))
    }

}
