package org.michimusic.link.identity

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * MIM07/M3: classify the three pairing payloads without granting trust.
 *
 * - Home admin QR: `michi.aircat.home.enrollment.v1` (validated by the Home
 *   enrollment policy, never by legacy PIN code).
 * - Canonical Link QR: `michi://pair` (session + server identity).
 * - Legacy Micro QR: a raw `legacy_server_code_v1` UUID, claimed through the
 *   public `/pair/qr/{uuid}/claim` endpoint.
 */
sealed interface PairingQrPayload {
    data class HomeEnrollment(val raw: String) : PairingQrPayload
    data class CanonicalLink(val raw: String) : PairingQrPayload
    data class LegacyServerCode(val raw: String, val code: String) : PairingQrPayload
    data class Invalid(val message: String) : PairingQrPayload
}

object PairingQrClassifier {
    const val MAX_LENGTH = 4096
    const val HOME_TYPE = "michi.aircat.home.enrollment.v1"
    const val LEGACY_TYPE = "legacy_server_code_v1"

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
            when (type) {
                HOME_TYPE -> return PairingQrPayload.HomeEnrollment(text)
                LEGACY_TYPE -> {
                    val code = (obj["qr_code"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["code"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["uuid"] as? JsonPrimitive)?.contentOrNull
                    if (code != null && uuid.matches(code)) {
                        return PairingQrPayload.LegacyServerCode(text, code.lowercase())
                    }
                    return PairingQrPayload.Invalid("El QR legacy no contiene un UUID válido.")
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
}
