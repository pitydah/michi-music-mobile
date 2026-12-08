package org.michimusic.player

import androidx.media3.common.MediaItem

internal data class UI9CommitIdentity(
    val mediaId: String,
    val occurrence: String,
    val identity: PlaybackStateStore.SavedTrackIdentity,
    val catalogRevision: String,
    val indexRevision: Long,
)

internal fun ui9CommitIdentities(items: List<MediaItem>): List<UI9CommitIdentity>? {
    if (items.isEmpty()) return null
    val seen = HashSet<String>(items.size)
    return items.map { item ->
        val identity = savedTrackIdentity(item) ?: return null
        val token = ui9Occurrence(item) ?: return null
        if (ui9ObservedIdentity(item) != identity || !seen.add(token)) return null
        val revision = ui9ItemCatalogRevision(item) ?: return null
        val indexRevision = ui9ItemIndexRevision(item) ?: return null
        UI9CommitIdentity(item.mediaId, token, identity, revision, indexRevision)
    }
}

/** In-memory evidence from the last catalog read, not a durable authorization token. */
internal class UI9QueueCommitReceipt(items: List<MediaItem>, private val fence: () -> Boolean) {
    val items: List<MediaItem> = java.util.Collections.unmodifiableList(ArrayList(items))
    fun isCurrent(): Boolean = fence()
}

/** A guard is checked before each stage, including after reentrant player callbacks. */
internal inline fun ui9CommitStageAllowed(current: () -> Boolean, generation: () -> Boolean,
                                          catalog: () -> Boolean): Boolean =
    generation() && current() && catalog() && current() && generation()
