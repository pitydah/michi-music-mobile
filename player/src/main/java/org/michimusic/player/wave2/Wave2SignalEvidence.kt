package org.michimusic.player.wave2

/** Four independent facts. No constructor ever derives VERIFIED from CONFIGURED. */
enum class Wave2EvidenceLevel { REQUESTED, CONFIGURED, OBSERVED, VERIFIED, UNAVAILABLE }

data class Wave2AudioBackendEvidence(
    val backend: AudioBackend?,
    val level: Wave2EvidenceLevel,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val deviceLabel: String? = null,
    val generation: Long = 0L,
    val observedAtMs: Long? = null,
    val verificationId: String? = null,
) {
    init {
        require(generation >= 0L)
        if (sampleRateHz != null) require(sampleRateHz > 0)
        if (bitDepth != null) require(bitDepth in setOf(16, 24, 32))
        if (level == Wave2EvidenceLevel.VERIFIED) {
            require(!verificationId.isNullOrBlank()) { "Verification requires a trace ID" }
            require(observedAtMs != null && observedAtMs > 0L) { "Verification requires freshness" }
        }
    }

    val bitPerfectClaimAllowed: Boolean
        get() = false // Wave 2 ADR has not yet authorized any bit-perfect certification claim.
}

object Wave2SignalTruthPresentation {
    fun explain(state: Wave2BackendTransitionState): String = when (state.phase) {
        Wave2BackendPhase.IDLE -> "Motor de audio no observado por Wave 2"
        Wave2BackendPhase.REJECTED -> "Solicitud no aplicada: ${state.reason ?: "restricción de seguridad"}"
        Wave2BackendPhase.PREPARING -> "Preparando nueva salida sin reproducción"
        Wave2BackendPhase.HANDOFF -> "Transición de salida en curso"
        Wave2BackendPhase.VERIFYING -> "Comprobando salida efectiva"
        Wave2BackendPhase.ACTIVE -> "Backend observado: ${state.effective ?: "desconocido"}; integridad PCM no certificada"
        Wave2BackendPhase.ROLLBACK -> "Se restauró la salida anterior; revisar estado"
        Wave2BackendPhase.SAFE_PAUSED -> "Salida no verificada; reanudación manual necesaria"
    }
}
