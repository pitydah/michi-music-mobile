package org.michimusic.link

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.dto.FeatureDeclaration
import org.michimusic.link.dto.ServerInfoDto

/** MIM-03: missing, explicit-empty and explicit-false feature maps are distinct. */
class ServerFeatureTruthTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `absent features returns null and preserves history`() {
        val info = json.decodeFromString<ServerInfoDto>("""{"service":"michi-micro-server"}""")
        assertNull(info.verifiedFeatures)
        assertEquals(listOf("aircat"), mergeServerFeatures(listOf("aircat"), info))
    }

    @Test
    fun `explicit empty features clears history`() {
        val info = json.decodeFromString<ServerInfoDto>("""{"service":"michi-micro-server","features":{}}""")
        assertEquals(emptyList<String>(), info.verifiedFeatures)
        assertEquals(emptyList<String>(), mergeServerFeatures(listOf("aircat"), info))
    }

    @Test
    fun `explicit false feature is not treated as enabled`() {
        val info = json.decodeFromString<ServerInfoDto>(
            """{"service":"michi-micro-server","features":{"playback":false,"aircat_original_v1":true}}""",
        )
        assertEquals(listOf("aircat_original_v1"), info.verifiedFeatures)
        assertEquals(listOf("aircat_original_v1"), mergeServerFeatures(listOf("legacy"), info))
    }

    @Test
    fun `canonical feature declarations accept only JSON booleans`() {
        val info = json.decodeFromString<ServerInfoDto>(
            """
            {"service":"michi-micro-server","features":{
              "bool_true":true,
              "bool_false":false,
              "string_true":"true",
              "string_false":"false",
              "string_TRUE":"TRUE",
              "string_FALSE":"FALSE",
              "string_yes":"yes",
              "number_one":1,
              "number_zero":0,
              "object":{"enabled":true},
              "array":[true],
              "null_value":null
            }}
            """.trimIndent(),
        )

        assertEquals(FeatureDeclaration.ENABLED, info.featureDeclaration("bool_true"))
        assertEquals(FeatureDeclaration.DISABLED, info.featureDeclaration("bool_false"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("string_true"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("string_false"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("string_TRUE"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("string_FALSE"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("string_yes"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("number_one"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("number_zero"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("object"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("array"))
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("null_value"))
        assertEquals(FeatureDeclaration.ABSENT, info.featureDeclaration("pair_start_v1"))
    }

    @Test
    fun `an explicit null feature is invalid and never verified`() {
        val info = json.decodeFromString<ServerInfoDto>(
            """{"service":"michi-micro-server","features":{"pair_start_v1":null,"playback":true}}""",
        )
        assertEquals(FeatureDeclaration.INVALID, info.featureDeclaration("pair_start_v1"))
        assertEquals(setOf("playback"), info.verifiedFeatures?.toSet())
    }

    @Test
    fun `verified features only accept real booleans and the literal true string`() {
        val info = json.decodeFromString<ServerInfoDto>(
            """
            {"service":"michi-micro-server","features":{
              "bool_true":true,
              "string_true":"TRUE",
              "bool_false":false,
              "string_false":"false",
              "yes":"yes",
              "number":1,
              "object":{"enabled":true},
              "array":[true]
            }}
            """.trimIndent(),
        )

        assertEquals(setOf("bool_true", "string_true"), info.verifiedFeatures?.toSet())
    }

    @Test
    fun `token refresh requires a strict true value`() {
        val authTrue = json.decodeFromString<ServerInfoDto>(
            """{"service":"michi-micro-server","auth":{"token_refresh":true},"features":{"token_refresh":false}}""",
        )
        assertTrue(authTrue.effectiveTokenRefresh)

        val featureTrue = json.decodeFromString<ServerInfoDto>(
            """{"service":"michi-micro-server","features":{"token_refresh":"true"}}""",
        )
        assertTrue(featureTrue.effectiveTokenRefresh)

        val stringFalse = json.decodeFromString<ServerInfoDto>(
            """{"service":"michi-micro-server","features":{"token_refresh":"false"}}""",
        )
        assertFalse(stringFalse.effectiveTokenRefresh)

        val invalid = json.decodeFromString<ServerInfoDto>(
            """{"service":"michi-micro-server","features":{"token_refresh":"yes"}}""",
        )
        assertFalse(invalid.effectiveTokenRefresh)
    }
}
