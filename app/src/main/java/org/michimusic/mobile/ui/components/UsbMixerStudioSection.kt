package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koin.compose.koinInject
import org.michimusic.mobile.playback.AeroAudioOutputPresentation
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.player.UsbDacManager

/** Android 14+ USB mixer preferences, never a physical sample-rate certification. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsbMixerStudioSection() {
    val manager: UsbDacManager = koinInject()
    val mixer by manager.mixerState.collectAsStateWithLifecycle()
    val sortedRates = AeroAudioOutputPresentation.normalizeSortedRates(mixer.supportedRates)
    Column(
        Modifier.fillMaxWidth().testTag("usb_mixer_studio"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("MEZCLADOR USB", style = MichiTypography.screenEyebrow, color = PrimaryPinkContainer)
        Text(
            "Preferencia solicitada a Android; no mide el reloj físico del DAC.",
            style = MichiTypography.microLabel,
            color = OnSurfaceVariant,
        )
        if (sortedRates.isEmpty()) {
            Text(
                mixer.message.ifEmpty {
                    if (android.os.Build.VERSION.SDK_INT < 34) {
                        "Android 14 o superior permite configurar el mezclador USB cuando el dispositivo es compatible"
                    } else {
                        "Android no ofrece preferencias para esta salida"
                    }
                },
                fontSize = 12.sp,
            )
        } else {
            AeroSegmentedChoice(
                label = "Mezclador automático",
                selected = mixer.requestedRate == null,
                onClick = { manager.requestMixerRate(null) },
                treatment = AeroSegmentTreatment.Filter,
                testTag = "usb_mixer_auto",
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                sortedRates.forEach { hz ->
                    // requestedRate is what Android accepted, so the surface must show it
                    // instead of leaving the user guessing which preference is active.
                    AeroSegmentedChoice(
                        label = AeroAudioOutputPresentation.formatRateKhz(hz),
                        selected = mixer.requestedRate == hz,
                        onClick = { manager.requestMixerRate(hz) },
                        treatment = AeroSegmentTreatment.Filter,
                        testTag = "usb_mixer_rate_$hz",
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            Text(mixer.message.ifEmpty { "Aún no hay una preferencia aceptada" }, fontSize = 11.sp)
        }
    }
}
