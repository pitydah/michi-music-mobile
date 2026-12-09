package org.michimusic.player.wave2
import android.hardware.usb.*
import android.content.Context

fun main() {
    var count=0
    fun expect(label: String, yes: Boolean) {
        if (!yes) error("ANDROID_PORT_FAIL $label")
        count++
    }
    val usb = UsbDevice("usb:a",5,100,200,listOf(UsbConfiguration(1,
        listOf(UsbInterface(0,0,interfaceSubclass=1), UsbInterface(1,0), UsbInterface(1,1, endpoints=listOf(
            UsbEndpoint(1,0,1),
            UsbEndpoint(0x81,UsbConstants.USB_DIR_IN,1,0x11,4)
        ))))))
    val connection = UsbDeviceConnection()
    val manager=UsbManager().apply { deviceList=mapOf("usb:a" to usb);connectionFactory={connection} }
    fun req(key:String) = Wave2UsbExclusiveRequest(key,1,true,true,44100,2,2,16,1000)
    fun authorization(key:String) = UsbLabClaimAuthorization(UsbArbitrationRequest(key,true,true,false,true,false,true,2,setOf(2),false,true),1,1,1,1,UsbLabPcmSpec(44100,2,16,1000))
    fun Wave2AndroidUsbExclusiveHostPort.claimLab(key:String,c:Int,i:Int,a:Int,e:Int): Boolean {
        val topology=Wave2Uac2Topology.inspect(uac2HostFixture())
        val alt=topology.alternates.singleOrNull { it.configurationValue==c && it.interfaceNumber==i && it.alternateSetting==a && it.endpointAddress==e } ?: return false
        return claimUac2ForRequest(req(key),topology,alt)
    }
    fun Wave2AndroidUsbExclusiveHostPort.claimUac1Lab(key:String,a:Wave2Uac1Topology.Alternate) = claimUac1ForRequest(req(key),a)
    fun lab(m:UsbManager,d:UsbDevice,reg:ProcessUsbReclamationRegistry=ProcessUsbReclamationRegistry.shared) =
        Wave2AndroidUsbExclusiveHostPort(m,d,reg){authorization(d.deviceName)}
    val host=lab(manager,usb)
    expect("identity",host.attached("usb:a"))
    expect("permission",host.hasPermission("usb:a"))
    expect("absent device key",!host.attached("usb:b"))
    expect("claim correct alt",host.claimLab("usb:a",1,1,1,1))
    expect("no kernel detach",!connection.forcedClaim)
    expect("double claim disallowed",!host.claimLab("usb:a",1,1,1,1))
    expect("control available",host.control()!=null)
    expect("file descriptor only on claimed authorized host",host.authorizedFileDescriptor()==41)
    expect("claimed streaming interface exact",host.claimedStreamingInterfaceNumber()==1)
    expect("claimed feedback endpoint exact",host.claimedFeedbackEndpointMatches(0x81,4))
    expect("claimed feedback endpoint wrong width",!host.claimedFeedbackEndpointMatches(0x81,3))
    expect("claimed feedback endpoint wrong address",!host.claimedFeedbackEndpointMatches(0x82,4))
    manager.permission=false
    expect("file descriptor revoked immediately",host.authorizedFileDescriptor()==null)
    expect("interface identity revoked",host.claimedStreamingInterfaceNumber()==null)
    expect("claimed feedback endpoint revoked",!host.claimedFeedbackEndpointMatches(0x81,4))
    manager.permission=true
    host.release()
    expect("release interface",connection.released==2)
    expect("close connection",connection.closed)
    expect("control cleared",host.control()==null)
    expect("fd unavailable after release",host.authorizedFileDescriptor()==null)
    expect("interface identity cleared",host.claimedStreamingInterfaceNumber()==null)
    // Offline characterization digest is checked on the opened handle before any claim.
    run {
        val reg=ProcessUsbReclamationRegistry()
        val c=UsbDeviceConnection();manager.connectionFactory={c}
        val h=Wave2AndroidUsbExclusiveHostPort(manager,usb,reg) { authorization("usb:a").copy(expectedDescriptorSha256="0".repeat(64)) }
        expect("characterization descriptor mismatch rejects",!h.claimLab("usb:a",1,1,1,1))
        expect("mismatch closes without claiming",c.closed && c.released==0 && !c.forcedClaim)
        expect("mismatch leaves no ownership",!reg.hasExclusiveClaim())
        val good=UsbDeviceConnection();manager.connectionFactory={good}
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(good.rawDescriptors!!).joinToString(""){"%02x".format(it.toInt() and 255)}
        val hh=Wave2AndroidUsbExclusiveHostPort(manager,usb,reg){authorization("usb:a").copy(expectedDescriptorSha256=hash)}
        expect("matching exact opened descriptor admitted",hh.claimLab("usb:a",1,1,1,1))
        hh.release();expect("matching characterized handle closes",good.closed && !reg.hasExclusiveClaim())
    }
    val badConnection=UsbDeviceConnection().apply { claimAllowed=false }
    manager.connectionFactory={badConnection}
    expect("failed claim returns false",!host.claimLab("usb:a",1,1,1,1))
    expect("failed claim closes",badConnection.closed)
    val failedAlt=object: UsbDeviceConnection() { override fun setInterface(intf: UsbInterface) = intf.alternateSetting == 0 }
    manager.connectionFactory={failedAlt}
    expect("failed set returns false",!host.claimLab("usb:a",1,1,1,1))
    expect("failed set releases and closes",failedAlt.released==2 && failedAlt.closed)
    expect("endpoint mismatch rejects",!host.claimLab("usb:a",1,1,1,2))
    manager.permission=false
    expect("permission revocation blocks claim",!host.claimLab("usb:a",1,1,1,1))
    expect("no probe without permission",host.inspectWithExistingPermission()==null)
    manager.permission=true
    manager.deviceList=emptyMap()
    expect("detached blocks claim",!host.claimLab("usb:a",1,1,1,1))
    manager.deviceList=mapOf("usb:a" to usb)
    val probeConnection = UsbDeviceConnection().apply {rawDescriptors=byteArrayOf(0,4)}
    manager.connectionFactory={probeConnection}
    expect("explicit descriptor inspection",host.inspectWithExistingPermission()?.valid==false)
    val readRegistry = ProcessUsbReclamationRegistry()
    val readLease = readRegistry.tryAcquire("usb:a", UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)!!
    val blockedScan = Wave2AndroidUsbExclusiveHostPort(manager, usb, readRegistry)
    expect("descriptor scan blocked by exclusive process lease", blockedScan.inspectTopologiesWithExistingPermission()==null)
    expect("blocked scan cannot release exclusive lease", readRegistry.isCurrentOwner(readLease))
    readRegistry.releaseIfOwned(readLease)
    expect("descriptor scan resumes after release", blockedScan.inspectTopologiesWithExistingPermission()!=null)
    expect("probe connection closed",probeConnection.closed)
    val context = object: Context() { override fun getSystemService(name: String): Any? = manager }
    manager.permission=false
    var opened=0
    manager.connectionFactory={opened++;UsbDeviceConnection()}
    val denied = Wave2UsbAuthorizedUac2Scan(context).inspect()
    expect("scan reports no permission", denied.size==1 && !denied.single().hasPermission)
    expect("scan cannot open unpermitted", opened==0)
    manager.permission=true
    manager.connectionFactory={opened++;UsbDeviceConnection().apply {rawDescriptors=byteArrayOf(0,4)}}
    val allowed = Wave2UsbAuthorizedUac2Scan(context).inspect()
    expect("scan checks granted device", allowed.size==1 && allowed.single().hasPermission)
    expect("scan rejects malformed descriptor", allowed.single().note.contains("Topología no validada"))
    expect("scan closes device", opened==1)
    val profileConnection=UsbDeviceConnection()
    manager.connectionFactory={profileConnection}
    val advertised=Wave2UsbAuthorizedUac2Scan(context).inspect().single().exclusiveProfiles.single()
    expect("ordinary scanner exposes actual shared UAC2 PCM profile", advertised.protocol==UacSpecVersion.UAC2 && advertised.validBits==16 && advertised.cadence==Wave2UsbExclusiveProfilePolicy.Cadence.EXPLICIT)
    expect("ordinary scanner only reads descriptor", profileConnection.closed && !profileConnection.forcedClaim && profileConnection.released==0)
    val closeFailure=object:UsbDeviceConnection(){override fun close(){error("test failed close")}}
    manager.connectionFactory={closeFailure};val quarantined=ProcessUsbReclamationRegistry()
    Wave2AndroidUsbExclusiveHostPort(manager,usb,quarantined).inspectTopologiesWithExistingPermission()
    expect("uncertain descriptor handle closure quarantines registry", quarantined.tryAcquire("next",UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)==null)
    val noUsb = object: Context() { override fun getSystemService(name:String):Any?=null }
    expect("no host returns empty list", Wave2UsbAuthorizedUac2Scan(noUsb).inspect().isEmpty())
    val reg = ProcessUsbReclamationRegistry()
    val first = lab(manager, usb, reg)
    val second = lab(manager, usb, reg)
    val order = mutableListOf<String>()
    val tracked = object: UsbDeviceConnection() {
        override fun setInterface(intf: UsbInterface): Boolean { order += "alt${intf.alternateSetting}"; return true }
        override fun releaseInterface(intf: UsbInterface): Boolean { order += "release"; return super.releaseInterface(intf) }
        override fun close() { order += "close"; super.close() }
    }
    var opens = 0
    manager.connectionFactory = { opens++; tracked }
    expect("first process lease", first.claimLab("usb:a",1,1,1,1))
    val gen = first.claimGeneration()!!
    val previousControl = first.control()!!
    expect("second host cannot open", !second.claimLab("usb:a",1,1,1,1) && opens==1)
    first.release()
    expect("pre-ring rollback alt0 then release then close", order == listOf("alt1","alt0","release","release","close"))
    manager.connectionFactory = { UsbDeviceConnection() }
    expect("reclaim after confirmed rollback", first.claimLab("usb:a",1,1,1,1))
    expect("claim generation changes", first.claimGeneration() != gen)
    expect("old generation cannot begin", !first.beginNativeClaim(gen))
    expect("old control revoked", previousControl.transfer(0,0,0,0,ByteArray(1),1) == -1)
    val newGen = first.claimGeneration()!!
    expect("native handoff", first.beginNativeClaim(newGen))
    first.release()
    expect("release defers close and revokes claim", first.claimGeneration()==null && first.authorizedFileDescriptor()==null)
    expect("deferred cleanup blocks second host", !second.claimLab("usb:a",1,1,1,1))
    first.endNativeClaim(newGen,true)
    expect("confirmed native close releases lease", second.claimLab("usb:a",1,1,1,1))
    second.release()
    val brokenRegistry = ProcessUsbReclamationRegistry()
    val broken = lab(manager,usb,brokenRegistry)
    val successor = lab(manager,usb,brokenRegistry)
    val failZero = object: UsbDeviceConnection() { override fun setInterface(intf: UsbInterface) = intf.alternateSetting != 0 }
    manager.connectionFactory={failZero}
    expect("claim before alt0 failure", broken.claimLab("usb:a",1,1,1,1))
    broken.release()
    expect("alt0 failure closes but skips release", failZero.closed && failZero.released==0)
    manager.connectionFactory={UsbDeviceConnection()}
    expect("quarantined registry blocks successor", !successor.claimLab("usb:a",1,1,1,1))
    val uncertainReg = ProcessUsbReclamationRegistry()
    val uncertain = lab(manager,usb,uncertainReg)
    val uncertainConn = UsbDeviceConnection()
    manager.connectionFactory={uncertainConn}
    expect("claim for native failure", uncertain.claimLab("usb:a",1,1,1,1))
    val g = uncertain.claimGeneration()!!
    expect("handoff for native failure", uncertain.beginNativeClaim(g))
    uncertain.endNativeClaim(g,false)
    uncertain.release()
    expect("unconfirmed native closure quarantines", uncertainConn.closed && uncertainConn.released==0 && uncertainReg.currentLease("usb:a")!=null)
    // Combined real production host + production transport with fake Android and JNI edges.
    val joinedRegistry = ProcessUsbReclamationRegistry()
    val joined = lab(manager,usb,joinedRegistry)
    val joinedOrder = mutableListOf<String>()
    val joinedConn = object: UsbDeviceConnection() {
        override fun setInterface(intf: UsbInterface): Boolean { joinedOrder += "alt${intf.alternateSetting}"; return true }
        override fun releaseInterface(intf: UsbInterface): Boolean { joinedOrder += "release"; return super.releaseInterface(intf) }
        override fun close() { joinedOrder += "close"; super.close() }
    }
    val native = object: Wave2UsbFsNativePort {
        override val libraryLoaded = true
        var handle = 7L
        var confirm = true
        override fun observedSpeed(authorizedFd:Int) = 3
        override fun open(authorizedFd:Int,endpointOut:Int,maxPayloadBytes:Int,interfaceNumber:Int):Long {
            check(!joinedConn.closed); joinedOrder += "open"; return handle
        }
        override fun submit(handle:Long,pcm:ByteArray,offset:Int,count:Int) = true
        override fun close(handle:Long) { joinedOrder += "nativeClose" }
        override fun closeConfirmed(handle:Long):Boolean { close(handle); return confirm }
    }
    manager.connectionFactory={joinedConn}
    val transport = Wave2AndroidUsbIsoTransportPort(joined,native)
    expect("combined claim",joined.claimLab("usb:a",1,1,1,1))
    expect("combined native begin",transport.begin("usb:a",1,256,1000,44100,2,2))
    joined.release()
    expect("android fd remains pinned during native ownership", !joinedConn.closed && joined.cleanupOutstanding())
    expect("revocation prevents PCM and closes native",!transport.submit(ByteArray(8),0,8))
    expect("native close before android release and no duplicate alt0", joinedOrder == listOf("alt1","open","nativeClose","release","release","close"))
    expect("joined lease cleared",!joined.cleanupOutstanding())
    val openFailureConn = UsbDeviceConnection()
    manager.connectionFactory={openFailureConn}
    native.handle=0
    // For this separate connection use a JNI fake that refuses open without submitting any URB.
    val refusal = object: Wave2UsbFsNativePort by native {
        override fun open(authorizedFd:Int,endpointOut:Int,maxPayloadBytes:Int,interfaceNumber:Int)=0L
    }
    expect("claim before failed native open",joined.claimLab("usb:a",1,1,1,1))
    expect("failed native open returns false",!Wave2AndroidUsbIsoTransportPort(joined,refusal).begin("usb:a",1,256,1000,44100,2,2))
    joined.release()
    expect("failed open rolls back through android",openFailureConn.closed && openFailureConn.released==2 && !joined.cleanupOutstanding())
    val uac1 = UsbDevice("usb:uac1",6,100,201,listOf(UsbConfiguration(1,listOf(
        UsbInterface(0,0,interfaceSubclass=1,interfaceProtocol=0), UsbInterface(1,0,interfaceProtocol=0), UsbInterface(1,1,interfaceProtocol=0,endpoints=listOf(
            UsbEndpoint(1,0,1,0x05,200),UsbEndpoint(0x81,0x80,1,0x11,3)))))))
    val rawUac1=uac1FixtureForTest(async=true)
    val uac1Alt=Wave2Uac1Topology.inspect(rawUac1).alternates.single()
    val uac1Conn=UsbDeviceConnection().apply { rawDescriptors=rawUac1 }
    manager.deviceList=mapOf("usb:uac1" to uac1);manager.connectionFactory={uac1Conn}
    val uac1Host=lab(manager,uac1,ProcessUsbReclamationRegistry())
    expect("UAC2 cannot claim UAC1",!uac1Host.claimLab("usb:uac1",1,1,1,1))
    expect("UAC1 raw claim denied",!uac1Host.claimUac1("usb:uac1",uac1Alt))
    expect("UAC1 claims matching protocol",uac1Host.claimUac1Lab("usb:uac1",uac1Alt))
    expect("UAC1 feedback width",uac1Host.claimedFeedbackEndpointMatches(0x81,3) && !uac1Host.claimedFeedbackEndpointMatches(0x81,4))
    uac1Host.release()
    expect("UAC1 release",uac1Conn.closed && uac1Conn.released==1 && !uac1Host.cleanupOutstanding())
    expect("UAC1 descriptor probe gated by permission",run { manager.permission=false;uac1Host.inspectUac1WithExistingPermission()==null })
    manager.permission=true
    val changedDescriptor=UsbDeviceConnection().apply { rawDescriptors=uac1FixtureForTest(async=false) }
    manager.connectionFactory={changedDescriptor}
    expect("changed descriptor rejected on same handle",!uac1Host.claimUac1Lab("usb:uac1",uac1Alt) && changedDescriptor.closed)
    for (sync in 2..3) {
        val raw=uac1FixtureForTest(async=false,sync=sync)
        val alt=Wave2Uac1Topology.inspect(raw).alternates.single()
        val d=UsbDevice("usb:fixed",7,100,202,listOf(UsbConfiguration(1,listOf(
            UsbInterface(1,0,interfaceProtocol=0),UsbInterface(1,1,interfaceProtocol=0,endpoints=listOf(
                UsbEndpoint(1,0,1,1 or (sync shl 2),200)))))))
        val con=UsbDeviceConnection().apply { rawDescriptors=raw }
        val m=UsbManager().apply { deviceList=mapOf(d.deviceName to d);connectionFactory={con} }
        val h=lab(m,d,ProcessUsbReclamationRegistry())
        expect("fixed UAC1 sync $sync exact claim",h.claimUac1Lab(d.deviceName,alt) && !con.forcedClaim)
        expect("fixed UAC1 has no feedback endpoint",!h.claimedFeedbackEndpointMatches(0x81,3))
        h.release();expect("fixed UAC1 released",con.closed && !h.cleanupOutstanding())
    }
    val probe1=UsbDeviceConnection().apply { rawDescriptors=uac1FixtureForTest(async=true, feature=true) }
    manager.connectionFactory={probe1}
    val one=Wave2UsbAuthorizedUac2Scan(context).inspect().single()
    expect("single handle UAC1 diagnostic",one.declaredUac1 && one.uac1PcmAlternates==1 && !one.declaredUac2 && probe1.closed)
    expect("UAC1 descriptor master controls",one.uac1MasterVolumeAlternates==1 && one.uac1MasterMuteAlternates==1)
    // Passive inspection never claims AudioControl, including GET_CUR.
    run {
        var opened=0
        manager.connectionFactory={opened++;error("passive volume probe must not open")}
        expect("passive UAC read denied without claim",Wave2AndroidUsbExclusiveHostPort(manager,uac1,ProcessUsbReclamationRegistry()).inspectMasterVolumeWithExistingPermission{true}==null&&opened==0)
    }
    run {
        val raw=uac2HostFixture();val split=9+9+9+8+17
        fun d(vararg x:Int)=ByteArray(x.size){x[it].toByte()}
        val desc=raw.copyOfRange(0,split)+d(18,36,6,5,3,15,0,0,0,0,0,0,0,0,0,0,0,0)+d(12,36,3,6,1,3,0,5,4,0,0,0)+raw.copyOfRange(split,raw.size)
        val topo=Wave2Uac2Topology.inspect(desc);val alt=topo.alternates.single();val target=topo.masterVolumeByTerminal[alt.terminalLink]!!
        val order=mutableListOf<String>();var denyAc=false;var short=false;var cfg=1;var readRaw=-10240;var calls=0
        var readHook: (() -> Unit)? = null
        fun conn()=object:UsbDeviceConnection(){
            init{rawDescriptors=desc}
            override fun claimInterface(intf:UsbInterface,force:Boolean):Boolean { order+="claim${intf.id}:$force";return !(denyAc&&intf.id==0) }
            override fun releaseInterface(intf:UsbInterface):Boolean {order+="release${intf.id}";return super.releaseInterface(intf)}
            override fun controlTransfer(requestType:Int,request:Int,value:Int,index:Int,buffer:ByteArray,length:Int,timeout:Int):Int {
                calls++; readHook?.invoke(); if(requestType==0x80){buffer[0]=cfg.toByte();return 1}
                check(requestType==0xA1&&request==1&&value==0x200&&index==0x500&&length==2&&timeout==100)
                buffer[0]=readRaw.toByte();buffer[1]=(readRaw shr 8).toByte();return if(short)1 else 2
            }
        }
        manager.deviceList=mapOf("usb:a" to usb);var c=conn();manager.connectionFactory={c};val h=lab(manager,usb,ProcessUsbReclamationRegistry());fun claim()=h.claimUac2ForRequest(req("usb:a"),topo,alt)
        denyAc=true;expect("busy AC fails before streaming claim",!claim()&&c.closed&&order==listOf("claim0:false"))
        denyAc=false;c=conn();order.clear();expect("explicit AC then streaming non-forced",claim()&&order==listOf("claim0:false","claim1:false"))
        val gen=h.claimGeneration()!!
        expect("wrong entity rejected before read",h.readClaimedMasterVolume(target.copy(featureId=6),gen)==null&&calls==0)
        expect("wrong interface request rejected",h.control()!!.transfer(0xA1,1,0x200,0x501,ByteArray(2),100)==-1&&calls==0)
        expect("claimed readback exact",h.readClaimedMasterVolume(target,gen)?.rawQ88==-10240&&calls==4)
        cfg=2;expect("active configuration mismatch",h.readClaimedMasterVolume(target,gen)==null);cfg=1
        short=true;expect("short transfer rejected",h.readClaimedMasterVolume(target,gen)==null);short=false
        readRaw=-32768;expect("silence observed separately",h.readClaimedMasterVolume(target,gen)?.db==Double.NEGATIVE_INFINITY)
        val entered=java.util.concurrent.CountDownLatch(1);val unblock=java.util.concurrent.CountDownLatch(1)
        readHook={entered.countDown();check(unblock.await(5,java.util.concurrent.TimeUnit.SECONDS))}
        val result=java.util.concurrent.atomic.AtomicReference<Wave2AndroidUsbExclusiveHostPort.MasterVolumeReadback?>(null)
        val worker=Thread{result.set(h.readClaimedMasterVolume(target,gen))};worker.start()
        expect("monitor reached slow IO",entered.await(5,java.util.concurrent.TimeUnit.SECONDS))
        val checked=java.util.concurrent.CountDownLatch(1)
        val verifier=Thread{check(h.claimGeneration()==gen);check(h.control()!!.transfer(0xA1,1,0x200,0x500,ByteArray(2),100)==-1);h.release();checked.countDown()};verifier.start()
        val nonblocking=checked.await(1,java.util.concurrent.TimeUnit.SECONDS)
        val deferred=!c.closed&&h.claimGeneration()==null
        unblock.countDown();worker.join(5000);verifier.join(5000)
        expect("monitor does not block host authority or release request",nonblocking)
        expect("release defers close while IO in flight",deferred)
        expect("revoked monitor result rejected",!worker.isAlive&&result.get()==null)
        expect("release AC after stream",order.takeLast(2)==listOf("release1","release0")&&c.closed&&!h.cleanupOutstanding())
        expect("old generation read rejected",h.readClaimedMasterVolume(target,gen)==null)
    }
    run {
        val raw=uac2HostFixture();val split=9+9+9+8+17
        fun d(vararg x:Int)=ByteArray(x.size){x[it].toByte()}
        val desc=raw.copyOfRange(0,split)+d(18,36,6,5,3,3,0,0,0,12,0,0,0,12,0,0,0,0)+d(12,36,3,6,1,3,0,5,4,0,0,0)+raw.copyOfRange(split,raw.size)
        val topo=Wave2Uac2Topology.inspect(desc);val alt=topo.alternates.single();val target=topo.masterVolumeByTerminal.getValue(alt.terminalLink)
        val values=mutableListOf(-10240,-10240); val requests=mutableListOf<Int>()
        val c=object:UsbDeviceConnection(){
            init{rawDescriptors=desc}
            override fun controlTransfer(requestType:Int,request:Int,value:Int,index:Int,buffer:ByteArray,length:Int,timeout:Int):Int {
                if(requestType==0x80){buffer[0]=1;return 1}
                check(requestType==0xA1&&request==1&&index==0x500&&length==2&&timeout==75)
                requests+=value
                val v=values[(value and 255)-1];buffer[0]=v.toByte();buffer[1]=(v shr 8).toByte();return 2
            }
        }
        manager.deviceList=mapOf("usb:a" to usb);manager.connectionFactory={c};val h=lab(manager,usb,ProcessUsbReclamationRegistry())
        expect("stereo target claimed",target.stereoChannels&&h.claimUac2ForRequest(req("usb:a"),topo,alt))
        val gen=h.claimGeneration()!!
        expect("stereo register both channels twice",h.readClaimedMasterVolume(target,gen)?.rawQ88==-10240&&requests==listOf(0x201,0x202,0x201,0x202))
        values[1]=-10239
        expect("stereo imbalance not credited",h.readClaimedMasterVolume(target,gen)==null)
        values[0]=-32768;values[1]=-32768
        expect("stereo silence preserved",h.readClaimedMasterVolume(target,gen)?.rawQ88==-32768)
        expect("master substitution rejected",h.readClaimedMasterVolume(target.copy(stereoChannels=false),gen)==null)
        h.release();expect("stereo AC released",c.closed&&!h.cleanupOutstanding())
    }
    manager.deviceList=mapOf("usb:a" to usb)
    val ar=ProcessUsbReclamationRegistry();var auth:UsbLabClaimAuthorization?=authorization("usb:a")
    var newOpens=0;manager.connectionFactory={newOpens++;UsbDeviceConnection()}
    val blocked=Wave2AndroidUsbExclusiveHostPort(manager,usb,ar)
    expect("default host cannot claim even with USB permission",!blocked.claimLab("usb:a",1,1,1,1)&&newOpens==0)
    val gate=Wave2AndroidUsbExclusiveHostPort(manager,usb,ar){auth}
    val approved=auth!!
    expect("preflight is pure",Wave2UsbExclusiveArbitrationPolicy.preflightTier1Takeover(approved.request).lease==null&&ar.currentLease("usb:a")==null)
    for (denied in listOf(approved.copy(request=approved.request.copy(usbExclusiveFeatureFlagEnabled=false)),approved.copy(request=approved.request.copy(hasPendingHandoff=true)),approved.copy(request=approved.request.copy(anyLocalDspActive=true)),approved.copy(request=approved.request.copy(deviceKey="wrong")),approved.copy(consentRevision=0))) {
        auth=denied;expect("ineligible authorization rejects before open",!gate.claimLab("usb:a",1,1,1,1)&&newOpens==0)
    }
    auth=approved
    val hal=ar.tryAcquire("hal:9",UsbAudioOutputTier.TIER_2_ANDROID14_HAL_BIT_PERFECT)!!
    expect("HAL owner blocks actual claim before open",!gate.claimLab("usb:a",1,1,1,1)&&newOpens==0);ar.releaseIfOwned(hal)
    val lostOpen=UsbDeviceConnection();manager.connectionFactory={auth=approved.copy(queueEpoch=2);lostOpen}
    expect("handoff during open rolls back before claim",!gate.claimLab("usb:a",1,1,1,1)&&lostOpen.closed&&lostOpen.released==0&&ar.currentLease("usb:a")==null)
    auth=approved
    val lostAlt=object:UsbDeviceConnection(){override fun setInterface(intf:UsbInterface):Boolean{if(intf.alternateSetting!=0)auth=approved.copy(routeGeneration=3);return true}}
    manager.connectionFactory={lostAlt}
    expect("handoff during alt selection rolls back",!gate.claimLab("usb:a",1,1,1,1)&&lostAlt.closed&&lostAlt.released==2&&ar.currentLease("usb:a")==null)
    auth=approved;manager.connectionFactory={UsbDeviceConnection()}
    expect("one lease after preflight",gate.claimLab("usb:a",1,1,1,1)&&ar.currentLease("usb:a")!=null)
    auth=approved.copy(ownerRevision=4)
    expect("authority change revokes FD and generation",gate.authorizedFileDescriptor()==null&&gate.claimGeneration()==null)
    auth=approved
    expect("old authorization cannot revive claim",gate.authorizedFileDescriptor()==null)
    gate.release();expect("rollback releases sole lease",!gate.cleanupOutstanding()&&ar.currentLease("usb:a")==null)
    auth=approved.copy(consentRevision=2);expect("new explicit authorization can claim after clean teardown",gate.claimLab("usb:a",1,1,1,1));gate.release()
    val exact=Wave2UsbExclusiveRequest("usb:a",1,true,true,96000,2,3,24,125)
    val exactAuth=approved.copy(pcm=UsbLabPcmSpec(96000,3,24,125))
    val exactTopology=Wave2Uac2Topology.inspect(uac2HostFixture(3,24))
    val exactAlt=exactTopology.alternates.single()
    manager.connectionFactory={newOpens++;UsbDeviceConnection().apply { rawDescriptors=uac2HostFixture(3,24) }};val baseline=newOpens
    auth=approved.copy(pcm=null);expect("engine cannot use incomplete authorization",!gate.claimUac2ForRequest(exact,exactTopology,exactAlt)&&newOpens==baseline)
    auth=exactAuth
    expect("raw claim cannot bypass request binding",!gate.claim("usb:a",1,1,1,1)&&newOpens==baseline)
    for (wrong in listOf(exact.copy(queueEpoch=2),exact.copy(sampleRateHz=48000),exact.copy(validBits=16),
        exact.copy(subslotBytes=4),exact.copy(serviceIntervalMicros=1000),exact.copy(channels=1),exact.copy(userConsented=false))) {
        expect("engine contract mismatch rejects before open",!gate.claimUac2ForRequest(wrong,exactTopology,exactAlt)&&newOpens==baseline)
    }
    expect("engine contract exact claim",gate.claimUac2ForRequest(exact,exactTopology,exactAlt)&&newOpens==baseline+1)
    manager.permission=false;expect("permission loss revokes claim",gate.authorizedFileDescriptor()==null)
    manager.permission=true;expect("permission restoration cannot revive old claim",gate.authorizedFileDescriptor()==null)
    gate.release();expect("exact claim cleanup",!gate.cleanupOutstanding())
    auth=approved
    val stale=UsbDeviceConnection().apply { rawDescriptors=uac2HostFixture(clock=7) }
    manager.connectionFactory={stale}
    expect("UAC2 stale clock rejected before claim",!gate.claimLab("usb:a",1,1,1,1)&&stale.closed&&stale.released==0&&!gate.cleanupOutstanding())
    val missing=UsbDeviceConnection().apply { rawDescriptors=null }
    manager.connectionFactory={missing}
    expect("UAC2 missing live descriptor rejected",!gate.claimLab("usb:a",1,1,1,1)&&missing.closed)
    expect("UAC2 unbound request forbidden",!gate.claimForRequest(req("usb:a"),1,1,1,1))
    val removed=object:UsbDeviceConnection(){override fun releaseInterface(intf:UsbInterface)=false}
    manager.connectionFactory={removed}
    expect("claim before clean detach",gate.claimLab("usb:a",1,1,1,1))
    val detachGen=gate.claimGeneration()!!;expect("handoff before detach",gate.beginNativeClaim(detachGen))
    manager.deviceList=emptyMap();gate.endNativeClaim(detachGen,true);gate.release()
    expect("confirmed native drain and absent USB releases lease",removed.closed&&!gate.cleanupOutstanding())
    manager.deviceList=mapOf("usb:a" to usb)
    run {
        fun d(vararg x:Int)=ByteArray(x.size){x[it].toByte()}
        val raw=uac2HostFixture();val prefix=9+9+9+8+17
        // Replace OUT alternate endpoint count and strip explicit endpoint; add explicit implicit DATA IN.
        val suffix=raw.copyOfRange(prefix,raw.size-7);suffix[9+4]=1
        val fixture=raw.copyOfRange(0,prefix)+d(12,36,3,9,1,1,0,8,4,0,0,0)+suffix+
            d(9,4,2,0,0,1,2,32,0)+d(9,4,2,1,1,1,2,32,0)+d(16,36,1,9,0,1,1,0,0,0,2,3,0,0,0,0)+
            d(6,36,2,1,2,16)+d(7,5,0x82,0x25,0,1,1)
        val tt=Wave2Uac2Topology.inspect(fixture);val aa=tt.alternates.single()
        expect("implicit topology fixture",aa.implicitFeedback?.interfaceNumber==2)
        val dev=UsbDevice("usb:i",6,100,201,listOf(UsbConfiguration(1,listOf(UsbInterface(0,0,interfaceSubclass=1), UsbInterface(1,0),
            UsbInterface(1,1,endpoints=listOf(UsbEndpoint(1,0,1,5,256))),UsbInterface(2,0),
            UsbInterface(2,1,endpoints=listOf(UsbEndpoint(0x82,128,1,0x25,256)))))))
        var authI=authorization("usb:i")
        val order=mutableListOf<String>();var denyIn=false
        fun connection()=object:UsbDeviceConnection(){
            init{rawDescriptors=fixture}
            override fun claimInterface(intf:UsbInterface,force:Boolean):Boolean { order+="claim${intf.id}:$force";return !(denyIn&&intf.id==2) }
            override fun setInterface(intf:UsbInterface):Boolean {order+="alt${intf.id}:${intf.alternateSetting}";return true}
            override fun releaseInterface(intf:UsbInterface):Boolean {order+="release${intf.id}";return super.releaseInterface(intf)}
        }
        var conn=connection();var opens=0
        val mm=UsbManager().apply{deviceList=mapOf(dev.deviceName to dev);connectionFactory={opens++;conn}}
        val hh=Wave2AndroidUsbExclusiveHostPort(mm,dev,ProcessUsbReclamationRegistry()){authI}
        fun claim()=hh.claimUac2ForRequest(req(dev.deviceName),tt,aa)
        expect("implicit capture explicit opt in required",!claim()&&opens==0)
        authI=authI.copy(allowImplicitFeedbackCapture=true)
        expect("dual interface no force",claim()&&order.containsAll(listOf("claim1:false","claim2:false","alt2:1","alt1:1")))
        expect("live claim exposes exact spec",hh.claimedImplicitCadence()==Wave2UsbImplicitCadenceSpec(2,0x82,256,4,44100,1000))
        val gen=hh.claimGeneration()!!
        expect("native handoff",hh.beginNativeClaim(gen));hh.release()
        expect("no interface release before native ack",conn.released==0&&!conn.closed)
        hh.endNativeClaim(gen,true)
        expect("dual release after native ack",conn.released==3&&conn.closed&&!hh.cleanupOutstanding()&&order.contains("alt2:0"))
        conn=connection();order.clear();denyIn=true
        expect("second claim failure rolls back first",!claim()&&conn.released==2&&conn.closed&&!hh.cleanupOutstanding())
        denyIn=false;conn=connection();order.clear()
        expect("reclaim after dual rollback",claim())
        authI=authI.copy(allowImplicitFeedbackCapture=false)
        expect("capture consent withdrawal revokes proof",hh.claimedImplicitCadence()==null)
        hh.release();expect("dual release without native arm",conn.released==3&&!hh.cleanupOutstanding())
    }
    println("MEGA_WAVE_USB_ANDROID_HOST_STUB_JVM=$count/$count")
}
