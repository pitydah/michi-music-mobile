package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import org.michimusic.mobile.artist.artwork.ArtistArtworkCoordinator
import org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.artistArtworkRecoveryReason
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor

/** Repair touches only an existing invalid automatic selection; an absent slot is
 * work for Intelligent/Complete, never a reason to redownload a healthy slot. */
internal fun artistBatchRequestedSlots(mode: ArtistBatchMode,
    slots: Map<ArtworkSlot, ArtistArtworkSelection>): Set<ArtworkSlot> = ArtworkSlot.entries.filter { slot ->
    val selection = slots[slot]
    if (selection == null) mode != ArtistBatchMode.REPAIR
    else !selection.manuallyChosen && (selection.status != ArtworkLoadStatus.READY || selection.localImagePath.isNullOrBlank())
}.toSet()

/** A narrow provider adapter permits end-to-end worker tests with no real downloads. */
internal fun interface ArtistBatchArtworkResolver {
    suspend fun resolve(anchor: ArtistIdentityAnchor, albums: List<String>, slots: Set<ArtworkSlot>, repairExistingOnly: Boolean,
        validateContext: suspend () -> Unit, lease: ArtistBatchCommitLease): ArtworkResolutionReport
}
internal fun ArtistArtworkCoordinator.batchResolver() = ArtistBatchArtworkResolver { anchor, albums, slots, repairOnly, guard, lease ->
    resolveRequestedSlots(anchor, albums, slots, repairOnly, guard, lease)
}

/** Production adapter for already-confirmed associations only. No search-to-identity promotion.
 * Not a foreground host: must be invoked by an explicitly admitted ArtistForegroundBatch.
 * Policy callbacks must reflect consent, provider terms and settings; default is denied.
 * Existing Room CAS and artwork checks are preserved; cross-database atomicity is not implied.
 */
internal class ArtistBatchConfirmedWorker(
    private val store: ArtistEnrichmentSelectionStore,
    private val gateway: ArtistEnrichmentGateway,
    private val artwork: ArtistBatchArtworkResolver,
    private val artworkStore: ArtistArtworkStore,
    private val verifySelection: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection,
    private val profileAllowed: () -> Boolean = { false },
    private val artworkAllowed: () -> Boolean = { false },
    private val forceRefreshAuthorized: () -> Boolean = { false },
    private val leaseFactory: ArtistBatchLeaseFactory? = null,
    private val profileMemo: ArtistBatchProfileMemo? = null,
    private val retryFields: (ArtistBatchKey) -> ArtistBatchRetryFields? = { null },
) : ArtistBatchWorker {
    private class ReviewRequired(val reason: String) : IllegalStateException(reason)
    private class ProfileRefreshRejected(val reason: String) : IllegalStateException(reason)

    override suspend fun execute(receipt: ArtistDestinationReceipt, mode: ArtistBatchMode,
        checkpoint: suspend () -> Unit): ArtistBatchOutcome = try {
        executeConfirmed(receipt, mode, checkpoint)
    } catch (review: ReviewRequired) {
        ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = review.reason)
    } catch (_: ArtistBatchArtworkInconsistent) {
        ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = "INCONSISTENT_ARTWORK")
    } catch (_: ArtistAssociationAmbiguousException) {
        ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = "AMBIGUOUS_ASSOCIATION")
    }

    private suspend fun executeConfirmed(receipt: ArtistDestinationReceipt, mode: ArtistBatchMode,
        checkpoint: suspend () -> Unit): ArtistBatchOutcome {
        val library = receipt.destination.libraryId
        val credit = receipt.credit
        val albums = receipt.destination.albumIds
        suspend fun load(): PersistedArtistProfile? {
            checkpoint()
            val loaded = store.load(library, credit, albums)
            checkpoint()
            return loaded
        }
        val original = try { load() } catch (ambiguous: ArtistAssociationAmbiguousException) {
            return ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = "AMBIGUOUS_ASSOCIATION")
        } ?: return ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = "IDENTITY_NOT_CONFIRMED")
        val mbid = canonicalArtistMbid(original.profile.mbid)
        val association = original.associationGroupKey
        val commitStore = store as? ArtistBatchProfileCommitStore
        val exactStore = store as? ArtistContextProfileCommitStore
        if (mbid == null || mbid != original.profile.mbid || association.isNullOrBlank() ||
            original.needsConfirmation || original.unboundAlbumIds.isNotEmpty())
            return ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = "INCOMPLETE_BINDING")
        suspend fun currentAssociation(): PersistedArtistProfile {
            val current = load()
            if (current == null || current.associationGroupKey != association || current.profile.mbid != mbid ||
                current.needsConfirmation || current.unboundAlbumIds.isNotEmpty())
                throw ReviewRequired("IDENTITY_CHANGED_DURING_READ")
            // The aggregate can be an explicit mixed-view choice. Recheck each direct album
            // separately before any provider call, and again before publication.
            if (albums.size !in 1..512) throw ReviewRequired("ALBUM_BUDGET")
            if (!artistBatchAlbumsMatch(store, library, credit, albums, current, checkpoint))
                throw ReviewRequired("MIXED_ALBUM_BINDINGS")
            if (!artistBatchFinalAssociationMatches(store, library, credit, albums, current, checkpoint))
                throw ReviewRequired("IDENTITY_CHANGED_DURING_READ")
            return current
        }
        data class Read(val profile: PersistedArtistProfile, val slots: Map<ArtworkSlot, ArtistArtworkSelection>) {
            fun coverage() = ArtistBatchCoverage(true, profile.profilePersisted && !profile.profile.biography.isNullOrBlank(),
                slots[ArtworkSlot.ARTIST_THUMB]?.let { it.status == ArtworkLoadStatus.READY && !it.localImagePath.isNullOrBlank() } == true,
                slots[ArtworkSlot.ARTIST_HERO]?.let { it.status == ArtworkLoadStatus.READY && !it.localImagePath.isNullOrBlank() } == true)
            fun requestedSlots(mode: ArtistBatchMode) = artistBatchRequestedSlots(mode, slots)
            fun damagedArtwork() = requestedSlots(ArtistBatchMode.REPAIR).isNotEmpty()
            fun needsArtwork() = requestedSlots(ArtistBatchMode.INTELLIGENT).isNotEmpty()
        }
        suspend fun read(): Read {
            val saved = currentAssociation()
            val anchor = artistIdentityAnchor(library, credit, albums, saved.profile, association)
                ?: throw IllegalStateException("No se pudo reconstruir el ancla")
            val evidence = readArtistBatchArtworkEvidence(artworkStore, anchor)
            checkpoint()
            val checked = verifyArtistBatchArtworkEvidence(evidence, verifySelection, checkpoint).associateBy { it.slot }
            if (currentAssociation() != saved) throw ReviewRequired("IDENTITY_CHANGED_DURING_READ")
            checkpoint()
            if (readArtistBatchArtworkEvidence(artworkStore, anchor) != evidence) throw ReviewRequired("CACHE_CHANGED_DURING_READ")
            checkpoint()
            if (currentAssociation() != saved) throw ReviewRequired("IDENTITY_CHANGED_DURING_READ")
            return Read(saved, checked)
        }
        val before = read()
        val fields = retryFields(ArtistBatchKey(credit, library))
        val profileEvidence = artistProfileWorkEvidence(before.profile.profile)
        fun policyFor(force: Boolean) = artistBatchWorkPolicy(mode, before.profile.profilePersisted, before.profile.stale,
            before.coverage().biography, before.needsArtwork(), before.damagedArtwork(), force,
            profileEvidence.biographyAbsenceKnown, profileEvidence.needsRepair)
        val planned = policyFor(forceRefreshAuthorized())
        val policy = planned.copy(refreshProfile = planned.refreshProfile && fields?.profile != false,
            repairArtwork = planned.repairArtwork && fields?.artwork != false)
        if (!policy.refreshProfile && !policy.repairArtwork) {
            val healthy = before.coverage().complete && !profileEvidence.needsRepair &&
                !planned.refreshProfile && !planned.repairArtwork
            return ArtistBatchOutcome(
            if (healthy) ArtistBatchRowStatus.SKIPPED else ArtistBatchRowStatus.PARTIAL,
            before.coverage(), if (profileEvidence.needsRepair) "PROFILE_REPAIR_PENDING"
            else if (healthy) "CURRENT_CACHE"
            else if (mode == ArtistBatchMode.REPAIR) "NO_REPAIRABLE_FIELDS"
            else if (profileEvidence.biographyAbsenceKnown && !before.profile.stale && !before.coverage().biography) "PROFILE_NO_BIOGRAPHY"
            else "MISSING_OR_PROTECTED_FIELDS")
        }
        // No provider work that can lead to a write without a fresh musical lease.
        val lease = leaseFactory?.capture(receipt) ?: return ArtistBatchOutcome(
            ArtistBatchRowStatus.PARTIAL, before.coverage(), "CATALOGUE_LEASE_UNAVAILABLE")
        checkpoint()
        val forcedOnly = policy.refreshProfile && !policyFor(false).refreshProfile
        fun profilePermitted() = profileAllowed() && (!forcedOnly || forceRefreshAuthorized())
        var profileFailure: String? = null
        var artworkFailure = false
        var denied = false
        var fetchedForMemo: ArtistExternalProfile? = null
        var profileCommitUncertain = false
        if (policy.refreshProfile && profilePermitted() && commitStore != null) {
            try {
                val expected = currentAssociation()
                val scope = ArtistProfileScope(library, credit, albums, mbid)
                val snapshot = exactStore?.let {
                    val captured = it.readContextProfile(scope) ?: throw ReviewRequired("PROFILE_SNAPSHOT_UNAVAILABLE")
                    if (captured.saved != expected || !artistContextProfileSnapshotMatches(scope, captured))
                        throw ReviewRequired("PROFILE_SNAPSHOT_CHANGED")
                    captured
                }
                checkpoint()
                check(profilePermitted())
                // Public provider data may be reused within this one admitted page, but
                // never a lease, association, consent or persisted record from another owner.
                val fetched = try {
                    if (mode == ArtistBatchMode.INTELLIGENT)
                        profileMemo?.get(mbid) ?: gateway.refreshProfile(mbid)
                    else gateway.refreshProfile(mbid)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: java.io.IOException) { throw ProfileRefreshRejected("PROFILE_PROVIDER_RETRYABLE") }
                check(currentAssociation() == expected)
                check(profilePermitted())
                val replacement = when (artistProfileRefreshIssue(expected.profile, fetched)) {
                    null -> fetched
                    ArtistProfileRefreshIssue.TRANSIENT_STAGE -> if (exactStore != null)
                        artistPartialProfileReplacement(expected.profile, fetched)
                            ?: throw ProfileRefreshRejected("PROFILE_PROVIDER_RETRYABLE")
                        else throw ProfileRefreshRejected("PROFILE_PROVIDER_RETRYABLE")
                    else -> throw ProfileRefreshRejected("PROFILE_RESPONSE_REJECTED")
                }
                check(artistBatchProfileCommitAllowed(library, credit, albums, expected, replacement))
                checkpoint()
                check(profilePermitted())
                // Production Room supports the exact snapshot path. A rejected or unavailable
                // snapshot never falls back to the older projected-profile CAS.
                profileCommitUncertain = true
                val committed = lease.restricted(ArtistBatchCommitPurpose.PROFILE, ::profilePermitted).commit {
                    check(profilePermitted())
                    if (exactStore != null) exactStore.commitBatchProfileSnapshot(scope,
                        receipt.plan.snapshot.rootSourceId, receipt.plan.snapshot.rootEpoch,
                        requireNotNull(snapshot), replacement)
                    else {
                        commitStore.refreshConfirmedBatchProfile(library, credit, albums,
                            receipt.plan.snapshot.rootSourceId, receipt.plan.snapshot.rootEpoch, expected, fetched)
                        null
                    }
                }
                checkpoint()
                if (exactStore != null) {
                    val actual = exactStore.readContextProfile(scope)
                    checkpoint()
                    check(artistContextProfileReadbackMatches(requireNotNull(snapshot), requireNotNull(committed), actual, replacement))
                }
                profileCommitUncertain = false
                if (artistProfileReplacementPartial(replacement)) profileFailure = "PROFILE_PROVIDER_RETRYABLE"
                else if (mode == ArtistBatchMode.INTELLIGENT) fetchedForMemo = fetched
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (review: ReviewRequired) { throw review }
            catch (ambiguous: ArtistAssociationAmbiguousException) { throw ambiguous }
            catch (rejected: ProfileRefreshRejected) { profileFailure = rejected.reason }
            catch (_: Exception) { profileFailure = if (profileCommitUncertain) "PROFILE_COMMIT_UNCERTAIN" else "PROFILE_REFRESH_FAILED" }
        }
        if (policy.refreshProfile && (!profilePermitted() || commitStore == null)) denied = true
        val afterProfile = read()
        fetchedForMemo?.let { profileMemo?.remember(mbid, it, afterProfile.profile) }
        val requested = afterProfile.requestedSlots(mode)
        var artworkReport: ArtworkResolutionReport? = null
        if (!profileCommitUncertain && policy.repairArtwork && requested.isNotEmpty() && artworkAllowed()) {
            try {
                val anchor = artistIdentityAnchor(library, credit, albums, afterProfile.profile.profile, association)
                    ?: error("Ancla no disponible")
                if (currentAssociation() != afterProfile.profile) throw ReviewRequired("IDENTITY_CHANGED_DURING_READ")
                check(artworkAllowed())
                artworkReport = artwork.resolve(anchor, albums, requested, mode == ArtistBatchMode.REPAIR, validateContext = {
                    if (currentAssociation() != afterProfile.profile) throw ReviewRequired("IDENTITY_CHANGED_DURING_READ")
                    check(artworkAllowed())
                }, lease = lease.restricted(ArtistBatchCommitPurpose.ARTWORK, artworkAllowed))
                checkpoint()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (review: ReviewRequired) { throw review }
            catch (ambiguous: ArtistAssociationAmbiguousException) { throw ambiguous }
            catch (_: Exception) { artworkFailure = true }
        }
        if (policy.repairArtwork && requested.isNotEmpty() && !artworkAllowed()) denied = true
        val final = read()
        val coverage = final.coverage()
        val artworkReason = if (artworkFailure) "ARTWORK_OPERATION_FAILED" else
            artworkReport?.let { artistArtworkRecoveryReason(it, final.requestedSlots(mode).intersect(requested)) }
        val finalEvidence = artistProfileWorkEvidence(final.profile.profile)
        val reason = artistBatchTerminalFailure(profileFailure, artworkReason, denied)
            ?: if (finalEvidence.needsRepair) "PROFILE_REPAIR_PENDING"
            else if ((planned.refreshProfile && fields?.profile == false) || (planned.repairArtwork && fields?.artwork == false))
                "MISSING_OR_PROTECTED_FIELDS" else null
        return when {
            coverage.complete && reason == null && (mode == ArtistBatchMode.REPAIR || !final.profile.stale) ->
                ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE, coverage)
            else -> ArtistBatchOutcome(ArtistBatchRowStatus.PARTIAL, coverage,
                reason ?: if (!coverage.biography && finalEvidence.biographyAbsenceKnown && !final.profile.stale)
                    "PROFILE_NO_BIOGRAPHY" else "MISSING_OR_PROTECTED_FIELDS")
        }
    }
}
