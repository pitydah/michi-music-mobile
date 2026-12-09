package org.michimusic.player
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
private class FakePlayer:Player {
    var plays=0; var pwr=false; var available=true; var count=1
    override val isPlaying get()=false
    override val playWhenReady get()=pwr
    override val mediaItemCount get()=count
    override fun play(){plays++;pwr=true}
    override fun setPlayWhenReady(playWhenReady:Boolean){pwr=playWhenReady}
    override fun pause(){pwr=false}
    override fun stop(){pwr=false}
    override fun isCommandAvailable(command:Int)=available
}
fun main(){
    var n=0
    fun test(ok:Boolean,label:String){check(ok){label};n++;println("PASS $label")}
    val trusted=MediaSession.ControllerInfo("android")
    fun scenario(block:(Wave2MediaSessionPlayGatePlayer,MediaSession,FakePlayer,MutableList<Boolean>)->Unit){
        Build.VERSION.SDK_INT=32;SystemClock.now=1000L
        val p=FakePlayer();val state=mutableListOf(true,true,false,true) // recovery, local, handoff, authorize
        val wrapper=Wave2MediaSessionPlayGatePlayer(p,"app",{state[0]},{state[1]},{state[2]},onAuthorizeSpeakerRecovery={state[0]=false;state[3]})
        val s=MediaSession(wrapper);wrapper.sessionSupplier={s};block(wrapper,s,p,state)
    }
    scenario{w,s,p,_ -> test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==1,"API32 explicit Play null current caller")
        test(w.onLegacyMediaKey(s,trusted,KeyEvent(126,action=1))&&p.plays==1,"consume UP after recovery")
        test(w.onLegacyMediaKey(s,trusted,KeyEvent(126,repeatCount=1))&&p.plays==1,"consume repeat after recovery") }
    scenario{w,s,p,_ -> Build.VERSION.SDK_INT=31;test(w.onLegacyMediaKey(s,trusted,KeyEvent(85))&&p.plays==1,"API31 play-pause") }
    scenario{w,s,p,_ -> test(w.onLegacyMediaKey(s,trusted,KeyEvent(79))&&p.plays==1,"headset hook") }
    scenario{w,s,p,_ -> test(w.onLegacyMediaKey(s,MediaSession.ControllerInfo("fake"),KeyEvent(126))&&p.plays==0,"untrusted package") }
    scenario{w,s,p,_ -> test(w.onLegacyMediaKey(s,trusted.copy(isTrusted=false),KeyEvent(126))&&p.plays==0,"untrusted system attribution") }
    scenario{w,s,p,_ -> SystemClock.now=3000;test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==0,"expired key") }
    scenario{w,s,p,_ -> test(w.onLegacyMediaKey(s,trusted,KeyEvent(126,downTime=1001))&&p.plays==0,"future key") }
    scenario{w,s,p,_ -> test(w.onLegacyMediaKey(s,trusted,KeyEvent(126,isCanceled=true))&&p.plays==0,"cancelled key") }
    scenario{w,s,p,_ -> test(w.onLegacyMediaKey(s,trusted,KeyEvent(126,repeatCount=2))&&p.plays==0,"repeated DOWN cannot authorize") }
    scenario{w,s,p,_ -> test(w.onLegacyMediaKey(s,trusted,KeyEvent(126,action=1))&&p.plays==0,"UP alone cannot authorize") }
    scenario{w,s,p,state -> state[1]=false;test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==0,"remote owner") }
    scenario{w,s,p,state -> state[2]=true;test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==0,"pending handoff") }
    scenario{w,s,p,state -> state[3]=false;test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==0,"failed recovery") }
    scenario{w,s,p,_ -> p.count=0;test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==0,"no queue") }
    scenario{w,s,p,_ -> p.available=false;test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==0,"command unavailable") }
    scenario{w,s,p,_ -> Build.VERSION.SDK_INT=33;test(!w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==0,"API33 delegated") }
    scenario{w,s,p,state -> state[0]=false;test(!w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&p.plays==0,"ordinary playback delegated") }
    scenario{w,s,p,_ -> test(!w.onLegacyMediaKey(s,trusted,KeyEvent(127))&&p.plays==0,"pause delegated") }
    scenario{w,s,p,_ -> test(!w.onLegacyMediaKey(MediaSession(w),trusted,KeyEvent(126))&&p.plays==0,"foreign session") }
    scenario{w,s,p,_ -> w.play();test(p.plays==0,"null automatic request remains blocked") }
    // Stall: real process hint attaches a ticket; wrapper must invoke existing recovery, not play itself.
    val gate=ManualStallRetryGate();Wave2ManualStallUiHint.attach(gate)
    gate.offer(ManualStallPlaybackIdentity("m","entry","content://x",0,1,"local_phone",true,1,1,true,false,1,1,false),1000)
    val p=FakePlayer();var calls=0
    val w=Wave2MediaSessionPlayGatePlayer(p,"app",{false},{true},{false},onManualStallPlay={calls++;ManualStallPlayOutcome.RETRY_SUCCEEDED},onAuthorizeSpeakerRecovery={false})
    val s=MediaSession(w);w.sessionSupplier={s};test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&calls==1&&p.plays==0,"stall delegated once to authorized retry")
    test(w.onLegacyMediaKey(s,trusted,KeyEvent(126))&&calls==1,"stall replay blocked")
    Wave2ManualStallUiHint.detach(gate)
    val p2=FakePlayer();var transactions=0
    val w2=Wave2MediaSessionPlayGatePlayer(p2,"app",{true},{true},{false},
        onAuthorizeSpeakerRecovery={error("legacy callback used")},onPerformSensitivePlay={transactions++;p2.play()})
    val s2=MediaSession(w2);w2.sessionSupplier={s2}
    test(w2.onLegacyMediaKey(s2,trusted,KeyEvent(126))&&transactions==1&&p2.plays==1,"sensitive transaction owns legacy play")
    w2.play();test(transactions==1&&p2.plays==1,"automatic play cannot enter transaction")
    println("R2730_KEYS=$n/$n PASS")
}
