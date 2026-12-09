package org.michimusic.data.repository

import org.michimusic.core.models.Track

/** Frozen confirmation, distinct from a playlist ID. Playlist rows store membership
 * as IDs; this contract changes membership/name only, never the media bytes. */
class UI9PlaylistEditSnapshot(val id: String, val name: String, val count: Int, ids: List<String>) {
    val trackIds: List<String> = ids.toList()
    fun matches(id: String, name: String, count: Int, ids: List<String>): Boolean =
        this.id.isNotBlank() && this.id == id && this.name == name && this.count == count && trackIds == ids
}

sealed interface UI9PlaylistEdit {
    data class Rename(val name: String) : UI9PlaylistEdit
    data object Delete : UI9PlaylistEdit
    data class Remove(val track: UI9PlaylistTrackEvidence) : UI9PlaylistEdit
    class Append(selection: List<UI9PlaylistTrackEvidence>) : UI9PlaylistEdit {
        val selection = selection.toList()
    }
}

enum class UI9PlaylistEditResult { APPLIED, CONFLICT, INVALID, FAILED }

/** Never remove all equal IDs: a corrupt/ambiguous occurrence requires review. */
internal fun ui9RemovedPlaylistIds(ids: List<String>, target: String): List<String>? {
    if (target.isBlank() || ids.count { it == target } != 1) return null
    return ids.filterNot { it == target }
}

/** Evidence of the selected file, not editable display metadata. Never serialized. */
data class UI9PlaylistTrackEvidence(val id: String, val owner: String, val origin: String,
                                   val uri: String, val size: Long, val digest: String) {
    fun valid() = id.isNotBlank() && id == id.trim() && ',' !in id && uri.isNotBlank() && size >= 0L &&
        (origin == "LOCAL" || origin == "SYNCED")
    override fun toString() = "UI9PlaylistTrackEvidence(redacted)"
    companion object {
        fun capture(track: Track) = UI9PlaylistTrackEvidence(track.id, track.sourceId, track.source.name,
            track.filepath, track.size, track.contentHash)
    }
}

/** A legacy playlist only stores IDs. Refuse ambiguous IDs even when one matches
 * the evidence; never trim, replace, deduplicate or silently omit requested IDs. */
class UI9PlaylistCatalogEvidence(catalog: List<Track>) {
    val uniqueTracks: List<Track> = catalog.groupBy { it.id }.values.mapNotNull { rows ->
        // Display/selection admits canonical catalog rows; append authority is
        // enforced separately by ui9PlaylistAppendMatches/valid().
        rows.singleOrNull()
    }
    private val byId = uniqueTracks.associate { it.id to UI9PlaylistTrackEvidence.capture(it) }
    fun contains(expected: UI9PlaylistTrackEvidence) = byId[expected.id] == expected
    fun matches(selection: List<UI9PlaylistTrackEvidence>): Boolean = selection.isNotEmpty() &&
        selection.map { it.id }.distinct().size == selection.size && selection.all(::contains)
}

fun ui9PlaylistAppendMatches(selection: List<UI9PlaylistTrackEvidence>, catalog: List<Track>): Boolean =
    selection.isNotEmpty() && selection.all { it.valid() } &&
        UI9PlaylistCatalogEvidence(catalog).matches(selection)

internal fun ui9AppendedPlaylistIds(existing: List<String>, selection: List<UI9PlaylistTrackEvidence>): List<String>? {
    val incoming = selection.map { it.id }
    if (selection.isEmpty() || selection.any { !it.valid() } || incoming.distinct().size != incoming.size ||
        incoming.any(existing.toHashSet()::contains)) return null
    return existing + incoming
}
