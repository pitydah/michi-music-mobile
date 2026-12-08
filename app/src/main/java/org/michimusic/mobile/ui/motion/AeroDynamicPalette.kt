package org.michimusic.mobile.ui.motion

import androidx.compose.ui.graphics.Color
import org.michimusic.mobile.BuildConfig
import org.michimusic.core.models.TrackSource
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.cos

/** Deliberately dark, bounded presentation colors. Never evidence of the audio signal. */
data class AeroDynamicPalette(
    val upper: Color,
    val center: Color,
    val lower: Color,
)

/** A palette input is always a local source, never an assumed remote cover. */
data class AeroLocalPaletteSource(val coverId: String?, val mediaUri: String?)

/**
 * LOCAL may use its MediaStore cover ID or local URI. SYNCED may use ONLY its
 * downloaded local audio URI; its remote album ID must not be reinterpreted as
 * an unrelated local MediaStore album ID. STREAMING never samples local covers.
 */
fun aeroLocalPaletteSource(
    source: TrackSource,
    coverId: String?,
    mediaUri: String?,
    sourceId: String = "",
): AeroLocalPaletteSource? = when (source) {
    TrackSource.LOCAL -> {
        // Share UI9's actual artwork namespace guard, not a second numeric-ID resolver.
        val model = ui9ArtworkModel(source, coverId.orEmpty(), sourceId)
            ?.takeIf { aeroPaletteHasLocalSource(it, null) }
        if (aeroPaletteHasLocalSource(model, mediaUri)) AeroLocalPaletteSource(model, mediaUri) else null
    }
    TrackSource.SYNCED -> if (aeroPaletteHasLocalSource(null, mediaUri))
        AeroLocalPaletteSource(null, mediaUri) else null
    TrackSource.STREAMING -> null
}

/** The visible image pipeline owns the request. This only admits its decoded
 * HTTP(S) result from a named remote namespace, never initiates a request. */
internal fun aeroVisiblePaletteSource(source: TrackSource, sourceId: String, coverId: String): Boolean {
    if (source == TrackSource.LOCAL || sourceId.isBlank()) return false
    val model = ui9ArtworkModel(source, coverId, sourceId) ?: return false
    return model.startsWith("https://", true) || model.startsWith("http://", true)
}

/** Limit a hardware-to-software copy to <= 1 Mi pixels (4 MiB ARGB_8888). */
internal fun aeroPaletteBitmapWithinBudget(width: Int, height: Int): Boolean =
    width > 0 && height > 0 && width.toLong() * height.toLong() <= 1_048_576L

val AeroDefaultDynamicPalette = AeroDynamicPalette(
    upper = Color(0xFF302038),
    center = Color(0xFF27233E),
    lower = Color(0xFF191222),
)

internal fun aeroDynamicMeshEnabled(
    buildEnabled: Boolean = BuildConfig.AERO_DYNAMIC_MESH_ENABLED,
): Boolean = buildEnabled


/** One bounded timebase for the existing Canvas; no extra animation engine. */
internal const val AERO_FLUID_FRAME_NS = 33_000_000L
internal const val AERO_FLUID_TRANSITION_NS = 1_500_000_000L
private const val AERO_FLUID_TAU = 6.2831855f

/** Pause/resume keeps the last position. Clamp long stalls rather than jumping. */
fun aeroDynamicMeshNextPhase(previous: Float, enabled: Boolean, elapsedMillis: Float = 125f): Float {
    val safe = when {
        !previous.isFinite() -> 0f
        previous >= 0f && previous < AERO_FLUID_TAU -> previous
        else -> ((previous % AERO_FLUID_TAU) + AERO_FLUID_TAU) % AERO_FLUID_TAU
    }
    if (!enabled || !elapsedMillis.isFinite()) return safe
    return (safe + elapsedMillis.coerceIn(0f, 100f) * AERO_FLUID_TAU / 24_000f) % AERO_FLUID_TAU
}

/** A single frame clock gates both drift and finite palette transitions. */
internal fun aeroFluidFrameDelta(previousNanos: Long, nowNanos: Long): Long {
    val elapsed = nowNanos - previousNanos
    return if (elapsed >= AERO_FLUID_FRAME_NS) elapsed else 0L
}

/** The existing palette is sRGB. Component interpolation keeps every color
 * inside the same dark channel bounds, including intermediate frames. */
internal fun aeroFluidColorBetween(from: Color, to: Color, fraction: Float): Color {
    val t = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    if (t == 0f) return from
    if (t == 1f) return to
    return Color(from.red + (to.red - from.red) * t,
        from.green + (to.green - from.green) * t,
        from.blue + (to.blue - from.blue) * t,
        from.alpha + (to.alpha - from.alpha) * t)
}

internal fun aeroFluidBlend(from: AeroDynamicPalette, to: AeroDynamicPalette, elapsedNanos: Long): AeroDynamicPalette {
    val t = (elapsedNanos.toDouble() / AERO_FLUID_TRANSITION_NS).coerceIn(0.0, 1.0).toFloat()
    if (t <= 0f || from == to) return from
    if (t >= 1f) return to
    val smooth = t * t * (3f - 2f * t)
    return AeroDynamicPalette(aeroFluidColorBetween(from.upper, to.upper, smooth),
        aeroFluidColorBetween(from.center, to.center, smooth), aeroFluidColorBetween(from.lower, to.lower, smooth))
}

internal data class AeroFluidFrame(val palette: AeroDynamicPalette, val phase: Float = 0f)
internal data class AeroFluidLobe(val x: Float, val y: Float, val radius: Float)

/** Four broad, overlapping regions with independent harmonic paths. Integer
 * harmonics make the wrap seamless; all geometry stays in normalized space. */
internal fun aeroFluidLobe(index: Int, phase: Float): AeroFluidLobe {
    val p = if (phase.isFinite()) phase else 0f
    val angle = p + index * (AERO_FLUID_TAU / 4f)
    val ripple = aeroAmbientSwing(2f * angle + 0.4f, 0.055f)
    return AeroFluidLobe(
        x = 0.5f + 0.34f * sin(angle) + ripple,
        y = 0.38f + 0.22f * cos(angle + index * 0.6f) + 0.06f * sin(2f * p + index),
        radius = 0.67f + 0.10f * cos(angle + 0.7f) + 0.04f * sin(2f * angle),
    )
}

/** Testable bounded second harmonic; retained from the existing mesh. */
internal fun aeroAmbientSwing(phase: Float, amplitude: Float = 0.065f): Float {
    if (!phase.isFinite() || !amplitude.isFinite()) return 0f
    return sin(phase) * amplitude.coerceIn(0f, 0.08f)
}

/** Presentation policy is pure and testable; activity/PowerManager state is observed by the UI. */
fun aeroDynamicMeshShouldMove(
    playing: Boolean,
    foreground: Boolean,
    reducedMotion: Boolean,
    highContrast: Boolean,
    powerSaveMode: Boolean,
    lowRamDevice: Boolean,
): Boolean = playing && foreground && !reducedMotion && !highContrast &&
    !powerSaveMode && !lowRamDevice

private data class SampleBucket(
    var count: Int = 0,
    var redSum: Long = 0,
    var greenSum: Long = 0,
    var blueSum: Long = 0,
) {
    fun add(r: Int, g: Int, b: Int) {
        count++
        redSum += r
        greenSum += g
        blueSum += b
    }

    fun average(): Triple<Int, Int, Int> = Triple(
        (redSum / count).toInt(), (greenSum / count).toInt(), (blueSum / count).toInt(),
    )
}

/**
 * Extract subdued colors from a bounded, already-sampled pixel array.
 * Achromatic artwork keeps a neutral atmosphere; absent/transparent art uses Aero fallback.
 * No androidx.palette, bitmap allocation, network access or global background tinting.
 */
fun aeroDynamicPaletteFromPixels(pixels: IntArray): AeroDynamicPalette {
    if (pixels.isEmpty()) return AeroDefaultDynamicPalette
    val buckets = mutableMapOf<Int, SampleBucket>()
    var opaqueCount = 0
    var brightnessSum = 0L
    var chromaticCount = 0
    for (argb in pixels) {
        if ((argb ushr 24) < 190) continue
        val r = (argb ushr 16) and 255
        val g = (argb ushr 8) and 255
        val b = argb and 255
        val bright = max(r, max(g, b))
        val dark = min(r, min(g, b))
        opaqueCount++
        brightnessSum += (r + g + b) / 3
        if (bright < 37 || bright - dark < 23) continue
        chromaticCount++
        // 4 bits/channel: a small histogram avoids choosing a single noisy pixel.
        val key = (r shr 4 shl 8) or (g shr 4 shl 4) or (b shr 4)
        buckets.getOrPut(key) { SampleBucket() }.add(r, g, b)
    }
    if (opaqueCount == 0) return AeroDefaultDynamicPalette
    if (buckets.isEmpty() || chromaticCount < maxOf(1, (opaqueCount + 49) / 50)) {
        // Ignore isolated colored noise in otherwise neutral cover art.
        val brightness = brightnessSum.toFloat() / opaqueCount
        fun neutral(base: Float, strength: Float): Color {
            val channel = (base + brightness * strength).coerceIn(0f, 78f) / 255f
            return Color(channel, channel, channel)
        }
        return AeroDynamicPalette(neutral(18f, 0.23f), neutral(14f, 0.18f), neutral(9f, 0.10f))
    }

    val ranked = buckets.values.sortedWith(
        compareByDescending<SampleBucket> { it.count }.thenByDescending {
            val (r, g, b) = it.average()
            max(r, max(g, b)) - min(r, min(g, b))
        },
    )
    val first = ranked.first().average()
    val second = ranked.firstOrNull { bucket ->
        val other = bucket.average()
        kotlin.math.abs(first.first - other.first) +
            kotlin.math.abs(first.second - other.second) +
            kotlin.math.abs(first.third - other.third) >= 105
    }?.average() ?: first

    fun shade(source: Triple<Int, Int, Int>, strength: Float): Color {
        // 0...1 bounded RGB, mixed with Obsidian. The darkest and brightest artwork
        // cannot turn the screen into a light theme or overtake white controls.
        return Color(
            red = (14f + source.first * strength).coerceIn(0f, 90f) / 255f,
            green = (11f + source.second * strength).coerceIn(0f, 78f) / 255f,
            blue = (20f + source.third * strength).coerceIn(0f, 95f) / 255f,
        )
    }
    return AeroDynamicPalette(
        upper = shade(first, 0.33f),
        center = shade(second, 0.30f),
        lower = shade(second, 0.17f),
    )
}
