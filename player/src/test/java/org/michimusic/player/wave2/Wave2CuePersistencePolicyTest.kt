package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No Android or SQLite runtime is needed for the reserved-ID persistence gate. */
class Wave2CuePersistencePolicyTest {
    private val cue = "cue-v1-" + "a".repeat(32) + "-1"

    @Test fun blocksRawVirtualTrackId() {
        assertTrue(Wave2CuePersistencePolicy.isTransientId(cue))
    }
    @Test fun blocksMediaSessionSongId() {
        assertTrue(Wave2CuePersistencePolicy.isTransientId("song/$cue"))
    }
    @Test fun blocksContextualAlbumSongId() {
        assertTrue(Wave2CuePersistencePolicy.isTransientId("album/11/song/$cue"))
    }
    @Test fun failsClosedForMalformedReservedId() {
        assertTrue(Wave2CuePersistencePolicy.isTransientId("song/cue-v1-bad"))
    }
    @Test fun ordinarySongDoesNotBecomeTransient() {
        assertFalse(Wave2CuePersistencePolicy.isTransientId("song/library-123"))
    }
    @Test fun unrelatedCueStringDoesNotBecomeTransient() {
        assertFalse(Wave2CuePersistencePolicy.isTransientId("song/my-cue-v1-album"))
    }
    @Test fun emptyQueueIsSafeAndStable() {
        assertEquals(emptyList<String>(), Wave2CuePersistencePolicy.durableIdsOrEmpty(emptyList()))
    }
    @Test fun normalQueuePreservesOrderAndRepeatedItems() {
        val normal = listOf("song/A", "song/B", "song/A")
        assertEquals(normal, Wave2CuePersistencePolicy.durableIdsOrEmpty(normal))
    }
    @Test fun mixedPlaylistIsNotPartiallyRestorable() {
        val mixed = listOf("song/A", "song/$cue", "song/B")
        assertEquals(emptyList<String>(), Wave2CuePersistencePolicy.durableIdsOrEmpty(mixed))
    }
    @Test fun multipleCueEntriesRemainNonDurable() {
        assertTrue(Wave2CuePersistencePolicy.containsTransientId(listOf(cue, "song/$cue")))
    }
    @Test fun emptyPlaceholderDoesNotTriggerCueGate() {
        assertFalse(Wave2CuePersistencePolicy.containsTransientId(listOf("", "song/")))
    }
    @Test fun policyIsIdempotentForBlockedInputs() {
        val once = Wave2CuePersistencePolicy.durableIdsOrEmpty(listOf("song/X", cue))
        assertEquals(once, Wave2CuePersistencePolicy.durableIdsOrEmpty(once))
    }
}
