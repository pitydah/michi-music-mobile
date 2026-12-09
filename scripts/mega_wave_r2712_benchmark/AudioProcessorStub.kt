package androidx.media3.common.audio
import java.nio.ByteBuffer
// Host signature stub. Does not establish Android/Media3 ABI.
interface AudioProcessor {
    data class AudioFormat(val sampleRate: Int, val channelCount: Int, val encoding: Int)
    fun configure(format: AudioFormat): AudioFormat
    fun flush()
    val isActive: Boolean
    fun queueInput(input: ByteBuffer)
    val output: ByteBuffer
}
