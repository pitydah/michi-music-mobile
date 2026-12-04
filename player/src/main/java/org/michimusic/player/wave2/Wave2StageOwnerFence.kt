package org.michimusic.player.wave2

/** Producer-side identity for a fresh software-stage receipt. A UI snapshot alone
 * cannot bind PCM that was rendered before a route or owner change. */
class Wave2StageOwnerFence(private val nowNanos: () -> Long = System::nanoTime) {
    data class Owner(val ownerRevision: Long, val sessionId: String, val mediaEpoch: Long,
        val routeGeneration: Long, val routeId: Int, val routeObservedAt: Long, val mode: String) {
        fun valid() = ownerRevision >= 0L && sessionId.isNotBlank() && mediaEpoch > 0L &&
            routeGeneration >= 0L && routeId >= 0 && routeObservedAt > 0L && mode in setOf("AUTO", "DSP", "TRANSPARENT")
    }
    class Token internal constructor(internal val provider: () -> Owner?, internal val owner: Owner)
    private var provider: (() -> Owner?)? = null
    data class Proof(val owner: Owner, val revision: Long, val frames: Long,
        val rampFramesRemaining: Int, val renderedGain: Float, val observedAtNanos: Long)
    private var accepted: Proof? = null
    @Synchronized fun attach(source: (() -> Owner?)?) {
        provider = source; accepted = null
    }
    @Synchronized fun invalidate() { accepted = null }
    @Synchronized fun capture(): Token? {
        val source = provider ?: return null
        val owner = source()?.takeIf { it.valid() } ?: return null
        return Token(source, owner)
    }
    @Synchronized fun publish(token: Token?, revision: Long, frames: Int, remaining: Int, gain: Float) {
        val source = provider
        if (token == null || revision < 0L || frames <= 0 || remaining < 0 || !gain.isFinite() || gain < 0f ||
            source !== token.provider || source.invoke() != token.owner) {
            accepted = null
            return
        }
        val previous = accepted?.takeIf { it.owner == token.owner && it.revision == revision }
        accepted = Proof(token.owner, revision,
            Math.addExact(previous?.frames ?: 0L, frames.toLong()), remaining, gain, nowNanos())
    }
    @Synchronized fun current(expected: Owner, revision: Long): Proof? {
        val proof = accepted ?: return null
        return proof.takeIf { it.owner == expected && it.revision == revision && provider?.invoke() == expected &&
            nowNanos() - it.observedAtNanos in 0L..3_000_000_000L }
    }
}
