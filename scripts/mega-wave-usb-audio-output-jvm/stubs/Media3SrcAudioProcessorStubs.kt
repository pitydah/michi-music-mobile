package androidx.media3.common.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

interface AudioProcessor {
    data class AudioFormat(val sampleRate:Int,val channelCount:Int,val encoding:Int) {
        companion object {val NOT_SET=AudioFormat(-1,-1,-1)}
    }
    class UnhandledAudioFormatException(val source:AudioFormat):Exception()
}
abstract class BaseAudioProcessor {
    protected var inputAudioFormat=AudioProcessor.AudioFormat.NOT_SET
    protected var outputAudioFormat=AudioProcessor.AudioFormat.NOT_SET
    private var output:ByteBuffer=ByteBuffer.allocate(0)
    fun configure(format:AudioProcessor.AudioFormat):AudioProcessor.AudioFormat {
        inputAudioFormat=format
        outputAudioFormat=onConfigure(format)
        return outputAudioFormat
    }
    fun flush(){output=ByteBuffer.allocate(0);onFlush()}
    fun end(){onQueueEndOfStream()}
    fun reset(){onReset();output=ByteBuffer.allocate(0)}
    fun getOutput():ByteBuffer {val o=output;output=ByteBuffer.allocate(0);return o}
    protected fun replaceOutputBuffer(size:Int):ByteBuffer =
        ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()).also { output=it }
    protected open fun onConfigure(inputAudioFormat:AudioProcessor.AudioFormat)=AudioProcessor.AudioFormat.NOT_SET
    protected open fun onFlush(){}
    protected open fun onQueueEndOfStream(){}
    protected open fun onReset(){}
    abstract fun queueInput(inputBuffer:ByteBuffer)
}
