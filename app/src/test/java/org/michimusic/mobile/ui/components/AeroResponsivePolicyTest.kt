package org.michimusic.mobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AeroResponsivePolicyTest {
    private fun input(
        width: Float,
        height: Float,
        fontScale: Float = 1f,
        metadataNormal: Float = 76f,
        metadataCompact: Float = 74f,
        footer: Float = 146f,
    ) = UI9NowPlayingLayoutInput(
        safeWidthDp = width,
        safeHeightDp = height,
        fontScale = fontScale,
        headerHeightDp = 48f,
        metadataNormalHeightDp = metadataNormal,
        metadataCompactHeightDp = metadataCompact,
        seekerHeightDp = 68f,
        transportHeightDp = 76f,
        actionsHeightDp = 48f,
        footerHeightDp = footer,
    )

    @Test fun stackingCoversSmallPhonesAndLargeFonts() {
        assertTrue(shouldStackAudioActions(320f, 1f))
        assertTrue(shouldStackAudioActions(349f, 1f))
        assertFalse(shouldStackAudioActions(350f, 1f))
        assertFalse(shouldStackAudioActions(420f, 1.29f))
        assertTrue(shouldStackAudioActions(420f, 1.30f))
        assertTrue(shouldStackAudioActions(Float.NaN, 1f))
        assertTrue(shouldStackAudioActions(420f, Float.POSITIVE_INFINITY))
    }

    @Test fun normalSpacingMatchesCanonicalExternalBudget() {
        assertEquals(48f, UI9_NOW_PLAYING_NORMAL_SPACING.externalGapTotalDp, 0f)
        assertEquals(8f, UI9_NOW_PLAYING_NORMAL_SPACING.topMarginDp, 0f)
        assertEquals(8f, UI9_NOW_PLAYING_NORMAL_SPACING.bottomMarginDp, 0f)
        assertEquals(listOf(8f, 12f, 8f, 4f, 8f, 8f),
            UI9_NOW_PLAYING_NORMAL_SPACING.externalGapsDp)
        assertEquals(32f, UI9_NOW_PLAYING_COMPACT_SPACING.externalGapTotalDp, 0f)
        assertEquals(6f, UI9_NOW_PLAYING_COMPACT_SPACING.topMarginDp, 0f)
        assertEquals(6f, UI9_NOW_PLAYING_COMPACT_SPACING.bottomMarginDp, 0f)
        assertEquals(listOf(6f, 8f, 6f, 4f, 4f, 4f),
            UI9_NOW_PLAYING_COMPACT_SPACING.externalGapsDp)
    }

    @Test fun normalTableExamplesFollowRemainingHeightBudget() {
        // 526dp fixed budget: 48+76+68+76+48+146 blocks + 16 margins + 48 gaps.
        for ((height, expectedArtwork) in listOf(
            700f to 174f,
            740f to 214f,
            780f to 254f,
            800f to 274f,
            840f to 314f,
            880f to 354f,
        )) {
            val metrics = ui9NowPlayingLayoutMetrics(input(393f, height))
            assertFalse(metrics.compact)
            assertFalse(metrics.scrollable)
            assertEquals(357f, metrics.contentWidthDp, 0f)
            assertEquals(expectedArtwork, metrics.artworkSideDp, 0.01f)
            assertEquals(height, metrics.layoutHeightDp, 0.01f)
        }
    }

    @Test fun artworkIsCappedByContentWidthButViewportStaysStable() {
        val metrics = ui9NowPlayingLayoutMetrics(input(480f, 1200f))
        assertEquals(444f, metrics.contentWidthDp, 0f)
        assertEquals(444f, metrics.artworkSideDp, 0.01f)
        assertFalse(metrics.scrollable)
        assertEquals(1200f, metrics.layoutHeightDp, 0.01f)
        assertEquals(526f + 444f, metrics.contentHeightDp, 0.01f)
    }

    @Test fun compactProfileIsChosenWhenNormalArtworkWouldBeTooSmall() {
        val compact = ui9NowPlayingLayoutMetrics(input(393f, 660f))
        assertTrue(compact.compact)
        assertFalse(compact.scrollable)
        // 660 - (6+6+32+48+74+68+76+48+146) = 156dp; normal remaining was 134dp.
        assertEquals(156f, compact.artworkSideDp, 0.01f)
        val normal = ui9NowPlayingLayoutMetrics(input(393f, 690f))
        assertFalse(normal.compact)
        assertEquals(164f, normal.artworkSideDp, 0.01f)
    }

    @Test fun compactDependsOnWidthAndFontScaleNotOnlyHeight() {
        assertTrue(ui9NowPlayingLayoutMetrics(input(330f, 800f)).compact)
        assertTrue(ui9NowPlayingLayoutMetrics(input(393f, 800f, fontScale = 1.3f)).compact)
        assertFalse(ui9NowPlayingLayoutMetrics(input(393f, 800f, fontScale = 1.15f)).compact)
    }

    @Test fun exceptionalShortWindowUsesMeasuredScrollFallbackAndPreferredArtwork() {
        val metrics = ui9NowPlayingLayoutMetrics(input(393f, 420f))
        assertTrue(metrics.compact)
        assertTrue(metrics.scrollable)
        assertEquals(144f, metrics.artworkSideDp, 0.01f)
        assertEquals(504f + 144f, metrics.contentHeightDp, 0.01f)
        assertTrue(metrics.layoutHeightDp > 420f)
    }

    @Test fun compactLowHeightNeverHidesContentBehindMinimumArtwork() {
        val metrics = ui9NowPlayingLayoutMetrics(input(320f, 300f))
        assertTrue(metrics.compact)
        assertTrue(metrics.scrollable)
        assertTrue(metrics.artworkSideDp > 0f)
        assertTrue(metrics.layoutHeightDp >= metrics.contentHeightDp)
        assertTrue(metrics.layoutHeightDp > 300f)
    }
}
