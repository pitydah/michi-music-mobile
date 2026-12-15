package org.michimusic.mobile.ui.motion

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import org.michimusic.core.models.Track
import org.michimusic.mobile.ui.theme.LocalVisualPreferences

internal data class AeroDynamicMeshEnvironment(
    val foreground: Boolean,
    val powerSave: Boolean,
    val lowRam: Boolean,
)

/** One lifecycle/power/low-RAM observation shared by Now Playing and the Settings preview. */
@Composable
internal fun rememberAeroDynamicMeshEnvironment(): AeroDynamicMeshEnvironment {
    val context = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    var foreground by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    val memoryManager = remember(context) {
        context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    }
    var powerSaving by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    DisposableEffect(context, powerManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    powerSaving = powerManager?.isPowerSaveMode == true
                }
            }
        }
        // targetSdk 35 requires explicit exported flags. System broadcasts still
        // reach a NOT_EXPORTED receiver. Some OEMs reject registration anyway;
        // the initial/foreground-read value remains the safe fallback.
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            true
        }.getOrDefault(false)
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }
    // Re-sample on every foreground return in case an OEM rejected registration.
    LaunchedEffect(foreground, powerManager) {
        if (foreground) powerSaving = powerManager?.isPowerSaveMode == true
    }
    return AeroDynamicMeshEnvironment(
        foreground = foreground,
        powerSave = powerSaving,
        lowRam = memoryManager?.isLowRamDevice == true,
    )
}

/**
 * Compose Canvas ambient background for Now Playing. It owns only palette
 * resolution identity and forwards drawing to [AeroDynamicMeshSurface]; one
 * Canvas, four soft lobes, no blur/shader/audio analysis/network request.
 *
 * The optional resolver parameters are test/debug seams mirroring
 * [onFramePhase]/[onPaletteResolved]; production leaves them null.
 */
@Composable
fun AeroDynamicMeshBackground(
    track: Track?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    visibleArtwork: AeroVisibleArtwork? = null,
    onFramePhase: ((Float) -> Unit)? = null,
    onPaletteResolved: ((AeroDynamicPalette) -> Unit)? = null,
    paletteResolver: (suspend (Context, AeroLocalPaletteSource) -> AeroDynamicPalette)? = null,
    visibleBitmapResolver: (suspend (Bitmap) -> AeroDynamicPalette?)? = null,
) {
    val prefs = LocalVisualPreferences.current
    val context = LocalContext.current.applicationContext
    val environment = rememberAeroDynamicMeshEnvironment()
    val policy = aeroDynamicMeshPolicy(
        requestedMode = prefs.nowPlayingBackgroundMode,
        context = AeroDynamicMeshContext.NOW_PLAYING,
        playing = playing,
        foreground = environment.foreground,
        reducedMotion = prefs.reducedMotion,
        highContrast = prefs.highContrast,
        powerSaveMode = environment.powerSave,
        lowRamDevice = environment.lowRam,
    )

    // Reuse the existing local decoder/cache and validated UI9 artwork model.
    val localPaletteSource = track?.let {
        aeroLocalPaletteSource(it.source, it.coverId, it.filepath, it.sourceId)
    }
    val owner = aeroTrackArtSnapshot(track)
    val remoteSource = owner?.let {
        aeroVisiblePaletteSource(it.source, it.sourceId, it.coverId)
    } == true
    val receipt = visibleArtwork?.takeIf { remoteSource && it.owner == owner }
    val bitmap = receipt?.bitmap?.value
    val sourceKey: AeroPaletteRequestKey? = when {
        owner == null -> null
        remoteSource -> {
            val currentReceipt = receipt
            val currentBitmap = bitmap
            if (currentReceipt != null && currentBitmap != null && !currentBitmap.isRecycled) {
                AeroPaletteRequestKey.Remote(owner, currentReceipt, currentBitmap)
            } else null
        }
        localPaletteSource != null -> AeroPaletteRequestKey.Local(owner, localPaletteSource)
        else -> null
    }
    val requestKey = sourceKey?.takeIf { policy.drawPalette && policy.allowPaletteLoad }
    val gate = remember { AeroPaletteResolutionGate() }
    val activeRequest = remember(requestKey) {
        val key = requestKey
        if (key == null) {
            gate.invalidate()
            null
        } else {
            AeroPaletteRequest(gate.begin(key.owner), key)
        }
    }
    var resolvedBase by remember { mutableStateOf<AeroPaletteResolution?>(null) }
    LaunchedEffect(activeRequest) {
        val request = activeRequest ?: return@LaunchedEffect
        val result = try {
            when (val key = request.key) {
                is AeroPaletteRequestKey.Local -> {
                    val resolve: suspend (Context, AeroLocalPaletteSource) -> AeroDynamicPalette =
                        paletteResolver ?: { ctx, source ->
                            AeroArtworkPaletteLoader.resolve(ctx, source.coverId, source.mediaUri)
                        }
                    resolve(context, key.source)
                }
                is AeroPaletteRequestKey.Remote -> {
                    val resolve: suspend (Bitmap) -> AeroDynamicPalette? =
                        visibleBitmapResolver ?: { image ->
                            AeroArtworkPaletteLoader.resolveVisibleBitmap(image)
                        }
                    resolve(key.bitmap) ?: AeroDefaultDynamicPalette
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AeroDefaultDynamicPalette
        }
        // Token, owner and current request are all validated at publish time.
        if (gate.isCurrent(request.token, request.key.owner)) {
            resolvedBase = AeroPaletteResolution(request.token, request.key, result)
        }
    }

    val activeResolution = resolvedBase?.takeIf {
        it.token == activeRequest?.token && it.key == activeRequest?.key
    }
    val powerSaveResolution = resolvedBase?.takeIf {
        it.owner == owner && it.key == sourceKey
    }
    val basePalette = when {
        !policy.drawPalette -> AeroDefaultDynamicPalette
        policy.reason == AeroDynamicMeshReason.LOW_RAM -> AeroDefaultDynamicPalette
        policy.allowPaletteLoad -> activeResolution?.palette ?: AeroDefaultDynamicPalette
        policy.reason == AeroDynamicMeshReason.POWER_SAVE ->
            powerSaveResolution?.palette ?: AeroDefaultDynamicPalette
        else -> AeroDefaultDynamicPalette
    }

    AeroDynamicMeshSurface(
        basePalette = basePalette,
        intensity = prefs.nowPlayingBackgroundIntensity,
        speed = prefs.nowPlayingBackgroundSpeed,
        policy = policy,
        highContrast = prefs.highContrast,
        modifier = modifier,
        testTag = "aero_dynamic_mesh_background",
        onFramePhase = onFramePhase,
        onPaletteResolved = onPaletteResolved,
    )
}
