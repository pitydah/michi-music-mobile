package org.michimusic.mobile.devices.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.DiscoveredPeer

class MichiVerificationCacheTest {
    private val id = "A".repeat(43)
    private fun peer(
        host: String = "192.168.1.10",
        port: Int = 8400,
        boot: String = "",
        key: String = "K".repeat(43),
        transport: String = "http",
        michiId: String = id,
    ) = DiscoveredPeer(
        alias = "Micro", ip = host, port = port, michiId = michiId,
        identityTrust = "MDNS_HINT", serverBootId = boot, publicKeyHint = key,
        transport = transport, lastSeenMs = 0L,
    )

    private fun verified(michiId: String = id) =
        MichiIdentityVerification.Verified(michiId = michiId, name = "Micro")

    @Test
    fun `verified context survives later emissions and does not loop`() {
        val cache = MichiVerificationCache(ttlMs = 100)
        val first = cache.observe(listOf(peer()), now = 0)
        assertEquals(1, first.size)
        assertTrue(cache.complete(first.single(), verified(), now = 10))
        assertTrue(cache.observe(listOf(peer()), now = 20).isEmpty())
        val evidence = cache.snapshot(listOf(peer()), now = 20)
        assertEquals(1, evidence.size)
        assertEquals(id, evidence.single().context.michiId)
        assertEquals("http", evidence.single().context.scheme)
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
    fun `ip port scheme boot key and discovery generation are distinct contexts`() {
        val cache = MichiVerificationCache(ttlMs = 10_000)
        val base = cache.observe(listOf(peer()), now = 0).single()
        cache.complete(base, verified(), now = 1)
        listOf(
            peer(host = "192.168.1.11"),
            peer(port = 8401),
            peer(transport = "https"),
            peer(boot = "boot-2"),
            peer(key = "Z".repeat(43)),
        ).forEachIndexed { index, changed ->
            val request = cache.observe(listOf(changed), now = index + 2L).single()
            assertFalse(cache.complete(base, verified(), now = 3))
            assertTrue(cache.complete(request, verified(), now = 4))
        }
        val gen2 = cache.observe(listOf(peer()), networkGeneration = 9, now = 10).single()
        assertTrue(cache.complete(gen2, verified(), now = 11))
    }

    @Test
    fun `late response for an old endpoint cannot overwrite a newer request`() {
        val cache = MichiVerificationCache(ttlMs = 1_000)
        val old = cache.observe(listOf(peer(host = "192.168.1.10")), now = 0).single()
        val fresh = cache.observe(listOf(peer(host = "192.168.1.20")), now = 1).single()
        assertFalse(cache.complete(old, verified(), now = 2))
        assertTrue(cache.complete(fresh, verified(), now = 3))
        assertEquals(
            "192.168.1.20",
            cache.snapshot(listOf(peer(host = "192.168.1.20")), now = 4).single().context.host,
        )
        assertTrue(cache.snapshot(listOf(peer(host = "192.168.1.10")), now = 4).isEmpty())
    }

    @Test
    fun `same michi id on two endpoints keeps two evidence rows and one entity`() {
        val cache = MichiVerificationCache(ttlMs = 1_000)
        val requests = cache.observe(
            listOf(peer(host = "192.168.1.10"), peer(host = "fe80::1", transport = "https")),
            now = 0,
        )
        assertEquals(2, requests.size)
        requests.forEach { cache.complete(it, verified(), now = 1) }
        val peers = listOf(peer(host = "192.168.1.10"), peer(host = "fe80::1", transport = "https"))
        assertEquals(2, cache.snapshot(peers, now = 2).size)
        assertEquals(1, cache.entitySnapshot(peers, now = 2).size)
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
        val result = cache.snapshot(listOf(peer()), now = 2).single().result
        assertTrue(result is MichiIdentityVerification.Mismatch)
        assertTrue(cache.observe(listOf(peer()), now = 3).isEmpty())
    }

    @Test
    fun `transient failure backs off instead of scheduling a request storm`() {
        val cache = MichiVerificationCache(ttlMs = 10_000, baseBackoffMs = 500)
        val request = cache.observe(listOf(peer()), now = 0).single()
        assertTrue(cache.complete(request, null, now = 1))
        assertTrue(cache.observe(listOf(peer()), now = 100).isEmpty())
        assertTrue(cache.snapshot(listOf(peer()), now = 100).isEmpty())
        val retry = cache.observe(listOf(peer()), now = 501).single()
        assertTrue(retry.requestId > request.requestId)
        assertTrue(cache.complete(retry, verified(), now = 502))
    }

    @Test
    fun `a hostile endpoint set is bounded per pass`() {
        val cache = MichiVerificationCache(ttlMs = 10_000, maxRequestsPerPass = 4)
        val peers = (1..9).map { peer(host = "192.168.1.$it") }
        val first = cache.observe(peers, now = 0)
        assertEquals(4, first.size)
        assertTrue(cache.observe(peers, now = 1).isEmpty()) // in-flight cap
        first.forEach { cache.complete(it, verified(), now = 2) }
        val second = cache.observe(peers, now = 3)
        assertEquals(4, second.size)
    }

    @Test
    fun `cancellation makes a late success unusable`() {
        val cache = MichiVerificationCache(ttlMs = 10_000)
        val request = cache.observe(listOf(peer()), now = 0).single()
        cache.cancelInFlight()
        assertFalse(cache.complete(request, verified(), now = 1))
        assertTrue(cache.snapshot(listOf(peer()), now = 2).isEmpty())
    }
}
