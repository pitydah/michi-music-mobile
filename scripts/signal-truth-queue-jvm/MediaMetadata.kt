package androidx.media3.common
import android.net.Uri
import android.os.Bundle
class MediaMetadata private constructor(val extras: Bundle?) {
    companion object { const val MEDIA_TYPE_MUSIC = 1; const val PICTURE_TYPE_FRONT_COVER = 3 }
    class Builder {
        private var extras: Bundle? = null
        fun setTitle(v: CharSequence?): Builder = this
        fun setArtist(v: CharSequence?): Builder = this
        fun setAlbumTitle(v: CharSequence?): Builder = this
        fun setAlbumArtist(v: CharSequence?): Builder = this
        fun setMediaType(v: Int): Builder = this
        fun setIsBrowsable(v: Boolean): Builder = this
        fun setIsPlayable(v: Boolean): Builder = this
        fun setExtras(v: Bundle): Builder = apply { extras=v }
        fun setTrackNumber(v: Int): Builder = this
        fun setReleaseYear(v: Int): Builder = this
        fun setDurationMs(v: Long): Builder = this
        fun setArtworkData(v: ByteArray, type: Int): Builder = this
        fun setArtworkUri(v: Uri): Builder = this
        fun build(): MediaMetadata = MediaMetadata(extras)
    }
}
