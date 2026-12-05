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

        assertFalse("A confirmed and still announced winner must remain stable", policy.tryClaim(source, "https://a:19743"))
        policy.retainDiscoveredCandidates(emptyMap())
        assertTrue("A disappeared winner must be eligible for a fresh proof", policy.tryClaim(source, "https://a:19743"))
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

    @Test
    fun `concurrent claims and completions preserve single ownership`() {
        val policy = policy()
        val candidate = "https://a:19743"
        val workers = 16
        val start = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(workers)
        val owners = java.util.concurrent.atomic.AtomicInteger(0)
        val failures = java.util.concurrent.atomic.AtomicInteger(0)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(workers)
        repeat(workers) {
            pool.execute {
                try {
                    start.await()
                    if (policy.tryClaim(source, candidate)) {
                        owners.incrementAndGet()
                        policy.complete(source, candidate, HomeEndpointRebindPolicy.Outcome.TRANSIENT)
                    }
                } catch (error: Throwable) {
                    failures.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS))
        pool.shutdownNow()

        assertEquals(0, failures.get())
        assertEquals("Exactly one worker may own the proof", 1, owners.get())
        assertEquals(1, policy.entryCount())
    }

    @Test
    fun `an older candidate ticket can never commit while a newer one is current`() {
        val policy = policy()
        val old = "https://old:19743"
        val new = "https://new:19743"

        val oldTicket = checkNotNull(policy.tryClaimTicket(source, old))
        val newTicket = checkNotNull(policy.tryClaimTicket(source, new))

        assertFalse(policy.isCurrent(source, old, oldTicket))
        assertTrue(policy.isCurrent(source, new, newTicket))
        policy.complete(source, old, HomeEndpointRebindPolicy.Outcome.SUCCESS, oldTicket)
        assertTrue("The newer candidate is unaffected by a late old success", policy.isCurrent(source, new, newTicket))
    }

    @Test
    fun `releasing the newest candidate restores the previous legitimate candidate`() {
        val policy = policy()
        val old = "https://old:19743"
        val new = "https://new:19743"

        val oldTicket = checkNotNull(policy.tryClaimTicket(source, old))
        policy.cancel(source, old, oldTicket)
        val newTicket = checkNotNull(policy.tryClaimTicket(source, new))
        policy.releaseCandidate(source, new)

        assertEquals(oldTicket, policy.latestEpoch(source))
        val fresh = checkNotNull(policy.tryClaimTicket(source, old))
        assertTrue("Fallback must mint a fresh proof ticket", fresh > newTicket)
        assertFalse(policy.isCurrent(source, old, oldTicket))
        assertTrue(policy.isCurrent(source, old, fresh))
    }

    @Test
    fun `a scheduled retry is single and runs only after its backoff`() {
        val policy = policy()
        val candidate = "https://a:19743"

        assertTrue(policy.tryClaim(source, candidate))
        policy.complete(source, candidate, HomeEndpointRebindPolicy.Outcome.TRANSIENT)

        assertEquals(1_000L, policy.scheduleRetry(source, candidate))
        assertEquals("Only one retry worker may be scheduled", null, policy.scheduleRetry(source, candidate))
        now += 1_000
        policy.retryStarted(source, candidate)
        assertTrue(policy.tryClaim(source, candidate))
    }

    @Test
    fun `the sixth transient failure waits for the trust cooldown and then resets the budget`() {
        val policy = policy()
        val candidate = "https://a:19743"

        repeat(5) {
            assertTrue(policy.tryClaim(source, candidate))
            policy.complete(source, candidate, HomeEndpointRebindPolicy.Outcome.TRANSIENT)
            now += 60_000
        }
        assertTrue(policy.tryClaim(source, candidate))
        policy.complete(source, candidate, HomeEndpointRebindPolicy.Outcome.TRANSIENT)
        assertEquals(10 * 60_000L, policy.scheduleRetry(source, candidate))

        now += 10 * 60_000L
        policy.retryStarted(source, candidate)
        assertTrue("The cooldown must start a fresh retry budget", policy.tryClaim(source, candidate))
    }
}
