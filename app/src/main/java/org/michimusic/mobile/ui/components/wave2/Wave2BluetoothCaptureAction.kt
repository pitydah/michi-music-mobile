package org.michimusic.mobile.ui.components.wave2

import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.player.wave2.Wave2A2dpCaptureReader
import org.michimusic.player.wave2.Wave2PublicBluetoothProfileEvidence
import java.util.concurrent.atomic.AtomicBoolean

/** Historical capture inspection only, with an explicit SAF selection. Never
 * populate the live negotiation state or request a persistent URI permission. */
@Composable
internal fun Wave2BluetoothCaptureAction(routeId: Int, stillCurrent: () -> Boolean) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(stillCurrent)
    val alive = remember { AtomicBoolean(true) }
    var request by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Wave2A2dpCaptureReader.Result?>(null) }
    DisposableEffect(Unit) { onDispose { alive.set(false); request?.cancel() } }
    fun routeAddress(): String? = runCatching {
        context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.singleOrNull { it.id == routeId && it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }?.address
            ?.takeIf { Wave2PublicBluetoothProfileEvidence.sameAddress(it,it) }
    }.getOrNull()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        busy = false
        if (uri != null && alive.get() && current()) {
            request?.cancel(); result = null; busy = true
            request = scope.launch {
                try {
                    val observed = withContext(Dispatchers.IO) {
                        val job = kotlin.coroutines.coroutineContext[Job]
                        val address = routeAddress() ?: return@withContext Wave2A2dpCaptureReader.Result(Wave2A2dpCaptureReader.Status.NO_MATCH)
                        if (!alive.get() || job?.isActive != true) return@withContext null
                        val parsed = try {
                            context.contentResolver.openInputStream(uri)?.use { stream ->
                                Wave2A2dpCaptureReader.read(stream,address) { alive.get() && job?.isActive == true }
                            }
                        } catch (_: Exception) { null }
                        if (alive.get() && job?.isActive == true && Wave2PublicBluetoothProfileEvidence.sameAddress(address,routeAddress()))
                            parsed ?: Wave2A2dpCaptureReader.Result(Wave2A2dpCaptureReader.Status.INCOMPLETE_OR_UNSUPPORTED)
                        else null
                    }
                    if (alive.get() && current()) result = observed
                } finally { busy = false }
            }
        }
    }
    Text("Diagnóstico histórico A2DP: elige una captura HCI propia sin comprimir (btsnoop_hci.log). " +
        "Puede contener datos privados; se analiza localmente, no se copia ni se sube. No determina el códec actual.",
        color = OnSurfaceVariant, style = MichiTypography.microLabel)
    TextButton(enabled = !busy, onClick = {
        if (current()) { result = null; busy = true; try { picker.launch(arrayOf("*/*")) } catch (_: RuntimeException) { busy = false } }
    }) { Text(if (busy) "Inspeccionando captura…" else "Inspeccionar negociación A2DP histórica") }
    if (current()) result?.let { report ->
        val summary = when (report.status) {
            Wave2A2dpCaptureReader.Status.ACCEPTED -> "Negociaciones aceptadas en la captura para la dirección coincidente (hasta 8)."
            Wave2A2dpCaptureReader.Status.NO_MATCH -> "Sin negociación aceptada atribuible a esta dirección en la captura."
            Wave2A2dpCaptureReader.Status.INCOMPLETE_OR_UNSUPPORTED -> "Captura incompleta, demasiado grande o fuera del formato admitido."
        }
        Text(summary, color = OnSurfaceVariant, style = MichiTypography.microLabel,
            modifier = Modifier.testTag("wave2_a2dp_capture_status"))
        report.negotiations.forEach { n ->
            Text("Registro ${n.record}: ${if(n.reconfigure) "reconfiguración" else "configuración"} aceptada · ${n.codec}" +
                (n.sampleRateHz?.let { " · $it Hz" } ?: " · frecuencia no interpretada"),
                color = OnSurfaceVariant, style = MichiTypography.microLabel)
        }
        TextButton(onClick = { result = null }) { Text("Borrar resultado histórico") }
    }
}
