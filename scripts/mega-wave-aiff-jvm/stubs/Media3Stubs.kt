package androidx.media3.common
object C {
    const val TRACK_TYPE_AUDIO = 1
    const val BUFFER_FLAG_KEY_FRAME = 1
    const val ENCODING_PCM_16BIT = 2
    const val ENCODING_PCM_24BIT = 21
    const val ENCODING_PCM_32BIT = 0x30000000
}
object MimeTypes { const val AUDIO_RAW = "audio/raw" }
data class Format(val sampleMimeType: String?, val sampleRate: Int, val channelCount: Int, val pcmEncoding: Int, val averageBitrate: Int, val codecs: String? = null) {
    class Builder {
        private var mime: String? = null; private var rate = 0; private var channel = 0; private var encoding = 0; private var bitrate = 0
        fun setSampleMimeType(v: String) = apply { mime = v }
        fun setSampleRate(v: Int) = apply { rate = v }
        fun setChannelCount(v: Int) = apply { channel = v }
        fun setPcmEncoding(v: Int) = apply { encoding = v }
        fun setAverageBitrate(v: Int) = apply { bitrate = v }
        private var codecs: String? = null
        fun setCodecs(v: String?) = apply { codecs = v }
        fun build() = Format(mime, rate, channel, encoding, bitrate, codecs)
    }
}
