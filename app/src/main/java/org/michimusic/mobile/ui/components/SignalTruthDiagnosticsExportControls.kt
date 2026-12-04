package org.michimusic.mobile.ui.components

import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag

/** Only a user gesture creates a report; preview and a second gesture launch Android Sharesheet. */
@Composable
internal fun SignalTruthDiagnosticsExportControls(capture: () -> String?) {
    val context = LocalContext.current
    var report by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    OutlinedButton(onClick = {
        report = capture()
        feedback = if (report == null) "La sesión local cambió; no se creó el informe." else null
    }, modifier = Modifier.testTag("signal_truth_diagnostic_preview")) { Text("Preparar informe diagnóstico") }
    report?.let { snapshot ->
        Text("Instantánea técnica al pulsar Preparar. Sin nombres, rutas, IDs ni direcciones.",
            style = MaterialTheme.typography.bodySmall)
        Text(snapshot, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("signal_truth_diagnostic_report"))
        OutlinedButton(onClick = {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, snapshot)
            }
            feedback = if (runCatching {
                context.startActivity(Intent.createChooser(intent, "Compartir diagnóstico"))
            }.isSuccess) null else "No hay una aplicación disponible para compartir."
        }, modifier = Modifier.testTag("signal_truth_diagnostic_share")) { Text("Compartir instantánea") }
        TextButton(onClick = { report = null; feedback = null }) { Text("Cerrar informe") }
    }
    feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
