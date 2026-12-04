package org.michimusic.player.wave2

import android.content.Context

/** This host runner exercises lab orchestration only. Ordinary discovery uses
 * Android USB Host and JNI and is deferred to the integrated Android test. */
internal object Wave2UsbProductionAdmission {
    fun distributionApproved() = Wave2UsbProductionReleaseGate.approved()
    fun ordinaryAdmissionEnabled() = org.michimusic.player.Wave2ExclusiveLabAccess.ordinaryUsbEnabled()
    var permitted = false
    var requestHook: (() -> Unit)? = null
    suspend fun requestHostPermission(context: Context, stillRequested: () -> Boolean): Boolean {
        if (!ordinaryAdmissionEnabled() || !stillRequested()) return false
        requestHook?.invoke()
        permitted = ordinaryAdmissionEnabled() && stillRequested()
        return permitted
    }
    fun inspect(context: Context, consent: Wave2Tier2OwnerRuntime.Context,
        source: Wave2UsbPcmInputContract, stillRequested: () -> Boolean): Wave2UsbRegisterAdmission? =
        if (ordinaryAdmissionEnabled() && permitted && stillRequested()) Wave2UsbRegisterAdmission(
            consent,source,"usb:exact","a".repeat(64),source.encoding.storageBytes,1000,1,2,3,
            Wave2UsbExclusiveProfilePolicy.Cadence.EXPLICIT,::ordinaryAdmissionEnabled) else null
}
