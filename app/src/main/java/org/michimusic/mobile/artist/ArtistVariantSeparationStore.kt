package org.michimusic.mobile.artist

import android.content.Context

/** User review receipts only, never provider identities. Bounded and isolated from playback/tag storage. */
internal class ArtistVariantSeparationStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "artist_variant_separation_v1", Context.MODE_PRIVATE)

    fun read(): Set<String> = preferences.getStringSet("receipts", emptySet()).orEmpty()
        .filter { it.matches(Regex("[0-9a-f]{64}")) }.take(512).toSet()

    fun set(receipt: String, separated: Boolean): Set<String> = synchronized(lock) {
        require(receipt.matches(Regex("[0-9a-f]{64}")))
        val current = read()
        val next = if (separated) (current.filter { it != receipt }.takeLast(511) + receipt).toSet()
        else current - receipt
        // commit provides an explicit durable result, unlike optimistic apply(). Caller runs off Main.
        check(preferences.edit().putStringSet("receipts", next).commit()) { "No se pudo guardar la revisión." }
        next
    }

    private companion object { val lock = Any() }
}
