package androidx.media3.common.util
annotation class UnstableApi
class ParsableByteArray(private val bytes:ByteArray) { var position=0; private set; fun bytesLeft()=bytes.size-position; fun readBytes(target:ByteArray,offset:Int,length:Int){require(length in 0..bytesLeft());bytes.copyInto(target,offset,position,position+length);position+=length} }
