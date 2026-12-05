@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.mobile.devices.home

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.CertificatePinner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.link.LinkClient
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.michimusic.link.identity.MichiSigner
import org.michimusic.mobile.devices.aircat.AirCatGrantRequest
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.michimusic.mobile.devices.aircat.AirCatHomeAuthorityProvider
import org.michimusic.mobile.devices.aircat.AirCatManifest
import org.michimusic.mobile.devices.aircat.AirCatManifestItem
import org.michimusic.mobile.devices.aircat.AirCatSignedGrant
import org.michimusic.mobile.devices.aircat.AirCatSignedGrantSecurity
import org.michimusic.mobile.devices.aircat.TransferIntent
import org.michimusic.link.EventConnectionState
import org.michimusic.link.ServerEvent
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.port.PinnedOriginalFileSource
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M71-05/M71-06 opt-in real Home enrollment against Micro R1.7.3. It uses the
 * production coordinator, real Ed25519 identity, real HTTPS, admin approval
 * and the protected read. CI skips it when the lab properties are absent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class M71HomeLabTest {

    private val labFile = File("/tmp/opencode/michi071/lab.properties")
    private val lab = Properties().apply {
        if (labFile.isFile) labFile.inputStream().use(::load)
    }

    @Test
    fun `real Home enrollment approval authentication and revocation`() = runBlocking {
        val url = lab.getProperty("michi071.home.url")
        val caPath = lab.getProperty("michi071.home.ca")
            ?: lab.getProperty("michi071.lab.ca")
        val token = lab.getProperty("michi071.home.adminToken")
        val homeId = lab.getProperty("michi071.home.homeId")
        val authorityMichiId = lab.getProperty("michi071.home.authorityMichiId")
        val rootKey = lab.getProperty("michi071.home.authorityPublicKey")
        val sourceMichiId = lab.getProperty("michi071.home.sourceMichiId")
        val pin = lab.getProperty("michi071.home.pin")
        assumeTrue(
            "M71 Home lab properties not configured",
            listOf(url, caPath, token, homeId, authorityMichiId, rootKey, sourceMichiId, pin)
                .all { !it.isNullOrBlank() },
        )
        val identity = TestSigner()
        val anchor = AirCatHomeAnchor(
            homeId = homeId!!,
            authorityMichiId = authorityMichiId!!,
            authorityPublicKeyBase64Url = rootKey!!,
            sourceMichiId = sourceMichiId!!,
            tlsSpkiSha256 = pin!!,
            pinnedBaseUrl = url!!,
        )
        val store = InMemoryMembershipStore()
        val coordinator = HomeEnrollmentCoordinator(
            identityProvider = { identity },
            membershipStore = store,
            clientFactory = { base, spki, clientId ->
                labClient(base, spki, clientId, caPath!!)
            },
        )

        val requested = coordinator.requestEnrollment(anchor, "M71 Home Lab")
        assertTrue(requested.toString(), requested is HomeEnrollmentCoordinator.Outcome.Pending)
        val requestId = (requested as HomeEnrollmentCoordinator.Outcome.Pending).requestId
        approve(url!!, token!!, requestId, caPath)
        val enrolled = coordinator.refreshEnrollment(anchor)
        assertTrue(enrolled.toString(), enrolled is HomeEnrollmentCoordinator.Outcome.EnrolledOffline)

        val authClient = labClient(url, pin, identity.michiId, caPath)
        val auth = coordinator.authenticate(anchor, authClient)
        assertTrue(auth.toString(), auth is HomeEnrollmentCoordinator.AuthOutcome.Authenticated)
        assertTrue(authClient.getPlaybackState().isSuccess)

        val (airCatSource, airCatItem) = exerciseAirCat(
            authClient, anchor, identity, pin,
        )
        val controlGap = exerciseControl(authClient, airCatItem.remoteTrackId)
        if (lab.getProperty("michi071.control.output.required") == "true") {
            assertNull(
                "frozen lab requires a selected output; control returned $controlGap",
                controlGap,
            )
        } else {
            assertTrue(
                "the lab must converge playback or report the exact missing output",
                controlGap == null || controlGap == "NO_OUTPUT_SELECTED",
            )
        }
        exerciseSse(authClient, url, token, caPath, identity.michiId)

        // MM14: exerciseSse revoked the member and observed the SSE stream
        // close. The same token must not keep authorizing protected Home/AirCat.
        val afterRevokeHome = authClient.getPlaybackState()
        assertTrue(afterRevokeHome.toString(), afterRevokeHome.isFailure)
        val afterRevokeAirCat = airCatSource.streamTrackRange(
            airCatItem.remoteTrackId, ByteArrayOutputStream(), 0, null, 64 * 1024,
        )
        assertTrue(afterRevokeAirCat.toString(), afterRevokeAirCat.isFailure)
        airCatSource.close()
        val afterRevoke = authClient.getPlaybackState()
        assertTrue(afterRevoke.isFailure)
        assertTrue(
            afterRevoke.exceptionOrNull().toString(),
            afterRevoke.exceptionOrNull() is org.michimusic.link.errors.LinkException.Unauthorized ||
                afterRevoke.exceptionOrNull() is org.michimusic.link.errors.LinkException.Forbidden ||
                afterRevoke.exceptionOrNull() is org.michimusic.link.errors.LinkException.MemberRevoked ||
                (afterRevoke.exceptionOrNull() as? org.michimusic.link.errors.LinkException.ServerError)
                    ?.code == "INVALID_TOKEN",
        )
        authClient.close()
    }

    private suspend fun exerciseSse(
        client: LinkClient,
        url: String,
        token: String,
        caPath: String,
        michiId: String,
    ): ServerEvent {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val eventClient = client.createEventClient()
        val connected = CompletableDeferred<Unit>()
        val received = CompletableDeferred<ServerEvent>()
        val collector = scope.launch {
            launch {
                eventClient.connectionState.first { it == EventConnectionState.CONNECTED }
                connected.complete(Unit)
            }
            eventClient.events.collect { event ->
                if (event.type == "scan_start" || event.type == "scan_done") {
                    received.complete(event)
                }
            }
        }
        try {
            eventClient.connect(scope)
            withTimeout(15_000) { connected.await() }
            adminRequest(
                url = "$url/api/v1/library/scan",
                token = token,
                caPath = caPath,
                body = "{}",
            )
            val event = withTimeout(15_000) { received.await() }
            // Revocation must close the authenticated SSE stream, not leave a
            // stale CONNECTED channel consuming events for a revoked member.
            revoke(url, token, michiId, caPath)
            withTimeout(15_000) {
                eventClient.connectionState.first {
                    it == EventConnectionState.ERROR ||
                        it == EventConnectionState.DISCONNECTED
                }
            }
            return event
        } finally {
            eventClient.disconnect()
            collector.cancel()
            scope.cancel()
        }
    }

    private suspend fun exerciseControl(client: LinkClient, trackId: String): String? {
        val before = client.getPlaybackState().getOrThrow()
        assertTrue(before.effectiveState.isNotBlank())

        client.addQueueItems(listOf(trackId)).getOrThrow()
        val play = client.sendPlayTrack(trackId, 0)
        val playError = play.exceptionOrNull()
        if (playError is org.michimusic.link.errors.LinkException.ServerError &&
            playError.code == "NO_OUTPUT_SELECTED"
        ) {
            // The lab has no paired output target. Verify the honest refusal and
            // the output-independent volume/stop contract instead of pretending
            // that playback control converged.
            client.sendSetVolume(35).getOrThrow()
            val volume = awaitPlaybackState(client) { it.effectiveVolume == 35 }
            assertEquals(35, volume.effectiveVolume)
            client.sendPlaybackCommand("stop").getOrThrow()
            return playError.code
        }
        play.getOrThrow()
        val playing = awaitPlaybackState(client) { it.effectiveTrackId == trackId }
        assertEquals(trackId, playing.effectiveTrackId)

        client.sendPlaybackCommand("pause").getOrThrow()
        awaitPlaybackState(client) {
            it.effectiveState == "paused" || it.effectiveState == "stopped"
        }
        client.sendResume().getOrThrow()
        client.sendSeek(1_000).getOrThrow()
        client.sendSetVolume(35).getOrThrow()
        assertEquals(35, awaitPlaybackState(client) { it.effectiveVolume == 35 }.effectiveVolume)
        val queue = client.getQueue().getOrThrow()
        assertTrue("queue is empty after play", queue.tracks.isNotEmpty())
        assertEquals(trackId, queue.currentTrackId)
        assertTrue(queue.queueVersion > 0)
        client.sendPlaybackCommand("stop").getOrThrow()
        awaitPlaybackState(client) { it.effectiveState == "stopped" }
        return null
    }

    private suspend fun awaitPlaybackState(
        client: LinkClient,
        predicate: (PlaybackStateDto) -> Boolean,
    ): PlaybackStateDto {
        repeat(40) {
            val state = client.getPlaybackState().getOrThrow()
            if (predicate(state)) return state
            delay(250)
        }
        return client.getPlaybackState().getOrThrow()
    }

    private suspend fun exerciseAirCat(
        client: LinkClient,
        anchor: AirCatHomeAnchor,
        identity: TestSigner,
        pin: String,
    ): Pair<PinnedOriginalFileSource, AirCatManifestItem> {
        val catalog = client.fetchAirCatManifest().getOrThrow()
        assertTrue("AirCat catalog is empty", catalog.tracks.isNotEmpty())
        val items = catalog.tracks.map { track ->
            AirCatManifestItem(
                logicalTrackId = track.effectiveAirCatLogicalId,
                remoteTrackId = track.effectiveAirCatRemoteId,
                title = track.title,
                artist = track.artist,
                album = track.album,
                format = track.format,
                size = track.size,
                sha256 = track.checksum!!,
            )
        }
        val total = items.sumOf { it.size }
        assertEquals(catalog.tracks.size, catalog.totalTracks)
        assertEquals(total, catalog.totalSize)
        val manifest = AirCatManifest(
            transferId = UUID.randomUUID().toString(),
            sourceDeviceId = catalog.deviceId,
            totalTracks = items.size,
            totalBytes = total,
            items = items,
        )
        val intent = TransferIntent(
            transferId = manifest.transferId,
            sourceMichiId = anchor.sourceMichiId,
            destinationMichiId = identity.michiId,
            sourceLibraryId = "lab-source",
            destinationLibraryId = "lab-destination",
            expiresAt = System.currentTimeMillis() + 600_000L,
        )
        val request = AirCatGrantRequest.create(intent, manifest)
        val requestJson = Json.encodeToString(request)
        val grantJson = client.requestAirCatAuthorization(requestJson).getOrThrow()
        val replay = client.requestAirCatAuthorization(requestJson)
        assertTrue("duplicate authorize must be refused", replay.isFailure)
        val json = Json { ignoreUnknownKeys = true }
        val grant = json.decodeFromString<AirCatSignedGrant>(grantJson)
        val provider = object : AirCatHomeAuthorityProvider {
            override fun anchorFor(homeId: String): AirCatHomeAnchor? =
                anchor.takeIf { it.homeId == homeId }

            override fun anchorForSource(sourceMichiId: String): AirCatHomeAnchor? =
                anchor.takeIf { it.sourceMichiId == sourceMichiId }
        }
        // The authorize request carries the challenge separately; the signed
        // grant must answer exactly that nonce.
        val verifiedIntent = intent.copy(
            authorizationNonceBase64Url = request.clientNonceBase64Url,
        )
        val verified = AirCatSignedGrantSecurity(provider)
            .verify(verifiedIntent, manifest, grant, System.currentTimeMillis()).getOrThrow()
        assertEquals(manifest.transferId, verified.transferId)
        assertEquals(pin, verified.tlsPin)

        val grantHeader = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.encodeToString(grant).toByteArray(Charsets.UTF_8))
        val source = client.pinnedOriginalFileSource(anchor.tlsSpkiSha256, grantHeader) {
            client.isHomeSessionValid()
        }
        for (item in items) {
            val out = ByteArrayOutputStream()
            source.streamTrackRange(
                item.remoteTrackId, out, 0, null, 64 * 1024,
            ).getOrThrow()
            assertEquals(item.size, out.size().toLong())
            val digest = MessageDigest.getInstance("SHA-256").digest(out.toByteArray())
            val hex = digest.joinToString("") { "%02x".format(it) }
            assertEquals(item.sha256.lowercase(), hex)
        }
        return source to items.first()
    }

    private fun labClient(
        baseUrl: String,
        pin: String,
        clientId: String,
        caPath: String,
    ): LinkClient {
        val ca = FileInputStream(caPath).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", ca)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(trust) }
        val ssl = SSLContext.getInstance("TLS").apply {
            init(null, tmf.trustManagers, SecureRandom())
        }
        val http = HttpClient(OkHttp) {
            engine {
                config {
                    sslSocketFactory(
                        ssl.socketFactory,
                        tmf.trustManagers.first() as X509TrustManager,
                    )
                    certificatePinner(
                        CertificatePinner.Builder().add(URL(baseUrl).host, pin).build(),
                    )
                }
            }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        return LinkClient.createForTest(
            baseUrl = baseUrl,
            clientDeviceId = clientId,
            httpClient = http,
            assumePinnedAirCatForTest = true,
        ).also {
            it.homeAnchorRequired = true
            it.pinnedServerMichiId = lab.getProperty("michi071.home.sourceMichiId").orEmpty()
        }
    }

    private fun approve(url: String, token: String, requestId: String, caPath: String) {
        adminRequest(
            url = "$url/api/v1/home/enrollment/$requestId/approve",
            token = token,
            caPath = caPath,
            body = "{}",
        )
    }

    private fun revoke(url: String, token: String, michiId: String, caPath: String) {
        adminRequest(
            url = "$url/api/v1/home/revoke",
            token = token,
            caPath = caPath,
            body = """{"device_michi_id":"$michiId"}""",
        )
    }

    private fun adminRequest(url: String, token: String, caPath: String, body: String) {
        val ca = FileInputStream(caPath).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", ca)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(trust) }
        val ssl = SSLContext.getInstance("TLS").apply {
            init(null, tmf.trustManagers, SecureRandom())
        }
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.sslSocketFactory = ssl.socketFactory
        connection.hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        connection.requestMethod = "POST"
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.doOutput = true
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.outputStream.use { it.write(body.toByteArray()) }
        val code = connection.responseCode
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        check(code in 200..299) { "admin request failed $code: $text" }
    }

    private class TestSigner : MichiSigner {
        private val privateKey: Ed25519PrivateKeyParameters
        private val publicKey: Ed25519PublicKeyParameters
        override val publicKeyBase64Url: String
        override val michiId: String

        init {
            val generator = Ed25519KeyPairGenerator().apply {
                init(Ed25519KeyGenerationParameters(SecureRandom()))
            }
            val pair = generator.generateKeyPair()
            privateKey = pair.private as Ed25519PrivateKeyParameters
            publicKey = pair.public as Ed25519PublicKeyParameters
            publicKeyBase64Url = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(publicKey.encoded)
            michiId = org.michimusic.link.home.MichiIdentityHash
                .deriveMichiId(publicKeyBase64Url)
                ?: error("could not derive test michi id")
        }

        override fun signCanonicalPayload(payload: ByteArray): String {
            val signer = Ed25519Signer().apply {
                init(true, privateKey)
                update(payload, 0, payload.size)
            }
            return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(signer.generateSignature())
        }
    }

    private class InMemoryMembershipStore : HomeMembershipPersistence {
        private val pending = mutableMapOf<String, HomeMembershipStore.PendingEnrollment>()
        private val memberships = mutableMapOf<String, HomeMembershipStore.MembershipRecord>()
        override fun savePending(pending: HomeMembershipStore.PendingEnrollment): Boolean {
            this.pending[pending.homeId] = pending
            return true
        }
        override fun savePendingAndResetOutcome(
            pending: HomeMembershipStore.PendingEnrollment,
        ): Boolean = savePending(pending)
        override fun loadPending(homeId: String) = pending[homeId]
        override fun clearPending(homeId: String): Boolean {
            pending.remove(homeId)
            return true
        }
        override fun clearPendingIf(homeId: String, expectedRequestId: String): Boolean {
            val current = pending[homeId] ?: return false
            if (current.requestId != expectedRequestId) return false
            pending.remove(homeId)
            return true
        }
        override fun saveMembership(record: HomeMembershipStore.MembershipRecord): Boolean {
            memberships[record.homeId] = record
            return true
        }
        override fun saveMembershipIf(
            homeId: String,
            expectedRequestId: String,
            record: HomeMembershipStore.MembershipRecord,
        ): MembershipWriteResult = synchronized(this) {
            val plan = planMembershipApproval(
                homeId, expectedRequestId, record,
                pending[homeId], memberships[homeId], null,
            )
            if (plan.result != MembershipWriteResult.SAVED) return@synchronized plan.result
            memberships[homeId] = record
            if (plan.clearPending) pending.remove(homeId)
            MembershipWriteResult.SAVED
        }
        override fun saveTerminalEnrollmentIf(
            homeId: String,
            expectedRequestId: String,
            outcome: HomeMembershipStore.LastEnrollmentOutcome,
        ): MembershipWriteResult = synchronized(this) {
            val plan = planTerminalEnrollment(
                homeId, expectedRequestId, outcome,
                pending[homeId], memberships[homeId], null,
            )
            if (plan.result != MembershipWriteResult.SAVED) return@synchronized plan.result
            if (plan.clearPending) pending.remove(homeId)
            MembershipWriteResult.SAVED
        }
        override fun loadMembership(homeId: String) = memberships[homeId]
        override fun readMembershipState(homeId: String): MembershipRead =
            memberships[homeId]?.let { MembershipRead.Found(it) } ?: MembershipRead.Absent
        override fun clearMembership(homeId: String): Boolean {
            memberships.remove(homeId)
            return true
        }

        override fun clearMembershipIf(
            homeId: String,
            expected: org.michimusic.link.home.HomeMembershipDto,
        ): MembershipClearResult = synchronized(this) {
            val current = memberships[homeId]
            when {
                current == null -> MembershipClearResult.CLEARED
                current.membership != expected -> MembershipClearResult.SUPERSEDED
                else -> {
                    memberships.remove(homeId)
                    MembershipClearResult.CLEARED
                }
            }
        }
    }
}
