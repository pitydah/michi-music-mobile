package org.michimusic.mobile.artist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistContextDestinationPolicyTest {
    @Test fun nulSeparatedIdsAreNotMembershipEvidence() {
        assertFalse(ArtistContextOccurrence("a\u0000b", "t").isValid())
        assertFalse(ArtistContextOccurrence("a", "t\u0000x").isValid())
        val d = ArtistContextDestination("phone", setOf(ArtistContextOccurrence("a\u0000b", "t")))
        val ready = ArtistDestinationPlan.Ready(ArtistContextSnapshot("root", 1, 2, 3, "A"), listOf(d))
        assertFalse(ready.structurallyValid())
        assertFalse(ArtistDestinationReceipt(ready, d, "A").permits("phone", "A", d.albumIds))
    }
    private val stamp = ArtistContextSnapshot("root", 1, 2, 3, "card")
    private val a = ArtistContextAlbum("a", "Artist", listOf("a1", "a2"))
    private val b = ArtistContextAlbum("b", "Artist", listOf("b1"))
    private val ar = setOf(ArtistContextOccurrence("a", "a1"), ArtistContextOccurrence("a", "a2"))
    private val br = setOf(ArtistContextOccurrence("b", "b1"))
    private fun plan(resolution: ArtistContextResolution, whole: Boolean = true,
        albums: List<ArtistContextAlbum> = listOf(a,b), snapshot: ArtistContextSnapshot = stamp) =
        ArtistContextDestinationPolicy.plan(snapshot,"Artist",albums,whole,resolution)
    private fun unique() = plan(ArtistContextResolution.Unique("phone",ar+br)) as ArtistDestinationPlan.Ready
    private fun multi() = plan(ArtistContextResolution.Multiple(mapOf("phone" to ar,"nas" to br))) as ArtistDestinationPlan.Ready

    @Test fun uniqueIsAutomaticAndContainsExactAlbums() {
        val result = unique(); val selected = requireNotNull(result.select(null))
        assertEquals("phone",selected.libraryId); assertEquals(listOf("a","b"),selected.albumIds)
        assertEquals(setOf("a1","a2","b1"),selected.trackIds)
    }
    @Test fun multipleRequiresExplicitChoiceAndUsesOnlyChosenAlbums() {
        val result = multi(); assertNull(result.select(null))
        val nas = result.destinations.single { it.libraryId == "nas" }
        assertEquals(listOf("b"),result.select(nas)?.albumIds)
        assertNull(result.select(nas.copy(occurrences=ar)))
    }
    @Test fun identicalCopiesDoNotSelectArbitrarily() {
        val result = plan(ArtistContextResolution.Multiple(mapOf("phone" to ar+br,"nas" to ar+br))) as ArtistDestinationPlan.Ready
        assertNull(result.select(null)); assertEquals(2,result.destinations.size)
    }
    @Test fun partialAlbumCannotBeWritten() {
        val result = plan(ArtistContextResolution.Multiple(mapOf("phone" to setOf(ar.first()), "nas" to setOf(ar.last())+br)))
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_ALBUM),result)
    }
    @Test fun guestAliasOrPartitionCannotBecomeAlbumAuthority() {
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_CREDIT),plan(ArtistContextResolution.Unique("phone",ar+br),false))
    }
    @Test fun incompleteOrForeignOccurrenceCannotBecomeDestination() {
        for (rows in listOf(ar, ar+br+ArtistContextOccurrence("foreign","t")))
            assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.NO_MEMBERSHIP),plan(ArtistContextResolution.Unique("phone",rows)))
    }
    @Test fun invalidAggregateSentinelNeverBecomesDestination() {
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.NO_MEMBERSHIP),plan(ArtistContextResolution.Unique("SCOPE_ALL",ar+br)))
    }
    @Test fun duplicateTrackOrAlbumAndForeignAlbumCreditFailClosed() {
        for (albums in listOf(listOf(a,a,b),listOf(a,b.copy(trackIds=listOf("a1"))),listOf(a,b.copy(credit="Other"))))
            assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_CREDIT),plan(ArtistContextResolution.Unique("phone",ar+br),albums=albums))
    }
    @Test fun loadingFailureStaleAndMissingStayDistinct() {
        for ((resolution,reason) in listOf(ArtistContextResolution.Loading to ArtistDestinationBlock.LOADING,
            ArtistContextResolution.ReadFailed to ArtistDestinationBlock.READ_FAILED, ArtistContextResolution.Stale to ArtistDestinationBlock.STALE,
            ArtistContextResolution.Incomplete to ArtistDestinationBlock.NO_MEMBERSHIP))
            assertEquals(ArtistDestinationPlan.Blocked(reason),plan(resolution))
    }
    @Test fun receiptRevokedWhenEpochOrOwnerOrMembershipChanges() {
        val result=unique(); val receipt=ArtistDestinationReceipt(result,requireNotNull(result.select(null)),"Artist")
        assertTrue(receipt.isCurrent(result,null)); assertFalse(receipt.isCurrent(multi(),null))
        assertFalse(receipt.isCurrent(result.copy(snapshot=stamp.copy(scopeGeneration=4)),null))
        assertFalse(receipt.isCurrent(result.copy(snapshot=stamp.copy(rootEpoch=3)),null))
        assertFalse(receipt.isCurrent(result.copy(snapshot=stamp.copy(catalogueRevision=3)),null))
        assertFalse(receipt.isCurrent(result.copy(destinations=listOf(result.destinations.single().copy(occurrences=ar))),null))
    }
    @Test fun explicitChoiceCannotBeReusedAfterChange() {
        val result=multi(); val phone=result.destinations.single { it.libraryId=="phone" }; val nas=result.destinations.single { it.libraryId=="nas" }
        val receipt=ArtistDestinationReceipt(result,phone,"Artist")
        assertTrue(receipt.isCurrent(result,phone)); assertFalse(receipt.isCurrent(result,null)); assertFalse(receipt.isCurrent(result,nas))
    }
    @Test fun mutationFenceRejectsForeignKeysAndAllowsExplicitAlbumSubset() {
        val result=unique(); val receipt=ArtistDestinationReceipt(result,requireNotNull(result.select(null)),"Artist")
        assertTrue(receipt.permits("phone","Artist",listOf("b","a")))
        assertFalse(receipt.permits("nas","Artist",listOf("a","b")))
        assertFalse(receipt.permits("phone","Other",listOf("a","b")))
        assertFalse(receipt.permits("phone","Artist",listOf("a")))
        assertTrue(receipt.permits("phone","Artist",listOf("a"),true))
        assertFalse(receipt.permits("phone","Artist",listOf("a","foreign"),true))
        assertFalse(receipt.permits("phone","Artist",listOf("a","a"),true))
        assertTrue(receipt.permitsTrack("phone","a1")); assertFalse(receipt.permitsTrack("nas","a1")); assertFalse(receipt.permitsTrack("phone","foreign"))
    }
    @Test fun forgedOrDuplicateOwnerReceiptCannotAuthorizeAnyOperation() {
        val p = unique(); val d = p.destinations.single()
        val foreign = d.copy(libraryId = "foreign")
        for (r in listOf(ArtistDestinationReceipt(p, foreign, "Artist"),
            ArtistDestinationReceipt(p.copy(destinations = listOf(d, d.copy(occurrences = ar))), d, "Artist"),
            ArtistDestinationReceipt(p.copy(snapshot = stamp.copy(rootEpoch = -1)), d, "Artist"))) {
            assertFalse(r.permits(r.destination.libraryId, "Artist", r.destination.albumIds))
            assertFalse(r.permitsTrack(r.destination.libraryId, r.destination.trackIds.first()))
        }
    }
}
