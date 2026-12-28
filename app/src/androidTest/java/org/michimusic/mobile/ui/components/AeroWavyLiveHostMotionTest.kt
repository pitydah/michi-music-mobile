package org.michimusic.mobile.ui.components

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroSeekerStyle
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.VisualPreferences

/**
 * PHYS-AUD02: Verifies Aero Wavy travelling phase strictly inside the played interior
 * wave band [12%..40%] (excluding left endpoint, thumb at 55%, and unplayed right segment)
 * across play/pause/buffering/reducedMotion and return from a modal Dialog overlay.
 *
 * Uses `mainClock.autoAdvance = false` + `captureToImage()` (matching
 * `AeroWavyMotionInstrumentedTest`) to sample deterministic frames cleanly without
 * Activity transition noise or `ComposeNotIdleException`.
 */
@RunWith(AndroidJUnit4::class)
class AeroWavyLiveHostMotionTest {
    @get:Rule val compose = createComposeRule()

    private fun interiorDiff(a: Bitmap, b: Bitmap): Int {
        // Progress is fixed at 55f / 100f; crop strictly inside played interior [12%..40%].
        val x0 = (a.width * 0.12f).toInt().coerceIn(0, a.width - 1)
        val x1 = (a.width * 0.40f).toInt().coerceIn(x0 + 1, a.width)
        var diff = 0
        for (y in 0 until a.height) {
            for (x in x0 until x1) {
                val p1 = a.getPixel(x, y)
                val p2 = b.getPixel(x, y)
                if (abs(android.graphics.Color.red(p1) - android.graphics.Color.red(p2)) > 4 ||
                    abs(android.graphics.Color.green(p1) - android.graphics.Color.green(p2)) > 4 ||
                    abs(android.graphics.Color.blue(p1) - android.graphics.Color.blue(p2)) > 4
                ) {
                    diff++
                }
            }
        }
        return diff
    }

    private fun captureTrack(tag: String): Bitmap =
        compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()

    /**
     * Estimates the dominant horizontal crest position (weighted centroid of bright
     * wave-crest pixels in the upper half of the interior band [12%..40%]) so we prove
     * actual travelling crest displacement rather than only global pixel churn.
     */
    private fun interiorCrestCenterX(bmp: Bitmap): Float {
        val x0 = (bmp.width * 0.12f).toInt().coerceIn(0, bmp.width - 1)
        val x1 = (bmp.width * 0.40f).toInt().coerceIn(x0 + 1, bmp.width)
        val yTop = (bmp.height * 0.15f).toInt().coerceIn(0, bmp.height - 1)
        val yMid = (bmp.height * 0.50f).toInt().coerceIn(yTop + 1, bmp.height)
        var weightedX = 0.0
        var totalWeight = 0.0
        for (x in x0 until x1) {
            var bestRowLuma = 0.0
            var bestY = yMid
            for (y in yTop until yMid) {
                val px = bmp.getPixel(x, y)
                val luma = 0.299 * android.graphics.Color.red(px) +
                    0.587 * android.graphics.Color.green(px) +
                    0.114 * android.graphics.Color.blue(px)
                if (luma > bestRowLuma) {
                    bestRowLuma = luma
                    bestY = y
                }
            }
            if (bestRowLuma > 60.0) {
                // Emphasize columns where the wave reaches highest (smaller y = crest peak).
                val heightWeight = (yMid - bestY).toDouble().coerceAtLeast(0.0)
                if (heightWeight > 0.0) {
                    weightedX += x * heightWeight * heightWeight
                    totalWeight += heightWeight * heightWeight
                }
            }
        }
        return if (totalWeight > 0.0) (weightedX / totalWeight).toFloat() else -1f
    }

    @Test
    fun wavyStaticStatesPausedBufferingReducedMotionFreezeInteriorBand() {
        val playingState = mutableStateOf(false)
        val bufferingState = mutableStateOf(false)
        val reducedMotionState = mutableStateOf(false)

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MichiTheme {
                CompositionLocalProvider(
                    LocalVisualPreferences provides VisualPreferences(
                        seekerStyle = AeroSeekerStyle.WAVY,
                        reducedMotion = reducedMotionState.value,
                        highContrast = false,
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .width(340.dp)
                            .background(Color(0xFF101319))
                            .padding(12.dp),
                    ) {
                        GradientProgressBar(
                            currentValue = 55f,
                            maxValue = 100f,
                            onSeek = {},
                            appearance = ProgressAppearance.MICHI_AURORA,
                            aeroStyle = AeroSeekerStyle.WAVY,
                            playing = playingState.value,
                            buffering = bufferingState.value,
                            testTag = "wavy_static_host",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // 1. Paused -> interior band frozen
        compose.mainClock.advanceTimeBy(64L)
        val s0 = captureTrack("wavy_static_host")
        compose.mainClock.advanceTimeBy(500L)
        val s1 = captureTrack("wavy_static_host")
        assertEquals("Expected frozen phase when paused", 0, interiorDiff(s0, s1))

        // 2. Buffering while playing -> interior band frozen
        playingState.value = true
        bufferingState.value = true
        compose.mainClock.advanceTimeBy(64L)
        val b0 = captureTrack("wavy_static_host")
        compose.mainClock.advanceTimeBy(500L)
        val b1 = captureTrack("wavy_static_host")
        assertEquals("Expected frozen phase while buffering", 0, interiorDiff(b0, b1))

        // 3. Reduced motion while playing -> interior band frozen
        bufferingState.value = false
        reducedMotionState.value = true
        compose.mainClock.advanceTimeBy(64L)
        val r0 = captureTrack("wavy_static_host")
        compose.mainClock.advanceTimeBy(500L)
        val r1 = captureTrack("wavy_static_host")
        assertEquals("Expected frozen phase with reducedMotion=true", 0, interiorDiff(r0, r1))
    }

    @Test
    fun wavyLiveMotionTravelsInInteriorBandAcrossOverlayReturnAndDynamicTransitions() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val animScale = runCatching {
            Settings.Global.getFloat(
                ctx.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        val animatorsEnabled = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
        assumeTrue(
            "Requires system animator_duration_scale > 0 and ValueAnimator.areAnimatorsEnabled() (CI disables animations)",
            animScale > 0f && animatorsEnabled,
        )

        val playingState = mutableStateOf(false)
        val bufferingState = mutableStateOf(false)
        val reducedMotionState = mutableStateOf(false)
        val showOverlayState = mutableStateOf(false)

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MichiTheme {
                CompositionLocalProvider(
                    LocalVisualPreferences provides VisualPreferences(
                        seekerStyle = AeroSeekerStyle.WAVY,
                        reducedMotion = reducedMotionState.value,
                        highContrast = false,
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .width(340.dp)
                            .background(Color(0xFF101319))
                            .padding(12.dp),
                    ) {
                        GradientProgressBar(
                            currentValue = 55f,
                            maxValue = 100f,
                            onSeek = {},
                            appearance = ProgressAppearance.MICHI_AURORA,
                            aeroStyle = AeroSeekerStyle.WAVY,
                            playing = playingState.value,
                            buffering = bufferingState.value,
                            testTag = "wavy_live_host",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (showOverlayState.value) {
                        Dialog(onDismissRequest = { showOverlayState.value = false }) {
                            Box(
                                modifier = Modifier
                                    .width(200.dp)
                                    .background(Color(0xFF202832))
                                    .padding(12.dp),
                            )
                        }
                    }
                }
            }
        }

        // 1. Paused -> frozen
        compose.mainClock.advanceTimeBy(64L)
        val s0 = captureTrack("wavy_live_host")
        compose.mainClock.advanceTimeBy(500L)
        val s1 = captureTrack("wavy_live_host")
        val pausedDiff = interiorDiff(s0, s1)
        assertEquals("Expected frozen phase when paused", 0, pausedDiff)

        // 2. Playing with animations enabled -> travelling wave phase & crest shift inside [12%..40%]
        playingState.value = true
        compose.mainClock.advanceTimeBy(64L)
        val p0 = captureTrack("wavy_live_host")
        compose.mainClock.advanceTimeBy(250L)
        val p1 = captureTrack("wavy_live_host")
        val playingDiff = interiorDiff(p0, p1)
        val crest0 = interiorCrestCenterX(p0)
        val crest1 = interiorCrestCenterX(p1)
        val playingCrestShift = if (crest0 >= 0f && crest1 >= 0f) abs(crest1 - crest0) else 0f
        assertTrue("Expected travelling wave phase (diff > 20), got $playingDiff", playingDiff > 20)
        assertTrue("Expected horizontal crest shift >= 2 px, got $playingCrestShift (c0=$crest0, c1=$crest1)", playingCrestShift >= 2f)

        // 3. Buffering while playing -> frozen
        bufferingState.value = true
        compose.mainClock.advanceTimeBy(64L)
        val b0 = captureTrack("wavy_live_host")
        compose.mainClock.advanceTimeBy(500L)
        val b1 = captureTrack("wavy_live_host")
        val bufferingDiff = interiorDiff(b0, b1)
        assertEquals("Expected frozen phase while buffering", 0, bufferingDiff)

        // 4. Reduced motion while playing -> frozen
        bufferingState.value = false
        reducedMotionState.value = true
        compose.mainClock.advanceTimeBy(64L)
        val r0 = captureTrack("wavy_live_host")
        compose.mainClock.advanceTimeBy(500L)
        val r1 = captureTrack("wavy_live_host")
        val reducedDiff = interiorDiff(r0, r1)
        assertEquals("Expected frozen phase with reducedMotion=true", 0, reducedDiff)

        // 5. Return from modal Dialog overlay with motion re-enabled -> travelling phase resumes
        reducedMotionState.value = false
        showOverlayState.value = true
        compose.mainClock.advanceTimeBy(64L)
        showOverlayState.value = false
        compose.mainClock.advanceTimeBy(64L)
        val m0 = captureTrack("wavy_live_host")
        compose.mainClock.advanceTimeBy(250L)
        val m1 = captureTrack("wavy_live_host")
        val resumedDiff = interiorDiff(m0, m1)
        val mCrest0 = interiorCrestCenterX(m0)
        val mCrest1 = interiorCrestCenterX(m1)
        val resumedCrestShift = if (mCrest0 >= 0f && mCrest1 >= 0f) abs(mCrest1 - mCrest0) else 0f
        assertTrue(
            "Expected travelling wave phase after overlay dismiss (diff > 20), got $resumedDiff",
            resumedDiff > 20,
        )
        assertTrue(
            "Expected horizontal crest shift >= 2 px after overlay dismiss, got $resumedCrestShift",
            resumedCrestShift >= 2f,
        )

        android.util.Log.i(
            "R46_AERO_WAVY",
            "paused=$pausedDiff playingInteriorDiff=$playingDiff playingCrestShiftPx=$playingCrestShift buffering=$bufferingDiff reducedMotion=$reducedDiff resumedInteriorDiff=$resumedDiff resumedCrestShiftPx=$resumedCrestShift",
        )
    }
}
