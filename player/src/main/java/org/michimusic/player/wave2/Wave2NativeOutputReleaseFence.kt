package org.michimusic.player.wave2

/** Across provider lifetimes, a diagnostic HAL transaction cannot race a new native
 * allocation. A missing native release receipt remains quarantined, including after
 * dispose. Scope: the canonical in-process Media3 providers, not other Android UIDs. */
internal class Wave2ProcessHalQualificationFence {
    companion object { val shared = Wave2ProcessHalQualificationFence() }
    private val native = HashSet<Pair<Any, Long>>()
    private val localTransitions = HashSet<Any>()
    private var untrackedRendererSeen = false
    /** Stock fallback has no exact native release receipts. It may continue
     * ordinary playback, but qualification is unavailable for this process. */
    @Synchronized fun registerUntrackedRenderer(): Boolean {
        if (reservation != null) return false
        untrackedRendererSeen = true
        return true
    }
    @Synchronized fun freezeLocal(): Any? {
        if (reservation != null) return null
        return Any().also { localTransitions.add(it) }
    }
    @Synchronized fun currentLocal(token: Any): Boolean = reservation == null && token in localTransitions
    @Synchronized fun thawLocal(token: Any): Boolean = localTransitions.remove(token)
    private var reservation: Any? = null
    @Synchronized fun begin(owner: Any, generation: Long): Boolean =
        reservation == null && native.add(owner to generation)
    @Synchronized fun retire(owner: Any, generation: Long): Boolean = native.remove(owner to generation)
    @Synchronized fun freeze(): Any? {
        if (untrackedRendererSeen || native.isNotEmpty() || reservation != null || localTransitions.isNotEmpty()) return null
        return Any().also { reservation = it }
    }
    @Synchronized fun current(token: Any): Boolean = reservation === token && native.isEmpty()
    @Synchronized fun isReserved(): Boolean = reservation != null
    @Synchronized fun thaw(token: Any): Boolean {
        if (reservation !== token) return false
        reservation = null
        return true
    }
}

/** Retains the exact cleanup obligation across controller recreation. A claim
 * serializes suspended retries; releasing a claim is not completing cleanup. */
internal class Wave2HalRecoverySlot<T : Any> {
    private var ticket: T? = null
    private var claimant: Any? = null
    @Synchronized fun peek(): T? = ticket
    @Synchronized fun retain(value: T): Boolean {
        if (ticket != null) return ticket === value
        ticket = value
        return true
    }
    @Synchronized fun claim(value: T): Any? {
        if (ticket !== value || claimant != null) return null
        return Any().also { claimant = it }
    }
    @Synchronized fun current(value: T, claim: Any): Boolean = ticket === value && claimant === claim
    @Synchronized fun release(value: T, claim: Any) {
        if (current(value, claim)) claimant = null
    }
    @Synchronized fun complete(value: T, claim: Any): Boolean {
        if (!current(value, claim)) return false
        ticket = null; claimant = null
        return true
    }
}

/** A native allocation is outstanding from BEFORE the constructor until the exact
 * instance acknowledges release. Stop/IDLE, a timeout, and a callback without
 * native release proof cannot substitute for that receipt. Used by both ordinary
 * AudioTrack and exclusive transitions; no Android calls under this monitor. */
internal class Wave2NativeOutputReleaseFence(
    private val process: Wave2ProcessHalQualificationFence? = null,
) {
    class Reservation internal constructor(internal val qualification: Any? = null,
        internal val localTransition: Any? = null)
    private val live = HashSet<Long>()
    private var highestGeneration = 0L
    private var reservation: Reservation? = null
    private var disposed = false

    @Synchronized fun begin(generation: Long): Boolean {
        if (disposed || reservation != null || generation <= highestGeneration) return false
        if (process != null && !process.begin(this, generation)) return false
        highestGeneration = generation
        return live.add(generation)
    }

    /** Call only before native creation or after an exact confirmed release. */
    @Synchronized fun retire(generation: Long): Boolean {
        if (!live.remove(generation)) return false
        process?.retire(this, generation)
        return true
    }

    @Synchronized fun freezeIfQuiescent(): Reservation? {
        if (disposed || live.isNotEmpty() || reservation != null) return null
        val local = if (process == null) null else (process.freezeLocal() ?: return null)
        return Reservation(localTransition = local).also { reservation = it }
    }

    @Synchronized fun freezeForHalQualification(): Reservation? {
        if (disposed || live.isNotEmpty() || reservation != null) return null
        val token = process?.freeze() ?: return null
        return Reservation(token).also { reservation = it }
    }

    @Synchronized fun isCurrent(token: Reservation): Boolean =
        !disposed && reservation === token && live.isEmpty() &&
            (token.qualification == null || process?.current(token.qualification) == true) &&
            (token.localTransition == null || process?.currentLocal(token.localTransition) == true)

    /** Cleanup-only capability, intentionally independent of provider callbacks
     * and lifecycle. Never accepted by isCurrent() or native allocation. */
    class CleanupHandle internal constructor(private val fence: Wave2NativeOutputReleaseFence,
        private val token: Reservation) {
        fun isCurrent(): Boolean = fence.cleanupCurrent(token)
        fun thawAfterVerifiedCleanup(): Boolean = fence.thaw(token)
    }
    @Synchronized private fun cleanupCurrent(token: Reservation): Boolean =
        reservation === token && live.isEmpty() && token.qualification != null &&
            process?.current(token.qualification) == true

    @Synchronized fun cleanupHandle(token: Reservation): CleanupHandle? =
        if (cleanupCurrent(token)) CleanupHandle(this, token) else null

    /** Qualification callers invoke thaw only after owned HAL cleanup is verified.
     * A disposed provider may still return its global reservation after cleanup. */
    @Synchronized fun thaw(token: Reservation): Boolean {
        if (reservation !== token || (disposed && token.qualification == null)) return false
        if (token.qualification != null && process?.thaw(token.qualification) != true) return false
        if (token.localTransition != null && process?.thawLocal(token.localTransition) != true) return false
        reservation = null
        return true
    }

    /** Superseding the provider does not prove native or HAL release. */
    @Synchronized fun dispose() {
        disposed = true
        if (reservation?.qualification == null) {
            reservation?.localTransition?.let { process?.thawLocal(it) }
            reservation = null
        }
    }
}
