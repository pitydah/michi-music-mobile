package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.player.UI9LocalDiagnostics

/** Independent of Link diagnostics: never probes a network or exports a report. */
@Composable
internal fun UI9PlaybackDiagnosticsCard() {
    val snapshot by UI9LocalDiagnostics.state.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("ui9_local_diagnostics"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Diagnóstico local de reproducción", style = MichiTypography.sectionTitle)
        Text("Opcional. Hasta 64 eventos anónimos en memoria; se borran al desactivar la captura o cerrar el proceso. Sin red, nombres ni rutas.", color = TextSecondary)
        OutlinedButton(
            onClick = { UI9LocalDiagnostics.setEnabled(!snapshot.enabled); expanded = false },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ui9_diagnostics_toggle"),
        ) { Text(if (snapshot.enabled) "Desactivar y borrar captura" else "Activar captura local") }
        if (snapshot.enabled) {
            Text("Eventos retenidos: ${snapshot.entries.size}/64", color = TextSecondary)
            OutlinedButton(onClick = { UI9LocalDiagnostics.clear(); expanded = false },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ui9_diagnostics_clear")) { Text("Borrar eventos") }
            if (snapshot.entries.isEmpty()) Text("Sin eventos todavía", color = TextSecondary)
            else {
                if (snapshot.entries.size > 8) {
                    OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (expanded) "Mostrar últimos 8" else "Mostrar todos los eventos")
                    }
                }
                val visible = if (expanded) snapshot.entries else snapshot.entries.takeLast(8)
                visible.asReversed().forEach { entry ->
                    Text("${entry.ordinal}. ${entry.event.label}", color = TextSecondary)
                }
            }
        }
    }
}
