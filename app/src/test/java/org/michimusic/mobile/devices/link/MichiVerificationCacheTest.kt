package org.michimusic.mobile.devices.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.DiscoveredPeer

class MichiVerificationCacheTest {
    private val id = "A".repeat(43)
    private fun peer(host: String = "192.168.1.10", port: Int = 8400, boot: String = "", key: String = "K".repeat(43)) =
        DiscoveredPeer(
            alias = "Micro", ip = host, port = port, michiId = id,
            identityTrust = "MDNS_HINT", serverBootId = boot, publicKeyHint = key,
            lastSeenMs = 0L,
        )
    private fun verified() = MichiIdentityVerification.Verified(michiId = id, name = "Micro")

    @Test
    fun `verified context survives later emissions and does not loop`() {
        val cache = MichiVerificationCache(ttlMs = 100)
        val first = cache.observe(listOf(peer()), now = 0)
        assertEquals(1, first.size)
        assertTrue(cache.complete(first.single(), verified(), now = 10))
        assertTrue(cache.observe(listOf(peer()), now = 20).isEmpty())
        assertEquals(id, cache.snapshot(listOf(peer()), now = 20).keys.single())
    }

    @Test
    fun `ttl expiry schedules exactly one new request`() {
        val cache = MichiVerificationCache(ttlMs = 100)
        val first = cache.observe(listOf(peer()), now = 0).single()
        cache.complete(first, verified(), now = 10)
        val second = cache.observe(listOf(peer()), now = 121).single()
        assertTrue(cache.observe(listOf(peer()), now = 122).isEmpty())
        assertFalse(cache.complete(first, verified(), now = 123))
        assertTrue(cache.complete(second, verified(), now = 124))
    }

    @Test
    fun `ip port boot and public key changes use a new context`() {
        val cache = MichiVerificationCache(ttlMs = 1_000)
        val base = cache.observe(listOf(peer()), now = 0).single()
        cache.complete(base, verified(), now = 1)
        val changed = cache.observe(
            listOf(peer(host = "192.168.1.11", port = 8401, boot = "boot-2", key = "Z".repeat(43))),
            now = 2,
        )
        assertEquals(1, changed.size)
        assertFalse(cache.complete(base, verified(), now = 3))
        assertTrue(cache.complete(changed.single(), verified(), now = 4))
    }

    @Test
    fun `late response for an old endpoint cannot overwrite a newer request`() {
        val cache = MichiVerificationCache(ttlMs = 1_000)
        val old = cache.observe(listOf(peer(host = "192.168.1.10")), now = 0).single()
        val fresh = cache.observe(listOf(peer(host = "192.168.1.20")), now = 1).single()
        assertFalse(cache.complete(old, verified(), now = 2))
        assertTrue(cache.complete(fresh, verified(), now = 3))
        assertEquals(id, cache.snapshot(listOf(peer(host = "192.168.1.20")), now = 4).keys.single())
        assertTrue(cache.snapshot(listOf(peer(host = "192.168.1.10")), now = 4).isEmpty())
    }

    @Test
    fun `same michi id on two endpoints uses two requests and one identity`() {
        val cache = MichiVerificationCache(ttlMs = 1_000)
        val requests = cache.observe(
            listOf(peer(host = "192.168.1.10"), peer(host = "fe80::1")),
            now = 0,
        )
        assertEquals(2, requests.size)
        requests.forEach { cache.complete(it, verified(), now = 1) }
        assertEquals(1, cache.snapshot(listOf(peer(host = "192.168.1.10"), peer(host = "fe80::1")), now = 2).size)
    }

    @Test
    fun `mismatch is cached separately and removes trust`() {
        val cache = MichiVerificationCache(ttlMs = 1_000)
        val request = cache.observe(listOf(peer()), now = 0).single()
        assertTrue(cache.complete(
            request,
            MichiIdentityVerification.Mismatch(id, "MICHI_ID_MISMATCH"),
            now = 1,
        ))
        val result = cache.snapshot(listOf(peer()), now = 2).getValue(id)
        assertTrue(result is MichiIdentityVerification.Mismatch)
        assertTrue(cache.observe(listOf(peer()), now = 3).isEmpty())
    }
}
