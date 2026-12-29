package org.michimusic.mobile.artist

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Foreground owner supplies the exact current context. Never persists or grants access. */
internal suspend fun dispatchVerifiedArtistDestination(
    current: () -> Boolean,
    revalidate: suspend () -> Boolean,
    dispatch: () -> Boolean,
): Boolean {
    currentCoroutineContext().ensureActive()
    if (!current() || !revalidate()) return false
    currentCoroutineContext().ensureActive()
    if (!current()) return false
    currentCoroutineContext().ensureActive()
    return dispatch()
}

/** A batch row denotes an owner, not necessarily a card. In All, a complete literal
 * credit may span several owners. Open only its exact aggregate projection, never
 * pretend that the aggregate card is the selected owner's editable identity. */
internal fun artistBatchResultEntryKey(
    receipt: ArtistDestinationReceipt, current: ArtistDestinationPlan,
    scope: String, candidates: List<ArtistBatchNavigationCard>,
): String? {
    if (!receipt.isCurrent(current, receipt.destination)) return null
    val expected = when (scope) {
        "all" -> receipt.plan.destinations.flatMap { it.occurrences }.toSet()
        "one:${receipt.destination.libraryId}" -> {
            if (receipt.plan.destinations.size != 1) return null
            receipt.destination.occurrences
        }
        else -> return null
    }
    return candidates.singleOrNull { card ->
        card.credit == receipt.credit && card.mergedCredits == listOf(receipt.credit) && !card.partitioned &&
            card.entryKey.isNotBlank() && card.albumIds.distinct().size == card.albumIds.size &&
            card.albumIds.toSet() == expected.map { it.albumId }.toSet() && card.trackCount == expected.size &&
            (if (scope == "all") card.libraryId == null ||
                (receipt.plan.destinations.size == 1 && card.libraryId == receipt.destination.libraryId)
             else card.libraryId == receipt.destination.libraryId)
    }?.entryKey
}
internal data class ArtistBatchNavigationCard(val entryKey: String, val credit: String,
    val mergedCredits: List<String>, val albumIds: List<String>, val trackCount: Int,
    val libraryId: String?, val partitioned: Boolean)

/** A review choice may open an already proven partition, not mint a partition or
 * select a merged alias by its label. Exact navigation still issues/revalidates its ticket. */
internal fun artistReviewEntryKey(choice: ArtistVariantReviewChoice,
    entries: List<ArtistPresentationEntry>, rows: List<ArtistMembershipOccurrence>): String? {
    if (choice.credit.isBlank() || choice.credit != choice.credit.trim() ||
        choice.libraryId?.let { it.isBlank() || it != it.trim() || it == "SCOPE_ALL" } == true ||
        choice.albumIds.size !in 1..512 || choice.albumIds.any(String::isBlank) ||
        choice.albumIds.distinct().size != choice.albumIds.size || choice.memberCount < 0) return null
    val mbid = choice.verifiedMbid
    if (mbid != null && canonicalArtistMbid(mbid) != mbid) return null
    val same = rows.filter { it.libraryId == choice.libraryId && it.literalCredit == choice.credit }
    if (same.isEmpty() || same.size > 4096 || same.any { it.albumId.isBlank() || it.trackIdentity.isBlank() ||
            (it.verifiedMbid != null && canonicalArtistMbid(it.verifiedMbid) != it.verifiedMbid) } ||
        same.map { it.trackIdentity }.distinct().size != same.size) return null
    val partition = choice.conflictingEvidence
    if (partition && (mbid == null || choice.memberCount <= 0 || same.any { it.verifiedMbid == null } ||
            same.map { it.verifiedMbid }.distinct().size < 2 || same.groupBy { it.albumId }.values.any { group ->
                group.map { it.verifiedMbid }.distinct().size > 1 && group.any { !it.exactTrackConfirmed }
            })) return null
    val selected = if (partition) same.filter { it.verifiedMbid == mbid } else same
    if (selected.isEmpty() || selected.size > 2048 || selected.any { it.verifiedMbid != mbid } ||
        selected.map { it.albumId }.toSet() != choice.albumIds.toSet() ||
        (choice.memberCount > 0 && choice.memberCount != selected.size)) return null
    val entry = entries.singleOrNull { it.credit == choice.credit && it.libraryId == choice.libraryId &&
        it.mergedCredits == listOf(choice.credit) && it.identityPartitioned == partition && it.mbid == mbid &&
        it.albumIds.size == choice.albumIds.size && it.albumIds.toSet() == choice.albumIds.toSet() &&
        it.trackCount == selected.size } ?: return null
    val key = entry.presentationKey ?: entry.credit
    if (key.isBlank() || (partition && entry.presentationKey.isNullOrBlank()) ||
        entries.count { (it.presentationKey ?: it.credit) == key && it.libraryId == choice.libraryId } != 1) return null
    return key
}

/**
 * R5.1.5 R03 (Case N): Lightweight cross-page destination resolver covering ALL batch pages
 * instead of only the active `plan.tasks` slice. Rejects ambiguous duplicates strictly.
 */
internal fun artistCrossPageDestinationReceipt(
    pages: List<ArtistBatchPlan>,
    libraryId: String?,
    credits: List<String>,
): ArtistDestinationReceipt? {
    val cleanCredits = credits.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    if (cleanCredits.isEmpty()) return null
    val matches = pages.asSequence()
        .flatMap { it.tasks.asSequence() }
        .filter { task ->
            task.key.libraryId == libraryId && task.key.credit.trim() in cleanCredits && task.receipt != null
        }
        .mapNotNull { it.receipt }
        .distinctBy { it.destination }
        .toList()
    // For single credit, require exact single destination; for unified multi-credit group,
    // reject duplicates for any literal credit and cross-owner mismatches before choosing deterministically.
    if (cleanCredits.size == 1) return matches.singleOrNull()
    val distinctOwners = matches.map { it.destination.libraryId }.distinct()
    if (distinctOwners.size != 1) return null
    val duplicatesByCredit = matches.groupBy { it.credit.trim() }.any { it.value.size > 1 }
    if (duplicatesByCredit) return null
    return matches.minByOrNull { it.credit }
}
