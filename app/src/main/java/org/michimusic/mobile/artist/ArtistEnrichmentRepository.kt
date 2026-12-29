package org.michimusic.mobile.artist

import android.os.SystemClock
import android.text.Html
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.michimusic.mobile.network.MICHI_HTTP_USER_AGENT
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Explicit, manual-only enrichment for local credits.
 * The panel persists selected profiles via a scoped Room store and may inspect embedded
 * evidence on user request; this gateway itself neither scans tags nor writes to Room.
 * A candidate never becomes an identity association without confirmation.
 */
/** Structured external discography/recording evidence for non-MBID matching (R5.1 §8.3). */
data class ArtistCandidateReleaseEvidence(
    val releaseGroupMbid: String,
    val title: String,
    val creditedNames: Set<String> = emptySet(),
    val isMainArtistCredit: Boolean = true,
)

data class ArtistCandidateRecordingEvidence(
    val recordingMbid: String,
    val title: String,
    val creditedNames: Set<String> = emptySet(),
    val isMainArtistCredit: Boolean = true,
)

data class ArtistCandidateDiscographyEvidence(
    val artistMbid: String,
    val releaseGroups: List<ArtistCandidateReleaseEvidence> = emptyList(),
    val recordings: List<ArtistCandidateRecordingEvidence> = emptyList(),
    val truncated: Boolean = false,
)

/**
 * Explicit transport-level stage selection (AE-AUD05 / E37 / E51).
 * Ensures the repository never fetches biography or portrait endpoints that the
 * user did not authorize for the active operation.
 */
data class ArtistProfileFetchStages(
    val includeBiography: Boolean = true,
    val includePortrait: Boolean = true,
    val includeWikidata: Boolean = true,
) {
    companion object {
        val ALL = ArtistProfileFetchStages()
    }
}

interface ArtistEnrichmentGateway {
    suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate>
    suspend fun confirmedProfile(mbid: String): ArtistExternalProfile

    /** Stage-scoped profile fetch; defaults preserve compatibility with existing fakes. */
    suspend fun confirmedProfile(
        mbid: String,
        stages: ArtistProfileFetchStages,
    ): ArtistExternalProfile = confirmedProfile(mbid)

    /**
     * Explicit retry from the enrichment surface. Bypasses the in-memory profile
     * cache so a transient provider failure is not replayed for an hour.
     */
    suspend fun refreshProfile(mbid: String): ArtistExternalProfile = confirmedProfile(mbid)

    /** Stage-scoped explicit refresh bypassing the in-memory profile cache. */
    suspend fun refreshProfile(
        mbid: String,
        stages: ArtistProfileFetchStages,
    ): ArtistExternalProfile = refreshProfile(mbid)
    /** Explicit-user-only independent credit check. Never updates identity or Room. */
    suspend fun corroborateStructuredCredit(claim: MusicBrainzCreditClaim): MusicBrainzCreditProofResult =
        MusicBrainzCreditProofResult.Blocked(MusicBrainzCreditProofResult.Reason.MISSING_RESPONSE)

    /** Optional structured discography/recording lookup for non-MBID artist resolution (R5.1). */
    suspend fun fetchCandidateEvidence(
        mbid: String,
        includeRecordings: Boolean = true,
        maxReleaseGroups: Int = 50,
        maxRecordings: Int = 50,
        preferredTrackTitles: Set<String> = emptySet(),
    ): ArtistCandidateDiscographyEvidence =
        ArtistCandidateDiscographyEvidence(artistMbid = mbid)
}

class ArtistEnrichmentRepository(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val quotaAuthorityProvider: () -> ArtistProviderQuotaAuthority? = { ArtistEnrichmentService.quotaAuthority },
    private val clock: () -> Long = System::currentTimeMillis,
) : ArtistEnrichmentGateway, ArtistDiscographyGateway, AlbumEnrichmentGateway {
    private val json = Json { ignoreUnknownKeys = true }
    private val discographyCache = ArtistDiscographyPageCache(
        nowMs = { SystemClock.elapsedRealtime() },
    )
    private val profiles = object : LinkedHashMap<String, Pair<Long, ArtistExternalProfile>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, ArtistExternalProfile>>?): Boolean = size > 32
    }

    /** Explicit MI-23 query: same singleton, 1100ms rate gate and HTTPS readJson as artist enrichment. */
    internal suspend fun genreSearchForExplicitAction(
        intent: org.michimusic.core.intelligence.MichiGenreNormalizationPolicy.SearchIntent,
    ): JsonObject {
        // Validate again at the last outbound HTTP boundary; SearchIntent is public.
        if (!org.michimusic.core.intelligence.MichiGenreNormalizationPolicy.isPreparedSearch(intent))
            return JsonObject(emptyMap())
        fun quoted(s: String): String = s.map { c ->
            if (c == '"' || c == '\\' || c == '\r' || c == '\n') ' ' else c
        }.joinToString("")
        val query = "recording:\"${quoted(intent.title)}\" AND artist:\"${quoted(intent.artist)}\"" +
            if (intent.album.isBlank()) "" else " AND release:\"${quoted(intent.album)}\""
        return musicBrainzJson(api("https://musicbrainz.org/ws/2/recording",
            mapOf("query" to query, "fmt" to "json", "limit" to "8")))
    }

    /** Lookup only by a syntactically checked, explicitly chosen recording MBID. */
    internal suspend fun genreRecordingForExplicitAction(id: String): JsonObject {
        val canonical = org.michimusic.core.intelligence.MichiGenreNormalizationPolicy.canonicalMbid(id)
            ?: return JsonObject(emptyMap())
        return musicBrainzJson(api("https://musicbrainz.org/ws/2/recording/$canonical",
            mapOf("inc" to "genres", "fmt" to "json")))
    }

    /** Reuses the shared 1.1s MusicBrainz throttle, HTTPS allowlist and 256KiB cap. */
    override suspend fun corroborateStructuredCredit(claim: MusicBrainzCreditClaim): MusicBrainzCreditProofResult {
        if (claim.recordingMbid.isNullOrBlank() || claim.releaseMbid.isNullOrBlank())
            return MusicBrainzCreditProofResult.Blocked(MusicBrainzCreditProofResult.Reason.MISSING_STRUCTURED_IDS)
        // Validate UUIDs BEFORE forming a path or doing network traffic.
        val preflight = MusicBrainzCreditProof.evaluate(claim,
            MusicBrainzRecordingCredit(claim.recordingMbid, emptySet()),
            MusicBrainzReleaseCredit(claim.releaseMbid, emptySet(), emptySet()))
        if (preflight is MusicBrainzCreditProofResult.Blocked &&
            preflight.reason == MusicBrainzCreditProofResult.Reason.MALFORMED_MBID) return preflight
        return try {
            val recordingJson = musicBrainzJson(api("https://musicbrainz.org/ws/2/recording/${claim.recordingMbid}",
                mapOf("inc" to "artist-credits", "fmt" to "json")))
            val releaseJson = musicBrainzJson(api("https://musicbrainz.org/ws/2/release/${claim.releaseMbid}",
                mapOf("inc" to "recordings+artist-credits", "fmt" to "json")))
            MusicBrainzCreditProof.evaluate(claim,
                MusicBrainzCreditJson.recording(recordingJson), MusicBrainzCreditJson.release(releaseJson))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MusicBrainzCreditProofResult.Blocked(MusicBrainzCreditProofResult.Reason.MISSING_RESPONSE)
        }
    }

    override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
        val query = localCredit.trim().replace(Regex("[\\r\\n\\\"]"), " ").take(120)
        if (query.isBlank()) return emptyList()
        val url = api("https://musicbrainz.org/ws/2/artist", mapOf(
            "query" to "artist:\"$query\"", "fmt" to "json", "limit" to "5",
        ))
        val response = musicBrainzJson(url)
        return (response["artists"] as? JsonArray).orEmpty().mapNotNull { raw ->
            val artist = raw as? JsonObject ?: return@mapNotNull null
            val id = canonicalArtistMbid(artist.string("id")) ?: return@mapNotNull null
            val name = artist.string("name")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            ArtistLookupCandidate(
                mbid = id, name = name,
                disambiguation = artist.string("disambiguation").orEmpty(),
                type = artist.string("type").orEmpty(),
                area = (artist["area"] as? JsonObject)?.string("name").orEmpty(),
            )
        }
    }

    /** Manual album lookup: do not guess an external identity from the local album ID. */
    override suspend fun findAlbumCandidates(title: String, artistCredit: String): List<AlbumHistoryCandidate> {
        val safeTitle = title.trim().replace(Regex("[\\r\\n]"), " ").take(120)
        val safeArtist = artistCredit.trim().replace(Regex("[\\r\\n]"), " ").take(120)
        if (safeTitle.isBlank() || safeArtist.isBlank()) return emptyList()
        val result = musicBrainzJson(api("https://musicbrainz.org/ws/2/release-group", mapOf(
            "query" to musicBrainzAlbumQuery(safeTitle, safeArtist),
            "fmt" to "json", "limit" to "15",
        )))
        return (result["release-groups"] as? JsonArray).orEmpty().mapNotNull { raw ->
            val group = raw as? JsonObject ?: return@mapNotNull null
            val mbid = canonicalAlbumMbid(group.string("id")) ?: return@mapNotNull null
            val candidateTitle = group.string("title") ?: return@mapNotNull null
            val artist = (group["artist-credit"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.string("name") }.joinToString(" ")
            AlbumHistoryCandidate(
                mbid = mbid, title = candidateTitle, creditedArtist = artist,
                firstReleaseDate = group.string("first-release-date")?.takeIf { it.isNotBlank() },
                disambiguation = group.string("disambiguation").orEmpty().take(120),
            )
        }.filter { albumCandidateMatchesLocal(safeTitle, safeArtist, it) }
            .distinctBy { it.mbid }.take(8)
    }

    /** A user-confirmed MusicBrainz release group can link to an attributed Wikipedia intro. */
    override suspend fun albumHistory(confirmedMbid: String): AlbumHistoricalProfile {
        val id = canonicalAlbumMbid(confirmedMbid) ?: throw IllegalArgumentException("MBID del álbum no válido")
        val group = musicBrainzJson(api("https://musicbrainz.org/ws/2/release-group/$id", mapOf(
            "inc" to "url-rels", "fmt" to "json",
        )))
        require(canonicalAlbumMbid(group.string("id")) == id) { "Identidad externa inconsistente" }
        val urls = (group["relations"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val wikipediaUrl = urls.firstOrNull { it.string("type") == "wikipedia" }
            ?.let { (it["url"] as? JsonObject)?.string("resource") }
            ?.takeIf(::allowedWikipediaSource)
        // Wikipedia is optional metadata: a provider error must never erase a confirmed
        // MusicBrainz release-group identity. Reuse the artist gateway's cancellation-
        // safe stage and keep the *resolved* article URL, not a redirecting guess.
        val article = wikipediaUrl?.let { link ->
            stage(ArtistMetadataOutcome.NO_TEXT) { wikipediaExtract(link) }.value
        }
        return AlbumHistoricalProfile(
            mbid = id,
            title = group.string("title").orEmpty(),
            firstReleaseDate = group.string("first-release-date")?.takeIf { it.isNotBlank() },
            disambiguation = group.string("disambiguation").orEmpty(),
            description = article?.text,
            wikipediaUrl = article?.sourceUrl?.takeIf(::allowedWikipediaSource),
        )
    }

    /** Explicit user-triggered query: never invoked by mosaic scrolling or name search. */
    override suspend fun fetchAlbumGroups(confirmedMbid: String, offset: Int): ArtistDiscographyPage {
        val id = canonicalArtistMbid(confirmedMbid) ?: throw IllegalArgumentException("MBID no válido")
        require(offset in 0..999) { "Página fuera de límite" }
        discographyCache.get(id, offset)?.let { return it }
        val response = musicBrainzJson(api("https://musicbrainz.org/ws/2/release-group", mapOf(
            "artist" to id, "type" to "album", "fmt" to "json", "limit" to "25",
            "offset" to offset.toString(),
        )))
        val page = parseMusicBrainzAlbumGroups(response, offset)
        discographyCache.put(id, offset, page)
        return page
    }

    override suspend fun fetchCandidateEvidence(
        mbid: String,
        includeRecordings: Boolean,
        maxReleaseGroups: Int,
        maxRecordings: Int,
        preferredTrackTitles: Set<String>,
    ): ArtistCandidateDiscographyEvidence {
        val id = canonicalArtistMbid(mbid) ?: throw IllegalArgumentException("MBID no válido")
        val rgLimit = maxReleaseGroups.coerceIn(1, 100)
        val rgJson = musicBrainzJson(
            api(
                "https://musicbrainz.org/ws/2/release-group",
                mapOf(
                    "artist" to id,
                    "fmt" to "json",
                    "limit" to rgLimit.toString(),
                    "inc" to "artist-credits",
                ),
            ),
        )
        val rgCount = (rgJson["release-group-count"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val releaseGroups = (rgJson["release-groups"] as? JsonArray).orEmpty().mapNotNull { raw ->
            val obj = raw as? JsonObject ?: return@mapNotNull null
            val rgId = canonicalAlbumMbid(obj.string("id")) ?: return@mapNotNull null
            val title = obj.string("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val creditArray = (obj["artist-credit"] as? JsonArray).orEmpty()
            val creditedNames = creditArray.mapNotNull { entry ->
                val creditObj = entry as? JsonObject ?: return@mapNotNull null
                creditObj.string("name")?.takeIf { it.isNotBlank() }
                    ?: (creditObj["artist"] as? JsonObject)?.string("name")?.takeIf { it.isNotBlank() }
            }.toSet()
            val isMain = creditArray.isEmpty() || creditArray.any { entry ->
                val creditObj = entry as? JsonObject ?: return@any false
                canonicalArtistMbid((creditObj["artist"] as? JsonObject)?.string("id")) == id
            }
            ArtistCandidateReleaseEvidence(rgId, title, creditedNames, isMain)
        }
        var recTruncated = false
        val parsedRecordings = if (includeRecordings) {
            val recLimit = maxRecordings.coerceIn(1, 100)
            val recJson = musicBrainzJson(
                api(
                    "https://musicbrainz.org/ws/2/recording",
                    mapOf(
                        "artist" to id,
                        "fmt" to "json",
                        "limit" to recLimit.toString(),
                        "inc" to "artist-credits",
                    ),
                ),
            )
            val recCount = (recJson["recording-count"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
            recTruncated = recCount > recLimit
            val baseList = (recJson["recordings"] as? JsonArray).orEmpty().mapNotNull { raw ->
                parseCandidateRecording(raw, id)
            }.toMutableList()
            if (recTruncated && preferredTrackTitles.isNotEmpty()) {
                val baseNormalized = baseList.map { ArtistIdentityResolutionEngine.normalizedAlbumKey(it.title) }.toSet()
                val missingTargets = preferredTrackTitles
                    .filter { ArtistIdentityResolutionEngine.normalizedAlbumKey(it) !in baseNormalized }
                    .map {
                        it.replace("\"", "")
                            .replace("\\", "")
                            .replace("\r", " ")
                            .replace("\n", " ")
                            .trim()
                            .take(80)
                    }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(2)
                if (missingTargets.isNotEmpty()) {
                    val seenIds = baseList.mapTo(mutableSetOf()) { it.recordingMbid }
                    for (title in missingTargets) {
                        val targetedJson = musicBrainzJson(
                            api(
                                "https://musicbrainz.org/ws/2/recording",
                                mapOf(
                                    "query" to "arid:$id AND recording:\"$title\"",
                                    "fmt" to "json",
                                    "limit" to "5",
                                ),
                            ),
                        )
                        (targetedJson["recordings"] as? JsonArray).orEmpty().forEach { raw ->
                            val parsed = parseCandidateRecording(raw, id) ?: return@forEach
                            if (seenIds.add(parsed.recordingMbid)) baseList += parsed
                        }
                    }
                }
            }
            baseList
        } else {
            emptyList()
        }
        return ArtistCandidateDiscographyEvidence(
            artistMbid = id,
            releaseGroups = releaseGroups,
            recordings = parsedRecordings,
            truncated = (rgCount > rgLimit) || recTruncated,
        )
    }

    private fun parseCandidateRecording(raw: kotlinx.serialization.json.JsonElement, artistId: String): ArtistCandidateRecordingEvidence? {
        val obj = raw as? JsonObject ?: return null
        val recId = canonicalArtistMbid(obj.string("id")) ?: return null
        val title = obj.string("title")?.takeIf { it.isNotBlank() } ?: return null
        val creditArray = (obj["artist-credit"] as? JsonArray).orEmpty()
        val creditedNames = creditArray.mapNotNull { entry ->
            val creditObj = entry as? JsonObject ?: return@mapNotNull null
            creditObj.string("name")?.takeIf { it.isNotBlank() }
                ?: (creditObj["artist"] as? JsonObject)?.string("name")?.takeIf { it.isNotBlank() }
        }.toSet()
        val isMain = creditArray.isEmpty() || creditArray.any { entry ->
            val creditObj = entry as? JsonObject ?: return@any false
            canonicalArtistMbid((creditObj["artist"] as? JsonObject)?.string("id")) == artistId
        }
        return ArtistCandidateRecordingEvidence(recId, title, creditedNames, isMain)
    }

    override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile =
        loadProfile(mbid, forceRefresh = false, stages = ArtistProfileFetchStages.ALL)

    override suspend fun confirmedProfile(
        mbid: String,
        stages: ArtistProfileFetchStages,
    ): ArtistExternalProfile = loadProfile(mbid, forceRefresh = false, stages = stages)

    override suspend fun refreshProfile(mbid: String): ArtistExternalProfile =
        loadProfile(mbid, forceRefresh = true, stages = ArtistProfileFetchStages.ALL)

    override suspend fun refreshProfile(
        mbid: String,
        stages: ArtistProfileFetchStages,
    ): ArtistExternalProfile = loadProfile(mbid, forceRefresh = true, stages = stages)

    private fun coversStages(
        cached: ArtistExternalProfile,
        stages: ArtistProfileFetchStages,
    ): Boolean {
        val bioCovered = !stages.includeBiography ||
            (cached.biographyOutcome != null && cached.biographyOutcome !in setOf(
                ArtistMetadataOutcome.HTTP_ERROR,
                ArtistMetadataOutcome.TIMEOUT,
                ArtistMetadataOutcome.NETWORK_ERROR,
                ArtistMetadataOutcome.DECODE_ERROR,
            ))
        val portraitCovered = !stages.includePortrait ||
            (cached.portraitOutcome != null && cached.portraitOutcome !in setOf(
                ArtistMetadataOutcome.HTTP_ERROR,
                ArtistMetadataOutcome.TIMEOUT,
                ArtistMetadataOutcome.NETWORK_ERROR,
                ArtistMetadataOutcome.DECODE_ERROR,
            ))
        val wikidataCovered = !stages.includeWikidata ||
            !cached.wikidataQid.isNullOrBlank() ||
            cached.biographyOutcome == ArtistMetadataOutcome.NO_IDENTITY
        return bioCovered && portraitCovered && wikidataCovered
    }

    private suspend fun loadProfile(
        mbid: String,
        forceRefresh: Boolean,
        stages: ArtistProfileFetchStages,
    ): ArtistExternalProfile {
        val id = canonicalArtistMbid(mbid) ?: throw IllegalArgumentException("MBID no válido")
        val existingCached = synchronized(profiles) {
            profiles[id]?.takeIf { SystemClock.elapsedRealtime() - it.first < 60 * 60 * 1000L }?.second
        }
        if (!forceRefresh && existingCached != null && coversStages(existingCached, stages)) {
            return existingCached
        }
        val artist = musicBrainzJson(api("https://musicbrainz.org/ws/2/artist/$id", mapOf(
            "inc" to "url-rels", "fmt" to "json",
        )))
        val links = (artist["relations"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        fun related(type: String): String? = links.firstOrNull { it.string("type") == type }
            ?.let { (it["url"] as? JsonObject)?.string("resource") }
        val wikipediaUrl = related("wikipedia")
        val wikidataUrl = related("wikidata")

        // Stage-isolated transport (AE-AUD05 / E37 / E51):
        // - Biography executes direct Wikipedia extract ONLY when `includeBiography` is true.
        // - Wikidata executes ONLY when portrait/wikidata is requested OR biography lacks a direct
        //   Wikipedia relation and needs the sitelink fallback.
        // - Portrait (Commons P18) executes ONLY when `includePortrait` is true.
        val needDirectWikipedia = stages.includeBiography && wikipediaUrl != null
        val directBio: Stage<WikipediaArticle>? = if (needDirectWikipedia) {
            stage(ArtistMetadataOutcome.NO_TEXT) { wikipediaExtract(wikipediaUrl!!) }
        } else {
            null
        }
        val bioNeedsWikidataFallback = stages.includeBiography && (directBio == null || directBio.value == null)
        val needWikidata = stages.includePortrait || stages.includeWikidata || bioNeedsWikidataFallback
        val wikidata = if (needWikidata) {
            wikidataSnapshot(wikidataUrl)
        } else {
            Stage(null, ArtistMetadataOutcome.NO_IDENTITY)
        }
        val biography: Stage<WikipediaArticle>? = if (stages.includeBiography) {
            if (directBio != null && directBio.value != null) {
                directBio
            } else {
                val baseDirect = directBio ?: Stage(null, ArtistMetadataOutcome.NO_IDENTITY)
                val snapshot = wikidata.value
                val fallback = if (snapshot == null) {
                    Stage(null, wikidata.outcome)
                } else {
                    val article = sitelinkArticle(snapshot.entity)
                    if (article == null) Stage(null, ArtistMetadataOutcome.NO_SITELINK)
                    else stage(ArtistMetadataOutcome.NO_TEXT) { wikipediaExtract(article) }
                }
                if (fallback.value != null) fallback
                else {
                    val informative = baseDirect.outcome.takeIf {
                        it == ArtistMetadataOutcome.HTTP_ERROR || it == ArtistMetadataOutcome.TIMEOUT ||
                            it == ArtistMetadataOutcome.NETWORK_ERROR || it == ArtistMetadataOutcome.DECODE_ERROR
                    }
                    Stage(null, informative ?: fallback.outcome)
                }
            }
        } else {
            null
        }
        val portrait: Stage<CommonsPortrait>? = if (stages.includePortrait) {
            portraitStage(wikidata)
        } else {
            null
        }

        val result = ArtistExternalProfile(
            mbid = id,
            name = artist.string("name").orEmpty(),
            disambiguation = artist.string("disambiguation").orEmpty(),
            type = artist.string("type").orEmpty(),
            area = (artist["area"] as? JsonObject)?.string("name").orEmpty(),
            biography = biography?.value?.text,
            biographySourceUrl = biography?.value?.sourceUrl,
            portrait = portrait?.value,
            biographyOutcome = biography?.outcome,
            portraitOutcome = portrait?.outcome,
            wikidataQid = if (needWikidata) wikidata.value?.qid else existingCached?.wikidataQid,
        )
        val transientBio = stages.includeBiography && result.biographyOutcome in setOf(
            ArtistMetadataOutcome.HTTP_ERROR,
            ArtistMetadataOutcome.TIMEOUT,
            ArtistMetadataOutcome.NETWORK_ERROR,
            ArtistMetadataOutcome.DECODE_ERROR,
        )
        val transientPortrait = stages.includePortrait && result.portraitOutcome in setOf(
            ArtistMetadataOutcome.HTTP_ERROR,
            ArtistMetadataOutcome.TIMEOUT,
            ArtistMetadataOutcome.NETWORK_ERROR,
            ArtistMetadataOutcome.DECODE_ERROR,
        )
        if (!transientBio && !transientPortrait) {
            synchronized(profiles) {
                val prior = if (forceRefresh) null else profiles[id]?.takeIf {
                    SystemClock.elapsedRealtime() - it.first < 60 * 60 * 1000L
                }?.second
                val merged = if (prior == null) {
                    result
                } else {
                    result.copy(
                        biography = if (stages.includeBiography) result.biography else prior.biography,
                        biographySourceUrl = if (stages.includeBiography) result.biographySourceUrl else prior.biographySourceUrl,
                        biographyOutcome = if (stages.includeBiography) result.biographyOutcome else prior.biographyOutcome,
                        portrait = if (stages.includePortrait) result.portrait else prior.portrait,
                        portraitOutcome = if (stages.includePortrait) result.portraitOutcome else prior.portraitOutcome,
                        wikidataQid = result.wikidataQid ?: prior.wikidataQid,
                    )
                }
                profiles[id] = SystemClock.elapsedRealtime() to merged
            }
        }
        return result
    }

    private class WikipediaArticle(val text: String, val sourceUrl: String)

    private class WikidataSnapshot(val qid: String, val entity: JsonObject)

    private class Stage<out T>(val value: T?, val outcome: ArtistMetadataOutcome)

    /** Internal marker: the stage knows exactly why it produced no value. */
    private class MetadataFailure(
        val outcome: ArtistMetadataOutcome,
        cause: Throwable? = null,
    ) : Exception(cause)

    private suspend fun <T : Any> stage(
        emptyOutcome: ArtistMetadataOutcome,
        block: suspend () -> T?,
    ): Stage<T> = try {
        val value = block()
        Stage(value, if (value == null) emptyOutcome else ArtistMetadataOutcome.SUCCESS)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (quota: ArtistProviderQuotaException) {
        throw quota
    } catch (failure: MetadataFailure) {
        Stage(null, failure.outcome)
    } catch (error: Exception) {
        Stage(null, outcomeFor(error))
    }

    private fun outcomeFor(error: Throwable): ArtistMetadataOutcome = when {
        error is ProviderHttpException -> ArtistMetadataOutcome.HTTP_ERROR
        error is ArtistProviderQuotaException -> ArtistMetadataOutcome.HTTP_ERROR
        error is java.net.SocketTimeoutException -> ArtistMetadataOutcome.TIMEOUT
        error is java.io.InterruptedIOException -> ArtistMetadataOutcome.TIMEOUT
        error is java.io.IOException -> ArtistMetadataOutcome.NETWORK_ERROR
        error is kotlinx.serialization.SerializationException -> ArtistMetadataOutcome.DECODE_ERROR
        else -> ArtistMetadataOutcome.DECODE_ERROR
    }

    private suspend fun wikidataSnapshot(link: String?): Stage<WikidataSnapshot> {
        if (link == null) return Stage(null, ArtistMetadataOutcome.NO_IDENTITY)
        return stage(ArtistMetadataOutcome.DECODE_ERROR) {
            val qid = wikidataQid(link)
                ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
            val item = readJson(api("https://www.wikidata.org/w/api.php", mapOf(
                "action" to "wbgetentities", "ids" to qid,
                "props" to "claims|sitelinks", "sitefilter" to "eswiki|enwiki",
                "format" to "json",
            )))
            val entity = ((item["entities"] as? JsonObject)?.get(qid) as? JsonObject)
                ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
            if (entity["missing"] != null) {
                throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
            }
            WikidataSnapshot(qid, entity)
        }
    }

    private suspend fun portraitStage(wikidata: Stage<WikidataSnapshot>): Stage<CommonsPortrait> {
        val snapshot = wikidata.value ?: return Stage(null, wikidata.outcome)
        return stage(ArtistMetadataOutcome.NO_P18) { commonsPortrait(snapshot.entity) }
    }

    private fun wikidataQid(link: String): String? {
        val parsed = link.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "https" || parsed.host != "www.wikidata.org") return null
        return parsed.pathSegments.lastOrNull()
            ?.takeIf { Regex("^Q[1-9][0-9]{0,10}$").matches(it) }
    }

    /** Prefer the Spanish article, then English; both come from the verified QID. */
    private fun sitelinkArticle(entity: JsonObject): String? {
        val sitelinks = entity["sitelinks"] as? JsonObject ?: return null
        for (site in listOf("eswiki", "enwiki")) {
            val title = (sitelinks[site] as? JsonObject)?.string("title")
                ?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 } ?: continue
            val url = wikipediaArticleUrl(site.removeSuffix("wiki") + ".wikipedia.org", title)
                ?: continue
            if (allowedWikipediaSource(url)) return url
        }
        return null
    }

    private fun wikipediaArticleUrl(host: String, title: String): String? =
        "https://$host/wiki/".toHttpUrlOrNull()?.newBuilder()
            ?.addPathSegment(title.replace(' ', '_'))?.build()?.toString()
            ?.takeIf(::allowedWikipediaSource)

    private suspend fun wikipediaExtract(link: String): WikipediaArticle {
        val article = link.toHttpUrlOrNull()
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        if (article.scheme != "https" ||
            !Regex("^[a-z-]{2,12}\\.wikipedia\\.org$").matches(article.host)
        ) {
            throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        }
        if (article.pathSegments.firstOrNull() != "wiki") {
            throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        }
        val title = article.pathSegments.drop(1).joinToString("/").take(160)
        if (title.isBlank()) throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        val data = readJson(api("https://${article.host}/w/api.php", mapOf(
            "action" to "query", "prop" to "extracts", "exintro" to "1",
            "explaintext" to "1", "format" to "json", "redirects" to "1",
            "titles" to title,
        )))
        val pages = ((data["query"] as? JsonObject)?.get("pages") as? JsonObject)
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        val page = pages.values.firstOrNull() as? JsonObject
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        if (page["missing"] != null) {
            throw MetadataFailure(ArtistMetadataOutcome.NO_TEXT)
        }
        val text = page.string("extract")?.trim()?.take(850)
            ?.takeIf(String::isNotBlank)
            ?: throw MetadataFailure(ArtistMetadataOutcome.NO_TEXT)
        // The API resolves redirects; the stored source must be the exact
        // article that produced the text, never the redirecting title.
        val resolvedTitle = page.string("title")?.takeIf(String::isNotBlank) ?: title
        val sourceUrl = wikipediaArticleUrl(article.host, resolvedTitle)
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        return WikipediaArticle(text, sourceUrl)
    }

    private suspend fun commonsPortrait(entity: JsonObject): CommonsPortrait {
        val claims = entity["claims"] as? JsonObject
            ?: throw MetadataFailure(ArtistMetadataOutcome.NO_P18)
        val photo = (claims["P18"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: throw MetadataFailure(ArtistMetadataOutcome.NO_P18)
        val claim = photo["mainsnak"] as? JsonObject
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        val data = claim["datavalue"] as? JsonObject
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        val filename = data.string("value")?.take(180)
        if (filename.isNullOrBlank() || '/' in filename || '\\' in filename) {
            throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        }
        val image = readJson(api("https://commons.wikimedia.org/w/api.php", mapOf(
            "action" to "query", "prop" to "imageinfo", "iiprop" to "url|extmetadata",
            "iiurlwidth" to "640", "titles" to "File:$filename", "format" to "json",
        )))
        val pages = ((image["query"] as? JsonObject)?.get("pages") as? JsonObject)
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        val record = pages.values.firstOrNull() as? JsonObject
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        val imageInfo = (record["imageinfo"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        val meta = imageInfo["extmetadata"] as? JsonObject
            ?: throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        fun metaText(field: String): String =
            ((meta[field] as? JsonObject)?.string("value")).orEmpty()
        // Commons commonly stores the literal string "None" in Attribution
        // when no special credit is required; the file author is then the
        // truthful attribution. Treating "None" as a credit would show users
        // a meaningless label and must not satisfy the attribution gate.
        fun meaningful(value: String): String = value.trim().takeUnless {
            it.isEmpty() || it.equals("none", ignoreCase = true) || it.equals("null", ignoreCase = true)
        }.orEmpty()
        val attributionHtml = meaningful(metaText("Attribution"))
            .ifBlank { metaText("Artist") }
        val plainAttribution = Html.fromHtml(attributionHtml, Html.FROM_HTML_MODE_COMPACT)
            .toString().trim().take(500)
        if (!allowedPortraitAttribution(plainAttribution)) {
            throw MetadataFailure(ArtistMetadataOutcome.BAD_ATTRIBUTION)
        }
        val portrait = CommonsPortrait(
            imageUrl = imageInfo.string("thumburl").orEmpty(),
            commonsPageUrl = imageInfo.string("descriptionurl").orEmpty(),
            license = metaText("LicenseShortName"),
            licenseUrl = metaText("LicenseUrl"),
            attribution = plainAttribution,
        )
        if (!allowedPortraitLicense(portrait.license)) {
            throw MetadataFailure(ArtistMetadataOutcome.NO_ALLOWED_LICENSE)
        }
        if (!allowedPortraitUrls(portrait)) {
            throw MetadataFailure(ArtistMetadataOutcome.DECODE_ERROR)
        }
        if (!allowedCommonsPortrait(portrait)) {
            throw MetadataFailure(ArtistMetadataOutcome.NO_ALLOWED_LICENSE)
        }
        return portrait
    }

    private suspend fun musicBrainzJson(url: String): JsonObject = readJson(
        url, beforeAttempt = { ArtistMusicBrainzSharedRateGate.awaitAttempt() },
    )

    private fun api(base: String, args: Map<String, String>): String {
        val builder = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
        args.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }

    /** Retry only throttled/transient provider replies; never retry parsing or permission errors. */
    private suspend fun readJson(
        url: String, beforeAttempt: suspend () -> Unit = {},
    ): JsonObject {
        val host = url.toHttpUrlOrNull()?.host
        val scope = ArtistProviderQuotaScope.forHost(host)
        val authority = quotaAuthorityProvider()
        var retries = 0
        while (true) {
            // R5.1.5 T04 / T07: Re-check durable cooldown on EVERY attempt (including retries)
            // without calling recordQuota on local denials.
            val activeUntil = authority?.activeCooldownUntil(scope) ?: 0L
            val nowCheck = clock()
            if (activeUntil > nowCheck) {
                throw ArtistProviderQuotaException(
                    retryAfterMs = (activeUntil - nowCheck).coerceAtLeast(MIN_QUOTA_WINDOW_MS),
                    providerScopeKey = scope.key,
                    providerHost = host,
                    statusCode = 429,
                )
            }
            // Guard EVERY MusicBrainz attempt, including 429/503 retries. Non-MB providers
            // retain their existing behavior; no new dispatch path is introduced.
            beforeAttempt()
            try {
                return readJsonOnce(url)
            } catch (e: ProviderHttpException) {
                if (e.status != 429 && e.status != 503) throw e
                val durableWait = e.durableRetryAfterMs.coerceIn(MIN_QUOTA_WINDOW_MS, MAX_EXPLICIT_RETRY_AFTER_MS)
                val exceedsInlineRetryWindow = e.explicitRetryAfterMs != null && e.explicitRetryAfterMs > MAX_RETRY_AFTER_MS
                if (retries >= 2 || exceedsInlineRetryWindow) {
                    authority?.recordQuota(scope, durableWait)
                    throw ArtistProviderQuotaException(
                        retryAfterMs = durableWait,
                        providerScopeKey = scope.key,
                        providerHost = e.host ?: host,
                        statusCode = e.status,
                    )
                }
                // Honour explicit Retry-After when within the inline window; otherwise back off
                // exponentially. Both paths are capped so a hostile header cannot stall UI.
                val wait = e.explicitRetryAfterMs ?: (1_000L shl retries)
                if (wait > 0L) {
                    delay(wait.coerceAtMost(MAX_RETRY_AFTER_MS))
                }
                retries++
            }
        }
    }

    private class ProviderHttpException(
        val status: Int,
        val retryAfterMs: Long = 0L,
        val durableRetryAfterMs: Long = DEFAULT_QUOTA_FALLBACK_MS,
        val explicitRetryAfterMs: Long? = null,
        val host: String? = null,
    ) : IOException("Proveedor HTTP $status")

    private suspend fun readJsonOnce(url: String): JsonObject = suspendCancellableCoroutine { continuation ->
        val endpoint = url.toHttpUrlOrNull()
        if (endpoint == null) {
            continuation.resumeWithException(IOException("URL inválida"))
            return@suspendCancellableCoroutine
        }
        val allowed = endpoint.scheme == "https" && (
            endpoint.host == "musicbrainz.org" || endpoint.host == "www.wikidata.org" ||
                endpoint.host == "commons.wikimedia.org" || endpoint.host.endsWith(".wikipedia.org")
        )
        if (!allowed) {
            continuation.resumeWithException(IOException("Origen de metadatos no autorizado"))
            return@suspendCancellableCoroutine
        }
        val request = Request.Builder().url(endpoint)
            .header("User-Agent", MICHI_HTTP_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        if (!it.isSuccessful) {
                            val rawRetry = it.header("Retry-After")
                            val now = clock()
                            val fallback = if (it.code == 503) DEFAULT_503_FALLBACK_MS else DEFAULT_QUOTA_FALLBACK_MS
                            throw ProviderHttpException(
                                status = it.code,
                                retryAfterMs = retryAfterDelayMs(rawRetry),
                                durableRetryAfterMs = parseDurableRetryAfterMs(rawRetry, now, MAX_EXPLICIT_RETRY_AFTER_MS, fallback),
                                explicitRetryAfterMs = parseExplicitRetryAfterMs(rawRetry, now, MAX_EXPLICIT_RETRY_AFTER_MS),
                                host = endpoint.host,
                            )
                        }
                        if (it.header("Content-Type")?.contains("json", ignoreCase = true) != true) {
                            throw IOException("Proveedor no devolvió JSON")
                        }
                        val bytes = it.body?.byteStream()?.use { stream ->
                            val buffer = ByteArray(8192)
                            val output = ByteArrayOutputStream()
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                if (output.size() + count > 256 * 1024) {
                                    throw IOException("Respuesta de metadatos demasiado grande")
                                }
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        } ?: throw IOException("Respuesta vacía")
                        (json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject)
                            ?: throw IOException("Estructura JSON no válida")
                    }
                    if (continuation.isActive) continuation.resume(result)
                } catch (error: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        })
    }

    private fun JsonObject.string(field: String): String? =
        (get(field) as? JsonPrimitive)?.contentOrNull
}

/** One shared rate limiter and bounded volatile cache for all artist-detail screens. */
object ArtistEnrichmentService {
    @Volatile
    private var testingGatewayOverride: ArtistEnrichmentGateway? = null

    @Volatile
    var quotaAuthority: ArtistProviderQuotaAuthority? = null

    val repository: ArtistEnrichmentRepository by lazy { ArtistEnrichmentRepository() }

    val gateway: ArtistEnrichmentGateway
        get() = testingGatewayOverride ?: repository

    @androidx.annotation.VisibleForTesting
    fun setTestingGatewayOverride(override: ArtistEnrichmentGateway?) {
        testingGatewayOverride = override
    }
}

/** Upper bound for any provider-requested wait, so a header cannot freeze the screen. */
internal const val MAX_RETRY_AFTER_MS: Long = 5_000L

/**
 * Parses `Retry-After` in seconds (the only form Wikimedia and MusicBrainz send) into a
 * bounded delay. HTTP-date values and garbage return 0, which falls back to backoff.
 */
internal fun retryAfterDelayMs(raw: String?): Long =
    boundedProviderRetryAfterMs(raw, MAX_RETRY_AFTER_MS)
