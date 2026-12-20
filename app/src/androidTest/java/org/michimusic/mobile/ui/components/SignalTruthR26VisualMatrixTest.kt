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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.SignalFormat
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.theme.MichiTheme

/** Runtime matrix with representative source metadata fixture (FIXTURE, not a
 * live decoder receipt). Width/font density of the whole Dialog window must be
 * controlled by AVD/device configuration when capturing screenshots; a local
 * density override alone does not resize the Dialog's separate window. The
 * production route is captured separately by MpxProductionHostCaptureTest.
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

    private val fixtureTrack = Track(
        id = "matrix-track",
        title = "Matrix Track",
        artist = "Matrix Artist",
        filepath = "/music/matrix.mp3",
        format = "mp3",
        sampleRate = 44_100,
        bitrate = 320,
    )
    private val fixtureObservation = AudioSignalObservation(
        sourceFormat = SignalFormat("mp3", 0, 44_100, 2, bitrateBps = 320_000, bitrateKind = "AVERAGE"),
    )

    private fun assertPopupGeometryAndComposition(verifyClick: Boolean = false, routeCalls: (() -> Int)? = null) {
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val popupNode = compose.onNodeWithTag("signal_truth_popup").fetchSemanticsNode()
        compose.onNodeWithTag("signal_truth_popup").assertExists()
        compose.onNodeWithTag("signal_truth_change_output").assertExists()
        compose.onNodeWithTag("signal_truth_chain").assertExists()
        compose.onNodeWithTag("signal_truth_settings_toggle").assertExists()
        compose.onNodeWithTag("signal_truth_technical_toggle").assertExists()
        compose.onNodeWithTag("signal_truth_mode_toggle").assertExists()
        compose.onNodeWithTag("signal_truth_route_overview").assertDoesNotExist()
        compose.onNodeWithTag("signal_action_settings:replaygain").assertDoesNotExist()
        compose.onNodeWithText("Ruta de la señal").assertDoesNotExist()
        compose.onNodeWithText("Cambiar salida").assertDoesNotExist()
        compose.onNodeWithText("Ajustes disponibles").assertDoesNotExist()
        compose.onNodeWithText("PCM después del DSP").assertDoesNotExist()
        val closeNode = compose.onNodeWithTag("signal_truth_close").fetchSemanticsNode()
        val destinationNode = compose.onNodeWithTag("signal_truth_change_output").fetchSemanticsNode()
        assertTrue("close target must be >=48dp: ${closeNode.size.width / density}x${closeNode.size.height / density}",
            closeNode.size.width >= 48f * density && closeNode.size.height >= 48f * density)
        assertTrue("destination target must be >=48dp both axes: ${destinationNode.size.width / density}x${destinationNode.size.height / density}",
            destinationNode.size.height >= 48f * density && destinationNode.size.width >= 48f * density)
        val discNode = compose.onNodeWithTag("signal_stage_node_main:source").fetchSemanticsNode()
        val discWidthDp = discNode.size.width / density
        val discHeightDp = discNode.size.height / density
        val args = InstrumentationRegistry.getArguments()
        val widthDp = args.getString("matrix_width_dp")?.toIntOrNull()
        val fontScale = args.getString("matrix_font_scale")?.toFloatOrNull()
        val expectedMinDisc = if (widthDp != null && widthDp < 336) 31.5f else 33.5f
        val expectedMaxDisc = 38.5f
        assertTrue(
            "source disc must stay within R1.5 bounds (${expectedMinDisc}..${expectedMaxDisc}dp): ${discWidthDp}x${discHeightDp}dp",
            discWidthDp in expectedMinDisc..expectedMaxDisc && discHeightDp in expectedMinDisc..expectedMaxDisc,
        )
        if (widthDp == 393 && (fontScale == null || kotlin.math.abs(fontScale - 1.0f) < 0.05f)) {
            compose.onNodeWithTag("signal_truth_change_output").assertIsDisplayed()
            assertTrue("destination must lie inside popup bounds at 393dp/1.0x",
                destinationNode.boundsInRoot.bottom <= popupNode.boundsInRoot.bottom + 1f &&
                    destinationNode.boundsInRoot.top >= popupNode.boundsInRoot.top - 1f)
        }
        compose.onNodeWithText("Matrix Track").assertExists()
        assertTrue("MP3 source format must be rendered",
            compose.onAllNodesWithText("MP3", substring = true).fetchSemanticsNodes().isNotEmpty())
        if (verifyClick && routeCalls != null) {
            compose.onNodeWithTag("signal_truth_change_output").performScrollTo().performClick()
            compose.runOnIdle { assertEquals("destination click must invoke route callback once", 1, routeCalls()) }
        }
    }

    @Test fun functionalAeroPopupHasOneCompactRouteAndNoFabricatedPostDspWithoutReceipt() {
        var routeCalls = 0
        compose.setContent {
            MichiTheme {
                Box(Modifier.fillMaxSize()) {
                    SignalTruthMobileSheet(
                        observation = fixtureObservation,
                        activeEndpoint = PlaybackEndpoint.LocalPhone,
                        currentTrack = fixtureTrack,
                        isRemote = false,
                        streamSelectedBySession = false,
                        onOpenEqualizer = {}, onOpenOutputRoutes = { routeCalls++ }, onDismiss = {},
                    )
                }
            }
        }
        assertPopupGeometryAndComposition(verifyClick = true, routeCalls = { routeCalls })
        capturePopup("initial")
    }

    @Test fun systemFontKeepsCompactInspectorRouteTargetAndDisclosures() {
        compose.setContent {
            MichiTheme {
                SignalTruthMobileSheet(
                    observation = fixtureObservation,
                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                    currentTrack = fixtureTrack, isRemote = false,
                    streamSelectedBySession = false,
                    onOpenEqualizer = {}, onOpenOutputRoutes = {}, onDismiss = {},
                )
            }
        }
        assertPopupGeometryAndComposition()
        compose.onNodeWithTag("signal_truth_settings_toggle").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("signal_action_settings:replaygain").assertExists()
        compose.onAllNodesWithText("Ecualizador", substring = true).fetchSemanticsNodes().firstOrNull()?.let {
            compose.onAllNodesWithText("Ecualizador", substring = true)[0].performScrollTo()
            compose.waitForIdle()
        }
        capturePopup("settings")
        compose.onNodeWithTag("signal_truth_settings_toggle").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("signal_truth_technical_toggle").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Motor de salida").fetchSemanticsNodes().firstOrNull()?.let {
            compose.onAllNodesWithText("Motor de salida")[0].performScrollTo()
            compose.waitForIdle()
        }
        capturePopup("details")
    }
}
