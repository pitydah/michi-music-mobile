package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2BufferingStallWatchdogTest {
    private val key = Wave2BufferingStallWatchdog.Identity(4, 3, 1, "song/42", "occ-42", "content://music/42", 5, 9)
    private fun sample(time: Long, pos: Long = 12000L, buffered: Long = 3000L,
        key: Wave2BufferingStallWatchdog.Identity? = this.key,
        buffering: Boolean = true, play: Boolean = true, local: Boolean = true,
        handoff: Boolean = false, recovery: Boolean = false,
    ) = Wave2BufferingStallWatchdog.Sample(key, time, pos, buffered, buffering, play, local, handoff, recovery)
    private val none = Wave2BufferingStallWatchdog.Observation.NONE
    private val stall = Wave2BufferingStallWatchdog.Observation.SUSPECTED_STALL_REQUIRES_USER_ACTION
    private fun stable(w: Wave2BufferingStallWatchdog): Wave2BufferingStallWatchdog.Observation {
        for (t in 0L..2250L step 250L) assertEquals(none, w.observe(sample(t)))
        return w.observe(sample(2500L))
    }

    @Test fun stationaryBufferedLocalSessionReportsOnce() {
        val w = Wave2BufferingStallWatchdog()
        assertEquals(stall, stable(w)); assertEquals(none, w.observe(sample(3000L)))
    }
    @Test fun streamProgressResetsTheClock() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2500, pos=12001)))
        assertEquals(none, w.observe(sample(3000, pos=12001)))
    }
    @Test fun queueReplacedAtSameIndexCancelsEvidence() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2500, key=key.copy(queueGeneration=5))))
    }
    @Test fun sameMediaIdDifferentOccurrenceCancelsEvidence() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2500, key=key.copy(queueEntryId="new"))))
    }
    @Test fun sameTrackDifferentUriCancelsEvidence() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2500, key=key.copy(mediaUri="content://other"))))
    }
    @Test fun ownerRevisionChangeCancelsEvidence() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2500, key=key.copy(ownerRevision=6))))
    }
    @Test fun intentGenerationChangeCancelsEvidence() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2500, key=key.copy(intentGeneration=10))))
    }
    @Test fun pauseRevokesOldTimer() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2250,play=false)))
        assertEquals(none, w.observe(sample(2750)))
    }
    @Test fun usbDetachRevokesOldTimer() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2250,recovery=true)))
        assertEquals(none, w.observe(sample(2750)))
    }
    @Test fun remoteOwnerCannotEmit() {
        val w = Wave2BufferingStallWatchdog()
        assertEquals(none, w.observe(sample(0,local=false)))
        assertEquals(none, w.observe(sample(3000,local=false)))
    }
    @Test fun handoffCannotEmit() {
        val w = Wave2BufferingStallWatchdog()
        assertEquals(none, w.observe(sample(0,handoff=true)))
        assertEquals(none, w.observe(sample(3000,handoff=true)))
    }
    @Test fun aSmallBufferIsNotAFullBufferStall() {
        val w = Wave2BufferingStallWatchdog()
        assertEquals(none, w.observe(sample(0,buffered=300)))
        assertEquals(none, w.observe(sample(3000,buffered=300)))
    }
    @Test fun sleepGapCannotCreateFalseStall() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0))
        assertEquals(none, w.observe(sample(60000)))
        assertEquals(none, w.observe(sample(60500)))
    }
    @Test fun backwardClockCannotCreateFalseStall() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(1000)); w.observe(sample(1250))
        assertEquals(none, w.observe(sample(10)))
    }
    @Test fun readyPlaybackResets() {
        val w = Wave2BufferingStallWatchdog(); w.observe(sample(0)); w.observe(sample(2000))
        assertEquals(none, w.observe(sample(2250, buffering=false)))
        assertEquals(none, w.observe(sample(2750)))
    }
    @Test fun invalidIdentityDoesNotStartTimer() {
        val w = Wave2BufferingStallWatchdog()
        assertEquals(none,w.observe(sample(0, key=key.copy(mediaId=""))))
        assertEquals(none,w.observe(sample(3000, key=key.copy(mediaId=""))))
        assertEquals(none,w.observe(sample(4000,key=key.copy(mediaItemIndex=3))))
    }
    @Test fun missingIdentityIsNotEvidence() {
        val w = Wave2BufferingStallWatchdog()
        assertEquals(none,w.observe(sample(0,key=null)))
        assertEquals(none,w.observe(sample(3000,key=null)))
    }
    @Test fun explicitResetDiscardsAStall() {
        val w = Wave2BufferingStallWatchdog(); assertEquals(stall,stable(w))
        w.reset(); assertEquals(none,w.observe(sample(3000)))
    }
    @Test fun resumesAfterProgressAndNewFullWindow() {
        val w = Wave2BufferingStallWatchdog(); assertEquals(stall,stable(w))
        assertEquals(none,w.observe(sample(2750,pos=12001)))
        for(t in 3000L..5000L step 250) assertEquals(none,w.observe(sample(t,pos=12001)))
        assertEquals(stall,w.observe(sample(5250L,pos=12001)))
    }
}
