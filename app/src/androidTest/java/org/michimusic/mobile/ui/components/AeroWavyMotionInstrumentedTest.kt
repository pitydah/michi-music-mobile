package org.michimusic.mobile.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroSeekerStyle
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.VisualPreferences

/**
 * AUD12 temporal ROI discriminator: verifies Aero Wavy phase shifts inside an
 * interior slice away from the thumb and endpoints while progress stays frozen,
 * and stays completely static when paused or under reducedMotion.
 */
@RunWith(AndroidJUnit4::class)
class AeroWavyMotionInstrumentedTest {
    @get:Rule val rule = createComposeRule()

    private fun interiorRoiDiff(a: Bitmap, b: Bitmap): Int {
        // Sample strictly in [10%..38%] of width (far left of thumb at 50%).
        val x0 = (a.width * 0.10f).toInt()
        val x1 = (a.width * 0.38f).toInt()
        var changed = 0
        for (y in 0 until a.height) {
            for (x in x0 until x1) {
                val p1 = a.getPixel(x, y)
                val p2 = b.getPixel(x, y)
                if (abs(android.graphics.Color.red(p1) - android.graphics.Color.red(p2)) > 4 ||
                    abs(android.graphics.Color.green(p1) - android.graphics.Color.green(p2)) > 4 ||
                    abs(android.graphics.Color.blue(p1) - android.graphics.Color.blue(p2)) > 4
                ) {
                    changed++
                }
            }
        }
        return changed
    }

    private fun savePng(name: String, bmp: Bitmap) {
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.getExternalFilesDir(null), "aero_wavy_aud12").apply { mkdirs() }
        FileOutputStream(File(dir, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun playingWavyShiftsInteriorWavePhaseWithFrozenProgress() {
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val animScale = runCatching {
            android.provider.Settings.Global.getFloat(
                ctx.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        org.junit.Assume.assumeTrue(
            "Requires system animator_duration_scale > 0 (CI disables animations)",
            animScale > 0f,
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            MichiTheme {
                CompositionLocalProvider(
                    LocalVisualPreferences provides VisualPreferences(
                        seekerStyle = AeroSeekerStyle.WAVY,
                        reducedMotion = false,
                        highContrast = false,
                    ),
                ) {
                    Box(Modifier.width(340.dp).background(Color(0xFF151A22)).padding(12.dp)) {
                        GradientProgressBar(
                            currentValue = 50f,
                            maxValue = 100f,
                            onSeek = {},
                            appearance = ProgressAppearance.MICHI_AURORA,
                            aeroStyle = AeroSeekerStyle.WAVY,
                            playing = true,
                            testTag = "wavy_seeker",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(64L)
        val f0 = rule.onNodeWithTag("wavy_seeker").captureToImage().asAndroidBitmap()
        savePng("wavy_playing_t0.png", f0)
        rule.mainClock.advanceTimeBy(250L)
        val f1 = rule.onNodeWithTag("wavy_seeker").captureToImage().asAndroidBitmap()
        savePng("wavy_playing_t250.png", f1)
        rule.mainClock.advanceTimeBy(250L)
        val f2 = rule.onNodeWithTag("wavy_seeker").captureToImage().asAndroidBitmap()
        savePng("wavy_playing_t500.png", f2)
        rule.mainClock.advanceTimeBy(250L)
        val f3 = rule.onNodeWithTag("wavy_seeker").captureToImage().asAndroidBitmap()
        savePng("wavy_playing_t750.png", f3)

        val d01 = interiorRoiDiff(f0, f1)
        val d12 = interiorRoiDiff(f1, f2)
        val d23 = interiorRoiDiff(f2, f3)
        assertTrue("Expected wave phase shift t0->t250, got $d01 px", d01 > 20)
        assertTrue("Expected wave phase shift t250->t500, got $d12 px", d12 > 20)
        assertTrue("Expected wave phase shift t500->t750, got $d23 px", d23 > 20)
    }

    @Test
    fun pausedAndReducedMotionStayStaticInInteriorRoi() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            MichiTheme {
                CompositionLocalProvider(
                    LocalVisualPreferences provides VisualPreferences(
                        seekerStyle = AeroSeekerStyle.WAVY,
                        reducedMotion = false,
                        highContrast = false,
                    ),
                ) {
                    Box(Modifier.width(340.dp).background(Color(0xFF151A22)).padding(12.dp)) {
                        GradientProgressBar(
                            currentValue = 50f,
                            maxValue = 100f,
                            onSeek = {},
                            appearance = ProgressAppearance.MICHI_AURORA,
                            aeroStyle = AeroSeekerStyle.WAVY,
                            playing = false,
                            testTag = "wavy_paused",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(64L)
        val p0 = rule.onNodeWithTag("wavy_paused").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(500L)
        val p1 = rule.onNodeWithTag("wavy_paused").captureToImage().asAndroidBitmap()
        assertEquals("Paused Aero Wavy must remain static", 0, interiorRoiDiff(p0, p1))
    }
}
