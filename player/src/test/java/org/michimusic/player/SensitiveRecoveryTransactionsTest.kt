package org.michimusic.player

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveRecoveryTransactionsTest {
    @Test fun pendingAwaitReceivesTheTerminalDispatched() = runBlocking {
        val registry = SensitiveRecoveryTransactions()
        registry.open(7L)
        val waiter = registry.await(7L)
        assertTrue(registry.resolve(7L, SensitiveRecoveryTerminal.Dispatched(7L)))
        assertEquals(SensitiveRecoveryTerminal.Dispatched(7L), waiter!!.await())
        assertEquals(SensitiveRecoveryTerminal.Dispatched(7L), registry.terminal(7L))
    }

    @Test fun aLateSubscriberStillSeesTheResolvedTerminal() {
        val registry = SensitiveRecoveryTransactions()
        registry.open(8L)
        registry.resolve(8L, SensitiveRecoveryTerminal.Rejected(
            8L, SensitiveRecoveryTerminal.Reason.AUTHORITY_LOST))
        assertEquals(SensitiveRecoveryTerminal.Rejected(
            8L, SensitiveRecoveryTerminal.Reason.AUTHORITY_LOST), runBlocking { registry.await(8L)!!.await() })
    }

    @Test fun failedTerminalIsRetainedForTheSubscriber() {
        val registry = SensitiveRecoveryTransactions()
        registry.open(14L)
        val waiter = registry.await(14L)
        assertTrue(registry.resolve(14L, SensitiveRecoveryTerminal.Failed(14L)))
        assertEquals(SensitiveRecoveryTerminal.Failed(14L), runBlocking { waiter!!.await() })
        assertEquals(SensitiveRecoveryTerminal.Failed(14L), registry.terminal(14L))
    }

    @Test fun duplicateResolutionIsRejected() {
        val registry = SensitiveRecoveryTransactions()
        registry.open(9L)
        assertTrue(registry.resolve(9L, SensitiveRecoveryTerminal.Dispatched(9L)))
        assertFalse(registry.resolve(9L, SensitiveRecoveryTerminal.Revoked(9L)))
        assertEquals(SensitiveRecoveryTerminal.Dispatched(9L), registry.terminal(9L))
    }

    @Test fun mismatchedTransactionIdentityIsRejected() {
        val registry = SensitiveRecoveryTransactions()
        registry.open(10L)
        assertFalse(registry.resolve(11L, SensitiveRecoveryTerminal.Dispatched(11L)))
        assertNull(registry.terminal(10L))
    }

    @Test fun cancelAllResolvesEveryPendingTransaction() {
        val registry = SensitiveRecoveryTransactions()
        registry.open(12L)
        registry.open(13L)
        registry.cancelAll { SensitiveRecoveryTerminal.Cancelled(it) }
        assertEquals(SensitiveRecoveryTerminal.Cancelled(12L), registry.terminal(12L))
        assertEquals(SensitiveRecoveryTerminal.Cancelled(13L), registry.terminal(13L))
    }

    @Test fun unknownTransactionHasNoTerminalOrWaiter() {
        val registry = SensitiveRecoveryTransactions()
        assertNull(registry.terminal(99L))
        assertNull(registry.await(99L))
    }
}
