package org.michimusic.mobile

import android.content.Context
import android.media.AudioDeviceInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.data.cache.CachedTrack
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.DEFAULT_LOCAL_CATALOG_SOURCE
import org.michimusic.data.repository.DefaultFavoritesRepository
import org.michimusic.data.repository.DefaultMusicLibraryRepository
import org.michimusic.data.repository.DiagnosticAccessState
import org.michimusic.data.repository.DiagnosticCoverage
import org.michimusic.data.repository.DiagnosticDiscardReason
import org.michimusic.data.repository.DiagnosticOrigin
import org.michimusic.data.repository.DiagnosticRawRow
import org.michimusic.data.repository.LibraryDiagnosticSnapshot
import org.michimusic.data.repository.LibraryReferenceReconciler
import org.michimusic.data.repository.LocalCatalogListener
import org.michimusic.data.repository.LocalCatalogObservation
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MediaCoverage
import org.michimusic.data.repository.MediaResult
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.data.repository.MusicRoot
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.data.repository.PlaylistRepository
import org.michimusic.data.repository.SyncedTrackRepository
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.mobile.artist.ArtistIdentityMergeCoordinator
import org.michimusic.mobile.artist.ArtistMergeCommitResult
import org.michimusic.mobile.artist.ArtistMergeCreditInput
import org.michimusic.mobile.artist.ArtistUndoResult
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.playback.AeroAudioOutputPresentation
import org.michimusic.mobile.playback.AeroHostIdentity
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.screens.SearchFilter
import org.michimusic.mobile.screens.SearchViewModel
import org.michimusic.player.AudioController
import org.michimusic.player.AudioOutputDevice
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.ManualPlayLeaseContext
import org.michimusic.player.ManualStallGestureLease
import org.michimusic.player.PlaybackStatus
import org.michimusic.player.PlayerState
import org.michimusic.player.RouteFailure
import org.michimusic.player.UsbDacInfo
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * OMEGA R2.2 QA-01 connected cross-domain matrix (Robolectric / JVM harnesses, clearly labeled).
 *
 * Exercises real productive components with deterministic `CompletableDeferred` barriers
 * (zero arbitrary sleeps, zero tautological list-to-self assertions). Physical DAC, physical
 * phone MiniPlayer touch, and real MediaStore ghost file remain honestly blocked outside JVM.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OmegaR22ConnectedMatrixTest {

    private lateinit var ctx: Context
    private lateinit var musicDb: MichiDatabase
    private lateinit var artistDb: ArtistEnrichmentCacheDatabase
    private lateinit var musicRepo: DefaultMusicLibraryRepository
    private lateinit var coordinator: ArtistIdentityMergeCoordinator
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        ctx = ApplicationProvider.getApplicationContext()
        musicDb = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        artistDb = Room.inMemoryDatabaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        musicRepo = DefaultMusicLibraryRepository(
            libraryDao = musicDb.libraryDao(),
            identityDao = musicDb.trackIdentityDao(),
            locationDao = musicDb.trackLocationDao(),
            membershipDao = musicDb.libraryMembershipDao(),
        )
        coordinator = ArtistIdentityMergeCoordinator(
            dao = artistDb.artistIdentityDao(),
            enrichmentDao = artistDb.artistEnrichmentDao(),
            clock = { 50_000L },
        )
    }

    @After
    fun tearDown() {
        artistDb.close()
        musicDb.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `Q01_active_ABA_queue_in_PlaybackSessionManager_unchanged_during_merge_and_undo`() = runTest {
        val tA = Track(id = "local_1", title = "Take On Me", artist = "a-ha", album = "Hunting", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val tB = Track(id = "local_2", title = "Scoundrel Days", artist = "A-ha", album = "Scoundrel", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/2")
        val abaQueue = listOf(tA, tB, tA)
        val abaEntries = listOf(
            org.michimusic.core.models.QueueEntry(entryId = "occ-aba-0", track = tA, position = 0),
            org.michimusic.core.models.QueueEntry(entryId = "occ-aba-1", track = tB, position = 1),
            org.michimusic.core.models.QueueEntry(entryId = "occ-aba-2", track = tA, position = 2),
        )
        val playerState = MutableStateFlow(
            PlayerState(
                queue = abaQueue,
                queueEntries = abaEntries,
                queueIndex = 1,
                currentTrack = tB,
                position = 42_500L,
                isPlaying = true,
                playbackStatus = PlaybackStatus.Playing,
            ),
        )
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns playerState
        val connection = mockk<ConnectionManager>(relaxed = true)
        every { connection.connectionStates } returns MutableStateFlow(emptyMap())
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        val psmScope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            val manager = PlaybackSessionManager(
                audioController = controller,
                connectionManager = connection,
                linkDiscovery = discovery,
                registry = registry,
                scope = psmScope,
                ioDispatcher = testDispatcher,
            )
            advanceUntilIdle()
            val before = manager.sessionState.value

            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(tA, tB), libraryId = libId, origin = "LOCAL").isSuccess)
            val preview = coordinator.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 2), ArtistMergeCreditInput("A-ha", 1)), catalogueEpoch = 1L)!!
            val applied = coordinator.commitMerge(preview, 1L) as ArtistMergeCommitResult.Applied
            advanceUntilIdle()
            val during = manager.sessionState.value
            val undone = coordinator.undoMerge(applied.journalId)
            assertTrue(undone is ArtistUndoResult.Undone)
            advanceUntilIdle()
            val after = manager.sessionState.value

            assertEquals(before.queue, during.queue)
            assertEquals(before.queue, after.queue)
            assertEquals(before.queueIndex, after.queueIndex)
            assertEquals(before.isRemoteActive, after.isRemoteActive)
            assertEquals("occ-aba-1", playerState.value.queueEntries[1].entryId)
            assertEquals(42_500L, playerState.value.position)
            verify(exactly = 0) { controller.playQueue(any(), any()) }
            verify(exactly = 0) { controller.skipNext() }
        } finally {
            psmScope.cancel()
        }
    }

    @Test
    fun `Q02_barrier_diagnostic_plus_ABA_root_switch_prevents_stale_reconcile_and_keeps_diag_read_only`() = runBlocking {
        val rootPrefs = MusicRootPreferences(ctx)
        assertTrue(rootPrefs.saveRoot(MusicRoot.Default))
        val rootB = MusicRoot(treeUri = "content://com.android.externalstorage.documents/tree/primary%3AB", sourceId = "saf_b", displayName = "B")
        val oldT = Track(id = "local_old", title = "Old", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/old")
        val liveT = Track(id = "local_live", title = "Live", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/live")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(oldT, liveT), origin = "LOCAL").isSuccess)

        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val notifies = AtomicInteger(0)
        val guardedRepo = object : MusicLibraryRepository by musicRepo {
            override suspend fun reconcileLocalLibraryTracks(
                tracks: List<Track>,
                libraryId: String,
                origin: String,
                isFullSnapshot: Boolean,
                expectedOrigin: String?,
                stillAuthorized: (() -> Boolean)?,
            ): Result<Int> {
                entered.complete(Unit)
                release.await()
                return musicRepo.reconcileLocalLibraryTracks(tracks, libraryId, origin, isFullSnapshot, expectedOrigin, stillAuthorized)
            }
        }
        val repo = LocalMediaRepository(
            context = null,
            rootPreferences = rootPrefs,
            catalogListener = object : LocalCatalogListener {
                override fun isEnabled(): Boolean = true
                override suspend fun onCatalogRead(observation: LocalCatalogObservation) { notifies.incrementAndGet() }
            },
            musicLibraryRepository = guardedRepo,
        )
        val scannedStamp = rootPrefs.currentRootStamp()
        val scan = async {
            guardedRepo.reconcileLocalLibraryTracks(
                tracks = listOf(oldT),
                libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                origin = "LOCAL",
                isFullSnapshot = true,
                expectedOrigin = "LOCAL",
                stillAuthorized = { rootPrefs.currentRootStamp() == scannedStamp },
            )
        }
        entered.await()
        // Interleave read-only diagnostic + ABA root switch while normal reconcile is suspended
        val diagSnap = repo.readDiagnosticSnapshot()
        assertEquals(DiagnosticCoverage.EMPTY, diagSnap.coverage)
        assertTrue(rootPrefs.saveRoot(rootB))
        assertTrue(rootPrefs.saveRoot(MusicRoot.Default))
        release.complete(Unit)
        val outcome = scan.await()
        assertTrue(outcome.isFailure)

        assertEquals(0, notifies.get())
        assertEquals(
            setOf("local_old", "local_live"),
            musicDb.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").toSet(),
        )
    }

    @Test
    fun `Q03_and_Q04_room_search_scope_isolation_and_concurrent_manual_edit_protection`() = runTest {
        val libA = "lib_device_local"
        val libB = "lib_foreign"
        val mbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852"
        val t1 = Track(id = "local_1", title = "Take On Me", artist = "a-ha", album = "Hunting", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(t1), libraryId = libA, origin = "LOCAL").isSuccess)
        artistDb.artistEnrichmentDao().putArtworkAsset(
            ArtistArtworkAssetRecord("a1", mbid, null, "COMMONS", "https://example.org", "https://example.org/a.jpg", "p.jpg", "sha", "image/jpeg", 500, 500, "CC0", "https://creativecommons.org/publicdomain/zero/1.0/", "A", "USER", 10L),
        )
        artistDb.artistEnrichmentDao().putArtworkSelection(
            ArtistArtworkSelectionRecord(libA, "a-ha", "assoc-1", "ARTIST_THUMB", "a1", mbid, 0.5f, 0.5f, true, 1L, 10L),
        )
        val preview = coordinator.buildPreview(libA, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1)), catalogueEpoch = 1L)!!
        val applied = coordinator.commitMerge(preview, 1L) as ArtistMergeCommitResult.Applied

        val scopeStore = LibraryScopeStore(musicDb.appDao(), musicRepo, backgroundScope)
        scopeStore.setScope(LibraryScope.One(libA))
        advanceUntilIdle()
        val vm = SearchViewModel(
            localRepo = object : LocalMediaRepository(context = null) {
                override suspend fun fetchTracksResult(): MediaResult<List<Track>> =
                    MediaResult.Success(listOf(t1), MediaCoverage.FULL)
            },
            syncedRepo = mockk<SyncedTrackRepository>(relaxed = true).also {
                every { it.getAllSynced() } returns MutableStateFlow(emptyList())
            },
            ioDispatcher = testDispatcher,
            artistIdentityDao = artistDb.artistIdentityDao(),
            scopeStore = scopeStore,
            musicLibraryRepository = musicRepo,
        )
        vm.loadLocalTracks()
        vm.setFilter(SearchFilter.ARTISTS)
        vm.setQuery("a-ha")
        advanceUntilIdle()
        assertEquals(libA, vm.structuredResults.value.ownerLibraryId)
        assertEquals(1, vm.structuredResults.value.artists.size)
        assertNotNull(vm.structuredResults.value.artists[0].identityId)

        scopeStore.setScope(LibraryScope.One(libB))
        advanceUntilIdle()
        assertEquals(libB, vm.structuredResults.value.ownerLibraryId)
        assertTrue(vm.structuredResults.value.artists.all { it.identityId == null })

        // Concurrent manual edit after merge preserved across undo
        artistDb.artistEnrichmentDao().putArtworkSelection(
            ArtistArtworkSelectionRecord(libA, "a-ha", "assoc-1", "ARTIST_THUMB", "a1", mbid, 0.2f, 0.8f, true, 2L, 99L),
        )
        val undone = coordinator.undoMerge(applied.journalId) as ArtistUndoResult.Undone
        assertEquals(1, undone.preservedManualEdits)
        assertEquals(0.2f, artistDb.artistEnrichmentDao().getAllArtworkSelectionsForCredits(libA, listOf("a-ha")).single().focusX, 0.001f)
    }

    @Test
    fun `Q05_Q06_Q09_permission_revoked_audit_usb_detach_lease_and_file_backed_reopen_redacted_export`() = runBlocking {
        // Q05: Permission revoked snapshot classifies favorites as INACCESIBLE, zero deletions
        val favRepo = DefaultFavoritesRepository(musicDb.appDao())
        favRepo.addFavorite("local_1")
        val deniedSnap = LibraryDiagnosticSnapshot(
            origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
            ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            sourceId = DEFAULT_LOCAL_CATALOG_SOURCE,
            rootStamp = MusicRootStamp("device_music_root", 1L),
            isDefaultRoot = true,
            coverage = DiagnosticCoverage.PERMISSION_DENIED,
            includesHiddenRows = true,
            capturedAtMs = 1_000L,
            rawRows = emptyList(),
            visibleTrackCount = 0,
        )
        val report = LibraryReferenceReconciler.auditSnapshot(
            snapshot = deniedSnap,
            favoritesRepository = favRepo,
            reconciliationWarning = "Denied /storage/emulated/0/Music/a.flac content://media/1",
        )
        assertEquals(1, report.inaccessibleFavoriteCount)
        assertEquals(0, report.verifiedAbsentFavoriteCount)
        assertTrue(favRepo.isFavorite("local_1"))
        val exported = LibraryReferenceReconciler.formatRedactedSummary(report)
        assertFalse(exported.contains("/storage/"))
        assertFalse(exported.contains("content://media/1"))

        // Q06 (simulated JVM/Robolectric presentation + lease harness, NOT physical DAC certification)
        val host = AeroHostIdentity("local_phone", "Este teléfono", isLocal = true, ownerEpoch = 1L)
        val presentation = AeroAudioOutputPresentation.build(
            host = host,
            rawDevices = listOf(AudioOutputDevice(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, isSpeaker = true)),
            selectedDeviceId = null,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Failed(101, RouteFailure.DISCONNECTED),
            dacInfo = UsbDacInfo(),
            mixerState = null,
            isPlaying = false,
            isRecoveryRequired = true,
            attachGeneration = 2L,
            recoveryDestinationRemoved = true,
        )
        assertTrue(presentation.recovery?.isDestinationRemoved == true)
        assertFalse(presentation.recovery?.canContinue == true)
        assertNull(presentation.recovery?.targetDisplayName)
        val lease = ManualStallGestureLease()
        lease.arm(100L, ManualPlayLeaseContext(ownerRevision = 1L, routeGeneration = 10L, attachGeneration = 2L))
        assertFalse(lease.consume(120L, ManualPlayLeaseContext(ownerRevision = 2L, routeGeneration = 10L, attachGeneration = 2L)))

        // Q09: File-backed Room v20 close + reopen preserves favorites, identities, and V2 journal
        val dbFile = File.createTempFile("omega-r22-q09-", ".db")
        try {
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val first = Room.databaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            val c1 = ArtistIdentityMergeCoordinator(first.artistIdentityDao(), first.artistEnrichmentDao()) { 10L }
            val p1 = c1.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1)), catalogueEpoch = 1L)!!
            val applied = c1.commitMerge(p1, 1L) as ArtistMergeCommitResult.Applied
            first.close()

            val second = Room.databaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            try {
                assertEquals("APPLIED", second.artistIdentityDao().getJournalEntry(applied.journalId)?.status)
                val c2 = ArtistIdentityMergeCoordinator(second.artistIdentityDao(), second.artistEnrichmentDao()) { 12L }
                assertTrue(c2.undoMerge(applied.journalId) is ArtistUndoResult.Undone)
            } finally {
                second.close()
            }
        } finally {
            dbFile.delete()
        }
    }
}
