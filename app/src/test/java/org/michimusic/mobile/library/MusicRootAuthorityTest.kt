package org.michimusic.mobile.library

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.CachedTrack
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.DefaultMusicLibraryRepository
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MusicRoot
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.data.repository.MusicRootType
import org.michimusic.data.repository.SafMediaRepository
import org.michimusic.data.repository.SafSourceAccessStatus
import org.michimusic.data.repository.SafSourceRemovalReason
import org.michimusic.data.repository.TreeIndexResult
import org.michimusic.data.repository.customRootSourceId
import org.michimusic.player.AudioController
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class MusicRootAuthorityTest {
    private val tree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMusic")

    private fun authority(
        prefs: MusicRootPreferences,
        saf: SafMediaRepository,
        local: LocalMediaRepository = mockk(relaxed = true),
        audio: AudioController = mockk(relaxed = true),
    ) = MusicRootAuthority(prefs, saf, local, audio)

    @Test
    fun staleCollectionConfirmationNeverWritesAgainstSameSourceAtNewRevision() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        every { prefs.currentRoot() } returns MusicRoot.Default
        val selection = listOf(org.michimusic.data.repository.LocalVisibilitySelection.capture(
            org.michimusic.core.models.Track(id = "a", title = "A", filepath = "content://music/a")))
        val source = "mediastore:external_primary:Music"
        coEvery { local.hideSelectionFromCurrentLibrary(selection, source) } returns
            org.michimusic.data.repository.LocalVisibilityBatchResult.Hidden(1)
        val manager = authority(prefs, saf, local)
        val originalRevision = manager.revision.value
        assertTrue(manager.hideLocalSelection(selection, source, originalRevision) is
            org.michimusic.data.repository.LocalVisibilityBatchResult.Hidden)
        assertEquals(originalRevision + 1L, manager.revision.value)
        assertTrue(manager.hideLocalSelection(selection, source, originalRevision) is
            org.michimusic.data.repository.LocalVisibilityBatchResult.Rejected)
        coVerify(exactly = 1) { local.hideSelectionFromCurrentLibrary(selection, source) }
    }

    @Test
    fun creatingFolderFromDefaultMusicNeverCallsTheSafProvider() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        every { prefs.currentRoot() } returns MusicRoot.Default
        val result = authority(prefs, saf).createSubfolder("Rock", tree.toString())
        assertEquals(
            org.michimusic.data.repository.MusicFolderCreationResult.PermissionDenied,
            result,
        )
        coVerify(exactly = 0) { saf.createRootSubfolder(any(), any()) }
    }

    @Test
    fun writeGrantCannotBeCapturedForAnotherSelectedTree() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        every { prefs.currentRoot() } returns MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = tree.toString(),
            sourceId = customRootSourceId(tree),
        )
        val other = Uri.parse(
            "content://com.android.externalstorage.documents/tree/primary%3AElsewhere",
        )
        assertFalse(authority(prefs, saf).enableWriteForSelectedRoot(other))
        verify(exactly = 0) { saf.takePersistableWritePermission(any()) }
    }

    @Test
    fun createSubfolderRejectsStaleDialogRootAfterLibrarySwitch() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        every { prefs.currentRoot() } returns MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = tree.toString(),
            sourceId = customRootSourceId(tree),
        )
        val old = "content://com.android.externalstorage.documents/tree/primary%3AOld"
        val result = authority(prefs, saf).createSubfolder("Jazz", old)
        assertTrue(result is org.michimusic.data.repository.MusicFolderCreationResult.Failed)
        coVerify(exactly = 0) { saf.createRootSubfolder(any(), any()) }
    }

    @Test
    fun createSubfolderPassesOnlyTheConfirmedCustomRoot() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        every { prefs.currentRoot() } returns MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = tree.toString(),
            sourceId = customRootSourceId(tree),
        )
        coEvery { saf.createRootSubfolder(tree, "Jazz") } returns
            org.michimusic.data.repository.MusicFolderCreationResult.Created("Jazz")
        val result = authority(prefs, saf).createSubfolder("Jazz", tree.toString())
        assertEquals(
            org.michimusic.data.repository.MusicFolderCreationResult.Created("Jazz"),
            result,
        )
        coVerify(exactly = 1) { saf.createRootSubfolder(tree, "Jazz") }
    }

    @Test
    fun scanFailureLeavesThePreviousRootAndCatalogUntouched() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        val audio = mockk<AudioController>(relaxed = true)
        every { prefs.currentRoot() } returns MusicRoot.Default
        coEvery { saf.indexTree(tree, any(), any(), false, any()) } returns TreeIndexResult.Failed("provider failed")

        val result = authority(prefs, saf, audio = audio)
            .apply(MusicRootSelection.CustomTree(tree))

        assertFalse(result.success)
        assertEquals(MusicRoot.Default, result.root)
        verify(exactly = 0) { prefs.saveRoot(any()) }
        verify(exactly = 0) { audio.clearQueue() }
    }

    @Test
    fun persistenceFailureDropsTheStagedSourceAndKeepsTheOldRoot() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        val audio = mockk<AudioController>(relaxed = true)
        val sourceId = customRootSourceId(tree)
        every { prefs.currentRoot() } returns MusicRoot.Default
        every { prefs.currentRootStamp() } returns MusicRootStamp("device_music_root", 1L)
        every { prefs.currentRootAndStamp() } returns (MusicRoot.Default to MusicRootStamp("device_music_root", 1L))
        every { prefs.saveRootWithSafState(any(), any(), any(), any(), any()) } returns false
        every { prefs.savePendingSafCleanups(any()) } returns true
        coEvery { saf.indexTree(tree, any(), any(), false, any()) } returns TreeIndexResult.Success(tree, sourceId, "Mi música", 1)
        coEvery { saf.clearSourceWithAuthority(any(), any()) } returns Result.success(0)
        val authority = authority(prefs, saf, local, audio)

        val result = authority.apply(MusicRootSelection.CustomTree(tree))

        assertFalse(result.success)
        assertEquals(MusicRootError.SAVE_FAILED, result.error)
        coVerify {
            saf.clearSourceWithAuthority(
                match {
                    it.sourceId == sourceId &&
                        it.reason == SafSourceRemovalReason.STAGED_ROLLBACK &&
                        it.accessStatus == SafSourceAccessStatus.REMOVED_AUTHORIZED
                },
                any(),
            )
        }
        verify(exactly = 0) { audio.clearQueue() }
    }

    @Test
    fun confirmedCustomRootActivatesNewSourceAndClearsLocalQueue() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        val audio = mockk<AudioController>(relaxed = true)
        val sourceId = customRootSourceId(tree)
        every { prefs.currentRoot() } returns MusicRoot.Default
        every { prefs.saveRootWithSafState(any(), any(), any(), any(), any()) } returns true
        every { prefs.savePendingSafReconcileState(any()) } returns true
        coEvery { saf.indexTree(tree, any(), any(), false, any()) } returns TreeIndexResult.Success(tree, sourceId, "Mi música", 4)
        coEvery { saf.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } returns Result.success(4)

        val result = authority(prefs, saf, local, audio)
            .apply(MusicRootSelection.CustomTree(tree))

        assertTrue(result.success)
        assertEquals(4, result.trackCount)
        assertEquals(sourceId, result.root.sourceId)
        verify { audio.clearQueue() }
        coVerify { local.invalidateCache() }
    }

    @Test
    fun deferredWizardCommitDoesNotTouchPlaybackUntilActivation() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        val audio = mockk<AudioController>(relaxed = true)
        val sourceId = customRootSourceId(tree)
        every { prefs.currentRoot() } returns MusicRoot.Default
        every { prefs.saveRootWithSafState(any(), any(), any(), any(), any()) } returns true
        every { prefs.savePendingSafReconcileState(any()) } returns true
        coEvery { saf.indexTree(tree, any(), any(), false, any()) } returns TreeIndexResult.Success(tree, sourceId, "Mi música", 2)
        coEvery { saf.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } returns Result.success(2)
        val authority = authority(prefs, saf, local, audio)

        val result = authority.apply(MusicRootSelection.CustomTree(tree), clearPlayback = false)

        assertTrue(result.success)
        verify(exactly = 0) { audio.clearQueue() }
        coVerify(exactly = 0) { saf.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) }
        authority.activate(result)
        verify(exactly = 1) { audio.clearQueue() }
        coVerify(exactly = 1) { saf.reconcileIndexedSource(sourceId, any(), true, false, any(), any()) }
        coVerify { local.invalidateCache() }
    }

    @Test
    fun failedOnboardingRollbackRestoresPreviousRootAndDropsTheStagedSource() = runTest {
        val oldTree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AOld")
        val oldRoot = MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = oldTree.toString(),
            displayName = "Old",
            sourceId = customRootSourceId(oldTree),
        )
        val newSource = customRootSourceId(tree)
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        val audio = mockk<AudioController>(relaxed = true)
        every { prefs.currentRoot() } returns oldRoot
        val oldStamp = MusicRootStamp(oldRoot.sourceId!!, 1L)
        every { prefs.currentRootStamp() } returns oldStamp
        every { prefs.currentRootAndStamp() } returns (oldRoot to oldStamp)
        every { prefs.saveRootWithSafState(any(), any(), any(), any(), any()) } returns true
        every { prefs.savePendingSafReconcileState(any()) } returns true
        coEvery { saf.indexTree(tree, any(), any(), false, any()) } returns TreeIndexResult.Success(tree, newSource, "New", 1)
        coEvery { saf.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } returns Result.success(1)
        coEvery { saf.clearSourceWithAuthority(any(), any()) } returns Result.success(0)
        val authority = authority(prefs, saf, local, audio)

        val change = authority.apply(MusicRootSelection.CustomTree(tree), clearPlayback = false)
        assertTrue(change.success)
        assertTrue(authority.rollback(change))

        verify { prefs.saveRootWithSafState(oldRoot, any(), any(), any(), any()) }
        coVerify {
            saf.clearSourceWithAuthority(
                match {
                    it.sourceId == newSource &&
                        it.reason == SafSourceRemovalReason.STAGED_ROLLBACK &&
                        it.accessStatus == SafSourceAccessStatus.REMOVED_AUTHORIZED
                },
                any(),
            )
        }
        verify(exactly = 0) { audio.clearQueue() }
    }

    @Test
    fun rescanMigratesLegacyCustomRootToItsProviderScopedSource() = runTest {
        val legacy = MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = tree.toString(),
            displayName = "Mi música",
            sourceId = "saf_root",
        )
        val newSource = customRootSourceId(tree)
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        every { prefs.currentRoot() } returns legacy
        val migratedStamp = MusicRootStamp(newSource, 2L)
        every { prefs.currentRootStamp() } returns migratedStamp
        every { prefs.currentRootAndStamp() } returns (legacy.copy(sourceId = newSource) to migratedStamp)
        every { prefs.saveRootWithSafState(any(), any(), any(), any(), any()) } returns true
        every { prefs.savePendingSafReconcileState(any()) } returns true
        coEvery { saf.indexTree(tree, any(), any(), false, any()) } returns TreeIndexResult.Success(tree, newSource, "Mi música", 3)
        coEvery { saf.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } returns Result.success(3)
        coEvery { saf.clearSourceWithAuthority(any(), any()) } returns Result.success(0)
        val authority = authority(prefs, saf)

        val result = authority.rescan()

        assertTrue(result.success)
        assertEquals(newSource, result.root.sourceId)
        verify { prefs.saveRootWithSafState(legacy.copy(sourceId = newSource), any(), any(), any(), any()) }
        coVerify {
            saf.clearSourceWithAuthority(
                match {
                    it.sourceId == "saf_root" &&
                        it.reason == SafSourceRemovalReason.LEGACY_SOURCE_MIGRATED &&
                        it.accessStatus == SafSourceAccessStatus.REMOVED_AUTHORIZED
                },
                any(),
            )
        }
    }

    @Test
    fun rescanningTheSameCustomRootPreservesTheLocalQueueAndPosition() = runTest {
        val source = customRootSourceId(tree)
        val custom = MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = tree.toString(),
            displayName = "Mi música",
            sourceId = source,
        )
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        val audio = mockk<AudioController>(relaxed = true)
        every { prefs.currentRoot() } returns custom
        every { prefs.savePendingSafReconcileState(any()) } returns true
        coEvery { saf.indexTree(tree, any(), any(), false, any()) } returns TreeIndexResult.Success(tree, source, "Mi música", 4)
        coEvery { saf.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } returns Result.success(4)
        val authority = authority(prefs, saf, local, audio)

        val result = authority.rescan()

        assertTrue(result.success)
        verify(exactly = 0) { prefs.saveRootWithSafState(any(), any(), any(), any(), any()) }
        verify(exactly = 0) { audio.clearQueue() }
        coVerify { local.invalidateCache() }
    }

    @Test
    fun revokedCustomPermissionIsReportedAsRecoverableFailure() = runTest {
        val custom = MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = tree.toString(),
            displayName = "Mi música",
            sourceId = customRootSourceId(tree),
        )
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        every { prefs.currentRoot() } returns custom
        every { saf.hasPermission(tree) } returns false
        coEvery { saf.indexTree(tree, any(), any(), false, any()) } returns TreeIndexResult.PermissionDenied
        val authority = authority(prefs, saf)

        assertTrue(authority.permissionRevoked())
        val result = authority.rescan()

        assertFalse(result.success)
        assertEquals(MusicRootError.PERMISSION_DENIED, result.error)
        verify(exactly = 0) { prefs.saveRootWithSafState(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `R23_AUD_01 real Room MusicRootAuthority switches A to B, cleans A, and recovers cancelled cleanup`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("michi_library", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = MusicRootPreferences(ctx)
            val musicRepo = DefaultMusicLibraryRepository(
                libraryDao = db.libraryDao(),
                identityDao = db.trackIdentityDao(),
                locationDao = db.trackLocationDao(),
                membershipDao = db.libraryMembershipDao(),
            )
            val treeA = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AA")
            val treeB = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AB")
            val srcA = customRootSourceId(treeA)
            val srcB = customRootSourceId(treeB)
            val failNextCleanup = java.util.concurrent.atomic.AtomicBoolean(false)
            val safRepo = io.mockk.spyk(SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo))
            coEvery { safRepo.indexTree(any(), any(), any(), any(), any()) } coAnswers {
                val treeUri = firstArg<Uri>()
                val src = customRootSourceId(treeUri)
                val id = if (src == srcA) "safroot_real_a" else "safroot_real_b"
                db.trackDao().replaceForSource(
                    src,
                    listOf(
                        CachedTrack(
                            id = id,
                            title = id,
                            artist = "Art",
                            album = "",
                            duration = 1000L,
                            filepath = "$treeUri/doc/$id",
                            sourceId = src,
                        ),
                    ),
                )
                TreeIndexResult.Success(treeUri, src, if (src == srcA) "A" else "B", 1)
            }
            coEvery { safRepo.clearSourceWithAuthority(any(), any()) } coAnswers {
                if (failNextCleanup.getAndSet(false)) {
                    throw CancellationException("simulated mid-cleanup cancel")
                }
                callOriginal()
            }
            val auth = MusicRootAuthority(prefs, safRepo, mockk(relaxed = true), mockk(relaxed = true))
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            assertTrue(
                musicRepo.reconcileLocalLibraryTracks(
                    listOf(Track(id = "local_keep", title = "Keep", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")),
                    libId,
                    origin = "LOCAL",
                ).isSuccess,
            )

            // Apply A -> reconciles A into library_tracks
            assertTrue(auth.apply(MusicRootSelection.CustomTree(treeA)).success)
            assertEquals(listOf("safroot_real_a"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))

            // Apply B while cleanup of A is cancelled -> records pending cleanup, keeps A rows intact until retry
            failNextCleanup.set(true)
            var cancelled = false
            try {
                auth.apply(MusicRootSelection.CustomTree(treeB))
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
            assertTrue(srcA in auth.pendingSafCleanupSources.value)
            assertEquals(1, db.trackDao().getTracksForSourceNow(srcA).size)

            // Retry recovers idempotently and cleans A while keeping B and LOCAL!
            val retried = auth.retryPendingSafCleanups()
            assertEquals(1, retried)
            assertTrue(auth.pendingSafCleanupSources.value.isEmpty())
            assertTrue(db.trackDao().getTracksForSourceNow(srcA).isEmpty())
            assertEquals(listOf("safroot_real_b"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            assertEquals(listOf("local_keep"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "LOCAL"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `R23_AUD_01 pending cleanup survives restart, clears on re-activation, and rescan prunes orphan SAF tracks`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("michi_library", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = MusicRootPreferences(ctx)
            val musicRepo = DefaultMusicLibraryRepository(
                libraryDao = db.libraryDao(),
                identityDao = db.trackIdentityDao(),
                locationDao = db.trackLocationDao(),
                membershipDao = db.libraryMembershipDao(),
            )
            val treeA = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AA")
            val treeB = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AB")
            val srcA = customRootSourceId(treeA)
            val srcB = customRootSourceId(treeB)
            val rowsBySource = mutableMapOf(
                srcA to listOf(
                    CachedTrack(id = "safroot_x", title = "X", artist = "A", album = "", duration = 1000L, filepath = "$treeA/doc/x", sourceId = srcA),
                    CachedTrack(id = "safroot_y", title = "Y", artist = "A", album = "", duration = 1000L, filepath = "$treeA/doc/y", sourceId = srcA),
                ),
                srcB to listOf(
                    CachedTrack(id = "safroot_b1", title = "B1", artist = "B", album = "", duration = 1000L, filepath = "$treeB/doc/b1", sourceId = srcB),
                ),
            )
            val failNextCleanup = java.util.concurrent.atomic.AtomicBoolean(false)
            val failNextReconcile = java.util.concurrent.atomic.AtomicBoolean(false)
            val rawSafRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val safRepo = io.mockk.spyk(rawSafRepo)
            coEvery { safRepo.indexTree(any(), any(), any(), any(), any()) } coAnswers {
                val treeUri = firstArg<Uri>()
                val src = customRootSourceId(treeUri)
                val rows = rowsBySource[src].orEmpty()
                db.trackDao().replaceForSource(src, rows)
                TreeIndexResult.Success(treeUri, src, if (src == srcA) "A" else "B", rows.size)
            }
            coEvery { safRepo.clearSourceWithAuthority(any(), any()) } coAnswers {
                if (failNextCleanup.getAndSet(false)) Result.failure(IllegalStateException("disk busy"))
                else rawSafRepo.clearSourceWithAuthority(firstArg(), secondArg())
            }
            coEvery { safRepo.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } coAnswers {
                if (failNextReconcile.getAndSet(false)) Result.failure(IllegalStateException("sqlite busy"))
                else rawSafRepo.reconcileIndexedSource(firstArg(), secondArg(), thirdArg(), arg(3), arg(4), arg(5))
            }

            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val auth1 = MusicRootAuthority(prefs, safRepo, mockk(relaxed = true), mockk(relaxed = true))
            assertTrue(auth1.apply(MusicRootSelection.CustomTree(treeA)).success)
            assertEquals(listOf("safroot_x", "safroot_y"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF").sorted())

            // Rescan after deleting track y prunes y's membership AND SAF location!
            rowsBySource[srcA] = listOf(rowsBySource[srcA]!!.first())
            assertTrue(auth1.rescan().success)
            assertEquals(listOf("safroot_x"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            assertTrue(db.trackLocationDao().getLocationsForTrack("safroot_y").isEmpty())

            // Switching A -> B when reconcileIndexedSource(B) fails leaves A pending (never cleans A prematurely).
            failNextReconcile.set(true)
            assertTrue(auth1.apply(MusicRootSelection.CustomTree(treeB)).success)
            assertTrue(srcA in auth1.pendingSafCleanupSources.value)
            assertEquals(1, db.trackDao().getTracksForSourceNow(srcA).size)

            // Simulate process restart: a fresh MusicRootAuthority loads pending srcA from SharedPreferences!
            val auth2 = MusicRootAuthority(prefs, safRepo, mockk(relaxed = true), mockk(relaxed = true))
            assertTrue(srcA in auth2.pendingSafCleanupSources.value)

            // Re-selecting pending source A removes it from pending & clears cleanup warning.
            assertTrue(auth2.apply(MusicRootSelection.CustomTree(treeA)).success)
            assertFalse(srcA in auth2.pendingSafCleanupSources.value)
            assertTrue(auth2.pendingSafCleanupSources.value.isEmpty())

            // Switch A -> B with failing cleanup persists A across restart, then retry clears A cleanly.
            failNextCleanup.set(true)
            assertTrue(auth2.apply(MusicRootSelection.CustomTree(treeB)).success)
            assertTrue(srcA in auth2.pendingSafCleanupSources.value)
            val auth3 = MusicRootAuthority(prefs, safRepo, mockk(relaxed = true), mockk(relaxed = true))
            assertTrue(srcA in auth3.pendingSafCleanupSources.value)
            assertEquals(1, auth3.retryPendingSafCleanups())
            assertTrue(auth3.pendingSafCleanupSources.value.isEmpty())
            assertTrue(db.trackDao().getTracksForSourceNow(srcA).isEmpty())
            assertEquals(listOf("safroot_b1"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `R24_AUD_01 startup recovery reconciles new root before cleaning previous root and surfaces persist failure`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("michi_library", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = io.mockk.spyk(MusicRootPreferences(ctx))
            val musicRepo = DefaultMusicLibraryRepository(
                libraryDao = db.libraryDao(),
                identityDao = db.trackIdentityDao(),
                locationDao = db.trackLocationDao(),
                membershipDao = db.libraryMembershipDao(),
            )
            val treeA = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AA")
            val treeB = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AB")
            val srcA = customRootSourceId(treeA)
            val srcB = customRootSourceId(treeB)
            val rawSafRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val safRepo = io.mockk.spyk(rawSafRepo)
            val failNextReconcile = java.util.concurrent.atomic.AtomicBoolean(false)
            coEvery { safRepo.indexTree(any(), any(), any(), any(), any()) } coAnswers {
                val treeUri = firstArg<Uri>()
                val src = customRootSourceId(treeUri)
                val id = if (src == srcA) "safroot_r25_a" else "safroot_r25_b"
                db.trackDao().replaceForSource(
                    src,
                    listOf(CachedTrack(id = id, title = id, artist = "Art", album = "", duration = 1000L, filepath = "$treeUri/doc/$id", sourceId = src)),
                )
                TreeIndexResult.Success(treeUri, src, if (src == srcA) "A" else "B", 1)
            }
            coEvery { safRepo.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } coAnswers {
                if (failNextReconcile.getAndSet(false)) Result.failure(IllegalStateException("reconcile failed"))
                else rawSafRepo.reconcileIndexedSource(firstArg(), secondArg(), thirdArg(), arg(3), arg(4), arg(5))
            }
            coEvery { safRepo.clearSourceWithAuthority(any(), any()) } coAnswers {
                rawSafRepo.clearSourceWithAuthority(firstArg(), secondArg())
            }

            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val auth1 = MusicRootAuthority(prefs, safRepo, mockk(relaxed = true), mockk(relaxed = true))
            assertTrue(auth1.apply(MusicRootSelection.CustomTree(treeA)).success)
            // Wizard staged switch A -> B (clearPlayback = false): simulates process death before activate()!
            assertTrue(auth1.apply(MusicRootSelection.CustomTree(treeB), clearPlayback = false).success)

            // Restart loads BOTH pending active reconciliation (srcB) AND pending cleanup (srcA).
            val auth2 = MusicRootAuthority(prefs, safRepo, mockk(relaxed = true), mockk(relaxed = true))
            assertEquals(srcB, auth2.pendingSafReconcileSource.value)
            assertEquals(setOf(srcA), auth2.pendingSafCleanupSources.value)

            // If active root srcB reconciliation fails on recovery, srcA MUST NOT be cleaned yet!
            failNextReconcile.set(true)
            assertEquals(0, auth2.recoverPendingSafOperations())
            assertEquals(srcB, auth2.pendingSafReconcileSource.value)
            assertEquals(setOf(srcA), auth2.pendingSafCleanupSources.value)
            assertEquals(1, db.trackDao().getTracksForSourceNow(srcA).size)

            // Once srcB reconciliation succeeds, srcB is in library_tracks, reconcile marker clears, and srcA is cleaned!
            assertEquals(1, auth2.recoverPendingSafOperations())
            assertEquals(null, auth2.pendingSafReconcileSource.value)
            assertTrue(auth2.pendingSafCleanupSources.value.isEmpty())
            assertTrue(db.trackDao().getTracksForSourceNow(srcA).isEmpty())
            assertEquals(listOf("safroot_r25_b"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))

            // Failed savePendingSafCleanups MUST surface PersistFailed warning (never silently swallowed).
            every { prefs.savePendingSafCleanups(any()) } returns false
            coEvery { safRepo.clearSourceWithAuthority(any(), any()) } returns Result.failure(IllegalStateException("cleanup err"))
            assertTrue(auth2.apply(MusicRootSelection.CustomTree(treeA), clearPlayback = false).success)
            auth2.recoverPendingSafOperations()
            assertTrue(safRepo.reconciliationWarning.value?.contains("PersistFailed") == true)
        } finally {
            db.close()
        }
    }

    @Test
    fun `R24_AUD_02 rescan emptying SAF root prunes stale memberships while failed rescan preserves them`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("michi_library", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = MusicRootPreferences(ctx)
            val musicRepo = DefaultMusicLibraryRepository(
                libraryDao = db.libraryDao(),
                identityDao = db.trackIdentityDao(),
                locationDao = db.trackLocationDao(),
                membershipDao = db.libraryMembershipDao(),
            )
            val treeA = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AA")
            ctx.contentResolver.takePersistableUriPermission(treeA, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val srcA = customRootSourceId(treeA)
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            var nextResult: TreeIndexResult = TreeIndexResult.Success(treeA, srcA, "A", 1)
            val rawSafRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val safRepo = io.mockk.spyk(rawSafRepo)
            every { safRepo.hasPermission(treeA) } returns true
            coEvery { safRepo.indexTree(any(), any(), any(), any(), any()) } coAnswers {
                if (nextResult is TreeIndexResult.Success) {
                    val count = (nextResult as TreeIndexResult.Success).trackCount
                    val rows = if (count == 0) emptyList() else listOf(
                        CachedTrack(id = "safroot_last", title = "Last", artist = "Art", album = "", duration = 1000L, filepath = "$treeA/doc/last", sourceId = srcA),
                    )
                    db.trackDao().replaceForSource(srcA, rows)
                }
                nextResult
            }
            coEvery { safRepo.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } coAnswers {
                rawSafRepo.reconcileIndexedSource(firstArg(), secondArg(), thirdArg(), arg(3), arg(4), arg(5))
            }

            assertTrue(
                musicRepo.reconcileLocalLibraryTracks(
                    listOf(Track(id = "local_keep", title = "Keep", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")),
                    libId,
                    origin = "LOCAL",
                ).isSuccess,
            )
            val auth = MusicRootAuthority(prefs, safRepo, mockk(relaxed = true), mockk(relaxed = true))
            assertTrue(auth.apply(MusicRootSelection.CustomTree(treeA)).success)
            assertEquals(listOf("safroot_last"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))

            // Failed or permission-denied rescan MUST preserve existing SAF memberships.
            nextResult = TreeIndexResult.Failed("provider down")
            assertFalse(auth.rescan().success)
            assertEquals(listOf("safroot_last"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            nextResult = TreeIndexResult.PermissionDenied
            assertFalse(auth.rescan().success)
            assertEquals(listOf("safroot_last"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))

            // Complete authorized empty rescan prunes the last stale SAF membership & location while keeping LOCAL!
            nextResult = TreeIndexResult.Success(treeA, srcA, "A", 0)
            assertTrue(auth.rescan().success)
            assertTrue(db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF").isEmpty())
            assertTrue(db.trackLocationDao().getLocationsForTrack("safroot_last").isEmpty())
            assertEquals(listOf("local_keep"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "LOCAL"))
            assertEquals(null, prefs.pendingSafReconcileState())

            // Verified empty rescan where reconcileIndexedSource fails persists verifiedEmpty=true marker,
            // and startup recovery completes pruning + clears marker!
            nextResult = TreeIndexResult.Success(treeA, srcA, "A", 1)
            assertTrue(auth.rescan().success)
            assertEquals(listOf("safroot_last"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            val failOnce = java.util.concurrent.atomic.AtomicBoolean(true)
            coEvery { safRepo.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } coAnswers {
                if (failOnce.getAndSet(false)) Result.failure(IllegalStateException("db busy"))
                else rawSafRepo.reconcileIndexedSource(firstArg(), secondArg(), thirdArg(), arg(3), arg(4), arg(5))
            }
            nextResult = TreeIndexResult.Success(treeA, srcA, "A", 0)
            assertFalse(auth.rescan().success)
            assertEquals(org.michimusic.data.repository.PendingSafReconcile(srcA, verifiedEmpty = true), prefs.pendingSafReconcileState())
            assertEquals(listOf("safroot_last"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            // Simulate restart recovery
            val authRestart = MusicRootAuthority(prefs, safRepo, mockk(relaxed = true), mockk(relaxed = true))
            authRestart.recoverPendingSafOperations()
            assertEquals(null, prefs.pendingSafReconcileState())
            assertTrue(db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF").isEmpty())
            assertTrue(db.trackLocationDao().getLocationsForTrack("safroot_last").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `R24_AUD_01 failed savePendingSafReconcileState clear keeps PersistFailed warning`() = runTest {
        val prefs = mockk<MusicRootPreferences>(relaxed = true)
        val saf = mockk<SafMediaRepository>(relaxed = true)
        val sourceId = customRootSourceId(tree)
        val custom = MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = tree.toString(),
            displayName = "Mi música",
            sourceId = sourceId,
        )
        val stamp = MusicRootStamp(sourceId, 1L)
        every { prefs.currentRoot() } returns custom
        every { prefs.currentRootStamp() } returns stamp
        every { prefs.currentRootAndStamp() } returns (custom to stamp)
        every { prefs.pendingSafReconcileState() } returns org.michimusic.data.repository.PendingSafReconcile(sourceId, false)
        every { prefs.savePendingSafReconcileState(null) } returns false
        coEvery { saf.reconcileIndexedSource(any(), any(), any(), any(), any(), any()) } returns Result.success(1)
        val auth = authority(prefs, saf)
        assertEquals(0, auth.recoverPendingSafOperations())
        verify { saf.reportPendingCleanupWarning(match { it?.contains("PersistFailed") == true }) }
    }
}
