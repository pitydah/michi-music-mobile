package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.player.wave2.Wave2CueProgram

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Wave2CueSessionFactoryTest {
    private fun owner(id: String, path: String = "content://media/external/audio/8",
        source: TrackSource = TrackSource.LOCAL, sourceId: String = "", ms: Long = 120_000L) =
        Track(id = id, title = "Full album", artist = "Performer", album = "Physical album",
            filepath = path, source = source, sourceId = sourceId, duration = ms,
            contentHash = "physical-hash", replayGainTrack = -5f,
            observedArtistMbids = listOf("mbid"), observedTagsParsed = true)

    private val cue = """TITLE "CUE Album"
PERFORMER "CUE Performer"
FILE "album.flac" WAVE
TRACK 01 AUDIO
TITLE "Intro"
INDEX 01 00:00:00
TRACK 02 AUDIO
TITLE "Next"
INDEX 01 01:00:00"""

    private fun project(text: String = cue, physical: Track = owner("physical-1"), index: Int = 0) =
        Wave2CueSessionFactory.project(text, mapOf("album.flac" to physical), index)

    @Test fun sessionItemsCarryExactClipsAndVerifiedOwners() {
        val result = requireNotNull(project())
        assertEquals(2, result.items.size)
        assertEquals(0L, result.items[0].clippingConfiguration.startPositionMs)
        assertEquals(60_000L, result.items[0].clippingConfiguration.endPositionMs)
        assertEquals(60_000L, result.items[1].clippingConfiguration.startPositionMs)
        assertEquals(120_000L, result.items[1].clippingConfiguration.endPositionMs)
        assertTrue(result.items.all { it.localConfiguration?.uri.toString() == "content://media/external/audio/8" })
        assertTrue(result.items.all { it.mediaId.startsWith("song/cue-v1-") })
        assertEquals("physical-1", result.items[0].mediaMetadata.cueReceipt?.physicalTrackId)
        assertEquals("album.flac", result.items[1].mediaMetadata.cueReceipt?.cueFile)
    }

    @Test fun exactFlacProjectionRetainsCdFramesAndPhysicalEof() {
        val text = cue.replace("INDEX 01 01:00:00", "INDEX 01 00:00:01")
        val p = requireNotNull(Wave2CueSessionFactory.project(text, mapOf("album.flac" to owner("physical-1")), 0, exactNativeFlac = true))
        val first = requireNotNull(Wave2CueSessionFactory.exactFlacTag(p.items[0]))
        val second = requireNotNull(Wave2CueSessionFactory.exactFlacTag(p.items[1]))
        assertEquals(0L, first.window.startCd)
        assertEquals(1L, first.window.endCd)
        assertEquals(1L, second.window.startCd)
        assertEquals(null, second.window.endCd)
        assertEquals(13L, second.startMs)
        assertEquals(13_333L, second.window.startUs)
        assertEquals(588L, second.window.resolve(44_100, 5_292_000).first)
        assertFalse(first.matches(p.items[1]))
        assertFalse(second.matches(p.items[0]))
        assertTrue(first.queueEntryId != second.queueEntryId)
        assertTrue(Wave2CueSessionFactory.exactFlacTag(requireNotNull(project()).items[0]) == null)
    }
    @Test fun nonFlacCannotGrantFlacAuthorityAndExactTagCannotTransferToOtherQueueRow() {
        val text = cue.replace("album.flac", "album.wav")
        val p = requireNotNull(Wave2CueSessionFactory.project(text, mapOf("album.wav" to owner("physical-1")), 0, true))
        assertTrue(p.items.all { Wave2CueSessionFactory.exactFlacTag(it) == null })
        val a = requireNotNull(Wave2CueSessionFactory.project(cue, mapOf("album.flac" to owner("physical-1")), 0, true))
        val b = requireNotNull(Wave2CueSessionFactory.project(cue, mapOf("album.flac" to owner("physical-1")), 0, true))
        val item = a.items[0]
        val tag = requireNotNull(Wave2CueSessionFactory.exactFlacTag(item))
        val forged = androidx.media3.common.MediaItem.Builder().setMediaId(item.mediaId)
            .setUri(item.localConfiguration?.uri).setClippingConfiguration(item.clippingConfiguration)
            .setMediaMetadata(b.items[0].mediaMetadata).setTag(tag).build()
        assertTrue(Wave2CueSessionFactory.exactFlacTag(forged) == null)
    }
    @Test fun serviceReconstructsExactWindowWithoutClientTag() {
        val text = cue.replace("INDEX 01 01:00:00", "INDEX 01 00:00:01")
        val p = requireNotNull(project(text))
        val item = p.items[0]
        val a = requireNotNull(Wave2CueSessionFactory.verifiedServiceFlacTag(item.mediaId,
            item.localConfiguration?.uri.toString(), "album.flac", 0, 13, 120000, p.entries[0].entryId))
        val b = requireNotNull(Wave2CueSessionFactory.verifiedServiceFlacTag(p.items[1].mediaId,
            item.localConfiguration?.uri.toString(), "album.flac", 13, 120000, 120000, p.entries[1].entryId))
        assertEquals(1L,a.window.endCd)
        assertEquals(1L,b.window.startCd)
        assertEquals(null,b.window.endCd)
        assertTrue(Wave2CueSessionFactory.exactFlacTag(item) == null)
        for (frame in 0L..500L) {
            val start = frame*1000/75
            val end = (frame+1)*1000/75
            val w = requireNotNull(org.michimusic.player.wave2.Wave2CueExactPcmWindow.fromVerifiedMillis(start,end,120000))
            assertEquals(frame,w.startCd)
            assertEquals(frame+1,w.endCd)
        }
        for (invalid in listOf(1L,12L,14L,25L,27L))
            assertTrue(org.michimusic.player.wave2.Wave2CueExactPcmWindow.fromVerifiedMillis(invalid,40,120000) == null)
        assertTrue(Wave2CueSessionFactory.verifiedServiceFlacTag(item.mediaId,"https://invalid/album.flac","album.flac",0,13,120000,p.entries[0].entryId) == null)
        assertTrue(Wave2CueSessionFactory.verifiedServiceFlacTag(item.mediaId,item.localConfiguration?.uri.toString(),"album.wav",0,13,120000,p.entries[0].entryId) == null)
    }
    @Test fun metadataNeverInheritsWholeFileGainOrTagProof() {
        val clip = requireNotNull(project()).tracks.first()
        assertEquals("Intro", clip.title)
        assertEquals("CUE Album", clip.album)
        assertEquals("CUE Performer", clip.artist)
        assertTrue(clip.replayGainTrack.isNaN())
        assertEquals("", clip.contentHash)
        assertTrue(clip.observedArtistMbids.isEmpty())
        assertFalse(clip.observedTagsParsed)
        assertEquals(60_000L, clip.duration)
    }

    @Test fun distinctVirtualRowsHaveDistinctImmutableOccurrences() {
        val p = requireNotNull(project())
        assertTrue(p.entries[0].entryId != p.entries[1].entryId)
        assertTrue(p.entries[0].canonicalTrackId != p.entries[1].canonicalTrackId)
        assertEquals(p.entries[0].entryId, p.items[0].mediaMetadata.queueEntryId)
        assertEquals(p.tracks[1].id, p.entries[1].track.id)
    }

    @Test fun failureIsAtomicAndDoesNotProducePartialQueue() {
        val malformed = cue.replace("INDEX 01 01:00:00", "INDEX 01 99:00:00")
        assertTrue(project(malformed) == null)
    }

    @Test fun rejectHttpEvenIfTrackClaimsLocal() {
        assertTrue(project(physical = owner("x", "https://example/audio.flac")) == null)
    }

    @Test fun rejectSyncedAndStreamingOwners() {
        assertTrue(project(physical = owner("x", source = TrackSource.SYNCED)) == null)
        assertTrue(project(physical = owner("x", source = TrackSource.STREAMING)) == null)
    }

    @Test fun rejectWrongStartIndex() {
        assertTrue(project(index = -1) == null)
        assertTrue(project(index = 2) == null)
    }

    @Test fun failClosedForUnobservedPhysicalFileDuration() {
        assertTrue(project(physical = owner("x", ms = 0)) == null)
    }

    @Test fun useContentUriWithoutFollowingCueFilePath() {
        val text = cue.replace("album.flac", "nested/album.flac")
        val p = Wave2CueSessionFactory.project(text, mapOf("nested/album.flac" to owner("x")), 0)
        assertEquals("content://media/external/audio/8", requireNotNull(p).items[0].localConfiguration?.uri.toString())
    }

    @Test fun absoluteOwnedPathIsCanonicalFileUri() {
        val p = project(physical = owner("x", "/storage/emulated/0/Music/album.flac"))
        assertEquals("file:///storage/emulated/0/Music/album.flac",
            requireNotNull(p).items[0].localConfiguration?.uri.toString())
    }
    private val twoFileCue = """FILE "first.flac" WAVE
TRACK 01 AUDIO
INDEX 01 00:00:00
TRACK 02 AUDIO
INDEX 01 01:00:00
FILE "second.flac" WAVE
TRACK 03 AUDIO
INDEX 01 00:00:00
TRACK 04 AUDIO
INDEX 01 02:00:00"""
    private fun twoFileProject(first: Track = owner("f1", "content://media/first", ms=180_000),
        second: Track = owner("f2", "content://media/second", ms=240_000),
        text: String = twoFileCue) = Wave2CueSessionFactory.project(
            text, mapOf("first.flac" to first, "second.flac" to second), 0)

    @Test fun multiFileProgramMaintainsOrderedBoundaryAndPhysicalUris() {
        val projection = requireNotNull(twoFileProject())
        assertEquals(4,projection.items.size)
        assertEquals(listOf(0L,60_000L,0L,120_000L),
            projection.items.map { it.clippingConfiguration.startPositionMs })
        assertEquals(listOf(60_000L,180_000L,120_000L,240_000L),
            projection.items.map { it.clippingConfiguration.endPositionMs })
        assertEquals(listOf("content://media/first","content://media/first",
            "content://media/second","content://media/second"),
            projection.items.map { it.localConfiguration?.uri.toString() })
    }

    @Test fun multiFileProjectionKeepsPerFileOwnershipReceipts() {
        val result = requireNotNull(twoFileProject())
        assertEquals(listOf("f1","f1","f2","f2"),
            result.items.map { it.mediaMetadata.cueReceipt?.physicalTrackId })
        assertEquals(4,result.entries.map { it.entryId }.distinct().size)
    }

    @Test fun multiFileProjectionRejectsMixedLibrarySources() {
        assertTrue(twoFileProject(second=owner("f2","content://media/second",sourceId="other",ms=240_000))==null)
    }

    @Test fun multiFileProjectionRejectsDuplicatePhysicalUris() {
        assertTrue(twoFileProject(second=owner("f2","content://media/first",ms=240_000))==null)
    }

    @Test fun multiFileProjectionRejectsReappearingPhysicalFile() {
        val extra = twoFileCue + "\nFILE \"first.flac\" WAVE\nTRACK 05 AUDIO\nINDEX 01 00:00:00"
        assertTrue(twoFileProject(text=extra)==null)
    }

}
