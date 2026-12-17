package androidx.media3.extractor

import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray

interface Extractor {
    fun sniff(input: ExtractorInput): Boolean
    fun init(output: ExtractorOutput)
    fun seek(position: Long, timeUs: Long)
    fun read(input: ExtractorInput, seekPosition: PositionHolder): Int
    fun release()
    companion object { const val RESULT_CONTINUE = 0; const val RESULT_SEEK = 1; const val RESULT_END_OF_INPUT = -1 }
}
interface ExtractorInput {
    val position: Long
    val length: Long
    fun peekFully(data: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean
    fun resetPeekPosition()
    fun readFully(data: ByteArray, offset: Int, length: Int)
    fun readFully(data: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean
    fun skipFully(bytes: Int)
}
class PositionHolder { var position: Long = 0L }
interface ExtractorOutput { fun track(id: Int, type: Int): TrackOutput; fun seekMap(map: SeekMap); fun endTracks() }
interface TrackOutput {
    fun format(format: Format)
    fun sampleData(data: ParsableByteArray, length: Int)
    fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: Any?)
}
interface SeekMap {
    fun isSeekable(): Boolean
    fun getDurationUs(): Long
    fun getSeekPoints(timeUs: Long): SeekPoints
    data class SeekPoints(val first: SeekPoint)
}
data class SeekPoint(val timeUs: Long, val position: Long)
interface ExtractorsFactory {
    fun createExtractors(): Array<Extractor>
    fun createExtractors(uri: android.net.Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> = createExtractors()
}
class DefaultExtractorsFactory : ExtractorsFactory {
    fun setConstantBitrateSeekingEnabled(enabled: Boolean): DefaultExtractorsFactory = this
    override fun createExtractors(): Array<Extractor> = emptyArray()
    override fun createExtractors(uri: android.net.Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> = emptyArray()
}
