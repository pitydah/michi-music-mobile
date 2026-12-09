package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class Wave2PeriodGainRegistryTest {
    private val a = Wave2PeriodGainRegistry.Key("uid-a", "entry-a", "track", "source", "content://a")
    private val b = a.copy(uid = "uid-b", entry = "entry-b")
    @Test fun preparedRecordPromotesWithoutBorrowingAnotherSource() {
        val registry = Wave2PeriodGainRegistry()
        val song = org.michimusic.core.models.Track(id="track", title="T", artist="A", album="B", duration=1000L,
            filepath="/test.flac", sourceId="source", replayGainTrack=-9f)
        registry.publishCurrent(a, 1, song, 100)
        registry.publishNext(b, 1, song, 200)
        assertEquals(song, registry.resolve(b, 1, 300)?.song)
        assertFalse(registry.current(b, 1, 300))
        registry.publishCurrent(b, 1, song, 300)
        assertEquals(song, registry.resolve(b, 1, 31_000)?.song)
        assertTrue(registry.current(b, 1, 31_000))
        assertNull(registry.resolve(a, 1, 31_000))
    }
    @Test fun sameTrackDifferentOccurrenceDoesNotAlias() {
        val registry = Wave2PeriodGainRegistry()
        registry.publishCurrent(a, 1, null, 100)
        assertNotNull(registry.resolve(a, 1, 100))
        assertNull(registry.resolve(b, 1, 100))
        assertNull(registry.resolve(a.copy(uri = "content://b"), 1, 100))
        assertNull(registry.resolve(a, 2, 100))
    }
    @Test fun oldSourceExpiresAndNeverBecomesCurrent() {
        val registry = Wave2PeriodGainRegistry()
        registry.publishCurrent(a, 1, null, 100)
        registry.publishCurrent(b, 1, null, 200)
        assertTrue(registry.current(b, 1, 200))
        assertFalse(registry.current(a, 1, 200))
        assertNotNull(registry.resolve(a, 1, 30_200))
        assertNull(registry.resolve(a, 1, 30_201))
        assertNull(registry.resolve(b, 1, 199))
        registry.clear()
        assertNull(registry.resolve(b, 1, 201))
    }
}
