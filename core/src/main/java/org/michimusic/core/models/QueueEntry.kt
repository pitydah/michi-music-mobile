package org.michimusic.core.models

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * QueueEntry models a unique position and instance in the playback queue.
 * Disambiguates duplicate tracks (e.g., A, B, A) and distinct physical representations
 * of the same musical composition.
 */
@Serializable
data class QueueEntry(
    val entryId: String = UUID.randomUUID().toString(),
    val track: Track,
    val position: Int = 0,
    val canonicalTrackId: String = track.id,
    val locationId: String? = null,
    /** Process-local observation; never persisted or serialized to another peer. */
    @kotlinx.serialization.Transient val catalogRevision: String? = null,
    /** Facts captured with the revision; avoid rehashing a whole queue on each observation. */
    @kotlinx.serialization.Transient val catalogRevisionFacts: Pair<Long, String>? = null,
    /** Frozen durable clock (including -1 absence), independent of a copied Track. */
    @kotlinx.serialization.Transient val catalogIndexRevision: Long? = null,
)
