package org.michimusic.mobile.artist

import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A bounded, read-only joint lookup. No store, artwork or write authority is injected. */
internal data class ArtistVariantSearchCredit(val credit: String, val albumTitles: List<String>)
internal enum class ArtistVariantDiscographyStatus { COMPLETE, LIMITED, FAILED }
internal data class ArtistVariantTitleMatch(val localTitle: String, val releaseGroup: ArtistPublicAlbum)
internal data class ArtistVariantDiscoveryCandidate(
    val candidate: ArtistLookupCandidate,
    val foundFor: Set<String>,
    val matches: Map<String, List<ArtistVariantTitleMatch>>,
    val discographyStatus: ArtistVariantDiscographyStatus,
)
internal data class ArtistVariantDiscoveryResult(
    val candidates: List<ArtistVariantDiscoveryCandidate>,
    val failedCredits: Set<String>,
    val totalCandidates: Int,
    val queryCount: Int,
)
internal data class ArtistVariantDiscoveryProgress(val requestsStarted: Int, val requestLimit: Int)

internal class ArtistVariantDiscovery(
    private val artists: ArtistEnrichmentGateway,
    private val discography: ArtistDiscographyGateway,
) {
    companion object {
        const val MAX_CREDITS = 4
        const val MAX_CANDIDATES = 6
        const val MAX_PAGES = 2
        const val MAX_ALBUM_TITLES = 100
        const val MAX_REQUESTS = MAX_CREDITS + MAX_CANDIDATES * MAX_PAGES

        fun accepts(input: List<ArtistVariantSearchCredit>): Boolean =
            input.size in 2..MAX_CREDITS && input.map { it.credit }.distinct().size == input.size &&
                input.all { it.credit.isNotBlank() && it.credit.length <= 120 &&
                    it.credit.none { c -> c.isISOControl() } && it.albumTitles.size <= MAX_ALBUM_TITLES &&
                    it.albumTitles.all { title -> title.isNotBlank() && title.length <= 240 && title.none { c -> c.isISOControl() } } }

        // Deliberately strict: no punctuation removal, fuzzy matches, edition suffix stripping or transliteration.
        private fun titleKey(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)
            .trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    }

    /** The supplied context is checked before and after each provider call and before publication.
     * Consent belongs to the caller. A name/title match is NOT an identity receipt.
     */
    suspend fun search(
        input: List<ArtistVariantSearchCredit>,
        contextCurrent: () -> Boolean,
        onProgress: (ArtistVariantDiscoveryProgress) -> Unit = {},
    ): ArtistVariantDiscoveryResult {
        require(accepts(input)) { "Invalid joint artist lookup" }
        val credits = input.map { it.copy(albumTitles = it.albumTitles.toList()) }
        var calls = 0
        suspend fun check() {
            currentCoroutineContext().ensureActive()
            if (!contextCurrent()) throw CancellationException("Artist variant context revoked")
        }
        suspend fun <T> request(block: suspend () -> T): T {
            check()
            check(calls < MAX_REQUESTS)
            onProgress(ArtistVariantDiscoveryProgress(++calls, MAX_REQUESTS))
            check()
            val result = block()
            check()
            return result
        }
        data class Found(val candidate: ArtistLookupCandidate, val credits: MutableSet<String>)
        val found = linkedMapOf<String, Found>()
        val failed = linkedSetOf<String>()
        for (credit in credits) {
            val candidates = try { request { artists.findCandidates(credit.credit) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed += credit.credit; continue }
            for (candidate in candidates.take(5)) {
                val id = canonicalArtistMbid(candidate.mbid) ?: continue
                if (candidate.name.isBlank()) continue
                found.getOrPut(id) { Found(candidate.copy(mbid = id), linkedSetOf()) }.credits += credit.credit
            }
        }
        // Shared candidates first; deterministic tie-break. Bound discography cost without concealing truncation.
        val chosen = found.values.sortedWith(compareByDescending<Found> { it.credits.size }
            .thenBy { it.candidate.name.lowercase(Locale.ROOT) }.thenBy { it.candidate.mbid }).take(MAX_CANDIDATES)
        val ranked = mutableListOf<ArtistVariantDiscoveryCandidate>()
        for (entry in chosen) {
            val releases = linkedMapOf<String, ArtistPublicAlbum>()
            var status = ArtistVariantDiscographyStatus.LIMITED
            var offset = 0
            var expectedTotal: Int? = null
            repeat(MAX_PAGES) {
                if (status != ArtistVariantDiscographyStatus.LIMITED || offset < 0) return@repeat
                val page = try { request { discography.fetchAlbumGroups(entry.candidate.mbid, offset) } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { status = ArtistVariantDiscographyStatus.FAILED; return@repeat }
                if (page.offset != offset || page.total < 0 || page.nextOffset < offset ||
                    page.nextOffset - offset > 25 || page.nextOffset > page.total || page.albums.size > 25 ||
                    (expectedTotal != null && page.total != expectedTotal) ||
                    (page.nextOffset < page.total && page.nextOffset == offset) ||
                    page.albums.size != page.nextOffset - offset || page.albums.any {
                        canonicalArtistMbid(it.releaseGroupMbid) != it.releaseGroupMbid || it.title.isBlank()
                    }) {
                    status = ArtistVariantDiscographyStatus.FAILED
                    return@repeat
                }
                expectedTotal = page.total
                // An unstable catalogue can repeat a release on a later page. Retain the
                // prior hints but do not claim a complete read of an inconsistent catalogue.
                if (page.albums.map { it.releaseGroupMbid }.distinct().size != page.albums.size ||
                    page.albums.any { it.releaseGroupMbid in releases }) {
                    status = ArtistVariantDiscographyStatus.FAILED
                    return@repeat
                }
                page.albums.forEach { releases[it.releaseGroupMbid] = it }
                if (page.nextOffset >= page.total) status = ArtistVariantDiscographyStatus.COMPLETE
                else if (page.hasMore) offset = page.nextOffset else offset = -1
            }
            val byTitle = releases.values.groupBy { titleKey(it.title) }
            val matches = credits.associate { credit ->
                credit.credit to credit.albumTitles.distinctBy(::titleKey).mapNotNull { local ->
                    // A title with several remote release groups is not an unambiguous title hint.
                    byTitle[titleKey(local)]?.singleOrNull()?.let { ArtistVariantTitleMatch(local, it) }
                }
            }
            ranked += ArtistVariantDiscoveryCandidate(entry.candidate, entry.credits.toSet(), matches, status)
        }
        check()
        return ArtistVariantDiscoveryResult(ranked.sortedWith(
            compareByDescending<ArtistVariantDiscoveryCandidate> { it.matches.values.count { titles -> titles.isNotEmpty() } }
                .thenByDescending { it.matches.values.flatten().map { m -> m.releaseGroup.releaseGroupMbid }.distinct().size }
                .thenByDescending { it.foundFor.size }
                .thenBy { it.candidate.name.lowercase(Locale.ROOT) }.thenBy { it.candidate.mbid }),
            failed.toSet(), found.size, calls)
    }
}
