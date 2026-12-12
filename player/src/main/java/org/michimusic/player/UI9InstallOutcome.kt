package org.michimusic.player

/**
 * Result of a local UI9 queue submission.
 *
 * [installed] means the exact queue reached the engine. It does not mean Play
 * was requested or observed. [playDispatched] is only true when this request
 * issued the single authorized Play; it is not audible proof.
 */
internal sealed interface UI9InstallOutcome {
    val installed: Boolean
    val playDispatched: Boolean

    data class Installed(
        val admission: LocalPlayAdmission,
        val autoPlay: Boolean,
        val prepared: Boolean,
    ) : UI9InstallOutcome {
        override val installed: Boolean = true
        override val playDispatched: Boolean = autoPlay && admission == LocalPlayAdmission.Allowed
    }

    data object NotInstalled : UI9InstallOutcome {
        override val installed: Boolean = false
        override val playDispatched: Boolean = false
    }
}
