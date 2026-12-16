package org.michimusic.mobile.artist

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistForegroundBatchTest {
    private val stamp = ArtistBatchStamp("root", 3, 5, 7, "all")
    private val coverage = ArtistBatchCoverage(true, true, true, true)
    private fun ready(credit: String, vararg libraries: String): ArtistBatchCredit {
        val snapshot = ArtistContextSnapshot(stamp.root, stamp.epoch, stamp.revision, stamp.selection, credit)
        return ArtistBatchCredit(credit, ArtistDestinationPlan.Ready(snapshot, libraries.map {
            ArtistContextDestination(it, setOf(ArtistContextOccurrence("album-$credit", "track-$credit")))
        }))
    }
    private fun plan(vararg credits: ArtistBatchCredit) = (ArtistBatchPlanner.prepare(stamp, credits.toList()) as ArtistBatchPlanning.Ready).plan
    private fun consent(p: ArtistBatchPlan, now: Long = 100L) = requireNotNull(ArtistBatchConsent.explicit(p, ArtistBatchMode.INTELLIGENT, true, now))
    private val complete = ArtistBatchWorker { _, _, guard -> guard(); ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE, coverage) }

    @Test fun splitsOwnersAndRetainsUnresolvedCredit() {
        val p = plan(ready("A", "phone", "nas"), ArtistBatchCredit("B", ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_ALBUM)))
        assertEquals(listOf(ArtistBatchKey("A", "nas"), ArtistBatchKey("A", "phone"), ArtistBatchKey("B", null)), p.tasks.map { it.key })
        assertEquals(ArtistDestinationBlock.PARTIAL_ALBUM, p.tasks.last().reviewReason)
    }
    @Test fun rejectsSentinelAndStaleOrFailedCatalogue() {
        assertEquals(ArtistBatchPlanning.NotReady, ArtistBatchPlanner.prepare(stamp, listOf(ready("A", "SCOPE_ALL"))))
        assertEquals(ArtistBatchPlanning.NotReady, ArtistBatchPlanner.prepare(stamp.copy(selection = 8), listOf(ready("A", "phone"))))
        assertEquals(ArtistBatchPlanning.NotReady, ArtistBatchPlanner.prepare(stamp, listOf(ArtistBatchCredit("A", ArtistDestinationPlan.Blocked(ArtistDestinationBlock.READ_FAILED)))))
    }
    @Test fun noSilentTruncationOrDuplicateCredits() {
        assertEquals(ArtistBatchPlanning.Limit(513), ArtistBatchPlanner.prepare(stamp, (1..513).map { ready("A$it", "phone") }))
        assertEquals(ArtistBatchPlanning.NotReady, ArtistBatchPlanner.prepare(stamp, listOf(ready("A", "phone"), ready("A", "nas"))))
    }
    @Test fun consentIsExplicitAndSingleUse() = runBlocking {
        val p = plan(ready("A", "phone")); val batch = ArtistForegroundBatch { 100L }
        assertNull(ArtistBatchConsent.explicit(p, ArtistBatchMode.INTELLIGENT, false, 100))
        val c = consent(p)
        assertEquals(ArtistBatchAdmission.STARTED, batch.run(p,c,{true},{stamp},{true},complete))
        assertEquals(ArtistBatchAdmission.REJECTED, batch.run(p,c,{true},{stamp},{true},complete))
    }
    @Test fun consentCannotBeReusedWithDifferentPlanOrAfterExpiry() = runBlocking {
        val p = plan(ready("A", "phone")); val q = plan(ready("B", "phone")); val c = consent(p)
        val batch = ArtistForegroundBatch { 60_100L }
        assertEquals(ArtistBatchAdmission.REJECTED, batch.run(q,c,{true},{stamp},{true},complete))
        assertEquals(ArtistBatchAdmission.REJECTED, batch.run(p,c,{true},{stamp},{true},complete))
        assertEquals(ArtistBatchPhase.IDLE,batch.state.value.phase)
    }
    @Test fun consentFreezesTheTaskUniverse() = runBlocking {
        val original = plan(ready("A", "phone"))
        val mutableTasks = original.tasks.toMutableList()
        val supplied = original.copy(tasks = mutableTasks)
        val c = consent(supplied)
        mutableTasks += plan(ready("B", "phone")).tasks.single()
        val batch = ArtistForegroundBatch { 100L }
        assertEquals(ArtistBatchAdmission.REJECTED, batch.run(supplied, c, {true}, {stamp}, {true}, complete))
        assertEquals(ArtistBatchPhase.IDLE, batch.state.value.phase)
    }
    @Test fun noAdmissionInBackgroundOrWrongGeneration() = runBlocking {
        val p = plan(ready("A", "phone")); val batch = ArtistForegroundBatch { 100L }
        assertEquals(ArtistBatchAdmission.REJECTED,batch.run(p,consent(p),{false},{stamp},{true},complete))
        assertEquals(ArtistBatchAdmission.REJECTED,batch.run(p,consent(p),{true},{stamp.copy(selection=9)},{true},complete))
    }
    @Test fun actualProgressIncludesReviewButNeverCallsWorkerForIt() = runBlocking {
        val p = plan(ready("A", "phone"),ArtistBatchCredit("B",ArtistDestinationPlan.Blocked(ArtistDestinationBlock.NO_MEMBERSHIP)),ready("C","nas"))
        val batch = ArtistForegroundBatch { 100L }; var calls = 0
        val worker = ArtistBatchWorker { _,_,guard -> guard(); calls++; ArtistBatchOutcome(ArtistBatchRowStatus.PARTIAL, ArtistBatchCoverage(true,true,false,false),"NO_IMAGE") }
        batch.run(p,consent(p),{true},{stamp},{true},worker)
        assertEquals(2,calls); assertEquals(3,batch.state.value.processed); assertEquals(ArtistBatchPhase.FINISHED,batch.state.value.phase)
        assertEquals(listOf(ArtistBatchRowStatus.PARTIAL,ArtistBatchRowStatus.REVIEW,ArtistBatchRowStatus.PARTIAL),batch.state.value.rows.map{it.status})
    }
    @Test fun failedArtistDoesNotStopRemainingTasks() = runBlocking {
        val p = plan(ready("A","phone"),ready("B","phone")); val batch = ArtistForegroundBatch { 100L }
        batch.run(p,consent(p),{true},{stamp},{true},ArtistBatchWorker { receipt,_,_ ->
            if(receipt.credit=="A") error("provider 429") else ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,coverage)
        })
        assertEquals(listOf(ArtistBatchRowStatus.FAILED,ArtistBatchRowStatus.COMPLETE),batch.state.value.rows.map{it.status})
        assertEquals(2,batch.state.value.processed)
    }
    @Test fun revokedDestinationStopsBeforeNextProvider() = runBlocking {
        val p = plan(ready("A","phone"),ready("B","nas")); val batch = ArtistForegroundBatch { 100L }; var calls=0
        batch.run(p,consent(p),{true},{stamp},{it.credit=="A"},ArtistBatchWorker { _,_,guard -> guard(); calls++; ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,coverage) })
        assertEquals(1,calls); assertEquals(ArtistBatchPhase.CONTEXT_CHANGED,batch.state.value.phase); assertEquals(1,batch.state.value.processed)
        assertEquals(ArtistBatchRowStatus.NOT_EXECUTED,batch.state.value.rows.last().status)
    }
    @Test fun abaChangeDuringOperationDiscardsUnverifiedResult() = runBlocking {
        val p = plan(ready("A","phone"),ready("B","nas")); val batch = ArtistForegroundBatch { 100L }; var live=stamp
        batch.run(p,consent(p),{true},{live},{true},ArtistBatchWorker { _,_,guard -> guard(); live=stamp.copy(selection=stamp.selection+2); ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,coverage) })
        assertEquals(ArtistBatchPhase.CONTEXT_CHANGED,batch.state.value.phase); assertEquals(0,batch.state.value.processed)
        assertEquals("INTERRUPTED_RECHECK_PERSISTENCE",batch.state.value.rows.first().reason)
    }
    @Test fun backgroundDuringOperationPreventsFurtherAdmissions() = runBlocking {
        val p = plan(ready("A","phone"),ready("B","nas")); val batch = ArtistForegroundBatch { 100L }; var fg=true; var calls=0
        batch.run(p,consent(p),{fg},{stamp},{true},ArtistBatchWorker { _,_,guard -> guard(); calls++; fg=false; guard(); ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,coverage) })
        assertEquals(1,calls); assertEquals(ArtistBatchPhase.CONTEXT_CHANGED,batch.state.value.phase)
    }
    @Test fun cancellationReconcilesPendingAndReleasesSession() = runBlocking {
        val p = plan(ready("A","phone"),ready("B","phone")); val batch = ArtistForegroundBatch { 100L }; val entered=CompletableDeferred<Unit>(); val wait=CompletableDeferred<Unit>()
        val job=launch { batch.run(p,consent(p),{true},{stamp},{true},ArtistBatchWorker{ _,_,guard -> guard(); entered.complete(Unit); wait.await(); ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,coverage) }) }
        entered.await(); job.cancelAndJoin()
        assertEquals(ArtistBatchPhase.CANCELLED,batch.state.value.phase); assertEquals(0,batch.state.value.processed)
        assertTrue(batch.state.value.rows.all{it.status==ArtistBatchRowStatus.NOT_EXECUTED})
        assertEquals(ArtistBatchAdmission.STARTED,batch.run(p,consent(p),{true},{stamp},{true},complete))
    }
    @Test fun simultaneousSessionCannotDispatchSecondWorker() = runBlocking {
        val p = plan(ready("A","phone")); val batch = ArtistForegroundBatch { 100L }; val entered=CompletableDeferred<Unit>(); val wait=CompletableDeferred<Unit>()
        val one=async { batch.run(p,consent(p),{true},{stamp},{true},ArtistBatchWorker{ _,_,_ -> entered.complete(Unit); wait.await(); ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,coverage) }) }
        entered.await(); assertEquals(ArtistBatchAdmission.BUSY,batch.run(p,consent(p),{true},{stamp},{true},complete)); wait.complete(Unit); assertEquals(ArtistBatchAdmission.STARTED,one.await())
    }
    @Test fun sessionDeadlineAndFalseComplete() = runBlocking {
        val p = plan(ready("A","phone")); var now=100L; val batch=ArtistForegroundBatch{now}
        batch.run(p,consent(p),{true},{stamp},{true},ArtistBatchWorker{ _,_,guard -> guard(); now=1_800_100L; guard(); ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,coverage) })
        assertEquals(ArtistBatchPhase.CONTEXT_CHANGED,batch.state.value.phase)
        assertTrue(runCatching{ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,ArtistBatchCoverage(true,true,false,true))}.isFailure)
    }
    @Test fun smartModeDoesNotRefreshHealthyProfileWhenOnlyPhotoMissing() {
        assertEquals(ArtistBatchWorkPolicy(false,true),artistBatchWorkPolicy(ArtistBatchMode.INTELLIGENT,true,false,true,true))
        assertEquals(ArtistBatchWorkPolicy(true,false),artistBatchWorkPolicy(ArtistBatchMode.COMPLETE,true,true,true,false))
        assertEquals(ArtistBatchWorkPolicy(false,false),artistBatchWorkPolicy(ArtistBatchMode.REPAIR,true,true,true,false))
        assertEquals(ArtistBatchWorkPolicy(true,false),artistBatchWorkPolicy(ArtistBatchMode.REPAIR,false,false,false,false))
    }
}
