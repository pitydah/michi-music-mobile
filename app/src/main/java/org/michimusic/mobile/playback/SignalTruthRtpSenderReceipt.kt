package org.michimusic.mobile.playback

import org.michimusic.core.models.EvidenceAuthority
import org.michimusic.core.models.EvidenceState
import org.michimusic.core.models.SignalTruthEpoch
import org.michimusic.core.models.SignalTruthReceipt
import org.michimusic.core.models.SignalTruthEvidencePolicy
import org.michimusic.core.models.SignalTruthEvidenceStage

/** A successful UDP send is observable only on the mobile sender.
 * It is NOT a ReceiverLite delivery acknowledgement or physical DAC observation.
 * Session identity must come from the live receiver session, never cached metrics.
 */
internal object SignalTruthRtpSenderReceipt {
    fun isValid(destination: SignalDestination, sessionId: String?, packetsSent: Long, senderActive: Boolean): Boolean =
        destination == SignalDestination.MICHI_STREAM && senderActive &&
            !sessionId.isNullOrBlank() && packetsSent > 0L

    /** A single owner-bound sender snapshot, not remote receiving or DAC proof.
     * Double-check monotonic generation around the snapshot to reject ABA.
     */
    fun isBoundToActiveSender(
        sessionBefore: String?, sessionAfter: String?,
        generationBefore: Long, generationAfter: Long,
        ssrcBefore: Long?, ssrcAfter: Long?,
        metrics: org.michimusic.link.rtp.RtpMetrics?,
    ): Boolean = !sessionBefore.isNullOrBlank() && sessionBefore == sessionAfter &&
        generationBefore > 0L && generationBefore == generationAfter &&
        ssrcBefore != null && ssrcBefore == ssrcAfter &&
        metrics?.isActive == true && metrics.senderGeneration == generationBefore &&
        metrics.ssrc == ssrcBefore

    /** Transport-session-only v1 observation. This epoch is intentionally not a
     * song queue entry: sent packets are not proof of a particular track, of
     * receiver delivery or of a remote DAC. Freshness comes from socket.send.
     */
    fun verifiedSenderReceipt(
        destination: SignalDestination,
        endpointId: String,
        sessionBefore: String?, sessionAfter: String?,
        generationBefore: Long, generationAfter: Long,
        ssrcBefore: Long?, ssrcAfter: Long?,
        metrics: org.michimusic.link.rtp.RtpMetrics?,
        nowElapsedMs: Long,
    ): SignalTruthReceipt? {
        if (destination != SignalDestination.MICHI_STREAM || endpointId.isBlank() ||
            !isBoundToActiveSender(sessionBefore, sessionAfter,
                generationBefore, generationAfter, ssrcBefore, ssrcAfter, metrics) ||
            metrics == null || metrics.packetsSent <= 0L || nowElapsedMs < 0L
        ) return null
        val age = metrics.lastSentPacketAgeMs ?: return null
        if (age < 0L || age >= 3_000L || age > nowElapsedMs) return null
        val observed = nowElapsedMs - age
        val expiry = observed + 3_000L
        if (expiry < observed) return null
        val epoch = SignalTruthEpoch(
            playbackSessionId = sessionBefore!!,
            trackGeneration = generationBefore,
            decoderGeneration = 0L,
            audioTrackGeneration = 0L,
            routeGeneration = 0L,
            endpointId = endpointId,
            mediaEpoch = generationBefore,
            sourceId = "transport:rtp_sender",
            queueEntryId = "sender-lease:$generationBefore",
            rtpSenderGeneration = generationBefore,
            rtpSsrc = ssrcBefore,
            transportSessionId = sessionBefore,
        )
        val receipt = SignalTruthReceipt(
            epoch, SignalTruthEvidenceStage.RTP_SENDER, EvidenceAuthority.RTP_SENDER,
            EvidenceState.OBSERVED, observed, expiry,
            "UDP packet send confirmed by local socket; session aggregate only",
        )
        return receipt.takeIf { SignalTruthEvidencePolicy.isObserved(it, epoch, nowElapsedMs) }
    }
}
