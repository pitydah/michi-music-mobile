package org.michimusic.mobile.playback

/** Origin metadata only: presentation ownership is never transport authority. */
enum class UI9TransportOrigin { OTHER, MINI_PLAYER }

/** Outcome of an already admitted local command; CONFIRMED is never stored as a persistent alert. */
enum class UI9CommandObservation { UNKNOWN, REJECTED }

/** Correlated local command result published by the owner that serialised the command. */
data class UI9LocalTransportOutcome(
    val epoch: Long,
    val endpointId: String,
    val operation: UI9TransportAction,
    val sequence: Long,
    val queueIntent: String?,
    val occurrence: String?,
    val result: UI9CommandObservation,
    val eventKey: String,
    val origin: UI9TransportOrigin = UI9TransportOrigin.OTHER,
    /** Accredited content identity of the occurrence this outcome belongs to. */
    val trackKey: String = "",
) {
    override fun toString(): String = "UI9LocalTransportOutcome(redacted)"
}

/** Event key shared by the owner state and the transient MPX notice for one remote result. */
internal fun ui9RemoteVisualEventKey(record: RemoteCommandRecord): String =
    "remote:${record.epoch}:${record.endpointId}:${record.commandId}:${record.status.name}"

internal fun ui9LocalOutcomeCurrent(
    outcome: UI9LocalTransportOutcome,
    epoch: Long,
    endpointId: String,
    trackKey: String,
    occurrence: String?,
    queueIntent: String?,
    validateQueueIntent: Boolean = true,
): Boolean =
    outcome.epoch == epoch && outcome.endpointId == endpointId &&
        outcome.trackKey == trackKey && outcome.occurrence == occurrence &&
        (!validateQueueIntent || outcome.queueIntent == queueIntent)

enum class UI9OperationalGlyph { NONE, CLOCK, ALERT, DISCONNECTED }

enum class UI9OperationalKind {
    NONE,
    DISCONNECTED,
    AUTHORITY_UNAVAILABLE,
    HANDOFF_PREPARING,
    SELECTION_PREPARING,
    COMMAND_PENDING,
    BUFFERING,
    COMMAND_UNKNOWN,
    COMMAND_REJECTED,
}

data class UI9OperationalState(
    val kind: UI9OperationalKind = UI9OperationalKind.NONE,
    val glyph: UI9OperationalGlyph = UI9OperationalGlyph.NONE,
    val action: UI9TransportAction? = null,
    val eventKey: String? = null,
) {
    val hasGlyph: Boolean get() = glyph != UI9OperationalGlyph.NONE
}

internal enum class UI9VisualNoticeKind {
    UNVERIFIED_NEXT,
    REJECTED_NEXT,
    UNVERIFIED_TOGGLE,
    REJECTED_TOGGLE,
    UNVERIFIED_REMOTE,
    REJECTED_REMOTE,
    DISCONNECTED,
    AUTHORITY_UNAVAILABLE,
}

internal data class UI9VisualNoticeEvent(
    val eventKey: String,
    val sessionOwner: Long,
    val epoch: Long,
    val endpointId: String,
    val kind: UI9VisualNoticeKind,
    val action: UI9TransportAction?,
    val sequence: Long,
) {
    override fun toString(): String = "UI9VisualNoticeEvent(redacted)"
}

internal fun ui9VisualNoticeKind(origin: UI9TransportOrigin, action: UI9TransportAction,
    result: UI9CommandObservation): UI9VisualNoticeKind {
    val next = action == UI9TransportAction.NEXT
    return when (result) {
        UI9CommandObservation.UNKNOWN -> when {
            origin != UI9TransportOrigin.MINI_PLAYER -> UI9VisualNoticeKind.UNVERIFIED_REMOTE
            next -> UI9VisualNoticeKind.UNVERIFIED_NEXT
            else -> UI9VisualNoticeKind.UNVERIFIED_TOGGLE
        }
        UI9CommandObservation.REJECTED -> when {
            origin != UI9TransportOrigin.MINI_PLAYER -> UI9VisualNoticeKind.REJECTED_REMOTE
            next -> UI9VisualNoticeKind.REJECTED_NEXT
            else -> UI9VisualNoticeKind.REJECTED_TOGGLE
        }
    }
}

internal fun ui9ResolveOperationalState(
    hasTrack: Boolean,
    activeEndpoint: PlaybackEndpoint,
    isRemoteActive: Boolean,
    handoffPending: Boolean,
    selectionPending: Boolean,
    commandPending: Boolean,
    buffering: Boolean,
    localError: Boolean,
    transportAuthorityReady: Boolean,
    localOutcome: UI9LocalTransportOutcome?,
    lastRemoteCommand: RemoteCommandRecord?,
    currentEpoch: Long? = null,
    localTrackKey: String? = null,
    currentOccurrence: String? = null,
    currentQueueIntent: String? = null,
    validateQueueIntent: Boolean = false,
    targetAccredited: Boolean = true,
): UI9OperationalState {
    if (!hasTrack) return UI9OperationalState()
    val disconnected = activeEndpoint.id != PlaybackEndpoint.LocalPhone.id && !activeEndpoint.isConnected &&
        (isRemoteActive || !activeEndpoint.isLocal)
    // Evidence of real loss/revocation is required before priority 2 claims disconnection.
    if (disconnected) {
        return UI9OperationalState(UI9OperationalKind.DISCONNECTED, UI9OperationalGlyph.DISCONNECTED)
    }
    if (handoffPending) {
        return UI9OperationalState(UI9OperationalKind.HANDOFF_PREPARING, UI9OperationalGlyph.CLOCK)
    }
    if (selectionPending) {
        return UI9OperationalState(UI9OperationalKind.SELECTION_PREPARING, UI9OperationalGlyph.CLOCK)
    }
    if (commandPending) {
        return UI9OperationalState(UI9OperationalKind.COMMAND_PENDING, UI9OperationalGlyph.CLOCK)
    }
    if (buffering) {
        return UI9OperationalState(UI9OperationalKind.BUFFERING, UI9OperationalGlyph.CLOCK)
    }
    val outcome = localOutcome?.takeIf {
        it.endpointId == activeEndpoint.id &&
            (currentEpoch == null || it.epoch == currentEpoch) &&
            (localTrackKey == null ||
                (it.trackKey == localTrackKey && it.occurrence == currentOccurrence)) &&
            (!validateQueueIntent || it.queueIntent == currentQueueIntent)
    }
    if (outcome != null) {
        return when (outcome.result) {
            UI9CommandObservation.UNKNOWN -> UI9OperationalState(UI9OperationalKind.COMMAND_UNKNOWN,
                UI9OperationalGlyph.ALERT, outcome.operation, outcome.eventKey)
            UI9CommandObservation.REJECTED -> UI9OperationalState(UI9OperationalKind.COMMAND_REJECTED,
                UI9OperationalGlyph.ALERT, outcome.operation, outcome.eventKey)
        }
    }
    val remoteRecord = lastRemoteCommand?.takeIf {
        it.endpointId == activeEndpoint.id && it.action.startsWith("ui9_transport_") &&
            (currentEpoch == null || it.epoch == currentEpoch)
    }
    if (remoteRecord != null && remoteRecord.status != RemoteCommandStatus.PENDING) {
        when (remoteRecord.status) {
            RemoteCommandStatus.REJECTED,
            RemoteCommandStatus.FAILED,
            RemoteCommandStatus.UNSUPPORTED,
            RemoteCommandStatus.DISCONNECTED -> return UI9OperationalState(UI9OperationalKind.COMMAND_REJECTED,
                UI9OperationalGlyph.ALERT, eventKey = ui9RemoteVisualEventKey(remoteRecord))
            RemoteCommandStatus.ACCEPTED,
            RemoteCommandStatus.UNKNOWN_OUTCOME,
            RemoteCommandStatus.TIMED_OUT,
            RemoteCommandStatus.CONFLICT -> return UI9OperationalState(UI9OperationalKind.COMMAND_UNKNOWN,
                UI9OperationalGlyph.ALERT, eventKey = ui9RemoteVisualEventKey(remoteRecord))
            else -> Unit
        }
    }
    if (localError) {
        return UI9OperationalState(UI9OperationalKind.COMMAND_REJECTED, UI9OperationalGlyph.ALERT)
    }
    if (!transportAuthorityReady || !targetAccredited) {
        return UI9OperationalState(UI9OperationalKind.AUTHORITY_UNAVAILABLE, UI9OperationalGlyph.ALERT)
    }
    return UI9OperationalState()
}
