package org.michimusic.mobile.ui.components

import org.michimusic.mobile.playback.UI9ResultFeedback
import org.michimusic.player.AudioRouteStatus

internal class UI9PhysicalRouteAttempt(val deviceId: Int, val baseline: AudioRouteStatus,
    val epoch: Long?, val admittedAtMs: Long, val finish: (UI9ResultFeedback?) -> Unit)

internal data class UI9PhysicalRouteResult(val message: String, val feedback: UI9ResultFeedback? = null)

internal fun ui9TypedHandoffNotice(receipt: org.michimusic.mobile.playback.UI9HandoffReceipt): String =
    when (receipt.kind) {
        org.michimusic.mobile.playback.UI9HandoffKind.NOT_VERIFIED -> ui9HandoffNotice(receipt.legacySuccess, receipt.message)
        org.michimusic.mobile.playback.UI9HandoffKind.OBSOLETE -> "Traspaso sustituido; resultado anterior retirado"
        else -> receipt.message
    }

/** A successful handoff callback may only mean that the host is attached or
 * a confirmation was opened. Preserve its message without adding success haptics. */
internal fun ui9HandoffNotice(success: Boolean, message: String): String = when {
    message.isNotBlank() && success -> message
    message.isNotBlank() -> "Traspaso no confirmado: $message"
    success -> "Solicitud atendida; reproducción no confirmada"
    else -> "No se pudo verificar el traspaso"
}

/** Observe an actual new routing result; selected/connected is not active.
 * Do not turn a failure after requesting Android routing into a definite rejection. */
internal fun ui9PhysicalRouteResult(attempt: UI9PhysicalRouteAttempt, selectedId: Int?,
    status: AudioRouteStatus, local: Boolean, epoch: Long?): UI9PhysicalRouteResult? {
    if (!local || epoch != attempt.epoch) return UI9PhysicalRouteResult("Destino cambiado; solicitud anterior retirada")
    if (status == attempt.baseline) return null
    return when (status) {
        is AudioRouteStatus.Confirmed -> if (selectedId == attempt.deviceId &&
            status.device.androidDeviceId == attempt.deviceId && status.observedAtMs >= attempt.admittedAtMs) {
            // No-op or historical observations never qualify as a new effect.
            val priorDevice = when (val baseline = attempt.baseline) {
                is AudioRouteStatus.Confirmed -> baseline.device.androidDeviceId
                is AudioRouteStatus.RoutedElsewhere -> baseline.actual.androidDeviceId
                else -> null
            }
            val changed = priorDevice != attempt.deviceId
            UI9PhysicalRouteResult("Salida observada por Android", if (changed) UI9ResultFeedback.CONFIRMED else null)
        } else null
        is AudioRouteStatus.RoutedElsewhere -> if (status.requested.androidDeviceId == attempt.deviceId)
            UI9PhysicalRouteResult("Android informa otra salida; cambio solicitado no confirmado") else null
        is AudioRouteStatus.Failed -> if (status.deviceId == attempt.deviceId)
            UI9PhysicalRouteResult("Android informa un fallo de enrutamiento; salida solicitada no confirmada") else null
        else -> null
    }
}
