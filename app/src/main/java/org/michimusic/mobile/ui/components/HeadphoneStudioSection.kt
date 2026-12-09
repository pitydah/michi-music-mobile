package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koin.compose.koinInject
import org.michimusic.core.models.AudioProcessingMode
import org.michimusic.player.AudioModeManager
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.HeadphoneProfileStore
import org.michimusic.player.MICHI_PEQ_BAND_COUNT
import org.michimusic.player.UI9PeqEditLease
import org.michimusic.player.UI9PeqField
import kotlinx.coroutines.flow.collect
import org.michimusic.player.UsbDacManager
import org.michimusic.player.peqHeadroomDb
import org.michimusic.player.headphonePeqEligible
import org.michimusic.player.headphoneSwitchEnabled
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.AeroHairline
import kotlin.math.log10
import kotlin.math.pow

/** Real parameter controls; changes are persisted and consumed by the Media3 PEQ stage. */
@Composable
fun HeadphoneStudioSection() {
    val store: HeadphoneProfileStore = koinInject()
    val manager: UsbDacManager = koinInject()
    val mode: AudioModeManager = koinInject()
    val state by store.state.collectAsStateWithLifecycle()
    val savedProfiles by store.savedProfiles.collectAsStateWithLifecycle()
    val route by manager.routeStatus.collectAsStateWithLifecycle()
    val audioMode by mode.currentMode.collectAsStateWithLifecycle()
    val confirmed = route as? AudioRouteStatus.Confirmed
    val device = confirmed?.device
    val isHeadphones = device?.androidType in listOf(
        android.media.AudioDeviceInfo.TYPE_USB_DEVICE,
        android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
        android.media.AudioDeviceInfo.TYPE_USB_ACCESSORY,
        android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
    )
    var selectedBand by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(state.bands.size) {
        selectedBand = selectedBand.coerceIn(0, state.bands.lastIndex.coerceAtLeast(0))
    }
    // Selection A→B→A before a frame must not revive the closed lease.
    var selectionRevision by remember { mutableLongStateOf(0L) }
    val editLease = remember(store, state.editRevision, selectedBand, selectionRevision) {
        store.beginBandEdit(state.editRevision, selectedBand)
    }
    DisposableEffect(editLease) { onDispose { editLease.close() } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(editLease, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) editLease.finish()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val editEnabled = !state.legacyBandsTruncated && state.bands.size == MICHI_PEQ_BAND_COUNT
    val canApply = headphonePeqEligible(state, route, audioMode)
    val switchEnabled = headphoneSwitchEnabled(
        config = state,
        mode = audioMode,
        legacyBandsTruncated = state.legacyBandsTruncated,
        hasHeadphone = isHeadphones,
    )

    Column(Modifier.fillMaxWidth().testTag("headphone_studio"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("MICHI HEADPHONE STUDIO", style = MichiTypography.screenEyebrow, color = PrimaryPinkContainer)
        Text(
            "Personalización paramétrica del teléfono (no es una corrección acústica medida).",
            style = MichiTypography.microLabel,
            color = OnSurfaceVariant,
        )
        if (state.legacyBandsTruncated) {
            Text("Perfil anterior incompleto: no se aplica. Selecciona Neutral, Warm o Voice para repararlo de forma explícita.",
                fontSize = 12.sp, color = OnSurfaceVariant, modifier = Modifier.testTag("headphone_legacy_warning"))
        }
        OutlinedTextField(
            value = state.headphoneName,
            onValueChange = store::rename,
            label = { Text("Nombre de tus auriculares") },
            modifier = Modifier.fillMaxWidth().testTag("headphone_name"),
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = TertiaryCyan,
                unfocusedBorderColor = AeroHairline,
                cursorColor = PrimaryPinkContainer,
                focusedTextColor = PureWhite,
                unfocusedTextColor = PureWhite,
            ),
        )
        Text(
            when {
                audioMode == AudioProcessingMode.TRANSPARENT -> "Sin efectos: el perfil está guardado, pero no se aplica"
                audioMode == AudioProcessingMode.AUTO -> "Modo Automático: bypass en USB. Selecciona Personalizado para aplicar el PEQ"
                device == null || !isHeadphones -> "Selecciona una salida USB o auriculares cableados y confirma su ruta"
                canApply -> "Elegible para ${device.name}; aplicación real depende de PCM local y estado del DSP"
                else -> "Perfil guardado, no aplicado. Actívalo para la salida observada"
            }, fontSize = 12.sp, color = OnSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Habilitar en esta salida", fontSize = 12.sp, color = PureWhite)
            // The switch shows the saved preference, not the current eligibility:
            // an unplugged headset must still let the user turn the profile off.
            Switch(
                checked = state.enabled,
                enabled = switchEnabled,
                onCheckedChange = { enabled -> if (enabled) store.selectRoute(device?.androidDeviceId, confirmed?.observedAtMs) else store.selectRoute(null) },
                modifier = Modifier.testTag("headphone_enable"),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Crossfeed estéreo (auriculares)", fontSize = 12.sp, color = PureWhite)
            Switch(
                checked = state.crossfeedEnabled,
                enabled = !state.legacyBandsTruncated,
                onCheckedChange = store::setCrossfeedEnabled,
                modifier = Modifier.testTag("wave2_crossfeed_enabled"),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Dither TPDF final (DSP local)", fontSize = 12.sp, color = PureWhite)
            Switch(checked = state.tpdfEnabled, enabled = !state.legacyBandsTruncated,
                onCheckedChange = store::setTpdfEnabled, modifier = Modifier.testTag("wave2_tpdf_enabled"))
        }
        Text("Solo cuantización final de PCM 16/24 bits procesado; sin efectos no añade ruido.",
            fontSize = 11.sp, color = OnSurfaceVariant)
        Text("Intensidad Crossfeed: ${(state.crossfeedAmount * 100f).toInt()} %",
            fontSize = 12.sp, color = PureWhite)
        MichiFineSlider(
            value = state.crossfeedAmount,
            valueRange = 0f..0.30f,
            onValueChange = { store.setCrossfeedAmount(it, persist = false) },
            onValueChangeFinished = store::persistCurrent,
            modifier = Modifier.testTag("wave2_crossfeed_strength"),
        )
        Text(
            "Mezcla acústica variable (0–30 %) después del PEQ. Solo actúa en PCM estéreo local, " +
                "con perfil habilitado, salida cableada/USB confirmada y modo DSP. " +
                "No actúa en Michi Stream ni en Sin efectos.",
            fontSize = 12.sp, color = OnSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Neutral", "Warm", "Voice").forEach { preset ->
                // The rest of the app expresses a single choice with AeroSegmentedChoice.
                // A Material FilterChip here picked up the theme's secondary container and
                // broke the selection language inside the same studio panel.
                AeroSegmentedChoice(
                    label = preset,
                    selected = state.preset == preset,
                    onClick = { store.selectPreset(preset) },
                    treatment = AeroSegmentTreatment.Filter,
                    testTag = "headphone_preset_$preset",
                )
            }
        }
        Button(
            onClick = store::saveNamedProfile,
            colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
            modifier = Modifier.testTag("save_headphone_profile"),
        ) {
            Text("Guardar perfil por nombre")
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            savedProfiles.forEach { saved ->
                AeroSegmentedChoice(
                    label = saved,
                    selected = state.headphoneName == saved,
                    onClick = { store.loadNamedProfile(saved) },
                    treatment = AeroSegmentTreatment.Filter,
                    testTag = "saved_profile_$saved",
                )
            }
        }
        Text("Reserva espectral de referencia (sin cota transitoria; no confirma PCM): ${studioDbLabel(org.michimusic.player.peqEffectiveHeadroomDb(state.bands, state.requestedPreampDb))}", fontSize = 12.sp, color = OnSurfaceVariant)
        HeadphonePeqHeadroomAdvisory(state.bands)
        SignalTruthPeqReadbackStatus(state, route, audioMode)
        HeadphoneOpraImportControl(store, state)
        state.bands.getOrNull(selectedBand)?.let { band ->
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                org.michimusic.player.wave2.Wave2FilterKind.values().forEach { kind ->
                    AeroSegmentedChoice(
                        label = when (kind) {
                            org.michimusic.player.wave2.Wave2FilterKind.PEAK -> "Campana"
                            org.michimusic.player.wave2.Wave2FilterKind.LOW_SHELF -> "Low shelf"
                            org.michimusic.player.wave2.Wave2FilterKind.HIGH_SHELF -> "High shelf"
                        },
                        selected = band.kind == kind,
                        onClick = { store.editBand(selectedBand, band.copy(kind = kind), persist = true) },
                        treatment = AeroSegmentTreatment.Filter,
                        testTag = "peq_kind_${kind.name}",
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        PeqResponseCurve(bands = state.bands, referenceSampleRate = 48_000)
        Text("Filtros paramétricos: ${state.bands.size}/16", fontSize = 12.sp, color = OnSurfaceVariant)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                enabled = !state.legacyBandsTruncated && state.bands.size < org.michimusic.player.MICHI_PEQ_MAX_BAND_COUNT,
                onClick = {
                    store.addPeqBand()
                    selectedBand = store.state.value.bands.lastIndex.coerceAtLeast(0)
                },
                modifier = Modifier.testTag("peq_add_band"),
            ) { Text("Añadir filtro") }
            Button(
                enabled = !state.legacyBandsTruncated && state.bands.size > org.michimusic.player.MICHI_PEQ_BAND_COUNT && selectedBand in state.bands.indices,
                onClick = {
                    store.removePeqBand(selectedBand)
                    selectedBand = selectedBand.coerceAtMost(store.state.value.bands.lastIndex).coerceAtLeast(0)
                },
                modifier = Modifier.testTag("peq_remove_band"),
            ) { Text("Quitar filtro") }
        }

        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            state.bands.forEachIndexed { n, band ->
                // A chip that never shows its own selection left the editor without a
                // visible target, and the segmented choice also reports `selected` to TalkBack.
                AeroSegmentedChoice(
                    label = "${n + 1}: ${band.frequencyHz.toInt()}Hz",
                    selected = selectedBand == n,
                    onClick = {
                        if (selectedBand != n) {
                            editLease.close() // invalidate the old target before changing selection
                            selectedBand = n
                            selectionRevision += 1L
                        }
                    },
                    treatment = AeroSegmentTreatment.Filter,
                    testTag = "peq_band_$n",
                )
            }
        }
        key(editLease) {
            state.bands.getOrNull(selectedBand)?.let { band ->
                val index = selectedBand
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Filtro ${index + 1}: ${band.frequencyHz.toInt()} Hz · " +
                            "${studioDbLabel(band.gainDb, signed = true)} · Q ${studioRatioLabel(band.q)}",
                        fontSize = 12.sp, color = PureWhite,
                    )
                    Text("Frecuencia", fontSize = 12.sp, color = OnSurfaceVariant)
                    UI9PeqBandSlider(
                        lease = editLease, field = UI9PeqField.FREQUENCY,
                        value = (log10((band.frequencyHz / 20f).coerceAtLeast(1f)) / 3f).coerceIn(0f, 1f),
                        enabled = editEnabled,
                        modifier = Modifier.testTag("peq_frequency_$index"),
                    )
                    Text("Ganancia", fontSize = 12.sp, color = OnSurfaceVariant)
                    UI9PeqBandSlider(lease = editLease, field = UI9PeqField.GAIN,
                        value = band.gainDb, valueRange = -12f..12f, enabled = editEnabled,
                        modifier = Modifier.testTag("peq_gain_$index"))
                    Text("Q / anchura", fontSize = 12.sp, color = OnSurfaceVariant)
                    UI9PeqBandSlider(lease = editLease, field = UI9PeqField.Q,
                        value = band.q, valueRange = 0.3f..8f, enabled = editEnabled,
                        modifier = Modifier.testTag("peq_q_$index"))
                }
            }
        }
    }
}

/** Keep the native Material3 slider and its accessibility actions. Only ownership/persistence change. */
@Composable
internal fun UI9PeqBandSlider(
    lease: UI9PeqEditLease,
    field: UI9PeqField,
    value: Float,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
) {
    val interactions = remember(lease, field) { MutableInteractionSource() }
    LaunchedEffect(lease, interactions) {
        interactions.interactions.collect { interaction ->
            if (interaction is DragInteraction.Cancel || interaction is PressInteraction.Cancel) {
                lease.finish() // cancellation retains the last live value, not a stale snapshot
            }
        }
    }
    MichiFineSlider(
        value = value,
        valueRange = valueRange,
        enabled = enabled,
        onValueChange = { raw ->
            if (raw.isFinite() && raw in valueRange) {
                val actual = if (field == UI9PeqField.FREQUENCY) 20f * 1000f.pow(raw) else raw
                lease.edit(field, actual)
            }
        },
        onValueChangeFinished = { lease.finish() },
        interactionSource = interactions,
        modifier = modifier,
    )
}
