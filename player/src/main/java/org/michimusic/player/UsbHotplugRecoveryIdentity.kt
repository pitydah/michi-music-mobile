package org.michimusic.player

/**
 * R15: the queue position is NOT its identity; after a same-length mutation,
 * Media3 can still expose an index with different PCM. The caller captures
 * these values from the MediaItem BEFORE stop()/prepare(), and rechecks after
 * every potentially reentrant action. A stale local/remote handoff also fails.
 */
internal data class UsbHotplugRecoveryIdentity(
    val queueIndex: Int,
    val itemCount: Int,
    val mediaId: String,
    val queueEntryId: String?,
    val uri: String?,
    val clippingStartMs: Long,
    val clippingEndMs: Long,
    val ownerRevision: Long,
    val intentGeneration: Long,
) {
    fun remainsTheSame(other: UsbHotplugRecoveryIdentity?): Boolean =
        mediaId.isNotEmpty() && itemCount > 0 && queueIndex in 0 until itemCount && this == other

    /** A fresh manual USB preparation may target a different local queue occurrence.
     * This is not permission to Play or evidence of its PCM format. The controller
     * also binds the exact queue generation, period UID and cancellation generation. */
    fun canPrepareDifferentUsbOccurrence(other: UsbHotplugRecoveryIdentity?): Boolean =
        other != null && itemCount > 1 && itemCount == other.itemCount &&
        queueIndex in 0 until itemCount && other.queueIndex in 0 until itemCount && queueIndex != other.queueIndex &&
        mediaId.isNotBlank() && other.mediaId.isNotBlank() && !uri.isNullOrBlank() && !other.uri.isNullOrBlank() &&
        !queueEntryId.isNullOrBlank() && !other.queueEntryId.isNullOrBlank() && queueEntryId != other.queueEntryId &&
        ownerRevision == other.ownerRevision && intentGeneration == other.intentGeneration
}

/** The explicit Play on an admitted USB session authorizes only the captured playback
 * order and queue. Main confined; a boundary is single-use and cannot survive cancellation.
 * The controller must additionally prove terminal USB ownership and fresh admission. */
internal class UsbAlbumContinuation<E : Any> private constructor(
    private val queue: List<UsbHotplugRecoveryIdentity>, private var cursor: Int,
    private var entry: E, private val stamp: Stamp, private val order: Order,
) {
    data class Stamp(val queueGeneration: Long, val cancellation: Long, val routeGeneration: Long)
    /** Exact traversal, including the shuffle permutation, captured from Media3.
     * No prediction from a random seed or current index. OFF never wraps; ONE
     * requires a fresh transport even for the same occurrence. */
    data class Order(val indices: List<Int>, val repeat: Repeat, val shuffled: Boolean) {
        enum class Repeat { OFF, ONE, ALL }
        fun valid(size: Int): Boolean = indices.size == size && indices.toSet() == (0 until size).toSet() &&
            (shuffled || indices == (0 until size).toList())
        fun next(index: Int): Int? {
            val at = indices.indexOf(index)
            if (at < 0) return null
            return when (repeat) {
                Repeat.ONE -> index
                Repeat.OFF -> indices.getOrNull(at + 1)
                Repeat.ALL -> indices[(at + 1) % indices.size]
            }
        }
        companion object {
            fun linear(size: Int) = Order((0 until size).toList(), Repeat.OFF, false)
        }
    }
    class Boundary<E : Any> internal constructor(val previous: E,
        val from: UsbHotplugRecoveryIdentity, val target: UsbHotplugRecoveryIdentity) {
        internal var seekRequested = false
        internal var seekSeen = false
        internal var seekBatchSeen = false
    }
    private var pending: Boundary<E>? = null
    private var cancelled = false
    fun matches(snapshot: List<UsbHotplugRecoveryIdentity>?, now: Stamp, linear: Boolean): Boolean =
        matches(snapshot, now, if (linear) Order.linear(queue.size) else null)
    fun matches(snapshot: List<UsbHotplugRecoveryIdentity>?, now: Stamp, currentOrder: Order?): Boolean =
        !cancelled && stamp == now && queue == snapshot && order == currentOrder
    fun owns(value: E, occurrence: UsbHotplugRecoveryIdentity?): Boolean =
        !cancelled && pending == null && entry === value && queue[cursor].remainsTheSame(occurrence)
    fun claimEnd(value: E, occurrence: UsbHotplugRecoveryIdentity?): Boundary<E>? {
        if (!owns(value, occurrence)) return null
        val target = order.next(cursor) ?: return null
        return Boundary(entry, queue[cursor], queue[target]).also { pending = it }
    }
    fun pendingBoundary(): Boundary<E>? = pending.takeUnless { cancelled }
    fun requestSeek(b: Boundary<E>, terminalHostComplete: Boolean): Boolean {
        if (cancelled || pending !== b || b.seekRequested || !terminalHostComplete) return false
        b.seekRequested = true
        return true
    }
    fun observeSeek(fromIndex: Int, toIndex: Int, position: Long, explicitSeek: Boolean): Boolean {
        val b = pendingBoundary() ?: return false
        if (!b.seekRequested || b.seekSeen || !explicitSeek || fromIndex != b.from.queueIndex ||
            toIndex != b.target.queueIndex || position != 0L) return false
        b.seekSeen = true
        return true
    }
    fun observeSeekBatch(occurrence: UsbHotplugRecoveryIdentity?, discontinuity: Boolean): Boolean {
        val b = pendingBoundary() ?: return false
        if (!b.seekSeen || b.seekBatchSeen || !discontinuity || !b.target.remainsTheSame(occurrence)) return false
        b.seekBatchSeen = true
        return true
    }
    fun canRebuild(b: Boundary<E>, occurrence: UsbHotplugRecoveryIdentity?): Boolean =
        !cancelled && pending === b && b.seekBatchSeen && b.target.remainsTheSame(occurrence)
    fun commit(b: Boundary<E>, replacement: E, occurrence: UsbHotplugRecoveryIdentity?): Boolean {
        if (!canRebuild(b, occurrence) || replacement === entry) return false
        cursor = b.target.queueIndex
        entry = replacement
        pending = null
        return true
    }
    fun cancel() { cancelled = true; pending = null }
    companion object {
        fun <E : Any> begin(queue: List<UsbHotplugRecoveryIdentity>, current: UsbHotplugRecoveryIdentity,
            entry: E, stamp: Stamp, order: Order = Order.linear(queue.size)): UsbAlbumContinuation<E>? {
            if (queue.size !in 1..4096 || current.queueIndex !in queue.indices ||
                !order.valid(queue.size) || order.next(current.queueIndex) == null ||
                !current.remainsTheSame(queue[current.queueIndex]) || stamp.queueGeneration < 0 ||
                stamp.cancellation < 0 || stamp.routeGeneration < 0) return null
            if (queue.withIndex().any { (index, item) -> item.queueIndex != index || item.itemCount != queue.size ||
                    item.ownerRevision != current.ownerRevision || item.intentGeneration != current.intentGeneration ||
                    item.mediaId.isBlank() || item.queueEntryId.isNullOrBlank() ||
                    item.uri?.let { it.startsWith("file:") || it.startsWith("content:") } != true } ||
                queue.map { it.queueEntryId }.distinct().size != queue.size) return null
            return UsbAlbumContinuation(queue.toList(), current.queueIndex, entry, stamp, order.copy(indices = order.indices.toList()))
        }
    }
}

/** Topology accepted by the USB pause-at-window-end contract. The decoder and
 * provider still prove the exact period UID and PCM occurrence independently. */
internal object UsbExclusiveSinglePeriodFence {
    fun accepts(windowCount: Int, periodCount: Int, windowIndex: Int,
        firstPeriodIndex: Int, lastPeriodIndex: Int, periodWindowIndex: Int): Boolean =
        windowCount > 0 && periodCount == windowCount && windowIndex in 0 until windowCount &&
            firstPeriodIndex == windowIndex && lastPeriodIndex == windowIndex && periodWindowIndex == windowIndex
}
