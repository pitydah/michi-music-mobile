package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2RtpSessionLeaseCoordinatorTest {
    private class Port : RtpWifiLockPort {
        var held = false
        var acquisitions = 0
        var releases = 0
        var reject = false
        override fun acquire(): Boolean {
            acquisitions++
            if (reject) return false
            held = true
            return true
        }
        override fun release() { if (held) releases++; held = false }
    }
    private val binding = RtpLeaseBinding("session", 5L, 9L, "receiver-1")
    private val wifi = RtpActiveNetwork("net0:wlan0:192.168.1.10", true)
    private val cell = RtpActiveNetwork("net1:rmnet:10.1.2.3", false)

    @Test fun activeWifiAcquiresExactlyOnceAndPauseReleases() {
        val p = Port(); val c = Wave2RtpSessionLeaseCoordinator(p)
        c.begin(binding, wifi)
        assertEquals(RtpLeaseResult.ACTIVE, c.reconcile(binding, wifi, true, true, 100))
        assertEquals(RtpLeaseResult.ACTIVE, c.reconcile(binding, wifi, true, true, 500))
        assertEquals(1, p.acquisitions)
        assertEquals(RtpLeaseResult.INACTIVE, c.reconcile(binding, wifi, true, false, 550))
        assertFalse(p.held)
        assertEquals(1, p.releases)
    }
    @Test fun staleBindingCannotBorrowNewSessionLock() {
        val p = Port(); val c = Wave2RtpSessionLeaseCoordinator(p)
        c.begin(binding, wifi)
        c.reconcile(binding, wifi, true, true, 100)
        assertEquals(RtpLeaseResult.BINDING_CHANGED,
            c.reconcile(binding.copy(senderGeneration=6), wifi, true, true, 200))
        assertFalse(p.held)
    }
    @Test fun roamingAndSameNetworkNewAddressRequireSafePause() {
        for (next in listOf(cell, wifi.copy(identity="net0:wlan0:192.168.1.11"))) {
            val p = Port(); val c = Wave2RtpSessionLeaseCoordinator(p)
            c.begin(binding, wifi); c.reconcile(binding, wifi, true, true, 100)
            assertEquals(RtpLeaseResult.NETWORK_CHANGED_REQUIRES_SAFE_PAUSE,
                c.reconcile(binding, next, true, true, 200))
            assertFalse(p.held)
        }
    }
    @Test fun unknownToKnownNetworkAfterStartIsNotAdoptedSilently() {
        val c = Wave2RtpSessionLeaseCoordinator(Port())
        c.begin(binding, null)
        assertEquals(RtpLeaseResult.NETWORK_CHANGED_REQUIRES_SAFE_PAUSE,
            c.reconcile(binding, wifi, true, true, 1000))
    }
    @Test fun networkOutageReleasesAtFifteenSecondsAndDoesNotReacquire() {
        val p=Port();val c=Wave2RtpSessionLeaseCoordinator(p)
        c.begin(binding,wifi);c.reconcile(binding,wifi,true,true,100)
        assertEquals(RtpLeaseResult.NO_WIFI_REQUIRED, c.reconcile(binding,null,true,true,1000))
        assertTrue(p.held)
        c.reconcile(binding,null,true,true,15999)
        assertTrue(p.held)
        c.reconcile(binding,null,true,true,16000)
        assertFalse(p.held)
    }
    @Test fun failedAcquireNeverClaimsHeldAndMayRetry() {
        val p=Port().apply { reject=true };val c=Wave2RtpSessionLeaseCoordinator(p)
        c.begin(binding,wifi)
        assertEquals(RtpLeaseResult.LOCK_ACQUIRE_FAILED,c.reconcile(binding,wifi,true,true,100))
        assertFalse(p.held)
        p.reject=false
        assertEquals(RtpLeaseResult.ACTIVE,c.reconcile(binding,wifi,true,true,200))
        assertTrue(p.held)
    }
    @Test fun closeReleasesAndFutureReconcileIsInert() {
        val p=Port();val c=Wave2RtpSessionLeaseCoordinator(p)
        c.begin(binding,wifi);c.reconcile(binding,wifi,true,true,100)
        c.close()
        assertFalse(p.held)
        assertEquals(RtpLeaseResult.CLOSED,c.reconcile(binding,wifi,true,true,200))
    }
    @Test fun invalidSessionCannotAcquire() {
        val p=Port();val c=Wave2RtpSessionLeaseCoordinator(p)
        c.begin(binding.copy(senderGeneration=0),wifi)
        assertEquals(RtpLeaseResult.INACTIVE,c.reconcile(binding,wifi,true,true,100))
        assertEquals(0,p.acquisitions)
    }
}
