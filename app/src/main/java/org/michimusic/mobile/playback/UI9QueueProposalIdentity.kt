package org.michimusic.mobile.playback

import org.michimusic.core.models.Track
import java.security.MessageDigest

/** Local authorization only; not a new wire field or persisted credential. Each field is
 * framed by UI9ActionIdentity.stableKey, and each occurrence by its own length. */
internal fun ui9QueueProposalFingerprint(tracks: List<Track>): String {
    val keys = tracks.map { track ->
        listOf(ui9ActionIdentity(track).stableKey(), track.size.toString(), track.contentHash)
            .joinToString("") { "${it.length}:$it" }
    }
    return ui9IdentityDigest("ui9-v1:", keys)
}

internal fun ui9HostQueueFingerprint(queue: org.michimusic.link.dto.QueueDto): String =
    ui9IdentityDigest("ui9-host-v1:", listOf(queue.queueId) + (queue.ui9Revision?.let {
        listOf(it.bootId, it.queueId, it.version.toString()) + it.itemIds
    } ?: emptyList()) + queue.tracks.map { row ->
        listOf(row.trackId, row.downloadPath).joinToString("") { "${it.length}:$it" }
    })

private fun ui9IdentityDigest(namespace: String, keys: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun updateInt(value: Int) {
        for (shift in 24 downTo 0 step 8) digest.update((value ushr shift).toByte())
    }
    updateInt(keys.size)
    for (key in keys) {
        // Encode UTF-16 code units explicitly, including non-ASCII and unusual filenames.
        updateInt(key.length)
        for (char in key) {
            digest.update((char.code ushr 8).toByte())
            digest.update(char.code.toByte())
        }
    }
    val hex = "0123456789abcdef"
    return namespace + digest.digest().joinToString("") { byte ->
        val n = byte.toInt() and 0xff
        "${hex[n ushr 4]}${hex[n and 0xf]}"
    }
}

/** Legacy/partial tickets cannot authorize a different proposal. Validation is repeated
 * before consuming the registered ticket; a mismatch cannot dispatch to the host. */
internal fun RemoteQueueAuthorizationTicket.ui9ProposalRejection(tracks: List<Track>, index: Int): String? {
    if (proposedTracksFingerprint != ui9QueueProposalFingerprint(tracks))
        return "Las pistas solicitadas no coinciden con la autorización previa del ticket"
    if (proposedStartIndex != index || index !in tracks.indices)
        return "El índice de reproducción no coincide con la autorización previa del ticket"
    return null
}
