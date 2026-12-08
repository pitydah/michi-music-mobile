package org.michimusic.link.dto

/** A producer-issued queue occurrence vector, scoped to a boot and version.
 * No track id, position or timestamp can substitute for this identity. The
 * occurrence vectors are defensive snapshots: mutating the caller's lists must
 * never change an authorization decision. */
class UI9QueueRevision(
    val bootId: String,
    val queueId: String,
    val version: Long,
    itemIds: List<String>,
    trackIds: List<String>,
) {
    private val itemSnapshot: List<String> =
        java.util.Collections.unmodifiableList(java.util.ArrayList(itemIds))
    private val trackSnapshot: List<String> =
        java.util.Collections.unmodifiableList(java.util.ArrayList(trackIds))

    val itemIds: List<String> get() = itemSnapshot
    val trackIds: List<String> get() = trackSnapshot

    fun copy(
        bootId: String = this.bootId,
        queueId: String = this.queueId,
        version: Long = this.version,
        itemIds: List<String> = this.itemIds,
        trackIds: List<String> = this.trackIds,
    ): UI9QueueRevision = UI9QueueRevision(bootId, queueId, version, itemIds, trackIds)

    fun valid(): Boolean = bootId.isNotBlank() && queueId.isNotBlank() && version >= 0L &&
        itemIds.size == trackIds.size && itemIds.none { it.isBlank() } &&
        itemIds.distinct().size == itemIds.size && trackIds.none { it.isBlank() }

    fun sameQueue(other: UI9QueueRevision?): Boolean = other != null && valid() && other.valid() &&
        bootId == other.bootId && queueId == other.queueId

    fun exact(other: UI9QueueRevision?): Boolean = valid() && other?.valid() == true && this == other

    fun acceptsObservation(other: UI9QueueRevision?): Boolean = other != null && other.valid() &&
        (bootId != other.bootId || other.version > version || exact(other))

    fun jumpObserved(other: UI9QueueRevision?, index: Int, observedIndex: Int, observedItem: String?): Boolean =
        sameQueue(other) && other != null && other.version > version && other.version - version == 1L &&
            itemIds == other.itemIds && trackIds == other.trackIds && index in itemIds.indices &&
            index == observedIndex && itemIds[index] == observedItem

    override fun equals(other: Any?): Boolean = other is UI9QueueRevision &&
        bootId == other.bootId && queueId == other.queueId && version == other.version &&
        itemIds == other.itemIds && trackIds == other.trackIds

    override fun hashCode(): Int = listOf(bootId, queueId, version, itemIds, trackIds).hashCode()

    override fun toString(): String = "UI9QueueRevision(redacted)"
}
