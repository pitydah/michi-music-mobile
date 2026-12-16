package org.michimusic.mobile.artist

/** Shared by explicit single-artist refresh and foreground batch. A failed optional
 * provider stage is not evidence that the old field disappeared. Do not advance
 * the persisted freshness clock for an inconclusive response. */
private val ARTIST_PROFILE_QID = Regex("Q[1-9][0-9]{0,10}")

internal enum class ArtistProfileRefreshIssue { IDENTITY, TRANSIENT_STAGE, INCOMPLETE_RESPONSE }

internal fun artistProfileTransientOutcome(outcome: ArtistMetadataOutcome?): Boolean = when (outcome) {
    ArtistMetadataOutcome.HTTP_ERROR, ArtistMetadataOutcome.TIMEOUT, ArtistMetadataOutcome.NETWORK_ERROR,
    ArtistMetadataOutcome.DECODE_ERROR, ArtistMetadataOutcome.CACHE_ERROR -> true
    else -> false
}

internal fun artistProfileRefreshIssue(previous: ArtistExternalProfile, fetched: ArtistExternalProfile): ArtistProfileRefreshIssue? {
    if (canonicalArtistMbid(previous.mbid) != previous.mbid || fetched.mbid != previous.mbid)
        return ArtistProfileRefreshIssue.IDENTITY
    if ((fetched.wikidataQid != null && !ARTIST_PROFILE_QID.matches(fetched.wikidataQid)) ||
        (previous.wikidataQid != null && fetched.wikidataQid != null && previous.wikidataQid != fetched.wikidataQid))
        return ArtistProfileRefreshIssue.IDENTITY
    if (artistProfileTransientOutcome(fetched.biographyOutcome) || artistProfileTransientOutcome(fetched.portraitOutcome))
        return ArtistProfileRefreshIssue.TRANSIENT_STAGE
    if (previous.wikidataQid != null && fetched.wikidataQid == null)
        return ArtistProfileRefreshIssue.INCOMPLETE_RESPONSE
    if ((fetched.biographyOutcome == ArtistMetadataOutcome.SUCCESS && fetched.biography.isNullOrBlank()) ||
        (fetched.portraitOutcome == ArtistMetadataOutcome.SUCCESS && fetched.portrait == null) ||
        (fetched.biographyOutcome == null && !previous.biography.isNullOrBlank() && fetched.biography.isNullOrBlank()) ||
        (fetched.portraitOutcome == null && previous.portrait != null && fetched.portrait == null))
        return ArtistProfileRefreshIssue.INCOMPLETE_RESPONSE
    return null
}

/** A partial result can add independently verified facts, but cannot remove old facts,
 * transfer a QID or claim whole-profile freshness. Failed fields retain their payload
 * and record the current failure. Only the exact CAS path may persist this result. */
internal fun artistPartialProfileReplacement(previous: ArtistExternalProfile,
    fetched: ArtistExternalProfile): ArtistExternalProfile? {
    if (artistProfileRefreshIssue(previous, fetched) != ArtistProfileRefreshIssue.TRANSIENT_STAGE ||
        canonicalArtistMbid(previous.mbid) != previous.mbid || fetched.mbid != previous.mbid ||
        previous.wikidataQid != fetched.wikidataQid) return null
    val bioFailed = artistProfileTransientOutcome(fetched.biographyOutcome)
    val portraitFailed = artistProfileTransientOutcome(fetched.portraitOutcome)
    val bioNew = !bioFailed && fetched.biographyOutcome == ArtistMetadataOutcome.SUCCESS &&
        !fetched.biography.isNullOrBlank() && allowedArtistBiography(fetched.biography, fetched.biographySourceUrl)
    val portraitNew = !portraitFailed && fetched.portraitOutcome == ArtistMetadataOutcome.SUCCESS &&
        previous.wikidataQid?.let(ARTIST_PROFILE_QID::matches) == true &&
        fetched.portrait?.let(::allowedCommonsPortrait) == true
    if (!bioNew && !portraitNew) return null
    val replacement = previous.copy(
        biography = if (bioNew) fetched.biography else previous.biography,
        biographySourceUrl = if (bioNew) fetched.biographySourceUrl else previous.biographySourceUrl,
        biographyOutcome = if (bioNew || bioFailed) fetched.biographyOutcome else previous.biographyOutcome,
        portrait = if (portraitNew) fetched.portrait else previous.portrait,
        portraitOutcome = if (portraitNew || portraitFailed) fetched.portraitOutcome else previous.portraitOutcome,
    )
    // Do not write just a failure marker or advance a clock when no field improved.
    return replacement.takeIf { it.biography != previous.biography ||
        it.biographySourceUrl != previous.biographySourceUrl || it.portrait != previous.portrait }
}
internal fun artistExactProfileReplacementAllowed(previous: ArtistExternalProfile,
    replacement: ArtistExternalProfile): Boolean = artistProfileRefreshIssue(previous, replacement) == null ||
    artistPartialProfileReplacement(previous, replacement) == replacement
internal fun artistProfileReplacementPartial(profile: ArtistExternalProfile): Boolean =
    artistProfileTransientOutcome(profile.biographyOutcome) || artistProfileTransientOutcome(profile.portraitOutcome)
