package org.michimusic.player.wave2

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import android.hardware.usb.UsbManager

/** Ordinary register-controlled candidate; an explicit local debug build enables
 * inspection and permission, not a claim. Distribution remains independently NO-GO. */
internal object Wave2UsbProductionAdmission {
    fun distributionApproved(): Boolean = Wave2UsbProductionReleaseGate.approved()
    fun ordinaryAdmissionEnabled(): Boolean = org.michimusic.player.Wave2ExclusiveLabAccess.ordinaryUsbEnabled()

    /** Separate explicit gesture. Android's permission is not a USB lease or Play authority.
     * The broadcast is a wakeup only; never trust its extras as permission evidence. */
    suspend fun requestHostPermission(context: Context, stillRequested: () -> Boolean): Boolean {
        if (!ordinaryAdmissionEnabled() || !stillRequested()) return false
        val app = context.applicationContext
        val manager = app.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        val target = manager.deviceList.values.singleOrNull() ?: return false
        if ((0 until target.interfaceCount).none { i ->
                val iface = target.getInterface(i)
                iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO && iface.interfaceSubclass == 2
            }) return false
        fun sameTarget(): Boolean {
            val live = manager.deviceList.values.singleOrNull() ?: return false
            return live.deviceName == target.deviceName && live.deviceId == target.deviceId &&
                live.vendorId == target.vendorId && live.productId == target.productId
        }
        fun live() = ordinaryAdmissionEnabled() && stillRequested() && sameTarget()
        if (!live()) return false
        if (manager.hasPermission(target)) return live()
        val action = app.packageName + ".USB_PERMISSION." + java.util.UUID.randomUUID()
        val result = CompletableDeferred<Unit>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == action) result.complete(Unit)
            }
        }
        val request = PendingIntent.getBroadcast(app, 0, Intent(action).setPackage(app.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        var registered = false
        try {
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") app.registerReceiver(receiver, IntentFilter(action))
            registered = true
            if (!live()) return false
            manager.requestPermission(target, request)
            return withTimeoutOrNull(60_000L) {
                while (live() && !result.isCompleted && !manager.hasPermission(target)) delay(100L)
                live() && manager.hasPermission(target)
            } == true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: RuntimeException) {
            return false
        } finally {
            request.cancel()
            if (registered) runCatching { app.unregisterReceiver(receiver) }
        }
    }

    /** Explicitly requested descriptor discovery. First production subset: exactly one
     * attached USB device, already granted permission, unambiguous integer alternate,
     * writable master or stereo Feature Unit. No automatic claim or permission prompt.
     * Neither Android route identity nor a descriptor hash authenticates an acoustic load. */
    fun inspect(context: Context, consent: Wave2Tier2OwnerRuntime.Context,
        source: Wave2UsbPcmInputContract, stillRequested: () -> Boolean): Wave2UsbRegisterAdmission? {
        if (!ordinaryAdmissionEnabled() || !consent.valid() || !source.validTrim || !stillRequested()) return null
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val device = manager.deviceList.values.singleOrNull() ?: return null
        if (!manager.hasPermission(device)) return null
        val declared = Wave2AndroidUsbExclusiveHostPort(manager, device)
            .inspectTopologiesWithExistingPermission(includeNativeSpeed = true) ?: return null
        val hash = declared.descriptorSha256 ?: return null
        val speed = declared.observedSpeed ?: return null
        val candidates = mutableListOf<Triple<Int, Int, Wave2UsbExclusiveProfilePolicy.Cadence>>() // source-compatible wire subslot, actual service interval
        for (subslot in 2..4) {
            if (!Wave2UsbPcmDirectGate.wireLayoutMatches(source.encoding, subslot, source.encoding.validBits)) continue
            if (declared.uac2.declaredUac2) {
                val a = declared.uac2.alternates.singleOrNull { it.channelCount == source.channelCount &&
                    it.validBits == source.encoding.validBits && it.subslotBytes == subslot } ?: continue
                val interval = Wave2UsbFsTiming.serviceIntervalMicros(speed, a.intervalExponent) ?: continue
                val request = Wave2UsbExclusiveRequest(device.deviceName, consent.mediaEpoch, true, true,
                    source.sampleRateHz, source.channelCount, subslot, source.encoding.validBits, interval)
                if (Wave2UsbExclusiveProfilePolicy.selectUac2(declared.uac2, request) != a ||
                    declared.uac2.masterVolumeByTerminal[a.terminalLink] == null) continue
                candidates.add(Triple(subslot, interval, Wave2UsbExclusiveProfilePolicy.cadence(a) ?: continue))
            } else {
                val interval = 1000
                val request = Wave2UsbExclusiveRequest(device.deviceName, consent.mediaEpoch, true, true,
                    source.sampleRateHz, source.channelCount, subslot, source.encoding.validBits, interval)
                val a = Wave2UsbExclusiveProfilePolicy.selectUac1(declared.uac1, request) ?: continue
                if (a.masterVolume == null || Wave2UsbFsTiming.serviceIntervalMicros(speed, a.interval) != interval) continue
                candidates.add(Triple(subslot, interval, Wave2UsbExclusiveProfilePolicy.cadence(a) ?: continue))
            }
        }
        // Prefer the actual input width; expansion of PCM24 is used only when no
        // packed alternate is eligible. Do not choose arbitrarily among same-width profiles.
        val selected = candidates.filter { it.first == source.encoding.storageBytes }.singleOrNull()
            ?: candidates.singleOrNull() ?: return null
        val live = manager.deviceList.values.singleOrNull() ?: return null
        if (!ordinaryAdmissionEnabled() || !stillRequested() || live.deviceName != device.deviceName || live.deviceId != device.deviceId ||
            live.vendorId != device.vendorId || live.productId != device.productId || !manager.hasPermission(live)) return null
        return Wave2UsbRegisterAdmission(consent, source, device.deviceName, hash, selected.first, selected.second,
            device.vendorId, device.productId, device.deviceId, selected.third, ::ordinaryAdmissionEnabled)
    }
}
