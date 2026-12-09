package org.michimusic.player

/** An AudioTrack provider generation is strictly monotonic within one PlayerController.
 * Never let an older callback replace a newer physical route observation.
 */
internal object SignalTruthAudioRouteGenerationPolicy {
    // A UsbDacManager / route observer may outlive individual PlayerController instances.
    // Provider generations must not restart from 1 on service recreation in the same process.
    private val nextProvider = java.util.concurrent.atomic.AtomicLong(0L)

    fun nextProviderGeneration(): Long = nextProvider.incrementAndGet()

    /** Manual recovery requires a renderer allocated after this point. */
    fun nextRecoveryGenerationFloor(): Long = nextProvider.get() + 1L

    fun canAttach(currentGeneration: Long, incomingGeneration: Long, sameInstance: Boolean): Boolean =
        incomingGeneration > currentGeneration ||
            (incomingGeneration > 0L && incomingGeneration == currentGeneration && sameInstance)

    fun canDetach(currentGeneration: Long, releasedGeneration: Long?): Boolean =
        releasedGeneration == null || (releasedGeneration > 0L && releasedGeneration == currentGeneration)

    fun callbackIsCurrent(currentGeneration: Long, callbackGeneration: Long, sameInstance: Boolean): Boolean =
        callbackGeneration > 0L && callbackGeneration == currentGeneration && sameInstance
}
