package org.michimusic.mobile.ui.screens

import java.security.interfaces.RSAPublicKey

/** Supplied by trusted Mobile release configuration, never by MAIP or SAF.
 * A new app release replaces this immutable policy. Revision intervals also
 * constrain reads of installed signed evidence.
 */
internal data class AtlasEditorialPin(
    val keyId: String,
    val publicKey: RSAPublicKey,
    val spkiSha256: String,
    val firstRevision: Long,
    val lastRevision: Long,
)

internal fun atlasEditorialVerifier(
    pins: List<AtlasEditorialPin>,
    registry: AtlasGenreRegistrySnapshot,
    policyVersion: Long = 1,
): AtlasEvidenceImportVerifier? =
    AtlasEvidenceImportVerifier.fromReleasePins(pins, registry, policyVersion)
