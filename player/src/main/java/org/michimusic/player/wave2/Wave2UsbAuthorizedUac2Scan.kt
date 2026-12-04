package org.michimusic.player.wave2

import android.content.Context
import android.hardware.usb.UsbManager

/**
 * Explicit, permission-preserving UAC1/UAC2 descriptor analysis for Signal Truth.
 * Unlike the passive Wave2UsbHostSurvey, this opens a short-lived device handle,
 * reads raw descriptors, and closes it. Class-specific GET_CUR is unavailable without an explicit AC lease. It never calls requestPermission(),
 * claimInterface(), setInterface(), SET_CUR, or any audio transport command.
 */
class Wave2UsbAuthorizedUac2Scan(private val context: Context) {
    data class Observation(
        val vendorId: Int,
        val productId: Int,
        val hasPermission: Boolean,
        val declaredUac2: Boolean,
        val pcmAlternates: Int,
        val resolvedClockSources: Int,
        val note: String,
        val declaredUac1: Boolean = false,
        val uac1PcmAlternates: Int = 0,
        val uac1MasterVolumeAlternates: Int = 0,
        val uac1MasterMuteAlternates: Int = 0,
        val masterVolumeReadback: Wave2AndroidUsbExclusiveHostPort.MasterVolumeReadback? = null,
        val exclusiveProfiles: List<Wave2UsbExclusiveProfilePolicy.AdvertisedProfile> = emptyList(),
    )

    fun inspect(includeMasterVolume: Boolean = false, stillRequested: () -> Boolean = { true }): List<Observation> {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return try {
            val before = manager.deviceList
            val selected = before.values.take(16)
            val observations = selected.map { device ->
                if (!stillRequested()) return emptyList()
                val permitted = runCatching { manager.hasPermission(device) }.getOrDefault(false)
                // Never open unauthorized devices; absence of permission is not an error to bypass.
                val host = Wave2AndroidUsbExclusiveHostPort(manager, device)
                val result = if (permitted && stillRequested()) host.inspectTopologiesWithExistingPermission() else null
                if (!stillRequested()) return emptyList()
                val uac2 = result?.uac2
                val uac1 = result?.uac1
                val note = when {
                    !permitted -> "Sin permiso USB; no se abre el dispositivo"
                    result == null -> "Descriptores USB no disponibles o transporte reservado"
                    uac1?.valid == true && uac1.alternates.isNotEmpty() ->
                        "UAC1 PCM anunciado; frecuencia y transporte sin negociar"
                    uac2?.valid == true && uac2.declaredUac2 ->
                        if (uac2.alternates.isEmpty()) "Sin alternates UAC2 PCM OUT compatibles"
                        else "UAC2 anunciado; reloj/PCM sin negociar"
                    uac1?.valid == true -> "UAC1 anunciado; sin alternates PCM OUT en el subconjunto compatible"
                    else -> "Topología no validada: ${uac2?.error ?: uac1?.error ?: "desconocido"}"
                }
                Observation(device.vendorId, device.productId, permitted,
                    declaredUac2 = uac2?.declaredUac2 == true && uac2.valid,
                    pcmAlternates = uac2?.alternates?.size ?: 0,
                    resolvedClockSources = uac2?.clocks?.size ?: 0,
                    note = if (includeMasterVolume && permitted) "$note; volumen UAC no observable sin reclamar AudioControl" else note, declaredUac1 = uac1?.valid == true,
                    uac1PcmAlternates = uac1?.alternates?.size ?: 0,
                    uac1MasterVolumeAlternates = uac1?.alternates?.count { it.masterVolume?.stereoChannels == false } ?: 0,
                    uac1MasterMuteAlternates = uac1?.alternates?.count { it.masterVolume?.writableMute == true } ?: 0,
                    masterVolumeReadback = if (includeMasterVolume && result != null && stillRequested())
                        host.inspectMasterVolumeWithExistingPermission(stillRequested) else null,
                    exclusiveProfiles = if (result != null && stillRequested())
                        Wave2UsbExclusiveProfilePolicy.advertised(result.uac2, result.uac1) else emptyList())
            }
            val after = manager.deviceList
            if (!stillRequested() || before.keys != after.keys || selected.indices.any { i ->
                    val device = selected[i]
                    val current = after[device.deviceName]
                    current == null || current.deviceId != device.deviceId ||
                        current.vendorId != device.vendorId || current.productId != device.productId ||
                        current.interfaceCount != device.interfaceCount ||
                        manager.hasPermission(current) != observations[i].hasPermission
                }) emptyList() else observations
        } catch (_: Exception) { emptyList() }
    }
}
