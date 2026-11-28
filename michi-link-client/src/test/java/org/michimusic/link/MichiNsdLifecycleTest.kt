package org.michimusic.link

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import io.mockk.every
import io.mockk.Runs
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class MichiNsdLifecycleTest {
    private fun info(name: String = "micro") = NsdServiceInfo().apply {
        serviceName = name
        port = 8400
        host = InetAddress.getByName("192.168.1.20")
    }

    @Test
    fun `late resolution after stop cannot republish and restart uses a new generation`() {
        val manager = mockk<NsdManager>(relaxed = true)
        val discovered = mutableListOf<NsdManager.DiscoveryListener>()
        val resolved = mutableListOf<NsdManager.ResolveListener>()
        every {
            manager.discoverServices(any<String>(), any<Int>(), any())
        } answers { discovered += arg<NsdManager.DiscoveryListener>(2); Unit }
        every {
            manager.resolveService(any(), any<NsdManager.ResolveListener>())
        } answers { resolved += arg<NsdManager.ResolveListener>(1); Unit }
        val discovery = MichiNsdDiscovery(
            context = null,
            nsdManagerOverride = manager,
            connectivityManagerOverride = null,
            handlerOverride = Handler(Looper.getMainLooper()),
        )

        assertTrue(discovery.start())
        discovered[0].onServiceFound(info())
        verify(exactly = 1) { manager.resolveService(any(), any()) }
        resolved[0].onServiceResolved(info())
        assertEquals(1, discovery.peers.value.size)

        discovery.stop(preservePeers = false)
        assertTrue(discovery.peers.value.isEmpty())
        // A callback from the stopped generation must not resurrect the peer.
        resolved[0].onServiceResolved(info())
        assertTrue(discovery.peers.value.isEmpty())

        assertTrue(discovery.start())
        verify(exactly = 2) { manager.discoverServices(any<String>(), any<Int>(), any()) }
        // The old listener is generation-fenced too.
        discovered[0].onServiceFound(info("old"))
        verify(exactly = 1) { manager.resolveService(any(), any()) }
        assertEquals(0, discovery.peers.value.size)
        discovery.stop()
    }

    @Test
    fun `stop unregisters exactly the active discovery listener`() {
        val manager = mockk<NsdManager>(relaxed = true)
        val discovered = mutableListOf<NsdManager.DiscoveryListener>()
        every {
            manager.discoverServices(any<String>(), any<Int>(), any())
        } answers { discovered += arg<NsdManager.DiscoveryListener>(2); Unit }
        every { manager.stopServiceDiscovery(any()) } just Runs
        val discovery = MichiNsdDiscovery(
            context = null,
            nsdManagerOverride = manager,
            connectivityManagerOverride = null,
            handlerOverride = Handler(Looper.getMainLooper()),
        )
        discovery.start()
        discovery.stop()
        verify(exactly = 1) { manager.stopServiceDiscovery(discovered[0]) }
        assertFalse(discovery.peers.value.isNotEmpty())
    }
}
