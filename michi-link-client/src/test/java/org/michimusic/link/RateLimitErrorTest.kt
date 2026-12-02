@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.errors.LinkException

class RateLimitErrorTest {
    @Test
    fun `429 maps to RateLimited with Retry-After`() = runBlocking {
        val engine = MockEngine {
            respond(
                content = """{"error":{"code":"RATE_LIMITED","message":"slow down","details":{}}}""",
                status = HttpStatusCode.TooManyRequests,
                headers = headersOf(
                    HttpHeaders.ContentType to listOf("application/json"),
                    HttpHeaders.RetryAfter to listOf("42"),
                ),
            )
        }
        val client = LinkClient.createForTest(
            baseUrl = "http://127.0.0.1:7331",
            httpClient = HttpClient(engine) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            },
        )
        try {
            val result = client.getPlaybackState()
            assertTrue(result.isFailure)
            val error = result.exceptionOrNull()
            assertTrue(error is LinkException.RateLimited)
            assertEquals(42L, (error as LinkException.RateLimited).retryAfterSeconds)
        } finally {
            client.close()
        }
    }
}
