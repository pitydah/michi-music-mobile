package org.michimusic.mobile.devices.lab

import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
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
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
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
    private lateinit var repository: DefaultMusicLibraryRepository
    private lateinit var musicRoot: File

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

    /** Loopback lab control, reached from the emulator through the host alias. */
    private fun labControl(path: String, body: String): String {
        val control = lab.getString("lab_control_url").replace("://127.0.0.1", "://10.0.2.2")
        return httpPost("$control$path", body, adminToken)
    }

    /**
     * Real transfer client over the app's own storage, with the production
     * Room publish path. The music root is the app-private synced_music dir.
     */
    /**
     * Each destructive scenario must observe its own network bytes. Earlier
     * scenarios in the same class may have completed the same originals, and
     * the manager's durable receipt cache would otherwise reuse them without a
     * transfer. The lab owns this disposable directory.
     */
    private fun clearManagedDownloads() {
        musicRoot.listFiles()?.forEach { file -> runCatching { file.deleteRecursively() } }
    }

    private fun transferClient(
        deviceUrl: String = anchor.pinnedBaseUrl,
        databaseName: String? = null,
    ): DefaultAirCatTransferClient {
        val db = if (databaseName == null) {
            Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        } else {
            Room.databaseBuilder(context, MichiDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()
        }
        database = db
        return transferClientFor(db, deviceUrl)
    }

    private fun transferClientFor(
        db: MichiDatabase,
        deviceUrl: String,
    ): DefaultAirCatTransferClient {
        repository = DefaultMusicLibraryRepository(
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
                lastUrl = deviceUrl,
                michiId = anchor.sourceMichiId,
                remoteMichiId = anchor.sourceMichiId,
            ),
        )
        val checkpoints = RoomTransferCheckpointRepository(db.transferCheckpointDao())
        val manager = LinkTransferManager(context, checkpoints)
        musicRoot = manager.musicDir
        return DefaultAirCatTransferClient(
            transferManager = manager,
            pairedDeviceRegistry = registry,
            libraryRepository = repository,
            checkpointRepository = checkpoints,
            signedGrantSecurity = AirCatSignedGrantSecurity(AirCatHomeEnrollmentStore(context)),
        )
    }

    /**
     * A03/A04 need the Freeze Guard TLS-passthrough proxy. The proxy preserves
     * the server certificate, so only the enrolled origin changes. Re-enroll
     * the AirCat anchor with the proxy URL and run Home enrollment through it.
     */
    private suspend fun proxyAnchorAndLease(): Pair<AirCatHomeAnchor, org.michimusic.mobile.devices.home.HomeSessionLease> {
        val proxyUrl = lab.getString("aircat_proxy_url").replace("://127.0.0.1", "://10.0.2.2")
        val qr = JSONObject(httpGet("$baseUrl/api/v1/aircat/enrollment-qr", adminToken))
        qr.put("pinnedBaseUrl", proxyUrl)
        val rewritten = qr.toString()
        // A source can hold only one anchor; the direct enrollment from @Before
        // must be revoked before the same source is re-enrolled at the proxy origin.
        val anchors = AirCatHomeEnrollmentStore(context)
        anchors.revokeSource(anchor.sourceMichiId)
        assertTrue(
            "The proxy anchor must enroll",
            anchors.enrollFromTrustedAdminQr(
                rewritten, userConfirmedFingerprint = true, now = System.currentTimeMillis(),
            ),
        )
        val proxyAnchor = AirCatHomeAnchor(
            homeId = qr.getString("homeId"),
            authorityMichiId = qr.getString("authorityMichiId"),
            authorityPublicKeyBase64Url = qr.getString("authorityPublicKeyBase64Url"),
            sourceMichiId = qr.getString("sourceMichiId"),
            tlsSpkiSha256 = qr.getString("tlsSpkiSha256"),
            pinnedBaseUrl = proxyUrl,
        )
        val pending = coordinator.requestEnrollment(proxyAnchor, "Michi Mobile Proxy Lab")
        check(pending is HomeEnrollmentCoordinator.Outcome.Pending) { "Proxy enrollment failed: $pending" }
        httpPost(
            "$proxyUrl/api/v1/home/enrollment/${pending.requestId}/approve",
            """{"approved_roles":${json.encodeToString(HomeEnrollmentCoordinator.DEFAULT_MOBILE_ROLES)}}""",
            adminToken,
        )
        val stored = coordinator.refreshEnrollment(proxyAnchor)
        check(stored is HomeEnrollmentCoordinator.Outcome.EnrolledOffline) { "Proxy approval failed: $stored" }
        val session = HomeSessionAuthority(coordinator, store, identityProvider = { identity })
        return proxyAnchor to session.ensureAuthenticated(proxyAnchor).getOrThrow()
    }

    private fun rawAuthorize(body: String): String {
        val bearer = lease.client.homeSessionBearer() ?: return "NO_HOME_BEARER"
        val request = Request.Builder()
            .url("$baseUrl/api/v1/aircat/authorize")
            .header("Authorization", "Bearer $bearer")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        return http.newCall(request).execute().use { response ->
            "${response.code} ${response.body?.string().orEmpty()}"
        }
    }

    private fun logJson(label: String, value: String) {
        value.chunked(3000).forEach { Log.i("M71AUTH", "$label $it") }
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
        val transfer = transferClient()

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

    @Test
    fun a02ActiveCancellationStopsARealTransferBeforePublication() = runBlocking {
        // Cancel like the UI does: while the throttled download is receiving
        // real bytes, not from a per-track progress event that fires after the
        // first original has already been committed.
        val (proxyAnchor, proxyLease) = proxyAnchorAndLease()
        labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":128}""")
        try {
            val manifest = proxyLease.client.fetchAirCatManifest().getOrThrow()
            val prepared = AirCatManifestFactory.prepare(
                sourceDeviceId = proxyAnchor.sourceMichiId,
                destinationMichiId = identity.michiId,
                tracks = manifest.effectiveTracks,
                nowMillis = System.currentTimeMillis(),
            )
            val request = AirCatGrantRequest.create(prepared.intent, prepared.manifest)
            val grant = json.decodeFromString<AirCatSignedGrant>(
                proxyLease.client.requestAirCatAuthorization(json.encodeToString(request)).getOrThrow(),
            )
            val intent = prepared.intent.copy(
                signedGrant = grant,
                authorizationNonceBase64Url = request.clientNonceBase64Url,
            )
            val transfer = transferClient(proxyAnchor.pinnedBaseUrl)
            clearManagedDownloads()
            val job = async(Dispatchers.IO) {
                transfer.executeTransfer(
                    intent, prepared.manifest, proxyLease.client, 512L * 1024 * 1024,
                )
            }
            var partialBytes = 0L
            val watcher = launch(Dispatchers.IO) {
                while (isActive && partialBytes == 0L) {
                    partialBytes = musicRoot.listFiles().orEmpty()
                        .filter {
                            it.isFile &&
                                (it.name.endsWith(".part") || it.name.endsWith(".tmp"))
                        }
                        .maxOfOrNull { it.length() } ?: 0L
                    if (partialBytes == 0L) delay(20)
                }
                if (partialBytes > 0L) transfer.cancelTransfer(intent.transferId)
            }
            val partialObserved = withTimeoutOrNull(60_000L) {
                watcher.join()
                true
            } ?: false
            if (!partialObserved) {
                job.cancel()
                val failed = runCatching { job.await() }
                throw AssertionError(
                    "No partial bytes observed before cancellation; attempt=$failed; " +
                        "files=" + musicRoot.listFiles()?.joinToString { "${it.name}:${it.length()}" },
                )
            }
            val outcome = runCatching { job.await() }
            assertTrue("Real bytes must be observed before cancelling", partialBytes > 0L)
            assertTrue(
                "The coordinator must report the transfer cancelled",
                transfer.isTransferCancelled(intent.transferId),
            )
            assertTrue("Cancellation must end the transfer", outcome.isFailure || job.isCancelled)
            assertTrue(
                "A cancelled transfer must never be reported as processed",
                intent.transferId !in transfer.processedTransferIds.value,
            )
            assertEquals(
                "A cancelled transfer must not publish tracks",
                0,
                repository.observeTracks(org.michimusic.core.models.LibraryScope.All).first().size,
            )
            val partials = musicRoot.walkTopDown()
                .filter { it.isFile && (it.name.endsWith(".part") || it.name.endsWith(".tmp")) }
                .toList()
            assertTrue("Cancelled bytes must not survive as partial files: $partials", partials.isEmpty())
            val remainingCheckpoints = RoomTransferCheckpointRepository(
                database!!.transferCheckpointDao(),
            ).getCheckpointsForDevice(proxyAnchor.sourceMichiId)
            assertTrue(
                "A cancelled transfer must not leave a recoverable checkpoint: $remainingCheckpoints",
                remainingCheckpoints.isEmpty(),
            )
        } finally {
            labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":0}""")
        }
    }

    @Test
    fun a03TcpDropThenResumeCompletesBothOriginals() = runBlocking {
        val (proxyAnchor, proxyLease) = proxyAnchorAndLease()
        labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":256}""")
        try {
            val manifest = proxyLease.client.fetchAirCatManifest().getOrThrow()
            val prepared = AirCatManifestFactory.prepare(
                sourceDeviceId = proxyAnchor.sourceMichiId,
                destinationMichiId = identity.michiId,
                tracks = manifest.effectiveTracks,
                nowMillis = System.currentTimeMillis(),
            )
            val request = AirCatGrantRequest.create(prepared.intent, prepared.manifest)
            val grant = json.decodeFromString<AirCatSignedGrant>(
                proxyLease.client.requestAirCatAuthorization(json.encodeToString(request)).getOrThrow(),
            )
            val intent = prepared.intent.copy(
                signedGrant = grant,
                authorizationNonceBase64Url = request.clientNonceBase64Url,
            )
            val transfer = transferClient(proxyAnchor.pinnedBaseUrl)
            clearManagedDownloads()
            // Only this attempt's bytes may trigger the cut: a previous failed
            // run can leave a resumable .part behind.
            musicRoot.listFiles()
                ?.filter { it.name.endsWith(".part") || it.name.endsWith(".tmp") }
                ?.forEach { it.delete() }
            val dropped = CompletableDeferred<Int>()
            val watcher = launch(Dispatchers.IO) {
                // Wait for real bytes on disk, then cut repeatedly: a single
                // drop can be absorbed by an OkHttp retry on a new connection.
                while (isActive) {
                    val partial = musicRoot.listFiles()?.firstOrNull { file ->
                        (file.name.endsWith(".part") || file.name.endsWith(".tmp")) &&
                            file.length() > 0L
                    }
                    if (partial != null) break
                    delay(20)
                }
                var closedTotal = 0
                repeat(8) {
                    if (!isActive) return@launch
                    val response = labControl("/lab/tcp/drop", """{"channel":"aircat"}""")
                    closedTotal += Regex("sockets_closed[^0-9]*(\\d+)")
                        .find(response)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    delay(250)
                }
                dropped.complete(closedTotal)
            }
            val first = async(Dispatchers.IO) {
                transfer.executeTransfer(
                    intent, prepared.manifest, proxyLease.client, 512L * 1024 * 1024,
                )
            }
            val socketsClosed = withTimeoutOrNull(60_000L) { dropped.await() } ?: 0
            watcher.cancel()
            if (socketsClosed == 0) first.cancel()
            val interrupted: Result<List<File>> = try {
                first.await()
            } catch (error: Throwable) {
                Result.failure(error)
            }
            assertTrue(
                "A real TCP cut must close an active socket; attempt=$interrupted; " +
                    "files=" + musicRoot.listFiles()?.joinToString { "${it.name}:${it.length()}" },
                socketsClosed >= 1,
            )
            assertTrue("The TCP cut must abort the attempt: $interrupted", interrupted.isFailure)
            val checkpoints = RoomTransferCheckpointRepository(database!!.transferCheckpointDao())
                .getCheckpointsForDevice(proxyAnchor.sourceMichiId)
            assertTrue(
                "A partial checkpoint must survive the cut: $checkpoints",
                checkpoints.any { it.receivedBytes > 0L },
            )
            assertTrue(
                "A cut attempt must not publish the whole library",
                repository.observeTracks(org.michimusic.core.models.LibraryScope.All).first().size <= 1,
            )

            labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":0}""")
            val resumed = transfer.executeTransfer(
                intent, prepared.manifest, proxyLease.client, 512L * 1024 * 1024, null,
            ).getOrThrow()
            assertEquals(2, resumed.size)
            val expected = manifest.effectiveTracks
                .associate { it.effectiveAirCatLogicalId to it.checksum!!.lowercase() }
            resumed.forEach { file ->
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }
                assertNotNull(
                    "Resumed file must match a manifest SHA-256: $file",
                    expected.keys.firstOrNull { digest == expected[it] },
                )
            }
            assertEquals(
                2,
                repository.observeTracks(org.michimusic.core.models.LibraryScope.All).first().size,
            )
        } finally {
            runCatching { labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":0}""") }
        }
    }

    @Test
    fun z05RevocationAfterBytesCutsTransferAndRejectsResume() = runBlocking {
        val (proxyAnchor, proxyLease) = proxyAnchorAndLease()
        labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":256}""")
        try {
            val manifest = proxyLease.client.fetchAirCatManifest().getOrThrow()
            val prepared = AirCatManifestFactory.prepare(
                manifest.deviceId,
                identity.michiId,
                manifest.effectiveTracks,
                System.currentTimeMillis(),
            )
            val request = AirCatGrantRequest.create(prepared.intent, prepared.manifest)
            val grantJson = proxyLease.client.requestAirCatAuthorization(
                json.encodeToString(request),
            ).getOrThrow()
            val grant = json.decodeFromString<AirCatSignedGrant>(grantJson)
            val intent = prepared.intent.copy(
                signedGrant = grant,
                authorizationNonceBase64Url = request.clientNonceBase64Url,
            )
            val transfer = transferClient(proxyAnchor.pinnedBaseUrl)
            clearManagedDownloads()
            val revokedAtBytes = CompletableDeferred<Long>()
            val watcher = launch(Dispatchers.IO) {
                while (isActive) {
                    val partial = musicRoot.listFiles()?.firstOrNull {
                        (it.name.endsWith(".part") || it.name.endsWith(".tmp")) &&
                            it.length() > 0L
                    }
                    if (partial != null) {
                        val bytes = partial.length()
                        httpPost(
                            "$baseUrl/api/v1/home/revoke",
                            """{"device_michi_id":"${identity.michiId}","reason":"a05-midstream"}""",
                            adminToken,
                        )
                        revokedAtBytes.complete(bytes)
                        return@launch
                    }
                    delay(20)
                }
            }
            val attempt = try {
                transfer.executeTransfer(
                    intent, prepared.manifest, proxyLease.client, 512L * 1024 * 1024,
                )
            } catch (error: Throwable) {
                Result.failure(error)
            }
            val partialBytes = withTimeoutOrNull(60_000L) { revokedAtBytes.await() } ?: 0L
            watcher.cancel()
            assertTrue("Revocation must happen after bytes were received", partialBytes > 0L)
            assertTrue("A revoked transfer must fail: $attempt", attempt.isFailure)
            assertTrue(
                "A revoked transfer must not publish the whole library",
                repository.observeTracks(org.michimusic.core.models.LibraryScope.All)
                    .first().size <= 1,
            )
            val leftoverPartials = musicRoot.listFiles()?.filter {
                it.name.endsWith(".part") || it.name.endsWith(".tmp")
            }.orEmpty()
            // A revoke can cut the stream mid-file: the in-flight partial is then
            // preserved for controlled cleanup, but the revoked session can never
            // resume it. At most the current file may remain; nothing is final.
            assertTrue(
                "A revoked transfer left more than one in-flight partial: $leftoverPartials",
                leftoverPartials.size <= 1,
            )

            val denied = proxyLease.client.requestAirCatAuthorization(
                json.encodeToString(AirCatGrantRequest.create(prepared.intent, prepared.manifest)),
            )
            assertTrue("A revoked lease must not authorize new grants: $denied", denied.isFailure)

            labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":0}""")
            val resumed = try {
                transfer.executeTransfer(
                    intent, prepared.manifest, proxyLease.client, 512L * 1024 * 1024,
                )
            } catch (error: Throwable) {
                Result.failure(error)
            }
            assertTrue("A revoked lease must not resume: $resumed", resumed.isFailure)
        } finally {
            runCatching {
                labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":0}""")
            }
        }
    }

    @Test
    fun f01TwoConsecutiveAuthorizationsInOneLab() = runBlocking {
        val manifest = lease.client.fetchAirCatManifest().getOrThrow()
        assertEquals(anchor.sourceMichiId, manifest.deviceId)
        val tracks = manifest.effectiveTracks
        assertTrue("The fixture must expose at least two tracks", tracks.size >= 2)

        val firstPrepared = AirCatManifestFactory.prepare(
            anchor.sourceMichiId,
            identity.michiId,
            tracks,
            System.currentTimeMillis(),
        )
        val firstRequest = AirCatGrantRequest.create(firstPrepared.intent, firstPrepared.manifest)
        val firstJson = json.encodeToString(firstRequest)
        logJson("first-request", firstJson)
        val firstGrant = lease.client.requestAirCatAuthorization(firstJson)
        if (firstGrant.isFailure) {
            Log.e("M71AUTH", "first-production=${firstGrant.exceptionOrNull()} raw=${rawAuthorize(firstJson)}")
        }
        assertTrue("First authorize failed: $firstGrant", firstGrant.isSuccess)

        val secondPrepared = AirCatManifestFactory.prepare(
            anchor.sourceMichiId,
            identity.michiId,
            tracks,
            System.currentTimeMillis(),
        )
        val secondRequest = AirCatGrantRequest.create(secondPrepared.intent, secondPrepared.manifest)
        val secondJson = json.encodeToString(secondRequest)
        logJson("second-request", secondJson)
        val secondGrant = lease.client.requestAirCatAuthorization(secondJson)
        if (secondGrant.isFailure) {
            Log.e("M71AUTH", "second-production=${secondGrant.exceptionOrNull()} raw=${rawAuthorize(secondJson)}")
        }
        assertTrue("Second consecutive authorize failed: $secondGrant", secondGrant.isSuccess)
    }

    @Test
    fun f01ThreeConsecutiveTransfersPublishInOneLab() = runBlocking {
        val manifest = lease.client.fetchAirCatManifest().getOrThrow()
        assertEquals(anchor.sourceMichiId, manifest.deviceId)
        val tracks = manifest.effectiveTracks
        assertTrue("The fixture must expose both originals", tracks.size >= 2)
        val flac = tracks.first { it.format.equals("flac", ignoreCase = true) }
        val mp3 = tracks.first { it.format.equals("mp3", ignoreCase = true) }
        val transfer = transferClient()

        suspend fun transferOne(track: org.michimusic.link.dto.ManifestTrackDto): File {
            val prepared = AirCatManifestFactory.prepare(
                anchor.sourceMichiId,
                identity.michiId,
                listOf(track),
                System.currentTimeMillis(),
            )
            val request = AirCatGrantRequest.create(prepared.intent, prepared.manifest)
            val grant = json.decodeFromString<AirCatSignedGrant>(
                lease.client.requestAirCatAuthorization(json.encodeToString(request)).getOrThrow(),
            )
            val intent = prepared.intent.copy(
                signedGrant = grant,
                authorizationNonceBase64Url = request.clientNonceBase64Url,
            )
            val files = transfer.executeTransfer(
                intent,
                prepared.manifest,
                lease.client,
                512L * 1024 * 1024,
            ).getOrThrow()
            assertEquals(1, files.size)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(files.single().readBytes())
                .joinToString("") { "%02x".format(it) }
            assertEquals(track.checksum?.lowercase(), digest)
            return files.single()
        }

        transferOne(flac)
        transferOne(mp3)
        // AC02: the same track is a new independent intent, not a replay.
        transferOne(flac)
        assertEquals(
            2,
            repository.observeTracks(org.michimusic.core.models.LibraryScope.All).first().size,
        )
    }

    @Test
    fun f02PersistentCheckpointSurvivesRoomReopenAndResumes() = runBlocking {
        val databaseName = "m71-persistent-${System.nanoTime()}.db"
        val (proxyAnchor, proxyLease) = proxyAnchorAndLease()
        labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":256}""")
        try {
            val manifest = proxyLease.client.fetchAirCatManifest().getOrThrow()
            val prepared = AirCatManifestFactory.prepare(
                proxyAnchor.sourceMichiId,
                identity.michiId,
                manifest.effectiveTracks,
                System.currentTimeMillis(),
            )
            val request = AirCatGrantRequest.create(prepared.intent, prepared.manifest)
            val grantJson = proxyLease.client.requestAirCatAuthorization(
                json.encodeToString(request),
            ).getOrThrow()
            val grant = json.decodeFromString<AirCatSignedGrant>(grantJson)
            val intent = prepared.intent.copy(
                signedGrant = grant,
                authorizationNonceBase64Url = request.clientNonceBase64Url,
            )

            val transfer = transferClient(proxyAnchor.pinnedBaseUrl, databaseName)
            clearManagedDownloads()
            val dropped = CompletableDeferred<Int>()
            val watcher = launch(Dispatchers.IO) {
                while (isActive && !dropped.isCompleted) {
                    val partial = musicRoot.listFiles()?.firstOrNull {
                        (it.name.endsWith(".part") || it.name.endsWith(".tmp")) && it.length() > 0L
                    }
                    if (partial != null) {
                        var closed = 0
                        repeat(8) {
                            val body = labControl("/lab/tcp/drop", """{"channel":"aircat"}""")
                            closed += Regex("sockets_closed[^0-9]*(\\d+)")
                                .find(body)?.groupValues?.get(1)?.toInt() ?: 0
                            delay(250)
                        }
                        dropped.complete(closed)
                    }
                    delay(20)
                }
            }
            val first = async(Dispatchers.IO) {
                transfer.executeTransfer(intent, prepared.manifest, proxyLease.client, 512L * 1024 * 1024)
            }
            val socketsClosed = withTimeoutOrNull(60_000L) { dropped.await() } ?: 0
            watcher.cancel()
            if (socketsClosed == 0) first.cancel()
            val interrupted = try {
                first.await()
            } catch (error: Throwable) {
                Result.failure(error)
            }
            assertTrue("The persistent attempt must be cut by a real socket close", socketsClosed >= 1)
            assertTrue("The first persistent attempt must fail: $interrupted", interrupted.isFailure)
            val checkpoints = RoomTransferCheckpointRepository(database!!.transferCheckpointDao())
                .getCheckpointsForDevice(proxyAnchor.sourceMichiId)
            assertTrue(
                "A persistent checkpoint with received bytes must exist before the reopen",
                checkpoints.any { it.receivedBytes > 0L },
            )

            database!!.close()
            val reopened = Room.databaseBuilder(context, MichiDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()
            database = reopened
            val resumedClient = transferClientFor(reopened, proxyAnchor.pinnedBaseUrl)
            labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":0}""")
            val resumed = resumedClient.executeTransfer(
                intent,
                prepared.manifest,
                proxyLease.client,
                512L * 1024 * 1024,
                null,
            ).getOrThrow()
            assertEquals(2, resumed.size)
            val expected = manifest.effectiveTracks
                .associate { it.effectiveAirCatLogicalId to it.checksum!!.lowercase() }
            resumed.forEach { file ->
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }
                assertNotNull(
                    "A resumed file must match a manifest SHA-256: $file",
                    expected.keys.firstOrNull { digest == expected[it] },
                )
            }
            assertEquals(
                2,
                repository.observeTracks(org.michimusic.core.models.LibraryScope.All).first().size,
            )
        } finally {
            runCatching { labControl("/lab/tcp/throttle", """{"channel":"aircat","kbps":0}""") }
            runCatching { database?.close() }
            runCatching { context.deleteDatabase(databaseName) }
            runCatching { clearManagedDownloads() }
        }
    }

    @Test
    fun f03ExplicitRecoveryCancellationAtStreamingBoundaryIsDurable() = runBlocking {
        val databaseName = "m71-persistent-cancel-${System.nanoTime()}.db"
        val (proxyAnchor, proxyLease) = proxyAnchorAndLease()
        try {
            val manifest = proxyLease.client.fetchAirCatManifest().getOrThrow()
            val prepared = AirCatManifestFactory.prepare(
                proxyAnchor.sourceMichiId, identity.michiId, manifest.effectiveTracks,
                System.currentTimeMillis(),
            )
            val request = AirCatGrantRequest.create(prepared.intent, prepared.manifest)
            val grant = json.decodeFromString<AirCatSignedGrant>(
                proxyLease.client.requestAirCatAuthorization(json.encodeToString(request)).getOrThrow(),
            )
            val intent = prepared.intent.copy(signedGrant = grant,
                authorizationNonceBase64Url = request.clientNonceBase64Url)
            val item = prepared.manifest.items.first()
            val client = transferClient(proxyAnchor.pinnedBaseUrl, databaseName)
            clearManagedDownloads()
            val (final, partial) = org.michimusic.core.models.TransferFileIdentity.resolveFiles(
                musicDir = musicRoot, remoteDeviceId = intent.sourceMichiId,
                destinationLibraryId = intent.destinationLibraryId, trackId = item.logicalTrackId,
                format = item.format, planId = intent.transferId,
            )
            val key = org.michimusic.core.models.DownloadItem(
                trackId = item.logicalTrackId, remoteTrackId = item.remoteTrackId,
                title = item.title, format = item.format, checksum = item.sha256, size = item.size,
                remoteDeviceId = intent.sourceMichiId, destinationLibraryId = intent.destinationLibraryId,
                planId = intent.transferId, requiresLibraryCommit = true,
            ).effectiveTransferKey
            // Seed a managed partial only for a deterministic cancellation
            // boundary test. This is not a claim of a mid-stream Range response.
            val bytes = minOf(128L, item.size - 1L).toInt()
            assertTrue(bytes > 0)
            partial.writeBytes(ByteArray(bytes))
            val checkpoints = RoomTransferCheckpointRepository(database!!.transferCheckpointDao())
            checkpoints.saveCheckpoint(org.michimusic.core.models.PersistentCheckpoint(
                transferKey = key, transferId = intent.transferId, remoteDeviceId = intent.sourceMichiId,
                sourceLibraryId = intent.sourceLibraryId, destinationLibraryId = intent.destinationLibraryId,
                trackId = item.logicalTrackId, remoteTrackId = item.remoteTrackId,
                tempFilePath = partial.absolutePath, finalFilePath = final.absolutePath,
                expectedSize = item.size, receivedBytes = bytes.toLong(), verifiedBytes = 0L,
                expectedSha256 = item.sha256,
                transferState = org.michimusic.core.models.TransferStatus.PAUSED,
                createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
            ))
            var requested = false
            val cancelled = client.recoverIncompleteTransfers(
                proxyAnchor.sourceMichiId, proxyLease.client,
                authorizedTrackIds = setOf(item.logicalTrackId),
                authorizationIntent = intent, authorizationManifest = prepared.manifest,
                onProgress = { event ->
                    if (!requested && event.state == org.michimusic.mobile.devices.aircat.AirCatTransferState.TRANSFERRING) {
                        requested = true
                        client.cancelTransfer(intent.transferId)
                    }
                },
            )
            assertTrue("The explicit recovery must reach the cancellation boundary", requested)
            assertTrue("Cancelled recovery must fail rather than publish", cancelled.isFailure)
            assertEquals(org.michimusic.core.models.TransferStatus.CANCELLED,
                checkpoints.getCheckpoint(key)?.transferState)
            assertTrue("The unpromoted partial must be discarded", !partial.exists())
            assertTrue("No final may be published", !final.exists())
            database!!.close()
            val reopened = Room.databaseBuilder(context, MichiDatabase::class.java, databaseName)
                .allowMainThreadQueries().build()
            database = reopened
            val fresh = transferClientFor(reopened, proxyAnchor.pinnedBaseUrl)
            val durable = RoomTransferCheckpointRepository(reopened.transferCheckpointDao())
            assertEquals(org.michimusic.core.models.TransferStatus.CANCELLED, durable.getCheckpoint(key)?.transferState)
            val recovered = fresh.recoverIncompleteTransfers(proxyAnchor.sourceMichiId, proxyLease.client)
            assertTrue(recovered.isSuccess && recovered.getOrThrow().isEmpty())
            val replay = fresh.executeTransfer(intent, prepared.manifest, proxyLease.client, 512L * 1024 * 1024)
            assertTrue("The same cancelled intent must remain terminal after Room reopen", replay.isFailure)
            assertTrue("The persisted tombstone, not an unrelated failure, must reject replay: $replay",
                replay.exceptionOrNull()?.message?.contains("AIRC_CANCELLED_TRANSFER_REQUIRES_NEW_INTENT") == true)
            assertEquals(org.michimusic.core.models.TransferStatus.CANCELLED, durable.getCheckpoint(key)?.transferState)
            assertEquals(0, repository.observeTracks(org.michimusic.core.models.LibraryScope.All).first().size)
        } finally {
            runCatching { database?.close() }
            runCatching { context.deleteDatabase(databaseName) }
            runCatching { clearManagedDownloads() }
        }
    }

    @Test
    fun f04PersistentCancelledTombstoneIsExcludedAfterRoomReopen() = runBlocking {
        val databaseName = "m71-persistent-tombstone-${System.nanoTime()}.db"
        val (proxyAnchor, proxyLease) = proxyAnchorAndLease()
        try {
            val db = Room.databaseBuilder(context, MichiDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()
            database = db
            val transferId = "aircat_cancelled_${System.nanoTime()}"
            val key = "${proxyAnchor.sourceMichiId}:$transferId:${proxyAnchor.sourceMichiId}:cancelled"
            RoomTransferCheckpointRepository(db.transferCheckpointDao()).saveCheckpoint(
                org.michimusic.core.models.PersistentCheckpoint(
                    transferKey = key,
                    transferId = transferId,
                    remoteDeviceId = proxyAnchor.sourceMichiId,
                    sourceLibraryId = proxyAnchor.sourceMichiId,
                    destinationLibraryId = "lib_synced_${proxyAnchor.sourceMichiId}",
                    trackId = "cancelled-track",
                    remoteTrackId = "cancelled-remote",
                    tempFilePath = "/outside/managed/root/partial",
                    finalFilePath = "/outside/managed/root/final",
                    expectedSize = 1024,
                    receivedBytes = 512,
                    transferState = org.michimusic.core.models.TransferStatus.CANCELLED,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            db.close()

            val reopened = Room.databaseBuilder(context, MichiDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()
            database = reopened
            val client = transferClientFor(reopened, proxyAnchor.pinnedBaseUrl)
            val recovered = client.recoverIncompleteTransfers(proxyAnchor.sourceMichiId, proxyLease.client)
            assertTrue(
                "A CANCELLED tombstone must not become recoverable after a Room reopen: $recovered",
                recovered.isSuccess && recovered.getOrThrow().isEmpty(),
            )
        } finally {
            runCatching { database?.close() }
            runCatching { context.deleteDatabase(databaseName) }
            runCatching { clearManagedDownloads() }
        }
    }
}
