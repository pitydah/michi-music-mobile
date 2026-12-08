package org.michimusic.mobile.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.TrackSource

class AeroDynamicPaletteTest {
    @Test fun dynamicMeshDefaultsOnAndOnlyTheBenchmarkBuildDisablesIt() {
        assertTrue(aeroDynamicMeshEnabled())
        assertTrue(aeroDynamicMeshEnabled(buildEnabled = true))
        assertFalse(aeroDynamicMeshEnabled(buildEnabled = false))
    }

    @Test fun remoteMediaStoreIdsCannotBorrowLocalAlbumArtwork() {
        val local = aeroLocalPaletteSource(TrackSource.LOCAL, "42", "")
        assertEquals("42", local?.coverId)
        val synced = aeroLocalPaletteSource(TrackSource.SYNCED, "42", "content://media/audio/77")
        assertEquals(null, synced?.coverId)
        assertEquals("content://media/audio/77", synced?.mediaUri)
        assertEquals(null, aeroLocalPaletteSource(TrackSource.SYNCED, "42", "https://server/track"))
        // A numeric remote track reference is NOT a MediaStore audio URI.
        assertEquals(null, aeroLocalPaletteSource(TrackSource.SYNCED, "42", "77"))
        assertEquals(null, aeroLocalPaletteSource(TrackSource.STREAMING, "42", "content://media/audio/77"))
        assertEquals(null, aeroLocalPaletteSource(TrackSource.LOCAL, "", "https://server/image"))
        assertEquals("/storage/emulated/0/Music/a.flac",
            aeroLocalPaletteSource(TrackSource.SYNCED, "42", "/storage/emulated/0/Music/a.flac")?.mediaUri)
    }

    @Test fun paletteUsesTheSameMediaStoreNamespaceAsVisibleArtwork() {
        assertEquals("42", aeroLocalPaletteSource(TrackSource.LOCAL, "mediastore:42", "", "mediastore:phone")?.coverId)
        assertEquals(null, aeroLocalPaletteSource(TrackSource.LOCAL, "42", "", "saf:other-library"))
        val fallback = aeroLocalPaletteSource(TrackSource.LOCAL, "42", "content://library/track", "saf:other-library")
        assertEquals(null, fallback?.coverId)
        assertEquals("content://library/track", fallback?.mediaUri)
    }

    @Test fun noArtworkUsesCanonicalPalette() {
        assertEquals(AeroDefaultDynamicPalette, aeroDynamicPaletteFromPixels(intArrayOf()))
    }

    @Test fun achromaticArtNeverInventsAColor() {
        val grayscale = intArrayOf(0xFF808080.toInt(), 0xFF000000.toInt(), 0xFFFAFAFA.toInt())
        val palette = aeroDynamicPaletteFromPixels(grayscale)
        assertTrue(palette != AeroDefaultDynamicPalette)
        assertTrue(listOf(palette.upper, palette.center, palette.lower).all { it.red == it.green && it.green == it.blue })
    }

    @Test fun colorfulArtworkIsAlwaysDarkAndOpaque() {
        val saturated = IntArray(400) { if (it % 4 == 0) 0xFFEE24A7.toInt() else 0xFF175EE3.toInt() }
        val p = aeroDynamicPaletteFromPixels(saturated)
        assertTrue(listOf(p.upper, p.center, p.lower).all { c ->
            c.red <= 90f / 255f && c.green <= 78f / 255f && c.blue <= 95f / 255f && c.alpha == 1f
        })
    }

    @Test fun transparentArtIsIgnored() {
        assertEquals(AeroDefaultDynamicPalette, aeroDynamicPaletteFromPixels(intArrayOf(0x0023A8F1)))
    }

    @Test fun motionIsDisallowedOutsideActiveAccessiblePlayback() {
        fun allowed(playing: Boolean = true, foreground: Boolean = true,
                    reducedMotion: Boolean = false, highContrast: Boolean = false,
                    powerSave: Boolean = false, lowRam: Boolean = false) =
            aeroDynamicMeshShouldMove(playing, foreground, reducedMotion, highContrast, powerSave, lowRam)
        assertTrue(allowed())
        assertFalse(allowed(playing = false))
        assertFalse(allowed(foreground = false))
        assertFalse(allowed(reducedMotion = true))
        assertFalse(allowed(highContrast = true))
        assertFalse(allowed(powerSave = true))
        assertFalse(allowed(lowRam = true))
    }
    @Test fun frozenMeshNeverJumpsOnPause() {
        val phase = aeroDynamicMeshNextPhase(1.25f, enabled = true)
        assertEquals(phase, aeroDynamicMeshNextPhase(phase, enabled = false), 0f)
        assertTrue(aeroDynamicMeshNextPhase(phase, enabled = true) > phase)
    }

    @Test fun meshPhaseWrapsWithoutUnboundedGrowth() {
        var phase = 0f
        repeat(5000) { phase = aeroDynamicMeshNextPhase(phase, enabled = true) }
        assertTrue(phase >= 0f && phase < 6.2831855f)
        assertEquals(0f, aeroDynamicMeshNextPhase(Float.NaN, enabled = false), 0f)
    }

    @Test fun isolatedChromaticNoiseDoesNotTintMonochromeArt() {
        val pixels = IntArray(400) { if (it == 0) 0xFFFF0000.toInt() else 0xFF808080.toInt() }
        val p = aeroDynamicPaletteFromPixels(pixels)
        assertTrue(p.upper.red == p.upper.green && p.upper.green == p.upper.blue)
    }

    @Test fun brightSaturatedArtworkPreservesItsHue() {
        val p = aeroDynamicPaletteFromPixels(IntArray(100) { 0xFFFF0000.toInt() })
        assertTrue(p.upper.red > p.upper.green && p.upper.red > p.upper.blue)
    }

    @Test fun clockCapsDrawUpdatesAndRejectsBackwardTimestamps() {
        assertEquals(0L, aeroFluidFrameDelta(100_000_000L, 116_000_000L))
        assertEquals(33_000_000L, aeroFluidFrameDelta(100_000_000L, 133_000_000L))
        assertEquals(0L, aeroFluidFrameDelta(100_000_000L, 99_000_000L))
    }

    @Test fun clockIsTimeBasedAndClampsLongStalls() {
        val two = aeroDynamicMeshNextPhase(aeroDynamicMeshNextPhase(0f, true, 33f), true, 33f)
        assertEquals(two, aeroDynamicMeshNextPhase(0f, true, 66f), 0.00001f)
        assertEquals(aeroDynamicMeshNextPhase(0f, true, 100f), aeroDynamicMeshNextPhase(0f, true, 9_000f), 0f)
        assertEquals(1f, aeroDynamicMeshNextPhase(1f, true, Float.NaN), 0f)
    }

    @Test fun regionsStayBoundedAndMeetAtTheLoopBoundary() {
        for (index in 0..3) {
            for (step in 0..360) {
                val lobe = aeroFluidLobe(index, step * 6.2831855f / 360f)
                assertTrue(lobe.x in 0f..1f && lobe.y in 0f..1f && lobe.radius in 0.5f..0.82f)
            }
            val a = aeroFluidLobe(index, 0f)
            val b = aeroFluidLobe(index, 6.2831855f)
            assertEquals(a.x, b.x, 0.00001f)
            assertEquals(a.y, b.y, 0.00001f)
            assertEquals(a.radius, b.radius, 0.00001f)
        }
        assertTrue(aeroFluidLobe(0, 0f) != aeroFluidLobe(1, 0f))
        assertTrue(aeroFluidLobe(0, 0f) != aeroFluidLobe(0, 1f))
    }

    @Test fun paletteTransitionRetargetsFromDisplayedFrame() {
        val red = aeroDynamicPaletteFromPixels(intArrayOf(0xFFFF0000.toInt()))
        val blue = aeroDynamicPaletteFromPixels(intArrayOf(0xFF0000FF.toInt()))
        val green = aeroDynamicPaletteFromPixels(intArrayOf(0xFF00FF00.toInt()))
        assertEquals(red, aeroFluidBlend(red, blue, 0L))
        val halfway = aeroFluidBlend(red, blue, AERO_FLUID_TRANSITION_NS / 2L)
        assertTrue(halfway != red && halfway != blue)
        assertEquals(halfway, aeroFluidBlend(halfway, green, 0L))
        assertEquals(green, aeroFluidBlend(halfway, green, AERO_FLUID_TRANSITION_NS))
    }

    @Test fun intermediateColorsStayWithinEndpointBounds() {
        val a = aeroDynamicPaletteFromPixels(intArrayOf(0xFFFF0000.toInt()))
        val b = aeroDynamicPaletteFromPixels(intArrayOf(0xFF00FFFF.toInt()))
        for (step in 0..100) {
            val p = aeroFluidBlend(a, b, AERO_FLUID_TRANSITION_NS * step / 100L)
            assertTrue(listOf(p.upper, p.center, p.lower).all { c ->
                c.red <= 90f / 255f + 0.00001f && c.green <= 78f / 255f + 0.00001f &&
                    c.blue <= 95f / 255f + 0.00001f && c.alpha == 1f
            })
        }
    }
    @Test fun remotePaletteAdmitsOnlyNamedRemoteVisibleModels() {
        assertTrue(aeroVisiblePaletteSource(TrackSource.STREAMING, "host-a", "https://server/cover"))
        assertTrue(aeroVisiblePaletteSource(TrackSource.SYNCED, "host-a", "http://server/cover"))
        assertFalse(aeroVisiblePaletteSource(TrackSource.STREAMING, "", "https://server/cover"))
        assertFalse(aeroVisiblePaletteSource(TrackSource.STREAMING, "host-a", "42"))
        assertFalse(aeroVisiblePaletteSource(TrackSource.STREAMING, "host-a", "content://media/42"))
        assertFalse(aeroVisiblePaletteSource(TrackSource.LOCAL, "", "https://server/cover"))
    }

    @Test fun borrowedBitmapBudgetRejectsInvalidAndOversizedImages() {
        assertTrue(aeroPaletteBitmapWithinBudget(1024, 1024))
        assertTrue(aeroPaletteBitmapWithinBudget(1, 1))
        assertFalse(aeroPaletteBitmapWithinBudget(1025, 1024))
        assertFalse(aeroPaletteBitmapWithinBudget(0, 100))
        assertFalse(aeroPaletteBitmapWithinBudget(-1, 100))
        assertFalse(aeroPaletteBitmapWithinBudget(Int.MAX_VALUE, Int.MAX_VALUE))
    }
}
