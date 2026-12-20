package org.michimusic.mobile.ui.components

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiAuroraCyan
import org.michimusic.mobile.ui.theme.PureWhite

/** Only a user gesture creates a report; preview and a second gesture launch Android Sharesheet. */
@Composable
internal fun SignalTruthDiagnosticsExportControls(capture: () -> String?) {
    val context = LocalContext.current
    val highContrast = LocalVisualPreferences.current.highContrast
    val accent = if (highContrast) PureWhite else MichiAuroraCyan
    var report by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = {
                report = capture()
                feedback = if (report == null) "La sesión local cambió; no se creó el informe." else null
            },
            shape = RoundedCornerShape(13.dp),
            border = BorderStroke(1.dp, if (highContrast) PureWhite.copy(alpha = 0.8f) else Color(0x6B79B8C9)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (highContrast) Color.Transparent else Color(0x0E6FB5C3),
                contentColor = accent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("signal_truth_diagnostic_preview"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                SignalTruthReportGlyph(tint = accent, modifier = Modifier.size(18.dp))
                Text(
                    text = "Preparar informe diagnóstico",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
            }
        }
        report?.let { snapshot ->
            SignalTruthSpecCard(title = "Instantánea técnica") {
                Text(
                    "Sin nombres, rutas, IDs ni direcciones.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFAFBDCC),
                )
                Text(
                    snapshot,
                    style = MaterialTheme.typography.bodySmall,
                    color = PureWhite,
                    modifier = Modifier.testTag("signal_truth_diagnostic_report"),
                )
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, snapshot)
                        }
                        feedback = if (runCatching {
                                context.startActivity(Intent.createChooser(intent, "Compartir diagnóstico"))
                            }.isSuccess
                        ) null else "No hay una aplicación disponible para compartir."
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("signal_truth_diagnostic_share"),
                ) { Text("Compartir instantánea") }
                TextButton(
                    onClick = { report = null; feedback = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Cerrar informe") }
            }
        }
        feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFAFBDCC)) }
    }
}
