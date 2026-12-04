package org.michimusic.player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
class HostCueFactoryTest {
    private val cue = """FILE "album.flac" WAVE
TRACK 01 AUDIO
INDEX 01 00:00:00
TRACK 02 AUDIO
INDEX 01 01:00:00"""
    private fun owner(id: String) = Track(id=id,title="Album",artist="Artist",album="Album",filepath="content://media/album",source=TrackSource.LOCAL,duration=120000)
    private fun project() = Wave2CueSessionFactory.project(cue,mapOf("album.flac" to owner("physical-1")),0)
    @Test fun sourceFactorySelectsExactFlacAndRejectsInvalidTag() {
        val text = cue.replace("INDEX 01 01:00:00", "INDEX 01 00:00:01")
        val p = requireNotNull(Wave2CueSessionFactory.project(text, mapOf("album.flac" to owner("physical-1")), 0, true))
        val factory = Wave2CueExactMediaSourceFactory(android.content.Context())
        fun fails(action: () -> Unit) { assertTrue(runCatching(action).isFailure) }
        val oldOrdinary = Wave2ExclusiveLabAccess.ordinary
        val oldNative = BuildConfig.WAVE2_NATIVE_LOSSLESS
        val oldAvailable = org.michimusic.player.wave2.Wave2NativeLossless.available
        try {
            Wave2ExclusiveLabAccess.ordinary = false; BuildConfig.WAVE2_NATIVE_LOSSLESS = true
            org.michimusic.player.wave2.Wave2NativeLossless.available = true
            fails { factory.createMediaSource(p.items[0]) }
            Wave2ExclusiveLabAccess.ordinary = true
            for (i in p.items.indices) {
                val source = factory.createMediaSource(p.items[i]) as androidx.media3.exoplayer.source.WrappingMediaSource
                val clip = source.child as androidx.media3.exoplayer.source.ClippingMediaSource
                assertEquals(if (i==0) 0L else 13_333L,clip.startUs)
                assertEquals(if (i==0) 13_333L else Long.MIN_VALUE,clip.endUs)
                val progressive = clip.child as androidx.media3.exoplayer.source.ProgressiveMediaSource
                val extractor = progressive.extractors.createExtractors().single() as org.michimusic.player.wave2.Wave2NativeLosslessExtractor
                val tag = requireNotNull(Wave2CueSessionFactory.exactFlacTag(p.items[i]))
                assertEquals(tag.window,extractor.exactCue)
                val bounds = tag.window.resolve(44100,5292000)
                val confirm = requireNotNull(extractor.confirmExactCue)
                assertEquals(null,tag.expectedFrames("native:flac:24:source"))
                assertTrue(confirm("native:flac:24:source",bounds))
                assertEquals(bounds.end-bounds.first,tag.expectedFrames("native:flac:24:source"))
                assertTrue(confirm("native:flac:24:source",bounds))
                assertEquals(null,tag.expectedFrames("native:flac:32:other"))
                assertFalse(confirm("native:flac:32:other",bounds))
                assertEquals(null,tag.expectedFrames("native:flac:24:source"))
                assertFalse(confirm("native:flac:24:source",bounds))
                assertTrue(progressive.data.createDataSource() is androidx.media3.datasource.ContentDataSource)
                assertFalse(source.canUpdateMediaItem(p.items[1-i]))
                fails { source.updateMediaItem(p.items[1-i]) }
            }
            assertTrue(factory.createMediaSource(requireNotNull(project()).items[0]) !is androidx.media3.exoplayer.source.WrappingMediaSource)
        } finally {
            Wave2ExclusiveLabAccess.ordinary = oldOrdinary; BuildConfig.WAVE2_NATIVE_LOSSLESS = oldNative
            org.michimusic.player.wave2.Wave2NativeLossless.available = oldAvailable
        }
    }
    @Test fun exactAiffSourcePreservesFlacOnlyUsbAuthority() {
        val text = cue.replace("album.flac", "album.aiff").replace("INDEX 01 01:00:00", "INDEX 01 00:00:01")
        val p = requireNotNull(Wave2CueSessionFactory.project(text, mapOf("album.aiff" to owner("physical-1")), 0, true))
        val factory = Wave2CueExactMediaSourceFactory(android.content.Context())
        val oldOrdinary = Wave2ExclusiveLabAccess.ordinary
        val oldNative = BuildConfig.WAVE2_NATIVE_LOSSLESS
        val oldAvailable = org.michimusic.player.wave2.Wave2NativeLossless.available
        try {
            Wave2ExclusiveLabAccess.ordinary = true; BuildConfig.WAVE2_NATIVE_LOSSLESS = true
            org.michimusic.player.wave2.Wave2NativeLossless.available = true
            for (i in p.items.indices) {
                val item = p.items[i]
                val tag = Wave2CueSessionFactory.exactPcmTag(item) as Wave2CueSessionFactory.ExactAiffTag
                assertEquals(null, Wave2CueSessionFactory.exactFlacTag(item))
                assertTrue(Wave2CueExactMediaSourceFactory.isExact(item)) // candidate only; no USB grant
                val resolved = Wave2CueSessionFactory.verifiedServicePcmTag(item.mediaId,
                    item.localConfiguration.uri.toString(), "album.aiff", tag.startMs, tag.endMs, 120000, tag.queueEntryId)
                assertTrue(resolved is Wave2CueSessionFactory.ExactAiffTag)
                assertEquals(tag.window, resolved!!.window)
                val source = factory.createMediaSource(item) as androidx.media3.exoplayer.source.WrappingMediaSource
                val clip = source.child as androidx.media3.exoplayer.source.ClippingMediaSource
                assertEquals(if (i == 0) 0L else 13333L, clip.startUs)
                val progressive = clip.child as androidx.media3.exoplayer.source.ProgressiveMediaSource
                val extractor = progressive.extractors.createExtractors().single() as org.michimusic.player.wave2.MichiAiffCleanRoomExtractor
                assertEquals(tag.window, extractor.exactCue)
                val info = org.michimusic.player.wave2.Wave2AiffPcm.AudioInfo(2, 5292000, 24, 44100, false, "NONE")
                val bounds = tag.window.resolve(44100, 5292000)
                val confirm = requireNotNull(extractor.confirmGeometry)
                val geometry=org.michimusic.player.wave2.Wave2RawCueGeometry.Aiff(info,bounds,54,54+info.declaredPcmBytes,54+info.declaredPcmBytes)
                assertEquals(null, tag.expectedRawFrames(44100,2,24))
                assertTrue(confirm(geometry)); assertTrue(confirm(geometry))
                assertEquals(bounds.end-bounds.first, tag.expectedRawFrames(44100,2,24))
                assertEquals(null, tag.expectedRawFrames(48000,2,24))
                assertEquals(null, tag.expectedRawFrames(44100,1,24))
                assertEquals(null, tag.expectedRawFrames(44100,2,32))
                assertFalse(confirm(geometry.copy(info=info.copy(bitsPerSample = 32))))
                assertFalse(confirm(geometry))
                assertEquals(null, tag.expectedRawFrames(44100,2,24))
                assertFalse(source.canUpdateMediaItem(p.items[1-i]))
            }
            Wave2ExclusiveLabAccess.ordinary = false
            assertTrue(runCatching { factory.createMediaSource(p.items[0]) }.isFailure)
        } finally {
            Wave2ExclusiveLabAccess.ordinary = oldOrdinary; BuildConfig.WAVE2_NATIVE_LOSSLESS = oldNative
            org.michimusic.player.wave2.Wave2NativeLossless.available = oldAvailable
        }
    }

    @Test fun exactAlacSourceRequiresInspectionAndPreservesOrdinaryM4a() {
        fun project(name: String) = requireNotNull(Wave2CueSessionFactory.project(
            cue.replace("album.flac",name).replace("INDEX 01 01:00:00","INDEX 01 00:00:01"),
            mapOf(name to owner("alac-owner")),0,true))
        val factory = Wave2CueExactMediaSourceFactory(android.content.Context())
        val oldOrdinary=Wave2ExclusiveLabAccess.ordinary
        val oldNative=BuildConfig.WAVE2_NATIVE_LOSSLESS
        val oldAvailable=org.michimusic.player.wave2.Wave2NativeLossless.available
        try {
            Wave2ExclusiveLabAccess.ordinary=true; BuildConfig.WAVE2_NATIVE_LOSSLESS=true
            org.michimusic.player.wave2.Wave2NativeLossless.available=true
            val projected=project("album.alac")
            val item=projected.items[0]
            val tag=Wave2CueSessionFactory.exactPcmTag(item) as Wave2CueSessionFactory.ExactAlacTag
            val source=factory.createMediaSource(item) as androidx.media3.exoplayer.source.WrappingMediaSource
            val clip=source.child as androidx.media3.exoplayer.source.ClippingMediaSource
            val extractor=(clip.child as androidx.media3.exoplayer.source.ProgressiveMediaSource)
                .extractors.createExtractors().single() as org.michimusic.player.wave2.Wave2NativeLosslessExtractor
            assertTrue(extractor.delegate is androidx.media3.extractor.mp4.Mp4Extractor)
            assertEquals(tag.window,extractor.exactCue)
            assertTrue(Wave2CueExactMediaSourceFactory.isExact(item)) // native candidate only, not a grant
            val bounds=tag.window.resolve(48000,5760000)
            val proof=requireNotNull(extractor.confirmExactCue)
            val metadata=requireNotNull(extractor.confirmAlacMetadata)
            assertFalse(proof("native:alac:16:source",bounds))
            assertEquals(null,tag.expectedFrames("native:alac:16:source"))
            assertTrue(metadata("a".repeat(64))); assertTrue(metadata("a".repeat(64)))
            assertEquals(null,tag.expectedFrames("native:alac:16:source"))
            assertTrue(proof("native:alac:16:source",bounds))
            assertEquals(bounds.end-bounds.first,tag.expectedFrames("native:alac:16:source"))
            assertEquals(null,tag.expectedFrames("native:flac:16:source"))
            assertFalse(metadata("b".repeat(64))); assertFalse(proof("native:alac:16:source",bounds))
            assertEquals(null,tag.expectedFrames("native:alac:16:source"))
            assertTrue(Wave2CueSessionFactory.verifiedServicePcmTag(item.mediaId,item.localConfiguration.uri.toString(),
                "album.alac",tag.startMs,tag.endMs,120000,tag.queueEntryId) is Wave2CueSessionFactory.ExactAlacTag)
            assertFalse(source.canUpdateMediaItem(projected.items[1]))
            for (ordinary in project("album.m4a").items) {
                assertEquals(null,Wave2CueSessionFactory.exactPcmTag(ordinary))
                assertTrue(factory.createMediaSource(ordinary) !is androidx.media3.exoplayer.source.WrappingMediaSource)
            }
        } finally {
            Wave2ExclusiveLabAccess.ordinary=oldOrdinary; BuildConfig.WAVE2_NATIVE_LOSSLESS=oldNative
            org.michimusic.player.wave2.Wave2NativeLossless.available=oldAvailable
        }
    }

    @Test fun exactWavSourcePreservesOrdinaryAndUsbBoundary() {
        val name = "album.wav"
        val text = cue.replace("album.flac",name).replace("INDEX 01 01:00:00","INDEX 01 00:00:01")
        val p = requireNotNull(Wave2CueSessionFactory.project(text,mapOf(name to owner("wav-owner")),0,true))
        val oldOrdinary=Wave2ExclusiveLabAccess.ordinary
        val oldNative=BuildConfig.WAVE2_NATIVE_LOSSLESS
        val oldAvailable=org.michimusic.player.wave2.Wave2NativeLossless.available
        try {
            Wave2ExclusiveLabAccess.ordinary=true; BuildConfig.WAVE2_NATIVE_LOSSLESS=true
            org.michimusic.player.wave2.Wave2NativeLossless.available=true
            val factory=Wave2CueExactMediaSourceFactory(android.content.Context())
            for (item in p.items) {
                val tag=Wave2CueSessionFactory.exactPcmTag(item) as Wave2CueSessionFactory.ExactWavTag
                assertTrue(Wave2CueExactMediaSourceFactory.isExact(item))
                val source=factory.createMediaSource(item) as androidx.media3.exoplayer.source.WrappingMediaSource
                val clip=source.child as androidx.media3.exoplayer.source.ClippingMediaSource
                val e=(clip.child as androidx.media3.exoplayer.source.ProgressiveMediaSource)
                    .extractors.createExtractors().single() as org.michimusic.player.wave2.MichiWavExactExtractor
                assertEquals(tag.window,e.exactCue)
                val info=org.michimusic.player.wave2.Wave2WavPcm.AudioInfo(2,44100,24,44,5292000L*6,44+5292000L*6,0)
                val bounds=tag.window.resolve(44100,5292000)
                assertEquals(null,tag.expectedRawFrames(44100,2,24))
                assertTrue(e.confirmExactCue(info,bounds)); assertTrue(e.confirmExactCue(info,bounds))
                assertEquals(bounds.end-bounds.first,tag.expectedRawFrames(44100,2,24))
                assertEquals(null,tag.expectedRawFrames(48000,2,24))
                assertEquals(null,tag.expectedRawFrames(44100,1,24))
                assertEquals(null,tag.expectedRawFrames(44100,2,32))
                assertFalse(e.confirmExactCue(info.copy(dataStart=46,riffEnd=info.riffEnd+2),bounds))
                assertFalse(e.confirmExactCue(info,bounds))
                assertEquals(null,tag.expectedRawFrames(44100,2,24))
                assertTrue(Wave2CueSessionFactory.verifiedServicePcmTag(item.mediaId,item.localConfiguration.uri.toString(),
                    name,tag.startMs,tag.endMs,120000,tag.queueEntryId) is Wave2CueSessionFactory.ExactWavTag)
            }
            val ordinary=requireNotNull(Wave2CueSessionFactory.project(text,mapOf(name to owner("wav-owner")),0,false))
            assertTrue(factory.createMediaSource(ordinary.items[0]) !is androidx.media3.exoplayer.source.WrappingMediaSource)
        } finally {
            Wave2ExclusiveLabAccess.ordinary=oldOrdinary; BuildConfig.WAVE2_NATIVE_LOSSLESS=oldNative
            org.michimusic.player.wave2.Wave2NativeLossless.available=oldAvailable
        }
    }
    @Test fun rawOccurrenceMarkerRequiresProofAndCannotBeReused() {
        val verifier = org.michimusic.player.wave2.Wave2RendererStreamEpoch::rawExactSignature
        for (kind in listOf("wav","aiff")) for (bits in listOf(16,24,32)) for (rate in listOf(44100,48000,96000)) for (channels in 1..2) {
            val name = "album.$kind"
            val program = requireNotNull(Wave2CueSessionFactory.project(cue.replace("album.flac",name),
                mapOf(name to owner("raw-owner")),0,true))
            val tags = program.items.map { Wave2CueSessionFactory.exactPcmTag(it) as Wave2CueSessionFactory.ExactRawTag }
            val total = 120L * rate
            fun confirm(tag: Wave2CueSessionFactory.ExactRawTag, invalid: Boolean = false): Boolean {
                val bounds = tag.window.resolve(rate,total)
                return when (tag) {
                    is Wave2CueSessionFactory.ExactWavTag -> {
                        val size=total*channels*(bits/8)
                        tag.confirmWavWindow(org.michimusic.player.wave2.Wave2WavPcm.AudioInfo(channels,rate,bits,
                            if(invalid)46 else 44,size,(if(invalid)46 else 44)+size,0),bounds)
                    }
                    is Wave2CueSessionFactory.ExactAiffTag -> {
                        val info=org.michimusic.player.wave2.Wave2AiffPcm.AudioInfo(channels,total,if(invalid)8 else bits,rate,false,"NONE")
                        tag.confirmGeometry(org.michimusic.player.wave2.Wave2RawCueGeometry.Aiff(info,bounds,54,54+info.declaredPcmBytes,54+info.declaredPcmBytes))
                    }
                }
            }
            val a=tags[0]; val b=tags[1]
            assertEquals(null,a.marker(rate,channels,bits))
            assertTrue(confirm(a)); assertTrue(confirm(b))
            val marker=requireNotNull(a.marker(rate,channels,bits))
            val enc=when(bits){16->2;24->21;else->22}
            val sig=requireNotNull(verifier("audio/raw",marker,enc,rate,channels,0,0,true,true))
            assertTrue(sig.startsWith("rawcue:$kind:$bits:"))
            assertEquals(60L*rate,a.expectedFrames(sig,rate,channels,bits))
            assertEquals(null,b.expectedFrames(sig,rate,channels,bits))
            assertFalse(marker==b.marker(rate,channels,bits))
            assertEquals(null,verifier("audio/raw",marker,4,rate,channels,0,0,true,true))
            assertEquals(null,verifier("audio/raw",marker,enc,rate+1,channels,0,0,true,true))
            assertEquals(null,verifier("audio/raw",marker,enc,rate,channels,1,0,true,true))
            assertEquals(null,verifier("audio/raw",marker,enc,rate,channels,0,0,false,true))
            assertEquals(null,verifier("audio/raw",marker,enc,rate,channels,0,0,true,false))
            val altered=marker.dropLast(1)+(if(marker.last()=='0') '1' else '0')
            assertEquals(null,verifier("audio/raw",altered,enc,rate,channels,0,0,true,true))
            assertFalse(confirm(a,true)); assertEquals(null,a.expectedFrames(sig,rate,channels,bits))
            assertEquals(null,a.marker(rate,channels,bits)); assertFalse(confirm(a))
        }
    }
    @Test fun stoppedRawProposalCannotGrantPcmAndMustMatchLiveGeometry() {
        for (kind in listOf("wav","aiff")) for (bits in listOf(16,24,32)) for (rate in listOf(44100,48000,96000)) for (channels in 1..2) {
            val name="album.$kind"
            val projected=requireNotNull(Wave2CueSessionFactory.project(cue.replace("album.flac",name),mapOf(name to owner("raw-owner")),0,true))
            val a=Wave2CueSessionFactory.exactPcmTag(projected.items[0]) as Wave2CueSessionFactory.ExactRawTag
            val b=Wave2CueSessionFactory.exactPcmTag(projected.items[1]) as Wave2CueSessionFactory.ExactRawTag
            val total=120L*rate
            fun geometry(tag:Wave2CueSessionFactory.ExactRawTag, delta:Long=0):org.michimusic.player.wave2.Wave2RawCueGeometry {
                val bounds=tag.window.resolve(rate,total)
                val size=total*channels*(bits/8)
                return if(kind=="wav") org.michimusic.player.wave2.Wave2RawCueGeometry.Wav(
                    org.michimusic.player.wave2.Wave2WavPcm.AudioInfo(channels,rate,bits,44+delta,size,44+delta+size,0),bounds)
                else org.michimusic.player.wave2.Wave2RawCueGeometry.Aiff(
                    org.michimusic.player.wave2.Wave2AiffPcm.AudioInfo(channels,total,bits,rate,false,"NONE"),bounds,54+delta,54+delta+size,54+delta+size)
            }
            val ga=geometry(a);val gb=geometry(b)
            val sa=requireNotNull(a.stageReentry(ga));val sb=requireNotNull(b.stageReentry(gb))
            assertFalse(sa==sb)
            assertEquals(60L*rate,a.proposedFrames(sa,rate,channels,bits))
            assertEquals(null,b.proposedFrames(sa,rate,channels,bits))
            assertEquals(null,a.expectedFrames(sa,rate,channels,bits));assertEquals(null,a.marker(rate,channels,bits))
            val oldBinding=a.bindExtractor()
            assertTrue(oldBinding.confirm(ga))
            assertEquals(60L*rate,a.expectedFrames(sa,rate,channels,bits))
            val freshSig=requireNotNull(a.stageReentry(ga))
            assertFalse(sa==freshSig)
            assertEquals(null,a.expectedFrames(sa,rate,channels,bits));assertEquals(null,a.marker(rate,channels,bits))
            assertEquals(null,a.proposedFrames(sa,rate,channels,bits))
            assertFalse(oldBinding.confirm(ga));assertEquals(null,oldBinding.marker(rate,channels,bits));oldBinding.fail()
            assertEquals(60L*rate,a.proposedFrames(freshSig,rate,channels,bits))
            val freshBinding=a.bindExtractor()
            assertFalse(freshBinding.confirm(geometry(a,2)));assertEquals(null,a.proposedFrames(freshSig,rate,channels,bits))
            assertFalse(freshBinding.confirm(ga));assertEquals(null,a.stageReentry(ga))
            assertTrue(b.confirmGeometry(gb));b.invalidateRawProof();assertEquals(null,b.expectedFrames(sb,rate,channels,bits))
        }
    }
    @Test fun m4aUpgradeRequiresTrustedServiceDigestAndReconfirmation() {
        val name = "album.M4A"
        val p = requireNotNull(Wave2CueSessionFactory.project(cue.replace("album.flac",name),
            mapOf(name to owner("m4a-owner")),0,true))
        val digest = "a".repeat(64)
        for (item in p.items) {
            assertEquals(null,Wave2CueSessionFactory.exactPcmTag(item))
            val entry = item.mediaMetadata.extras!!.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)!!
            fun resolve(proof: String?) = Wave2CueSessionFactory.verifiedServicePcmTag(item.mediaId,
                item.localConfiguration.uri.toString(),name,item.clippingConfiguration.startPositionMs,
                item.clippingConfiguration.endPositionMs,120000,entry,proof)
            assertEquals(null,resolve(null)); assertEquals(null,resolve("invalid"))
            val tag = resolve(digest) as Wave2CueSessionFactory.ExactAlacTag
            val bounds = tag.window.resolve(48000,5760000)
            assertEquals(null,tag.expectedFrames("native:alac:16:source"))
            assertFalse(tag.confirmNativeWindow("native:alac:16:source",bounds))
            assertTrue(tag.acceptsInspectedMetadata(digest))
            assertFalse(tag.acceptsInspectedMetadata("b".repeat(64)))
            val changedBeforeRead = resolve(digest) as Wave2CueSessionFactory.ExactAlacTag
            assertFalse(changedBeforeRead.confirmMetadata("b".repeat(64)))
            assertFalse(changedBeforeRead.confirmMetadata(digest))
            assertTrue(tag.confirmMetadata(digest))
            assertTrue(tag.confirmNativeWindow("native:alac:16:source",bounds))
            assertEquals(bounds.end-bounds.first,tag.expectedFrames("native:alac:16:source"))
            assertFalse(tag.confirmMetadata("b".repeat(64)))
            assertEquals(null,tag.expectedFrames("native:alac:16:source"))
            assertFalse(tag.confirmMetadata(digest))
            val rebuilt = resolve(digest) as Wave2CueSessionFactory.ExactAlacTag
            assertEquals(null,rebuilt.expectedFrames("native:alac:16:source"))
        }
    }

}
