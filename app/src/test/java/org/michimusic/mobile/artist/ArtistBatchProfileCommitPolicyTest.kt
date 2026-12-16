package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchProfileCommitPolicyTest {
    private val id = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val other = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val profile = ArtistExternalProfile(id,"Artist")
    private val expected = PersistedArtistProfile(profile,false,"association")
    private fun allowed(p: PersistedArtistProfile = expected, r: ArtistExternalProfile = profile, lib: String = "phone", albums: List<String> = listOf("a","b")) =
        artistBatchProfileCommitAllowed(lib,"Artist",albums,p,r)
    @Test fun matchingIdentityAndExactContextAllowed() { assertTrue(allowed(r=profile.copy(biography="Bio"))) }
    @Test fun identityReplacementForbidden() { assertFalse(allowed(r=profile.copy(mbid=other))) }
    @Test fun noAggregateOrMalformedContext() { assertFalse(allowed(lib="SCOPE_ALL")); assertFalse(allowed(albums=listOf("a","a"))); assertFalse(allowed(albums=listOf(""))) }
    @Test fun invalidFingerprintInputsCannotAuthorizeWrites() {
        assertFalse(allowed(lib=" SCOPE_ALL "))
        assertFalse(allowed(albums=listOf("a\u0000b")))
        assertFalse(artistBatchDirectBindingsMatch(listOf("a\u0000b"),listOf("a\u0000b" to "x"),"x"))
        assertNull(scopedArtistCreditKey("phone","Artist",listOf("a\u0000b")))
        assertEquals(scopedArtistCreditKey("phone","Artist",listOf("a","b")),
            scopedArtistCreditKey("phone","Artist",listOf("b","a")))
    }
    @Test fun missingBindingsForbidden() { assertFalse(allowed(p=expected.copy(needsConfirmation=true))); assertFalse(allowed(p=expected.copy(unboundAlbumIds=listOf("a")))); assertFalse(allowed(p=expected.copy(associationGroupKey=null))) }
    @Test fun exactDirectBindingsAllowed() { assertTrue(artistBatchDirectBindingsMatch(listOf("a","b"),listOf("b" to "x","a" to "x"),"x")) }
    @Test fun mixedDirectBindingsRejected() { assertFalse(artistBatchDirectBindingsMatch(listOf("a","b"),listOf("a" to "x","b" to "y"),"x")) }
    @Test fun missingExtraDuplicateBindingsRejected() { val a=listOf("a","b"); assertFalse(artistBatchDirectBindingsMatch(a,listOf("a" to "x"),"x")); assertFalse(artistBatchDirectBindingsMatch(a,listOf("a" to "x","c" to "x"),"x")); assertFalse(artistBatchDirectBindingsMatch(a,listOf("a" to "x","a" to "x"),"x")) }
}
