package org.michimusic.player.wave2

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.util.ReflectionHelpers

/**
 * DIAG07: only a public, read-only Bluetooth profile query may report a connected peer,
 * and only when the profile connection state agrees with the exact route address twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Wave2Diag07PublicBluetoothReceiverTest {
    private lateinit var context: Context
    private lateinit var audio: AudioManager
    private lateinit var adapter: BluetoothAdapter
    private val mac = "AA:BB:CC:DD:EE:FF"

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        audio = context.getSystemService(AudioManager::class.java)
        adapter = requireNotNull(context.getSystemService(BluetoothManager::class.java)).adapter
        shadowOf(context as android.app.Application).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
    }

    /** AudioDevicePort stores the internal device type; the builder owns that mapping. */
    private fun internalType(external: Int): Int {
        val probe = AudioDeviceInfoBuilder.newBuilder().setType(external).build()
        val port = requireNotNull(ReflectionHelpers.getField<Any>(probe, "mPort"))
        return ReflectionHelpers.getField(port, "mType")
    }

    private fun installRoute(id: Int, type: Int, address: String) {
        val port = Shadow.newInstanceOf("android.media.AudioDevicePort")
        ReflectionHelpers.setField(port, "mType", internalType(type))
        ReflectionHelpers.setField(port, "mAddress", address)
        ReflectionHelpers.setField(port, "mName", "fixture")
        val handle = Shadow.newInstanceOf("android.media.AudioHandle")
        ReflectionHelpers.setField(handle, "mId", id)
        ReflectionHelpers.setField(port, "mHandle", handle)
        val info = ReflectionHelpers.callConstructor(
            AudioDeviceInfo::class.java,
            ReflectionHelpers.ClassParameter.from(port.javaClass, port),
        )
        shadowOf(audio).setOutputDevices(listOf(info))
    }

    private fun profile(state: Int, vararg addresses: String): BluetoothProfile =
        object : BluetoothProfile {
            private val peers = addresses.map { adapter.getRemoteDevice(it) }
            override fun getConnectedDevices(): List<BluetoothDevice> = peers
            override fun getDevicesMatchingConnectionStates(states: IntArray): List<BluetoothDevice> = peers
            // A profile may lie about the state; membership is read independently.
            override fun getConnectionState(device: BluetoothDevice): Int = state
        }

    private fun query(type: Int = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                      routeId: Int = 9,
                      current: () -> Boolean = { true }) = runBlocking {
        Wave2PublicBluetoothProfileQuery(context).inspect(routeId, type, current)
    }

    @Test fun connectedPeerIsReportedOnlyAfterBothReadsAgree() {
        installRoute(9, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, mac)
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        assertEquals(1, outputs.size)
        assertEquals(9, outputs.single().id)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, outputs.single().type)
        assertEquals(mac, outputs.single().address)
        assertEquals(android.content.pm.PackageManager.PERMISSION_GRANTED,
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT))
        val proxy = profile(BluetoothProfile.STATE_CONNECTED, mac)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP, proxy)
        assertTrue(shadowOf(adapter).hasActiveProfileProxy(BluetoothProfile.A2DP))
        val snapshot = query()
        assertEquals(BluetoothProfile.STATE_CONNECTED, snapshot?.connectionState)
        assertNull(snapshot?.a2dpStreaming) // a plain profile proxy is not an A2DP codec claim
    }

    @Test fun stateWithoutExactMembershipIsRejected() {
        installRoute(9, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, mac)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP,
            profile(BluetoothProfile.STATE_CONNECTED))
        assertNull(query())
    }

    @Test fun duplicatedMembershipIsAmbiguousAndRejected() {
        installRoute(9, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, mac)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP,
            profile(BluetoothProfile.STATE_CONNECTED, mac, mac))
        assertNull(query())
    }

    @Test fun aDifferentPeerNeverCorrelatesWithTheRouteAddress() {
        installRoute(9, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, mac)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP,
            profile(BluetoothProfile.STATE_CONNECTED, "11:22:33:44:55:66"))
        assertNull(query())
    }

    @Test fun permissionRouteIdentityAndTransportTypeAreAllRequired() {
        installRoute(9, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, mac)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP,
            profile(BluetoothProfile.STATE_CONNECTED, mac))
        assertNull(query(current = { false }))
        assertNull(query(routeId = 0))
        assertNull(query(type = AudioDeviceInfo.TYPE_USB_DEVICE))
        shadowOf(context as android.app.Application).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        assertNull(query())
    }

    @Test fun missingRouteOrProxyFailsClosed() {
        installRoute(9, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, mac)
        assertNull(query()) // no profile proxy installed
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP,
            profile(BluetoothProfile.STATE_CONNECTED, mac))
        assertNull(query(type = AudioDeviceInfo.TYPE_BLE_HEADSET))
    }

    @Test fun addressEvidenceRejectsPlaceholdersAndNonMacs() {
        assertTrue(Wave2PublicBluetoothProfileEvidence.sameAddress(mac, mac.lowercase()))
        assertTrue(Wave2PublicBluetoothProfileEvidence.sameAddress(mac, mac.uppercase()))
        assertFalse(Wave2PublicBluetoothProfileEvidence.sameAddress(null, mac))
        assertFalse(Wave2PublicBluetoothProfileEvidence.sameAddress(mac, null))
        assertFalse(Wave2PublicBluetoothProfileEvidence.sameAddress("AA-BB-CC-DD-EE-FF", mac))
        assertFalse(Wave2PublicBluetoothProfileEvidence.sameAddress("00:00:00:00:00:00", "00:00:00:00:00:00"))
        assertFalse(Wave2PublicBluetoothProfileEvidence.sameAddress("02:00:00:00:00:00", "02:00:00:00:00:00"))
        assertFalse(Wave2PublicBluetoothProfileEvidence.sameAddress("FF:FF:FF:FF:FF:FF", "FF:FF:FF:FF:FF:FF"))
        assertFalse(Wave2PublicBluetoothProfileEvidence.sameAddress(mac, "AA:BB:CC:DD:EE:FE"))
    }

    @Test fun freshnessWindowsAreBounded() {
        assertTrue(Wave2PublicBluetoothProfileEvidence.queryCurrent(100, 2_100))
        assertFalse(Wave2PublicBluetoothProfileEvidence.queryCurrent(100, 2_101))
        assertFalse(Wave2PublicBluetoothProfileEvidence.queryCurrent(100, 99))
        assertTrue(Wave2PublicBluetoothProfileEvidence.fresh(1_000, 6_000))
        assertFalse(Wave2PublicBluetoothProfileEvidence.fresh(1_000, 6_001))
        assertFalse(Wave2PublicBluetoothProfileEvidence.fresh(1_000, 999))
    }

    @Test fun captureReaderRefusesAnUncorrelatedTargetBeforeReading() {
        val result = Wave2A2dpCaptureReader.read(
            java.io.ByteArrayInputStream(ByteArray(0)), "not-a-mac")
        assertEquals(Wave2A2dpCaptureReader.Status.NO_MATCH, result.status)
        assertTrue(result.negotiations.isEmpty())
    }
}
