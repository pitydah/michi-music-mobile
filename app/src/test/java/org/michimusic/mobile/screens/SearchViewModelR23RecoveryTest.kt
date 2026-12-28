package org.michimusic.mobile.screens

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.LibraryType
import org.michimusic.core.models.MusicLibrary
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityDao
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.data.cache.AppDao
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.data.repository.SyncedTrackRepository
import org.michimusic.mobile.library.LibraryScopeStore
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelR23RecoveryTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleCatalog(): List<LocalMediaRepository.LocalAlbum> {
        val t1 = Track(id = "local_1", title = "Take On Me", artist = "a-ha", album = "Hunting High and Low", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val t2 = Track(id = "local_2", title = "Scoundrel Days", artist = "A-ha", album = "Scoundrel Days", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/2")
        return listOf(
            LocalMediaRepository.LocalAlbum(Album(id = "a1", title = "Hunting High and Low", artist = "a-ha"), listOf(t1)),
            LocalMediaRepository.LocalAlbum(Album(id = "a2", title = "Scoundrel Days", artist = "A-ha"), listOf(t2)),
        )
    }

    private fun fakeLocalRepo(): LocalMediaRepository = mockk<LocalMediaRepository>(relaxed = true).also {
        io.mockk.coEvery { it.loadAlbums() } returns sampleCatalog()
        io.mockk.coEvery { it.filterHiddenSynced(any()) } answers { firstArg() }
    }

    private fun fakeSyncedRepo(): SyncedTrackRepository = mockk<SyncedTrackRepository>(relaxed = true).also {
        every { it.getAllSynced() } returns MutableStateFlow(emptyList())
    }

    private fun fakeScopeStore(scope: kotlinx.coroutines.CoroutineScope): LibraryScopeStore {
        val appDao = mockk<AppDao>(relaxed = true)
        io.mockk.coEvery { appDao.getSetting(LibraryScopeStore.KEY_ACTIVE_SCOPE) } returns null
        val libRepo = mockk<MusicLibraryRepository>(relaxed = true)
        every { libRepo.observeLibraries() } returns flowOf(
            listOf(
                MusicLibrary("lib_A", "A", LibraryType.DEVICE_LOCAL),
                MusicLibrary("lib_B", "B", LibraryType.USER_CUSTOM),
            ),
        )
        return LibraryScopeStore(appDao, libRepo, scope)
    }

    @Test
    fun `R22_01_absent_dao_with_scopeEpoch_gt_0_keeps_literal_search_working_without_hanging`() = runTest(testDispatcher) {
        val scopeStore = fakeScopeStore(backgroundScope)
        advanceUntilIdle()
        scopeStore.setScope(LibraryScope.One("lib_A"))
        scopeStore.setScope(LibraryScope.One("lib_B"))
        advanceUntilIdle()
        assertTrue(scopeStore.currentSnapshot().selectionEpoch >= 2L)

        val vm = SearchViewModel(
            localRepo = fakeLocalRepo(),
            syncedRepo = fakeSyncedRepo(),
            ioDispatcher = testDispatcher,
            artistIdentityDao = null,
            scopeStore = scopeStore,
        )
        vm.loadLocalTracks()
        vm.setQuery("a-ha")
        advanceUntilIdle()

        val res = vm.structuredResults.value
        assertFalse(vm.isSearching.value)
        assertEquals(scopeStore.currentSnapshot().selectionEpoch, res.scopeEpoch)
        assertEquals("lib_B", res.ownerLibraryId)
        assertTrue(res.projectionRevision > 0L)
        assertEquals(2, res.tracks.size)
        assertEquals(2, res.artists.size)
        assertTrue(res.artists.all { it.identityId == null })

        // Verify album literal search works too under absent DAO + scopeEpoch > 0
        vm.setQuery("scoundrel")
        advanceUntilIdle()
        assertFalse(vm.isSearching.value)
        assertEquals(1, vm.structuredResults.value.albums.size)
        assertEquals("Scoundrel Days", vm.structuredResults.value.albums[0].album)
    }

    @Test
    fun `R22_01_dao_exception_preserves_live_scopeEpoch_literal_search_and_recovers_safely`() = runTest(testDispatcher) {
        val scopeStore = fakeScopeStore(backgroundScope)
        advanceUntilIdle()
        scopeStore.setScope(LibraryScope.One("lib_A"))
        advanceUntilIdle()
        val epoch = scopeStore.currentSnapshot().selectionEpoch
        assertTrue(epoch > 0L)

        val shouldFail = AtomicBoolean(true)
        val dao = mockk<ArtistIdentityDao>(relaxed = true)
        val group = ArtistIdentityGroupRecord("lib_A", "id-A", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L)
        val aliases = listOf(
            ArtistIdentityAliasRecord("lib_A", "a-ha", "a-ha", "id-A", 1, 1L),
            ArtistIdentityAliasRecord("lib_A", "A-ha", "A-ha", "id-A", 1, 1L),
        )
        every { dao.observeGroups(any()) } answers {
            if (shouldFail.get()) flow { throw IllegalStateException("dao down") }
            else flowOf(listOf(group))
        }
        every { dao.observeAliases(any()) } answers {
            if (shouldFail.get()) flow { throw IllegalStateException("dao down") }
            else flowOf(aliases)
        }
        every { dao.observeAlbumBindings(any()) } answers {
            if (shouldFail.get()) flow { throw IllegalStateException("dao down") }
            else flowOf(emptyList())
        }
        io.mockk.coEvery { dao.getGroupsAndAliasesSnapshot("lib_A") } coAnswers {
            if (shouldFail.get()) throw IllegalStateException("dao down")
            listOf(group) to aliases
        }
        io.mockk.coEvery { dao.getFullIdentitySnapshot("lib_A") } coAnswers {
            if (shouldFail.get()) throw IllegalStateException("dao down")
            Triple(listOf(group), aliases, emptyList())
        }

        val vm = SearchViewModel(
            localRepo = fakeLocalRepo(),
            syncedRepo = fakeSyncedRepo(),
            ioDispatcher = testDispatcher,
            artistIdentityDao = dao,
            scopeStore = scopeStore,
        )
        vm.loadLocalTracks()
        vm.setQuery("a-ha")
        advanceUntilIdle()

        // While DAO fails, literal search MUST still succeed with live scopeEpoch and isSearching=false.
        val degraded = vm.structuredResults.value
        assertFalse(vm.isSearching.value)
        assertEquals(epoch, degraded.scopeEpoch)
        assertEquals("lib_A", degraded.ownerLibraryId)
        assertTrue(degraded.projectionRevision > 0L)
        assertEquals(2, degraded.tracks.size)
        assertEquals(2, degraded.artists.size)
        assertTrue(degraded.artists.all { it.identityId == null })

        // Verify album literal search keeps working while DAO is degraded
        vm.setQuery("hunting")
        advanceUntilIdle()
        assertFalse(vm.isSearching.value)
        assertEquals(1, vm.structuredResults.value.albums.size)
        assertEquals("Hunting High and Low", vm.structuredResults.value.albums[0].album)

        // Recover DAO and verify safe re-subscription works on retry / next query.
        shouldFail.set(false)
        val prevRev = degraded.projectionRevision
        vm.retryArtistIdentityObserver()
        advanceUntilIdle()
        vm.setQuery("a-ha")
        advanceUntilIdle()

        val recovered = vm.structuredResults.value
        assertFalse(vm.isSearching.value)
        assertEquals(epoch, recovered.scopeEpoch)
        assertTrue(recovered.projectionRevision > prevRev)
        assertEquals("lib_A", recovered.ownerLibraryId)
    }

    @Test
    fun `R22_01_A_to_B_to_A_switch_never_publishes_stale_projection`() = runTest(testDispatcher) {
        val scopeStore = fakeScopeStore(backgroundScope)
        advanceUntilIdle()
        scopeStore.setScope(LibraryScope.One("lib_A"))
        advanceUntilIdle()
        val epochA1 = scopeStore.currentSnapshot().selectionEpoch

        val releaseOld = CompletableDeferred<Unit>()
        val startedOld = CompletableDeferred<Unit>()
        val dao = mockk<ArtistIdentityDao>(relaxed = true)
        var snapshotCalls = 0
        val staleGroup = ArtistIdentityGroupRecord("lib_A", "stale-id", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L)
        val staleAliases = listOf(ArtistIdentityAliasRecord("lib_A", "a-ha", "a-ha", "stale-id", 1, 1L))
        every { dao.observeGroups(any()) } returns flowOf(emptyList())
        every { dao.observeAliases(any()) } returns flowOf(emptyList())
        every { dao.observeAlbumBindings(any()) } returns flowOf(emptyList())
        io.mockk.coEvery { dao.getGroupsAndAliasesSnapshot(any()) } coAnswers {
            snapshotCalls++
            if (snapshotCalls == 1) {
                startedOld.complete(Unit)
                releaseOld.await()
                listOf(staleGroup) to staleAliases
            } else {
                emptyList<ArtistIdentityGroupRecord>() to emptyList()
            }
        }
        io.mockk.coEvery { dao.getFullIdentitySnapshot(any()) } coAnswers {
            snapshotCalls++
            if (snapshotCalls == 1) {
                startedOld.complete(Unit)
                releaseOld.await()
                Triple(listOf(staleGroup), staleAliases, emptyList())
            } else {
                Triple(emptyList<ArtistIdentityGroupRecord>(), emptyList(), emptyList<ArtistIdentityAlbumBindingRecord>())
            }
        }

        val vm = SearchViewModel(
            localRepo = fakeLocalRepo(),
            syncedRepo = fakeSyncedRepo(),
            ioDispatcher = testDispatcher,
            artistIdentityDao = dao,
            scopeStore = scopeStore,
        )
        vm.loadLocalTracks()
        vm.setQuery("a-ha")
        testScheduler.runCurrent()
        assertTrue(startedOld.isCompleted)

        // Rapid A -> B -> A while epochA1 snapshot read is suspended
        scopeStore.setScope(LibraryScope.One("lib_B"))
        scopeStore.setScope(LibraryScope.One("lib_A"))
        val epochA2 = scopeStore.currentSnapshot().selectionEpoch
        assertTrue(epochA2 > epochA1)
        releaseOld.complete(Unit)
        advanceUntilIdle()

        val finalRes = vm.structuredResults.value
        assertFalse(vm.isSearching.value)
        assertEquals(epochA2, finalRes.scopeEpoch)
        assertEquals("lib_A", finalRes.ownerLibraryId)
        assertTrue("Stale epochA1 identity must never publish into epochA2", finalRes.artists.all { it.identityId == null })
    }
}
