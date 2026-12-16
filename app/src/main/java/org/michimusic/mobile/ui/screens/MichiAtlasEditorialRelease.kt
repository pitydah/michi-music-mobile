package org.michimusic.mobile.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec

/** Values supplied by the trusted, versioned Mobile release configuration.
 * Never parse this configuration from SAF, MAIP, preferences or network input.
 * Hex avoids permissive base64 decoders and does not depend on Android APIs.
 */
internal data class AtlasReleasePublicPin(
    val keyId: String,
    val spkiDerHex: String,
    val spkiSha256: String,
    val firstRevision: Long,
    val lastRevision: Long,
)

internal class AtlasEditorialReleaseAuthority private constructor(
    val verifier: AtlasEvidenceImportVerifier,
) {
    companion object {
        /** Build once off-main by the release composition root. No default pins.
         * Empty pins are valid for a deliberate revocation-only policy; they
         * advance the policy floor but cannot authorize an import.
         */
        fun create(registry: AtlasGenreRegistrySnapshot, expectedRegistrySha256: String,
            policyVersion: Long, pins: List<AtlasReleasePublicPin>): AtlasEditorialReleaseAuthority? {
            if (policyVersion <= 0 || pins.size > 16 ||
                !expectedRegistrySha256.matches(Regex("[0-9a-f]{64}")) ||
                registry.sha256 != expectedRegistrySha256) return null
            val snapshot = pins.toList()
            val decoded = try {
                val factory = if (snapshot.isEmpty()) null else KeyFactory.getInstance("RSA")
                snapshot.map { pin ->
                    val hex = pin.spkiDerHex
                    if (hex.length !in 2..2048 || hex.length % 2 != 0 ||
                        !hex.matches(Regex("[0-9a-f]+"))) return null
                    val bytes = ByteArray(hex.length / 2) { i ->
                        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                    }
                    if (atlasImportDigest(bytes) != pin.spkiSha256) return null
                    val key = factory?.generatePublic(X509EncodedKeySpec(bytes)) as? RSAPublicKey ?: return null
                    if (!key.encoded.contentEquals(bytes)) return null
                    AtlasEditorialPin(pin.keyId, key, pin.spkiSha256, pin.firstRevision, pin.lastRevision)
                }
            } catch (_: GeneralSecurityException) { return null }
              catch (_: IllegalArgumentException) { return null }
              catch (_: SecurityException) { return null }
              catch (_: java.security.ProviderException) { return null }
            return atlasEditorialVerifier(decoded, registry, policyVersion)?.let(::AtlasEditorialReleaseAuthority)
        }
    }
}

// A trusted Mobile host may wrap its existing library surface. Default stays
// null, with no I/O, key generation, runtime configuration or global setter.
internal val LocalAtlasEditorialAuthority = staticCompositionLocalOf<AtlasEditorialReleaseAuthority?> { null }

@Composable
internal fun MichiAtlasEditorialAuthorityHost(authority: AtlasEditorialReleaseAuthority?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAtlasEditorialAuthority provides authority, content = content)
}

internal sealed interface AtlasEditorialStatus {
    data object NotConfigured : AtlasEditorialStatus
    data object UnconfiguredWithLocalData : AtlasEditorialStatus
    data object Empty : AtlasEditorialStatus
    data object NoActiveSigners : AtlasEditorialStatus
    data object Quarantined : AtlasEditorialStatus
    // Only structural recovery information, never a proof of editorial trust.
    data class RecoveryBase(val revision: Long, val canonicalDigest: String) : AtlasEditorialStatus
    data object PolicyRejected : AtlasEditorialStatus
    data object Unavailable : AtlasEditorialStatus
    data class Verified(val revision: Long, val recordCount: Int) : AtlasEditorialStatus
}

internal fun atlasEditorialStatusText(status: AtlasEditorialStatus): String = when (status) {
    AtlasEditorialStatus.NotConfigured -> "Ampliación documental no configurada."
    AtlasEditorialStatus.UnconfiguredWithLocalData -> "Hay rastros de estado editorial local sin autoridad configurada. No se recuperarán ni mostrarán datos ampliables."
    AtlasEditorialStatus.Empty -> "Autoridad editorial configurada. No hay un paquete adicional instalado."
    AtlasEditorialStatus.NoActiveSigners -> "Política editorial sin firmantes activos. No se admiten importaciones."
    AtlasEditorialStatus.Quarantined -> "Conocimiento ampliable en cuarentena: no supera la política editorial vigente."
    is AtlasEditorialStatus.RecoveryBase -> "Corpus en cuarentena. Base local para reconciliación: revisión ${status.revision}, SHA-256 MAE ${status.canonicalDigest}. No acredita firma ni derechos."
    AtlasEditorialStatus.PolicyRejected -> "Política editorial no admitida. El conocimiento ampliable permanece oculto."
    AtlasEditorialStatus.Unavailable -> "No se pudo comprobar el corpus documental local. No se mostrará contenido antiguo."
    is AtlasEditorialStatus.Verified -> "Paquete autenticado: revisión ${status.revision} · ${status.recordCount} fichas adicionales."
}
