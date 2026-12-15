package org.michimusic.mobile.ui.motion

import org.michimusic.mobile.BuildConfig
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundMode
import org.michimusic.mobile.ui.theme.VisualPreferences

/** Who requests the renderer: real playback or the explicit illustrative demo. */
enum class AeroDynamicMeshContext {
    NOW_PLAYING,
    PREVIEW,
}

/** First applicable policy reason; also the truthful source of Settings status. */
enum class AeroDynamicMeshReason {
    BUILD_DISABLED,
    OBSIDIAN_MODE,
    HIGH_CONTRAST,
    BACKGROUND,
    LOW_RAM,
    POWER_SAVE,
    REDUCED_MOTION,
    STATIC_MODE,
    PAUSED,
    ACTIVE_ANIMATED,
}

/** One pure decision shared by rendering, Now Playing and Settings preview. */
data class AeroDynamicMeshPolicy(
    val drawPalette: Boolean,
    val allowPaletteLoad: Boolean,
    val allowFiniteTransition: Boolean,
    val allowDrift: Boolean,
    val reason: AeroDynamicMeshReason,
)

/**
 * Deterministic availability precedence. The renderer never reads playback,
 * lifecycle, PowerManager or preferences on its own; callers observe those and
 * pass them here. Preview uses explicit demo intent as `playing` with the
 * PREVIEW context, so it never pretends to be real playback and never authorizes
 * artwork extraction.
 */
fun aeroDynamicMeshPolicy(
    buildEnabled: Boolean = BuildConfig.AERO_DYNAMIC_MESH_ENABLED,
    requestedMode: AeroNowPlayingBackgroundMode,
    context: AeroDynamicMeshContext,
    playing: Boolean,
    foreground: Boolean,
    reducedMotion: Boolean,
    highContrast: Boolean,
    powerSaveMode: Boolean,
    lowRamDevice: Boolean,
): AeroDynamicMeshPolicy {
    fun policy(
        drawPalette: Boolean,
        allowLoad: Boolean,
        allowFinite: Boolean,
        allowDrift: Boolean,
        reason: AeroDynamicMeshReason,
    ) = AeroDynamicMeshPolicy(drawPalette, allowLoad, allowFinite, allowDrift, reason)

    if (!buildEnabled) {
        return policy(false, false, false, false, AeroDynamicMeshReason.BUILD_DISABLED)
    }
    if (requestedMode == AeroNowPlayingBackgroundMode.OBSIDIAN) {
        return policy(false, false, false, false, AeroDynamicMeshReason.OBSIDIAN_MODE)
    }
    if (highContrast) {
        return policy(false, false, false, false, AeroDynamicMeshReason.HIGH_CONTRAST)
    }
    if (!foreground) {
        return policy(false, false, false, false, AeroDynamicMeshReason.BACKGROUND)
    }
    if (lowRamDevice) {
        return policy(true, false, false, false, AeroDynamicMeshReason.LOW_RAM)
    }
    if (powerSaveMode) {
        return policy(true, false, false, false, AeroDynamicMeshReason.POWER_SAVE)
    }
    if (reducedMotion) {
        return policy(
            drawPalette = true,
            allowLoad = context == AeroDynamicMeshContext.NOW_PLAYING,
            allowFinite = false,
            allowDrift = false,
            reason = AeroDynamicMeshReason.REDUCED_MOTION,
        )
    }
    if (requestedMode == AeroNowPlayingBackgroundMode.STATIC) {
        return policy(
            drawPalette = true,
            allowLoad = context == AeroDynamicMeshContext.NOW_PLAYING,
            allowFinite = true,
            allowDrift = false,
            reason = AeroDynamicMeshReason.STATIC_MODE,
        )
    }
    if (!playing) {
        return policy(
            drawPalette = true,
            allowLoad = context == AeroDynamicMeshContext.NOW_PLAYING,
            allowFinite = true,
            allowDrift = false,
            reason = AeroDynamicMeshReason.PAUSED,
        )
    }
    return policy(
        drawPalette = true,
        allowLoad = context == AeroDynamicMeshContext.NOW_PLAYING,
        allowFinite = true,
        allowDrift = true,
        reason = AeroDynamicMeshReason.ACTIVE_ANIMATED,
    )
}

/** Mount gate: Obsidian and a disabled build never mount the sampler/receipt wrapper. */
fun aeroNowPlayingBackgroundMounted(
    preferences: VisualPreferences,
    buildEnabled: Boolean = BuildConfig.AERO_DYNAMIC_MESH_ENABLED,
): Boolean = buildEnabled &&
    preferences.nowPlayingBackgroundMode != AeroNowPlayingBackgroundMode.OBSIDIAN

/** Compatibility wrapper for existing callers/tests; delegates to the canonical policy. */
fun aeroDynamicMeshShouldMove(
    playing: Boolean,
    foreground: Boolean,
    reducedMotion: Boolean,
    highContrast: Boolean,
    powerSaveMode: Boolean,
    lowRamDevice: Boolean,
): Boolean = aeroDynamicMeshPolicy(
    buildEnabled = true,
    requestedMode = AeroNowPlayingBackgroundMode.ANIMATED,
    context = AeroDynamicMeshContext.NOW_PLAYING,
    playing = playing,
    foreground = foreground,
    reducedMotion = reducedMotion,
    highContrast = highContrast,
    powerSaveMode = powerSaveMode,
    lowRamDevice = lowRamDevice,
).allowDrift
