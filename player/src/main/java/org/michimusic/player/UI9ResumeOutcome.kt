package org.michimusic.player

/**
 * Executed result of resuming a prepared UI9 queue.
 *
 * [Resumed.playDispatched] is true only when this call issued `player.play()`.
 * A handled or pending recovery is resumed=true but dispatches no second Play.
 */
internal sealed interface UI9ResumeOutcome {
    val resumed: Boolean

    data class Resumed(
        val admission: LocalPlayAdmission,
        val playDispatched: Boolean,
    ) : UI9ResumeOutcome {
        override val resumed: Boolean = true
    }

    data object NotResumed : UI9ResumeOutcome {
        override val resumed: Boolean = false
    }
}
