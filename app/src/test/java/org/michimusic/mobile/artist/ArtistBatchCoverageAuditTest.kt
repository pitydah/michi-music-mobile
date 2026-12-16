package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchCoverageAuditTest {
    private val stamp = ArtistBatchStamp("root", 1, 2, 3, "all")
    private fun task(credit: String): ArtistBatchTask {
        val d = ArtistContextDestination("phone", setOf(ArtistContextOccurrence("album-$credit", "track-$credit")))
        val p = ArtistDestinationPlan.Ready(ArtistContextSnapshot("root", 1, 2, 3, credit), listOf(d))
        return ArtistBatchTask(ArtistBatchKey(credit, "phone"), ArtistDestinationReceipt(p, d, credit))
    }
    private val plan = ArtistBatchPlan(stamp, listOf(task("A"), task("B"), task("C")))
    private fun state(phase: ArtistBatchPhase = ArtistBatchPhase.CANCELLED) = ArtistBatchState(phase, listOf(
        ArtistBatchRow(plan.tasks[0].key, ArtistBatchRowStatus.COMPLETE, ArtistBatchCoverage(true,true,true,true)),
        ArtistBatchRow(plan.tasks[1].key, ArtistBatchRowStatus.FAILED),
        ArtistBatchRow(plan.tasks[2].key, ArtistBatchRowStatus.NOT_EXECUTED)))
    @Test fun noFalseCompletionAfterCancellation() { val t = state().auditTotals(); assertEquals(3,t.total); assertEquals(2,t.processed); assertEquals(1,t.notExecuted); assertEquals(1,t.complete) }
    @Test fun coverageUsesSeparateFieldsAndIntersection() {
        val s = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(
            ArtistBatchRow(plan.tasks[0].key, ArtistBatchRowStatus.PARTIAL, ArtistBatchCoverage(true,true,true,false)),
            ArtistBatchRow(plan.tasks[1].key, ArtistBatchRowStatus.PARTIAL, ArtistBatchCoverage(true,false,false,true))))
        val t = s.auditTotals(); assertEquals(2,t.identities); assertEquals(1,t.biographies); assertEquals(1,t.portraits); assertEquals(1,t.covers); assertEquals(0,t.bothPhotos)
    }
    @Test fun retryOnlyFailedAndNotExecuted() { assertEquals(plan.tasks.drop(1), artistAuditRetryPlan(plan,plan,state())!!.tasks) }
    @Test fun changedEpochDisallowsRetry() { assertNull(artistAuditRetryPlan(plan,plan.copy(stamp=stamp.copy(selection=4)),state())) }
    @Test fun changedTaskDisallowsRetry() { assertNull(artistAuditRetryPlan(plan,plan.copy(tasks=plan.tasks.reversed()),state())) }
    @Test fun runningAndRevokedCannotRetry() { assertNull(artistAuditRetryPlan(plan,plan,state(ArtistBatchPhase.RUNNING))); assertNull(artistAuditRetryPlan(plan,plan,state(ArtistBatchPhase.CONTEXT_CHANGED))) }
    @Test fun mismatchedRowUniverseCannotRetry() { assertNull(artistAuditRetryPlan(plan,plan,state().copy(rows=state().rows.drop(1)))) }
    @Test fun mergeKeepsOriginalOrderAndValidResults() {
        val before = state(); val sub = artistAuditRetryPlan(plan,plan,before)!!
        val retry = ArtistBatchState(ArtistBatchPhase.FINISHED,sub.tasks.map { ArtistBatchRow(it.key,ArtistBatchRowStatus.COMPLETE,ArtistBatchCoverage(true,true,true,true)) })
        val merged = mergeArtistAuditRetry(before,sub,retry)!!; assertEquals(before.rows[0],merged.rows[0]); assertEquals(3,merged.auditTotals().complete); assertEquals(3,merged.total)
    }
    @Test fun mergeRejectsForeignRows() { val sub = artistAuditRetryPlan(plan,plan,state())!!; assertNull(mergeArtistAuditRetry(state(),sub,state())) }
    @Test fun mergeRejectsOverwritingSuccess() { assertNull(mergeArtistAuditRetry(state(),plan,state())) }
    @Test fun allSuccessfulRowsHaveNoRetry() { assertNull(artistAuditRetryPlan(plan,plan,state().copy(rows=plan.tasks.map { ArtistBatchRow(it.key,ArtistBatchRowStatus.COMPLETE,ArtistBatchCoverage(true,true,true,true)) }))) }
    @Test fun filtersDoNotChangeDenominator() {
        val source = state()
        assertEquals(listOf(plan.tasks[1].key), artistAuditVisibleRows(source,ArtistAuditFilter.ERROR,"",emptyMap()).map { it.key })
        assertEquals(3,source.auditTotals().total)
    }
    @Test fun pendingIncludesUnexecuted() { assertEquals(listOf(plan.tasks[2].key),artistAuditVisibleRows(state(),ArtistAuditFilter.PENDING,"",emptyMap()).map { it.key }) }
    @Test fun searchUsesLiteralCreditAndLocalLibraryLabel() {
        assertEquals(listOf(plan.tasks[0].key),artistAuditVisibleRows(state(),ArtistAuditFilter.ALL," a ",emptyMap()).map { it.key })
        assertEquals(3,artistAuditVisibleRows(state(),ArtistAuditFilter.ALL,"TELÉFONO",mapOf("phone" to "Teléfono")).size)
    }
    @Test fun unknownFailureNeverLeaksRawException() { assertEquals("Requiere una nueva comprobación local.",artistAuditReason("private path secret")); assertNull(artistAuditReason(null)) }
}
