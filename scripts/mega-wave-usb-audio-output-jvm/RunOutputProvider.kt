package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder

private object Assert { var n=0;fun check(ok:Boolean,label:String) { if(!ok)error("R15_PROVIDER:$label"); n++ } }
private val src=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,0)
private val config=AudioOutputProvider.FormatConfig(Format(MimeTypes.AUDIO_RAW,48000,2,C.ENCODING_PCM_16BIT))
private val wrong=AudioOutputProvider.FormatConfig(Format(MimeTypes.AUDIO_RAW,44100,2,C.ENCODING_PCM_16BIT))
private class FakeNative:Wave2UsbPcmPacketPort {
    var closeCount=0;var owned=true;var clean=true;var onPrepared:(()->Unit)?=null;var throwOnPrepared=false
    var completed=0L
    var onSubmit:(()->Unit)?=null
    var receipt: Wave2UsbHostClockReceipt? = null
    override fun clockReceipt() = receipt
    override fun completedPcmBytes():Long?=completed
    override fun prepared(deviceKey:String,queueEpoch:Long):Boolean {
        onPrepared?.invoke()
        if (throwOnPrepared) throw IllegalStateException("USB permission was lost")
        return owned&&deviceKey=="dac"&&queueEpoch==19L
    }
    override fun submitExact(bytes:ByteArray,length:Int,deviceKey:String,queueEpoch:Long,format:Wave2UsbPcmInputContract):Wave2UsbExclusiveEngine.PacketAcceptance {
        onSubmit?.invoke();return Wave2UsbExclusiveEngine.PacketAcceptance(true,length,1)
    }
    override fun cleanupConfirmed()=clean&&closeCount==1
    override fun close(){closeCount++;owned=false}
}
private class FakeAndroid(private val stubOutput:AudioOutput):AudioOutputProvider {
    var getOutput=0;var releases=0;var add=0;var remove=0
    override fun getFormatSupport(formatConfig:AudioOutputProvider.FormatConfig) =
        AudioOutputProvider.FormatSupport.Builder().setFormatSupportLevel(2).build()
    override fun getOutputConfig(formatConfig:AudioOutputProvider.FormatConfig)=
        AudioOutputProvider.OutputConfig.Builder().setEncoding(2).setSampleRate(48000)
            .setChannelMask(12).setBufferSize(4096).build()
    override fun getAudioOutput(config:AudioOutputProvider.OutputConfig):AudioOutput {getOutput++;return stubOutput}
    override fun addListener(listener:AudioOutputProvider.Listener){add++}
    override fun removeListener(listener:AudioOutputProvider.Listener){remove++}
    override fun release(){releases++}
}
private class FakeOutput : AudioOutput {
    var releases=0
    override fun play(){};override fun pause(){}
    override fun write(buffer:ByteBuffer,encodedAccessUnitCount:Int,presentationTimeUs:Long)=true
    override fun flush(){};override fun stop(){};override fun release(){releases++}
    override fun setVolume(volume:Float){}
    override fun isOffloadedPlayback()=false
    override fun getAudioSessionId()=0
    override fun getSampleRate()=48000
    override fun getBufferSizeInFrames()=1024L
    override fun getPositionUs()=0L
    override fun getPlaybackParameters()=androidx.media3.common.PlaybackParameters.DEFAULT
    override fun isStalled()=false
    override fun addListener(listener:AudioOutput.Listener){}
    override fun removeListener(listener:AudioOutput.Listener){}
    override fun setPlaybackParameters(playbackParams:androidx.media3.common.PlaybackParameters){}
    override fun setOffloadDelayPadding(delayInFrames:Int,paddingInFrames:Int){}
    override fun setOffloadEndOfStream(){}
    override fun attachAuxEffect(effectId:Int){}
    override fun setAuxEffectSendLevel(level:Float){}
    override fun setPreferredDevice(preferredDevice:android.media.AudioDeviceInfo?){}
}
private fun lease(port:FakeNative, clock:()->Long?)=Wave2UsbMedia3OutputProvider.ExclusiveLease(
    "dac",19L,true,true,48000,2,C.ENCODING_PCM_16BIT,4096,clock,{port},src)
fun main() {
    run {
        val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val d=FakeNative()
        var live=true
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(d){live=false;0}.copy(independentClockAuthority={live})),"authority revoked inside initial signed sample")
        Assert.check(a.getOutput==0,"no Android output on arm rejection")
    }
    run {
        val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val d=FakeNative()
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(d){0}.copy(operationalClockAuthority={true},independentClockAuthority={true})),"cannot combine independent and operational clock authorities")
    }
    run {
        val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val d=FakeNative();var live=true
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(independentClockAuthority={live})),"arm with independent live guard")
        val out=p.getAudioOutput(p.getOutputConfig(config));out.play();live=false
        val b=ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        Assert.check(runCatching{out.write(b,1,0)}.isFailure&&b.position()==0,"live guard denies write after clock loss")
        Assert.check(d.closeCount==1&&a.getOutput==0,"clock loss releases only USB")
        p.release()
    }
    for(case in 0..4){
        val d=FakeNative();val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val t=1_000_000_000L
        var measured:Long?=0L;var live=true
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        val publications=mutableListOf<Long>()
        val candidate=lease(d){error("legacy clock not permitted for signed frames")}.copy(
            onCorroboratedPlayout={publications.add(it)}, verifiedPlayoutFrames={measured},independentClockAuthority=if(case==1)null else { { live } },
            operationalClockAuthority=if(case==2) { { true } } else null)
        if(case==3)measured=1
        if(case in 1..3){Assert.check(!p.armFromExplicitPreparedUserLease(candidate),"signed arm rejects $case");continue}
        Assert.check(p.armFromExplicitPreparedUserLease(candidate),"signed frame arm")
        val c=p.getOutputConfig(config)
        if(case==4){d.receipt=null;Assert.check(runCatching{p.getAudioOutput(c)}.isFailure&&d.closeCount==1,"signed path requires initial host receipt")}
        else {
            val o=p.getAudioOutput(c);o.play();val b=ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            Assert.check(o.write(b,1,0),"signed provider sends PCM")
            measured=1;d.receipt=Wave2UsbHostClockReceipt(4,4,t+1,0,t+1)
            Assert.check(o.getPositionUs()==20L&&publications.last()==1L,"signed provider exact integer propagated")
            live=false;Assert.check(o.getPositionUs()==C.TIME_UNSET&&d.closeCount==1,"signed provider revokes")
        }
        Assert.check(a.getOutput==0,"signed route no fallback")
        p.release()
    }
    // Exact source budget can be supplied only for native FLAC/ALAC with causal UID
    // and host operational clock. It is not a generic metadata-length grant.
    for(case in 0..8){
        val a=FakeAndroid(FakeOutput());val d=FakeNative();val p=Wave2UsbMedia3OutputProvider(a)
        val sig="native:${if(case in setOf(3,6,7,8)) "alac" else "flac"}:32:"+"a".repeat(64);val uid=Any();val epoch=Any();val t=100L
        val source=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE,0,encoderPadding=if(case==4)1 else 0)
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        var proof: Long? = if(case==6)null else 1L
        val l=lease(d){0}.copy(source=source,encoding=22,expectedRendererPeriodUid=if(case==2)null else uid,
            expectedSourceSignature=when(case){1->null;8->sig.replace("alac","aac");else->sig},
            operationalClockAuthority=if(case==5)null else ({true}),exactSourceFrames={proof})
        val ok=p.armFromExplicitPreparedUserLease(l)
        Assert.check(ok==(case in setOf(0,3,6,7)),"exact source authority $case")
        if(ok){
            p.onRendererOutputSourceSignature(epoch,sig)
            Assert.check(p.validateCommittedDecoderPcm(22,48000,2,0,0,null),"exact source config")
            Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0,sig),"exact source epoch")
            val cfg=AudioOutputProvider.FormatConfig(Format(MimeTypes.AUDIO_RAW,48000,2,22))
            val out=p.getAudioOutput(p.getOutputConfig(cfg));out.play()
            val b=ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
            if(case==6) {
                Assert.check(runCatching{out.write(b,1,0)}.isFailure&&b.position()==0,"missing ALAC proof rejects before write")
            } else {
                Assert.check(out.write(b,1,0)&&b.position()==8,"provider exact frame admitted")
                val extra=ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
                if(case==7) proof=null
                Assert.check(runCatching{out.write(extra,1,0)}.isFailure&&extra.position()==0,"provider exact boundary enforced")
            }
        }
        Assert.check(a.getOutput==0,"no fallback exact source $case");p.release()
    }
    // Distinct raw-CUE provenance: the same integer width alone cannot authorize a window.
    for (kind in listOf("wav","aiff")) for (encoding in listOf(2,21,22)) for (case in 0..8) {
        val source=requireNotNull(Wave2UsbReentryProfile.integerSource(48000,2,encoding))
        val sig="rawcue:$kind:${source.encoding.validBits}:"+"a".repeat(64)
        val wrong="rawcue:$kind:${source.encoding.validBits}:"+"b".repeat(64)
        val a=FakeAndroid(FakeOutput());val d=FakeNative();val p=Wave2UsbMedia3OutputProvider(a)
        val uid=Any();val epoch=Any();val t=100L
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        var proof:Long?=if(case==4)null else 2L
        val l=lease(d){0}.copy(source=if(case==7)source.copy(encoderDelay=1) else source, encoding=encoding,
            bufferBytes=if(encoding==21)4092 else 4096,expectedRendererPeriodUid=if(case==6)null else uid,
            expectedSourceSignature=if(case==8) sig.replace("rawcue:","native:") else sig,
            operationalClockAuthority=if(case==5)null else ({true}),exactSourceFrames={proof},
            rawOccurrenceProofCurrent={true})
        val ok=p.armFromExplicitPreparedUserLease(l)
        Assert.check(ok==(case in 0..4),"raw exact lease $kind/$encoding/$case")
        if(ok) {
            if(case!=1) p.onRendererOutputSourceSignature(epoch,if(case==2)wrong else sig)
            if(case in setOf(0,1,3,4)) {
                Assert.check(p.validateCommittedDecoderPcm(encoding,48000,2,0,0,null),"raw config")
                val valid=p.validateRendererBuffer(epoch,if(case==3)Any() else uid,true,48000,2,0,0,sig)
                Assert.check(valid==(case in setOf(0,4)),"raw causal proof $case")
                if(valid) {
                    val cfg=AudioOutputProvider.FormatConfig(Format(MimeTypes.AUDIO_RAW,48000,2,encoding))
                    val out=p.getAudioOutput(p.getOutputConfig(cfg));out.play()
                    val width=source.encoding.storageBytes*2
                    val b=ByteBuffer.allocateDirect(width).order(ByteOrder.nativeOrder())
                    if(case==4) Assert.check(runCatching{out.write(b,1,0)}.isFailure&&b.position()==0,"missing raw proof before PCM")
                    else {
                        Assert.check(out.write(b,1,0)&&b.position()==width,"raw first frame")
                        proof=null
                        val extra=ByteBuffer.allocateDirect(width).order(ByteOrder.nativeOrder())
                        Assert.check(runCatching{out.write(extra,1,0)}.isFailure&&extra.position()==0,"revoked raw proof")
                    }
                }
            } else Assert.check(!p.validateRendererBuffer(epoch,uid,true,48000,2,0,0,sig),"wrong raw source terminates")
        }
        Assert.check(a.getOutput==0,"raw no fallback");p.release()
    }
    // A resumed partial raw window has no full-window budget, but still requires live occurrence proof.
    for(case in 0..4) {
        val a=FakeAndroid(FakeOutput());val d=FakeNative();val p=Wave2UsbMedia3OutputProvider(a)
        val epoch=Any();val uid=Any();val sig="rawcue:wav:16:"+"a".repeat(64);val t=100L
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        var live=true
        val l=lease(d){0}.copy(expectedRendererPeriodUid=uid,expectedSourceSignature=sig,
            operationalClockAuthority={true},rawOccurrenceProofCurrent=if(case==4)null else ({live}))
        val ok=p.armFromExplicitPreparedUserLease(l)
        Assert.check(ok==(case!=4),"partial raw requires proof callback")
        if(ok) {
            p.onRendererOutputSourceSignature(epoch,sig)
            Assert.check(p.validateCommittedDecoderPcm(2,48000,2,0,0,null),"partial raw config")
            if(case==1)live=false
            Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0,sig)==(case!=1),"partial raw buffer proof")
            if(case!=1) {
                val out=p.getAudioOutput(p.getOutputConfig(config));out.play()
                if(case==2)live=false
                val b=ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
                Assert.check(runCatching{out.write(b,1,0)}.isSuccess==(case!=2),"partial raw proof at write")
                if(case==2)Assert.check(b.position()==0,"partial raw no speculative credit")
                if(case==3){live=false;Assert.check(out.getPositionUs()==C.TIME_UNSET,"partial raw clock revokes")}
            }
        }
        Assert.check(a.getOutput==0,"partial raw no fallback");p.release()
    }
    for(kind in listOf("wav","aiff")) for(bits in listOf(16,24,32)) for(encoding in listOf(2,21,22,4)) {
        val sig="rawcue:$kind:$bits:"+"a".repeat(64)
        val s=Wave2UsbCompressedSelection.observedRawExact(sig,sig,48000,2,48000,2,encoding,10,100,101)
        val expected=(bits==16&&encoding==2)||(bits==24&&encoding==21)||(bits==32&&encoding==22)
        Assert.check((s!=null)==expected,"raw observed geometry")
        val profile=Wave2UsbReentryProfile.exactRaw(sig,bits,48000,2)
        Assert.check(profile!=null && profile.compressedSelection?.metadataOnly==true &&
            profile.compressedSelection?.fresh(101)==false && profile.compressedSelection?.rawExact==true &&
            profile.source.encoding.validBits==bits,"raw stopped metadata proposal never claims observation")
        Assert.check(Wave2UsbReentryProfile.exactRaw(sig,bits+1,48000,2)==null,"raw stopped wrong depth")
        Assert.check(Wave2UsbReentryProfile.exactRaw(sig,bits,48000,3)==null,"raw stopped wrong channel geometry")
        Assert.check(Wave2UsbReentryProfile.exactRaw("native:flac:16:"+"a".repeat(64),bits,48000,2)==null,"raw stopped wrong domain")
        if(s!=null) Assert.check(s.rawExact&&!s.nativeProjection&&s.fresh(101),"raw evidence distinct from native qualification")
        Assert.check(Wave2UsbCompressedSelection.observedRawExact(sig,sig+"x",48000,2,48000,2,encoding,10,100,101)==null,"raw foreign marker")
        Assert.check(Wave2UsbCompressedSelection.observedRawExact(sig,sig,48000,2,48000,2,encoding,10,100,601)==null,"raw stale observation")
    }
    // Non-zero codec trim must be declared, committed and bound before input.
    for(delay in listOf(0,1,65536)) for(padding in listOf(0,3,65536)) {
        if(delay==0&&padding==0) continue
        for(case in 0..6) {
            val a=FakeAndroid(FakeOutput());val d=FakeNative();val p=Wave2UsbMedia3OutputProvider(a)
            val uid=Any();val epoch=Any();val source=src.copy(encoderDelay=delay,encoderPadding=padding)
            val l=lease(d){0}.copy(source=source,expectedRendererPeriodUid=if(case==5)null else uid,
                operationalClockAuthority=if(case==6)null else ({true}))
            val armed=p.armFromExplicitPreparedUserLease(l)
            Assert.check(armed==(case<5),"trim authority $case")
            if(armed) {
                if(case!=1) Assert.check(p.validateCommittedDecoderPcm(2,48000,2,delay+if(case==2)1 else 0,padding,null)==(case!=2),"trim config exact")
                val ok=p.validateRendererBuffer(epoch,uid,true,48000,2,delay,padding+if(case==3)1 else 0)
                Assert.check(ok==(case==0||case==4),"trim epoch admission $case")
                if(case==4) Assert.check(!p.validateRendererBuffer(Any(),uid,true,48000,2,delay,padding),"trim epoch cannot be recycled")
            }
            Assert.check(a.getOutput==0,"no Android fallback for trimmed source")
            p.release()
        }
    }
    for(invalid in listOf(-1,65537,Int.MAX_VALUE)) {
        val p=Wave2UsbMedia3OutputProvider(FakeAndroid(FakeOutput()));val d=FakeNative()
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(d){0}.copy(source=src.copy(encoderPadding=invalid),expectedRendererPeriodUid=Any(),operationalClockAuthority={true})),"reject excessive trim")
        p.release()
    }
    // Actual pre-sink guard: geometry alone does not identify a source occurrence.
    for (case in 0..8) {
        val a=FakeAndroid(FakeOutput()); val d=FakeNative()
        var terminal=0
        val p=Wave2UsbMedia3OutputProvider(a)
        val uid=Any(); val epoch=Any()
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(
            expectedRendererPeriodUid=uid, onTerminal={terminal++})),"arm renderer guard $case")
        p.onProcessedRendererEpoch(null) // initial reset is permitted before binding
        Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0),"bind first processed source $case")
        Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0),"same epoch retry $case")
        if (case==0) p.onProcessedRendererEpoch(null)
        else if(case==1) p.onProcessedRendererEpoch(Any())
        else Assert.check(!p.validateRendererBuffer(if(case==2) Any() else epoch,
            if(case==3) Any() else uid,case!=4,if(case==5) 44100 else 48000,
            if(case==6) 1 else 2,if(case==7) 1 else 0,if(case==8) 1 else 0),"reject source $case")
        Assert.check(!p.validateRendererBuffer(epoch,uid,true,48000,2,0,0),"no old epoch resurrection $case")
        Assert.check(terminal==1 && p.requiresNativeIntegerPipeline() && a.getOutput==0,"terminal without fallback $case")
        p.release()
    }
    for(case in 0..2) {
        val p=Wave2UsbMedia3OutputProvider(FakeAndroid(FakeOutput()))
        val uid=Any()
        Assert.check(p.armFromExplicitPreparedUserLease(lease(FakeNative()){0}.copy(
            expectedRendererPeriodUid=if(case==0) null else uid)),"arm first buffer $case")
        Assert.check(!p.validateRendererBuffer(if(case==1) null else Any(),if(case==2) Any() else uid,
            true,48000,2,0,0),"reject unbound or wrong first buffer $case")
        p.release()
    }

    // Lossless configuration identity is independently checked at the first actual buffer.
    val sig = "a".repeat(64)
    for (expected in listOf(null, sig)) for (observed in listOf(null, sig, "b".repeat(64))) {
        val a=FakeAndroid(FakeOutput()); val d=FakeNative(); val p=Wave2UsbMedia3OutputProvider(a)
        val uid=Any(); var submitted=0; d.onSubmit={submitted++}
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(expectedRendererPeriodUid=uid,
            expectedSourceSignature=expected)),"arm signature $expected")
        val out=p.getAudioOutput(p.getOutputConfig(config)); out.play()
        val ok=expected==observed
        val epoch=Any()
        p.onRendererOutputSourceSignature(epoch,observed)
        Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0,observed)==ok,"match signature")
        val b=ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        Assert.check(runCatching{out.write(b,1,0)}.getOrDefault(false)==ok,"signature write gate")
        Assert.check(submitted==if(ok) 1 else 0,"no bytes on invalid source signature")
        Assert.check(b.position()==if(ok) 4 else 0,"no consumption on invalid source signature")
        p.release()
    }
    for (input in listOf(null,sig,"b".repeat(64))) {
        val a=FakeAndroid(FakeOutput()); val p=Wave2UsbMedia3OutputProvider(a); val uid=Any()
        Assert.check(p.armFromExplicitPreparedUserLease(lease(FakeNative()){0}.copy(expectedRendererPeriodUid=uid,
            expectedSourceSignature=sig)),"arm input format guard")
        val epoch=Any()
        if(input!=null) p.onRendererOutputSourceSignature(epoch,input)
        Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0,sig)==(input==sig),"changed or absent actual output format")
        p.release()
    }
    // Actual proof may not move between processed occurrences, even for the same signature.
    for (case in 0..5) {
        val a=FakeAndroid(FakeOutput()); val d=FakeNative(); val p=Wave2UsbMedia3OutputProvider(a)
        val uid=Any(); val epoch=Any(); val other=Any(); var terminal=0
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(expectedRendererPeriodUid=uid,
            expectedSourceSignature=sig,onTerminal={terminal++})),"arm causal output proof $case")
        p.onRendererOutputSourceSignature(if(case==0)null else if(case==1)other else epoch,sig)
        if(case==2)p.onProcessedRendererEpoch(other)
        if(case==3)p.onProcessedRendererEpoch(epoch)
        val valid=case>=3
        Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0,sig)==valid,"exact proof binding $case")
        if(valid) {
            if(case==4)p.onRendererOutputSourceSignature(other,sig)
            if(case==5)p.onRendererOutputSourceSignature(epoch,"b".repeat(64))
            Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0,sig)==(case==3),"output changes terminate $case")
        }
        Assert.check(terminal==if(case==3)0 else 1,"terminal once $case")
        Assert.check(a.getOutput==0,"no fallback after stale proof $case"); p.release()
    }
    for (bits in listOf(16,20,24,32)) for (encoding in listOf(2,21,22,4)) {
        val expected= (bits==16 && encoding==2)||(bits==24 && encoding==21)
        val sel=Wave2UsbCompressedSelection.observed(sig,sig,bits,48000,2,48000,2,encoding,32,100,600)
        Assert.check((sel!=null)==expected,"declared depth and observed width $bits/$encoding")
        if(sel!=null) {
            Assert.check(sel.fresh(30100)&&!sel.fresh(30101)&&!sel.fresh(99),"selection expiry and rollback")
            Assert.check(sel.source.encoding.validBits==bits,"source contract precision")
        }
    }
    for (case in 0..8) {
        Assert.check(Wave2UsbCompressedSelection.observed(if(case==0) null else sig,
            if(case==1) "b".repeat(64) else sig,24,48000,2,if(case==2) 44100 else 48000,
            if(case==3) 1 else 2,21,if(case==4) 0 else 32,if(case==5) -1 else 100,
            if(case==6) 99 else if(case==7) 601 else if(case==8) Long.MAX_VALUE else 600)==null,"reject stale/mismatched selection $case")
    }

    // Metadata-only selection for a different occurrence is NOT a PCM observation.
    for (bits in listOf(16,20,24,32)) for (rate in listOf(7999,44100,96000,192000,384001)) {
        val profile=Wave2UsbReentryProfile.lossless(sig,bits,rate,2)
        val accepted=bits in setOf(16,24) && rate in 8000..384000
        Assert.check((profile!=null)==accepted,"target metadata $bits/$rate")
        if(profile!=null) {
            val selection=requireNotNull(profile.compressedSelection)
            Assert.check(selection.metadataOnly && selection.observedAtMs==null && !selection.fresh(0) && !selection.fresh(1000),"no fabricated observation")
            Assert.check(profile.source.sampleRateHz==rate && profile.source.encoding.validBits==bits,"target rate and depth")
            Assert.check(profile.matches(profile.source,selection),"exact replacement")
            Assert.check(!profile.matches(profile.source.copy(sampleRateHz=rate+1),selection),"wrong rate")
            Assert.check(!profile.matches(profile.source,null),"missing signature")
            Assert.check(!profile.matches(profile.source,Wave2UsbCompressedSelection.declaredForReentry(sig,bits,rate,2)),"foreign proposal")
        }
    }
    for (rate in listOf(0,8000,44100,96000,384000,384001)) for (channels in listOf(0,1,2,3)) for (encoding in listOf(0,2,4,21,22)) {
        val raw=Wave2UsbReentryProfile.raw(rate,channels,encoding)
        Assert.check((raw!=null)==(rate in 8000..384000 && channels in 1..2 && encoding in setOf(2,21,22)),"raw target geometry")
        if(raw!=null) Assert.check(raw.matches(raw.source,null),"raw replacement identity")
    }
    Assert.check(Wave2UsbReentryProfile.lossless(null,24,96000,2)==null,"missing signature")
    Assert.check(Wave2UsbReentryProfile.lossless("g".repeat(64),24,96000,2)==null,"invalid signature")
    // Stock compressed PCM32 cannot masquerade as attested native PCM32;
    // explicit raw PCM32 still has its own identity domain.
    val pcm32=requireNotNull(Wave2UsbReentryProfile.raw(48000,2,22)).source
    Assert.check(!Wave2UsbPcmDirectGate.signatureMatchesEncoding(sig,pcm32.encoding),"stock32 provenance rejected")
    Assert.check(Wave2UsbPcmDirectGate.signatureMatchesEncoding(null,pcm32.encoding),"explicit raw32 remains supported")
    run {
        val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a)
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(FakeNative()){0}.copy(
            source=pcm32,encoding=22,expectedRendererPeriodUid=Any(),expectedSourceSignature=sig)),"reject stock32 at final provider gate")
        Assert.check(a.getOutput==0,"no fallback after stock32 rejection");p.release()
    }
    // Native projection is a distinct provenance domain, never inferred from padding.
    for (codec in listOf("flac","alac")) for (bits in listOf(16,24,32)) {
        val nativeSig="native:$codec:$bits:$sig"
        val profile=requireNotNull(Wave2UsbReentryProfile.nativeLossless(nativeSig,bits,48000,2))
        val selection=requireNotNull(profile.compressedSelection)
        Assert.check(selection.metadataOnly && selection.nativeProjection && profile.source.encoding.media3Encoding==22 &&
            profile.source.encoding.validBits==bits && !selection.fresh(100),"native target metadata not observation")
        val observed=Wave2UsbCompressedSelection.observedNative(nativeSig,nativeSig,bits,48000,2,48000,2,22,1,100,600)
        Assert.check(observed!=null && !observed.metadataOnly && observed.fresh(600) && observed.source==profile.source,"observed native source")
        Assert.check(Wave2UsbCompressedSelection.observedNative(nativeSig,nativeSig,bits,48000,2,48000,2,21,1,100,600)==null,"not PCM32")
        Assert.check(Wave2UsbCompressedSelection.observedNative(nativeSig,sig,bits,48000,2,48000,2,22,1,100,600)==null,"stock signature cannot authorize projection")
        Assert.check(Wave2UsbReentryProfile.nativeLossless(sig,bits,48000,2)==null,"no native provenance from stock")
        for (case in 0..5) {
            val a=FakeAndroid(FakeOutput());val d=FakeNative();val p=Wave2UsbMedia3OutputProvider(a);val uid=Any();var submits=0
            d.onSubmit={submits++}
            val candidate=lease(d){0}.copy(expectedRendererPeriodUid=uid,source=profile.source,encoding=22,
                expectedSourceSignature=if(case==0) "native:$codec:20:$sig" else if(case==1 && bits!=32) null else nativeSig)
            val arm=p.armFromExplicitPreparedUserLease(candidate)
            if(case==0 || (case==1 && bits!=32)) {Assert.check(!arm,"reject missing/wrong native provenance");p.release();continue}
            Assert.check(arm,"arm native projection")
            val cfg=AudioOutputProvider.FormatConfig(Format(MimeTypes.AUDIO_RAW,48000,2,22))
            val out=p.getAudioOutput(p.getOutputConfig(cfg));out.play()
            val epoch=Any()
            p.onRendererOutputSourceSignature(epoch,if(case==2) sig else nativeSig)
            val bound=p.validateRendererBuffer(epoch,uid,true,48000,2,0,0,nativeSig)
            Assert.check(bound==(case!=2),"native input signature")
            val b=ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
            if(case==3 && bits!=32) b.put(0,1)
            if(case==4 && bits==16) b.put(5,1)
            val expected=bound && !(case==3 && bits!=32) && !(case==4 && bits==16)
            Assert.check(runCatching{out.write(b,1,0)}.getOrDefault(false)==expected,"native actual buffer padding gate")
            Assert.check(submits==if(expected) 1 else 0,"no invalid padding submitted")
            Assert.check(b.position()==if(expected) 8 else 0,"no credit for invalid padding")
            Assert.check(a.getOutput==0,"no Android fallback");p.release()
        }
    }
    // Actual AudioOutput cannot submit bytes before the pre-sink binding.
    for (bound in listOf(false,true)) {
        val a=FakeAndroid(FakeOutput()); val d=FakeNative(); val p=Wave2UsbMedia3OutputProvider(a)
        val uid=Any(); val epoch=Any(); var submits=0; d.onSubmit={submits++}
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(expectedRendererPeriodUid=uid)),"arm write boundary")
        val out=p.getAudioOutput(p.getOutputConfig(config)); out.play()
        if(bound) Assert.check(p.validateRendererBuffer(epoch,uid,true,48000,2,0,0),"bind before write")
        val b=ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        Assert.check(runCatching { out.write(b,1,0) }.getOrDefault(false)==bound,"write requires binding")
        Assert.check(submits==if(bound) 1 else 0,"unbound PCM never submitted")
        Assert.check(b.position()==if(bound) 4 else 0,"unbound buffer not consumed")
        p.release()
    }
    // Committed decoder config mismatch is terminal, unlike a support query.
    for (case in 0..4) {
        val p=Wave2UsbMedia3OutputProvider(FakeAndroid(FakeOutput())); val d=FakeNative()
        var terminal=0
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(onTerminal={terminal++})),"arm for pre-DSP mismatch")
        Assert.check(!p.validateCommittedDecoderPcm(if(case==0) 21 else 2,if(case==1) 96000 else 48000,
            if(case==2) 1 else 2,if(case==3) 1 else 0,0,if(case==4) intArrayOf(1,0) else null),"reject changed input $case")
        Assert.check(terminal==1 && p.requiresNativeIntegerPipeline(),"terminal without Android fallback $case")
        Assert.check(!p.validateCommittedDecoderPcm(2,48000,2,0,0,null),"revoked cannot rearm $case")
        p.release()
    }
    // Recovery requires real proof even if the user revokes before creating an AudioOutput.
    run {
        val a=FakeAndroid(FakeOutput()); var clean=false; var closes=0
        val p=Wave2UsbMedia3OutputProvider(a, { closes++ }, { clean })
        Assert.check(!p.closeForExplicitAndroidRecovery(),"unarmed provider cannot issue recovery proof")
        Assert.check(p.armFromExplicitPreparedUserLease(lease(FakeNative()){0}),"recovery armed")
        Assert.check(!p.closeForExplicitAndroidRecovery() && closes==1,"revocation alone not cleanup")
        clean=true
        Assert.check(p.closeForExplicitAndroidRecovery() && closes==1,"exact cleanup permits recovery")
        Assert.check(runCatching { p.getOutputConfig(config) }.isFailure && a.getOutput==0,"old provider stays terminal")
        p.release()
    }
    run {
        val p=Wave2UsbMedia3OutputProvider(FakeAndroid(FakeOutput()), { error("cleanup failed") }, { true })
        Assert.check(p.armFromExplicitPreparedUserLease(lease(FakeNative()){0}),"cleanup exception armed")
        Assert.check(!p.closeForExplicitAndroidRecovery(),"cleanup exception cannot become success")
        Assert.check(!p.closeForExplicitAndroidRecovery(),"cleanup failure sticky")
        p.release()
    }
    run {
        val p=Wave2UsbMedia3OutputProvider(FakeAndroid(FakeOutput()), {}, { true }); val d=FakeNative()
        d.onPrepared={ Assert.check(!p.closeForExplicitAndroidRecovery(),"cannot recover during port opening") }
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}),"opening guarded")
        p.getAudioOutput(p.getOutputConfig(config));p.revoke();Assert.check(p.closeForExplicitAndroidRecovery(),"recover after close")
        p.release()
    }
    run {
        val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val d=FakeNative()
        var live=true;var now=1_000_000_000L;var reports=0;var last:Triple<Long,Long,Long>?=null
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,now)
        val l=lease(d){null}.copy(operationalClockAuthority={live},onOperationalReceipt={ r,n,pos -> reports++;last=Triple(r.completedBytes,n,pos) })
        Assert.check(p.armFromExplicitPreparedUserLease(l),"receipt publisher armed")
        val o=p.getAudioOutput(p.getOutputConfig(config));o.play();Assert.check(last==Triple(0L,0L,0L),"initial host receipt")
        val b=ByteBuffer.allocateDirect(1920).order(ByteOrder.nativeOrder());Assert.check(o.write(b,1,0),"receipt admitted PCM")
        now+=10_000_000;d.receipt=Wave2UsbHostClockReceipt(1920,1920,now,0,now)
        Assert.check(o.getPositionUs()==8000L && last==Triple(1920L,1920L,8000L),"receipt and clock use same validated snapshot")
        val count=reports;live=false;Assert.check(o.getPositionUs()==C.TIME_UNSET && reports==count,"no receipt after authority revocation")
        p.release()
    }
    for (enc in listOf(Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,
        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE)) {
        val a=FakeAndroid(FakeOutput()); val p=Wave2UsbMedia3OutputProvider(a); val d=FakeNative()
        val source=src.copy(encoding=enc)
        val fmt=AudioOutputProvider.FormatConfig(Format(MimeTypes.AUDIO_RAW,48000,2,enc.media3Encoding))
        Assert.check(!p.requiresNativeIntegerPipeline(),"normal path unchanged $enc")
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(source=source,
            encoding=enc.media3Encoding,bufferBytes=6144)),"integer lease $enc")
        Assert.check(p.requiresNativeIntegerPipeline(),"precision bypass required $enc")
        Assert.check(p.validateCommittedDecoderPcm(enc.media3Encoding,48000,2,0,0,intArrayOf(0,1)),"exact pre-DSP contract $enc")
        Assert.check(p.getOutputConfig(fmt).encoding==enc.media3Encoding,"format preserved $enc")
        Assert.check(p.getFormatSupport(AudioOutputProvider.FormatConfig(Format(MimeTypes.AUDIO_RAW,48000,2,C.ENCODING_PCM_FLOAT))).supportLevel==0,"no float fallback $enc")
        p.revoke(); Assert.check(p.requiresNativeIntegerPipeline(),"sticky after revoke $enc")
        p.release()
    }

    run {
        val a=FakeAndroid(FakeOutput()); val p=Wave2UsbMedia3OutputProvider(a); val d=FakeNative()
        var live=true; var now=1_000_000_000L
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,now)
        val l=lease(d){null}.copy(operationalClockAuthority={live})
        Assert.check(p.armFromExplicitPreparedUserLease(l),"explicit operational lease without physical position")
        val o=p.getAudioOutput(p.getOutputConfig(config)); o.play()
        Assert.check(o.getPositionUs()==0L,"operational origin")
        val b=ByteBuffer.allocateDirect(1920).order(ByteOrder.nativeOrder())
        Assert.check(o.write(b,1,0L),"PCM admitted to sole port")
        now+=1_000_000;d.receipt=Wave2UsbHostClockReceipt(1920,0,0,1,now)
        Assert.check(o.getPositionUs()==0L,"in-flight not credited")
        now+=10_000_000;d.receipt=Wave2UsbHostClockReceipt(1920,1920,now,0,now)
        Assert.check(o.getPositionUs()==8000L,"host receipt minus FIFO estimate")
        now+=19_000_000;d.receipt=d.receipt!!.copy(observedNs=now)
        Assert.check(o.getPositionUs()==8000L,"tail allowance before convergence")
        now+=1_000_000;d.receipt=d.receipt!!.copy(observedNs=now)
        Assert.check(o.getPositionUs()==10000L,"converges on fully reaped idle without explicit EOS")
        live=false
        Assert.check(o.getPositionUs()==C.TIME_UNSET && d.closeCount==1,"authority revoked on estimate")
        live=true
        Assert.check(o.getPositionUs()==C.TIME_UNSET && a.getOutput==0,"no resurrection or fallback")
        p.release()
    }
    run {
        val a=FakeAndroid(FakeOutput()); val p=Wave2UsbMedia3OutputProvider(a); val d=FakeNative()
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){null}.copy(operationalClockAuthority={true})),"admission requests native receipt")
        Assert.check(runCatching {p.getAudioOutput(p.getOutputConfig(config))}.isFailure && d.closeCount==1 && a.getOutput==0,"missing native receipt fails closed")
        p.release()
    }
    run {
        val c=Wave2UsbOperationalClock(44100,4);val t=1_000_000_000L
        Assert.check(c.read(Wave2UsbHostClockReceipt(4,4,t,0,t+20_000_000),4)==22L,"44.1k single frame inverse rounding")
        Assert.check(c.read(Wave2UsbHostClockReceipt(4,4,t,0,t+19_000_000),4)==null,"native monotonic regression")
        Assert.check(c.read(Wave2UsbHostClockReceipt(4,4,t,0,t+21_000_000),4)==null,"terminal clock cannot resurrect")
        val stalled=Wave2UsbOperationalClock(48000,4)
        Assert.check(stalled.read(Wave2UsbHostClockReceipt(0,0,0,0,t),4)==0L,"staged tail not counted")
        Assert.check(stalled.read(Wave2UsbHostClockReceipt(0,0,0,0,t+500_000_000),4)==null,"unsubmitted tail times out rather than inventing EOS")
        val invalid=Wave2UsbOperationalClock(48000,4)
        Assert.check(invalid.read(Wave2UsbHostClockReceipt(4,4,t,1,t),4)==null,"inconsistent pending receipt")
        val impossible=Wave2UsbOperationalClock(48000,4)
        Assert.check(impossible.read(Wave2UsbHostClockReceipt(8,8,t,0,t),4)==null,"reaped beyond accepted")
    }

    run { val out=FakeOutput();val a=FakeAndroid(out);val p=Wave2UsbMedia3OutputProvider(a)
        Assert.check(p.getFormatSupport(config).supportLevel==2,"default format delegation")
        val c=p.getOutputConfig(config)
        Assert.check(p.getAudioOutput(c)===out&&a.getOutput==1,"default output delegation")
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(FakeNative()){0}),"cannot arm after Android output")
        Assert.check(p.getAudioOutput(c)===out&&a.getOutput==2,"normal Media3 output can reconfigure")
        p.release();p.release();Assert.check(a.releases==1,"delegate released once") }
    run { val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val device=FakeNative()
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(device){0}.copy(userConsented=false)),"no automatic USB opt-in")
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(device){0}.copy(localPlaybackAuthority=false)),"no remote output lease")
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(device){null}),"no playout clock refuses arm")
        Assert.check(p.armFromExplicitPreparedUserLease(lease(device){0}),"explicit prepared lease")
        Assert.check(p.getFormatSupport(config).supportLevel==2,"direct PCM only")
        Assert.check(p.getFormatSupport(wrong).supportLevel==0,"no implicit SRC")
        Assert.check(p.getFormatSupport(AudioOutputProvider.FormatConfig(Format("audio/flac",48000,2,2))).supportLevel==0,"no compressed codec")
        Assert.check(p.getFormatSupport(AudioOutputProvider.FormatConfig(Format(MimeTypes.AUDIO_RAW,48000,2,2),enableOffload=true)).supportLevel==0,"no offload")
        val c=p.getOutputConfig(config)
        Assert.check(c.sampleRate==48000&&c.encoding==2&&c.bufferSize==4096,"exact exclusive output")
        val x=p.getAudioOutput(c)
        Assert.check(x is Wave2UsbMedia3AudioOutput&&a.getOutput==0,"never double AudioTrack")
        Assert.check(runCatching{p.getAudioOutput(c)}.failure() is AudioOutputProvider.InitializationException,"exclusive single-use")
        p.revoke()
        Assert.check(device.closeCount==1,"revokes native lease")
        Assert.check(p.getFormatSupport(config).supportLevel==0,"revoked exclusive cannot advertise Android fallback")
        Assert.check(runCatching{p.getOutputConfig(config)}.isFailure,"no fallback after revocation")
        p.release();Assert.check(a.releases==1,"delegate closed even during exclusive") }
    run {
        val a=FakeAndroid(FakeOutput()); val p=Wave2UsbMedia3OutputProvider(a); val d=FakeNative()
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}),"arm for committed format mismatch")
        Assert.check(runCatching{p.getOutputConfig(wrong)}.exceptionOrNull() is AudioOutputProvider.ConfigurationException,"format reject")
        Assert.check(runCatching{p.getOutputConfig(config)}.isFailure && a.getOutput==0,"committed mismatch cannot recover in same lease")
        p.release()
    }
    run {val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val dev=FakeNative();var t:Long?=0L
        Assert.check(p.armFromExplicitPreparedUserLease(lease(dev){t}),"clock valid before config")
        val cfg=p.getOutputConfig(config);t=null
        Assert.check(runCatching{p.getAudioOutput(cfg)}.exceptionOrNull() is AudioOutputProvider.InitializationException,"clock removed during configure")
        Assert.check(a.getOutput==0,"no accidental speaker fallback")
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(dev){0}),"failed creation blocks rearming")
        p.release() }
    run {val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);var changed=0
        val listener=object:AudioOutputProvider.Listener{override fun onFormatSupportChanged(){changed++}}
        p.addListener(listener);Assert.check(a.add==1,"forward Media3 listener")
        Assert.check(p.armFromExplicitPreparedUserLease(lease(FakeNative()){0}),"arm")
        Assert.check(changed==1,"capabilities invalidate")
        p.revoke();Assert.check(changed==2,"revoke invalidates capabilities")
        p.removeListener(listener);Assert.check(a.remove==1,"forward remove")
        p.release() }
    // R16: lease revoked synchronously inside a factory or USBFS prepared().
    run { val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val device=FakeNative()
        val option=lease(device){0}.copy(pcmPortFactory={p.revoke();device})
        Assert.check(p.armFromExplicitPreparedUserLease(option),"factory race armed")
        val cfg=p.getOutputConfig(config)
        Assert.check(runCatching{p.getAudioOutput(cfg)}.exceptionOrNull() is AudioOutputProvider.InitializationException,"revoked during factory fails")
        Assert.check(device.closeCount==1,"factory race closes USB fd")
        Assert.check(a.getOutput==0,"factory race never starts Android")
        Assert.check(p.getFormatSupport(config).supportLevel==0,"factory race no fallback")
        p.release() }
    run { val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val device=FakeNative()
        device.onPrepared={p.revoke()}
        Assert.check(p.armFromExplicitPreparedUserLease(lease(device){0}),"prepared race armed")
        val cfg=p.getOutputConfig(config)
        Assert.check(runCatching{p.getAudioOutput(cfg)}.exceptionOrNull() is AudioOutputProvider.InitializationException,"revoked during prepared fails")
        Assert.check(device.closeCount==1,"prepared race closes USB fd")
        Assert.check(a.getOutput==0,"prepared race never starts Android")
        p.release() }
    run { val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val device=FakeNative()
        device.throwOnPrepared=true
        Assert.check(p.armFromExplicitPreparedUserLease(lease(device){0}),"throwing prepared armed")
        val cfg=p.getOutputConfig(config)
        Assert.check(runCatching{p.getAudioOutput(cfg)}.exceptionOrNull() is AudioOutputProvider.InitializationException,"prepared exception translated")
        Assert.check(device.closeCount==1,"prepared exception cleans up")
        Assert.check(a.getOutput==0,"exception cannot leak speaker")
        p.release() }
    run { val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val device=FakeNative()
        val listener=object:AudioOutputProvider.Listener{override fun onFormatSupportChanged(){p.revoke()}}
        p.addListener(listener)
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(device){0}),"reentrant listener revoke cancels arm")
        Assert.check(p.getFormatSupport(config).supportLevel==0,"no stale advertised USB format")
        Assert.check(a.getOutput==0,"no default Android fallback")
        p.removeListener(listener);p.release() }
    // R18: a bad/removed DAC clock is a *negative capability*, never an uncaught
    // exception from Media3 or a reason to start Android AudioTrack automatically.
    run { val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a)
        val d=FakeNative()
        Assert.check(!p.armFromExplicitPreparedUserLease(lease(d){throw IllegalStateException("clock lost")}),"throwing clock refuses arm")
        Assert.check(p.getFormatSupport(config).supportLevel==2,"failed arm keeps untouched Android provider")
        p.release() }
    run { val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a)
        val d=FakeNative();var clockBroken=false
        val l=lease(d){if(clockBroken) throw IllegalStateException("unplug") else 0L}
        Assert.check(p.armFromExplicitPreparedUserLease(l),"arm before clock failure")
        clockBroken=true
        Assert.check(p.getFormatSupport(config).supportLevel==0,"throwing clock is not advertised as USB supported")
        Assert.check(runCatching{p.getOutputConfig(config)}.exceptionOrNull() is AudioOutputProvider.ConfigurationException,"throwing clock rejects config")
        Assert.check(a.getOutput==0,"clock error never creates speaker output")
        p.release() }
    run { val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a)
        val d=FakeNative();var broken=false
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){if(broken) throw IllegalStateException("unplug") else 0L}),"arm before getOutput")
        val cfg=p.getOutputConfig(config);broken=true
        Assert.check(runCatching{p.getAudioOutput(cfg)}.exceptionOrNull() is AudioOutputProvider.InitializationException,"throwing clock in output creation translated")
        Assert.check(a.getOutput==0,"throwing output clock no fallback")
        p.release() }
    run { val a=FakeAndroid(FakeOutput());var cleanup=0;val p=Wave2UsbMedia3OutputProvider(a,onExclusiveLeaseClosed={cleanup++})
        Assert.check(p.armFromExplicitPreparedUserLease(lease(FakeNative()){0}),"prepared claim armed before output")
        p.revoke();p.release();p.release()
        Assert.check(cleanup==1,"unused prepared lease released exactly once")
        Assert.check(a.getOutput==0,"unused prepared lease cannot fall back") }
    run {
        val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val d=FakeNative();var clock=0L
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){clock}),"live-clock lease armed")
        val cfg=p.getOutputConfig(config); val out=p.getAudioOutput(cfg)
        out.pause();Assert.check(d.closeCount==0,"initial paused configuration preserves empty lease")
        out.play();val data=ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        Assert.check(out.write(data,1,0L),"authorized first PCM")
        d.completed=8;clock=41L
        Assert.check(p.getFormatSupport(config).supportLevel==2,"live capability probe accepts advancing independent clock")
        Assert.check(runCatching{p.getOutputConfig(config)}.isFailure,"live probe cannot issue replacement configuration")
        Assert.check(runCatching{p.getAudioOutput(cfg)}.isFailure,"no second native output")
        clock=42L;Assert.check(p.getFormatSupport(config).supportLevel==0,"clock beyond completed PCM revokes capability")
        Assert.check(d.closeCount==1&&a.getOutput==0,"no Android fallback after clock fault")
        p.release();Assert.check(d.closeCount==1,"native close idempotent")
    }
    for (mode in 0..3) {
        val a=FakeAndroid(FakeOutput()); val p=Wave2UsbMedia3OutputProvider(a);val d=FakeNative()
        val l=lease(d){
            when(mode) {
                0 -> p.revoke()
                1 -> p.release()
                2 -> Assert.check(!p.armFromExplicitPreparedUserLease(lease(d){0}),"recursive arm refused")
                3 -> Assert.check(runCatching{p.getAudioOutput(a.getOutputConfig(config))}.isFailure,"no Android output during arm")
            };0
        }
        Assert.check(!p.armFromExplicitPreparedUserLease(l)&&a.getOutput==0,"authority callback cannot resurrect arm $mode")
        p.release()
    }
    for (mode in 0..2) {
        val a=FakeAndroid(FakeOutput());val p=Wave2UsbMedia3OutputProvider(a);val d=FakeNative();var n=0
        val l=lease(d){ n++;if(n==2+mode)p.revoke();0 }
        Assert.check(p.armFromExplicitPreparedUserLease(l),"arm for late clock revoke $mode")
        val cfg=runCatching{p.getOutputConfig(config)}.getOrNull()
        if(cfg!=null) Assert.check(runCatching{p.getAudioOutput(cfg)}.isFailure,"late authority failure refuses output $mode")
        Assert.check(p.getFormatSupport(config).supportLevel==0&&a.getOutput==0,"no fallback on late revocation $mode")
        p.release()
    }
    run {
        val a=FakeAndroid(FakeOutput());val d=FakeNative();var closed=0;lateinit var p:Wave2UsbMedia3OutputProvider
        p=Wave2UsbMedia3OutputProvider(a,{closed++;Assert.check(!p.closeForExplicitAndroidRecovery(),"no recovery inside cleanup callback")},{true})
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(pcmPortFactory={p.revoke();Assert.check(closed==0,"factory owns pending cleanup");d})),"deferred factory armed")
        Assert.check(runCatching{p.getAudioOutput(p.getOutputConfig(config))}.isFailure&&closed==1&&d.closeCount==1,"factory closes before recovery")
        Assert.check(p.closeForExplicitAndroidRecovery(),"recovery after exact factory closure")
        p.release()
    }
    run {
        val a=FakeAndroid(FakeOutput());val d=FakeNative();var closed=0;lateinit var p:Wave2UsbMedia3OutputProvider
        p=Wave2UsbMedia3OutputProvider(a,{closed++;Assert.check(d.closeCount==1,"engine cleanup after port close")},{true})
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}),"arm for in-flight write revocation")
        val out=p.getAudioOutput(p.getOutputConfig(config));out.play()
        d.onSubmit={p.revoke();Assert.check(closed==0&&d.closeCount==0&&!p.closeForExplicitAndroidRecovery(),"recovery blocked while write owns port")}
        val b=ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        Assert.check(runCatching{out.write(b,1,0)}.isFailure&&b.position()==0,"provider revoke rejects in-flight write")
        Assert.check(closed==1&&d.closeCount==1&&p.closeForExplicitAndroidRecovery(),"recovery after unwind")
        p.release()
    }
    for (published in listOf(false,true)) {
        val a=FakeAndroid(FakeOutput());val d=FakeNative();val p=Wave2UsbMedia3OutputProvider(a,exclusiveCleanupProof={true})
        d.clean=false
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}),"arm uncertain cleanup $published")
        val cfg=p.getOutputConfig(config)
        if (published) { p.getAudioOutput(cfg); p.revoke() }
        else {d.throwOnPrepared=true;Assert.check(runCatching{p.getAudioOutput(cfg)}.isFailure,"unpublished port rejected")}
        Assert.check(d.closeCount==1&&!p.closeForExplicitAndroidRecovery(),"port-specific cleanup uncertainty vetoes global proof $published")
        d.clean=true
        Assert.check(!p.closeForExplicitAndroidRecovery()&&a.getOutput==0,"uncertain port receipt sticky $published")
        p.release()
    }
    run {
        val a=FakeAndroid(FakeOutput());val d=FakeNative();var terminal=0;var closes=0
        val p=Wave2UsbMedia3OutputProvider(a,{closes++},{true})
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(onTerminal={terminal++})),"arm before output terminal")
        val out=p.getAudioOutput(p.getOutputConfig(config));out.play();out.pause()
        Assert.check(p.getFormatSupport(config).supportLevel==0&&terminal==1&&closes==1&&d.closeCount==1,"terminal output invalidates provider even with live callback")
        Assert.check(p.closeForExplicitAndroidRecovery()&&a.getOutput==0,"exact closure required before Android recovery")
        p.release();Assert.check(terminal==1&&closes==1,"terminal notification exactly once")
    }
    run {
        val a=FakeAndroid(FakeOutput());val d=FakeNative();lateinit var p:Wave2UsbMedia3OutputProvider;var terminal=0
        p=Wave2UsbMedia3OutputProvider(a)
        Assert.check(p.armFromExplicitPreparedUserLease(lease(d){0}.copy(onTerminal={terminal++;runCatching{p.getOutputConfig(config)}})),"arm reentrant terminal callback")
        Assert.check(runCatching{p.getOutputConfig(wrong)}.isFailure&&terminal==1,"terminal callback cannot recurse or revive lease")
        p.release()
    }
    Assert.check(Assert.n>=20,"test breadth")
    println("MEGA_WAVE_R15_USB_OUTPUT_PROVIDER_JVM=${Assert.n}/${Assert.n} PASS")
}
private fun <T> Result<T>.failure()=exceptionOrNull()
