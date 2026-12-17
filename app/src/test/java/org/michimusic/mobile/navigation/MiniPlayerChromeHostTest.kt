package org.michimusic.mobile.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.up
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.ActivePlaybackPresentation
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.PlaybackSessionState
import org.michimusic.mobile.playback.UI9TransportAction
import org.michimusic.mobile.playback.UI9TransportOrigin
import org.michimusic.mobile.playback.UI9VisualNoticeEvent
import org.michimusic.mobile.playback.UI9TransportTarget
import org.michimusic.mobile.playback.resolvePlaybackPresentation
import org.michimusic.mobile.playback.ui9BuildPlaybackCapture
import org.michimusic.mobile.playback.ui9EmptyPlaybackNotice
import org.michimusic.mobile.playback.ui9TransportTarget
import org.michimusic.mobile.ui.components.LocalMpxRecompositionProbe
import org.michimusic.mobile.ui.components.LocalMpxStableModelProbe
import org.michimusic.mobile.ui.components.MiniPlayerChromeState
import org.michimusic.mobile.ui.components.MiniPlayerStableModel
import org.michimusic.mobile.ui.components.MpxArtworkBranch
import org.michimusic.mobile.ui.components.MpxArtworkResourceKey
import org.michimusic.mobile.ui.components.MpxColorEvidence
import org.michimusic.mobile.ui.components.MpxPaletteStatus
import org.michimusic.mobile.ui.components.MpxTemporalSample
import org.michimusic.mobile.ui.components.mpxProgressFraction
import org.michimusic.player.AudioController
import androidx.compose.ui.graphics.Color
import org.michimusic.player.PlaybackStatus
import org.michimusic.player.PlayerState
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiniPlayerChromeHostTest {
    @get:Rule val compose = createComposeRule()

    private val track = Track("track-1", "Host Track", "Host Artist", duration = 200_000L)

    private class HarnessEpoch(var value: Long)

    private data class Attempt(
        val action: UI9TransportAction,
        val origin: UI9TransportOrigin,
        val target: UI9TransportTarget?,
        val displayedPlaying: Boolean?,
    )

    private data class Calls(
        val dispatches: MutableList<Pair<UI9TransportAction, UI9TransportOrigin>> = mutableListOf(),
        val attempts: MutableList<Attempt> = mutableListOf(),
        val targets: MutableList<UI9TransportTarget?> = mutableListOf(),
        val displayedPlaying: MutableList<Boolean?> = mutableListOf(),
    )

    private class Harness(
        val manager: PlaybackSessionManager,
        val controller: AudioController,
        val sessionFlow: MutableStateFlow<PlaybackSessionState>,
        val localFlow: MutableStateFlow<PlayerState>,
        val selectionFlow: MutableStateFlow<Boolean>,
        val notices: MutableSharedFlow<UI9VisualNoticeEvent>,
        val calls: Calls,
        val captures: () -> Int,
        val resetCaptures: () -> Unit,
        val epochBox: HarnessEpoch,
    ) {
        var chromeState: MiniPlayerChromeState? = null
    }

    private fun harness(): Harness {
        val sessionFlow = MutableStateFlow(PlaybackSessionState(
            currentTrack = track,
            isPlaying = true,
            position = 10_000L,
            duration = 200_000L,
            queue = listOf(track),
            queueIndex = 0,
        ))
        val localFlow = MutableStateFlow(PlayerState(
            currentTrack = track,
            queue = listOf(track),
            queueEntries = listOf(org.michimusic.core.models.QueueEntry(entryId = "entry-1", track = track)),
            queueIndex = 0,
            isPlaying = true,
            position = 10_000L,
            duration = 200_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val selectionFlow = MutableStateFlow(false)
        val notices = MutableSharedFlow<UI9VisualNoticeEvent>(extraBufferCapacity = 16)
        val invalidations = MutableStateFlow(0L)
        val calls = Calls()
        var captureCount = 0
        val manager = mockk<PlaybackSessionManager>(relaxed = true)
        every { manager.sessionState } returns sessionFlow
        every { manager.presentationInvalidation } returns invalidations
        every { manager.ui9VisualNotice } returns notices
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns localFlow
        every { controller.selectionPending } returns selectionFlow
        val epochBox = HarnessEpoch(1L)
        every { manager.currentSessionEpoch } answers { epochBox.value }
        every { manager.ui9CapturePlaybackPresentation() } answers {
            captureCount++
            val state = sessionFlow.value
            val local = localFlow.value
            val pending = selectionFlow.value
            val presentation = resolvePlaybackPresentation(state, local, pending, epochBox.value)
            val empty = ui9EmptyPlaybackNotice(presentation.hasActiveTrack, presentation.isRemoteActive, pending,
                (local.playbackStatus as? PlaybackStatus.Error)?.message)
            ui9BuildPlaybackCapture(epochBox.value, state, presentation, emptyNotice = empty)
        }
        every { manager.currentTransportPresentation() } answers {
            resolvePlaybackPresentation(sessionFlow.value, localFlow.value, selectionFlow.value, epochBox.value)
        }
        val epochSetter = { value: Long -> epochBox.value = value }
        every { manager.dispatchTransportIfCurrent(any(), any(), any(), any()) } answers {
            val target = arg<UI9TransportTarget?>(0)
            val action = arg<UI9TransportAction>(1)
            val displayed = arg<Boolean?>(2)
            val origin = arg<UI9TransportOrigin>(3)
            calls.attempts += Attempt(action, origin, target, displayed)
            val live = resolvePlaybackPresentation(sessionFlow.value, localFlow.value, selectionFlow.value, epochBox.value)
            val allowed = target != null && target == ui9TransportTarget(epochBox.value, live) &&
                (if (action == UI9TransportAction.PLAY_PAUSE) displayed == live.isPlaying else true)
            if (allowed) {
                calls.dispatches += action to origin
                calls.targets += target
                calls.displayedPlaying += displayed
            }
            allowed
        }
        return Harness(manager, controller, sessionFlow, localFlow, selectionFlow, notices, calls,
            { captureCount }, { captureCount = 0 }, epochBox)
    }

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Composable
    private fun Host(
        h: Harness,
        onNav: (NavHostController) -> Unit,
        onRootRecompose: () -> Unit,
        chromeLifecycleOwner: LifecycleOwner? = null,
    ) {
        val navController = rememberNavController()
        onNav(navController)
        val chromeState = remember(h.manager, h.controller) { MiniPlayerChromeState() }
        SideEffect {
            h.chromeState = chromeState
            onRootRecompose()
        }
        val entry by navController.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        val chrome = navigationPresentationFor(route)
        val lease = rememberUI9NavigationLease(navController, entry)
        val currentEntry = entry
        Column(Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = "home",
                modifier = Modifier.weight(1f).fillMaxWidth(),
                enterTransition = { androidx.compose.animation.EnterTransition.None },
                exitTransition = { androidx.compose.animation.ExitTransition.None },
                popEnterTransition = { androidx.compose.animation.EnterTransition.None },
                popExitTransition = { androidx.compose.animation.ExitTransition.None },
            ) {
                composable("home") { Text("Home", Modifier.testTag("route_home")) }
                composable("library") { Text("Library", Modifier.testTag("route_library")) }
                composable("playlist") { Text("Playlist", Modifier.testTag("route_playlist")) }
                composable("search") { Text("Search", Modifier.testTag("route_search")) }
                composable("devices") { Text("Devices", Modifier.testTag("route_devices")) }
                composable("settings") { Text("Settings", Modifier.testTag("route_settings")) }
                composable("queue") { Text("Queue", Modifier.testTag("route_queue")) }
                composable("remote") { Text("Remote", Modifier.testTag("route_remote")) }
                composable("audio-route") { Text("AudioRoute", Modifier.testTag("route_audio_route")) }
                composable("album/{albumId}") { Text("Album:${it.arguments?.getString("albumId")}", Modifier.testTag("route_album")) }
                composable("playlist/{playlistId}") { Text("Playlist:${it.arguments?.getString("playlistId")}", Modifier.testTag("route_playlist_detail")) }
                composable("artist/{artistKey}") { Text("Artist:${it.arguments?.getString("artistKey")}", Modifier.testTag("route_artist")) }
                composable("nowplaying") { Text("NowPlaying", Modifier.testTag("route_nowplaying")) }
            }
            if (chrome.showMiniPlayer) {
                val chromeContent: @Composable () -> Unit = {
                    MichiMiniPlayerChrome(
                        originEntry = currentEntry,
                        chromeLease = lease,
                        sessionManager = h.manager,
                        audioController = h.controller,
                        state = chromeState,
                        availableWidthDp = 360f,
                        availableHeightDp = 640f,
                        dockSurfaceWidthDp = 328f,
                        dockVisible = chrome.showDock,
                        onOpen = {
                            val live = navController.currentBackStackEntry
                            if (ui9MayOpenNowPlaying(currentEntry, live, live?.destination?.route,
                                    h.manager.currentTransportPresentation().hasActiveTrack)) {
                                lease.navigate("nowplaying", singleTop = true)
                            }
                        },
                        onVisualNotice = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (chromeLifecycleOwner != null) {
                    CompositionLocalProvider(LocalLifecycleOwner provides chromeLifecycleOwner) {
                        chromeContent()
                    }
                } else {
                    chromeContent()
                }
            }
        }
    }

    @Test fun openingWorksFromEveryRouteAndBackRestoresEntry() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        // Home -> Now Playing
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("route_nowplaying").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.waitForIdle()
        compose.onNodeWithTag("route_home").assertIsDisplayed()
        // Library detail route preserves arguments and history
        compose.runOnIdle { nav.navigate("album/42") }
        compose.waitForIdle()
        compose.onNodeWithTag("route_album").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("route_nowplaying").assertIsDisplayed()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.waitForIdle()
        compose.onNodeWithTag("route_album").assertIsDisplayed()
        compose.runOnIdle { assertEquals("42", nav.currentBackStackEntry?.arguments?.getString("albumId")) }
    }

    @Test fun openingRemainsAvailableWhileSelectionPendingOrDisconnected() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        val initialCaptures = h.captures()
        compose.runOnIdle { h.selectionFlow.value = true }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_play_pause").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("nowplaying", nav.currentBackStackEntry?.destination?.route) }
        assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
        assertTrue(h.captures() >= initialCaptures)
        compose.runOnIdle { nav.popBackStack() }
        compose.waitForIdle()
        // Disconnected remote host still has an active track and opens the current reality.
        compose.runOnIdle {
            h.selectionFlow.value = false
            h.sessionFlow.value = h.sessionFlow.value.copy(
                activeEndpoint = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = false),
                isRemoteActive = true,
                currentTrack = track,
                isPlaying = true,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("nowplaying", nav.currentBackStackEntry?.destination?.route) }
        assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
    }

    @Test fun transportButtonsDispatchAuthorisedOriginAndNeverNavigate() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_play_pause").performClick()
        compose.onNodeWithTag("mini_player_next").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("home", nav.currentBackStackEntry?.destination?.route) }
        assertEquals(
            listOf(
                UI9TransportAction.PLAY_PAUSE to UI9TransportOrigin.MINI_PLAYER,
                UI9TransportAction.NEXT to UI9TransportOrigin.MINI_PLAYER,
            ),
            h.calls.dispatches,
        )
        // Disabled controls do not fall through to opening or library rows.
        h.calls.dispatches.clear()
        compose.runOnIdle { h.selectionFlow.value = true }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
        compose.runOnIdle { assertEquals("home", nav.currentBackStackEntry?.destination?.route) }
    }

    @Test fun downOnOpeningSurvivesTrackStateChangeAndOpensCurrentReality() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_open").performTouchInput { down(center) }
        val newTrack = track.copy(id = "track-2", title = "New Track", artist = "New Artist")
        compose.runOnIdle {
            h.sessionFlow.value = h.sessionFlow.value.copy(currentTrack = newTrack, isPlaying = false, queueIndex = 0)
            h.localFlow.value = h.localFlow.value.copy(currentTrack = newTrack, isPlaying = false, queueIndex = 0)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_open").performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("nowplaying", nav.currentBackStackEntry?.destination?.route) }
        assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
    }

    @Test fun twentyOpenCloseCyclesKeepOneChromeAndRestoreHome() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        repeat(20) {
            compose.onNodeWithTag("mini_player_open").performClick()
            compose.waitForIdle()
            compose.runOnIdle { assertEquals("nowplaying", nav.currentBackStackEntry?.destination?.route) }
            compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
            compose.runOnIdle { assertTrue(nav.popBackStack()) }
            compose.waitForIdle()
            compose.runOnIdle { assertEquals("home", nav.currentBackStackEntry?.destination?.route) }
            compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        }
    }

    @Test fun hundredTemporalTicksUpdatePulseWithoutRecomposingStableChrome() {
        val h = harness()
        lateinit var nav: NavHostController
        val probeCounts = mutableMapOf<String, Int>()
        var rootCount = 0
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides { tag ->
                probeCounts[tag] = (probeCounts[tag] ?: 0) + 1
            }) {
                Host(h, { nav = it }, { rootCount++ })
            }
        }
        compose.waitForIdle()
        val initialCard = probeCounts["card"] ?: 0
        val initialPulse = probeCounts["pulse"] ?: 0
        val initialRoot = rootCount
        h.resetCaptures()
        val duration = 10_000_000L
        compose.runOnIdle { h.localFlow.value = h.localFlow.value.copy(duration = duration, position = 0L) }
        compose.waitForIdle()
        val baselineCard = probeCounts["card"] ?: 0
        val baselinePulse = probeCounts["pulse"] ?: 0
        val baselineRoot = rootCount
        for (i in 1..100) {
            val position = (i.toLong() * 50_000L).coerceAtMost(duration)
            compose.runOnIdle {
                h.localFlow.value = h.localFlow.value.copy(duration = duration, position = position)
            }
            compose.waitForIdle()
        }
        assertTrue("captures=${h.captures()}", h.captures() >= 100)
        val fraction = 100L * 50_000L / duration.toFloat()
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(fraction, 0f..1f)),
        )
        assertEquals(baselineCard, probeCounts["card"] ?: 0)
        assertEquals(baselinePulse, probeCounts["pulse"] ?: 0)
        assertEquals(baselineRoot, rootCount)
        compose.onNodeWithTag("mini_player_title", useUnmergedTree = true).assertIsDisplayed()
        // Probe defaults were inert before the first update.
        assertTrue(initialCard >= 1 && initialPulse >= 1 && initialRoot >= 1)

        // Positive control: a discrete track change must update state and counters.
        val beforeDiscrete = probeCounts["card"] ?: 0
        val nextTrack = track.copy(id = "track-discrete", title = "Discrete Track", duration = 0L)
        compose.runOnIdle {
            h.localFlow.value = h.localFlow.value.copy(currentTrack = nextTrack, isPlaying = false,
                queueEntries = listOf(org.michimusic.core.models.QueueEntry(entryId = "entry-d", track = nextTrack)),
                duration = 0L, position = 0L, playbackStatus = PlaybackStatus.Paused)
            h.sessionFlow.value = h.sessionFlow.value.copy(currentTrack = nextTrack, isPlaying = false,
                queue = listOf(nextTrack), duration = 0L, position = 0L)
        }
        compose.waitForIdle()
        assertTrue((probeCounts["card"] ?: 0) > beforeDiscrete)
        compose.onNodeWithText("Discrete Track").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo.Indeterminate),
        )
    }

    @Test fun chromeOwnerStateAndPaletteCacheSurviveImmersiveRoute() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        val state = requireNotNull(h.chromeState)
        assertEquals(track.id, state.stable.value?.track?.id)
        val key = MpxArtworkResourceKey(
            namespace = "fixture",
            sourceId = "source",
            branch = MpxArtworkBranch.EMBEDDED,
            model = "model",
            revision = "rev-1",
        )
        state.paletteCache.put(key, MpxColorEvidence(MpxPaletteStatus.VALID_CHROMATIC, Color.Red))
        assertEquals(1, state.paletteCache.size())

        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        assertTrue(h.chromeState === state)
        assertEquals(track.id, state.stable.value?.track?.id)
        assertEquals(1, state.paletteCache.size())

        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        assertTrue(h.chromeState === state)
        assertEquals(track.id, state.stable.value?.track?.id)
        assertEquals(1, state.paletteCache.size())
    }

    @Test fun stopRetiresChromeAndResumeRecapturesCurrentOwnerWithoutTickOrCommand() {
        val h = harness()
        val fake = FakeLifecycleOwner()
        compose.runOnIdle { fake.registry.currentState = Lifecycle.State.RESUMED }
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {}, chromeLifecycleOwner = fake)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        val beforeStop = h.captures()
        compose.runOnIdle { fake.registry.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        val afterStop = h.captures()
        assertTrue("no captures while STOP if no emissions", afterStop >= beforeStop)
        val newTrack = track.copy(id = "track-resumed", title = "Resumed Track")
        compose.runOnIdle {
            h.sessionFlow.value = h.sessionFlow.value.copy(currentTrack = newTrack, queue = listOf(newTrack))
            h.localFlow.value = h.localFlow.value.copy(currentTrack = newTrack,
                queueEntries = listOf(org.michimusic.core.models.QueueEntry(entryId = "entry-r", track = newTrack)))
        }
        compose.waitForIdle()
        assertEquals("stopped collector must not consume mutated session", afterStop, h.captures())
        compose.runOnIdle { fake.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_title", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Resumed Track").assertIsDisplayed()
        assertEquals("track-resumed", h.chromeState?.stable?.value?.track?.id)
        assertEquals("entry-r", h.chromeState?.stable?.value?.transportTarget?.occurrence)
        assertTrue(h.captures() > afterStop)
        assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("nowplaying", nav.currentBackStackEntry?.destination?.route) }
    }


    @Test fun openingAndBackWorkAcrossPrimaryAndDetailRoutes() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        val routes = listOf("library", "playlist", "search", "devices", "settings",
            "queue", "remote", "audio-route", "album/7", "playlist/p1", "artist/art%20one")
        for (route in routes) {
            val expectedRoute = when {
                route.startsWith("album/") -> "album/{albumId}"
                route.startsWith("playlist/") -> "playlist/{playlistId}"
                route.startsWith("artist/") -> "artist/{artistKey}"
                else -> route
            }
            compose.runOnIdle { nav.navigate(route) }
            compose.waitForIdle()
            compose.onNodeWithTag("mini_player_open").performClick()
            compose.waitForIdle()
            compose.runOnIdle { assertEquals("nowplaying", nav.currentBackStackEntry?.destination?.route) }
            compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
            compose.runOnIdle { assertTrue(nav.popBackStack()) }
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(expectedRoute, nav.currentBackStackEntry?.destination?.route) }
            compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        }
        assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
    }


    @Test fun staleTransportContactNeverRetargetsWhenTrackChangesBeforeRecomposition() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performTouchInput { down(center) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle {
                val b = track.copy(id = "track-2", title = "New Track", artist = "New Artist")
                h.sessionFlow.value = h.sessionFlow.value.copy(currentTrack = b, queue = listOf(b), queueIndex = 0)
                h.localFlow.value = h.localFlow.value.copy(
                    currentTrack = b, queue = listOf(b), queueIndex = 0,
                    queueEntries = listOf(org.michimusic.core.models.QueueEntry(entryId = "entry-2", track = b)),
                )
            }
            // Release the contact from A before the new composition becomes interactive.
            compose.onRoot().performTouchInput { up() }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
            // Any attempted dispatch must still reference the originally displayed A,
            // never the newly published B identity.
            assertTrue(h.calls.attempts.all { it.target != null })
            assertTrue(h.calls.attempts.none { it.target?.occurrence == "entry-2" })
        }
    }

    @Test fun epochChangeAndReturnToSameTrackRejectsOldContact() {
        val h = harness()
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, {}, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performTouchInput { down(center) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { h.epochBox.value = 2L }
            compose.onRoot().performTouchInput { up() }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
            assertTrue(h.calls.attempts.all { it.target?.epoch == 1L })
        }
    }

    @Test fun positionOnlyTickKeepsTransportContactAlive() {
        val h = harness()
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, {}, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performTouchInput { down(center) }
        compose.runOnIdle { h.localFlow.value = h.localFlow.value.copy(position = 55_000L) }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(
                listOf(UI9TransportAction.NEXT to UI9TransportOrigin.MINI_PLAYER),
                h.calls.dispatches,
            )
            assertEquals(1, h.calls.attempts.size)
            assertEquals(1L, h.calls.attempts.single().target?.epoch)
        }
    }

    @Test fun playPauseContactIsCancelledWhenDisplayedPlayingChanges() {
        val h = harness()
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, {}, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_play_pause").performTouchInput { down(center) }
        compose.runOnIdle {
            h.localFlow.value = h.localFlow.value.copy(isPlaying = false)
            h.sessionFlow.value = h.sessionFlow.value.copy(isPlaying = false)
        }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
            assertTrue(h.calls.attempts.isEmpty())
        }
    }

    @Test fun semanticAndKeyboardActivationStillDispatchesThroughTheGuard() {
        val h = harness()
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, {}, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(
                listOf(UI9TransportAction.NEXT to UI9TransportOrigin.MINI_PLAYER),
                h.calls.dispatches,
            )
        }
    }

    @Test fun recoveryAfterStopUsesFreshTargetAndOneDispatch() {
        val h = harness()
        val fake = FakeLifecycleOwner()
        compose.runOnIdle { fake.registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, {}, {}, chromeLifecycleOwner = fake)
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { fake.registry.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        compose.runOnIdle { fake.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performClick()
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(
                listOf(UI9TransportAction.NEXT to UI9TransportOrigin.MINI_PLAYER),
                h.calls.dispatches,
            )
        }
    }

    private fun setLocalTrack(
        h: Harness,
        next: Track,
        entryId: String,
        playing: Boolean,
        position: Long = 50_000L,
        duration: Long = 100_000L,
    ) {
        h.sessionFlow.value = h.sessionFlow.value.copy(
            currentTrack = next, isPlaying = playing,
            queue = listOf(next), queueIndex = 0,
            position = position, duration = duration,
        )
        h.localFlow.value = h.localFlow.value.copy(
            currentTrack = next, isPlaying = playing,
            queue = listOf(next), queueIndex = 0,
            queueEntries = listOf(org.michimusic.core.models.QueueEntry(
                entryId = entryId, canonicalTrackId = next.id, track = next, position = 0,
            )),
            position = position, duration = duration,
        )
    }

    @Test fun immersiveReturnFirstCompositionShowsFreshPausedTrackAndFreshTarget() {
        val h = harness()
        lateinit var nav: NavHostController
        val seen = mutableListOf<Pair<MiniPlayerStableModel?, MpxTemporalSample>>()
        compose.setContent {
            CompositionLocalProvider(
                LocalMpxRecompositionProbe provides null,
                LocalMpxStableModelProbe provides { model, sample -> seen += model to sample },
            ) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        val oldTarget = requireNotNull(h.chromeState?.stable?.value?.transportTarget)
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()

        val fresh = track.copy(id = "track-b", title = "Fresh B", artist = "Artist B")
        compose.runOnIdle { setLocalTrack(h, fresh, "entry-b", playing = false) }
        compose.waitForIdle()
        // Hidden route retains the owner state but must not paint it on return.
        assertEquals(track.id, h.chromeState?.stable?.value?.track?.id)

        seen.clear()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.waitForIdle()
        val first = seen.firstOrNull()?.first
        assertNotNull("first composed model missing", first)
        assertEquals("track-b", first?.track?.id)
        assertEquals("Fresh B", first?.track?.title)
        assertFalse(first?.isPlaying ?: true)
        assertTrue(first?.canPlayPause == true && first?.canNext == true)
        assertEquals("entry-b", first?.transportTarget?.occurrence)
        assertEquals("track-b", first?.transportTarget?.identity?.id)
        assertNotEquals(oldTarget, first?.transportTarget)
        val sample = seen.firstOrNull()?.second
        assertTrue("fresh temporal sample expected", sample?.valid == true)
        assertEquals(first?.identityKey, sample?.identityKey)
        assertEquals(0.5f, mpxProgressFraction(sample?.positionMs, sample?.durationMs) ?: -1f, 0.0001f)
        compose.onNodeWithText("Fresh B").assertIsDisplayed()
        compose.onNodeWithText("Host Track").assertDoesNotExist()

        h.calls.dispatches.clear()
        compose.onNodeWithTag("mini_player_next").performClick()
        compose.waitForIdle()
        assertEquals(listOf(UI9TransportAction.NEXT to UI9TransportOrigin.MINI_PLAYER), h.calls.dispatches)
        assertEquals("entry-b", h.calls.targets.single()?.occurrence)
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("nowplaying", nav.currentBackStackEntry?.destination?.route) }
    }

    @Test fun immersiveReturnWithoutTrackNeverResurrectsRetiredCard() {
        val h = harness()
        lateinit var nav: NavHostController
        val seen = mutableListOf<Pair<MiniPlayerStableModel?, MpxTemporalSample>>()
        compose.setContent {
            CompositionLocalProvider(
                LocalMpxRecompositionProbe provides null,
                LocalMpxStableModelProbe provides { model, sample -> seen += model to sample },
            ) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.runOnIdle {
            h.sessionFlow.value = h.sessionFlow.value.copy(
                currentTrack = null, isPlaying = false, queue = emptyList(), queueIndex = -1,
                position = 0L, duration = 0L,
            )
            h.localFlow.value = h.localFlow.value.copy(
                currentTrack = null, isPlaying = false, queue = emptyList(), queueEntries = emptyList(),
                queueIndex = -1, position = 0L, duration = 0L,
            )
        }
        compose.waitForIdle()
        seen.clear()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.waitForIdle()
        assertTrue(seen.isNotEmpty())
        assertEquals(null, seen.firstOrNull()?.first?.track)
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        compose.onNodeWithTag("mini_player_play_pause").assertDoesNotExist()
        compose.onNodeWithText("Host Track").assertDoesNotExist()
        assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
    }

    @Test fun immersiveReturnSameTrackNewOccurrenceRebindsTargetBeforeContact() {
        val h = harness()
        lateinit var nav: NavHostController
        val seen = mutableListOf<Pair<MiniPlayerStableModel?, MpxTemporalSample>>()
        compose.setContent {
            CompositionLocalProvider(
                LocalMpxRecompositionProbe provides null,
                LocalMpxStableModelProbe provides { model, sample -> seen += model to sample },
            ) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        val oldTarget = requireNotNull(h.chromeState?.stable?.value?.transportTarget)
        assertEquals("entry-1", oldTarget.occurrence)
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.runOnIdle { setLocalTrack(h, track, "entry-2", playing = true) }
        compose.waitForIdle()
        seen.clear()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.waitForIdle()
        val first = seen.firstOrNull()?.first
        assertNotNull(first)
        assertEquals("entry-2", first?.transportTarget?.occurrence)
        assertNotEquals(oldTarget, first?.transportTarget)
        assertEquals(track.id, h.chromeState?.stable?.value?.track?.id)
        compose.onNodeWithTag("mini_player_next").performClick()
        compose.waitForIdle()
        assertEquals(1, h.calls.dispatches.size)
        assertEquals("entry-2", h.calls.targets.single()?.occurrence)
        assertTrue(h.calls.attempts.none { it.target?.occurrence == "entry-1" })
    }

    @Test fun immersiveReturnDisconnectedRemoteHostIsHonestAndNonActionable() {
        val h = harness()
        lateinit var nav: NavHostController
        val seen = mutableListOf<Pair<MiniPlayerStableModel?, MpxTemporalSample>>()
        compose.setContent {
            CompositionLocalProvider(
                LocalMpxRecompositionProbe provides null,
                LocalMpxStableModelProbe provides { model, sample -> seen += model to sample },
            ) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        val remoteTrack = track.copy(id = "remote-b", title = "Remote B", artist = "Remote Artist")
        compose.runOnIdle {
            h.sessionFlow.value = h.sessionFlow.value.copy(
                activeEndpoint = PlaybackEndpoint("peer-offline", "Offline Host", EndpointType.SERVER, isConnected = false),
                isRemoteActive = true,
                currentTrack = remoteTrack, isPlaying = true,
                position = 25_000L, duration = 100_000L,
                queue = listOf(remoteTrack), queueIndex = 0,
                queueItemIds = listOf("remote-occ"), remoteQueueId = "q1", remoteServerBootId = "boot",
            )
        }
        compose.waitForIdle()
        seen.clear()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.waitForIdle()
        val first = seen.firstOrNull()
        assertNotNull(first?.first)
        assertEquals("remote-b", first?.first?.track?.id)
        assertEquals(org.michimusic.mobile.playback.UI9OperationalKind.DISCONNECTED,
            first?.first?.operational?.kind)
        assertEquals(null, first?.first?.transportTarget)
        assertFalse(first?.first?.canPlayPause ?: true)
        assertFalse(first?.first?.canNext ?: true)
        assertFalse("disconnected first sample must stay unknown", first?.second?.valid ?: true)
        compose.onNodeWithText("Remote B").assertIsDisplayed()
        compose.onNodeWithText("Host Track").assertDoesNotExist()
        compose.onNodeWithTag("mini_player_play_pause").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_play_pause").performTouchInput { click() }
        compose.onNodeWithTag("mini_player_next").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("nowplaying", nav.currentBackStackEntry?.destination?.route) }
    }

    @Test fun sameEpochABAPublicationBeforeRecompositionRejectsOldContact() {
        val h = harness()
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, {}, {})
            }
        }
        compose.waitForIdle()
        val state = requireNotNull(h.chromeState)
        val originalSession = h.sessionFlow.value
        val originalLocal = h.localFlow.value
        val b = track.copy(id = "track-baba", title = "B ABA")
        compose.onNodeWithTag("mini_player_next").performTouchInput { down(center) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle {
                h.sessionFlow.value = originalSession.copy(
                    currentTrack = b, queue = listOf(b), queueIndex = 0,
                )
                h.localFlow.value = originalLocal.copy(
                    currentTrack = b, queue = listOf(b), queueIndex = 0,
                    queueEntries = listOf(org.michimusic.core.models.QueueEntry("entry-b", b)),
                )
                state.publish(h.manager.ui9CapturePlaybackPresentation())
                h.sessionFlow.value = originalSession
                h.localFlow.value = originalLocal
                state.publish(h.manager.ui9CapturePlaybackPresentation())
            }
            compose.onRoot().performTouchInput { up() }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
            assertTrue("old contact must not reach dispatch after A->B->A publication", h.calls.attempts.isEmpty())
        }
    }

    @Test fun queueChangeWithSameTrackAndIndexInvalidatesDownContact() {
        val h = harness()
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, {}, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performTouchInput { down(center) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle {
                val extra = track.copy(id = "queued-extra", title = "Extra")
                val queuedEntries = listOf(
                    org.michimusic.core.models.QueueEntry("entry-1", track),
                    org.michimusic.core.models.QueueEntry("entry-2", extra),
                )
                h.sessionFlow.value = h.sessionFlow.value.copy(queue = listOf(track, extra))
                h.localFlow.value = h.localFlow.value.copy(
                    queue = listOf(track, extra), queueEntries = queuedEntries,
                )
            }
            compose.onRoot().performTouchInput { up() }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(emptyList<Pair<UI9TransportAction, UI9TransportOrigin>>(), h.calls.dispatches)
            assertTrue(h.calls.attempts.all { it.target?.occurrence == "entry-1" })
        }
    }

    @Test fun twentyImmersiveCyclesWithSongChangesKeepOneFreshCard() {
        val h = harness()
        lateinit var nav: NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalMpxRecompositionProbe provides null) {
                Host(h, { nav = it }, {})
            }
        }
        compose.waitForIdle()
        val baseBounds = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        repeat(20) { index ->
            compose.onNodeWithTag("mini_player_open").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
            compose.runOnIdle {
                val next = track.copy(id = "cycle-$index", title = "Cycle Track $index", artist = "Cycle Artist")
                setLocalTrack(h, next, "entry-$index", playing = index % 2 == 0)
            }
            compose.waitForIdle()
            compose.runOnIdle { assertTrue(nav.popBackStack()) }
            compose.waitForIdle()
            compose.onNodeWithText("Cycle Track $index").assertIsDisplayed()
            compose.onNodeWithText("Host Track").assertDoesNotExist()
            assertEquals(1, compose.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "mini_player_bar"),
            ).fetchSemanticsNodes().size)
            val bounds = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
            assertEquals(baseBounds.width, bounds.width, 0.5f)
            assertEquals(baseBounds.height, bounds.height, 0.5f)
        }
    }

}
