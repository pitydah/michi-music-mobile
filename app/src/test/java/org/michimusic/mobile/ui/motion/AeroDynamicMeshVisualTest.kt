package org.michimusic.mobile.ui.motion

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AeroDynamicMeshVisualTest {
    private val width = 360
    private val height = 720
    private val fixturePalette = aeroDynamicPaletteFromPixels(
        IntArray(400) { if (it % 4 == 0) 0xFFEE24A7.toInt() else 0xFF175EE3.toInt() },
    )

    private fun render(
        intensity: AeroNowPlayingBackgroundIntensity,
        phase: Float,
        palette: AeroDynamicPalette = fixturePalette,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap.asImageBitmap())
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = Size(width.toFloat(), height.toFloat()),
        ) {
            drawAeroDynamicMesh(
                palette = aeroNowPlayingBackgroundPalette(palette, intensity),
                phase = phase,
                intensity = intensity,
                drawPalette = true,
                highContrast = false,
            )
        }
        return bitmap
    }

    private fun pixels(bitmap: Bitmap): IntArray =
        IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }

    private fun compare(a: IntArray, b: IntArray): Pair<Double, Double> {
        var sum = 0.0
        var count = 0
        var ge8 = 0
        for (y in 0 until height) {
            if (y < (0.10f * height).toInt() || y >= (0.70f * height).toInt()) continue
            for (x in 0 until width) {
                if (!(x < (0.15f * width).toInt() || x >= (0.85f * width).toInt())) continue
                val index = y * width + x
                val pa = a[index]
                val pb = b[index]
                val dr = abs(((pa ushr 16) and 255) - ((pb ushr 16) and 255))
                val dg = abs(((pa ushr 8) and 255) - ((pb ushr 8) and 255))
                val db = abs((pa and 255) - (pb and 255))
                sum += (dr + dg + db) / 3.0
                if (max(dr, max(dg, db)) >= 8) ge8++
                count++
            }
        }
        return (sum / count) to (ge8.toDouble() / count)
    }

    private fun meanChroma(pixels: IntArray): Double {
        var sum = 0.0
        for (pixel in pixels) {
            val r = (pixel ushr 16) and 255
            val g = (pixel ushr 8) and 255
            val b = pixel and 255
            sum += max(r, max(g, b)) - min(r, min(g, b))
        }
        return sum / pixels.size
    }

    private fun luminance(r: Int, g: Int, b: Int): Double {
        fun channel(value: Int): Double {
            val s = value / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
    }

    private fun contrastWithWhite(pixels: IntArray, alpha: Float = 1f): Double {
        var worst = Double.MAX_VALUE
        for (pixel in pixels) {
            val br = (pixel ushr 16) and 255
            val bg = (pixel ushr 8) and 255
            val bb = pixel and 255
            val r = (255f * alpha + br * (1f - alpha)).toInt()
            val g = (255f * alpha + bg * (1f - alpha)).toInt()
            val b = (255f * alpha + bb * (1f - alpha)).toInt()
            val bgL = luminance(br, bg, bb)
            val fgL = luminance(r, g, b)
            worst = min(worst, (fgL + 0.05) / (bgL + 0.05))
        }
        return worst
    }

    @Test
    fun balancedThreeSecondPhaseDifferenceMeetsPixelThreshold() {
        val phaseA = render(AeroNowPlayingBackgroundIntensity.BALANCED, 0f)
        val phaseB = render(
            AeroNowPlayingBackgroundIntensity.BALANCED,
            AERO_FLUID_TAU * 3000f / 16000f,
        )
        val (meanAbs, fractionGe8) = compare(pixels(phaseA), pixels(phaseB))
        println("G01 balanced meanAbs=$meanAbs fractionGe8=$fractionGe8")
        assertTrue("mean absolute RGB difference must be >= 3: $meanAbs", meanAbs >= 3.0)
        assertTrue("fraction with max channel delta >= 8 must be >= 0.10: $fractionGe8",
            fractionGe8 >= 0.10)
    }

    @Test
    fun intensityIncreasesChromaticPresenceWithoutHarmingReadingContrast() {
        val subtle = pixels(render(AeroNowPlayingBackgroundIntensity.SUBTLE, 0f))
        val balanced = pixels(render(AeroNowPlayingBackgroundIntensity.BALANCED, 0f))
        val vivid = pixels(render(AeroNowPlayingBackgroundIntensity.VIVID, 0f))
        val subtleChroma = meanChroma(subtle)
        val balancedChroma = meanChroma(balanced)
        val vividChroma = meanChroma(vivid)
        println("G01 chroma subtle=$subtleChroma balanced=$balancedChroma vivid=$vividChroma")
        assertTrue(balancedChroma > subtleChroma)
        assertTrue(vividChroma > balancedChroma)

        var worstContrast = Double.MAX_VALUE
        var worstSecondary = Double.MAX_VALUE
        var worstMicro = Double.MAX_VALUE
        for (step in 0..7) {
            val phase = AERO_FLUID_TAU * step / 8f
            val rendered = pixels(render(AeroNowPlayingBackgroundIntensity.VIVID, phase))
            worstContrast = min(worstContrast, contrastWithWhite(rendered, 1f))
            worstSecondary = min(worstSecondary, contrastWithWhite(rendered, 0.80f))
            worstMicro = min(worstMicro, contrastWithWhite(rendered, 0.60f))
        }
        println("G01 vivid worst contrast white=$worstContrast 80%=$worstSecondary 60%=$worstMicro")
        assertTrue("Worst-case white text contrast must be >= 4.5: $worstContrast",
            worstContrast >= 4.5)
        assertTrue("Worst-case secondary text contrast must be >= 4.5: $worstSecondary",
            worstSecondary >= 4.5)
        assertTrue("Worst-case micro text contrast must be >= 4.5: $worstMicro",
            worstMicro >= 4.5)
    }

    @Test
    fun staticPhaseIsDeterministicAndMonochromaticStaysNeutral() {
        val first = pixels(render(AeroNowPlayingBackgroundIntensity.BALANCED, 0.75f))
        val second = pixels(render(AeroNowPlayingBackgroundIntensity.BALANCED, 0.75f))
        assertTrue(first.contentEquals(second))

        val grayscaleFixture = aeroDynamicPaletteFromPixels(
            IntArray(400) { 0xFF808080.toInt() },
        )
        val transformed = aeroNowPlayingBackgroundPalette(
            grayscaleFixture,
            AeroNowPlayingBackgroundIntensity.VIVID,
        )
        assertTrue(listOf(transformed.upper, transformed.center, transformed.lower).all {
            it.red == it.green && it.green == it.blue
        })
    }
}
