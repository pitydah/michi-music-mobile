package org.michimusic.data.repository

import android.net.Uri
import android.provider.MediaStore
import org.michimusic.core.models.Track
import org.michimusic.data.cache.LibraryExclusionEntity
import org.michimusic.data.cache.MichiDatabase
import java.security.MessageDigest

/** Source-scoped; SAF tree identity comes from provider authority and tree document ID. */
fun libraryVisibilitySource(root: MusicRoot): String = if (root.isDefault) {
    "mediastore:${MediaStore.VOLUME_EXTERNAL_PRIMARY}:Music"
} else {
    root.sourceId?.takeIf { it.isNotBlank() }
        ?: root.treeUri?.let { customRootSourceId(Uri.parse(it)) }
        ?: "invalid-root"
}

/**
 * The durable cache owner for the active library. MediaStore saves index their
 * [org.michimusic.data.cache.CachedTrack] rows under the device library id, so
 * reopening must not query the visibility-only MediaStore source string.
 */
fun durableLibrarySource(root: MusicRoot): String = if (root.isDefault) {
    MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
} else {
    libraryVisibilitySource(root)
}

/** An ID recycled by MediaStore/SAF must not hide an unrelated replacement file.
 * Metadata tags (title/artist/album) are purposefully excluded: retagging keeps the
 * same exclusion when the observed file identity, size and timing remain stable.
 */
fun libraryVisibilityFingerprint(track: Track): String {
    val canonical = listOf(track.filepath, track.size.toString(),
        track.duration.toString(), track.dateAdded.toString()).joinToString("\u0000")
    return MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

fun isLibraryTrackHidden(
    entry: LibraryExclusionEntity?, source: String, track: Track,
): Boolean = entry != null && entry.sourceId == source && entry.trackId == track.id &&
    entry.reason == "USER_HIDDEN" && entry.schemaVersion == 1 &&
    entry.guardFingerprint == libraryVisibilityFingerprint(track)

/** Expected snapshot, never an instruction to modify a physical URI. */
data class LocalVisibilitySelection(
    val trackId: String,
    val uri: String,
    val fingerprint: String,
    val owner: String,
    val origin: String,
) {
    fun matches(track: Track): Boolean = trackId.isNotBlank() && uri.isNotBlank() &&
        origin == "LOCAL" && track.id == trackId && track.sourceId == owner &&
        track.source.name == origin && track.filepath == uri && libraryVisibilityFingerprint(track) == fingerprint

    override fun toString(): String = "LocalVisibilitySelection(redacted)"

    companion object {
        fun capture(track: Track) = LocalVisibilitySelection(
            trackId = track.id,
            uri = track.filepath,
            fingerprint = libraryVisibilityFingerprint(track),
            owner = track.sourceId,
            origin = track.source.name,
        )
    }
}

/** Never let the last row with a reused ID authorize a collection exclusion. */
internal fun ui9VerifiedVisibilitySelection(selection: List<LocalVisibilitySelection>, catalog: List<Track>): List<Track>? {
    if (selection.isEmpty() || selection.map { it.trackId }.distinct().size != selection.size) return null
    val byId = catalog.groupBy { it.id }
    return selection.map { expected ->
        byId[expected.trackId]?.singleOrNull()?.takeIf(expected::matches) ?: return null
    }
}

sealed interface LocalVisibilityBatchResult {
    data class Hidden(val count: Int) : LocalVisibilityBatchResult
    data class Rejected(val message: String) : LocalVisibilityBatchResult
}

sealed interface LocalVisibilityResult {
    data object Hidden : LocalVisibilityResult
    data object Restored : LocalVisibilityResult
    data class Rejected(val message: String) : LocalVisibilityResult
}
