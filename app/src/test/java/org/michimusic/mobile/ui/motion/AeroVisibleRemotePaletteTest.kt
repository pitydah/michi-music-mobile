package org.michimusic.mobile.ui.motion

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * VIS-11: a remote cover that is already visible (Coil decoded it) may produce a
 * dynamic palette from that bitmap. A network URL is never a palette source on its
 * own, and the visible-bitmap path remains bounded and non-destructive.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AeroVisibleRemotePaletteTest {
    private fun bitmap(width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    @Test fun visibleBitmapProducesTheSamePaletteAsItsSampledPixels() = runBlocking {
        val image = bitmap(20, 20)
        val pixels = IntArray(20 * 20)
        for (y in 0 until 20) for (x in 0 until 20) {
            val value = when {
                y < 7 -> 0xFFD94A6A.toInt()
                y < 14 -> 0xFF2E7DAF.toInt()
                else -> 0xFFE8C15A.toInt()
            }
            image.setPixel(x, y, value)
            pixels[y * 20 + x] = value
        }
        val palette = AeroArtworkPaletteLoader.resolveVisibleBitmap(image)
        assertEquals(aeroDynamicPaletteFromPixels(pixels), palette)
        assertFalse(image.isRecycled)
        assertEquals(20, image.width)
    }

    @Test fun recycledOrOversizedVisibleBitmapIsRejected() = runBlocking {
        val recycled = bitmap(20, 20)
        recycled.recycle()
        assertNull(AeroArtworkPaletteLoader.resolveVisibleBitmap(recycled))
        assertTrue(aeroPaletteBitmapWithinBudget(1024, 1024))
        assertFalse(aeroPaletteBitmapWithinBudget(1025, 1024))
        assertFalse(aeroPaletteBitmapWithinBudget(0, 10))
        // The loader refuses an oversized visible bitmap without sampling it.
        val huge = bitmap(2_048, 1_024) // 2 Mi pixels > 1 Mi budget
        assertNull(AeroArtworkPaletteLoader.resolveVisibleBitmap(huge))
    }

    @Test fun networkArtworkIsNotAPaletteSourceButAVisibleBitmapIs() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val remote = "https://example.invalid/cover.jpg"
        assertFalse(aeroPaletteHasLocalSource(remote, null))
        // resolve() refuses to open network artwork and yields the default palette.
        assertEquals(AeroDefaultDynamicPalette,
            AeroArtworkPaletteLoader.resolve(context, remote, null))
        // Once the cover is legitimately visible, its bitmap is admissible.
        val image = bitmap(8, 8)
        for (y in 0 until 8) for (x in 0 until 8) image.setPixel(x, y, 0xFF7A3E9D.toInt())
        val fromVisible = AeroArtworkPaletteLoader.resolveVisibleBitmap(image)
        assertTrue(fromVisible != null)
        assertEquals(aeroDynamicPaletteFromPixels(IntArray(400) { 0xFF7A3E9D.toInt() }), fromVisible)
    }

    @Test fun paletteSamplingRespectsTheLifecycleGate() {
        assertTrue(aeroShouldLoadDynamicPalette(true, false, false, "content://cover", null))
        assertFalse(aeroShouldLoadDynamicPalette(false, false, false, "content://cover", null))
        assertFalse(aeroShouldLoadDynamicPalette(true, true, false, "content://cover", null))
        assertFalse(aeroShouldLoadDynamicPalette(true, false, true, "content://cover", null))
        assertFalse(aeroShouldLoadDynamicPalette(true, false, false, "https://x/cover", null))
    }

    @Test fun visibleBitmapSampleReportsOpaqueEvidenceWithoutResampling() = runBlocking {
        val image = bitmap(20, 20)
        for (y in 0 until 20) for (x in 0 until 20) image.setPixel(x, y, 0xFF5A2040.toInt())
        val sample = AeroArtworkPaletteLoader.resolveVisibleBitmapSample(image)
        assertNotNull(sample)
        assertEquals(400, sample!!.opaqueCount)
        assertEquals(AeroArtworkPaletteLoader.resolveVisibleBitmap(image), sample.palette)
        val transparent = bitmap(20, 20)
        val empty = AeroArtworkPaletteLoader.resolveVisibleBitmapSample(transparent)
        assertNotNull(empty)
        assertEquals(0, empty!!.opaqueCount)
        assertEquals(AeroDefaultDynamicPalette, empty.palette)
        assertFalse(image.isRecycled)
        assertFalse(transparent.isRecycled)
    }

}
