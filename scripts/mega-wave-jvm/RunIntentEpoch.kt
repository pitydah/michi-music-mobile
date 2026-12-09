package org.michimusic.mobile.playback

import org.michimusic.core.intelligence.MichiPlaybackIntentFence

/** Real production policies, pure JVM; does not exercise Media3 callbacks. */
fun main() {
    val epoch = SignalTruthReceiverEpochPolicy
    check(!epoch.isCurrent(0L, 0L))
    check(!epoch.isCurrent(7L, 8L))
    check(epoch.isCurrent(8L, 8L))
    val first = MichiPlaybackIntentFence.beginTransfer()
    check(!MichiPlaybackIntentFence.permits())
    val second = MichiPlaybackIntentFence.beginTransfer()
    check(second > first)
    check(!MichiPlaybackIntentFence.completeTransfer(first, confirmedLocal = true))
    check(!MichiPlaybackIntentFence.permits())
    check(MichiPlaybackIntentFence.completeTransfer(second, confirmedLocal = false))
    check(!MichiPlaybackIntentFence.permits())
    val released = MichiPlaybackIntentFence.confirmedLocalEndpoint()
    check(released > second && MichiPlaybackIntentFence.permits())
    check(!MichiPlaybackIntentFence.completeTransfer(second, confirmedLocal = true))
    println("MEGA_WAVE_R2_MI_INTENT_EPOCH_JVM=11/11_PASS")
}
