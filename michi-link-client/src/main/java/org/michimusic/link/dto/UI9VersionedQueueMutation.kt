package org.michimusic.link.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** R1.5 operations; indices are resolved exclusively against the captured revision. */
sealed interface UI9VersionedQueueMutation {
    data class Remove(val index: Int) : UI9VersionedQueueMutation
    data class Move(val from: Int, val to: Int) : UI9VersionedQueueMutation
    data class Insert(val trackIds: List<String>, val next: Boolean) : UI9VersionedQueueMutation {
        constructor(trackId: String, next: Boolean) : this(listOf(trackId), next)
    }
    data object Clear : UI9VersionedQueueMutation
}

@Serializable
internal data class UI9VersionedReorderRequest(
    @SerialName("item_ids") val itemIds: List<String>,
    @SerialName("queue_id") val queueId: String,
    @SerialName("expected_queue_version") val version: Long,
    @SerialName("server_boot_id") val bootId: String,
)

@Serializable
internal data class UI9VersionedAddRequest(
    @SerialName("track_ids") val trackIds: List<String>,
    val position: String,
    @SerialName("queue_id") val queueId: String,
    @SerialName("expected_queue_version") val version: Long,
    @SerialName("server_boot_id") val bootId: String,
    @SerialName("after_item_id") val afterItemId: String? = null,
)

@Serializable
data class UI9VersionedAddReceipt(
    @SerialName("added_item_ids") val addedItemIds: List<String> = emptyList(),
    @SerialName("added_items") val addedItems: List<UI9AddedQueueItem> = emptyList(),
    @SerialName("queue_id") val queueId: String = "",
    @SerialName("queue_version") val version: Long = -1,
    @SerialName("server_boot_id") val bootId: String = "",
) {
    fun exactItems(before: UI9QueueRevision, trackIds: List<String>): List<String>? {
        if (queueId != before.queueId || bootId != before.bootId || version <= before.version || trackIds.isEmpty()) return null
        if (addedItems.isNotEmpty() && addedItems.map { it.trackId } != trackIds) return null
        val ids = addedItemIds.ifEmpty { addedItems.map { it.id } }
        val existing = before.itemIds.toHashSet()
        if (ids.size != trackIds.size || ids.toSet().size != ids.size || ids.any { it.isBlank() || it in existing }) return null
        if (addedItems.isNotEmpty() && addedItems.map { it.id } != ids) return null
        return ids
    }
}

@Serializable
data class UI9AddedQueueItem(val id: String = "", @SerialName("track_id") val trackId: String = "")

/** No inference from track IDs: a successful mutation needs a newer, exact vector. */
fun UI9QueueRevision.editObserved(after: UI9QueueRevision?, items: List<String>, tracks: List<String>): Boolean =
    sameQueue(after) && after != null && after.version > version && after.itemIds == items && after.trackIds == tracks

fun UI9QueueRevision.removalObserved(after: UI9QueueRevision?, index: Int): Boolean =
    index in itemIds.indices && editObserved(after, itemIds.filterIndexed { i, _ -> i != index },
        trackIds.filterIndexed { i, _ -> i != index })

fun UI9QueueRevision.movedIds(from: Int, to: Int): List<String>? =
    if (!valid() || from !in itemIds.indices || to !in itemIds.indices || from == to) null
    else itemIds.toMutableList().apply { add(to, removeAt(from)) }

fun UI9QueueRevision.moveObserved(after: UI9QueueRevision?, from: Int, to: Int): Boolean {
    val items = movedIds(from, to) ?: return false
    val tracks = trackIds.toMutableList().apply { add(to, removeAt(from)) }
    return editObserved(after, items, tracks)
}

fun UI9QueueRevision.insertionObserved(after: UI9QueueRevision?, receipt: UI9VersionedAddReceipt,
    trackIds: List<String>, index: Int): Boolean {
    val ids = receipt.exactItems(this, trackIds) ?: return false
    if (index !in 0..itemIds.size || after?.version != receipt.version) return false
    return editObserved(after, itemIds.toMutableList().apply { addAll(index, ids) },
        this.trackIds.toMutableList().apply { addAll(index, trackIds) })
}

/** Non-extension entry point for the app's multi-track append route. */
fun ui9AppendObserved(before: UI9QueueRevision, after: UI9QueueRevision?, receipt: UI9VersionedAddReceipt,
    addedTrackIds: List<String>): Boolean = before.insertionObserved(after, receipt, addedTrackIds, before.itemIds.size)

/** The producer deletes the old active queue row. Its next GET can create a new queue id. */
@Serializable
data class UI9AtomicClearReceipt(val status: String = "",
    @SerialName("queue_id") val queueId: String = "",
    @SerialName("queue_version") val version: Long = -1,
    @SerialName("server_boot_id") val bootId: String = "") {
    fun observed(before: UI9QueueRevision, after: UI9QueueRevision?): Boolean =
        before.valid() && status == "deleted" && queueId == before.queueId && bootId == before.bootId &&
            version > before.version && version - before.version == 1L && after?.valid() == true &&
            after.bootId == bootId && after.version == version && after.queueId != queueId &&
            after.itemIds.isEmpty() && after.trackIds.isEmpty()
}

/** A transfer creates fresh occurrence IDs; the response and readback must name the same ones. */
fun ui9TransferRevision(before: UI9QueueRevision, receipt: QueueTransferResponse?, ids: List<String>,
    index: Int, position: Long, after: UI9QueueRevision?): Boolean {
    if (!before.valid() || receipt?.accepted != true || receipt.sessionId.isBlank() ||
        index !in ids.indices || position < 0 || ids.any { it.isBlank() } ||
        receipt.queueId != before.queueId || receipt.serverBootId != before.bootId ||
        receipt.queueVersion == null || receipt.queueVersion <= before.version || receipt.queueVersion - before.version != 1L ||
        receipt.currentIndex != index || receipt.positionMs != position || after == null || !after.valid()) return false
    val previous = before.itemIds.toHashSet()
    return before.sameQueue(after) && after.version == receipt.queueVersion && after.trackIds == ids &&
        after.itemIds == receipt.itemIds && receipt.itemIds.none { it in previous }
}

@Serializable
internal data class UI9VersionedJumpReceipt(val status: String = "",
    @SerialName("queue_id") val queueId: String = "",
    @SerialName("queue_item_id") val itemId: String = "",
    @SerialName("track_id") val trackId: String = "",
    val index: Int = -1,
    @SerialName("position_ms") val position: Long = -1,
    @SerialName("queue_version") val version: Long = -1,
    @SerialName("server_boot_id") val bootId: String = "") {
    fun matches(before: UI9QueueRevision, selected: Int, positionMs: Long): Boolean =
        before.valid() && selected in before.itemIds.indices && status == "ok" &&
            queueId == before.queueId && bootId == before.bootId && version > before.version &&
            version - before.version == 1L && index == selected && position == positionMs &&
            itemId == before.itemIds[selected] && trackId == before.trackIds[selected]
}

@Serializable
internal data class UI9ExplicitHostPlay(val command: String,
    @SerialName("track_id") val trackId: String,
    @SerialName("position_ms") val positionMs: Long)

@Serializable
internal data class UI9ExplicitHostPlayReceipt(val status: String = "")
