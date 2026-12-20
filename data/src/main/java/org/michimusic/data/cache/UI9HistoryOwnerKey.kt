package org.michimusic.data.cache

import org.michimusic.core.models.Track
import java.security.MessageDigest

/** Private, stable, framed identity of an indexed file; not a digest of its audio bytes.
 * Metadata edits do not change this key. Physical replacement at the same URI is TOUCH-44.
 */
fun ui9HistoryOwnerKey(track: Track): String? {
    val trimmedPath = track.filepath.trim()
    if (track.id.isBlank() || trimmedPath.isBlank()) return null
    val digest = MessageDigest.getInstance("SHA-256")
    for (field in listOf("ui9-history-v1", track.id, track.sourceId, track.source.name, trimmedPath)) {
        for (shift in listOf(24, 16, 8, 0)) digest.update((field.length ushr shift).toByte())
        for (char in field) {
            digest.update((char.code ushr 8).toByte())
            digest.update(char.code.toByte())
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

fun ui9ResolveHistoryTrack(candidates: List<Track>, trackId: String, ownerKey: String): Track? {
    if (ownerKey.length != 64 || ownerKey.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
    return candidates.singleOrNull { it.id == trackId && ui9HistoryOwnerKey(it) == ownerKey }
}
