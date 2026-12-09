package org.michimusic.player.wave2

/**
 * R27.5-WIRED-D / BLOQUE-15 (DT-AUD-008/009/037, P0-05):
 * Version saneada de clasificacion usbdevfs:
 * - Distingue cancelacion esperada durante teardown ordenado (-ENOENT/-ECONNRESET con
 *   isTeardownInProgress=true) de errores fatales de bus en streaming activo.
 * - Revisa urb.error_count e iso_frame_desc[i].status aunque urb.status == 0.
 * - Mantiene provesPhysicalDacPlayout = false siempre.
 */
enum class UsbIsoReapAction {
    CONTINUE_CLEAN,
    CONTINUE_TEARDOWN_CANCEL_EXPECTED,
    CONTINUE_TRANSIENT_ISO_DROP_LOGGED,
    FATAL_DETACH_CLOSE_AND_SAFE_PAUSE,
    FATAL_XRUN_STORM_CLOSE_AND_SAFE_PAUSE,
}

enum class UsbHostDispatchState {
    IDLE,
    HOST_URB_REAPED_CLEAN,
    HOST_URB_PARTIAL_ISO_ERRORS,
    HOST_TEARDOWN_DRAINING,
    HOST_DISPATCH_STOPPED_FATAL,
}

data class UsbIsoUrbReapReport(
    val urbStatus: Int,
    val packetCount: Int,
    val errorCount: Int,
    val firstFailedPacketStatus: Int,
    val reapedBytes: Int,
    val nowElapsedMs: Long,
    val isTeardownInProgress: Boolean = false,
)

data class UsbHostDispatchEvidence(
    val state: UsbHostDispatchState,
    val action: UsbIsoReapAction,
    val consecutiveErrorUrbs: Int,
    val totalIsoPacketErrors: Long,
    val totalCleanReapedBytes: Long,
    val mustPauseWithoutAutoplay: Boolean,
    val provesPhysicalDacPlayout: Boolean = false,
    val detail: String,
)

class Wave2UsbIsoErrorAndHealthPolicy(
    private val maxConsecutiveErrorUrbs: Int = 4,
    private val maxErrorsInWindow: Int = 16,
    private val windowDurationMs: Long = 2_000L,
) {
    companion object {
        const val ERRNO_ENOENT = -2
        const val ERRNO_EXDEV = -18
        const val ERRNO_ENODEV = -19
        const val ERRNO_EPIPE = -32
        const val ERRNO_ETIME = -62
        const val ERRNO_EPROTO = -71
        const val ERRNO_EILSEQ = -84
        const val ERRNO_ECONNRESET = -104
        const val ERRNO_ESHUTDOWN = -108

        fun isExpectedTeardownErrno(errno: Int): Boolean =
            errno == ERRNO_ENOENT || errno == ERRNO_ECONNRESET

        fun isFatalBusErrno(errno: Int): Boolean =
            errno == ERRNO_ENODEV || errno == ERRNO_ESHUTDOWN ||
                errno == ERRNO_ENOENT || errno == ERRNO_EPIPE || errno == ERRNO_ECONNRESET
    }

    private var consecutiveErrorUrbs: Int = 0
    private var totalIsoPacketErrors: Long = 0L
    private var totalCleanReapedBytes: Long = 0L
    private var lastElapsedMs: Long = -1L
    private var windowStartElapsedMs: Long = -1L
    private var errorsInCurrentWindow: Int = 0
    private var poisonedFatal: Boolean = false

    @Synchronized
    fun reset() {
        consecutiveErrorUrbs = 0
        totalIsoPacketErrors = 0L
        totalCleanReapedBytes = 0L
        lastElapsedMs = -1L
        windowStartElapsedMs = -1L
        errorsInCurrentWindow = 0
        poisonedFatal = false
    }

    @Synchronized
    fun onUrbReaped(report: UsbIsoUrbReapReport): UsbHostDispatchEvidence {
        if (poisonedFatal) {
            return UsbHostDispatchEvidence(
                state = UsbHostDispatchState.HOST_DISPATCH_STOPPED_FATAL,
                action = UsbIsoReapAction.FATAL_DETACH_CLOSE_AND_SAFE_PAUSE,
                consecutiveErrorUrbs = consecutiveErrorUrbs,
                totalIsoPacketErrors = totalIsoPacketErrors,
                totalCleanReapedBytes = totalCleanReapedBytes,
                mustPauseWithoutAutoplay = true,
                provesPhysicalDacPlayout = false,
                detail = "Sesion USBFS ya cerrada por fallo terminal previo.",
            )
        }
        if (report.nowElapsedMs < 0L || (lastElapsedMs >= 0L && report.nowElapsedMs < lastElapsedMs)) {
            poisonedFatal = true
            return UsbHostDispatchEvidence(
                state = UsbHostDispatchState.HOST_DISPATCH_STOPPED_FATAL,
                action = UsbIsoReapAction.FATAL_DETACH_CLOSE_AND_SAFE_PAUSE,
                consecutiveErrorUrbs = consecutiveErrorUrbs,
                totalIsoPacketErrors = totalIsoPacketErrors,
                totalCleanReapedBytes = totalCleanReapedBytes,
                mustPauseWithoutAutoplay = true,
                provesPhysicalDacPlayout = false,
                detail = "Reloj monotónico USBFS regresivo o invalido; cerrar sin autoplay.",
            )
        }
        if (report.nowElapsedMs >= 0L) {
            lastElapsedMs = report.nowElapsedMs
        }
        if (report.isTeardownInProgress &&
            (isExpectedTeardownErrno(report.urbStatus) || isExpectedTeardownErrno(report.firstFailedPacketStatus)) &&
            report.urbStatus != ERRNO_ENODEV && report.urbStatus != ERRNO_ESHUTDOWN &&
            report.firstFailedPacketStatus != ERRNO_ENODEV && report.firstFailedPacketStatus != ERRNO_ESHUTDOWN &&
            (report.urbStatus == 0 || isExpectedTeardownErrno(report.urbStatus)) &&
            (report.firstFailedPacketStatus == 0 || isExpectedTeardownErrno(report.firstFailedPacketStatus))
        ) {
            return UsbHostDispatchEvidence(
                state = UsbHostDispatchState.HOST_TEARDOWN_DRAINING,
                action = UsbIsoReapAction.CONTINUE_TEARDOWN_CANCEL_EXPECTED,
                consecutiveErrorUrbs = consecutiveErrorUrbs,
                totalIsoPacketErrors = totalIsoPacketErrors,
                totalCleanReapedBytes = totalCleanReapedBytes,
                mustPauseWithoutAutoplay = false,
                provesPhysicalDacPlayout = false,
                detail = "Cancelacion esperada durante teardown USBFS (urb=${report.urbStatus}).",
            )
        }
        if (isFatalBusErrno(report.urbStatus) || isFatalBusErrno(report.firstFailedPacketStatus)) {
            poisonedFatal = true
            consecutiveErrorUrbs++
            totalIsoPacketErrors += report.errorCount.coerceAtLeast(1).toLong()
            return UsbHostDispatchEvidence(
                state = UsbHostDispatchState.HOST_DISPATCH_STOPPED_FATAL,
                action = UsbIsoReapAction.FATAL_DETACH_CLOSE_AND_SAFE_PAUSE,
                consecutiveErrorUrbs = consecutiveErrorUrbs,
                totalIsoPacketErrors = totalIsoPacketErrors,
                totalCleanReapedBytes = totalCleanReapedBytes,
                mustPauseWithoutAutoplay = true,
                provesPhysicalDacPlayout = false,
                detail = "Error fatal usbdevfs (urb=${report.urbStatus}, pkt=${report.firstFailedPacketStatus}): cierre fail-closed y pausa segura.",
            )
        }
        val hasIsoError = report.urbStatus != 0 || report.errorCount > 0 || report.firstFailedPacketStatus != 0
        if (!hasIsoError) {
            consecutiveErrorUrbs = 0
            if (report.reapedBytes > 0) totalCleanReapedBytes += report.reapedBytes.toLong()
            return UsbHostDispatchEvidence(
                state = UsbHostDispatchState.HOST_URB_REAPED_CLEAN,
                action = UsbIsoReapAction.CONTINUE_CLEAN,
                consecutiveErrorUrbs = 0,
                totalIsoPacketErrors = totalIsoPacketErrors,
                totalCleanReapedBytes = totalCleanReapedBytes,
                mustPauseWithoutAutoplay = false,
                provesPhysicalDacPlayout = false,
                detail = "URB completada en host sin errores isocronos (no certifica silicio DAC).",
            )
        }
        val errs = report.errorCount.coerceAtLeast(1)
        consecutiveErrorUrbs++
        totalIsoPacketErrors += errs.toLong()
        if (windowStartElapsedMs < 0L || (report.nowElapsedMs - windowStartElapsedMs) > windowDurationMs) {
            windowStartElapsedMs = report.nowElapsedMs.coerceAtLeast(0L)
            errorsInCurrentWindow = errs
        } else {
            errorsInCurrentWindow += errs
        }
        if (consecutiveErrorUrbs >= maxConsecutiveErrorUrbs || errorsInCurrentWindow >= maxErrorsInWindow) {
            poisonedFatal = true
            return UsbHostDispatchEvidence(
                state = UsbHostDispatchState.HOST_DISPATCH_STOPPED_FATAL,
                action = UsbIsoReapAction.FATAL_XRUN_STORM_CLOSE_AND_SAFE_PAUSE,
                consecutiveErrorUrbs = consecutiveErrorUrbs,
                totalIsoPacketErrors = totalIsoPacketErrors,
                totalCleanReapedBytes = totalCleanReapedBytes,
                mustPauseWithoutAutoplay = true,
                provesPhysicalDacPlayout = false,
                detail = "Tormenta de errores isocronos ($consecutiveErrorUrbs URBs seguidas / $errorsInCurrentWindow errores en ventana): cierre y pausa segura.",
            )
        }
        return UsbHostDispatchEvidence(
            state = UsbHostDispatchState.HOST_URB_PARTIAL_ISO_ERRORS,
            action = UsbIsoReapAction.CONTINUE_TRANSIENT_ISO_DROP_LOGGED,
            consecutiveErrorUrbs = consecutiveErrorUrbs,
            totalIsoPacketErrors = totalIsoPacketErrors,
            totalCleanReapedBytes = totalCleanReapedBytes,
            mustPauseWithoutAutoplay = false,
            provesPhysicalDacPlayout = false,
            detail = "Error isocrono transitorio registrado (pkt=${report.firstFailedPacketStatus}); sin evidencia fisica DAC.",
        )
    }
}
