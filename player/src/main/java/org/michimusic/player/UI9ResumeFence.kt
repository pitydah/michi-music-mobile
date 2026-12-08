package org.michimusic.player

/** Main-thread, instance-scoped. A cancelled or rejected selection is not permission
 * to resume a previous queue. Only completion of the owning selection opens it.
 * Initial state permits a verified restored queue; no persistent flag or worker.
 */
internal class UI9ResumeFence {
    private var ticket: Long? = null
    var allowed: Boolean = true
        private set

    fun begin(generation: Long) {
        ticket = generation
        allowed = false
    }

    fun complete(generation: Long) {
        if (ticket != generation) return
        ticket = null
        allowed = true
    }

    fun cancel() { ticket = null }

    fun reject() {
        ticket = null
        allowed = false
    }
}
