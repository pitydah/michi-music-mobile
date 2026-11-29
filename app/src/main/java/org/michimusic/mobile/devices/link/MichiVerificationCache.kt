package org.michimusic.mobile.devices.link

import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong
import org.michimusic.core.models.DiscoveredPeer

/**
 * MIM06-01: evidence belongs to one observed endpoint/context, never to a
 * bare Michi ID. The same identity can legitimately appear on IPv4, IPv6,
 * HTTP and HTTPS endpoints; a verification for one of them is not proof for
 * another.
 */
internal data class MichiVerificationContext(
    val michiId: String,
    val scheme: String,
    val host: String,
    val port: Int,
    val networkGeneration: Long,
    val serverBootIdHint: String,
    val publicKeyHint: String,
) {
    val key: String
        get() = listOf(
            michiId, scheme, host, port.toString(), networkGeneration.toString(),
            serverBootIdHint, publicKeyHint,
        ).joinToString("|")

    companion object {
        fun from(peer: DiscoveredPeer, networkGeneration: Long = 0L): MichiVerificationContext? {
            if (peer.michiId.isBlank() || peer.ip.isBlank()) return null
            return MichiVerificationContext(
                michiId = peer.michiId,
                scheme = if (peer.transport.equals("https", ignoreCase = true)) "https" else "http",
                host = peer.ip,
                port = peer.port,
                networkGeneration = networkGeneration,
                serverBootIdHint = peer.serverBootId,
                publicKeyHint = peer.publicKeyHint,
            )
        }
    }
}

internal enum class MichiVerificationPhase {
    IN_PROGRESS,
    VERIFIED,
    MISMATCH,
    FAILED,
}

internal data class MichiVerificationEntry(
    val context: MichiVerificationContext,
    val phase: MichiVerificationPhase,
    val requestId: Long,
    val observedAtMs: Long,
    val completedAtMs: Long = 0L,
    val result: MichiIdentityVerification? = null,
    val attempts: Int = 0,
    val retryAtMs: Long = 0L,
)

internal data class MichiVerificationRequest(
    val context: MichiVerificationContext,
    val requestId: Long,
)

/** One completed evidence row for exactly one observed context. */
internal data class MichiEndpointEvidence(
    val context: MichiVerificationContext,
    val result: MichiIdentityVerification,
    val completedAtMs: Long,
)

/**
 * Bounded, monotonic cache for endpoint evidence.
 *
 * - A missing peer never erases a valid entry before TTL.
 * - Only the request token that currently owns a context may complete it.
 * - A transient failure leaves the context in bounded backoff instead of
 *   scheduling a new request on every discovery emission (429/network loop).
 * - A request cap bounds a hostile LAN with many endpoints.
 */
internal class MichiVerificationCache(
    private val ttlMs: Long = 90_000L,
    private val maxEntries: Int = 256,
    private val maxRequestsPerPass: Int = 4,
    private val baseBackoffMs: Long = 500L,
    private val maxBackoffMs: Long = 30_000L,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val nextRequest = AtomicLong(0L)
    private val entries = LinkedHashMap<String, MichiVerificationEntry>()

    /**
     * Register observed contexts and return the bounded set that needs a new
     * verification. In-flight entries and backoff entries are not duplicated.
     */
    @Synchronized
    fun observe(
        peers: List<DiscoveredPeer>,
        networkGeneration: Long = 0L,
        now: Long = clock(),
    ): List<MichiVerificationRequest> {
        prune(now)
        val currentKeys = peers.mapNotNull {
            MichiVerificationContext.from(it, networkGeneration)
        }.associateBy { it.key }

        // A request whose endpoint disappeared cannot publish later. A completed
        // entry remains available until TTL because another surface may still
        // need its evidence.
        entries.entries.removeIf { (key, entry) ->
            entry.phase == MichiVerificationPhase.IN_PROGRESS && key !in currentKeys
        }

        val requests = mutableListOf<MichiVerificationRequest>()
        val alreadyInFlight = entries.values.count { it.phase == MichiVerificationPhase.IN_PROGRESS }
        currentKeys.values.forEach { context ->
            if (alreadyInFlight + requests.size >= maxRequestsPerPass) return@forEach
            val existing = entries[context.key]
            when {
                existing == null -> {
                    requests += schedule(context, now)
                }
                existing.context != context -> {
                    // Key includes every context field; this is a defensive
                    // fail-closed branch for a malformed caller.
                    requests += schedule(context, now)
                }
                existing.phase == MichiVerificationPhase.IN_PROGRESS -> {
                    entries[context.key] = existing.copy(observedAtMs = now)
                }
                existing.phase == MichiVerificationPhase.FAILED -> {
                    if (now >= existing.retryAtMs) {
                        requests += schedule(context, now, attempts = existing.attempts)
                    } else {
                        entries[context.key] = existing.copy(observedAtMs = now)
                    }
                }
                now - existing.completedAtMs > ttlMs -> {
                    requests += schedule(context, now)
                }
                else -> {
                    entries[context.key] = existing.copy(observedAtMs = now)
                }
            }
        }

        while (entries.size > maxEntries) {
            val oldest = entries.minByOrNull { it.value.observedAtMs }?.key ?: break
            entries.remove(oldest)
        }
        return requests
    }

    /** Accept a response only if its request token still owns the context. */
    @Synchronized
    fun complete(
        request: MichiVerificationRequest,
        result: MichiIdentityVerification?,
        now: Long = clock(),
    ): Boolean {
        val current = entries[request.context.key] ?: return false
        if (current.phase != MichiVerificationPhase.IN_PROGRESS ||
            current.requestId != request.requestId
        ) return false
        if (now - current.observedAtMs > ttlMs) {
            entries.remove(request.context.key)
            return false
        }
        if (result == null) {
            // A transient failure is not a verdict. Retry with bounded
            // exponential backoff; never create a hot request loop.
            val attempts = (current.attempts + 1).coerceAtMost(8)
            entries[request.context.key] = current.copy(
                phase = MichiVerificationPhase.FAILED,
                observedAtMs = now,
                completedAtMs = now,
                attempts = attempts,
                retryAtMs = now + backoff(attempts),
            )
            return true
        }
        entries[request.context.key] = current.copy(
            phase = if (result is MichiIdentityVerification.Mismatch) {
                MichiVerificationPhase.MISMATCH
            } else {
                MichiVerificationPhase.VERIFIED
            },
            completedAtMs = now,
            observedAtMs = now,
            result = result,
            attempts = 0,
            retryAtMs = 0L,
        )
        return true
    }

    /** Exact endpoint evidence; never collapses multiple endpoints by michiId. */
    @Synchronized
    fun snapshot(
        peers: List<DiscoveredPeer>,
        networkGeneration: Long = 0L,
        now: Long = clock(),
    ): List<MichiEndpointEvidence> {
        prune(now)
        val result = mutableListOf<MichiEndpointEvidence>()
        peers.mapNotNull { MichiVerificationContext.from(it, networkGeneration) }.forEach { context ->
            val entry = entries[context.key] ?: return@forEach
            if (entry.phase != MichiVerificationPhase.VERIFIED &&
                entry.phase != MichiVerificationPhase.MISMATCH
            ) return@forEach
            if (now - entry.completedAtMs > ttlMs) return@forEach
            val value = entry.result ?: return@forEach
            result += MichiEndpointEvidence(context, value, entry.completedAtMs)
        }
        return result
    }

    /** Test/UI convenience only for a single entity projection; never used to authorize. */
    @Synchronized
    fun entitySnapshot(
        peers: List<DiscoveredPeer>,
        networkGeneration: Long = 0L,
        now: Long = clock(),
    ): Map<String, MichiIdentityVerification> {
        val result = LinkedHashMap<String, MichiIdentityVerification>()
        snapshot(peers, networkGeneration, now).forEach { evidence ->
            val previous = result[evidence.context.michiId]
            if (previous !is MichiIdentityVerification.Verified ||
                evidence.result is MichiIdentityVerification.Verified
            ) {
                result[evidence.context.michiId] = evidence.result
            }
        }
        return result
    }

    /** Cancellation: late responses can no longer complete any in-flight context. */
    @Synchronized
    fun cancelInFlight() {
        entries.entries.removeIf { it.value.phase == MichiVerificationPhase.IN_PROGRESS }
    }

    @Synchronized
    fun invalidateAll() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size

    private fun schedule(
        context: MichiVerificationContext,
        now: Long,
        attempts: Int = 0,
    ): MichiVerificationRequest {
        val requestId = nextRequest.incrementAndGet()
        entries[context.key] = MichiVerificationEntry(
            context = context,
            phase = MichiVerificationPhase.IN_PROGRESS,
            requestId = requestId,
            observedAtMs = now,
            attempts = attempts,
        )
        return MichiVerificationRequest(context, requestId)
    }

    private fun backoff(attempts: Int): Long {
        val shift = (attempts - 1).coerceIn(0, 10)
        return (baseBackoffMs shl shift).coerceAtMost(maxBackoffMs)
    }

    private fun prune(now: Long) {
        entries.entries.removeIf { (_, entry) ->
            when (entry.phase) {
                MichiVerificationPhase.IN_PROGRESS -> false
                MichiVerificationPhase.FAILED ->
                    now - entry.completedAtMs > maxBackoffMs
                else -> now - entry.completedAtMs > ttlMs
            }
        }
    }
}
