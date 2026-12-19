package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.ByteArrayOutputStream
import okhttp3.CertificatePinner
import java.net.URI
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.readAvailable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.decodeFromString
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.michimusic.link.dto.AlbumDetailDto
import org.michimusic.link.dto.AlbumDto
import org.michimusic.link.dto.ArtistDetailDto
import org.michimusic.link.dto.ArtistDto
import org.michimusic.link.dto.BookmarkDto
import org.michimusic.link.dto.BookmarkUpsertRequest
import org.michimusic.link.dto.DeviceRevokeRequest
import org.michimusic.link.dto.EndpointIdentityProofRequest
import org.michimusic.link.dto.EndpointIdentityProofResponse
import org.michimusic.link.dto.HistoryResponse
import org.michimusic.link.dto.LibraryResponseDto
import org.michimusic.link.dto.ListResponse
import org.michimusic.link.dto.ManifestTrackDto
import org.michimusic.link.dto.LegacyPairConfirmResponseDto
import org.michimusic.link.dto.LegacyPairStartResponseDto
import org.michimusic.link.dto.PairConfirmRequestDto
import org.michimusic.link.dto.PairConfirmResponseDto
import org.michimusic.link.dto.PairStartRequestDto
import org.michimusic.link.dto.PairStartResponseDto
import org.michimusic.link.dto.PlaybackControlRequestDto
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.UI9PlaybackFieldEvidence
import org.michimusic.link.dto.PlaylistCreateRequest
import org.michimusic.link.dto.PlaylistDetailDto
import org.michimusic.link.dto.PlaylistTracksUpdateRequest
import org.michimusic.link.dto.PlaylistUpdateRequest
import org.michimusic.link.dto.QrClaimRequest
import org.michimusic.link.dto.QrClaimResponse
import org.michimusic.link.dto.QrPairingRequest
import org.michimusic.link.dto.QrPairingResponse
import org.michimusic.link.dto.QueueDto
import org.michimusic.link.dto.QueueAddRequestDto
import org.michimusic.link.dto.QueueAddResponseDto
import org.michimusic.link.dto.QueueJumpRequestDto
import org.michimusic.link.dto.QueueRepeatRequestDto
import org.michimusic.link.dto.QueueRepeatResponseDto
import org.michimusic.link.dto.QueueReorderRequest
import org.michimusic.link.dto.QueueSaveRequest
import org.michimusic.link.dto.QueueShuffleRequestDto
import org.michimusic.link.dto.QueueShuffleResponseDto
import org.michimusic.link.dto.QueueTransferRequest
import org.michimusic.link.dto.QueueTransferResponse
import org.michimusic.link.dto.RateRequest
import org.michimusic.link.dto.RateResponse
import org.michimusic.link.dto.ReceiverDto
import org.michimusic.link.dto.ReceiverHeartbeatRequest
import org.michimusic.link.dto.ReceiverHeartbeatResponse
import org.michimusic.link.dto.ReceiverSessionCreateRequest
import org.michimusic.link.dto.ReceiverSessionCreateResponse
import org.michimusic.link.dto.ReceiverSessionPatchRequest
import org.michimusic.link.dto.ReceiverSessionRequest
import org.michimusic.link.dto.ReceiverSessionStateDto
import org.michimusic.link.dto.ReceiverVolumeRequest
import org.michimusic.link.dto.RoomCreateRequest
import org.michimusic.link.dto.RoomDto
import org.michimusic.link.dto.RoomPlayRequest
import org.michimusic.link.dto.SavedQueueDto
import org.michimusic.link.dto.SearchResponseDto
import org.michimusic.link.dto.ServerInfoDto
import org.michimusic.link.dto.StarResponse
import org.michimusic.link.dto.StarredListResponse
import org.michimusic.link.dto.SyncManifestDto
import org.michimusic.link.dto.SyncStateEntry
import org.michimusic.link.dto.TokenRefreshRequestDto
import org.michimusic.link.dto.TokenRefreshResponseDto
import org.michimusic.link.dto.TrackBulkRequest
import org.michimusic.link.dto.TrackBulkResponse
import org.michimusic.link.dto.TrackListResponseDto
import org.michimusic.link.dto.TrackResponseDto
import org.michimusic.link.errors.LinkException
import org.michimusic.link.errors.LinkErrorResponse
import java.io.OutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.michimusic.link.port.RemoteFileSource
import org.michimusic.link.port.PinnedOriginalFileSource
import org.michimusic.link.home.HomeAuthSessionRequestDto
import org.michimusic.link.home.HomeAuthSessionResponseDto
import org.michimusic.link.home.HomeDeviceAuthChallengeRequestDto
import org.michimusic.link.home.HomeDeviceAuthChallengeResponseDto
import org.michimusic.link.home.HomeEnrollmentChallengeRequestDto
import org.michimusic.link.home.HomeEnrollmentChallengeResponseDto
import org.michimusic.link.home.HomeEnrollmentRequestDto
import org.michimusic.link.home.HomeEnrollmentRequestResponseDto
import org.michimusic.link.home.HomeEnrollmentStatusResponseDto

/**
 * Test-only API marker. Production code must never opt in; accidental use is a
 * compile error. The pinned AirCat transport remains private and production
 * builds still create the real OkHttp pinner below.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Test-only LinkClient factory; production must use the pinned production path",
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.PROPERTY,
)
annotation class MichiTestOnly

class LinkClient(
    baseUrl: String,
    @Volatile var sessionToken: String = "",
    @Volatile var deviceToken: String = "",
    @Volatile var clientDeviceId: String = "",
    @Volatile var pairedClientDeviceId: String = "",
) : RemoteFileSource {
    internal constructor(
        baseUrl: String,
        sessionToken: String,
        deviceToken: String,
        clientDeviceId: String,
        httpClient: HttpClient,
    ) : this(baseUrl, sessionToken, deviceToken, clientDeviceId, "") {
        this.client = httpClient
        this.ownsClient = false
    }

    val baseUrl: String = LinkClientConfig.normalizeBaseUrl(baseUrl)
    @Volatile var tokenRefreshSupported: Boolean? = null
    @Volatile var currentReceiverSessionToken: String? = null
        private set

    /** Test seam: the only writer outside this class's locked transitions. */
    internal fun installReceiverSessionTokenForTest(token: String?) {
        synchronized(receiverSessionLock) { currentReceiverSessionToken = token }
    }
    /**
     * MIM-06: a `michi_home_*` token is a DIFFERENT authority from a legacy
     * `SERVER_CODE` device token. It lives only in memory, only after the
     * server membership + server signature were verified by the caller.
     */
    @Volatile private var homeSessionToken: String = ""
    @Volatile private var homeSessionExpiresAtMillis: Long = 0L
    @Volatile private var homeSessionHomeId: String = ""
    @Volatile private var homeSessionServerMichiId: String = ""
    @Volatile private var homeSessionClientMichiId: String = ""
    @Volatile private var homeSessionOrigin: String = ""
    @Volatile private var homeSessionSpkiSha256: String = ""
    /**
     * MIM04-06: set for a client created from a Home anchor. Such a client may
     * NEVER fall back to a legacy SERVER_CODE token for Home-capable verbs.
     */
    @Volatile var homeAnchorRequired: Boolean = false
    /** Pinned server identity from the registry/anchor; empty means not pinned. */
    @Volatile var pinnedServerMichiId: String = ""
    /** MIM05-07: derived transports must not outlive the main Home lease. */
    @Volatile private var homeLeaseGuard: (() -> Boolean)? = null
    private val json = Json { ignoreUnknownKeys = true }
    private var ownsClient = true
    private val closed = AtomicBoolean(false)
    // KR-28: every EventClient owns reconnect/connection jobs. Closing the
    // transport must cancel them, not only reject new SSE creation.
    private val liveEventClients = ConcurrentHashMap.newKeySet<EventClient>()
    // K07: owned receiver creations are admitted by a monotonically increasing
    // claim; a late response can never install over a newer session.
    private val receiverSessionClaim = java.util.concurrent.atomic.AtomicLong(0L)
    private val receiverSessionLock = Any()
    private var pinnedAirCatMetadata = false
    /**
     * Test-only transport for the pinned raw-file phase. Production always
     * creates a fresh OkHttp engine below; lab JVM tests need the same private
     * CA trust they configured for the metadata client.
     */
    private var testPinnedHttpClient: HttpClient? = null

    // A25: a dedicated HTTP client derived from the same engine/configuration but
    // WITHOUT redirects. No redirect may forward a bearer before validation.
    // Lazy: playback/normal Link control pay zero additional resources.
    private val lazyRawClient = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        client.config { followRedirects = false }
    }
    private val originalBytesHttpClient: HttpClient get() = lazyRawClient.value
    /**
     * D06: the SSE transport carries the Home bearer, so it uses a derived
     * client that never follows redirects. `config` shares the engine and does
     * not transfer engine ownership, so closing this client is safe.
     */
    private val lazyEventClient = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        check(!closed.get()) { "El transporte ya fue cerrado" }
        client.config { followRedirects = false }
    }

    private var client: HttpClient = HttpClient {
        // Authenticated API calls fail closed on redirects; a bearer must never
        // follow an unvalidated Location to another origin or scheme.
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 8_000
            requestTimeoutMillis = 30_000
            socketTimeoutMillis = 30_000
        }
        install(ContentNegotiation) {
            json(json)
        }
    }

    companion object {
        @MichiTestOnly
        @JvmSynthetic
        fun createForTest(
            baseUrl: String,
            sessionToken: String = "",
            deviceToken: String = "",
            clientDeviceId: String = "",
            httpClient: HttpClient,
            assumePinnedAirCatForTest: Boolean = false,
        ): LinkClient = LinkClient(baseUrl, sessionToken, deviceToken, clientDeviceId, httpClient).also {
            // Only tests use this seam; production obtains the attestation from
            // pinnedAirCatSession and an actual OkHttp pinner.
            it.pinnedAirCatMetadata = assumePinnedAirCatForTest
            it.testPinnedHttpClient = if (assumePinnedAirCatForTest) {
                httpClient.config { followRedirects = false }
            } else {
                null
            }
        }
    }

    val isAuthenticated: Boolean get() = hasLegacyCredential || isHomeSessionValid()

    private val hasLegacyCredential: Boolean
        get() = sessionToken.isNotEmpty() || deviceToken.isNotEmpty()

    fun createEventClient(
        token: String = "",
        tokenProviderOverride: (() -> String)? = null,
    ): EventClient {
        check(!closed.get()) { "El transporte ya fue cerrado" }
        // MIM04-06/09: a Home-anchored transport never downgrades its SSE bearer
        // to a legacy token. The provider re-reads the current lease on reconnect.
        val legacyFallback = if (homeAnchorRequired) "" else deviceToken.ifEmpty { sessionToken }
        return EventClient(
            baseUrl = baseUrl,
            token = token.ifBlank { homeSessionBearer() ?: legacyFallback },
            clientDeviceId = clientDeviceId,
            client = lazyEventClient.value,
            tokenProvider = tokenProviderOverride
                ?: {
                    homeSessionBearer()
                        ?: if (homeAnchorRequired) "" else deviceToken.ifEmpty { sessionToken }
                },
        ).also { liveEventClients.add(it) }
    }

    // --- Michi Home membership enrollment + mutual authentication (MIM-05/06) ---

    /**
     * Home enrollment, membership and session calls may only run over HTTPS with
     * an SPKI pin obtained from an operator-confirmed administrative QR. Discovery,
     * `/server/info` or a legacy token can never satisfy this gate.
     */
    private fun homeTransportRefusal(): String? = when {
        !baseUrl.startsWith("https://") -> "HOME_HTTPS_REQUIRED"
        !pinnedAirCatMetadata -> "HOME_TLS_PIN_REQUIRED"
        else -> null
    }

    fun isHomeSessionValid(nowMillis: Long = System.currentTimeMillis()): Boolean =
        homeSessionToken.startsWith("michi_home_") &&
            homeSessionToken.length in 16..512 &&
            homeSessionHomeId.isNotBlank() &&
            homeSessionServerMichiId.isNotBlank() &&
            homeSessionClientMichiId.isNotBlank() &&
            homeSessionOrigin == baseUrl &&
            baseUrl.startsWith("https://") &&
            (pinnedServerMichiId.isBlank() || pinnedServerMichiId == homeSessionServerMichiId) &&
            homeSessionExpiresAtMillis > nowMillis

    val homeSessionHome: String get() = homeSessionHomeId
    val homeSessionServer: String get() = homeSessionServerMichiId
    val homeSessionClient: String get() = homeSessionClientMichiId
    val homeSessionTrustOrigin: String get() = homeSessionOrigin
    val homeSessionTrustSpki: String get() = homeSessionSpkiSha256

    /** Bearer for an SSE/auxiliary transport; null when the Home session expired. */
    fun homeSessionBearer(nowMillis: Long = System.currentTimeMillis()): String? =
        homeSessionToken.takeIf { isHomeSessionValid(nowMillis) }

    /**
     * MIM-07: installs a session ONLY through the unforgeable proof produced by
     * [HomeServerSessionVerifier]. A prefix or a caller-supplied String is not
     * enough; the verifier has already checked membership and server signature.
     */
    fun acceptVerifiedHomeSession(
        verified: org.michimusic.link.home.VerifiedHomeSession,
        nowMillis: Long = System.currentTimeMillis(),
        trustSpkiSha256: String = "",
    ) {
        require(baseUrl.startsWith("https://")) { "HOME_HTTPS_REQUIRED" }
        require(!homeAnchorRequired || pinnedAirCatMetadata) { "HOME_TLS_PIN_REQUIRED" }
        require(verified.sessionToken.startsWith("michi_home_") &&
            verified.sessionToken.length in 16..512) { "HOME_SESSION_TOKEN_INVALID" }
        require(verified.expiresInSeconds in 1..86_400) { "HOME_SESSION_TTL_INVALID" }
        require(verified.homeId.isNotBlank() &&
            verified.serverMichiId.isNotBlank() &&
            verified.clientMichiId.isNotBlank()) { "HOME_SESSION_CONTEXT_INVALID" }
        require(pinnedServerMichiId.isBlank() || pinnedServerMichiId == verified.serverMichiId) {
            "HOME_SERVER_MISMATCH"
        }
        homeSessionToken = verified.sessionToken
        homeSessionExpiresAtMillis = nowMillis + verified.expiresInSeconds * 1_000
        homeSessionHomeId = verified.homeId
        homeSessionServerMichiId = verified.serverMichiId
        homeSessionClientMichiId = verified.clientMichiId
        homeSessionOrigin = baseUrl
        homeSessionSpkiSha256 = trustSpkiSha256
    }

    /** MIM04-07: the pinned metadata transport must carry the verified Home lease. */
    internal fun importVerifiedHomeSessionFrom(source: LinkClient): Boolean {
        if (!source.isHomeSessionValid() || source.baseUrl != baseUrl) return false
        if (source.homeSessionServerMichiId.isBlank() || source.homeSessionClientMichiId.isBlank()) {
            return false
        }
        if (pinnedServerMichiId.isNotBlank() &&
            pinnedServerMichiId != source.homeSessionServerMichiId
        ) return false
        if (clientDeviceId.isNotBlank() &&
            clientDeviceId != source.homeSessionClientMichiId
        ) return false
        if (source.homeSessionSpkiSha256.isBlank()) return false
        homeSessionToken = source.homeSessionToken
        homeSessionExpiresAtMillis = source.homeSessionExpiresAtMillis
        homeSessionHomeId = source.homeSessionHomeId
        homeSessionServerMichiId = source.homeSessionServerMichiId
        homeSessionClientMichiId = source.homeSessionClientMichiId
        homeSessionOrigin = source.homeSessionOrigin
        homeSessionSpkiSha256 = source.homeSessionSpkiSha256
        return true
    }

    fun clearHomeSession() {
        homeSessionToken = ""
        homeSessionExpiresAtMillis = 0L
        homeSessionHomeId = ""
        homeSessionServerMichiId = ""
        homeSessionClientMichiId = ""
        homeSessionOrigin = ""
        homeSessionSpkiSha256 = ""
    }

    private fun homeAuthHeader(): String = "Bearer $homeSessionToken"

    /**
     * MIM04-06: explicit authority selection. HOME_SESSION fails closed for a
     * Home-anchored client (no legacy fallback); a legacy-only client keeps its
     * segregated device token. Home material is never attached to cleartext.
     */
    internal fun authorizationFor(policy: MichiAuthPolicy): AuthAttachment {
        fun legacy(): AuthAttachment =
            if (hasLegacyCredential) AuthAttachment.Bearer("Bearer ${deviceToken.ifEmpty { sessionToken }}")
            else AuthAttachment.None
        return when (policy) {
            MichiAuthPolicy.PUBLIC -> AuthAttachment.None
            MichiAuthPolicy.ADMIN, MichiAuthPolicy.LEGACY_DEVICE ->
                if (homeAnchorRequired) AuthAttachment.Refused(LinkException.TlsRequired)
                else legacy()
            MichiAuthPolicy.HOME_ONLY -> when {
                homeLeaseGuard?.invoke() == false -> AuthAttachment.Refused(LinkException.HomeSessionRequired)
                !baseUrl.startsWith("https://") -> AuthAttachment.Refused(LinkException.TlsRequired)
                !isHomeSessionValid() -> AuthAttachment.Refused(LinkException.HomeSessionRequired)
                else -> AuthAttachment.Bearer(homeAuthHeader())
            }
            MichiAuthPolicy.HOME_SESSION -> {
                val homeContext = homeAnchorRequired || homeSessionToken.isNotEmpty()
                when {
                    homeContext && homeLeaseGuard?.invoke() == false ->
                        AuthAttachment.Refused(LinkException.HomeSessionRequired)
                    !homeContext -> legacy()
                    !baseUrl.startsWith("https://") ->
                        AuthAttachment.Refused(LinkException.TlsRequired)
                    !isHomeSessionValid() ->
                        AuthAttachment.Refused(LinkException.HomeSessionRequired)
                    else -> AuthAttachment.Bearer(homeAuthHeader())
                }
            }
        }
    }

    private fun io.ktor.client.request.HttpRequestBuilder.michiAuthorization(policy: MichiAuthPolicy) {
        when (val attachment = authorizationFor(policy)) {
            is AuthAttachment.Bearer -> header("Authorization", attachment.header)
            is AuthAttachment.Refused -> throw attachment.error
            AuthAttachment.None -> Unit
        }
    }

    suspend fun homeEnrollmentChallenge(
        request: HomeEnrollmentChallengeRequestDto,
    ): Result<HomeEnrollmentChallengeResponseDto> = withContext(Dispatchers.IO) {
        homeTransportRefusal()?.let { return@withContext Result.failure(IllegalStateException(it)) }
        try {
            val response = client.post("$baseUrl/api/v1/home/enrollment/challenge") {
                contentType(ContentType.Application.Json)
                header("X-Michi-Device-Id", request.clientMichiId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun homeEnrollmentRequest(
        request: HomeEnrollmentRequestDto,
    ): Result<HomeEnrollmentRequestResponseDto> = withContext(Dispatchers.IO) {
        homeTransportRefusal()?.let { return@withContext Result.failure(IllegalStateException(it)) }
        try {
            val response = client.post("$baseUrl/api/v1/home/enrollment/request") {
                contentType(ContentType.Application.Json)
                header("X-Michi-Device-Id", request.clientMichiId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun homeEnrollmentStatus(
        requestId: String,
        claimToken: String,
    ): Result<HomeEnrollmentStatusResponseDto> = withContext(Dispatchers.IO) {
        homeTransportRefusal()?.let { return@withContext Result.failure(IllegalStateException(it)) }
        try {
            val response = client.get("$baseUrl/api/v1/home/enrollment/${encodePathSegment(requestId)}/status") {
                header("X-Michi-Enrollment-Claim", claimToken)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun homeAuthChallenge(
        request: HomeDeviceAuthChallengeRequestDto,
    ): Result<HomeDeviceAuthChallengeResponseDto> = withContext(Dispatchers.IO) {
        homeTransportRefusal()?.let { return@withContext Result.failure(IllegalStateException(it)) }
        try {
            val response = client.post("$baseUrl/api/v1/auth/challenge") {
                contentType(ContentType.Application.Json)
                header("X-Michi-Device-Id", request.clientMichiId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun homeAuthSession(
        request: HomeAuthSessionRequestDto,
    ): Result<HomeAuthSessionResponseDto> = withContext(Dispatchers.IO) {
        homeTransportRefusal()?.let { return@withContext Result.failure(IllegalStateException(it)) }
        try {
            val response = client.post("$baseUrl/api/v1/auth/session") {
                contentType(ContentType.Application.Json)
                header("X-Michi-Device-Id", request.clientMichiId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Home-authenticated read for commands/state that reject legacy tokens. */
    suspend fun homeAuthenticatedGet(path: String): Result<String> = withContext(Dispatchers.IO) {
        homeTransportRefusal()?.let { return@withContext Result.failure(IllegalStateException(it)) }
        if (!isHomeSessionValid()) return@withContext Result.failure(LinkException.HomeSessionRequired)
        try {
            val response = client.get("$baseUrl$path") {
                header("Authorization", homeAuthHeader())
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.bodyAsText())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun encodeQueryValue(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun encodePathSegment(value: String): String =
        encodeQueryValue(value).replace("+", "%20")

    private fun effectiveDeviceId(): String = pairedClientDeviceId.ifEmpty { clientDeviceId }

    private suspend fun httpGet(url: String): HttpResponse = withContext(Dispatchers.IO) {
        client.get(url) {
            michiAuthorization(MichiAuthPolicy.HOME_SESSION)
            val devId = effectiveDeviceId()
            if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
        }
    }

    private fun parseErrorOrNull(body: String?): LinkException? {
        if (body.isNullOrBlank()) return null
        val err = runCatching { json.decodeFromString<LinkErrorResponse>(body) }.getOrNull()
        val detail = err?.error ?: return null
        return when (detail.code) {
            "UNAUTHORIZED", "INVALID_TOKEN" -> LinkException.Unauthorized
            "FORBIDDEN" -> LinkException.Forbidden
            "TOKEN_REVOKED", "MEMBER_REVOKED" -> LinkException.MemberRevoked
            "NOT_IMPLEMENTED" -> LinkException.NotImplemented
            "PAIRING_REQUIRED" -> LinkException.PairingRequired
            "HOME_SESSION_REQUIRED" -> LinkException.HomeSessionRequired
            "TLS_REQUIRED" -> LinkException.TlsRequired
            "REVOCATION_STORE_UNAVAILABLE" -> LinkException.RevocationStoreUnavailable
            "QUEUE_DEGRADED" -> LinkException.QueueDegraded(detail.message)
            "SERVER_BOOT_MISMATCH" -> {
                val d = detail.details?.jsonObject
                LinkException.ServerBootMismatch(
                    d?.get("expected_server_boot_id")?.jsonPrimitive?.content.orEmpty(),
                    d?.get("actual_server_boot_id")?.jsonPrimitive?.content.orEmpty(),
                )
            }
            "QUEUE_ID_MISMATCH" -> {
                val d = detail.details?.jsonObject
                LinkException.QueueIdMismatch(
                    d?.get("expected_queue_id")?.jsonPrimitive?.content.orEmpty(),
                    d?.get("actual_queue_id")?.jsonPrimitive?.content.orEmpty(),
                )
            }
            "QUEUE_VERSION_CONFLICT" -> {
                val d = detail.details?.jsonObject
                LinkException.QueueVersionConflict(
                    d?.get("expected_queue_version")?.jsonPrimitive?.longOrNull ?: -1L,
                    d?.get("actual_queue_version")?.jsonPrimitive?.longOrNull ?: -1L,
                )
            }
            "QUEUE_ITEM_NOT_FOUND", "TRACK_NOT_FOUND" -> LinkException.QueueItemNotFound
            "CONFLICTING_SELECTORS" -> LinkException.ConflictingSelectors
            "IDENTITY_MISMATCH", "BAD_SIGNATURE", "UNTRUSTED_MEMBER", "HOME_ID_MISMATCH" ->
                LinkException.MembershipRejected(detail.code, detail.message)
            else -> LinkException.ServerError(detail.code, detail.message)
        }
    }

    private fun parseError(body: String): LinkException =
        parseErrorOrNull(body) ?: LinkException.ServerError("UNKNOWN", body.take(200))

    /**
     * Reads the error envelope before mapping the HTTP status. A bare 403 is never
     * promoted to "revoked": MEMBER_REVOKED, HOME_SESSION_REQUIRED and plain
     * FORBIDDEN require different client recovery.
     */
    internal suspend fun HttpResponse.errorOrNull(): LinkException? {
        if (status.value < 400) return null
        val body = runCatching { bodyAsText() }.getOrNull()
        if (status.value == 429) {
            val retryAfter = headers["Retry-After"]?.trim()?.toLongOrNull()
            val detail = parseErrorOrNull(body)
            return LinkException.RateLimited(
                retryAfterSeconds = retryAfter,
                message = detail?.message?.takeIf { it.isNotBlank() }
                    ?: "Demasiados intentos; esperá antes de reintentar.",
            )
        }
        return parseErrorOrNull(body) ?: status.checkError(body)
    }

    private fun HttpStatusCode.checkError(body: String? = null): LinkException? = when {
        this == HttpStatusCode.Unauthorized -> LinkException.Unauthorized
        this == HttpStatusCode.Forbidden -> LinkException.Forbidden
        this == HttpStatusCode.Conflict -> LinkException.SessionConflict
        this == HttpStatusCode.NotImplemented -> LinkException.NotImplemented
        this == HttpStatusCode.RequestedRangeNotSatisfiable -> LinkException.RangeNotSatisfiable
        value >= 400 -> body?.let { parseError(it) } ?: LinkException.ServerError("$value", "HTTP $value")
        else -> null
    }

    private suspend inline fun <reified B : Any, reified T> httpPost(
        url: String,
        body: B,
    ): Result<T> = withContext(Dispatchers.IO) {
        try {
            val response = client.post(url) {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(json.encodeToString(body))
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body<T>())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun HttpResponse.bodyOrNull(): String? = try { body() } catch (_: Exception) { null }

    /**
     * A37: bound the actual bytes received, not only the advertised Content-Length
     * or the post-allocation String.length. Called only for explicit AirCat HTTP.
     * Reading empty non-closed Ktor channels suspends instead of busy-spinning.
     */
    private suspend fun readAirCatMetadataText(response: HttpResponse, limit: Int): String {
        val lengths = response.headers.getAll("Content-Length")
        require((lengths?.size ?: 0) <= 1 &&
            AirCatMetadataBudget.contentLengthAllowed(response.headers["Content-Length"], limit)) {
            "AIRC_METADATA_CONTENT_LENGTH_REFUSED"
        }
        val budget = AirCatMetadataBudget(limit)
        val body = response.bodyAsChannel()
        val result = ByteArrayOutputStream(minOf(limit, 8192))
        val buffer = ByteArray(8192)
        while (!body.isClosedForRead) {
            val count = body.readAvailable(buffer, 0, buffer.size)
            if (count < 0) break
            if (count == 0) {
                if (!body.awaitContent(1)) break
                continue
            }
            require(budget.accept(count)) { "AIRC_METADATA_BODY_TOO_LARGE" }
            result.write(buffer, 0, count)
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val declared = response.headers["Content-Length"]?.toLongOrNull()
        require(declared == null || declared == budget.consumedBytes.toLong()) {
            "AIRC_METADATA_LENGTH_MISMATCH"
        }
        return String(result.toByteArray(), Charsets.UTF_8)
    }

    /**
     * A27 upstream integration boundary (currently NO-GO until Micro implements
     * this endpoint): called ONLY on pinnedAirCatSession, never on plain HTTP.
     * The returned grant is untrusted until the AirCat Ed25519 verifier checks it.
     */
    suspend fun requestAirCatAuthorization(requestJson: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(requestJson.toByteArray(Charsets.UTF_8).size in 1..262144) { "AIRC_GRANT_REQUEST_SIZE" }
                require(pinnedAirCatMetadata && baseUrl.startsWith("https://", ignoreCase = true)) {
                    "AIRC_TLS_PIN_REQUIRED: unpinned grant request rejected"
                }
                val response = client.post("$baseUrl/api/v1/aircat/authorize") {
                    contentType(ContentType.Application.Json)
                    michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                    val devId = effectiveDeviceId()
                    if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                    setBody(requestJson)
                }
                require(response.call.request.url.toString() == "$baseUrl/api/v1/aircat/authorize") {
                    "AIRC_AUTH_ORIGIN_CHANGED"
                }
                // Never buffer an untrusted error body or success JSON without a limit.
                // 3xx is refused before reading any response body.
                if (response.status.value in 300..399)
                    error("AIRC_AUTH_REDIRECT_REFUSED")
                if (response.status.value in 200..299) {
                    val refusal = AirCatProducerContractPolicy.refusal(
                        AirCatProducerContractPolicy.Phase.AUTHORIZE,
                        response.headers.getAll(AirCatProducerContractPolicy.HEADER),
                        response.headers.getAll("Content-Type"),
                        response.headers.getAll("Content-Encoding"),
                        response.headers.getAll("Cache-Control"))
                    require(refusal == null) { refusal ?: "AIRC_PRODUCER_PROFILE" }
                }
                val body = readAirCatMetadataText(response,
                    if (response.status.value in 200..299)
                        AirCatMetadataBudget.AUTHORIZATION_MAX_BYTES
                    else AirCatMetadataBudget.ERROR_MAX_BYTES)
                if (response.status.value !in 200..299) {
                    throw parseErrorOrNull(body)
                        ?: response.status.checkError(body)
                        ?: IllegalStateException("AIRC_AUTH_HTTP_${response.status.value}")
                }
                require(body.length >= 2) { "AIRC_GRANT_RESPONSE_SIZE" }
                body
            }
        }

    // --- Server Info / Ping ---

    suspend fun ping(): Boolean = withContext(Dispatchers.IO) {
        try {
            client.get("$baseUrl/api/v1/status")
            true
        } catch (_: Exception) {
            try {
                client.get("$baseUrl/api/ping")
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun getServerInfo(): Result<ServerInfoDto> = withContext(Dispatchers.IO) {
        try {
            // MIM04-06: `/server/info` is a public identity document. It must not
            // carry either a legacy device token or a Home bearer.
            val response = client.get("$baseUrl/api/v1/server/info") {
                michiAuthorization(MichiAuthPolicy.PUBLIC)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val info = response.body<ServerInfoDto>()
            org.michimusic.link.identity.ServerIdentityPolicy.refusal(info)?.let { reason ->
                return@withContext Result.failure(
                    LinkException.ServerError("SERVER_IDENTITY_UNVERIFIED", reason),
                )
            }
            updateRefreshSupport(info)
            Result.success(info)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun updateRefreshSupport(info: ServerInfoDto) {
        tokenRefreshSupported = info.effectiveTokenRefresh
    }

    /**
     * R1.7: live Ed25519 proof-of-possession of this HTTP/HTTPS endpoint.
     * This is NOT Home trust and never installs a session.
     */
    suspend fun requestEndpointIdentityProof(
        expectedMichiId: String,
        expectedPublicKey: String,
        expectedServerBootId: String,
        nowMs: Long = System.currentTimeMillis(),
        nonceOverride: String? = null,
    ): Result<EndpointIdentityProofResponse> = withContext(Dispatchers.IO) {
        try {
            val nonce = nonceOverride ?: java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                ByteArray(24).also { java.security.SecureRandom().nextBytes(it) },
            )
            val response = client.post("$baseUrl/api/v1/identity/prove") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.PUBLIC)
                setBody(EndpointIdentityProofRequest(nonce))
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val proof = response.body<EndpointIdentityProofResponse>()
            if (proof.identityScheme != "ed25519-blake3-v1" ||
                proof.proofDomain != "michi-link-endpoint-proof-v1" ||
                proof.michiId != expectedMichiId ||
                proof.publicKey != expectedPublicKey ||
                proof.serverBootId != expectedServerBootId ||
                proof.clientNonce != nonce ||
                proof.issuedAtMs <= 0L ||
                kotlin.math.abs(nowMs - proof.issuedAtMs) > 90_000L
            ) {
                return@withContext Result.failure(
                    LinkException.ServerError("ENDPOINT_PROOF_INVALID", "Endpoint proof fields are inconsistent"),
                )
            }
            val payload = (
                "michi-link-endpoint-proof-v1" + expectedMichiId +
                    expectedServerBootId + nonce + proof.issuedAtMs
                ).toByteArray(Charsets.UTF_8)
            if (!org.michimusic.link.home.HomeEd25519.verify(
                    expectedPublicKey, proof.signature, payload,
                )
            ) {
                return@withContext Result.failure(
                    LinkException.ServerError("ENDPOINT_PROOF_INVALID", "Endpoint proof signature failed"),
                )
            }
            Result.success(proof)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * MIM04 R1.6: public, zero-secret publisher diagnostics. Absence of this
     * endpoint is a normal R1.5 server and must not fail identity discovery.
     */
    suspend fun getDiscoveryStatus(): Result<org.michimusic.core.models.MichiDiscoveryStatus> =
        withContext(Dispatchers.IO) {
            try {
                val response = client.get("$baseUrl/api/v1/discovery/status") {
                    michiAuthorization(MichiAuthPolicy.PUBLIC)
                    val devId = effectiveDeviceId()
                    if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                }
                response.errorOrNull()?.let { return@withContext Result.failure(it) }
                Result.success(response.body())
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun getServerInfoWithFallback(): Result<ServerInfoDto> = withContext(Dispatchers.IO) {
        getServerInfo().recoverCatching {
            try {
                client.get("$baseUrl/api/discovery/info").body<ServerInfoDto>()
            } catch (e2: Exception) {
                throw it
            }
        }
    }

    // --- Pairing ---

    suspend fun pairStartLegacy(
        alias: String,
        deviceModel: String,
        clientDeviceId: String,
    ): Result<LegacyPairStartResponseDto> = withContext(Dispatchers.IO) {
        try {
            val request = mapOf(
                "alias" to alias,
                "device_model" to deviceModel,
                "client_device_id" to clientDeviceId
            )
            val response = client.post("$baseUrl/api/v1/pair/start") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            // Legacy uses PairStartResponseDto but we changed the DTO structure for v1. 
            // We should use a Map or JsonElement to parse legacy.
            Result.success(response.body<LegacyPairStartResponseDto>())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pairStart(
        request: PairStartRequestDto
    ): Result<PairStartResponseDto> = withContext(Dispatchers.IO) {
        try {
            val response = client.post("$baseUrl/api/v1/pair/start") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body<PairStartResponseDto>())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pairConfirmLegacy(
        pairingId: String,
        username: String,
        password: String,
        clientDeviceId: String,
        alias: String = "",
        deviceModel: String = "",
        pin: String = "",
    ): Result<LegacyPairConfirmResponseDto> = withContext(Dispatchers.IO) {
        try {
            val request = mapOf(
                "pairing_id" to pairingId,
                "username" to username,
                "password" to password,
                "client_device_id" to clientDeviceId,
                "alias" to alias,
                "device_model" to deviceModel,
                "pin" to pin
            )
            val response = client.post("$baseUrl/api/v1/pair/confirm") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            if (response.status == HttpStatusCode.Unauthorized) return@withContext Result.failure(LinkException.InvalidCredentials)
            if (response.status == HttpStatusCode.Forbidden) return@withContext Result.failure(LinkException.Forbidden)
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val body = response.body<LegacyPairConfirmResponseDto>()
            deviceToken = body.deviceToken.ifEmpty { body.sessionToken }
            if (deviceToken.isBlank()) return@withContext Result.failure(LinkException.InvalidCredentials)
            Result.success(body)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pairConfirm(
        request: PairConfirmRequestDto
    ): Result<PairConfirmResponseDto> = withContext(Dispatchers.IO) {
        try {
            val response = client.post("$baseUrl/api/v1/pair/confirm") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            if (response.status == HttpStatusCode.Unauthorized) return@withContext Result.failure(LinkException.InvalidCredentials)
            if (response.status == HttpStatusCode.Forbidden) return@withContext Result.failure(LinkException.Forbidden)
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val body = response.body<PairConfirmResponseDto>()
            deviceToken = body.token
            if (deviceToken.isBlank()) return@withContext Result.failure(LinkException.InvalidCredentials)
            Result.success(body)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Token Refresh ---

    suspend fun refreshToken(refreshToken: String, force: Boolean = false): Result<TokenRefreshResponseDto> = withContext(Dispatchers.IO) {
        if (!force && tokenRefreshSupported == false) {
            return@withContext Result.failure(LinkException.NotImplemented)
        }
        try {
            val request = TokenRefreshRequestDto(
                refreshToken = refreshToken,
            )
            var response = client.post("$baseUrl/api/v1/token/refresh") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            if (response.status == HttpStatusCode.NotFound) {
                // Fallback to /api/v1/auth/refresh if /token/refresh is 404
                response = client.post("$baseUrl/api/v1/auth/refresh") {
                    contentType(ContentType.Application.Json)
                    setBody(request)
                }
            }
            if (response.status == HttpStatusCode.NotImplemented) {
                tokenRefreshSupported = false
                return@withContext Result.failure(LinkException.NotImplemented)
            }
            if (response.status == HttpStatusCode.Unauthorized) return@withContext Result.failure(LinkException.TokenExpired)
            val body = response.body<TokenRefreshResponseDto>()
            if (body.effectiveToken.isNotEmpty()) {
                deviceToken = body.effectiveToken
            }
            Result.success(body)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Library ---

    suspend fun getLibraryStats(): Result<org.michimusic.link.dto.LibraryStatsDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/library/stats")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchLibrary(): Result<LibraryResponseDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/tracks")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val body = response.body<TrackListResponseDto>()
            Result.success(LibraryResponseDto(
                tracks = body.effectiveTracks.map { it.normalized() },
                total = body.effectiveTotal,
            ))
        } catch (e: Exception) {
            try {
                val response = httpGet("$baseUrl/api/library")
                response.errorOrNull()?.let { return@withContext Result.failure(it) }
                val body = response.body<LibraryResponseDto>()
                Result.success(body.copy(tracks = body.tracks.map { it.normalized() }))
            } catch (e2: Exception) {
                Result.failure(e2)
            }
        }
    }

    // --- Search ---

    suspend fun search(query: String): Result<List<org.michimusic.link.dto.TrackResponseDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/search?q=${encodeQueryValue(query)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body<SearchResponseDto>().results.map { it.normalized() })
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Albums ---

    suspend fun fetchAlbums(page: Int = 1, pageSize: Int = 50): Result<ListResponse<AlbumDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/albums?page=$page&pageSize=$pageSize")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchAlbum(id: String): Result<AlbumDetailDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/albums/${encodePathSegment(id)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Artists ---

    suspend fun fetchArtists(page: Int = 1, pageSize: Int = 50): Result<ListResponse<ArtistDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/artists?page=$page&pageSize=$pageSize")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchArtist(id: String): Result<ArtistDetailDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/artists/${encodePathSegment(id)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Tracks detail ---

    suspend fun fetchTrack(id: String): Result<TrackResponseDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/tracks/${encodePathSegment(id)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body<TrackResponseDto>().normalized())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchTracksBulk(ids: List<String>): Result<TrackBulkResponse> =
        httpPost("$baseUrl/api/v1/tracks/bulk", TrackBulkRequest(trackIds = ids))

    // --- Playlists ---

    suspend fun fetchPlaylists(page: Int = 1): Result<ListResponse<PlaylistDetailDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/playlists?page=$page")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createPlaylist(request: PlaylistCreateRequest): Result<PlaylistDetailDto> =
        httpPost("$baseUrl/api/v1/playlists", request)

    suspend fun fetchPlaylist(id: String): Result<PlaylistDetailDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/playlists/${encodePathSegment(id)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updatePlaylist(id: String, request: PlaylistUpdateRequest): Result<PlaylistDetailDto> =
        httpPost("$baseUrl/api/v1/playlists/${encodePathSegment(id)}", request)

    suspend fun deletePlaylist(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = client.delete("$baseUrl/api/v1/playlists/${encodePathSegment(id)}") {
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchPlaylistTracks(id: String): Result<List<TrackResponseDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/playlists/${encodePathSegment(id)}/tracks")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body<TrackListResponseDto>().effectiveTracks.map { it.normalized() })
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updatePlaylistTracks(id: String, request: PlaylistTracksUpdateRequest): Result<PlaylistDetailDto> =
        httpPost("$baseUrl/api/v1/playlists/${encodePathSegment(id)}/tracks", request)

    // --- Streaming ---

    suspend fun streamTrack(
        trackId: String,
        outputStream: OutputStream,
        startBytes: Long = 0,
        bufferSize: Int = 65536,
    ): Result<Long> = withContext(Dispatchers.IO) {
        streamTrackRange(
            trackId = trackId,
            outputStream = outputStream,
            startBytes = startBytes,
            bufferSize = bufferSize,
        ).map { it.bytesRead }
    }

    override suspend fun streamTrackRange(
        trackId: String,
        outputStream: OutputStream,
        startBytes: Long,
        expectedEtag: String?,
        bufferSize: Int,
        onProgress: ((bytesRead: Long, totalExpected: Long?) -> Unit)?,
    ): Result<StreamRangeResult> = readRangeFromRoute(
        "stream", trackId, outputStream, startBytes, expectedEtag, bufferSize, onProgress,
    )

    /**
     * A24: managed AirCat must receive source-file bytes, NOT the listening
     * representation produced by /stream (which Micro may transcode).
     * /download is an existing Micro endpoint. No fallback to /stream, even on
     * 404/501: absence of a raw provider is a blocking capability mismatch.
     * This port reuses this same client's token/HTTP engine; it provides no
     * additional encryption, identity or consent by itself.
     */
    fun originalFileSource(): RemoteFileSource = object : RemoteFileSource {
        override val servesOriginalBytes: Boolean get() = true

        override suspend fun streamTrackRange(
            trackId: String,
            outputStream: OutputStream,
            startBytes: Long,
            expectedEtag: String?,
            bufferSize: Int,
            onProgress: ((bytesRead: Long, totalExpected: Long?) -> Unit)?,
        ): Result<StreamRangeResult> = readRangeFromRoute(
            "download", trackId, outputStream, startBytes, expectedEtag, bufferSize, onProgress,
        )
    }

    /**
     * A27: the only managed AirCat raw source. OkHttp enforces CA validation,
     * hostname verification and an independently Home-enrolled SPKI pin. Neither
     * UDP discovery nor /server/info may supply the pin. The grant is forwarded
     * to the producer to be verified on EVERY HTTP request. A server that ignores
     * the grant is not an authorized AirCat producer and must fail server-side.
     * The source owns its HttpClient; callers MUST close after each file.
     */
    /**
     * Pins the metadata phase too: /server/info, manifest and Home grant fetching
     * must never use the regular LAN HTTP client carrying an AirCat bearer.
     * This new client owns its connections; the caller MUST close it.
     */
    fun pinnedAirCatSession(
        pinnedSpkiSha256: String,
        authorityGuard: (() -> Boolean)? = null,
    ): LinkClient {
        require(AirCatTlsPinPolicy.refusal(baseUrl, pinnedSpkiSha256) == null) {
            "AIRC_TLS_PIN_REQUIRED"
        }
        val homeBound = homeAnchorRequired || homeSessionToken.isNotEmpty()
        if (homeBound) {
            require(homeSessionToken.isNotEmpty() && isHomeSessionValid()) {
                "HOME_SESSION_REQUIRED"
            }
            require(baseUrl == homeSessionOrigin) { "HOME_SESSION_ORIGIN_MISMATCH" }
            require(pinnedSpkiSha256 == homeSessionSpkiSha256) {
                "HOME_SESSION_PIN_MISMATCH"
            }
            require(pinnedServerMichiId.isBlank() ||
                pinnedServerMichiId == homeSessionServerMichiId) {
                "HOME_SESSION_SERVER_MISMATCH"
            }
            require(clientDeviceId.isBlank() || clientDeviceId == homeSessionClientMichiId) {
                "HOME_SESSION_CLIENT_MISMATCH"
            }
        }
        val secureHttp = createPinnedHttpsEngine(pinnedSpkiSha256)
        val session = LinkClient(baseUrl, sessionToken, deviceToken, clientDeviceId,
            pairedClientDeviceId)
        session.client.close()  // discard unused default engine, never used for a request
        session.client = secureHttp
        session.ownsClient = true
        session.pinnedAirCatMetadata = true
        session.tokenRefreshSupported = tokenRefreshSupported
        session.pinnedServerMichiId = pinnedServerMichiId
        session.homeLeaseGuard = authorityGuard ?: homeLeaseGuard
        // MIM04-07: the pinned metadata/download transport is the SAME Home
        // authority. Losing this token made catalog/authorize fall back to no
        // bearer even though the lease was valid.
        session.homeAnchorRequired = homeAnchorRequired || homeSessionToken.isNotEmpty()
        session.pinnedServerMichiId = homeSessionServerMichiId.ifBlank { pinnedServerMichiId }
        session.clientDeviceId = clientDeviceId
        if (homeSessionToken.isNotEmpty()) {
            require(session.importVerifiedHomeSessionFrom(this)) {
                "HOME_SESSION_ORIGIN_MISMATCH"
            }
        }
        return session
    }

    private fun createPinnedHttpsEngine(pinnedSpkiSha256: String): HttpClient {
        testPinnedHttpClient?.let { return it }
        val hostname = URI(baseUrl).host
        val pinner = CertificatePinner.Builder().add(hostname, pinnedSpkiSha256).build()
        return HttpClient(OkHttp) {
            followRedirects = false
            engine {
                config {
                    certificatePinner(pinner)
                    followRedirects(false)
                    followSslRedirects(false)
                }
            }
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                requestTimeoutMillis = 30_000
                socketTimeoutMillis = 30_000
            }
            install(ContentNegotiation) { json(json) }
        }
    }

    fun pinnedOriginalFileSource(
        pinnedSpkiSha256: String,
        signedGrantHeader: String,
        authorityGuard: (() -> Boolean)? = null,
    ): PinnedOriginalFileSource {
        require(AirCatTlsPinPolicy.refusal(baseUrl, pinnedSpkiSha256) == null) {
            "AIRC_TLS_PIN_REQUIRED: Home-enrolled HTTPS endpoint and pin mandatory"
        }
        val homeBound = homeAnchorRequired || homeSessionToken.isNotEmpty()
        if (homeBound) {
            require(isHomeSessionValid()) { "HOME_SESSION_REQUIRED" }
            require(baseUrl == homeSessionOrigin) { "HOME_SESSION_ORIGIN_MISMATCH" }
            require(pinnedSpkiSha256 == homeSessionSpkiSha256) {
                "HOME_SESSION_PIN_MISMATCH"
            }
        }
        // A46: reuse one ASCII/canonical Base64url policy for both the source
        // constructor and producer receipt; no duplicate Unicode predicates.
        require(AirCatProducerReceiptPolicy.validGrantHeader(signedGrantHeader)) {
            "AIRC_GRANT_HEADER_INVALID"
        }
        val pinnedHttp = createPinnedHttpsEngine(pinnedSpkiSha256)
        return object : PinnedOriginalFileSource {
            override val servesOriginalBytes: Boolean = true
            override val verifiedTransport: Boolean = true
            override suspend fun streamTrackRange(
                trackId: String,
                outputStream: OutputStream,
                startBytes: Long,
                expectedEtag: String?,
                bufferSize: Int,
                onProgress: ((bytesRead: Long, totalExpected: Long?) -> Unit)?,
            ): Result<StreamRangeResult> {
                val guard = authorityGuard ?: homeLeaseGuard
                if (guard?.invoke() == false) {
                    return Result.failure(LinkException.HomeSessionRequired)
                }
                return readRangeFromRoute(
                    "aircat/download", trackId, outputStream, startBytes, expectedEtag,
                    bufferSize, onProgress, pinnedHttp, signedGrantHeader,
                )
            }
            override fun close() = pinnedHttp.close()
        }
    }

    private suspend fun readRangeFromRoute(
        route: String,
        trackId: String,
        outputStream: OutputStream,
        startBytes: Long,
        expectedEtag: String?,
        bufferSize: Int,
        onProgress: ((bytesRead: Long, totalExpected: Long?) -> Unit)?,
        forcedHttpClient: HttpClient? = null,
        signedGrantHeader: String? = null,
    ): Result<StreamRangeResult> = withContext(Dispatchers.IO) {
        try {
            require(route == "stream" || route == "download" || route == "aircat/download") {
                "Unsupported Link file route"
            }
            require(route != "aircat/download" || signedGrantHeader != null) {
                "AIRC_RAW_GRANT_REQUIRED"
            }
            require(trackId.isNotBlank()) { "Empty remote track identifier" }
            // A30: malicious/inadvertent zero or oversized AirCat read buffers
            // cannot turn a stalled network channel into a CPU spin or RAM spike.
            if (route == "aircat/download") {
                require(AirCatReadBufferPolicy.refusal(bufferSize) == null) {
                    "AIRC_INVALID_READ_BUFFER"
                }
            }
            val requestUrl = "$baseUrl/api/v1/$route/${encodePathSegment(trackId)}"
            val response = (forcedHttpClient ?: if (route != "stream") originalBytesHttpClient else client).get(requestUrl) {
                if (signedGrantHeader != null) header(AirCatProducerReceiptPolicy.REQUEST_HEADER, signedGrantHeader)
                // A37: request source bytes as an identity representation. If
                // the producer compresses anyway, reject it before writing.
                if (route == "aircat/download") header("Accept-Encoding", "identity")
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                if (startBytes > 0) header("Range", "bytes=$startBytes-")
                if (startBytes > 0 && !expectedEtag.isNullOrBlank()) header("If-Range", expectedEtag)
            }
            // With redirect following disabled, 3xx is rejected before any
            // second request. The equality check is defense in depth for custom
            // client engines that rewrite the request URL.
            if (route != "stream" && response.call.request.url.toString() != requestUrl) {
                return@withContext Result.failure(IllegalStateException(
                    "AIRC_RAW_REDIRECT_REFUSED: original source changed URL"))
            }
            if (route != "stream" && response.status.value in 300..399) {
                return@withContext Result.failure(IllegalStateException(
                    "AIRC_RAW_REDIRECT_REFUSED: raw downloads cannot redirect"))
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            if (route == "aircat/download") {
                val contractRefusal = AirCatProducerContractPolicy.refusal(
                    AirCatProducerContractPolicy.Phase.ORIGINAL,
                    response.headers.getAll(AirCatProducerContractPolicy.HEADER),
                    response.headers.getAll("Content-Type"),
                    response.headers.getAll("Content-Encoding"),
                    response.headers.getAll("Cache-Control"))
                if (contractRefusal != null) return@withContext Result.failure(
                    IllegalStateException(contractRefusal))
            }
            // Reject legacy raw endpoints that simply ignore the signed grant.
            // Header must be emitted ONLY after the producer has validated the
            // issuer, scope, source/destination, nonce and exact asset ACL.
            val producerReceipts = response.headers.getAll(AirCatProducerReceiptPolicy.RESPONSE_HEADER)
            // A46: two acknowledgment headers with conflicting values are
            // ambiguous even when one matches. Deny before opening the body.
            if (signedGrantHeader != null && (producerReceipts?.size != 1 ||
                    !AirCatProducerReceiptPolicy.recognizesAuthorization(
                        signedGrantHeader, producerReceipts.single()))) {
                return@withContext Result.failure(IllegalStateException(
                    "AIRC_PRODUCER_AUTHORIZATION_NOT_CONFIRMED"))
            }

            // ETag is an opaque HTTP entity tag: preserve its quotes and W/ prefix.
            val responseEtag = response.headers["ETag"].orEmpty()
            val isPartial = response.status == HttpStatusCode.PartialContent
            val contentLength = response.headers["Content-Length"]?.toLongOrNull()
            val contentRange = response.headers["Content-Range"]
            if (route == "aircat/download") {
                // Duplicated/fractured validators are ambiguous. Absent and
                // weak ETags are forbidden for authenticated original assets.
                val etags = response.headers.getAll("ETag")
                val lengths = response.headers.getAll("Content-Length")
                val ranges = response.headers.getAll("Content-Range")
                if (etags?.size != 1 || (lengths?.size ?: 0) > 1 ||
                    (ranges?.size ?: 0) > 1 ||
                    (response.headers["Content-Length"] != null && contentLength == null)) {
                    return@withContext Result.failure(IllegalStateException(
                        "AIRC_HTTP_AMBIGUOUS_HEADERS"))
                }
                val verdict = AirCatOriginalHttpPolicy.evaluate(
                    requestedOffset = startBytes, statusCode = response.status.value,
                    contentRange = contentRange, contentLength = contentLength,
                    contentEncoding = response.headers["Content-Encoding"],
                    etag = responseEtag, expectedEtag = expectedEtag,
                )
                if (!verdict.allowed) return@withContext Result.failure(
                    IllegalStateException(verdict.refusal ?: "AIRC_HTTP_REFUSED"))
            }
            val error = validateStreamRangeHeaders(startBytes, response.status.value,
                contentRange, contentLength, expectedEtag, responseEtag)
            if (error != null) return@withContext Result.failure(IllegalStateException("INVALID_RANGE_RESPONSE: $error"))

            // A server may ignore Range and reply 200. Do not append its full
            // body to a .part: the transfer manager will restart from zero.
            if (startBytes > 0 && !isPartial) {
                return@withContext Result.success(StreamRangeResult(
                    bytesRead = 0L, statusCode = response.status.value,
                    isPartialContent = false, etag = responseEtag,
                    contentLength = contentLength, contentRange = contentRange,
                ))
            }

            val channel = response.bodyAsChannel()
            var totalRead = 0L
            val buffer = ByteArray(bufferSize)
            while (isActive && !channel.isClosedForRead) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read == -1) break
                if (read == 0) {
                    // Ktor ByteReadChannel.awaitContent suspends; do not busy-spin
                    // on an empty channel while Wi-Fi stalls. No worker or timer.
                    if (!channel.awaitContent(1)) break
                    continue
                }
                outputStream.write(buffer, 0, read)
                totalRead += read
                onProgress?.invoke(totalRead, contentLength)
            }
            if (contentLength != null && totalRead != contentLength) {
                return@withContext Result.failure(IllegalStateException("TRUNCATED_STREAM: received $totalRead of $contentLength bytes"))
            }
            if (isPartial && startBytes > 0L) {
                // Header format was validated before streaming; still ensure
                // the promised range bytes actually reached the .part file.
                val end = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")
                    .matchEntire(contentRange.orEmpty())!!.groupValues[2].toLong()
                if (totalRead != end - startBytes + 1L) {
                    return@withContext Result.failure(IllegalStateException("TRUNCATED_RANGE: advertised range not fully received"))
                }
            }
            // Never report a successful partial stream when coroutine cancellation
            // stopped the read loop (including responses without Content-Length).
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            outputStream.flush()
            Result.success(
                StreamRangeResult(
                    bytesRead = totalRead,
                    statusCode = response.status.value,
                    isPartialContent = isPartial,
                    etag = responseEtag,
                    contentLength = contentLength,
                    contentRange = contentRange,
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadTrack(trackId: String, outputStream: OutputStream): Result<Long> =
        streamTrack(trackId, outputStream)

    suspend fun fetchCover(
        coverId: String,
        outputStream: OutputStream,
    ): Result<Long> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/artwork/${encodePathSegment(coverId)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val channel = response.bodyAsChannel()
            var totalRead = 0L
            val buffer = ByteArray(8192)
            while (isActive && !channel.isClosedForRead) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read == -1) break
                if (read == 0) {
                    // Ktor ByteReadChannel.awaitContent suspends; do not busy-spin
                    // on an empty channel while Wi-Fi stalls. No worker or timer.
                    if (!channel.awaitContent(1)) break
                    continue
                }
                outputStream.write(buffer, 0, read)
                totalRead += read
            }
            outputStream.flush()
            Result.success(totalRead)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Sync ---

    /**
     * A28: managed AirCat does NOT use the legacy sync manifest, because Micro
     * does not supply original file size/sha256 in that endpoint. This producer
     * API is new and must be served over the pinned HTTPS metadata channel.
     * There is intentionally no fallback to the unverified sync manifest.
     */
    suspend fun fetchAirCatManifest(): Result<SyncManifestDto> = withContext(Dispatchers.IO) {
        runCatching {
            require(pinnedAirCatMetadata && baseUrl.startsWith("https://", ignoreCase = true)) {
                "AIRC_PINNED_MANIFEST_REQUIRED"
            }
            val response = client.get("$baseUrl/api/v1/aircat/manifest") {
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            require(response.status.value in 200..299 &&
                response.call.request.url.toString() == "$baseUrl/api/v1/aircat/manifest") {
                "AIRC_MANIFEST_ORIGIN_OR_STATUS_REFUSED_${response.status.value}"
            }
            val contractRefusal = AirCatProducerContractPolicy.refusal(
                AirCatProducerContractPolicy.Phase.MANIFEST,
                response.headers.getAll(AirCatProducerContractPolicy.HEADER),
                response.headers.getAll("Content-Type"),
                response.headers.getAll("Content-Encoding"),
                response.headers.getAll("Cache-Control"))
            require(contractRefusal == null) { contractRefusal ?: "AIRC_PRODUCER_PROFILE" }
            // Must be a dedicated original-file manifest. Legacy fallback is not
            // authorized and can never be counted as SHA-verified AirCat content.
            // A37: streaming cap also covers chunked responses with no size header.
            val value = json.decodeFromString<SyncManifestDto>(readAirCatMetadataText(
                response, AirCatMetadataBudget.MANIFEST_MAX_BYTES))
            require(value.schema == "michi.aircat.manifest.v1" && value.version == 1) {
                "AIRC_MANIFEST_SCHEMA_REQUIRED"
            }
            // A29: a dedicated AirCat manifest is a FULL immutable original-file
            // catalog. Never interpret legacy delta fields as a transfer offer.
            require(value.added.isEmpty() && value.updated.isEmpty() &&
                value.modified.isEmpty() && value.deleted.isEmpty() && value.removed.isEmpty()) {
                "AIRC_MANIFEST_LEGACY_DELTA_REFUSED"
            }
            val tracks = value.tracks
            require(tracks.size <= 10_000 && value.deviceId.isNotBlank() &&
                tracks.map { it.effectiveAirCatRemoteId }.distinct().size == tracks.size &&
                tracks.map { it.effectiveAirCatLogicalId }.distinct().size == tracks.size) {
                "AIRC_MANIFEST_TRACK_ID_INVALID"
            }
            var expectedBytes = 0L
            for (track in tracks) {
                require(track.trackId.isNotBlank() &&
                    track.effectiveAirCatRemoteId.isNotBlank() &&
                    track.effectiveAirCatLogicalId.isNotBlank() &&
                    track.size > 0L && track.format.isNotBlank() &&
                    track.checksum?.matches(Regex("[a-fA-F0-9]{64}")) == true) {
                    "AIRC_MANIFEST_ORIGINAL_SHA_REQUIRED"
                }
                expectedBytes = Math.addExact(expectedBytes, track.size)
            }
            // A29: legacy SyncManifestDto defaults are NOT valid signed AirCat
            // totals. Require them explicitly, including an honest 0/0 empty catalog.
            require(value.totalTracks == tracks.size && value.totalSize == expectedBytes) {
                "AIRC_MANIFEST_TOTAL_MISMATCH"
            }
            value
        }
    }

    suspend fun fetchSyncManifest(deviceId: String): Result<SyncManifestDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/sync/manifest?device_id=${encodeQueryValue(deviceId)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body<SyncManifestDto>())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchSyncManifestDelta(deviceId: String, cursor: String): Result<SyncManifestDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet(
                "$baseUrl/api/v1/sync/manifest/delta?device_id=${encodeQueryValue(deviceId)}&cursor=${encodeQueryValue(cursor)}",
            )
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body<SyncManifestDto>())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun syncState(entries: List<SyncStateEntry>): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val body = mapOf("tracks" to entries.map { e ->
                mapOf("track_id" to e.trackId, "play_count" to e.playCount, "favorite" to e.favorite)
            })
            val response = client.post("$baseUrl/api/v1/sync/state") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(json.encodeToString(body))
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val result = json.decodeFromString<Map<String, Int>>(response.body())
            Result.success(result["synced"] ?: 0)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Remote Playback ---

    suspend fun getPlaybackState(): Result<PlaybackStateDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/playback/state")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val element = Json.parseToJsonElement(response.bodyAsText())
            val obj = element.jsonObject
            val dto = json.decodeFromJsonElement<PlaybackStateDto>(element)
            fun rawString(key: String): String? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            fun rawBoolean(key: String): Boolean? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull
            fun rawInt(key: String): Int? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull
            fun aliasBoolean(canonical: Boolean?, legacy: Boolean?): Boolean? = when {
                canonical == null -> legacy
                legacy == null -> canonical
                canonical == legacy -> canonical
                else -> null
            }
            fun aliasString(canonical: String?, legacy: String?): String? = when {
                canonical == null -> legacy
                legacy == null -> canonical
                canonical == legacy -> canonical
                else -> null
            }
            val stateField = rawString("state")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val playingField = rawBoolean("playing")
            val shuffleField = aliasBoolean(rawBoolean("shuffle_enabled"), rawBoolean("shuffle"))
            val repeatField = aliasString(rawString("repeat_mode"), rawString("repeat"))
                ?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val fieldEvidence = UI9PlaybackFieldEvidence.fromFields(
                state = stateField,
                playing = playingField,
                shuffle = shuffleField,
                repeat = repeatField,
            ).takeIf { it.playing != null || it.shuffle != null || it.repeat != null }
            val queueVersionElement = obj["queue_version"]
            val queueVersionPresent = queueVersionElement != null && queueVersionElement !is JsonNull
            val queueVersion = queueVersionElement?.takeIf { it !is JsonNull }
                ?.jsonPrimitive?.longOrNull
            val queueVersionValid = queueVersionPresent && queueVersion != null && queueVersion >= 0L
            // K49: malformed modern types are contract errors, not absent evidence.
            if (queueVersionPresent && (queueVersionElement !is kotlinx.serialization.json.JsonPrimitive ||
                    queueVersionElement.isString || !queueVersionValid)) {
                return@withContext Result.failure(
                    IllegalStateException("Malformed queue_version in playback state response"))
            }
            val currentIndexElement = obj["current_index"]
            if (currentIndexElement != null && currentIndexElement !is JsonNull &&
                (currentIndexElement !is kotlinx.serialization.json.JsonPrimitive ||
                    currentIndexElement.isString || currentIndexElement.intOrNull == null)) {
                return@withContext Result.failure(
                    IllegalStateException("Malformed current_index in playback state response"))
            }
            Result.success(
                dto.copy(
                    ui9Fields = fieldEvidence,
                    ui9QueueVersion = queueVersion,
                    ui9QueueVersionPresent = queueVersionPresent,
                    ui9QueueVersionValid = queueVersionValid,
                    ui9ServerBootId = rawString("server_boot_id")?.takeIf { it.isNotBlank() },
                    ui9CurrentItemId = rawString("current_item_id")?.takeIf { it.isNotBlank() },
                    ui9CurrentIndex = rawInt("current_index"),
                    trackId = if (obj.containsKey("track_id") &&
                        obj["track_id"] is JsonNull) "" else dto.trackId,
                ),
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendPlaybackCommand(
        command: String,
        value: String = "",
        trackId: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val request = PlaybackControlRequestDto(command = command, value = value, trackId = trackId)
            val response = client.post("$baseUrl/api/v1/playback/control") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendSeek(positionMs: Long): Result<String> = withContext(Dispatchers.IO) {
        try {
            val request = PlaybackControlRequestDto(
                command = "seek",
                positionMs = positionMs,
            )
            val response = client.post("$baseUrl/api/v1/playback/control") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendSetVolume(volume: Int): Result<String> = withContext(Dispatchers.IO) {
        if (volume !in 0..100) {
            return@withContext Result.failure(IllegalArgumentException("VOLUME_OUT_OF_RANGE"))
        }
        try {
            val request = PlaybackControlRequestDto(
                command = "set_volume",
                volume = volume,
            )
            val response = client.post("$baseUrl/api/v1/playback/control") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Queue ---

    /** R1.5 canonical playback parity. */
    suspend fun sendResume(): Result<String> = sendPlaybackControl(
        PlaybackControlRequestDto(command = "resume"),
    )

    suspend fun sendPlayTrack(trackId: String, positionMs: Long = 0): Result<String> {
        if (trackId.isBlank()) return Result.failure(IllegalArgumentException("TRACK_ID_REQUIRED"))
        return sendPlaybackControl(
            PlaybackControlRequestDto(command = "play", trackId = trackId, positionMs = positionMs),
        )
    }

    suspend fun sendShuffle(enabled: Boolean): Result<String> = sendPlaybackControl(
        PlaybackControlRequestDto(command = "shuffle", enabled = enabled),
    )

    suspend fun sendRepeat(mode: String): Result<String> {
        if (mode !in setOf("off", "one", "all")) {
            return Result.failure(IllegalArgumentException("REPEAT_MODE_INVALID"))
        }
        return sendPlaybackControl(PlaybackControlRequestDto(command = "repeat", mode = mode))
    }

    suspend fun sendMute(): Result<String> = sendPlaybackControl(
        PlaybackControlRequestDto(command = "mute"),
    )

    suspend fun sendUnmute(): Result<String> = sendPlaybackControl(
        PlaybackControlRequestDto(command = "unmute"),
    )

    private suspend fun sendPlaybackControl(request: PlaybackControlRequestDto): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val response = client.post("$baseUrl/api/v1/playback/control") {
                    contentType(ContentType.Application.Json)
                    michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                    val devId = effectiveDeviceId()
                    if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                    setBody(request)
                }
                response.errorOrNull()?.let { return@withContext Result.failure(it) }
                Result.success(response.body())
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun getQueue(): Result<QueueDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/queue")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val raw = response.body<String>()
            // R1.4 `ActiveQueueCoordinator` shape first: items carry queue-item
            // identity, queue_version and queue_degraded.
            val obj = Json.parseToJsonElement(raw).jsonObject
            val rawItems = obj["items"]?.takeIf { it !is JsonNull }?.jsonArray
            val queueVersionElement = obj["queue_version"]
            val queueVersionPresent = queueVersionElement != null && queueVersionElement !is JsonNull
            val queueVersion = queueVersionElement?.takeIf { it !is JsonNull }
                ?.jsonPrimitive?.longOrNull
            val queueVersionValid = queueVersionPresent && queueVersion != null && queueVersion >= 0L
            // K43: a present but malformed queue_version is a malformed modern
            // response. Never coerce its type or fall back to legacy parsing.
            if (queueVersionPresent && (queueVersionElement !is kotlinx.serialization.json.JsonPrimitive ||
                    queueVersionElement.isString || !queueVersionValid)) {
                return@withContext Result.failure(
                    IllegalStateException("Malformed queue_version in modern queue response"))
            }
            val currentIndexElement = obj["current_index"]
            if (currentIndexElement != null && currentIndexElement !is JsonNull &&
                (currentIndexElement !is kotlinx.serialization.json.JsonPrimitive ||
                    currentIndexElement.isString || currentIndexElement.intOrNull == null)) {
                return@withContext Result.failure(
                    IllegalStateException("Malformed current_index in queue response"))
            }
            val canonicalItems = rawItems?.firstOrNull()?.let { element ->
                // A canonical server occurrence carries an explicit position.
                // Legacy `items` rows are Track objects (track_id/title) and
                // must not be promoted to a modern queue without versioned
                // identity evidence.
                element is kotlinx.serialization.json.JsonObject && element.containsKey("position")
            } == true
            val serverShape = queueVersionPresent || obj.containsKey("current_item_id") ||
                (rawItems != null && canonicalItems)
            val server = if (serverShape) runCatching { json.decodeFromString<ServerQueueDto>(raw) }.getOrNull() else null
            if (serverShape && server == null) {
                return@withContext Result.failure(
                    IllegalStateException("Malformed modern queue response; legacy fallback is not authorized"))
            }
            if (server != null) {
                val itemIds = server.items.map { it.id }
                val trackIds = server.items.map { it.trackId }
                val positionsExact = when {
                    server.items.isEmpty() -> rawItems == null || rawItems.isEmpty()
                    rawItems == null || rawItems.size != server.items.size -> false
                    else -> rawItems.indices.all { index ->
                        rawItems[index].jsonObject["position"]
                            ?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull == index
                    }
                }
                val currentIndex = server.currentIndex
                val currentItem = server.currentItemId?.takeIf { it.isNotBlank() }
                val indexExact = when {
                    server.items.isEmpty() -> currentIndex == null || currentIndex == -1
                    currentIndex == null -> true
                    else -> currentIndex in server.items.indices
                }
                val itemCorrespondence = currentItem == null ||
                    (currentIndex != null && itemIds.getOrNull(currentIndex) == currentItem)
                val trackCorrespondence = server.currentTrackId.isNullOrBlank() || currentIndex == null ||
                    trackIds.getOrNull(currentIndex) == server.currentTrackId
                val revisionBase = queueVersionPresent && queueVersionValid &&
                    server.queueId.isNotBlank() && server.serverBootId.isNotBlank() &&
                    server.queueVersion >= 0L && !server.queueDegraded && positionsExact &&
                    itemIds.all { it.isNotBlank() } && itemIds.toSet().size == itemIds.size &&
                    trackIds.all { it.isNotBlank() } && trackIds.size == itemIds.size
                val revision = if (revisionBase && indexExact && itemCorrespondence && trackCorrespondence) {
                    org.michimusic.link.dto.UI9QueueRevision(
                        bootId = server.serverBootId,
                        queueId = server.queueId,
                        version = server.queueVersion,
                        itemIds = itemIds,
                        trackIds = trackIds,
                    )
                } else null
                return@withContext Result.success(
                    QueueDto(
                        tracks = server.items.map { it.toQueueTrack() },
                        items = server.items,
                        currentIndex = server.currentIndex ?: -1,
                        queueId = server.queueId,
                        queueVersion = if (queueVersionPresent && queueVersionValid) server.queueVersion else -1L,
                        serverBootId = server.serverBootId,
                        currentItemId = server.currentItemId,
                        queueDegraded = server.queueDegraded,
                        queueDegradedReason = server.queueDegradedReason,
                        currentTrackId = server.currentTrackId.orEmpty(),
                        positionMs = server.positionMs ?: -1,
                        playing = server.playing ?: false,
                        volume = server.volume ?: -1,
                        muted = server.muted ?: false,
                        previousVolume = server.previousVolume,
                        shuffleEnabled = server.shuffleEnabled ?: false,
                        shuffle = server.shuffle ?: false,
                        repeatMode = server.repeatMode.orEmpty(),
                        repeat = server.repeat.orEmpty(),
                        itemIds = itemIds,
                        itemPositions = server.items.map { it.position },
                        ui9Revision = revision,
                        ui9CurrentItemId = currentItem?.takeIf { currentIndex != null &&
                            itemIds.getOrNull(currentIndex) == it },
                        ui9QueueVersionPresent = queueVersionPresent,
                        ui9QueueVersionValid = queueVersionValid,
                    ),
                )
            }
            val parsed = json.decodeFromString<QueueDto>(raw)
            // Older camelCase/`items` variants remain readable, but they cannot
            // claim stable queue-item ids.
            if (parsed.tracks.isEmpty() && obj.containsKey("items")) {
                val alt = json.decodeFromString<AltQueueDto>(raw)
                Result.success(QueueDto(
                    tracks = alt.items,
                    currentIndex = alt.effectiveIndex,
                    queueId = alt.effectiveQueueId,
                    totalDuration = alt.effectiveTotalDuration,
                ))
            } else {
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun queueJump(index: Int, queueId: String? = null): Result<String> = withContext(Dispatchers.IO) {
        try {
            val request = QueueJumpRequestDto(index = index, queueId = queueId)
            val response = client.post("$baseUrl/api/v1/queue/jump") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * R1.5: one atomic jump by queue ITEM instance with optimistic
     * preconditions. No client-side item->index lookup and no blind retry.
     */
    suspend fun queueJumpToItem(
        queueItemId: String,
        queueId: String? = null,
        expectedQueueVersion: Long? = null,
        serverBootId: String? = null,
        positionMs: Long? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (queueItemId.isBlank()) return@withContext Result.failure(
            IllegalArgumentException("QUEUE_ITEM_ID_REQUIRED"),
        )
        try {
            val request = QueueJumpRequestDto(
                queueItemId = queueItemId,
                queueId = queueId,
                expectedQueueVersion = expectedQueueVersion,
                serverBootId = serverBootId,
                positionMs = positionMs,
            )
            val response = client.post("$baseUrl/api/v1/queue/jump") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * R1.5: jump by queue INSTANCE identity. The producer now accepts the item
     * id directly; this no longer performs a GET+index mutation window.
     */
    suspend fun jumpQueueToItem(
        itemId: String,
        expectedQueueVersion: Long? = null,
        queueId: String? = null,
        serverBootId: String? = null,
    ): Result<String> = queueJumpToItem(
        queueItemId = itemId,
        queueId = queueId,
        expectedQueueVersion = expectedQueueVersion,
        serverBootId = serverBootId,
    )

    /** Append canonical track ids through the R1.5 queue coordinator. */
    suspend fun addQueueItems(trackIds: List<String>): Result<String> =
        addQueueItemsAtomic(trackIds).map { it.addedItemIds.firstOrNull().orEmpty() }

    /**
     * R1.5 atomic insert. `position: "next"` is processed by the producer
     * inside the queue coordinator, including active shuffle order. Duplicate
     * track ids are intentional and preserved.
     */
    suspend fun addQueueItemsAtomic(
        trackIds: List<String>,
        position: String = "end",
        afterItemId: String? = null,
        queueId: String? = null,
        expectedQueueVersion: Long? = null,
        serverBootId: String? = null,
    ): Result<QueueAddResponseDto> = withContext(Dispatchers.IO) {
        val clean = trackIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return@withContext Result.failure(
            IllegalArgumentException("QUEUE_TRACK_IDS_REQUIRED"),
        )
        if (position !in setOf("end", "next") && afterItemId == null) {
            return@withContext Result.failure(IllegalArgumentException("QUEUE_POSITION_INVALID"))
        }
        try {
            val request = QueueAddRequestDto(
                trackIds = clean,
                position = position,
                afterItemId = afterItemId,
                queueId = queueId,
                expectedQueueVersion = expectedQueueVersion,
                serverBootId = serverBootId,
            )
            val response = client.post("$baseUrl/api/v1/queue/items") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun addQueueNext(
        trackIds: List<String>,
        queueId: String? = null,
        expectedQueueVersion: Long? = null,
        serverBootId: String? = null,
    ): Result<QueueAddResponseDto> = addQueueItemsAtomic(
        trackIds = trackIds,
        position = "next",
        queueId = queueId,
        expectedQueueVersion = expectedQueueVersion,
        serverBootId = serverBootId,
    )

    /** One R1.5 atomic jump; never retry as a positional legacy command. */
    suspend fun ui9JumpQueueRevision(revision: org.michimusic.link.dto.UI9QueueRevision, index: Int,
        positionMs: Long = 0L): Result<String> =
        withContext(Dispatchers.IO) {
            if (!revision.valid() || index !in revision.itemIds.indices || positionMs < 0L)
                return@withContext Result.failure(IllegalArgumentException("Queue occurrence required"))
            try {
                val request = org.michimusic.link.dto.UI9VersionedJumpRequest(
                    revision.itemIds[index], revision.queueId, revision.version, revision.bootId, positionMs)
                val response = client.post("$baseUrl/api/v1/queue/jump") {
                    contentType(ContentType.Application.Json)
                    michiAuthorization(MichiAuthPolicy.HOME_ONLY)
                    val devId = effectiveDeviceId()
                    if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                    setBody(request)
                }
                response.status.checkError()?.let { return@withContext Result.failure(it) }
                val raw = response.bodyAsText()
                val receipt = json.decodeFromString<org.michimusic.link.dto.UI9VersionedJumpReceipt>(raw)
                if (!receipt.matches(revision, index, positionMs))
                    return@withContext Result.failure(IllegalStateException("Queue jump receipt not verified"))
                Result.success(raw)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /** Canonical explicit play is NOT occurrence CAS. The caller must enforce
     * unique track identity and revalidate the revision before dispatch/readback. */
    suspend fun ui9PlayExplicitHostTrack(trackId: String, positionMs: Long): Result<String> =
        withContext(Dispatchers.IO) {
            if (trackId.isBlank() || positionMs < 0L) return@withContext Result.failure(IllegalArgumentException("Explicit track required"))
            try {
                val request = org.michimusic.link.dto.UI9ExplicitHostPlay("play", trackId, positionMs)
                val response = client.post("$baseUrl/api/v1/playback/control") {
                    contentType(ContentType.Application.Json)
                    michiAuthorization(MichiAuthPolicy.HOME_ONLY)
                    val devId = effectiveDeviceId()
                    if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                    setBody(request)
                }
                response.status.checkError()?.let { return@withContext Result.failure(it) }
                val raw = response.bodyAsText()
                val receipt = json.decodeFromString<org.michimusic.link.dto.UI9ExplicitHostPlayReceipt>(raw)
                if (receipt.status != "accepted") return@withContext Result.failure(IllegalStateException("Play acceptance not observed"))
                Result.success(raw)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (e: Exception) { Result.failure(e) }
        }

    /** The verified producer implements a single CAS delete of the active queue. */
    suspend fun ui9ClearQueueRevision(revision: org.michimusic.link.dto.UI9QueueRevision): Result<org.michimusic.link.dto.UI9AtomicClearReceipt> =
        withContext(Dispatchers.IO) {
            if (!revision.valid()) return@withContext Result.failure(IllegalArgumentException("Queue revision required"))
            try {
                val query = "queue_id=${encodeQueryValue(revision.queueId)}&expected_queue_version=${revision.version}" +
                    "&server_boot_id=${encodeQueryValue(revision.bootId)}"
                val response = client.delete("$baseUrl/api/v1/queue/${encodePathSegment(revision.queueId)}?$query") {
                    michiAuthorization(MichiAuthPolicy.HOME_ONLY)
                    val devId = effectiveDeviceId()
                    if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                }
                response.status.checkError()?.let { return@withContext Result.failure(it) }
                Result.success(response.body())
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (e: Exception) { Result.failure(e) }
        }

    /** Versioned operations never fall back to a track ID or an index after conflict. */
    suspend fun ui9RemoveQueueOccurrence(revision: org.michimusic.link.dto.UI9QueueRevision,
        index: Int): Result<Unit> = withContext(Dispatchers.IO) {
        if (!revision.valid() || index !in revision.itemIds.indices)
            return@withContext Result.failure(IllegalArgumentException("Queue occurrence required"))
        try {
            val query = "queue_id=${encodeQueryValue(revision.queueId)}&expected_queue_version=${revision.version}" +
                "&server_boot_id=${encodeQueryValue(revision.bootId)}"
            val response = client.delete("$baseUrl/api/v1/queue/items/${encodePathSegment(revision.itemIds[index])}?$query") {
                michiAuthorization(MichiAuthPolicy.HOME_ONLY)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.status.checkError()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun ui9ReorderQueueOccurrences(revision: org.michimusic.link.dto.UI9QueueRevision,
        ids: List<String>): Result<Unit> = withContext(Dispatchers.IO) {
        if (!revision.valid() || ids.size != revision.itemIds.size || ids.toSet() != revision.itemIds.toSet() || ids.isEmpty())
            return@withContext Result.failure(IllegalArgumentException("Queue permutation required"))
        try {
            val request = org.michimusic.link.dto.UI9VersionedReorderRequest(ids, revision.queueId, revision.version, revision.bootId)
            val response = client.put("$baseUrl/api/v1/queue/reorder") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_ONLY)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.status.checkError()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun ui9InsertQueueOccurrences(revision: org.michimusic.link.dto.UI9QueueRevision,
        trackIds: List<String>, next: Boolean, afterItemId: String? = null): Result<org.michimusic.link.dto.UI9VersionedAddReceipt> = withContext(Dispatchers.IO) {
        if (!revision.valid() || trackIds.isEmpty() || trackIds.any { it.isBlank() } ||
            (afterItemId != null && (!next || afterItemId !in revision.itemIds)) ||
            (next && revision.itemIds.isNotEmpty() && afterItemId == null))
            return@withContext Result.failure(IllegalArgumentException("Queue revision and tracks required"))
        try {
            val request = org.michimusic.link.dto.UI9VersionedAddRequest(trackIds.toList(),
                if (next) "next" else "end", revision.queueId, revision.version, revision.bootId, afterItemId)
            val response = client.post("$baseUrl/api/v1/queue/items") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_ONLY)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.status.checkError()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun setQueueRepeatMode(
        mode: String,
        expectedQueueVersion: Long? = null,
        serverBootId: String? = null,
    ): Result<QueueRepeatResponseDto> = withContext(Dispatchers.IO) {
        if (mode !in setOf("off", "one", "all")) {
            return@withContext Result.failure(IllegalArgumentException("QUEUE_REPEAT_MODE_INVALID"))
        }
        try {
            val request = QueueRepeatRequestDto(
                mode = mode,
                expectedQueueVersion = expectedQueueVersion,
                serverBootId = serverBootId,
            )
            val response = client.post("$baseUrl/api/v1/queue/repeat") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setQueueShuffle(
        enabled: Boolean,
        expectedQueueVersion: Long? = null,
        serverBootId: String? = null,
    ): Result<QueueShuffleResponseDto> = withContext(Dispatchers.IO) {
        try {
            val request = QueueShuffleRequestDto(
                enabled = enabled,
                expectedQueueVersion = expectedQueueVersion,
                serverBootId = serverBootId,
            )
            val response = client.post("$baseUrl/api/v1/queue/shuffle") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Queue (extended) ---

    suspend fun reorderQueue(request: QueueReorderRequest): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = client.put("$baseUrl/api/v1/queue/reorder") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Reorder by the complete canonical item-id permutation. Never by track id
     * and never with from/to indices, which the producer does not accept.
     */
    suspend fun reorderQueueItems(
        itemIds: List<String>,
        queueId: String? = null,
        expectedQueueVersion: Long? = null,
        serverBootId: String? = null,
    ): Result<Unit> {
        if (itemIds.isEmpty() || itemIds.any { it.isBlank() } || itemIds.distinct().size != itemIds.size) {
            return Result.failure(IllegalArgumentException("QUEUE_ITEM_IDS_INVALID"))
        }
        return reorderQueue(
            QueueReorderRequest(
                itemIds = itemIds,
                queueId = queueId,
                expectedQueueVersion = expectedQueueVersion,
                serverBootId = serverBootId,
            ),
        )
    }

    suspend fun removeQueueItem(
        queueItemId: String,
        queueId: String? = null,
        expectedQueueVersion: Long? = null,
        serverBootId: String? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val query = buildList {
                queueId?.takeIf { it.isNotBlank() }?.let { add("queue_id=${encodeQueryValue(it)}") }
                expectedQueueVersion?.let { add("expected_queue_version=$it") }
                serverBootId?.takeIf { it.isNotBlank() }?.let {
                    add("server_boot_id=${encodeQueryValue(it)}")
                }
            }.joinToString("&")
            val suffix = if (query.isNotEmpty()) "?$query" else ""
            val response = client.delete("$baseUrl/api/v1/queue/items/${encodePathSegment(queueItemId)}$suffix") {
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveQueue(request: QueueSaveRequest): Result<QueueDto> =
        httpPost("$baseUrl/api/v1/queue/save", request)

    /** R1.5 explicit recovery from QUEUE_DEGRADED; body must be `{}`. */
    suspend fun reconcileQueue(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = client.post("$baseUrl/api/v1/queue/reconcile") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody("{}")
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchSavedQueues(): Result<List<SavedQueueDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/queue/saved")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun transferQueue(request: QueueTransferRequest): Result<QueueTransferResponse> =
        httpPost("$baseUrl/api/v1/queue/transfer", request)

    // --- Favorites, Rating, History, Bookmarks ---

    suspend fun fetchStarred(page: Int = 1): Result<StarredListResponse> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/starred?page=$page")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun starTrack(id: String): Result<StarResponse> =
        httpPost("$baseUrl/api/v1/star/${encodePathSegment(id)}", emptyMap<String, String>())

    suspend fun unstarTrack(id: String): Result<StarResponse> = withContext(Dispatchers.IO) {
        try {
            val response = client.delete("$baseUrl/api/v1/star/${encodePathSegment(id)}") {
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body<StarResponse>())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rateTrack(id: String, rating: Int): Result<RateResponse> =
        httpPost("$baseUrl/api/v1/rate/${encodePathSegment(id)}", RateRequest(rating = rating))

    suspend fun fetchHistory(page: Int = 1): Result<HistoryResponse> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/history?page=$page")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun clearHistory(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = client.delete("$baseUrl/api/v1/history") {
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchBookmarks(): Result<List<BookmarkDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/bookmarks")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val body = response.body<Map<String, List<BookmarkDto>>>()
            Result.success(body["bookmarks"] ?: body["items"] ?: emptyList())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun upsertBookmark(trackId: String, request: BookmarkUpsertRequest): Result<BookmarkDto> =
        httpPost("$baseUrl/api/v1/bookmarks/${encodePathSegment(trackId)}", request)

    suspend fun deleteBookmark(trackId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = client.delete("$baseUrl/api/v1/bookmarks/${encodePathSegment(trackId)}") {
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Receivers ---

    suspend fun fetchReceivers(): Result<List<ReceiverDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/receivers")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchReceiver(id: String): Result<ReceiverDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/receivers/${encodePathSegment(id)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun startReceiverSession(id: String, request: ReceiverSessionRequest = ReceiverSessionRequest()): Result<Unit> =
        httpPost("$baseUrl/api/v1/receivers/${encodePathSegment(id)}/session/start", request)

    suspend fun stopReceiverSession(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = client.post("$baseUrl/api/v1/receivers/${encodePathSegment(id)}/session/stop") {
                michiAuthorization(MichiAuthPolicy.HOME_SESSION)
                val devId = effectiveDeviceId()
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setReceiverVolume(id: String, volume: Int): Result<Unit> =
        httpPost("$baseUrl/api/v1/receivers/${encodePathSegment(id)}/volume", ReceiverVolumeRequest(volume = volume))

    // --- Canonical Receiver Lite (v1-lite) ---

    suspend fun createReceiverLiteSession(
        request: ReceiverSessionCreateRequest = ReceiverSessionCreateRequest()
    ): Result<ReceiverSessionCreateResponse> =
        // K44: the unowned entry point is still a writer. Route it through the
        // same claim/token transition so it cannot race an owned creation.
        createReceiverLiteSessionOwned(request) { true }

    /**
     * UI9-46 ownership-aware receiver creation. The caller predicate is checked
     * before dispatch and before the response is returned.
     */
    suspend fun createReceiverLiteSessionOwned(
        request: ReceiverSessionCreateRequest,
        ownerCurrent: () -> Boolean,
    ): Result<ReceiverSessionCreateResponse> = withContext(Dispatchers.IO) {
        if (!ownerCurrent()) return@withContext Result.failure(
            org.michimusic.link.errors.LinkException.ReceiverOwnerRetired)
        val claim = synchronized(receiverSessionLock) { receiverSessionClaim.incrementAndGet() }
        try {
            val response = client.post("$baseUrl/api/v1/receiver-lite/session") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.LEGACY_DEVICE)
                val devId = pairedClientDeviceId.ifEmpty { clientDeviceId }
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            val resp: ReceiverSessionCreateResponse = response.body()
            // K44: claim validation and token installation are one critical
            // section. A concurrent create or delete cannot interleave between
            // the ownership check and the token write.
            synchronized(receiverSessionLock) {
                if (!ownerCurrent() || receiverSessionClaim.get() != claim) {
                    return@withContext Result.failure(
                        org.michimusic.link.errors.LinkException.ReceiverSessionSuperseded)
                }
                currentReceiverSessionToken = resp.sessionToken
            }
            Result.success(resp)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getReceiverLiteSession(
        sessionToken: String? = currentReceiverSessionToken
    ): Result<ReceiverSessionStateDto> = withContext(Dispatchers.IO) {
        try {
            val response = client.get("$baseUrl/api/v1/receiver-lite/session") {
                michiAuthorization(MichiAuthPolicy.LEGACY_DEVICE)
                val devId = pairedClientDeviceId.ifEmpty { clientDeviceId }
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                val sTok = sessionToken ?: currentReceiverSessionToken
                if (!sTok.isNullOrEmpty()) header("X-Michi-Session", sTok)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun patchReceiverLiteSession(
        request: ReceiverSessionPatchRequest,
        sessionToken: String? = currentReceiverSessionToken
    ): Result<ReceiverSessionStateDto> = withContext(Dispatchers.IO) {
        try {
            val response = client.patch("$baseUrl/api/v1/receiver-lite/session") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.LEGACY_DEVICE)
                val devId = pairedClientDeviceId.ifEmpty { clientDeviceId }
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                val sTok = sessionToken ?: currentReceiverSessionToken
                if (!sTok.isNullOrEmpty()) header("X-Michi-Session", sTok)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteReceiverLiteSession(
        sessionToken: String?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        // K48: deletion without the exact token could revoke a newer session.
        // Fail before any HTTP dispatch and leave the current token untouched.
        if (sessionToken.isNullOrBlank()) return@withContext Result.failure(
            org.michimusic.link.errors.LinkException.ReceiverSessionTokenRequired)
        try {
            // K44: deletion only owns the exact token it names. It must not
            // advance the creation claim: a newer creation whose HTTP response
            // is still pending is a different session and must be allowed to
            // install after this revocation completes.
            val targetToken = sessionToken
            val response = client.delete("$baseUrl/api/v1/receiver-lite/session") {
                michiAuthorization(MichiAuthPolicy.LEGACY_DEVICE)
                val devId = pairedClientDeviceId.ifEmpty { clientDeviceId }
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                if (!targetToken.isNullOrEmpty()) header("X-Michi-Session", targetToken)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            synchronized(receiverSessionLock) {
                if (currentReceiverSessionToken == targetToken) {
                    currentReceiverSessionToken = null
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendReceiverLiteHeartbeat(
        sessionId: String,
        sequence: Long,
        sessionToken: String? = currentReceiverSessionToken
    ): Result<ReceiverHeartbeatResponse> = withContext(Dispatchers.IO) {
        try {
            val request = ReceiverHeartbeatRequest(
                sessionId = sessionId,
                sequence = sequence,
                sentAtMs = System.currentTimeMillis(),
            )
            val response = client.post("$baseUrl/api/v1/receiver-lite/heartbeat") {
                contentType(ContentType.Application.Json)
                michiAuthorization(MichiAuthPolicy.LEGACY_DEVICE)
                val devId = pairedClientDeviceId.ifEmpty { clientDeviceId }
                if (devId.isNotEmpty()) header("X-Michi-Device-Id", devId)
                val sTok = sessionToken ?: currentReceiverSessionToken
                if (!sTok.isNullOrEmpty()) header("X-Michi-Session", sTok)
                setBody(request)
            }
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Rooms ---

    suspend fun fetchRooms(): Result<List<RoomDto>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/rooms")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createRoom(request: RoomCreateRequest): Result<RoomDto> =
        httpPost("$baseUrl/api/v1/rooms", request)

    suspend fun fetchRoom(id: String): Result<RoomDto> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/rooms/${encodePathSegment(id)}")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun playInRoom(id: String, request: RoomPlayRequest): Result<Unit> =
        httpPost("$baseUrl/api/v1/rooms/${encodePathSegment(id)}/play", request)

    // --- QR Pairing ---

    suspend fun pairQr(request: QrPairingRequest): Result<QrPairingResponse> =
        httpPost("$baseUrl/api/v1/pair/qr", request)

    suspend fun claimQr(qrCode: String, request: QrClaimRequest): Result<QrClaimResponse> =
        httpPost("$baseUrl/api/v1/pair/qr/${encodePathSegment(qrCode)}/claim", request)

    suspend fun revokeDevice(request: DeviceRevokeRequest): Result<Unit> =
        httpPost("$baseUrl/api/v1/devices/revoke", request)

    // --- Diagnostics ---

    suspend fun fetchServerDiagnostics(): Result<Map<String, JsonElement>> = withContext(Dispatchers.IO) {
        try {
            val response = httpGet("$baseUrl/api/v1/diagnostics")
            response.errorOrNull()?.let { return@withContext Result.failure(it) }
            Result.success(response.body())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Legacy Register ---

    suspend fun register(
        alias: String,
        deviceModel: String = "",
        clientDeviceId: String = "",
    ): Result<LegacyPairConfirmResponseDto> = withContext(Dispatchers.IO) {
        try {
            val request = org.michimusic.core.models.RegisterRequest(
                alias = alias,
                device = "android",
                deviceModel = deviceModel,
                clientDeviceId = clientDeviceId,
            )
            val response = client.post("$baseUrl/api/register") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            if (response.status == HttpStatusCode.Unauthorized) return@withContext Result.failure(LinkException.Unauthorized)
            if (response.status == HttpStatusCode.Forbidden) return@withContext Result.failure(LinkException.Forbidden)
            val legacy = response.body<org.michimusic.core.models.RegisterResponse>()
            sessionToken = legacy.sessionToken
            Result.success(LegacyPairConfirmResponseDto(deviceId = legacy.clientDeviceId, sessionToken = legacy.sessionToken, deviceToken = legacy.sessionToken))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun close() {
        // KR-18: derived clients (`config { ... }`) share this client's engine
        // and do not own it. Closing a derived client closes the shared engine,
        // which would break an injected engine that LinkClient does not own.
        // The owning client is the single owner of the engine; closing it
        // invalidates every derived transport at once. Repeated close is a no-op.
        if (!closed.compareAndSet(false, true)) return
        // KR-28: cancel every SSE reconnect/stream job before the owning engine
        // is invalidated. A derived client shares the engine and cannot be
        // closed independently when the engine is injected.
        liveEventClients.forEach { it.disconnect() }
        liveEventClients.clear()
        if (ownsClient) client.close()
    }
}

@kotlinx.serialization.Serializable
internal data class ServerQueueDto(
    @kotlinx.serialization.SerialName("queue_id") val queueId: String = "",
    @kotlinx.serialization.SerialName("queue_version") val queueVersion: Long = 0L,
    @kotlinx.serialization.SerialName("server_boot_id") val serverBootId: String = "",
    @kotlinx.serialization.SerialName("current_item_id") val currentItemId: String? = null,
    @kotlinx.serialization.SerialName("queue_degraded") val queueDegraded: Boolean = false,
    @kotlinx.serialization.SerialName("queue_degraded_reason") val queueDegradedReason: String? = null,
    val items: List<org.michimusic.link.dto.QueueItemDto> = emptyList(),
    @kotlinx.serialization.SerialName("current_index") val currentIndex: Int? = null,
    @kotlinx.serialization.SerialName("current_track_id") val currentTrackId: String? = null,
    @kotlinx.serialization.SerialName("position_ms") val positionMs: Long? = null,
    val playing: Boolean? = null,
    val volume: Int? = null,
    val muted: Boolean? = null,
    @kotlinx.serialization.SerialName("previous_volume") val previousVolume: Int? = null,
    @kotlinx.serialization.SerialName("shuffle_enabled") val shuffleEnabled: Boolean? = null,
    val shuffle: Boolean? = null,
    @kotlinx.serialization.SerialName("repeat_mode") val repeatMode: String? = null,
    val repeat: String? = null,
)

@kotlinx.serialization.Serializable
internal data class AltQueueDto(
    val items: List<org.michimusic.link.dto.QueueTrackDto> = emptyList(),
    @kotlinx.serialization.SerialName("currentIndex") val camelCurrentIndex: Int? = null,
    @kotlinx.serialization.SerialName("current_index") val snakeCurrentIndex: Int? = null,
    @kotlinx.serialization.SerialName("queueId") val camelQueueId: String? = null,
    @kotlinx.serialization.SerialName("queue_id") val snakeQueueId: String? = null,
    @kotlinx.serialization.SerialName("totalDuration") val camelTotalDuration: Long? = null,
    @kotlinx.serialization.SerialName("total_duration") val snakeTotalDuration: Long? = null,
) {
    val effectiveIndex: Int get() = snakeCurrentIndex ?: camelCurrentIndex ?: -1
    val effectiveQueueId: String get() = snakeQueueId ?: camelQueueId ?: ""
    val effectiveTotalDuration: Long get() = snakeTotalDuration ?: camelTotalDuration ?: 0L
}

data class StreamRangeResult(
    val bytesRead: Long,
    val statusCode: Int,
    val isPartialContent: Boolean,
    val etag: String = "",
    val contentLength: Long? = null,
    val contentRange: String? = null,
)

/** Validates HTTP Range/ETag response *before* opening the response body. */
internal fun validateStreamRangeHeaders(
    requestedOffset: Long,
    statusCode: Int,
    contentRange: String?,
    contentLength: Long?,
    expectedEtag: String?,
    responseEtag: String,
): String? {
    if (requestedOffset < 0L) return "negative requested offset"
    if (statusCode != 200 && statusCode != 206) return "unexpected status $statusCode"
    if (contentLength != null && contentLength < 0L) return "negative Content-Length"
    if (requestedOffset == 0L) {
        if (statusCode == 206) return "unsolicited partial content"
        return null
    }
    if (statusCode == 200) return null // Caller must restart, never append.
    val match = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")
        .matchEntire(contentRange?.trim().orEmpty()) ?: return "missing or malformed Content-Range"
    val first = match.groupValues[1].toLongOrNull() ?: return "invalid range start"
    val last = match.groupValues[2].toLongOrNull() ?: return "invalid range end"
    if (first != requestedOffset || last < first || last == Long.MAX_VALUE) return "wrong range offset/end"
    val totalText = match.groupValues[3]
    if (totalText != "*") {
        val total = totalText.toLongOrNull() ?: return "invalid range total"
        if (total <= last) return "impossible range total"
    }
    val expectedLength = last - first + 1L
    if (contentLength != null && contentLength != expectedLength) return "Content-Length disagrees with Content-Range"
    if (!expectedEtag.isNullOrBlank() && expectedEtag != responseEtag) return "ETag changed or absent"
    return null
}
