package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchCatalogueObservationTest {
    private val stamp = ArtistBatchStamp("root-private", 1, 2, 3, "all")
    private fun credit(name: String, s: ArtistBatchStamp = stamp,
        rows: Map<String, Set<ArtistContextOccurrence>> = mapOf("phone-private" to setOf(ArtistContextOccurrence("album-$name", "track-$name")))) =
        ArtistBatchCredit(name, ArtistDestinationPlan.Ready(ArtistContextSnapshot(s.root,s.epoch,s.revision,s.selection,name),
            rows.map { (id, members) -> ArtistContextDestination(id, members) }))
    private fun planning(vararg credits: ArtistBatchCredit, s: ArtistBatchStamp = stamp) =
        ArtistBatchPlanner.prepare(s, credits.toList(), paged = true)
    private fun snapshot(p: ArtistBatchPlanning, time: Long = 1) = requireNotNull(ArtistCatalogueObservationPolicy.capture(p, time))
    private fun changes(a: ArtistBatchPlanning, b: ArtistBatchPlanning) = ArtistCatalogueObservationPolicy.compare(snapshot(a), snapshot(b,2))
    private fun plan(vararg names: String) = (planning(*names.map { credit(it) }.toTypedArray()) as ArtistBatchPlanning.Ready).plan
    private val full = ArtistBatchCoverage(true,true,true,true)
    private fun audit(p: ArtistBatchPlan, vararg coverage: ArtistBatchCoverage?) = ArtistBatchState(ArtistBatchPhase.FINISHED,
        p.tasks.zip(coverage.toList()).map { (task,c) -> ArtistBatchRow(task.key, when { c == null -> ArtistBatchRowStatus.REVIEW; c.complete -> ArtistBatchRowStatus.COMPLETE; else -> ArtistBatchRowStatus.PARTIAL },c) })
    private fun history(p: ArtistBatchPlan, a: ArtistBatchState) = requireNotNull(ArtistBatchHistoryPolicy.capture(p,a,ArtistBatchState(),1))
    @Test fun firstObservationIsNotAnEmptyPriorCatalogue() {
        assertNull(ArtistCatalogueObservationPolicy.capture(ArtistBatchPlanning.NotReady,1))
        assertNull(ArtistCatalogueObservationPolicy.capture(ArtistBatchPlanning.Limit(8193),1))
        assertNull(ArtistCatalogueObservationPolicy.capture(planning(credit("A")),0))
    }
    @Test fun countsNewChangedRemovedAndUnchangedAtEqualCardinality() {
        val a = planning(credit("A"),credit("B"),credit("C"))
        val b = planning(credit("A"),credit("B",rows=mapOf("phone-private" to setOf(ArtistContextOccurrence("album-B","replacement")))),credit("D"))
        assertEquals(ArtistCatalogueChanges(1,1,1,0,1),changes(a,b))
    }
    @Test fun rootScopeOrEpochChangeIsNotComparable() {
        for (next in listOf(stamp.copy(root="other"),stamp.copy(epoch=2),stamp.copy(scope="one:phone-private")))
            assertNull(changes(planning(credit("A")), planning(credit("A",next),s=next)))
    }
    @Test fun transientCountersDoNotInvalidateObservationalComparison() {
        val next=stamp.copy(revision=99,selection=0)
        assertEquals(ArtistCatalogueChanges(0,0,1,0,0),changes(planning(credit("A")),planning(credit("A",next),s=next)))
    }
    @Test fun blockedRowsNeverBecomeUnchangedProof() {
        val blocked=ArtistBatchCredit("A",ArtistDestinationPlan.Blocked(ArtistDestinationBlock.NO_MEMBERSHIP))
        assertEquals(ArtistCatalogueChanges(0,0,0,1,0),changes(planning(blocked),planning(blocked)))
    }
    @Test fun siblingOwnerChangeIsRelevantToAllSiblingContexts() {
        val local = setOf(ArtistContextOccurrence("local-a1", "local-t1"))
        val nasBefore = setOf(ArtistContextOccurrence("nas-a1", "nas-t1"))
        val nasAfter = setOf(ArtistContextOccurrence("nas-a2", "nas-t2"))
        assertEquals(ArtistCatalogueChanges(0, 2, 0, 0, 0), changes(
            planning(credit("A", rows = mapOf("local" to local, "nas" to nasBefore))),
            planning(credit("A", rows = mapOf("nas" to nasAfter, "local" to local))),
        ))
    }
    @Test fun newSiblingOwnerIsNewContextAndChangesOldContext() {
        val one=setOf(ArtistContextOccurrence("a","t"))
        assertEquals(ArtistCatalogueChanges(1,1,0,0,0),changes(planning(credit("A",rows=mapOf("local" to one))),planning(credit("A",rows=mapOf("local" to one,"nas" to one)))))
    }
    @Test fun reorderedInputAndRowsAreStable() {
        val rows=linkedSetOf(ArtistContextOccurrence("a","x"),ArtistContextOccurrence("a","y"))
        assertEquals(ArtistCatalogueChanges(0,0,2,0,0),changes(planning(credit("B"),credit("A",rows=mapOf("x" to rows))),planning(credit("A",rows=mapOf("x" to rows.reversed().toSet())),credit("B"))))
    }
    @Test fun changesAcrossPageBoundariesAreNotFalseRemovals() {
        val credits=(1..1024).map { credit("A%04d".format(it)) }
        val a=planning(*credits.toTypedArray());val b=planning(*(listOf(credit("A0000"))+credits).toTypedArray())
        assertEquals(ArtistCatalogueChanges(1,0,1024,0,0),changes(a,b))
    }
    @Test fun truncatedSiblingPlanRejected() {
        val p=(planning(credit("A",rows=mapOf(
            "x" to setOf(ArtistContextOccurrence("album-x","track-x")),
            "y" to setOf(ArtistContextOccurrence("album-y","track-y")),
        ))) as ArtistBatchPlanning.Ready).plan
        assertNull(ArtistCatalogueObservationPolicy.capture(ArtistBatchPlanning.Ready(p.copy(tasks=p.tasks.take(1))),1))
    }
    @Test fun duplicatePagesAndIncorrectCountRejected() {
        val p=plan("A")
        assertNull(ArtistCatalogueObservationPolicy.capture(ArtistBatchPlanning.Paged(listOf(p,p),2),1))
        assertNull(ArtistCatalogueObservationPolicy.capture(ArtistBatchPlanning.Paged(listOf(p,p),3),1))
    }
    @Test fun codecRoundTripsWithoutRawCreditOwnerRootOrTrack() {
        val p=snapshot(planning(credit("private-credit")));val bytes=ArtistCatalogueObservationPolicy.encode(p)
        assertEquals(p,ArtistCatalogueObservationPolicy.decode(bytes))
        for (value in listOf("private-credit","phone-private","root-private","album-private-credit","track-private-credit")) assertFalse(bytes.contains(value))
    }
    @Test fun emptyCatalogueIsAValidObservationButNotACompletedAudit() {
        val a=planning(credit("A"));val empty=planning()
        assertEquals(ArtistCatalogueChanges(0,0,0,0,1),changes(a,empty))
        assertEquals(snapshot(empty),ArtistCatalogueObservationPolicy.decode(ArtistCatalogueObservationPolicy.encode(snapshot(empty))))
    }
    @Test fun corruptOrOversizeCodecRejected() {
        val bytes=ArtistCatalogueObservationPolicy.encode(snapshot(planning(credit("A"))))
        assertNull(ArtistCatalogueObservationPolicy.decode(bytes.dropLast(1)))
        assertNull(ArtistCatalogueObservationPolicy.decode("x".repeat(ArtistCatalogueObservationPolicy.MAX_BYTES+1)))
        assertNull(ArtistCatalogueObservationPolicy.decode(bytes.replace("CATALOGUE_1","CATALOGUE_2")))
    }
    @Test fun maximumCatalogueFitsBoundedCodec() {
        val credits=(1..8192).map { credit("A$it") };val p=snapshot(planning(*credits.toTypedArray()))
        val encoded=ArtistCatalogueObservationPolicy.encode(p)
        assertTrue(encoded.length <= ArtistCatalogueObservationPolicy.MAX_BYTES)
        assertEquals(8192,p.membership.size);assertEquals(p,ArtistCatalogueObservationPolicy.decode(encoded))
    }
    @Test fun coverageChangesDistinguishGainLossMixedAndUnknown() {
        val p=plan("A","B","C","D","E");val old=audit(p,full.copy(thumb=false),full,full.copy(hero=false),full,null)
        val new=audit(p,full,full.copy(biography=false),full.copy(thumb=false),full,full)
        assertEquals(ArtistAuditChanges(1,1,1,1,1),compareArtistAuditHistory(p,history(p,old),new))
    }
    @Test fun coverageComparisonRejectsDifferentShapeAndInterruptedAudits() {
        val p=plan("A");val q=plan("B");val old=history(p,audit(p,full))
        assertNull(compareArtistAuditHistory(q,old,audit(q,full)))
        assertNull(compareArtistAuditHistory(p,old,audit(p,full).copy(phase=ArtistBatchPhase.CANCELLED)))
        assertNull(compareArtistAuditHistory(p,old.copy(phase=ArtistBatchPhase.CANCELLED),audit(p,full)))
    }
    @Test fun pendingFieldsCountContextsWithoutDoubleCounting() {
        val p=plan("A","B","C","D");val state=audit(p,full,full.copy(thumb=false,hero=false),full.copy(biography=false),null)
        assertEquals(ArtistAuditPending(1,1,1,2,1,1),artistAuditPending(p,state))
    }
    @Test fun pendingNeverTreatsReviewAsMissingProviderField() {
        val p=plan("A");val state=audit(p,null)
        assertEquals(ArtistAuditPending(0,0,0,0,0,1),artistAuditPending(p,state))
        assertNull(artistAuditPending(p,state.copy(phase=ArtistBatchPhase.RUNNING)))
        assertNull(artistAuditPending(p,state.copy(rows=emptyList())))
    }
}
