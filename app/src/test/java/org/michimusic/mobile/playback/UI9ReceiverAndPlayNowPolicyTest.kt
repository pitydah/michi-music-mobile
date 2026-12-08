package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track

class UI9ReceiverAndPlayNowPolicyTest {
    private val stamp = UI9ReceiverCommandStamp(4L, "receiver-a", "token-a")
    private val a = Track(id = "shared", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")

    @Test fun receiverAuthorityRequiresSameEpochEndpointAndToken() {
        assertTrue(stamp.matches(stamp, true))
        assertFalse(stamp.matches(stamp.copy(epoch = 5), true))
        assertFalse(stamp.matches(stamp.copy(endpointId = "receiver-b"), true))
        assertFalse(stamp.matches(stamp.copy(token = "token-b"), true))
        assertFalse(stamp.matches(stamp, false))
    }

    @Test fun absentTokenNeverBorrowsAnotherSession() {
        for (token in listOf(null, "", " ")) {
            val absent = stamp.copy(token = token)
            assertFalse(absent.matches(absent, true))
        }
    }

    @Test fun playNowSelectsExactOwnerAndFile() {
        assertEquals(UI9PlayNowDecision.Existing(1), ui9PlayNowDecision(listOf(a, b), b))
        assertEquals(UI9PlayNowDecision.NewQueue, ui9PlayNowDecision(listOf(a), b))
        assertEquals(UI9PlayNowDecision.NewQueue,
            ui9PlayNowDecision(listOf(a, b.copy(filepath = "content://ui9/replaced")), b))
    }

    @Test fun playNowCannotResumeOlderRevisionAtSameUri() {
        val selected = a.copy(size = 100L, contentHash = "current")
        assertEquals(UI9PlayNowDecision.Rejected, ui9PlayNowDecision(listOf(selected.copy(size = 99L)), selected))
        assertEquals(UI9PlayNowDecision.Rejected, ui9PlayNowDecision(listOf(selected.copy(contentHash = "old")), selected))
        assertEquals(UI9PlayNowDecision.Existing(0), ui9PlayNowDecision(listOf(selected.copy(title = "New title")), selected))
    }
    @Test fun duplicateOrIncompleteOccurrenceDoesNotChooseFirst() {
        assertEquals(UI9PlayNowDecision.Rejected, ui9PlayNowDecision(listOf(a, b, a), a))
        assertEquals(UI9PlayNowDecision.Rejected,
            ui9PlayNowDecision(listOf(a.copy(filepath = "")), a.copy(filepath = "")))
    }
}
