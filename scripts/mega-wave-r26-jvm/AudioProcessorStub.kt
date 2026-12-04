package androidx.media3.common.audio
import java.nio.ByteBuffer
interface AudioProcessor {
    data class AudioFormat(val sampleRate: Int, val channelCount: Int, val encoding: Int)
    class UnhandledAudioFormatException(val format: AudioFormat) : Exception()
}
open class BaseAudioProcessor : AudioProcessor {
    protected lateinit var inputAudioFormat: AudioProcessor.AudioFormat
    private var output: ByteBuffer = ByteBuffer.allocate(0)
    open fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = inputAudioFormat
    fun configure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val newFormat = onConfigure(format)
        inputAudioFormat = format
        return newFormat
    }
    open fun onFlush() {}
    open fun onReset() {}
    fun flush() = onFlush()
    fun reset() = onReset()
    open fun queueInput(inputBuffer: ByteBuffer) {}
    protected fun replaceOutputBuffer(capacity: Int): ByteBuffer {
        output = ByteBuffer.allocate(capacity)
        return output
    }
    fun getOutput(): ByteBuffer = output
}
