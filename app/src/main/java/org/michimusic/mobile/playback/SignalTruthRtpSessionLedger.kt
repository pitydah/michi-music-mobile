package org.michimusic.mobile.playback

enum class RtpEvidenceLiveness { OBSERVED, STALE, UNKNOWN }

data class RtpSenderTelemetrySample(
    val sessionId: String,
    val senderGeneration: Long,
    val ssrc: Long,
    val packetsSent: Long,
    val lastPacketElapsedMs: Long,
    val isActive: Boolean,
)

data class RemoteReceiverAckReceipt(
    val sessionId: String,
    val occurrenceId: Long,
    val ssrc: Long,
    val packetsReceived: Long,
    val decodedSampleRate: Int,
    val receivedAtLocalElapsedMs: Long,
    val authenticatedBySessionToken: Boolean,
)

data class RtpTruthEvaluation(
    val senderLiveness: RtpEvidenceLiveness,
    val receiverLiveness: RtpEvidenceLiveness,
    val remoteDacLiveness: RtpEvidenceLiveness,
    val senderSummary: String,
    val receiverSummary: String,
)

internal object SignalTruthRtpSessionLedger {
    const val DEFAULT_TTL_MS: Long = 3_000L

    fun evaluate(
        destination: SignalDestination,
        activeSessionId: String?,
        activeSenderGeneration: Long,
        activeSsrc: Long?,
        activeOccurrenceId: Long,
        senderSample: RtpSenderTelemetrySample?,
        receiverAck: RemoteReceiverAckReceipt?,
        nowElapsedMs: Long,
        ttlMs: Long = DEFAULT_TTL_MS,
    ): RtpTruthEvaluation {
        if (destination != SignalDestination.MICHI_STREAM || activeSessionId.isNullOrBlank() || activeSenderGeneration <= 0L) {
            return RtpTruthEvaluation(
                RtpEvidenceLiveness.UNKNOWN, RtpEvidenceLiveness.UNKNOWN, RtpEvidenceLiveness.UNKNOWN,
                "Sin sesión RTP activa", "Receptor y DAC remoto no verificados",
            )
        }
        val senderMatches = senderSample != null && senderSample.isActive &&
            senderSample.sessionId == activeSessionId && senderSample.senderGeneration == activeSenderGeneration &&
            (activeSsrc == null || senderSample.ssrc == activeSsrc) &&
            senderSample.packetsSent > 0L && senderSample.lastPacketElapsedMs > 0L
        val senderAge = if (senderMatches) nowElapsedMs - senderSample!!.lastPacketElapsedMs else Long.MAX_VALUE
        val senderLiveness = when {
            !senderMatches || senderAge < 0L -> RtpEvidenceLiveness.UNKNOWN
            senderAge <= ttlMs -> RtpEvidenceLiveness.OBSERVED
            else -> RtpEvidenceLiveness.STALE
        }
        val ackMatches = receiverAck != null && receiverAck.authenticatedBySessionToken &&
            receiverAck.sessionId == activeSessionId && receiverAck.occurrenceId == activeOccurrenceId &&
            (activeSsrc == null || receiverAck.ssrc == activeSsrc) &&
            receiverAck.packetsReceived > 0L && receiverAck.receivedAtLocalElapsedMs > 0L
        val ackAge = if (ackMatches) nowElapsedMs - receiverAck!!.receivedAtLocalElapsedMs else Long.MAX_VALUE
        val receiverLiveness = when {
            !ackMatches || ackAge < 0L -> RtpEvidenceLiveness.UNKNOWN
            ackAge <= ttlMs -> RtpEvidenceLiveness.OBSERVED
            else -> RtpEvidenceLiveness.STALE
        }
        val senderSummary = when (senderLiveness) {
            RtpEvidenceLiveness.OBSERVED -> "UDP enviado desde teléfono · ${senderSample!!.packetsSent} paq."
            RtpEvidenceLiveness.STALE -> "Último envío UDP hace ${senderAge / 1000L} s (caducado)"
            RtpEvidenceLiveness.UNKNOWN -> "RTP configurado · envío UDP no observado"
        }
        val receiverSummary = when (receiverLiveness) {
            RtpEvidenceLiveness.OBSERVED -> "Receptor confirmó ${receiverAck!!.packetsReceived} paq. (${receiverAck.decodedSampleRate} Hz); DAC remoto no verificable"
            RtpEvidenceLiveness.STALE -> "ACK remoto caducado (${ackAge / 1000L} s)"
            RtpEvidenceLiveness.UNKNOWN -> "Sin ACK autenticado del receptor; recepción y DAC remoto sin verificar"
        }
        return RtpTruthEvaluation(senderLiveness, receiverLiveness, RtpEvidenceLiveness.UNKNOWN, senderSummary, receiverSummary)
    }
}
