package org.michimusic.mobile.artist

import android.content.Context
import android.os.Process
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import java.io.File
import java.io.IOException

/**
 * R514-AUD02 / M06 — Genuine two-PID Android process-death test (`am force-stop`)
 * covering durable `APPROVED` local-merge recovery and reversible undo reconciliation.
 *
 * Phase 1: `-e michiR514ProcessKill true -e michiR514ProcessKillPhase 1`
 * Kill externally: `adb shell am force-stop org.michimusic.mobile.debug`
 * Phase 2: `-e michiR514ProcessKill true -e michiR514ProcessKillPhase 2`
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR514ProcessKillLocalMergeAndroidTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "r514_m06_process_kill.db"
    private val libId = "lib-m06-pk"
    private val scopeKey = "one:$libId"

    private fun sentinelFile(): File = File(context.filesDir, "r514_m06_sentinel.txt")

    private fun openDb(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()

    @Test
    fun phase1_approveAndCrashBeforeBookkeeping() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            args.getString("michiR514ProcessKill") == "true" &&
                args.getString("michiR514ProcessKillPhase") == "1",
        )

        context.deleteDatabase(dbName)
        sentinelFile().delete()

        val db = openDb()
        try {
            val store = RoomArtistEnrichmentSelectionStore(db)
            val artStore = RoomArtistArtworkStore(db, context)
            val txBarrierHit = java.util.concurrent.atomic.AtomicBoolean(false)
            val coord = ArtistEnrichmentBatchCoordinator(
                database = db,
                selectionStore = store,
                artworkStore = artStore,
                afterLocalMergeBeforeBookkeeping = {
                    throw IOException("M06 simulated crash inside merge tx before bookkeeping")
                },
            ).also { c ->
                // R5.1.5 T14: Verify barrier executes strictly inside the open Room local-merge transaction.
                c.onLocalMergeInsideTransaction = {
                    assertTrue(
                        "T14 barrier must run inside an active Room transaction",
                        db.inTransaction(),
                    )
                    txBarrierHit.set(true)
                }
            }
            val perms = ArtistEnrichmentPermissions(
                allowIdentifyPending = false,
                allowSendTitlesForDisambiguation = false,
                allowBiography = false,
                allowPortrait = false,
                allowHero = false,
            )
            val snap = coord.startSession(
                scopeKey,
                ArtistEnrichmentRunMode.UNIFY,
                perms,
                listOf(
                    ArtistBatchSourceContext(libId, "Cafe M06", listOf("a1"), setOf("Re"), listOf("t1"), setOf("S1")),
                    ArtistBatchSourceContext(libId, "Café M06", listOf("a2"), setOf("Avalancha"), listOf("t2"), setOf("S2")),
                ),
            )
            val sid = snap.sessionId!!
            val propId = snap.localVariantProposals.single().unitId

            val crash = runCatching { coord.approveProposals(sid, setOf(propId)) }
            assertTrue("Expected simulated crash before bookkeeping", crash.isFailure)
            assertTrue("T14 inside-transaction barrier MUST have executed before abort", txBarrierHit.get())

            // Single-transaction guarantee: zero orphaned group or journal survived!
            assertTrue(db.artistIdentityDao().getGroups(libId).isEmpty())
            assertTrue(db.artistIdentityDao().getJournalForLibrary(libId).isEmpty())
            val unitAfterCrash = db.artistEnrichmentSessionDao().getUnit(sid, propId)!!
            assertEquals(ArtistEnrichmentUnitApproval.APPROVED.name, unitAfterCrash.approvalState)

            val pid = Process.myPid()
            sentinelFile().writeText("$sid\n$propId\n$pid")
        } finally {
            db.close()
        }
    }

    @Test
    fun phase2_reopenNewPidAndVerifyReconciledUndo() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            args.getString("michiR514ProcessKill") == "true" &&
                args.getString("michiR514ProcessKillPhase") == "2",
        )

        val sentinel = sentinelFile()
        assertTrue("Sentinel from M06 phase 1 must exist", sentinel.exists())
        val lines = sentinel.readLines()
        assertEquals(3, lines.size)
        val sid = lines[0]
        val propId = lines[1]
        val phase1Pid = lines[2].toInt()
        val currentPid = Process.myPid()
        assertNotEquals("M06 phase 2 MUST run in a new PID after am force-stop", phase1Pid, currentPid)

        val db = openDb()
        try {
            val store = RoomArtistEnrichmentSelectionStore(db)
            val artStore = RoomArtistArtworkStore(db, context)
            val coord = ArtistEnrichmentBatchCoordinator(
                database = db,
                selectionStore = store,
                artworkStore = artStore,
            )
            // Restore shows durable APPROVED unit with ZERO fake APPLIED/COMPLETED.
            val restored = coord.restoreSession(scopeKey)
            assertEquals(sid, restored.sessionId)
            val preResumeUnit = restored.units.single()
            assertEquals(ArtistEnrichmentUnitApproval.APPROVED, preResumeUnit.approvalState)
            assertNull(preResumeUnit.mergeJournalId)

            // Resume completes the persisted APPROVED merge ONCE without a second approval!
            val resumed = coord.resumeSession(sid)
            assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, resumed.status)
            val applied = resumed.units.single()
            assertEquals(ArtistEnrichmentUnitApproval.APPLIED, applied.approvalState)
            assertNotNull(applied.mergeJournalId)
            assertEquals(1, db.artistIdentityDao().getGroups(libId).size)
            assertEquals(1, db.artistIdentityDao().getJournalForLibrary(libId).size)

            // Reversible undo works cleanly after process restart.
            val undone = coord.undoLocalMerge(sid, propId)
            assertTrue("Expected Undone, got $undone", undone is ArtistUndoResult.Undone)
            val afterUndo = coord.restoreSession(scopeKey).units.single()
            assertEquals(ArtistEnrichmentUnitApproval.PENDING, afterUndo.approvalState)
            assertNull(afterUndo.mergeJournalId)
        } finally {
            db.close()
            sentinel.delete()
            context.deleteDatabase(dbName)
        }
    }
}
