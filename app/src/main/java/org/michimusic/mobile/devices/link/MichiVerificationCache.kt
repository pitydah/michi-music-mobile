package org.michimusic.mobile.devices.link

import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong
import org.michimusic.core.models.DiscoveredPeer

/**
 * MIM05-02: bounded verification cache keyed by the full discovery context.
 *
 * A successful `/server/info` is evidence for an observed Michi ID + endpoint +
 * announced boot/public-key context, not for every future endpoint. Entries keep
 * their state across discovery emissions; a missing peer never erases a valid
 * entry before TTL. Only the matching request token may complete an entry, so a
 * late response from an older endpoint cannot overwrite a newer verification.
 */
internal data class MichiVerificationContext(
    val michiId: String,
    val host: String,
    val port: Int,
    val serverBootIdHint: String,
    val publicKeyHint: String,
) {
    val key: String get() = "$michiId|$host|$port|$serverBootIdHint|$publicKeyHint"

    companion object {
        fun from(peer: DiscoveredPeer): MichiVerificationContext? {
            if (peer.michiId.isBlank() || peer.ip.isBlank()) return null
            return MichiVerificationContext(
                michiId = peer.michiId,
                host = peer.ip,
                port = peer.port,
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
}

internal data class MichiVerificationEntry(
    val context: MichiVerificationContext,
    val phase: MichiVerificationPhase,
    val requestId: Long,
    val observedAtMs: Long,
    val completedAtMs: Long = 0L,
    val result: MichiIdentityVerification? = null,
)

internal data class MichiVerificationRequest(
    val context: MichiVerificationContext,
    val requestId: Long,
)

internal class MichiVerificationCache(
    private val ttlMs: Long = 90_000L,
    private val maxEntries: Int = 128,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val nextRequest = AtomicLong(0L)
    private val entries = LinkedHashMap<String, MichiVerificationEntry>()

    /**
     * Register the currently observed contexts and return only the contexts that
     * need a new HTTP verification. In-flight entries are single-flight.
     */
    @Synchronized
    fun observe(peers: List<DiscoveredPeer>, now: Long = clock()): List<MichiVerificationRequest> {
        prune(now)
        val currentKeys = peers.mapNotNull { MichiVerificationContext.from(it) }
            .associateBy { it.key }
        // An in-flight request whose endpoint is no longer observed cannot be
        // allowed to publish later. Completed entries are retained until TTL.
        entries.entries.removeIf { (key, entry) ->
            entry.phase == MichiVerificationPhase.IN_PROGRESS && key !in currentKeys
        }
        val requests = mutableListOf<MichiVerificationRequest>()
        currentKeys.values.forEach { context ->
            val existing = entries[context.key]
            val usable = existing != null &&
                existing.phase != MichiVerificationPhase.IN_PROGRESS &&
                now - existing.completedAtMs <= ttlMs &&
                !contextChanged(existing.context, context)
            if (usable) {
                entries[context.key] = existing!!.copy(observedAtMs = now)
                return@forEach
            }
            if (existing?.phase == MichiVerificationPhase.IN_PROGRESS) {
                entries[context.key] = existing.copy(observedAtMs = now)
                return@forEach
            }
            val requestId = nextRequest.incrementAndGet()
            val pending = MichiVerificationEntry(
                context = context,
                phase = MichiVerificationPhase.IN_PROGRESS,
                requestId = requestId,
                observedAtMs = now,
            )
            entries[context.key] = pending
            requests.add(MichiVerificationRequest(context, requestId))
        }
        // A context that disappeared is retained until TTL; it is never
        // invalidated just because the current emission omitted it.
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
            // A transient network failure is not a trusted result; allow a later
            // observation to retry rather than caching a false verdict.
            entries.remove(request.context.key)
            return false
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
        )
        return true
    }

    /** Verified/mismatch result only for the exact observed endpoints. */
    @Synchronized
    fun snapshot(peers: List<DiscoveredPeer>, now: Long = clock()): Map<String, MichiIdentityVerification> {
        prune(now)
        val result = LinkedHashMap<String, MichiIdentityVerification>()
        peers.mapNotNull { MichiVerificationContext.from(it) }.forEach { context ->
            val entry = entries[context.key] ?: return@forEach
            if (entry.phase == MichiVerificationPhase.IN_PROGRESS) return@forEach
            if (now - entry.completedAtMs > ttlMs) return@forEach
            val value = entry.result ?: return@forEach
            val previous = result[context.michiId]
            if (previous !is MichiIdentityVerification.Verified ||
                value is MichiIdentityVerification.Verified
            ) {
                result[context.michiId] = value
            }
        }
        return result
    }

    @Synchronized
    fun invalidateAll() { entries.clear() }

    @Synchronized
    fun size(): Int = entries.size

    private fun prune(now: Long) {
        entries.entries.removeIf { (_, entry) ->
            now - entry.observedAtMs > ttlMs &&
                entry.phase != MichiVerificationPhase.IN_PROGRESS
        }
    }

    private fun contextChanged(old: MichiVerificationContext, current: MichiVerificationContext): Boolean =
        old.michiId != current.michiId ||
            old.host != current.host ||
            old.port != current.port ||
            old.serverBootIdHint != current.serverBootIdHint ||
            old.publicKeyHint != current.publicKeyHint
}
