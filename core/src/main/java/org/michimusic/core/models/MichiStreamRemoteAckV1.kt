package org.michimusic.core.models

data class MichiStreamRemoteAckV1(
    val protocolVersion: Int = 1,
    val sessionId: String,
    val occurrenceId: Long,
    val ssrc: Long,
    val clientSentElapsedUs: Long,
    val receiverRecvElapsedUs: Long,
    val receiverSentElapsedUs: Long,
    val packetsReceivedTotal: Long,
    val droppedFramesLast30s: Long,
    val jitterBufferFillMs: Int,
    val receiverSampleRateHz: Int,
    val receiverBitDepth: Int,
    val receiverOutputBackend: String,
    val hmacSignatureHex: String,
) {
    fun computeSyncMetrics(clientRecvElapsedUs: Long): Pair<Long, Long> {
        val latencyC2s = receiverRecvElapsedUs - clientSentElapsedUs
        val latencyS2c = clientRecvElapsedUs - receiverSentElapsedUs
        val rttUs = (clientRecvElapsedUs - clientSentElapsedUs) - (receiverSentElapsedUs - receiverRecvElapsedUs)
        val clockOffsetUs = (latencyC2s - latencyS2c) / 2L
        return rttUs.coerceAtLeast(0L) to clockOffsetUs
    }
}
