package org.michimusic.player

/**
 * Política DT-AUD-035: delimita qué orígenes de Play cuentan como gesto humano explícito
 * autorizado para recuperar altavoz tras hot-unplug del DAC USB.
 * Jamás autoriza callbacks automáticos de foco, sistema ni reanudación en segundo plano.
 */
enum class PlayCommandOrigin {
    IN_APP_UI_BUTTON,
    NOTIFICATION_MEDIA_BUTTON,
    WIRED_OR_BT_HEADSET_KEY,
    AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,
    UNKNOWN_EXTERNAL_CONTROLLER,

    /** Queue preparation for a handoff. It is not a human Play gesture. */
    HANDOFF_PREPARATION,
}

object UsbHotplugMediaSessionPlayPolicy {
    fun authorizesSpeakerRecoveryAfterUsbDetach(
        origin: PlayCommandOrigin,
        isLocalPhoneOwner: Boolean,
        hasPendingHandoff: Boolean,
    ): Boolean {
        if (!isLocalPhoneOwner || hasPendingHandoff) return false
        return when (origin) {
            PlayCommandOrigin.IN_APP_UI_BUTTON,
            PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON,
            PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY -> true
            PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,
            PlayCommandOrigin.UNKNOWN_EXTERNAL_CONTROLLER,
            PlayCommandOrigin.HANDOFF_PREPARATION -> false
        }
    }
}
