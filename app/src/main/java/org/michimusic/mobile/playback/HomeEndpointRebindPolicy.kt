package org.michimusic.mobile.playback

/**
 * Bounded, deterministic retry policy for discovery-driven Home endpoint rebinds.
 *
 * The policy is intentionally in-memory: it only prevents duplicate network
 * identity proofs. It never grants trust; the Home store still applies the
 * canonical anchor compare-and-swap after the proof succeeds.
 *
 * All calls are expected on the manager's main dispatcher. Time is monotonic.
 */
internal class HomeEndpointRebindPolicy(
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val maxEntries: Int = MAX_ENTRIES,
) {
    internal enum class Outcome {
        SUCCESS,
        TRANSIENT,
        TRUST,
        IDENTITY,
        REVOKED,
    }

    private data class Attempt(
        var inFlight: Boolean = false,
        var transientFailures: Int = 0,
        var nextAttemptAtMs: Long = 0L,
        var trustedUntilMs: Long = 0L,
        var touchedAtMs: Long = 0L,
    )

    private val attempts = LinkedHashMap<String, Attempt>()

    /** Returns true only when this caller owns the single in-flight proof. */
    fun tryClaim(sourceMichiId: String, candidateBaseUrl: String): Boolean {
        val now = nowMs()
        evictStale(now)
        val key = key(sourceMichiId, candidateBaseUrl)
        val existing = attempts[key]
        if (existing == null && attempts.size >= maxEntries) {
            evictStale(now)
            if (attempts.size >= maxEntries) return false
        }
        val entry = existing ?: Attempt(touchedAtMs = now).also { attempts[key] = it }
        entry.touchedAtMs = now
        if (entry.inFlight || now < entry.nextAttemptAtMs || now < entry.trustedUntilMs) {
            return false
        }
        entry.inFlight = true
        return true
    }

    fun complete(sourceMichiId: String, candidateBaseUrl: String, outcome: Outcome) {
        val now = nowMs()
        val key = key(sourceMichiId, candidateBaseUrl)
        val entry = attempts[key] ?: return
        entry.inFlight = false
        entry.touchedAtMs = now
        when (outcome) {
            Outcome.SUCCESS -> attempts.remove(key)
            Outcome.TRANSIENT -> {
                entry.transientFailures += 1
                if (entry.transientFailures >= MAX_TRANSIENT_FAILURES) {
                    entry.trustedUntilMs = now + TRUST_COOLDOWN_MS
                } else {
                    val index = (entry.transientFailures - 1).coerceAtMost(BACKOFF_MS.lastIndex)
                    entry.nextAttemptAtMs = now + BACKOFF_MS[index]
                }
            }
            Outcome.TRUST,
            Outcome.IDENTITY -> {
                entry.transientFailures = 0
                entry.trustedUntilMs = now + TRUST_COOLDOWN_MS
            }
            Outcome.REVOKED -> attempts.remove(key)
        }
    }

    /** Cancels one attempt when its coroutine is cancelled or its anchor is gone. */
    fun cancel(sourceMichiId: String, candidateBaseUrl: String) {
        attempts[key(sourceMichiId, candidateBaseUrl)]?.inFlight = false
    }

    /** Drops every candidate for a revoked or no-longer-enrolled source. */
    fun releaseSource(sourceMichiId: String) {
        val prefix = "$sourceMichiId@"
        attempts.keys.removeAll { it.startsWith(prefix) }
    }

    fun releaseAll() {
        attempts.clear()
    }

    internal fun entryCount(): Int = attempts.size

    private fun evictStale(now: Long) {
        attempts.entries.removeAll { (_, entry) ->
            !entry.inFlight &&
                now - entry.touchedAtMs > STALE_AFTER_MS &&
                now >= entry.nextAttemptAtMs &&
                now >= entry.trustedUntilMs
        }
    }

    private fun key(sourceMichiId: String, candidateBaseUrl: String): String =
        "$sourceMichiId@${candidateBaseUrl.trimEnd('/')}"

    private companion object {
        const val MAX_ENTRIES = 32
        const val MAX_TRANSIENT_FAILURES = 6
        const val TRUST_COOLDOWN_MS = 10 * 60_000L
        const val STALE_AFTER_MS = 30 * 60_000L
        val BACKOFF_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L)
    }
}
