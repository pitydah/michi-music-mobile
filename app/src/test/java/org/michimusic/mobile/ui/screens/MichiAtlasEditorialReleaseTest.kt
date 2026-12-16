package org.michimusic.mobile.ui.screens

import java.security.KeyPairGenerator
import org.junit.Assert.*
import org.junit.Test

class MichiAtlasEditorialReleaseTest {
    private val registry = requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry(
        "fixture-v1", MichiAtlasEditorialCatalog.curatedKeys().sorted() + "fixture"))

    private fun fixturePin(): AtlasReleasePublicPin {
        val bytes = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public.encoded
        return AtlasReleasePublicPin("fixture-key", bytes.joinToString("") { "%02x".format(it.toInt() and 255) },
            atlasImportDigest(bytes), 1, 5)
    }

    @Test fun releaseFactoryRequiresExactRegistryAndValidPin() {
        val pin = fixturePin()
        val authority = requireNotNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 2, listOf(pin)))
        assertTrue(authority.verifier.isConfigured)
        assertEquals(2L, authority.verifier.policyVersion)
        assertNull(AtlasEditorialReleaseAuthority.create(registry, "0".repeat(64), 2, listOf(pin)))
        assertNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 0, listOf(pin)))
        assertNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 2, listOf(pin.copy(spkiSha256 = "0".repeat(64)))))
        assertNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 2, listOf(pin.copy(spkiDerHex = "aa"))))
        assertNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 2, listOf(pin, pin)))
        assertNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 2, listOf(pin.copy(lastRevision = 0))))
    }

    @Test fun emptyPolicyCanRevokeWithoutEnablingImport() {
        val authority = requireNotNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 3, emptyList()))
        assertFalse(authority.verifier.isConfigured)
        assertEquals(3L, authority.verifier.policyVersion)
        assertTrue(authority.verifier.policyDigest.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun validationPolicyRequiresMonotonicUpgradeFromHistoricalFingerprint() {
        // Pre-K37 empty-pin policy encoding (same registry, same version).
        val previous = java.io.ByteArrayOutputStream().let { buffer ->
            java.io.DataOutputStream(buffer).use { out ->
                out.writeLong(3L); out.writeInt(0); out.writeUTF(registry.sha256)
            }
            atlasImportDigest(buffer.toByteArray())
        }
        val same = requireNotNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 3, emptyList()))
        val newer = requireNotNull(AtlasEditorialReleaseAuthority.create(registry, registry.sha256, 4, emptyList()))
        assertFalse(atlasPolicyFloorAllows(3, previous, 3, same.verifier.policyDigest))
        assertTrue(atlasPolicyFloorAllows(3, previous, 4, newer.verifier.policyDigest))
        assertFalse(atlasPolicyFloorAllows(4, newer.verifier.policyDigest, 3, previous))
    }

    @Test fun recoveryDiagnosticIdentifiesBaseWithoutClaimingAuthentication() {
        val status = AtlasEditorialStatus.RecoveryBase(7, "a".repeat(64))
        val message = atlasEditorialStatusText(status)
        assertTrue(message.contains("cuarentena"))
        assertTrue(message.contains("revisión 7"))
        assertTrue(message.contains(status.canonicalDigest))
        assertFalse(message.contains("Paquete autenticado"))
    }

    @Test fun diagnosticDoesNotEquateMissingAuthorityWithRevocation() {
        assertNotEquals(atlasEditorialStatusText(AtlasEditorialStatus.NotConfigured),
            atlasEditorialStatusText(AtlasEditorialStatus.Quarantined))
        assertNotEquals(atlasEditorialStatusText(AtlasEditorialStatus.Unavailable),
            atlasEditorialStatusText(AtlasEditorialStatus.PolicyRejected))
        assertTrue(atlasEditorialStatusText(AtlasEditorialStatus.Verified(7, 3)).contains("revisión 7"))
    }
}
