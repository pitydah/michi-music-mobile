package org.michimusic.mobile.artist

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ArtistResultNavigationTest {
    @Test fun currentValidDispatchExactlyOnce() = runBlocking {
        var reads=0; var calls=0
        assertTrue(dispatchVerifiedArtistDestination({true},{reads++;true},{calls++;true}))
        assertEquals(1,reads); assertEquals(1,calls)
    }
    @Test fun obsoleteBeforeRead() = runBlocking {
        assertFalse(dispatchVerifiedArtistDestination({false},{error("no read")},{error("no dispatch")}))
    }
    @Test fun rejectedDestination() = runBlocking {
        assertFalse(dispatchVerifiedArtistDestination({true},{false},{error("no dispatch")}))
    }
    @Test fun contextChangesDuringRead() = runBlocking {
        var current=true
        assertFalse(dispatchVerifiedArtistDestination({current},{current=false;true},{error("no dispatch")}))
    }
    @Test fun dispatchRejectionDoesNotBecomeSuccess() = runBlocking {
        assertFalse(dispatchVerifiedArtistDestination({true},{true},{false}))
    }
    @Test fun cancellationDuringReadDoesNotDispatch() = runBlocking {
        val entered=CompletableDeferred<Unit>(); var calls=0
        val work=launch { dispatchVerifiedArtistDestination({true},{entered.complete(Unit); awaitCancellation()},{calls++;true}) }
        entered.await(); work.cancelAndJoin(); assertEquals(0,calls)
    }
    @Test fun cancelledReadCannotPublishSuccessEvenIfItReturnsTrue() = runBlocking {
        var calls=0
        val work=launch { dispatchVerifiedArtistDestination({true},{currentCoroutineContext().cancel();true},{calls++;true}) }
        work.join(); assertTrue(work.isCancelled); assertEquals(0,calls)
    }
    @Test fun readExceptionDoesNotDispatch() = runBlocking {
        var failed=false
        try { dispatchVerifiedArtistDestination({true},{error("read failed")},{error("unexpected dispatch")}) }
        catch (e: IllegalStateException) { failed=e.message=="read failed" }
        assertTrue(failed)
    }
}
