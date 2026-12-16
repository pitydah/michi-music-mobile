package org.michimusic.mobile.artist

import java.security.MessageDigest
import java.util.Locale

/** Evidence for presentation only. Neither a review nor a dismissal grants write authority. */
internal data class ArtistVariantComparison(
    val credit: String,
    val albumIds: List<String>,
    val trackCount: Int,
    val verifiedCount: Int,
    val mbids: List<String>,
)

internal object ArtistVariantReviewEvidence {
    /** All occurrences, not merely the set of non-null identifiers, must corroborate a merge.
     * The grouping API historically accepts opaque verified IDs; its production reader validates MBIDs.
     */
    fun completeSharedIdentity(rows: List<ArtistMembershipOccurrence>): String? {
        if (rows.isEmpty() || rows.first().libraryId.isNullOrBlank() || rows.first().libraryId == "SCOPE_ALL" || rows.map { it.libraryId }.distinct().size != 1 ||
            rows.map { it.literalCredit.trim() }.distinct().size < 2 ||
            rows.any { it.albumId.isBlank() || it.trackIdentity.isBlank() || it.literalCredit.isBlank() } ||
            rows.map { it.trackIdentity }.distinct().size != rows.size) return null
        val ids = rows.map { it.verifiedMbid?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotBlank)
            ?: return null }
        return ids.distinct().singleOrNull()
    }

    fun compare(hint: ArtistVariantHint, rows: List<ArtistMembershipOccurrence>): List<ArtistVariantComparison> =
        hint.credits.distinct().map { credit ->
            val members = rows.filter { it.libraryId == hint.libraryId && it.literalCredit.trim() == credit }
                .distinctBy { Triple(it.albumId, it.trackIdentity, it.verifiedMbid) }
            ArtistVariantComparison(credit, members.map { it.albumId }.distinct().sorted(),
                members.map { it.trackIdentity }.distinct().size,
                members.filter { canonicalArtistMbid(it.verifiedMbid) != null }.map { it.trackIdentity }.distinct().size,
                members.mapNotNull { canonicalArtistMbid(it.verifiedMbid) }.distinct().sorted())
        }

    /** Exact, order-independent receipt for a user decision to keep SPELLING variants separate.
     * Never dismiss a same-literal homonym or an incomplete/contradictory snapshot. Persist only the digest.
     */
    fun separationReceipt(rootSource: String, rootEpoch: Long, scopeKey: String,
                          hint: ArtistVariantHint, rows: List<ArtistMembershipOccurrence>): String? {
        if (rootSource.isBlank() || rootEpoch < 0 || scopeKey.isBlank() || hint.credits.size < 2 ||
            hint.credits.distinct().size != hint.credits.size || hint.credits.any(String::isBlank) ||
            hint.reviewChoices.any { it.conflictingEvidence }) return null
        val members = rows.filter { it.libraryId == hint.libraryId && it.literalCredit.trim() in hint.credits }
        if (members.isEmpty() || members.size > 4096 || members.any {
                it.trackIdentity.isBlank() || it.albumId.isBlank() ||
                    (it.verifiedMbid != null && canonicalArtistMbid(it.verifiedMbid) == null)
            } || members.map { it.trackIdentity }.distinct().size != members.size ||
            members.map { it.literalCredit.trim() }.toSet() != hint.credits.toSet() ||
            members.map { it.albumId }.toSet() != hint.albumIds.toSet() ||
            completeSharedIdentity(members) != null) return null
        val digest = MessageDigest.getInstance("SHA-256")
        // Length-prefixed fields avoid delimiter collisions, including embedded NULs in track identities.
        fun add(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        listOf("ARTFIX3-separation-v1", rootSource, rootEpoch.toString(), scopeKey,
            hint.libraryId.orEmpty(), hint.reason.name).forEach(::add)
        members.sortedWith(compareBy({ it.literalCredit.trim() }, { it.albumId }, { it.trackIdentity })).forEach {
            add(it.literalCredit.trim()); add(it.albumId); add(it.trackIdentity)
            add(canonicalArtistMbid(it.verifiedMbid).orEmpty()); add(it.exactTrackConfirmed.toString())
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
