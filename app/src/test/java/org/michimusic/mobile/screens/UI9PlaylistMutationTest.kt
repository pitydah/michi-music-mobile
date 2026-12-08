package org.michimusic.mobile.screens

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class UI9PlaylistMutationTest {
    /** Deterministically hold IO dispatch before executing the first task. */
    private class ManualDispatcher : CoroutineDispatcher() {
        private val tasks = java.util.ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.addLast(block) }
        fun drain() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
    }
    @Test fun reserveBeforeIoAndRejectDuplicate() {
        val io = ManualDispatcher()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val busy = MutableStateFlow(false)
        var calls = 0
        var result = 0
        assertTrue(ui9LaunchPlaylistMutation(scope,busy,io,publish={ v: Int ->
            assertFalse(busy.value); result=v
        }) { ++calls })
        assertTrue(busy.value)
        assertFalse(ui9LaunchPlaylistMutation(scope,busy,io) { ++calls })
        assertEquals(0,calls)
        io.drain()
        assertEquals(1,calls); assertEquals(1,result); assertFalse(busy.value)
        assertTrue(ui9LaunchPlaylistMutation(scope,busy,io) { ++calls })
        io.drain(); assertEquals(2,calls); scope.cancel()
    }
    @Test fun independentSlotsDoNotBlockEachOther() {
        val io=ManualDispatcher(); val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val first=MutableStateFlow(false); val second=MutableStateFlow(false)
        var count=0
        assertTrue(ui9LaunchPlaylistMutation(scope,first,io){++count})
        assertTrue(ui9LaunchPlaylistMutation(scope,second,io){++count})
        assertTrue(first.value); assertTrue(second.value)
        io.drain(); assertEquals(2,count); assertFalse(first.value); assertFalse(second.value); scope.cancel()
    }
    @Test fun cancelledBeforeIoReleasesAndDoesNotPublish() {
        val io=ManualDispatcher(); val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val busy=MutableStateFlow(false); var ran=false; var published=false
        assertTrue(ui9LaunchPlaylistMutation(scope,busy,io,publish={ _: Unit -> published=true }){ran=true})
        scope.cancel(); io.drain()
        assertFalse(busy.value); assertFalse(ran); assertFalse(published)
    }
    @Test fun cancelledScopeDoesNotKeepSlotOrRunWork() {
        val io=ManualDispatcher(); val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        scope.cancel()
        val busy=MutableStateFlow(false); var ran=false
        ui9LaunchPlaylistMutation(scope,busy,io){ran=true}
        io.drain(); assertFalse(busy.value); assertFalse(ran)
    }
    @Test fun errorDoesNotPoisonSlotOrPublishSuccess() {
        val io=ManualDispatcher(); var error: Throwable?=null
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined+CoroutineExceptionHandler { _,t -> error=t })
        val busy=MutableStateFlow(false); var published=false
        ui9LaunchPlaylistMutation(scope,busy,io,publish={ _: Unit -> published=true }){throw IllegalStateException("test")}
        io.drain(); assertFalse(busy.value); assertFalse(published); assertTrue(error is IllegalStateException)
        assertTrue(ui9LaunchPlaylistMutation(scope,busy,io){Unit})
        io.drain(); assertFalse(busy.value); scope.cancel()
    }
    @Test fun cancelledConfirmationReleasesSlotAndPublishesUncertaintyExactlyOnce() {
        val io = ManualDispatcher(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val busy = MutableStateFlow(false); var ran = false; var success = 0; var uncertain = 0
        assertTrue(ui9LaunchPlaylistMutation(scope, busy, io, publish = { _: Unit -> success++ },
            onUncertain = { assertFalse(busy.value); uncertain++ }) { ran = true })
        scope.cancel(); io.drain()
        assertFalse(ran); assertFalse(busy.value); assertEquals(0, success); assertEquals(1, uncertain)
    }
    @Test fun cancellationInsideWorkNeverPublishesSuccess() {
        val io = ManualDispatcher(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val busy = MutableStateFlow(false); var success = 0; var uncertain = 0
        assertTrue(ui9LaunchPlaylistMutation(scope, busy, io, publish = { _: Int -> success++ },
            onUncertain = { uncertain++ }) { scope.cancel(); 42 })
        io.drain(); assertFalse(busy.value); assertEquals(0, success); assertEquals(1, uncertain)
    }
    @Test fun failedConfirmationReportsUncertaintyWithoutSuccess() {
        val io = ManualDispatcher(); var error: Throwable? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, t -> error = t })
        val busy = MutableStateFlow(false); var uncertain = 0; var success = 0
        assertTrue(ui9LaunchPlaylistMutation(scope, busy, io, publish = { _: Unit -> success++ },
            onUncertain = { assertFalse(busy.value); uncertain++ }) { throw IllegalStateException("write") })
        io.drain(); assertEquals(1, uncertain); assertEquals(0, success); assertTrue(error is IllegalStateException)
        scope.cancel()
    }
    @Test fun successAndDuplicateAdmissionDoNotReportUncertainty() {
        val io = ManualDispatcher(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val busy = MutableStateFlow(false); var uncertain = 0; var success = 0
        assertTrue(ui9LaunchPlaylistMutation(scope, busy, io, publish = { v: Int -> success += v }, onUncertain = { uncertain++ }) { 1 })
        assertFalse(ui9LaunchPlaylistMutation(scope, busy, io, onUncertain = { uncertain++ }) { 2 })
        io.drain(); assertEquals(1, success); assertEquals(0, uncertain); scope.cancel()
        assertFalse(ui9LaunchPlaylistMutation(scope, busy, io, onUncertain = { uncertain++ }) { 3 })
        assertFalse(busy.value); assertEquals(0, uncertain)
    }
}
