package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchIncrementalQueueTest {
    private val stamp = ArtistBatchStamp("root",1,2,3,"all")
    private val complete = ArtistBatchCoverage(true,true,true,true)
    private val plan = (ArtistBatchPlanner.prepare(stamp,(1..20).map { i ->
        val name = "A%02d".format(i)
        val destination = ArtistContextDestination("owner",setOf(ArtistContextOccurrence("a$i","t$i")))
        ArtistBatchCredit(name, ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,name),listOf(destination)))
    }) as ArtistBatchPlanning.Ready).plan
    private val audit = ArtistBatchState(ArtistBatchPhase.FINISHED,plan.tasks.mapIndexed { i,t ->
        val c = when(i) { 17 -> complete.copy(biography=false); 19 -> complete.copy(hero=false); else -> complete }
        ArtistBatchRow(t.key,if(c.complete) ArtistBatchRowStatus.COMPLETE else ArtistBatchRowStatus.PARTIAL,c)
    })
    @Test fun intelligentPrioritizesObservedMissingFieldsWithoutOmittingCompleteContexts() {
        val first=requireNotNull(artistDownloadPage(plan,audit,ArtistBatchState()))
        assertEquals(listOf(plan.tasks[17],plan.tasks[19]),first.plan.tasks.take(2))
        assertEquals(20,first.remaining);assertEquals(16,first.plan.tasks.size)
        val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,first.plan.tasks.map { ArtistBatchRow(it.key,ArtistBatchRowStatus.SKIPPED,complete) })
        val second=requireNotNull(artistDownloadPage(plan,audit,previous))
        assertEquals(4,second.remaining);assertEquals(plan.tasks.toSet(),(first.plan.tasks+second.plan.tasks).toSet())
    }
    @Test fun priorityRespectsRequestedComponent() {
        val profile=requireNotNull(artistDownloadPage(plan,audit,ArtistBatchState(),grants=ArtistBatchDownloadGrants(true,false)))
        val artwork=requireNotNull(artistDownloadPage(plan,audit,ArtistBatchState(),grants=ArtistBatchDownloadGrants(false,true)))
        assertEquals(plan.tasks[17],profile.plan.tasks.first());assertEquals(plan.tasks[19],artwork.plan.tasks.first())
        assertEquals(plan.tasks.first(),profile.plan.tasks[1]);assertEquals(plan.tasks.first(),artwork.plan.tasks[1])
    }
    @Test fun completeAndRepairMaintainCanonicalOrder() {
        for (mode in listOf(ArtistBatchMode.COMPLETE,ArtistBatchMode.REPAIR))
            assertEquals(plan.tasks.take(16),artistDownloadPage(plan,audit,ArtistBatchState(),mode=mode)?.plan?.tasks)
    }
    @Test fun noGrantNoPageAndRetryKeepsCanonicalOrder() {
        assertNull(artistDownloadPage(plan,audit,ArtistBatchState(),grants=ArtistBatchDownloadGrants(false,false)))
        val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(
            ArtistBatchRow(plan.tasks[17].key,ArtistBatchRowStatus.FAILED,reason="PROVIDER_OR_PERSISTENCE_ERROR"),
            ArtistBatchRow(plan.tasks[0].key,ArtistBatchRowStatus.FAILED,reason="PROVIDER_OR_PERSISTENCE_ERROR"),
        ))
        assertEquals(listOf(plan.tasks[0],plan.tasks[17]),artistDownloadPage(plan,audit,previous,true)?.plan?.tasks)
    }
    @Test fun controlPageUsesTheSameOptionsAsSession() {
        val options=ArtistDownloadOptions(profiles=false,artwork=true)
        val controls=artistDownloadControls(plan,audit,ArtistBatchState(),options,true,true,false,true,true)
        assertTrue(controls.canStart)
        assertEquals(artistDownloadPage(plan,audit,ArtistBatchState(),mode=options.mode,grants=options.grants()),controls.next)
        assertEquals(plan.tasks[19],controls.next?.plan?.tasks?.first())
    }
}
