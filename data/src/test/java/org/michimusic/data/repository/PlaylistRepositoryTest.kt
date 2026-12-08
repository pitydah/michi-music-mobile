package org.michimusic.data.repository

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.data.cache.CachedPlaylist
import org.michimusic.data.cache.CachedTrack
import org.michimusic.data.cache.PlaylistDao
import org.michimusic.data.cache.TrackDao

class PlaylistRepositoryTest {

    private lateinit var fakeDao: TestPlaylistDao
    private lateinit var repository: PlaylistRepository

    @Before
    fun setup() {
        fakeDao = TestPlaylistDao()
        repository = PlaylistRepository(fakeDao, mockk<TrackDao>(relaxed = true), LocalMediaRepository())
    }

    @Test
    fun ui9ReorderCasRejectsConcurrentChangeAndPreservesUnresolvedSlot() = runTest {
        val local = CountingLocalMediaRepository(listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")))
        val trackDao = mockk<TrackDao>(relaxed = true)
        io.mockk.coEvery { trackDao.getTracksById("X") } returns emptyList()
        val repo = PlaylistRepository(fakeDao, trackDao, local)
        val created = repo.createPlaylist("Mix", listOf("A", "X", "B"))
        fakeDao.insert(CachedPlaylist(id = created.id, name = "Other", trackIds = "B", trackCount = 1, sourceId = "other"))
        assertEquals(PlaylistReorderResult.Applied, repo.moveTrackToPosition(created.id, "B", 1, 0, listOf("A", "B")))
        assertEquals(listOf("B", "X", "A"), repo.getById(created.id)?.trackIds)
        fakeDao.beforeExactWrite = { fakeDao.updateTrackIdsAndCount(created.id, created.sourceId, "A,X", 2) }
        assertEquals(PlaylistReorderResult.Conflict, repo.moveTrackToPosition(created.id, "B", 0, 1, listOf("B", "A")))
        assertEquals(listOf("A", "X"), repo.getById(created.id)?.trackIds)
        assertEquals("B", fakeDao.getById(created.id, "other")?.trackIds)
    }

    @Test
    fun ui9ConfirmedEditRejectsStaleMembershipAndPreservesRemoteOwner() = runTest {
        val a = Track(id = "a", title = "A", filepath = "content://music/a", size = 10L)
        val cache = listOf(a)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        io.mockk.coEvery { local.playbackCatalogSnapshot() } returns cache
        io.mockk.every { local.playbackCatalogReferenceCurrent(cache) } returns true
        val repo = PlaylistRepository(fakeDao, mockk<TrackDao>(relaxed = true), local)
        val created = repo.createPlaylist("Mix", listOf("a", "b"))
        fakeDao.insert(CachedPlaylist(id = created.id, name = "Remote", trackIds = "x", trackCount = 1, sourceId = "other"))
        val original = UI9PlaylistEditSnapshot(created.id, created.name, created.trackCount, created.trackIds)
        assertEquals(UI9PlaylistEditResult.APPLIED, repo.editConfirmed(original, UI9PlaylistEdit.Remove(UI9PlaylistTrackEvidence.capture(a))))
        assertEquals(UI9PlaylistEditResult.CONFLICT, repo.editConfirmed(original, UI9PlaylistEdit.Delete))
        val current = requireNotNull(repo.getById(created.id))
        assertEquals(listOf("b"), current.trackIds)
        val latest = UI9PlaylistEditSnapshot(current.id, current.name, current.trackCount, current.trackIds)
        assertEquals(UI9PlaylistEditResult.APPLIED, repo.editConfirmed(latest, UI9PlaylistEdit.Delete))
        assertNull(repo.getById(created.id))
        assertNotNull(fakeDao.getById(created.id, "other"))
    }

    @Test
    fun ui9ConfirmedRemovalRejectsReusedIdAndAmbiguousCatalog() = runTest {
        val a = Track(id = "a", title = "A", filepath = "content://music/a", size = 10L)
        val replacement = a.copy(filepath = "content://music/replacement")
        val local = mockk<LocalMediaRepository>(relaxed = true)
        val repo = PlaylistRepository(fakeDao, mockk<TrackDao>(relaxed = true), local)
        val created = repo.createPlaylist("Mix", listOf("a", "missing"))
        val expected = UI9PlaylistEditSnapshot(created.id, created.name, created.trackCount, created.trackIds)
        val edit = UI9PlaylistEdit.Remove(UI9PlaylistTrackEvidence.capture(a))
        val substituted = listOf(replacement)
        io.mockk.coEvery { local.playbackCatalogSnapshot() } returns substituted
        io.mockk.every { local.playbackCatalogReferenceCurrent(substituted) } returns true
        assertEquals(UI9PlaylistEditResult.CONFLICT, repo.editConfirmed(expected, edit))
        val ambiguous = listOf(a, replacement)
        io.mockk.coEvery { local.playbackCatalogSnapshot() } returns ambiguous
        io.mockk.every { local.playbackCatalogReferenceCurrent(ambiguous) } returns true
        assertEquals(UI9PlaylistEditResult.CONFLICT, repo.editConfirmed(expected, edit))
        val exact = listOf(a)
        io.mockk.coEvery { local.playbackCatalogSnapshot() } returns exact
        io.mockk.every { local.playbackCatalogReferenceCurrent(exact) } returns false
        assertEquals(UI9PlaylistEditResult.CONFLICT, repo.editConfirmed(expected, edit))
        assertEquals(listOf("a", "missing"), repo.getById(created.id)?.trackIds)
        io.mockk.every { local.playbackCatalogReferenceCurrent(exact) } returns true
        assertEquals(UI9PlaylistEditResult.APPLIED, repo.editConfirmed(expected, edit))
        assertEquals(listOf("missing"), repo.getById(created.id)?.trackIds)
        io.mockk.coVerify(exactly = 0) { local.loadTracks() }
    }

    @Test
    fun ui9ConfirmedAppendUsesAuthorizedCacheAndPreservesOrder() = runTest {
        val a = Track(id = "a", title = "A", filepath = "content://music/a", size = 10L)
        val b = a.copy(id = "b", filepath = "content://music/b")
        val cache = listOf(a, b)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        io.mockk.coEvery { local.playbackCatalogSnapshot() } returns cache
        io.mockk.every { local.playbackCatalogReferenceCurrent(cache) } returns true
        val repo = PlaylistRepository(fakeDao, mockk<TrackDao>(relaxed = true), local)
        val created = repo.createPlaylist("Mix", listOf("missing"))
        val expected = UI9PlaylistEditSnapshot(created.id, created.name, created.trackCount, created.trackIds)
        val edit = UI9PlaylistEdit.Append(listOf(b, a).map(UI9PlaylistTrackEvidence.Companion::capture))
        assertEquals(UI9PlaylistEditResult.APPLIED, repo.editConfirmed(expected, edit))
        assertEquals(listOf("missing", "b", "a"), repo.getById(created.id)?.trackIds)
        assertEquals(UI9PlaylistEditResult.CONFLICT, repo.editConfirmed(expected, edit))
        io.mockk.coVerify(exactly = 0) { local.loadTracks() }
    }

    @Test
    fun ui9ConfirmedAppendRefusesChangedCacheAndChangedDestination() = runTest {
        val a = Track(id = "a", title = "A", filepath = "content://music/a", size = 10L)
        val cache = listOf(a)
        val local = mockk<LocalMediaRepository>(relaxed = true)
        io.mockk.coEvery { local.playbackCatalogSnapshot() } returns cache
        io.mockk.every { local.playbackCatalogReferenceCurrent(cache) } returns false
        val repo = PlaylistRepository(fakeDao, mockk<TrackDao>(relaxed = true), local)
        val created = repo.createPlaylist("Mix", listOf("missing"))
        val expected = UI9PlaylistEditSnapshot(created.id, created.name, created.trackCount, created.trackIds)
        val edit = UI9PlaylistEdit.Append(listOf(UI9PlaylistTrackEvidence.capture(a)))
        assertEquals(UI9PlaylistEditResult.CONFLICT, repo.editConfirmed(expected, edit))
        io.mockk.every { local.playbackCatalogReferenceCurrent(cache) } returns true
        fakeDao.beforeExactWrite = { fakeDao.renameById(created.id, created.sourceId, "Changed") }
        assertEquals(UI9PlaylistEditResult.CONFLICT, repo.editConfirmed(expected, edit))
        assertEquals(listOf("missing"), repo.getById(created.id)?.trackIds)
        assertEquals("Changed", repo.getById(created.id)?.name)
    }

    @Test
    fun ui9ConfirmedEditReportsConflictWhenRowChangesBetweenReadAndWrite() = runTest {
        val created = repository.createPlaylist("Mix", listOf("a", "b"))
        val snapshot = UI9PlaylistEditSnapshot(created.id, created.name, created.trackCount, created.trackIds)
        fakeDao.beforeExactWrite = { fakeDao.renameById(created.id, created.sourceId, "Changed") }
        assertEquals(UI9PlaylistEditResult.CONFLICT, repository.editConfirmed(snapshot, UI9PlaylistEdit.Rename("Stale")))
        assertEquals("Changed", repository.getById(created.id)?.name)
    }

    @Test
    fun createPlaylist_persistsAndReturnsPlaylist() = runTest {
        val created = repository.createPlaylist("Synthwave Nights", listOf("t1", "t2"))
        assertEquals("Synthwave Nights", created.name)
        assertEquals(2, created.trackCount)

        val all = repository.getAllPlaylists()
        assertEquals(1, all.size)
        assertEquals(created.id, all.first().id)
    }

    @Test
    fun createPlaylist_normalizesIdsAndComputesTrackCount() = runTest {
        val created = repository.createPlaylist("Clean Mix", listOf("a", " ", "a", "b"))
        assertEquals(listOf("a", "b"), created.trackIds)
        assertEquals(2, created.trackCount)

        val retrieved = repository.getById(created.id)
        assertNotNull(retrieved)
        assertEquals(listOf("a", "b"), retrieved?.trackIds)
        assertEquals(2, retrieved?.trackCount)
    }

    @Test
    fun concurrentWriters_preserveAllTracks() = runTest {
        val created = repository.createPlaylist("Concurrent Test")
        coroutineScope {
            val job1 = async {
                repository.addTracksToPlaylist(created.id, listOf("t1", "t2"))
            }
            val job2 = async {
                repository.addTracksToPlaylist(created.id, listOf("t3", "t4"))
            }
            job1.await()
            job2.await()
        }

        val updated = repository.getById(created.id)
        assertNotNull(updated)
        assertEquals(4, updated?.trackCount)
        assertTrue(updated!!.trackIds.containsAll(listOf("t1", "t2", "t3", "t4")))
    }

    @Test
    fun getById_returnsExistingPlaylist() = runTest {
        val created = repository.createPlaylist("Favorites")
        val found = repository.getById(created.id)
        assertNotNull(found)
        assertEquals("Favorites", found?.name)
    }

    @Test
    fun getById_unknownId_returnsNull() = runTest {
        repository.createPlaylist("Favorites")
        val found = repository.getById("does-not-exist")
        assertNull(found)
    }

    @Test
    fun deletePlaylist_removesFromStorage() = runTest {
        val p1 = repository.createPlaylist("Chill")
        val p2 = repository.createPlaylist("Focus")
        assertEquals(2, repository.getAllPlaylists().size)

        repository.deletePlaylist(p1.id)
        val remaining = repository.getAllPlaylists()
        assertEquals(1, remaining.size)
        assertEquals(p2.id, remaining.first().id)
        assertNull(repository.getById(p1.id))
    }

    // --- 4D: renaming a playlist ---

    @Test
    fun renamePlaylist_changesOnlyTheName() = runTest {
        val created = repository.createPlaylist("Old Name", listOf("A", "B"))
        repository.renamePlaylist(created.id, "New Name")

        val updated = repository.getById(created.id)
        assertEquals("New Name", updated?.name)
    }

    @Test
    fun renamePlaylist_preservesTrackIds() = runTest {
        val created = repository.createPlaylist("Old Name", listOf("A", "B", "C"))
        repository.renamePlaylist(created.id, "New Name")

        val updated = repository.getById(created.id)
        assertEquals(listOf("A", "B", "C"), updated?.trackIds)
    }

    @Test
    fun renamePlaylist_preservesTrackCount() = runTest {
        val created = repository.createPlaylist("Old Name", listOf("A", "B", "C"))
        repository.renamePlaylist(created.id, "New Name")

        val updated = repository.getById(created.id)
        assertEquals(3, updated?.trackCount)
    }

    @Test
    fun renamePlaylist_trimsIncomingName() = runTest {
        val created = repository.createPlaylist("Old Name")
        repository.renamePlaylist(created.id, "  Padded Name  ")

        val updated = repository.getById(created.id)
        assertEquals("Padded Name", updated?.name)
    }

    @Test
    fun renamePlaylist_blankName_isSafeNoOp() = runTest {
        val created = repository.createPlaylist("Old Name")
        repository.renamePlaylist(created.id, "   ")

        val updated = repository.getById(created.id)
        assertEquals("Old Name", updated?.name)
    }

    @Test
    fun renamePlaylist_unknownPlaylistId_isSafeNoOp() = runTest {
        repository.renamePlaylist("does-not-exist", "New Name")
        assertTrue(repository.getAllPlaylists().isEmpty())
    }

    @Test
    fun renamePlaylist_persistsAcrossNewRepositoryInstance() = runTest {
        val created = repository.createPlaylist("Old Name", listOf("A"))
        repository.renamePlaylist(created.id, "New Name")

        // Simulate closing and reopening the app: a fresh Repository over the same DAO.
        val reopened = PlaylistRepository(fakeDao, mockk(relaxed = true), LocalMediaRepository())
        val reloaded = reopened.getById(created.id)
        assertEquals("New Name", reloaded?.name)
        assertEquals(listOf("A"), reloaded?.trackIds)
    }

    // --- 4F: reordering tracks ---

    @Test
    fun moveTrack_up_swapsWithPreviousResolvableTrack() = runTest {
        val localMedia = CountingLocalMediaRepository(
            listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B"), Track(id = "C", title = "C"), Track(id = "D", title = "D")),
        )
        val repoWithTracks = PlaylistRepository(fakeDao, mockk(relaxed = true), localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "B", "C", "D"))

        repoWithTracks.moveTrack(created.id, "C", MoveDirection.UP)

        val updated = repoWithTracks.getById(created.id)
        assertEquals(listOf("A", "C", "B", "D"), updated?.trackIds)
    }

    @Test
    fun moveTrack_down_swapsWithNextResolvableTrack() = runTest {
        val localMedia = CountingLocalMediaRepository(
            listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B"), Track(id = "C", title = "C"), Track(id = "D", title = "D")),
        )
        val repoWithTracks = PlaylistRepository(fakeDao, mockk(relaxed = true), localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "B", "C", "D"))

        repoWithTracks.moveTrack(created.id, "B", MoveDirection.DOWN)

        val updated = repoWithTracks.getById(created.id)
        assertEquals(listOf("A", "C", "B", "D"), updated?.trackIds)
    }

    // Reproduces the exact walkthrough from the spec: each move is applied on top of the
    // previous result, not on the original list.
    @Test
    fun moveTrack_chainedSequenceFromSpecExample_matchesExpectedFinalOrder() = runTest {
        val localMedia = CountingLocalMediaRepository(
            listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B"), Track(id = "C", title = "C"), Track(id = "D", title = "D")),
        )
        val repoWithTracks = PlaylistRepository(fakeDao, mockk(relaxed = true), localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "B", "C", "D"))

        repoWithTracks.moveTrack(created.id, "C", MoveDirection.UP)
        assertEquals(listOf("A", "C", "B", "D"), repoWithTracks.getById(created.id)?.trackIds)

        repoWithTracks.moveTrack(created.id, "A", MoveDirection.UP) // no-op: already first
        assertEquals(listOf("A", "C", "B", "D"), repoWithTracks.getById(created.id)?.trackIds)

        repoWithTracks.moveTrack(created.id, "D", MoveDirection.DOWN) // no-op: already last
        assertEquals(listOf("A", "C", "B", "D"), repoWithTracks.getById(created.id)?.trackIds)

        repoWithTracks.moveTrack(created.id, "B", MoveDirection.DOWN)
        assertEquals(listOf("A", "C", "D", "B"), repoWithTracks.getById(created.id)?.trackIds)
    }

    @Test
    fun moveTrack_preservesExactSetOfIds() = runTest {
        val localMedia = CountingLocalMediaRepository(
            listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B"), Track(id = "C", title = "C")),
        )
        val repoWithTracks = PlaylistRepository(fakeDao, mockk(relaxed = true), localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "B", "C"))

        repoWithTracks.moveTrack(created.id, "B", MoveDirection.DOWN)

        val updated = repoWithTracks.getById(created.id)
        assertEquals(setOf("A", "B", "C"), updated?.trackIds?.toSet())
        assertEquals(3, updated?.trackIds?.size)
    }

    @Test
    fun moveTrack_doesNotChangeTrackCount() = runTest {
        val localMedia = CountingLocalMediaRepository(listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")))
        val repoWithTracks = PlaylistRepository(fakeDao, mockk(relaxed = true), localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "B"))

        repoWithTracks.moveTrack(created.id, "B", MoveDirection.UP)

        val updated = repoWithTracks.getById(created.id)
        assertEquals(2, updated?.trackCount)
    }

    @Test
    fun moveTrack_firstTrackUp_isSafeNoOp() = runTest {
        val localMedia = CountingLocalMediaRepository(listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")))
        val repoWithTracks = PlaylistRepository(fakeDao, mockk(relaxed = true), localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "B"))

        repoWithTracks.moveTrack(created.id, "A", MoveDirection.UP)

        val updated = repoWithTracks.getById(created.id)
        assertEquals(listOf("A", "B"), updated?.trackIds)
    }

    @Test
    fun moveTrack_lastTrackDown_isSafeNoOp() = runTest {
        val localMedia = CountingLocalMediaRepository(listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")))
        val repoWithTracks = PlaylistRepository(fakeDao, mockk(relaxed = true), localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "B"))

        repoWithTracks.moveTrack(created.id, "B", MoveDirection.DOWN)

        val updated = repoWithTracks.getById(created.id)
        assertEquals(listOf("A", "B"), updated?.trackIds)
    }

    @Test
    fun moveTrack_unknownPlaylistId_isSafeNoOp() = runTest {
        repository.moveTrack("does-not-exist", "A", MoveDirection.UP)
        assertTrue(repository.getAllPlaylists().isEmpty())
    }

    @Test
    fun moveTrack_persistsAcrossNewRepositoryInstance() = runTest {
        val localMedia = CountingLocalMediaRepository(
            listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B"), Track(id = "C", title = "C")),
        )
        val repoWithTracks = PlaylistRepository(fakeDao, mockk(relaxed = true), localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "B", "C"))

        repoWithTracks.moveTrack(created.id, "C", MoveDirection.UP)

        // Simulate closing and reopening the app: a fresh Repository over the same DAO.
        val reopened = PlaylistRepository(fakeDao, mockk(relaxed = true), LocalMediaRepository())
        val reloaded = reopened.getById(created.id)
        assertEquals(listOf("A", "C", "B"), reloaded?.trackIds)
    }

    // 4E policy: an id that can't currently be resolved (neither local nor remote) must
    // keep its exact absolute position - only the two resolvable ids directly involved in
    // the move swap places with each other.
    @Test
    fun moveTrack_unresolvableIdInBetween_keepsItsAbsolutePositionUntouched() = runTest {
        val localMedia = CountingLocalMediaRepository(listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")))
        val trackDao = mockk<TrackDao>()
        coEvery { trackDao.getTracksById("X") } returns emptyList()
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "X", "B"))

        // Visible order is [A, B] (X never resolves) - moving B up swaps it with A.
        repoWithTracks.moveTrack(created.id, "B", MoveDirection.UP)

        val updated = repoWithTracks.getById(created.id)
        assertEquals(listOf("B", "X", "A"), updated?.trackIds)
    }

    @Test
    fun moveTrack_unresolvableTrackId_isSafeNoOp() = runTest {
        val localMedia = CountingLocalMediaRepository(listOf(Track(id = "A", title = "A"), Track(id = "B", title = "B")))
        val trackDao = mockk<TrackDao>()
        coEvery { trackDao.getTracksById("X") } returns emptyList()
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, localMedia)
        val created = repoWithTracks.createPlaylist("Mix", listOf("A", "X", "B"))

        // X itself is not visible/resolvable, so trying to move it must be a no-op.
        repoWithTracks.moveTrack(created.id, "X", MoveDirection.DOWN)

        val updated = repoWithTracks.getById(created.id)
        assertEquals(listOf("A", "X", "B"), updated?.trackIds)
    }

    // --- trackIds parsing / mapping ---

    @Test
    fun getAllPlaylists_populatesTrackIdsFromCsv() = runTest {
        fakeDao.insert(CachedPlaylist(id = "p1", name = "Mix", trackIds = "t1,t2,t3", trackCount = 3))

        val playlist = repository.getAllPlaylists().first()
        assertEquals(listOf("t1", "t2", "t3"), playlist.trackIds)
    }

    @Test
    fun getAllPlaylists_emptyCsv_returnsEmptyTrackIds() = runTest {
        fakeDao.insert(CachedPlaylist(id = "p1", name = "Empty", trackIds = "", trackCount = 0))

        val playlist = repository.getAllPlaylists().first()
        assertTrue(playlist.trackIds.isEmpty())
    }

    @Test
    fun getAllPlaylists_trimsWhitespaceAroundIds() = runTest {
        fakeDao.insert(CachedPlaylist(id = "p1", name = "Spaced", trackIds = " t1 , t2 ,t3 ", trackCount = 3))

        val playlist = repository.getAllPlaylists().first()
        assertEquals(listOf("t1", "t2", "t3"), playlist.trackIds)
    }

    @Test
    fun getAllPlaylists_preservesStoredOrder() = runTest {
        fakeDao.insert(CachedPlaylist(id = "p1", name = "Ordered", trackIds = "trackC,trackA,trackB", trackCount = 3))

        val playlist = repository.getAllPlaylists().first()
        assertEquals(listOf("trackC", "trackA", "trackB"), playlist.trackIds)
    }

    @Test
    fun getById_populatesTrackIds() = runTest {
        fakeDao.insert(CachedPlaylist(id = "p1", name = "Mix", trackIds = "t1,t2", trackCount = 2))

        val playlist = repository.getById("p1")
        assertEquals(listOf("t1", "t2"), playlist?.trackIds)
    }

    @Test
    fun observePlaylists_populatesTrackIds() = runTest {
        fakeDao.insert(CachedPlaylist(id = "p1", name = "Mix", trackIds = "t1, t2 ,t3", trackCount = 3))

        val playlists = repository.observePlaylists().first()
        assertEquals(listOf("t1", "t2", "t3"), playlists.first().trackIds)
    }

    @Test
    fun addTracksToPlaylist_trimsIncomingIdsBeforeStoring() = runTest {
        val created = repository.createPlaylist("Chill")
        repository.addTracksToPlaylist(created.id, listOf(" t1 ", "t2", " t3"))

        val updated = repository.getById(created.id)
        assertEquals(listOf("t1", "t2", "t3"), updated?.trackIds)
    }

    // --- 3B: adding tracks ---

    @Test
    fun addTracksToPlaylist_addsSingleTrack() = runTest {
        val created = repository.createPlaylist("Chill")
        repository.addTracksToPlaylist(created.id, listOf("t1"))

        val updated = repository.getById(created.id)
        assertEquals(listOf("t1"), updated?.trackIds)
        assertEquals(1, updated?.trackCount)
    }

    @Test
    fun addTracksToPlaylist_appendsSeveralTracksPreservingSelectionOrder() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A", "B"))
        repository.addTracksToPlaylist(created.id, listOf("D", "C"))

        val updated = repository.getById(created.id)
        assertEquals(listOf("A", "B", "D", "C"), updated?.trackIds)
        assertEquals(4, updated?.trackCount)
    }

    @Test
    fun addTracksToPlaylist_ignoresTrackAlreadyInPlaylist() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A", "B"))
        repository.addTracksToPlaylist(created.id, listOf("B", "C"))

        val updated = repository.getById(created.id)
        assertEquals(listOf("A", "B", "C"), updated?.trackIds)
        assertEquals(3, updated?.trackCount)
    }

    @Test
    fun addTracksToPlaylist_updatesTrackCount() = runTest {
        val created = repository.createPlaylist("Chill")
        repository.addTracksToPlaylist(created.id, listOf("t1", "t2", "t3"))

        val updated = repository.getById(created.id)
        assertEquals(3, updated?.trackCount)
    }

    @Test
    fun addTracksToPlaylist_persistsAcrossNewRepositoryInstance() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A"))
        repository.addTracksToPlaylist(created.id, listOf("B", "C"))

        // Simulate closing and reopening the app: a fresh Repository over the same DAO.
        val reopened = PlaylistRepository(fakeDao, mockk(relaxed = true), LocalMediaRepository())
        val reloaded = reopened.getById(created.id)
        assertEquals(listOf("A", "B", "C"), reloaded?.trackIds)
        assertEquals(3, reloaded?.trackCount)
    }

    // --- 3C: removing tracks ---

    @Test
    fun removeTrackFromPlaylist_removesExistingTrackPreservingOrderOfRest() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A", "B", "C", "D"))
        repository.removeTrackFromPlaylist(created.id, "B")

        val updated = repository.getById(created.id)
        assertEquals(listOf("A", "C", "D"), updated?.trackIds)
    }

    @Test
    fun removeTrackFromPlaylist_updatesTrackCount() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A", "B", "C"))
        repository.removeTrackFromPlaylist(created.id, "A")

        val updated = repository.getById(created.id)
        assertEquals(2, updated?.trackCount)
        assertEquals(updated?.trackIds?.size, updated?.trackCount)
    }

    @Test
    fun removeTrackFromPlaylist_removingLastTrack_leavesEmptyPlaylist() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A"))
        repository.removeTrackFromPlaylist(created.id, "A")

        val updated = repository.getById(created.id)
        assertTrue(updated?.trackIds?.isEmpty() == true)
        assertEquals(0, updated?.trackCount)
    }

    @Test
    fun removeTrackFromPlaylist_unknownTrackId_isSafeNoOp() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A", "B"))
        repository.removeTrackFromPlaylist(created.id, "does-not-exist")

        val updated = repository.getById(created.id)
        assertEquals(listOf("A", "B"), updated?.trackIds)
        assertEquals(2, updated?.trackCount)
    }

    @Test
    fun removeTrackFromPlaylist_doesNotAffectOtherTracks() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A", "B", "C"))
        repository.removeTrackFromPlaylist(created.id, "B")

        val updated = repository.getById(created.id)
        assertTrue(updated?.trackIds?.contains("A") == true)
        assertTrue(updated?.trackIds?.contains("C") == true)
        assertTrue(updated?.trackIds?.contains("B") == false)
    }

    @Test
    fun removeTrackFromPlaylist_unknownPlaylistId_isSafeNoOp() = runTest {
        repository.removeTrackFromPlaylist("does-not-exist", "A")
        assertTrue(repository.getAllPlaylists().isEmpty())
    }

    @Test
    fun removeTrackFromPlaylist_persistsAcrossNewRepositoryInstance() = runTest {
        val created = repository.createPlaylist("Chill", listOf("A", "B", "C"))
        repository.removeTrackFromPlaylist(created.id, "B")

        // Simulate closing and reopening the app: a fresh Repository over the same DAO.
        val reopened = PlaylistRepository(fakeDao, mockk(relaxed = true), LocalMediaRepository())
        val reloaded = reopened.getById(created.id)
        assertEquals(listOf("A", "C"), reloaded?.trackIds)
        assertEquals(2, reloaded?.trackCount)
    }

    // --- resolving trackIds to Track, preserving order ---

    @Test
    fun getTracksForPlaylist_resolvesInStoredOrder() = runTest {
        val trackDao = mockk<TrackDao>()
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, CountingLocalMediaRepository(emptyList()))
        coEvery { trackDao.getTrackBySource("peer-a", "trackC") } returns cachedTrack("trackC", "C")
        coEvery { trackDao.getTrackBySource("peer-a", "trackA") } returns cachedTrack("trackA", "A")
        coEvery { trackDao.getTrackBySource("peer-a", "trackB") } returns cachedTrack("trackB", "B")

        val playlist = Playlist(id = "p1", name = "Ordered", trackIds = listOf("trackC", "trackA", "trackB"), trackCount = 3, sourceId = "peer-a")
        val tracks = repoWithTracks.getTracksForPlaylist(playlist)

        assertEquals(listOf("C", "A", "B"), tracks.map { it.title })
    }

    @Test
    fun getTracksForPlaylist_skipsMissingTrack() = runTest {
        val trackDao = mockk<TrackDao>()
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, CountingLocalMediaRepository(emptyList()))
        coEvery { trackDao.getTrackBySource("peer-a", "t1") } returns cachedTrack("t1", "One")
        coEvery { trackDao.getTrackBySource("peer-a", "ghost") } returns null

        val playlist = Playlist(id = "p1", name = "Mix", trackIds = listOf("t1", "ghost"), trackCount = 2, sourceId = "peer-a")
        val tracks = repoWithTracks.getTracksForPlaylist(playlist)

        assertEquals(1, tracks.size)
        assertEquals("One", tracks.first().title)
    }

    @Test
    fun getTracksForPlaylist_resolvesLocalTrackFromLocalMediaRepository() = runTest {
        val trackDao = mockk<TrackDao>(relaxed = true)
        val localMedia = CountingLocalMediaRepository(
            listOf(Track(id = "local_1", title = "Device Song", artist = "Local Artist")),
        )
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, localMedia)

        val playlist = Playlist(id = "p1", name = "Mix", trackIds = listOf("local_1"), trackCount = 1)
        val tracks = repoWithTracks.getTracksForPlaylist(playlist)

        assertEquals(listOf("Device Song"), tracks.map { it.title })
    }

    @Test
    fun resolvePlaylistTracks_duplicateLocalIdIsAmbiguousInsteadOfLastWins() = runTest {
        val localMedia = CountingLocalMediaRepository(listOf(
            Track(id = "collision", title = "First", filepath = "/music/a.flac"),
            Track(id = "collision", title = "Second", filepath = "/music/b.flac"),
            Track(id = "unique", title = "Unique", filepath = "/music/c.flac"),
        ))
        val repo = PlaylistRepository(fakeDao, mockk<TrackDao>(relaxed = true), localMedia)
        val playlist = Playlist(id = "p1", name = "Mix", trackIds = listOf("collision", "unique"), trackCount = 2)
        val resolved = repo.resolvePlaylistTracks(playlist)
        assertEquals(listOf("collision"), resolved.ambiguousTrackIds)
        assertEquals(listOf("unique"), resolved.tracks.map { it.id })
        assertEquals(1, localMedia.loadTracksCallCount)
    }

    @Test
    fun getTracksForPlaylist_resolvesRemoteTrackFromTrackDao() = runTest {
        val trackDao = mockk<TrackDao>()
        coEvery { trackDao.getTrackBySource("peer-a", "remote_1") } returns cachedTrack("remote_1", "Synced Song")
        val localMedia = CountingLocalMediaRepository(emptyList())
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, localMedia)

        val playlist = Playlist(id = "p1", name = "Mix", trackIds = listOf("remote_1"), trackCount = 1, sourceId = "peer-a")
        val tracks = repoWithTracks.getTracksForPlaylist(playlist)

        assertEquals(listOf("Synced Song"), tracks.map { it.title })
    }

    @Test
    fun getTracksForPlaylist_mixedLocalAndRemote_preservesStoredOrder() = runTest {
        val trackDao = mockk<TrackDao>()
        // A legacy local playlist may contain an old remote reference. It is preserved
        // as unresolved, never borrowed from another cached source.
        coEvery { trackDao.getTracksById("remote_A") } returns listOf(cachedTrack("remote_A", "A"))
        val localMedia = CountingLocalMediaRepository(
            listOf(
                Track(id = "local_C", title = "C"),
                Track(id = "local_B", title = "B"),
            ),
        )
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, localMedia)

        val playlist = Playlist(
            id = "p1",
            name = "Mixed",
            trackIds = listOf("local_C", "remote_A", "local_B"),
            trackCount = 3,
        )
        val tracks = repoWithTracks.getTracksForPlaylist(playlist)

        assertEquals(listOf("C", "B"), tracks.map { it.title })
    }

    @Test
    fun getTracksForPlaylist_idMissingFromBothSources_isOmitted() = runTest {
        val trackDao = mockk<TrackDao>()
        coEvery { trackDao.getTracksById(any()) } returns emptyList()
        val localMedia = CountingLocalMediaRepository(emptyList())
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, localMedia)

        val playlist = Playlist(id = "p1", name = "Mix", trackIds = listOf("ghost"), trackCount = 1)
        val tracks = repoWithTracks.getTracksForPlaylist(playlist)

        assertTrue(tracks.isEmpty())
    }

    @Test
    fun getTracksForPlaylist_callsLocalLoadTracksExactlyOnce() = runTest {
        val trackDao = mockk<TrackDao>(relaxed = true)
        val localMedia = CountingLocalMediaRepository(
            listOf(
                Track(id = "local_1", title = "One"),
                Track(id = "local_2", title = "Two"),
                Track(id = "local_3", title = "Three"),
            ),
        )
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, localMedia)

        val playlist = Playlist(
            id = "p1",
            name = "Mix",
            trackIds = listOf("local_1", "local_2", "local_3"),
            trackCount = 3,
        )
        repoWithTracks.getTracksForPlaylist(playlist)

        assertEquals(1, localMedia.loadTracksCallCount)
    }

    @Test
    fun getTracksForPlaylist_emptyTrackIds_doesNotQueryLocalLibrary() = runTest {
        val trackDao = mockk<TrackDao>(relaxed = true)
        val localMedia = CountingLocalMediaRepository(emptyList())
        val repoWithTracks = PlaylistRepository(fakeDao, trackDao, localMedia)

        val playlist = Playlist(id = "p1", name = "Empty", trackIds = emptyList(), trackCount = 0)
        val tracks = repoWithTracks.getTracksForPlaylist(playlist)

        assertTrue(tracks.isEmpty())
        assertEquals(0, localMedia.loadTracksCallCount)
    }

    @Test
    fun addAlbumToPlaylist_appendsTracksToPlaylist() = runTest {
        val created = repository.createPlaylist("Album Dest", listOf("t_init"))
        val albumTracks = listOf(
            Track(id = "trk_alb_1", title = "Album Song 1"),
            Track(id = "trk_alb_2", title = "Album Song 2"),
        )
        val result = repository.addAlbumToPlaylist(created.id, albumTracks)
        assertTrue(result is PlaylistRepository.PlaylistAddResult.Success)
        assertEquals(2, (result as PlaylistRepository.PlaylistAddResult.Success).addedCount)
        assertEquals(3, result.totalCount)

        val updated = repository.getById(created.id)
        assertNotNull(updated)
        assertEquals(listOf("t_init", "trk_alb_1", "trk_alb_2"), updated?.trackIds)
        assertEquals(3, updated?.trackCount)
    }

    @Test
    fun addAlbumToPlaylist_playlistNotFound_returnsPlaylistNotFound() = runTest {
        val albumTracks = listOf(Track(id = "trk_alb_1", title = "Album Song 1"))
        val result = repository.addAlbumToPlaylist("non_existent_id", albumTracks)
        assertEquals(PlaylistRepository.PlaylistAddResult.PlaylistNotFound, result)
    }

    @Test
    fun addAlbumToPlaylist_emptyTracks_returnsEmptyTracks() = runTest {
        val created = repository.createPlaylist("Album Dest", listOf("t_init"))
        val result = repository.addAlbumToPlaylist(created.id, emptyList())
        assertEquals(PlaylistRepository.PlaylistAddResult.EmptyTracks, result)
    }

}

private fun cachedTrack(id: String, title: String) = CachedTrack(
    id = id,
    title = title,
    artist = "Artist $title",
)

private class CountingLocalMediaRepository(
    private val tracks: List<Track>,
) : LocalMediaRepository() {
    var loadTracksCallCount = 0
        private set

    override suspend fun loadTracks(): List<Track> {
        loadTracksCallCount++
        return tracks
    }
}

private class TestPlaylistDao : PlaylistDao {
    private val playlists = mutableListOf<CachedPlaylist>()

    override suspend fun getAllPlaylists(): List<CachedPlaylist> = playlists.sortedBy { it.name }

    override suspend fun insert(playlist: CachedPlaylist) {
        playlists.removeAll { it.id == playlist.id && it.sourceId == playlist.sourceId }
        playlists.add(playlist)
    }

    override suspend fun insertAll(playlists: List<CachedPlaylist>) {
        this.playlists.addAll(playlists)
    }

    override suspend fun deleteById(id: String, sourceId: String) {
        playlists.removeAll { it.id == id && it.sourceId == sourceId }
    }

    override suspend fun getById(id: String, sourceId: String): CachedPlaylist? =
        playlists.find { it.id == id && it.sourceId == sourceId }

    override suspend fun renameById(id: String, sourceId: String, name: String) {
        val index = playlists.indexOfFirst { it.id == id && it.sourceId == sourceId }
        if (index >= 0) playlists[index] = playlists[index].copy(name = name)
    }

    override suspend fun updateTrackIds(id: String, sourceId: String, trackIds: String) {
        val index = playlists.indexOfFirst { it.id == id && it.sourceId == sourceId }
        if (index >= 0) playlists[index] = playlists[index].copy(trackIds = trackIds)
    }

    override suspend fun updateTrackIdsAndCount(
        id: String,
        sourceId: String,
        trackIds: String,
        trackCount: Int,
    ) {
        val index = playlists.indexOfFirst { it.id == id && it.sourceId == sourceId }
        if (index >= 0) playlists[index] = playlists[index].copy(trackIds = trackIds, trackCount = trackCount)
    }

    var beforeExactWrite: (suspend () -> Unit)? = null
    private suspend fun exactIndex(id: String, sourceId: String, oldName: String, oldIds: String, oldCount: Int): Int {
        val hook = beforeExactWrite
        beforeExactWrite = null
        hook?.invoke()
        return playlists.indexOfFirst { it.id == id && it.sourceId == sourceId && it.name == oldName &&
            it.trackIds == oldIds && it.trackCount == oldCount }
    }
    override suspend fun ui9DeleteExact(id: String, sourceId: String, oldName: String, oldIds: String, oldCount: Int): Int {
        val index = exactIndex(id, sourceId, oldName, oldIds, oldCount)
        if (index < 0) return 0
        playlists.removeAt(index)
        return 1
    }
    override suspend fun ui9RenameExact(id: String, sourceId: String, oldName: String, oldIds: String, oldCount: Int, newName: String): Int {
        val index = exactIndex(id, sourceId, oldName, oldIds, oldCount)
        if (index < 0) return 0
        playlists[index] = playlists[index].copy(name = newName)
        return 1
    }
    override suspend fun ui9RemoveExact(id: String, sourceId: String, oldName: String, oldIds: String, oldCount: Int, newIds: String, newCount: Int): Int {
        val index = exactIndex(id, sourceId, oldName, oldIds, oldCount)
        if (index < 0) return 0
        playlists[index] = playlists[index].copy(trackIds = newIds, trackCount = newCount)
        return 1
    }

    override suspend fun deleteAll() {
        playlists.clear()
    }

    override fun observeAll(): Flow<List<CachedPlaylist>> = flowOf(playlists.sortedBy { it.name })
}
