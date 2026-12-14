package org.michimusic.player

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * SCN-057: a cancelled sensitive recovery is a real terminal. It must be
 * published exactly once and the in-flight latch must still be cleared, so a
 * later Play cannot be refused as "recovery pending" forever.
 *
 * Consumer: PlayerController.resumeUsbAfterControlledPause wires
 * `onSettled = { usbResumeInProgress = false }`; this test pins the settlement
 * contract that makes that flag clear for the cancellation terminal as well.
 */
class SensitiveRecoveryLatchCancellationTest {

    @Test
    fun aCancelledSettlementPublishesTheTerminalAndClearsTheInFlightLatch() = runBlocking {
        val registry = SensitiveRecoveryTransactions()
        val lifecycle = SensitiveRecoveryLifecycle(registry) { _, _ -> }
        registry.open(57L)
        var latch = true
        val terminal = lifecycle.settle(
            transactionId = 57L,
            explicit = SensitiveRecoveryTerminal.Cancelled(57L),
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = false, released = false, prepared = true, failure = null),
            onSettled = { latch = false },
        )
        assertEquals(SensitiveRecoveryTerminal.Cancelled(57L), terminal)
        assertEquals(SensitiveRecoveryTerminal.Cancelled(57L), registry.terminal(57L))
        assertFalse("a cancelled recovery must clear the in-flight latch", latch)
    }
}
