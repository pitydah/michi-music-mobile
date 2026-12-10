package org.michimusic.mobile.ui.components

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.ReplayGainAudioProcessor
import org.michimusic.player.ReplayGainMode
import org.michimusic.player.ReplayGainPreAmp

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SignalTruthReplayGainControlsTest {
    @get:Rule val compose = createComposeRule()

    private val processor = ReplayGainAudioProcessor()

    @After
    fun tearDown() {
        PlayerDependencies.resetTestingOverrides()
    }

    @Test
    fun effectiveProcessorModeIsReactiveAndDistinctFromTheSavedPreference() {
        PlayerDependencies.replayGainProcessor = processor
        processor.configure(ReplayGainMode.OFF, ReplayGainPreAmp())
        compose.setContent { AeroTheme { SignalTruthReplayGainControls() } }

        compose.onNodeWithText("✓ Desactivado").assertTextEquals("✓ Desactivado")

        processor.configure(ReplayGainMode.TRACK, ReplayGainPreAmp())
        compose.waitForIdle()
        compose.onNodeWithText("✓ Pista").assertTextEquals("✓ Pista")
        compose.onNodeWithText("✓ Desactivado").assertDoesNotExist()
    }
}
