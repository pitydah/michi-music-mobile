package androidx.media3.exoplayer.audio
import android.content.Context
import android.media.AudioTrack
import java.nio.ByteBuffer
import androidx.media3.common.PlaybackParameters
interface AudioOutputProvider {
 class FormatConfig; class FormatSupport { companion object { val UNSUPPORTED=FormatSupport() } }; class OutputConfig(val sampleRate:Int=96000,val encoding:Int=21,val channelMask:Int=12,val isOffload:Boolean=false,val isTunneling:Boolean=false,val usePlaybackParameters:Boolean=false)
 class ConfigurationException(message:String):Exception(message)
 interface Listener { fun onFormatSupportChanged() }
 fun addListener(listener:Listener){}; fun removeListener(listener:Listener){}; fun release(){}; fun setClock(clock:androidx.media3.common.util.Clock){}
 class InitializationException(cause:Throwable):Exception(cause)
 fun getFormatSupport(formatConfig:FormatConfig):FormatSupport=FormatSupport()
 fun getOutputConfig(formatConfig:FormatConfig):OutputConfig=OutputConfig()
 fun getAudioOutput(config:OutputConfig):AudioOutput
}
interface AudioOutput {
 interface Listener { fun onPositionAdvancing(playoutStartSystemTimeMs:Long); fun onOffloadDataRequest(); fun onOffloadPresentationEnded(); fun onUnderrun(); fun onReleased() }
 fun addListener(listener:Listener); fun removeListener(listener:Listener)
 class WriteException(code:Int,recoverable:Boolean):Exception()
 fun play();fun pause();fun flush();fun release()
 fun setVolume(volume:Float)
 fun setPlaybackParameters(playbackParams:PlaybackParameters)
 fun attachAuxEffect(effectId:Int)
 fun setAuxEffectSendLevel(level:Float)
 fun setOffloadDelayPadding(delayInFrames:Int,paddingInFrames:Int)
 fun write(buffer:ByteBuffer,encodedAccessUnitCount:Int,presentationTimeUs:Long):Boolean
}
open class ForwardingAudioOutputProvider(private val delegate:AudioOutputProvider):AudioOutputProvider by delegate
open class ForwardingAudioOutput(private val delegate:AudioOutput):AudioOutput by delegate
class AudioTrackAudioOutput(val audioTrack:AudioTrack):AudioOutput {
 var modifications=0;var onPlay:()->Unit={};var plays=0;var writes=0;var releases=0;var pauses=0;var flushes=0;var onWrite:()->Unit={};var throwWrite=false;var throwRelease=false;var onRelease:()->Unit={};var deferRelease=false;var releaseLeavesInitialized=false
 private val listeners=mutableSetOf<AudioOutput.Listener>()
 override fun addListener(listener:AudioOutput.Listener){listeners.add(listener)}
 override fun removeListener(listener:AudioOutput.Listener){listeners.remove(listener)}
 fun finishRelease(){if(!releaseLeavesInitialized)audioTrack.state=0;listeners.toList().forEach{it.onReleased()}}
 override fun play(){plays++;onPlay()};override fun pause(){pauses++};override fun flush(){flushes++};override fun release(){releases++;onRelease();if(throwRelease)error("release uncertain");if(!deferRelease)finishRelease()}
 override fun setVolume(volume:Float){modifications++}
 override fun setPlaybackParameters(playbackParams:PlaybackParameters){modifications++}
 override fun attachAuxEffect(effectId:Int){modifications++}
 override fun setAuxEffectSendLevel(level:Float){modifications++}
 override fun setOffloadDelayPadding(delayInFrames:Int,paddingInFrames:Int){modifications++}
 override fun write(buffer:ByteBuffer,encodedAccessUnitCount:Int,presentationTimeUs:Long):Boolean {
  if(throwWrite)throw AudioOutput.WriteException(-2,false)
  writes++;buffer.position(buffer.limit());onWrite();return true
 }
}
class AudioTrackAudioOutputProvider:AudioOutputProvider {
 var output=AudioTrackAudioOutput(AudioTrack());var attempts=0;var throwCreate=false
 var onSupport:()->Unit={}; var onConfig:()->Unit={}; var onCreate:()->Unit={}
 override fun getFormatSupport(formatConfig:AudioOutputProvider.FormatConfig):AudioOutputProvider.FormatSupport {onSupport();return AudioOutputProvider.FormatSupport()}
 override fun getOutputConfig(formatConfig:AudioOutputProvider.FormatConfig):AudioOutputProvider.OutputConfig {onConfig();return AudioOutputProvider.OutputConfig()}
 override fun getAudioOutput(config:AudioOutputProvider.OutputConfig):AudioOutput {attempts++;if(throwCreate)error("init");onCreate();return output}
 class Builder(context:Context) {fun setAudioTrackBufferSizeProvider(provider:DefaultAudioTrackBufferSizeProvider)=this;fun build()=AudioTrackAudioOutputProvider()}
}
class DefaultAudioTrackBufferSizeProvider { class Builder {fun setMinPcmBufferDurationUs(v:Int)=this;fun setMaxPcmBufferDurationUs(v:Int)=this;fun build()=DefaultAudioTrackBufferSizeProvider()} }
