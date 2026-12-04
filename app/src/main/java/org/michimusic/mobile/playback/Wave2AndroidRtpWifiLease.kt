package org.michimusic.mobile.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.net.wifi.WifiManager
import android.util.Log
import java.net.Inet4Address

/**
 * Runtime-only Wi-Fi lease. A WifiLock prevents some Wi-Fi power saving; it is NOT a CPU
 * wake lock, reliable transport or receiver-ACK evidence. All exceptions fail closed.
 */
internal class Wave2AndroidRtpWifiLease(context: Context?) {
    private val application = context?.applicationContext
    private val connectivity = application?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiManager = application?.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val lock = runCatching {
        wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "MichiMusic:RTP").also {
            it?.setReferenceCounted(false)
        }
    }.getOrNull()
    private val coordinator = Wave2RtpSessionLeaseCoordinator(object : RtpWifiLockPort {
        override fun acquire(): Boolean = runCatching {
            if (lock == null) false else {
                if (!lock.isHeld) lock.acquire()
                lock.isHeld
            }
        }.getOrDefault(false)
        override fun release() {
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
    })
    val hasAndroidContext: Boolean get() = application != null

    fun snapshot(): RtpActiveNetwork? = runCatching {
        val manager = connectivity ?: return@runCatching null
        val network = manager.activeNetwork ?: return@runCatching null
        val cap = manager.getNetworkCapabilities(network) ?: return@runCatching null
        // IPv4 matters to the ReceiverLite UDP socket; interface alone misses IP reassignment.
        val link = manager.getLinkProperties(network) ?: return@runCatching null
        val address = link.linkAddresses.asSequence()
            .map { it.address }.filterIsInstance<Inet4Address>()
            .map { it.hostAddress.orEmpty() }.sorted().joinToString(",")
        RtpActiveNetwork("${network}:${link.interfaceName.orEmpty()}:$address",
            cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }.getOrNull()

    fun begin(binding: RtpLeaseBinding) = coordinator.begin(binding, snapshot())

    fun tick(binding: RtpLeaseBinding?, sending: Boolean, playing: Boolean): RtpLeaseResult {
        val outcome = coordinator.reconcile(binding, snapshot(), sending, playing,
            SystemClock.elapsedRealtime())
        if (outcome == RtpLeaseResult.LOCK_ACQUIRE_FAILED) {
            Log.w("MichiRtpWifi", "Could not acquire RTP Wi-Fi lease; no low-latency guarantee")
        }
        return outcome
    }

    fun end() = coordinator.end()
    fun close() = coordinator.close()
}
