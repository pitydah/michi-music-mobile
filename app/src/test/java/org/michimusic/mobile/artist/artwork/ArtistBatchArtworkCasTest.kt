package org.michimusic.mobile.artist.artwork

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchArtworkCasTest {
    private val absent=ArtistManualArtworkSnapshot(null,null)
    private val existing=ArtistManualArtworkSnapshot("asset",12)
    private fun match(expected: ArtistManualArtworkSnapshot=existing, asset:String?="asset", revision:Long?=12,
        mbid:String?="mbid", manual:Boolean=false, link:String?="asset") =
        artistBatchArtworkSlotMatches(expected,asset,revision,mbid,manual,"mbid",link)
    @Test fun exactAutomaticSlotMayBeRepaired() { assertTrue(match()) }
    @Test fun emptySlotRequiresExactAbsence() { assertTrue(match(absent,null,null,null,false,null));assertFalse(match(absent)) }
    @Test fun manualSelectionNeverOverwritten() { assertFalse(match(manual=true)) }
    @Test fun concurrentAssetChangeRejected() { assertFalse(match(asset="new",link="new")) }
    @Test fun concurrentRevisionOrFocusChangeRejected() { assertFalse(match(revision=13)) }
    @Test fun deletionDuringDownloadRejected() { assertFalse(match(asset=null,revision=null,mbid=null,link=null)) }
    @Test fun foreignMbidRejected() { assertFalse(match(mbid="other")) }
    @Test fun contradictoryLinkRejectedButMissingLinkRepairable() { assertFalse(match(link="other"));assertTrue(match(link=null)) }
    @Test fun orphanLinkCannotAuthorizeNewSelection() { assertFalse(match(absent,null,null,null,false,"orphan")) }
    @Test fun invalidSnapshotFailsClosed() { assertFalse(match(expected=ArtistManualArtworkSnapshot("asset",-1),revision=-1));assertFalse(match(revision=null)) }
}
