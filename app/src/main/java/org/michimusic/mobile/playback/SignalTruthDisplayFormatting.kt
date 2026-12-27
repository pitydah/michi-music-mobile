package org.michimusic.mobile.playback

/**
 * Pure display-layer unit & frequency normalization for Signal Truth (MW-T13 R1.4 / R13-04).
 *
 * Applied at the Compose rendering boundary so backend/contract strings tested as ASCII
 * (e.g. `SignalSourcePresentation.describe(...)` emitting `"kb/s"`) remain intact while
 * visible UI labels never break mid-unit (`320 kb/` + `s`) or expose raw `8000 Hz` values.
 */
internal fun formatSignalRateNumber(hz: Int): String = when {
    hz <= 0 -> "0"
    hz < 1000 -> hz.toString()
    hz % 1000 == 0 -> (hz / 1000).toString()
    hz % 100 == 0 -> "${hz / 1000},${(hz % 1000) / 100}"
    else -> {
        val whole = hz / 1000
        val frac = (hz % 1000).toString().padStart(3, '0').trimEnd('0')
        "$whole,$frac"
    }
}

internal fun formatSignalRateKhz(hz: Int): String = when {
    hz <= 0 -> "0 Hz"
    hz < 1000 -> "$hz Hz"
    else -> "${formatSignalRateNumber(hz)} kHz"
}

internal fun formatSignalRateRange(fromHz: Int, toHz: Int): String =
    if (fromHz >= 1000 && toHz >= 1000) {
        "${formatSignalRateNumber(fromHz)} → ${formatSignalRateKhz(toHz)}"
    } else {
        "${formatSignalRateKhz(fromHz)} → ${formatSignalRateKhz(toHz)}"
    }

private val NUMERIC_UNIT_REGEX = Regex("""(\d|∞)\s+(kb/s|kHz|Hz|dBTP|dBFS|LUFS|LU|bits|bit|dB|ms|frames|URBs|URB|ch|bytes|%)\b""")
private val RAW_HZ_REGEX = Regex("""\b(\d{4,6})\s*Hz\b""")
private val RAW_HZ_RANGE_REGEX = Regex("""\b(\d{4,6})\s*→\s*(\d{4,6})\s*Hz\b""")

/**
 * Normalizes any raw multi-kHz `Hz` tokens and locks numeric values to their units with
 * non-breaking spaces (`\u00A0`) and word joiners (`kb/\u2060s`) so Compose never wraps
 * an orphan `s` or splits `44,1` from `kHz` on narrow or high-fontScale viewports.
 */
internal fun formatSignalDisplayUnits(text: String): String {
    if (text.isEmpty()) return text
    val withNormalizedRanges = RAW_HZ_RANGE_REGEX.replace(text) { m ->
        val from = m.groupValues[1].toIntOrNull()
        val to = m.groupValues[2].toIntOrNull()
        if (from != null && to != null) formatSignalRateRange(from, to) else m.value
    }
    val withNormalizedRates = RAW_HZ_REGEX.replace(withNormalizedRanges) { m ->
        val hz = m.groupValues[1].toIntOrNull()
        if (hz != null) formatSignalRateKhz(hz) else m.value
    }
    return NUMERIC_UNIT_REGEX.replace(withNormalizedRates) { m ->
        val unit = if (m.groupValues[2] == "kb/s") "kb/\u2060s" else m.groupValues[2]
        "${m.groupValues[1]}\u00A0$unit"
    }.replace("kb/s", "kb/\u2060s")
}

private val RTL_SPEC_RUN_REGEX = Regex("""[+\-−]?\d(?:[\d.,\u00A0\u2060 →]*\s*(?:kb/\u2060s|kHz|Hz|dBTP|dBFS|LUFS|LU|bits|bit|dB|ms|canales|ch|frames|URBs|URB|bytes|%))?(?:\s*·\s*[+\-−]?\d[\d.,\u00A0\u2060 →]*\s*(?:kb/\u2060s|kHz|Hz|dBTP|dBFS|LUFS|LU|bits|bit|dB|ms|canales|ch|frames|URBs|URB|bytes|%)?)+""")

/**
 * R4.2 (ST-UI-LOW-02): Same unit normalization as [formatSignalDisplayUnits], plus Unicode
 * Left-to-Right Isolate (`\u2066...\u2069`) on compound numeric specs when rendering under RTL
 * so BiDi reordering never flips e.g. `"48 kHz · 2 canales · 24 bits"`.
 */
internal fun formatSignalDisplayUnitsForDirection(text: String, isRtl: Boolean): String {
    val normalized = formatSignalDisplayUnits(text)
    if (!isRtl || normalized.isEmpty()) return normalized
    return RTL_SPEC_RUN_REGEX.replace(normalized) { m -> "\u2066${m.value}\u2069" }
}
