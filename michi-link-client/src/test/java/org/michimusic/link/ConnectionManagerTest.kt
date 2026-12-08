@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.link

import io.ktor.client.engine.mock.respond
import io.ktor.serialization.kotlinx.json.json
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.link.identity.MichiIdentity

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionManagerTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var connectionManager: ConnectionManager
    private lateinit var registry: PairedDeviceRegistry

    private fun readyAuthority(identity: MichiIdentity): org.michimusic.link.identity.MichiIdentityAuthority =
        org.michimusic.link.identity.MichiIdentityAuthority(
            context = io.mockk.mockk(relaxed = true),
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            factory = { identity },
            initialState = org.michimusic.link.identity.IdentityState.Ready(identity),
        )

    private lateinit var identity: MichiIdentity

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        registry = mockk(relaxed = true)
        identity = mockk(relaxed = true)
        every { identity.michiId } returns "test_client_id"
        connectionManager = ConnectionManager(registry, readyAuthority(identity), testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `getClient returns null if not connected`() {
        val client = connectionManager.getClient("unknown_device")
        assertNull(client)
    }

    @Test
    fun `connect sets OFFLINE if device has no URL`() = runTest(testDispatcher) {
        val device = PairedDevice(deviceId = "dev_1", deviceToken = "token", lastUrl = "")
        every { registry.getAuthorizedDevice("dev_1") } returns device

        connectionManager.connect("dev_1")
        
        val state = connectionManager.connectionStates.value["dev_1"]
        assertEquals(SyncConnectionState.OFFLINE, state)
        assertNull(connectionManager.getClient("dev_1"))
    }

    @Test
    fun `updateState properly modifies connection states flow`() = runTest(testDispatcher) {
        connectionManager.updateState("dev_2", SyncConnectionState.CONNECTING)
        
        val states = connectionManager.connectionStates.first()
        assertEquals(SyncConnectionState.CONNECTING, states["dev_2"])
    }

    @Test
    fun `disconnect removes client and updates state`() = runTest(testDispatcher) {
        val device = PairedDevice(deviceId = "dev_3", deviceToken = "token", lastUrl = "http://192.168.1.10")
        every { registry.getAuthorizedDevice("dev_3") } returns device
        
        connectionManager.connect("dev_3")
        // connect() resolves the identity off the calling thread and builds the client inside
        // its own coroutine, so the caller must let the scheduler run before reading it.
        testScheduler.advanceUntilIdle()
        assertNotNull(connectionManager.getClient("dev_3"))
        
        connectionManager.disconnect("dev_3")
        
        assertNull(connectionManager.getClient("dev_3"))
        assertEquals(SyncConnectionState.DISCONNECTED, connectionManager.connectionStates.value["dev_3"])
    }

    @Test
    fun `disconnectDevice behaves identically to disconnect`() = runTest(testDispatcher) {
        val device = PairedDevice(deviceId = "dev_5", deviceToken = "token", lastUrl = "http://192.168.1.12")
        every { registry.getAuthorizedDevice("dev_5") } returns device
        
        connectionManager.connect("dev_5")
        // connect() resolves the identity off the calling thread and builds the client inside
        // its own coroutine, so the caller must let the scheduler run before reading it.
        testScheduler.advanceUntilIdle()
        assertNotNull(connectionManager.getClient("dev_5"))
        
        connectionManager.disconnectDevice("dev_5")
        
        assertNull(connectionManager.getClient("dev_5"))
        assertEquals(SyncConnectionState.DISCONNECTED, connectionManager.connectionStates.value["dev_5"])
    }

    @Test
    fun `disconnectAll clears all clients`() = runTest(testDispatcher) {
        val device = PairedDevice(deviceId = "dev_4", deviceToken = "token", lastUrl = "http://192.168.1.11")
        every { registry.getAuthorizedDevice("dev_4") } returns device
        
        connectionManager.connect("dev_4")
        // connect() resolves the identity off the calling thread and builds the client inside
        // its own coroutine, so the caller must let the scheduler run before reading it.
        testScheduler.advanceUntilIdle()
        assertNotNull(connectionManager.getClient("dev_4"))
        
        connectionManager.disconnectAll()
        
        assertNull(connectionManager.getClient("dev_4"))
        assertEquals(0, connectionManager.connectionStates.value.size)
    }

    @Test
    fun `identity pinning rejects reconnection on Michi ID mismatch`() = runBlocking {
        val mockEngine = io.ktor.client.engine.mock.MockEngine {
            respond(
                content = """{"server_id":"srv_id_1","michi_id":"srv_michi_DIFFERENT","public_key":"pk_original","service":"music_server"}""",
                status = io.ktor.http.HttpStatusCode.OK,
                headers = io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, io.ktor.http.ContentType.Application.Json.toString())
            )
        }
        val mockClient = LinkClient.createForTest(
            baseUrl = "http://127.0.0.1:7331",
            deviceToken = "token",
            sessionToken = "token",
            clientDeviceId = "test_client_id",
            httpClient = io.ktor.client.HttpClient(mockEngine) {
                install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) {
                    json(kotlinx.serialization.json.Json { ignoreUnknownKeys = true })
                }
            }
        )

        val device = PairedDevice(
            deviceId = "dev_pinned",
            deviceToken = "token",
            lastUrl = "http://127.0.0.1:7331",
            michiId = "srv_michi_1",
            publicKey = "pk_original",
            serverId = "srv_id_1"
        )
        every { registry.getAuthorizedDevice("dev_pinned") } returns device

        val cm = object : ConnectionManager(registry, readyAuthority(identity), Dispatchers.Default) {
            init {
                clients["dev_pinned"] = mockClient
            }
        }

        cm.connect("dev_pinned")

        // connect() resolves the identity and queries the server on its own coroutine, so the
        // test waits on the observable state instead of sleeping on the calling thread.
        withTimeout(5_000) {
            while (cm.connectionStates.value["dev_pinned"] != SyncConnectionState.UNAUTHORIZED) delay(25)
        }

        assertEquals(SyncConnectionState.UNAUTHORIZED, cm.connectionStates.value["dev_pinned"])
    }

    @Test
    fun `identity pinning rejects reconnection on Server ID mismatch`() = runBlocking {
        val mockEngine = io.ktor.client.engine.mock.MockEngine {
            respond(
                content = """{"server_id":"srv_id_DIFFERENT","michi_id":"srv_michi_1","public_key":"pk_original","service":"music_server"}""",
                status = io.ktor.http.HttpStatusCode.OK,
                headers = io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, io.ktor.http.ContentType.Application.Json.toString())
            )
        }
        val mockClient = LinkClient.createForTest(
            baseUrl = "http://127.0.0.1:7331",
            deviceToken = "token",
            sessionToken = "token",
            clientDeviceId = "test_client_id",
            httpClient = io.ktor.client.HttpClient(mockEngine) {
                install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) {
                    json(kotlinx.serialization.json.Json { ignoreUnknownKeys = true })
                }
            }
        )

        val device = PairedDevice(
            deviceId = "dev_pinned_server",
            deviceToken = "token",
            lastUrl = "http://127.0.0.1:7331",
            michiId = "srv_michi_1",
            publicKey = "pk_original",
            serverId = "srv_id_1"
        )
        every { registry.getAuthorizedDevice("dev_pinned_server") } returns device

        val cm = object : ConnectionManager(registry, readyAuthority(identity), Dispatchers.Default) {
            init {
                clients["dev_pinned_server"] = mockClient
            }
        }

        cm.connect("dev_pinned_server")

        // connect() resolves the identity and queries the server on its own coroutine, so the
        // test waits on the observable state instead of sleeping on the calling thread.
        withTimeout(5_000) {
            while (cm.connectionStates.value["dev_pinned_server"] != SyncConnectionState.UNAUTHORIZED) delay(25)
        }

        assertEquals(SyncConnectionState.UNAUTHORIZED, cm.connectionStates.value["dev_pinned_server"])
    }

    private fun infoClient(baseUrl: String, failConnect: Boolean = false): LinkClient {
        val engine = io.ktor.client.engine.mock.MockEngine {
            if (failConnect) throw java.io.IOException("Connect timeout")
            respond(
                content = """{"server_id":"srv_rotate","service":"music_server"}""",
                status = io.ktor.http.HttpStatusCode.OK,
                headers = io.ktor.http.headersOf(
                    io.ktor.http.HttpHeaders.ContentType,
                    io.ktor.http.ContentType.Application.Json.toString(),
                ),
            )
        }
        return LinkClient.createForTest(
            baseUrl = baseUrl,
            deviceToken = "token",
            sessionToken = "token",
            clientDeviceId = "test_client_id",
            httpClient = io.ktor.client.HttpClient(engine) {
                install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) {
                    json(kotlinx.serialization.json.Json { ignoreUnknownKeys = true })
                }
            },
        )
    }

    @Test
    fun `an IP change closes the old transport and builds a new one`() = runBlocking {
        val old = infoClient("http://10.0.0.10:5252")
        val new = infoClient("http://10.0.0.20:5252")
        val deviceA = PairedDevice(
            deviceId = "dev_rotate", deviceToken = "token", lastUrl = "http://10.0.0.10:5252",
        )
        val deviceB = deviceA.copy(lastUrl = "http://10.0.0.20:5252")
        every { registry.getAuthorizedDevice("dev_rotate") } returns deviceA
        val cm = ConnectionManager(
            registry, readyAuthority(identity), Dispatchers.Default,
        ) { device, _ -> if (device.lastUrl.contains("10.0.0.10")) old else new }
        cm.connect("dev_rotate")
        withTimeout(5_000) {
            while (cm.connectionStates.value["dev_rotate"] != SyncConnectionState.CONNECTED) delay(25)
        }
        assertSame(old, cm.getClient("dev_rotate"))

        every { registry.getAuthorizedDevice("dev_rotate") } returns deviceB
        cm.connect("dev_rotate")
        withTimeout(5_000) {
            while (cm.getClient("dev_rotate") !== new) delay(25)
        }
        assertSame(new, cm.getClient("dev_rotate"))
        assertNotSame(old, cm.getClient("dev_rotate"))
    }

    @Test
    fun `offline host recovers on the next connect without keeping the dead client`() = runBlocking {
        val dead = infoClient("http://10.0.0.30:5252", failConnect = true)
        val live = infoClient("http://10.0.0.31:5252")
        val deadDevice = PairedDevice(
            deviceId = "dev_recover", deviceToken = "token", lastUrl = "http://10.0.0.30:5252",
        )
        val liveDevice = deadDevice.copy(lastUrl = "http://10.0.0.31:5252")
        every { registry.getAuthorizedDevice("dev_recover") } returns deadDevice
        val cm = ConnectionManager(
            registry, readyAuthority(identity), Dispatchers.Default,
        ) { device, _ -> if (device.lastUrl.contains("10.0.0.30")) dead else live }
        cm.connect("dev_recover")
        withTimeout(5_000) {
            while (cm.connectionStates.value["dev_recover"] != SyncConnectionState.OFFLINE) delay(25)
        }

        every { registry.getAuthorizedDevice("dev_recover") } returns liveDevice
        cm.connect("dev_recover")
        withTimeout(5_000) {
            while (cm.connectionStates.value["dev_recover"] != SyncConnectionState.CONNECTED) delay(25)
        }
        assertSame(live, cm.getClient("dev_recover"))
        assertNotSame(dead, cm.getClient("dev_recover"))
    }

    @Test
    fun `an unauthenticated Home anchor is never reported connected`() = runBlocking {
        val mockEngine = io.ktor.client.engine.mock.MockEngine {
            respond(
                content = """{"server_id":"srv_home","service":"music_server"}""",
                status = io.ktor.http.HttpStatusCode.OK,
                headers = io.ktor.http.headersOf(
                    io.ktor.http.HttpHeaders.ContentType,
                    io.ktor.http.ContentType.Application.Json.toString(),
                ),
            )
        }
        val mockClient = LinkClient.createForTest(
            baseUrl = "https://127.0.0.1:7443",
            deviceToken = "token",
            sessionToken = "token",
            clientDeviceId = "test_client_id",
            httpClient = io.ktor.client.HttpClient(mockEngine) {
                install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) {
                    json(kotlinx.serialization.json.Json { ignoreUnknownKeys = true })
                }
            },
        )
        val device = PairedDevice(
            deviceId = "dev_home_anchor",
            deviceToken = "token",
            lastUrl = "https://127.0.0.1:7443",
        )
        every { registry.getAuthorizedDevice("dev_home_anchor") } returns device

        val cm = object : ConnectionManager(registry, readyAuthority(identity), Dispatchers.Default) {
            init { clients["dev_home_anchor"] = mockClient }
        }
        // The app-owned provider says this Home anchor has no verified lease.
        // /server/info answered correctly, but that is not possession or Home.
        cm.setSessionUsabilityProvider { false }
        cm.connect("dev_home_anchor")

        withTimeout(5_000) {
            while (cm.connectionStates.value["dev_home_anchor"] == null ||
                cm.connectionStates.value["dev_home_anchor"] == SyncConnectionState.CONNECTING
            ) delay(25)
        }
        assertEquals(SyncConnectionState.AUTH_ERROR, cm.connectionStates.value["dev_home_anchor"])
    }

    @Test
    fun `a verified Home lease still reaches CONNECTED`() = runBlocking {
        val mockEngine = io.ktor.client.engine.mock.MockEngine {
            respond(
                content = """{"server_id":"srv_home","service":"music_server"}""",
                status = io.ktor.http.HttpStatusCode.OK,
                headers = io.ktor.http.headersOf(
                    io.ktor.http.HttpHeaders.ContentType,
                    io.ktor.http.ContentType.Application.Json.toString(),
                ),
            )
        }
        val mockClient = LinkClient.createForTest(
            baseUrl = "https://127.0.0.1:7443",
            deviceToken = "token",
            sessionToken = "token",
            clientDeviceId = "test_client_id",
            httpClient = io.ktor.client.HttpClient(mockEngine) {
                install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) {
                    json(kotlinx.serialization.json.Json { ignoreUnknownKeys = true })
                }
            },
        )
        val device = PairedDevice(
            deviceId = "dev_home_ok",
            deviceToken = "token",
            lastUrl = "https://127.0.0.1:7443",
        )
        every { registry.getAuthorizedDevice("dev_home_ok") } returns device

        val cm = object : ConnectionManager(registry, readyAuthority(identity), Dispatchers.Default) {
            init { clients["dev_home_ok"] = mockClient }
        }
        cm.setSessionUsabilityProvider { true }
        cm.connect("dev_home_ok")

        withTimeout(5_000) {
            while (cm.connectionStates.value["dev_home_ok"] != SyncConnectionState.CONNECTED) delay(25)
        }
        assertEquals(SyncConnectionState.CONNECTED, cm.connectionStates.value["dev_home_ok"])
    }

    @Test
    fun `device A and device B maintain isolated clients and credentials`() = runTest(testDispatcher) {
        val devA = PairedDevice(
            deviceId = "dev_A",
            deviceToken = "token_A",
            pairedClientDeviceId = "client_A",
            lastUrl = "http://192.168.1.100:5252"
        )
        val devB = PairedDevice(
            deviceId = "dev_B",
            deviceToken = "token_B",
            pairedClientDeviceId = "client_B",
            lastUrl = "http://192.168.1.200:5252"
        )
        every { registry.getAuthorizedDevice("dev_A") } returns devA
        every { registry.getAuthorizedDevice("dev_B") } returns devB

        connectionManager.connect("dev_A")
        connectionManager.connect("dev_B")
        testScheduler.advanceUntilIdle()

        val clientA = connectionManager.getClient("dev_A")
        val clientB = connectionManager.getClient("dev_B")

        assertNotNull(clientA)
        assertNotNull(clientB)
        assertNotSame(clientA, clientB)
        assertEquals("token_A", clientA?.deviceToken)
        assertEquals("token_B", clientB?.deviceToken)
        assertEquals("client_A", clientA?.pairedClientDeviceId)
        assertEquals("client_B", clientB?.pairedClientDeviceId)
    }
}
