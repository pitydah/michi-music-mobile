package org.michimusic.mobile.screens

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.core.metadata.MetadataCommittedLibraryChange
import org.michimusic.core.metadata.MetadataField
import org.michimusic.core.metadata.MetadataSnapshot
import org.michimusic.core.metadata.MetadataTarget
import org.michimusic.data.cache.AppDao

import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MediaResult
import org.michimusic.data.repository.PlaylistRepository
import org.michimusic.mobile.library.MusicRootAuthority

@OptIn(ExperimentalCoroutinesApi::class)
class AlbumsViewModelTest {

    private val localRepo = mockk<LocalMediaRepository>(relaxed = true)
    private val appDao = mockk<AppDao>(relaxed = true)
    private val playlistRepo = mockk<PlaylistRepository>(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var viewModel: AlbumsViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        viewModel = AlbumsViewModel(localRepo, appDao, playlistRepo, testDispatcher)
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `starts in loading state before loadMedia is called`() {
        assertTrue(viewModel.isLoading.value)
    }


    @Test
    fun `confirmed root revision reloads the active catalog`() = runTest(testDispatcher) {
        val revision = MutableStateFlow(0L)
        val rootAuthority = mockk<MusicRootAuthority>(relaxed = true)
        io.mockk.every { rootAuthority.revision } returns revision
        coEvery { localRepo.fetchAlbumsResult() } returns MediaResult.Success(emptyList())
        coEvery { appDao.getVerifiedTopTracks(12) } returns emptyList()
        coEvery { appDao.getVerifiedRecentHistory(20) } returns emptyList()
        coEvery { playlistRepo.getAllPlaylists() } returns emptyList()
        val scoped = AlbumsViewModel(
            localRepo,
            appDao,
            playlistRepo,
            testDispatcher,
            rootAuthority = rootAuthority,
        )

        scoped.loadMedia()
        testScheduler.advanceUntilIdle()
        revision.value = 1L
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 2) { localRepo.fetchAlbumsResult() }
    }

    @Test
    fun `loadMedia flips isLoading to false once it completes`() = runTest(testDispatcher) {
        coEvery { localRepo.fetchAlbumsResult() } returns MediaResult.Success(emptyList())
        coEvery { appDao.getVerifiedTopTracks(12) } returns emptyList()
        coEvery { appDao.getVerifiedRecentHistory(20) } returns emptyList()
        coEvery { playlistRepo.getAllPlaylists() } returns emptyList()

        viewModel.loadMedia()
        assertTrue(viewModel.isLoading.value)

        testScheduler.advanceUntilIdle()

        assertFalse(viewModel.isLoading.value)
    }

    @Test
    fun `loadMedia fetches albums, top tracks, recent tracks and playlists`() = runTest(testDispatcher) {
        val t1 = Track(id = "t1", title = "Track 1", artist = "Artist", album = "Album", duration = 100, size = 1000, format = "mp3", bitrate = 128, sampleRate = 44100, channels = 2, coverId = "", trackNumber = 1, year = 2020, filepath = "/path", source = org.michimusic.core.models.TrackSource.LOCAL)
        val t2 = Track(id = "t2", title = "Track 2", artist = "Artist", album = "Album", duration = 100, size = 1000, format = "mp3", bitrate = 128, sampleRate = 44100, channels = 2, coverId = "", trackNumber = 2, year = 2020, filepath = "/path", source = org.michimusic.core.models.TrackSource.LOCAL)
        
        val album = org.michimusic.core.models.Album(id = "a1", title = "Album", artist = "Artist", coverId = "", year = 2020)
        val localAlbum = LocalMediaRepository.LocalAlbum(album = album, tracks = listOf(t1, t2))

        coEvery { localRepo.fetchAlbumsResult() } returns MediaResult.Success(listOf(localAlbum))
        coEvery { appDao.getVerifiedTopTracks(12) } returns listOf(org.michimusic.data.cache.PlayCountEntity("t1", 10, ownerKey = requireNotNull(org.michimusic.data.cache.ui9HistoryOwnerKey(t1))))
        coEvery { appDao.getVerifiedRecentHistory(20) } returns listOf(org.michimusic.data.cache.HistoryEntity(trackId = "t2", playedAt = 1000L, ownerKey = requireNotNull(org.michimusic.data.cache.ui9HistoryOwnerKey(t2))))
        coEvery { playlistRepo.getAllPlaylists() } returns listOf(Playlist("p1", "My Playlist", emptyList()))

        viewModel.loadMedia()
        testScheduler.advanceUntilIdle()

        assertEquals(1, viewModel.albums.value.size)
        assertEquals(2, viewModel.allTracks.value.size)
        
        assertEquals(1, viewModel.topTracks.value.size)
        assertEquals("t1", viewModel.topTracks.value[0].id)

        assertEquals(1, viewModel.recentTracks.value.size)
        assertEquals("t2", viewModel.recentTracks.value[0].id)

        assertEquals(1, viewModel.playlists.value.size)
    }

    @Test
    fun `exact metadata change patches loaded lists without requerying MediaStore`() =
        runTest(testDispatcher) {
            val uri = "content://media/external/audio/media/7"
            val before = Track(
                id = "local_7",
                title = "Before",
                artist = "Artist",
                album = "Old Album",
                albumId = "17",
                duration = 100,
                size = 1000,
                format = "mp3",
                filepath = uri,
                source = org.michimusic.core.models.TrackSource.LOCAL,
            )
            val after = before.copy(
                title = "After",
                album = "New Album",
                albumId = "",
                size = 1200,
                contentHash = "b".repeat(64),
            )
            val initialAlbum = LocalMediaRepository.LocalAlbum(
                album = org.michimusic.core.models.Album(
                    id = "a1",
                    title = before.album,
                    artist = before.artist,
                    coverId = "",
                    year = 0,
                ),
                tracks = listOf(before),
            )
            val changedAlbum = LocalMediaRepository.LocalAlbum(
                album = org.michimusic.core.models.Album(
                    id = "a2",
                    title = after.album,
                    artist = after.artist,
                    coverId = "",
                    year = 0,
                ),
                tracks = listOf(after),
            )
            val change = MetadataCommittedLibraryChange(
                transactionId = "tx-selective-refresh",
                sourceId = "lib_device_local",
                trackId = before.id,
                uri = uri,
                changedFields = setOf(MetadataField.TITLE, MetadataField.ALBUM),
                resourceOperations = emptySet(),
                snapshot = MetadataSnapshot(
                    target = MetadataTarget(
                        sourceId = "lib_device_local",
                        trackId = before.id,
                        uri = uri,
                        evidenceToken = "post-readback",
                    ),
                    tagsVerified = true,
                    known = mapOf(
                        MetadataField.TITLE to listOf(after.title),
                        MetadataField.ALBUM to listOf(after.album),
                    ),
                ),
                previousRevision = 4,
                committedRevision = 5,
                committedBytes = after.size,
                committedSha256 = after.contentHash,
            )
            coEvery { localRepo.fetchAlbumsResult() } returns
                MediaResult.Success(listOf(initialAlbum))
            coEvery { appDao.getVerifiedTopTracks(12) } returns
                listOf(org.michimusic.data.cache.PlayCountEntity(before.id, 10, ownerKey = requireNotNull(org.michimusic.data.cache.ui9HistoryOwnerKey(before))))
            coEvery { appDao.getVerifiedRecentHistory(20) } returns
                listOf(
                    org.michimusic.data.cache.HistoryEntity(
                        trackId = before.id,
                        playedAt = 1,
                        ownerKey = requireNotNull(org.michimusic.data.cache.ui9HistoryOwnerKey(before)),
                    ),
                )
            coEvery { playlistRepo.getAllPlaylists() } returns emptyList()
            coEvery { localRepo.applyMetadataCommittedChange(change) } returns
                LocalMediaRepository.MetadataCachePatch.Applied(
                    after,
                    listOf(after),
                    listOf(changedAlbum),
                )

            viewModel.loadMedia()
            testScheduler.advanceUntilIdle()
            viewModel.applyMetadataChange(change)
            viewModel.applyMetadataChange(change)
            testScheduler.advanceUntilIdle()

            assertEquals("After", viewModel.allTracks.value.single().title)
            assertEquals("New Album", viewModel.albums.value.single().album.title)
            assertEquals("After", viewModel.topTracks.value.single().title)
            assertEquals("After", viewModel.recentTracks.value.single().title)
            coVerify(exactly = 1) { localRepo.fetchAlbumsResult() }
            coVerify(exactly = 1) { localRepo.applyMetadataCommittedChange(change) }
            coVerify(exactly = 0) { localRepo.invalidateCache() }
        }

    @Test
    fun `createPlaylist persists via repository and refreshes playlists state`() = runTest(testDispatcher) {
        val created = Playlist("p2", "Synthwave Nights", emptyList(), trackCount = 0)
        coEvery { playlistRepo.createPlaylist("Synthwave Nights") } returns created
        coEvery { playlistRepo.getAllPlaylists() } returns listOf(created)

        var completed = false
        viewModel.createPlaylist("Synthwave Nights") { completed = true }
        testScheduler.advanceUntilIdle()

        coVerify { playlistRepo.createPlaylist("Synthwave Nights") }
        assertEquals(1, viewModel.playlists.value.size)
        assertEquals("Synthwave Nights", viewModel.playlists.value.first().name)
        assertTrue(completed)
    }

    @Test
    fun `createPlaylist with blank name does not call repository`() = runTest(testDispatcher) {
        var result: CreatePlaylistResult? = null
        viewModel.createPlaylist("   ") { result = it }
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 0) { playlistRepo.createPlaylist(any()) }
        assertEquals(CreatePlaylistResult.BlankName, result)
    }

    @Test
    fun `loadMedia populates downloadedTrackIds asynchronously on IO dispatcher`() = runTest(testDispatcher) {
        val temp = java.io.File.createTempFile("downloaded_test_track", ".flac")
        temp.writeBytes(byteArrayOf(1, 2, 3, 4))
        try {
            val downloadedTrack = Track(
                id = "dl_1",
                title = "Downloaded Track",
                artist = "Artist",
                album = "Album",
                duration = 100,
                filepath = temp.absolutePath,
                source = org.michimusic.core.models.TrackSource.LOCAL,
            )
            val nonDownloadedTrack = Track(
                id = "stream_1",
                title = "Streaming Track",
                artist = "Artist",
                album = "Album",
                duration = 100,
                filepath = "/non/existent/path/song.mp3",
                source = org.michimusic.core.models.TrackSource.LOCAL,
            )

            val album = org.michimusic.core.models.Album(id = "a1", title = "Album", artist = "Artist", coverId = "", year = 2020)
            val localAlbum = LocalMediaRepository.LocalAlbum(album = album, tracks = listOf(downloadedTrack, nonDownloadedTrack))

            coEvery { localRepo.fetchAlbumsResult() } returns MediaResult.Success(listOf(localAlbum))
            coEvery { appDao.getVerifiedTopTracks(12) } returns emptyList()
            coEvery { appDao.getVerifiedRecentHistory(20) } returns emptyList()
            coEvery { playlistRepo.getAllPlaylists() } returns emptyList()

            viewModel.loadMedia()
            testScheduler.advanceUntilIdle()

            val downloaded = viewModel.downloadedTrackIds.value
            assertTrue("Downloaded track id must be present in downloadedTrackIds", downloaded.contains("dl_1"))
            assertFalse("Non-existent track id must not be present in downloadedTrackIds", downloaded.contains("stream_1"))
        } finally {
            temp.delete()
        }
    }
}
