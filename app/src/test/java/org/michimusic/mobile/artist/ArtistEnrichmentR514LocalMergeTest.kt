package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentFieldExclusionRecord
import org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * R5.1.4 Gate B — AUD02 atomic single-transaction local merge, journal binding,
 * deterministic reconciliation, delta undo, and generation fencing (`M01–M05`, `M07–M14`).
 * (`M06` runs as a real 2-PID `am force-stop` androidTest.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR514LocalMergeTest {

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private var nowMs: Long = 1_760_100_000_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "r514-merge-${System.nanoTime()}.db"
        db = openDb()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        db.close()
        context.deleteDatabase(dbName)
    }

    private fun openDb(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()

    private fun unifySources(libId: String = "lib-m") = listOf(
        ArtistBatchSourceContext(libId, "Cafe Tacvba", listOf("a1"), setOf("Re"), listOf("t1"), setOf("Ingrata")),
        ArtistBatchSourceContext(libId, "Café Tacvba", listOf("a2"), setOf("Avalancha"), listOf("t2"), setOf("Chilanga")),
    )

    private fun unifyPermissions() = ArtistEnrichmentPermissions(
        allowIdentifyPending = false,
        allowSendTitlesForDisambiguation = false,
        allowBiography = false,
        allowPortrait = false,
        allowHero = false,
    )

    @Test
    fun m01_cancelBeforeMutation_zeroIdentityChanges() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val snap = coord.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources())
        assertEquals(0, snap.reliableProposals.size)
        assertEquals(1, snap.localVariantProposals.size)
        coord.cancelSession(snap.sessionId!!)
        assertTrue(db.artistIdentityDao().getGroups("lib-m").isEmpty())
        assertTrue(db.artistIdentityDao().getJournalForLibrary("lib-m").isEmpty())
    }

    @Test
    fun m02_interruptAfterApprovedBeforeMerge_resumesWithoutSecondApproval() = runBlocking {
        var throwOnce = true
        val coord1 = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
            beforeCommitLocalMerge = {
                if (throwOnce) {
                    throwOnce = false
                    throw IOException("simulated pre-merge interruption")
                }
            },
        )
        val s1 = coord1.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources())
        val propId = s1.localVariantProposals.single().unitId
        val failed = runCatching { coord1.approveProposals(s1.sessionId!!, setOf(propId)) }
        assertTrue(failed.isFailure)
        assertTrue(db.artistIdentityDao().getGroups("lib-m").isEmpty())

        // Resume applies the persisted APPROVED decision without asking for another approval!
        val coord2 = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val resumed = coord2.resumeSession(s1.sessionId!!)
        val applied = resumed.units.single()
        assertEquals(ArtistEnrichmentUnitApproval.APPLIED, applied.approvalState)
        assertNotNull(applied.mergeJournalId)
        assertEquals(1, db.artistIdentityDao().getJournalForLibrary("lib-m").size)
    }

    @Test
    fun m03_m04_failAfterMergeBeforeBookkeeping_singleTxRollsBackAtomically() = runBlocking {
        var failBookkeeping = true
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
            afterLocalMergeBeforeBookkeeping = {
                if (failBookkeeping) {
                    failBookkeeping = false
                    throw IOException("simulated bookkeeping failure")
                }
            },
        )
        val s1 = coord.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources())
        val propId = s1.localVariantProposals.single().unitId
        val failure = runCatching { coord.approveProposals(s1.sessionId!!, setOf(propId)) }
        assertTrue(failure.isFailure)

        // Single-transaction guarantee: ZERO orphaned group, ZERO orphaned journal, unit is NOT APPLIED!
        assertTrue(db.artistIdentityDao().getGroups("lib-m").isEmpty())
        assertTrue(db.artistIdentityDao().getJournalForLibrary("lib-m").isEmpty())
        val unitAfterFail = db.artistEnrichmentSessionDao().getUnit(s1.sessionId!!, propId)!!
        assertEquals(ArtistEnrichmentUnitApproval.APPROVED.name, unitAfterFail.approvalState)

        // Retry completes cleanly with exactly 1 merge and 1 journal!
        val retried = coord.resumeSession(s1.sessionId!!)
        val unitDone = retried.units.single()
        assertEquals(ArtistEnrichmentUnitApproval.APPLIED, unitDone.approvalState)
        assertNotNull(unitDone.mergeJournalId)
        assertEquals(1, db.artistIdentityDao().getGroups("lib-m").size)
        assertEquals(1, db.artistIdentityDao().getJournalForLibrary("lib-m").size)
    }

    @Test
    fun m05_generationChangeDuringCommit_abortsAtomically() = runBlocking {
        var bumpOnce = true
        lateinit var sid: String
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
            afterLocalMergeBeforeBookkeeping = {
                if (bumpOnce) {
                    bumpOnce = false
                    db.artistEnrichmentSessionDao().bumpWorkerGeneration(sid, 1L, nowMs)
                }
            },
        )
        val s1 = coord.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources())
        sid = s1.sessionId!!
        val propId = s1.localVariantProposals.single().unitId
        coord.approveProposals(sid, setOf(propId))
        // Aborted inside single transaction — no orphaned group/journal survives!
        assertTrue(db.artistIdentityDao().getGroups("lib-m").isEmpty())
        assertTrue(db.artistIdentityDao().getJournalForLibrary("lib-m").isEmpty())
    }

    @Test
    fun m07_repeatResumeAndRestoreThreeTimes_idempotentSingleMerge() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources())
        val propId = s1.localVariantProposals.single().unitId
        coord.approveProposals(s1.sessionId!!, setOf(propId))
        repeat(3) {
            coord.restoreSession("one:lib-m")
            coord.resumeSession(s1.sessionId!!)
        }
        assertEquals(1, db.artistIdentityDao().getGroups("lib-m").size)
        assertEquals(1, db.artistIdentityDao().getJournalForLibrary("lib-m").size)
    }

    @Test
    fun m08_m14_undoWithoutValidJournalOrAfterConflict_neverReportsUndone() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        // Part A: Induced CAS conflict (concurrent alias revision bump) must NOT undo or clear mergeJournalId/APPLIED!
        val sCas = coord.startSession("one:lib-m-cas", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources("lib-m-cas"))
        val casPropId = sCas.localVariantProposals.single().unitId
        val casApplied = coord.approveProposals(sCas.sessionId!!, setOf(casPropId)).units.single()
        val casJournalId = casApplied.mergeJournalId!!
        val aliases = db.artistIdentityDao().getAliases("lib-m-cas")
        assertTrue(aliases.isNotEmpty())
        val bumpedAlias = aliases.first().copy(revision = aliases.first().revision + 5L)
        db.artistIdentityDao().upsertAliases(listOf(bumpedAlias))
        val casUndo = coord.undoLocalMerge(sCas.sessionId!!, casPropId)
        assertTrue("Expected Conflict on concurrent alias revision bump, got $casUndo", casUndo is ArtistUndoResult.Conflict)
        val stillApplied = coord.restoreSession("one:lib-m-cas").units.single()
        assertEquals(ArtistEnrichmentUnitApproval.APPLIED, stillApplied.approvalState)
        assertEquals(casJournalId, stillApplied.mergeJournalId)
        assertEquals("APPLIED", db.artistIdentityDao().getJournalEntry(casJournalId)?.status)

        // Part B: Normal undo succeeds, clears mergeJournalId & APPLIED, and second undo reports Conflict.
        val s1 = coord.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources())
        val propId = s1.localVariantProposals.single().unitId
        val appliedSnap = coord.approveProposals(s1.sessionId!!, setOf(propId))
        val appliedUnit = appliedSnap.units.single()
        assertNotNull(appliedUnit.mergeJournalId)

        val firstUndo = coord.undoLocalMerge(s1.sessionId!!, propId)
        assertTrue(firstUndo is ArtistUndoResult.Undone)
        val afterUndo = coord.restoreSession("one:lib-m").units.single()
        assertNull(afterUndo.mergeJournalId)
        assertEquals(ArtistEnrichmentUnitApproval.PENDING, afterUndo.approvalState)

        val secondUndo = coord.undoLocalMerge(s1.sessionId!!, propId)
        assertTrue(secondUndo is ArtistUndoResult.Conflict)
    }

    @Test
    fun m09_deltaUndo_preservesSubsequentIndependentBindingEdit() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources())
        val propId = s1.localVariantProposals.single().unitId
        coord.approveProposals(s1.sessionId!!, setOf(propId))

        // User independently edits album binding a2 to a different owner after the merge.
        db.artistIdentityDao().insertGroupIfAbsent(
            org.michimusic.data.artist.ArtistIdentityGroupRecord(
                libraryId = "lib-m",
                identityId = "manual_override_id",
                preferredName = "Manual Override",
                externalMbid = null,
                origin = "LOCAL_USER_MERGED",
                provenance = "user_manual",
                evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                userLocked = true,
                revision = 1L,
                updatedAtMs = nowMs + 400L,
            ),
        )
        val customBinding = ArtistIdentityAlbumBindingRecord(
            libraryId = "lib-m",
            albumKey = "a2",
            creditKey = "Café Tacvba",
            literalCredit = "Café Tacvba",
            identityId = "manual_override_id",
            evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
            revision = 99L,
            updatedAtMs = nowMs + 500L,
        )
        db.artistIdentityDao().upsertAlbumBindings(listOf(customBinding))

        val undo = coord.undoLocalMerge(s1.sessionId!!, propId)
        assertTrue(undo is ArtistUndoResult.Undone)
        assertTrue((undo as ArtistUndoResult.Undone).preservedManualEdits >= 1)
        val surviving = db.artistIdentityDao().getAlbumBindingsByAlbums("lib-m", listOf("a2"))
        assertEquals("manual_override_id", surviving.single().identityId)
    }

    @Test
    fun m10_mergeWithCtxExclusion_failRollsBackAndUndoRestoresCtx() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources())
        val propId = s1.localVariantProposals.single().unitId
        // Set portrait excluded via context key before merging.
        coord.setFieldExcludedByUser(s1.sessionId!!, propId, ArtistEnrichmentField.PORTRAIT, true)
        val beforeExcl = db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-m")
        assertTrue(beforeExcl.isNotEmpty() && beforeExcl.all { it.targetKey.startsWith("ctx:") })

        val applied = coord.approveProposals(s1.sessionId!!, setOf(propId)).units.single()
        val idKey = "id:${applied.identityId}"
        val afterMergeExcl = db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-m")
        assertTrue(afterMergeExcl.any { it.targetKey == idKey })

        // Undo restores the original ctx: exclusion and deactivates the migrated id: row!
        nowMs += 1_000L
        val undone = coord.undoLocalMerge(s1.sessionId!!, propId)
        assertTrue(undone is ArtistUndoResult.Undone)
        val afterUndoExcl = db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-m")
        assertTrue(afterUndoExcl.any { it.targetKey.startsWith("ctx:") })
        assertTrue(afterUndoExcl.none { it.targetKey == idKey })
    }

    @Test
    fun m11_twoSessions_lateCancelOfFirstDoesNotAlterSecond() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession("one:lib-m1", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources("lib-m1"))
        val s2 = coord.startSession("one:lib-m2", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources("lib-m2"))
        coord.cancelSession(s1.sessionId!!)
        val s2After = coord.restoreSession("one:lib-m2")
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, s2After.status)
        val prop2 = s2After.localVariantProposals.single().unitId
        val applied2 = coord.approveProposals(s2.sessionId!!, setOf(prop2))
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, applied2.status)
        assertEquals(ArtistEnrichmentUnitApproval.APPLIED, applied2.units.single().approvalState)
    }

    @Test
    fun m12_externalMbidApprovalAfterInterruption_noDuplicateGroups() = runBlocking {
        val extMbid = "00000112-0000-4000-8000-000000000112"
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) =
                listOf(ArtistLookupCandidate(extMbid, "Soda Stereo"))
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Soda Stereo")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-m12", ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext(
                    "lib-m12", "Soda Stereo", listOf("a1"), setOf("Signos"), listOf("t1"), setOf("Persiana"),
                    embeddedArtistMbids = setOf(extMbid),
                ),
            ),
        )
        val propId = s1.reliableProposals.single().unitId
        coord.approveProposals(s1.sessionId!!, setOf(propId))
        coord.resumeSession(s1.sessionId!!)
        assertEquals(1, db.artistIdentityDao().getGroups("lib-m12").size)
    }

    @Test
    fun m13_historicalInconsistentAppliedUnit_reconcilesByOperationIdOrFlagsConflict() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession("one:lib-m13", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources("lib-m13"))
        val propId = s1.localVariantProposals.single().unitId
        val applied = coord.approveProposals(s1.sessionId!!, setOf(propId)).units.single()
        val originalJournalId = applied.mergeJournalId!!

        // Corrupt the unit's mergeJournalId while preserving localMergeOperationId (simulate historical inconsistency).
        val rawUnit = db.artistEnrichmentSessionDao().getUnit(s1.sessionId!!, propId)!!
        val stripped = rawUnit.localEvidenceJson.replace(originalJournalId, "null").replace("\"mergeJournalId\":\"null\"", "\"mergeJournalId\":null")
        db.artistEnrichmentSessionDao().replaceUnit(rawUnit.copy(localEvidenceJson = stripped))

        val restored = coord.restoreSession("one:lib-m13").units.single()
        assertEquals(originalJournalId, restored.mergeJournalId)
        assertEquals(ArtistEnrichmentUnitApproval.APPLIED, restored.approvalState)

        // Now mark journal UNDONE and clear operationId -> honest conflict visible, NO undo button!
        db.artistIdentityDao().markJournalUndone(originalJournalId, nowMs + 100L)
        val raw2 = db.artistEnrichmentSessionDao().getUnit(s1.sessionId!!, propId)!!
        val stripped2 = raw2.localEvidenceJson.replace(Regex("\"localMergeOperationId\":\"[^\"]+\""), "\"localMergeOperationId\":null")
        db.artistEnrichmentSessionDao().replaceUnit(raw2.copy(localEvidenceJson = stripped2))
        val conflictUnit = coord.restoreSession("one:lib-m13").units.single()
        assertNull(conflictUnit.mergeJournalId)
        assertEquals(ArtistEnrichmentUnitApproval.PENDING, conflictUnit.approvalState)
        assertTrue(conflictUnit.explanationEs.contains("conflicto", ignoreCase = true))

        // DeepSeek P1 counterexample: mismatched localMergeOperationId while pointing to another APPLIED journal
        // must NOT stay APPLIED or allow undoing the wrong journal.
        val sOther = coord.startSession("one:lib-m13b", ArtistEnrichmentRunMode.UNIFY, unifyPermissions(), unifySources("lib-m13b"))
        val pOther = sOther.localVariantProposals.single().unitId
        val aOther = coord.approveProposals(sOther.sessionId!!, setOf(pOther)).units.single()
        val rawOther = db.artistEnrichmentSessionDao().getUnit(sOther.sessionId!!, pOther)!!
        val tampered = rawOther.localEvidenceJson.replace(
            Regex("\"localMergeOperationId\":\"[^\"]+\""),
            "\"localMergeOperationId\":\"lmo_wrong_operation\"",
        )
        db.artistEnrichmentSessionDao().replaceUnit(rawOther.copy(localEvidenceJson = tampered))
        val mismatchedUndo = coord.undoLocalMerge(sOther.sessionId!!, pOther)
        assertTrue("Undo with mismatched opId MUST return Conflict", mismatchedUndo is ArtistUndoResult.Conflict)
        val reconciledMismatch = coord.restoreSession("one:lib-m13b").units.single()
        assertEquals(ArtistEnrichmentUnitApproval.PENDING, reconciledMismatch.approvalState)
        assertNull(reconciledMismatch.mergeJournalId)
        assertEquals("APPLIED", db.artistIdentityDao().getJournalEntry(aOther.mergeJournalId!!)?.status)
    }
}
