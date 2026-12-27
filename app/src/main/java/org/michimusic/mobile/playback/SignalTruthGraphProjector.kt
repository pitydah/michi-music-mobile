package org.michimusic.mobile.playback

import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.SignalLayer
import org.michimusic.core.models.SignalMeasurementCoverage
import org.michimusic.core.models.SignalProvenanceItem
import org.michimusic.core.models.SignalTruthEpistemicClass
import org.michimusic.core.models.SignalTruthOwnerKey
import java.util.Locale
import kotlin.math.abs

/** Presentation-only projection of existing Signal Truth observations.
 * No USB, DSP or playback command is executed here.
 * IMPORTANT: ownerKey is a *UI invalidation key*, not a validated playback identity.
 */
internal enum class SignalDestination { LOCAL, MICHI_STREAM, REMOTE_HOST }
internal enum class SignalStageAction { NONE, OPEN_EQ, USB_MIXER, REPLAY_GAIN, HEADPHONE_PROFILE, CROSSFEED, SRC, TPDF }
internal enum class SignalStageIconKind {
    SOURCE_FILE,
    PCM_WAVE,
    GAIN_SLIDERS,
    PEQ_CURVE,
    CROSSFEED_MERGE,
    SRC_RESAMPLE,
    QUANTIZE_STEPS,
    POST_DSP_METER,
    AUDIO_CHIP,
    USB_BACKEND,
    SPEAKER_OUTPUT,
    HEADPHONES_OUTPUT,
    BLUETOOTH_OUTPUT,
    STREAM_NETWORK,
    FINAL_DEVICE,
}

/** Typed projection of an authorized USBFS Exclusive snapshot; never a DAC proof. */
internal data class SignalTruthUsbBackend(
    val active: Boolean = false,
    val status: String = "IDLE",
    val sampleRateHz: Int? = null,
    val validBits: Int? = null,
    val wireBits: Int? = null,
    val completedFrames: Long? = null,
)

internal data class SignalStageUi(
    val stableId: String,
    val branchId: String,
    val label: String,
    val summary: String,
    val evidenceType: SignalEvidenceType,
    val origin: String,
    val freshnessMs: Long,
    val note: String? = null,
    val action: SignalStageAction = SignalStageAction.NONE,
    /** True only when an observed receipt proves an effective transformation. */
    val effectiveTransformation: Boolean = false,
    /** True only when this stage has accredited causal PCM/transport flow evidence. */
    val flowAccredited: Boolean = false,
    /** True only when a measured receipt reports a real anomaly (e.g. non-finite PCM). */
    val alertAnomaly: Boolean = false,
    /** Semantic vector glyph chosen strictly by stage type / Android device type. */
    val iconKind: SignalStageIconKind = defaultIconForStageId(stableId),
    /** Typed active-setting indicator so downstream projectors never parse localized strings. */
    val isActiveEffect: Boolean = false,
    /** R4.1 computable epistemic classification and measurement coverage. */
    val epistemicClass: SignalTruthEpistemicClass = when (evidenceType) {
        SignalEvidenceType.OBSERVED -> SignalTruthEpistemicClass.E4_OBSERVED
        SignalEvidenceType.CONFIGURED -> SignalTruthEpistemicClass.E3_CONFIGURED
        SignalEvidenceType.DECLARED -> SignalTruthEpistemicClass.E1_DECLARED
        SignalEvidenceType.UNKNOWN -> SignalTruthEpistemicClass.E9_UNKNOWN
    },
    val coverage: SignalMeasurementCoverage = SignalMeasurementCoverage.NONE,
)

private fun defaultIconForStageId(stableId: String): SignalStageIconKind = when (stableId.substringAfterLast(':')) {
    "source" -> SignalStageIconKind.SOURCE_FILE
    "decode" -> SignalStageIconKind.PCM_WAVE
    "replaygain", "preamp", "headroom" -> SignalStageIconKind.GAIN_SLIDERS
    "peq" -> SignalStageIconKind.PEQ_CURVE
    "crossfeed" -> SignalStageIconKind.CROSSFEED_MERGE
    "src" -> SignalStageIconKind.SRC_RESAMPLE
    "quantization" -> SignalStageIconKind.QUANTIZE_STEPS
    "post-dsp-pcm" -> SignalStageIconKind.POST_DSP_METER
    "audio-track", "local-monitor", "usb-native-contract", "remote-processing" -> SignalStageIconKind.AUDIO_CHIP
    "usbfs-transport", "usbfs-host" -> SignalStageIconKind.USB_BACKEND
    "rtp", "remote-receiver" -> SignalStageIconKind.STREAM_NETWORK
    "route" -> SignalStageIconKind.SPEAKER_OUTPUT
    "physical", "remote-device" -> SignalStageIconKind.FINAL_DEVICE
    else -> SignalStageIconKind.AUDIO_CHIP
}

private fun iconForAndroidRouteType(routeAndroidType: Int?): SignalStageIconKind = when (routeAndroidType) {
    3, 4 -> SignalStageIconKind.HEADPHONES_OUTPUT // TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES
    7, 8, 26, 27, 30 -> SignalStageIconKind.BLUETOOTH_OUTPUT // SCO, A2DP, BLE_HEADSET, BLE_SPEAKER, BLE_BROADCAST
    11, 12, 22 -> SignalStageIconKind.USB_BACKEND // USB_ACCESSORY, USB_DEVICE, USB_HEADSET
    else -> SignalStageIconKind.SPEAKER_OUTPUT
}
internal data class SignalEdgeUi(val fromId: String, val toId: String, val branchId: String)
internal data class SignalGraphUi(
    val ownerKey: String,
    val destination: SignalDestination,
    val nodes: List<SignalStageUi>,
    val edges: List<SignalEdgeUi>,
    /** Available settings are NEVER edges or stages of the active signal path. */
    val controls: List<SignalStageUi> = emptyList(),
    val structuredOwnerKey: SignalTruthOwnerKey? = null,
)

/** R3-A: turns the legacy 5-layer read model into variable-length paths and explicit RTP branches.
 * The legacy resolver remains the sole authority for per-layer evidence and timestamps.
 * Detailed effects are CONFIGURED, never upgraded to APPLIED without causal receipts.
 */
internal object SignalTruthGraphProjector {
    fun project(
        provenance: List<SignalProvenanceItem>,
        observation: AudioSignalObservation,
        destination: SignalDestination,
        ownerKey: String,
        routeDescription: String? = null,
        routeObserved: Boolean = false,
        canConfigureUsb: Boolean = false,
        rtpSenderSessionId: String? = null,
        rtpPacketsSent: Long = 0L,
        rtpSenderActive: Boolean = false,
        rtpSenderReceipt: org.michimusic.core.models.SignalTruthReceipt? = null,
        nowElapsedMs: Long = 0L,
        dspStageRows: List<SignalTruthDspStageProjection.Row> = emptyList(),
        usbBackend: SignalTruthUsbBackend? = null,
        routeAndroidType: Int? = null,
        liveRtpEpoch: org.michimusic.core.models.SignalTruthEpoch? = null,
        structuredOwnerKey: SignalTruthOwnerKey? = null,
    ): SignalGraphUi {
        val nodes = mutableListOf<SignalStageUi>()
        val edges = mutableListOf<SignalEdgeUi>()
        val controls = mutableListOf<SignalStageUi>()
        // Local headphone bus receipts never belong to Stream or remote branches.
        val dspRows = if (destination == SignalDestination.LOCAL) {
            dspStageRows.associateBy { it.id }
        } else emptyMap()
        fun inactiveControl(id: String, label: String, summary: String, action: SignalStageAction) {
            controls += SignalStageUi(
                stableId = "settings:$id", branchId = "settings", label = label,
                summary = summary, evidenceType = SignalEvidenceType.CONFIGURED,
                origin = "local_phone", freshnessMs = 0L,
                note = "Configuración disponible fuera de la ruta de procesamiento activa",
                action = action,
            )
        }
        fun configuredControl(id: String, label: String, summary: String,
            action: SignalStageAction = SignalStageAction.NONE) {
            controls += SignalStageUi(
                stableId = "settings:$id", branchId = "settings", label = label,
                summary = summary, evidenceType = SignalEvidenceType.CONFIGURED,
                origin = "local_phone", freshnessMs = 0L,
                note = "Efecto de sesión Android configurado; su aplicación PCM no está medida",
                action = action,
                isActiveEffect = true,
            )
        }
        fun legacy(layer: SignalLayer): SignalProvenanceItem? = provenance.firstOrNull { it.layer == layer }
        fun add(
            id: String, branch: String, label: String, summary: String,
            evidence: SignalEvidenceType, origin: String, freshness: Long = 0,
            note: String? = null, action: SignalStageAction = SignalStageAction.NONE,
            after: String? = nodes.lastOrNull()?.stableId,
            effective: Boolean = false,
            flowAccredited: Boolean = false,
            alertAnomaly: Boolean = false,
            iconKind: SignalStageIconKind? = null,
            coverage: SignalMeasurementCoverage = SignalMeasurementCoverage.NONE,
        ): String {
            val key = "$branch:$id"
            require(nodes.none { it.stableId == key }) { "Duplicate Signal Truth stage: $key" }
            val epClass = when (evidence) {
                SignalEvidenceType.OBSERVED -> SignalTruthEpistemicClass.E4_OBSERVED
                SignalEvidenceType.CONFIGURED -> SignalTruthEpistemicClass.E3_CONFIGURED
                SignalEvidenceType.DECLARED -> SignalTruthEpistemicClass.E1_DECLARED
                SignalEvidenceType.UNKNOWN -> SignalTruthEpistemicClass.E9_UNKNOWN
            }
            nodes += SignalStageUi(key, branch, label, summary, evidence, origin, freshness, note, action,
                effective, flowAccredited, alertAnomaly, iconKind ?: defaultIconForStageId(key),
                epistemicClass = epClass, coverage = coverage)
            if (after != null) edges += SignalEdgeUi(after, key, branch)
            return key
        }
        fun addLegacy(
            layer: SignalLayer, branch: String, id: String, label: String,
            after: String? = nodes.lastOrNull()?.stableId,
            extraNote: String? = null,
            flowAccredited: Boolean = false,
        ): String {
            val item = legacy(layer)
            val notes = listOfNotNull(item?.confidenceNote, extraNote).joinToString(" ")
            val ev = item?.evidenceType ?: SignalEvidenceType.UNKNOWN
            return add(id, branch, label, item?.value ?: "No observado",
                ev,
                item?.originEndpointId ?: "unknown", item?.freshnessMs ?: 0L,
                notes.ifBlank { null }, after = after,
                effective = false,
                flowAccredited = flowAccredited && ev == SignalEvidenceType.OBSERVED)
        }
        val source = addLegacy(SignalLayer.SOURCE, "main", "source", "Archivo / fuente", after = null)
        if (destination == SignalDestination.REMOTE_HOST) {
            val remote = legacy(SignalLayer.PROCESSING)
            val host = add("remote-processing", "main", "Procesamiento en host remoto",
                remote?.value ?: "Sin telemetría", SignalEvidenceType.UNKNOWN,
                "remote_host", note = "Los efectos y el AudioTrack del teléfono no describen este host")
            addLegacy(SignalLayer.PHYSICAL_DEVICE, "main", "remote-device", "Salida del host", after = host)
            return SignalGraphUi(ownerKey, destination, nodes, edges, structuredOwnerKey = structuredOwnerKey)
        }

        val origin = "local_phone"
        val usbfsActive = destination == SignalDestination.LOCAL && usbBackend?.active == true
        addLegacy(SignalLayer.DECODING, "main", "decode", "PCM decodificado", after = source, flowAccredited = true)
        val dsp = observation.dspStatus
        val processor = legacy(SignalLayer.PROCESSING)
        // The PCM tap for RTP is before Android's session EQ / headphone PEQ.
        val replayGainRow = dspRows["replaygain"]?.takeIf { it.state != SignalTruthDspStageProjection.State.UNKNOWN }
        val rowObserved = replayGainRow?.state == SignalTruthDspStageProjection.State.OBSERVED
        val rowConfigured = replayGainRow?.state == SignalTruthDspStageProjection.State.CONFIGURED
        if (dsp.isReplayGainActive || rowObserved) {
            val gain = dsp.replayGainAppliedDb.takeIf { it.isFinite() }
            val pcmObserved = dsp.replayGainPcmObserved && dsp.replayGainFramesProcessed > 0L
            val ramping = pcmObserved && dsp.replayGainRampPendingFrames > 0
            val settled = pcmObserved && dsp.replayGainRampPendingFrames == 0 && gain != null
            val observed = rowObserved || (replayGainRow == null && settled)
            val transforms = when {
                rowObserved -> replayGainRow!!.transforms
                observed -> abs(gain!!) > 0.001f
                else -> false
            }
            val gainLabel = if (gain == null) "Ganancia no verificada" else
                String.format(Locale.US, "%+.1f dB", gain)
            val summary = when {
                rowObserved && !transforms ->
                    if (replayGainRow!!.isBypassed) "Bypass PCM observado"
                    else "Paso PCM · ganancia 1× (sin cambio)"
                rowObserved -> replayGainRow!!.detail
                rowConfigured -> "${replayGainRow!!.detail} · solicitado; sin recibo PCM"
                settled && transforms -> "$gainLabel · PCM procesado"
                settled -> "Paso PCM · ganancia 1× (sin cambio)"
                ramping -> "$gainLabel · transición PCM en curso"
                gain == null -> "Ganancia no verificada · sin recibo PCM"
                else -> "$gainLabel · solicitado; sin recibo PCM"
            }
            val passThrough = observed && !transforms
            val note = (if (passThrough)
                "El paso PCM se observó, pero la ganancia neta es unitaria: no es una transformación ni certifica AudioTrack, RTP o DAC" +
                    (replayGainRow?.detail?.let { " · $it" } ?: "")
            else if (observed) "Recibo causal del procesador PCM local; no confirma AudioTrack, RTP ni DAC físico"
            else "El modo guardado no certifica muestras procesadas de esta revisión") +
                " " + SignalTruthDiagnosticPolicy.upstreamClipSummary(dsp)
            add("replaygain", "main", "ReplayGain", summary,
                if (observed) SignalEvidenceType.OBSERVED else SignalEvidenceType.CONFIGURED, origin,
                note = note,
                action = if (destination == SignalDestination.LOCAL)
                    SignalStageAction.REPLAY_GAIN else SignalStageAction.NONE,
                effective = observed && transforms,
                flowAccredited = observed,
                alertAnomaly = replayGainRow?.mismatch == true)
        }
        if (destination == SignalDestination.LOCAL) {
            val rgSummary = when {
                (dsp.isReplayGainActive || rowObserved) && (rowObserved || (replayGainRow == null && dsp.replayGainPcmObserved && dsp.replayGainFramesProcessed > 0L && dsp.replayGainRampPendingFrames == 0 && dsp.replayGainAppliedDb.isFinite())) ->
                    replayGainRow?.detail?.takeIf { it.isNotBlank() } ?: "Observado · ajuste disponible"
                dsp.isReplayGainActive || rowConfigured -> "Solicitado · pendiente de recibo PCM"
                else -> "Desactivado · ajuste disponible"
            }
            inactiveControl("replaygain", "ReplayGain", rgSummary, SignalStageAction.REPLAY_GAIN)
        }
        val preamp = dsp.preampAppliedDb.takeIf { it.isFinite() }
        if (preamp != null && abs(preamp) > 0.001f) {
            add("preamp", "main", "Preamplificación PCM",
                String.format(Locale.US, "%+.1f dB (configurado)", preamp),
                SignalEvidenceType.CONFIGURED, origin)
        }
        val safety = dsp.upstreamSafetyReductionDb.takeIf { it.isFinite() }
        if (safety != null && safety < -0.01f) {
            add("headroom", "main", "Protección pre-RTP",
                String.format(Locale.US, "%.1f dB", safety), SignalEvidenceType.CONFIGURED, origin)
        }
        if (destination == SignalDestination.MICHI_STREAM) {
            val split = nodes.last().stableId
            // A successful sender-side UDP call proves only local send, not arrival.
            // The session is explicitly supplied by the active ReceiverLite authority.
            // The counter is sender-side observation of this exact active session.
            // It proves local UDP sends only; it can never confirm remote receipt.
            val senderReceipt = rtpSenderReceipt
            val hasSenderReceipt = rtpSenderActive && rtpPacketsSent > 0L &&
                !rtpSenderSessionId.isNullOrBlank() &&
                senderReceipt != null &&
                liveRtpEpoch != null &&
                senderReceipt.epoch.playbackSessionId == rtpSenderSessionId &&
                org.michimusic.core.models.SignalTruthEvidencePolicy.isObserved(
                    senderReceipt, liveRtpEpoch, nowElapsedMs,
                )
            val rtp = add("rtp", "rtp", "Transporte Michi Stream",
                if (hasSenderReceipt) "UDP enviado desde teléfono · $rtpPacketsSent paquetes" else
                    "RTP solicitado · envío no observado",
                if (hasSenderReceipt) SignalEvidenceType.OBSERVED else SignalEvidenceType.CONFIGURED,
                origin, note = if (hasSenderReceipt)
                    "Contador de envíos UDP de sesión activa; recepción, reproducción y DAC remoto no verificados" else
                    "Sin contador válido de envíos de la sesión; ningún recibo del receptor",
                after = split,
                effective = false,
                flowAccredited = hasSenderReceipt)
            add("remote-receiver", "rtp", "Receptor remoto",
                "Estado de reproducción desconocido", SignalEvidenceType.UNKNOWN,
                "remote_receiver", after = rtp)
            addLegacy(SignalLayer.PHYSICAL_DEVICE, "rtp", "physical", "DAC / salida remota")
            add("local-monitor", "local", "Rama local de AudioTrack",
                "Silenciamiento solicitado; no es la señal RTP", SignalEvidenceType.CONFIGURED,
                origin, note = "PEQ/EQ de sesión Android no modifica los bytes RTP", after = split)
            return SignalGraphUi(ownerKey, destination, nodes, edges, structuredOwnerKey = structuredOwnerKey)
        }

        // The phone's PCM PEQ runs upstream of AudioTrack; Android session EQ,
        // BassBoost and Virtualizer are attached to the AudioTrack audio session.
        // These are distinct causal boundaries and must not be drawn out of order.
        val peqRow = dspRows["peq"]?.takeIf { it.state != SignalTruthDspStageProjection.State.UNKNOWN }
        if (dsp.headphonePeqActive || peqRow?.state == SignalTruthDspStageProjection.State.OBSERVED) {
            val peqObserved = peqRow?.state == SignalTruthDspStageProjection.State.OBSERVED ||
                (peqRow == null && dsp.headphonePeqAppliedRevision >= 0L &&
                    dsp.headphoneFramesProcessed > 0L && dsp.headphonePeqObservedAtMs > 0L)
            add("peq", "main", "Perfil PEQ de auriculares",
                peqRow?.detail ?: if (peqObserved) "PEQ · PCM procesado"
                    else "Perfil seleccionado · pendiente de ruta o muestras",
                if (peqObserved) SignalEvidenceType.OBSERVED else SignalEvidenceType.CONFIGURED,
                origin, freshness = if (peqObserved) dsp.headphonePeqObservedAtMs else 0L,
                note = (if (peqObserved)
                    "Recibo de fotogramas PCM de la revisión PEQ vigente; no certifica AudioTrack, RTP ni DAC físico"
                else "El preset elegido no demuestra aplicación: requiere ruta local autorizada y nuevos fotogramas PCM") +
                    " " + SignalTruthDiagnosticPolicy.peqClipSummary(dsp),
                action = SignalStageAction.HEADPHONE_PROFILE,
                effective = peqObserved,
                flowAccredited = peqObserved,
                alertAnomaly = peqRow?.mismatch == true)
        }
        if (destination == SignalDestination.LOCAL) {
            val hpSummary = when {
                dsp.headphonePeqActive || peqRow?.state == SignalTruthDspStageProjection.State.OBSERVED ->
                    peqRow?.detail?.takeIf { it.isNotBlank() } ?: "Perfil activo · ajuste disponible"
                dsp.headphonePeqConfigured -> "Perfil seleccionado · aplicación pendiente de ruta"
                else -> "Sin perfil PEQ aplicado"
            }
            inactiveControl("headphones", "Perfil de auriculares", hpSummary,
                SignalStageAction.HEADPHONE_PROFILE)
        }
        fun addDspRow(id: String, stageId: String, label: String, action: SignalStageAction,
            visible: (SignalTruthDspStageProjection.Row) -> Boolean) {
            val row = dspRows[id] ?: return
            if (!visible(row)) return
            val observed = row.state == SignalTruthDspStageProjection.State.OBSERVED
            add(stageId, "main", label, row.detail,
                if (observed) SignalEvidenceType.OBSERVED else SignalEvidenceType.CONFIGURED,
                origin,
                note = if (observed) "Recibo causal de la etapa para la autoridad vigente; no certifica DAC ni AudioTrack"
                else "Preferencia o etapa solicitada; pendiente de recibo PCM de esta revisión",
                action = if (destination == SignalDestination.LOCAL) action else SignalStageAction.NONE,
                effective = observed && row.transforms,
                flowAccredited = observed,
                alertAnomaly = row.mismatch)
        }
        addDspRow("crossfeed", "crossfeed", "Crossfeed", SignalStageAction.CROSSFEED) {
            it.state == SignalTruthDspStageProjection.State.OBSERVED ||
                (it.state == SignalTruthDspStageProjection.State.CONFIGURED && it.configuredActive)
        }
        addDspRow("src", "src", "SRC", SignalStageAction.SRC) {
            it.state == SignalTruthDspStageProjection.State.OBSERVED ||
                (it.state == SignalTruthDspStageProjection.State.CONFIGURED && it.configuredActive)
        }
        addDspRow("quantization", "quantization", "Cuantización final", SignalStageAction.TPDF) {
            it.state == SignalTruthDspStageProjection.State.OBSERVED ||
                (it.state == SignalTruthDspStageProjection.State.CONFIGURED && it.configuredActive)
        }
        if (destination == SignalDestination.LOCAL) {
            val cfDetail = dspRows["crossfeed"]?.detail?.takeIf { it.isNotBlank() } ?: "Desactivado"
            inactiveControl("crossfeed", "Crossfeed", cfDetail, SignalStageAction.CROSSFEED)
            val srcDetail = dspRows["src"]?.detail?.takeIf { it.isNotBlank() } ?: "Sin conversión configurada"
            inactiveControl("src", "Conversión de frecuencia", srcDetail, SignalStageAction.SRC)
            val tpdfDetail = dspRows["quantization"]?.detail?.takeIf { it.isNotBlank() } ?: "Desactivado"
            inactiveControl("tpdf", "Dither TPDF", tpdfDetail, SignalStageAction.TPDF)
        }
        val postDspIsSilence = dsp.postDspLevelState == org.michimusic.core.models.SignalLevelState.CERO_MEDIDO
        val postDspIsInvalid = dsp.postDspLevelState == org.michimusic.core.models.SignalLevelState.INVALIDO
        val postDspPeakDouble = if (postDspIsSilence || postDspIsInvalid) null else (
            dsp.postDspPeakDbfsDouble?.takeIf { it.isFinite() }
                ?: dsp.postDspPeakSinceEpochDbfs?.takeIf { it.isFinite() }?.toDouble()
            )
        val postDsp = dsp.postDspPcmObserved &&
            org.michimusic.core.models.SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(
                observation, org.michimusic.core.models.SignalTruthEvidenceStage.POST_DSP_PCM,
                nowElapsedMs,
            ) && dsp.postDspMediaEpoch == observation.mediaEpoch &&
            dsp.postDspMediaEpoch > 0L && dsp.postDspFramesProcessed > 0L &&
            (postDspIsSilence || postDspIsInvalid || postDspPeakDouble != null)
        if (postDsp) {
            // Visible only after the runtime owner + stage TTL gate has admitted it.
            // Never join this LOCAL post-crossfeed measurement to the RTP branch.
            val invalid = dsp.postDspNonFiniteSamples.takeIf { it > 0L }
            val levelText = when {
                postDspIsInvalid -> "Muestra float no válida"
                postDspIsSilence -> "Silencio · −∞ dBFS"
                else -> String.format(Locale.US, "Pico local %.1f dBFS", postDspPeakDouble!!)
            }
            add("post-dsp-pcm", "main", "PCM después del DSP",
                levelText +
                    (invalid?.let { " · $it muestras float no finitas" } ?: "") +
                    " · ${dsp.postDspFramesProcessed} frames",
                SignalEvidenceType.OBSERVED, origin,
                freshness = dsp.postDspObservedAtElapsedMs,
                note = "Medición de PCM dentro de Michi, tras el DSP; no mide recorte ni formato físico del DAC",
                effective = false,
                flowAccredited = true,
                alertAnomaly = postDspIsInvalid || invalid != null,
                coverage = dsp.postDspMeasurementCoverage)
        }
        if (usbfsActive && usbBackend != null) {
            val format = listOfNotNull(
                usbBackend.sampleRateHz?.let { "$it Hz" },
                usbBackend.validBits?.let { "$it bit válidos" },
                usbBackend.wireBits?.let { "$it bit/subslot" },
            ).joinToString(" · ").ifBlank { "Formato USBFS pendiente de confirmar" }
            val contract = add("usb-native-contract", "main", "Contrato PCM nativo USBFS",
                format, SignalEvidenceType.CONFIGURED, origin,
                note = "Admisión y lease USBFS; no es AudioTrack ni certifica el DAC físico")
            val completed = usbBackend.completedFrames ?: 0L
            val transport = add("usbfs-transport", "main", "Salida USBFS Exclusive",
                if (usbBackend.status == "PREPARING" && completed <= 0L)
                    "USBFS preparando salida; sin frames completados"
                else if (completed > 0L) "USBFS activo · $completed frames completados en el host"
                else "USBFS preparado; esperando frames del host",
                if (completed > 0L) SignalEvidenceType.OBSERVED else SignalEvidenceType.CONFIGURED,
                origin, after = contract,
                note = "Progreso del host USBFS; no es formato físico del DAC ni reproducción audible verificada",
                effective = false,
                flowAccredited = completed > 0L)
            add("usbfs-host", "main", "Host / DAC USB",
                "Completado del host USB; recepción y DAC no verificados",
                SignalEvidenceType.UNKNOWN, "usb_host", after = transport,
                note = "No se dibuja AudioTrack en una sesión USBFS Exclusive")
            return SignalGraphUi(ownerKey, destination, nodes, edges, controls, structuredOwnerKey)
        }
        addLegacy(SignalLayer.ANDROID_OUTPUT, "main", "audio-track", "AudioTrack Android",
            extraNote = SignalTruthDiagnosticPolicy.conversionSummary(observation),
            flowAccredited = true)
        if (dsp.isEqActive) configuredControl("eq", "Ecualizador de sesión Android",
            "EQ configurado · efecto PCM no medido", SignalStageAction.OPEN_EQ)
        else inactiveControl("eq", "Ecualizador",
            "EQ desactivado · ajuste disponible", SignalStageAction.OPEN_EQ)
        if (dsp.bassBoostActive) configuredControl("bass", "Refuerzo de graves",
            "Configurado · efecto PCM no medido")
        if (dsp.virtualizerActive) configuredControl("virtualizer", "Virtualización",
            "Configurado · efecto PCM no medido")
        if (destination == SignalDestination.LOCAL && routeObserved && canConfigureUsb) {
            controls += SignalStageUi(
                stableId = "settings:usb-mixer",
                branchId = "settings",
                label = "Mezclador USB",
                summary = "Ajuste de mezclador USB disponible en esta ruta",
                evidenceType = SignalEvidenceType.CONFIGURED,
                origin = origin,
                freshnessMs = 0L,
                note = "Control de mezclador USB vinculado a la ruta USB observada; abrir no cambia salida ni modo",
                action = SignalStageAction.USB_MIXER,
            )
        }
        add("route", "main", "Ruta de salida Android",
            routeDescription?.takeIf { it.isNotBlank() } ?: "Salida Android sin identificar",
            if (routeObserved) SignalEvidenceType.OBSERVED else SignalEvidenceType.UNKNOWN,
            origin,
            note = if (routeObserved) "Ruta observada; el formato físico del DAC sigue sin verificar."
                else "Pendiente de confirmar; la salida física no está verificada.",
            action = SignalStageAction.NONE,
            effective = false,
            flowAccredited = false,
            iconKind = iconForAndroidRouteType(routeAndroidType))
        addLegacy(SignalLayer.PHYSICAL_DEVICE, "main", "physical", "Dispositivo físico")
        return SignalGraphUi(ownerKey, destination, nodes, edges, controls, structuredOwnerKey)
    }
}
