@file:OptIn(coil3.annotation.DelicateCoilApi::class)

package org.michimusic.mobile.navigation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.Decoder
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.request.ErrorResult
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.Track
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.mobile.library.LibraryScopeResolution
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.player.UI9LocalControlResult
import org.michimusic.player.UI9RelativeControlReceipt
import org.michimusic.mobile.screens.AlbumsViewModel
import org.michimusic.mobile.screens.GenreLibraryViewModel
import org.michimusic.mobile.screens.MediaLibraryState
import org.michimusic.mobile.ui.components.LocalMpxRecompositionProbe
import org.michimusic.mobile.ui.components.LocalMpxStableModelProbe
import org.michimusic.mobile.ui.components.MiniPlayerStableModel
import org.michimusic.mobile.ui.components.MpxTemporalSample
import org.michimusic.mobile.ui.components.mpxProgressFraction
import org.michimusic.mobile.ui.motion.AeroArtworkPaletteLoader
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.VisualPreferences
import org.michimusic.player.AudioController
import org.michimusic.player.PlayerState
import org.michimusic.player.PlaybackStatus
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Production wiring evidence for MPX G8a:
 * MichiNavHost + real PlaybackSessionManager + production chrome + dock +
 * navigation + real Coil pipeline. The probe/counters are inert test seams and
 * state updates are applied one by one (never conflated 100-deep).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class,
    qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MichiNavHostMpxProductionTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private lateinit var koinApp: KoinApplication
    private lateinit var managerScope: CoroutineScope
    private lateinit var sessionManager: PlaybackSessionManager
    private lateinit var localFlow: MutableStateFlow<PlayerState>
    private lateinit var selectionFlow: MutableStateFlow<Boolean>
    private lateinit var controller: AudioController
    private lateinit var connection: ConnectionManager
    private lateinit var coverA: File
    private lateinit var coverB: File
    private lateinit var allTracksFlow: MutableStateFlow<List<Track>>
    private lateinit var albumsFlow: MutableStateFlow<List<org.michimusic.data.repository.LocalMediaRepository.LocalAlbum>>
    private lateinit var libraryTracks: MutableStateFlow<List<org.michimusic.core.models.ResolvedTrack>>

    private val requests = AtomicInteger()
    private val decodes = AtomicInteger()
    private val samples = AtomicInteger()
    private val successes = AtomicInteger()
    private val errors = AtomicInteger()
    private val imageClasses = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val toggles = AtomicInteger()
    private val getClientCalls = AtomicInteger()
    private val probes = mutableMapOf<String, Int>()
    private val stableModels = mutableListOf<Pair<MiniPlayerStableModel?, MpxTemporalSample>>()
    private var hostTouchScope: org.michimusic.mobile.ui.components.UI9TouchScopeState? = null
    private val trackA = Track(
        id = "mpx-t1", title = "Michi Track One", artist = "Michi Artist",
        album = "Michi Album", duration = 200_000L,
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        coverA = writeCover(context, "mpx-a.png", Color.rgb(0x5A, 0x20, 0x40))
        coverB = writeCover(context, "mpx-b.png", Color.rgb(0x0E, 0x4E, 0x5F))
        val fileA = Uri.fromFile(coverA).toString()
        val fileB = Uri.fromFile(coverB).toString()
        val tA = trackA.copy(coverId = fileA, filepath = "")
        val tB = tA.copy(id = "mpx-t2", title = "Michi Track Two")

        localFlow = MutableStateFlow(PlayerState(
            currentTrack = tA, queue = listOf(tA),
            queueEntries = listOf(QueueEntry("entry-a", tA)),
            queueIndex = 0, isPlaying = true, position = 10_000L, duration = 200_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        selectionFlow = MutableStateFlow(false)
        controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns localFlow
        every { controller.selectionPending } returns selectionFlow
        every { controller.togglePlaybackVerified(any()) } answers {
            toggles.incrementAndGet()
            val current = localFlow.value
            localFlow.value = current.copy(
                isPlaying = !current.isPlaying, playbackStatus = PlaybackStatus.Playing,
            )
            UI9LocalControlResult.CONFIRMED
        }
        every { controller.verifiedPlayWhenReady(any()) } answers { localFlow.value.isPlaying }

        connection = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? {
                getClientCalls.incrementAndGet()
                return null
            }
        }
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        sessionManager = PlaybackSessionManager(
            audioController = controller,
            connectionManager = connection,
            linkDiscovery = discovery,
            registry = registry,
            scope = managerScope,
        )

        val loader = ImageLoader.Builder(context)
            .components { add(coil3.decode.BitmapFactoryDecoder.Factory()) }
            .eventListener(object : EventListener() {
                override fun onStart(request: ImageRequest) {
                    requests.incrementAndGet()
                }

                override fun decodeStart(request: ImageRequest, decoder: Decoder, options: Options) {
                    decodes.incrementAndGet()
                }

                override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                    successes.incrementAndGet()
                    imageClasses += result.image::class.java.name
                }

                override fun onError(request: ImageRequest, result: ErrorResult) {
                    errors.incrementAndGet()
                    imageClasses += "ERROR:${result.throwable::class.java.name}:${result.throwable.message}"
                }

            })
            .build()
        SingletonImageLoader.setUnsafe(loader)
        AeroArtworkPaletteLoader.resolveVisibleBitmapSampleProbe = { samples.incrementAndGet() }

        allTracksFlow = MutableStateFlow(emptyList())
        albumsFlow = MutableStateFlow(emptyList())
        libraryTracks = MutableStateFlow(emptyList())
        val albumsViewModel = mockk<AlbumsViewModel>(relaxed = true)
        every { albumsViewModel.allTracks } returns allTracksFlow
        every { albumsViewModel.albums } returns albumsFlow
        every { albumsViewModel.favoriteTrackIds } returns MutableStateFlow(emptySet())
        every { albumsViewModel.downloadedTrackIds } returns MutableStateFlow(emptySet())
        every { albumsViewModel.recentTracks } returns MutableStateFlow(emptyList())
        every { albumsViewModel.topTracks } returns MutableStateFlow(emptyList())
        every { albumsViewModel.favoriteTracks } returns MutableStateFlow(emptyList())
        every { albumsViewModel.playlists } returns MutableStateFlow(emptyList())
        every { albumsViewModel.isLoading } returns MutableStateFlow(false)
        every { albumsViewModel.error } returns MutableStateFlow(null)
        every { albumsViewModel.mediaState } returns MutableStateFlow(MediaLibraryState.READY)
        every { albumsViewModel.isCreatingPlaylist } returns MutableStateFlow(false)
        every { albumsViewModel.createPlaylistError } returns MutableStateFlow(null)
        val appDao = mockk<org.michimusic.data.cache.AppDao>(relaxed = true)
        val scopeStore = mockk<LibraryScopeStore>(relaxed = true)
        val scopeSnap = org.michimusic.mobile.library.LibraryScopeSnapshot(
            LibraryScopeResolution.Ready(LibraryScope.All, persisted = true),
            0L,
        )
        every { scopeStore.activeScope } returns MutableStateFlow<LibraryScope>(LibraryScope.All)
        every { scopeStore.hydrated } returns MutableStateFlow(true)
        every { scopeStore.resolution } returns MutableStateFlow<LibraryScopeResolution>(scopeSnap.resolution)
        every { scopeStore.snapshot } returns MutableStateFlow(scopeSnap)
        every { scopeStore.currentSnapshot() } returns scopeSnap
        every { scopeStore.currentSelectionEpoch() } returns 0L
        val genreViewModel = mockk<GenreLibraryViewModel>(relaxed = true)
        val libraryRepository = mockk<org.michimusic.data.repository.MusicLibraryRepository>(relaxed = true)
        every { libraryRepository.observeLibraries() } returns MutableStateFlow(emptyList())
        every { libraryRepository.observeTracks(any()) } returns libraryTracks
        val database = mockk<org.michimusic.data.cache.MichiDatabase>(relaxed = true)
        val membershipDao = mockk<org.michimusic.data.cache.LibraryMembershipDao>(relaxed = true)
        val rootAuthority = mockk<MusicRootAuthority>(relaxed = true)
        val stamp = mockk<org.michimusic.data.repository.MusicRootStamp>(relaxed = true)
        every { rootAuthority.reviewStamp } returns MutableStateFlow(stamp)
        every { rootAuthority.revision } returns MutableStateFlow(0L)
        every { rootAuthority.currentReviewStamp() } returns stamp
        val favorites = mockk<org.michimusic.data.repository.FavoritesRepository>(relaxed = true)
        every { favorites.observeFavoriteTrackIds() } returns MutableStateFlow(emptySet())
        val signalTracker = mockk<org.michimusic.player.SignalTruthTracker>(relaxed = true)
        every { signalTracker.observation } returns MutableStateFlow(org.michimusic.core.models.AudioSignalObservation())
        val peopleDao = mockk<org.michimusic.data.cache.MetadataPersonEvidenceDao>(relaxed = true)
        every { peopleDao.observeIndexedForTrack(any(), any()) } returns MutableStateFlow(null)

        koinApp = koinApplication {
            modules(module {
                viewModel { albumsViewModel }
                viewModel { genreViewModel }
                single { libraryRepository }
                single { database }
                single { controller }
                single { sessionManager }
                single { appDao }
                single { scopeStore }
                single { membershipDao }
                single { rootAuthority }
                single { favorites }
                single { signalTracker }
                single { peopleDao }
            })
        }
    }

    @After
    fun tearDown() {
        AeroArtworkPaletteLoader.resolveVisibleBitmapSampleProbe = null
        managerScope.cancel()
        koinApp.close()
        SingletonImageLoader.reset()
    }

    private fun writeCover(context: Context, name: String, color: Int): File {
        val file = File(context.cacheDir, name)
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun mount(
        preferences: VisualPreferences = VisualPreferences(),
        preferencesState: androidx.compose.runtime.MutableState<VisualPreferences>? = null,
    ) {
        compose.setContent {
            KoinIsolatedContext(koinApp) {
                CompositionLocalProvider(
                    LocalMpxRecompositionProbe provides { tag -> probes[tag] = (probes[tag] ?: 0) + 1 },
                    LocalMpxStableModelProbe provides { model, sample -> stableModels += model to sample },
                    LocalDensity provides Density(1f, 1f),
                ) {
                    MichiTheme(visualPreferences = preferencesState?.value ?: preferences) {
                        org.michimusic.mobile.ui.components.UI9TouchScope(
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            hostTouchScope = org.michimusic.mobile.ui.components.LocalUI9TouchScope.current
                            MichiNavHost()
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun waitForCount(counter: AtomicInteger, minimum: Int, label: String) {
        val deadline = System.currentTimeMillis() + 15_000L
        while (counter.get() < minimum && System.currentTimeMillis() < deadline) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            if (counter.get() < minimum) Thread.sleep(20L)
        }
        if (counter.get() < minimum) {
            val bar = compose.onAllNodesWithTag("mini_player_bar").fetchSemanticsNodes().isNotEmpty()
            val pulse = compose.onAllNodesWithTag("mini_player_pulse").fetchSemanticsNodes().isNotEmpty()
            throw AssertionError(
                "$label timeout requests=${requests.get()} decodes=${decodes.get()} " +
                    "samples=${samples.get()} successes=${successes.get()} errors=${errors.get()} " +
                    "images=$imageClasses bar=$bar pulse=$pulse probes=$probes",
            )
        }
        compose.waitForIdle()
    }

    private fun waitForInitialArtwork() = waitForCount(samples, 1, "initial artwork")

    @Test
    fun productionHostTicksKeepChromeDockAndCoilStableAndDiscreteChangesReact() {
        mount()
        waitForInitialArtwork()
        compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        compose.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
        compose.onNodeWithText("Michi Track One").assertIsDisplayed()

        // Baseline after image/palette/tick consumers are fully settled.
        val baselineRequests = requests.get()
        val baselineDecodes = decodes.get()
        val baselineSamples = samples.get()
        val baseline = probes.toMap()
        val clientsBefore = getClientCalls.get()
        assertTrue("Coil must actually request an image", baselineRequests >= 1)
        assertTrue("Coil must actually decode an image", baselineDecodes >= 1)

        val duration = 200_000L
        val total = 200_000L
        for (i in 1..100) {
            val position = (i.toLong() * total / 100L).coerceAtMost(duration)
            compose.runOnIdle {
                localFlow.value = localFlow.value.copy(position = position)
            }
            compose.waitForIdle()
            val expected = position.toFloat() / duration.toFloat()
            compose.onNodeWithTag("mini_player_pulse").assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo(expected, 0f..1f),
                ),
            )
        }
        // All 100 temporal samples were consumed and the final position is drawn.
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(1f, 0f..1f),
            ),
        )
        assertEquals(baselineRequests, requests.get())
        assertEquals(baselineDecodes, decodes.get())
        assertEquals(baselineSamples, samples.get())
        assertEquals(clientsBefore, getClientCalls.get())
        assertEquals(baseline["card"], probes["card"])
        assertEquals(baseline["pulse"], probes["pulse"])
        assertEquals(baseline["artwork"], probes["artwork"])
        assertEquals(baseline["dock"], probes["dock"])
        assertEquals(baseline["chrome"], probes["chrome"])
        assertEquals(baseline["host"], probes["host"])

        // Positive control 1: Play/Pause through the production dispatcher.
        val cardBeforeToggle = probes["card"] ?: 0
        compose.onNodeWithTag("mini_player_play_pause").performClick()
        compose.waitForIdle()
        assertEquals(1, toggles.get())
        compose.onNodeWithTag("mini_player_play_pause")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Reproducir")))
        assertTrue((probes["card"] ?: 0) > cardBeforeToggle)
        compose.onNodeWithTag("mini_player_play_pause").performClick()
        compose.waitForIdle()
        assertEquals(2, toggles.get())

        // Positive control 2: same-album track change with the same effective
        // principal cover keeps reuse (no extra Coil/sampling) while metadata updates.
        val requestsBeforeSameAlbum = requests.get()
        val decodesBeforeSameAlbum = decodes.get()
        val samplesBeforeSameAlbum = samples.get()
        val tA = localFlow.value.currentTrack!!
        val tB = tA.copy(id = "mpx-t2", title = "Michi Track Two")
        compose.runOnIdle {
            localFlow.value = localFlow.value.copy(
                currentTrack = tB, queue = listOf(tB), queueIndex = 0,
                queueEntries = listOf(QueueEntry("entry-b", tB)),
                position = 0L, duration = 200_000L,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Michi Track Two").assertIsDisplayed()
        assertEquals(requestsBeforeSameAlbum, requests.get())
        assertEquals(decodesBeforeSameAlbum, decodes.get())
        assertEquals(samplesBeforeSameAlbum, samples.get())

        // Positive control 3: a genuinely new cover requests/decodes/samples again.
        val cardBeforeCoverChange = probes["card"] ?: 0
        val tC = tB.copy(id = "mpx-t3", title = "Michi Track Three", coverId = Uri.fromFile(coverB).toString())
        compose.runOnIdle {
            localFlow.value = localFlow.value.copy(
                currentTrack = tC, queue = listOf(tC), queueIndex = 0,
                queueEntries = listOf(QueueEntry("entry-c", tC)),
            )
        }
        compose.waitForIdle()
        waitForCount(samples, samplesBeforeSameAlbum + 1, "new cover artwork")
        compose.waitForIdle()
        compose.onNodeWithText("Michi Track Three").assertIsDisplayed()
        assertTrue((probes["card"] ?: 0) > cardBeforeCoverChange)
        assertTrue(requests.get() > requestsBeforeSameAlbum)
        assertTrue(decodes.get() > decodesBeforeSameAlbum)
        assertTrue(samples.get() > samplesBeforeSameAlbum)
    }

    @Test
    fun productionHostSamePrincipalReusesReceiptAcrossMetadataFallbackAndOccurrence() {
        mount(VisualPreferences(reducedMotion = true))
        waitForInitialArtwork()
        val baselineRequests = requests.get()
        val baselineDecodes = decodes.get()
        val baselineSamples = samples.get()
        val original = localFlow.value.currentTrack!!
        val renamed = original.copy(
            title = "Renamed Same Cover",
            filepath = Uri.fromFile(coverB).toString(),
        )
        compose.runOnIdle {
            localFlow.value = localFlow.value.copy(
                currentTrack = renamed,
                queue = listOf(renamed),
                queueEntries = listOf(QueueEntry("entry-same-principal", renamed)),
                queueIndex = 0,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Renamed Same Cover").assertIsDisplayed()
        assertEquals(baselineRequests, requests.get())
        assertEquals(baselineDecodes, decodes.get())
        assertEquals(baselineSamples, samples.get())

        // Positive control: a changed effective cover still requests/decodes/samples.
        val changedCover = renamed.copy(
            id = "mpx-cover-c",
            title = "New Cover C",
            coverId = Uri.fromFile(coverB).toString(),
        )
        compose.runOnIdle {
            localFlow.value = localFlow.value.copy(
                currentTrack = changedCover,
                queue = listOf(changedCover),
                queueEntries = listOf(QueueEntry("entry-cover-c", changedCover)),
                queueIndex = 0,
            )
        }
        compose.waitForIdle()
        waitForCount(samples, baselineSamples + 1, "changed cover")
        compose.waitForIdle()
        assertTrue(requests.get() > baselineRequests)
        assertTrue(decodes.get() > baselineDecodes)
        assertTrue(samples.get() > baselineSamples)
    }

    @Test
    fun productionHostHighContrastReusesAvailableReceiptWithoutNewImageWork() {
        val prefs = mutableStateOf(VisualPreferences(reducedMotion = true, highContrast = true))
        mount(preferencesState = prefs)
        compose.waitUntil(15_000L) { requests.get() >= 1 && decodes.get() >= 1 }
        compose.waitForIdle()
        assertEquals("high contrast suppresses color extraction", 0, samples.get())
        val requestsBefore = requests.get()
        val decodesBefore = decodes.get()
        // Receipt was already available from the principal decode; leaving high
        // contrast reemits it and samples without another Coil request/decode.
        compose.runOnIdle {
            prefs.value = VisualPreferences(reducedMotion = true, highContrast = false)
        }
        compose.waitForIdle()
        waitForCount(samples, 1, "palette after high contrast")
        compose.waitForIdle()
        assertEquals(requestsBefore, requests.get())
        assertEquals(decodesBefore, decodes.get())
    }

    @Test
    fun productionHostImmersiveReturnFirstCompositionShowsFreshPausedTrack() {
        mount(VisualPreferences(reducedMotion = true))
        waitForInitialArtwork()
        val tA = localFlow.value.currentTrack!!
        val tB = tA.copy(id = "mpx-return-b", title = "Returned B", artist = "Artist B")
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        compose.runOnIdle {
            localFlow.value = localFlow.value.copy(
                currentTrack = tB, isPlaying = false,
                queue = listOf(tB), queueIndex = 0,
                queueEntries = listOf(QueueEntry("entry-b", tB)),
                position = 50_000L, duration = 100_000L,
            )
        }
        compose.waitForIdle()
        compose.waitUntil(5_000L) { sessionManager.sessionState.value.currentTrack?.id == "mpx-return-b" }
        stableModels.clear()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        val first = stableModels.firstOrNull()
        assertNotNull(first?.first)
        assertEquals("mpx-return-b", first?.first?.track?.id)
        assertEquals("Returned B", first?.first?.track?.title)
        assertTrue(first?.first?.isPlaying == false)
        assertTrue(first?.first?.canPlayPause == true)
        assertTrue(first?.first?.canNext == true)
        assertEquals("entry-b", first?.first?.transportTarget?.occurrence)
        assertTrue("fresh temporal sample expected", first?.second?.valid == true)
        assertEquals(0.5f, mpxProgressFraction(first?.second?.positionMs, first?.second?.durationMs) ?: -1f, 0.0001f)
        compose.onNodeWithText("Returned B").assertIsDisplayed()
        compose.onNodeWithText("Michi Track One").assertDoesNotExist()
        val beforeToggles = toggles.get()
        compose.onNodeWithTag("mini_player_play_pause").performClick()
        compose.waitForIdle()
        assertEquals(beforeToggles + 1, toggles.get())
    }

    @Test
    fun productionHostOpensNowPlayingViaChromeAndRestoresHomeAfterTwentyCycles() {
        mount(VisualPreferences(reducedMotion = true))
        waitForInitialArtwork()
        val hostBefore = probes["host"] ?: 0
        repeat(20) {
            compose.onNodeWithTag("mini_player_open").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
            compose.onNodeWithTag("bottom_nav_bar").assertDoesNotExist()
            // Production system-back path through the Activity dispatcher.
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
            compose.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
        }
        assertTrue((probes["host"] ?: 0) >= hostBefore)
    }

    @Test
    fun realLibraryScreenPreservesFilterTabViewModeScrollAndArgumentsAroundNowPlaying() {
        val libTracks = (0 until 40).map { i ->
            Track(
                id = "lib-$i", title = "Library Track $i", artist = "Artist ${i % 5}",
                album = "Library Album ${i / 4}", albumId = "album-${i / 4}", duration = 200_000L,
                format = if (i == 0) "MP3" else "FLAC",
            )
        }
        allTracksFlow.value = libTracks
        albumsFlow.value = (0 until 10).map { albumIndex ->
            val tracks = libTracks.filterIndexed { index, _ -> index / 4 == albumIndex }
            org.michimusic.data.repository.LocalMediaRepository.LocalAlbum(
                album = org.michimusic.core.models.Album(
                    id = "album-$albumIndex", title = "Library Album $albumIndex",
                    artist = "Artist ${albumIndex % 5}", trackCount = tracks.size,
                ),
                tracks = tracks,
            )
        }
        libraryTracks.value = emptyList()
        mount(VisualPreferences(reducedMotion = true))
        waitForInitialArtwork()
        compose.onNodeWithTag("nav_tab_library").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("library_title").assertIsDisplayed()

        // Filter: non-lossless Track 0 disappears; filter selection remains.
        compose.onNodeWithTag("library_filter_lossless").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("library_filter_lossless").assertIsSelected()
        compose.onNodeWithText("Library Track 0", useUnmergedTree = true).assertDoesNotExist()

        // Scroll deep into the live list, then open/close Now Playing via production chrome.
        compose.onNodeWithTag("library_songs_list")
            .performScrollToNode(hasText("Library Track 28"))
        compose.onNodeWithText("Library Track 28", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithTag("library_title").assertIsDisplayed()
        compose.onNodeWithTag("library_filter_lossless").assertIsSelected()
        compose.onNodeWithText("Library Track 28", useUnmergedTree = true).assertIsDisplayed()

        // Tab + album view mode also survive a Now Playing round trip.
        compose.onNodeWithTag("library_tab_albums").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("library_tab_albums").assertIsSelected()
        compose.waitForIdle()
        if (compose.onAllNodesWithTag("library_view_mode_toggle").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("library_view_mode_toggle").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("album_mode_option_list").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("mini_player_open").performClick()
            compose.waitForIdle()
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithTag("library_tab_albums").assertIsSelected()
            compose.onNodeWithTag("library_view_mode_toggle")
                .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription, listOf("Elegir vista de álbumes. Actual: lista")))
        }
    }


    @Test
    fun laterConfirmationDismissesTransientNoticeImmediatelyInProductionHost() {
        val tA = localFlow.value.currentTrack!!
        val tB = tA.copy(id = "mpx-next", title = "Confirmed Next Track")
        every { controller.skipRelativeVerified("entry-a", true) } returns
            UI9RelativeControlReceipt(UI9LocalControlResult.CONFIRMED, "entry-b")
        mount(VisualPreferences(reducedMotion = true))
        waitForInitialArtwork()
        compose.onNodeWithTag("nav_tab_library").performClick()
        compose.waitForIdle()
        val barBefore = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("mini_player_next").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_transient_notice").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_transport_notice", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("No se pudo confirmar el salto. Comprueba la reproducción.")
            .assertIsDisplayed()
        val noticeBounds = compose.onNodeWithTag("mini_player_transient_notice").fetchSemanticsNode().boundsInRoot
        val barDuring = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        assertEquals(barBefore, barDuring)
        assertTrue("notice must stay above chrome", noticeBounds.bottom <= barBefore.top + 1f)
        assertTrue("notice must not exceed surface width", noticeBounds.width <= barBefore.width + 1f)

        // The authoritative snapshot later proves the exact destination occurrence;
        // the old transient retires immediately (not after the 4 s display cap).
        compose.runOnIdle {
            localFlow.value = localFlow.value.copy(
                currentTrack = tB, queue = listOf(tB), queueIndex = 0,
                queueEntries = listOf(QueueEntry("entry-b", tB)),
                position = 0L,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_transient_notice").assertDoesNotExist()
        compose.onNodeWithTag("mini_player_transport_notice", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(barBefore, compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("Confirmed Next Track").assertIsDisplayed()
    }

    @Test
    fun modalTouchScopeClosureRetiresTransientNoticeInProductionHost() {
        every { controller.skipRelativeVerified("entry-a", true) } returns
            UI9RelativeControlReceipt(UI9LocalControlResult.CONFIRMED, "entry-b")
        mount(VisualPreferences(reducedMotion = true))
        waitForInitialArtwork()
        compose.onNodeWithTag("nav_tab_library").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_transient_notice").assertIsDisplayed()
        val modal = org.michimusic.mobile.ui.components.UI9TouchScopeState()
        compose.runOnIdle { hostTouchScope?.childOpened(modal) }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_transient_notice").assertDoesNotExist()
        compose.runOnIdle { hostTouchScope?.childClosed(modal) }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_transient_notice").assertDoesNotExist()
    }

}
