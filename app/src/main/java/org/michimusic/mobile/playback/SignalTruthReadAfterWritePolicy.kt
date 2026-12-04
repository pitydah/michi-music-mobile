package org.michimusic.mobile.playback

/**
 * R27.5-C (ST-UX-KC-07, DT-AUD-011/016/022/029):
 * Máquina uniforme read-after-write para los 4 editores canónicos existentes
 * (ReplayGain/Preamp, PEQ/OPRA, Modo de Audio y USB Mixer) sin duplicar stores ni editores Aero.
 */
enum class SignalTruthEditorKind {
    REPLAY_GAIN_OR_PREAMP,
    HEADPHONE_PEQ_OR_OPRA,
    AUDIO_PROCESSING_MODE,
    USB_MIXER_OR_TIER2,
}

enum class SignalTruthControlFeedbackState {
    IDLE,
    CONFIGURED_LOCAL,
    PCM_PENDING,
    APPLIED_CAUSAL,
    APPLIED_HAL_REQUESTED_NOT_PHYSICAL_DAC,
    REVOKED_CONTEXT_CHANGED,
    REJECTED_OR_UNAVAILABLE,
}

data class ControlFeedbackContext(
    val isLocalPhoneOwner: Boolean,
    val ownerRevision: Long,
    val serviceSessionId: String,
    val mediaEpoch: Long,
    val routeGeneration: Long,
)

data class ControlWriteTicket(
    val editorKind: SignalTruthEditorKind,
    val capturedContext: ControlFeedbackContext,
    val requestedRevision: Long,
    val requestedAudioTrackGeneration: Long = 0L,
    val requestedSampleRateHz: Int? = null,
)

data class ControlReadbackEvidence(
    val engineAcceptedConfig: Boolean,
    val appliedRevision: Long = -1L,
    val framesProcessedInEpoch: Long = 0L,
    val hasFreshPcmReceipt: Boolean = false,
    val halReadbackMatchesRequest: Boolean = false,
    val observedAudioTrackGeneration: Long = 0L,
    val observedAudioTrackSampleRateHz: Int? = null,
)

data class ControlFeedbackProjection(
    val state: SignalTruthControlFeedbackState,
    val statusLabel: String,
)

object SignalTruthReadAfterWritePolicy {

    fun evaluate(
        ticket: ControlWriteTicket?,
        liveContext: ControlFeedbackContext,
        evidence: ControlReadbackEvidence,
    ): ControlFeedbackProjection {
        if (ticket == null) {
            return ControlFeedbackProjection(SignalTruthControlFeedbackState.IDLE, "")
        }
        if (!liveContext.isLocalPhoneOwner || !contextMatches(ticket.capturedContext, liveContext)) {
            return ControlFeedbackProjection(
                state = SignalTruthControlFeedbackState.REVOKED_CONTEXT_CHANGED,
                statusLabel = "",
            )
        }
        if (ticket.requestedRevision < 0L || ticket.capturedContext.ownerRevision < 0L ||
            ticket.capturedContext.routeGeneration < 0L || ticket.capturedContext.mediaEpoch < 0L ||
            ticket.capturedContext.serviceSessionId.isBlank()
        ) {
            return ControlFeedbackProjection(
                state = SignalTruthControlFeedbackState.REJECTED_OR_UNAVAILABLE,
                statusLabel = "Cambio sin revisión o sesión verificable.",
            )
        }
        if (!evidence.engineAcceptedConfig) {
            return ControlFeedbackProjection(
                state = SignalTruthControlFeedbackState.REJECTED_OR_UNAVAILABLE,
                statusLabel = "Cambio rechazado o no disponible en esta ruta.",
            )
        }
        return when (ticket.editorKind) {
            SignalTruthEditorKind.USB_MIXER_OR_TIER2 -> {
                val rateMatches = ticket.requestedSampleRateHz == null ||
                    evidence.observedAudioTrackSampleRateHz == ticket.requestedSampleRateHz
                val newTrackOpened = evidence.observedAudioTrackGeneration > ticket.requestedAudioTrackGeneration
                if (evidence.halReadbackMatchesRequest && newTrackOpened && rateMatches) {
                    ControlFeedbackProjection(
                        state = SignalTruthControlFeedbackState.APPLIED_HAL_REQUESTED_NOT_PHYSICAL_DAC,
                        statusLabel = "Preferencia HAL confirmada en AudioTrack (no certifica silicio DAC).",
                    )
                } else {
                    ControlFeedbackProjection(
                        state = SignalTruthControlFeedbackState.CONFIGURED_LOCAL,
                        statusLabel = "Preferencia HAL solicitada; esperando nueva generación de AudioTrack.",
                    )
                }
            }
            SignalTruthEditorKind.REPLAY_GAIN_OR_PREAMP,
            SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA,
            SignalTruthEditorKind.AUDIO_PROCESSING_MODE -> {
                val applied = evidence.hasFreshPcmReceipt &&
                    evidence.appliedRevision == ticket.requestedRevision &&
                    evidence.framesProcessedInEpoch > 0L
                if (applied) {
                    ControlFeedbackProjection(
                        state = SignalTruthControlFeedbackState.APPLIED_CAUSAL,
                        statusLabel = "Aplicado en PCM local (rev ${ticket.requestedRevision}).",
                    )
                } else {
                    ControlFeedbackProjection(
                        state = SignalTruthControlFeedbackState.PCM_PENDING,
                        statusLabel = "Guardado en motor; esperando muestras PCM.",
                    )
                }
            }
        }
    }

    private fun contextMatches(a: ControlFeedbackContext, b: ControlFeedbackContext): Boolean =
        a.isLocalPhoneOwner == b.isLocalPhoneOwner &&
            a.ownerRevision == b.ownerRevision &&
            a.serviceSessionId == b.serviceSessionId &&
            a.mediaEpoch == b.mediaEpoch &&
            a.routeGeneration == b.routeGeneration
}
