package org.michimusic.mobile.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.mobile.artist.ArtistExactMembershipProjection
import org.michimusic.mobile.artist.ArtistExactMembershipResult
import org.michimusic.mobile.artist.ArtistMembershipOccurrence
import org.michimusic.mobile.artist.ArtistPresentationEntry

class ArtistAggregateReadTicketsTest {
    private val root = ArtistReviewRootGuard(MusicRootStamp("root", 3L), 8L)
    private val local = ArtistMembershipOccurrence(null, "album-a", "Artist", "device\u0000a\u0000content://local/a")
    private val other = ArtistMembershipOccurrence(null, "album-b", "Other", "remote\u0000b\u0000https://music/b")
    private val entry = ArtistPresentationEntry("Artist", listOf("Artist"), listOf("album-a"), 1, null, null)
    private val mbidA = "11111111-1111-4111-8111-111111111111"
    private val mbidB = "22222222-2222-4222-8222-222222222222"

    @Test fun mixedCatalogDoesNotRequireOwnerOrMbid() {
        val store = ArtistExactMembershipTicketStore { 100L }
        val token = requireNotNull(store.issue(root, null, entry, listOf(local, other), aggregateScopeEpoch = 5L))
        val result = store.resolveAgainstCatalog(token, root, null, listOf(entry), listOf(local, other), 5L)
        assertNotNull(result)
        assertNull(result?.libraryId)
        assertNull(result?.verifiedMbid)
        assertEquals(listOf(local.trackIdentity), result?.members?.map { it.trackIdentity })
        assertFalse(token.contains("content"))
    }

    @Test fun guestProjectionNeverIncludesUncreditedTrackOnSameAlbum() {
        val rows = listOf(local, other.copy(albumId = local.albumId))
        val result = ArtistExactMembershipProjection.prepareAggregateRead(entry, rows) as ArtistExactMembershipResult.Ready
        assertEquals(listOf(local.trackIdentity), result.snapshot.members.map { it.trackIdentity })
    }

    @Test fun inferredDeviceIdIsNotPromotedToWriteOwner() {
        val rows = listOf(local.copy(libraryId = "device"), other.copy(libraryId = "device"))
        val e = entry.copy(libraryId = "device")
        val store = ArtistExactMembershipTicketStore { 100L }
        val token = requireNotNull(store.issue(root, "device", e, rows, aggregateScopeEpoch = 5L))
        assertNull(store.preview(token, root)?.libraryId)
        assertNull(store.resolve(token, root, "device", e, rows)) // cannot replay through One
        assertNull(store.preview(token, root))
    }

    @Test fun oneTicketCannotBeReplayedThroughAll() {
        val store = ArtistExactMembershipTicketStore { 100L }
        val e = entry.copy(libraryId = "device")
        val rows = listOf(local.copy(libraryId = "device"))
        val token = requireNotNull(store.issue(root, "device", e, rows))
        assertFalse(store.aggregateContextCurrent(token, root, 5L))
        assertNull(store.resolve(token, root, "device", e, rows, aggregateScopeEpoch = 5L))
    }

    @Test fun selectionEpochInvalidatesAllOneAllReplay() {
        val store = ArtistExactMembershipTicketStore { 100L }
        val token = requireNotNull(store.issue(root, null, entry, listOf(local), aggregateScopeEpoch = 5L))
        assertTrue(store.aggregateContextCurrent(token, root, 5L))
        assertFalse(store.aggregateContextCurrent(token, root, 7L))
        assertNull(store.resolve(token, root, null, entry, listOf(local), aggregateScopeEpoch = 7L))
        assertNull(store.resolve(token, root, null, entry, listOf(local), aggregateScopeEpoch = 5L))
    }

    @Test fun changedExactTrackCannotReuseTicketEvenAtEqualCount() {
        val store = ArtistExactMembershipTicketStore { 100L }
        val token = requireNotNull(store.issue(root, null, entry, listOf(local), aggregateScopeEpoch = 5L))
        assertNull(store.resolve(token, root, null, entry,
            listOf(local.copy(trackIdentity = "replacement")), aggregateScopeEpoch = 5L))
    }

    @Test fun unrelatedTrackChangeDoesNotExpandSelectedCard() {
        val store = ArtistExactMembershipTicketStore { 100L }
        val token = requireNotNull(store.issue(root, null, entry, listOf(local, other), aggregateScopeEpoch = 5L))
        val result = store.resolve(token, root, null, entry, listOf(local, other.copy(trackIdentity = "new")), 5L)
        assertEquals(listOf(local.trackIdentity), result?.members?.map { it.trackIdentity })
    }

    @Test fun conflictingLibrariesAreNotSilentlyDropped() {
        assertTrue(ArtistExactMembershipProjection.prepareAggregateRead(entry,
            listOf(local, other.copy(libraryId = "other"))) is ArtistExactMembershipResult.Blocked)
    }

    @Test fun unverifiedAliasMergeCannotIssueAggregateTicket() {
        val e = entry.copy(mergedCredits = listOf("Artist", "artist"), albumIds = listOf("album-a", "album-b"), trackCount = 2)
        val rows = listOf(local, other.copy(literalCredit = "artist"))
        val store = ArtistExactMembershipTicketStore { 100L }
        assertNull(store.issue(root, null, e, rows, aggregateScopeEpoch = 5L))
    }

    @Test fun verifiedAliasMergePreservesBothExactTracksWithoutWriteOwner() {
        val e = entry.copy(mergedCredits = listOf("Artist", "artist"), albumIds = listOf("album-a", "album-b"), trackCount = 2, libraryId = "phone", mbid = mbidA)
        val rows = listOf(local.copy(libraryId = "phone", verifiedMbid = mbidA), other.copy(libraryId = "phone", literalCredit = "artist", verifiedMbid = mbidA))
        val result = ArtistExactMembershipProjection.prepareAggregateRead(e, rows) as ArtistExactMembershipResult.Ready
        assertNull(result.snapshot.libraryId)
        assertEquals(2, result.snapshot.members.size)
    }

    @Test fun partitionedHomonymsKeepOnlyVerifiedMembers() {
        val e = entry.copy(libraryId = "phone", mbid = mbidA, identityPartitioned = true)
        val rows = listOf(local.copy(libraryId = "phone", verifiedMbid = mbidA), other.copy(libraryId = "phone", literalCredit = "Artist", verifiedMbid = mbidB))
        val result = ArtistExactMembershipProjection.prepareAggregateRead(e, rows) as ArtistExactMembershipResult.Ready
        assertEquals(listOf(local.trackIdentity), result.snapshot.members.map { it.trackIdentity })
        assertTrue(ArtistExactMembershipProjection.prepareAggregateRead(e, rows.map { it.copy(albumId = "album-a") }) is ArtistExactMembershipResult.Blocked)
    }

    @Test fun aggregateProjectionHasIndependentDigestNamespace() {
        val e = entry.copy(libraryId = "phone")
        val rows = listOf(local.copy(libraryId = "phone"))
        val a = ArtistExactMembershipProjection.prepareAggregateRead(e, rows) as ArtistExactMembershipResult.Ready
        val b = ArtistExactMembershipProjection.prepare(e, rows, "phone") as ArtistExactMembershipResult.Ready
        assertFalse(a.snapshot.membershipDigest == b.snapshot.membershipDigest)
        assertEquals(b.snapshot.members, a.snapshot.members)
        assertFalse(a.snapshot.revalidate(e, rows, "phone"))
    }

    @Test fun aggregateTokenStillHonorsRootAndExpiry() {
        var now = 100L
        val store = ArtistExactMembershipTicketStore { now }
        val token = requireNotNull(store.issue(root, null, entry, listOf(local), aggregateScopeEpoch = 5L))
        assertFalse(store.aggregateContextCurrent(token, root.copy(catalogRevision = 9L), 5L))
        val fresh = requireNotNull(store.issue(root, null, entry, listOf(local), aggregateScopeEpoch = 5L))
        now += 20L * 60 * 1000
        assertFalse(store.aggregateContextCurrent(fresh, root, 5L))
    }
}
