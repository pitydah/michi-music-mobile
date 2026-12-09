package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.theme.MichiTheme

/** KILLCRITIC runtime matrix. Width/font density of the whole Dialog window must
 * be controlled by AVD/device configuration when capturing screenshots; a local
 * density override alone does not resize the Dialog's separate window.
 * These tests assert functional popup structure, not screenshot approval.
 */
@RunWith(AndroidJUnit4::class)
class SignalTruthR26VisualMatrixTest {
    @get:Rule val compose = createComposeRule()

    private fun checkRequestedConfiguration() {
        val args = InstrumentationRegistry.getArguments()
        val config = InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration
        args.getString("matrix_font_scale")?.toFloatOrNull()?.let { requested ->
            check(kotlin.math.abs(config.fontScale - requested) < 0.02f) {
                "font scale mismatch: expected=$requested actual=${config.fontScale}"
            }
        }
        args.getString("matrix_width_dp")?.toIntOrNull()?.let { requested ->
            check(kotlin.math.abs(config.screenWidthDp - requested) <= 4) {
                "width mismatch: expected=$requested actual=${config.screenWidthDp}"
            }
        }
    }

    private fun capturePopup(caseName: String) {
        checkRequestedConfiguration()
        val args = InstrumentationRegistry.getArguments()
        val width = args.getString("matrix_width_dp") ?: "device"
        val scale = args.getString("matrix_font_scale") ?: "system"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val base = context.getExternalFilesDir("signal_truth_r26_matrix")
            ?: error("No external test output directory")
        val runId = args.getString("matrix_run_id") ?: "manual"
        require(runId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        val directory = File(base, runId)
        directory.mkdirs()
        val file = File(directory, "signal_truth_${caseName}_${width}dp_${scale}x.png")
        val image = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
        file.outputStream().use { stream -> check(image.compress(Bitmap.CompressFormat.PNG, 100, stream)) }
    }

    @Test fun functionalAeroPopupHasOneRouteAndNoFabricatedPostDspWithoutReceipt() {
        compose.setContent {
            MichiTheme {
                Box(Modifier.fillMaxSize()) {
                    SignalTruthMobileSheet(
                        observation = AudioSignalObservation(),
                        activeEndpoint = PlaybackEndpoint.LocalPhone,
                        currentTrack = null,
                        isRemote = false,
                        streamSelectedBySession = false,
                        onOpenEqualizer = {}, onOpenOutputRoutes = {}, onDismiss = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("signal_truth_popup").assertExists()
        compose.onNodeWithTag("signal_truth_change_output").assertExists()
        compose.onNodeWithTag("signal_truth_chain").assertExists()
        compose.onNodeWithText("PCM después del DSP").assertDoesNotExist()
        capturePopup("empty")
    }

    @Test fun systemFontDoesNotHideTheExistingInspectorOrItsOnlyRouteCta() {
        compose.setContent {
            MichiTheme {
                    SignalTruthMobileSheet(
                        observation = AudioSignalObservation(),
                        activeEndpoint = PlaybackEndpoint.LocalPhone,
                        currentTrack = null, isRemote = false,
                        streamSelectedBySession = false,
                        onOpenEqualizer = {}, onOpenOutputRoutes = {}, onDismiss = {},
                    )
            }
        }
        compose.onNodeWithTag("signal_truth_popup").assertExists()
        compose.onNodeWithTag("signal_truth_change_output").assertExists()
        compose.onNodeWithText("Cambiar salida").assertExists()
        capturePopup("system_font")
    }
}
