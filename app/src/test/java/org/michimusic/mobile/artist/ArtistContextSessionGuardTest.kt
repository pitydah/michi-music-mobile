package org.michimusic.mobile.artist

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtistContextSessionGuardTest {
    @Test fun routeMustMatchObservedAndLiveRootRevisionAndSelection() {
        val stamp = ArtistManagementRouteStamp("root", 3, 5, 7)
        assertTrue(stamp.matches(stamp, stamp))
        for (different in listOf(stamp.copy(source = "other"), stamp.copy(rootEpoch = 5),
            stamp.copy(revision = 6), stamp.copy(selectionEpoch = 9))) {
            assertFalse(stamp.matches(stamp, different))
            assertFalse(stamp.matches(different, stamp))
        }
        val invalid = stamp.copy(source = "")
        assertFalse(invalid.matches(invalid, invalid))
    }
    @Test fun liveAuthorityFailureRevokesWithoutReading() = runBlocking {
        var reads = 0
        val guard = ArtistContextSessionGuard({ error("authority failed") }, { reads++; true })
        assertTrue(runCatching { guard.validate() }.isFailure)
        assertTrue(guard.revoked.value); assertEquals(0, reads)
    }
    @Test fun validSessionRequiresFreshProofOnEachOperation() = runBlocking {
        var reads = 0
        val guard = ArtistContextSessionGuard({ true }, { reads++; true })
        guard.validate(); guard.validate()
        assertEquals(2, reads); assertFalse(guard.revoked.value)
    }
    @Test fun observedRevocationCannotBeResurrectedBySameContext() = runBlocking {
        var live = false; var reads = 0
        val guard = ArtistContextSessionGuard({ live }, { reads++; true })
        assertTrue(runCatching { guard.validate() }.isFailure)
        live = true
        assertTrue(runCatching { guard.validate() }.isFailure)
        assertEquals(0, reads); assertTrue(guard.revoked.value)
    }
    @Test fun negativeFreshProofPermanentlyRevokesSession() = runBlocking {
        var proof = false
        val guard = ArtistContextSessionGuard({ true }, { proof })
        assertTrue(runCatching { guard.validate() }.isFailure)
        proof = true
        assertTrue(runCatching { guard.validate() }.isFailure)
    }
    @Test fun contextChangeDuringSuspensionDiscardsReadback() = runBlocking {
        var live = true
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val guard = ArtistContextSessionGuard({ live }, { entered.complete(Unit); release.await(); true })
        val result = async { runCatching { guard.validate() }.isFailure }
        entered.await(); live = false; release.complete(Unit)
        assertTrue(result.await()); assertTrue(guard.revoked.value)
    }
    @Test fun explicitRevocationDuringReadCannotPublishEvenIfCurrent() = runBlocking {
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val guard = ArtistContextSessionGuard({ true }, { entered.complete(Unit); release.await(); true })
        val result = async { runCatching { guard.validate() }.isFailure }
        entered.await(); guard.revoke(); release.complete(Unit)
        assertTrue(result.await()); assertTrue(guard.revoked.value)
    }
    @Test fun timeoutAndLocalFailureFailClosed() = runBlocking {
        val timeout = ArtistContextSessionGuard({ true }, { delay(1000); true }, 10)
        assertTrue(runCatching { timeout.validate() }.isFailure); assertTrue(timeout.revoked.value)
        val broken = ArtistContextSessionGuard({ true }, { error("read failed") })
        assertTrue(runCatching { broken.validate() }.isFailure); assertTrue(broken.revoked.value)
    }
    @Test fun cancellingOneOperationIsNotAFalseMembershipFailure() = runBlocking {
        val entered = CompletableDeferred<Unit>(); var wait = true
        val guard = ArtistContextSessionGuard({ true }, { if (wait) { entered.complete(Unit); delay(10000) }; true })
        val job = launch { guard.validate() }; entered.await(); job.cancelAndJoin()
        assertFalse(guard.revoked.value); wait = false; guard.validate()
    }
}
