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

    @Test
    fun playingWithReducedMotionEnabledStaysStaticInInteriorRoi() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            MichiTheme {
                CompositionLocalProvider(
                    LocalVisualPreferences provides VisualPreferences(
                        seekerStyle = AeroSeekerStyle.WAVY,
                        reducedMotion = true,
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
                            testTag = "wavy_reduced_playing",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(64L)
        val r0 = rule.onNodeWithTag("wavy_reduced_playing").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(750L)
        val r1 = rule.onNodeWithTag("wavy_reduced_playing").captureToImage().asAndroidBitmap()
        assertEquals("Playing Aero Wavy with reducedMotion=true must remain static", 0, interiorRoiDiff(r0, r1))
    }

    @Test
    fun dynamicPreferencesPauseResumeTrackChangeAndDialogReturn() {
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
        val playing = androidx.compose.runtime.mutableStateOf(true)
        val reducedMotion = androidx.compose.runtime.mutableStateOf(false)
        val progress = androidx.compose.runtime.mutableStateOf(30f)
        val showOverlayDialog = androidx.compose.runtime.mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            MichiTheme {
                CompositionLocalProvider(
                    LocalVisualPreferences provides VisualPreferences(
                        seekerStyle = AeroSeekerStyle.WAVY,
                        reducedMotion = reducedMotion.value,
                        highContrast = false,
                    ),
                ) {
                    Box(Modifier.width(340.dp).background(Color(0xFF151A22)).padding(12.dp)) {
                        GradientProgressBar(
                            currentValue = progress.value,
                            maxValue = 100f,
                            onSeek = {},
                            appearance = ProgressAppearance.MICHI_AURORA,
                            aeroStyle = AeroSeekerStyle.WAVY,
                            playing = playing.value,
                            testTag = "wavy_dynamic",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (showOverlayDialog.value) {
                        androidx.compose.ui.window.Dialog(onDismissRequest = { showOverlayDialog.value = false }) {
                            Box(Modifier.width(200.dp).background(Color(0xFF202832)).padding(12.dp))
                        }
                    }
                }
            }
        }
        // 1. Dynamic reducedMotion true freezes phase while playing.
        rule.mainClock.advanceTimeBy(64L)
        reducedMotion.value = true
        rule.mainClock.advanceTimeBy(32L)
        val rm0 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(500L)
        val rm1 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        assertEquals("Dynamic reducedMotion=true must freeze wave", 0, interiorRoiDiff(rm0, rm1))

        // 2. Re-enabling motion resumes phase progression.
        reducedMotion.value = false
        rule.mainClock.advanceTimeBy(32L)
        val rs0 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(250L)
        val rs1 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        assertTrue("Re-enabling motion must resume phase", interiorRoiDiff(rs0, rs1) > 20)

        // 3. Pause freezes wave at current phase (no snap), resume continues.
        playing.value = false
        rule.mainClock.advanceTimeBy(32L)
        val ps0 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(400L)
        val ps1 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        assertEquals("Pause must freeze phase", 0, interiorRoiDiff(ps0, ps1))

        playing.value = true
        rule.mainClock.advanceTimeBy(32L)
        val pr0 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(250L)
        val pr1 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        assertTrue("Resume must continue phase", interiorRoiDiff(pr0, pr1) > 20)

        // 4. Simulated track/progress jump + Signal Truth Dialog open/dismiss keeps animation alive.
        progress.value = 65f
        showOverlayDialog.value = true
        rule.mainClock.advanceTimeBy(64L)
        showOverlayDialog.value = false
        rule.mainClock.advanceTimeBy(64L)
        val dl0 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(250L)
        val dl1 = rule.onNodeWithTag("wavy_dynamic").captureToImage().asAndroidBitmap()
        assertTrue("Returning from Dialog after track change must keep wave animating", interiorRoiDiff(dl0, dl1) > 20)
    }

    @Test
    fun bufferingFreezesWaveAndResumingRestartsPhase() {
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
        val buffering = androidx.compose.runtime.mutableStateOf(true)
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
                            currentValue = 45f,
                            maxValue = 100f,
                            onSeek = {},
                            appearance = ProgressAppearance.MICHI_AURORA,
                            aeroStyle = AeroSeekerStyle.WAVY,
                            playing = true,
                            buffering = buffering.value,
                            testTag = "wavy_buffering",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(64L)
        val b0 = rule.onNodeWithTag("wavy_buffering").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(500L)
        val b1 = rule.onNodeWithTag("wavy_buffering").captureToImage().asAndroidBitmap()
        assertEquals("Buffering Aero Wavy must remain static", 0, interiorRoiDiff(b0, b1))

        buffering.value = false
        rule.mainClock.advanceTimeBy(32L)
        val r0 = rule.onNodeWithTag("wavy_buffering").captureToImage().asAndroidBitmap()
        rule.mainClock.advanceTimeBy(250L)
        val r1 = rule.onNodeWithTag("wavy_buffering").captureToImage().asAndroidBitmap()
        assertTrue("Clearing buffering must resume wave phase", interiorRoiDiff(r0, r1) > 20)
    }

    @Test
    fun phaseRemainsContinuousAcrossProgressUpdates() {
        val p1 = aeroWavyPhase(400_000_000L)
        val p2 = aeroWavyPhase(800_000_000L)
        assertTrue("Phase must advance smoothly from elapsed nanos", p2 > p1)
        assertEquals("Phase wraps cleanly at period boundary", 0f, aeroWavyPhase(AERO_WAVY_PERIOD_MS * 1_000_000L), 0.0001f)
    }
}
