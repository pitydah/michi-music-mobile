package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class HomeEndpointPublicationFenceTest {
    private val source = "s".repeat(43)
    private val a = "https://a:19743"
    private val b = "https://b:19743"
    private var now = 1_000L
    private fun policy() = HomeEndpointRebindPolicy(nowMs = { now })

    @Test
    fun retiredProofCannotInvokeStoreCas() {
        val policy = policy()
        val older = checkNotNull(policy.tryClaimTicket(source, a))
        val newer = checkNotNull(policy.tryClaimTicket(source, b))
        var writes = 0
        assertEquals(null, policy.publishIfCurrent(source, a, older) { writes++; true })
        assertEquals(0, writes)
        assertEquals(true, policy.publishIfCurrent(source, b, newer) { writes++; true })
        assertEquals(1, writes)
    }

    @Test
    fun selectionAndLocalCasHaveOneLinearizationPoint() {
        val policy = policy()
        val ticket = checkNotNull(policy.tryClaimTicket(source, a))
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val contenderStarted = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val publication = pool.submit<Boolean?> {
                policy.publishIfCurrent(source, a, ticket) {
                    entered.countDown()
                    check(finish.await(5, TimeUnit.SECONDS))
                    true
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val contender = pool.submit<Long?> {
                contenderStarted.countDown()
                policy.tryClaimTicket(source, b)
            }
            assertTrue(contenderStarted.await(5, TimeUnit.SECONDS))
            finish.countDown()
            assertEquals(true, publication.get(5, TimeUnit.SECONDS))
            assertEquals(null, contender.get(5, TimeUnit.SECONDS))
            assertTrue(policy.isCurrent(source, a, ticket))
        } finally {
            finish.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun confirmedWinnerIsStableUntilItDisappears() {
        val policy = policy()
        val ticket = checkNotNull(policy.tryClaimTicket(source, a))
        assertEquals(true, policy.publishIfCurrent(source, a, ticket) { true })
        policy.complete(source, a, HomeEndpointRebindPolicy.Outcome.SUCCESS, ticket)
        repeat(40) {
            now += 60_000L
            policy.retainDiscoveredCandidates(mapOf(source to setOf(a, b)))
            assertEquals(null, policy.tryClaimTicket(source, b))
            assertEquals(null, policy.tryClaimTicket(source, a))
        }
        policy.retainDiscoveredCandidates(mapOf(source to setOf(b)))
        assertTrue(checkNotNull(policy.tryClaimTicket(source, b)) > ticket)
    }

    @Test
    fun failedNewCandidateDoesNotPermanentlyShadowAnAlternative() {
        val policy = policy()
        val older = checkNotNull(policy.tryClaimTicket(source, a))
        val newer = checkNotNull(policy.tryClaimTicket(source, b))
        policy.complete(source, b, HomeEndpointRebindPolicy.Outcome.TRANSIENT, newer)
        val timer = checkNotNull(policy.scheduleRetryClaim(source, b))
        val fallback = checkNotNull(policy.tryClaimTicket(source, a))
        assertTrue(fallback > newer)
        assertFalse(policy.isCurrent(source, a, older))
        assertFalse(policy.isRetryCurrent(source, b, timer.ticket))
        assertEquals(true, policy.publishIfCurrent(source, a, fallback) { true })
    }

    @Test
    fun lateCancelAndCompletionCannotReleaseANewClaimOfSameOrigin() {
        val policy = policy()
        val first = checkNotNull(policy.tryClaimTicket(source, a))
        policy.cancel(source, a, first)
        val second = checkNotNull(policy.tryClaimTicket(source, a))
        assertTrue(second > first)
        policy.cancel(source, a, first)
        policy.complete(source, a, HomeEndpointRebindPolicy.Outcome.IDENTITY, first)
        assertTrue(policy.isCurrent(source, a, second))
    }

    @Test
    fun vanishedSourceCannotBeResurrectedByLateProofOrTimer() {
        val policy = policy()
        val first = checkNotNull(policy.tryClaimTicket(source, a))
        policy.complete(source, a, HomeEndpointRebindPolicy.Outcome.TRANSIENT, first)
        val timer = checkNotNull(policy.scheduleRetryClaim(source, a))
        policy.retainDiscoveredCandidates(emptyMap())
        assertEquals(0, policy.entryCount())
        val fresh = checkNotNull(policy.tryClaimTicket(source, a))
        policy.complete(source, a, HomeEndpointRebindPolicy.Outcome.TRANSIENT, fresh)
        val newTimer = checkNotNull(policy.scheduleRetryClaim(source, a))
        assertFalse(policy.retryStarted(source, a, timer.ticket))
        assertTrue(policy.isRetryCurrent(source, a, newTimer.ticket))
        assertEquals(null, policy.publishIfCurrent(source, a, first) { error("retired proof published") })
    }

    @Test
    fun verifiedWinnerCanFailOverOnActualTransportFailure() {
        val policy = policy()
        val ticket = checkNotNull(policy.tryClaimTicket(source, a))
        assertEquals(true, policy.publishIfCurrent(source, a, ticket) { true })
        policy.complete(source, a, HomeEndpointRebindPolicy.Outcome.SUCCESS, ticket)
        policy.retainDiscoveredCandidates(mapOf(source to setOf(a, b)))
        assertFalse(policy.reportUnreachable(source, b))
        assertEquals(null, policy.tryClaimTicket(source, b))
        assertTrue(policy.reportUnreachable(source, a))
        assertEquals(null, policy.tryClaimTicket(source, a))
        assertTrue(checkNotNull(policy.tryClaimTicket(source, b)) > ticket)
    }

    @Test
    fun failedStoreCasDoesNotSettleAFalseWinner() {
        val policy = policy()
        val first = checkNotNull(policy.tryClaimTicket(source, a))
        assertEquals(false, policy.publishIfCurrent(source, a, first) { false })
        policy.complete(source, a, HomeEndpointRebindPolicy.Outcome.IDENTITY, first)
        assertTrue(checkNotNull(policy.tryClaimTicket(source, b)) > first)
    }
}
