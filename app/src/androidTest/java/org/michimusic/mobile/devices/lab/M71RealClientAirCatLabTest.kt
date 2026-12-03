package org.michimusic.mobile.devices.lab

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.DefaultMusicLibraryRepository
import org.michimusic.data.repository.RoomTransferCheckpointRepository
import org.michimusic.link.LinkTransferManager
import org.michimusic.link.PairedDevice
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.TokenStore
import org.michimusic.link.dto.ManifestTrackDto
import org.michimusic.link.identity.MichiIdentityAuthority
import org.michimusic.mobile.devices.aircat.AirCatGrantRequest
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.michimusic.mobile.devices.aircat.AirCatHomeEnrollmentStore
import org.michimusic.mobile.devices.aircat.AirCatManifestFactory
import org.michimusic.mobile.devices.aircat.AirCatSignedGrant
import org.michimusic.mobile.devices.aircat.AirCatSignedGrantSecurity
import org.michimusic.mobile.devices.aircat.DefaultAirCatTransferClient
import org.michimusic.mobile.devices.home.HomeEnrollmentCoordinator
import org.michimusic.mobile.devices.home.HomeMembershipStore
import org.michimusic.mobile.devices.home.HomeSessionAuthority
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Real-client AirCat certification against the Freeze Guard v2.1 lab.
 *
 * Opt-in: reads the runtime descriptor pushed by the operator to
 * /data/local/tmp/michi-r1732-lab.json. Without it the test is skipped so the
 * ordinary CI never depends on a lab. The app under test must be built with
 * -PmichiLabCa=<lab ca>, because HomeEnrollmentCoordinator owns its LinkClient
 * and therefore cannot receive an injected trust manager.
 */
@RunWith(AndroidJUnit4::class)
class M71RealClientAirCatLabTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient()
    private lateinit var lab: JSONObject
    private lateinit var baseUrl: String
    private lateinit var adminToken: String
    private lateinit var anchor: AirCatHomeAnchor
    private lateinit var identity: org.michimusic.link.identity.MichiIdentity
    private lateinit var store: HomeMembershipStore
    private lateinit var coordinator: HomeEnrollmentCoordinator
    private lateinit var lease: org.michimusic.mobile.devices.home.HomeSessionLease
    private var database: MichiDatabase? = null

    private fun descriptor(): JSONObject? {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("cat /data/local/tmp/michi-r1732-lab.json")
        val text = FileInputStream(pfd.fileDescriptor).use { it.readBytes().toString(Charsets.UTF_8) }
        pfd.close()
        return if (text.isBlank()) null else runCatching { JSONObject(text) }.getOrNull()
    }

    private fun httpGet(url: String, bearer: String? = null): String {
        val request = Request.Builder().url(url).apply {
            if (bearer != null) header("Authorization", "Bearer $bearer")
        }.get().build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            check(response.isSuccessful) { "GET $url -> ${response.code}: $body" }
            return body
        }
    }

    private fun httpPost(url: String, body: String, bearer: String): String {
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $bearer")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            check(response.isSuccessful) { "POST $url -> ${response.code}: $text" }
            return text
        }
    }

    @Before
    fun enrollHomeAndAuthenticate() = runBlocking {
        val runtime = descriptor()
        assumeTrue("R1.7.3.2 lab descriptor is not installed", runtime != null)
        lab = runtime!!
        // The descriptor is written from the host: inside the emulator the
        // loopback address would name the device itself. 10.0.2.2 is the
        // emulator alias for the host and is present in the server SANs.
        baseUrl = lab.getString("https_url").replace("://127.0.0.1", "://10.0.2.2")
        adminToken = lab.getString("admin_token")

        // Fresh membership per test: the lab is disposable state.
        store = HomeMembershipStore(context)
        store.clearAll()

        val qrBody = httpGet("$baseUrl/api/v1/aircat/enrollment-qr", adminToken)
        val qr = JSONObject(qrBody)
        anchor = AirCatHomeAnchor(
            homeId = qr.getString("homeId"),
            authorityMichiId = qr.getString("authorityMichiId"),
            authorityPublicKeyBase64Url = qr.getString("authorityPublicKeyBase64Url"),
            sourceMichiId = qr.getString("sourceMichiId"),
            tlsSpkiSha256 = qr.getString("tlsSpkiSha256"),
            pinnedBaseUrl = qr.getString("pinnedBaseUrl"),
        )
        assertTrue(
            "The lab QR must enroll into the real Android trust store",
            AirCatHomeEnrollmentStore(context).enrollFromTrustedAdminQr(
                qrBody, userConfirmedFingerprint = true, now = System.currentTimeMillis(),
            ),
        )

        val identityAuthority = MichiIdentityAuthority(context)
        identity = checkNotNull(identityAuthority.await()) { "The app identity is unavailable" }
        coordinator = HomeEnrollmentCoordinator({ identity }, store)

        val pending = coordinator.requestEnrollment(anchor, "Michi Mobile Lab")
        check(pending is HomeEnrollmentCoordinator.Outcome.Pending) { "Enrollment failed: $pending" }
        httpPost(
            "$baseUrl/api/v1/home/enrollment/${pending.requestId}/approve",
            """{"approved_roles":${json.encodeToString(HomeEnrollmentCoordinator.DEFAULT_MOBILE_ROLES)}}""",
            adminToken,
        )
        val stored = coordinator.refreshEnrollment(anchor)
        check(stored is HomeEnrollmentCoordinator.Outcome.EnrolledOffline) {
            "The approved membership was not stored: $stored"
        }
        assertTrue(stored.membership.serial > 0L)

        val authority = HomeSessionAuthority(coordinator, store, identityProvider = { identity })
        lease = authority.ensureAuthenticated(anchor).getOrThrow()
        assertEquals(anchor.homeId, lease.homeId)
        assertEquals(anchor.tlsSpkiSha256, lease.tlsSpkiSha256)
        assertTrue(lease.roles.contains("mobile_player"))
        assertTrue(lease.client.isHomeSessionValid())
        assertTrue(lease.membershipFingerprint.isNotBlank())
    }

    @After
    fun cleanUp() {
        runCatching { database?.close() }
        runCatching { store.clearAll() }
        if (::anchor.isInitialized) {
            runCatching { AirCatHomeEnrollmentStore(context).revokeSource(anchor.sourceMichiId) }
        }
        runCatching { PairedDeviceRegistry(context, TokenStore(context)).clearAll() }
    }

    @Test
    fun a01ManifestGrantAndBothOriginalFormatsAreTransferredAndPublished() = runBlocking {
        val manifest = lease.client.fetchAirCatManifest().getOrThrow()
        assertEquals(anchor.sourceMichiId, manifest.deviceId)
        assertEquals("michi.aircat.manifest.v1", manifest.schema)
        val tracks: List<ManifestTrackDto> = manifest.effectiveTracks
        assertTrue("Manifest must expose MP3 and FLAC", tracks.any { it.format.equals("mp3", true) } &&
            tracks.any { it.format.equals("flac", true) })

        val prepared = AirCatManifestFactory.prepare(
            sourceDeviceId = anchor.sourceMichiId,
            destinationMichiId = identity.michiId,
            tracks = tracks,
            nowMillis = System.currentTimeMillis(),
        )
        val request = AirCatGrantRequest.create(prepared.intent, prepared.manifest)
        val grantJson = lease.client.requestAirCatAuthorization(json.encodeToString(request)).getOrThrow()
        val grant = json.decodeFromString<AirCatSignedGrant>(grantJson)
        assertEquals(anchor.homeId, grant.homeId)
        assertEquals(prepared.intent.transferId, grant.transferId)
        assertEquals(request.manifestSha256, grant.manifestSha256)

        val intent = prepared.intent.copy(
            signedGrant = grant,
            authorizationNonceBase64Url = request.clientNonceBase64Url,
        )
        val db = Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        database = db
        val repository = DefaultMusicLibraryRepository(
            libraryDao = db.libraryDao(),
            identityDao = db.trackIdentityDao(),
            locationDao = db.trackLocationDao(),
            membershipDao = db.libraryMembershipDao(),
        )
        val registry = PairedDeviceRegistry(context, TokenStore(context))
        registry.saveDevice(
            PairedDevice(
                deviceId = anchor.sourceMichiId,
                deviceName = "Michi Lab Source",
                serviceType = "micro_server",
                deviceToken = "lab-paired",
                roles = listOf("music_server"),
                lastUrl = anchor.pinnedBaseUrl,
                michiId = anchor.sourceMichiId,
                remoteMichiId = anchor.sourceMichiId,
            ),
        )
        val checkpoints = RoomTransferCheckpointRepository(db.transferCheckpointDao())
        val transfer = DefaultAirCatTransferClient(
            transferManager = LinkTransferManager(context, checkpoints),
            pairedDeviceRegistry = registry,
            libraryRepository = repository,
            checkpointRepository = checkpoints,
            signedGrantSecurity = AirCatSignedGrantSecurity(AirCatHomeEnrollmentStore(context)),
        )

        val files = transfer.executeTransfer(
            intent = intent,
            manifest = prepared.manifest,
            linkClient = lease.client,
            availableStorageBytes = 512L * 1024 * 1024,
            onProgress = null,
        ).getOrThrow()

        assertEquals(2, files.size)
        val expected = tracks.associate { it.effectiveAirCatLogicalId to it.checksum!!.lowercase() }
        files.forEach { file ->
            assertTrue("Downloaded file must exist: $file", file.isFile && file.length() > 0)
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
            val logicalId = expected.keys.firstOrNull { digest == expected[it] }
            assertNotNull("File bytes must match a manifest SHA-256: $file", logicalId)
        }
        val published = repository.observeTracks(org.michimusic.core.models.LibraryScope.All)
            .first()
        assertEquals(2, published.size)
        published.forEach { track ->
            val location = checkNotNull(track.preferredLocation) {
                "Every original must be published with a location"
            }
            val path = checkNotNull(location.uri) { "Published location must carry a URI" }
            assertTrue(File(path.removePrefix("file://")).isFile)
        }
    }

    @Test
    fun a02HomeEnrollmentIsRepeatableWithoutLosingTheNewCertificate() = runBlocking {
        // H01 over the real lab: after a first enrollment, a second QR approval
        // at a higher serial must replace the certificate instead of being
        // refused as ENROLLMENT_SUPERSEDED.
        val firstSerial = lease.membershipSerial
        val second = coordinator.requestEnrollment(anchor, "Michi Mobile Lab 2")
        check(second is HomeEnrollmentCoordinator.Outcome.Pending) { "Second enrollment failed: $second" }
        httpPost(
            "$baseUrl/api/v1/home/enrollment/${second.requestId}/approve",
            """{"approved_roles":${json.encodeToString(HomeEnrollmentCoordinator.DEFAULT_MOBILE_ROLES)}}""",
            adminToken,
        )
        val stored = coordinator.refreshEnrollment(anchor)
        check(stored is HomeEnrollmentCoordinator.Outcome.EnrolledOffline) { "Second approval failed: $stored" }
        assertEquals(firstSerial + 1L, stored.membership.serial)
        assertEquals(null, store.loadPending(anchor.homeId))
    }
}
