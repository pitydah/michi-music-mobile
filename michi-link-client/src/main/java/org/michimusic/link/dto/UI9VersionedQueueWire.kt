package org.michimusic.link.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** R1.5 queue coordinator fields, not inferred from a client version string. */
@Serializable
internal data class UI9VersionedQueueWire(
    @SerialName("server_boot_id") val bootId: String = "",
    @SerialName("queue_id") val queueId: String = "",
    @SerialName("queue_version") val version: Long = -1,
    @SerialName("queue_degraded") val degraded: Boolean = false,
    @SerialName("current_index") val currentIndex: Int? = null,
    @SerialName("current_item_id") val currentItemId: String? = null,
    val items: List<UI9VersionedQueueItem>? = null,
) {
    fun project(): QueueDto? {
        val rows = items ?: return null
        if (degraded || rows.indices.any { rows[it].position != it }) return null
        val revision = UI9QueueRevision(bootId, queueId, version, rows.map { it.id }, rows.map { it.trackId })
        if (!revision.valid()) return null
        val index = currentIndex ?: -1
        if (index != -1 && (index !in rows.indices || currentItemId != rows[index].id)) return null
        if (index == -1 && currentItemId != null) return null
        return QueueDto(
            tracks = rows.map { QueueTrackDto(it.trackId, it.title, it.artist, it.album, it.duration, it.coverId) },
            currentIndex = index,
            queueId = queueId,
            queueVersion = version,
            serverBootId = bootId,
            currentItemId = currentItemId,
            queueDegraded = degraded,
            currentTrackId = rows.getOrNull(index)?.trackId.orEmpty(),
            itemIds = rows.map { it.id },
            itemPositions = rows.map { it.position },
            ui9Revision = revision,
            ui9CurrentItemId = currentItemId,
        )
    }
}

@Serializable
internal data class UI9VersionedQueueItem(val id: String = "", @SerialName("track_id") val trackId: String = "",
    val position: Int = -1, val title: String = "", val artist: String = "", val album: String = "",
    val duration: Long = 0L, @SerialName("cover_id") val coverId: String = "")

@Serializable
internal data class UI9VersionedJumpRequest(
    @SerialName("queue_item_id") val itemId: String,
    @SerialName("queue_id") val queueId: String,
    @SerialName("expected_queue_version") val version: Long,
    @SerialName("server_boot_id") val bootId: String,
    @SerialName("position_ms") val positionMs: Long = 0L,
)
