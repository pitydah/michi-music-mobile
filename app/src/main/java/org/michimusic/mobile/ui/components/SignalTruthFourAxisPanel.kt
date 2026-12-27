package org.michimusic.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.playback.SignalTruthFourAxisSummary
import org.michimusic.mobile.playback.formatSignalDisplayUnits
import org.michimusic.mobile.playback.formatSignalDisplayUnitsForDirection
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian

/** Unified Aero Hi-Fi card used across all Detalles técnicos sections (§17.7 + HTML). */
@Composable
internal fun SignalTruthSpecCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val highContrast = LocalVisualPreferences.current.highContrast
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        border = BorderStroke(
            1.dp,
            if (highContrast) PureWhite.copy(alpha = 0.65f) else Color(0x288499A9),
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (highContrast) {
                        Brush.verticalGradient(listOf(SurfaceObsidian, SurfaceObsidian))
                    } else {
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to Color(0x3624323F),
                                1f to Color(0x2C18232D),
                            ),
                        )
                    },
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    color = if (highContrast) PureWhite else Color(0xFFF1F5F9),
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.15).sp,
                    modifier = Modifier.padding(bottom = 2.dp).semantics { heading() },
                )
                content()
            }
        }
    }
}

/**
 * Responsive label-value pair matching R1.5 §17.7 + R1.4 Hi-Fi spec-sheet finish:
 * 2-column grid (36% / 64%) only when width >= 264dp and fontScale < 1.30;
 * stacks label over value otherwise so units never wrap/clip on narrow viewports.
 */
@Composable
internal fun SignalTruthSpecPair(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    contentDescriptionOverride: String? = null,
) {
    val highContrast = LocalVisualPreferences.current.highContrast
    val fontScale = LocalDensity.current.fontScale
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val displayValue = formatSignalDisplayUnitsForDirection(value, isRtl)
    val labelColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFFA8BACB)
    val valueColor = if (highContrast) PureWhite else Color(0xFFEEF4FA)
    val valueStyle = LocalTextStyle.current.merge(TextStyle(fontFeatureSettings = "tnum"))
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = contentDescriptionOverride ?: "$label: $value"
            },
    ) {
        val twoColumn = maxWidth >= 264.dp && fontScale < 1.30f
        if (twoColumn) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = label,
                    color = labelColor,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.weight(0.36f),
                )
                Text(
                    text = displayValue,
                    color = valueColor,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    style = valueStyle,
                    modifier = Modifier.weight(0.64f),
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = label,
                    color = labelColor,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Normal,
                )
                Text(
                    text = displayValue,
                    color = valueColor,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    style = valueStyle,
                )
            }
        }
    }
}

/** Compact Hi-Fi summary card at the top of Detalles técnicos; matches R1.5 HTML/PNG. */
@Composable
internal fun SignalTruthFourAxisPanel(summary: SignalTruthFourAxisSummary) {
    val highContrast = LocalVisualPreferences.current.highContrast
    val noteColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFFAAB8C7)
    val dividerColor = if (highContrast) PureWhite.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f)
    SignalTruthSpecCard(
        title = "Resumen de la señal",
        modifier = Modifier.testTag("signal_truth_four_axes"),
    ) {
        summary.axes.forEachIndexed { index, axis ->
            if (index > 0) {
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(dividerColor))
            }
            SignalTruthSpecPair(
                label = axis.title,
                value = axis.value,
                contentDescriptionOverride = "${axis.title}. ${axis.value}. ${axis.caveat}",
            )
        }
        Box(modifier = Modifier.fillMaxWidth().padding(top = 2.dp).height(1.dp).background(dividerColor))
        Text(
            text = "Formato físico no medido.",
            color = noteColor,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun SignalTruthMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    contentDescriptionOverride: String? = null,
) {
    val highContrast = LocalVisualPreferences.current.highContrast
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val labelColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFF9FB2C5)
    val valueColor = when {
        highContrast -> PureWhite
        accent != null -> accent
        else -> Color(0xFFF1F5F9)
    }
    val valueStyle = LocalTextStyle.current.merge(TextStyle(fontFeatureSettings = "tnum"))
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highContrast) SurfaceObsidian else Color(0x281B2732),
        border = BorderStroke(
            1.dp,
            if (highContrast) PureWhite.copy(alpha = 0.55f) else Color(0x228499A9),
        ),
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = contentDescriptionOverride ?: "$label: $value"
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                color = labelColor,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = formatSignalDisplayUnitsForDirection(value, isRtl),
                color = valueColor,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                style = valueStyle,
            )
        }
    }
}

/**
 * R4.1 / R4.2: Two Aero Hi-Fi cards inside Detalles técnicos strictly reflecting
 * live post-DSP metrology (Sample Peak, True Peak, M/S/I LUFS, coverage)
 * and FLAC STREAMINFO MD5 integrity across all 8 states (incl. IDLE) with live progress bar.
 * Never fabricates values.
 */
@Composable
internal fun SignalTruthLevelsAndIntegrityCards(
    observation: org.michimusic.core.models.AudioSignalObservation,
) {
    val highContrast = LocalVisualPreferences.current.highContrast
    val fontScale = LocalDensity.current.fontScale
    val noteColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFFAAB8C7)
    val dividerColor = if (highContrast) PureWhite.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f)
    val accentCyan = if (highContrast) PureWhite else Color(0xFF8BE2F0)
    val esLocale = java.util.Locale.forLanguageTag("es")
    val dsp = observation.dspStatus
    val postActive = dsp.postDspPcmObserved && dsp.postDspFramesProcessed > 0L
    val samplePeakText = when {
        !postActive -> "Sin datos"
        dsp.postDspLevelState == org.michimusic.core.models.SignalLevelState.CERO_MEDIDO ->
            "−∞ dBFS"
        dsp.postDspLevelState == org.michimusic.core.models.SignalLevelState.INVALIDO ->
            "No válida"
        dsp.postDspPeakDbfsDouble?.isFinite() == true ->
            String.format(esLocale, "%.2f dBFS", dsp.postDspPeakDbfsDouble)
        dsp.postDspPeakSinceEpochDbfs?.isFinite() == true ->
            String.format(esLocale, "%.2f dBFS", dsp.postDspPeakSinceEpochDbfs)
        else -> "Sin datos"
    }
    val truePeakText = when {
        !postActive -> "Sin datos"
        dsp.postDspTruePeakMode == "SAMPLE_PEAK_ONLY" ->
            "No medido (>\u00A096\u00A0kHz · solo pico de muestra)"
        dsp.postDspTruePeakLevelState == org.michimusic.core.models.SignalLevelState.CERO_MEDIDO ->
            "−∞ dBTP"
        dsp.postDspTruePeakLevelState == org.michimusic.core.models.SignalLevelState.INVALIDO ->
            "No válida"
        dsp.postDspTruePeakSegmentDbtp?.isFinite() == true -> {
            val modeSuffix = when (dsp.postDspTruePeakMode) {
                "X4_POLYPHASE" -> " (4×)"
                "X2_POLYPHASE" -> " (2×)"
                else -> ""
            }
            String.format(esLocale, "%.2f dBTP%s", dsp.postDspTruePeakSegmentDbtp, modeSuffix)
        }
        dsp.postDspTruePeakWindowDbtp?.isFinite() == true ->
            String.format(esLocale, "%.2f dBTP", dsp.postDspTruePeakWindowDbtp)
        else -> "Sin datos"
    }
    val truePeakDescription = when {
        !postActive -> "True Peak BS 1770: sin datos"
        // ST-AUD07: Always report SAMPLE_PEAK_ONLY before CERO_MEDIDO.
        dsp.postDspTruePeakMode == "SAMPLE_PEAK_ONLY" ->
            "True Peak BS 1770: no medido por encima de 96 kilohercios, solo pico de muestra"
        dsp.postDspTruePeakLevelState == org.michimusic.core.models.SignalLevelState.CERO_MEDIDO ->
            "True Peak BS 1770: silencio, menos infinito decibeles pico real"
        dsp.postDspTruePeakLevelState == org.michimusic.core.models.SignalLevelState.INVALIDO ->
            "True Peak BS 1770: muestra no válida"
        else -> null
    }
    val loudnessFinite = postActive &&
        dsp.postDspLoudnessLevelState == org.michimusic.core.models.SignalLevelState.VALOR_FINITO &&
        (dsp.postDspMomentaryLufs?.isFinite() == true ||
            dsp.postDspShortTermLufs?.isFinite() == true ||
            dsp.postDspIntegratedLufs?.isFinite() == true)
    val loudnessFallbackText = when {
        !postActive -> "Sin datos"
        dsp.postDspLoudnessLevelState == org.michimusic.core.models.SignalLevelState.CERO_MEDIDO ->
            "Silencio medido"
        dsp.postDspLoudnessLevelState == org.michimusic.core.models.SignalLevelState.CALENTANDO ->
            "Calentando ventana (< 400 ms)"
        dsp.postDspLoudnessLevelState == org.michimusic.core.models.SignalLevelState.BAJO_UMBRAL ->
            "Bajo umbral (−70 LUFS)"
        dsp.postDspLoudnessLevelState == org.michimusic.core.models.SignalLevelState.INVALIDO ->
            "Muestra no válida"
        else -> "Sin datos (mapa de canales o ventana no acreditada)"
    }
    val coverageText = when {
        !postActive -> "Sin cobertura"
        dsp.postDspMeasurementCoverage == org.michimusic.core.models.SignalMeasurementCoverage.COMPLETE ->
            "Completa"
        dsp.postDspMeasurementCoverage == org.michimusic.core.models.SignalMeasurementCoverage.PARTIAL ->
            "Parcial (segmento en curso)"
        dsp.postDspMeasurementCoverage == org.michimusic.core.models.SignalMeasurementCoverage.WARMING_UP ->
            "Calentando"
        dsp.postDspMeasurementCoverage == org.michimusic.core.models.SignalMeasurementCoverage.DISCONTINUOUS ->
            "Discontinua"
        else -> "Sin cobertura"
    }
    val nonFiniteText = when {
        !postActive -> "Sin datos"
        dsp.postDspNonFiniteSamples == 0L -> "0"
        dsp.postDspNonFiniteSamples > 0L -> dsp.postDspNonFiniteSamples.toString()
        else -> "Sin datos"
    }
    val samplePeakCd = if (postActive && dsp.postDspLevelState == org.michimusic.core.models.SignalLevelState.CERO_MEDIDO) {
        "Pico post-DSP: silencio, menos infinito decibeles escala completa"
    } else null
    SignalTruthSpecCard(
        title = "Niveles y sonoridad",
        modifier = Modifier.testTag("signal_truth_levels_card"),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val stackTiles = maxWidth < 280.dp || fontScale >= 1.30f
            if (stackTiles) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SignalTruthMetricTile(
                        label = "Pico post-DSP",
                        value = samplePeakText,
                        modifier = Modifier.fillMaxWidth(),
                        contentDescriptionOverride = samplePeakCd,
                    )
                    SignalTruthMetricTile(
                        label = "True Peak (BS.1770)",
                        value = truePeakText,
                        modifier = Modifier.fillMaxWidth(),
                        accent = if (postActive && dsp.postDspTruePeakSegmentDbtp?.isFinite() == true && dsp.postDspTruePeakMode != "SAMPLE_PEAK_ONLY") accentCyan else null,
                        contentDescriptionOverride = truePeakDescription,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SignalTruthMetricTile(
                        label = "Pico post-DSP",
                        value = samplePeakText,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentDescriptionOverride = samplePeakCd,
                    )
                    SignalTruthMetricTile(
                        label = "True Peak (BS.1770)",
                        value = truePeakText,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        accent = if (postActive && dsp.postDspTruePeakSegmentDbtp?.isFinite() == true && dsp.postDspTruePeakMode != "SAMPLE_PEAK_ONLY") accentCyan else null,
                        contentDescriptionOverride = truePeakDescription,
                    )
                }
            }
        }
        if (loudnessFinite) {
            val mText = dsp.postDspMomentaryLufs?.takeIf { it.isFinite() }
                ?.let { String.format(esLocale, "%.1f\u00A0LUFS", it) } ?: "—"
            val sText = dsp.postDspShortTermLufs?.takeIf { it.isFinite() }
                ?.let { String.format(esLocale, "%.1f\u00A0LUFS", it) } ?: "—"
            val iText = dsp.postDspIntegratedLufs?.takeIf { it.isFinite() }
                ?.let { String.format(esLocale, "%.1f\u00A0LUFS", it) } ?: "—"
            Text(
                text = "Sonoridad (BS.1770)",
                color = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFFA8BACB),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 2.dp),
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackLoudness = maxWidth < 280.dp || fontScale >= 1.30f
                if (stackLoudness) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SignalTruthMetricTile(
                            label = "Momentánea (M)",
                            value = mText,
                            modifier = Modifier.fillMaxWidth(),
                            contentDescriptionOverride = "Sonoridad momentánea: $mText".replace("LUFS", "unidades de sonoridad relativas a escala completa"),
                        )
                        SignalTruthMetricTile(
                            label = "Corto plazo (S)",
                            value = sText,
                            modifier = Modifier.fillMaxWidth(),
                            contentDescriptionOverride = "Sonoridad de corto plazo: $sText".replace("LUFS", "unidades de sonoridad relativas a escala completa"),
                        )
                        SignalTruthMetricTile(
                            label = "Integrada (I)",
                            value = iText,
                            modifier = Modifier.fillMaxWidth(),
                            accent = if (dsp.postDspIntegratedLufs?.isFinite() == true) accentCyan else null,
                            contentDescriptionOverride = "Sonoridad integrada: $iText".replace("LUFS", "unidades de sonoridad relativas a escala completa"),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SignalTruthMetricTile(
                            label = "Momentánea",
                            value = mText,
                            modifier = Modifier.weight(1f),
                            contentDescriptionOverride = "Sonoridad momentánea: $mText".replace("LUFS", "unidades de sonoridad relativas a escala completa"),
                        )
                        SignalTruthMetricTile(
                            label = "Corto plazo",
                            value = sText,
                            modifier = Modifier.weight(1f),
                            contentDescriptionOverride = "Sonoridad de corto plazo: $sText".replace("LUFS", "unidades de sonoridad relativas a escala completa"),
                        )
                        SignalTruthMetricTile(
                            label = "Integrada",
                            value = iText,
                            modifier = Modifier.weight(1f),
                            accent = if (dsp.postDspIntegratedLufs?.isFinite() == true) accentCyan else null,
                            contentDescriptionOverride = "Sonoridad integrada: $iText".replace("LUFS", "unidades de sonoridad relativas a escala completa"),
                        )
                    }
                }
            }
        } else {
            SignalTruthSpecPair(
                label = "Sonoridad",
                value = loudnessFallbackText,
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(dividerColor))
        SignalTruthSpecPair(
            label = "Cobertura",
            value = coverageText,
        )
        SignalTruthSpecPair(label = "Muestras inválidas", value = nonFiniteText)
        Text(
            text = "Medido en la ruta PCM local; no representa nivel físico ni sonoridad del DAC.",
            color = noteColor,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
    val isFlacSource = observation.sourceFormat?.codec?.contains("flac", ignoreCase = true) == true
    val md5Label = when (observation.flacMd5Status) {
        org.michimusic.core.models.SignalFlacIntegrityStatus.VERIFYING -> "Verificación en curso"
        org.michimusic.core.models.SignalFlacIntegrityStatus.MATCH ->
            "PCM decodificado coincide con la referencia FLAC"
        org.michimusic.core.models.SignalFlacIntegrityStatus.MISMATCH ->
            "PCM decodificado difiere de la referencia"
        org.michimusic.core.models.SignalFlacIntegrityStatus.NOT_COMPLETE ->
            "Verificación incompleta"
        org.michimusic.core.models.SignalFlacIntegrityStatus.NO_REFERENCE ->
            "Archivo sin referencia MD5"
        org.michimusic.core.models.SignalFlacIntegrityStatus.DECODE_ERROR ->
            "Error de decodificación"
        org.michimusic.core.models.SignalFlacIntegrityStatus.UNSUPPORTED_FORMAT ->
            "Formato no compatible"
        org.michimusic.core.models.SignalFlacIntegrityStatus.IDLE ->
            if (isFlacSource) "Sin verificación activa" else "No aplicable a este formato"
    }
    SignalTruthSpecCard(
        title = "Integridad del archivo",
        modifier = Modifier.testTag("signal_truth_integrity_card"),
    ) {
        SignalTruthSpecPair(
            label = "Verificación MD5 FLAC",
            value = md5Label,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (observation.flacMd5Status == org.michimusic.core.models.SignalFlacIntegrityStatus.VERIFYING) {
            val verified = observation.flacMd5SamplesVerified.coerceAtLeast(0L)
            val expected = observation.flacMd5ExpectedSamples
            val progressTrack = if (highContrast) PureWhite.copy(alpha = 0.25f) else Color(0x33475C6E)
            val progressFill = if (highContrast) PureWhite else Color(0xFF63D5E8)
            if (expected > 0L) {
                val fraction = (verified.toFloat() / expected.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .testTag("signal_truth_flac_md5_progress"),
                    color = progressFill,
                    trackColor = progressTrack,
                )
                val pct = String.format(esLocale, "%.0f\u00A0%%", fraction * 100f)
                Text(
                    text = "$pct · $verified / $expected muestras",
                    color = noteColor,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    style = LocalTextStyle.current.merge(TextStyle(fontFeatureSettings = "tnum")),
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .testTag("signal_truth_flac_md5_progress"),
                    color = progressFill,
                    trackColor = progressTrack,
                )
                Text(
                    text = if (verified > 0L) "$verified muestras verificadas" else "Analizando muestras...",
                    color = noteColor,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    style = LocalTextStyle.current.merge(TextStyle(fontFeatureSettings = "tnum")),
                )
            }
        }
        Text(
            text = "La suma MD5 se confirma únicamente al decodificar desde el inicio hasta el final sin saltos.",
            color = noteColor,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
