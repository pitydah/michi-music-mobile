package org.michimusic.mobile.playback

import org.michimusic.player.PlayerDependencies

/**
 * Exact consumption context of a pending sensitive-recovery terminal.
 *
 * A terminal belongs to the session epoch, queue selection, occurrence and
 * route binding that admitted it. A new selection, a different occurrence of the
 * same track, an A -> B -> A session round trip or a changed route generation
 * must invalidate the report instead of attributing the old terminal to newer
 * intent. The snapshot is captured before the terminal is awaited and
 * revalidated after it resolves.
 *
 * Output authority is validated at consumption time rather than snapshotted: the
 * handoff itself publishes "local phone" asynchronously, so an admission-time
 * sample can still describe the previous remote owner. The report is only valid
 * while this phone is the sole local output.
 */
internal data class UI9RecoveryConsumptionContext(
    val epoch: Long,
    val endpointId: String,
    val remoteActive: Boolean,
    val queueIds: List<String>,
    val occurrenceIds: List<String>,
    val queueIndex: Int,
    val routeGeneration: Long?,
) {
    fun stillDescribes(state: PlaybackSessionState, epoch: Long): Boolean {
        val authority = PlayerDependencies.outputAuthority.value
        return this.epoch == epoch &&
            endpointId == state.activeEndpoint.id &&
            remoteActive == state.isRemoteActive &&
            queueIds == state.queue.map { it.id } &&
            occurrenceIds == state.queueItemIds &&
            queueIndex == state.queueIndex &&
            routeGeneration == PlayerDependencies.usbDacManager?.manualStallRouteGeneration &&
            authority.endpointId == "local_phone" && authority.isLocal
    }

    companion object {
        fun capture(state: PlaybackSessionState, epoch: Long): UI9RecoveryConsumptionContext =
            UI9RecoveryConsumptionContext(
                epoch = epoch,
                endpointId = state.activeEndpoint.id,
                remoteActive = state.isRemoteActive,
                queueIds = state.queue.map { it.id },
                occurrenceIds = state.queueItemIds,
                queueIndex = state.queueIndex,
                routeGeneration = PlayerDependencies.usbDacManager?.manualStallRouteGeneration,
            )
    }
}
