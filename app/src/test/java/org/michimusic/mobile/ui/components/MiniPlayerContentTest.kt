package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlin.math.ceil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.ActivePlaybackPresentation
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.VisualPreferences
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The mini player used to resolve Koin, both playback authorities and the
 * canonical presentation mapper inside its own body, so it had no test at all.
 * These tests drive the plain content composable with a fixed presentation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiniPlayerContentTest {
    @get:Rule val compose = createComposeRule()

    private val track = Track(
        id = "track-1",
        title = "Baby, Come to Me",
        artist = "Patti Austin",
        duration = 215_000,
    )

    private fun presentation(
        current: Track? = track,
        playing: Boolean = true,
        duration: Long = 215_000,
        position: Long = 11_000,
        endpoint: PlaybackEndpoint = PlaybackEndpoint.LocalPhone,
    ) = ActivePlaybackPresentation(
        currentTrack = current,
        isPlaying = playing,
        position = position,
        duration = duration,
        queue = listOfNotNull(current),
        queueIndex = if (current == null) -1 else 0,
        repeatMode = 0,
        shuffleMode = 0,
        endpoint = endpoint,
        isRemoteActive = false,
        isStreamReceiver = false,
        endpointDescription = "Este teléfono",
        occurrenceId = if (current == null) null else "entry-1",
    )

    @Test
    fun `content renders the track, the endpoint and one accessible opening target`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(), onClick = {})
            }
        }

        compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        compose.onNodeWithText("Baby, Come to Me").assertIsDisplayed()
        compose.onNodeWithText("Patti Austin").assertIsDisplayed()
        compose.onNodeWithText("Este teléfono").assertIsDisplayed()
        compose.onNodeWithContentDescription("Abrir reproductor: Baby, Come to Me, Patti Austin, Este teléfono")
            .assertIsDisplayed()
    }

    @Test
    fun `transport buttons dispatch their own intents instead of opening the player`() {
        val opened = mutableListOf<String>()
        val played = mutableListOf<String>()
        val nexted = mutableListOf<String>()

        compose.setContent {
            MichiTheme {
                MiniPlayerContent(
                    presentation = presentation(),
                    onClick = { opened += "open" },
                    onPlayPause = { played += "toggle" },
                    onNext = { nexted += "next" },
                )
            }
        }

        compose.onNodeWithContentDescription("Abrir reproductor: Baby, Come to Me, Patti Austin, Este teléfono").performClick()
        assertEquals(listOf("open"), opened)
        assertEquals(emptyList<String>(), played)

        compose.onNodeWithTag("mini_player_play_pause").performClick()
        compose.onNodeWithTag("mini_player_next").performClick()
        assertEquals(listOf("toggle"), played)
        assertEquals(listOf("next"), nexted)
        assertEquals(listOf("open"), opened)
    }

    @Test
    fun `play pause describes the action it will perform`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(playing = true), onClick = {})
            }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertContentDescriptionEquals("Pausar")
    }

    @Test
    fun `paused playback advertises play`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(playing = false), onClick = {})
            }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertContentDescriptionEquals("Reproducir")
    }

    @Test
    fun `nothing is rendered without a track`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(current = null), onClick = {})
            }
        }
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
    }

    @Test
    fun `nothing is rendered when hidden`() {
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(presentation = presentation(), visible = false, onClick = {})
            }
        }
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
    }

    @Test
    fun `long artist keeps stable artist status and endpoint slots at compact width`() {
        val longTrack = track.copy(
            artist = "Patti Austin con una colaboración extraordinariamente larga",
        )
        compose.setContent {
            MichiTheme {
                Box(Modifier.width(280.dp)) {
                    MiniPlayerContent(presentation = presentation(current = longTrack), onClick = {})
                }
            }
        }

        compose.onNodeWithTag("mini_player_artist", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `metadata slots remain present at two hundred percent font scale`() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                MichiTheme {
                    Box(Modifier.width(320.dp)) {
                        MiniPlayerContent(presentation = presentation(), onClick = {})
                    }
                }
            }
        }

        compose.onNodeWithTag("mini_player_artist", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `device changes without changing track keep every metadata slot`() {
        val state = mutableStateOf(presentation())
        compose.setContent {
            MichiTheme { MiniPlayerContent(presentation = state.value, onClick = {}) }
        }

        compose.runOnIdle {
            state.value = presentation(
                endpoint = PlaybackEndpoint(
                    id = "receiver-1",
                    name = "Michi Stream del estudio",
                    type = org.michimusic.mobile.playback.EndpointType.STREAM_RECEIVER,
                    isLocal = false,
                    isConnected = true,
                ),
            )
        }

        compose.onNodeWithTag("mini_player_artist", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `stable track does not rebuild metadata slots for playback progress`() {
        val state = mutableStateOf(presentation())
        compose.setContent {
            MichiTheme { MiniPlayerContent(presentation = state.value, onClick = {}) }
        }

        compose.runOnIdle {
            state.value = presentation(playing = false, position = 92_000)
        }

        compose.onNodeWithText("Patti Austin").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Este teléfono").assertIsDisplayed()
    }

    @Test fun controlsDisabledDuringPendingAndReenabledAfterConfirmation() {
        val state = mutableStateOf(presentation().copy(transportLoading = true))
        var clicks = 0
        compose.setContent {
            MichiTheme { MiniPlayerContent(state.value, onClick = {}, onPlayPause = { clicks++ }, onNext = { clicks++ }) }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsNotEnabled().performTouchInput { click() }
        assertEquals(0, clicks)
        compose.runOnIdle { state.value = state.value.copy(transportLoading = false) }
        compose.onNodeWithTag("mini_player_play_pause").assertIsEnabled().performTouchInput { click() }
        assertEquals(1, clicks)
    }

    @Test fun hidingMiniPlayerDuringPressCancelsTransport() {
        val visible = mutableStateOf(true)
        var opens = 0
        var toggles = 0
        var nexts = 0
        var clicks = 0
        compose.setContent {
            MichiTheme { MiniPlayerContent(presentation(), visible = visible.value,
                onClick = { opens++; clicks++ }, onPlayPause = { toggles++; clicks++ }, onNext = { nexts++; clicks++ }) }
        }
        val next = compose.onNodeWithTag("mini_player_next")
        next.performTouchInput { down(center) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { visible.value = false }
            // One frame is not a recomposition guarantee under Robolectric; wait
            // until the disabled/exit state is actually applied, then deliver the
            // release through the root as an outgoing gesture.
            // With the test clock paused, recomposition is frame-driven; two
            // frames let the hide invalidate the transport before the release.
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            // Up is delivered through the root even if the outgoing target is no longer present.
            compose.onRoot().performTouchInput { up() }
            assertEquals("open=$opens toggle=$toggles next=$nexts", 0, clicks)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
    }

    @Test fun measuredChromeReservesOnlyItsActualHeightAndReleasesSpace() {
        val state = mutableStateOf(presentation())
        compose.setContent {
            MichiTheme {
                Box(Modifier.size(width = 320.dp, height = 400.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth().testTag("ui9_weighted_content"))
                        MiniPlayerContent(presentation = state.value, onClick = {})
                    }
                }
            }
        }
        val content = compose.onNodeWithTag("ui9_weighted_content")
        val before = content.fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(before.bottom <= bar.top + 1f)
        compose.runOnIdle { state.value = presentation(current = null) }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_bar").assertDoesNotExist()
        org.junit.Assert.assertTrue(content.fetchSemanticsNode().boundsInRoot.bottom > before.bottom)
    }

    @Test fun expandedWindowKeepsMiniPlayerAndTransportWithinCentralReach() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(0.5f)) {
                MichiTheme {
                    Box(Modifier.width(640.dp).testTag("ui9_expanded_mini_parent")) {
                        MiniPlayerContent(presentation = presentation(), onClick = {})
                    }
                }
            }
        }
        val parent = compose.onNodeWithTag("ui9_expanded_mini_parent").fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(parent.width > 210f)
        org.junit.Assert.assertTrue(bar.width <= 211f)
        for (tag in listOf("mini_player_play_pause", "mini_player_next")) {
            val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue(bounds.width >= 24f && bounds.height >= 24f)
        }
    }

    @Test fun aeroSignatureGeometryMatchesNormativeCoordinatesAtW328() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(presentation = presentation(position = 43_000, duration = 100_000), onClick = {})
                    }
                }
            }
        }
        val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        assertEquals(328f, bar.width, 1.5f)
        assertEquals(66f, bar.height, 2f)
        val occupancy = compose.onNodeWithTag("mini_player_occupancy").fetchSemanticsNode().boundsInRoot
        assertEquals(74f, occupancy.height, 1.5f)
        val open = compose.onNodeWithTag("mini_player_open").fetchSemanticsNode().boundsInRoot
        assertEquals(12f, open.left - bar.left, 1.5f)
        assertEquals(6f, open.top - bar.top, 1.5f)
        assertEquals(202f, open.width, 1.5f)
        assertEquals(52f, open.height, 1.5f)
        val play = compose.onNodeWithTag("mini_player_play_pause").fetchSemanticsNode().boundsInRoot
        val next = compose.onNodeWithTag("mini_player_next").fetchSemanticsNode().boundsInRoot
        assertEquals(220f, play.left - bar.left, 1.5f)
        assertEquals(8f, play.top - bar.top, 1.5f)
        assertEquals(48f, play.width, 1.5f)
        assertEquals(48f, play.height, 1.5f)
        assertEquals(268f, next.left - bar.left, 1.5f)
        assertEquals(48f, next.width, 1.5f)
        val pulse = compose.onNodeWithTag("mini_player_pulse").fetchSemanticsNode().boundsInRoot
        assertEquals(17f, pulse.left - bar.left, 1.5f)
        assertEquals(294f, pulse.width, 1.5f)
        assertEquals(58f, pulse.top - bar.top, 1.5f)
        assertEquals(8f, pulse.height, 1.5f)
        // Only opening, Play/Pause and Next are clickable actions.
        assertEquals(3, compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        compose.onNodeWithTag("mini_player_open")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
        compose.onNodeWithTag("mini_player_open").assertContentDescriptionContains("Este teléfono", substring = true)
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_operational_status", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_pulse").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
        compose.onNodeWithTag("mini_player_pulse")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(0.43f, 0f..1f)))
    }

    @Test fun operationalStateNeverChangesHeightOrTargetBounds() {
        val state = mutableStateOf(presentation())
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme { MiniPlayerContent(presentation = state.value, onClick = {}) }
            }
        }
        val baseBar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        val basePlay = compose.onNodeWithTag("mini_player_play_pause").fetchSemanticsNode().boundsInRoot
        val baseOpen = compose.onNodeWithTag("mini_player_open").fetchSemanticsNode().boundsInRoot
        val states = listOf(
            presentation(duration = 0L),
            presentation().copy(transportLoading = true),
            presentation().copy(operationalState = org.michimusic.mobile.playback.UI9OperationalState(
                org.michimusic.mobile.playback.UI9OperationalKind.COMMAND_UNKNOWN,
                org.michimusic.mobile.playback.UI9OperationalGlyph.ALERT,
                org.michimusic.mobile.playback.UI9TransportAction.NEXT)),
            presentation().copy(operationalState = org.michimusic.mobile.playback.UI9OperationalState(
                org.michimusic.mobile.playback.UI9OperationalKind.DISCONNECTED,
                org.michimusic.mobile.playback.UI9OperationalGlyph.DISCONNECTED)),
        )
        for (next in states) {
            compose.runOnIdle { state.value = next }
            compose.waitForIdle()
            val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
            val play = compose.onNodeWithTag("mini_player_play_pause").fetchSemanticsNode().boundsInRoot
            val open = compose.onNodeWithTag("mini_player_open").fetchSemanticsNode().boundsInRoot
            assertEquals(baseBar, bar)
            assertEquals(basePlay, play)
            assertEquals(baseOpen, open)
            compose.onNodeWithTag("mini_player_pulse").fetchSemanticsNode()
            compose.onNodeWithTag("mini_player_operational_status", useUnmergedTree = true).assertIsDisplayed()
        }
        // Alert has a reserved 12 dp glyph and explicit state description, no extra row.
        compose.onNodeWithTag("mini_player_transport_notice", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_open")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                "Se perdió la conexión con el reproductor."))
        compose.onNodeWithText("No se pudo confirmar el salto. Comprueba la reproducción.").assertDoesNotExist()
    }

    @Test fun unknownDurationUsesIndeterminateStaticSemanticsWithoutExtraHeight() {
        val key = miniPlayerStableModel(presentation(duration = 0L)).identityKey
        val sample = mutableStateOf(MpxTemporalSample(key, null, 0L, valid = false))
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(
                            presentation = presentation(duration = 0L),
                            onClick = {},
                            temporalSample = sample,
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot.let {
            assertEquals(66f, it.height, 2f)
        }
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo.Indeterminate),
        )
        compose.onNodeWithTag("mini_player_pulse")
            .assertContentDescriptionEquals("Duración no disponible")

        val stale = mpxTemporalSample(key, 50L, 100L, stale = true)
        compose.runOnIdle { sample.value = stale }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Última posición conocida"),
        )
        compose.onNodeWithTag("mini_player_open")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test fun openingContactSurvivesTrackTransportAndLoadingChanges() {
        val state = mutableStateOf(presentation())
        var opens = 0
        var transports = 0
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(
                    presentation = state.value,
                    onClick = { opens++ },
                    onPlayPause = { transports++ },
                    onNext = { transports++ },
                )
            }
        }
        compose.onNodeWithTag("mini_player_open").performTouchInput { down(center) }
        compose.runOnIdle {
            state.value = presentation(
                current = track.copy(id = "track-2", title = "New Song", artist = "New Artist"),
                playing = false,
                position = 180_000,
            ).copy(transportLoading = true)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_open").performTouchInput { up() }
        assertEquals(1, opens)
        assertEquals(0, transports)
    }

    @Test fun transportContactIsCancelledByNewTargetOrPlayingState() {
        val playingState = mutableStateOf(presentation())
        val identity = mutableStateOf(Any())
        var nexts = 0
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(
                    presentation = playingState.value,
                    onClick = {},
                    onNext = { nexts++ },
                    gestureIdentity = identity.value,
                )
            }
        }
        compose.onNodeWithTag("mini_player_next").performTouchInput { down(center) }
        compose.runOnIdle {
            identity.value = Any()
            playingState.value = presentation(playing = false, position = 44_000)
        }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        assertEquals(0, nexts)
    }

    @Test fun gapAndPulseBandNeverOpenOrDispatchTransport() {
        var opens = 0
        var transports = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(
                            presentation = presentation(),
                            onClick = { opens++ },
                            onPlayPause = { transports++ },
                            onNext = { transports++ },
                        )
                    }
                }
            }
        }
        val bar = compose.onNodeWithTag("mini_player_bar")
        bar.performTouchInput { click(Offset(217f, 32f)) }
        bar.performTouchInput { click(Offset(164f, 62f)) }
        compose.waitForIdle()
        assertEquals(0, opens)
        assertEquals(0, transports)
    }

    @Test fun destinationLabelPreservesRealEndpointNameAndRoleGlyph() {
        val endpoint = org.michimusic.mobile.playback.PlaybackEndpoint(
            id = "receiver-2",
            name = "Sala 50%",
            type = org.michimusic.mobile.playback.EndpointType.STREAM_RECEIVER,
            isLocal = false,
            isConnected = true,
        )
        val blankArtist = track.copy(artist = "")
        compose.setContent {
            MichiTheme {
                Box(Modifier.requiredWidth(360.dp)) {
                    MiniPlayerContent(presentation = presentation(current = blankArtist, endpoint = endpoint), onClick = {})
                }
            }
        }
        compose.onNodeWithTag("mini_player_endpoint", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Sala 50%").assertIsDisplayed()
        compose.onNodeWithText("Artista desconocido").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_open")
            .assertContentDescriptionContains("Sala 50%", substring = true)
        compose.onNodeWithTag("mini_player_endpoint_status", useUnmergedTree = true).assertIsDisplayed()
    }


    @Test fun fractionalDensitiesPreserveCeil48dpTargets() {
        val density = mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density.value)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(presentation = presentation(), onClick = {})
                    }
                }
            }
        }
        for (d in listOf(1f, 1.5f, 2.3f, 2.625f, 3f)) {
            compose.runOnIdle { density.value = d }
            compose.waitForIdle()
            val targetPx = ceil(48.0 * d).toFloat()
            for (tag in listOf("mini_player_play_pause", "mini_player_next")) {
                val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                org.junit.Assert.assertTrue("d=$d tag=$tag bounds=$bounds target=$targetPx",
                    bounds.width >= targetPx - 0.5f && bounds.height >= targetPx - 0.5f)
            }
            val open = compose.onNodeWithTag("mini_player_open").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("d=$d open=$open target=$targetPx",
                open.width >= targetPx - 0.5f && open.height >= targetPx - 0.5f)
            val pulse = compose.onNodeWithTag("mini_player_pulse").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("d=$d pulse=$pulse", pulse.height >= 8f * d - 1f)
        }
    }


    @Test fun rapidTrackAbAKeepsOneCardAndStableBounds() {
        val a = presentation()
        val b = presentation(current = track.copy(id = "track-b", title = "Track B", artist = "Artist B"))
        val state = mutableStateOf(a)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(presentation = state.value, onClick = {})
                    }
                }
            }
        }
        val base = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        repeat(10) {
            compose.runOnIdle { state.value = b }
            compose.waitForIdle()
            assertEquals(1, compose.onAllNodesWithText("Track B").fetchSemanticsNodes().size)
            assertEquals(1, compose.onAllNodesWithTag("mini_player_open").fetchSemanticsNodes().size)
            compose.runOnIdle { state.value = a }
            compose.waitForIdle()
            assertEquals(1, compose.onAllNodesWithText("Baby, Come to Me").fetchSemanticsNodes().size)
            assertEquals(1, compose.onAllNodesWithTag("mini_player_open").fetchSemanticsNodes().size)
        }
        assertEquals(base, compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun rtlMirrorsOpeningAndTransportOrderWithoutChangingTemporalMeaning() {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(presentation = presentation(position = 43_000, duration = 100_000), onClick = {})
                    }
                }
            }
        }
        val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        val open = compose.onNodeWithTag("mini_player_open").fetchSemanticsNode().boundsInRoot
        val play = compose.onNodeWithTag("mini_player_play_pause").fetchSemanticsNode().boundsInRoot
        val next = compose.onNodeWithTag("mini_player_next").fetchSemanticsNode().boundsInRoot
        assertTrue("RTL places transport before opening", open.left > play.right)
        assertTrue("RTL keeps Play/Pause before Next in reading order", play.left >= next.right - 1f)
        assertEquals(328f, bar.width, 2f)
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(0.43f, 0f..1f)),
        )
    }

    @Test fun reducedMotionAndHighContrastPreserveLayoutAndActions() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme(visualPreferences = VisualPreferences(reducedMotion = true, highContrast = true)) {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(presentation = presentation(), onClick = {})
                    }
                }
            }
        }
        val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        assertEquals(66f, bar.height, 2f)
        assertEquals(3, compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        compose.onNodeWithTag("mini_player_pulse").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_operational_status", useUnmergedTree = true).assertIsDisplayed()
    }


    @Test fun blankTrackIdDisablesTransportButKeepsOpeningAndNeutralState() {
        var opens = 0
        var transports = 0
        val invalid = track.copy(id = "", title = "No ID")
        val invalidLocal = org.michimusic.player.PlayerState(
            currentTrack = invalid, queue = listOf(invalid), queueIndex = 0,
            queueEntries = listOf(org.michimusic.core.models.QueueEntry("e", invalid)),
            position = 1_000L, duration = invalid.duration,
        )
        val invalidPresentation = org.michimusic.mobile.playback.resolvePlaybackPresentation(
            org.michimusic.mobile.playback.PlaybackSessionState(), invalidLocal, sessionEpoch = 1,
        )
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(
                            presentation = invalidPresentation,
                            onClick = { opens++ },
                            onPlayPause = { transports++ },
                            onNext = { transports++ },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_play_pause").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_transport_notice", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_open")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                "Control de reproducción no disponible."))
        compose.onNodeWithTag("mini_player_next").performTouchInput { click() }
        compose.onNodeWithTag("mini_player_open").performClick()
        assertEquals(1, opens)
        assertEquals(0, transports)
    }

    @Test fun streamReceiverKeepsToggleEnabledAndNextDisabled() {
        val receiver = org.michimusic.mobile.playback.PlaybackEndpoint(
            "receiver", "Michi Stream", org.michimusic.mobile.playback.EndpointType.STREAM_RECEIVER,
            isConnected = true,
        )
        val stream = presentation(endpoint = receiver).copy(
            isRemoteActive = true, isStreamReceiver = true,
            endpointDescription = "Michi Stream",
        )
        var plays = 0
        var nexts = 0
        compose.setContent {
            MichiTheme {
                MiniPlayerContent(stream, onClick = {}, onPlayPause = { plays++ }, onNext = { nexts++ })
            }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertIsEnabled().performClick()
        compose.onNodeWithTag("mini_player_next").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_next").performTouchInput { click() }
        assertEquals(1, plays)
        assertEquals(0, nexts)
        compose.onNodeWithText("Michi Stream").assertIsDisplayed()
    }

    @Test fun remoteHostNextAvailableWithSingleOccurrenceShuffleAndRepeat() {
        val host = org.michimusic.mobile.playback.PlaybackEndpoint(
            "server", "Sala", org.michimusic.mobile.playback.EndpointType.SERVER, isConnected = true,
        )
        val remote = presentation(endpoint = host).copy(
            isRemoteActive = true, isStreamReceiver = false, endpointDescription = "Sala",
            repeatMode = 2, shuffleMode = 1, queue = listOf(track), queueIndex = 0,
        )
        var nexts = 0
        compose.setContent {
            MichiTheme { MiniPlayerContent(remote, onClick = {}, onNext = { nexts++ }) }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertIsEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsEnabled().performClick()
        assertEquals(1, nexts)
    }

    @Test fun missingOrBlankOccurrenceDisablesTransportsUntilEvidenceReturns() {
        val state = mutableStateOf(presentation().copy(occurrenceId = null))
        var opens = 0
        var plays = 0
        var nexts = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(
                            presentation = state.value,
                            onClick = { opens++ },
                            onPlayPause = { plays++ },
                            onNext = { nexts++ },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        compose.onNodeWithTag("mini_player_play_pause").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_transport_notice", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("mini_player_open")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                "Control de reproducción no disponible."))
        compose.onNodeWithTag("mini_player_play_pause").performTouchInput { click() }
        compose.onNodeWithTag("mini_player_next").performTouchInput { click() }
        compose.onNodeWithTag("mini_player_open").performClick()
        assertEquals(1, opens)
        assertEquals(0, plays + nexts)

        compose.runOnIdle { state.value = state.value.copy(occurrenceId = "   ") }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_play_pause").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsNotEnabled()

        compose.runOnIdle { state.value = state.value.copy(occurrenceId = "entry-recovered") }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_play_pause").assertIsEnabled().performClick()
        compose.onNodeWithTag("mini_player_next").assertIsEnabled().performClick()
        assertEquals(1, plays)
        assertEquals(1, nexts)
    }

    @Test fun recoveryFromInvalidTargetReenablesBothTransports() {
        val state = mutableStateOf(presentation(current = track.copy(id = "")))
        compose.setContent {
            MichiTheme { MiniPlayerContent(state.value, onClick = {}) }
        }
        compose.onNodeWithTag("mini_player_play_pause").assertIsNotEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsNotEnabled()
        compose.runOnIdle { state.value = presentation() }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_play_pause").assertIsEnabled()
        compose.onNodeWithTag("mini_player_next").assertIsEnabled()
    }

    @Test fun compactProfilesKeepIndependentTargetsAndSurfaceGeometry() {
        val width = mutableStateOf(312f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(width.value.dp)) {
                        MiniPlayerContent(presentation = presentation(), onClick = {})
                    }
                }
            }
        }
        for ((parentWidth, expectedSurface) in listOf(312f to 280f, 272f to 240f)) {
            compose.runOnIdle { width.value = parentWidth }
            compose.waitForIdle()
            val bar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
            assertEquals(expectedSurface, bar.width, 1.5f)
            val bounds = listOf("mini_player_open", "mini_player_play_pause", "mini_player_next")
                .map { compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
            bounds.forEach { assertTrue("$it >=48", it.width >= 48f - 0.5f && it.height >= 48f - 0.5f) }
            for (i in bounds.indices) for (j in i + 1 until bounds.size) {
                val a = bounds[i]; val b = bounds[j]
                assertTrue("overlap $a $b", a.left >= b.right - 0.5f || b.left >= a.right - 0.5f ||
                    a.top >= b.bottom - 0.5f || b.top >= a.bottom - 0.5f)
            }
        }
        // A physically minimum 48 dp surface still materializes every native target.
        compose.runOnIdle { width.value = 48f }
        compose.waitForIdle()
        val minimal = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        assertEquals(48f, minimal.width, 1.5f)
        for (tag in listOf("mini_player_open", "mini_player_play_pause", "mini_player_next")) {
            val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag bounds=$b", b.width >= 48f - 0.5f && b.height >= 48f - 0.5f)
        }
    }

    @Test fun largeFontScaleKeepsTextWithinMeasuredSurfaceAndStableOperationalBounds() {
        val state = mutableStateOf(presentation())
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 2f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(state.value, onClick = {})
                    }
                }
            }
        }
        val baseBar = compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot
        assertTrue("adaptive height expected, was ${baseBar.height}", baseBar.height > 66f)
        for (tag in listOf("mini_player_title", "mini_player_artist", "mini_player_endpoint")) {
            val text = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag clipped: $text in $baseBar", text.top >= baseBar.top - 0.5f && text.bottom <= baseBar.bottom + 0.5f)
        }
        val basePlay = compose.onNodeWithTag("mini_player_play_pause").fetchSemanticsNode().boundsInRoot
        val baseOpen = compose.onNodeWithTag("mini_player_open").fetchSemanticsNode().boundsInRoot
        for (next in listOf(
            presentation(duration = 0L),
            presentation().copy(transportLoading = true),
            presentation().copy(operationalState = org.michimusic.mobile.playback.UI9OperationalState(
                org.michimusic.mobile.playback.UI9OperationalKind.COMMAND_UNKNOWN,
                org.michimusic.mobile.playback.UI9OperationalGlyph.ALERT,
                org.michimusic.mobile.playback.UI9TransportAction.NEXT)),
        )) {
            compose.runOnIdle { state.value = next }
            compose.waitForIdle()
            assertEquals(baseBar, compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot)
            assertEquals(basePlay, compose.onNodeWithTag("mini_player_play_pause").fetchSemanticsNode().boundsInRoot)
            assertEquals(baseOpen, compose.onNodeWithTag("mini_player_open").fetchSemanticsNode().boundsInRoot)
        }
    }

    @Test fun progressSemanticsDistinguishesZeroFullUnknownAndMismatchedIdentity() {
        val sample = mutableStateOf(MpxTemporalSample())
        val base = presentation(position = 0L, duration = 100_000L)
        val key = miniPlayerStableModel(base).identityKey
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        MiniPlayerContent(base, onClick = {}, temporalSample = sample)
                    }
                }
            }
        }
        compose.runOnIdle { sample.value = mpxTemporalSample(key, 0L, 100_000L) }
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f)))
        compose.runOnIdle { sample.value = mpxTemporalSample(key, 150_000L, 100_000L) }
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(1f, 0f..1f)))
        compose.runOnIdle { sample.value = mpxTemporalSample("different-identity", 50_000L, 100_000L) }
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
        compose.onNodeWithTag("mini_player_pulse").assert(
            SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
        // Bounds never change for known/unknown states.
        assertEquals(66f, compose.onNodeWithTag("mini_player_bar").fetchSemanticsNode().boundsInRoot.height, 2f)
    }


    @Test fun artworkSlotDisappearsAtNarrowWidthAndReturnsWithoutChangingOpenTarget() {
        val width = mutableStateOf(312f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(width.value.dp)) {
                        MiniPlayerContent(presentation = presentation(), onClick = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("mini_player_artwork", useUnmergedTree = true).assertExists()
        compose.runOnIdle { width.value = 272f }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_artwork", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("mini_player_open").assertExists()
        compose.runOnIdle { width.value = 312f }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_artwork", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mini_player_open").assertExists()
    }

    @Test fun highContrastPreferencePreservesPaletteEvidenceForRestoration() {
        val evidence = mpxEvidenceFromUpper(androidx.compose.ui.graphics.Color(0xFF5A2040))
        val normal = mpxResolvePalette(evidence, androidx.compose.ui.graphics.Color(0xFF232A34), highContrast = false)
        val hc = mpxResolvePalette(evidence, androidx.compose.ui.graphics.Color(0xFF222832), highContrast = true)
        val restored = mpxResolvePalette(evidence, androidx.compose.ui.graphics.Color(0xFF232A34), highContrast = false)
        assertTrue(normal.tintEnabled)
        assertFalse(hc.tintEnabled)
        assertTrue(restored.tintEnabled)
        assertEquals(normal.ambientStart, restored.ambientStart)
        assertEquals(normal.pulseStart, restored.pulseStart)
    }

}
