package io.mockk

import android.media.AudioDeviceInfo
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Handler
import java.util.IdentityHashMap

data class Invocation(val target: Any, val name: String, val args: List<Any?> = emptyList())
internal object MiniRegistry {
  val recording=ThreadLocal.withInitial { false }
  val last=ThreadLocal<Invocation>()
  private val values=IdentityHashMap<Any,MutableMap<String,Any?>>()
  private val callbacks=IdentityHashMap<Any,MutableMap<String,AnswerScope.()->Any?>>()
  fun record(who: Any,name:String,args:List<Any?> = emptyList()): Boolean {
    if(!recording.get()) return false
    last.set(Invocation(who,name,args));return true
  }
  @Synchronized fun value(who:Any,name:String):Any?=values[who]?.get(name)
  @Synchronized fun store(who:Any,name:String,value:Any?){values.getOrPut(who){mutableMapOf()}[name]=value}
  @Synchronized fun answer(who:Any,name:String,cb:AnswerScope.()->Any?){callbacks.getOrPut(who){mutableMapOf()}[name]=cb}
  @Synchronized fun cb(who:Any,name:String): (AnswerScope.()->Any?)?= callbacks[who]?.get(name)
}
class AnswerScope(internal val args:List<Any?>){@Suppress("UNCHECKED_CAST") fun <T> firstArg():T=args.first() as T}
class StubCall<T>(val invocation:Invocation) {
  infix fun returns(value:T){MiniRegistry.store(invocation.target,invocation.name,value)}
  infix fun answers(block:AnswerScope.()->T){MiniRegistry.answer(invocation.target,invocation.name){block()}}
}
fun <T> every(block:()->T):StubCall<T>{
  MiniRegistry.last.remove();MiniRegistry.recording.set(true)
  try {block()} finally {MiniRegistry.recording.set(false)}
  return StubCall(MiniRegistry.last.get() ?: error("no mock call"))
}
@Suppress("UNCHECKED_CAST")
fun <T> any(): T = null as T
inline fun <reified T:Any> mockk(relaxed:Boolean=false):T = when(T::class.java){
 AudioDeviceInfo::class.java->MiniAudioDevice() as T
 AudioTrack::class.java->MiniAudioTrack() as T
 else->error("Only AudioTrack and AudioDeviceInfo shape stubs supported")
}
class MiniAudioDevice:AudioDeviceInfo(){
  override val id: Int get() {MiniRegistry.record(this,"id");return (MiniRegistry.value(this,"id") as? Int)?:0}
  override val type: Int get(){MiniRegistry.record(this,"type");return (MiniRegistry.value(this,"type") as? Int)?:0}
  override val productName: CharSequence? get(){MiniRegistry.record(this,"productName");return MiniRegistry.value(this,"productName") as? CharSequence}
  override val sampleRates: IntArray get(){MiniRegistry.record(this,"sampleRates");return (MiniRegistry.value(this,"sampleRates") as? IntArray)?:intArrayOf()}
  override val channelCounts: IntArray get(){MiniRegistry.record(this,"channelCounts");return (MiniRegistry.value(this,"channelCounts") as? IntArray)?:intArrayOf()}
  override val encodings: IntArray get(){MiniRegistry.record(this,"encodings");return (MiniRegistry.value(this,"encodings") as? IntArray)?:intArrayOf()}
}
class MiniAudioTrack:AudioTrack(){
  override val playState: Int get(){MiniRegistry.record(this,"playState");return (MiniRegistry.value(this,"playState") as? Int)?:0}
  override val routedDevice: AudioDeviceInfo? get(){if(MiniRegistry.record(this,"routedDevice")) return null; val cb=MiniRegistry.cb(this,"routedDevice"); return if(cb!=null) cb.invoke(AnswerScope(emptyList())) as? AudioDeviceInfo else MiniRegistry.value(this,"routedDevice") as? AudioDeviceInfo}
  override val routedDevices: List<AudioDeviceInfo> get(){
    if(MiniRegistry.record(this,"routedDevices")) return emptyList()
    @Suppress("UNCHECKED_CAST")
    return (MiniRegistry.cb(this,"routedDevices")?.invoke(AnswerScope(emptyList())) ?: MiniRegistry.value(this,"routedDevices")) as? List<AudioDeviceInfo> ?: emptyList()
  }
  override fun addOnRoutingChangedListener(listener: AudioRouting.OnRoutingChangedListener?,handler:Handler?){
    if (MiniRegistry.record(this,"addOnRoutingChangedListener",listOf(listener,handler))) return
    MiniRegistry.cb(this,"addOnRoutingChangedListener")?.invoke(AnswerScope(listOf(listener,handler)))
  }
  override fun removeOnRoutingChangedListener(listener:AudioRouting.OnRoutingChangedListener?){
    if (MiniRegistry.record(this,"removeOnRoutingChangedListener",listOf(listener))) return
    MiniRegistry.cb(this,"removeOnRoutingChangedListener")?.invoke(AnswerScope(listOf(listener)))
  }
}
