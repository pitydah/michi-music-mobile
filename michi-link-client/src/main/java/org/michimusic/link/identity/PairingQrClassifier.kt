package org.michimusic.link.identity

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI

/**
 * MIM07/M3: classify the three pairing payloads without granting trust.
 *
 * - Home admin QR: `michi.aircat.home.enrollment.v1` (validated by the Home
 *   enrollment policy, never by legacy PIN code).
 * - Canonical Link QR: `michi://pair` (session + server identity).
 * - Legacy Micro QR: a raw `legacy_server_code_v1` UUID, or the R1.7.3
 *   `{"michi":"v1","url":"…","code":"UUID"}` envelope. The declared URL is
 *   never used as a network destination; it only binds the code to an already
 *   discovered and verified peer.
 */
sealed interface PairingQrPayload {
    data class HomeEnrollment(val raw: String) : PairingQrPayload
    data class CanonicalLink(val raw: String) : PairingQrPayload
    data class LegacyServerCode(
        val raw: String,
        val code: String,
        val declaredUrl: String? = null,
    ) : PairingQrPayload
    data class Invalid(val message: String) : PairingQrPayload
}

object PairingQrClassifier {
    const val MAX_LENGTH = 4096
    const val HOME_TYPE = "michi.aircat.home.enrollment.v1"
    const val LEGACY_TYPE = "legacy_server_code_v1"
    const val LEGACY_V1_VERSION = "v1"

    private val uuid = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
    )
    private val json = Json { ignoreUnknownKeys = false }

    fun classify(raw: String): PairingQrPayload {
        val text = raw.trim()
        if (text.isEmpty()) return PairingQrPayload.Invalid("El código QR está vacío.")
        if (text.length > MAX_LENGTH) {
            return PairingQrPayload.Invalid("El código QR excede el tamaño permitido.")
        }
        if (text.startsWith("michi://pair")) {
            return PairingQrPayload.CanonicalLink(text)
        }
        if (uuid.matches(text)) {
            return PairingQrPayload.LegacyServerCode(text, text.lowercase())
        }
        if (text.startsWith("{")) {
            val obj = runCatching {
                json.parseToJsonElement(text) as? JsonObject
            }.getOrNull() ?: return PairingQrPayload.Invalid("El QR JSON no es válido.")
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val version = (obj["michi"] as? JsonPrimitive)?.contentOrNull
            when {
                type == HOME_TYPE -> return PairingQrPayload.HomeEnrollment(text)
                type == LEGACY_TYPE -> {
                    if (version != null && version != LEGACY_V1_VERSION) {
                        return PairingQrPayload.Invalid(
                            "Versión de QR legacy no soportada: $version.",
                        )
                    }
                    val legacyUrl = (obj["url"] as? JsonPrimitive)?.contentOrNull
                    if (legacyUrl != null && !isSafeDeclaredUrl(legacyUrl)) {
                        return PairingQrPayload.Invalid(
                            "El QR legacy contiene una URL inválida.",
                        )
                    }
                    val code = (obj["qr_code"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["code"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["uuid"] as? JsonPrimitive)?.contentOrNull
                    if (code != null && uuid.matches(code)) {
                        return PairingQrPayload.LegacyServerCode(
                            text,
                            code.lowercase(),
                            legacyUrl,
                        )
                    }
                    return PairingQrPayload.Invalid("El QR legacy no contiene un UUID válido.")
                }
                version != null -> {
                    // M71-01: the real R1.7.3 payload. Only the supported version
                    // is accepted and every field is validated before use.
                    if (version != LEGACY_V1_VERSION) {
                        return PairingQrPayload.Invalid(
                            "Versión de QR legacy no soportada: $version.",
                        )
                    }
                    val code = (obj["code"] as? JsonPrimitive)?.contentOrNull
                    if (code == null || !uuid.matches(code)) {
                        return PairingQrPayload.Invalid(
                            "El QR legacy michi/v1 no contiene un UUID válido.",
                        )
                    }
                    val url = (obj["url"] as? JsonPrimitive)?.contentOrNull
                    if (url == null || !isSafeDeclaredUrl(url)) {
                        return PairingQrPayload.Invalid(
                            "El QR legacy michi/v1 contiene una URL inválida.",
                        )
                    }
                    return PairingQrPayload.LegacyServerCode(text, code.lowercase(), url)
                }
                else -> return PairingQrPayload.Invalid(
                    "Tipo de QR no soportado: ${type.ifBlank { "desconocido" }}.",
                )
            }
        }
        return PairingQrPayload.Invalid(
            "El QR no es Home, ni michi://pair, ni un código legacy autorizado.",
        )
    }

    /**
     * Syntactic validation only. The URL is never dialled: it identifies the
     * declared server so the caller can require an exact match with a
     * discovered, identity-verified peer.
     */
    fun isSafeDeclaredUrl(raw: String): Boolean = runCatching {
        if (raw.any { it.isWhitespace() }) return false
        val uri = URI(raw)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false
        if (uri.host.isNullOrBlank()) return false
        if (uri.userInfo != null || uri.fragment != null || uri.query != null) return false
        val path = uri.path.orEmpty()
        if (path.isNotEmpty() && path != "/") return false
        if (uri.port == 0 || uri.port > 65535) return false
        true
    }.getOrDefault(false)
}
