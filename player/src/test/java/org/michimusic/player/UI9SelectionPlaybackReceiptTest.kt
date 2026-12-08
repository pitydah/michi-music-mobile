package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

class UI9SelectionPlaybackReceiptTest {
    @Test fun terminalTimeoutIsAcceptedNotConfirmed() {
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9SelectionTerminalResult(true, false))
        assertEquals(UI9LocalControlResult.CONFIRMED, ui9SelectionTerminalResult(true, true))
        assertNull(ui9SelectionTerminalResult(false, true))
        assertNull(ui9SelectionTerminalResult(false, false))
    }
    @Test fun installationAloneCannotConfirm() {
        assertNull(ui9SelectionFeedbackResult(true, true, false, false))
    }
    @Test fun onlyExactPlayingConfirms() {
        assertEquals(UI9LocalControlResult.CONFIRMED, ui9SelectionFeedbackResult(true, true, true, false))
    }
    @Test fun invalidatedSelectionStaysSilent() {
        assertNull(ui9SelectionFeedbackResult(true, false, true, false))
    }
    @Test fun failureAfterDispatchIsNotDefiniteRejection() {
        assertNull(ui9SelectionFeedbackResult(true, true, false, true))
    }
    @Test fun definitePreflightRejectionIsAllowed() {
        assertEquals(UI9LocalControlResult.REJECTED, ui9SelectionFeedbackResult(false, true, false, true))
    }
    @Test fun waitingUsesStateEmissionAndActualProof() = runBlocking {
        val state = MutableStateFlow(false)
        var playing = false
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            ui9AwaitSelectionPlayback(state, 1_000L, { true }, { it }, { playing })
        }
        assertFalse(result.isCompleted)
        playing = true
        state.value = true
        assertTrue(result.await())
    }
    @Test fun noStateEvidenceBeforeTimeoutDoesNotConfirm() = runBlocking {
        assertFalse(ui9AwaitSelectionPlayback(MutableStateFlow(false), 10L, { true }, { it }, { false }))
    }
    @Test fun retiredAuthorityTerminatesObservationWithoutConfirmation() = runBlocking {
        var live = true
        val state = MutableStateFlow(false)
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            ui9AwaitSelectionPlayback(state, 1_000L, { live }, { it }, { false })
        }
        live = false
        state.value = true
        assertFalse(result.await())
    }
    @Test fun cancellationDoesNotReturnAResult() = runBlocking {
        var completed = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            ui9AwaitSelectionPlayback(MutableStateFlow(false), 1_000L, { true }, { it }, { false })
            completed = true
        }
        job.cancelAndJoin()
        assertFalse(completed)
    }
    @Test fun matchingStateWithoutProofDoesNotConfirm() = runBlocking {
        assertFalse(ui9AwaitSelectionPlayback(MutableStateFlow(true), 10L, { true }, { it }, { false }))
    }
    @Test fun receiptRevalidatesAtDelivery() {
        var live = true
        val receipt = UI9SelectionPlaybackReceipt(UI9LocalControlResult.CONFIRMED) { live }
        assertTrue(receipt.isCurrent()); live = false; assertFalse(receipt.isCurrent())
    }
}
