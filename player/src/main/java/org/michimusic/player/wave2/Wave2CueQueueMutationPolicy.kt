package org.michimusic.player.wave2

/** CUE is a confirmed, ordered album program, not a mutable playlist.
 * A standard queue command must replace the whole session before appending,
 * moving, removing or shuffling rows. Pure policy; no filesystem or Media3.
 */
object Wave2CueQueueMutationPolicy {
    fun isCueSession(ids: Iterable<String>): Boolean =
        Wave2CuePersistencePolicy.containsTransientId(ids)

    /** Fail closed for mixed, malformed and otherwise reserved CUE IDs. */
    fun mayAppend(activeIds: List<String>, requestedIds: List<String>): Boolean =
        requestedIds.isNotEmpty() && !isCueSession(activeIds) && !isCueSession(requestedIds)

    fun mayMutate(activeIds: List<String>): Boolean = !isCueSession(activeIds)

    /** CUE can only enter through an explicit whole-program replacement. */
    fun mayReplace(requestedIds: List<String>): Boolean =
        if (isCueSession(requestedIds)) Wave2CueBatchPolicy.isCanonicalRequest(requestedIds)
        else true
}
