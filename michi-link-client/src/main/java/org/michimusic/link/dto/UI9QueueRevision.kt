package org.michimusic.link.dto

/** A producer-issued queue occurrence vector, scoped to a boot and version.
 * No track id, position or timestamp can substitute for this identity. */
data class UI9QueueRevision(val bootId: String, val queueId: String, val version: Long,
    val itemIds: List<String>, val trackIds: List<String>) {
    fun valid(): Boolean = bootId.isNotBlank() && queueId.isNotBlank() && version >= 0L &&
        itemIds.size == trackIds.size && itemIds.none { it.isBlank() } &&
        itemIds.distinct().size == itemIds.size && trackIds.none { it.isBlank() }
    fun sameQueue(other: UI9QueueRevision?): Boolean = other != null && valid() && other.valid() &&
        bootId == other.bootId && queueId == other.queueId
    fun exact(other: UI9QueueRevision?): Boolean = valid() && other?.valid() == true && this == other
    fun acceptsObservation(other: UI9QueueRevision?): Boolean = other != null && other.valid() &&
        (bootId != other.bootId || other.version > version || exact(other))
    fun jumpObserved(other: UI9QueueRevision?, index: Int, observedIndex: Int, observedItem: String?): Boolean =
        sameQueue(other) && other != null && other.version > version && other.version - version == 1L && itemIds == other.itemIds &&
            trackIds == other.trackIds && index in itemIds.indices && index == observedIndex && itemIds[index] == observedItem
    override fun toString(): String = "UI9QueueRevision(redacted)"
}
