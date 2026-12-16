package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistVariantReviewEvidenceTest {
    private val a = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val b = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private fun row(credit: String, track: String, mbid: String? = null, library: String? = "phone") =
        ArtistMembershipOccurrence(library, "album-$track", credit, track, mbid)
    private val rows = listOf(row("A-ha", "1", a), row("a-ha", "2"))
    private fun hint(members: List<ArtistMembershipOccurrence> = rows) = ArtistVariantHint(
        members.map { it.literalCredit }.distinct(), ArtistVariantReason.MIXED_EVIDENCE,
        members.first().libraryId, members.map { it.albumId }.distinct())
    private fun receipt(members: List<ArtistMembershipOccurrence> = rows, root: String = "root",
                        epoch: Long = 1, scope: String = "all", h: ArtistVariantHint = hint(members)) =
        ArtistVariantReviewEvidence.separationReceipt(root, epoch, scope, h, members)

    @Test fun allTracksMustConfirmBeforeMerge() {
        val partial = rows + row("a-ha", "3", a)
        assertNull(ArtistVariantReviewEvidence.completeSharedIdentity(partial))
        assertEquals(a, ArtistVariantReviewEvidence.completeSharedIdentity(partial.map { it.copy(verifiedMbid = a) }))
    }
    @Test fun distinctMbidsNeverMerge() { assertNull(ArtistVariantReviewEvidence.completeSharedIdentity(listOf(rows[0], rows[1].copy(verifiedMbid = b)))) }
    @Test fun duplicateTrackCannotAuthorizeMerge() { assertNull(ArtistVariantReviewEvidence.completeSharedIdentity(listOf(rows[0], rows[0].copy(literalCredit = "a-ha")))) }
    @Test fun differentLibrariesNeverMerge() { assertNull(ArtistVariantReviewEvidence.completeSharedIdentity(listOf(rows[0], rows[1].copy(libraryId = "nas", verifiedMbid = a)))) }
    @Test fun comparisonKeepsLiteralMembershipAndCounts() {
        val result = ArtistVariantReviewEvidence.compare(hint(), rows)
        assertEquals(listOf("A-ha", "a-ha"), result.map { it.credit })
        assertEquals(listOf(1, 0), result.map { it.verifiedCount })
        assertEquals(listOf(listOf("album-1"), listOf("album-2")), result.map { it.albumIds })
    }
    @Test fun receiptIsOrderIndependent() { assertNotNull(receipt()); assertEquals(receipt(), receipt(rows.reversed())) }
    @Test fun rootScopeAndEpochInvalidateReceipt() {
        assertNotEquals(receipt(), receipt(root = "new")); assertNotEquals(receipt(), receipt(epoch = 2)); assertNotEquals(receipt(), receipt(scope = "one:phone"))
    }
    @Test fun newTrackAndNewEvidenceInvalidateReceipt() {
        assertNotEquals(receipt(), receipt(rows + row("a-ha", "3")))
        assertNotEquals(receipt(), receipt(listOf(rows[0], rows[1].copy(verifiedMbid = b))))
    }
    @Test fun verifiedSameIdentityCannotBeDismissed() { assertNull(receipt(rows.map { it.copy(verifiedMbid = a) })) }
    @Test fun sameLiteralConflictCannotBeDismissed() { assertNull(receipt(rows.map { it.copy(literalCredit = "Alex") })) }
    @Test fun invalidOrDuplicateMemberCannotBeDismissed() {
        assertNull(receipt(rows + rows[0])); assertNull(receipt(listOf(rows[0], rows[1].copy(verifiedMbid = "bad"))))
    }
    @Test fun incompleteAlbumCoverageCannotBeDismissed() { assertNull(receipt(h = hint().copy(albumIds = listOf("album-1")))) }
    @Test fun sameCountReplacementInvalidatesReceipt() { assertNotEquals(receipt(), receipt(listOf(rows[0], rows[1].copy(trackIdentity = "replacement")))) }
    @Test fun groupingDoesNotMergePartiallyVerifiedVariants() {
        val plan = planArtistMemberships(rows + row("a-ha", "3", a))
        assertEquals(2, plan.entries.size)
        assertEquals(ArtistVariantReason.MIXED_EVIDENCE, plan.variantHints.single().reason)
        assertEquals(3, plan.entries.sumOf { it.trackCount })
    }
    @Test fun groupingMergesOnlyCompleteEqualIdentityAndPreservesTracks() {
        val verified = (rows + row("a-ha", "3", a)).map { it.copy(verifiedMbid = a) }
        val plan = planArtistMemberships(verified)
        assertEquals(1, plan.entries.size)
        assertEquals(3, plan.entries.single().trackCount)
        assertEquals(3, plan.entries.single().albumIds.size)
        assertTrue(plan.variantHints.isEmpty())
    }
    @Test fun groupingDoesNotTreatAggregateSentinelAsOwner() {
        val plan = planArtistMemberships(rows.map { it.copy(libraryId = null, verifiedMbid = a) })
        assertEquals(2, plan.entries.size)
    }
    @Test fun trueHomonymsRetainTrackScopedPartition() {
        val plan = planArtistMemberships(listOf(row("Alex", "1", a), row("Alex", "2", b)))
        assertEquals(2, plan.entries.size)
        assertTrue(plan.entries.all { it.identityPartitioned })
        assertEquals(ArtistVariantReason.IDENTITY_CONFLICT, plan.variantHints.single().reason)
        assertNull(receipt(h = plan.variantHints.single()))
    }
}
