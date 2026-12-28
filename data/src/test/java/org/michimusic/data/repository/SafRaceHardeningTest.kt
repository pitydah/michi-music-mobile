package org.michimusic.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.CachedTrack
import org.michimusic.data.cache.EmbeddedTagEvidence
import org.michimusic.data.cache.LibraryEntity
import org.michimusic.data.cache.LibraryExclusionEntity
import org.michimusic.data.cache.LibraryTrackCrossRef
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.PlaylistHeaderEntity
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic real-Room concurrency & transactional tests for R23-AUD-01.
 * Zero `delay()` synchronization — uses explicit `CountDownLatch` barriers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SafRaceHardeningTest {

    private fun newDb(ctx: Context): MichiDatabase =
        Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun newRepo(db: MichiDatabase) = DefaultMusicLibraryRepository(
        libraryDao = db.libraryDao(),
        identityDao = db.trackIdentityDao(),
        locationDao = db.trackLocationDao(),
        membershipDao = db.libraryMembershipDao(),
    )

    private fun safTrack(id: String, sourceId: String, uri: String) = Track(
        id = id,
        title = id,
        artist = "Artist",
        source = TrackSource.LOCAL,
        sourceId = sourceId,
        filepath = uri,
    )

    @Test
    fun `suspended non-destructive SAF A write cannot resurrect rows after B commit and A cleanup`() = runBlocking {
        withTimeout(30_000L) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = newDb(ctx)
        val prefs = MusicRootPreferences(ctx.getSharedPreferences("r24_saf_race_${System.nanoTime()}", Context.MODE_PRIVATE))
        try {
            val musicRepo = newRepo(db)
            val safRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val srcA = "safroot_a"
            val srcB = "safroot_b"
            assertTrue(prefs.setCustomRoot(Uri.parse("content://example/tree/A"), "A", srcA))
            val stampA = prefs.currentRootStamp()

            val staleBatchGate = CountDownLatch(1)
            val releaseStale = CountDownLatch(1)
            val firstAuthCall = AtomicBoolean(false)

            val staleWriteJob = async(Dispatchers.IO) {
                musicRepo.reconcileLocalLibraryTracks(
                    tracks = listOf(safTrack("safroot_a_1", srcA, "content://saf/a/1")),
                    libraryId = libId,
                    origin = "SAF",
                    isFullSnapshot = false,
                    stillAuthorized = {
                        if (firstAuthCall.compareAndSet(false, true)) {
                            staleBatchGate.countDown()
                            releaseStale.await(5, TimeUnit.SECONDS)
                        }
                        prefs.currentRootStamp() == stampA
                    },
                )
            }

            assertTrue("Stale writer must pause before commit gate", staleBatchGate.await(5, TimeUnit.SECONDS))

            // Switch A -> B and clean A while stale writer is paused.
            MusicRootCommitGate.withCommitLock {
                assertTrue(prefs.setCustomRoot(Uri.parse("content://example/tree/B"), "B", srcB))
            }
            val stampB = prefs.currentRootStamp()
            val cleaned = safRepo.clearSourceWithAuthority(
                authority = SafSourceRemovalAuthority(
                    sourceId = srcA,
                    reason = SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                    accessStatus = SafSourceAccessStatus.REMOVED_AUTHORIZED,
                    expectedActiveSourceId = srcB,
                    expectedActiveRootStamp = stampB,
                ),
                stillAuthorized = { prefs.currentRootStamp() == stampB },
            )
            assertTrue(cleaned.isSuccess)

            releaseStale.countDown()
            val staleResult = withTimeout(5_000L) { staleWriteJob.await() }
            assertTrue("Stale writer must fail closed", staleResult.isFailure)
            assertTrue(staleResult.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
            assertTrue(db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF").isEmpty())
            assertTrue(db.trackLocationDao().getLocationsForTrack("safroot_a_1").isEmpty())
        } finally {
            db.close()
        }
        }
    }

    @Test
    fun `A-B-A rejects stale non-destructive batch from first generation of A`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = newDb(ctx)
        val prefs = MusicRootPreferences(ctx.getSharedPreferences("r24_aba_${System.nanoTime()}", Context.MODE_PRIVATE))
        try {
            val musicRepo = newRepo(db)
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val uriA = Uri.parse("content://example/tree/A")
            val uriB = Uri.parse("content://example/tree/B")
            assertTrue(prefs.setCustomRoot(uriA, "A", "safroot_a"))
            val stampA1 = prefs.currentRootStamp()

            assertTrue(prefs.setCustomRoot(uriB, "B", "safroot_b"))
            assertTrue(prefs.setCustomRoot(uriA, "A", "safroot_a"))
            val stampA2 = prefs.currentRootStamp()
            assertTrue(stampA2.epoch > stampA1.epoch)

            val res = musicRepo.reconcileLocalLibraryTracks(
                tracks = listOf(safTrack("safroot_a_old", "safroot_a", "content://saf/a/old")),
                libraryId = libId,
                origin = "SAF",
                isFullSnapshot = false,
                stillAuthorized = { prefs.currentRootStamp() == stampA1 },
            )
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
            assertTrue(db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `revocation mid-transaction rolls back non-destructive batch and SAF cleanup atomically`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = newDb(ctx)
        try {
            val musicRepo = newRepo(db)
            val safRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID

            // 1. Mid-transaction revocation in non-destructive batch rolls back all rows.
            val batchCalls = AtomicInteger(0)
            val batchRes = musicRepo.reconcileLocalLibraryTracks(
                tracks = (1..3).map { safTrack("safroot_rb_$it", "safroot_rb", "content://saf/rb/$it") },
                libraryId = libId,
                origin = "SAF",
                isFullSnapshot = false,
                stillAuthorized = { batchCalls.incrementAndGet() < 4 },
            )
            assertTrue(batchRes.isFailure)
            assertTrue(batchRes.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
            assertTrue(db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF").isEmpty())
            assertTrue(db.trackLocationDao().getLocationsForTrack("safroot_rb_1").isEmpty())

            // 2. Mid-transaction revocation in removeSafMembershipsAndClearSourceAtomic preserves cached_tracks + evidence + memberships.
            assertTrue(
                musicRepo.reconcileLocalLibraryTracks(
                    tracks = listOf(safTrack("safroot_old_1", "safroot_old", "content://saf/old/1")),
                    libraryId = libId,
                    origin = "SAF",
                ).isSuccess,
            )
            db.trackDao().insert(
                CachedTrack(
                    id = "safroot_old_1",
                    title = "Old",
                    artist = "Art",
                    album = "",
                    duration = 1000L,
                    filepath = "content://saf/old/1",
                    sourceId = "safroot_old",
                ),
            )
            db.trackDao().putTagEvidence(
                listOf(
                    EmbeddedTagEvidence(
                        sourceId = "safroot_old",
                        trackId = "safroot_old_1",
                        sizeBytes = 100L,
                        modifiedAt = 100L,
                        parserVersion = EmbeddedTagEvidence.CURRENT_PARSER_VERSION,
                        genre = "Rock",
                        genreValues = "Rock",
                        title = "Old",
                        artist = "Art",
                        album = "",
                        albumArtist = "",
                        trackNumber = 1,
                    ),
                ),
            )
            val cleanupCalls = AtomicInteger(0)
            val cleanupRes = safRepo.clearSourceWithAuthority(
                authority = SafSourceRemovalAuthority(
                    sourceId = "safroot_old",
                    reason = SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                    accessStatus = SafSourceAccessStatus.REMOVED_AUTHORIZED,
                    expectedActiveSourceId = "safroot_new",
                ),
                stillAuthorized = { cleanupCalls.incrementAndGet() < 5 },
            )
            assertTrue(cleanupRes.isFailure)
            assertTrue(cleanupRes.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
            // SQLite rolled back cleanly: evidence, cached_tracks, membership, and location all survive!
            assertEquals(1, db.trackDao().getTracksForSourceNow("safroot_old").size)
            assertEquals(1, db.trackDao().getTagEvidenceForSource("safroot_old").size)
            assertEquals(listOf("safroot_old_1"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            assertEquals(1, db.trackLocationDao().getLocationsForTrack("safroot_old_1").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `atomic SAF cleanup preserves LOCAL SYNCED other libraries favorites playlists exclusions identities and is idempotent`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = newDb(ctx)
        try {
            val musicRepo = newRepo(db)
            val safRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val srcA = "safroot_src_a"
            val srcB = "safroot_src_b"

            val localT = Track(id = "local_1", title = "L", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
            val syncedT = Track(id = "synced_1", title = "S", artist = "A", source = TrackSource.LOCAL, sourceId = "sync", filepath = "file:///sync/1")
            val oldSafT = safTrack("safroot_old_only", srcA, "content://saf/a/1")
            val sharedSafT = safTrack("safroot_shared", srcA, "content://saf/shared/1")

            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(localT), libId, origin = "LOCAL").isSuccess)
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(syncedT), libId, origin = "SYNCED").isSuccess)
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(oldSafT, sharedSafT), libId, origin = "SAF").isSuccess)

            // Another library holds oldSafT via a separate membership.
            db.libraryDao().insertLibraryIfAbsent(LibraryEntity("lib_custom_x", "X", "USER_CUSTOM", null, true))
            db.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib_custom_x", oldSafT.id, 1L, "SAF"))

            // Favorites, normalized playlist, and exclusion.
            val favRepo = DefaultFavoritesRepository(db.appDao())
            favRepo.addFavorite(oldSafT.id)
            db.normalizedPlaylistDao().insertHeader(PlaylistHeaderEntity(playlistId = "pl_1", name = "Fav Mix", libraryId = null, scope = "GLOBAL", createdAt = 1L, updatedAt = 1L))
            db.normalizedPlaylistDao().replacePlaylistEntries("pl_1", listOf(oldSafT.id, localT.id))
            db.libraryExclusionDao().hide(
                LibraryExclusionEntity(
                    sourceId = srcB,
                    trackId = sharedSafT.id,
                    guardFingerprint = "fp",
                    title = "SH",
                    artist = "A",
                    album = "",
                    createdAt = 1L,
                ),
            )

            db.trackDao().insertAll(
                listOf(
                    CachedTrack(id = oldSafT.id, title = "O", artist = "A", album = "", duration = 1000L, filepath = oldSafT.filepath, sourceId = srcA),
                    CachedTrack(id = sharedSafT.id, title = "SH", artist = "A", album = "", duration = 1000L, filepath = sharedSafT.filepath, sourceId = srcA),
                    CachedTrack(id = sharedSafT.id, title = "SH", artist = "A", album = "", duration = 1000L, filepath = sharedSafT.filepath, sourceId = srcB),
                ),
            )

            // First cleanup removes only oldSafT membership from lib_device_local and wipes srcA index.
            val auth = SafSourceRemovalAuthority(
                sourceId = srcA,
                reason = SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                accessStatus = SafSourceAccessStatus.REMOVED_AUTHORIZED,
                expectedActiveSourceId = srcB,
            )
            val first = safRepo.clearSourceWithAuthority(auth) { true }
            assertTrue(first.isSuccess)
            assertEquals(1, first.getOrThrow())
            assertTrue(db.trackDao().getTracksForSourceNow(srcA).isEmpty())
            assertEquals(1, db.trackDao().getTracksForSourceNow(srcB).size)
            assertEquals(listOf("local_1"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "LOCAL"))
            assertEquals(listOf("synced_1"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SYNCED"))
            assertEquals(listOf(sharedSafT.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            assertEquals(listOf(oldSafT.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin("lib_custom_x", "SAF"))
            assertNotNull(musicRepo.getTrackIdentity(oldSafT.id))
            assertTrue(favRepo.isFavorite(oldSafT.id))
            assertEquals(listOf(oldSafT.id, localT.id), db.normalizedPlaylistDao().getEntries("pl_1").map { it.trackId })
            assertEquals(1, db.libraryExclusionDao().forSource(srcB).size)
            assertEquals(1, db.trackLocationDao().getLocationsForTrack(sharedSafT.id).size)

            // Repeating completed cleanup is completely idempotent.
            val repeat = safRepo.clearSourceWithAuthority(auth) { true }
            assertTrue(repeat.isSuccess)
            assertEquals(0, repeat.getOrThrow())
        } finally {
            db.close()
        }
    }

    @Test
    fun `cancellation during cleanup throws CancellationException and leaves DB completely intact`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = newDb(ctx)
        try {
            val musicRepo = newRepo(db)
            val safRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(safTrack("safroot_c_1", "safroot_c", "content://saf/c/1")), libId, origin = "SAF").isSuccess)
            db.trackDao().insert(CachedTrack(id = "safroot_c_1", title = "C", artist = "A", album = "", duration = 1000L, filepath = "content://saf/c/1", sourceId = "safroot_c"))

            val calls = AtomicInteger(0)
            var caughtCancel = false
            try {
                safRepo.clearSourceWithAuthority(
                    authority = SafSourceRemovalAuthority(
                        sourceId = "safroot_c",
                        reason = SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                        accessStatus = SafSourceAccessStatus.REMOVED_AUTHORIZED,
                        expectedActiveSourceId = "safroot_d",
                    ),
                    stillAuthorized = {
                        if (calls.incrementAndGet() >= 4) throw CancellationException("cancelled")
                        true
                    },
                )
            } catch (_: CancellationException) {
                caughtCancel = true
            }
            assertTrue(caughtCancel)
            assertEquals(1, db.trackDao().getTracksForSourceNow("safroot_c").size)
            assertEquals(listOf("safroot_c_1"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `commit-phase revocation after 205 inserts and after SAF deletions rolls back real SQLite mutations`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = newDb(ctx)
        try {
            val musicRepo = newRepo(db)
            val safRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val tracks205 = (1..205).map { safTrack("safroot_big_$it", "safroot_big", "content://saf/big/$it") }

            // 1. Track every auth check; allow ALL writes across both 200+5 chunks and revoke ONLY at batch_transaction_commit.
            // Call sequence:
            //   1: pre-gate, 2: post-gate, 3: tx_start,
            //   4..5: identities chunks (200, 5), 6..7: locations chunks, 8..9: crossRefs chunks,
            //   10: batch_transaction_commit -> return false!
            val batchCalls = AtomicInteger(0)
            val batchRes = musicRepo.reconcileLocalLibraryTracks(
                tracks = tracks205,
                libraryId = libId,
                origin = "SAF",
                isFullSnapshot = false,
                stillAuthorized = { batchCalls.incrementAndGet() < 10 },
            )
            assertTrue(batchRes.isFailure)
            assertTrue(batchRes.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
            assertEquals(10, batchCalls.get())
            assertTrue("All 205 inserts must roll back on commit revocation", db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF").isEmpty())
            assertTrue(db.trackLocationDao().getLocationsForTrack("safroot_big_1").isEmpty())
            assertTrue(db.trackLocationDao().getLocationsForTrack("safroot_big_205").isEmpty())

            // 2. Now commit 1 row legitimately, then revoke at saf_atomic_cleanup_commit (AFTER delete + clearSourceWithEvidence!).
            val single = tracks205.first()
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(single), libId, origin = "SAF").isSuccess)
            db.trackDao().insert(CachedTrack(id = single.id, title = single.title, artist = "Art", album = "", duration = 1000L, filepath = single.filepath, sourceId = "safroot_big"))

            // Call sequence for removeSafMembershipsAndClearSourceAtomic (1 chunk):
            //   1: pre-gate, 2: post-gate, 3: saf_atomic_cleanup_start,
            //   4: saf_atomic_cleanup_batch, 5: saf_atomic_clear_source,
            //   6: saf_atomic_cleanup_commit -> return false!
            val cleanupCalls = AtomicInteger(0)
            val cleanupRes = safRepo.clearSourceWithAuthority(
                authority = SafSourceRemovalAuthority(
                    sourceId = "safroot_big",
                    reason = SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                    accessStatus = SafSourceAccessStatus.REMOVED_AUTHORIZED,
                    expectedActiveSourceId = "safroot_other",
                ),
                stillAuthorized = { cleanupCalls.incrementAndGet() < 6 },
            )
            assertTrue(cleanupRes.isFailure)
            assertTrue(cleanupRes.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
            assertEquals(6, cleanupCalls.get())
            // Real SQLite rollback restored cached_tracks, membership, AND location after they were deleted inside the txn!
            assertEquals(1, db.trackDao().getTracksForSourceNow("safroot_big").size)
            assertEquals(listOf(single.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            assertEquals(1, db.trackLocationDao().getLocationsForTrack(single.id).size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `R24_AUD_02 verified empty SAF snapshot prunes only stale SAF memberships and unverified or denied empty fails closed`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = newDb(ctx)
        try {
            val musicRepo = newRepo(db)
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val treeA = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AEmptyTest")
            val srcA = customRootSourceId(treeA)
            val mockCtx = io.mockk.mockk<Context>(relaxed = true)
            val mockResolver = io.mockk.mockk<android.content.ContentResolver>(relaxed = true)
            val grant = io.mockk.mockk<android.content.UriPermission>()
            io.mockk.every { grant.uri } returns treeA
            io.mockk.every { grant.isReadPermission } returns true
            io.mockk.every { mockCtx.contentResolver } returns mockResolver
            val grantedList = mutableListOf(grant)
            io.mockk.every { mockResolver.persistedUriPermissions } answers { grantedList }
            val safRepo = SafMediaRepository(mockCtx, db.trackDao(), musicLibraryRepository = musicRepo)

            val localT = Track(id = "local_keep", title = "L", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
            val syncedT = Track(id = "synced_keep", title = "S", artist = "A", source = TrackSource.LOCAL, sourceId = "sync", filepath = "file:///sync/1")
            val safT = safTrack("safroot_empty_1", srcA, "$treeA/doc/1")

            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(localT), libId, origin = "LOCAL").isSuccess)
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(syncedT), libId, origin = "SYNCED").isSuccess)
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(safT), libId, origin = "SAF").isSuccess)
            // Another library holds safT too
            db.libraryDao().insertLibraryIfAbsent(LibraryEntity("lib_other", "Other", "USER_CUSTOM", null, true))
            db.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib_other", safT.id, 1L, "SAF"))
            // Favorite + playlist reference
            val favRepo = DefaultFavoritesRepository(db.appDao())
            favRepo.addFavorite(safT.id)
            db.normalizedPlaylistDao().insertHeader(PlaylistHeaderEntity(playlistId = "pl_empty", name = "Mix", libraryId = null, scope = "GLOBAL", createdAt = 1L, updatedAt = 1L))
            db.normalizedPlaylistDao().replacePlaylistEntries("pl_empty", listOf(safT.id))
            // Index for srcA is now EMPTY (last file deleted & scanned cleanly)
            db.trackDao().replaceForSource(srcA, emptyList())

            // 1. Unverified empty snapshot MUST NOT prune!
            val unverified = safRepo.reconcileIndexedSource(
                sourceId = srcA,
                isFullSnapshot = true,
                verifiedEmptySnapshot = false,
                treeUriForPermissionCheck = treeA,
                stillAuthorized = { true },
            )
            assertTrue(unverified.isSuccess)
            assertEquals(listOf(safT.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))

            // 2. Revoked permission MUST fail closed without pruning!
            grantedList.clear()
            val denied = safRepo.reconcileIndexedSource(
                sourceId = srcA,
                isFullSnapshot = true,
                verifiedEmptySnapshot = true,
                treeUriForPermissionCheck = treeA,
                stillAuthorized = { true },
            )
            assertTrue(denied.isFailure)
            assertTrue(denied.exceptionOrNull() is SecurityException)
            assertEquals(listOf(safT.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))

            // 2b. Null treeUriForPermissionCheck MUST fail closed with SecurityException!
            val missingUri = safRepo.reconcileIndexedSource(
                sourceId = srcA,
                isFullSnapshot = true,
                verifiedEmptySnapshot = true,
                treeUriForPermissionCheck = null,
                stillAuthorized = { true },
            )
            assertTrue(missingUri.isFailure)
            assertTrue(missingUri.exceptionOrNull() is SecurityException)
            assertEquals(listOf(safT.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))

            // 3. Revoked stillAuthorized MUST fail closed without pruning!
            grantedList.add(grant)
            val revoked = safRepo.reconcileIndexedSource(
                sourceId = srcA,
                isFullSnapshot = true,
                verifiedEmptySnapshot = true,
                treeUriForPermissionCheck = treeA,
                stillAuthorized = { false },
            )
            assertTrue(revoked.isFailure)
            assertEquals(listOf(safT.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))

            // 4. Verified empty + permission held + stillAuthorized -> prunes ONLY lib_device_local SAF membership!
            val pruned = safRepo.reconcileIndexedSource(
                sourceId = srcA,
                isFullSnapshot = true,
                verifiedEmptySnapshot = true,
                treeUriForPermissionCheck = treeA,
                stillAuthorized = { true },
            )
            assertTrue(pruned.isSuccess)
            assertTrue(db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF").isEmpty())
            // Preserves LOCAL, SYNCED, other library, identity, favorite, playlist!
            assertEquals(listOf("local_keep"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "LOCAL"))
            assertEquals(listOf("synced_keep"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SYNCED"))
            assertEquals(listOf(safT.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin("lib_other", "SAF"))
            assertNotNull(musicRepo.getTrackIdentity(safT.id))
            assertTrue(favRepo.isFavorite(safT.id))
            assertEquals(listOf(safT.id), db.normalizedPlaylistDao().getEntries("pl_empty").map { it.trackId })
            // Verify repeating empty reconcile while lib_other still holds safT is idempotent and keeps lib_other.
            assertTrue(
                safRepo.reconcileIndexedSource(
                    sourceId = srcA,
                    isFullSnapshot = true,
                    verifiedEmptySnapshot = true,
                    treeUriForPermissionCheck = treeA,
                    stillAuthorized = { true },
                ).isSuccess,
            )
            assertEquals(listOf(safT.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin("lib_other", "SAF"))
            assertTrue(db.trackLocationDao().getLocationsForTrack(safT.id).isNotEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `R24_AUD_02 indexTree fails closed on EXTRA_ERROR EXTRA_LOADING and blank directory documentId`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = newDb(ctx)
        try {
            val treeA = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AExtrasTest")
            val mockCtx = io.mockk.mockk<Context>(relaxed = true)
            val mockResolver = io.mockk.mockk<android.content.ContentResolver>(relaxed = true)
            val grant = io.mockk.mockk<android.content.UriPermission>()
            io.mockk.every { grant.uri } returns treeA
            io.mockk.every { grant.isReadPermission } returns true
            io.mockk.every { mockCtx.contentResolver } returns mockResolver
            io.mockk.every { mockResolver.persistedUriPermissions } returns listOf(grant)
            val safRepo = SafMediaRepository(mockCtx, db.trackDao(), musicLibraryRepository = newRepo(db))

            val cols = arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                android.provider.DocumentsContract.Document.COLUMN_SIZE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )

            // Use answers() returning a fresh cursor for each query so readableDisplayNameOrNull()
            // never consumes/closes the cursor returned to the child-traversal query.
            val errBundle = android.os.Bundle().apply { putString(android.provider.DocumentsContract.EXTRA_ERROR, "I/O error") }
            val loadingBundle = android.os.Bundle().apply { putBoolean(android.provider.DocumentsContract.EXTRA_LOADING, true) }
            val rootDocId = android.provider.DocumentsContract.getTreeDocumentId(treeA)
            val childUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeA, rootDocId)

            // 1. EXTRA_ERROR in cursor extras -> TreeIndexResult.Failed
            io.mockk.every { mockResolver.query(any(), any(), any(), any(), any()) } answers {
                val uri = firstArg<Uri>()
                android.database.MatrixCursor(cols).apply {
                    if (uri == childUri) extras = errBundle
                }
            }
            val errRes = safRepo.indexTree(treeA)
            assertTrue("Expected Failed on EXTRA_ERROR, got $errRes", errRes is TreeIndexResult.Failed)

            // 2. EXTRA_LOADING = true in cursor extras -> TreeIndexResult.Failed
            io.mockk.every { mockResolver.query(any(), any(), any(), any(), any()) } answers {
                val uri = firstArg<Uri>()
                android.database.MatrixCursor(cols).apply {
                    if (uri == childUri) extras = loadingBundle
                }
            }
            val loadRes = safRepo.indexTree(treeA)
            assertTrue("Expected Failed on EXTRA_LOADING, got $loadRes", loadRes is TreeIndexResult.Failed)

            // 3. Directory row with blank documentId -> TreeIndexResult.Failed
            io.mockk.every { mockResolver.query(any(), any(), any(), any(), any()) } answers {
                val uri = firstArg<Uri>()
                android.database.MatrixCursor(cols).apply {
                    if (uri == childUri) {
                        addRow(arrayOf("", "BrokenDir", android.provider.DocumentsContract.Document.MIME_TYPE_DIR, 0L, 0L))
                    }
                }
            }
            val blankRes = safRepo.indexTree(treeA)
            assertTrue("Expected Failed on blank dir documentId, got $blankRes", blankRes is TreeIndexResult.Failed)

            // 4. Audio row with blank/null documentId -> TreeIndexResult.Failed (cannot masquerade as verified empty)
            io.mockk.every { mockResolver.query(any(), any(), any(), any(), any()) } answers {
                val uri = firstArg<Uri>()
                android.database.MatrixCursor(cols).apply {
                    if (uri == childUri) {
                        addRow(arrayOf("", "track.flac", "audio/flac", 1024L, 1L))
                    }
                }
            }
            val blankAudioRes = safRepo.indexTree(treeA)
            assertTrue("Expected Failed on blank audio documentId, got $blankAudioRes", blankAudioRes is TreeIndexResult.Failed)
        } finally {
            db.close()
        }
    }
}
