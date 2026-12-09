package org.michimusic.player.wave2

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Read-only, short-lived public profile proxy. No pairing, discovery or codec control. */
@android.annotation.SuppressLint("MissingPermission") // Every profile access is gated by permitted() and runCatching(SecurityException).
class Wave2PublicBluetoothProfileQuery(context: Context) {
    private val app = context.applicationContext
    data class Snapshot(val connectionState: Int, val a2dpStreaming: Boolean?, val observedAtMs: Long)

    suspend fun inspect(routeId: Int, routeType: Int, current: () -> Boolean): Snapshot? =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < 31 || routeId <= 0) return@withContext null
            val profileId = when (routeType) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> BluetoothProfile.A2DP
                AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                    if (Build.VERSION.SDK_INT >= 33) BluetoothProfile.LE_AUDIO else return@withContext null
                else -> return@withContext null // broadcast groups are not a unicast peer
            }
            fun permitted() = current() && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
            if (!permitted()) return@withContext null
            val audio = app.getSystemService(AudioManager::class.java) ?: return@withContext null
            val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return@withContext null
            fun routeAddress(): String? = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .singleOrNull { it.id == routeId && it.type == routeType }?.address
            val start = SystemClock.elapsedRealtime()
            val address = runCatching { routeAddress() }.getOrNull() ?: return@withContext null
            if (!Wave2PublicBluetoothProfileEvidence.sameAddress(address, address)) return@withContext null
            val disconnected = AtomicBoolean(false)
            val offered = AtomicReference<BluetoothProfile?>(null)
            val closing = AtomicBoolean(false)
            val closeLock = Any()
            val closed = java.util.IdentityHashMap<BluetoothProfile, Boolean>()
            fun close(proxy: BluetoothProfile) {
                val first = synchronized(closeLock) { closed.put(proxy, true) == null }
                if (first) runCatching { adapter.closeProfileProxy(profileId, proxy) }
            }
            val mailbox = Channel<BluetoothProfile>(1, onUndeliveredElement = ::close)
            val listener = object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile != profileId) { runCatching { adapter.closeProfileProxy(profile, proxy) }; return }
                    if (closing.get()) { close(proxy); return }
                    if (!offered.compareAndSet(null, proxy)) {
                        if (offered.get() !== proxy) close(proxy)
                        return
                    }
                    if (closing.get() || mailbox.trySend(proxy).isFailure) close(proxy)
                }
                override fun onServiceDisconnected(profile: Int) {
                    if (profile == profileId) { disconnected.set(true); mailbox.close() }
                }
            }
            var acquired: BluetoothProfile? = null
            try {
                if (!runCatching { adapter.getProfileProxy(app, listener, profileId) }.getOrDefault(false)) return@withContext null
                val proxy = withTimeoutOrNull(1_500L) {
                    mailbox.receiveCatching().getOrNull()?.also { acquired = it }
                } ?: return@withContext null
                if (disconnected.get() || !permitted()) return@withContext null
                val result = runCatching {
                    val peer = adapter.getRemoteDevice(address.uppercase(java.util.Locale.ROOT))
                    // permitted() above gates this read; SecurityException is also
                    // caught by the enclosing runCatching. Lint cannot see the dynamic gate.
                    @android.annotation.SuppressLint("MissingPermission")
                    fun read(): Triple<Int, Boolean?, Int> {
                        val state = proxy.getConnectionState(peer)
                        val playing = if (proxy is BluetoothA2dp && state == BluetoothProfile.STATE_CONNECTED)
                            proxy.isA2dpPlaying(peer) else null
                        val matches = proxy.connectedDevices.count {
                            Wave2PublicBluetoothProfileEvidence.sameAddress(address, it.address)
                        }
                        return Triple(state, playing, matches)
                    }
                    val before = read()
                    val after = read()
                    if (before != after || before.first !in setOf(BluetoothProfile.STATE_CONNECTED,
                            BluetoothProfile.STATE_CONNECTING, BluetoothProfile.STATE_DISCONNECTED,
                            BluetoothProfile.STATE_DISCONNECTING)) return@runCatching null
                    // A connection-state claim must agree with both independent membership reads.
                    if (before.third > 1 || (before.first == BluetoothProfile.STATE_CONNECTED) != (before.third == 1))
                        return@runCatching null
                    val sameRoute = Wave2PublicBluetoothProfileEvidence.sameAddress(address, routeAddress())
                    val stillPermitted = permitted()
                    val now = SystemClock.elapsedRealtime()
                    if (!sameRoute || !stillPermitted || disconnected.get() ||
                        !Wave2PublicBluetoothProfileEvidence.queryCurrent(start, now)) null
                    else Snapshot(before.first, before.second, now)
                }.getOrNull()
                result
            } finally {
                closing.set(true)
                mailbox.cancel()
                acquired?.let(::close)
                offered.get()?.let(::close)
            }
        }
}
