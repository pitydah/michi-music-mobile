package org.michimusic.mobile.ui.motion

import android.os.Build
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.michimusic.mobile.ui.theme.VisualPreferences

/**
 * VIS-09: the single Aero Canvas must draw on Android 12+ (minSdk 31) without
 * an AGSL/RuntimeShader path and across compact, phone and tablet proportions.
 * The default emulator image is Android 16 (API 36); that satisfies "12+" but a
 * 90/120 Hz panel matrix remains physical-device work and is not claimed here.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 31)
class AeroCanvasAndroid12ComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun canvasDrawsOnAndroid12OrNewerAtCompactProportion() {
        renderAndAssert(widthDp = 320, heightDp = 240)
    }

    @Test
    fun canvasDrawsOnAndroid12OrNewerAtPhoneProportion() {
        renderAndAssert(widthDp = 411, heightDp = 891)
    }

    @Test
    fun canvasDrawsOnAndroid12OrNewerAtTabletProportion() {
        renderAndAssert(widthDp = 800, heightDp = 1280)
    }

    @Test
    fun highContrastCanvasDrawsASolidAuthoritativeSurfaceOnAndroid12OrNewer() {
        rule.setContent {
            AeroTheme(VisualPreferences(reducedMotion = true, highContrast = true)) {
                AeroDynamicMeshBackground(
                    track = null,
                    playing = true,
                    modifier = Modifier.size(320.dp, 240.dp).testTag("aero_canvas_hc"),
                )
            }
        }
        rule.waitForIdle()
        val pixels = rule.onNodeWithTag("aero_canvas_hc").captureToImage().toPixelMap()
        assertTrue(pixels.width > 0 && pixels.height > 0)

        // The high-contrast branch paints one authoritative gradient stop and
        // returns before any decorative lobe is drawn.
        val reference = pixels[pixels.width / 2, pixels.height / 2]
        for (x in 0 until pixels.width step 16) {
            for (y in 0 until pixels.height step 16) {
                val color = pixels[x, y]
                assertEquals("high-contrast surface must stay solid", reference.red, color.red, 0.02f)
                assertEquals("high-contrast surface must stay solid", reference.green, color.green, 0.02f)
                assertEquals("high-contrast surface must stay solid", reference.blue, color.blue, 0.02f)
                assertEquals("high-contrast surface must stay opaque", 1f, color.alpha, 0.01f)
            }
        }
    }

    private fun renderAndAssert(widthDp: Int, heightDp: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val displayManager = context.getSystemService(android.hardware.display.DisplayManager::class.java)
        val refreshRate = displayManager?.displays?.firstOrNull()?.refreshRate ?: -1f
        println(
            "AERO_CANVAS API=${Build.VERSION.SDK_INT} " +
                "REFRESH_HZ=$refreshRate " +
                "SIZE=${widthDp}x${heightDp}",
        )
        assertTrue("VIS-09 requires Android 12+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)

        rule.setContent {
            AeroTheme(VisualPreferences(reducedMotion = true)) {
                AeroDynamicMeshBackground(
                    track = null,
                    playing = false,
                    modifier = Modifier.size(widthDp.dp, heightDp.dp).testTag("aero_canvas_${widthDp}"),
                )
            }
        }
        rule.waitForIdle()
        val tag = "aero_canvas_$widthDp"
        val image = rule.onNodeWithTag(tag).captureToImage()
        val pixels = image.toPixelMap()
        assertTrue("Canvas must cover the requested width", pixels.width > 0)
        assertTrue("Canvas must cover the requested height", pixels.height > 0)

        val distinct = mutableSetOf<Int>()
        var opaque = 0
        var sampled = 0
        for (x in 0 until pixels.width step 12) {
            for (y in 0 until pixels.height step 12) {
                sampled++
                val color = pixels[x, y]
                if (color.alpha > 0.99f) opaque++
                distinct += ((color.red * 255).toInt() shl 16) or
                    ((color.green * 255).toInt() shl 8) or
                    (color.blue * 255).toInt()
            }
        }
        assertTrue("Canvas must be opaque: $opaque/$sampled", opaque > sampled / 2)
        assertTrue(
            "Aero fallback mesh must paint more than a flat surface: ${distinct.size} colors",
            distinct.size >= 3,
        )
    }
}
