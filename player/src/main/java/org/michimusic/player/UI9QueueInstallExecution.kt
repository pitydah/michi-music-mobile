package org.michimusic.player

/**
 * Executed result of installing a verified UI9 queue.
 *
 * [Installed] means the exact queue reached the engine after preparation.
 * [playIssued] is true only when this call actually invoked `player.play()`
 * after the admission and post-admission revalidation. It is still not proof of
 * audible playback. [queueCurrent] reports whether the final exact identity
 * recheck succeeded; a launched Play does not mask a lost queue.
 */
internal sealed interface UI9QueueInstallExecution {
    val installed: Boolean

    data class Installed(
        val admission: LocalPlayAdmission,
        val playIssued: Boolean,
        val prepared: Boolean,
        val queueCurrent: Boolean,
    ) : UI9QueueInstallExecution {
        override val installed: Boolean = true
    }

    data object NotInstalled : UI9QueueInstallExecution {
        override val installed: Boolean = false
    }
}
