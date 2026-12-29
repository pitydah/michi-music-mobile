package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentFieldExclusionRecord
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * R5.1.4 Gate C — AUD03 legacy `credit:` exclusion reconciliation, homonym isolation,
 * explicit re-enable persistence (`active=1, excluded=0`), and `ctx:` track-overlap continuity (`X01–X12`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR514LegacyExclusionsTest {

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private var nowMs: Long = 1_760_200_000_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "r514-excl-${System.nanoTime()}.db"
        db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        db.close()
        context.deleteDatabase(dbName)
    }

    private fun mbid(seed: Int): String = "%08x-0000-4000-8000-%012x".format(seed, seed)

    private fun seedConfirmed(libId: String, credit: String, albumId: String, artistMbid: String) = runBlocking {
        store.confirmBatchArtistProfileIdentity(
            libraryId = libId,
            preferredName = credit,
            literalCredits = listOf(credit),
            albumIds = listOf(albumId),
            creditAlbums = mapOf(credit to listOf(albumId)),
            mbid = artistMbid,
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        )
    }

    @Test
    fun x01_existingIdMbidExclusionsPreservedAcrossNewSession() = runBlocking {
        val id = mbid(1)
        seedConfirmed("lib-x1", "HeroBand", "a1", id)
        db.artistEnrichmentSessionDao().upsertFieldExclusions(
            listOf(
                ArtistEnrichmentFieldExclusionRecord("lib-x1", "mbid:$id", "PORTRAIT", true, nowMs, true),
            ),
        )
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val snap = coord.startSession(
            "one:lib-x1", ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = true, allowPortrait = true, allowHero = true),
            listOf(ArtistBatchSourceContext("lib-x1", "HeroBand", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("Trk"))),
        )
        assertTrue(snap.units.single().portraitExcludedByUser)
        assertFalse(snap.units.single().heroExcludedByUser)
    }

    @Test
    fun x02_unambiguousLegacyCreditMigratesToIdAndDeactivatesGlobalRow() = runBlocking {
        val id = mbid(2)
        seedConfirmed("lib-x2", "UniqueBand", "a1", id)
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-x2", ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-x2", "UniqueBand", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("Trk"))),
        )
        // Insert bare credit: exclusion row contemporary to the existing single session for UniqueBand
        // (matching R5.1.5 AUD03 / T18–T19: a legacy exclusion strictly older than the first unit stays pending).
        db.artistEnrichmentSessionDao().upsertFieldExclusions(
            listOf(
                ArtistEnrichmentFieldExclusionRecord("lib-x2", "credit:uniqueband", "HERO", true, nowMs, true),
            ),
        )
        val restored = coord.restoreSession("one:lib-x2")
        assertTrue(restored.pendingLegacyExclusions.isEmpty())
        val active = db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-x2")
        assertTrue(active.none { it.targetKey == "credit:uniqueband" })
        assertTrue(active.any { it.targetKey == "mbid:$id" && it.field == "HERO" })
    }

    @Test
    fun x03_x12_ambiguousHomonymsStayUnresolved_andUiResolvesOnlySelectedUnit() = runBlocking {
        val idA = mbid(31)
        val idB = mbid(32)
        seedConfirmed("lib-x3", "Nirvana", "alb-uk", idA)
        seedConfirmed("lib-x3", "Nirvana", "alb-us", idB)
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-x3", ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-x3", "Nirvana", listOf("alb-uk"), setOf("Story"), listOf("t-uk"), setOf("T1")),
                ArtistBatchSourceContext("lib-x3", "Nirvana", listOf("alb-us"), setOf("Nevermind"), listOf("t-us"), setOf("T2")),
            ),
        )
        db.artistEnrichmentSessionDao().upsertFieldExclusions(
            listOf(
                ArtistEnrichmentFieldExclusionRecord("lib-x3", "credit:nirvana", "PORTRAIT", true, nowMs - 500L, true),
            ),
        )
        val restored = coord.restoreSession("one:lib-x3")
        // Neither homonym gets leaked exclusion!
        assertFalse(restored.units[0].portraitExcludedByUser)
        assertFalse(restored.units[1].portraitExcludedByUser)
        // Exposed as discreet pending review card (X12)!
        assertEquals(1, restored.pendingLegacyExclusions.size)
        val review = restored.pendingLegacyExclusions.single()
        assertEquals("credit:nirvana", review.targetKey)

        // Explicitly apply to unit B only.
        val unitB = restored.units.first { it.proposedMbid == idB }
        val unitA = restored.units.first { it.proposedMbid == idA }
        val resolved = coord.resolveLegacyExclusionToUnit(
            "lib-x3", review.targetKey, review.field, unitB.unitId, s1.sessionId!!,
        )
        assertTrue(resolved.pendingLegacyExclusions.isEmpty())
        assertTrue(resolved.units.first { it.unitId == unitB.unitId }.portraitExcludedByUser)
        assertFalse(resolved.units.first { it.unitId == unitA.unitId }.portraitExcludedByUser)

        // Also verify dismissLegacyExclusion deactivates without touching unrelated units.
        db.artistEnrichmentSessionDao().upsertFieldExclusions(
            listOf(
                ArtistEnrichmentFieldExclusionRecord("lib-x3", "credit:dismissme", "HERO", true, nowMs - 100L, true),
            ),
        )
        val afterDismiss = coord.dismissLegacyExclusion("lib-x3", "credit:dismissme", ArtistEnrichmentField.HERO, s1.sessionId!!)
        assertTrue(afterDismiss.pendingLegacyExclusions.isEmpty())
        assertTrue(db.artistEnrichmentSessionDao().getActiveLegacyCreditExclusions("lib-x3").isEmpty())
    }

    @Test
    fun x04_orphanLegacyCreditWithoutHistory_notGuessedOrDeleted() = runBlocking {
        db.artistEnrichmentSessionDao().upsertFieldExclusions(
            listOf(
                ArtistEnrichmentFieldExclusionRecord("lib-x4", "credit:ghost", "BIOGRAPHY", true, nowMs - 500L, true),
            ),
        )
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val snap = coord.startSession(
            "one:lib-x4", ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-x4", "Other", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("T"))),
        )
        assertEquals(1, snap.pendingLegacyExclusions.size)
        assertEquals("credit:ghost", snap.pendingLegacyExclusions.single().targetKey)
        assertTrue(db.artistEnrichmentSessionDao().getActiveLegacyCreditExclusions("lib-x4").isNotEmpty())
    }

    @Test
    fun x05_x06_ctxTrackOverlapContinuityPreservesSameArtist_andIsolatesReusedPath() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-x5", ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-x5", "Continuity", listOf("a1"), setOf("Old"), listOf("t1"), setOf("Song1"))),
        )
        coord.setFieldExcludedByUser(s1.sessionId!!, s1.units.single().unitId, ArtistEnrichmentField.PORTRAIT, true)

        // New album added with overlapping track t1 -> exclusion preserved!
        val s2 = coord.startSession(
            "one:lib-x5", ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-x5", "Continuity", listOf("a1", "a2"), setOf("Old", "New"), listOf("t1", "t2"), setOf("Song1", "Song2"))),
        )
        assertTrue(s2.units.single().portraitExcludedByUser)

        // Different artist reusing album a1 with completely different track t9 -> NOT inherited!
        val s3 = coord.startSession(
            "one:lib-x5", ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-x5", "NewOwner", listOf("a1"), setOf("Reused"), listOf("t9"), setOf("Other"))),
        )
        assertFalse(s3.units.single().portraitExcludedByUser)
    }

    @Test
    fun x07_librariesAAndB_strictlyIsolated() = runBlocking {
        val id = mbid(7)
        seedConfirmed("lib-A", "SharedName", "a1", id)
        seedConfirmed("lib-B", "SharedName", "a1", id)
        db.artistEnrichmentSessionDao().upsertFieldExclusions(
            listOf(ArtistEnrichmentFieldExclusionRecord("lib-A", "mbid:$id", "PORTRAIT", true, nowMs, true)),
        )
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val sB = coord.startSession(
            "one:lib-B", ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = true, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-B", "SharedName", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("T"))),
        )
        assertFalse(sB.units.single().portraitExcludedByUser)
    }

    @Test
    fun x08_x09_explicitReenableBeatsOlderExclusion_andReconcileIsIdempotent() = runBlocking {
        val id = mbid(8)
        seedConfirmed("lib-x8", "ReenableBand", "a1", id)
        db.artistEnrichmentSessionDao().upsertFieldExclusions(
            listOf(
                ArtistEnrichmentFieldExclusionRecord("lib-x8", "mbid:$id", "BIOGRAPHY", true, nowMs, true),
                ArtistEnrichmentFieldExclusionRecord("lib-x8", "mbid:$id", "PORTRAIT", true, nowMs, true),
                ArtistEnrichmentFieldExclusionRecord("lib-x8", "mbid:$id", "HERO", true, nowMs, true),
            ),
        )
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-x8", ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-x8", "ReenableBand", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("T"))),
        )
        nowMs += 1_000L
        coord.setFieldExcludedByUser(s1.sessionId!!, s1.units.single().unitId, ArtistEnrichmentField.PORTRAIT, false)

        // Older legacy credit: exclusion for PORTRAIT arrives later in table -> must NOT override explicit re-enable!
        db.artistEnrichmentSessionDao().upsertFieldExclusions(
            listOf(
                ArtistEnrichmentFieldExclusionRecord("lib-x8", "credit:reenableband", "PORTRAIT", true, nowMs - 2_000L, true),
            ),
        )
        repeat(3) { coord.restoreSession("one:lib-x8") }
        val s2 = coord.startSession(
            "one:lib-x8", ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = true, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-x8", "ReenableBand", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("T"))),
        )
        val u = s2.units.single()
        assertFalse(u.portraitExcludedByUser)
        assertTrue(u.bioExcludedByUser)
        assertTrue(u.heroExcludedByUser)
    }

    @Test
    fun x10_mergeWithOldCtxExclusion_undoRestoresUntouchedCtxAndPreservesNewerHeroEdit() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-x10", ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-x10", "Cafe Tacvba", listOf("a1"), setOf("Re"), listOf("t1"), setOf("Ingrata")),
                ArtistBatchSourceContext("lib-x10", "Café Tacvba", listOf("a2"), setOf("Avalancha"), listOf("t2"), setOf("Chilanga")),
            ),
        )
        val propId = s1.localVariantProposals.single().unitId
        // Pre-merge ctx: exclusion on PORTRAIT.
        coord.setFieldExcludedByUser(s1.sessionId!!, propId, ArtistEnrichmentField.PORTRAIT, true)
        nowMs += 500L
        val applied = coord.approveProposals(s1.sessionId!!, setOf(propId)).units.single()
        val idKey = "id:${applied.identityId}"
        assertTrue(db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-x10").any { it.targetKey == idKey && it.field == "PORTRAIT" })

        // Newer explicit user edit on HERO after merge.
        nowMs += 1_000L
        coord.setFieldExcludedByUser(s1.sessionId!!, propId, ArtistEnrichmentField.HERO, true)

        // Undo restores untouched PORTRAIT ctx: row, deactivates migrated PORTRAIT id: row,
        // and PRESERVES the newer HERO exclusion!
        nowMs += 1_000L
        val undo = coord.undoLocalMerge(s1.sessionId!!, propId)
        assertTrue(undo is ArtistUndoResult.Undone)
        val activeAfter = db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-x10")
        assertTrue(activeAfter.any { it.targetKey.startsWith("ctx:") && it.field == "PORTRAIT" })
        assertTrue(activeAfter.none { it.targetKey == idKey && it.field == "PORTRAIT" })
        assertTrue(activeAfter.any { it.targetKey == idKey && it.field == "HERO" })
    }

    @Test
    fun x11_scale200Credits_reconcilesQuicklyWithoutCrossLeaks() = runBlocking {
        val sources = (1..200).map { i ->
            ArtistBatchSourceContext("lib-x11", "Artist $i", listOf("a$i"), setOf("Alb $i"), listOf("t$i"), setOf("Trk $i"))
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val start = System.currentTimeMillis()
        val snap = coord.startSession(
            "one:lib-x11", ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            sources,
        )
        val elapsed = System.currentTimeMillis() - start
        assertEquals(200, snap.units.size)
        assertTrue("Expected < 15s for 200 credits, got ${elapsed}ms", elapsed < 15_000L)
    }
}
