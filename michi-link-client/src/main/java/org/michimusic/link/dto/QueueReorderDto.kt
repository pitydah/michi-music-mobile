package org.michimusic.link.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class QueueReorderRequest(
    @SerialName("item_ids") val itemIds: List<String>,
    @SerialName("queue_id") val queueId: String? = null,
    @SerialName("expected_queue_version") val expectedQueueVersion: Long? = null,
    @SerialName("server_boot_id") val serverBootId: String? = null,
)

@Serializable
data class QueueSaveRequest(
    val name: String,
    @SerialName("track_ids") val trackIds: List<String>,
)

@Serializable
data class SavedQueueDto(
    val id: String,
    val name: String,
    @SerialName("track_count") val trackCount: Int = 0,
    @SerialName("saved_at") val savedAt: String = "",
)

@Serializable
data class QueueTransferRequest(
    @SerialName("track_ids") val trackIds: List<String>,
    @SerialName("current_index") val currentIndex: Int,
    @SerialName("position_ms") val positionMs: Long,
    val source: String,
    @SerialName("queue_id") val queueId: String? = null,
    @SerialName("expected_queue_version") val expectedQueueVersion: Long? = null,
    @SerialName("server_boot_id") val serverBootId: String? = null,
)

@Serializable
data class QueueTransferResponse(
    val success: Boolean = false,
    @SerialName("session_id") val sessionId: String = "",
    // UI9-46 optional occurrence evidence. Absent fields stay unknown; they are
    // never inferred from the legacy success/session fields.
    val accepted: Boolean? = null,
    @SerialName("queue_id") val queueId: String? = null,
    @SerialName("queue_version") val queueVersion: Long? = null,
    @SerialName("server_boot_id") val serverBootId: String? = null,
    @SerialName("item_ids") val itemIds: List<String> = emptyList(),
    @SerialName("current_index") val currentIndex: Int? = null,
    @SerialName("position_ms") val positionMs: Long? = null,
)
