package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.SignalFormat
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.playback.SignalTruthUiSnapshot
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.player.PlayerDependencies
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SignalTruthPopupTest {
    @get:Rule val compose = createComposeRule()

    private val track = Track(
        id = "t1",
        title = "I Want to Know What Love Is",
        artist = "Foreigner",
        filepath = "/music/foreigner.flac",
    )

    @Test
    fun popupHasFixedCloseButtonAndKeepsOneOutputCta() {
        var dismissed = 0
        var routeCalls = 0
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = AudioSignalObservation(),
                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                    currentTrack = track,
                    isRemote = false,
                    streamSelectedBySession = false,
                    onOpenEqualizer = {},
                    onOpenOutputRoutes = { routeCalls++ },
                    onDismiss = { dismissed++ },
                )
            }
        }

        compose.onNodeWithText("Signal Truth").assertIsDisplayed()
        compose.onNodeWithTag("signal_truth_close").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cerrar Signal Truth").assertIsDisplayed()
        compose.onNodeWithTag("signal_truth_close").performClick()
        compose.runOnIdle { assertEquals(1, dismissed) }
        compose.onNodeWithTag("signal_truth_change_output").performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("signal_truth_change_output").performClick()
        compose.runOnIdle { assertEquals(1, routeCalls) }
        compose.onNodeWithText("Cambiar salida").assertDoesNotExist()
        compose.onNodeWithText("Ruta de la señal").assertDoesNotExist()
        compose.onNodeWithText("Ajustes disponibles").assertDoesNotExist()
        compose.onNodeWithTag("signal_truth_route_overview").assertDoesNotExist()
        assertEquals(1, compose.onAllNodesWithTag("signal_truth_change_output").fetchSemanticsNodes().size)
        compose.onNodeWithText("Cerrar").assertDoesNotExist()
    }

    @Test
    fun outsideScrimExposesDismissAction() {
        var dismissed = 0
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = AudioSignalObservation(),
                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                    currentTrack = track,
                    isRemote = false,
                    streamSelectedBySession = false,
                    onOpenEqualizer = {},
                    onOpenOutputRoutes = {},
                    onDismiss = { dismissed++ },
                )
            }
        }

        compose.onNodeWithTag("signal_truth_dismiss_scrim")
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, dismissed)
    }

    @Test
    fun compactChainReadOnlyRowsAreNeutralAndSettingsKeepOneHitbox() {
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = AudioSignalObservation(),
                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                    currentTrack = track,
                    isRemote = false,
                    streamSelectedBySession = false,
                    onOpenEqualizer = {},
                    onOpenOutputRoutes = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("signal_truth_rail").assertExists()
        compose.onNodeWithTag("signal_stage_main:source").assertExists()
        compose.onNodeWithTag("signal_stage_node_main:source").assertExists()
        compose.onNodeWithTag("signal_action_main:source").assertHasNoClickAction()
        compose.onNodeWithTag("signal_action_settings:replaygain").assertDoesNotExist()
        compose.onNodeWithTag("signal_truth_settings_toggle").performScrollTo().performClick()
        compose.onNodeWithTag("signal_action_settings:replaygain").assertHasClickAction()
        compose.onNodeWithText("¿Qué significan estos datos?").assertDoesNotExist()
        compose.onNodeWithTag("signal_truth_close").assertIsDisplayed()
    }

    @Test
    fun headerSummaryShowsOnlyTheDeclaredSourceWhenProcessingIsUnobserved() {
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = AudioSignalObservation(
                        sourceFormat = SignalFormat("flac", 24, 96_000, 2),
                    ),
                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                    currentTrack = track.copy(format = "flac", sampleRate = 96_000),
                    isRemote = false,
                    streamSelectedBySession = false,
                    onOpenEqualizer = {},
                    onOpenOutputRoutes = {},
                    onDismiss = {},
                )
            }
        }
        // R1.5 non-duplication rule: header hides conversion summary when processing is unobserved (no "→").
        compose.onNodeWithTag("signal_truth_header_summary").assertDoesNotExist()
        assertTrue(compose.onAllNodesWithText("FLAC", substring = true)
            .fetchSemanticsNodes().isNotEmpty())
        assertTrue(
            compose.onAllNodesWithText("96\u00A0kHz", substring = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        compose.onNodeWithText("PCM después del DSP").assertDoesNotExist()
    }

    @Test
    fun unobservedRouteNeverBorrowsARequestedDeviceLabel() {
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = AudioSignalObservation(),
                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                    currentTrack = track,
                    isRemote = false,
                    streamSelectedBySession = false,
                    onOpenEqualizer = {},
                    onOpenOutputRoutes = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText("Salida Android sin identificar").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Pendiente de confirmar; la salida física no está verificada.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun unobservedDspNeverAddsAProcessingTransformationArrow() {
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = AudioSignalObservation(),
                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                    currentTrack = track.copy(format = "mp3", sampleRate = 44_100),
                    isRemote = false,
                    streamSelectedBySession = false,
                    onOpenEqualizer = {},
                    onOpenOutputRoutes = {},
                    onDismiss = {},
                )
            }
        }
        assertTrue(compose.onAllNodesWithText("PCM procesado", substring = true)
            .fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("→", substring = true)
            .fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun remoteAndStreamEndpointsDoNotExposeLocalOutputSelector() {
        val stream = PlaybackEndpoint(id = "stream-1", name = "Living Room Stream", type = EndpointType.STREAM_RECEIVER, isConnected = true)
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = AudioSignalObservation(),
                    activeEndpoint = stream,
                    currentTrack = track,
                    isRemote = true,
                    streamSelectedBySession = true,
                    onOpenEqualizer = {},
                    onOpenOutputRoutes = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("signal_truth_change_output").assertDoesNotExist()
        compose.onNodeWithTag("signal_truth_mode_toggle").assertDoesNotExist()
    }

    @Test
    fun missingModeManagerRendersDisabledUnavailableInsteadOfClaimingDsp() {
        val previous = PlayerDependencies.audioModeManager
        PlayerDependencies.audioModeManager = null
        try {
            compose.setContent {
                MichiTheme {
                    SignalTruthMobileSheet(
                        observation = AudioSignalObservation(),
                        activeEndpoint = PlaybackEndpoint.LocalPhone,
                        currentTrack = track,
                        isRemote = false,
                        streamSelectedBySession = false,
                        onOpenEqualizer = {},
                        onOpenOutputRoutes = {},
                        onDismiss = {},
                    )
                }
            }
            compose.onNodeWithTag("signal_truth_mode_toggle")
                .assertIsDisplayed()
                .assertIsNotEnabled()
            compose.onNodeWithText("Modo N/D").assertIsDisplayed()
            assertTrue(compose.onAllNodesWithText("DSP ▾").fetchSemanticsNodes().isEmpty())
        } finally {
            PlayerDependencies.audioModeManager = previous
        }
    }

    @Test
    fun initialSnapshotRestoresDisclosureState() {
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = AudioSignalObservation(),
                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                    currentTrack = track,
                    isRemote = false,
                    streamSelectedBySession = false,
                    initialSnapshot = SignalTruthUiSnapshot(showSettings = true, showTechnicalDetails = false),
                    onOpenEqualizer = {},
                    onOpenOutputRoutes = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("signal_action_settings:replaygain").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun narrowHeaderWrapsModeControlWithoutDroppingCloseTarget() {
        compose.setContent {
            val current = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(current.density, fontScale = 2.0f)) {
                MichiTheme {
                    Box(Modifier.width(320.dp)) {
                        SignalTruthMobileSheet(
                            observation = AudioSignalObservation(),
                            activeEndpoint = PlaybackEndpoint.LocalPhone,
                            currentTrack = track,
                            isRemote = false,
                            streamSelectedBySession = false,
                            onOpenEqualizer = {},
                            onOpenOutputRoutes = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("signal_truth_close").assertIsDisplayed()
        compose.onNodeWithTag("signal_truth_mode_toggle").assertIsDisplayed()
    }

    @Test
    fun gradientProgressBarWithUnknownDurationExposesIndeterminateAndRejectsSeek() {
        var seekCalls = 0
        compose.setContent {
            MichiTheme {
                GradientProgressBar(
                    currentValue = 0f,
                    maxValue = 0f,
                    onSeek = { seekCalls++ },
                    seekEnabled = false,
                    testTag = "unknown_seeker",
                )
            }
        }
        val node = compose.onNodeWithTag("unknown_seeker").fetchSemanticsNode()
        assertEquals(
            ProgressBarRangeInfo.Indeterminate,
            node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertNull(node.config.getOrNull(SemanticsActions.SetProgress))
        assertEquals(0, seekCalls)
    }
}
