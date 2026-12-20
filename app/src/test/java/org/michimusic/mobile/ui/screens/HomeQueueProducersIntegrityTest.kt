package org.michimusic.mobile.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.LibraryMembershipDao
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.PlaybackSessionState
import org.michimusic.mobile.screens.AlbumsViewModel
import org.michimusic.mobile.screens.MediaLibraryState
import org.michimusic.player.AudioController
import org.michimusic.player.PlayerState
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * MW-T13 R1.3 A01: verifies every real HomeScreen queue producer dispatches
 * exclusively eligible tracks (zero blank-ID or empty-filepath LOCAL ghost rows),
 * preserves distinct virtual CUE segments and remote tracks, and uses canonical identity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class HomeQueueProducersIntegrityTest {

    @get:Rule val rule = createComposeRule()

    private val historyDao = mockk<org.michimusic.data.cache.AppDao>(relaxed = true)
    private lateinit var koinApp: KoinApplication

    private val validA = Track(
        id = "t-valid-a", title = "Alpha Song", artist = "Artist A",
        album = "Album A", duration = 200_000L, source = TrackSource.LOCAL,
        sourceId = "dev-1", filepath = "content://media/external/audio/media/10",
    )
    private val validB = Track(
        id = "t-valid-b", title = "Beta Song", artist = "Artist B",
        album = "Album B", duration = 210_000L, source = TrackSource.LOCAL,
        sourceId = "dev-1", filepath = "content://media/external/audio/media/11",
    )
    private val cue1 = Track(
        id = "cue-v1-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-1", title = "Cue One", artist = "Artist C",
        album = "Album C", duration = 120_000L, source = TrackSource.LOCAL,
        sourceId = "dev-1", filepath = "content://media/external/audio/media/12",
    )
    private val cue2 = cue1.copy(
        id = "cue-v1-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb-2", title = "Cue Two",
    )
    private val remoteTrack = Track(
        id = "srv-track-1", title = "Remote Track", artist = "Remote Artist",
        album = "Remote Album", duration = 180_000L, source = TrackSource.STREAMING,
        sourceId = "srv-1", filepath = "",
    )
    private val ghostLocalNoPath = Track(
        id = "ghost-no-path", title = "Ghost No Path", artist = "Ghost",
        source = TrackSource.LOCAL, sourceId = "dev-1", filepath = "",
    )
    private val ghostBlankId = Track(
        id = "", title = "Ghost Blank Id", artist = "Ghost",
        source = TrackSource.LOCAL, sourceId = "dev-1",
        filepath = "content://media/external/audio/media/99",
    )
    private val duplicateAliasA = validA.copy()

    @Before
    fun setUpKoin() {
        koinApp = koinApplication {
            modules(module {
                single {
                    mockk<LibraryScopeStore>(relaxed = true).also {
                        every { it.activeScope } returns MutableStateFlow<LibraryScope>(LibraryScope.All)
                        every { it.hydrated } returns MutableStateFlow(false)
                    }
                }
                single { mockk<LibraryMembershipDao>(relaxed = true) }
                single {
                    mockk<MusicRootAuthority>(relaxed = true).also {
                        every { it.revision } returns MutableStateFlow(0L)
                    }
                }
            })
        }
    }

    @After
    fun tearDownKoin() {
        koinApp.close()
    }

    private fun mountHome(
        allTracks: List<Track>,
        recentTracks: List<Track> = emptyList(),
        favoriteTracks: List<Track> = emptyList(),
        topTracks: List<Track> = emptyList(),
        capturedQueues: MutableList<Pair<List<Track>, Int>>,
    ) {
        val vm = mockk<AlbumsViewModel>(relaxed = true)
        every { vm.mediaState } returns MutableStateFlow(MediaLibraryState.READY)
        every { vm.allTracks } returns MutableStateFlow(allTracks)
        every { vm.albums } returns MutableStateFlow(emptyList())
        every { vm.playlists } returns MutableStateFlow(emptyList())
        every { vm.isLoading } returns MutableStateFlow(false)
        every { vm.error } returns MutableStateFlow(null)
        every { vm.recentTracks } returns MutableStateFlow(recentTracks)
        every { vm.topTracks } returns MutableStateFlow(topTracks)
        every { vm.favoriteTracks } returns MutableStateFlow(favoriteTracks)

        val session = mockk<PlaybackSessionManager>(relaxed = true)
        every { session.sessionState } returns MutableStateFlow(PlaybackSessionState())
        every { session.playQueue(any(), any()) } answers {
            val q = firstArg<List<Track>>()
            val idx = secondArg<Int>()
            capturedQueues.add(q to idx)
        }
        val audio = mockk<AudioController>(relaxed = true)
        every { audio.state } returns MutableStateFlow(PlayerState())

        val content: @Composable () -> Unit = {
            KoinIsolatedContext(koinApp) {
                HomeScreen(viewModel = vm, sessionManager = session, audioController = audio, historyDao = historyDao)
            }
        }
        rule.setContent(content)
    }

    @Test
    fun heroPlayAllShuffleAndEditorialQuickPicksExcludeIneligibleAndPreserveCueAndRemote() {
        val captured = mutableListOf<Pair<List<Track>, Int>>()
        val mixedLibrary = listOf(
            validA, duplicateAliasA, ghostLocalNoPath, ghostBlankId, validB, cue1, cue2, remoteTrack,
        )
        mountHome(
            allTracks = mixedLibrary,
            recentTracks = listOf(validA, ghostLocalNoPath),
            favoriteTracks = listOf(validA, ghostLocalNoPath, validA), // intentional repeat preserved
            topTracks = listOf(validB, ghostBlankId),
            capturedQueues = captured,
        )

        // 1. "Todo" (Play All)
        rule.onNodeWithTag("quick_play_button").performClick()
        // 2. "Mezclar" (Shuffle)
        rule.onNodeWithTag("shuffle_button").performClick()
        // 3. "Escuchar" (Hero featured track)
        rule.onNodeWithTag("m60_feature_play").performClick()
        // 4. Recent card click
        rule.onNodeWithTag("home_scroll_list").performScrollToNode(hasText("Alpha Song"))
        rule.onNodeWithTag("recent_track_${validA.id}").performClick()
        // 5. QuickPicks editorial track click ("Beta Song")
        rule.onNodeWithTag("home_scroll_list").performScrollToNode(hasText("Explora tu biblioteca"))
        rule.onNodeWithText("Cue One").performClick()

        assertEquals("Expected 5 playQueue dispatches", 5, captured.size)
        val expectedIds = setOf(validA.id, validB.id, cue1.id, cue2.id, remoteTrack.id)
        for ((queue, idx) in captured) {
            assertTrue("Index out of bounds: $idx in ${queue.size}", idx in queue.indices)
            assertFalse("Blank ID leaked into queue", queue.any { it.id.isBlank() })
            assertFalse("LOCAL ghost without filepath leaked", queue.any { it.id == ghostLocalNoPath.id })
            assertEquals("Canonical eligible set mismatch", expectedIds, queue.map { it.id }.toSet())
            assertEquals("Exact alias duplicate leaked into eligibleQueue", 5, queue.size)
        }
        // Specific index check on editorial click for cue1 (must preserve cue1 vs cue2).
        val cueDispatch = captured.last()
        assertEquals(cue1.id, cueDispatch.first[cueDispatch.second].id)
    }

    @Test
    fun collectionShortcutsFilterIneligibleWhilePreservingIntentionalFavoritesRepeats() {
        val captured = mutableListOf<Pair<List<Track>, Int>>()
        mountHome(
            allTracks = listOf(validA, validB),
            favoriteTracks = listOf(validA, ghostLocalNoPath, validA),
            topTracks = listOf(validB, ghostBlankId),
            recentTracks = listOf(validA, ghostLocalNoPath),
            capturedQueues = captured,
        )
        rule.onNodeWithTag("home_scroll_list").performScrollToNode(hasText("Favoritos"))
        rule.onNodeWithText("Favoritos").performClick()
        rule.onNodeWithText("Más Escuchadas").performClick()

        assertTrue("Expected at least 1 collection dispatch", captured.isNotEmpty())
        val favQueue = captured.first().first
        assertEquals(listOf(validA.id, validA.id), favQueue.map { it.id })
        assertFalse(favQueue.any { it.id == ghostLocalNoPath.id })
    }
}
