package org.michimusic.mobile.playback

/**
 * Bounded, deterministic retry policy for discovery-driven Home endpoint rebinds.
 *
 * The policy is intentionally in-memory: it only coordinates network identity
 * proofs. It never grants trust; the Home store still applies the canonical
 * anchor compare-and-swap after the proof succeeds.
 *
 * All compound mutations are synchronized here. The policy methods are cheap
 * and never hold a lock during network or suspending work, so callers may invoke
 * them from the main dispatcher or from an IO coroutine.
 *
 * Two candidates for the same Home source may be proved concurrently, but only
 * the newest claimed candidate may commit. A ticket identifies that claim and a
 * late proof from an older candidate is rejected before the store CAS.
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
        SUPERSEDED,
    }

    private data class Attempt(
        var inFlight: Boolean = false,
        var transientFailures: Int = 0,
        var nextAttemptAtMs: Long = 0L,
        var trustedUntilMs: Long = 0L,
        var touchedAtMs: Long = 0L,
        var epoch: Long = 0L,
        var retryScheduled: Boolean = false,
        var settled: Boolean = false,
    )

    private val attempts = LinkedHashMap<String, Attempt>()
    private val latestEpochBySource = HashMap<String, Long>()
    private var epochCounter = 0L

    /** Returns true only when this caller owns the single in-flight proof. */
    @Synchronized
    fun tryClaim(sourceMichiId: String, candidateBaseUrl: String): Boolean =
        tryClaimTicket(sourceMichiId, candidateBaseUrl) != null

    /**
     * Claims the single in-flight proof for a candidate and returns its selection
     * ticket. A ticket that is no longer the newest one for the source must never
     * be allowed to commit an endpoint change.
     */
    @Synchronized
    fun tryClaimTicket(sourceMichiId: String, candidateBaseUrl: String): Long? {
        val now = nowMs()
        evictStale(now)
        val key = key(sourceMichiId, candidateBaseUrl)
        val existing = attempts[key]
        if (existing == null && attempts.size >= maxEntries) {
            evictStale(now)
            if (attempts.size >= maxEntries) return null
        }
        val entry = existing ?: Attempt(touchedAtMs = now).also { attempts[key] = it }
        entry.touchedAtMs = now

        if (entry.trustedUntilMs > 0L && now >= entry.trustedUntilMs) {
            // A completed cooldown starts a fresh, explicit retry budget.
            entry.trustedUntilMs = 0L
            entry.nextAttemptAtMs = 0L
            entry.transientFailures = 0
        }
        if (entry.settled) {
            // A completed claim may be proved again (for example a later update),
            // but it becomes a new epoch so any older proof stays superseded.
            entry.settled = false
            entry.epoch = ++epochCounter
            latestEpochBySource[sourceMichiId] = entry.epoch
        }
        if (entry.epoch == 0L) {
            entry.epoch = ++epochCounter
            latestEpochBySource[sourceMichiId] = entry.epoch
        } else if (latestEpochBySource[sourceMichiId] != entry.epoch) {
            // An older candidate cannot prove again while a newer claim exists.
            return null
        }
        if (entry.settled || entry.inFlight || now < entry.nextAttemptAtMs || now < entry.trustedUntilMs) {
            return null
        }
        entry.inFlight = true
        entry.retryScheduled = false
        return entry.epoch
    }

    /**
     * Returns the delay before a bounded retry may run, or null when a retry is
     * already scheduled/in flight or the candidate is obsolete/revoked. The
     * boolean side effect is the single-retry-worker claim.
     */
    @Synchronized
    fun scheduleRetry(sourceMichiId: String, candidateBaseUrl: String): Long? {
        val now = nowMs()
        val entry = attempts[key(sourceMichiId, candidateBaseUrl)] ?: return null
        if (entry.inFlight || entry.retryScheduled) return null
        if (latestEpochBySource[sourceMichiId] != entry.epoch) return null
        val retryAt = maxOf(entry.nextAttemptAtMs, entry.trustedUntilMs)
        if (retryAt <= now) return null
        entry.retryScheduled = true
        entry.touchedAtMs = now
        return retryAt - now
    }

    @Synchronized
    fun retryStarted(sourceMichiId: String, candidateBaseUrl: String) {
        attempts[key(sourceMichiId, candidateBaseUrl)]?.retryScheduled = false
    }

    /** True while this exact claim is the newest selection for its source. */
    @Synchronized
    fun isCurrent(sourceMichiId: String, candidateBaseUrl: String, ticket: Long): Boolean {
        val entry = attempts[key(sourceMichiId, candidateBaseUrl)] ?: return false
        return entry.epoch == ticket &&
            latestEpochBySource[sourceMichiId] == ticket &&
            entry.inFlight
    }

    fun complete(sourceMichiId: String, candidateBaseUrl: String, outcome: Outcome) {
        complete(sourceMichiId, candidateBaseUrl, outcome, ticket = null)
    }

    @Synchronized
    fun complete(
        sourceMichiId: String,
        candidateBaseUrl: String,
        outcome: Outcome,
        ticket: Long?,
    ) {
        val now = nowMs()
        val key = key(sourceMichiId, candidateBaseUrl)
        val entry = attempts[key] ?: return
        if (ticket != null && entry.epoch != ticket) return
        entry.inFlight = false
        entry.retryScheduled = false
        entry.touchedAtMs = now
        when (outcome) {
            Outcome.SUCCESS -> {
                // Keep the winning epoch as the source's current selection so an
                // older proof that resumes later remains superseded. The entry is
                // released only when discovery stops announcing it or the source
                // is revoked.
                entry.settled = true
            }
            Outcome.TRANSIENT -> {
                entry.transientFailures += 1
                if (entry.transientFailures >= MAX_TRANSIENT_FAILURES) {
                    entry.trustedUntilMs = now + TRUST_COOLDOWN_MS
                    entry.nextAttemptAtMs = entry.trustedUntilMs
                } else {
                    val index = (entry.transientFailures - 1).coerceAtMost(BACKOFF_MS.lastIndex)
                    entry.nextAttemptAtMs = now + BACKOFF_MS[index]
                }
            }
            Outcome.TRUST,
            Outcome.IDENTITY -> {
                entry.transientFailures = 0
                entry.trustedUntilMs = now + TRUST_COOLDOWN_MS
                entry.nextAttemptAtMs = entry.trustedUntilMs
            }
            Outcome.REVOKED,
            Outcome.SUPERSEDED -> {
                attempts.remove(key)
                clearLatestIfOwned(sourceMichiId, entry.epoch)
            }
        }
    }

    /** Cancels one attempt when its coroutine is cancelled or its anchor is gone. */
    fun cancel(sourceMichiId: String, candidateBaseUrl: String) {
        cancel(sourceMichiId, candidateBaseUrl, ticket = null)
    }

    @Synchronized
    fun cancel(sourceMichiId: String, candidateBaseUrl: String, ticket: Long?) {
        val entry = attempts[key(sourceMichiId, candidateBaseUrl)] ?: return
        if (ticket != null && entry.epoch != ticket) return
        entry.inFlight = false
        entry.retryScheduled = false
        entry.touchedAtMs = nowMs()
    }

    /** Drops every candidate for a revoked or no-longer-enrolled source. */
    @Synchronized
    fun releaseSource(sourceMichiId: String) {
        val prefix = "$sourceMichiId@"
        attempts.keys.removeAll { it.startsWith(prefix) }
        latestEpochBySource.remove(sourceMichiId)
    }

    /** Drops a candidate that is no longer announced by discovery. */
    @Synchronized
    fun releaseCandidate(sourceMichiId: String, candidateBaseUrl: String) {
        val removed = attempts.remove(key(sourceMichiId, candidateBaseUrl))
        if (removed != null) clearLatestIfOwned(sourceMichiId, removed.epoch)
    }

    /**
     * Keeps only the candidates currently announced for a source. When the newest
     * candidate disappears, the previous legitimate candidate becomes current
     * again instead of remaining permanently shadowed.
     */
    @Synchronized
    fun retainCandidates(sourceMichiId: String, candidates: Set<String>) {
        val prefix = "$sourceMichiId@"
        val wanted = candidates.map { key(sourceMichiId, it) }.toSet()
        val staleKeys = attempts.keys.filter { it.startsWith(prefix) && it !in wanted }
        if (staleKeys.isEmpty()) return
        var removedLatest = false
        staleKeys.forEach { stale ->
            val removed = attempts.remove(stale) ?: return@forEach
            if (latestEpochBySource[sourceMichiId] == removed.epoch) removedLatest = true
        }
        if (removedLatest) {
            val newest = attempts.entries
                .filter { it.key.startsWith(prefix) }
                .maxOfOrNull { it.value.epoch }
            if (newest == null) latestEpochBySource.remove(sourceMichiId)
            else latestEpochBySource[sourceMichiId] = newest
        }
    }

    @Synchronized
    fun releaseAll() {
        attempts.clear()
        latestEpochBySource.clear()
    }

    @Synchronized
    internal fun entryCount(): Int = attempts.size

    @Synchronized
    internal fun latestEpoch(sourceMichiId: String): Long? = latestEpochBySource[sourceMichiId]

    private fun clearLatestIfOwned(sourceMichiId: String, epoch: Long) {
        if (latestEpochBySource[sourceMichiId] != epoch) return
        val prefix = "$sourceMichiId@"
        val newest = attempts.entries
            .filter { it.key.startsWith(prefix) }
            .maxOfOrNull { it.value.epoch }
        if (newest == null) latestEpochBySource.remove(sourceMichiId) else
            latestEpochBySource[sourceMichiId] = newest
    }

    private fun evictStale(now: Long) {
        attempts.entries.removeAll { (_, entry) ->
            !entry.inFlight &&
                now - entry.touchedAtMs > STALE_AFTER_MS &&
                now >= entry.nextAttemptAtMs &&
                now >= entry.trustedUntilMs
        }
        val sources = attempts.values.map { it.epoch }
        latestEpochBySource.entries.removeAll { (_, epoch) -> epoch !in sources }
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
