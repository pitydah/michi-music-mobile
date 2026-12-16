package org.michimusic.mobile.artist.artwork

/** Foreground batch slot CAS. Absence is an expected state, not permission to overwrite.
 * Manual selection and foreign identity always win; exact direct bindings are checked
 * by the Room adapter in the same transaction. No write permission is minted here. */
internal fun artistBatchArtworkSlotMatches(
    expected: ArtistManualArtworkSnapshot,
    actualAssetId: String?, actualRevision: Long?, actualMbid: String?, actualManual: Boolean,
    expectedMbid: String, existingLinkAsset: String?,
): Boolean {
    if (expectedMbid.isBlank() || actualManual || (actualAssetId == null) != (actualRevision == null) ||
        expected.assetId != actualAssetId || expected.revision != actualRevision) return false
    if (actualAssetId == null) return actualMbid == null && existingLinkAsset == null
    return actualAssetId.isNotBlank() && actualRevision!! >= 0 && actualMbid == expectedMbid &&
        (existingLinkAsset == null || existingLinkAsset == actualAssetId)
}
