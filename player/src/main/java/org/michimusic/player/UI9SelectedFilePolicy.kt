package org.michimusic.player

/** An unknown descriptor size is not a mismatch (some SAF providers expose pipes).
 * Never confuse an observed zero-byte file or an open error with unknown length. */
internal fun ui9ReadableFileEvidence(expectedSize: Long, opened: Boolean, length: Long?): Boolean =
    opened && expectedSize >= 0L && (length == null || length > 0L &&
        (expectedSize == 0L || expectedSize == length))
