package org.michimusic.mobile.playback

import org.michimusic.player.wave2.Wave2StageOwnerFence
import org.michimusic.mobile.playback.SignalTruthDspStageProjection as P
fun main() {
    var count=0
    fun test(label:String,f:()->Unit){f();count++;println("PASS DSP graph $label")}
    val base=P.Context(1,"service",2,"queue","track","",3,4,5,6,7,"DSP",8)
    val request=P.Requests("DSP","TRACK",true,true,96000,true,true)
    val gain=P.Gain(32,.75f,0,false,"TRACK",true)
    val facts=P.Facts(gain,P.Mode("DSP",false,gain),P.Peq(32,3f,true),P.Crossfeed(32,.15,true),
        P.Src(64,48000,96000,"PCM24",0),P.Quantization(64,24,true,0),64,-3f)
    fun project(before:P.Context?=base,after:P.Context?=base,r:P.Requests=request,f:P.Facts=facts)=P.project(before,after,r,f)
    test("all independent software receipts, Android effects configured only") {val r=project();check(r.size==8&&r.count{it.state==P.State.OBSERVED}==7);check(r.last().state==P.State.CONFIGURED)}
    test("no propagated observation from only gain") { val r=project(f=P.Facts(gain=gain));check(r.count{it.state==P.State.OBSERVED}==1) }
    test("missing context rejected") {check(project(before=null).isEmpty())}
    test("same-song repeat invalidated") {check(project(after=base.copy(mediaEpoch=3)).isEmpty())}
    test("queue row changes invalidated") {check(project(after=base.copy(queueId="other")).isEmpty())}
    test("different library invalidated") {check(project(after=base.copy(sourceId="other")).isEmpty())}
    test("handoff invalidated") {check(project(after=base.copy(ownerRevision=2)).isEmpty())}
    test("route and AudioTrack change invalidated") {check(project(after=base.copy(routeGeneration=4)).isEmpty());check(project(after=base.copy(audioTrackGeneration=9)).isEmpty())}
    test("profile revision change invalidated") {check(project(after=base.copy(profileRevision=7)).isEmpty())}
    test("effective mode requires settled matching gain") { val r=project(f=facts.copy(gain=gain.copy(rampFrames=1)));check(r.first().state==P.State.CONFIGURED) }
    test("transparent bypass requires unity") {val r=request.copy(mode="TRANSPARENT");val b=base.copy(mode="TRANSPARENT");val g=gain.copy(bypassed=true);check(project(b,b,r,facts.copy(gain=g,mode=P.Mode("TRANSPARENT",true,g))).first().state==P.State.CONFIGURED);val unity=g.copy(gain=1f);check(project(b,b,r,facts.copy(gain=unity,mode=P.Mode("TRANSPARENT",true,unity))).first().state==P.State.OBSERVED)}
    test("wrong SRC rate and dither configuration rejected independently") {val r=project(r=request.copy(srcHz=44100,dither=false));check(r[4].state==P.State.CONFIGURED&&r[5].state==P.State.CONFIGURED)}
    test("invalid nonfinite and negative stats fail closed") {val r=project(f=facts.copy(gain=gain.copy(gain=Float.NaN),peq=P.Peq(0,Float.NaN,false),postDspPeak=Float.NaN));check(r[1].state==P.State.CONFIGURED&&r[2].state==P.State.CONFIGURED&&r[6].state==P.State.UNKNOWN)}
    test("PCM32 rounding evidence without TPDF") {val r=project(f=facts.copy(quantization=P.Quantization(64,32,false,2)));check(r[5].state==P.State.OBSERVED&&r[5].detail.contains("sin TPDF")&&r[5].detail.contains("2 saturadas"))}
    test("PCM32 saturation labelled; no fake 32-bit TPDF") {val r=project(f=facts.copy(src=P.Src(64,48000,96000,"PCM32",2),quantization=P.Quantization(64,32,true,0)));check(r[4].detail.contains("2 saturadas")&&r[5].state==P.State.CONFIGURED)}
    var clock=0L;val fence=Wave2StageOwnerFence{clock};val first=Wave2StageOwnerFence.Owner(1,"service",2,3,4,5,"DSP");var live:Wave2StageOwnerFence.Owner?=first
    fun publish(rev:Long=1){fence.publish(fence.capture(),rev,32,0,.75f)}
    test("fresh producer proof and accumulation") {fence.attach{live};publish();publish();check(fence.current(first,1)?.frames==64L)}
    test("old route and new occurrence cannot reuse proof") {live=first.copy(mediaEpoch=3);check(fence.current(first,1)==null);publish();check(fence.current(live!!,1)?.frames==32L)}
    test("revocation during buffer prevents publication") {live=first;val token=fence.capture();live=first.copy(routeGeneration=7);fence.publish(token,1,32,0,.75f);check(fence.current(live!!,1)==null)}
    test("stale old service callback rejected") {live=first;val token=fence.capture();fence.attach{live};fence.publish(token,1,32,0,.75f);check(fence.current(first,1)==null)}
    test("configuration revisions independently counted") {publish(1);publish(2);check(fence.current(first,1)==null&&fence.current(first,2)?.frames==32L)}
    test("clock expiry and rollback") {clock=5;publish();clock=3_000_000_006;check(fence.current(first,1)==null);clock=4;check(fence.current(first,1)==null);clock=7}
    test("invalid gain or empty frames never observed") {fence.publish(fence.capture(),1,0,0,.75f);check(fence.current(first,1)==null);fence.publish(fence.capture(),1,32,0,Float.NaN);check(fence.current(first,1)==null)}
    test("invalidate and no owner") {publish();fence.invalidate();check(fence.current(first,1)==null);live=null;publish();check(fence.current(first,1)==null)}
    println("DSP_STAGE_GRAPH $count/$count PASS")
}
