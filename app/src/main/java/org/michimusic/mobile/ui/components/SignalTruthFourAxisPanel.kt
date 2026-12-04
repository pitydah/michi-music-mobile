package org.michimusic.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import org.michimusic.mobile.playback.SignalTruthFourAxisSummary
import org.michimusic.mobile.ui.theme.AeroGraphite
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PureWhite

/** Compact, fully scrollable preface; the authoritative stage editors remain below. */
@Composable
internal fun SignalTruthFourAxisPanel(summary: SignalTruthFourAxisSummary) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = AeroGraphite.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, PureWhite.copy(alpha = 0.12f)),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
            .testTag("signal_truth_four_axes"),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Resumen de la señal", color = PureWhite,
                style = MaterialTheme.typography.titleSmall)
            summary.axes.forEach { axis ->
                Row(modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "${axis.title}. ${axis.value}. ${axis.caveat}"
                }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(axis.title, color = OnSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(0.38f))
                    Text(axis.value, color = PureWhite,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(0.62f))
                }
            }
            Text("La última frontera observada no demuestra bit-perfect físico.",
                color = OnSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
    }
}
