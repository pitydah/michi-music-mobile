package org.michimusic.data.cache

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9VerifiedHistoryTransactionTest {
    private lateinit var db: MichiDatabase
    private val row = CachedTrack(id = "same", sourceId = "safroot_a", title = "A", artist = "Artist",
        album = "Album", filepath = "content://ui9/a")

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), MichiDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun close() { db.close() }

    @Test fun missingRowCannotCreateHistory() = runTest {
        assertFalse(db.recordVerifiedPlayback("missing", 100L) { true })
        assertTrue(db.appDao().getRecentHistory().isEmpty())
        assertNull(db.appDao().getPlayCount("missing"))
    }
    @Test fun exactRowWritesHistoryAndCountTogether() = runTest {
        db.trackDao().insertAll(listOf(row))
        assertTrue(db.recordVerifiedPlayback(row.id, 100L) { it.filepath == row.filepath && it.sourceId == row.sourceId })
        assertEquals(row.id, db.appDao().getRecentHistory().single().trackId)
        assertEquals(1, db.appDao().getVerifiedPlayCount(row.id, requireNotNull(ui9HistoryOwnerKey(row.toTrack())))?.playCount)
        assertNull(db.appDao().getPlayCount(row.id))
    }
    @Test fun delayedHistoryCannotUseChangedDurableRow() = runTest {
        db.trackDao().insertAll(listOf(row))
        val original = db.trackDao().getTracksById(row.id).single()
        // The metadata clock is the existing durable row evidence, not a byte hash.
        assertEquals(original.metadataRevision, original.toTrack().playbackCatalogRevision)
        db.trackDao().insertAll(listOf(original.copy(metadataRevision = original.metadataRevision + 1L)))
        val changed = db.trackDao().getTracksById(row.id).single()
        assertEquals(original.metadataRevision + 1L, changed.metadataRevision)
        assertFalse(db.recordVerifiedPlayback(row.id, 100L) { it.metadataRevision == original.metadataRevision })
        assertTrue(db.appDao().getRecentHistory().isEmpty())
        assertNull(db.appDao().getPlayCount(row.id))
    }
    @Test fun ambiguousOwnerOrWrongUriDoesNotWrite() = runTest {
        db.trackDao().insertAll(listOf(row))
        assertFalse(db.recordVerifiedPlayback(row.id, 100L) { it.filepath == "content://ui9/replaced" })
        db.trackDao().insertAll(listOf(row.copy(sourceId = "safroot_b")))
        assertFalse(db.recordVerifiedPlayback(row.id, 101L) { true })
        assertTrue(db.appDao().getRecentHistory().isEmpty())
        assertNull(db.appDao().getPlayCount(row.id))
    }
    @Test fun equalTrackIdsKeepIndependentHistoryAndLegacyCounts() = runTest {
        val other = row.copy(sourceId = "safroot_b", filepath = "content://ui9/b")
        db.trackDao().insertAll(listOf(row, other))
        db.appDao().incrementPlayCount(row.id, 1L)
        db.appDao().insertHistory(HistoryEntity(trackId = row.id, playedAt = 1L))
        assertTrue(db.recordVerifiedPlayback(row.id, 100L) { it.sourceId == row.sourceId && it.filepath == row.filepath })
        assertTrue(db.recordVerifiedPlayback(row.id, 101L) { it.sourceId == other.sourceId && it.filepath == other.filepath })
        val a = requireNotNull(ui9HistoryOwnerKey(row.toTrack()))
        val b = requireNotNull(ui9HistoryOwnerKey(other.toTrack()))
        assertEquals(1, db.appDao().getVerifiedPlayCount(row.id, a)?.playCount)
        assertEquals(1, db.appDao().getVerifiedPlayCount(row.id, b)?.playCount)
        assertEquals(1, db.appDao().getPlayCount(row.id)?.playCount)
        assertEquals(setOf(a, b), db.appDao().getVerifiedRecentHistory().map { it.ownerKey }.toSet())
        assertEquals(3, db.appDao().getRecentHistory().size)
    }
}
