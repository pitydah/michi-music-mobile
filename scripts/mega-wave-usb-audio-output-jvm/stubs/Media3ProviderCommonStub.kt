package androidx.media3.common

object MimeTypes { const val AUDIO_RAW="audio/raw" }
class AudioAttributes { companion object { val DEFAULT=AudioAttributes() } }
class Format(val sampleMimeType:String?,val sampleRate:Int,val channelCount:Int,val pcmEncoding:Int)
