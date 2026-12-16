package org.michimusic.mobile.playback

import org.michimusic.core.models.Track

/** File identity, independent of editable display metadata and list position. */
internal data class UI9ActionIdentity(val id: String, val sourceId: String, val origin: String, val uri: String) {
    fun stableKey(): String = listOf(id, sourceId, origin, uri).joinToString("") { "${it.length}:$it" }
}

internal fun ui9ActionIdentity(track: Track) = UI9ActionIdentity(track.id, track.sourceId, track.source.name, track.filepath)

internal data class UI9ActionFileEvidence(val identity: UI9ActionIdentity, val size: Long, val digest: String,
                                         val indexRevision: Long? = null)
internal fun ui9ActionFileEvidence(track: Track) =
    UI9ActionFileEvidence(ui9ActionIdentity(track), track.size, track.contentHash, track.playbackCatalogRevision)

/** Content identity evidence for one playback occurrence; never includes display metadata. */
internal fun ui9ContentEvidenceKey(identity: UI9ActionIdentity, size: Long, digest: String,
                                   indexRevision: Long?): String =
    listOf(identity.stableKey(), size.toString(), digest, indexRevision?.toString().orEmpty())
        .joinToString("\u001f")

internal fun ui9TrackContentKey(track: Track?): String {
    val evidence = track?.let(::ui9ActionFileEvidence) ?: return ""
    return ui9ContentEvidenceKey(evidence.identity, evidence.size, evidence.digest, evidence.indexRevision)
}

internal fun UI9TransportTarget.contentKey(): String {
    val evidence = fileEvidence
    return if (evidence != null) {
        ui9ContentEvidenceKey(evidence.identity, evidence.size, evidence.digest, evidence.indexRevision)
    } else identity.stableKey()
}

/** Reject ID collisions before a canonical collection's deduplication can hide them. */
internal fun ui9ExactActionTrack(raw: List<Track>, eligible: List<Track>, selected: Track): Track? {
    val identity = ui9ActionIdentity(selected)
    if (identity.id.isBlank()) return null
    val evidence = ui9ActionFileEvidence(selected)
    fun sameFile(candidate: Track) = ui9ActionFileEvidence(candidate) == evidence
    val candidates = raw.filter { it.id == identity.id }
    if (candidates.isEmpty() || candidates.any { !sameFile(it) }) return null
    return eligible.singleOrNull(::sameFile)
}

internal fun ui9LocalEntryIds(tracks: List<Track>, entries: List<org.michimusic.core.models.QueueEntry>): List<String> {
    if (tracks.size != entries.size || tracks.indices.any {
            entries[it].canonicalTrackId != tracks[it].id ||
                ui9ActionFileEvidence(tracks[it]) != ui9ActionFileEvidence(entries[it].track)
        }) return emptyList()
    return entries.map { it.entryId }
}

internal data class UI9QueueActionStamp(
    val epoch: Long, val endpointId: String, val remote: Boolean,
    val identities: List<UI9ActionIdentity>, val entryIds: List<String>,
    val fileEvidence: List<UI9ActionFileEvidence>,
    val remoteRevision: org.michimusic.link.dto.UI9QueueRevision? = null,
) {
    fun valid(): Boolean = fileEvidence.size == identities.size &&
        fileEvidence.indices.all { fileEvidence[it].identity == identities[it] } &&
        (!remote || remoteRevision == null || (remoteRevision.valid() && remoteRevision.trackIds == identities.map { it.id })) &&
        (remote || (entryIds.size == identities.size &&
            entryIds.none { it.isBlank() } && entryIds.distinct().size == entryIds.size))
    fun matches(live: UI9QueueActionStamp): Boolean = valid() && live.valid() && this == live
}

internal fun ui9QueueActionStamp(epoch: Long, endpointId: String, remote: Boolean,
    tracks: List<Track>, entries: List<String>,
    remoteRevision: org.michimusic.link.dto.UI9QueueRevision? = null): UI9QueueActionStamp =
    UI9QueueActionStamp(epoch, endpointId, remote, tracks.map(::ui9ActionIdentity), entries.toList(),
        tracks.map(::ui9ActionFileEvidence), remoteRevision.takeIf { remote })

/** A legacy host only accepts an index; identical occurrences cannot be disambiguated. */
internal fun ui9RemoteJumpMatches(expected: List<UI9ActionIdentity>, actual: List<UI9ActionIdentity>, index: Int): Boolean =
    expected == actual && index in expected.indices && expected[index].id.isNotBlank() &&
        expected.count { it == expected[index] } == 1

/** Public opaque carrier for RemoteUiState; the actual evidence stays module-local. */
class UI9QueueJumpStamp internal constructor(internal val evidence: UI9QueueActionStamp) {
    override fun equals(other: Any?): Boolean = other is UI9QueueJumpStamp && evidence == other.evidence
    override fun hashCode(): Int = evidence.hashCode()
    override fun toString(): String = "UI9QueueJumpStamp(redacted)"
}
