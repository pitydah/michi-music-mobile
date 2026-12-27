package org.michimusic.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.playback.SignalTruthFourAxisSummary
import org.michimusic.mobile.playback.formatSignalDisplayUnits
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
    val displayValue = formatSignalDisplayUnits(value)
    val labelColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFFA8BACB)
    val valueColor = if (highContrast) PureWhite else Color(0xFFEEF4FA)
    val valueStyle = TextStyle(fontFeatureSettings = "tnum")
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

/**
 * R3.1 ST-P04: Two Aero Hi-Fi cards inside Detalles técnicos strictly reflecting
 * measured post-DSP observations and file-integrity state (never fabricated values).
 */
@Composable
internal fun SignalTruthLevelsAndIntegrityCards(
    observation: org.michimusic.core.models.AudioSignalObservation,
) {
    val highContrast = LocalVisualPreferences.current.highContrast
    val noteColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFFAAB8C7)
    val dsp = observation.dspStatus
    val postActive = dsp.postDspPcmObserved && dsp.postDspFramesProcessed > 0L
    val samplePeakText = when {
        !postActive -> "Sin datos"
        dsp.postDspLevelState == org.michimusic.core.models.SignalLevelState.CERO_MEDIDO ->
            "Silencio · −∞ dBFS"
        dsp.postDspLevelState == org.michimusic.core.models.SignalLevelState.INVALIDO ->
            "Muestra no válida"
        dsp.postDspPeakDbfsDouble?.isFinite() == true ->
            String.format(java.util.Locale.forLanguageTag("es"), "%.2f dBFS", dsp.postDspPeakDbfsDouble)
        dsp.postDspPeakSinceEpochDbfs?.isFinite() == true ->
            String.format(java.util.Locale.forLanguageTag("es"), "%.2f dBFS", dsp.postDspPeakSinceEpochDbfs)
        else -> "Sin datos"
    }
    val nonFiniteText = when {
        !postActive -> "Sin datos"
        dsp.postDspNonFiniteSamples == 0L -> "0"
        dsp.postDspNonFiniteSamples > 0L -> dsp.postDspNonFiniteSamples.toString()
        else -> "Sin datos"
    }
    SignalTruthSpecCard(
        title = "Niveles y sonoridad",
        modifier = Modifier.testTag("signal_truth_levels_card"),
    ) {
        SignalTruthSpecPair(
            label = "Pico post-DSP",
            value = samplePeakText,
            contentDescriptionOverride = if (dsp.postDspLevelState == org.michimusic.core.models.SignalLevelState.CERO_MEDIDO) {
                "Pico post-DSP: silencio, menos infinito decibeles escala completa"
            } else null,
        )
        SignalTruthSpecPair(label = "Muestras inválidas", value = nonFiniteText)
        SignalTruthSpecPair(
            label = "True Peak / LUFS",
            value = "Sin observación activa",
        )
        Text(
            text = "Pico medido en la ruta PCM local; no representa nivel físico ni sonoridad del DAC.",
            color = noteColor,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
    val md5Label = when {
        observation.sourceFormat?.codec?.contains("flac", ignoreCase = true) == true ->
            "Sin verificación activa"
        else -> "No aplicable a este formato"
    }
    SignalTruthSpecCard(
        title = "Integridad del archivo",
        modifier = Modifier.testTag("signal_truth_integrity_card"),
    ) {
        SignalTruthSpecPair(label = "Verificación MD5 FLAC", value = md5Label)
        Text(
            text = "La suma MD5 se confirma únicamente al decodificar desde el inicio hasta el final sin saltos.",
            color = noteColor,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
