package org.michimusic.mobile.playback

/** Evidence owned by the selected host, not by an endpoint string alone. */
internal data class UI9RemoteReadOwner(
    val selected: Boolean, val epoch: Long, val endpoint: String, val client: Any?,
    val queueIntent: String?, val transportFence: Long, val pendingCommand: String?,
) {
    override fun toString(): String = "UI9RemoteReadOwner(redacted)"
    fun admits(deviceId: String, requestedClient: Any, commandReadback: Boolean): Boolean =
        selected && endpoint == deviceId && client === requestedClient &&
            (if (commandReadback) pendingCommand != null else pendingCommand == null && transportFence % 2L == 0L)
}

/** A background observation cannot publish across selection, command or connection changes. */
internal data class UI9RemoteReadLease(val owner: UI9RemoteReadOwner, val generation: Long,
    val commandReadback: Boolean) {
    fun current(live: UI9RemoteReadOwner, latestGeneration: Long): Boolean =
        generation == latestGeneration && live.selected && owner.epoch == live.epoch &&
            owner.endpoint == live.endpoint && owner.client != null && owner.client === live.client &&
            owner.queueIntent == live.queueIntent && owner.transportFence == live.transportFence &&
            owner.pendingCommand == live.pendingCommand && live.admits(owner.endpoint, owner.client, commandReadback)
}

/** Authority across the asynchronous creation of a remote session. */
internal class UI9RemoteOperationOwner(private val epoch: Long, private val origin: String,
    private val client: Any, private val queueIntent: String?) {
    fun current(liveEpoch: Long, liveOrigin: String, liveClient: Any?, liveQueueIntent: String?): Boolean =
        epoch == liveEpoch && origin == liveOrigin && client === liveClient && queueIntent == liveQueueIntent
}
