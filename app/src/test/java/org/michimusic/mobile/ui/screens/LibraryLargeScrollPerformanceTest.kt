package org.michimusic.mobile.ui.screens

import android.Manifest
import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.KoinApplication
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.data.cache.AppDao
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.FavoritesRepository
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MediaCoverage
import org.michimusic.data.repository.MediaResult
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.data.repository.PlaylistRepository
import org.michimusic.mobile.library.LibraryScopeResolution
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.screens.AlbumsViewModel
import org.michimusic.mobile.screens.GenreLibraryViewModel
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * SCN-117 / TOUCH-66: scrolling a large library must not trigger another
 * MediaStore sweep and must not recompose the screen shell or materialize the
 * whole catalog on every scroll step.
 *
 * The screen is real ([AlbumsScreen]) and the state holder is real
 * ([AlbumsViewModel]); only the catalog provider is a counting fake so the test
 * can observe whether a scroll caused a second `fetchAlbumsResult()`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w393dp-h900dp")
class LibraryLargeScrollPerformanceTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var koinApp: KoinApplication
    private lateinit var repository: CountingLibraryRepository
    private lateinit var albumsViewModel: AlbumsViewModel
    private val bodyObservations = AtomicInteger(0)

    private val trackCount = 1_200
    private val tracksPerAlbum = 20

    private class CountingLibraryRepository(
        private val albums: List<LocalMediaRepository.LocalAlbum>,
    ) : LocalMediaRepository() {
        val fetchCalls = AtomicInteger(0)
        val invalidations = AtomicInteger(0)

        override suspend fun fetchAlbumsResult(): MediaResult<List<LocalMediaRepository.LocalAlbum>> {
            fetchCalls.incrementAndGet()
            return MediaResult.Success(albums, MediaCoverage.FULL)
        }

        override suspend fun invalidateCache() {
            invalidations.incrementAndGet()
        }
    }

    @Before
    fun setUp() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(application)
            .grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)

        val tracks = (0 until trackCount).map { index ->
            val albumIndex = index / tracksPerAlbum
            Track(
                id = "track-$index",
                title = "Pista ${index.toString().padStart(4, '0')}",
                artist = "Artista ${index % 10}",
                album = "Álbum $albumIndex",
                albumId = "album-$albumIndex",
                duration = 180_000L + index,
            )
        }
        val albums = tracks.chunked(tracksPerAlbum).mapIndexed { index, group ->
            LocalMediaRepository.LocalAlbum(
                album = Album(id = "album-$index", title = "Álbum $index"),
                tracks = group,
            )
        }
        repository = CountingLibraryRepository(albums)

        val appDao = mockk<AppDao>(relaxed = true)
        val playlistRepository = mockk<PlaylistRepository>(relaxed = true)
        albumsViewModel = AlbumsViewModel(
            repo = repository,
            appDao = appDao,
            playlistRepo = playlistRepository,
            ioDispatcher = Dispatchers.IO,
        )
        // `AlbumsScreen` calls this directly during composition, so counting the
        // calls is a real measure of its body recompositions.
        val favorites = mockk<FavoritesRepository>(relaxed = true)
        every { favorites.observeFavoriteTrackIds() } answers {
            bodyObservations.incrementAndGet()
            flowOf(emptySet())
        }
        val scopeStore = mockk<LibraryScopeStore>(relaxed = true)
        val scopeSnap = org.michimusic.mobile.library.LibraryScopeSnapshot(LibraryScopeResolution.Loading, 0L)
        every { scopeStore.activeScope } returns MutableStateFlow<LibraryScope>(LibraryScope.All)
        every { scopeStore.resolution } returns MutableStateFlow(scopeSnap.resolution)
        every { scopeStore.snapshot } returns MutableStateFlow(scopeSnap)
        every { scopeStore.currentSnapshot() } returns scopeSnap
        val libraryRepository = mockk<MusicLibraryRepository>(relaxed = true)
        every { libraryRepository.observeLibraries() } returns flowOf(emptyList())
        val audio = mockk<org.michimusic.player.AudioController>(relaxed = true)
        every { audio.state } returns MutableStateFlow(org.michimusic.player.PlayerState())
        val session = mockk<org.michimusic.mobile.playback.PlaybackSessionManager>(relaxed = true)
        every { session.sessionState } returns MutableStateFlow(
            org.michimusic.mobile.playback.PlaybackSessionState(),
        )

        koinApp = koinApplication {
            modules(
                module {
                    viewModel { albumsViewModel }
                    viewModel { mockk<GenreLibraryViewModel>(relaxed = true) }
                    single { audio }
                    single { session }
                    single { scopeStore }
                    single { libraryRepository }
                    single { mockk<MichiDatabase>(relaxed = true) }
                    single { mockk<MusicRootAuthority>(relaxed = true) }
                    single { favorites }
                },
            )
        }
    }

    private fun visibleTrackTitles(): List<String> =
        compose.onAllNodes(hasText("Pista ", substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)
                    ?.joinToString(separator = "") { it.text }
            }
            .filter { it.startsWith("Pista ") }
            .distinct()

    private fun maxVisibleIndex(titles: List<String>): Int =
        titles.mapNotNull { it.removePrefix("Pista ").trim().toIntOrNull() }.maxOrNull() ?: -1

    @Test
    fun largeLibraryScrollDoesNotRescanOrRecomposeTheScreen() {
        compose.setContent {
            KoinIsolatedContext(koinApp) {
                MichiTheme {
                    Box(Modifier.fillMaxSize()) {
                        AlbumsScreen()
                    }
                }
            }
        }

        compose.waitUntil(timeoutMillis = 15_000) {
            albumsViewModel.allTracks.value.size == trackCount && !albumsViewModel.isLoading.value
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            visibleTrackTitles().contains("Pista 0000")
        }
        compose.waitForIdle()

        val scanBaseline = repository.fetchCalls.get()
        val invalidationBaseline = repository.invalidations.get()
        val bodyRecompositionBaseline = bodyObservations.get()
        val catalogReference = albumsViewModel.allTracks.value
        val before = visibleTrackTitles()
        assertTrue("the large library did not render its first rows: $before", before.contains("Pista 0000"))

        repeat(12) {
            compose.onNodeWithTag("library_songs_list")
                .performTouchInput { swipeUp() }
            compose.waitForIdle()
        }

        val afterTouch = visibleTrackTitles()
        assertTrue(
            "the finger scroll did not move the viewport: before=$before after=$afterTouch",
            afterTouch != before,
        )
        assertFalse(
            "the viewport stayed on the first rows after twelve swipes",
            afterTouch.contains("Pista 0000"),
        )
        assertTrue(
            "twelve swipes over 1200 tracks only reached ${maxVisibleIndex(afterTouch)}",
            maxVisibleIndex(afterTouch) >= 20,
        )

        // Jump deep into the same real list; a lazy list must still materialize
        // only a viewport-sized window.
        compose.onNodeWithTag("library_songs_list").performScrollToIndex(trackCount - 20)
        compose.waitForIdle()
        val deep = visibleTrackTitles()
        assertTrue("the deep scroll did not land near the end: $deep", maxVisibleIndex(deep) >= trackCount - 40)
        assertTrue(
            "the list materialized ${deep.size} rows for a ${trackCount}-track library",
            deep.size <= 60,
        )

        assertEquals(
            "scroll caused an extra catalog scan",
            scanBaseline,
            repository.fetchCalls.get(),
        )
        assertEquals(
            "scroll invalidated the authorized catalog cache",
            invalidationBaseline,
            repository.invalidations.get(),
        )
        assertSame(
            "scroll republished the whole catalog snapshot",
            catalogReference,
            albumsViewModel.allTracks.value,
        )
        assertEquals(
            "scroll recomposed the whole library screen body",
            bodyRecompositionBaseline,
            bodyObservations.get(),
        )

        // Positive control: the two counters above are sensitive. An explicit
        // reload must move both the scan counter and the body recomposition
        // counter; otherwise their stability during scroll would prove nothing.
        albumsViewModel.loadMedia(forceRefresh = true)
        compose.waitUntil(timeoutMillis = 10_000) {
            repository.fetchCalls.get() > scanBaseline && bodyObservations.get() > bodyRecompositionBaseline
        }
        assertTrue(
            "the rescan counter is not sensitive to an explicit reload",
            repository.fetchCalls.get() > scanBaseline,
        )
        assertTrue(
            "the body recomposition probe is not sensitive to an explicit reload",
            bodyObservations.get() > bodyRecompositionBaseline,
        )
    }
}
