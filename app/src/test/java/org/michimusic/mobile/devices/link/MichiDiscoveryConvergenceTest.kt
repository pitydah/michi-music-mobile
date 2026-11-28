package org.michimusic.mobile.devices.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.link.MichiNsdTxt

class MichiDiscoveryConvergenceTest {
    private val idA = "A".repeat(43)
    private val idB = "B".repeat(43)
    private val now = 1_000_000L

    private fun whisker(id: String, host: String = "192.168.1.10") = DiscoveredPeer(
        alias = "Micro", ip = host, port = 8400, deviceId = "dev-$id",
        identityTrust = "VERIFIED", michiId = id, service = "michi-micro-server",
        roles = listOf("music_server"), advertisedFeatures = mapOf("library" to true),
        michiHomeId = "H".repeat(43), discoverySource = "whisker", lastSeenMs = now,
    )

    private fun mdns(id: String, host: String = "192.168.1.11") = DiscoveredPeer(
        alias = "Micro", ip = host, port = 8400, deviceId = "dev-$id",
        identityTrust = "MDNS_HINT", michiId = id, service = "michi-micro-server",
        discoverySource = "mdns", lastSeenMs = now,
    )

    @Test
    fun `same michi id from Whisker and mDNS is one device with two endpoints`() {
        val merged = MichiDiscoveryConvergence.converge(listOf(whisker(idA)), listOf(mdns(idA)), emptyMap(), now)
        assertEquals(1, merged.size)
        assertEquals(idA, merged.single().michiId)
        assertEquals("VERIFIED", merged.single().identityTrust)
        assertEquals(2, merged.single().endpoints.size)
        assertTrue(merged.single().discoverySource.contains("whisker"))
        assertTrue(merged.single().discoverySource.contains("mdns"))
    }

    @Test
    fun `mDNS alone is provisional and never supplies capabilities`() {
        val merged = MichiDiscoveryConvergence.converge(emptyList(), listOf(mdns(idA)), emptyMap(), now)
        assertEquals("PROVISIONAL", merged.single().identityTrust)
        assertTrue(merged.single().roles.isEmpty())
        assertTrue(merged.single().advertisedFeatures.isEmpty())
    }

    @Test
    fun `verified server info promotes capabilities and distinct identity domains`() {
        val verification = MichiIdentityVerification.Verified(
            michiId = idA,
            serverId = "server-uuid",
            serverBootId = "boot-uuid",
            homeId = "H".repeat(43),
            name = "Michi Micro Server",
            service = "michi-micro-server",
            apiVersion = "v1",
            roles = listOf("music_server", "library_host"),
            features = mapOf("library" to true, "playback" to true),
            receiverId = "receiver-1",
        )
        val merged = MichiDiscoveryConvergence.converge(
            listOf(whisker(idA)), listOf(mdns(idA)), mapOf(idA to verification), now,
        ).single()
        assertEquals("SERVER_VERIFIED", merged.identityTrust)
        assertEquals(listOf("music_server", "library_host"), merged.roles)
        assertEquals("server-uuid", merged.serverId)
        assertEquals("boot-uuid", merged.serverBootId)
        assertEquals("receiver-1", merged.receiverId)
        assertEquals("H".repeat(43), merged.verifiedHomeId)
    }

    @Test
    fun `identity mismatch removes advertised capabilities but keeps the card`() {
        val merged = MichiDiscoveryConvergence.converge(
            listOf(whisker(idA)),
            emptyList(),
            mapOf(idA to MichiIdentityVerification.Mismatch(idA, "MICHI_ID_MISMATCH")),
            now,
        ).single()
        assertEquals("IDENTITY_MISMATCH", merged.identityTrust)
        assertTrue(merged.roles.isEmpty())
        assertTrue(merged.advertisedFeatures.isEmpty())
    }

    @Test
    fun `different identities with equal names are never merged`() {
        val merged = MichiDiscoveryConvergence.converge(
            listOf(whisker(idA), whisker(idB, host = "192.168.1.12")),
            listOf(mdns(idA), mdns(idB, host = "192.168.1.13")),
            emptyMap(), now,
        )
        assertEquals(2, merged.size)
        assertEquals(setOf(idA, idB), merged.map { it.michiId }.toSet())
    }

    @Test
    fun `stale observations expire by TTL not by name`() {
        val old = whisker(idA).copy(lastSeenMs = now - 91_000)
        assertTrue(MichiDiscoveryConvergence.converge(listOf(old), emptyList(), emptyMap(), now).isEmpty())
    }

    @Test
    fun `mDNS TXT is decoded as a provisional locator only`() {
        val peer = MichiNsdTxt.toPeer(
            instanceName = "Michi Micro Server (AbCdEfGh)",
            host = "192.168.1.20",
            port = 8400,
            txt = mapOf(
                "michi_id" to idA,
                "public_key" to "p".repeat(43),
                "identity_scheme" to "ed25519-blake3-v1",
                "service" to "michi-micro-server",
                "roles" to "music_server,library_host",
                "michi_home_id" to "H".repeat(43),
                "api_version" to "v1",
            ),
            nowMs = now,
        )!!
        assertEquals("MDNS_MISMATCH", peer.identityTrust) // public_key does not derive idA
        assertEquals("michi-micro-server", peer.service)
        assertTrue(peer.roles.isNotEmpty()) // signed/announced hint exists...
        assertTrue(peer.advertisedFeatures.isEmpty())
        assertEquals("mdns", peer.discoverySource)
    }

    @Test
    fun `R1_6 TXT carries TLS and capability hints without authorizing them`() {
        val peer = MichiNsdTxt.toPeer(
            instanceName = "Michi Micro Server (NKN0pxzk)",
            host = "192.168.1.50",
            port = 9090,
            txt = mapOf(
                "identity_scheme" to "ed25519-blake3-v1",
                "michi_id" to "NKN0pxzkWmTO9G3q4UWDq0oXVPjjU5tE80bIE4RIUcM",
                "public_key" to "oJql9HpnWYAv-VX43C0qFKXJnSO-l_hkEn_5ODRVpPA",
                "api_version" to "v1",
                "service" to "michi-micro-server",
                "device_type" to "server",
                "version" to "1.0.0-rc.4",
                "roles" to "music_server,library_host,playback_host",
                "server_boot_id" to "9f8e7d6c-5b4a-4321-89ab-cdef01234567",
                "tls_ready" to "true",
                "tls_port" to "9443",
                "capabilities" to "library,playback,queue,streaming,aircat_original_v1",
            ),
            nowMs = now,
        )!!
        assertEquals("MDNS_HINT", peer.identityTrust)
        assertEquals("server", peer.deviceType)
        assertTrue(peer.tlsReady)
        assertEquals(9443, peer.tlsPort)
        assertEquals("9f8e7d6c-5b4a-4321-89ab-cdef01234567", peer.serverBootId)
        assertTrue(peer.capabilitiesHint.contains("aircat_original_v1"))
        assertTrue(peer.advertisedFeatures.isEmpty())
    }

    @Test
    fun `hostile TXT secret keys are rejected before a card exists`() {
        val peer = MichiNsdTxt.toPeer(
            instanceName = "Leaky",
            host = "192.168.1.22",
            port = 9090,
            txt = mapOf(
                "identity_scheme" to "ed25519-blake3-v1",
                "michi_id" to idA,
                "public_key" to "p".repeat(43),
                "api_version" to "v1",
                "service" to "michi-micro-server",
                "version" to "1.0.0-rc.4",
                "token" to "michi_home_leaked_secret",
            ),
            nowMs = now,
        )
        assertNull(peer)
    }
}
