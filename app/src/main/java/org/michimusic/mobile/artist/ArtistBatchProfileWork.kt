package org.michimusic.mobile.artist

import org.michimusic.mobile.artist.artwork.artistRetryableArtworkReason

/** Profile is still a single persisted component. These observations are not a grant,
 * and no negative cache is created outside the existing persisted profile freshness. */
internal data class ArtistProfileWorkEvidence(val biographyAbsenceKnown: Boolean, val needsRepair: Boolean)
internal fun artistProfileWorkEvidence(profile: ArtistExternalProfile): ArtistProfileWorkEvidence {
    val absent = profile.biography.isNullOrBlank() && profile.biographyOutcome in setOf(
        ArtistMetadataOutcome.NO_IDENTITY, ArtistMetadataOutcome.NO_SITELINK, ArtistMetadataOutcome.NO_TEXT)
    val damaged = artistProfileTransientOutcome(profile.biographyOutcome) || artistProfileTransientOutcome(profile.portraitOutcome) ||
        (profile.biographyOutcome == ArtistMetadataOutcome.SUCCESS && profile.biography.isNullOrBlank()) ||
        (profile.portraitOutcome == ArtistMetadataOutcome.SUCCESS && profile.portrait == null)
    return ArtistProfileWorkEvidence(absent, damaged)
}

internal data class ArtistBatchWorkPolicy(val refreshProfile: Boolean, val repairArtwork: Boolean)
internal fun artistBatchWorkPolicy(mode: ArtistBatchMode, profilePersisted: Boolean, stale: Boolean,
    hasBiography: Boolean, needsArtwork: Boolean, damagedArtwork: Boolean = needsArtwork,
    forceRefreshAuthorized: Boolean = false, biographyAbsenceKnown: Boolean = false,
    profileNeedsRepair: Boolean = false): ArtistBatchWorkPolicy = ArtistBatchWorkPolicy(
    refreshProfile = !profilePersisted || profileNeedsRepair || (mode != ArtistBatchMode.REPAIR &&
        (stale || (!hasBiography && !biographyAbsenceKnown) || (mode == ArtistBatchMode.COMPLETE && forceRefreshAuthorized))),
    repairArtwork = if (mode == ArtistBatchMode.REPAIR) damagedArtwork else needsArtwork,
)

/** A retry only narrows fresh consent, never expands it. Legacy generic failures have
 * no per-field diagnosis; current mode and grants still apply to those rows. */
internal data class ArtistBatchRetryFields(val profile: Boolean, val artwork: Boolean) {
    fun permitted(grants: ArtistBatchDownloadGrants) = (profile && grants.profile) || (artwork && grants.artwork)
}
internal fun artistBatchRetryFields(reason: String?): ArtistBatchRetryFields = when {
    reason == "PROFILE_PROVIDER_RETRYABLE" -> ArtistBatchRetryFields(true, false)
    reason == "PROFILE_AND_ARTWORK_RETRYABLE" || reason == "PROVIDER_OR_PERSISTENCE_ERROR" -> ArtistBatchRetryFields(true, true)
    artistRetryableArtworkReason(reason) -> ArtistBatchRetryFields(false, true)
    else -> ArtistBatchRetryFields(true, true) // only used after existing row retry eligibility
}

/** Uncertain commits require a new observation, not an automatic retry. Keep an
 * independent recoverable cause when the other component is conclusively unavailable.
 * Do not hide an incompatible or unknown profile result behind a retry of artwork. */
internal fun artistBatchTerminalFailure(profile: String?, artwork: String?, denied: Boolean): String? {
    if (profile == "PROFILE_COMMIT_UNCERTAIN") return profile
    if (artwork == "ARTWORK_OPERATION_FAILED" || artwork == "ARTWORK_READBACK_UNVERIFIED") return artwork
    if (profile == "PROFILE_PROVIDER_RETRYABLE" && artistRetryableArtworkReason(artwork)) return "PROFILE_AND_ARTWORK_RETRYABLE"
    if (profile != null) return profile
    if (artistRetryableArtworkReason(artwork)) return artwork
    return if (denied) "WORK_NOT_AUTHORIZED" else artwork
}

/** The final status/coverage alone cannot resolve an uncertain mutation. New audit
 * resets the live series; post-download coverage is observational, not a commit receipt. */
internal fun artistDownloadRequiresAudit(state: ArtistBatchState): Boolean = state.rows.any {
    it.reason in setOf("PROFILE_COMMIT_UNCERTAIN", "ARTWORK_OPERATION_FAILED", "ARTWORK_READBACK_UNVERIFIED",
        "RECHECK_PERSISTED_STATE", "INTERRUPTED_RECHECK_PERSISTENCE", "LOCAL_READ_ERROR") ||
        (it.status in setOf(ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) && !it.retryableDownload())
}
