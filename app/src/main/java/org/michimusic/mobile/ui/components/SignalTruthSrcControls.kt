package org.michimusic.mobile.ui.components

import androidx.media3.common.C
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.michimusic.core.models.AudioProcessingMode
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.player.HeadphoneProfileState
import org.michimusic.player.HeadphoneProfileStore
import org.michimusic.player.PlayerDependencies

/** A requested software rate is not a DAC or HAL observation. No output rebuild from Compose. */
@Composable
internal fun SignalTruthSrcControls(state: HeadphoneProfileState, mode: AudioProcessingMode,
    enabled: Boolean, choose: (Int) -> Unit) {
    val owner by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val occurrence by PlayerDependencies.playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var expanded by remember { mutableStateOf(false) }
    var evidence by remember(owner, occurrence, mode, state.localDspWriteRevision) { mutableStateOf("") }
    LaunchedEffect(owner, occurrence, mode, state.localDspWriteRevision, lifecycle) {
        if (!owner.isLocal || owner.endpointId != "local_phone" || mode != AudioProcessingMode.DSP || state.srcTargetHz == 0) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    val current = PlayerDependencies.headphoneProfileStore?.state?.value
                    if (PlayerDependencies.outputAuthority.value != owner || PlayerDependencies.playbackEvidenceOccurrence.value != occurrence ||
                        PlayerDependencies.audioModeManager?.currentMode?.value != mode || current?.localDspWriteRevision != state.localDspWriteRevision) {
                        evidence = ""; break
                    }
                    val receipt = PlayerDependencies.currentLocalDspSrcReceipt()?.takeIf { it.authority.ownerRevision == owner.revision &&
                        it.authority.sessionId == occurrence.sessionId && it.authority.mediaEpoch == occurrence.mediaEpoch &&
                        it.authority.profileRevision == state.localDspWriteRevision && it.outputRateHz == state.srcTargetHz }
                    evidence = receipt?.let {
                        val q = PlayerDependencies.currentLocalDspQuantizationReceipt()?.takeIf { q -> q.authority == it.authority }
                        val domain = when (it.pcmEncoding) {
                            C.ENCODING_PCM_16BIT -> "PCM16"
                            C.ENCODING_PCM_24BIT -> "PCM24"
                            C.ENCODING_PCM_32BIT -> "PCM32 (SRC Double; ${it.pcm32SaturatedSamples} muestras saturadas)"
                            C.ENCODING_PCM_FLOAT -> "Float32"
                            else -> "PCM"
                        }
                        "SRC observado: ${it.inputRateHz} → ${it.outputRateHz} Hz · ${it.outputFrames} frames $domain." +
                            (q?.let { q -> " Cuantización ${q.targetBits} bits ${if (q.ditherApplied) "con" else "sin"} TPDF." } ?: "")
                    }
                        ?: "Frecuencia solicitada; sin evidencia PCM reciente."
                    delay(250L)
                }
            } finally {
                evidence = ""
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text("SRC local: " + if (state.srcTargetHz == 0) "Frecuencia nativa" else "${state.srcTargetHz} Hz")
        }
        if (expanded) {
            Text("Experimental: PCM 16/24/32 bits y Float32, modo DSP. PCM32 se remuestrea en Double y se redondea a 32 bits; TPDF solo para 16/24 bits. Se negocia en la próxima configuración de salida; no modifica el DAC. Cambiar un SRC activo puede detener la reproducción y requerir Play manual.",
                style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
            HeadphoneProfileStore.SRC_RATES.sorted().forEach { rate ->
                OutlinedButton(onClick = { choose(rate); expanded = false },
                    enabled = enabled && (rate == 0 || mode == AudioProcessingMode.DSP) && state.srcTargetHz != rate,
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (rate == 0) "Frecuencia nativa" else "$rate Hz")
                }
            }
        }
        if (evidence.isNotBlank()) Text(evidence, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
    }
}
