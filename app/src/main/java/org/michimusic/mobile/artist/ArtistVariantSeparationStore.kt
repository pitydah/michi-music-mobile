package org.michimusic.mobile.artist

import android.content.Context

/**
 * Legacy read-only bridge for pre-R5.1.5 separation receipts.
 * All new separation decisions MUST be persisted canonically in Room `artist_identity_veto`
 * via [ArtistEnrichmentBatchCoordinator.keepSeparate] / [ArtistEnrichmentBatchCoordinator.revokeKeepSeparate]
 * using symmetric literal-credit keys (R5.1.5 R06).
 */
internal class ArtistVariantSeparationStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "artist_variant_separation_v1", Context.MODE_PRIVATE)

    fun read(): Set<String> = preferences.getStringSet("receipts", emptySet()).orEmpty()
        .filter { it.matches(Regex("[0-9a-f]{64}")) }.take(512).toSet()

    @Deprecated("R5.1.5 R06: Write separation decisions to canonical Room artist_identity_veto instead.")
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
