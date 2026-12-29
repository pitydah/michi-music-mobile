package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Locale

/** Local tags from one freshly read occurrence. Never combine IDs from different files. */
internal data class ArtistVariantTrackInput(
    val occurrence: ArtistContextOccurrence,
    val literalCredit: String,
    val tags: EmbeddedArtistTags?,
)

internal enum class ArtistVariantTrackStatus { CORROBORATED_FOR_REVIEW, MISSING_TAGS, CONFLICT, PROVIDER_BLOCKED, FAILED }
internal data class ArtistVariantTrackReview(
    val occurrence: ArtistContextOccurrence,
    val credit: String,
    val status: ArtistVariantTrackStatus,
    val reason: MusicBrainzCreditProofResult.Reason? = null,
    // Bind review evidence to the exact recording and release, not just the artist MBID.
    val claim: MusicBrainzCreditClaim? = null,
)
internal data class ArtistVariantTrackReport(
    val candidateMbid: String,
    val rows: List<ArtistVariantTrackReview>,
    val requestsStarted: Int,
) {
    /** Review evidence only; never an identity grant or a write permit. */
    val fullyCorroboratedForReview: Boolean get() = rows.isNotEmpty() &&
        rows.all { it.status == ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW }
}

/** Explicit selection + exact local membership + independent recording/release verification.
 * No store, profile write, artwork or IO outside the injected gateway. One bounded session.
 * A caller must supply a fresh independent local read and bind current() to its root/epoch.
 */
internal class ArtistVariantTrackCorroboration(private val gateway: ArtistEnrichmentGateway) {
    suspend fun review(
        selectedCandidate: String,
        offeredCandidates: Set<String>,
        expected: Map<ArtistContextOccurrence, String>,
        inputs: List<ArtistVariantTrackInput>,
        consent: Boolean,
        current: suspend () -> Boolean,
    ): ArtistVariantTrackReport {
        val mbid = requireNotNull(canonicalArtistMbid(selectedCandidate))
        require(consent && offeredCandidates.any { canonicalArtistMbid(it) == mbid })
        require(expected.size in 1..MAX_VARIANT_TRACK_REVIEW_SIZE && inputs.size == expected.size)
        require(inputs.map { it.occurrence }.toSet() == expected.keys &&
            inputs.all { it.occurrence.isValid() && it.literalCredit.isNotBlank() && expected[it.occurrence] == it.literalCredit })
        suspend fun checkpoint() {
            currentCoroutineContext().ensureActive()
            if (!current()) throw CancellationException("El contexto musical cambió")
            currentCoroutineContext().ensureActive()
        }
        checkpoint()
        val responses = mutableMapOf<MusicBrainzCreditClaim, MusicBrainzCreditProofResult?>()
        val rows = mutableListOf<ArtistVariantTrackReview>()
        var calls = 0
        for (input in inputs) {
            checkpoint()
            val tags = input.tags
            val expectedName = input.literalCredit.trim().lowercase(Locale.ROOT)
            val names = tags?.creditedNames.orEmpty().map { it.trim().lowercase(Locale.ROOT) }.distinct()
            val ids = tags?.artistMbids.orEmpty()
            val recording = tags?.recordingMbids?.singleOrNull()?.let(::canonicalArtistMbid)
            val release = tags?.releaseMbids?.singleOrNull()?.let(::canonicalArtistMbid)
            val status = when {
                tags == null || ids.isEmpty() || names.isEmpty() -> ArtistVariantTrackStatus.MISSING_TAGS
                names != listOf(expectedName) || ids.size != 1 || canonicalArtistMbid(ids.single()) != mbid -> ArtistVariantTrackStatus.CONFLICT
                tags.recordingMbids.size > 1 || tags.releaseMbids.size > 1 -> ArtistVariantTrackStatus.CONFLICT
                recording == null || release == null -> ArtistVariantTrackStatus.MISSING_TAGS
                else -> null
            }
            if (status != null) {
                rows += ArtistVariantTrackReview(input.occurrence, input.literalCredit, status)
                continue
            }
            val claim = MusicBrainzCreditClaim(mbid, recording, release, VerifiedCreditRole.TRACK_ARTIST)
            if (!responses.containsKey(claim)) {
                checkpoint()
                calls++
                responses[claim] = try { gateway.corroborateStructuredCredit(claim) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
                checkpoint()
            }
            val answer = responses[claim]
            val result = when (answer) {
                is MusicBrainzCreditProofResult.CorroboratedForReview ->
                    if (canonicalArtistMbid(answer.artistMbid) == mbid && answer.role == claim.role)
                        ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW else ArtistVariantTrackStatus.CONFLICT
                is MusicBrainzCreditProofResult.Blocked -> ArtistVariantTrackStatus.PROVIDER_BLOCKED
                null -> ArtistVariantTrackStatus.FAILED
            }
            rows += ArtistVariantTrackReview(input.occurrence, input.literalCredit, result,
                (answer as? MusicBrainzCreditProofResult.Blocked)?.reason,
                claim.takeIf { result == ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW })
        }
        checkpoint()
        return ArtistVariantTrackReport(mbid, rows.toList(), calls)
    }

    companion object {
        /** R5.1.5 R08: Preserves the canonical verifier budget (24 tracks per review request). */
        const val MAX_VARIANT_TRACK_REVIEW_SIZE: Int = 24
    }
}
