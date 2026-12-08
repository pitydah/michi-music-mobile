package org.michimusic.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UI9ResumeFenceTest {
    @Test fun rejectedSelectionCannotResumeOldQueue() {
        val fence = UI9ResumeFence()
        assertTrue(fence.allowed)
        fence.begin(1)
        fence.reject()
        fence.complete(1)
        assertFalse(fence.allowed)
    }
    @Test fun cancellationCannotAuthorizeLateCompletion() {
        val fence = UI9ResumeFence()
        fence.begin(1)
        fence.cancel()
        fence.complete(1)
        assertFalse(fence.allowed)
    }
    @Test fun oldCompletionCannotOpenNewSelection() {
        val fence = UI9ResumeFence()
        fence.begin(1)
        fence.begin(2)
        fence.complete(1)
        assertFalse(fence.allowed)
        fence.complete(2)
        assertTrue(fence.allowed)
    }
    @Test fun pauseWithoutPendingSelectionPreservesResumePermission() {
        val fence = UI9ResumeFence()
        fence.cancel()
        assertTrue(fence.allowed)
        fence.begin(1)
        fence.complete(1)
        fence.cancel()
        assertTrue(fence.allowed)
    }
    @Test fun preparedHandoffDoesNotOpenUntilExplicitCompletion() {
        val fence = UI9ResumeFence()
        fence.begin(8)
        assertFalse(fence.allowed)
        fence.complete(8)
        assertTrue(fence.allowed)
    }
}
