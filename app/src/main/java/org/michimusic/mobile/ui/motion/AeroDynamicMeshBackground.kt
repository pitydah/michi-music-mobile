package org.michimusic.mobile.ui.motion

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.michimusic.core.models.Track
import org.michimusic.mobile.ui.theme.AeroGradientRole
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.aeroGradientStops

/**
 * Compose Canvas alternative to external OpenGL surfaces. Does not sample/alter
 * the actual cover bitmap. One Canvas, four soft regions, no offscreen blur or shaders.
 * The mesh is ambient artwork only, never Signal Truth evidence or an audio meter.
 */
@Composable
fun AeroDynamicMeshBackground(
    track: Track?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    visibleArtwork: AeroVisibleArtwork? = null,
    /**
     * Test/debug seam: reports the phase that drives the mesh draw. Production
     * leaves it null and the Canvas keeps reading the frame only during draw.
     * Instrumentation cannot reliably pixel-capture a moving SwiftShader surface,
     * so lifecycle/motion gating is asserted on this exact rendered phase instead.
     */
    onFramePhase: ((Float) -> Unit)? = null,
    /**
     * Test/debug seam: reports the resolved target palette. Production leaves
     * it null; the Canvas still reads the blended frame palette during draw.
     */
    onPaletteResolved: ((AeroDynamicPalette) -> Unit)? = null,
) {
    val prefs = LocalVisualPreferences.current
    val context = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    var inForeground by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            inForeground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val powerManager = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    val memoryManager = remember(context) { context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager }
    var powerSaving by remember(powerManager) { mutableStateOf(powerManager?.isPowerSaveMode == true) }
    DisposableEffect(context, powerManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    powerSaving = powerManager?.isPowerSaveMode == true
                }
            }
        }
        // Some OEM builds refuse dynamic registration even for system-only
        // broadcasts. Rendering must survive that failure; the initial value
        // from PowerManager remains authoritative until the screen is rebuilt.
        val registered = runCatching {
            context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            true
        }.getOrDefault(false)
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }

    // Re-sample PowerManager on every foreground return as a fallback if an
    // OEM rejected the broadcast registration while the screen was active.
    LaunchedEffect(inForeground, powerManager) {
        if (inForeground) powerSaving = powerManager?.isPowerSaveMode == true
    }

    // Reuse the existing local decoder/cache, but use the same validated cover
    // model as the visible art (UI9). A foreign MediaStore ID is not a local cover.
    val localPaletteSource = track?.let {
        aeroLocalPaletteSource(it.source, it.coverId, it.filepath, it.sourceId)
    }
    val owner = aeroTrackArtSnapshot(track)
    val remoteSource = owner?.let { aeroVisiblePaletteSource(it.source, it.sourceId, it.coverId) } == true
    val receipt = visibleArtwork?.takeIf { remoteSource && it.owner == owner }
    val bitmap = receipt?.bitmap?.value
    var resolved by remember { mutableStateOf<Pair<AeroTrackArtSnapshot, AeroDynamicPalette>?>(null) }
    // Owner identity prevents a completed remote sample for A from repainting B.
    // Per-receipt state also invalidates A->B->A and error/reload on the same URL.
    val remotePalette = remember(receipt, bitmap) { mutableStateOf<AeroDynamicPalette?>(null) }
    val lowRam = memoryManager?.isLowRamDevice == true
    val maySample = inForeground && !prefs.highContrast && !lowRam && !powerSaving
    val mayLoad = !remoteSource && localPaletteSource != null && aeroShouldLoadDynamicPalette(
        foreground = inForeground, highContrast = prefs.highContrast, lowRamDevice = lowRam,
        coverId = localPaletteSource.coverId, mediaUri = localPaletteSource.mediaUri, powerSaveMode = powerSaving,
    )
    LaunchedEffect(context, owner, localPaletteSource, mayLoad) {
        if (mayLoad && localPaletteSource != null && owner != null) {
            val result = AeroArtworkPaletteLoader.resolve(context, localPaletteSource.coverId, localPaletteSource.mediaUri)
            resolved = owner to result
        }
    }
    LaunchedEffect(receipt, bitmap, maySample) {
        if (maySample && bitmap != null && remotePalette.value == null) {
            val result = AeroArtworkPaletteLoader.resolveVisibleBitmap(bitmap)
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) return@LaunchedEffect }
            remotePalette.value = result ?: AeroDefaultDynamicPalette
        }
    }
    // Remote pixels are never resolved by the local decoder or retained in the palette cache.
    // A missing/unsupported image uses the canonical fallback; only existing visible pixels are sampled.
    val palette = when {
        prefs.highContrast || lowRam -> AeroDefaultDynamicPalette
        remoteSource -> remotePalette.value ?: AeroDefaultDynamicPalette
        localPaletteSource == null -> AeroDefaultDynamicPalette
        resolved?.first == owner -> resolved?.second ?: AeroDefaultDynamicPalette
        mayLoad -> resolved?.second ?: AeroDefaultDynamicPalette
        else -> AeroDefaultDynamicPalette
    }
    val canTransition = aeroDynamicMeshShouldMove(
        playing = true, foreground = inForeground, reducedMotion = prefs.reducedMotion,
        highContrast = prefs.highContrast, powerSaveMode = powerSaving, lowRamDevice = lowRam,
    )
    val animate = playing && canTransition
    // One finite or continuous frame job. Capture the rendered colors/phase,
    // not the old target, so rapid A->B->C never jumps to an obsolete palette.
    // Frame state is read in draw only, not in composition or layout.
    val frame = remember { mutableStateOf(AeroFluidFrame(AeroDefaultDynamicPalette)) }
    val framePhaseObserver by rememberUpdatedState(onFramePhase)
    val paletteObserver by rememberUpdatedState(onPaletteResolved)
    LaunchedEffect(palette) { paletteObserver?.invoke(palette) }
    LaunchedEffect(palette, canTransition, animate) {
        if (!canTransition) {
            frame.value = frame.value.copy(palette = palette)
            return@LaunchedEffect
        }
        val from = frame.value.palette
        if (!animate && from == palette) return@LaunchedEffect
        var elapsed = if (from == palette) AERO_FLUID_TRANSITION_NS else 0L
        var last = withFrameNanos { it }
        while (animate || elapsed < AERO_FLUID_TRANSITION_NS) {
            val now = withFrameNanos { it }
            val delta = aeroFluidFrameDelta(last, now)
            if (delta == 0L) continue
            last = now
            elapsed += delta.coerceAtMost(AERO_FLUID_TRANSITION_NS - elapsed)
            val nextPhase = aeroDynamicMeshNextPhase(frame.value.phase, animate, delta / 1_000_000f)
            frame.value = AeroFluidFrame(aeroFluidBlend(from, palette, elapsed), nextPhase)
            framePhaseObserver?.invoke(nextPhase)
        }
    }
    val contrastGradient = if (prefs.highContrast)
        aeroGradientStops(AeroGradientRole.HeroToCanvas, true) else emptyList()
    val base = remember { Brush.verticalGradient(listOf(Color(0xFF16111F), Color(0xFF0E0D16))) }
    val scrim = remember { Brush.verticalGradient(listOf(
        Color(0x08000000), Color(0x30080A12), Color(0xB0080A13),
    )) }
    Canvas(modifier = modifier.fillMaxSize().testTag("aero_dynamic_mesh_background")) {
        if (prefs.highContrast) {
            // Preserve the existing authoritative high-contrast surface.
            drawRect(color = contrastGradient.single())
            return@Canvas
        }
        drawRect(brush = base)
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val (colors, phase) = frame.value
        // Broad, overlapping gradients with no additive clipping, blur or
        // bitmap copies. A fourth region reuses the same three palette colors.
        for (index in 0..3) {
            val lobe = aeroFluidLobe(index, phase)
            val color = when (index) {
                0 -> colors.upper
                1 -> colors.center
                2 -> aeroFluidColorBetween(colors.upper, colors.center, 0.42f)
                else -> colors.lower
            }
            drawRect(brush = Brush.radialGradient(
                0f to color.copy(alpha = 0.90f),
                0.36f to color.copy(alpha = 0.67f),
                0.76f to color.copy(alpha = 0.18f),
                1f to color.copy(alpha = 0f),
                center = Offset(w * lobe.x, h * lobe.y),
                radius = maxOf(w, h) * lobe.radius,
            ))
        }
        // Preserve legibility over metadata and transport on every palette.
        drawRect(brush = scrim)
    }
}
