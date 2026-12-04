package androidx.media3.exoplayer.audio

import android.media.AudioDeviceInfo
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format

interface AudioOutputProvider {
    interface Listener { fun onFormatSupportChanged() }
    class FormatConfig(val format: Format,
        val audioAttributes: AudioAttributes = AudioAttributes.DEFAULT,
        val preferredDevice: AudioDeviceInfo? = null,
        val enableOffload: Boolean = false,
        val enableTunneling: Boolean = false,
        val enablePlaybackParameters: Boolean = false,
        val virtualDeviceId: Int = -1)
    class FormatSupport(val supportLevel: Int) {
        class Builder {
            private var level: Int = FORMAT_UNSUPPORTED
            fun setFormatSupportLevel(value:Int)=apply { level=value }
            fun build()=FormatSupport(level)
        }
        companion object { val UNSUPPORTED=Builder().build() }
    }
    class OutputConfig(val encoding:Int,val sampleRate:Int,val channelMask:Int,
        val bufferSize:Int,val audioAttributes:AudioAttributes) {
        class Builder {
            private var encoding=0;private var sampleRate=0;private var channelMask=0;
            private var bufferSize=0;private var audioAttributes=AudioAttributes.DEFAULT
            fun setEncoding(v:Int)=apply{encoding=v}
            fun setSampleRate(v:Int)=apply{sampleRate=v}
            fun setChannelMask(v:Int)=apply{channelMask=v}
            fun setBufferSize(v:Int)=apply{bufferSize=v}
            fun setAudioAttributes(v:AudioAttributes)=apply{audioAttributes=v}
            fun build()=OutputConfig(encoding,sampleRate,channelMask,bufferSize,audioAttributes)
        }
    }
    class ConfigurationException(msg:String):Exception(msg)
    class InitializationException(cause:Throwable):Exception(cause)
    fun getFormatSupport(formatConfig:FormatConfig):FormatSupport
    fun getOutputConfig(formatConfig:FormatConfig):OutputConfig
    fun getAudioOutput(config:OutputConfig):AudioOutput
    fun addListener(listener:Listener)
    fun removeListener(listener:Listener)
    fun release()
    companion object {
        const val FORMAT_SUPPORTED_DIRECTLY=2
        const val FORMAT_UNSUPPORTED=0
    }
}
