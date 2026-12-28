package org.michimusic.core.diagnostics

import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.SignalFormat
import org.michimusic.core.models.SignalLevelState
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
import org.michimusic.core.models.SignalTruthRuntimeEvidenceGate

/** Manual local snapshot. No free-form metadata, identifiers, paths, epochs, raw claims,
 * device names or addresses are serialized. Redaction is defense in depth, not the allowlist. */
object SignalTruthDiagnosticsExporter {
    private val allowedObservedMimes = setOf(
        "audio/flac", "audio/x-flac", "audio/alac", "audio/wav", "audio/x-wav",
        "audio/aiff", "audio/x-aiff", "audio/raw", "audio/mpeg", "audio/mp3",
        "audio/mp4a-latm", "audio/aac", "audio/mp4", "audio/opus", "audio/vorbis",
        "audio/ogg", "audio/ac3", "audio/eac3",
    )
    private val allowedRemoteDeliveryKinds = setOf(
        "DIRECT_PLAY_VERIFIED",
        "SERVER_DECLARED_DIRECT_PLAY",
        "RECEIVED_FORMAT_CONFIRMED_UNVERIFIED",
        "LOCAL_OR_UNATTRIBUTED_DISCREPANCY",
        "REMUX_LOSSLESS_CONTAINER_CHANGE",
        "SERVER_TRANSCODED_DECLARED",
        "SERVER_TRANSCODED_SILENT_DETECTED",
        "UNVERIFIED_PENDING_STREAM",
    )
    private val allowedHalAssessments = setOf(
        "no_api34_probe",
        "hal_rate_matches_source",
        "hal_rate_mismatch",
        "not_applicable",
    )

    /**
     * Generates a sanitized local diagnostic snapshot only if the playback occurrence
     * remains strictly identical before and after report generation (discards mid-export changes).
     */
    fun createLocalReportIfStable(
        observation: AudioSignalObservation,
        nowElapsedMs: Long,
        visibleQueueEntryId: String?,
        visibleTrackId: String?,
        visibleSourceId: String?,
        occurrenceBefore: SignalTruthPlaybackOccurrence,
        readCurrentOccurrence: () -> SignalTruthPlaybackOccurrence,
        remoteSourceDeliveryKind: String? = null,
        halOutputAssessmentToken: String? = null,
    ): String? {
        if (!occurrenceBefore.isBound || readCurrentOccurrence() != occurrenceBefore) return null
        val report = createLocalReport(
            observation = observation,
            nowElapsedMs = nowElapsedMs,
            visibleQueueEntryId = visibleQueueEntryId,
            visibleTrackId = visibleTrackId,
            visibleSourceId = visibleSourceId,
            occurrence = occurrenceBefore,
            remoteSourceDeliveryKind = remoteSourceDeliveryKind,
            halOutputAssessmentToken = halOutputAssessmentToken,
        )
        return report.takeIf { readCurrentOccurrence() == occurrenceBefore }
    }

    fun createLocalReport(
        observation: AudioSignalObservation,
        nowElapsedMs: Long,
        visibleQueueEntryId: String?,
        visibleTrackId: String?,
        visibleSourceId: String?,
        occurrence: SignalTruthPlaybackOccurrence,
        remoteSourceDeliveryKind: String? = null,
        halOutputAssessmentToken: String? = null,
    ): String {
        val safe = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(observation, nowElapsedMs,
            visibleQueueEntryId, visibleTrackId, visibleSourceId, occurrence)
        val local = safe.evidenceEpoch?.endpointId == "local_phone" && nowElapsedMs >= 0L
        val dsp = safe.dspStatus
        fun observed(stage: SignalTruthEvidenceStage) = local &&
            SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(safe, stage, nowElapsedMs)
        fun format(value: SignalFormat?): String {
            val f = value ?: return "unknown"
            val rate = f.sampleRate.takeIf { it in 1..768_000 } ?: return "unknown"
            val bits = f.bitDepth.takeIf { it in 1..64 }?.toString() ?: "unknown"
            val channels = f.channels.takeIf { it in 1..32 }?.toString() ?: "unknown"
            // Never serialize the original codec string, even if it looks like a codec.
            val codec = when (f.codec.takeIf { it.length <= 64 }?.trim()?.lowercase(java.util.Locale.ROOT)) {
                "flac", "audio/flac" -> "FLAC"
                "alac", "audio/alac" -> "ALAC"
                "aiff", "audio/aiff", "audio/x-aiff" -> "AIFF"
                "wav", "audio/wav", "audio/x-wav" -> "WAV"
                "mp3", "audio/mpeg" -> "MP3"
                "aac", "audio/mp4a-latm" -> "AAC"
                "opus", "audio/opus" -> "OPUS"
                "vorbis", "audio/vorbis" -> "VORBIS"
                "pcm", "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le", "audio/raw" -> "PCM"
                else -> "unknown"
            }
            val encodingToken = when (f.pcmEncoding) {
                2 -> "; PCM16_INT"
                21 -> "; PCM24_INT"
                22 -> "; PCM32_INT"
                4 -> "; PCM_FLOAT32"
                else -> ""
            }
            return "$codec; $rate Hz; $bits bit; $channels ch$encodingToken"
        }
        val observedMimeToken = if (local &&
            safe.observedStreamInputMime != null &&
            safe.observedStreamInputMimeEpoch == safe.mediaEpoch
        ) {
            safe.observedStreamInputMime!!.trim().lowercase(java.util.Locale.ROOT)
                .takeIf { it in allowedObservedMimes } ?: "unknown"
        } else "unknown"
        val remoteDeliveryToken = if (local) {
            remoteSourceDeliveryKind?.trim()?.takeIf { it in allowedRemoteDeliveryKinds } ?: "not_applicable"
        } else "unknown"
        val halAssessmentToken = if (local) {
            halOutputAssessmentToken?.trim()?.takeIf { it in allowedHalAssessments } ?: "no_api34_probe"
        } else "not_applicable"
        val pcm = observed(SignalTruthEvidenceStage.PCM_PROCESSOR)
        val sink = observed(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK)
        val effect = observed(SignalTruthEvidenceStage.DSP_APPLIED)
        val post = observed(SignalTruthEvidenceStage.POST_DSP_PCM) && dsp.postDspPcmObserved &&
            dsp.postDspFramesProcessed > 0L
        fun frames(valid: Boolean, count: Long): String =
            if (valid && count > 0L) count.toString() else "unknown"
        val peakValue = when {
            !post -> "unknown"
            dsp.postDspLevelState == SignalLevelState.INVALIDO -> "invalid"
            dsp.postDspLevelState == SignalLevelState.CERO_MEDIDO -> "silence"
            dsp.postDspPeakDbfsDouble?.let { it.isFinite() && it in -1000.0..1000.0 } == true ->
                java.lang.String.format(java.util.Locale.ROOT, "%.2f", dsp.postDspPeakDbfsDouble)
            dsp.postDspPeakSinceEpochDbfs?.let { it.isFinite() && it in -1000f..1000f } == true ->
                java.lang.String.format(java.util.Locale.ROOT, "%.2f", dsp.postDspPeakSinceEpochDbfs)
            else -> "unknown"
        }
        fun fmtDb(valid: Boolean, v: Double?): String =
            if (valid && v != null && v.isFinite() && v in -1000.0..1000.0)
                java.lang.String.format(java.util.Locale.ROOT, "%.2f", v)
            else "unknown"
        val truePeakMode = if (post) dsp.postDspTruePeakMode?.takeIf {
            it in setOf("X4_POLYPHASE", "X2_POLYPHASE", "SAMPLE_PEAK_ONLY")
        } ?: "unknown" else "unknown"
        val truePeakValue = when {
            !post -> "unknown"
            dsp.postDspTruePeakMode == "SAMPLE_PEAK_ONLY" -> "not_measured_sample_peak_only"
            dsp.postDspTruePeakLevelState == SignalLevelState.INVALIDO -> "invalid"
            dsp.postDspTruePeakLevelState == SignalLevelState.CERO_MEDIDO -> "silence"
            else -> fmtDb(true, dsp.postDspTruePeakSegmentDbtp ?: dsp.postDspTruePeakWindowDbtp)
        }
        val loudnessStateToken = if (!post) "SIN_DATOS" else dsp.postDspLoudnessLevelState.name
        val loudnessFinite = post && dsp.postDspLoudnessLevelState == SignalLevelState.VALOR_FINITO
        val lines = listOf(
            "Michi Signal Truth diagnostic v1",
            "scope=local snapshot; no physical DAC measurement",
            "epistemic_class=${safe.epistemicClass.name}",
            "source_declared=${format(safe.sourceFormat.takeIf { local })}",
            "decoded_observed=${format(safe.decodedFormat.takeIf { pcm })}",
            "audiotrack_input_observed=${format(safe.outputConfig.takeIf { sink })}",
            "observed_stream_input_mime=$observedMimeToken",
            "remote_source_delivery=$remoteDeliveryToken",
            "hal_output_assessment=$halAssessmentToken",
            "android_route_observed=${observed(SignalTruthEvidenceStage.ANDROID_ROUTE)}",
            "replaygain_frames=${frames(effect && dsp.replayGainPcmObserved, dsp.replayGainFramesProcessed)}",
            "peq_frames=${frames(effect && dsp.headphonePeqActive, dsp.headphoneFramesProcessed)}",
            "crossfeed_frames=${frames(effect && dsp.crossfeedActive, dsp.crossfeedFramesProcessed)}",
            "post_dsp_frames=${frames(post, dsp.postDspFramesProcessed)}",
            "post_dsp_sample_peak_dbfs=$peakValue",
            "post_dsp_true_peak_dbtp=$truePeakValue",
            "post_dsp_true_peak_mode=$truePeakMode",
            "post_dsp_loudness_state=$loudnessStateToken",
            "post_dsp_lufs_momentary=${fmtDb(loudnessFinite, dsp.postDspMomentaryLufs)}",
            "post_dsp_lufs_short_term=${fmtDb(loudnessFinite, dsp.postDspShortTermLufs)}",
            "post_dsp_lufs_integrated=${fmtDb(loudnessFinite, dsp.postDspIntegratedLufs)}",
            "post_dsp_measurement_coverage=${if (post) dsp.postDspMeasurementCoverage.name else "NONE"}",
            "post_dsp_nonfinite_samples=${if (post && dsp.postDspNonFiniteSamples >= 0L) dsp.postDspNonFiniteSamples.toString() else "unknown"}",
            "flac_md5_status=${if (local) safe.flacMd5Status.name else "IDLE"}",
            "physical_output=unverified",
            "rtp_receiver_jitter=not_observed_from_mobile",
        )
        return lines.joinToString("\n", postfix = "\n") { SignalTruthDiagnosticsRedactor.redactLine(it) }
    }
}
