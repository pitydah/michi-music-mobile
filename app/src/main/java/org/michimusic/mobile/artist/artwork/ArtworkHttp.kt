package org.michimusic.mobile.artist.artwork

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.michimusic.mobile.artist.ArtistEnrichmentService
import org.michimusic.mobile.artist.ArtistProviderQuotaAuthority
import org.michimusic.mobile.artist.ArtistProviderQuotaScope
import org.michimusic.mobile.artist.DEFAULT_503_FALLBACK_MS
import org.michimusic.mobile.artist.DEFAULT_QUOTA_FALLBACK_MS
import org.michimusic.mobile.artist.MAX_EXPLICIT_RETRY_AFTER_MS
import org.michimusic.mobile.artist.MAX_RETRY_AFTER_MS
import org.michimusic.mobile.artist.MIN_QUOTA_WINDOW_MS
import org.michimusic.mobile.artist.parseDurableRetryAfterMs
import org.michimusic.mobile.artist.parseExplicitRetryAfterMs
import org.michimusic.mobile.artist.retryAfterDelayMs
import org.michimusic.mobile.network.MICHI_HTTP_USER_AGENT
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class ArtworkHttpException(
    val status: Int,
    val retryAfterMs: Long = 0L,
    message: String? = null,
    val providerHost: String? = null,
    val explicitRetryAfterMs: Long? = null,
) : IOException(message ?: "Proveedor HTTP $status") {
    val providerScope: ArtistProviderQuotaScope get() = ArtistProviderQuotaScope.forHost(providerHost)
}

/**
 * Bounded, origin-checked metadata transport for artwork providers. Redirects are never
 * followed and every response is capped before parsing.
 */
class ArtworkHttp(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val quotaAuthorityProvider: () -> ArtistProviderQuotaAuthority? = { ArtistEnrichmentService.quotaAuthority },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * [headers] exists so a provider can authenticate without putting its key in the
     * URL: query strings end up in caches, logs and traffic counters, headers do not.
     */
    suspend fun readJson(
        url: String,
        allowedHosts: Set<String>,
        headers: Map<String, String> = emptyMap(),
    ): JsonObject {
        val body = readBytes(url, allowedHosts, MAX_JSON_BYTES, headers) { response ->
            if (response.header("Content-Type")?.contains("json", ignoreCase = true) != true) {
                throw IOException("Proveedor no devolvió JSON")
            }
        }
        return try {
            json.parseToJsonElement(body.toString(Charsets.UTF_8)) as? JsonObject
                ?: throw IOException("Estructura JSON no válida")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw ArtworkDecodeException("JSON de proveedor no válido", error)
        }
    }

    suspend fun readText(url: String, allowedHosts: Set<String>, maxBytes: Int = MAX_ORIGIN_BYTES): String =
        readBytes(url, allowedHosts, maxBytes, emptyMap()) { response ->
            if (response.header("Content-Type")?.contains("html", ignoreCase = true) != true) {
                throw IOException("Origen sin HTML")
            }
        }.toString(Charsets.UTF_8)

    private suspend fun readBytes(
        url: String,
        allowedHosts: Set<String>,
        maxBytes: Int,
        headers: Map<String, String>,
        validate: (Response) -> Unit,
    ): ByteArray {
        val host = url.toHttpUrlOrNull()?.host
        val scope = ArtistProviderQuotaScope.forHost(host)
        val authority = quotaAuthorityProvider()
        return readWithRetry(scope, host, authority) {
            readOnce(url, allowedHosts, maxBytes, headers, validate)
        }
    }

    private suspend fun readWithRetry(
        scope: ArtistProviderQuotaScope,
        host: String?,
        authority: ArtistProviderQuotaAuthority?,
        block: suspend () -> ByteArray,
    ): ByteArray {
        var retries = 0
        while (true) {
            // R5.1.5 T04 / T07: Check durable cooldown before EVERY attempt, including retries.
            val activeUntil = authority?.activeCooldownUntil(scope) ?: 0L
            val nowCheck = clock()
            if (activeUntil > nowCheck) {
                throw ArtworkHttpException(
                    status = 429,
                    retryAfterMs = (activeUntil - nowCheck).coerceAtLeast(MIN_QUOTA_WINDOW_MS),
                    message = "Proveedor en espera por cuota (${scope.displayNameEs})",
                    providerHost = host,
                )
            }
            try {
                return block()
            } catch (error: ArtworkHttpException) {
                if (error.status != 429 && error.status != 503) throw error
                val durableWait = error.retryAfterMs.coerceIn(MIN_QUOTA_WINDOW_MS, MAX_EXPLICIT_RETRY_AFTER_MS)
                val exceedsInlineRetryWindow = error.explicitRetryAfterMs != null && error.explicitRetryAfterMs > MAX_RETRY_AFTER_MS
                if (retries >= 2 || exceedsInlineRetryWindow) {
                    authority?.recordQuota(scope, durableWait)
                    throw ArtworkHttpException(error.status, durableWait, error.message, error.providerHost, error.explicitRetryAfterMs)
                }
                val wait = error.explicitRetryAfterMs ?: (1_000L shl retries)
                if (wait > 0L) {
                    delay(wait.coerceAtMost(MAX_RETRY_AFTER_MS))
                }
                retries++
            }
        }
    }

    private suspend fun readOnce(
        url: String,
        allowedHosts: Set<String>,
        maxBytes: Int,
        headers: Map<String, String>,
        validate: (Response) -> Unit,
    ): ByteArray = suspendCancellableCoroutine { continuation ->
        val endpoint = url.toHttpUrlOrNull()
        if (endpoint == null || endpoint.scheme != "https" || endpoint.host !in allowedHosts) {
            continuation.resumeWithException(IOException("Origen de artwork no autorizado"))
            return@suspendCancellableCoroutine
        }
        val request = Request.Builder().url(endpoint)
            .header("User-Agent", MICHI_HTTP_USER_AGENT)
            .header("Accept", "application/json, text/html;q=0.8")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val bytes = response.use {
                        if (!it.isSuccessful) {
                            val rawRetry = it.header("Retry-After")
                            val now = clock()
                            val fallback = if (it.code == 503) DEFAULT_503_FALLBACK_MS else DEFAULT_QUOTA_FALLBACK_MS
                            throw ArtworkHttpException(
                                status = it.code,
                                retryAfterMs = if (it.code == 429 || it.code == 503) {
                                    parseDurableRetryAfterMs(rawRetry, now, MAX_EXPLICIT_RETRY_AFTER_MS, fallback)
                                } else {
                                    retryAfterDelayMs(rawRetry)
                                },
                                providerHost = endpoint.host,
                                explicitRetryAfterMs = if (it.code == 429 || it.code == 503) {
                                    parseExplicitRetryAfterMs(rawRetry, now, MAX_EXPLICIT_RETRY_AFTER_MS)
                                } else {
                                    null
                                },
                            )
                        }
                        validate(it)
                        it.body?.byteStream()?.use { stream ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                if (output.size() + count > maxBytes) {
                                    throw IOException("Respuesta de artwork demasiado grande")
                                }
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        } ?: throw IOException("Respuesta vacía")
                    }
                    if (continuation.isActive) continuation.resume(bytes)
                } catch (error: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        })
    }
}

class ArtworkDecodeException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal const val MAX_JSON_BYTES = 256 * 1024
internal const val MAX_ORIGIN_BYTES = 600 * 1024
