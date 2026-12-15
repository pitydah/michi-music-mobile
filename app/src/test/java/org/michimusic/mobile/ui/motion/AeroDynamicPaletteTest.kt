package org.michimusic.mobile.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed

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
        for (intensity in AeroNowPlayingBackgroundIntensity.entries) {
            for (index in 0..3) {
                for (step in 0..360) {
                    val lobe = aeroFluidLobe(index, step * 6.2831855f / 360f, intensity)
                    assertTrue(lobe.x in 0f..1f && lobe.y in 0f..1f &&
                        lobe.radius in 0.36f..0.82f)
                }
                val a = aeroFluidLobe(index, 0f, intensity)
                val b = aeroFluidLobe(index, 6.2831855f, intensity)
                assertEquals(a.x, b.x, 0.00001f)
                assertEquals(a.y, b.y, 0.00001f)
                assertEquals(a.radius, b.radius, 0.00001f)
            }
        }
        assertTrue(aeroFluidLobe(0, 0f) != aeroFluidLobe(1, 0f))
        assertTrue(aeroFluidLobe(0, 0f) != aeroFluidLobe(0, 1f))
        assertTrue(aeroFluidLobe(0, 0f, AeroNowPlayingBackgroundIntensity.SUBTLE).radius >
            aeroFluidLobe(0, 0f, AeroNowPlayingBackgroundIntensity.VIVID).radius)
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
    @Test fun intensityTransformMatchesCalibratedCapsAndIsMonotonic() {
        val saturated = aeroDynamicPaletteFromPixels(
            IntArray(400) { if (it % 4 == 0) 0xFFEE24A7.toInt() else 0xFF175EE3.toInt() },
        )
        val subtle = aeroNowPlayingBackgroundPalette(
            saturated, AeroNowPlayingBackgroundIntensity.SUBTLE)
        val balanced = aeroNowPlayingBackgroundPalette(
            saturated, AeroNowPlayingBackgroundIntensity.BALANCED)
        val vivid = aeroNowPlayingBackgroundPalette(
            saturated, AeroNowPlayingBackgroundIntensity.VIVID)
        assertEquals(saturated, subtle)
        fun channels(p: AeroDynamicPalette) = listOf(p.upper, p.center, p.lower).flatMap {
            listOf(it.red * 255f, it.green * 255f, it.blue * 255f)
        }
        val subtleSum = channels(subtle).sum()
        val balancedSum = channels(balanced).sum()
        val vividSum = channels(vivid).sum()
        assertTrue(balancedSum > subtleSum)
        assertTrue(vividSum > balancedSum)
        listOf(balanced.upper, balanced.center, balanced.lower).forEach {
            assertTrue(it.red * 255f <= 112f + 0.01f && it.green * 255f <= 102f + 0.01f &&
                it.blue * 255f <= 120f + 0.01f)
        }
        listOf(vivid.upper, vivid.center, vivid.lower).forEach {
            assertTrue(it.red * 255f <= 135f + 0.01f && it.green * 255f <= 120f + 0.01f &&
                it.blue * 255f <= 145f + 0.01f)
        }
        // Common-scale factor preserves hue family on a known warm source color.
        val warm = AeroDynamicPalette(
            upper = androidx.compose.ui.graphics.Color(0xFF5A1828),
            center = androidx.compose.ui.graphics.Color(0xFF42234E),
            lower = androidx.compose.ui.graphics.Color(0xFF231523),
        )
        val balancedWarm = aeroNowPlayingBackgroundPalette(
            warm, AeroNowPlayingBackgroundIntensity.BALANCED)
        val upper = balancedWarm.upper
        assertTrue(upper.red > upper.blue && upper.blue > upper.green)
        assertEquals(112f, upper.red * 255f, 0.05f)
        assertEquals(11f + (98f / 76f) * (24f - 11f), upper.green * 255f, 1f)
        assertEquals(20f + (98f / 76f) * (40f - 20f), upper.blue * 255f, 1f)
        assertEquals(1f, vivid.upper.alpha)
    }

    @Test fun intensityTransformKeepsAchromaticPalettesExactlyGray() {
        val gray = aeroDynamicPaletteFromPixels(IntArray(400) { 0xFF808080.toInt() })
        for (intensity in AeroNowPlayingBackgroundIntensity.entries) {
            val transformed = aeroNowPlayingBackgroundPalette(gray, intensity)
            listOf(transformed.upper, transformed.center, transformed.lower).forEach { color ->
                assertEquals(color.red, color.green, 0f)
                assertEquals(color.green, color.blue, 0f)
            }
        }
        val vivid = aeroNowPlayingBackgroundPalette(
            gray, AeroNowPlayingBackgroundIntensity.VIVID)
        assertTrue(vivid.upper.red >= AeroNowPlayingBackgroundIntensity.entries.let {
            aeroNowPlayingBackgroundPalette(gray, AeroNowPlayingBackgroundIntensity.SUBTLE).upper.red
        })
    }

    @Test fun fallbackPaletteUsesTheSameChromaticTransformWithoutClaimingArtwork() {
        val fallback = AeroDefaultDynamicPalette
        val vivid = aeroNowPlayingBackgroundPalette(
            fallback, AeroNowPlayingBackgroundIntensity.VIVID)
        assertTrue(vivid != fallback)
        assertTrue(vivid.upper.red * 255f <= 135.01f)
    }

    @Test fun speedPeriodsDrivePhaseAdvanceAndClampStalls() {
        val normal = aeroDynamicMeshNextPhase(
            0f, enabled = true, elapsedMillis = 100f,
            periodMs = AeroNowPlayingBackgroundSpeed.NORMAL.periodMs.toFloat(),
        )
        val slow = aeroDynamicMeshNextPhase(
            0f, enabled = true, elapsedMillis = 100f,
            periodMs = AeroNowPlayingBackgroundSpeed.SLOW.periodMs.toFloat(),
        )
        val fast = aeroDynamicMeshNextPhase(
            0f, enabled = true, elapsedMillis = 100f,
            periodMs = AeroNowPlayingBackgroundSpeed.FAST.periodMs.toFloat(),
        )
        assertEquals(AERO_FLUID_TAU * 100f / 16000f, normal, 0.00001f)
        assertEquals(AERO_FLUID_TAU * 100f / 24000f, slow, 0.00001f)
        assertEquals(AERO_FLUID_TAU * 100f / 10000f, fast, 0.00001f)
        assertTrue(fast > normal && normal > slow)
        assertEquals(
            aeroDynamicMeshNextPhase(0.5f, true, 100f, 16000f),
            aeroDynamicMeshNextPhase(0.5f, true, 9_000f, 16000f), 0f,
        )
        assertEquals(
            aeroDynamicMeshNextPhase(0.5f, true, 100f, 16000f),
            aeroDynamicMeshNextPhase(0.5f, true, 100f, Float.NaN), 0f,
        )
    }

    @Test fun scrimLowerAlphaMatchesIntensityTable() {
        assertEquals(0.69f,
            aeroNowPlayingVisualProfile(AeroNowPlayingBackgroundIntensity.SUBTLE)
                .lowerScrimAlpha, 0.0001f)
        assertEquals(0.48f,
            aeroNowPlayingVisualProfile(AeroNowPlayingBackgroundIntensity.BALANCED)
                .lowerScrimAlpha, 0.0001f)
        assertEquals(0.42f,
            aeroNowPlayingVisualProfile(AeroNowPlayingBackgroundIntensity.VIVID)
                .lowerScrimAlpha, 0.0001f)
    }

}
