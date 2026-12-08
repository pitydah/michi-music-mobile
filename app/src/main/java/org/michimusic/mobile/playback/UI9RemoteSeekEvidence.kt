package org.michimusic.mobile.playback

internal const val UI9_REMOTE_SEEK_WAITING = "Desplazamiento en curso; posición pendiente de verificar"

/** Explicit observation, not the command's transport ACK. The key vector is
 * scoped to the current connection and contains no persisted telemetry. */
internal data class UI9RemoteSeekSample(
    val keys: List<String>, val index: Int, val activeKey: String, val duration: Long,
    val queueId: String, val stateQueueId: String, val queueIndex: Int,
    val position: Long?, val playing: Boolean?,
) {
    override fun toString(): String = "UI9RemoteSeekSample(redacted)"
}

internal fun ui9RemoteSeekPreflight(expected: List<String>, index: Int, key: String,
    duration: Long, target: Long, sample: UI9RemoteSeekSample?): Boolean =
    sample != null && expected.isNotEmpty() && expected.none { it.isBlank() } &&
        expected == sample.keys && index in expected.indices && index == sample.index &&
        expected[index] == key && key == sample.activeKey && expected.count { it == key } == 1 &&
        duration > 0L && duration == sample.duration && target in 0L..duration &&
        (sample.queueIndex < 0 || sample.queueIndex == index) &&
        (sample.queueId.isBlank() || sample.stateQueueId.isBlank() || sample.queueId == sample.stateQueueId)

/** No success on defaults, same-position/no-op, duplicate occurrences, unknown
 * queue identity, or ordinary progression. Exact readback deliberately prefers
 * a false negative over a false vibration. Even this does not prove atomic CAS
 * or exclusive causality on a legacy host. */
internal fun ui9RemoteSeekConfirmed(before: UI9RemoteSeekSample?, after: UI9RemoteSeekSample?,
    target: Long, elapsedMs: Long): Boolean {
    if (before == null || after == null || elapsedMs < 0L) return false
    if (!ui9RemoteSeekPreflight(before.keys, before.index, before.activeKey, before.duration, target, before) ||
        !ui9RemoteSeekPreflight(before.keys, before.index, before.activeKey, before.duration, target, after)) return false
    if (before.queueId.isBlank() || before.queueId != before.stateQueueId || before.queueId != after.queueId ||
        after.queueId != after.stateQueueId || before.queueIndex != before.index || after.queueIndex != after.index) return false
    val prior = before.position ?: return false
    val observed = after.position ?: return false
    if (prior !in 0L..before.duration || observed != target || prior == observed) return false
    val playing = before.playing ?: return false
    if (playing != after.playing) return false
    if (!playing) return true
    // A changed target exactly observed while playing must be distinguishable
    // from ordinary forward progression at 1x; no positive claim for small moves.
    return if (observed < prior) prior - observed > 500L
        else observed - prior > elapsedMs && observed - prior - elapsedMs > 500L
}
