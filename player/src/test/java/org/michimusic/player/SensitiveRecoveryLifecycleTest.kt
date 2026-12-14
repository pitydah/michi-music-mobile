package org.michimusic.player

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FB-03: the terminal of an asynchronous sensitive recovery is published exactly
 * once and before teardown. A cleanup failure cannot hide it, leak the in-flight
 * latch or escape the coroutine, and a dispatched Play is never rewritten as a
 * rejection because the entry stopped being current afterwards.
 *
 * Consumer: PlayerController.resumeUsbAfterControlledPause settles through this
 * class; PlaybackSessionManager consumes the terminal via
 * AudioController.awaitHandoffRecoveryTerminal.
 */
class SensitiveRecoveryLifecycleTest {

    private val registry = SensitiveRecoveryTransactions()
    private val lifecycle = SensitiveRecoveryLifecycle(registry) { _, _ -> }

    private fun opened(transactionId: Long): kotlinx.coroutines.Deferred<SensitiveRecoveryTerminal> {
        registry.open(transactionId)
        return requireNotNull(registry.await(transactionId))
    }

    @Test
    fun aCleanupFailureCannotHideTheTerminalOrLeakTheLatch() = runBlocking {
        val waiter = opened(5L)
        var latch = true
        var terminalSeenBeforeLatch: SensitiveRecoveryTerminal? = null
        var latchSeenByCleanup = true
        var terminalSeenByCleanup: SensitiveRecoveryTerminal? = null
        val settlement = runCatching {
            lifecycle.settle(
                transactionId = 5L,
                explicit = null,
                inputs = SensitiveRecoveryLifecycle.Inputs(
                    dispatched = true, released = false, prepared = true, failure = null),
                onSettled = {
                    terminalSeenBeforeLatch = registry.terminal(5L)
                    latch = false
                },
                cleanup = {
                    latchSeenByCleanup = latch
                    terminalSeenByCleanup = registry.terminal(5L)
                    throw IllegalStateException("teardown failed")
                },
            )
        }
        assertTrue("a cleanup failure must not escape settlement: ${settlement.exceptionOrNull()}",
            settlement.isSuccess)
        assertEquals("the terminal must be published before the latch is touched",
            SensitiveRecoveryTerminal.Dispatched(5L), terminalSeenBeforeLatch)
        assertFalse("the latch must be cleared before cleanup", latchSeenByCleanup)
        assertEquals("the terminal must be published before the entry cleanup runs",
            SensitiveRecoveryTerminal.Dispatched(5L), terminalSeenByCleanup)
        assertEquals(SensitiveRecoveryTerminal.Dispatched(5L), waiter.await())
    }

    @Test
    fun aDispatchedSettlementIsNeverRewrittenAsARejection() {
        opened(11L)
        val terminal = lifecycle.settle(
            transactionId = 11L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = true, released = false, prepared = true, failure = null),
        )
        assertEquals("a real dispatch cannot be rewritten as a rejection",
            SensitiveRecoveryTerminal.Dispatched(11L), terminal)
        assertEquals(SensitiveRecoveryTerminal.Dispatched(11L), registry.terminal(11L))
    }

    @Test
    fun aCancelledTransactionResolvesOnceAndKeepsItsTerminal() = runBlocking {
        val waiter = opened(12L)
        val terminal = lifecycle.settle(
            transactionId = 12L,
            explicit = SensitiveRecoveryTerminal.Cancelled(12L),
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = false, released = false, prepared = true, failure = null),
            cleanup = { throw IllegalStateException("cleanup after cancellation failed") },
        )
        assertEquals(SensitiveRecoveryTerminal.Cancelled(12L), terminal)
        assertEquals(SensitiveRecoveryTerminal.Cancelled(12L), waiter.await())
    }

    @Test
    fun aPreparationFailureIsReportedWithoutALatchLeak() {
        opened(13L)
        var latch = true
        val terminal = lifecycle.settle(
            transactionId = 13L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = false, released = false, prepared = false, failure = null),
            onSettled = { latch = false },
        )
        assertEquals(SensitiveRecoveryTerminal.Rejected(13L, SensitiveRecoveryTerminal.Reason.PREPARE_FAILED),
            terminal)
        assertFalse("a prepare failure must clear the in-flight latch", latch)
    }

    @Test
    fun anExecutionFailureKeepsTheObservedError() {
        opened(14L)
        val error = IllegalArgumentException("reprepare threw")
        val terminal = lifecycle.settle(
            transactionId = 14L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = false, released = false, prepared = true, failure = error),
        )
        assertEquals(SensitiveRecoveryTerminal.Failed(14L, error), terminal)
        assertEquals(error, (registry.terminal(14L) as SensitiveRecoveryTerminal.Failed).error)
    }

    @Test
    fun anAuthorityLossAfterPreparationIsNotReportedAsDispatched() {
        opened(15L)
        val terminal = lifecycle.settle(
            transactionId = 15L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = false, released = false, prepared = true, failure = null),
        )
        assertEquals(SensitiveRecoveryTerminal.Rejected(15L, SensitiveRecoveryTerminal.Reason.AUTHORITY_LOST),
            terminal)
    }

    @Test
    fun aReleasedControllerIsRevokedNotDispatched() {
        opened(16L)
        val terminal = lifecycle.settle(
            transactionId = 16L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = false, released = true, prepared = true, failure = null),
        )
        assertEquals(SensitiveRecoveryTerminal.Revoked(16L), terminal)
    }

    @Test
    fun aSecondSettlementCannotRewriteTheFirstTerminal() {
        opened(17L)
        lifecycle.settle(
            transactionId = 17L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = true, released = false, prepared = true, failure = null),
        )
        lifecycle.settle(
            transactionId = 17L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = false, released = false, prepared = true, failure = null),
        )
        assertEquals("the first terminal owns the transaction",
            SensitiveRecoveryTerminal.Dispatched(17L), registry.terminal(17L))
    }
    @Test
    fun aDispatchOutranksAReleaseThatArrivedAfterIt() {
        opened(18L)
        val terminal = lifecycle.settle(
            transactionId = 18L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = true, released = true, prepared = true, failure = null),
        )
        assertEquals("a Play that was really issued outranks a later release",
            SensitiveRecoveryTerminal.Dispatched(18L), terminal)
    }

    @Test
    fun aMissingReplacementOutranksTheLoggedException() {
        opened(19L)
        val error = IllegalStateException("reprepare threw")
        val terminal = lifecycle.settle(
            transactionId = 19L,
            explicit = null,
            inputs = SensitiveRecoveryLifecycle.Inputs(
                dispatched = false, released = false, prepared = false, failure = error),
        )
        // Preserves the pre-fix precedence: no replacement existed, so the
        // terminal names the prepare failure and the exception stays in the log.
        assertEquals(SensitiveRecoveryTerminal.Rejected(19L, SensitiveRecoveryTerminal.Reason.PREPARE_FAILED),
            terminal)
    }
}
