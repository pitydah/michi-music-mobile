package androidx.media3.common.util
annotation class UnstableApi
class ParsableByteArray(val data: ByteArray) {
    var position: Int = 0
    fun readBytes(len: Int): ByteArray = data.copyOfRange(position, position + len).also { position += len }
}
