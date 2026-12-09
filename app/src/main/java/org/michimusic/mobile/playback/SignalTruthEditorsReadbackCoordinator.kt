package org.michimusic.mobile.playback

/**
 * R27.5-WIRED-C / BLOQUE-15 (ST-UX-KC-07, P1-06):
 * Coordinador stateful y thread-safe de tickets read-after-write para los 4 editores canonicos
 * de Signal Truth (ReplayGain/Preamp, Headphone PEQ/OPRA, AudioProcessingMode y USB Mixer/Tier 2).
 * No crea stores ni editores paralelos: solo rastrea tickets por editor y delega toda decision
 * epistemologica en SignalTruthReadAfterWritePolicy.
 */
class SignalTruthEditorsReadbackCoordinator {
    private val activeTickets = LinkedHashMap<SignalTruthEditorKind, ControlWriteTicket>()
    private val sliderDragging = HashSet<SignalTruthEditorKind>()

    @Synchronized
    fun onSliderDragStateChanged(editorKind: SignalTruthEditorKind, isDragging: Boolean) {
        if (isDragging) {
            sliderDragging.add(editorKind)
            activeTickets.remove(editorKind)
        } else {
            sliderDragging.remove(editorKind)
        }
    }

    @Synchronized
    fun recordCommittedWrite(
        editorKind: SignalTruthEditorKind,
        context: ControlFeedbackContext,
        requestedRevision: Long,
        requestedAudioTrackGeneration: Long = 0L,
        requestedSampleRateHz: Int? = null,
    ): ControlWriteTicket? {
        sliderDragging.remove(editorKind)
        if (!context.isLocalPhoneOwner || requestedRevision < 0L ||
            context.ownerRevision < 0L || context.routeGeneration < 0L ||
            context.mediaEpoch < 0L || context.serviceSessionId.isBlank()) {
            activeTickets.remove(editorKind)
            return null
        }
        val ticket = ControlWriteTicket(
            editorKind = editorKind,
            capturedContext = context,
            requestedRevision = requestedRevision,
            requestedAudioTrackGeneration = requestedAudioTrackGeneration,
            requestedSampleRateHz = requestedSampleRateHz,
        )
        activeTickets[editorKind] = ticket
        return ticket
    }

    @Synchronized
    fun clearEditor(editorKind: SignalTruthEditorKind) {
        sliderDragging.remove(editorKind)
        activeTickets.remove(editorKind)
    }

    @Synchronized
    fun revokeAllOnSheetExitOrContextLoss() {
        sliderDragging.clear()
        activeTickets.clear()
    }

    @Synchronized
    fun projectForEditor(
        editorKind: SignalTruthEditorKind,
        liveContext: ControlFeedbackContext,
        evidence: ControlReadbackEvidence,
    ): ControlFeedbackProjection {
        if (editorKind in sliderDragging) {
            return ControlFeedbackProjection(
                state = SignalTruthControlFeedbackState.IDLE,
                statusLabel = "Ajustando valor; aún no confirmado por el motor.",
            )
        }
        val ticket = activeTickets[editorKind]
        val projection = SignalTruthReadAfterWritePolicy.evaluate(ticket, liveContext, evidence)
        if (projection.state == SignalTruthControlFeedbackState.REVOKED_CONTEXT_CHANGED) {
            activeTickets.remove(editorKind)
        }
        return projection
    }

    @Synchronized
    fun projectAll(
        liveContext: ControlFeedbackContext,
        evidenceByEditor: Map<SignalTruthEditorKind, ControlReadbackEvidence>,
    ): Map<SignalTruthEditorKind, ControlFeedbackProjection> {
        val out = LinkedHashMap<SignalTruthEditorKind, ControlFeedbackProjection>()
        for (kind in SignalTruthEditorKind.values()) {
            val ev = evidenceByEditor[kind] ?: ControlReadbackEvidence(engineAcceptedConfig = false)
            out[kind] = projectForEditor(kind, liveContext, ev)
        }
        return out
    }
}
