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
 * R5.1.5 E4 D02: Typed destination resolved from Artist Enrichment across ALL batch pages.
 * Eliminates silent alphabetical fallbacks and separates local literal credits, unified groups,
 * partitioned homonyms, external read-only candidates, and explicit rejections.
 */
internal sealed interface ArtistCenterDestination {
    data class LocalLiteral(
        val libraryId: String?,
        val credit: String,
        val receipt: ArtistDestinationReceipt,
    ) : ArtistCenterDestination

    data class UnifiedGroup(
        val libraryId: String?,
        val identityId: String?,
        val credits: List<String>,
        val receiptsByCredit: Map<String, ArtistDestinationReceipt>,
        val expectedAlbumIds: Set<String>,
        val expectedTrackCount: Int,
    ) : ArtistCenterDestination

    data class PartitionedIdentity(
        val libraryId: String?,
        val credit: String,
        val mbid: String,
        val entryKey: String,
        val albumIds: Set<String>,
        val trackCount: Int,
        val receipt: ArtistDestinationReceipt,
    ) : ArtistCenterDestination

    data class ExternalCandidate(
        val mbid: String,
        val displayName: String,
        val disambiguation: String,
        val country: String,
        val sourceLabel: String,
        val sourceUrl: String,
    ) : ArtistCenterDestination

    data class Rejected(
        val reasonEs: String,
        val recoverySuggestionEs: String = "Actualiza la biblioteca e inténtalo de nuevo.",
    ) : ArtistCenterDestination
}

/**
 * R5.1.5 R03 / D02: Strict cross-page destination resolver covering ALL batch pages.
 * Multi-credit groups require 100% credit coverage, single verified owner, and zero duplicates.
 * Never falls back to an arbitrary alphabetical member credit.
 */
internal fun resolveArtistCenterDestination(
    pages: List<ArtistBatchPlan>,
    libraryId: String?,
    credits: List<String>,
    identityId: String? = null,
    partitionedMbid: String? = null,
    partitionedEntryKey: String? = null,
): ArtistCenterDestination {
    val cleanCredits = credits.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (cleanCredits.isEmpty()) {
        return ArtistCenterDestination.Rejected("No hay créditos verificables para abrir esta ficha.")
    }
    val matches = pages.asSequence()
        .flatMap { it.tasks.asSequence() }
        .filter { task ->
            task.key.libraryId == libraryId && task.key.credit.trim() in cleanCredits && task.receipt != null
        }
        .mapNotNull { it.receipt }
        .distinctBy { it.credit.trim() to it.destination }
        .toList()
    if (matches.isEmpty()) {
        return ArtistCenterDestination.Rejected("La pertenencia de este artista no está disponible en el catálogo actual.")
    }
    if (cleanCredits.size == 1) {
        val single = matches.singleOrNull()
            ?: return ArtistCenterDestination.Rejected("Este crédito presenta múltiples destinos ambiguos en la biblioteca.")
        val canonical = canonicalArtistMbid(partitionedMbid)
        if (!partitionedEntryKey.isNullOrBlank()) {
            if (canonical == null) {
                return ArtistCenterDestination.Rejected("La partición homónima no tiene un MBID verificable.")
            }
            return ArtistCenterDestination.PartitionedIdentity(
                libraryId = libraryId,
                credit = single.credit,
                mbid = canonical,
                entryKey = partitionedEntryKey,
                albumIds = single.destination.albumIds.toSet(),
                trackCount = single.destination.occurrences.size,
                receipt = single,
            )
        }
        return ArtistCenterDestination.LocalLiteral(
            libraryId = libraryId,
            credit = single.credit,
            receipt = single,
        )
    }
    val byCredit = matches.groupBy { it.credit.trim() }
    val missingCredits = cleanCredits.filter { it !in byCredit.keys }
    if (missingCredits.isNotEmpty()) {
        return ArtistCenterDestination.Rejected(
            "Faltan pertenencias actuales para: ${missingCredits.joinToString(", ")}.",
        )
    }
    if (byCredit.values.any { it.size != 1 }) {
        return ArtistCenterDestination.Rejected("Uno o más créditos del grupo tienen destinos duplicados o ambiguos.")
    }
    val distinctOwners = matches.map { it.destination.libraryId }.distinct()
    if (distinctOwners.size != 1) {
        return ArtistCenterDestination.Rejected("Los créditos pertenecen a bibliotecas distintas y no pueden abrirse juntos.")
    }
    val receiptsByCredit = byCredit.mapValues { it.value.single() }
    val allOccurrences = matches.flatMap { it.destination.occurrences }.toSet()
    return ArtistCenterDestination.UnifiedGroup(
        libraryId = distinctOwners.single(),
        identityId = identityId,
        credits = cleanCredits,
        receiptsByCredit = receiptsByCredit,
        expectedAlbumIds = allOccurrences.map { it.albumId }.toSet(),
        expectedTrackCount = allOccurrences.size,
    )
}

/**
 * Resolves the exact presentation entry key for any typed [ArtistCenterDestination]
 * (LocalLiteral, UnifiedGroup, or PartitionedIdentity) against current cards.
 */
internal fun resolveArtistCenterEntryKey(
    destination: ArtistCenterDestination,
    scope: String,
    candidates: List<ArtistBatchNavigationCard>,
): String? = when (destination) {
    is ArtistCenterDestination.LocalLiteral -> {
        val expectedOne = "one:${destination.receipt.destination.libraryId}"
        if (scope != "all" && scope != expectedOne) null
        else candidates.singleOrNull { card ->
            card.credit == destination.credit &&
                card.mergedCredits == listOf(destination.credit) &&
                !card.partitioned &&
                card.entryKey.isNotBlank() &&
                card.albumIds.distinct().size == card.albumIds.size &&
                card.albumIds.toSet() == destination.receipt.destination.albumIds.toSet() &&
                card.trackCount == destination.receipt.destination.occurrences.size &&
                (if (scope == "all") card.libraryId == null ||
                    (destination.receipt.plan.destinations.size == 1 && card.libraryId == destination.receipt.destination.libraryId)
                 else card.libraryId == destination.receipt.destination.libraryId)
        }?.entryKey
    }

    is ArtistCenterDestination.UnifiedGroup -> {
        val expectedOne = destination.libraryId?.let { "one:$it" }
        if (scope != "all" && scope != expectedOne) null
        else {
            val expectedCredits = destination.credits.map { it.trim() }.toSet()
            val idKey = destination.identityId?.takeIf { it.isNotBlank() }?.let { "unified:$it" }
            candidates.singleOrNull { card ->
                val libraryMatches = if (scope == "all") card.libraryId == null || card.libraryId == destination.libraryId
                else card.libraryId == destination.libraryId
                val normalizedCardCredits = card.mergedCredits.map { it.trim() }
                val exactCredits = normalizedCardCredits.distinct().size == expectedCredits.size &&
                    normalizedCardCredits.toSet() == expectedCredits
                val idValid = idKey == null || card.entryKey == idKey
                card.entryKey.isNotBlank() &&
                    !card.partitioned &&
                    libraryMatches &&
                    exactCredits &&
                    idValid &&
                    card.albumIds.distinct().size == card.albumIds.size &&
                    card.albumIds.toSet() == destination.expectedAlbumIds &&
                    card.trackCount == destination.expectedTrackCount
            }?.entryKey
        }
    }

    is ArtistCenterDestination.PartitionedIdentity -> {
        val expectedOne = destination.libraryId?.let { "one:$it" }
        if (scope != "all" && scope != expectedOne) null
        else candidates.singleOrNull { card ->
            val libraryMatches = if (scope == "all") card.libraryId == null || card.libraryId == destination.libraryId
            else card.libraryId == destination.libraryId
            card.partitioned &&
                card.entryKey == destination.entryKey &&
                card.credit == destination.credit &&
                libraryMatches &&
                card.albumIds.distinct().size == card.albumIds.size &&
                card.albumIds.toSet() == destination.albumIds &&
                card.trackCount == destination.trackCount
        }?.entryKey
    }

    is ArtistCenterDestination.ExternalCandidate,
    is ArtistCenterDestination.Rejected,
    -> null
}

/**
 * R5.1.5 R03 (Case N): Lightweight cross-page destination resolver covering ALL batch pages
 * instead of only the active `plan.tasks` slice. Requires 100% credit coverage and rejects
 * ambiguous duplicates or cross-owner mismatches strictly (never falls back alphabetically).
 */
internal fun artistCrossPageDestinationReceipt(
    pages: List<ArtistBatchPlan>,
    libraryId: String?,
    credits: List<String>,
): ArtistDestinationReceipt? = when (val resolved = resolveArtistCenterDestination(pages, libraryId, credits)) {
    is ArtistCenterDestination.LocalLiteral -> resolved.receipt
    is ArtistCenterDestination.PartitionedIdentity -> resolved.receipt
    is ArtistCenterDestination.UnifiedGroup -> null
    is ArtistCenterDestination.ExternalCandidate,
    is ArtistCenterDestination.Rejected,
    -> null
}
