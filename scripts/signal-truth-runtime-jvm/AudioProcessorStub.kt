package androidx.media3.common.audio

import java.nio.ByteBuffer

interface AudioProcessor {
    data class AudioFormat(val sampleRate: Int, val channelCount: Int, val encoding: Int)
    class UnhandledAudioFormatException(val badFormat: AudioFormat) : Exception()
}
open class BaseAudioProcessor : AudioProcessor {
    open fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = inputAudioFormat
    open fun onFlush() {}
    open fun queueInput(inputBuffer: ByteBuffer) {}
    open fun onReset() {}
    protected fun replaceOutputBuffer(length: Int): ByteBuffer = ByteBuffer.allocate(length)
}
