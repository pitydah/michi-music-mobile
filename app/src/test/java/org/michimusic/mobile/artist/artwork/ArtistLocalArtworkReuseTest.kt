package org.michimusic.mobile.artist.artwork

import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkLinkRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord

class ArtistLocalArtworkReuseTest {
    private val anchor = ArtistIdentityAnchor("lib", "credit", "group", "05072650-4b05-4e8b-83d0-dba2576e306a", "Q42", "Artist")
    private val thumb = ArtworkSlot.ARTIST_THUMB
    private val hero = ArtworkSlot.ARTIST_HERO
    private val hash = "a".repeat(64)
    private val id = "sha256:$hash"
    private fun absent(slot: ArtworkSlot) = ArtistArtworkSlotStamp(anchor, slot, null, null, null)
    private fun source(slot: ArtworkSlot = hero): ArtistArtworkSlotStamp {
        val asset = ArtistArtworkAssetRecord(id, anchor.confirmedMbid, anchor.verifiedQid, "COMMONS_P18",
            "https://commons.wikimedia.org/wiki/File:Artist.jpg", "https://upload.wikimedia.org/wikipedia/commons/a/a0/Artist.jpg",
            "artist-artwork/$hash.jpg", hash, "image/jpeg", 1200, 800, "CC BY-SA 2.0",
            "https://creativecommons.org/licenses/by-sa/2.0/", "Author", "VERIFIED_QID_REFERENCE", 1)
        val link = ArtistArtworkLinkRecord(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, slot.name,
            anchor.confirmedMbid, id, anchor.verifiedQid, asset.source, asset.sourcePageUrl, asset.imageUrl,
            asset.licenseId, asset.licenseUrl, asset.attribution, asset.evidence, 1)
        val row = ArtistArtworkSelectionRecord(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, slot.name,
            id, anchor.confirmedMbid, .1f, .8f, false, 1, 1)
        val photo = ArtistArtworkSelection(slot, id, anchor.confirmedMbid, "/private/${asset.localRelativePath}",
            ArtworkFocus(.1f,.8f), false, 1)
        return ArtistArtworkSlotStamp(anchor, slot, row, asset, link, ArtistArtworkFileStamp(1024, 1), photo)
    }
    private fun reuse(s: ArtistArtworkSlotStamp = source()) = planArtistLocalArtworkReuse(anchor,listOf(absent(thumb),s),thumb)
    @Test fun heroToThumbUsesSameBytesAndIndependentFocus() {
        val s = source(); val p = requireNotNull(reuse(s))
        assertEquals(hash,p.downloaded.sha256); assertEquals(s.asset!!.localRelativePath,p.downloaded.relativePath)
        assertEquals(ArtworkFocus(.5f,.5f),p.focus); assertFalse(p.focus == s.presentation!!.focus)
        assertEquals(s.link!!.attribution,p.candidate.attribution)
    }
    @Test fun sufficientlyWideThumbCanFillHero() {
        val p = requireNotNull(planArtistLocalArtworkReuse(anchor,listOf(source(thumb),absent(hero)),hero))
        assertEquals(ArtworkFocus(.5f,.45f),p.focus)
    }
    @Test fun squareOrSmallThumbDoesNotFillHero() {
        val s = source(thumb); val asset = requireNotNull(s.asset)
        for (a in listOf(asset.copy(width=800,height=800),asset.copy(width=640,height=450),asset.copy(height=400)))
            assertNull(planArtistLocalArtworkReuse(anchor,listOf(s.copy(asset=a),absent(hero)),hero))
    }
    @Test fun existingDestinationNeverReplacedEvenIfDamaged() {
        val t = source(thumb); val damaged = t.copy(presentation=t.presentation!!.copy(status=ArtworkLoadStatus.CACHE_ERROR))
        assertNull(planArtistLocalArtworkReuse(anchor,listOf(damaged,source()),thumb))
    }
    @Test fun manualSourceNeverPropagated() {
        val s = source(); assertNull(reuse(s.copy(row=s.row!!.copy(manuallyChosen=true),presentation=s.presentation!!.copy(manuallyChosen=true))))
    }
    @Test fun foreignOwnerOrMbidOrQidRejected() {
        val s = source(); assertNull(reuse(s.copy(anchor=anchor.copy(libraryId="other"))))
        assertNull(reuse(s.copy(row=s.row!!.copy(confirmedMbid="other"))))
        assertNull(reuse(s.copy(link=s.link!!.copy(verifiedQid="Q43"))))
    }
    @Test fun globalAssetIdentityIsNotTheScopedAuthority() {
        val s = source(); val p = requireNotNull(reuse(s.copy(asset=s.asset!!.copy(confirmedMbid="other",verifiedQid="Q43",attribution="Other"))))
        assertEquals(anchor.confirmedMbid,p.candidate.confirmedMbid); assertEquals("Author",p.candidate.attribution)
    }
    @Test fun missingOrUnverifiedEvidenceRejected() {
        val s = source(); assertNull(reuse(s.copy(link=null))); assertNull(reuse(s.copy(file=null)))
        assertNull(reuse(s.copy(link=s.link!!.copy(evidence="USER_SELECTED"))))
        assertNull(reuse(s.copy(presentation=s.presentation!!.copy(status=ArtworkLoadStatus.CACHE_ERROR))))
    }
    @Test fun unsafePathHashOrOversizedFileRejected() {
        val s = source(); val asset = requireNotNull(s.asset)
        assertNull(reuse(s.copy(asset=asset.copy(localRelativePath="../foreign.jpg"))))
        assertNull(reuse(s.copy(asset=asset.copy(sha256="b".repeat(64)))))
        assertNull(reuse(s.copy(file=ArtistArtworkFileStamp(8L*1024*1024+1,1))))
    }
    @Test fun incompleteOrRepeatedSlotsNeverReuse() {
        assertNull(planArtistLocalArtworkReuse(anchor,listOf(source()),thumb))
        assertNull(planArtistLocalArtworkReuse(anchor,listOf(source(),source()),thumb))
    }
    @Test fun decodeMemoEvictsLeastRecentlyUsed() {
        val memo=ArtistArtworkDecodeMemo(2); memo.remember("a");memo.remember("b");assertTrue(memo.contains("a"));memo.remember("c")
        assertFalse(memo.contains("b"));assertTrue(memo.contains("a"));assertTrue(memo.contains("c"))
    }
    @Test fun decodeMemoNeverTreatsUnknownDigestAsVerified() {
        val memo=ArtistArtworkDecodeMemo(1); assertFalse(memo.contains(hash));memo.remember(hash)
        assertFalse(memo.contains("b".repeat(64)));memo.remember("b".repeat(64));assertFalse(memo.contains(hash))
    }
    @Test fun sameLengthAndMtimeReplacementFailsFreshHash() = runBlocking {
        val f = File.createTempFile("artwork", ".jpg")
        try {
            f.writeText("abcd"); val mtime = f.lastModified()
            val digest = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            assertTrue(matchesArtistArtworkBytes(f,digest,4))
            f.writeText("wxyz"); f.setLastModified(mtime)
            assertFalse(matchesArtistArtworkBytes(f,digest,4))
        } finally { f.delete() }
    }
    @Test fun invalidLengthAndDigestAreRejected() = runBlocking {
        val f = File.createTempFile("artwork", ".jpg")
        try {
            f.writeText("abcd")
            assertFalse(matchesArtistArtworkBytes(f,hash,3))
            assertFalse(matchesArtistArtworkBytes(f,hash,8L*1024*1024+1))
            assertFalse(matchesArtistArtworkBytes(f,"not-a-digest",4))
        } finally { f.delete() }
    }
    @Test fun missingLicenseAttributionAndUnsafeUrlPreventReuse() {
        val s = source(); val l = s.link!!
        assertNull(reuse(s.copy(link=l.copy(licenseId="All rights reserved"))))
        assertNull(reuse(s.copy(link=l.copy(attribution=""))))
        assertNull(reuse(s.copy(link=l.copy(imageUrl="https://foreign.example/photo.jpg"))))
    }
    @Test fun commitAcceptsExactSourceAndVacantTarget() {
        val s=source();assertTrue(artistLocalReuseCommitMatches(s,anchor,thumb,s.row,s.asset,s.link,null,null))
    }
    @Test fun commitRejectsSourceRevisionOrManualChange() {
        val s=source(); val row=requireNotNull(s.row)
        assertFalse(artistLocalReuseCommitMatches(s,anchor,thumb,row.copy(revision=2),s.asset,s.link,null,null))
        assertFalse(artistLocalReuseCommitMatches(s,anchor,thumb,row.copy(manuallyChosen=true),s.asset,s.link,null,null))
    }
    @Test fun commitRejectsChangedProvenanceEvenAtSameRevision() {
        val s=source();assertFalse(artistLocalReuseCommitMatches(s,anchor,thumb,s.row,s.asset,s.link!!.copy(attribution="Other"),null,null))
        assertFalse(artistLocalReuseCommitMatches(s,anchor,thumb,s.row,s.asset!!.copy(width=1300),s.link,null,null))
    }
    @Test fun commitRejectsConcurrentTargetOrOrphanLink() {
        val s=source();val t=source(thumb)
        assertFalse(artistLocalReuseCommitMatches(s,anchor,thumb,s.row,s.asset,s.link,t.row,null))
        assertFalse(artistLocalReuseCommitMatches(s,anchor,thumb,s.row,s.asset,s.link,null,t.link))
    }
}
