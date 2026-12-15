package org.michimusic.mobile.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundMode
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed
import org.michimusic.mobile.ui.theme.VisualPreferences
import org.michimusic.mobile.ui.theme.savedAeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.savedAeroNowPlayingBackgroundMode
import org.michimusic.mobile.ui.theme.savedAeroNowPlayingBackgroundSpeed

class AeroDynamicMeshPolicyTest {
    private fun policy(
        buildEnabled: Boolean = true,
        mode: AeroNowPlayingBackgroundMode = AeroNowPlayingBackgroundMode.ANIMATED,
        context: AeroDynamicMeshContext = AeroDynamicMeshContext.NOW_PLAYING,
        playing: Boolean = true,
        foreground: Boolean = true,
        reducedMotion: Boolean = false,
        highContrast: Boolean = false,
        powerSave: Boolean = false,
        lowRam: Boolean = false,
    ) = aeroDynamicMeshPolicy(
        buildEnabled = buildEnabled,
        requestedMode = mode,
        context = context,
        playing = playing,
        foreground = foreground,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
        powerSaveMode = powerSave,
        lowRamDevice = lowRam,
    )

    @Test fun defaultsAndCorruptEnumFallbacksAreIndividual() {
        val defaults = VisualPreferences()
        assertEquals(AeroNowPlayingBackgroundMode.ANIMATED, defaults.nowPlayingBackgroundMode)
        assertEquals(AeroNowPlayingBackgroundIntensity.BALANCED,
            defaults.nowPlayingBackgroundIntensity)
        assertEquals(AeroNowPlayingBackgroundSpeed.NORMAL, defaults.nowPlayingBackgroundSpeed)
        assertEquals(24_000L, AeroNowPlayingBackgroundSpeed.SLOW.periodMs)
        assertEquals(16_000L, AeroNowPlayingBackgroundSpeed.NORMAL.periodMs)
        assertEquals(10_000L, AeroNowPlayingBackgroundSpeed.FAST.periodMs)
        assertEquals(AeroNowPlayingBackgroundMode.ANIMATED,
            savedAeroNowPlayingBackgroundMode("FUTURE_MODE"))
        assertEquals(AeroNowPlayingBackgroundIntensity.BALANCED,
            savedAeroNowPlayingBackgroundIntensity("FUTURE_INTENSITY"))
        assertEquals(AeroNowPlayingBackgroundSpeed.NORMAL,
            savedAeroNowPlayingBackgroundSpeed("FUTURE_SPEED"))
        assertEquals(AeroNowPlayingBackgroundMode.ANIMATED,
            savedAeroNowPlayingBackgroundMode(null))
    }

    @Test fun deterministicPrecedence() {
        val disabled = policy(buildEnabled = false, mode = AeroNowPlayingBackgroundMode.OBSIDIAN)
        assertFalse(disabled.drawPalette)
        assertFalse(disabled.allowPaletteLoad)
        assertFalse(disabled.allowFiniteTransition)
        assertFalse(disabled.allowDrift)
        assertEquals(AeroDynamicMeshReason.BUILD_DISABLED, disabled.reason)

        val obsidian = policy(mode = AeroNowPlayingBackgroundMode.OBSIDIAN, highContrast = true)
        assertEquals(AeroDynamicMeshReason.OBSIDIAN_MODE, obsidian.reason)
        assertFalse(obsidian.drawPalette || obsidian.allowPaletteLoad)

        val contrast = policy(highContrast = true, foreground = false)
        assertEquals(AeroDynamicMeshReason.HIGH_CONTRAST, contrast.reason)
        assertFalse(contrast.drawPalette)
        assertFalse(contrast.allowPaletteLoad)

        val background = policy(foreground = false, lowRam = true)
        assertEquals(AeroDynamicMeshReason.BACKGROUND, background.reason)
        assertFalse(background.drawPalette)

        val lowRam = policy(lowRam = true, powerSave = true)
        assertEquals(AeroDynamicMeshReason.LOW_RAM, lowRam.reason)
        assertTrue(lowRam.drawPalette)
        assertFalse(lowRam.allowPaletteLoad)
        assertFalse(lowRam.allowFiniteTransition)
        assertFalse(lowRam.allowDrift)

        val power = policy(powerSave = true, reducedMotion = true)
        assertEquals(AeroDynamicMeshReason.POWER_SAVE, power.reason)
        assertTrue(power.drawPalette)
        assertFalse(power.allowPaletteLoad)
        assertFalse(power.allowFiniteTransition)
        assertFalse(power.allowDrift)

        val reduced = policy(reducedMotion = true)
        assertEquals(AeroDynamicMeshReason.REDUCED_MOTION, reduced.reason)
        assertTrue(reduced.drawPalette)
        assertTrue(reduced.allowPaletteLoad)
        assertFalse(reduced.allowFiniteTransition)
        assertFalse(reduced.allowDrift)
    }

    @Test fun staticPauseAndActiveModesMatchTheAvailabilityMatrix() {
        val static = policy(mode = AeroNowPlayingBackgroundMode.STATIC)
        assertEquals(AeroDynamicMeshReason.STATIC_MODE, static.reason)
        assertTrue(static.drawPalette)
        assertTrue(static.allowFiniteTransition)
        assertFalse(static.allowDrift)

        val paused = policy(playing = false)
        assertEquals(AeroDynamicMeshReason.PAUSED, paused.reason)
        assertTrue(paused.allowFiniteTransition)
        assertFalse(paused.allowDrift)

        val active = policy(playing = true)
        assertEquals(AeroDynamicMeshReason.ACTIVE_ANIMATED, active.reason)
        assertTrue(active.allowFiniteTransition)
        assertTrue(active.allowDrift)
    }

    @Test fun previewNeverLoadsPaletteAndNeedsExplicitDemoIntentForDrift() {
        val staticDemo = policy(context = AeroDynamicMeshContext.PREVIEW, playing = false)
        assertEquals(AeroDynamicMeshReason.PAUSED, staticDemo.reason)
        assertTrue(staticDemo.drawPalette)
        assertFalse(staticDemo.allowPaletteLoad)
        assertFalse(staticDemo.allowDrift)

        val activeDemo = policy(context = AeroDynamicMeshContext.PREVIEW, playing = true)
        assertEquals(AeroDynamicMeshReason.ACTIVE_ANIMATED, activeDemo.reason)
        assertFalse(activeDemo.allowPaletteLoad)
        assertTrue(activeDemo.allowDrift)

        val staticMode = policy(
            context = AeroDynamicMeshContext.PREVIEW,
            mode = AeroNowPlayingBackgroundMode.STATIC,
            playing = true,
        )
        assertEquals(AeroDynamicMeshReason.STATIC_MODE, staticMode.reason)
        assertFalse(staticMode.allowDrift)
        assertTrue(staticMode.allowFiniteTransition)
    }

    @Test fun compatibilityShouldMoveDelegatesToActiveAnimatedPolicy() {
        assertTrue(aeroDynamicMeshShouldMove(true, true, false, false, false, false))
        assertFalse(aeroDynamicMeshShouldMove(false, true, false, false, false, false))
        assertFalse(aeroDynamicMeshShouldMove(true, true, true, false, false, false))
        assertFalse(aeroDynamicMeshShouldMove(true, true, false, true, false, false))
        assertFalse(aeroDynamicMeshShouldMove(true, true, false, false, true, false))
        assertFalse(aeroDynamicMeshShouldMove(true, true, false, false, false, true))
    }

    @Test fun mountGateHonorsObsidianAndBuildFlagWithoutChangingStoredChoice() {
        val animated = VisualPreferences(nowPlayingBackgroundMode = AeroNowPlayingBackgroundMode.ANIMATED)
        val obsidian = animated.copy(nowPlayingBackgroundMode = AeroNowPlayingBackgroundMode.OBSIDIAN)
        assertTrue(aeroNowPlayingBackgroundMounted(animated, buildEnabled = true))
        assertTrue(aeroNowPlayingBackgroundMounted(obsidian, buildEnabled = true).not())
        assertFalse(aeroNowPlayingBackgroundMounted(animated, buildEnabled = false))
        assertEquals(AeroNowPlayingBackgroundMode.OBSIDIAN, obsidian.nowPlayingBackgroundMode)
    }

    @Test fun resolutionGateRejectsLateOwnerAndNewGeneration() {
        val ownerA = AeroTrackArtSnapshot("a", "cover-a", "", "A")
        val ownerB = AeroTrackArtSnapshot("b", "cover-b", "", "B")
        val gate = AeroPaletteResolutionGate()
        val tokenA1 = gate.begin(ownerA)
        assertTrue(gate.isCurrent(tokenA1, ownerA))
        val tokenB = gate.begin(ownerB)
        assertFalse(gate.isCurrent(tokenA1, ownerA))
        assertTrue(gate.isCurrent(tokenB, ownerB))
        val tokenA2 = gate.begin(ownerA)
        assertTrue(tokenA1 != tokenA2)
        assertFalse(gate.isCurrent(tokenA1, ownerA))
        assertTrue(gate.isCurrent(tokenA2, ownerA))
        gate.invalidate()
        assertFalse(gate.isCurrent(tokenA2, ownerA))
        assertFalse(gate.isCurrent(0L, ownerA))
    }
}
