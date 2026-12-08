package org.michimusic.mobile.playback

/** Session topology authority; a matching endpoint string alone is insufficient. */
internal class UI9ReceiverSessionOwner(val epoch: Long, val endpoint: String, private val client: Any,
    val sessionId: String, val token: String) {
    val valid: Boolean get() = endpoint.isNotBlank() && sessionId.isNotBlank() && token.isNotBlank()
    fun current(selected: Boolean, liveEpoch: Long, liveEndpoint: String, liveClient: Any?,
        liveSession: String?, liveToken: String?): Boolean = valid && selected && epoch == liveEpoch &&
        endpoint == liveEndpoint && client === liveClient && sessionId == liveSession && token == liveToken
    override fun toString(): String = "UI9ReceiverSessionOwner(redacted)"
}

/** A transport may be reinstalled without authorizing the previous playback intent. */
internal class UI9ReceiverResumeOwner(private val queueIntent: String?, private val modeSequence: Long,
    private val controlGeneration: Long, private val occurrence: String?, private val wasPlaying: Boolean) {
    fun canResume(liveIntent: String?, liveMode: Long, liveControl: Long, liveOccurrence: String?): Boolean =
        wasPlaying && !occurrence.isNullOrBlank() && occurrence == liveOccurrence && queueIntent == liveIntent &&
            modeSequence == liveMode && controlGeneration == liveControl
    override fun toString(): String = "UI9ReceiverResumeOwner(redacted)"
}
