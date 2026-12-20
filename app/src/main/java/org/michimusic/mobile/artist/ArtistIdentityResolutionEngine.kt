package org.michimusic.mobile.artist

import java.text.Normalizer
import java.util.Locale

/**
 * Annex C R4.2 / R4-IDENT-03 deterministic 4-fact artist identity resolution engine.
 *
 * Strictly separates:
 * 1. Local musical ownership (membership/owner verified per occurrence)
 * 2. Internal artist identity (stable ID, preferred name, aliases)
 * 3. External artist identity (MusicBrainz artist MBID with structured evidence)
 * 4. Recording/release corroboration (strong embedded MBID proof — never required merely
 *    to resolve an artist biography or portrait!)
 */
enum class ArtistIdentityResolutionClass {
    /** Confirmed internal + valid external identity with no stale/conflict lease. */
    RESUELTA,
    /** Single coherent external candidate supported by independent structured evidence (no contradictions). */
    ALTA_CONFIANZA,
    /** Plausible variant/candidate, uniqueness or role not yet proven; user review required. */
    PROBABLE,
    /** Multiple comparable candidates, conflicting MBIDs, homonym, or feat./compilation credit. */
    AMBIGUA_CONFLICTO,
    /** User-approved local-only group without attributing any external MBID. */
    SOLO_LOCAL,
    /** Search completed cleanly with zero matching external candidates. */
    SIN_FUENTE,
    /** Missing local owner, permission, epoch, or offline gate preventing this action. */
    BLOQUEADA,
    /** Transient HTTP/network/provider error; preserves successes and permits selective retry. */
    ERROR_TEMPORAL,
}

enum class ArtistIdentityEvidenceLevel {
    TRACK_CORROBORATED,
    ARTIST_PROFILE_RESOLVED,
    LOCAL_ONLY,
    NONE,
}

data class ArtistLocalEvidenceInput(
    val libraryId: String?,
    val literalCredit: String,
    val albumTitles: Set<String>,
    val trackTitles: Set<String>,
    val trackDurationsMs: List<Long>,
    val embeddedArtistMbids: Set<String>,
    val embeddedRecordingMbids: Set<String>,
    val embeddedReleaseMbids: Set<String>,
    val hasVerifiedLocalOwner: Boolean,
    val existingConfirmedMbid: String? = null,
    val isUserLocalOnly: Boolean = false,
)

data class ArtistExternalCandidateInput(
    val mbid: String,
    val name: String,
    val disambiguation: String? = null,
    val artistType: String? = null,
    val country: String? = null,
    val releaseGroupTitles: Set<String> = emptySet(),
    val recordingTitles: Set<String> = emptySet(),
)

data class ArtistIdentityDecision(
    val resolutionClass: ArtistIdentityResolutionClass,
    val evidenceLevel: ArtistIdentityEvidenceLevel,
    val proposedMbid: String?,
    val proposedPreferredName: String,
    val matchedAlbums: Set<String>,
    val explanationEs: String,
)

object ArtistIdentityResolutionEngine {

    private val COLLAB_REGEX = Regex(
        "\\b(feat\\.?|ft\\.?|featuring|with|vs\\.?|&|;|/)\\b|;|,",
        RegexOption.IGNORE_CASE,
    )
    private val VARIOUS_NAMES = setOf(
        "various artists", "varios artistas", "varios", "various", "soundtrack", "bso", "ost",
    )

    /** Safe NFD diacritic-folded lookup key strictly for discovery/matching (never auto-merge!). */
    fun discoveryKey(credit: String): String {
        val decomposed = Normalizer.normalize(credit.trim(), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\u2018\\u2019\\u0060\\u00B4]"), "'")
            .replace(Regex("[\\u2010\\u2011\\u2012\\u2013\\u2014\\u2015\\u2212]"), "-")
            .replace(Regex("[^\\p{L}\\p{N}]"), "")
    }

    /** Normalized album title key ignoring punctuation and diacritics for structured correlation. */
    fun normalizedAlbumKey(title: String): String {
        val decomposed = Normalizer.normalize(title.trim(), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace("&", " and ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
    }

    fun isCompilationOrCollaboration(literalCredit: String): Boolean {
        val folded = literalCredit.trim().lowercase(Locale.ROOT)
        if (folded in VARIOUS_NAMES) return true
        return COLLAB_REGEX.containsMatchIn(literalCredit)
    }

    /**
     * Classifies one literal artist credit context without ever fabricating MBIDs or
     * promoting MISSING_TAGS to CORROBORATED.
     */
    fun classify(
        local: ArtistLocalEvidenceInput,
        candidates: List<ArtistExternalCandidateInput>,
        networkAttemptFailed: Boolean = false,
        searchCompleted: Boolean = true,
    ): ArtistIdentityDecision {
        // 1. Existing user-locked local-only identity (no external MBID invented).
        if (local.isUserLocalOnly) {
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.SOLO_LOCAL,
                evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Identidad local confirmada por el usuario (sin MBID externo).",
            )
        }

        // 2. Ownership boundary first: reading in All never grants write authority.
        if (!local.hasVerifiedLocalOwner || local.libraryId.isNullOrBlank()) {
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.BLOQUEADA,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Pistas sin propietario local verificable. Usa Reconciliar biblioteca local.",
            )
        }

        // 3. Previously confirmed external identity remains resolved.
        val confirmed = local.existingConfirmedMbid?.trim()?.takeIf { it.isNotEmpty() }
        if (confirmed != null) {
            val strongTrack = local.embeddedArtistMbids.size == 1 &&
                local.embeddedArtistMbids.single().equals(confirmed, ignoreCase = true) &&
                local.embeddedRecordingMbids.isNotEmpty() &&
                local.embeddedReleaseMbids.isNotEmpty()
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.RESUELTA,
                evidenceLevel = if (strongTrack) ArtistIdentityEvidenceLevel.TRACK_CORROBORATED
                else ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
                proposedMbid = confirmed,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = local.albumTitles,
                explanationEs = if (strongTrack) {
                    "Identidad y grabaciones corroboradas con MBID."
                } else {
                    "Identidad de artista confirmada para perfil (grabaciones sin MBID incrustado)."
                },
            )
        }

        // 4. Conflicting embedded artist MBIDs never auto-merge.
        if (local.embeddedArtistMbids.size > 1) {
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Las etiquetas locales contienen varios MBID de artista incompatibles.",
            )
        }

        // 5. Collaborations / feat. / Various Artists are preserved for manual review.
        if (isCompilationOrCollaboration(local.literalCredit)) {
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Crédito compuesto o recopilatorio; se conserva separado para evitar fusiones erróneas.",
            )
        }

        // 6. Transient provider error is NEVER reported as SIN_FUENTE.
        if (networkAttemptFailed && candidates.isEmpty()) {
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.ERROR_TEMPORAL,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Fallo temporal al consultar proveedor externo; puedes reintentar.",
            )
        }

        if (!searchCompleted) {
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.BLOQUEADA,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Pendiente de consulta externa autorizada.",
            )
        }

        if (candidates.isEmpty()) {
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.SIN_FUENTE,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Sin coincidencias en el proveedor externo. Puedes crear una identidad solo local.",
            )
        }

        // 7. Correlate candidates by embedded MBID OR structured album/recording evidence (non-MBID path!).
        val localKey = discoveryKey(local.literalCredit)
        val localAlbums = local.albumTitles.map(::normalizedAlbumKey).filter { it.isNotEmpty() }.toSet()
        val localTracks = local.trackTitles.map(::normalizedAlbumKey).filter { it.isNotEmpty() }.toSet()

        val strongEmbeddedMbid = local.embeddedArtistMbids.singleOrNull()
        if (strongEmbeddedMbid != null) {
            val match = candidates.singleOrNull { it.mbid.equals(strongEmbeddedMbid, ignoreCase = true) }
            if (match != null) {
                val trackProof = local.embeddedRecordingMbids.isNotEmpty() && local.embeddedReleaseMbids.isNotEmpty()
                return ArtistIdentityDecision(
                    resolutionClass = ArtistIdentityResolutionClass.ALTA_CONFIANZA,
                    evidenceLevel = if (trackProof) ArtistIdentityEvidenceLevel.TRACK_CORROBORATED
                    else ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
                    proposedMbid = match.mbid,
                    proposedPreferredName = match.name,
                    matchedAlbums = local.albumTitles,
                    explanationEs = if (trackProof) {
                        "Coincidencia exacta de MBID de artista, grabación y edición."
                    } else {
                        "Coincidencia exacta de MBID de artista; elegible para perfil (sin proof de todas las grabaciones)."
                    },
                )
            }
        }

        data class ScoredCandidate(
            val candidate: ArtistExternalCandidateInput,
            val nameMatches: Boolean,
            val matchedAlbums: Set<String>,
            val matchedTracks: Set<String>,
        )

        val scored = candidates.map { cand ->
            val candAlbums = cand.releaseGroupTitles.map(::normalizedAlbumKey).toSet()
            val candTracks = cand.recordingTitles.map(::normalizedAlbumKey).toSet()
            val albumHits = local.albumTitles.filter { normalizedAlbumKey(it) in candAlbums }.toSet()
            val trackHits = local.trackTitles.filter { normalizedAlbumKey(it) in candTracks }.toSet()
            ScoredCandidate(
                candidate = cand,
                nameMatches = discoveryKey(cand.name) == localKey,
                matchedAlbums = albumHits,
                matchedTracks = trackHits,
            )
        }

        val corroborated = scored.filter { it.nameMatches && (it.matchedAlbums.isNotEmpty() || it.matchedTracks.isNotEmpty()) }
        return when {
            corroborated.size == 1 -> {
                val winner = corroborated.single()
                val strong = winner.matchedAlbums.isNotEmpty() &&
                    (winner.matchedTracks.isNotEmpty() || (localAlbums.size == 1 && winner.matchedAlbums.size == 1))
                ArtistIdentityDecision(
                    resolutionClass = if (strong) ArtistIdentityResolutionClass.ALTA_CONFIANZA
                    else ArtistIdentityResolutionClass.PROBABLE,
                    evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
                    proposedMbid = winner.candidate.mbid,
                    proposedPreferredName = winner.candidate.name,
                    matchedAlbums = winner.matchedAlbums,
                    explanationEs = if (strong) {
                        "Coincidencia única por nombre y álbum/grabaciones verificadas (sin exigir MBID incrustado)."
                    } else {
                        "Candidato probable por coincidencia parcial; revisa antes de unificar."
                    },
                )
            }
            corroborated.size > 1 -> ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Varios candidatos homónimos coinciden con tus álbumes; elige manualmente.",
            )
            scored.count { it.nameMatches } == 1 && localAlbums.isEmpty() && localTracks.isEmpty() -> {
                val sole = scored.first { it.nameMatches }
                ArtistIdentityDecision(
                    resolutionClass = ArtistIdentityResolutionClass.PROBABLE,
                    evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                    proposedMbid = sole.candidate.mbid,
                    proposedPreferredName = sole.candidate.name,
                    matchedAlbums = emptySet(),
                    explanationEs = "Coincide el nombre, pero no hay álbumes para corroborar unicidad.",
                )
            }
            else -> ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.PROBABLE,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = scored.firstOrNull { it.nameMatches }?.candidate?.mbid,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = "Requiere revisión: los álbumes locales no confirman de forma única un candidato.",
            )
        }
    }
}
