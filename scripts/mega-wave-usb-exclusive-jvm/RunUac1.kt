package org.michimusic.player.wave2

private var checks=0
private fun expect(label:String, ok:Boolean) { check(ok) { label }; checks++ }
private fun desc(vararg n:Int)=ByteArray(n.size){n[it].toByte()}
internal fun uac1FixtureForTest(async:Boolean=false, continuous:Boolean=false, control:Boolean=true, sync:Int=3, fixed:Boolean=false, feature:Boolean=false):ByteArray {
    val rate=if(fixed) desc(11,0x24,2,1,2,2,16,1,0x80,0xbb,0) else if(continuous) desc(14,0x24,2,1,2,2,16,0,0x44,0xac,0,0x80,0xbb,0)
        else desc(14,0x24,2,1,2,2,16,2,0x44,0xac,0,0x80,0xbb,0)
    val fu=if(feature) desc(10,0x24,6,4,3,1,3,0,0,0)+desc(9,0x24,3,5,1,3,0,4,0) else byteArrayOf()
    val tail=desc(9,4,0,0,0,1,1,0,0)+desc(9,0x24,1,0,1,21+fu.size,0,1,1)+
        desc(12,0x24,2,3,1,1,0,2,3,0,0,0)+fu+desc(9,4,1,0,0,1,2,0,0)+
        desc(9,4,1,1,if(async) 2 else 1,1,2,0,0)+desc(7,0x24,1,3,1,1,0)+rate+
        desc(9,5,1,1 or ((if(async) 1 else sync) shl 2),200,0,1,0,if(async) 0x81 else 0)+
        desc(7,0x25,1,if(control) 1 else 0,0,0,0)+if(async) desc(9,5,0x81,0x11,3,0,1,1,0) else byteArrayOf()
    val size=tail.size+9
    return desc(9,2,size and 255,size shr 8,2,1,0,0x80,50)+tail
}
private class Uac1TestHost : Wave2UsbExclusiveHostPort {
    var generation=1L; var attached=true; var permitted=true; var claims=0; var releases=0; var writes=0; var reads=0
    var rate=44100; var mismatch=false; var short=false; var revokeOnWrite=false
    var volume=-20*256; var muted=false; var volumeWrites=0; var failVolumeReadback=false
    override fun hasPermission(deviceKey:String)=permitted
    override fun attached(deviceKey:String)=attached
    override fun claim(deviceKey:String,configuration:Int,interfaceNumber:Int,alternate:Int,endpointAddress:Int)=false
    override fun claimUac1(deviceKey:String,alternate:Wave2Uac1Topology.Alternate):Boolean {
        check(alternate.configuration==1 && alternate.interfaceNumber==1 && alternate.alternate==1 && alternate.endpoint==1); claims++; return true
    }
    override fun claimGeneration():Long = generation
    override fun claimedFeedbackEndpointMatches(endpointIn:Int,wordBytes:Int)=endpointIn==0x81&&wordBytes==3
    override fun control()=Wave2Uac2ControlPort { type,req,value,index,b,timeout ->
        if(index==0x400) {
            check(timeout==500)
            if(value==0x200 && b.size==2) {
                if(type==0xA1) {
                    val word=when(req) {0x81->volume;0x82->-60*256;0x83->0;0x84->256;else->error("invalid FU read")}
                    b[0]=word.toByte();b[1]=(word shr 8).toByte();return@Wave2Uac2ControlPort 2
                }
                check(type==0x21 && req==1);volumeWrites++
                if(!failVolumeReadback) volume=((b[0].toInt() and 255) or (b[1].toInt() shl 8)).toShort().toInt()
                return@Wave2Uac2ControlPort 2
            }
            check(value==0x100 && b.size==1)
            if(type==0xA1 && req==0x81) b[0]=if(muted) 1 else 0
            else {check(type==0x21&&req==1);muted=b[0].toInt()==1;volumeWrites++}
            return@Wave2Uac2ControlPort 1
        }
        check(value==0x100 && index==1 && b.size==3 && timeout==500)
        if(type==0xA2&&req==0x81) { reads++; for(i in 0..2)b[i]=(rate ushr (8*i)).toByte(); if(short) 2 else 3 }
        else if(type==0x22&&req==1) { writes++; if(!mismatch) rate=(0..2).fold(0){a,i->a or ((b[i].toInt() and 255) shl (8*i))}; if(revokeOnWrite) generation++; 3 }
        else error("wrong UAC1 request")
    }
    override fun release(){releases++}
}
private class Uac1TestIso : Wave2UsbIsoTransportPort {
    override val nativeIsoAvailable=true
    override val supportsExplicitFeedback=true
    override val supportsFixedRateScheduling = true // deterministic host simulation only
    var speed=2; var interval=1000; var beginCount=0; var stopCount=0; var submissions=0; var feedback=0
    override fun observedUsbSpeed()=speed
    override fun observedServiceIntervalMicros(interfaceNumber:Int,alternate:Int,endpointAddress:Int,intervalExponent:Int)=interval
    override fun begin(deviceKey:String,endpointAddress:Int,maxPayload:Int,intervalMicros:Int,sampleRateHz:Int,channels:Int,subslotBytes:Int):Boolean { beginCount++; return true }
    override fun configureExplicitFeedback(endpointIn:Int,wordBytes:Int):Boolean { feedback++; return endpointIn==0x81&&wordBytes==3 }
    override fun latestFeedbackWord(): Long? = if (feedback == 0) null else (1L shl 32) or (48L shl 14)
    override fun submit(pcmBytes:ByteArray,offset:Int,count:Int):Boolean { submissions++; return true }
    override fun stop(){stopCount++}
}
fun main(){
    val topology=Wave2Uac1Topology.inspect(uac1FixtureForTest()); val a=topology.alternates.single()
    expect("discrete",topology.valid&&a.rates.supports(44100)&&a.rates.supports(48000)&&!a.rates.supports(45000))
    expect("continuous",Wave2Uac1Topology.inspect(uac1FixtureForTest(continuous=true)).alternates.single().rates.supports(45000))
    expect("no sample freq control",Wave2Uac1Topology.inspect(uac1FixtureForTest(control=false)).alternates.isEmpty())
    expect("adaptive",Wave2Uac1Topology.inspect(uac1FixtureForTest(sync=2)).alternates.single().sync==2)
    expect("async explicit",Wave2Uac1Topology.inspect(uac1FixtureForTest(async=true)).alternates.single().feedback==0x81)
    expect("async missing feedback",Wave2Uac1Topology.inspect(uac1FixtureForTest(sync=1)).alternates.isEmpty())
    expect("malformed truncated",!Wave2Uac1Topology.inspect(uac1FixtureForTest().dropLast(1).toByteArray()).valid)
    expect("no sync",Wave2Uac1Topology.inspect(uac1FixtureForTest(sync=0)).alternates.isEmpty())
    val req=Wave2UsbExclusiveRequest("device",1,true,true,48000,2,2,16,1000)
    val h=Uac1TestHost();val iso=Uac1TestIso();val engine=Wave2UsbExclusiveEngine(h,iso)
    expect("prepare",engine.prepareUac1(req,topology).phase==Wave2UsbExclusivePhase.PREPARED)
    expect("rate confirmed",h.rate==48000&&h.reads==2&&h.writes==1&&iso.beginCount==1)
    val p=engine.submitExactDecodedPcm(ByteArray(192),0,192,"device",1, Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,0))
    expect("PCM submit",p.accepted&&p.bytesConsumed==192&&iso.submissions==1)
    engine.shutdown();expect("closed",engine.state.phase==Wave2UsbExclusivePhase.CLOSED)
    expect("same frequency no write",engine.prepareUac1(req,topology).phase==Wave2UsbExclusivePhase.PREPARED&&h.writes==1)
    engine.shutdown()
    expect("no consent",engine.prepareUac1(req.copy(userConsented=false),topology).phase==Wave2UsbExclusivePhase.REJECTED)
    expect("unadvertised rate",engine.prepareUac1(req.copy(sampleRateHz=96000),topology).phase==Wave2UsbExclusivePhase.REJECTED)
    h.rate=44100;h.mismatch=true;val begin=iso.beginCount
    expect("readback mismatch",engine.prepareUac1(req,topology).phase==Wave2UsbExclusivePhase.REJECTED&&iso.beginCount==begin)
    h.mismatch=false;h.short=true
    expect("short read",engine.prepareUac1(req,topology).phase==Wave2UsbExclusivePhase.REJECTED&&iso.beginCount==begin)
    h.short=false;h.revokeOnWrite=true
    expect("generation revoked",engine.prepareUac1(req,topology).phase==Wave2UsbExclusivePhase.REJECTED&&iso.beginCount==begin)
    h.revokeOnWrite=false;iso.interval=125
    expect("interval mismatch",engine.prepareUac1(req,topology).phase==Wave2UsbExclusivePhase.REJECTED&&iso.beginCount==begin)
    iso.interval=1000;iso.speed=3
    expect("HS rejected",engine.prepareUac1(req,topology).phase==Wave2UsbExclusivePhase.REJECTED)
    iso.speed=2
    val priorFeedback=iso.feedback
    val priorSubmissions=iso.submissions
    expect("async prepare does not arm feedback",engine.prepareUac1(req,Wave2Uac1Topology.inspect(uac1FixtureForTest(async=true))).phase==Wave2UsbExclusivePhase.PREPARED&&iso.feedback==priorFeedback&&iso.submissions==priorSubmissions)
    val asyncPcm=engine.submitExactDecodedPcm(ByteArray(192),0,192,"device",1, Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,0))
    expect("first authorized PCM arms feedback and submits once",asyncPcm.accepted&&asyncPcm.bytesConsumed==192&&iso.feedback==priorFeedback+1&&iso.submissions==priorSubmissions+1)
    engine.onDetached("device");expect("detach closes",engine.state.phase==Wave2UsbExclusivePhase.REJECTED)
    val fixed=Wave2Uac1Topology.inspect(uac1FixtureForTest(control=false,fixed=true))
    expect("fixed without clock control",fixed.alternates.single().rates.discrete==listOf(48000) && !fixed.alternates.single().samplingFrequencyControl)
    val writes=h.writes; val reads=h.reads
    expect("fixed prepared with no endpoint transfer",engine.prepareUac1(req,fixed).phase==Wave2UsbExclusivePhase.PREPARED && h.writes==writes && h.reads==reads)
    expect("fixed evidence explicitly declared",engine.state.reason?.contains("no clock readback")==true)
    engine.shutdown()
    val claimed=h.claims
    expect("fixed other rate blocked before claim",engine.prepareUac1(req.copy(sampleRateHz=44100),fixed).phase==Wave2UsbExclusivePhase.REJECTED && h.claims==claimed)
    val controlled=Wave2Uac1Topology.inspect(uac1FixtureForTest(feature=true))
    expect("UAC1 descriptor-bound master",controlled.alternates.single().masterVolume==Wave2Uac2MasterVolumeTarget(0,4,true,UacSpecVersion.UAC1))
    val stereoBytes=uac1FixtureForTest(feature=true).apply {
        val offset=9+9+9+12;this[offset+6]=1;this[offset+7]=2;this[offset+8]=2
    }
    expect("UAC1 stereo descriptor",Wave2Uac1Topology.inspect(stereoBytes).alternates.single().masterVolume==Wave2Uac2MasterVolumeTarget(0,4,true,UacSpecVersion.UAC1,true))
    stereoBytes[9+9+9+12+8]=0
    expect("UAC1 incomplete pair denied",Wave2Uac1Topology.inspect(stereoBytes).alternates.single().masterVolume==null)
    expect("no guessed master",topology.alternates.single().masterVolume==null)
    val profile = Wave2UsbExclusiveProfilePolicy.advertised(Wave2Uac2Topology.Result(false,false,emptyList(),emptyMap(),null,"UAC1"),controlled).single()
    expect("UAC1 shared advertised", profile.protocol==UacSpecVersion.UAC1 && profile.masterVolumeWritable && profile.masterMuteWritable)
    expect("UAC1 exact shared selection", Wave2UsbExclusiveProfilePolicy.selectUac1(controlled, req)==controlled.alternates.single())
    expect("feature prepare no volume writes",engine.prepareUac1(req,controlled).phase==Wave2UsbExclusivePhase.PREPARED&&h.volumeWrites==0)
    expect("explicit UAC1 volume",engine.setMasterVolumeFromUserGesture("device",1,-24.2,-12.0){true}==Wave2Uac2MasterVolumeControl.Result.Confirmed(-25*256)&&h.volume==-25*256)
    expect("no write without authority",engine.setMasterVolumeFromUserGesture("device",1,-30.0,-12.0){false} is Wave2Uac2MasterVolumeControl.Result.Rejected&&h.volumeWrites==1)
    expect("mute",engine.setMasterMuteFromUserGesture("device",1,true,-12.0){true}==Wave2Uac2MasterMuteControl.Result.Confirmed(true)&&h.muted)
    expect("unsafe unmute rejected",engine.setMasterMuteFromUserGesture("device",1,false,-40.0){true} is Wave2Uac2MasterMuteControl.Result.Rejected&&h.muted)
    expect("safe unmute",engine.setMasterMuteFromUserGesture("device",1,false,-12.0){true}==Wave2Uac2MasterMuteControl.Result.Confirmed(false)&&!h.muted)
    h.failVolumeReadback=true
    expect("uncertain UAC1 write closes",engine.setMasterVolumeFromUserGesture("device",1,-30.0,-12.0){true} is Wave2Uac2MasterVolumeControl.Result.Rejected&&engine.state.phase==Wave2UsbExclusivePhase.REJECTED)
    println("UAC1_TEST_PASS=$checks")
}
