package org.michimusic.mobile.artist

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ArtistPresentationReadGateTest {
    private val a = ArtistProfileScope("phone", "a-ha", listOf("b", "a"), "mbid-a")
    private val b = ArtistProfileScope("nas", "a-ha", listOf("c"), "mbid-a")
    private fun key(scopes: List<ArtistProfileScope> = listOf(a,b), albums: List<String> = listOf("b","a","c"),
        name: String = "a-ha", count: Int = 3, entry: String = "card", mbid: String? = null, suppress: Boolean = false) =
        ArtistPresentationReadIdentity.create(entry, name, albums, count, mbid, scopes, suppress)

    @Test fun canonicalOrderDoesNotInvalidateSameExactMembership() {
        assertEquals(key(), key(listOf(b,a.copy(albumIds=listOf("a","b"))), listOf("c","a","b")))
    }
    @Test fun differentOwnerNeverReusesReadKey() {
        assertNotEquals(key(), key(listOf(a.copy(libraryId="other"),b)))
    }
    @Test fun expectedMbidAndPartitionRemainPartOfAuthority() {
        assertNotEquals(key(), key(listOf(a.copy(expectedMbid="mbid-b"),b)))
        assertNotEquals(key(), key(mbid="mbid-b"))
    }
    @Test fun literalCreditAndMembershipChangesInvalidate() {
        assertNotEquals(key(), key(name="A-ha"))
        assertNotEquals(key(), key(albums=listOf("a","b","replacement")))
        assertNotEquals(key(), key(count=4))
        assertNotEquals(key(), key(entry="other"))
    }
    @Test fun suppressionAndDuplicateEvidenceAreNotCollapsed() {
        assertNotEquals(key(), key(suppress=true))
        assertEquals(3, key(listOf(a,a,b)).scopes.size)
        assertEquals(listOf("a","a","b"), key(listOf(a.copy(albumIds=listOf("a","b","a")),b)).scopes.last().albumIds)
    }
    @Test fun inputListsAreCopied() {
        val albums = mutableListOf("a","b")
        val scopes = mutableListOf(a.copy(albumIds=albums))
        val created = key(scopes,albums)
        albums += "extra"; scopes.clear()
        assertEquals(listOf("a","b"), created.albumIds)
        assertEquals(listOf("a","b"), created.scopes.single().albumIds)
    }
    @Test fun concurrentReadsRespectSharedBudget() = runBlocking {
        val gate = ArtistPresentationReadGate(4)
        val active = AtomicInteger(0); val peak = AtomicInteger(0)
        val values = (0 until 40).map { id -> async {
            gate.read {
                val n=active.incrementAndGet(); peak.accumulateAndGet(n, ::maxOf)
                try { delay(3); id } finally { active.decrementAndGet() }
            }
        } }.awaitAll()
        assertEquals((0 until 40).toList(),values)
        assertEquals(4,peak.get()); assertEquals(0,active.get())
    }
    @Test fun queuedCancellationDoesNotInvokeReadOrLosePermit() = runBlocking {
        val gate = ArtistPresentationReadGate(1)
        val hold=CompletableDeferred<Unit>()
        val first=launch(start=CoroutineStart.UNDISPATCHED){gate.read{hold.await()}}
        var invoked=false
        val queued=launch(start=CoroutineStart.UNDISPATCHED){gate.read{invoked=true}}
        queued.cancelAndJoin(); assertFalse(invoked)
        hold.complete(Unit); first.join()
        assertEquals(7,gate.read{7})
    }
    @Test fun runningCancellationReturnsPermit() = runBlocking {
        val gate=ArtistPresentationReadGate(1)
        val job=launch(start=CoroutineStart.UNDISPATCHED){gate.read{awaitCancellation()}}
        job.cancelAndJoin()
        assertEquals("next",withTimeout(500){gate.read{"next"}})
    }
    @Test fun throwingReadReturnsPermit() = runBlocking {
        val gate=ArtistPresentationReadGate(1)
        var caught=false
        try { gate.read { error("disk") } } catch (_:IllegalStateException) { caught=true }
        assertTrue(caught); assertEquals(3,gate.read{3})
    }
    @Test fun artworkBudgetIncludesQueueWait() = runBlocking {
        val gate=ArtistPresentationReadGate(1)
        val hold=CompletableDeferred<Unit>()
        val first=launch(start=CoroutineStart.UNDISPATCHED){gate.read{hold.await()}}
        var invoked=false
        assertTrue(runCatching { gate.readWithin(35) { invoked=true; "late" } }.exceptionOrNull() is TimeoutCancellationException)
        assertFalse(invoked)
        hold.complete(Unit); first.join()
        assertEquals("available",gate.readWithin(500){"available"})
    }
    @Test fun slowArtworkReadTimesOutAndReleasesPermit() = runBlocking {
        val gate=ArtistPresentationReadGate(1)
        assertTrue(runCatching { gate.readWithin(35) { delay(1000); "late" } }.exceptionOrNull() is TimeoutCancellationException)
        assertEquals("next",gate.readWithin(500){"next"})
    }
    @Test fun externalCancellationIsNotConvertedToArtworkResult() = runBlocking {
        val gate=ArtistPresentationReadGate(1)
        var published=false
        val j=launch(start=CoroutineStart.UNDISPATCHED){gate.readWithin<String>(1000){awaitCancellation()}; published=true}
        j.cancelAndJoin(); assertFalse(published)
        assertEquals("next",gate.readWithin(500){"next"})
    }
}
