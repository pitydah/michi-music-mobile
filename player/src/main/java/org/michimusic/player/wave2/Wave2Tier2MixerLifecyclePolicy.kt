package org.michimusic.player.wave2

/**
 * R27.5-D (DT-AUD-032, DT-AUD-005/019):
 * Ciclo de vida defensivo para Android 14+ MIXER_BEHAVIOR_BIT_PERFECT.

 * Reglas:
 * - Nunca certifica bit-perfect físico del silicio DAC (solo preferencia HAL API 34+).
 * - Ante STATE_UNINITIALIZED o fallo inicial init/write con !isUsbDetaching:
 *   1) exige clearPreferredMixerAttributes(),
 *   2) excluye (deviceId, sampleRateHz, encoding) SOLO en Tier 2 (jamás en MIXER_BEHAVIOR_DEFAULT),
 *   3) termina en SAFE_PAUSED sin autoplay.
 * - Ante OnPreferredMixerAttributesChangedListener con perfil nulo/no-bit-perfect:
 *   revoca inmediatamente la etiqueta Tier 2 sin reiniciar reproducción.
 */
enum class Tier2LifecycleEvent {
    AUDIOTRACK_STATE_UNINITIALIZED,
    AUDIOTRACK_INIT_OR_WRITE_FAILURE,
    PREFERRED_MIXER_LISTENER_REVOKED,
    USB_DEVICE_DETACHED,
    PROCESSING_MODE_LEFT_TRANSPARENT,
    API36_MULTIROUTE_ACTIVATED,
}

enum class Tier2PostAction {
    SAFE_PAUSED_CLEAR_HAL_AND_EXCLUDE_RATE,
    REVOKE_EVIDENCE_ONLY_NO_AUTO_RESTART,
    CLEAR_HAL_AND_CLEAR_DEVICE_EXCLUSIONS,
    CLEAR_HAL_KEEP_DEVICE_EXCLUSIONS,
}

data class Tier2LifecycleDecision(
    val action: Tier2PostAction,
    val mustClearPreferredMixerAttributes: Boolean,
    val mustPauseWithoutAutoplay: Boolean,
    val excludeRateInTier2Only: Boolean,
    val clearAllExclusionsForDevice: Boolean,
    val downgradeTruthToHalUnknown: Boolean,
    val reason: String,
)

data class Tier2AudioSafetyAdvisory(
    val requiresFullScaleVolumeWarning: Boolean,
    val message: String,
)

object Wave2Tier2MixerLifecyclePolicy {

    fun evaluateAudioSafety(hasControllableHardwareVolume: Boolean): Tier2AudioSafetyAdvisory =
        if (!hasControllableHardwareVolume) {
            Tier2AudioSafetyAdvisory(
                requiresFullScaleVolumeWarning = true,
                message = "Aviso auditivo: sin volumen software ni control hardware UAC detectado, la salida USB bit-perfect puede quedar fijada a volumen máximo (0 dBFS).",
            )
        } else {
            Tier2AudioSafetyAdvisory(
                requiresFullScaleVolumeWarning = false,
                message = "Control de volumen hardware UAC disponible; el volumen software de Android permanece omitido.",
            )
        }

    fun onLifecycleEvent(
        event: Tier2LifecycleEvent,
        tier2WasConfirmedActive: Boolean,
        isUsbDetaching: Boolean,
    ): Tier2LifecycleDecision = when (event) {
        Tier2LifecycleEvent.AUDIOTRACK_STATE_UNINITIALIZED,
        Tier2LifecycleEvent.AUDIOTRACK_INIT_OR_WRITE_FAILURE -> {
            val shouldExclude = tier2WasConfirmedActive && !isUsbDetaching
            Tier2LifecycleDecision(
                action = if (shouldExclude) Tier2PostAction.SAFE_PAUSED_CLEAR_HAL_AND_EXCLUDE_RATE
                else Tier2PostAction.CLEAR_HAL_AND_CLEAR_DEVICE_EXCLUSIONS,
                mustClearPreferredMixerAttributes = true,
                mustPauseWithoutAutoplay = true,
                excludeRateInTier2Only = shouldExclude,
                clearAllExclusionsForDevice = isUsbDetaching,
                downgradeTruthToHalUnknown = true,
                reason = if (shouldExclude) {
                    "Fallo de AudioTrack bajo Tier 2 sin desconexión USB: limpiar HAL, excluir tasa solo en Tier 2 y pausar de forma segura."
                } else {
                    "Fallo concurrente con desconexión USB: limpiar HAL y pausar sin autoplay."
                },
            )
        }
        Tier2LifecycleEvent.PREFERRED_MIXER_LISTENER_REVOKED -> Tier2LifecycleDecision(
            action = Tier2PostAction.REVOKE_EVIDENCE_ONLY_NO_AUTO_RESTART,
            mustClearPreferredMixerAttributes = false,
            mustPauseWithoutAutoplay = false,
            excludeRateInTier2Only = false,
            clearAllExclusionsForDevice = false,
            downgradeTruthToHalUnknown = true,
            reason = "Android revocó o cambió el atributo de mezclador preferido; degradar evidencia a HAL_UNKNOWN sin reiniciar reproducción.",
        )
        Tier2LifecycleEvent.USB_DEVICE_DETACHED -> Tier2LifecycleDecision(
            action = Tier2PostAction.CLEAR_HAL_AND_CLEAR_DEVICE_EXCLUSIONS,
            mustClearPreferredMixerAttributes = true,
            mustPauseWithoutAutoplay = true,
            excludeRateInTier2Only = false,
            clearAllExclusionsForDevice = true,
            downgradeTruthToHalUnknown = true,
            reason = "DAC USB desconectado: limpiar HAL, purgar exclusiones del dispositivo y mantener pausa segura.",
        )
        Tier2LifecycleEvent.PROCESSING_MODE_LEFT_TRANSPARENT,
        Tier2LifecycleEvent.API36_MULTIROUTE_ACTIVATED -> Tier2LifecycleDecision(
            action = Tier2PostAction.CLEAR_HAL_KEEP_DEVICE_EXCLUSIONS,
            mustClearPreferredMixerAttributes = true,
            mustPauseWithoutAutoplay = false,
            excludeRateInTier2Only = false,
            clearAllExclusionsForDevice = false,
            downgradeTruthToHalUnknown = true,
            reason = "Ruta no elegible para Tier 2 (DSP activo o multiruta API 36+): limpiar preferencia HAL conservando exclusiones de sesión.",
        )
    }
}
