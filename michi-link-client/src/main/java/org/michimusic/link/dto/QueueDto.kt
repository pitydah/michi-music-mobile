package org.michimusic.link.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * MIM-08: R1.4 active queue. The Micro Server returns
 * `{queue_id, queue_version, queue_degraded, items:[{id,track_id,position}], ...}`.
 * `id` is the queue ITEM identity; `track_id` is the library track. Mobile must
 * never confuse them: duplicate tracks in a queue are distinct items.
 */
@Serializable
data class QueueDto(
    // Legacy `/queue` payloads carried a `tracks` array. Kept for compatibility
    // with already-certified endpoints; R1.5 `items` are preferred and richer.
    val tracks: List<QueueTrackDto> = emptyList(),
    val items: List<QueueItemDto> = emptyList(),
    @SerialName("current_index") val currentIndex: Int = -1,
    @SerialName("total_duration") val totalDuration: Long = 0L,
    @SerialName("queue_id") val queueId: String = "",
    @SerialName("queue_version") val queueVersion: Long = 0L,
    @SerialName("server_boot_id") val serverBootId: String = "",
    @SerialName("current_item_id") val currentItemId: String? = null,
    @SerialName("queue_degraded") val queueDegraded: Boolean = false,
    @SerialName("queue_degraded_reason") val queueDegradedReason: String? = null,
    @SerialName("current_track_id") val currentTrackId: String = "",
    @SerialName("position_ms") val positionMs: Long = -1L,
    val playing: Boolean = false,
    val volume: Int = -1,
    val muted: Boolean = false,
    @SerialName("previous_volume") val previousVolume: Int? = null,
    @SerialName("shuffle_enabled") val shuffleEnabled: Boolean = false,
    val shuffle: Boolean = false,
    @SerialName("repeat_mode") val repeatMode: String = "",
    val repeat: String = "",
    /** Parallel to [tracks]; empty when the producer did not expose item ids. */
    @SerialName("item_ids") val itemIds: List<String> = emptyList(),
    @SerialName("item_positions") val itemPositions: List<Int> = emptyList(),
    // UI9-46 queue evidence is a runtime projection; never serialized back.
    @kotlinx.serialization.Transient val ui9Revision: UI9QueueRevision? = null,
    @kotlinx.serialization.Transient val ui9CurrentItemId: String? = null,
    @kotlinx.serialization.Transient val ui9QueueVersionPresent: Boolean = false,
    @kotlinx.serialization.Transient val ui9QueueVersionValid: Boolean = false,
) {
    fun itemIdAt(index: Int): String? =
        items.getOrNull(index)?.id?.takeIf { it.isNotBlank() }
            ?: itemIds.getOrNull(index)?.takeIf { it.isNotBlank() }

    val effectiveTracks: List<QueueTrackDto>
        get() = tracks.ifEmpty { items.map { it.toQueueTrack() } }

    val effectiveItemIds: List<String>
        get() = items.map { it.id }.ifEmpty { itemIds }

    fun hasStableItemIds(): Boolean {
        val ids = effectiveItemIds
        val trackCount = effectiveTracks.size
        return ids.size == trackCount && ids.all { it.isNotBlank() } &&
            ids.distinct().size == ids.size
    }

    val effectiveCurrentTrackId: String
        get() = currentTrackId.ifBlank {
            currentItemId?.let { id -> items.firstOrNull { it.id == id }?.trackId }
                ?: effectiveTracks.getOrNull(currentIndex)?.trackId.orEmpty()
        }

    val effectiveShuffle: Boolean get() = shuffleEnabled || shuffle
    val effectiveRepeatMode: String get() = repeatMode.ifBlank { repeat }
}

/** One queued occurrence as returned by the R1.4 coordinator. */
@Serializable
data class QueueItemDto(
    @SerialName("id") val id: String = "",
    @SerialName("track_id") val trackId: String = "",
    val position: Int = 0,
    // A producer MAY enrich items with track metadata. Optional, never invented.
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val duration: Long = 0L,
    @SerialName("cover_id") val coverId: String = "",
) {
    fun toQueueTrack(): QueueTrackDto = QueueTrackDto(
        trackId = trackId.ifBlank { id },
        title = title,
        artist = artist,
        album = album,
        duration = duration,
        coverId = coverId,
    )
}

@Serializable
data class QueueTrackDto(
    @SerialName("track_id") val trackId: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val duration: Long = 0L,
    @SerialName("cover_id") val coverId: String = "",
    @SerialName("download_path") val downloadPath: String = "",
)

@Serializable
data class QueueJumpRequestDto(
    val index: Int? = null,
    @SerialName("queue_item_id") val queueItemId: String? = null,
    @SerialName("queue_id") val queueId: String? = null,
    @SerialName("expected_queue_version") val expectedQueueVersion: Long? = null,
    @SerialName("server_boot_id") val serverBootId: String? = null,
    @SerialName("position_ms") val positionMs: Long? = null,
)

@Serializable
data class QueueAddRequestDto(
    @SerialName("track_ids") val trackIds: List<String>,
    val position: String? = null,
    @SerialName("after_item_id") val afterItemId: String? = null,
    @SerialName("queue_id") val queueId: String? = null,
    @SerialName("expected_queue_version") val expectedQueueVersion: Long? = null,
    @SerialName("server_boot_id") val serverBootId: String? = null,
)

@Serializable
data class QueueAddResponseDto(
    @SerialName("added_item_ids") val addedItemIds: List<String> = emptyList(),
    @SerialName("added_items") val addedItems: List<QueueItemDto> = emptyList(),
    @SerialName("queue_id") val queueId: String = "",
    @SerialName("queue_version") val queueVersion: Long = 0L,
    @SerialName("server_boot_id") val serverBootId: String = "",
) {
    val effectiveItemIds: List<String>
        get() = addedItemIds.ifEmpty { addedItems.map { it.id } }
}

@Serializable
data class QueueRepeatRequestDto(
    val mode: String, // "off", "one", "all"
    @SerialName("expected_queue_version") val expectedQueueVersion: Long? = null,
    @SerialName("server_boot_id") val serverBootId: String? = null,
)

@Serializable
data class QueueRepeatResponseDto(
    @SerialName("repeat_mode") val repeatMode: String = "",
    val mode: String = "",
    val repeat: String = "",
    @SerialName("queue_version") val queueVersion: Long = 0L,
    @SerialName("server_boot_id") val serverBootId: String = "",
) {
    /** R1.5 emits canonical + alias fields with identical values. */
    val effectiveMode: String get() = repeatMode.ifBlank { mode.ifBlank { repeat } }
}

@Serializable
data class QueueShuffleRequestDto(
    val enabled: Boolean,
    @SerialName("expected_queue_version") val expectedQueueVersion: Long? = null,
    @SerialName("server_boot_id") val serverBootId: String? = null,
)

@Serializable
data class QueueShuffleResponseDto(
    @SerialName("shuffle_enabled") val shuffleEnabled: Boolean = false,
    val enabled: Boolean = false,
    val shuffle: Boolean = false,
    @SerialName("queue_version") val queueVersion: Long = 0L,
    @SerialName("server_boot_id") val serverBootId: String = "",
) {
    val effectiveShuffle: Boolean get() = shuffleEnabled || enabled || shuffle
}
