package org.michimusic.mobile.playback

import org.michimusic.player.PlayerState

/** In-memory stamp; never persist or log the file identity. */
data class UI9SeekTarget internal constructor(
    val epoch: Long, val endpointId: String, val remoteHost: Boolean,
    internal val trackKey: String, val index: Int, val occurrence: String?, val durationMs: Long,
    internal val queueTrackKey: String?,
    internal val remoteRevision: org.michimusic.link.dto.UI9QueueRevision? = null,
) {
    override fun toString(): String = "UI9SeekTarget(redacted)"

    internal fun positionForSeconds(seconds: Float): Long? {
        if (!seconds.isFinite() || seconds < 0f || durationMs <= 0L) return null
        val max = durationMs / 1000f
        if (seconds > max) return null
        return if (seconds == max) durationMs else (seconds.toDouble() * 1000.0).toLong().coerceIn(0L, durationMs)
    }
}

internal fun ui9SeekTarget(epoch: Long, session: PlaybackSessionState, local: PlayerState?): UI9SeekTarget? {
    val ep = session.activeEndpoint
    val receiver = session.isRemoteActive && !ep.isLocal &&
        (ep.type == EndpointType.STREAM_RECEIVER || ep.capabilities.contains("AUDIO_OUTPUT"))
    val remote = session.isRemoteActive && !ep.isLocal && !receiver &&
        (ep.type in setOf(EndpointType.SERVER, EndpointType.DESKTOP_PLAYER) || ep.capabilities.contains("REMOTE_CONTROL"))
    if (!remote && !receiver && (!ep.isLocal || session.isRemoteActive)) return null
    if (remote && !ep.isConnected) return null
    val track = (if (remote) session.currentTrack else local?.currentTrack) ?: return null
    if (track.id.isBlank()) return null
    val identity = ui9ActionIdentity(track)
    val duration = if (remote) session.duration else local?.duration ?: 0L
    if (duration <= 0L) return null
    val index = if (remote) session.queueIndex else local?.queueIndex ?: -1
    val occurrence = if (remote) {
        // Legacy host exposes only a track and position, not a revisioned occurrence.
        if (index !in session.queue.indices) return null
        run {
            val queued = ui9ActionIdentity(session.queue[index])
            if (queued.id != identity.id || queued.sourceId != identity.sourceId || queued.origin != identity.origin ||
                (identity.uri.isNotBlank() && queued.uri.isNotBlank() && identity.uri != queued.uri)) return null
        }
        val revision = session.ui9QueueRevision
        if (revision != null) {
            if (!revision.valid() || revision.trackIds != session.queue.map { it.id }) return null
            revision.itemIds.getOrNull(index) ?: return null
        } else null
    } else {
        val entry = local?.queueEntries?.getOrNull(index) ?: return null
        if (entry.entryId.isBlank() || identity.uri.isBlank() || ui9ActionIdentity(entry.track) != identity ||
            entry.canonicalTrackId != track.id) return null
        entry.entryId
    }
    return UI9SeekTarget(epoch, ep.id, remote, identity.stableKey(), index, occurrence, duration,
        if (remote) session.queue.getOrNull(index)?.let { ui9ActionIdentity(it).stableKey() } else null,
        session.ui9QueueRevision.takeIf { remote })
}
