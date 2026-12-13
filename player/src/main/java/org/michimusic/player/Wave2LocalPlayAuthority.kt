package org.michimusic.player

/**
 * Pure preflight for a local queue mutation. It never consumes a one-shot Play
 * lease and never performs recovery: those belong to the final Play admission.
 */
internal fun localQueueMutationAdmitted(
    origin: PlayCommandOrigin,
    ownerIsLocal: Boolean,
    ownerEndpointId: String,
    intentLocalAllowed: Boolean,
    intentPending: Boolean,
    sensitiveRoute: Boolean,
): Boolean {
    // Handoff preparation is queue installation, not Play. It is authorized only
    // inside an explicit, still-pending transfer intent; the acoustic Play remains
    // gated by admitLocalPlay after the local endpoint is confirmed.
    if (origin == PlayCommandOrigin.HANDOFF_PREPARATION) return intentPending
    if (!ownerIsLocal || ownerEndpointId != "local_phone" || !intentLocalAllowed || intentPending) return false
    if (!sensitiveRoute) return true
    return UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
        origin = origin,
        isLocalPhoneOwner = true,
        hasPendingHandoff = false,
    )
}

/**
 * A one-shot human Play lease may be consumed only by an explicit human action.
 * Automatic callbacks and unknown controllers must use the sensitive-Play
 * transaction instead of borrowing a gesture that never happened.
 */
internal fun originMayConsumeSensitivePlayLease(origin: PlayCommandOrigin): Boolean = when (origin) {
    PlayCommandOrigin.IN_APP_UI_BUTTON,
    PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON,
    PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY -> true
    PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,
    PlayCommandOrigin.UNKNOWN_EXTERNAL_CONTROLLER,
    PlayCommandOrigin.HANDOFF_PREPARATION -> false
}
