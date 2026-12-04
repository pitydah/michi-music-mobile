package androidx.media3.exoplayer.audio

import android.media.AudioDeviceInfo
import androidx.media3.common.PlaybackParameters
import java.nio.ByteBuffer

/** Mirrors only public AudioOutput API in androidx.media3:media3-exoplayer:1.9.0. */
interface AudioOutput {
    interface Listener {
        fun onPositionAdvancing(playoutStartSystemTimeMs:Long)
        fun onOffloadDataRequest()
        fun onOffloadPresentationEnded()
        fun onUnderrun()
        fun onReleased()
    }
    class WriteException(val errorCode:Int,val isRecoverable:Boolean): Exception()
    fun play(); fun pause()
    fun write(buffer:ByteBuffer,encodedAccessUnitCount:Int,presentationTimeUs:Long):Boolean
    fun flush();fun stop();fun release()
    fun setVolume(volume:Float)
    fun isOffloadedPlayback():Boolean
    fun getAudioSessionId():Int
    fun getSampleRate():Int
    fun getBufferSizeInFrames():Long
    fun getPositionUs():Long
    fun getPlaybackParameters():PlaybackParameters
    fun isStalled():Boolean
    fun addListener(listener:Listener)
    fun removeListener(listener:Listener)
    fun setPlaybackParameters(playbackParams:PlaybackParameters)
    fun setOffloadDelayPadding(delayInFrames:Int,paddingInFrames:Int)
    fun setOffloadEndOfStream()
    fun attachAuxEffect(effectId:Int)
    fun setAuxEffectSendLevel(level:Float)
    fun setPreferredDevice(preferredDevice:AudioDeviceInfo?)
}
