package org.michimusic.mobile.screens

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.Playlist
import org.michimusic.data.cache.TrackDao
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MoveDirection
import org.michimusic.data.repository.PlaylistRepository

import org.junit.Rule
import org.michimusic.core.models.Track
import org.michimusic.mobile.rules.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val testDispatcher get() = mainDispatcherRule.testDispatcher
    private lateinit var repo: PlaylistRepository
    private lateinit var viewModel: PlaylistsViewModel

    @Before
    fun setup() {
        repo = FakePlaylistRepo()
        viewModel = PlaylistsViewModel(repo, LocalMediaRepository(), testDispatcher)
    }

    @After
    fun tearDown() {
    }

    @Test
    fun loadPlaylists_populatesList() = runTest(testDispatcher) {
        viewModel.loadPlaylists()
        advanceUntilIdle()
        assertEquals(2, viewModel.playlists.value.size)
        assertEquals("Favorites", viewModel.playlists.value.first().name)
    }

    @Test
    fun loadPlaylists_emptyRepo_returnsEmpty() = runTest(testDispatcher) {
        val emptyRepo = object : FakePlaylistRepo() {
            override suspend fun getAllPlaylists(): List<Playlist> = emptyList()
        }
        val vm = PlaylistsViewModel(emptyRepo, LocalMediaRepository(), testDispatcher)
        vm.loadPlaylists()
        advanceUntilIdle()
        assertTrue(vm.playlists.value.isEmpty())
    }

    @Test
    fun loadPlaylists_togglesLoadingState() = runTest(testDispatcher) {
        assertFalse(viewModel.isLoading.value)
        viewModel.loadPlaylists()
        advanceUntilIdle()
        assertFalse(viewModel.isLoading.value)
    }

    @Test
    fun loadPlaylistDetail_existingPlaylist_emitsFound() = runTest(testDispatcher) {
        viewModel.loadPlaylistDetail("pl1")
        advanceUntilIdle()

        val state = viewModel.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertEquals("Favorites", (state as PlaylistDetailUiState.Found).playlist.name)
        assertEquals(2, state.playlist.trackCount)
    }

    @Test
    fun loadPlaylistDetail_unknownId_emitsNotFound() = runTest(testDispatcher) {
        viewModel.loadPlaylistDetail("does-not-exist")
        advanceUntilIdle()

        assertEquals(PlaylistDetailUiState.NotFound, viewModel.selectedPlaylistState.value)
    }

    @Test
    fun loadPlaylistDetail_repositoryError_emitsError() = runTest(testDispatcher) {
        val failingRepo = object : FakePlaylistRepo() {
            override suspend fun getById(id: String): Playlist? {
                throw java.io.IOException("DB disk read failure")
            }
        }
        val vm = PlaylistsViewModel(failingRepo, LocalMediaRepository(), testDispatcher)
        vm.loadPlaylistDetail("p1")
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Error)
        assertEquals("DB disk read failure", (state as PlaylistDetailUiState.Error).message)
    }

    @Test
    fun loadPlaylistDetail_resolvesTracksInStoredOrder() = runTest(testDispatcher) {
        val orderedIds = listOf("trackC", "trackA", "trackB")
        val tracksByOrder = orderedIds.mapIndexed { idx, id -> Track(id = id, title = "T$idx") }
        val repoWithTracks = object : FakePlaylistRepo() {
            override suspend fun getById(id: String) =
                Playlist(id = "p1", name = "Ordered", trackIds = orderedIds, trackCount = orderedIds.size)
            override suspend fun getTracksForPlaylist(playlist: Playlist) =
                playlist.trackIds.mapNotNull { trackId -> tracksByOrder.find { it.id == trackId } }
        }
        val vm = PlaylistsViewModel(repoWithTracks, LocalMediaRepository(), testDispatcher)

        vm.loadPlaylistDetail("p1")
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertEquals(orderedIds, (state as PlaylistDetailUiState.Found).playlist.tracks.map { it.id })
    }

    @Test
    fun loadPlaylistDetail_skipsTrackIdsMissingFromResolution() = runTest(testDispatcher) {
        val repoWithMissingTrack = object : FakePlaylistRepo() {
            override suspend fun getById(id: String) =
                Playlist(id = "p1", name = "Mix", trackIds = listOf("t1", "ghost"), trackCount = 2)
            override suspend fun getTracksForPlaylist(playlist: Playlist) =
                playlist.trackIds.filter { it != "ghost" }.map { Track(id = it, title = "Title-$it") }
        }
        val vm = PlaylistsViewModel(repoWithMissingTrack, LocalMediaRepository(), testDispatcher)

        vm.loadPlaylistDetail("p1")
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertEquals(listOf("t1"), (state as PlaylistDetailUiState.Found).playlist.tracks.map { it.id })
    }

    @Test
    fun loadPlaylistDetail_emptyPlaylist_returnsEmptyTracks() = runTest(testDispatcher) {
        val vm = PlaylistsViewModel(FakePlaylistRepo(), LocalMediaRepository(), testDispatcher)
        vm.loadPlaylistDetail("pl2")
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertTrue((state as PlaylistDetailUiState.Found).playlist.tracks.isEmpty())
    }

    @Test
    fun loadPlaylistDetail_doesNotDependOnObservedPlaylistsList() = runTest(testDispatcher) {
        // A repo whose observePlaylists() flow never emits (simulating a not-yet-loaded
        // reactive list) must not block loadPlaylistDetail from resolving via getById.
        val slowRepo = object : FakePlaylistRepo() {
            override fun observePlaylists() =
                kotlinx.coroutines.flow.flowOf(emptyList<org.michimusic.core.models.Playlist>())
        }
        val vm = PlaylistsViewModel(slowRepo, LocalMediaRepository(), testDispatcher)

        vm.loadPlaylistDetail("pl2")
        advanceUntilIdle()

        assertTrue(vm.playlists.value.isEmpty())
        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertEquals("Recently Added", (state as PlaylistDetailUiState.Found).playlist.name)
    }

    @Test
    fun loadPlaylistDetail_latestRequestWinsEvenIfOlderRequestCompletesLast() = runTest(testDispatcher) {
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        val second = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slowRepo = object : FakePlaylistRepo() {
            override suspend fun getById(id: String): Playlist? {
                if (id == "pl1") first.await() else second.await()
                return Playlist(id = id, name = id, trackCount = 0)
            }
            override suspend fun getTracksForPlaylist(playlist: Playlist): List<Track> = emptyList()
        }
        val vm = PlaylistsViewModel(slowRepo, LocalMediaRepository(), testDispatcher)
        vm.loadPlaylistDetail("pl1")
        testScheduler.runCurrent()
        vm.loadPlaylistDetail("pl2")
        testScheduler.runCurrent()
        second.complete(Unit)
        testScheduler.runCurrent()
        assertEquals("pl2", (vm.selectedPlaylistState.value as PlaylistDetailUiState.Found).playlist.id)
        first.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals("pl2", (vm.selectedPlaylistState.value as PlaylistDetailUiState.Found).playlist.id)
    }

    @Test
    fun staleMutationRefreshDoesNotInvalidateASelectedDifferentPlaylist() = runTest(testDispatcher) {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val repo = object : PlaylistRepository(
            trackDao = mockk<TrackDao>(relaxed = true),
            localMediaRepository = LocalMediaRepository(),
        ) {
            override fun observePlaylists() = kotlinx.coroutines.flow.flowOf(emptyList<Playlist>())
            override suspend fun getById(id: String): Playlist? {
                if (id == "plB") gate.await()
                return Playlist(id = id, name = id)
            }
            override suspend fun getTracksForPlaylist(playlist: Playlist): List<Track> = emptyList()
            override suspend fun renamePlaylist(id: String, newName: String) = Unit
        }
        val vm = PlaylistsViewModel(repo, LocalMediaRepository(), testDispatcher)
        vm.loadPlaylistDetail("plB")
        testScheduler.runCurrent()
        vm.renamePlaylist("plA", "Renamed")
        testScheduler.runCurrent()
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals("plB", (vm.selectedPlaylistState.value as PlaylistDetailUiState.Found).playlist.id)
    }

    // --- 3B: adding tracks ---

    @Test
    fun addTracksToPlaylist_callsRepositoryAndRefreshesDetailWithNewTracks() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(
            initialTracks = listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")),
        )
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.addTracksToPlaylist("p1", listOf("D", "C"))
        advanceUntilIdle()

        assertEquals("p1" to listOf("D", "C"), recordingRepo.addTracksCalledWith)
        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertEquals(listOf("A", "B", "D", "C"), (state as PlaylistDetailUiState.Found).playlist.tracks.map { it.id })
    }

    @Test
    fun addTracksToPlaylist_updatesTrackCountInDetailState() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(initialTracks = listOf(Track(id = "A", title = "A")))
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.addTracksToPlaylist("p1", listOf("B"))
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value as PlaylistDetailUiState.Found
        assertEquals(2, state.playlist.trackCount)
    }

    @Test
    fun addTracksToPlaylist_isAddingTracks_backToFalseAfterSuccess() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        assertFalse(vm.isAddingTracks.value)
        vm.addTracksToPlaylist("p1", listOf("A"))
        advanceUntilIdle()

        assertFalse(vm.isAddingTracks.value)
    }

    @Test
    fun addTracksToPlaylist_repositoryFailure_doesNotCrashAndClearsAddingState() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(shouldFail = true)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.addTracksToPlaylist("p1", listOf("X"))
        advanceUntilIdle()

        assertFalse(vm.isAddingTracks.value)
        assertEquals("boom", vm.addTracksError.value)
    }

    @Test
    fun addTracksToPlaylist_emptySelection_doesNotCallRepository() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.addTracksToPlaylist("p1", emptyList())
        advanceUntilIdle()

        assertEquals(null, recordingRepo.addTracksCalledWith)
    }

    @Test
    fun clearAddTracksError_resetsErrorToNull() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(shouldFail = true)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.addTracksToPlaylist("p1", listOf("X"))
        advanceUntilIdle()
        assertEquals("boom", vm.addTracksError.value)

        vm.clearAddTracksError()
        assertEquals(null, vm.addTracksError.value)
    }

    // --- 3C: removing tracks ---

    @Test
    fun removeTrackFromPlaylist_callsRepositoryAndRefreshesDetailWithTrackRemoved() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(
            initialTracks = listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")),
        )
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.removeTrackFromPlaylist("p1", "A")
        advanceUntilIdle()

        assertEquals("p1" to "A", recordingRepo.removeTrackCalledWith)
        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertEquals(listOf("B"), (state as PlaylistDetailUiState.Found).playlist.tracks.map { it.id })
    }

    @Test
    fun removeTrackFromPlaylist_updatesTrackCountInDetailState() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(
            initialTracks = listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")),
        )
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.removeTrackFromPlaylist("p1", "A")
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value as PlaylistDetailUiState.Found
        assertEquals(1, state.playlist.trackCount)
    }

    @Test
    fun removeTrackFromPlaylist_removingLastTrack_leavesEmptyFoundState() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(initialTracks = listOf(Track(id = "A", title = "A")))
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.removeTrackFromPlaylist("p1", "A")
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value as PlaylistDetailUiState.Found
        assertEquals(0, state.playlist.trackCount)
        assertTrue(state.playlist.tracks.isEmpty())
    }

    @Test
    fun removeTrackFromPlaylist_isRemovingTrack_backToFalseAfterSuccess() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(initialTracks = listOf(Track(id = "A", title = "A")))
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        assertFalse(vm.isRemovingTrack.value)
        vm.removeTrackFromPlaylist("p1", "A")
        advanceUntilIdle()

        assertFalse(vm.isRemovingTrack.value)
    }

    @Test
    fun removeTrackFromPlaylist_repositoryFailure_doesNotCrashAndExposesError() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(shouldFail = true)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.removeTrackFromPlaylist("p1", "A")
        advanceUntilIdle()

        assertFalse(vm.isRemovingTrack.value)
        assertEquals("boom", vm.addTracksError.value)
        // The current detail state must survive the failure, not be wiped out.
        assertTrue(vm.selectedPlaylistState.value !is PlaylistDetailUiState.NotFound)
    }

    @Test
    fun removeTrackFromPlaylist_calledAgainWhileInFlight_isIgnored() = runTest(testDispatcher) {
        // A repository call that never completes keeps isRemovingTrack true, so a second
        // tap while the first removal is still in flight must be a synchronous no-op.
        var callCount = 0
        val gate = CompletableDeferred<Unit>()
        val neverCompletingRepo = object : PlaylistRepository(
            trackDao = mockk<TrackDao>(relaxed = true),
            localMediaRepository = LocalMediaRepository(),
        ) {
            override suspend fun getById(id: String) = Playlist(id = id, name = "Mix", trackCount = 2)
            override suspend fun getTracksForPlaylist(playlist: Playlist): List<Track> = emptyList()
            override suspend fun removeTrackFromPlaylist(id: String, trackId: String) {
                callCount++
                gate.await()
            }
        }
        val vm = PlaylistsViewModel(neverCompletingRepo, LocalMediaRepository(), testDispatcher)

        vm.removeTrackFromPlaylist("p1", "A")
        testDispatcher.scheduler.runCurrent()
        vm.removeTrackFromPlaylist("p1", "B")
        testDispatcher.scheduler.runCurrent()

        assertEquals(1, callCount)
        assertTrue(vm.isRemovingTrack.value)
        // Let the in-flight job finish before MainDispatcherRule resets Main,
        // otherwise the next test inherits an uncaught cancellation.
        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    // --- 4C: deleting a playlist ---

    @Test
    fun deletePlaylist_callsRepositoryExactlyOnceAndReportsSuccess() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(initialTracks = listOf(Track(id = "A", title = "A")))
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        var result: Boolean? = null

        vm.deletePlaylist("p1") { success -> result = success }
        advanceUntilIdle()

        assertEquals("p1", recordingRepo.deletePlaylistCalledWith)
        assertEquals(1, recordingRepo.deletePlaylistCallCount)
        assertEquals(true, result)
    }

    @Test
    fun deletePlaylist_isDeletingPlaylist_backToFalseAfterSuccess() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(initialTracks = listOf(Track(id = "A", title = "A")))
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        assertFalse(vm.isDeletingPlaylist.value)
        vm.deletePlaylist("p1")
        advanceUntilIdle()

        assertFalse(vm.isDeletingPlaylist.value)
    }

    @Test
    fun deletePlaylist_repositoryFailure_doesNotCrashExposesErrorAndReportsFailure() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(shouldFail = true)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        var result: Boolean? = null

        vm.deletePlaylist("p1") { success -> result = success }
        advanceUntilIdle()

        assertFalse(vm.isDeletingPlaylist.value)
        assertEquals("boom", vm.addTracksError.value)
        assertEquals(false, result)
    }

    @Test
    fun deletePlaylist_calledAgainWhileInFlight_isIgnored() = runTest(testDispatcher) {
        // Mirrors removeTrackFromPlaylist_calledAgainWhileInFlight_isIgnored: a repository
        // call that never completes keeps isDeletingPlaylist true, so a second tap on the
        // confirm button while the first deletion is still in flight must be a no-op.
        var callCount = 0
        val gate = CompletableDeferred<Unit>()
        val neverCompletingRepo = object : PlaylistRepository(
            trackDao = mockk<TrackDao>(relaxed = true),
            localMediaRepository = LocalMediaRepository(),
        ) {
            override suspend fun deletePlaylist(id: String) {
                callCount++
                gate.await()
            }
        }
        val vm = PlaylistsViewModel(neverCompletingRepo, LocalMediaRepository(), testDispatcher)

        vm.deletePlaylist("p1")
        testDispatcher.scheduler.runCurrent()
        vm.deletePlaylist("p1")
        testDispatcher.scheduler.runCurrent()

        assertEquals(1, callCount)
        assertTrue(vm.isDeletingPlaylist.value)
        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    // --- 4D: renaming a playlist ---

    @Test
    fun renamePlaylist_validName_callsRepositoryExactlyOnceAndReportsSuccess() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        var result: Boolean? = null

        vm.renamePlaylist("p1", "New Name") { success -> result = success }
        advanceUntilIdle()

        assertEquals("p1" to "New Name", recordingRepo.renamePlaylistCalledWith)
        assertEquals(1, recordingRepo.renamePlaylistCallCount)
        assertEquals(true, result)
    }

    @Test
    fun renamePlaylist_success_refreshesDetailStateWithNewName() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.renamePlaylist("p1", "New Name")
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertEquals("New Name", (state as PlaylistDetailUiState.Found).playlist.name)
    }

    @Test
    fun renamePlaylist_isRenamingPlaylist_backToFalseAfterSuccess() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        assertFalse(vm.isRenamingPlaylist.value)
        vm.renamePlaylist("p1", "New Name")
        advanceUntilIdle()

        assertFalse(vm.isRenamingPlaylist.value)
    }

    @Test
    fun renamePlaylist_repositoryFailure_doesNotCrashExposesErrorAndReportsFailure() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(shouldFail = true)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        var result: Boolean? = null

        vm.renamePlaylist("p1", "New Name") { success -> result = success }
        advanceUntilIdle()

        assertFalse(vm.isRenamingPlaylist.value)
        assertEquals("boom", vm.addTracksError.value)
        assertEquals(false, result)
    }

    @Test
    fun renamePlaylist_calledAgainWhileInFlight_isIgnored() = runTest(testDispatcher) {
        var callCount = 0
        val gate = CompletableDeferred<Unit>()
        val neverCompletingRepo = object : PlaylistRepository(
            trackDao = mockk<TrackDao>(relaxed = true),
            localMediaRepository = LocalMediaRepository(),
        ) {
            override suspend fun renamePlaylist(id: String, newName: String) {
                callCount++
                gate.await()
            }
        }
        val vm = PlaylistsViewModel(neverCompletingRepo, LocalMediaRepository(), testDispatcher)

        vm.renamePlaylist("p1", "New Name")
        testDispatcher.scheduler.runCurrent()
        vm.renamePlaylist("p1", "Another Name")
        testDispatcher.scheduler.runCurrent()

        assertEquals(1, callCount)
        assertTrue(vm.isRenamingPlaylist.value)
        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun renamePlaylist_blankName_doesNotCallRepositoryAndReportsFailure() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        var result: Boolean? = null

        vm.renamePlaylist("p1", "   ") { success -> result = success }
        advanceUntilIdle()

        assertEquals(0, recordingRepo.renamePlaylistCallCount)
        assertEquals(false, result)
    }

    @Test
    fun renamePlaylist_trimsNameBeforeCallingRepository() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.renamePlaylist("p1", "  Padded Name  ")
        advanceUntilIdle()

        assertEquals("p1" to "Padded Name", recordingRepo.renamePlaylistCalledWith)
    }

    // --- 4F: reordering tracks ---

    @Test
    fun moveTrack_validOperation_callsRepositoryExactlyOnce() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(
            initialTracks = listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")),
        )
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.moveTrack("p1", "B", MoveDirection.UP)
        advanceUntilIdle()

        assertEquals(Triple("p1", "B", MoveDirection.UP), recordingRepo.moveTrackCalledWith)
        assertEquals(1, recordingRepo.moveTrackCallCount)
    }

    @Test
    fun moveTrack_success_refreshesDetailStateWithNewOrder() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(
            initialTracks = listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B"), Track(id = "C", title = "C")),
        )
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.moveTrack("p1", "C", MoveDirection.UP)
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value
        assertTrue(state is PlaylistDetailUiState.Found)
        assertEquals(listOf("A", "C", "B"), (state as PlaylistDetailUiState.Found).playlist.tracks.map { it.id })
    }

    @Test
    fun moveTrack_isReorderingTrack_backToFalseAfterSuccess() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(
            initialTracks = listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")),
        )
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        assertFalse(vm.isReorderingTrack.value)
        vm.moveTrack("p1", "B", MoveDirection.UP)
        advanceUntilIdle()

        assertFalse(vm.isReorderingTrack.value)
    }

    @Test
    fun moveTrack_repositoryFailure_doesNotCrashAndExposesError() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(
            initialTracks = listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")),
            shouldFail = true,
        )
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        vm.moveTrack("p1", "B", MoveDirection.UP)
        advanceUntilIdle()

        assertFalse(vm.isReorderingTrack.value)
        assertEquals("boom", vm.addTracksError.value)
    }

    @Test
    fun moveTrack_boundaryNoOp_doesNotChangeOrder() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(
            initialTracks = listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")),
        )
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)

        // "A" is already first - the Repository's own boundary check makes this a no-op;
        // the ViewModel doesn't duplicate that validation, it just must not corrupt state.
        vm.moveTrack("p1", "A", MoveDirection.UP)
        advanceUntilIdle()

        val state = vm.selectedPlaylistState.value as PlaylistDetailUiState.Found
        assertEquals(listOf("A", "B"), state.playlist.tracks.map { it.id })
    }

    @Test
    fun moveTrack_calledAgainWhileInFlight_isIgnored() = runTest(testDispatcher) {
        var callCount = 0
        val gate = CompletableDeferred<Unit>()
        val neverCompletingRepo = object : PlaylistRepository(
            trackDao = mockk<TrackDao>(relaxed = true),
            localMediaRepository = LocalMediaRepository(),
        ) {
            override suspend fun moveTrack(id: String, trackId: String, direction: MoveDirection) {
                callCount++
                gate.await()
            }
        }
        val vm = PlaylistsViewModel(neverCompletingRepo, LocalMediaRepository(), testDispatcher)

        vm.moveTrack("p1", "A", MoveDirection.UP)
        testDispatcher.scheduler.runCurrent()
        vm.moveTrack("p1", "B", MoveDirection.DOWN)
        testDispatcher.scheduler.runCurrent()

        assertEquals(1, callCount)
        assertTrue(vm.isReorderingTrack.value)
        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun loadAvailableTracks_populatesFromLocalMediaRepository() = runTest(testDispatcher) {
        val deviceTracks = listOf(Track(id = "t1", title = "One"), Track(id = "t2", title = "Two"))
        val localMedia = object : LocalMediaRepository() {
            override suspend fun loadTracks(): List<Track> = deviceTracks
        }
        val vm = PlaylistsViewModel(FakePlaylistRepo(), localMedia, testDispatcher)

        vm.loadAvailableTracks()
        advanceUntilIdle()

        assertEquals(deviceTracks, vm.availableTracks.value)
        assertFalse(vm.isLoadingAvailableTracks.value)
    }

    @Test
    fun loadAvailableTracks_repositoryFailure_returnsEmptyWithoutCrashing() = runTest(testDispatcher) {
        val failingLocalMedia = object : LocalMediaRepository() {
            override suspend fun loadTracks(): List<Track> = throw RuntimeException("scan failed")
        }
        val vm = PlaylistsViewModel(FakePlaylistRepo(), failingLocalMedia, testDispatcher)

        vm.loadAvailableTracks()
        advanceUntilIdle()

        assertTrue(vm.availableTracks.value.isEmpty())
        assertFalse(vm.isLoadingAvailableTracks.value)
    }

    @Test
    fun playPlaylist_resolvesTracksAndInvokesAudioController() = runTest(testDispatcher) {
        val tracks = listOf(Track(id = "trk-1", title = "Track 1"), Track(id = "trk-2", title = "Track 2"))
        val recordingRepo = RecordingPlaylistRepo(initialTracks = tracks)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        val mockAudioController = mockk<org.michimusic.player.AudioController>(relaxed = true)
        io.mockk.coEvery { mockAudioController.requestDeferredPlaylistQueue(any(), any()) } coAnswers {
            assertEquals(tracks, firstArg<suspend () -> List<Track>>().invoke())
            true
        }
        var result: PlayPlaylistResult? = null

        vm.playPlaylist("p1", mockAudioController) { result = it }
        advanceUntilIdle()

        io.mockk.coVerify { mockAudioController.requestDeferredPlaylistQueue(any(), any()) }
        io.mockk.verify(exactly = 0) { mockAudioController.playQueue(any(), any()) }
        assertEquals(PlayPlaylistResult.Success(2), result)
    }

    @Test
    fun playPlaylist_whenEmpty_reportsEmptyAndDoesNotInvokeAudioController() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(initialTracks = emptyList())
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        val mockAudioController = mockk<org.michimusic.player.AudioController>(relaxed = true)
        io.mockk.coEvery { mockAudioController.requestDeferredPlaylistQueue(any(), any()) } coAnswers {
            assertTrue(firstArg<suspend () -> List<Track>>().invoke().isEmpty())
            false
        }
        var result: PlayPlaylistResult? = null

        vm.playPlaylist("p1", mockAudioController) { result = it }
        advanceUntilIdle()

        io.mockk.verify(exactly = 0) { mockAudioController.playQueue(any(), any()) }
        assertEquals(PlayPlaylistResult.Empty, result)
    }

    @Test
    fun playPlaylist_whenNotFound_reportsNotFound() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(initialTracks = emptyList())
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        val mockAudioController = mockk<org.michimusic.player.AudioController>(relaxed = true)
        io.mockk.coEvery { mockAudioController.requestDeferredPlaylistQueue(any(), any()) } coAnswers {
            assertTrue(firstArg<suspend () -> List<Track>>().invoke().isEmpty())
            false
        }
        var result: PlayPlaylistResult? = null

        vm.playPlaylist("non-existent-id", mockAudioController) { result = it }
        advanceUntilIdle()

        io.mockk.verify(exactly = 0) { mockAudioController.playQueue(any(), any()) }
        assertEquals(PlayPlaylistResult.NotFound, result)
    }

    @Test
    fun playPlaylist_withSessionManager_whenRemoteRejected_emitsErrorAndNotSuccess() = runTest(testDispatcher) {
        val tracks = listOf(Track(id = "trk-1", title = "Track 1"), Track(id = "trk-2", title = "Track 2"))
        val recordingRepo = RecordingPlaylistRepo(initialTracks = tracks)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        val mockSessionManager = mockk<org.michimusic.mobile.playback.PlaybackSessionManager>(relaxed = true)
        io.mockk.coEvery { mockSessionManager.requestDeferredPlaylistPlayback(any()) } coAnswers {
            assertEquals(tracks, firstArg<suspend () -> List<Track>>().invoke())
            org.michimusic.mobile.playback.QueuePlaybackOutcome.Rejected(
                operationId = "op-1",
                endpointId = "remote-1",
                requestedTrackCount = 2,
                requestedIndex = 0,
                reason = "Pista local no disponible en host remoto"
            )
        }

        var result: PlayPlaylistResult? = null
        vm.playPlaylist("p1", sessionManager = mockSessionManager) { result = it }
        advanceUntilIdle()

        assertFalse("Callback should NOT emit Success on remote rejection (K46D-40)", result is PlayPlaylistResult.Success)
        assertTrue("Callback must emit Error on remote rejection", result is PlayPlaylistResult.Error)
        assertEquals("Pista local no disponible en host remoto", (result as PlayPlaylistResult.Error).message)
    }

    @Test
    fun playPlaylist_withSessionManager_whenConfirmed_emitsSuccess() = runTest(testDispatcher) {
        val tracks = listOf(Track(id = "trk-1", title = "Track 1"), Track(id = "trk-2", title = "Track 2"))
        val recordingRepo = RecordingPlaylistRepo(initialTracks = tracks)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        val mockSessionManager = mockk<org.michimusic.mobile.playback.PlaybackSessionManager>(relaxed = true)
        io.mockk.coEvery { mockSessionManager.requestDeferredPlaylistPlayback(any()) } coAnswers {
            assertEquals(tracks, firstArg<suspend () -> List<Track>>().invoke())
            org.michimusic.mobile.playback.QueuePlaybackOutcome.Confirmed(
                operationId = "op-1",
                endpointId = "remote-1",
                requestedTrackCount = 2,
                requestedIndex = 0,
                message = "Cola confirmada"
            )
        }

        var result: PlayPlaylistResult? = null
        vm.playPlaylist("p1", sessionManager = mockSessionManager) { result = it }
        advanceUntilIdle()

        assertTrue(result is PlayPlaylistResult.Success)
        assertEquals(2, (result as PlayPlaylistResult.Success).trackCount)
    }

    @Test
    fun playPlaylist_withSessionManager_whenPendingConfirmation_emitsPendingConfirmationAndNotSuccess() = runTest(testDispatcher) {
        val tracks = listOf(Track(id = "trk-1", title = "Track 1"), Track(id = "trk-2", title = "Track 2"))
        val recordingRepo = RecordingPlaylistRepo(initialTracks = tracks)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        val mockSessionManager = mockk<org.michimusic.mobile.playback.PlaybackSessionManager>(relaxed = true)
        val confirmation = org.michimusic.mobile.playback.RemoteQueuePreflightDecision.ConfirmationRequired(
            destinationId = "remote-1",
            destinationName = "Remote Node",
            remoteQueueSize = 3,
            remoteActiveTrackTitle = "Song",
            proposedTracks = tracks,
            proposedStartIndex = 0,
        )
        io.mockk.coEvery { mockSessionManager.requestDeferredPlaylistPlayback(any()) } coAnswers {
            assertEquals(tracks, firstArg<suspend () -> List<Track>>().invoke())
            org.michimusic.mobile.playback.QueuePlaybackOutcome.PendingConfirmation(
                operationId = "op-1",
                endpointId = "remote-1",
                requestedTrackCount = 2,
                requestedIndex = 0,
                confirmation = confirmation
            )
        }

        var result: PlayPlaylistResult? = null
        vm.playPlaylist("p1", sessionManager = mockSessionManager) { result = it }
        advanceUntilIdle()

        assertFalse("Must NOT emit Success while awaiting interactive authorization (K49B-01)", result is PlayPlaylistResult.Success)
        assertTrue("Must emit PendingConfirmation", result is PlayPlaylistResult.PendingConfirmation)
        assertEquals(2, (result as PlayPlaylistResult.PendingConfirmation).trackCount)
    }

    @Test
    fun playPlaylist_withSessionManager_whenCancelled_emitsCancelledAndNotSuccess() = runTest(testDispatcher) {
        val tracks = listOf(Track(id = "trk-1", title = "Track 1"), Track(id = "trk-2", title = "Track 2"))
        val recordingRepo = RecordingPlaylistRepo(initialTracks = tracks)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        val mockSessionManager = mockk<org.michimusic.mobile.playback.PlaybackSessionManager>(relaxed = true)
        io.mockk.coEvery { mockSessionManager.requestDeferredPlaylistPlayback(any()) } coAnswers {
            assertEquals(tracks, firstArg<suspend () -> List<Track>>().invoke())
            org.michimusic.mobile.playback.QueuePlaybackOutcome.Cancelled(
                operationId = "op-1",
                endpointId = "remote-1",
                requestedTrackCount = 2,
                requestedIndex = 0,
                reason = "Transferencia cancelada por el usuario"
            )
        }

        var result: PlayPlaylistResult? = null
        vm.playPlaylist("p1", sessionManager = mockSessionManager) { result = it }
        advanceUntilIdle()

        assertFalse("Must NOT emit Success on user cancellation (K49B-01)", result is PlayPlaylistResult.Success)
        assertTrue("Must emit Cancelled", result is PlayPlaylistResult.Cancelled)
        assertEquals("Transferencia cancelada por el usuario", (result as PlayPlaylistResult.Cancelled).reason)
    }


    @Test
    fun playPlaylist_rejectsChangedPresentedOrderBeforeDispatch() = runTest(testDispatcher) {
        val tracks = listOf(Track(id = "a", title = "A"), Track(id = "b", title = "B"))
        val vm = PlaylistsViewModel(RecordingPlaylistRepo(initialTracks = tracks), LocalMediaRepository(), testDispatcher)
        val controller = mockk<org.michimusic.player.AudioController>(relaxed = true)
        io.mockk.coEvery { controller.requestDeferredPlaylistQueue(any(), any()) } coAnswers {
            assertTrue(firstArg<suspend () -> List<Track>>().invoke().isEmpty())
            false
        }
        var result: PlayPlaylistResult? = null
        vm.playPlaylist("p1", controller, expectedTrackIds = listOf("b", "a")) { result = it }
        advanceUntilIdle()
        assertTrue(result is PlayPlaylistResult.Error)
        io.mockk.verify(exactly = 0) { controller.playQueue(any(), any()) }
    }

    @Test
    fun createPlaylist_validName_callsRepositoryAndInvokesCallback() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        var result: CreatePlaylistResult? = null

        vm.createPlaylist(" My Jazz Playlist ") { result = it }
        advanceUntilIdle()

        assertEquals("My Jazz Playlist", recordingRepo.createPlaylistCalledWith)
        assertEquals(1, recordingRepo.createPlaylistCallCount)
        assertTrue(result is CreatePlaylistResult.Success)
        assertEquals("My Jazz Playlist", (result as CreatePlaylistResult.Success).playlist.name)
        assertFalse(vm.isCreatingPlaylist.value)
    }

    @Test
    fun createPlaylist_blankName_doesNotCallRepository() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo()
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        var result: CreatePlaylistResult? = null

        vm.createPlaylist("   ") { result = it }
        advanceUntilIdle()

        assertEquals(null, recordingRepo.createPlaylistCalledWith)
        assertEquals(0, recordingRepo.createPlaylistCallCount)
        assertEquals(CreatePlaylistResult.BlankName, result)
        assertFalse(vm.isCreatingPlaylist.value)
    }

    @Test
    fun createPlaylist_failure_handlesGracefullyAndInvokesCallback() = runTest(testDispatcher) {
        val recordingRepo = RecordingPlaylistRepo(shouldFail = true)
        val vm = PlaylistsViewModel(recordingRepo, LocalMediaRepository(), testDispatcher)
        var result: CreatePlaylistResult? = null

        vm.createPlaylist("Failing Playlist") { result = it }
        advanceUntilIdle()

        assertEquals(1, recordingRepo.createPlaylistCallCount)
        assertFalse(vm.isLoading.value)
        assertFalse(vm.isCreatingPlaylist.value)
        assertTrue(result is CreatePlaylistResult.Error)
        assertEquals("boom", (result as CreatePlaylistResult.Error).message)
        assertEquals("boom", vm.createPlaylistError.value)
    }

    @Test
    fun createPlaylist_duplicateCallWhileInProgress_returnsAlreadyInProgress() = runTest(testDispatcher) {
        val slowRepo = object : FakePlaylistRepo() {
            override suspend fun createPlaylist(name: String, trackIds: List<String>): Playlist {
                kotlinx.coroutines.delay(1000)
                return Playlist(id = "slow", name = name, trackCount = 0)
            }
        }
        val vm = PlaylistsViewModel(slowRepo, LocalMediaRepository(), testDispatcher)
        var result1: CreatePlaylistResult? = null
        var result2: CreatePlaylistResult? = null

        vm.createPlaylist("First") { result1 = it }
        // While first is in-flight:
        assertTrue(vm.isCreatingPlaylist.value)
        vm.createPlaylist("Second") { result2 = it }

        assertEquals(CreatePlaylistResult.AlreadyInProgress, result2)
        advanceUntilIdle()
        assertTrue(result1 is CreatePlaylistResult.Success)
        assertFalse(vm.isCreatingPlaylist.value)
    }
}

private open class FakePlaylistRepo : PlaylistRepository(
    trackDao = mockk<TrackDao>(relaxed = true),
    localMediaRepository = LocalMediaRepository(),
) {
    override suspend fun getAllPlaylists(): List<Playlist> = listOf(
        Playlist(id = "pl1", name = "Favorites", trackCount = 2),
        Playlist(id = "pl2", name = "Recently Added", trackCount = 1),
    )
    override suspend fun getById(id: String) = getAllPlaylists().find { it.id == id }
}

// Stateful fake used to verify the add-tracks orchestration (Repository call -> detail
// refresh) without needing a real Room-backed PlaylistRepository.
private class RecordingPlaylistRepo(
    initialTracks: List<Track> = emptyList(),
    private val shouldFail: Boolean = false,
) : PlaylistRepository(
    trackDao = mockk<TrackDao>(relaxed = true),
    localMediaRepository = LocalMediaRepository(),
) {

    private var currentTracks: List<Track> = initialTracks
    var createPlaylistCalledWith: String? = null
        private set
    var createPlaylistCallCount: Int = 0
        private set
    var addTracksCalledWith: Pair<String, List<String>>? = null
        private set
    var removeTrackCalledWith: Pair<String, String>? = null
        private set
    var deletePlaylistCalledWith: String? = null
        private set
    var deletePlaylistCallCount: Int = 0
        private set
    var renamePlaylistCalledWith: Pair<String, String>? = null
        private set
    var renamePlaylistCallCount: Int = 0
        private set
    var moveTrackCalledWith: Triple<String, String, MoveDirection>? = null
        private set
    var moveTrackCallCount: Int = 0
        private set
    private var currentName: String = "Mix"

    override suspend fun createPlaylist(name: String, trackIds: List<String>): Playlist {
        createPlaylistCalledWith = name
        createPlaylistCallCount++
        if (shouldFail) throw RuntimeException("boom")
        return Playlist(id = "new_pl", name = name, trackCount = trackIds.size)
    }

    override suspend fun getById(id: String) = if (id == "non-existent-id") null else Playlist(id = id,
        name = currentName, trackCount = currentTracks.size, trackIds = currentTracks.map { it.id })

    override suspend fun getTracksForPlaylist(playlist: Playlist): List<Track> = currentTracks

    override suspend fun addTracksToPlaylist(id: String, newTrackIds: List<String>): PlaylistRepository.PlaylistAddResult {
        addTracksCalledWith = id to newTrackIds
        if (shouldFail) throw RuntimeException("boom")
        val before = currentTracks.size
        currentTracks = currentTracks + newTrackIds.map { Track(id = it, title = "Title-$it") }
        return PlaylistRepository.PlaylistAddResult.Success(
            addedCount = currentTracks.size - before,
            totalCount = currentTracks.size,
        )
    }

    override suspend fun addAlbumToPlaylist(id: String, albumTracks: List<Track>): PlaylistRepository.PlaylistAddResult {
        if (shouldFail) throw RuntimeException("boom")
        val before = currentTracks.size
        currentTracks = currentTracks + albumTracks
        return PlaylistRepository.PlaylistAddResult.Success(
            addedCount = currentTracks.size - before,
            totalCount = currentTracks.size,
        )
    }

    override suspend fun removeTrackFromPlaylist(id: String, trackId: String) {
        removeTrackCalledWith = id to trackId
        if (shouldFail) throw RuntimeException("boom")
        currentTracks = currentTracks.filter { it.id != trackId }
    }

    override suspend fun deletePlaylist(id: String) {
        deletePlaylistCalledWith = id
        deletePlaylistCallCount++
        if (shouldFail) throw RuntimeException("boom")
    }

    override suspend fun renamePlaylist(id: String, newName: String) {
        renamePlaylistCalledWith = id to newName
        renamePlaylistCallCount++
        if (shouldFail) throw RuntimeException("boom")
        currentName = newName
    }

    override suspend fun moveTrack(id: String, trackId: String, direction: MoveDirection) {
        moveTrackCalledWith = Triple(id, trackId, direction)
        moveTrackCallCount++
        if (shouldFail) throw RuntimeException("boom")
        val fromIndex = currentTracks.indexOfFirst { it.id == trackId }
        if (fromIndex < 0) return
        val toIndex = if (direction == MoveDirection.UP) fromIndex - 1 else fromIndex + 1
        if (toIndex !in currentTracks.indices) return
        currentTracks = currentTracks.toMutableList().apply {
            val moved = removeAt(fromIndex)
            add(toIndex, moved)
        }
    }
}
