package org.michimusic.mobile.artist

import org.michimusic.data.artist.ArtistBulkProviderLeaseDao
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * R514-AUD01: Canonical, durable per-provider rate-limit scope.
 * Reuses Room v22's existing `artist_bulk_provider_quota` table with zero schema change.
 * Unmapped HTTPS hosts get isolated `r514:host:<canonicalHost>` keys so an unknown host
 * never collapses unrelated providers into one global pause.
 */
sealed class ArtistProviderQuotaScope(val key: String, val displayNameEs: String) {
    data object MusicBrainz : ArtistProviderQuotaScope("r514:musicbrainz", "MusicBrainz")
    data object Wikidata : ArtistProviderQuotaScope("r514:wikidata", "Wikidata")
    data object Wikipedia : ArtistProviderQuotaScope("r514:wikipedia", "Wikipedia")
    data object Commons : ArtistProviderQuotaScope("r514:commons", "Wikimedia Commons")
    data object Openverse : ArtistProviderQuotaScope("r514:openverse", "Openverse")
    data object Fanart : ArtistProviderQuotaScope("r514:fanart", "fanart.tv")
    data class Host(val canonicalHost: String) : ArtistProviderQuotaScope(
        key = "r514:host:${canonicalHost.lowercase(Locale.ROOT)}",
        displayNameEs = canonicalHost.lowercase(Locale.ROOT),
    )

    companion object {
        const val KEY_PREFIX = "r514:"

        fun fromKey(key: String): ArtistProviderQuotaScope = when {
            key == MusicBrainz.key -> MusicBrainz
            key == Wikidata.key -> Wikidata
            key == Wikipedia.key -> Wikipedia
            key == Commons.key -> Commons
            key == Openverse.key -> Openverse
            key == Fanart.key -> Fanart
            key.startsWith("r514:host:") -> Host(key.removePrefix("r514:host:").ifBlank { "unknown" })
            else -> Host(key.removePrefix(KEY_PREFIX).ifBlank { "unknown" })
        }

        fun forHost(host: String?): ArtistProviderQuotaScope {
            val h = host?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when {
                h == "musicbrainz.org" || h.endsWith(".musicbrainz.org") -> MusicBrainz
                h == "www.wikidata.org" || h == "wikidata.org" || h.endsWith(".wikidata.org") -> Wikidata
                h == "wikipedia.org" || h.endsWith(".wikipedia.org") -> Wikipedia
                h == "commons.wikimedia.org" || h == "upload.wikimedia.org" -> Commons
                h == "api.openverse.org" || h.endsWith(".openverse.org") -> Openverse
                h == "webservice.fanart.tv" || h.endsWith(".fanart.tv") -> Fanart
                h.isNotEmpty() -> Host(h)
                else -> Host("unknown")
            }
        }
    }
}

/**
 * Upper bounds for provider cooldowns:
 * - Explicit valid `Retry-After` headers (e.g. 900s or 1h HTTP-date) are respected up to 1 hour (T01/T02).
 * - Conservative fallback caps apply only when `Retry-After` is missing/invalid/elapsed.
 */
internal const val MAX_EXPLICIT_RETRY_AFTER_MS: Long = 3_600_000L
internal const val MAX_DURABLE_QUOTA_WINDOW_MS: Long = MAX_EXPLICIT_RETRY_AFTER_MS
internal const val MAX_FALLBACK_QUOTA_WINDOW_MS: Long = 300_000L
internal const val DEFAULT_QUOTA_FALLBACK_MS: Long = 15_000L
internal const val DEFAULT_503_FALLBACK_MS: Long = 300_000L
internal const val MIN_QUOTA_WINDOW_MS: Long = 1_000L

private val RFC_850_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEEE, dd-MMM-yy HH:mm:ss z", Locale.US)
private val ASCTIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE MMM ppd HH:mm:ss yyyy", Locale.US)

private fun parseHttpDateEpochMs(text: String): Long? {
    runCatching {
        return ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }
    runCatching {
        return ZonedDateTime.parse(text, RFC_850_FORMATTER).toInstant().toEpochMilli()
    }
    runCatching {
        return LocalDateTime.parse(text.replace(Regex("\\s+"), " "), ASCTIME_FORMATTER)
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()
    }
    return null
}

/**
 * R514-AUD01: Parses an explicit RFC 9110 `Retry-After` header into milliseconds relative to [nowMs].
 * Returns `0L` for `"0"`, a bounded positive delay for positive delta-seconds or future HTTP-dates
 * (RFC 1123, RFC 850, ANSI C asctime), and `null` when missing, invalid, negative, or already past.
 */
fun parseExplicitRetryAfterMs(
    raw: String?,
    nowMs: Long,
    maxDelayMs: Long = MAX_EXPLICIT_RETRY_AFTER_MS,
): Long? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    text.toLongOrNull()?.let { seconds ->
        if (seconds < 0L) return null
        if (seconds == 0L) return 0L
        val maxSeconds = maxDelayMs / 1_000L
        return if (seconds > maxSeconds) maxDelayMs else (seconds * 1_000L).coerceAtMost(maxDelayMs)
    }
    val dateMs = parseHttpDateEpochMs(text) ?: return null
    val delta = dateMs - nowMs
    return if (delta <= 0L) null else delta.coerceAtMost(maxDelayMs)
}

/**
 * R514-AUD01 / R5.1.5 T01–T02: Overflow-safe RFC 9110 `Retry-After` parser using the caller's injectable clock.
 * Supports delta-seconds plus all RFC 9110 §5.6.7 HTTP-date formats (IMF-fixdate/RFC 1123,
 * obsolete RFC 850, and ANSI C asctime). Explicit valid waits up to [MAX_EXPLICIT_RETRY_AFTER_MS]
 * (e.g. 900s / 3600s) are preserved without clipping to 300s. Invalid, negative, missing, or
 * already-elapsed dates fall back conservatively to [fallbackMs] (bounded to [MAX_FALLBACK_QUOTA_WINDOW_MS]).
 */
fun parseDurableRetryAfterMs(
    raw: String?,
    nowMs: Long,
    maxDelayMs: Long = MAX_EXPLICIT_RETRY_AFTER_MS,
    fallbackMs: Long = DEFAULT_QUOTA_FALLBACK_MS,
): Long {
    val safeFallback = fallbackMs.coerceIn(
        MIN_QUOTA_WINDOW_MS,
        MAX_FALLBACK_QUOTA_WINDOW_MS.coerceAtMost(maxDelayMs.coerceAtLeast(MIN_QUOTA_WINDOW_MS)),
    )
    val explicit = parseExplicitRetryAfterMs(raw, nowMs, maxDelayMs) ?: return safeFallback
    return if (explicit <= 0L) safeFallback else explicit.coerceIn(MIN_QUOTA_WINDOW_MS, maxDelayMs)
}

interface ArtistProviderQuotaAuthority {
    /** Atomically raises the durable cooldown floor for [scope]; never shrinks a longer window. */
    suspend fun recordQuota(scope: ArtistProviderQuotaScope, retryAfterMs: Long): Long

    /** Returns epoch deadline if [scope] is currently paused (clock-regression safe), else `0L`. */
    suspend fun activeCooldownUntil(scope: ArtistProviderQuotaScope): Long

    /** Returns all currently active per-provider deadlines (`deadline > now`). */
    suspend fun activeCooldowns(): Map<ArtistProviderQuotaScope, Long>
}

class RoomArtistProviderQuotaAuthority(
    private val dao: ArtistBulkProviderLeaseDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : ArtistProviderQuotaAuthority {
    override suspend fun recordQuota(scope: ArtistProviderQuotaScope, retryAfterMs: Long): Long {
        val now = clock()
        if (now <= 0L) return 0L
        val bounded = retryAfterMs.coerceIn(MIN_QUOTA_WINDOW_MS, MAX_EXPLICIT_RETRY_AFTER_MS)
        val retryAt = if (now > Long.MAX_VALUE - bounded) Long.MAX_VALUE else now + bounded
        return dao.recordQuotaFloor(scope.key, retryAt, now)
    }

    override suspend fun activeCooldownUntil(scope: ArtistProviderQuotaScope): Long {
        val row = dao.quota(scope.key) ?: return 0L
        return effectiveDeadline(row.nextEligibleAtEpochMs, row.updatedAtEpochMs, clock())
    }

    override suspend fun activeCooldowns(): Map<ArtistProviderQuotaScope, Long> {
        val now = clock()
        return buildMap {
            for (row in dao.quotasWithPrefix("${ArtistProviderQuotaScope.KEY_PREFIX}%")) {
                val deadline = effectiveDeadline(row.nextEligibleAtEpochMs, row.updatedAtEpochMs, now)
                if (deadline > now) {
                    put(ArtistProviderQuotaScope.fromKey(row.provider), deadline)
                }
            }
        }
    }

    private fun effectiveDeadline(nextEligibleMs: Long, updatedAtMs: Long, nowMs: Long): Long {
        if (nextEligibleMs <= 0L) return 0L
        // Backward wall-clock jump guard (AUD01 / Q07): preserve remaining cooldown window instead of bypassing.
        if (nowMs < updatedAtMs) {
            if (nextEligibleMs <= updatedAtMs) return 0L
            val remaining = (nextEligibleMs - updatedAtMs).coerceIn(MIN_QUOTA_WINDOW_MS, MAX_EXPLICIT_RETRY_AFTER_MS)
            return if (nowMs > Long.MAX_VALUE - remaining) Long.MAX_VALUE else nowMs + remaining
        }
        return if (nextEligibleMs > nowMs) nextEligibleMs else 0L
    }
}
