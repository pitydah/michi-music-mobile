package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistBulkPermissionRecord
import org.michimusic.data.artist.ArtistBulkReceiptRecord
import org.michimusic.data.artist.ArtistBulkSessionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** D24 integration tests for OpenCode: real Room, coordinator, no HTTP/Workers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistBulkNoIoCoordinatorRoomTest {
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private val t = 1_800_000_000_000L
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val snapshot = ArtistBulkReadSnapshot("lib", "source", 3, 5, 7)
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            ArtistEnrichmentCacheDatabase::class.java,
        ).build()
    }
    @After fun teardown() { db.close() }

    private suspend fun seed() {
        db.artistBulkSessionDao().createPrepared(
            ArtistBulkSessionRecord("s", "lib", "source", 3, 5, 7, t, t, receiptCount=2),
            listOf(a, b).mapIndexed { index, fp -> ArtistBulkReceiptRecord(
                "s", fp, "lib", "Artist-$index", "[\"album-$index\"]",
                "mbid-$index", "assoc-$index", updatedAtEpochMs=t,
            ) },
        )
        for ((index,fp) in listOf(a,b).withIndex()) {
            assertTrue(db.artistBulkSessionDao().storePermission(
                ArtistBulkPermissionRecord(
                    "s", fp, "permit-$index", "lib", "source", 3, 5, 7,
                    "Artist-$index", "mbid-$index", "assoc-$index",
                    issuedAtEpochMs=t+100, expiresAtEpochMs=t+300_100, updatedAtEpochMs=t+100,
                ), 0, t+100,
            ))
        }
    }
    @Test fun reservesOnlyOneInStableOrder() = runBlocking {
        seed()
        val coordinator = ArtistBulkNoIoCoordinator(
            ArtistBulkDurableSessionStore(db), ArtistBulkSnapshotReader { snapshot }, { t+101 },
        )
        val first = coordinator.reserveOneForReview("s")
        assertEquals(a, first?.fingerprint)
        assertEquals(1, db.artistBulkSessionDao().activeNoIoReservations())
        assertNull(coordinator.reserveOneForReview("s"))
        assertTrue(coordinator.releaseWithoutDispatch(first!!))
        val second = coordinator.reserveOneForReview("s")
        assertEquals(b, second?.fingerprint)
    }
    @Test fun changedRootFailsClosedBeforeClaim() = runBlocking {
        seed()
        var call = 0
        val reader = ArtistBulkSnapshotReader {
            call++
            if (call == 1) snapshot else snapshot.copy(rootEpoch=4)
        }
        val coordinator = ArtistBulkNoIoCoordinator(ArtistBulkDurableSessionStore(db), reader, { t+101 })
        assertNull(coordinator.reserveOneForReview("s"))
        assertEquals(0, db.artistBulkSessionDao().activeNoIoReservations())
    }
    @Test fun changedContextAfterClaimReleasesImmediately() = runBlocking {
        seed()
        var call = 0
        val reader = ArtistBulkSnapshotReader {
            call++
            if (call == 3) snapshot.copy(catalogRevision=6) else snapshot
        }
        val coordinator = ArtistBulkNoIoCoordinator(ArtistBulkDurableSessionStore(db),reader,{t+101})
        assertNull(coordinator.reserveOneForReview("s"))
        assertEquals(0, db.artistBulkSessionDao().activeNoIoReservations())
        assertEquals(ArtistBulkPermissionRecord.RELEASED_NO_IO,
            db.artistBulkSessionDao().getPermission("s",a)?.status)
    }
    @Test fun cancelledSessionCannotReserve() = runBlocking {
        seed()
        assertTrue(db.artistBulkSessionDao().cancelPrepared("s",0,t+101))
        val coordinator=ArtistBulkNoIoCoordinator(
            ArtistBulkDurableSessionStore(db),ArtistBulkSnapshotReader{snapshot},{t+102})
        assertNull(coordinator.reserveOneForReview("s"))
    }

    @Test fun d08HistoricalReceiptQueryIsReadOnlyIdempotentAndMarksUnattributedRows() = runBlocking {
        seed()
        val store = ArtistBulkDurableSessionStore(db)
        val beforeSession = db.artistBulkSessionDao().getSession("s")
        val beforePermissions = db.artistBulkSessionDao().listPermissions("s")
        val first = store.queryHistorical("lib")
        val second = store.queryHistorical("lib")
        assertEquals(first, second)
        val found = first as ArtistBulkLegacyQuery.Found
        assertEquals("s", found.session.sessionId)
        assertEquals(2, found.session.receipts.size)
        assertEquals(0, found.unattributedCount)
        assertEquals(beforeSession, db.artistBulkSessionDao().getSession("s"))
        assertEquals(beforePermissions, db.artistBulkSessionDao().listPermissions("s"))
        assertNull(store.latest("lib")?.let { it.takeIf { s -> s.mayExecute } })

        // A legacy row without an owner/context is visible only as non-actionable history.
        db.artistBulkSessionDao().insertSession(
            ArtistBulkSessionRecord("legacy-blank", "", "source", 3, 5, 7, t, t, receiptCount = 1),
        )
        val withUnattributed = store.queryHistorical("lib") as ArtistBulkLegacyQuery.Found
        assertEquals(1, withUnattributed.unattributedCount)
        assertEquals(ArtistBulkLegacyQuery.Unattributed(1), store.queryHistorical(""))
        assertEquals("legacy-blank", db.artistBulkSessionDao().getSession("legacy-blank")?.sessionId)

        // A malformed legacy session fails closed instead of becoming actionable history.
        db.artistBulkSessionDao().insertSession(
            ArtistBulkSessionRecord("legacy-broken", "broken", "source", 3, 5, 7, t, t, receiptCount = 1),
        )
        assertEquals(ArtistBulkLegacyQuery.Unreadable, store.queryHistorical("broken"))
    }

    private suspend fun seedSession(id: String, libraryId: String, createdAt: Long, fingerprints: List<String>) {
        db.artistBulkSessionDao().createPrepared(
            ArtistBulkSessionRecord(id, libraryId, "source", 3, 5, 7, createdAt, createdAt, receiptCount = fingerprints.size),
            fingerprints.mapIndexed { index, fingerprint ->
                ArtistBulkReceiptRecord(
                    id, fingerprint, libraryId, "Artist-$index", "[\"album-$index\"]",
                    "mbid-$index", "assoc-$index", updatedAtEpochMs = createdAt,
                )
            },
        )
    }

    @Test fun d08HistoricalHistoryIsPaginatedByExactOwnerAndKeepsCorruptRowsVisible() = runBlocking {
        seed()
        seedSession("s-new", "lib", t + 200, listOf("c".repeat(64)))
        seedSession("s-old", "lib", t - 100, listOf("d".repeat(64)))
        seedSession("other-lib", "other", t + 300, listOf("e".repeat(64)))
        db.artistBulkSessionDao().insertSession(
            ArtistBulkSessionRecord("s-corrupt", "lib", "source", 3, 5, 7, t - 50, t - 50, receiptCount = 1),
        )
        db.artistBulkSessionDao().insertSession(
            ArtistBulkSessionRecord("legacy-blank", "", "source", 3, 5, 7, t, t, receiptCount = 1),
        )
        val store = ArtistBulkDurableSessionStore(db)
        val ids = listOf("s", "s-new", "s-old", "other-lib", "s-corrupt", "legacy-blank")
        val beforeSessions = ids.associateWith { db.artistBulkSessionDao().getSession(it) }
        val beforeReceipts = ids.associateWith { db.artistBulkSessionDao().getReceipts(it) }

        val first = store.queryHistoricalPage("lib", pageSize = 2)
        assertEquals(listOf("s-new", "s"), first.entries.map { it.sessionId })
        assertTrue(first.entries.all { it is ArtistBulkHistoricalEntry.Valid })
        assertEquals("s", first.nextCursor?.sessionId)
        assertEquals(1, first.unattributedCount)
        assertTrue(first.entries.none { it.sessionId == "other-lib" })

        val second = store.queryHistoricalPage("lib", first.nextCursor, pageSize = 2)
        assertEquals(listOf("s-corrupt", "s-old"), second.entries.map { it.sessionId })
        assertTrue(second.entries.first() is ArtistBulkHistoricalEntry.Unreadable)
        assertTrue(second.entries.last() is ArtistBulkHistoricalEntry.Valid)
        assertNull(second.nextCursor)
        assertTrue(first.entries.map { it.sessionId }.intersect(second.entries.map { it.sessionId }.toSet()).isEmpty())

        assertTrue(store.queryHistoricalPage("SCOPE_ALL").entries.isEmpty())
        assertEquals(1, store.queryHistoricalPage("SCOPE_ALL").unattributedCount)
        assertEquals(beforeSessions, ids.associateWith { db.artistBulkSessionDao().getSession(it) })
        assertEquals(beforeReceipts, ids.associateWith { db.artistBulkSessionDao().getReceipts(it) })
    }
}
