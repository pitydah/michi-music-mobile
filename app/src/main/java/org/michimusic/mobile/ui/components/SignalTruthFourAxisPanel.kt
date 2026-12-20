package org.michimusic.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.playback.SignalTruthFourAxisSummary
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
        color = if (highContrast) SurfaceObsidian else Color(0x291C2833),
        border = BorderStroke(
            1.dp,
            if (highContrast) PureWhite.copy(alpha = 0.65f) else Color(0x248196A6),
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                color = if (highContrast) PureWhite else Color(0xFFF1F4F7),
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 3.dp),
            )
            content()
        }
    }
}

/**
 * Responsive label-value pair matching R1.5 §17.7:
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
    val labelColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFF93A6B8)
    val valueColor = if (highContrast) PureWhite else Color(0xFFECF3FA)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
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
                    text = value,
                    color = valueColor,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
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
                    text = value,
                    color = valueColor,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Normal,
                )
            }
        }
    }
}

/** Compact summary card at the top of Detalles técnicos; matches R1.5 HTML/PNG. */
@Composable
internal fun SignalTruthFourAxisPanel(summary: SignalTruthFourAxisSummary) {
    val highContrast = LocalVisualPreferences.current.highContrast
    val noteColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFFAFBDCC)
    SignalTruthSpecCard(
        title = "Resumen de la señal",
        modifier = Modifier.testTag("signal_truth_four_axes"),
    ) {
        summary.axes.forEach { axis ->
            SignalTruthSpecPair(
                label = axis.title,
                value = axis.value,
                contentDescriptionOverride = "${axis.title}. ${axis.value}. ${axis.caveat}",
            )
        }
        Text(
            text = "Formato físico no medido.",
            color = noteColor,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
