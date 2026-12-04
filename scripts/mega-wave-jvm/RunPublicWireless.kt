package org.michimusic.player.wave2

fun main() {
    var count=0
    fun test(name:String, block:()->Unit) { block(); count++; println("PASS $name") }
    val c=Wave2WirelessDiagnosticsCoordinator()
    val a=WirelessTransportKind.BLUETOOTH_A2DP
    val le=WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET
    fun sample(api:Int=35,local:Boolean=true,transport:WirelessTransportKind=a,generation:Long=3,permission:Boolean=true)=
        c.observePublicRoute(api,local,transport,generation,permission)
    fun unknown(s:WirelessDiagnosticsSnapshot) {
        check(s.codecLabel=="DESCONOCIDO" && s.negotiatedSampleRateHz==null && s.negotiatedBitsPerSample==null && s.frameDurationUs==null && s.octetsPerFrame==null && s.ldacQualityNote==null && !s.canClaimLosslessBadge && !s.timestampIsPhysicalNegotiationTime && !s.playbackBlockedByPermission)
    }
    test("A2DP route only") { val s=sample(); unknown(s); check(s.transportKind==a && s.routeGeneration==3L && s.state==WirelessDiagnosticsState.UNAVAILABLE_NO_EVENT_NON_STICKY) }
    test("LE headset") { val s=sample(transport=le); unknown(s); check(s.transportKind==le) }
    test("LE speaker") { val s=sample(transport=WirelessTransportKind.BLUETOOTH_LE_AUDIO_SPEAKER); unknown(s); check(s.transportKind==WirelessTransportKind.BLUETOOTH_LE_AUDIO_SPEAKER) }
    test("LE broadcast") { val s=sample(transport=WirelessTransportKind.BLUETOOTH_LE_AUDIO_BROADCAST); unknown(s); check(s.transportKind==WirelessTransportKind.BLUETOOTH_LE_AUDIO_BROADCAST) }
    test("no local authority") { val s=sample(local=false); unknown(s); check(s.state==WirelessDiagnosticsState.INACTIVE_OR_NOT_BLUETOOTH && s.routeGeneration==0L) }
    test("unconfirmed generation") { val s=sample(generation=0); unknown(s); check(s.state==WirelessDiagnosticsState.INACTIVE_OR_NOT_BLUETOOTH) }
    test("detached") { val s=sample(transport=WirelessTransportKind.NONE); unknown(s); check(s.state==WirelessDiagnosticsState.INACTIVE_OR_NOT_BLUETOOTH) }
    test("API32") { val s=sample(api=32); unknown(s); check(s.state==WirelessDiagnosticsState.UNSUPPORTED_BELOW_API_33) }
    test("API33 permission absent") { val s=sample(api=33,permission=false); unknown(s); check(s.state==WirelessDiagnosticsState.PERMISSION_NOT_GRANTED) }
    test("API36 unknown simultaneous routes") { val s=sample(api=36); unknown(s); check(s.state==WirelessDiagnosticsState.MULTI_ROUTE_UNVERIFIABLE_API36) }
    test("previous codec never migrates to route-only report") {
        c.onRouteChanged(a,3,1); c.snapshot(35,true); c.onA2dpBroadcastReceived(BtPublicBroadcastSample(3,4,null,96000,24,1003))
        check(c.snapshot(35,true).codecLabel!="DESCONOCIDO")
        unknown(sample()); unknown(sample(transport=le,generation=4))
    }
    test("LE event is cleared even at same generation") {
        c.onRouteChanged(le,4,1); c.snapshot(35,true); c.onLeAudioBroadcastReceived(BtLeAudioPublicSample(4,"LC3",128,1,10000,120,2))
        check(c.snapshot(35,true).codecLabel=="LC3"); unknown(sample(transport=le,generation=4))
    }
    test("denied permission does not survive new granted observation") { unknown(sample(permission=false)); val s=sample(); unknown(s); check(s.state==WirelessDiagnosticsState.UNAVAILABLE_NO_EVENT_NON_STICKY) }
    test("owner loss then return clears all facts") { unknown(sample(local=false)); unknown(sample(generation=5)) }
    test("API36 verified single route still has unknown codec") {
        val result = c.observePublicRoute(36, true, a, 5, true, api36SingleRouteObserved = true)
        unknown(result); check(result.state == WirelessDiagnosticsState.UNAVAILABLE_NO_EVENT_NON_STICKY)
        check(sample(api=36).state == WirelessDiagnosticsState.MULTI_ROUTE_UNVERIFIABLE_API36)
    }
    test("profile address must be exact and not a redacted placeholder") {
        val p=Wave2PublicBluetoothProfileEvidence
        check(p.sameAddress("A1:B2:C3:D4:E5:F6", "a1:b2:c3:d4:e5:f6"))
        check(!p.sameAddress("A1:B2:C3:D4:E5:F6", "A1:B2:C3:D4:E5:F7"))
        for (bad in listOf(null,"","02:00:00:00:00:00","00:00:00:00:00:00","FF:FF:FF:FF:FF:FF","LE group")) check(!p.sameAddress(bad,bad))
    }
    test("profile event freshness is bounded and monotonic") {
        val p=Wave2PublicBluetoothProfileEvidence
        check(p.fresh(100,5100)); check(!p.fresh(100,5101)); check(!p.fresh(100,99)); check(!p.fresh(-1,0))
        check(!p.fresh(0,Long.MAX_VALUE))
    }
    test("profile read includes final route and permission checks in its deadline") {
        val p=Wave2PublicBluetoothProfileEvidence
        check(p.queryCurrent(0,2000)); check(!p.queryCurrent(0,2001)); check(!p.queryCurrent(5,4)); check(!p.queryCurrent(-1,0)); check(!p.queryCurrent(0,Long.MAX_VALUE))
    }
    test("public profile activity never claims Michi playback or codec") {
        val p=Wave2PublicBluetoothProfileEvidence
        check(p.label(Wave2PublicBluetoothProfileEvidence.Event.PROFILE_PLAYING).contains("no playout de Michi"))
        unknown(sample())
    }
    println("PUBLIC_WIRELESS=$count/$count PASS")
}
