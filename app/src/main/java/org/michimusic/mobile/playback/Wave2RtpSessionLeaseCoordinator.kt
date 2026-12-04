package org.michimusic.mobile.playback

/** One bounded local-owner RTP session; no proof of remote delivery. */
data class RtpLeaseBinding(
    val receiverSessionId: String,
    val senderGeneration: Long,
    val ownerEpoch: Long,
    val endpointId: String,
) {
    fun valid(): Boolean = receiverSessionId.isNotBlank() && senderGeneration > 0L &&
        ownerEpoch > 0L && endpointId.isNotBlank() && endpointId != "local_phone"
}

data class RtpActiveNetwork(val identity: String, val wifi: Boolean) {
    fun valid(): Boolean = identity.isNotBlank()
}

enum class RtpLeaseResult {
    ACTIVE, INACTIVE, NO_WIFI_REQUIRED, NETWORK_CHANGED_REQUIRES_SAFE_PAUSE, NETWORK_OUTAGE_REQUIRES_SAFE_PAUSE,
    BINDING_CHANGED, LOCK_ACQUIRE_FAILED, CLOSED
}

interface RtpWifiLockPort {
    /** A false result must mean there is no held Android lock. */
    fun acquire(): Boolean
    fun release()
}

/**
 * Pure, independent lease enforcement; does NOT authorize a playback handoff.
 * All caller actions remain under PlaybackSessionManager's existing owner/epoch fence.
 */
class Wave2RtpSessionLeaseCoordinator(private val lock: RtpWifiLockPort) {
    private val policy = Wave2RtpWifiLockLeasePolicy()
    private var currentBinding: RtpLeaseBinding? = null
    private var initialNetwork: RtpActiveNetwork? = null
    private var closed = false
    private var outageSinceElapsedMs: Long? = null

    @Synchronized fun begin(binding: RtpLeaseBinding, network: RtpActiveNetwork?) {
        releaseInternal()
        if (closed || !binding.valid()) return
        currentBinding = binding
        initialNetwork = network?.takeIf { it.valid() }
    }

    @Synchronized fun reconcile(
        binding: RtpLeaseBinding?,
        network: RtpActiveNetwork?,
        isSending: Boolean,
        isPlaying: Boolean,
        nowElapsedMs: Long,
    ): RtpLeaseResult {
        if (closed) return RtpLeaseResult.CLOSED
        val pinned = currentBinding ?: return RtpLeaseResult.INACTIVE
        if (binding == null || binding != pinned || !binding.valid()) {
            releaseInternal()
            return RtpLeaseResult.BINDING_CHANGED
        }
        val liveNetwork = network?.takeIf { it.valid() }
        // Both first acquisition and any later roam are explicit events; no silent RTP rebind.
        if (initialNetwork != null && liveNetwork != null && initialNetwork != liveNetwork) {
            releaseInternal()
            return RtpLeaseResult.NETWORK_CHANGED_REQUIRES_SAFE_PAUSE
        }
        if (initialNetwork == null && liveNetwork != null && isSending) {
            releaseInternal()
            return RtpLeaseResult.NETWORK_CHANGED_REQUIRES_SAFE_PAUSE
        }
        if (liveNetwork == null && isSending && isPlaying) {
            val since = outageSinceElapsedMs ?: nowElapsedMs.also { outageSinceElapsedMs = it }
            if (nowElapsedMs < since || nowElapsedMs - since >= 15_000L) {
                releaseInternal()
                return RtpLeaseResult.NETWORK_OUTAGE_REQUIRES_SAFE_PAUSE
            }
        } else if (liveNetwork != null) outageSinceElapsedMs = null
        val transition = policy.reconcile(
            isRtpOwnerActive = true,
            isStreamingActively = isSending && isPlaying,
            hasActiveNetwork = liveNetwork != null && liveNetwork.wifi,
            serviceAlive = true,
            nowElapsedMs = nowElapsedMs,
        )
        if (transition == WifiLockTransition.RELEASE) lock.release()
        if (transition == WifiLockTransition.ACQUIRE) {
            if (!runCatching { lock.acquire() }.getOrDefault(false)) {
                // The policy's internal held bit must never outlive a failed Android acquire.
                policy.forceReleaseOnDestroy()
                runCatching { lock.release() }
                return RtpLeaseResult.LOCK_ACQUIRE_FAILED
            }
        }
        return when {
            !isSending || !isPlaying -> RtpLeaseResult.INACTIVE
            liveNetwork?.wifi == true -> RtpLeaseResult.ACTIVE
            else -> RtpLeaseResult.NO_WIFI_REQUIRED
        }
    }

    @Synchronized fun end() { releaseInternal() }

    @Synchronized fun close() {
        releaseInternal()
        closed = true
    }

    private fun releaseInternal() {
        policy.forceReleaseOnDestroy()
        runCatching { lock.release() }
        currentBinding = null
        initialNetwork = null
        outageSinceElapsedMs = null
    }
}
