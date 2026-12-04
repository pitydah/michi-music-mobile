package org.michimusic.mobile.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalTruthReceiverEpochPolicyTest {
    @Test fun currentReceiverHandoffMayCommit() {
        assertTrue(SignalTruthReceiverEpochPolicy.isCurrent(41L, 41L))
    }

    @Test fun newerLocalSelectionRevokesDelayedSuccessAndFailure() {
        assertFalse(SignalTruthReceiverEpochPolicy.isCurrent(41L, 42L))
        assertFalse(SignalTruthReceiverEpochPolicy.isCurrent(41L, 44L))
    }

    @Test fun newReceiverSessionCannotReusePriorEpoch() {
        assertFalse(SignalTruthReceiverEpochPolicy.isCurrent(44L, 45L))
        assertTrue(SignalTruthReceiverEpochPolicy.isCurrent(45L, 45L))
    }

    @Test fun lateRemotePauseCannotCommitLocalAfterNewReceiverChosen() = runBlocking {
        var activeEpoch = 71L
        val pauseCompleted = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val outdatedHandoff = launch {
            pauseCompleted.await()
            if (SignalTruthReceiverEpochPolicy.isCurrent(71L, activeEpoch)) events += "phone"
        }
        activeEpoch = 72L // a newer explicit handoff chose receiver B
        events += "receiver-B"
        pauseCompleted.complete(Unit)
        outdatedHandoff.join()
        assertEquals(listOf("receiver-B"), events)
    }

    @Test fun lateHostQueueSuccessCannotPauseNewLocalPlayback() = runBlocking {
        var activeEpoch = 80L
        val serverResponse = CompletableDeferred<Unit>()
        var pausedLocal = false
        val outdatedHandoff = launch {
            serverResponse.await()
            if (SignalTruthReceiverEpochPolicy.isCurrent(80L, activeEpoch)) pausedLocal = true
        }
        activeEpoch = 81L // user returned to phone before server replied
        serverResponse.complete(Unit)
        outdatedHandoff.join()
        assertFalse(pausedLocal)
    }

    @Test fun currentHostResponseMayCommitBeforeAnyNewHandoff() = runBlocking {
        val response = CompletableDeferred<Unit>()
        var committed = false
        val job = launch {
            response.await()
            if (SignalTruthReceiverEpochPolicy.isCurrent(90L, 90L)) committed = true
        }
        response.complete(Unit)
        job.join()
        assertTrue(committed)
    }

    @Test fun unsetOrInvalidEpochIsNeverAuthority() {
        assertFalse(SignalTruthReceiverEpochPolicy.isCurrent(0L, 0L))
        assertFalse(SignalTruthReceiverEpochPolicy.isCurrent(-1L, -1L))
        assertFalse(SignalTruthReceiverEpochPolicy.isCurrent(Long.MAX_VALUE, 1L))
    }
}
