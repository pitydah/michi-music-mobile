package org.michimusic.mobile.artist

import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Same normalized persistence key only, with complete independent owner projections.
 * Do not fabricate a combined literal-credit receipt: every original credit keeps its own.
 * This stage never changes tags or transfers another library's identity. */
internal enum class ArtistIdentityReviewKind { CASE_VARIANTS, SINGLE_CREDIT }

internal data class ArtistVariantConfirmationPlan(
    val stamp: ArtistBatchStamp,
    val libraryId: String,
    val creditKey: String,
    val candidateMbid: String,
    val destinations: List<ArtistDestinationReceipt>,
    val claims: Map<ArtistContextOccurrence, MusicBrainzCreditClaim>,
    val kind: ArtistIdentityReviewKind = ArtistIdentityReviewKind.CASE_VARIANTS,
) {
    val credits get() = destinations.map { it.credit }.sorted()
    val albumIds get() = destinations.flatMap { it.destination.albumIds }.distinct().sorted()
    val occurrences get() = destinations.flatMap { receipt -> receipt.destination.occurrences.map { it to receipt.credit } }.toMap()
    fun valid(): Boolean {
        val all = destinations.flatMap { it.destination.occurrences }
        val allAlbums = destinations.flatMap { it.destination.albumIds }
        return stamp.valid() && (stamp.scope == "all" || stamp.scope == "one:$libraryId") && libraryId.isNotBlank() && libraryId != "SCOPE_ALL" &&
            (if (kind == ArtistIdentityReviewKind.CASE_VARIANTS) destinations.size in 2..4 else destinations.size == 1) &&
            credits.distinct().size == credits.size &&
            // SQLite NOCASE is ASCII. Other alias classes stay on the explicit per-ficha path.
            credits.all { it.isNotBlank() && it == it.trim() && it.all { c -> c.code in 32..126 } && variantCreditKey(it) == creditKey } &&
            canonicalArtistMbid(candidateMbid) == candidateMbid &&
            all.size in (if (kind == ArtistIdentityReviewKind.CASE_VARIANTS) 2 else 1)..24 &&
            all.distinct().size == all.size && all.map { it.trackId }.distinct().size == all.size &&
            allAlbums.distinct().size == allAlbums.size &&
            destinations.all { r -> r.destination.libraryId == libraryId && r.plan.select(r.destination) == r.destination &&
                stamp.matches(r.plan.snapshot) && r.plan.snapshot.entryKey == "literal:${r.credit}" && r.permits(libraryId, r.credit, r.destination.albumIds) } &&
            all.all { it.isValid() } && claims.keys == all.toSet() && claims.values.all { claim ->
                claim.artistMbid == candidateMbid && claim.role == VerifiedCreditRole.TRACK_ARTIST &&
                    canonicalArtistMbid(claim.recordingMbid) != null && canonicalArtistMbid(claim.recordingMbid) == claim.recordingMbid &&
                    canonicalArtistMbid(claim.releaseMbid) != null && canonicalArtistMbid(claim.releaseMbid) == claim.releaseMbid
            }
    }
    fun frozen(): ArtistVariantConfirmationPlan = copy(destinations = destinations.map { r ->
        val copied = r.plan.copy(destinations = r.plan.destinations.map { d -> d.copy(occurrences = d.occurrences.toSet()) })
        val destination = copied.destinations.single { it == r.destination }
        r.copy(plan = copied, destination = destination)
    }, claims = claims.toMap())
    fun target() = ArtistBatchCommitTarget(libraryId, creditKey, albumIds.toSet(), stamp.root, stamp.epoch, candidateMbid)
}
internal fun variantCreditKey(credit: String): String = credit.trim().lowercase(Locale.ROOT)

/** A report may propose a shared identity only if it covers the entire group, not a sample.
 * Case variants share the same Room credit key; use one union of album bindings so sequential
 * writes cannot accidentally create two competing associations for that key. */
internal fun prepareArtistVariantConfirmation(
    report: ArtistVariantTrackReport, credits: List<String>, owner: String?,
    planning: ArtistBatchPlanning, existingMbids: Set<String>,
): ArtistVariantConfirmationPlan? {
    if (owner.isNullOrBlank() || owner == "SCOPE_ALL" || credits.size !in 2..4 ||
        credits.distinct().size != credits.size || credits.map(::variantCreditKey).distinct().size != 1 ||
        !report.fullyCorroboratedForReview || report.rows.size !in 2..24 ||
        report.rows.map { it.occurrence }.distinct().size != report.rows.size ||
        existingMbids.any { canonicalArtistMbid(it) != report.candidateMbid }) return null
    val pages = when (planning) {
        is ArtistBatchPlanning.Ready -> listOf(planning.plan)
        is ArtistBatchPlanning.Paged -> planning.pages
        else -> return null
    }
    val stamp = pages.firstOrNull()?.stamp ?: return null
    if (pages.any { !it.valid() || it.stamp != stamp }) return null
    val key = variantCreditKey(credits.first())
    // Include all literal spellings in this owner. An absent third spelling is not a full group.
    val family = pages.flatMap { it.tasks }.filter { variantCreditKey(it.key.credit) == key &&
        (it.key.libraryId == owner || it.key.libraryId == null) }
    if (family.size != credits.size || family.map { it.key.credit }.toSet() != credits.toSet()) return null
    val receipts = family.map { it.receipt ?: return null }
    val occurrenceCredits = receipts.flatMap { r -> r.destination.occurrences.map { it to r.credit } }
    if (occurrenceCredits.size != report.rows.size || occurrenceCredits.toMap() != report.rows.associate { it.occurrence to it.credit }) return null
    val plan = ArtistVariantConfirmationPlan(stamp, owner, key, report.candidateMbid,
        receipts.toList(), report.rows.associate { it.occurrence to (it.claim ?: return null) })
    return plan.takeIf { it.valid() }
}

/** Check the same local structured claims immediately before requesting a local commit. */
internal fun artistVariantClaimsStillMatch(plan: ArtistVariantConfirmationPlan, inputs: List<ArtistVariantTrackInput>): Boolean {
    if (!plan.valid() || inputs.size != plan.claims.size || inputs.map { it.occurrence }.distinct().size != inputs.size ||
        inputs.associate { it.occurrence to it.literalCredit } != plan.occurrences) return false
    return inputs.all { input ->
        val tags = input.tags ?: return@all false
        val claim = plan.claims[input.occurrence] ?: return@all false
        tags.creditedNames.map(::variantCreditKey).distinct() == listOf(variantCreditKey(input.literalCredit)) &&
            tags.artistMbids.size == 1 && canonicalArtistMbid(tags.artistMbids.single()) == claim.artistMbid &&
            tags.recordingMbids.size == 1 && canonicalArtistMbid(tags.recordingMbids.single()) == claim.recordingMbid &&
            tags.releaseMbids.size == 1 && canonicalArtistMbid(tags.releaseMbids.single()) == claim.releaseMbid
    }
}

/** This explicit consent is not produced by report generation. No persistence or reuse. */
internal class ArtistVariantConfirmationConsent private constructor(private val plan: ArtistVariantConfirmationPlan,
    private val proofAt: Long, private val issued: Long) {
    private val used = AtomicBoolean(false)
    fun current(now: Long) = now >= issued && now - issued < 60_000L && now >= proofAt && now - proofAt < 300_000L
    fun consume(expected: ArtistVariantConfirmationPlan, now: Long) = expected == plan && current(now) && used.compareAndSet(false, true)
    companion object {
        fun explicit(plan: ArtistVariantConfirmationPlan, proofAt: Long, now: Long, confirmed: Boolean): ArtistVariantConfirmationConsent? =
            if (confirmed && plan.valid() && proofAt >= 0 && now >= proofAt && now - proofAt < 300_000L)
                ArtistVariantConfirmationConsent(plan.frozen(), proofAt, now) else null
    }
}

/** Separate API: no use of save(), refreshProfile(), or WorkManager. */
interface ArtistVariantIdentityCommitStore {
    suspend fun confirmReviewedVariantIdentity(libraryId: String, creditKey: String, albumIds: List<String>,
        expectedRootSource: String, expectedRootEpoch: Long, mbid: String): PersistedArtistProfile
}
internal object ArtistVariantConfirmationRelease { const val certified = false }
internal enum class ArtistVariantConfirmationResult { BLOCKED, RECHECK, CONFIRMED }

/** The provider work has already finished. Capture registered catalogue, reread tags, then
 * enter a short identity-only lease. Readback is mandatory; an uncertain result is not success. */
internal suspend fun runArtistVariantConfirmation(plan: ArtistVariantConfirmationPlan, consent: ArtistVariantConfirmationConsent,
    clock: () -> Long, current: () -> Boolean,
    capture: suspend () -> ArtistBatchCommitLease?, reread: suspend () -> List<ArtistVariantTrackInput>,
    store: ArtistVariantIdentityCommitStore, readback: suspend () -> Boolean,
    releaseCertified: Boolean = ArtistVariantConfirmationRelease.certified): ArtistVariantConfirmationResult {
    return runArtistReviewedIdentityCommit(plan, consent, clock, current, capture, reread,
        ArtistIdentityReviewKind.CASE_VARIANTS, { readback() }, releaseCertified) { approved ->
        store.confirmReviewedVariantIdentity(approved.libraryId, approved.creditKey, approved.albumIds,
            approved.stamp.root, approved.stamp.epoch, approved.candidateMbid)
    }
}

/** A03 creation-only API. It cannot attach albums, replace an identity or refresh a profile. */
interface ArtistIndividualIdentityCommitStore {
    suspend fun confirmReviewedIndividualIdentity(libraryId: String, creditKey: String, albumIds: List<String>,
        expectedRootSource: String, expectedRootEpoch: Long, mbid: String): PersistedArtistProfile
}

internal suspend fun runArtistIndividualConfirmation(plan: ArtistVariantConfirmationPlan, consent: ArtistVariantConfirmationConsent,
    clock: () -> Long, current: () -> Boolean,
    capture: suspend () -> ArtistBatchCommitLease?, reread: suspend () -> List<ArtistVariantTrackInput>,
    store: ArtistIndividualIdentityCommitStore, readback: suspend (PersistedArtistProfile) -> Boolean,
    releaseCertified: Boolean = ArtistIndividualConfirmationRelease.certified): ArtistVariantConfirmationResult =
    runArtistReviewedIdentityCommit(plan, consent, clock, current, capture, reread,
        ArtistIdentityReviewKind.SINGLE_CREDIT, readback, releaseCertified) { approved ->
        store.confirmReviewedIndividualIdentity(approved.libraryId, approved.creditKey, approved.albumIds,
            approved.stamp.root, approved.stamp.epoch, approved.candidateMbid)
    }

/** All external corroboration and local tag IO finish before the short commit child. */
private suspend fun runArtistReviewedIdentityCommit(plan: ArtistVariantConfirmationPlan, consent: ArtistVariantConfirmationConsent,
    clock: () -> Long, current: () -> Boolean,
    capture: suspend () -> ArtistBatchCommitLease?, reread: suspend () -> List<ArtistVariantTrackInput>,
    kind: ArtistIdentityReviewKind, readback: suspend (PersistedArtistProfile) -> Boolean, releaseCertified: Boolean,
    write: suspend (ArtistVariantConfirmationPlan) -> PersistedArtistProfile): ArtistVariantConfirmationResult {
    if (!releaseCertified || plan.kind != kind || !plan.valid() || !current()) return ArtistVariantConfirmationResult.BLOCKED
    val frozen = plan.frozen()
    if (!consent.consume(frozen, clock()) || plan != frozen) return ArtistVariantConfirmationResult.BLOCKED
    val purpose = if (kind == ArtistIdentityReviewKind.SINGLE_CREDIT) ArtistBatchCommitPurpose.INDIVIDUAL_IDENTITY
        else ArtistBatchCommitPurpose.IDENTITY
    fun allowed() = current() && plan == frozen && consent.current(clock())
    try {
        currentCoroutineContext().ensureActive()
        if (!allowed()) return ArtistVariantConfirmationResult.BLOCKED
        val lease = capture() ?: return ArtistVariantConfirmationResult.BLOCKED
        if (!allowed() || !artistVariantClaimsStillMatch(frozen, reread()) || !allowed()) return ArtistVariantConfirmationResult.BLOCKED
        val stored = lease.restricted(purpose, ::allowed).commit {
            if (kind == ArtistIdentityReviewKind.SINGLE_CREDIT)
                requireArtistIndividualCommitTarget(frozen.libraryId, frozen.creditKey, frozen.albumIds, frozen.stamp.root, frozen.stamp.epoch, frozen.candidateMbid)
            else
                requireArtistVariantCommitTarget(frozen.libraryId, frozen.creditKey, frozen.albumIds, frozen.stamp.root, frozen.stamp.epoch, frozen.candidateMbid)
            write(frozen)
        }
        currentCoroutineContext().ensureActive()
        return if (stored.profile.mbid == frozen.candidateMbid && !stored.associationGroupKey.isNullOrBlank() &&
            !stored.needsConfirmation && stored.unboundAlbumIds.isEmpty() && allowed() && readback(stored) && allowed())
            ArtistVariantConfirmationResult.CONFIRMED else ArtistVariantConfirmationResult.RECHECK
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { return ArtistVariantConfirmationResult.RECHECK }
}

/** Snapshot of durable identity/bindings within the artist DB transaction. A mixed view,
 * orphan record, foreign association, or conflicting binding never becomes a grant. */
internal data class ArtistVariantBindingSnapshot(val identityId: String, val associationId: String, val mbid: String, val albumIds: List<String>)
internal sealed interface ArtistVariantBindingDecision {
    data object Blocked : ArtistVariantBindingDecision
    data object Create : ArtistVariantBindingDecision
    data class Attach(val associationId: String, val missing: List<String>) : ArtistVariantBindingDecision
}
internal fun artistVariantBindingDecision(albumIds: List<String>, mbid: String,
    identityIds: List<String>, associations: List<ArtistVariantBindingSnapshot>,
    directBindings: List<Pair<String, String>>, hasMixedResolution: Boolean): ArtistVariantBindingDecision {
    val blocked = ArtistVariantBindingDecision.Blocked
    if (albumIds.size !in 1..24 || albumIds.any(String::isBlank) || albumIds.distinct().size != albumIds.size ||
        canonicalArtistMbid(mbid) != mbid || hasMixedResolution) return blocked
    if (identityIds.isEmpty() && associations.isEmpty() && directBindings.isEmpty()) return ArtistVariantBindingDecision.Create
    val existing = associations.singleOrNull() ?: return blocked
    if (identityIds != listOf(existing.identityId) || existing.identityId.isBlank() || existing.associationId.isBlank() ||
        existing.mbid != mbid || existing.albumIds.isEmpty() || existing.albumIds.distinct().size != existing.albumIds.size ||
        !albumIds.containsAll(existing.albumIds) || directBindings.size != existing.albumIds.size ||
        directBindings.map { it.first }.toSet() != existing.albumIds.toSet() || directBindings.any { it.second != existing.associationId }) return blocked
    return ArtistVariantBindingDecision.Attach(existing.associationId, albumIds.filterNot(existing.albumIds::contains).sorted())
}

/** The individual proposal reviewed an unconfirmed credit. An association that
 * appeared during provider work is a new state, even when its MBID is identical.
 * Count ALL direct rows for the credit, including bindings outside the reviewed albums. */
internal fun artistIndividualBindingDecision(albumIds: List<String>, mbid: String,
    identityIds: List<String>, associations: List<ArtistVariantBindingSnapshot>,
    hasAnyDirectBinding: Boolean, hasMixedResolution: Boolean): ArtistVariantBindingDecision =
    if (hasAnyDirectBinding) ArtistVariantBindingDecision.Blocked
    else artistVariantBindingDecision(albumIds, mbid, identityIds, associations, emptyList(), hasMixedResolution)
        .takeIf { it == ArtistVariantBindingDecision.Create } ?: ArtistVariantBindingDecision.Blocked

/** The readback must prove the just-created association by direct bindings. A
 * different association with the same MBID, or a store without this capability,
 * is not a successful A03 result. No compatibility fallback or provider work. */
internal suspend fun verifyArtistIndividualIdentityReadback(plan: ArtistVariantConfirmationPlan,
    expected: PersistedArtistProfile, store: ArtistEnrichmentSelectionStore): Boolean {
    if (plan.kind != ArtistIdentityReviewKind.SINGLE_CREDIT || !plan.valid() ||
        expected.profile.mbid != plan.candidateMbid || expected.associationGroupKey.isNullOrBlank() ||
        expected.needsConfirmation || expected.unboundAlbumIds.isNotEmpty()) return false
    val direct = store as? ArtistBatchDirectReadStore ?: return false
    val scope = ArtistProfileScope(plan.libraryId, plan.creditKey, plan.albumIds, plan.candidateMbid)
    val actual = direct.loadDirectBatchProfile(scope) ?: return false
    return actual == expected
}
