package org.michimusic.mobile.ui.motion

import androidx.compose.ui.graphics.Color
import org.michimusic.mobile.BuildConfig
import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed
import kotlin.math.abs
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
internal const val AERO_FLUID_TAU = 6.2831855f

/** Pause/resume keeps the last position. Clamp long stalls rather than jumping. */
fun aeroDynamicMeshNextPhase(
    previous: Float,
    enabled: Boolean,
    elapsedMillis: Float = 125f,
    periodMs: Float = AeroNowPlayingBackgroundSpeed.NORMAL.periodMs.toFloat(),
): Float {
    val safe = when {
        !previous.isFinite() -> 0f
        previous >= 0f && previous < AERO_FLUID_TAU -> previous
        else -> ((previous % AERO_FLUID_TAU) + AERO_FLUID_TAU) % AERO_FLUID_TAU
    }
    if (!enabled || !elapsedMillis.isFinite()) return safe
    val nominal = if (periodMs.isFinite() && periodMs > 0f) periodMs
    else AeroNowPlayingBackgroundSpeed.NORMAL.periodMs.toFloat()
    return (safe + elapsedMillis.coerceIn(0f, 100f) * AERO_FLUID_TAU / nominal) % AERO_FLUID_TAU
}

internal data class AeroNowPlayingVisualProfile(
    val signalFactor: Float,
    val maxRed: Float,
    val maxGreen: Float,
    val maxBlue: Float,
    val lowerScrimAlpha: Float,
    val lobeBaseRadius: Float,
)

/** Single source of the calibrated intensity table. */
internal fun aeroNowPlayingVisualProfile(intensity: AeroNowPlayingBackgroundIntensity):
    AeroNowPlayingVisualProfile = when (intensity) {
    AeroNowPlayingBackgroundIntensity.SUBTLE -> AeroNowPlayingVisualProfile(
        signalFactor = 1.00f, maxRed = 90f, maxGreen = 78f, maxBlue = 95f,
        lowerScrimAlpha = 0.69f, lobeBaseRadius = 0.67f,
    )
    AeroNowPlayingBackgroundIntensity.BALANCED -> AeroNowPlayingVisualProfile(
        signalFactor = 1.35f, maxRed = 112f, maxGreen = 102f, maxBlue = 120f,
        lowerScrimAlpha = 0.48f, lobeBaseRadius = 0.55f,
    )
    AeroNowPlayingBackgroundIntensity.VIVID -> AeroNowPlayingVisualProfile(
        signalFactor = 1.65f, maxRed = 135f, maxGreen = 120f, maxBlue = 145f,
        lowerScrimAlpha = 0.42f, lobeBaseRadius = 0.50f,
    )
}

private const val AERO_COLOR_EPSILON = 0.5f

private fun rgb255(color: Color): Triple<Float, Float, Float> =
    Triple(color.red * 255f, color.green * 255f, color.blue * 255f)

/**
 * Single reproducible sRGB transform from the cached base palette to the selected
 * intensity. It never decodes artwork, never changes cache format, and scales all
 * channels of a chromatic color by one common factor so clipping cannot shift hue.
 */
internal fun aeroNowPlayingBackgroundPalette(
    base: AeroDynamicPalette,
    intensity: AeroNowPlayingBackgroundIntensity,
): AeroDynamicPalette {
    // Sutil preserves the exact cached base channels.
    if (intensity == AeroNowPlayingBackgroundIntensity.SUBTLE) return base
    val profile = aeroNowPlayingVisualProfile(intensity)
    val caps = floatArrayOf(profile.maxRed, profile.maxGreen, profile.maxBlue)
    val colors = listOf(base.upper, base.center, base.lower)
    val achromatic = colors.all { color ->
        val (r, g, b) = rgb255(color)
        abs(r - g) <= AERO_COLOR_EPSILON && abs(g - b) <= AERO_COLOR_EPSILON
    }
    if (achromatic) {
        val limit = min(profile.maxRed, min(profile.maxGreen, profile.maxBlue))
        val bases = floatArrayOf(18f, 14f, 9f)
        return AeroDynamicPalette(
            upper = transformAchromatic(base.upper, bases[0], limit, profile.signalFactor),
            center = transformAchromatic(base.center, bases[1], limit, profile.signalFactor),
            lower = transformAchromatic(base.lower, bases[2], limit, profile.signalFactor),
        )
    }
    val bases = floatArrayOf(14f, 11f, 20f)
    return AeroDynamicPalette(
        upper = transformChromatic(base.upper, bases, caps, profile.signalFactor),
        center = transformChromatic(base.center, bases, caps, profile.signalFactor),
        lower = transformChromatic(base.lower, bases, caps, profile.signalFactor),
    )
}

private fun transformAchromatic(
    color: Color,
    base: Float,
    limit: Float,
    factor: Float,
): Color {
    val (r, g, b) = rgb255(color)
    val gray = (r + g + b) / 3f
    val delta = gray - base
    var effective = factor
    if (delta > 0f) effective = min(effective, (limit - base) / delta)
    val output = (base + effective * delta).coerceIn(0f, limit)
    val channel = output / 255f
    return Color(channel, channel, channel, color.alpha)
}

private fun transformChromatic(
    color: Color,
    bases: FloatArray,
    caps: FloatArray,
    factor: Float,
): Color {
    val (r, g, b) = rgb255(color)
    val source = floatArrayOf(r, g, b)
    var effective = factor
    for (index in 0..2) {
        val delta = source[index] - bases[index]
        if (delta > 0f) effective = min(effective, (caps[index] - bases[index]) / delta)
    }
    val output = FloatArray(3) { index ->
        val delta = source[index] - bases[index]
        (bases[index] + effective * delta).coerceIn(0f, caps[index])
    }
    return Color(output[0] / 255f, output[1] / 255f, output[2] / 255f, color.alpha)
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
internal fun aeroFluidLobe(
    index: Int,
    phase: Float,
    intensity: AeroNowPlayingBackgroundIntensity = AeroNowPlayingBackgroundIntensity.BALANCED,
): AeroFluidLobe {
    val p = if (phase.isFinite()) phase else 0f
    val angle = p + index * (AERO_FLUID_TAU / 4f)
    val ripple = aeroAmbientSwing(2f * angle + 0.4f, 0.055f)
    val baseRadius = aeroNowPlayingVisualProfile(intensity).lobeBaseRadius
    return AeroFluidLobe(
        x = 0.5f + 0.34f * sin(angle) + ripple,
        y = 0.38f + 0.22f * cos(angle + index * 0.6f) + 0.06f * sin(2f * p + index),
        radius = (baseRadius + 0.10f * cos(angle + 0.7f) + 0.04f * sin(2f * angle))
            .coerceIn(0.36f, 0.82f),
    )
}

/** Testable bounded second harmonic; retained from the existing mesh. */
internal fun aeroAmbientSwing(phase: Float, amplitude: Float = 0.065f): Float {
    if (!phase.isFinite() || !amplitude.isFinite()) return 0f
    return sin(phase) * amplitude.coerceIn(0f, 0.08f)
}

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

/** Palette plus the opaque-pixel evidence from the same single sampling pass. */
data class AeroDynamicPaletteSample(
    val palette: AeroDynamicPalette,
    val opaqueCount: Int,
)

/**
 * Extract subdued colors from a bounded, already-sampled pixel array.
 * Achromatic artwork keeps a neutral atmosphere; absent/transparent art uses Aero fallback.
 * No androidx.palette, bitmap allocation, network access or global background tinting.
 */
fun aeroDynamicPaletteFromPixels(pixels: IntArray): AeroDynamicPalette =
    aeroDynamicPaletteSampleFromPixels(pixels).palette

internal fun aeroDynamicPaletteSampleFromPixels(pixels: IntArray): AeroDynamicPaletteSample {
    if (pixels.isEmpty()) return AeroDynamicPaletteSample(AeroDefaultDynamicPalette, 0)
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
    if (opaqueCount == 0) return AeroDynamicPaletteSample(AeroDefaultDynamicPalette, 0)
    if (buckets.isEmpty() || chromaticCount < maxOf(1, (opaqueCount + 49) / 50)) {
        // Ignore isolated colored noise in otherwise neutral cover art.
        val brightness = brightnessSum.toFloat() / opaqueCount
        fun neutral(base: Float, strength: Float): Color {
            val channel = (base + brightness * strength).coerceIn(0f, 78f) / 255f
            return Color(channel, channel, channel)
        }
        return AeroDynamicPaletteSample(
            AeroDynamicPalette(neutral(18f, 0.23f), neutral(14f, 0.18f), neutral(9f, 0.10f)),
            opaqueCount,
        )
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
    return AeroDynamicPaletteSample(
        AeroDynamicPalette(
            upper = shade(first, 0.33f),
            center = shade(second, 0.30f),
            lower = shade(second, 0.17f),
        ),
        opaqueCount,
    )
}
