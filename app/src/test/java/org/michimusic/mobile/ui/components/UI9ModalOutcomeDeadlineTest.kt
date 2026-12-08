package org.michimusic.mobile.ui.components

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UI9ModalOutcomeDeadlineTest {
    @Test fun missingResultTransitionsToReviewWithoutSuccess() = runBlocking {
        val gate = UI9ModalGate(); val token = requireNotNull(gate.begin())
        var expired = 0
        val deadline = UI9ModalOutcomeDeadline { if (gate.finishUncertain(token)) expired++ }
        deadline.await(0L)
        assertTrue(expired == 1); assertTrue(gate.requiresReview)
        assertFalse(gate.finish(token, true)); assertNull(gate.begin())
        assertTrue(gate.tryClose(externalBusy = true))
    }
    @Test fun resultBeforeExpiryKeepsTerminalResult() = runBlocking {
        val gate = UI9ModalGate(); val token = requireNotNull(gate.begin())
        val deadline = UI9ModalOutcomeDeadline { assertFalse(gate.finishUncertain(token)) }
        assertTrue(gate.finish(token, true)); deadline.await(0L)
        assertFalse(gate.requiresReview); assertFalse(gate.tryClose())
    }
    @Test fun cancellationDisarmsObservationWithoutChangingPersistenceGate() = runBlocking {
        val gate = UI9ModalGate(); val token = requireNotNull(gate.begin())
        val timer = launch(start = CoroutineStart.UNDISPATCHED) {
            UI9ModalOutcomeDeadline { error("cancelled observation fired") }.await()
        }
        timer.cancelAndJoin()
        assertTrue(gate.isBusy); assertTrue(gate.finish(token, true))
    }
    @Test fun retiredObservationCannotExpireReplacement() = runBlocking {
        val gate = UI9ModalGate(); val old = requireNotNull(gate.begin())
        val deadline = UI9ModalOutcomeDeadline { assertFalse(gate.finishUncertain(old)) }
        assertTrue(gate.finish(old, false)); val current = requireNotNull(gate.begin())
        deadline.await(0L)
        assertTrue(gate.isBusy); assertTrue(gate.finish(current, true))
    }
}
