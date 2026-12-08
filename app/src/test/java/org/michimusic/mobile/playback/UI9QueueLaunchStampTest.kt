package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9QueueLaunchStampTest {
    @Test fun acceptsOnlyOriginalOperationAndDestination() {
        val stamp = UI9QueueLaunchStamp("a", 5, "host")
        assertTrue(stamp.matches("a", 5, "host"))
        assertFalse(stamp.matches("b", 5, "host"))
        assertFalse(stamp.matches(null, 5, "host"))
    }
    @Test fun remoteIntentCannotBecomePhoneRequest() {
        val stamp = UI9QueueLaunchStamp("a", 5, "host")
        assertFalse(stamp.matches("a", 5, "local_phone"))
    }
    @Test fun endpointAbaRejectsEvenIfIdReturns() {
        val stamp = UI9QueueLaunchStamp("a", 5, "host")
        assertFalse(stamp.matches("a", 7, "host"))
    }
    @Test fun olderConfirmationDoesNotWinAgainstLaterSelection() {
        val confirmed = UI9QueueLaunchStamp("confirm", 1, "host")
        val next = UI9QueueLaunchStamp("new", 1, "host")
        assertTrue(next.matches("new", 1, "host"))
        assertFalse(confirmed.matches("new", 1, "host"))
    }
    @Test fun delayedRemoteSelectionCannotAcquireNewCommandGeneration() {
        val stamp = UI9QueueLaunchStamp("a", 5, "host", remoteCommandGeneration = 11L)
        assertTrue(stamp.remoteCurrent(11L))
        assertFalse(stamp.remoteCurrent(12L))
        assertFalse(stamp.remoteCurrent(13L))
    }
    @Test fun localStampDoesNotAuthorizeRemoteSelection() {
        assertFalse(UI9QueueLaunchStamp("a", 5, "phone").remoteCurrent(0L))
    }
}
