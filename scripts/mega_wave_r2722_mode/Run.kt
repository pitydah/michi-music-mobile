package org.michimusic.player
import android.content.Context
import android.media.AudioDeviceInfo
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.michimusic.core.models.AudioProcessingMode
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
private var passed = 0
private fun checkCase(name: String, body: () -> Unit) { body(); passed++; println("PASS $name") }
private class Fixture(val encoding: Int = C.ENCODING_PCM_16BIT) {
    val context = Context(); val usb = UsbDacManager(); val fx = MichiAudioEffects()
    val p = ReplayGainAudioProcessor().apply {
        configure(AudioProcessor.AudioFormat(48000,2,encoding)); flush()
        onSongChanged(Track(-6f,-10f)); configure(ReplayGainMode.TRACK, ReplayGainPreAmp())
    }
    val manager = AudioModeManager(context,fx,p,usb)
    fun buffer(frames: Int = 480) {
        val width = when(encoding) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; else -> 4 }
        p.queueInput(ByteBuffer.allocate(frames*2*width).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(frames*2) { when(encoding) { C.ENCODING_PCM_16BIT -> putShort(16000); C.ENCODING_PCM_24BIT -> { put(0); put(0); put(64) }; C.ENCODING_PCM_32BIT -> putInt(1073741824); else -> putFloat(.5f) } }; flip()
        })
    }
    fun read(t: AudioModeManager.ModeWriteReceipt) = manager.currentModeReadback(t,p)
}
fun main() {
    for (enc in listOf(C.ENCODING_PCM_16BIT,C.ENCODING_PCM_24BIT,C.ENCODING_PCM_32BIT,C.ENCODING_PCM_FLOAT)) {
        checkCase("$enc: new transparent mode waits for fresh settled unity PCM") {
            val f=Fixture(enc); f.buffer(); val t=f.manager.setModeWithReadback(AudioProcessingMode.TRANSPARENT)!!
            check(f.fx.isBypassedByMode && f.p.isBypassed && f.read(t)==null)
            f.buffer(100); check(f.read(t)==null); f.buffer(380); val r=f.read(t)!!; check(r.bypassed && r.renderedGain==1f && r.revision==t.revision)
        }
        checkCase("$enc: DSP and asynchronous preamp update") {
            val f=Fixture(enc); f.manager.setMode(AudioProcessingMode.TRANSPARENT); f.buffer(); val t=f.manager.setModeWithReadback(AudioProcessingMode.DSP)!!
            f.p.setDspPreampDb(-3f); check(f.read(t)==null); f.buffer(); check(f.read(t)?.bypassed==false && !f.fx.isBypassedByMode)
        }
    }
    checkCase("AUTO detected USB is not observed USB") { val f=Fixture();f.usb.routeStatus.value=AudioRouteStatus.Detected(ModeDevice(AudioDeviceInfo.TYPE_USB_DEVICE));val t=f.manager.setModeWithReadback(AudioProcessingMode.AUTO)!!;check(!t.expectedBypass);f.buffer();check(f.read(t)!=null) }
    checkCase("AUTO USB bypass and lost route") { val f=Fixture();f.usb.routeStatus.value=AudioRouteStatus.Confirmed(ModeDevice(AudioDeviceInfo.TYPE_USB_DEVICE));val t=f.manager.setModeWithReadback(AudioProcessingMode.AUTO)!!;check(t.expectedBypass);f.buffer();check(f.read(t)!=null);f.usb.routeStatus.value=AudioRouteStatus.NoDevice;check(f.read(t)==null);f.manager.applyMode(AudioProcessingMode.AUTO);f.usb.routeStatus.value=AudioRouteStatus.Confirmed(ModeDevice(AudioDeviceInfo.TYPE_USB_DEVICE));f.manager.applyMode(AudioProcessingMode.AUTO);f.buffer();check(f.read(t)==null) }
    checkCase("same target new mode revokes earlier proof") { val f=Fixture();val a=f.manager.setModeWithReadback(AudioProcessingMode.DSP)!!;f.buffer();check(f.read(a)!=null);val b=f.manager.setModeWithReadback(AudioProcessingMode.AUTO)!!;check(f.read(a)==null && f.read(b)==null);f.buffer();check(f.read(b)!=null) }
    checkCase("stale route collector cannot undo mode") { val f=Fixture();val t=f.manager.setModeWithReadback(AudioProcessingMode.TRANSPARENT)!!;f.manager.applyMode(AudioProcessingMode.DSP);f.buffer();check(f.read(t)?.bypassed==true) }
    checkCase("repeated route publication retains receipt") { val f=Fixture();val t=f.manager.setModeWithReadback(AudioProcessingMode.DSP)!!;f.buffer();f.manager.applyMode(AudioProcessingMode.DSP);check(f.read(t)!=null) }
    checkCase("pause and flush revoke permanently") { val f=Fixture();val t=f.manager.setModeWithReadback(AudioProcessingMode.DSP)!!;f.buffer();f.p.invalidateRenderEvidence();f.buffer();check(f.read(t)==null);val u=f.manager.setModeWithReadback(AudioProcessingMode.AUTO)!!;f.p.flush();f.buffer();check(f.read(u)==null) }
    checkCase("new occurrence revokes token") { val f=Fixture();val t=f.manager.setModeWithReadback(AudioProcessingMode.DSP)!!;f.buffer();f.p.onSongChanged(Track(-4f,-5f));f.buffer();check(f.read(t)==null) }
    checkCase("stale processor and wrong FX rejected") { val f=Fixture();val t=f.manager.setModeWithReadback(AudioProcessingMode.TRANSPARENT)!!;f.buffer();check(f.manager.currentModeReadback(t,Fixture().p)==null);f.fx.isBypassedByMode=false;check(f.read(t)==null) }
    checkCase("preference survives recreation but proof does not") { val f=Fixture();val t=f.manager.setModeWithReadback(AudioProcessingMode.TRANSPARENT)!!;f.buffer();val n=AudioModeManager(f.context,f.fx,f.p,f.usb);check(n.currentMode.value==AudioProcessingMode.TRANSPARENT);check(n.currentModeReadback(t,f.p)==null) }
    checkCase("mode editor exact occurrence") { val f=Fixture();val t=f.manager.setModeWithReadback(AudioProcessingMode.DSP)!!;val c=SignalTruthEditorsReadbackCoordinator();val k=SignalTruthEditorKind.AUDIO_PROCESSING_MODE;val ctx=ControlFeedbackContext(true,1,"service",2,3);c.recordCommittedWrite(k,ctx,t.revision);fun ev():ControlReadbackEvidence { val r=f.read(t);return ControlReadbackEvidence(true,r?.revision?:-1,r?.frames?:0,r!=null) };check(c.projectForEditor(k,ctx,ev()).state==SignalTruthControlFeedbackState.PCM_PENDING);f.buffer();check(c.projectForEditor(k,ctx,ev()).state==SignalTruthControlFeedbackState.APPLIED_CAUSAL);check(c.projectForEditor(k,ctx.copy(routeGeneration=4),ev()).state==SignalTruthControlFeedbackState.REVOKED_CONTEXT_CHANGED);check(c.projectForEditor(k,ctx,ev()).state==SignalTruthControlFeedbackState.IDLE) }
    checkCase("R27.32 passive mode requires PCM in current owner, not editor write") {
        val f=Fixture(); val owner=org.michimusic.player.wave2.Wave2StageOwnerFence.Owner(1,"service",2,3,4,5,"DSP")
        f.p.attachGraphOwnerProvider { owner }; check(f.manager.currentEffectiveModeReadback(f.p,owner)==null)
        f.buffer(); val proof=f.manager.currentEffectiveModeReadback(f.p,owner)!!
        check(proof.pcm.frames==480L && !proof.bypassed); check(f.manager.currentEffectiveModeReadback(f.p,owner.copy(mode="AUTO"))==null)
        f.p.flush(); check(f.manager.currentEffectiveModeReadback(f.p,owner)==null)
    }
    checkCase("R27.32 owner change rejects earlier PCM; new PCM resets count") {
        val f=Fixture(); var owner=org.michimusic.player.wave2.Wave2StageOwnerFence.Owner(1,"service",2,3,4,5,"DSP")
        f.p.attachGraphOwnerProvider { owner }; f.buffer(); val previous=owner
        owner=owner.copy(routeGeneration=4,routeId=6); check(f.manager.currentEffectiveModeReadback(f.p,owner)==null)
        check(f.p.currentGraphReadback(previous)==null); f.buffer(12); check(f.manager.currentEffectiveModeReadback(f.p,owner)?.pcm?.frames==12L)
        f.p.invalidateRenderEvidence(); check(f.p.currentGraphReadback(owner)==null)
    }
    checkCase("R27.32 passive transparent waits for settled unity") {
        val f=Fixture(); var owner=org.michimusic.player.wave2.Wave2StageOwnerFence.Owner(1,"service",2,3,4,5,"DSP")
        f.p.attachGraphOwnerProvider { owner }; f.buffer(); f.manager.setMode(AudioProcessingMode.TRANSPARENT); owner=owner.copy(mode="TRANSPARENT")
        f.buffer(100); check(f.manager.currentEffectiveModeReadback(f.p,owner)==null); f.buffer(380)
        check(f.manager.currentEffectiveModeReadback(f.p,owner)?.bypassed==true)
        f.fx.isBypassedByMode=false; check(f.manager.currentEffectiveModeReadback(f.p,owner)==null)
    }
    println("R27.22 mode: $passed/$passed PASS")
}
