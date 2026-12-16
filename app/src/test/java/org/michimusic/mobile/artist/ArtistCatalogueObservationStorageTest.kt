package org.michimusic.mobile.artist

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistCatalogueObservationStorageTest {
    @get:Rule val folder = TemporaryFolder()
    private fun record(time:Long=1) = ArtistCatalogueObservation("a".repeat(64),time,mapOf("b".repeat(64) to "c".repeat(64)))
    @Test fun persistsAcrossInstances() {
        val file=File(folder.root,"catalogue");val store=ArtistCatalogueObservationStorage(file)
        assertTrue(store.save(ArtistCatalogueObservationStorage.Read.Missing,record()))
        assertEquals(ArtistCatalogueObservationStorage.Read.Found(record()),ArtistCatalogueObservationStorage(file).read())
    }
    @Test fun staleWriterCannotReplaceNewerObservation() {
        val file=File(folder.root,"catalogue");val store=ArtistCatalogueObservationStorage(file)
        val first=store.read();assertTrue(store.save(first,record()))
        assertFalse(ArtistCatalogueObservationStorage(file).save(first,record(2)))
        val current=store.read();assertTrue(store.save(current,record(2)))
        assertFalse(store.clear(current));assertEquals(ArtistCatalogueObservationStorage.Read.Found(record(2)),store.read())
    }
    @Test fun corruptionIsNotSilentlyOverwrittenAndCanBeExplicitlyCleared() {
        val file=File(folder.root,"catalogue");file.writeText("corrupt");val store=ArtistCatalogueObservationStorage(file)
        val old=store.read();assertEquals(ArtistCatalogueObservationStorage.Read.Unreadable,old)
        assertFalse(store.save(old,record()));assertEquals("corrupt",file.readText())
        assertTrue(store.clear(old));assertEquals(ArtistCatalogueObservationStorage.Read.Missing,store.read())
    }
    @Test fun independentFromAuditHistory() {
        val file=File(folder.root,"catalogue");val store=ArtistCatalogueObservationStorage(file)
        val audit=ArtistBatchHistoryStorage(File(folder.root,"history"));val row=ArtistBatchHistory("d".repeat(64),1,ArtistBatchPhase.FINISHED,
            listOf(ArtistHistoryRow(ArtistBatchRowStatus.COMPLETE,ArtistBatchCoverage(true,true,true,true),null)))
        assertTrue(audit.save(row));assertTrue(store.save(store.read(),record()));assertTrue(store.clear(store.read()))
        assertEquals(ArtistBatchHistoryRead.Found(row),audit.read(row.key))
    }
}
