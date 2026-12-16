package org.michimusic.mobile.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.michimusic.mobile.playback.UI9VisualNoticeEvent

/**
 * Single-use exterior MPX notice delivery. An attempted event is consumed for
 * its activation even when the channel is occupied; no queue, no replay across
 * recomposition/return, and old dismissals cannot clear a newer event.
 *
 * The notice is valid only while its eventKey still matches the active
 * operational result key projected by the owner. Confirmation, substitution,
 * owner/epoch change or a higher-priority surface retires it immediately.
 */
internal class MpxTransientNoticeController {
    var current by mutableStateOf<UI9VisualNoticeEvent?>(null)
        private set
    private var lastDeliveredKey: String? = null

    fun offer(
        event: UI9VisualNoticeEvent,
        eligible: Boolean,
        channelAvailable: Boolean,
        activeKey: String? = event.eventKey,
        sessionOwner: Long = event.sessionOwner,
        endpointId: String = event.endpointId,
    ): Boolean {
        if (!eligible) return false
        if (event.eventKey != activeKey || event.eventKey.isBlank()) return false
        if (event.sessionOwner != sessionOwner || event.epoch != sessionOwner || event.endpointId != endpointId) return false
        if (lastDeliveredKey == event.eventKey) return false
        // An eligible event attempted for this activation is consumed even if the
        // channel is busy or the host must suppress it; it is never queued/retried.
        lastDeliveredKey = event.eventKey
        if (!channelAvailable) {
            // A new eligible result supersedes an older transient even when this
            // attempt cannot be shown; the persisted glyph/state remains.
            if (current?.eventKey != event.eventKey) current = null
            return false
        }
        current = event
        return true
    }

    fun dismiss(expectedKey: String? = null) {
        val active = current ?: return
        if (expectedKey == null || active.eventKey == expectedKey) current = null
    }

    /** Retires a notice whose event key no longer belongs to the active result/owner. */
    fun reconcile(activeKey: String?) {
        val active = current ?: return
        if (activeKey == null || active.eventKey != activeKey) current = null
    }

    /** Lifecycle/navigation/focus retirement hides the transient, not its consumed key. */
    fun clearActivation() {
        current = null
    }
}
