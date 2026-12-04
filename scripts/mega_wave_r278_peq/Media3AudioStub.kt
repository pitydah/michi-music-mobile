package androidx.media3.common.audio
import java.nio.ByteBuffer
open class AudioProcessor {
    data class AudioFormat(val sampleRate: Int, val channelCount: Int, val encoding: Int) { companion object { val NOT_SET = AudioFormat(-1,-1,-1) } }
    class UnhandledAudioFormatException(format: AudioFormat) : Exception(format.toString())
}
/** Test double only: does not establish Media3 ABI or lifecycle behavior. */
abstract class BaseAudioProcessor {
    protected var inputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var pendingInputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    @get:JvmName("getOutputForTest")
    var output: ByteBuffer = ByteBuffer.allocate(0)
        private set
    fun configure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        pendingInputAudioFormat = format
        return onConfigure(format)
    }
    fun flush() { inputAudioFormat = pendingInputAudioFormat; output = ByteBuffer.allocate(0); onFlush() }
    fun getOutput(): ByteBuffer { val result = output; output = ByteBuffer.allocate(0); return result }
    fun reset() { flush(); inputAudioFormat = AudioProcessor.AudioFormat.NOT_SET; pendingInputAudioFormat = AudioProcessor.AudioFormat.NOT_SET; onReset() }
    fun queueEndOfStream() { onQueueEndOfStream() }
    protected open fun onQueueEndOfStream() {}
    protected open fun onReset() {}
    protected fun replaceOutputBuffer(size: Int): ByteBuffer = ByteBuffer.allocate(size).also { output = it }
    protected abstract fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat
    protected abstract fun onFlush()
    abstract fun queueInput(inputBuffer: ByteBuffer)
}
