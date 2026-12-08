package org.michimusic.player

/** Session identity and generation are required even when the song is unchanged. */
internal class UI9OutputResumeGuard(private val service: Any, private val generation: Long,
    private val occurrence: String) {
    fun current(liveService: Any?, liveGeneration: Long?, liveOccurrence: String?): Boolean =
        service === liveService && generation == liveGeneration && occurrence.isNotBlank() && occurrence == liveOccurrence
    override fun toString(): String = "UI9OutputResumeGuard(redacted)"
}
