package org.michimusic.player.wave2

/**
 * A CUE row is an in-memory slice of a physical file, NOT a durable library row.
 * Neither PlaybackStateStore nor AppDao may persist CUE virtual IDs: on process
 * recovery there is no independent owner receipt, grants or clip mapping to
 * reconstruct them. A mixed physical/virtual queue is also non-restorable.
 *
 * Treat malformed IDs in the reserved `cue-v1-` namespace as volatile too;
 * the repository must not be induced to resolve them as physical tracks.
 */
object Wave2CuePersistencePolicy {
    private const val RESERVED = "cue-v1-"

    fun isTransientId(value: String): Boolean =
        value.startsWith(RESERVED) ||
            value.startsWith("song/$RESERVED") ||
            value.contains("/song/$RESERVED")

    fun containsTransientId(values: Iterable<String>): Boolean = values.any(::isTransientId)

    /** The valid durable queue has no CUE row, even when mixed with physical tracks. */
    fun durableIdsOrEmpty(values: List<String>): List<String> =
        if (containsTransientId(values)) emptyList() else values
}
