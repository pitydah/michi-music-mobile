package androidx.media3.common
object C { const val CRYPTO_TYPE_NONE=0; const val TRACK_TYPE_AUDIO=1; const val ENCODING_PCM_32BIT=22; const val RESULT_END_OF_INPUT=-1; const val BUFFER_FLAG_ENCRYPTED=0x40000000 }
object MimeTypes { const val AUDIO_ALAC="audio/alac"; const val AUDIO_FLAC="audio/flac"; const val AUDIO_RAW="audio/raw" }
fun interface DataReader { fun read(buffer:ByteArray,offset:Int,length:Int):Int }
class ParserException(message:String,cause:Throwable?):java.io.IOException(message,cause) { companion object { fun createForMalformedContainer(message:String,cause:Throwable?)=ParserException(message,cause) } }
data class Format(val sampleMimeType:String?=null,val sampleRate:Int=-1,val channelCount:Int=-1,val initializationData:List<ByteArray> = emptyList(),val drmInitData:Any?=null,val cryptoType:Int=0,val encoderDelay:Int=0,val encoderPadding:Int=0,val codecs:String?=null,val pcmEncoding:Int=-1,val maxInputSize:Int=-1,val label:String?=null) {
 fun buildUpon()=Builder(this)
 class Builder(private var f:Format) {
  fun setSampleMimeType(x:String)=apply{f=f.copy(sampleMimeType=x)}; fun setCodecs(x:String)=apply{f=f.copy(codecs=x)}; fun setInitializationData(x:List<ByteArray>)=apply{f=f.copy(initializationData=x)}; fun setEncoderPadding(x:Int)=apply{f=f.copy(encoderPadding=x)}; fun setPcmEncoding(x:Int)=apply{f=f.copy(pcmEncoding=x)}; fun setMaxInputSize(x:Int)=apply{f=f.copy(maxInputSize=x)}; fun build()=f
 }
}
