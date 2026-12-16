package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistVariantTrackCorroborationTest {
    private val id="bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val other="0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val recording="11111111-1111-4111-8111-111111111111"
    private val release="22222222-2222-4222-8222-222222222222"
    private fun input(track:String,credit:String="A-ha",tags:EmbeddedArtistTags?=EmbeddedArtistTags(artistMbids=setOf(id),creditedNames=listOf(credit),recordingMbids=setOf(recording),releaseMbids=setOf(release))) =
        ArtistVariantTrackInput(ArtistContextOccurrence("album-$track",track),credit,tags)
    private class Gateway(private val response:suspend (MusicBrainzCreditClaim)->MusicBrainzCreditProofResult) : ArtistEnrichmentGateway {
        var calls=0
        override suspend fun findCandidates(localCredit:String)=error("unexpected")
        override suspend fun confirmedProfile(mbid:String)=error("unexpected")
        override suspend fun corroborateStructuredCredit(claim:MusicBrainzCreditClaim):MusicBrainzCreditProofResult {calls++;return response(claim)}
    }
    private fun gateway()=Gateway{MusicBrainzCreditProofResult.CorroboratedForReview(it.artistMbid,it.role)}
    private suspend fun review(g:Gateway,rows:List<ArtistVariantTrackInput>,consent:Boolean=true,current:suspend ()->Boolean={true}) =
        ArtistVariantTrackCorroboration(g).review(id,setOf(id),rows.associate{it.occurrence to it.literalCredit},rows,consent,current)
    @Test fun allOccurrencesRequireProofButDuplicateClaimUsesOneQuery()=runBlocking {
        val g=gateway();val result=review(g,listOf(input("one"),input("two","a-ha")))
        assertTrue(result.fullyCorroboratedForReview);assertEquals(1,g.calls);assertEquals(2,result.rows.size)
    }
    @Test fun noConsentNoNetwork()=runBlocking {
        val g=gateway();assertTrue(runCatching{review(g,listOf(input("one")),false)}.isFailure);assertEquals(0,g.calls)
    }
    @Test fun missingTagsNeverBorrowOtherTracksProof()=runBlocking {
        val g=gateway();val result=review(g,listOf(input("one"),input("two",tags=null)))
        assertFalse(result.fullyCorroboratedForReview);assertEquals(ArtistVariantTrackStatus.MISSING_TAGS,result.rows.last().status);assertEquals(1,g.calls)
    }
    @Test fun multipleArtistOrWrongCreditRejectBeforeNetwork()=runBlocking {
        val g=gateway();val row=input("one");val tags=requireNotNull(row.tags)
        val result=review(g,listOf(row.copy(tags=tags.copy(artistMbids=setOf(id,other))),input("two",tags=tags.copy(creditedNames=listOf("Other")))))
        assertTrue(result.rows.all{it.status==ArtistVariantTrackStatus.CONFLICT});assertEquals(0,g.calls)
    }
    @Test fun albumArtistOnlyIsNotTrackCreditEvidence()=runBlocking {
        val g=gateway();val row=input("one");val tags=requireNotNull(row.tags)
        val result=review(g,listOf(row.copy(tags=tags.copy(artistMbids=emptySet(),albumArtistMbids=setOf(id)))))
        assertFalse(result.fullyCorroboratedForReview);assertEquals(0,g.calls)
    }
    @Test fun remoteWrongIdentityOrRoleIsRejected()=runBlocking {
        val g=Gateway{MusicBrainzCreditProofResult.CorroboratedForReview(other,VerifiedCreditRole.ALBUM_ARTIST)}
        assertEquals(ArtistVariantTrackStatus.CONFLICT,review(g,listOf(input("one"))).rows.single().status)
    }
    @Test fun providerBlockedDistinctFromTransportFailure()=runBlocking {
        val g=Gateway{MusicBrainzCreditProofResult.Blocked(MusicBrainzCreditProofResult.Reason.ARTIST_NOT_CREDITED)}
        assertEquals(ArtistVariantTrackStatus.PROVIDER_BLOCKED,review(g,listOf(input("one"))).rows.single().status)
        assertEquals(ArtistVariantTrackStatus.FAILED,review(Gateway{error("offline")},listOf(input("one"))).rows.single().status)
    }
    @Test fun exactInputMembershipAndBudgetRequired()=runBlocking {
        val g=gateway();assertTrue(runCatching{review(g,(1..25).map{input("$it")})}.isFailure)
        assertTrue(runCatching{review(g,listOf(input("one"),input("one")))}.isFailure);assertEquals(0,g.calls)
    }
    @Test fun revokeDuringProviderResponsePreventsPublication()=runBlocking {
        var current=true;val g=Gateway{current=false;MusicBrainzCreditProofResult.CorroboratedForReview(it.artistMbid,it.role)}
        assertTrue(runCatching{review(g,listOf(input("one")),current={current})}.exceptionOrNull() is CancellationException)
        assertEquals(1,g.calls)
    }
    @Test fun unofferedCandidateCannotBeQueried()=runBlocking {
        val g=gateway();val row=input("one")
        assertTrue(runCatching{ArtistVariantTrackCorroboration(g).review(id,setOf(other),mapOf(row.occurrence to row.literalCredit),listOf(row),true){true}}.isFailure);assertEquals(0,g.calls)
    }
}
