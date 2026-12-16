package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistVariantPresentationReadTest {
    private val id = "12345678-1234-4234-8234-123456789abc"
    private val other = "12345678-1234-4234-8234-123456789abd"
    private val a = ArtistExactTrackMember("a", "a-ha", "ta")
    private val b = ArtistExactTrackMember("b", "A-ha", "tb")
    private val rows = mapOf("a-ha" to listOf(a), "A-ha" to listOf(b))
    private val snapshot = ArtistExactMembershipSnapshot("phone", "a-ha", listOf("a-ha", "A-ha"), id, listOf(a,b), "digest")
    private fun read(s: ArtistExactMembershipSnapshot = snapshot, owner: String = "phone", r: Map<String,List<ArtistExactTrackMember>> = rows) =
        confirmedVariantPresentationScope(s, owner, r)
    @Test fun exactUnion() { assertEquals(ArtistProfileScope("phone", "a-ha", listOf("a","b"), id), read()) }
    @Test fun stableOrder() { assertEquals(read(), read(snapshot.copy(mergedCredits = snapshot.mergedCredits.reversed(), members = snapshot.members.reversed()))) }
    @Test fun wrongOwner() { assertNull(read(owner = "nas")) }
    @Test fun aggregateNotOwner() { assertNull(read(snapshot.copy(libraryId = null))) }
    @Test fun syntheticAggregateIdNotOwner() { assertNull(read(snapshot.copy(libraryId = "SCOPE_ALL"), owner = "SCOPE_ALL")) }
    @Test fun missingIdentity() { assertNull(read(snapshot.copy(verifiedMbid = null))) }
    @Test fun malformedIdentity() { assertNull(read(snapshot.copy(verifiedMbid = "not-an-id"))) }
    @Test fun missingCredit() { assertNull(read(r = mapOf("a-ha" to listOf(a)))) }
    @Test fun addedOccurrence() { assertNull(read(r = rows + ("a-ha" to listOf(a,a.copy(trackIdentity="tc"))))) }
    @Test fun changedOccurrence() { assertNull(read(r = rows + ("A-ha" to listOf(b.copy(trackIdentity="tc"))))) }
    @Test fun duplicateTrack() { val c = b.copy(trackIdentity = "ta"); assertNull(read(snapshot.copy(members=listOf(a,c)), r=rows+("A-ha" to listOf(c)))) }
    @Test fun sameAlbumAcrossVariants() { val c=b.copy(albumId="a"); assertNull(read(snapshot.copy(members=listOf(a,c)),r=rows+("A-ha" to listOf(c)))) }
    @Test fun nonCaseAlias() { val c=b.copy(literalCredit="Another"); assertNull(read(snapshot.copy(mergedCredits=listOf("a-ha","Another"),members=listOf(a,c)),r=mapOf("a-ha" to listOf(a),"Another" to listOf(c)))) }
    @Test fun extraDuplicateSnapshotRow() { assertNull(read(snapshot.copy(members=listOf(a,b,b)))) }
    @Test fun durableIdentityChanged() { assertFalse(expectedPresentationIdentityMatches(id, other)); assertTrue(expectedPresentationIdentityMatches(id,id)) }
    @Test fun legacyScopeUnchanged() { assertTrue(expectedPresentationIdentityMatches(null, other)); assertFalse(expectedPresentationIdentityMatches("invalid","invalid")) }
    @Test fun missingDisplayCredit() { assertNull(read(snapshot.copy(displayCredit="other"))) }
}
