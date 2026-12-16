package org.michimusic.mobile.artist.artwork

/** Evidence from one foreground resolution, never a durable grant or a provider retry loop. */
enum class ArtworkRecoveryIssue {
    NO_MATCH, INSUFFICIENT_QUALITY, REJECTED, PROVIDER_FAILURE, PROVIDER_RETRYABLE, DOWNLOAD_ERROR, CACHE_ERROR,
}

/** Retain the strongest observed cause for each still-unfilled requested slot.
 * A later successful selection removes that slot from the terminal diagnosis. */
internal class ArtistArtworkRecoveryTrace {
    private val issues = mutableMapOf<ArtworkSlot, ArtworkRecoveryIssue>()
    fun record(slots: Collection<ArtworkSlot>, issue: ArtworkRecoveryIssue) {
        for (slot in slots) {
            val previous = issues[slot]
            if (previous == null || issue.ordinal > previous.ordinal) issues[slot] = issue
        }
    }

    fun finish(pending: Set<ArtworkSlot>): Map<ArtworkSlot, ArtworkRecoveryIssue> =
        issues.filterKeys { it in pending }.toMap()
}

/** Only slots still missing after an independent local readback are actionable.
 * Report status alone is not proof of persistence or a license to retry. */
internal fun artistArtworkRecoveryReason(report: ArtworkResolutionReport,
    pending: Set<ArtworkSlot>): String? {
    if (pending.isEmpty()) return null
    val issue = report.slotIssues.filterKeys { it in pending }.values.maxByOrNull { it.ordinal }
        ?: if (report.slotIssues.isNotEmpty()) null else when (report.status) {
            ArtworkLoadStatus.CACHE_ERROR -> ArtworkRecoveryIssue.CACHE_ERROR
            ArtworkLoadStatus.REJECTED -> ArtworkRecoveryIssue.REJECTED
            ArtworkLoadStatus.NO_IMAGE -> ArtworkRecoveryIssue.NO_MATCH
            ArtworkLoadStatus.PROVIDER_ERROR -> ArtworkRecoveryIssue.PROVIDER_FAILURE
            else -> null
        }
    return when (issue) {
        ArtworkRecoveryIssue.NO_MATCH -> "ARTWORK_NO_MATCH"
        ArtworkRecoveryIssue.INSUFFICIENT_QUALITY -> "ARTWORK_QUALITY_INSUFFICIENT"
        ArtworkRecoveryIssue.REJECTED -> "ARTWORK_REJECTED"
        ArtworkRecoveryIssue.PROVIDER_FAILURE -> "ARTWORK_PROVIDER_FAILURE"
        ArtworkRecoveryIssue.PROVIDER_RETRYABLE -> "ARTWORK_PROVIDER_RETRYABLE"
        ArtworkRecoveryIssue.DOWNLOAD_ERROR -> "ARTWORK_DOWNLOAD_ERROR"
        ArtworkRecoveryIssue.CACHE_ERROR -> "ARTWORK_CACHE_ERROR"
        null -> "ARTWORK_READBACK_UNVERIFIED"
    }
}

internal fun artistRetryableArtworkReason(reason: String?): Boolean = when (reason) {
    "ARTWORK_PROVIDER_RETRYABLE", "ARTWORK_DOWNLOAD_ERROR", "ARTWORK_CACHE_ERROR" -> true
    else -> false
}

internal fun artistRetryableDownloadReason(reason: String?): Boolean =
    reason in setOf("PROVIDER_OR_PERSISTENCE_ERROR", "PROFILE_PROVIDER_RETRYABLE", "PROFILE_AND_ARTWORK_RETRYABLE") || artistRetryableArtworkReason(reason)
