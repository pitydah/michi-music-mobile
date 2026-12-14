package org.michimusic.mobile.playback

import org.michimusic.player.PlayerDependencies

/**
 * Exact consumption context of a pending sensitive-recovery terminal.
 *
 * A terminal belongs to the session epoch, the selection that produced it and
 * the route binding that admitted it. A new selection (including the same track
 * or a different occurrence), an A -> B -> A session round trip or a changed
 * route generation must invalidate the report instead of attributing the old
 * terminal to newer intent.
 *
 * The queue is deliberately not snapshotted: the prepared handoff queue is
 * reconciled by Media3 after admission, so an admission-time queue sample would
 * discard a truthful terminal. Selection identity already advances on every new
 * queue choice, including a re-selection of the same track.
 *
 * Output authority is validated at consumption time rather than snapshotted: an
 * admission-time sample can still describe the previous remote owner. The report
 * is only valid while this phone is the sole local output.
 */
internal data class UI9RecoveryConsumptionContext(
    val epoch: Long,
    val endpointId: String,
    val remoteActive: Boolean,
    val selectionGeneration: Long?,
    val routeGeneration: Long?,
) {
    fun stillDescribes(state: PlaybackSessionState, epoch: Long, selectionCurrent: Boolean): Boolean {
        val authority = PlayerDependencies.outputAuthority.value
        return selectionGeneration != null && selectionCurrent &&
            this.epoch == epoch &&
            endpointId == state.activeEndpoint.id &&
            remoteActive == state.isRemoteActive &&
            routeGeneration == PlayerDependencies.usbDacManager?.manualStallRouteGeneration &&
            authority.endpointId == "local_phone" && authority.isLocal
    }

    companion object {
        fun capture(state: PlaybackSessionState, epoch: Long, selectionGeneration: Long?) =
            UI9RecoveryConsumptionContext(
                epoch = epoch,
                endpointId = state.activeEndpoint.id,
                remoteActive = state.isRemoteActive,
                selectionGeneration = selectionGeneration,
                routeGeneration = PlayerDependencies.usbDacManager?.manualStallRouteGeneration,
            )
    }
}
