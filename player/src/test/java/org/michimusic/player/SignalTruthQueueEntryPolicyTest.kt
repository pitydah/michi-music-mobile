package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SignalTruthQueueEntryPolicyTest {
    @Test fun sameSongDifferentRowsMaintainIndependentTokens() {
        assertEquals("row-a", SignalTruthQueueEntryPolicy.verifiedEntryId("song-x", "song-x", "lib", "row-a"))
        assertEquals("row-b", SignalTruthQueueEntryPolicy.verifiedEntryId("song-x", "song-x", "lib", "row-b"))
    }
    @Test fun noTokenNeverInventsEntryId() {
        assertEquals(null, SignalTruthQueueEntryPolicy.verifiedEntryId("song-x", "song-x", "lib", null))
    }
    @Test fun mismatchedMediaTrackIdIsRejected() {
        assertEquals(null, SignalTruthQueueEntryPolicy.verifiedEntryId("song-b", "song-a", "lib", "row-a"))
    }
    @Test fun missingSourceOwnerIsRejectedButLocalEmptySourceIsValid() {
        assertEquals(null, SignalTruthQueueEntryPolicy.verifiedEntryId("song-a", "song-a", null, "row-a"))
        assertEquals("row-a", SignalTruthQueueEntryPolicy.verifiedEntryId("song-a", "song-a", "", "row-a"))
    }
    @Test fun oversizedAndControlTokensAreRejected() {
        assertEquals(null, SignalTruthQueueEntryPolicy.verifiedEntryId("song", "song", "lib", "x".repeat(161)))
        assertEquals(null, SignalTruthQueueEntryPolicy.verifiedEntryId("song", "song", "lib", "row\nold"))
    }
    @Test fun emptyMediaIdentityIsRejectedEvenWithQueueToken() {
        assertEquals(null, SignalTruthQueueEntryPolicy.verifiedEntryId("", "", "lib", "row"))
    }

    private data class Row(val token: String, val song: String, val library: String)
    private val rows = listOf(Row("row-1", "song-x", "lib-a"),
        Row("row-2", "song-x", "lib-a"), Row("row-3", "song-x", "lib-b"))
    private fun find(song: String, source: String?, token: String?) =
        SignalTruthQueueEntryPolicy.findRow(rows, song, source, token,
            { it.token }, { it.song }, { it.library })
    @Test fun reorderedDuplicatePreservesExactRow() {
        assertEquals(1, find("song-x", "lib-a", "row-2"))
    }
    @Test fun differentLibraryWithSameSongCannotStealRow() {
        assertEquals(2, find("song-x", "lib-b", "row-3"))
    }
    @Test fun forgedTokenDoesNotFallBackToFirstSong() {
        assertEquals(-1, find("song-x", "lib-a", "not-in-queue"))
    }
    @Test fun sourceMismatchIsNotCollapsedOntoMatchingToken() {
        assertEquals(-1, find("song-x", "lib-b", "row-1"))
    }
    @Test fun legacyUntaggedItemUsesOnlyCompatibleSource() {
        assertEquals(2, find("song-x", "lib-b", null))
    }
}
