package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeEndpointRebindPolicyTest {

    private var now = 1_000L
    private fun policy(maxEntries: Int = 32) = HomeEndpointRebindPolicy(
        nowMs = { now },
        maxEntries = maxEntries,
    )

    private val source = "s".repeat(43)

    @Test
    fun `a transient failure is retried only after its backoff`() {
        val policy = policy()

        assertTrue(policy.tryClaim(source, "https://a:19743"))
        policy.complete(source, "https://a:19743", HomeEndpointRebindPolicy.Outcome.TRANSIENT)

        assertFalse(policy.tryClaim(source, "https://a:19743"))
        now += 999
        assertFalse(policy.tryClaim(source, "https://a:19743"))
        now += 1
        assertTrue(policy.tryClaim(source, "https://a:19743"))
    }

    @Test
    fun `only one proof is in flight for an identity and candidate`() {
        val policy = policy()

        assertTrue(policy.tryClaim(source, "https://a:19743"))
        assertFalse(policy.tryClaim(source, "https://a:19743"))
        policy.complete(source, "https://a:19743", HomeEndpointRebindPolicy.Outcome.SUCCESS)

        assertTrue("A successful proof must release the entry", policy.tryClaim(source, "https://a:19743"))
    }

    @Test
    fun `an identity rejection applies a trust cooldown`() {
        val policy = policy()

        assertTrue(policy.tryClaim(source, "https://evil:19743"))
        policy.complete(source, "https://evil:19743", HomeEndpointRebindPolicy.Outcome.IDENTITY)

        now += 60_000
        assertFalse(policy.tryClaim(source, "https://evil:19743"))
        now += 10 * 60_000
        assertTrue(policy.tryClaim(source, "https://evil:19743"))
    }

    @Test
    fun `repeated transient failures become a bounded cooldown`() {
        val policy = policy()
        repeat(6) {
            assertTrue(policy.tryClaim(source, "https://a:19743"))
            policy.complete(source, "https://a:19743", HomeEndpointRebindPolicy.Outcome.TRANSIENT)
            now += 30_000
        }

        assertFalse(policy.tryClaim(source, "https://a:19743"))
        now += 10 * 60_000
        assertTrue(policy.tryClaim(source, "https://a:19743"))
    }

    @Test
    fun `a revoked source releases every candidate`() {
        val policy = policy()
        val first = "https://a:19743"
        val second = "https://b:19743"

        assertTrue(policy.tryClaim(source, first))
        assertTrue(policy.tryClaim(source, second))
        policy.complete(source, first, HomeEndpointRebindPolicy.Outcome.REVOKED)
        policy.releaseSource(source)

        assertTrue(policy.tryClaim(source, first))
        assertTrue(policy.tryClaim(source, second))
    }

    @Test
    fun `a late result for an old candidate never claims the new candidate`() {
        val policy = policy()
        val old = "https://old:19743"
        val current = "https://new:19743"

        assertTrue(policy.tryClaim(source, old))
        assertTrue(policy.tryClaim(source, current))
        policy.complete(source, old, HomeEndpointRebindPolicy.Outcome.SUCCESS)

        assertFalse("The new candidate remains the single in-flight proof", policy.tryClaim(source, current))
        policy.complete(source, current, HomeEndpointRebindPolicy.Outcome.TRANSIENT)
        now += 1_000
        assertTrue(policy.tryClaim(source, current))
    }

    @Test
    fun `the policy keeps a bounded number of entries and never evicts an in-flight proof`() {
        val policy = policy(maxEntries = 2)

        assertTrue(policy.tryClaim(source, "https://a:19743"))
        assertTrue(policy.tryClaim(source, "https://b:19743"))
        assertFalse("A full policy cannot evict an in-flight proof", policy.tryClaim(source, "https://c:19743"))
        assertEquals(2, policy.entryCount())
    }

    @Test
    fun `releasing the source after a revocation allows a fresh identity proof`() {
        val policy = policy()
        val candidate = "https://a:19743"

        assertTrue(policy.tryClaim(source, candidate))
        policy.releaseSource(source)

        assertEquals(0, policy.entryCount())
        assertTrue(policy.tryClaim(source, candidate))
    }
}
