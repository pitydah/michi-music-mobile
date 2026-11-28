package org.michimusic.mobile.devices.link

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.DeviceAccessState
import org.michimusic.core.models.DeviceAuthorization
import org.michimusic.core.models.DeviceAvailability
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.MichiDiscoveryStatus
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.UnifiedDevice
import org.michimusic.link.MichiNsdTxt
import org.michimusic.link.dto.ServerInfoDto
import org.michimusic.mobile.sync.DeviceActionResolver
import org.michimusic.mobile.sync.DeviceActionType
import org.michimusic.mobile.ui.screens.devices.DeviceUiItem
import org.michimusic.mobile.ui.screens.devices.MichiDevicePhase

/**
 * MIM04 R1.6 contract test against the published
 * `michi-link@710cc17/tests/vectors/interop/r16-universal-discovery-vectors.json`
 * (vendored as a test resource so CI is hermetic).
 */
class R16DiscoveryContractTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val root: JsonObject by lazy {
        val text = requireNotNull(javaClass.classLoader)
            .getResource("contracts/r16-universal-discovery-vectors.json")!!
            .readText()
        json.parseToJsonElement(text).jsonObject
    }
    private val now = 1_000_000L

    private fun JsonObject.asTxt(): Map<String, String> =
        entries.associate { (key, value) -> key to value.jsonPrimitive.content }

    @Test
    fun `published valid TXT records decode without inventing capabilities`() {
        val records = root["valid_mdns_txt_records"]!!.jsonArray
        val active = MichiNsdTxt.toPeer(
            "Michi Micro Server (NKN0pxzk)", "192.168.1.50", 9090,
            records[0].jsonObject["record"]!!.jsonObject.asTxt(), now,
        )!!
        assertEquals("MDNS_HINT", active.identityTrust)
        assertEquals("server", active.deviceType)
        assertTrue(active.tlsReady)
        assertEquals(9443, active.tlsPort)
        assertEquals("9f8e7d6c-5b4a-4321-89ab-cdef01234567", active.serverBootId)
        assertTrue(active.capabilitiesHint.contains("aircat_original_v1"))
        assertTrue(active.advertisedFeatures.isEmpty())

        val fresh = MichiNsdTxt.toPeer(
            "Michi Micro Server (NKN0pxzk)", "192.168.1.51", 9090,
            records[1].jsonObject["record"]!!.jsonObject.asTxt(), now,
        )!!
        assertEquals("MDNS_HINT", fresh.identityTrust)
        assertFalse(fresh.tlsReady)
        assertNull(fresh.tlsPort)
    }

    @Test
    fun `published invalid secret TXT records never create a card`() {
        root["invalid_mdns_txt_records"]!!.jsonArray.forEach { element ->
            val record = element.jsonObject["record"]!!.jsonObject.asTxt()
            assertNull(MichiNsdTxt.toPeer("Leaky", "192.168.1.52", 9090, record, now))
        }
    }

    @Test
    fun `published discovery diagnostics parse every required state`() {
        val status = json.decodeFromString<MichiDiscoveryStatus>(
            root["valid_discovery_diagnostics"]!!.toString(),
        )
        assertTrue(status.ready)
        assertEquals(9090, status.httpPort)
        assertTrue(status.tlsReady)
        assertEquals(9443, status.tlsPort)
        assertTrue(status.whisker.active)
        assertEquals("224.0.0.167", status.whisker.multicastGroup)
        assertEquals(53318, status.whisker.multicastPort)
        assertTrue(status.mdns.active)
        assertEquals("_michi-link._tcp.local.", status.mdns.serviceType)
        assertEquals(listOf("192.168.1.50"), status.selectedInterfaces.map { it.ip })
        assertEquals(false, status.bridgeIsolationDetected)
        assertTrue(status.warnings.isEmpty())
    }

    @Test
    fun `published R1_6 server info keeps absent TLS as false not as a list`() {
        val info = json.decodeFromString<ServerInfoDto>(
            root["valid_server_info_r16_fresh_without_tls"]!!.toString(),
        )
        assertEquals("server", info.deviceType)
        assertEquals(true, info.ready)
        assertEquals(false, info.tlsReady)
        assertNull(info.tlsPort)
        assertEquals("zimaos", info.deploymentPlatform)
        assertEquals("_michi-link._tcp.local.", info.discovery?.mdnsServiceType)
        assertEquals(53318, info.discovery?.multicastPort)
        assertTrue(info.verifiedFeatures.orEmpty().contains("library"))
        assertFalse(info.verifiedFeatures.orEmpty().contains("aircat_original_v1"))
        assertEquals("NKN0pxzkWmTO9G3q4UWDq0oXVPjjU5tE80bIE4RIUcM", info.michiId)
    }

    @Test
    fun `Whisker and mDNS with the same R1_6 identity converge into one device`() {
        val txt = root["valid_mdns_txt_records"]!!.jsonArray[0].jsonObject["record"]!!.jsonObject.asTxt()
        val mdns = MichiNsdTxt.toPeer("Micro", "fe80::1", 9090, txt, now)!!
        val whisker = mdns.copy(
            ip = "192.168.1.50",
            port = 9090,
            identityTrust = "VERIFIED",
            discoverySource = "whisker",
            endpoints = emptyList(),
        )
        val status = json.decodeFromString<MichiDiscoveryStatus>(
            root["valid_discovery_diagnostics"]!!.toString(),
        )
        val verified = MichiIdentityVerification.Verified(
            michiId = mdns.michiId,
            serverId = "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
            serverBootId = "9f8e7d6c-5b4a-4321-89ab-cdef01234567",
            homeId = "SniHfEoJJvxdXLKCu0XBHISJsgL-GJD6DGWT5hkrn3U",
            name = "Michi Micro Server",
            service = "michi-micro-server",
            apiVersion = "v1",
            roles = listOf("music_server", "library_host", "playback_host"),
            features = mapOf("library" to true, "playback" to true),
            deviceType = "server",
            serverReady = true,
            tlsReady = true,
            tlsPort = 9443,
            deploymentPlatform = "zimaos",
            discoveryStatus = status,
        )
        val merged = MichiDiscoveryConvergence.converge(
            listOf(whisker), listOf(mdns), mapOf(mdns.michiId to verified), now,
        ).single()
        assertEquals("SERVER_VERIFIED", merged.identityTrust)
        assertEquals(2, merged.endpoints.size)
        assertTrue(merged.endpoints.any { it.host == "fe80::1" && it.source == "mdns" })
        assertEquals(true, merged.serverTlsReady)
        assertEquals(9443, merged.serverTlsPort)
        assertEquals("zimaos", merged.deploymentPlatform)
        assertEquals(status, merged.discoveryStatus)
        assertEquals("server", merged.deviceType)
    }

    @Test
    fun `changed identity with equal name and endpoint is never merged`() {
        val mdns = DiscoveredPeer(
            alias = "Micro", ip = "192.168.1.60", port = 9090,
            identityTrust = "MDNS_HINT", michiId = "A".repeat(43),
            discoverySource = "mdns", lastSeenMs = now,
        )
        val whisker = mdns.copy(
            michiId = "B".repeat(43), identityTrust = "VERIFIED",
            discoverySource = "whisker",
        )
        val merged = MichiDiscoveryConvergence.converge(listOf(whisker), listOf(mdns), emptyMap(), now)
        assertEquals(2, merged.size)
        assertEquals(setOf("A".repeat(43), "B".repeat(43)), merged.map { it.michiId }.toSet())
    }

    @Test
    fun `TLS not configured is an honest phase and blocks Home Control AirCat actions`() {
        val device = UnifiedDevice(
            id = "micro-1",
            name = "Micro",
            ip = "192.168.1.70",
            port = 9090,
            connectionState = SyncConnectionState.CONNECTED,
            isPaired = true,
            deviceType = "michi-micro-server",
            roles = listOf("music_server", "library_host", "playback_host"),
            features = listOf("library", "playback", "aircat_original_v1"),
            canonicalMichiId = "A".repeat(43),
            discoveryTrust = "SERVER_VERIFIED",
            serverTlsReady = false,
            serverReady = true,
            accessState = DeviceAccessState(
                availability = DeviceAvailability.REACHABLE,
                identityVerified = true,
                authenticated = true,
                capabilitiesVerified = true,
                authorization = DeviceAuthorization.HOME_AUTHENTICATED,
            ),
        )
        val ui = DeviceUiItem.fromUnifiedDevice(device)
        assertEquals(MichiDevicePhase.TLS_NOT_CONFIGURED, ui.phase)
        assertEquals("TLS no configurado", ui.phaseLabel)
        val actions = DeviceActionResolver.resolveActions(device, isConnecting = false)
        assertTrue(actions.any { it.type == DeviceActionType.VIEW_DETAILS })
        assertFalse(actions.any { it.type == DeviceActionType.CONTROL_PLAYBACK })
        assertFalse(actions.any { it.type == DeviceActionType.AIRCAT_TRANSFER })
        assertFalse(actions.any { it.type == DeviceActionType.BROWSE_LIBRARY })
    }

    @Test
    fun `changed identity never offers Control or AirCat even if previously connected`() {
        val device = UnifiedDevice(
            id = "micro-2",
            name = "Micro",
            ip = "192.168.1.71",
            port = 9090,
            connectionState = SyncConnectionState.CONNECTED,
            isPaired = true,
            deviceType = "michi-micro-server",
            canonicalMichiId = "A".repeat(43),
            discoveryTrust = "IDENTITY_MISMATCH",
            accessState = DeviceAccessState(
                availability = DeviceAvailability.REACHABLE,
                identityVerified = false,
                authenticated = false,
                capabilitiesVerified = false,
                authorization = DeviceAuthorization.NONE,
            ),
        )
        val ui = DeviceUiItem.fromUnifiedDevice(device)
        assertEquals(MichiDevicePhase.IDENTITY_CHANGED, ui.phase)
        val actions = DeviceActionResolver.resolveActions(device, isConnecting = false)
        assertEquals(listOf(DeviceActionType.VIEW_DETAILS), actions.map { it.type })
    }
}
