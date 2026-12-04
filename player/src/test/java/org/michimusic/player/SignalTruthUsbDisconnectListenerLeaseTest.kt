package org.michimusic.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalTruthUsbDisconnectListenerLeaseTest {
    @Test fun oldControllerCannotClearReplacementListener() {
        val registry = SignalTruthUsbDisconnectListenerLease()
        val previous: () -> Unit = {}
        val newest: () -> Unit = {}
        registry.install(previous)
        registry.install(newest)
        assertFalse(registry.clearIfOwned(previous))
        assertSame(newest, registry.current())
    }

    @Test fun currentOwnerCanClearItsListener() {
        val registry = SignalTruthUsbDisconnectListenerLease()
        val own: () -> Unit = {}
        registry.install(own)
        assertTrue(registry.clearIfOwned(own))
        assertNull(registry.current())
    }

    @Test fun absentOwnerCannotEraseInstalledCallback() {
        val registry = SignalTruthUsbDisconnectListenerLease()
        val own: () -> Unit = {}
        registry.install(own)
        assertFalse(registry.clearIfOwned(null))
        assertSame(own, registry.current())
    }

    @Test fun duplicateClearIsHarmless() {
        val registry = SignalTruthUsbDisconnectListenerLease()
        val own: () -> Unit = {}
        registry.install(own)
        assertTrue(registry.clearIfOwned(own))
        assertFalse(registry.clearIfOwned(own))
    }

    @Test fun concurrentOldReleaseCannotDeleteNewOwner() {
        repeat(100) {
            val registry = SignalTruthUsbDisconnectListenerLease()
            val previous: () -> Unit = {}
            val newest: () -> Unit = {}
            registry.install(previous)
            val gate = java.util.concurrent.CountDownLatch(1)
            val releaseOld = Thread { gate.await(); registry.clearIfOwned(previous) }
            val installNew = Thread { gate.await(); registry.install(newest) }
            releaseOld.start(); installNew.start(); gate.countDown()
            releaseOld.join(); installNew.join()
            assertSame(newest, registry.current())
        }
    }
}
