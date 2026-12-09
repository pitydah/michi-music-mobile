package org.michimusic.mobile.playback

/**
 * R27.5-B (DT-AUD-012/024, R27.1-CRIT #9):
 * 1. Política de admisión estricta de ACKs remotos RTP ligada al estado vigente del árbitro único.
 * 2. Máquina de estados idempotente para WifiLock con presupuesto energético acotado.
 */
enum class RtpAckAdmissionOutcome {
    ACCEPTED_FRESH,
    REJECTED_OWNER_NOT_RTP,
    REJECTED_UNAUTHENTICATED,
    REJECTED_SESSION_OR_OCCURRENCE_MISMATCH,
    REJECTED_GENERATION_OR_SSRC_MISMATCH,
    REJECTED_EXPIRED_OR_CLOCK_REGRESSED,
}

data class ActiveRtpSessionBinding(
    val isRtpOwnerActive: Boolean,
    val sessionId: String,
    val occurrenceId: Long,
    val senderGeneration: Long,
    val expectedSsrc: Long?,
)

data class IncomingRtpAckCandidate(
    val sessionId: String,
    val occurrenceId: Long,
    val senderGeneration: Long,
    val ssrc: Long,
    val authenticatedByHmac: Boolean,
    val receivedAtLocalElapsedMs: Long,
)

object Wave2RtpNetworkAndAckPolicy {
    const val DEFAULT_ACK_TTL_MS: Long = 3_000L

    fun evaluateIncomingAck(
        binding: ActiveRtpSessionBinding,
        candidate: IncomingRtpAckCandidate,
        nowElapsedMs: Long,
        ttlMs: Long = DEFAULT_ACK_TTL_MS,
    ): RtpAckAdmissionOutcome {
        if (!binding.isRtpOwnerActive || binding.sessionId.isBlank() || binding.senderGeneration <= 0L || binding.occurrenceId < 0L) {
            return RtpAckAdmissionOutcome.REJECTED_OWNER_NOT_RTP
        }
        if (!candidate.authenticatedByHmac) {
            return RtpAckAdmissionOutcome.REJECTED_UNAUTHENTICATED
        }
        if (candidate.sessionId != binding.sessionId || candidate.occurrenceId != binding.occurrenceId) {
            return RtpAckAdmissionOutcome.REJECTED_SESSION_OR_OCCURRENCE_MISMATCH
        }
        if (candidate.senderGeneration != binding.senderGeneration ||
            (binding.expectedSsrc != null && candidate.ssrc != binding.expectedSsrc)
        ) {
            return RtpAckAdmissionOutcome.REJECTED_GENERATION_OR_SSRC_MISMATCH
        }
        val ageMs = nowElapsedMs - candidate.receivedAtLocalElapsedMs
        if (candidate.receivedAtLocalElapsedMs < 0L || ttlMs <= 0L || ageMs < 0L || ageMs > ttlMs) {
            return RtpAckAdmissionOutcome.REJECTED_EXPIRED_OR_CLOCK_REGRESSED
        }
        return RtpAckAdmissionOutcome.ACCEPTED_FRESH
    }
}

enum class WifiLockTransition { ACQUIRE, RELEASE, NO_OP }

/**
 * Garantiza que el WifiLock de baja latencia solo esté sostenido mientras Michi Stream RTP
 * transmite activamente, con liberación incondicional e idempotente en pausa, red perdida > 15 s,
 * cambio de destino o destrucción del servicio.
 */
class Wave2RtpWifiLockLeasePolicy(
    private val maxNetworkOutageHoldMs: Long = 15_000L,
) {
    private var held: Boolean = false
    private var outageStartedAtElapsedMs: Long = -1L

    val isHeld: Boolean get() = held

    fun reconcile(
        isRtpOwnerActive: Boolean,
        isStreamingActively: Boolean,
        hasActiveNetwork: Boolean,
        serviceAlive: Boolean,
        nowElapsedMs: Long,
    ): WifiLockTransition {
        val eligible = serviceAlive && isRtpOwnerActive && isStreamingActively && nowElapsedMs >= 0L
        if (!eligible) {
            outageStartedAtElapsedMs = -1L
            return if (held) { held = false; WifiLockTransition.RELEASE } else WifiLockTransition.NO_OP
        }
        if (!hasActiveNetwork) {
            if (outageStartedAtElapsedMs < 0L) outageStartedAtElapsedMs = nowElapsedMs
            val outageMs = nowElapsedMs - outageStartedAtElapsedMs
            if (outageMs < 0L || outageMs >= maxNetworkOutageHoldMs) {
                return if (held) { held = false; WifiLockTransition.RELEASE } else WifiLockTransition.NO_OP
            }
            return WifiLockTransition.NO_OP
        }
        outageStartedAtElapsedMs = -1L
        return if (!held) { held = true; WifiLockTransition.ACQUIRE } else WifiLockTransition.NO_OP
    }

    fun forceReleaseOnDestroy(): WifiLockTransition {
        outageStartedAtElapsedMs = -1L
        return if (held) { held = false; WifiLockTransition.RELEASE } else WifiLockTransition.NO_OP
    }
}
