package org.michimusic.mobile.ui.components

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.SignalFormat
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.theme.MichiTheme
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

        compose.onNodeWithText("Signal Truth").assertIsDisplayed()
        compose.onNodeWithTag("signal_truth_close").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cerrar Signal Truth").assertIsDisplayed()
        compose.onNodeWithTag("signal_truth_close").performClick()
        compose.runOnIdle { assertEquals(1, dismissed) }
        compose.onNodeWithTag("signal_truth_change_output").assertIsDisplayed()
        compose.onNodeWithText("Cambiar salida").assertIsDisplayed()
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
        compose.onNodeWithTag("signal_action_settings:replaygain").assertHasClickAction()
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
        compose.onNodeWithTag("signal_truth_header_summary").assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText("FLAC · 96 kHz", substring = true)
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

        compose.onNodeWithText("Salida Android sin identificar").assertIsDisplayed()
        compose.onNodeWithText("Pendiente de confirmar; la salida física no está verificada.")
            .assertIsDisplayed()
    }
}
