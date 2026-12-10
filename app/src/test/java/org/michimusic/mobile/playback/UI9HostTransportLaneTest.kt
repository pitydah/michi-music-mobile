package org.michimusic.mobile.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UI9HostTransportLaneTest {
    private val stamp = UI9HostStamp(1, "host")
    private fun state(playing: Boolean = false, shuffle: Boolean = false, repeat: Int? = 0) =
        UI9HostSnapshot(playing, shuffle, repeat)

    @Test fun preservesEverySkipInOrder() = runBlocking {
        val lane = UI9HostTransportLane(this)
        val gate = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val trace = mutableListOf<String>()
        assertTrue(lane.submit { trace += "next:start"; gate.await(); trace += "next:end" })
        assertTrue(lane.submit { trace += "next:2" })
        assertTrue(lane.submit { trace += "previous"; done.complete(Unit) })
        yield()
        assertEquals(listOf("next:start"), trace)
        gate.complete(Unit)
        done.await()
        assertEquals(listOf("next:start", "next:end", "next:2", "previous"), trace)
    }

    @Test fun rejectsOverflowExplicitlyAndRestartsWhenIdle() = runBlocking {
        val lane = UI9HostTransportLane(this, capacity = 1)
        val done = CompletableDeferred<Unit>()
        assertTrue(lane.submit { done.complete(Unit) })
        assertFalse(lane.submit { error("Overflow ran") })
        done.await()
        yield()
        val next = CompletableDeferred<Unit>()
        assertTrue(lane.submit { next.complete(Unit) })
        next.await()
    }

    @Test fun cancelledScopeCannotAccept() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val lane = UI9HostTransportLane(scope)
        scope.cancel()
        assertFalse(lane.submit { error("Cancelled scope ran") })
    }

    @Test fun repeatCycleUsesTheExistingWireMapping() {
        val batch = UI9HostBatch()
        for (mode in 0..2) {
            val next = batch.resolve(stamp, UI9HostAction.CYCLE_REPEAT, null, state(repeat = mode))!!
            assertEquals((mode + 1) % 3, next.value)
            assertEquals(next.value, ui9RepeatValue(ui9RepeatWire(next.value!!)))
            batch.finished(stamp, next, state(repeat = next.value))
        }
        assertNull(batch.resolve(stamp, UI9HostAction.CYCLE_REPEAT, null, state(repeat = null)))
        assertNull(ui9RepeatValue(""))
    }

    @Test fun unobservedToggleCannotBeRepeatedBlindly() {
        val batch = UI9HostBatch()
        val first = batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE, null, state())!!
        assertEquals(1, first.value)
        batch.finished(stamp, first, state())
        assertNull(batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE, null, state()))
        assertEquals(0, batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE, null, state(shuffle = true))!!.value)
    }

    @Test fun playPauseUsesFreshStateAndDoesNotClaimAckAsEvidence() {
        val batch = UI9HostBatch()
        val first = batch.resolve(stamp, UI9HostAction.TOGGLE_PLAY, null, state())!!
        assertEquals("play", first.wire)
        assertFalse(first.observed(null))
        batch.finished(stamp, first, state(playing = true))
        assertEquals("pause", batch.resolve(stamp, UI9HostAction.TOGGLE_PLAY, null, state(playing = true))!!.wire)
        assertFalse(UI9HostCommand("next").observed(state(playing = true)))
    }

    @Test fun authorityChangeClearsOnlyBatchEvidenceAndInvalidValuesAreRejected() {
        val batch = UI9HostBatch()
        val first = batch.resolve(stamp, UI9HostAction.PLAY, null, null)!!
        batch.finished(stamp, first, null)
        assertNull(batch.resolve(stamp, UI9HostAction.TOGGLE_PLAY, null, state()))
        assertEquals("play", batch.resolve(stamp.copy(epoch = 2), UI9HostAction.TOGGLE_PLAY, null, state())!!.wire)
        assertNull(batch.resolve(stamp, UI9HostAction.SET_REPEAT, 3, null))
        assertNull(batch.resolve(stamp, UI9HostAction.SET_SHUFFLE, -1, null))
    }

    @Test fun canonicalResponseEvidenceRetiresAnAbsoluteFieldBeforeReadback() {
        val batch = UI9HostBatch()
        val repeat = batch.resolve(stamp, UI9HostAction.SET_REPEAT, 2, state(repeat = 0))!!
        // The mutation response is causal evidence even when the follow-up GET
        // still carries the pre-mutation snapshot.
        batch.finished(stamp, repeat, state(repeat = 0), responseValue = 2)
        val next = batch.resolve(stamp, UI9HostAction.CYCLE_REPEAT, null, state(repeat = 2))!!
        assertEquals(0, next.value)
    }

    @Test fun contradictoryResponseDoesNotRetireAnUnobservedField() {
        val batch = UI9HostBatch()
        val shuffle = batch.resolve(stamp, UI9HostAction.SET_SHUFFLE, 1, state(shuffle = false))!!
        batch.finished(stamp, shuffle, null, responseValue = 0)
        assertNull(batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE, null, state(shuffle = false)))
    }

    @Test fun unobservedTargetSurvivesIdleWorkerRestart() = runBlocking {
        val lane = UI9HostTransportLane(this)
        val firstDone = CompletableDeferred<Unit>()
        assertTrue(lane.submit { batch ->
            val first = batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE, null, state())!!
            batch.finished(stamp, first, null)
            firstDone.complete(Unit)
        })
        firstDone.await()
        yield()
        val secondDone = CompletableDeferred<Unit>()
        assertTrue(lane.submit { batch ->
            assertNull(batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE, null, state()))
            assertEquals(0, batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE, null, state(shuffle = true))!!.value)
            secondDone.complete(Unit)
        })
        secondDone.await()
    }
    @Test fun admissionRetiresAnOlderSelectionBeforeWorkerStarts() = runBlocking {
        val lane = UI9HostTransportLane(this, capacity = 1)
        var generation = 7L
        val earlier = UI9QueueLaunchStamp("selection", 1, "host", remoteCommandGeneration = generation)
        val done = CompletableDeferred<Unit>()
        assertTrue(lane.submit(onAdmitted = { generation++ }) { done.complete(Unit) })
        assertFalse(earlier.remoteCurrent(generation))
        assertFalse(lane.submit(onAdmitted = { generation++ }) { error("overflow") })
        assertEquals(8L, generation)
        done.await()
    }
}
