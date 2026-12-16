package org.michimusic.mobile.artist

/** A selected result from the live research row, with the exact catalogue owner.
 * Nothing in this object is restored from history. Case families must use A05. */
internal data class ArtistIndividualCandidateRequest(val stamp: ArtistBatchStamp,
    val receipt: ArtistDestinationReceipt, val mbid: String) {
    val expected get() = receipt.destination.occurrences.associateWith { receipt.credit }
}
internal object ArtistIndividualConfirmationRelease { const val certified = false }

internal fun prepareArtistIndividualCandidate(catalogue: ArtistBatchPlanning, page: ArtistBatchPlan,
    audit: ArtistBatchState, research: ArtistBatchRow, selectedMbid: String): ArtistIndividualCandidateRequest? {
    if (!page.valid() || audit.phase != ArtistBatchPhase.FINISHED || audit.rows.map { it.key } != page.tasks.map { it.key } ||
        research.status != ArtistBatchRowStatus.REVIEW || research.reason != "RESEARCH_CANDIDATES" || research.coverage != null ||
        canonicalArtistMbid(selectedMbid) != selectedMbid) return null
    val candidates = research.candidates?.candidates ?: return null
    if (validatedArtistResearchCandidates(candidates) != candidates || candidates.count { it.mbid == selectedMbid } != 1) return null
    val task = page.tasks.singleOrNull { it.key == research.key } ?: return null
    val audited = audit.rows.singleOrNull { it.key == task.key } ?: return null
    if (audited.status != ArtistBatchRowStatus.REVIEW || audited.reason != "IDENTITY_NOT_CONFIRMED" ||
        audited.coverage != null || audited.candidates != null) return null
    val receipt = task.receipt ?: return null
    val owner = receipt.destination.libraryId
    val credit = receipt.credit
    if (credit != credit.trim() || credit.any { it.code !in 32..126 } || receipt.destination.occurrences.size !in 1..24 ||
        receipt.destination.trackIds.size != receipt.destination.occurrences.size || receipt.plan.snapshot.entryKey != "literal:$credit" ||
        page.stamp.scope !in setOf("all", "one:$owner")) return null
    val pages = when (catalogue) {
        is ArtistBatchPlanning.Ready -> listOf(catalogue.plan)
        is ArtistBatchPlanning.Paged -> catalogue.pages
        else -> return null
    }
    if (page !in pages || pages.any { !it.valid() || it.stamp != page.stamp }) return null
    val family = pages.flatMap { it.tasks }.filter { variantCreditKey(it.key.credit) == variantCreditKey(credit) &&
        (it.key.libraryId == owner || it.key.libraryId == null) }
    if (family != listOf(task)) return null
    val frozen = page.copy(tasks = listOf(task)).frozen().tasks.single().receipt ?: return null
    return ArtistIndividualCandidateRequest(page.stamp, frozen, selectedMbid)
}

/** A complete provider report only prepares a proposal, not a confirmation. */
internal fun prepareArtistIndividualConfirmation(request: ArtistIndividualCandidateRequest,
    report: ArtistVariantTrackReport): ArtistVariantConfirmationPlan? {
    if (report.candidateMbid != request.mbid || !report.fullyCorroboratedForReview ||
        report.rows.size != request.expected.size || report.rows.map { it.occurrence }.distinct().size != report.rows.size ||
        report.rows.associate { it.occurrence to it.credit } != request.expected) return null
    val plan = ArtistVariantConfirmationPlan(request.stamp, request.receipt.destination.libraryId,
        variantCreditKey(request.receipt.credit), request.mbid, listOf(request.receipt),
        report.rows.associate { it.occurrence to (it.claim ?: return null) }, ArtistIdentityReviewKind.SINGLE_CREDIT)
    return plan.takeIf { it.valid() }?.frozen()
}
