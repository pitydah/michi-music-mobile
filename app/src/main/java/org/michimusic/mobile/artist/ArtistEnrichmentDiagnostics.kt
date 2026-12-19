package org.michimusic.mobile.artist

import android.util.Log

/**
 * Development-only, stable event codes for the persistence journey. Never log a
 * library name, a file path, a biography, or any personal metadata.
 */
internal object ArtistEnrichmentDiagnostics {
    private const val TAG = "MichiArtistEnrichment"

    fun event(code: String, detail: String? = null) {
        if (!Log.isLoggable(TAG, Log.DEBUG)) return
        if (detail.isNullOrBlank()) Log.d(TAG, code)
        else Log.d(TAG, "$code cause=$detail")
    }
}

/** Fixed-vocabulary HTTP diagnostics: never accepts URLs, queries, paths or bodies. */
internal object ArtistHttpDiagnostic {
    private val providers = setOf("musicbrainz", "wikidata", "commons", "openverse", "other")
    private val operations = setOf("search", "profile", "artwork", "other")
    private val contentTypeShape = Regex("[a-z0-9.+/-]{1,80}")

    fun provider(host: String?): String = when (host?.trim()?.lowercase(java.util.Locale.ROOT)) {
        "musicbrainz.org" -> "musicbrainz"
        "www.wikidata.org", "wikidata.org" -> "wikidata"
        "commons.wikimedia.org" -> "commons"
        "api.openverse.org" -> "openverse"
        else -> "other"
    }

    fun operation(path: String?): String = when {
        path == null -> "other"
        path.startsWith("/ws/2/artist") || path.startsWith("/api/v1/artists") -> "search"
        path.startsWith("/wiki/Special:EntityData") -> "profile"
        path.startsWith("/w/api.php") || path.startsWith("/v1/images") -> "artwork"
        else -> "other"
    }

    /** Safe for logs/tests; URL path/query and body content are never an input. */
    fun sanitizedEndpoint(url: String?): String {
        val parsed = runCatching { java.net.URI(url ?: "") }.getOrNull()
        return "${provider(parsed?.host)}://${operation(parsed?.path)}"
    }

    fun line(
        provider: String,
        operation: String,
        status: Int,
        contentType: String? = null,
        byteCount: Long? = null,
        durationBucket: String? = null,
    ): String {
        val safeProvider = provider.takeIf { it in providers } ?: "other"
        val safeOperation = operation.takeIf { it in operations } ?: "other"
        val safeContentType = contentType?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)
            ?.takeIf(contentTypeShape::matches) ?: "unknown"
        val safeBytes = byteCount?.takeIf { it >= 0L } ?: -1L
        val safeDuration = durationBucket?.takeIf { it in setOf("fast", "medium", "slow") } ?: "unknown"
        return "LIVE_HTTP provider=$safeProvider operation=$safeOperation status=${status.coerceIn(0, 999)} " +
            "ct=$safeContentType bytes=$safeBytes duration=$safeDuration"
    }
}
