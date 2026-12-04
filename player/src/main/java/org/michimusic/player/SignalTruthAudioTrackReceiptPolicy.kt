package org.michimusic.player

/** A renderer AudioTrackConfig has no physical AudioTrack instance ID. */
internal data class SignalTruthAudioTrackCandidate(
    val generation: Long,
    val configKey: String,
    val initialized: Boolean,
    val released: Boolean,
    val nativeUninitialized: Boolean,
)

/** Match only distinguishable provider instances. Never guess a newest generation. */
internal object SignalTruthAudioTrackReceiptPolicy {
    fun initializationGeneration(
        configKey: String,
        candidates: Collection<SignalTruthAudioTrackCandidate>,
    ): Long? = candidates.filter {
        it.generation > 0L && it.configKey == configKey && !it.initialized && !it.released
    }.singleOrNull()?.generation

    fun releaseGeneration(
        configKey: String,
        candidates: Collection<SignalTruthAudioTrackCandidate>,
    ): Long? {
        val eligible = candidates.filter {
            it.generation > 0L && it.configKey == configKey && !it.released
        }
        // AudioTrack.STATE_UNINITIALIZED can identify a specific released instance
        // when several generations share identical Media3 configurations.
        val nativeReleased = eligible.filter { it.nativeUninitialized }
        return when {
            nativeReleased.size == 1 -> nativeReleased.single().generation
            nativeReleased.isNotEmpty() -> null // conflicting native evidence
            eligible.size == 1 -> eligible.single().generation
            else -> null // same config, multiple possible owners
        }
    }
}
