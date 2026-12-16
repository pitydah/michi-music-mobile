package org.michimusic.mobile.artist

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Actual Android AtomicFile adapter tests, prepared for the app's Robolectric suite. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistBatchHistoryStorageTest {
    @get:Rule val folder=TemporaryFolder()
    private fun history(key:String="a".repeat(64))=ArtistBatchHistory(key,1,ArtistBatchPhase.FINISHED,
        listOf(ArtistHistoryRow(ArtistBatchRowStatus.COMPLETE,ArtistBatchCoverage(true,true,true,true),null)))
    @Test fun observationSurvivesNewStoreInstance() {
        val file=File(folder.root,"history");val first=ArtistBatchHistoryStorage(file);val record=history()
        assertTrue(first.save(record));assertEquals(ArtistBatchHistoryRead.Found(record),ArtistBatchHistoryStorage(file).read(record.key))
    }
    @Test fun removingOneBlockPreservesOthers() {
        val store=ArtistBatchHistoryStorage(File(folder.root,"history"));val a=history();val b=history("b".repeat(64))
        assertTrue(store.save(a));assertTrue(store.save(b));assertTrue(store.clear(a.key));assertEquals(ArtistBatchHistoryRead.Missing,store.read(a.key));assertEquals(ArtistBatchHistoryRead.Found(b),store.read(b.key))
    }
    @Test fun corruptFilePreservedUntilExplicitReset() {
        val file=File(folder.root,"history");file.writeText("invalid");val store=ArtistBatchHistoryStorage(file);val a=history()
        assertEquals(ArtistBatchHistoryRead.Unreadable,store.read(a.key));assertFalse(store.save(a));assertEquals("invalid",file.readText())
        assertTrue(store.resetUnreadable());assertTrue(store.save(a));assertFalse(store.resetUnreadable())
    }
    @Test fun deletingDownloadHistoryDoesNotDeleteAuditHistory() {
        val audit=ArtistBatchHistoryStorage(File(folder.root,"audit"))
        val downloads=ArtistBatchHistoryStorage(File(folder.root,"download"))
        val a=history();val d=history("d".repeat(64))
        assertTrue(audit.save(a));assertTrue(downloads.save(d));assertTrue(downloads.clear(d.key))
        assertEquals(ArtistBatchHistoryRead.Found(a),audit.read(a.key));assertEquals(ArtistBatchHistoryRead.Missing,downloads.read(d.key))
    }
    @Test fun corruptDownloadHistoryPreservesAuditHistoryAndOriginalBytes() {
        val audit=ArtistBatchHistoryStorage(File(folder.root,"audit"));val a=history();assertTrue(audit.save(a))
        val file=File(folder.root,"download");file.writeText("corrupt")
        val downloads=ArtistBatchHistoryStorage(file);val d=history("d".repeat(64))
        assertFalse(downloads.save(d));assertEquals("corrupt",file.readText());assertTrue(downloads.resetUnreadable())
        assertEquals(ArtistBatchHistoryRead.Found(a),audit.read(a.key))
    }
}
