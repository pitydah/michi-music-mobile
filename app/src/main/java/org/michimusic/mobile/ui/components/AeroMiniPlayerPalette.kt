package org.michimusic.mobile.ui.components

import androidx.compose.ui.graphics.Color
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.motion.AeroDynamicPaletteSample
import org.michimusic.mobile.ui.motion.aeroTrackArtworkCoverModel
import org.michimusic.mobile.ui.motion.aeroTrackArtworkFallbackUri
import org.michimusic.mobile.ui.motion.aeroTrackArtworkLocalFallback
import org.michimusic.mobile.ui.theme.aeroContrastRatio
import kotlin.math.max
import kotlin.math.min

internal val MpxTitleInk = Color(0xFFF5F2F6)
internal val MpxSecondaryInk = Color(0xFFC9C2CD)
internal val MpxNeutralRailInk = Color(0xFFB4B5C0)
internal val MpxNeutralPulseStart = Color(0xFFA9A6B1)
internal val MpxNeutralPulseEnd = Color(0xFFE0DDE5)
internal val MpxNeutralMarker = Color(0xFFF5F2F6)

internal enum class MpxPaletteStatus { ABSENT, UNUSABLE, VALID_ACHROMATIC, VALID_CHROMATIC }

internal data class MpxColorEvidence(
    val status: MpxPaletteStatus = MpxPaletteStatus.ABSENT,
    val upper: Color? = null,
) {
    override fun toString(): String = "MpxColorEvidence($status)"
    companion object {
        val Neutral = MpxColorEvidence(MpxPaletteStatus.ABSENT)
    }
}

internal fun mpxEvidenceFromUpper(upper: Color?): MpxColorEvidence {
    if (upper == null) return MpxColorEvidence(MpxPaletteStatus.UNUSABLE)
    val bright = max(upper.red, max(upper.green, upper.blue))
    val dark = min(upper.red, min(upper.green, upper.blue))
    val status = if (bright - dark < 0.035f) MpxPaletteStatus.VALID_ACHROMATIC else MpxPaletteStatus.VALID_CHROMATIC
    return MpxColorEvidence(status, upper)
}

internal fun mpxEvidenceFromSample(sample: AeroDynamicPaletteSample?): MpxColorEvidence =
    if (sample == null || sample.opaqueCount <= 0) MpxColorEvidence(MpxPaletteStatus.UNUSABLE)
    else mpxEvidenceFromUpper(sample.palette.upper)

internal fun mpxMixSrgb(a: Color, b: Color, t: Float): Color {
    val f = if (t.isFinite()) t.coerceIn(0f, 1f) else 0f
    return Color(
        red = a.red + (b.red - a.red) * f,
        green = a.green + (b.green - a.green) * f,
        blue = a.blue + (b.blue - a.blue) * f,
        alpha = 1f,
    )
}

internal fun mpxMixSrgb(a: Color, b: Color, t: Double): Color = mpxMixSrgb(a, b, t.toFloat())

internal data class MpxDerivedColors(
    val accent: Color?,
    val ambientStart: Color?,
    val ambientEnd: Color?,
    val pulseStart: Color,
    val pulseEnd: Color,
    val marker: Color,
    val allowAmbient: Boolean,
)

internal fun mpxDeriveColors(evidence: MpxColorEvidence): MpxDerivedColors {
    val upper = evidence.upper
    val chromatic = evidence.status == MpxPaletteStatus.VALID_CHROMATIC ||
        evidence.status == MpxPaletteStatus.VALID_ACHROMATIC
    val accent = if (chromatic && upper != null) mpxMixSrgb(upper, Color.White, 0.48f) else null
    if (evidence.status == MpxPaletteStatus.VALID_CHROMATIC && accent != null) {
        return MpxDerivedColors(
            accent = accent,
            ambientStart = Color(accent.red, accent.green, accent.blue, 0.12f),
            ambientEnd = Color(accent.red, accent.green, accent.blue, 0.04f),
            pulseStart = mpxMixSrgb(accent, Color.White, 0.12f),
            pulseEnd = mpxMixSrgb(accent, Color.White, 0.38f),
            marker = mpxMixSrgb(mpxMixSrgb(accent, Color.White, 0.38f), Color.White, 0.20f),
            allowAmbient = true,
        )
    }
    if (evidence.status == MpxPaletteStatus.VALID_ACHROMATIC && accent != null) {
        return MpxDerivedColors(
            accent = accent,
            ambientStart = Color(accent.red, accent.green, accent.blue, 0.12f),
            ambientEnd = Color(accent.red, accent.green, accent.blue, 0.04f),
            pulseStart = MpxNeutralPulseStart,
            pulseEnd = MpxNeutralPulseEnd,
            marker = MpxNeutralMarker,
            allowAmbient = true,
        )
    }
    return MpxDerivedColors(
        accent = null,
        ambientStart = null,
        ambientEnd = null,
        pulseStart = MpxNeutralPulseStart,
        pulseEnd = MpxNeutralPulseEnd,
        marker = MpxNeutralMarker,
        allowAmbient = false,
    )
}

internal data class MpxResolvedPalette(
    val status: MpxPaletteStatus,
    val highContrast: Boolean,
    val tintEnabled: Boolean,
    val ambientStart: Color?,
    val ambientEnd: Color?,
    val pulseStart: Color,
    val pulseEnd: Color,
    val marker: Color,
    val rail: Color,
    val unknownRail: Color,
    val titleInk: Color,
    val artistInk: Color,
    val iconInk: Color,
    val worstLightBackground: Color,
    val worstDarkBackground: Color,
    val fallbackSolid: Boolean = false,
) {
    override fun toString(): String = "MpxResolvedPalette(status=$status,tint=$tintEnabled)$status"
}

private fun mpxContrast(fg: Color, bg: Color): Double = aeroContrastRatio(fg, bg, canvas = Color.Black)

private fun mpxWorstContrast(fg: Color, palette: MpxResolvedPalette): Double =
    min(mpxContrast(fg, palette.worstLightBackground), mpxContrast(fg, palette.worstDarkBackground))

private fun mpxWorstContrast(fg: Color, light: Color, dark: Color): Double =
    min(mpxContrast(fg, light), mpxContrast(fg, dark))

private fun mpxEnvelopeBounds(
    fill: Color,
    topLightAlpha: Float,
    grainAlpha: Float,
    accent: Color?,
    tintRange: FloatRange?,
    shadowMax: Float = 0.028f,
): Pair<Color, Color> {
    val top = if (topLightAlpha.isFinite()) topLightAlpha.coerceIn(0f, 1f) else 0f
    val grain = if (grainAlpha.isFinite()) grainAlpha.coerceIn(0f, 1f) else 0f
    val candidates = ArrayList<Color>(40)
    val shadows = if (shadowMax > 0f) listOf(0f, shadowMax) else listOf(0f)
    val alphas = if (tintRange != null) listOf(tintRange.start, tintRange.endInclusive) else listOf(0f)
    for (shadow in shadows) {
        for (light in listOf(0f, top)) {
            for (whiteGrain in listOf(0f, grain)) {
                for (blackGrain in listOf(0f, grain)) {
                    var bg = fill
                    if (shadow > 0f) bg = mpxMixSrgb(bg, Color.Black, shadow)
                    if (light > 0f) bg = mpxMixSrgb(bg, Color.White, light)
                    if (whiteGrain > 0f) bg = mpxMixSrgb(bg, Color.White, whiteGrain)
                    if (blackGrain > 0f) bg = mpxMixSrgb(bg, Color.Black, blackGrain)
                    if (accent != null && tintRange != null) {
                        for (alpha in alphas) candidates += mpxMixSrgb(bg, accent, alpha)
                    } else {
                        candidates += bg
                    }
                }
            }
        }
    }
    var lightest = candidates.first()
    var darkest = candidates.first()
    var lightestWhiteContrast = mpxContrast(Color.White, lightest)
    var darkestWhiteContrast = lightestWhiteContrast
    for (candidate in candidates) {
        val whiteContrast = mpxContrast(Color.White, candidate)
        if (whiteContrast < lightestWhiteContrast) {
            lightestWhiteContrast = whiteContrast
            lightest = candidate
        }
        if (whiteContrast > darkestWhiteContrast) {
            darkestWhiteContrast = whiteContrast
            darkest = candidate
        }
    }
    return lightest to darkest
}

private data class FloatRange(val start: Float, val endInclusive: Float)

private fun mpxLighten(color: Color, step: Int): Color =
    if (step <= 0) color else mpxMixSrgb(color, Color.White, (step * 0.05f).coerceAtMost(1f))

private fun mpxSafeInk(
    preferred: Color,
    minimumContrast: Double,
    light: Color,
    dark: Color,
    fallback: Color,
): Color {
    if (mpxWorstContrast(preferred, light, dark) >= minimumContrast) return preferred
    if (mpxWorstContrast(Color.White, light, dark) >= minimumContrast) return Color.White
    if (mpxWorstContrast(Color.Black, light, dark) >= minimumContrast) return Color.Black
    return if (mpxWorstContrast(fallback, light, dark) >= mpxWorstContrast(Color.White, light, dark)) fallback else Color.White
}

private fun mpxUnknownRail(fill: Color, secondaryInk: Color, highContrast: Boolean): Color {
    val factor = if (highContrast) 0.55f else 0.30f
    return mpxMixSrgb(fill, secondaryInk, factor)
}

internal fun mpxResolvePalette(
    evidence: MpxColorEvidence,
    fill: Color,
    topLightAlpha: Float = 0.048f,
    grainAlpha: Float = 0.012f,
    highContrast: Boolean = false,
    secondaryInk: Color = MpxSecondaryInk,
    titleInkPreferred: Color = MpxTitleInk,
    artistInkPreferred: Color = MpxSecondaryInk,
    iconInkPreferred: Color = MpxTitleInk,
): MpxResolvedPalette {
    val derived = mpxDeriveColors(evidence)
    if (highContrast) {
        val rail = mpxMixSrgb(fill, secondaryInk, 0.55f)
        val ink = mpxSafeInk(titleInkPreferred, 4.5, fill, fill, Color.White)
        val icon = mpxSafeInk(iconInkPreferred, 3.0, fill, fill, Color.White)
        val artist = mpxSafeInk(artistInkPreferred, 4.5, fill, fill, ink)
        return MpxResolvedPalette(
            status = evidence.status,
            highContrast = true,
            tintEnabled = false,
            ambientStart = null,
            ambientEnd = null,
            pulseStart = Color.White,
            pulseEnd = Color.White,
            marker = Color.White,
            rail = rail,
            unknownRail = rail,
            titleInk = ink,
            artistInk = artist,
            iconInk = icon,
            worstLightBackground = fill,
            worstDarkBackground = fill,
        )
    }

    fun attempt(tintAllowed: Boolean): MpxResolvedPalette? {
        val accent = if (tintAllowed) derived.accent else null
        val tintRange = if (tintAllowed && accent != null) FloatRange(0.04f, 0.12f) else null
        val (light, dark) = mpxEnvelopeBounds(fill, topLightAlpha, grainAlpha, accent, tintRange)
        val bandBackground = if (tintAllowed && accent != null) mpxMixSrgb(fill, accent, 0.04f) else fill
        val railAlphas = listOf(0.18f, 0.15f, 0.12f, 0.09f, 0.06f, 0f)
        val baseStart = derived.pulseStart
        val baseEnd = derived.pulseEnd
        val baseMarker = derived.marker
        for (railAlpha in railAlphas) {
            val rail = mpxMixSrgb(bandBackground, secondaryInk, railAlpha)
            for (step in 0..20) {
                val start = mpxLighten(baseStart, step)
                val end = mpxLighten(baseEnd, step)
                val marker = mpxLighten(baseMarker, step)
                var ok = true
                for (t in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
                    val sample = mpxMixSrgb(start, end, t)
                    if (mpxWorstContrast(sample, light, dark) < 3.0 || mpxContrast(sample, rail) < 3.0) {
                        ok = false
                        break
                    }
                }
                if (ok && (mpxWorstContrast(marker, light, dark) < 3.0 || mpxContrast(marker, rail) < 3.0)) ok = false
                if (!ok) continue
                val title = mpxSafeInk(titleInkPreferred, 4.5, light, dark, Color.White)
                val artist = mpxSafeInk(artistInkPreferred, 4.5, light, dark, title)
                val icon = mpxSafeInk(iconInkPreferred, 3.0, light, dark, title)
                return MpxResolvedPalette(
                    status = evidence.status,
                    highContrast = false,
                    tintEnabled = tintAllowed && accent != null,
                    ambientStart = if (tintAllowed && accent != null) derived.ambientStart else null,
                    ambientEnd = if (tintAllowed && accent != null) derived.ambientEnd else null,
                    pulseStart = start,
                    pulseEnd = end,
                    marker = marker,
                    rail = rail,
                    unknownRail = mpxUnknownRail(fill, secondaryInk, highContrast = false),
                    titleInk = title,
                    artistInk = artist,
                    iconInk = icon,
                    worstLightBackground = light,
                    worstDarkBackground = dark,
                    fallbackSolid = false,
                )
            }
        }
        return null
    }

    val tinted = if (derived.allowAmbient) attempt(tintAllowed = true) else null
    if (tinted != null) return tinted
    val plain = attempt(tintAllowed = false)
    if (plain != null) return plain

    // Last-resort solid accessible token on the canonical material envelope.
    val (light, dark) = mpxEnvelopeBounds(fill, topLightAlpha, grainAlpha, null, null)
    val solid = if (mpxWorstContrast(Color.White, light, dark) >= mpxWorstContrast(Color.Black, light, dark)) {
        Color.White
    } else Color.Black
    val rail = mpxMixSrgb(fill, secondaryInk, 0.18f)
    return MpxResolvedPalette(
        status = evidence.status,
        highContrast = false,
        tintEnabled = false,
        ambientStart = null,
        ambientEnd = null,
        pulseStart = solid,
        pulseEnd = solid,
        marker = solid,
        rail = rail,
        unknownRail = mpxUnknownRail(fill, secondaryInk, highContrast = false),
        titleInk = mpxSafeInk(titleInkPreferred, 4.5, light, dark, Color.White),
        artistInk = mpxSafeInk(artistInkPreferred, 4.5, light, dark, Color.White),
        iconInk = mpxSafeInk(iconInkPreferred, 3.0, light, dark, Color.White),
        worstLightBackground = light,
        worstDarkBackground = dark,
        fallbackSolid = true,
    )
}

internal enum class MpxDestinationRole { LOCAL_PHONE, RECEIVER, SERVER, DESKTOP, ROOM, UNKNOWN }

internal data class MpxDestinationSpec(
    val role: MpxDestinationRole,
    val accent: Color,
)

internal fun mpxDestinationSpec(endpoint: PlaybackEndpoint, isStreamReceiver: Boolean): MpxDestinationSpec {
    if (endpoint.isLocal || endpoint.type == EndpointType.LOCAL_PHONE) {
        return MpxDestinationSpec(MpxDestinationRole.LOCAL_PHONE, Color(0xFFDDA0BE))
    }
    if (isStreamReceiver || endpoint.type == EndpointType.STREAM_RECEIVER) {
        return MpxDestinationSpec(MpxDestinationRole.RECEIVER, Color(0xFF7895E0))
    }
    return when (endpoint.type) {
        EndpointType.DESKTOP_PLAYER -> MpxDestinationSpec(MpxDestinationRole.DESKTOP, MpxNeutralRailInk)
        EndpointType.SERVER -> MpxDestinationSpec(MpxDestinationRole.SERVER, MpxSecondaryInk)
        EndpointType.ROOM -> MpxDestinationSpec(MpxDestinationRole.ROOM, MpxNeutralRailInk)
        EndpointType.UNKNOWN -> MpxDestinationSpec(MpxDestinationRole.UNKNOWN, MpxNeutralRailInk)
        EndpointType.LOCAL_PHONE -> MpxDestinationSpec(MpxDestinationRole.LOCAL_PHONE, Color(0xFFDDA0BE))
        EndpointType.STREAM_RECEIVER -> MpxDestinationSpec(MpxDestinationRole.RECEIVER, Color(0xFF7895E0))
    }
}

internal fun mpxDestinationLabelInk(spec: MpxDestinationSpec, palette: MpxResolvedPalette): Color {
    if (palette.highContrast) return palette.titleInk
    return if (mpxWorstContrast(spec.accent, palette.worstLightBackground, palette.worstDarkBackground) >= 4.5) {
        spec.accent
    } else palette.artistInk
}

internal fun mpxDestinationIconInk(spec: MpxDestinationSpec, palette: MpxResolvedPalette): Color {
    if (palette.highContrast) return palette.iconInk
    return if (mpxWorstContrast(spec.accent, palette.worstLightBackground, palette.worstDarkBackground) >= 3.0) {
        spec.accent
    } else palette.iconInk
}

enum class MpxArtworkBranch { PRINCIPAL, EMBEDDED }

/** Normalizes the effective Coil model exactly as AlbumArtView loads it. */
internal fun mpxNormalizedArtworkModel(imageModel: Any?): Any? {
    val raw = imageModel?.toString()?.trim().orEmpty()
    return when {
        raw.isBlank() -> null
        raw.toLongOrNull()?.let { it > 0 } == true ->
            "content://media/external/audio/albumart/$raw"
        else -> imageModel
    }
}

data class MpxArtworkResourceKey(
    val namespace: String,
    val sourceId: String,
    val branch: MpxArtworkBranch,
    val model: String,
    /** Accredited immutable version of this exact resource, or null when absent. */
    val revision: String?,
) {
    val versioned: Boolean get() = !revision.isNullOrBlank()
    val cacheKey: String
        get() = listOf(namespace, sourceId, branch.name, model, revision.orEmpty()).joinToString("\u0000")
    override fun toString(): String = "MpxArtworkResourceKey(redacted)"
}

internal data class MpxArtworkKeys(
    val songId: String,
    val occurrenceId: String?,
    val principal: MpxArtworkResourceKey?,
    val embedded: MpxArtworkResourceKey?,
) {
    /** Logical artwork identity only; display metadata and playback occurrence never enter it. */
    val artworkIdentity: String
        get() = listOf(principal?.cacheKey.orEmpty(), embedded?.cacheKey.orEmpty())
            .joinToString("\u0001")
    override fun toString(): String = "MpxArtworkKeys(redacted)"
}

/**
 * Separate song occurrence from artwork resources.
 *
 * A principal cover (MediaStore id, local URI or remote URL) has no accredited
 * independent content version in the current Track owner: its id/URL/audio hash
 * must never become a permanent colour-cache hit. Embedded artwork lives inside
 * the local/synced audio file whose canonical contentHash is the only available
 * version evidence, so only that branch may be versioned by it.
 */
internal fun mpxArtworkKeys(track: Track?, occurrenceId: String? = null): MpxArtworkKeys? {
    if (track == null) return null
    val namespace = track.source.name
    val sourceId = track.sourceId
    val principalModel = aeroTrackArtworkCoverModel(track.source, track.coverId, track.sourceId)
        ?.let { mpxNormalizedArtworkModel(it)?.toString() }
        ?.takeIf { it.isNotBlank() }
    val embeddedModel = aeroTrackArtworkFallbackUri(track.source, track.filepath)
        ?.takeIf { it.isNotBlank() }
    val embeddedRevision = track.contentHash.trim().takeIf { hash ->
        hash.isNotEmpty() && embeddedModel != null &&
            (track.source == TrackSource.LOCAL || track.source == TrackSource.SYNCED)
    }?.let { "content:$it" }
    val principal = principalModel?.let {
        MpxArtworkResourceKey(namespace, sourceId, MpxArtworkBranch.PRINCIPAL, it, revision = null)
    }
    val embedded = embeddedModel?.let {
        MpxArtworkResourceKey(namespace, sourceId, MpxArtworkBranch.EMBEDDED, it, embeddedRevision)
    }
    return MpxArtworkKeys(
        songId = track.id,
        occurrenceId = occurrenceId,
        principal = principal,
        embedded = embedded,
    )
}

/** Bounded 32-entry LRU of colour evidence only; never bitmaps or URIs in logs. */
internal class MpxPaletteCache(private val maxEntries: Int = 32) {
    private val entries = object : LinkedHashMap<String, MpxColorEvidence>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MpxColorEvidence>?): Boolean =
            size > maxEntries
    }

    @Synchronized fun get(key: MpxArtworkResourceKey): MpxColorEvidence? {
        if (!key.versioned) return null
        return entries[key.cacheKey]
    }

    @Synchronized fun put(key: MpxArtworkResourceKey, evidence: MpxColorEvidence) {
        if (!key.versioned || evidence.status != MpxPaletteStatus.VALID_CHROMATIC &&
            evidence.status != MpxPaletteStatus.VALID_ACHROMATIC) return
        entries[key.cacheKey] = evidence
    }

    @Synchronized fun remove(key: MpxArtworkResourceKey) {
        if (key.versioned) entries.remove(key.cacheKey)
    }

    @Synchronized fun clear() = entries.clear()

    @Synchronized fun size(): Int = entries.size
}


/** Serialises bitmap copies across chrome instances without blocking Main. */
internal object MpxPaletteWorkGate {
    val mutex = kotlinx.coroutines.sync.Mutex()
}
