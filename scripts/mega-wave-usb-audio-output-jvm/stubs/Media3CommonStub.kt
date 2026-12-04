package androidx.media3.common

object C {
    const val AUDIO_SESSION_ID_UNSET = 0
    const val INDEX_UNSET = -1
    const val ENCODING_INVALID = 0
    const val ENCODING_PCM_16BIT = 2
    const val ENCODING_PCM_24BIT = 21
    const val ENCODING_PCM_32BIT = 22
    const val ENCODING_PCM_FLOAT = 4
    const val TIME_UNSET = -9223372036854775807L
}
data class PlaybackParameters(val speed:Float,val pitch:Float) {
    companion object { val DEFAULT = PlaybackParameters(1f,1f) }
}
