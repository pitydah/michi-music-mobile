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
    val tagReadFailed: Boolean = false,
    val tagsExplicitlyAbsent: Boolean = false,
    val sourceReadOnly: Boolean = false,
    /** R5.1.5 R08: True ONLY when every track carries its own coherent artist+recording+release MBIDs. */
    val allTracksIndividuallyCorroborated: Boolean = false,
)

data class ArtistExternalCandidateInput(
    val mbid: String,
    val name: String,
    val disambiguation: String? = null,
    val artistType: String? = null,
    val country: String? = null,
    val releaseGroupTitles: Set<String> = emptySet(),
    val recordingTitles: Set<String> = emptySet(),
    /** Optional per-title role compatibility (false = composer/producer/non-main role). */
    val releaseGroupMainRoleTitles: Set<String>? = null,
    val recordingMainRoleTitles: Set<String>? = null,
    val evidenceTruncated: Boolean = false,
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

        // 2. Ownership / read-only boundary first: reading in All never grants write authority.
        if (!local.hasVerifiedLocalOwner || local.libraryId.isNullOrBlank() || local.sourceReadOnly) {
            return ArtistIdentityDecision(
                resolutionClass = ArtistIdentityResolutionClass.BLOQUEADA,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
                proposedMbid = null,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = if (local.sourceReadOnly) {
                    "Fuente de solo lectura; no se permite modificar identidades en este origen."
                } else {
                    "Pistas sin propietario local verificable. Usa Reconciliar biblioteca local."
                },
            )
        }

        // 3. Previously confirmed external identity remains resolved.
        val confirmed = local.existingConfirmedMbid?.trim()?.takeIf { it.isNotEmpty() }
        if (confirmed != null) {
            val strongTrack = local.allTracksIndividuallyCorroborated &&
                local.embeddedArtistMbids.size == 1 &&
                local.embeddedArtistMbids.single().equals(confirmed, ignoreCase = true)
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
                val trackProof = local.allTracksIndividuallyCorroborated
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
            val roleCompatible: Boolean,
            val truncated: Boolean,
        )

        // Evaluate all candidates deterministically (order-independent, E15).
        val orderedCandidates = candidates.distinctBy { canonicalArtistMbid(it.mbid) ?: it.mbid }
            .sortedBy { canonicalArtistMbid(it.mbid) ?: it.mbid }

        val scored = orderedCandidates.map { cand ->
            val candAlbums = cand.releaseGroupTitles.map(::normalizedAlbumKey).toSet()
            val candTracks = cand.recordingTitles.map(::normalizedAlbumKey).toSet()
            val albumHits = local.albumTitles.filter { normalizedAlbumKey(it) in candAlbums }.toSet()
            val trackHits = local.trackTitles.filter { normalizedAlbumKey(it) in candTracks }.toSet()
            val albumRoleOk = cand.releaseGroupMainRoleTitles == null || albumHits.isEmpty() ||
                albumHits.all { normalizedAlbumKey(it) in cand.releaseGroupMainRoleTitles.map(::normalizedAlbumKey).toSet() }
            val trackRoleOk = cand.recordingMainRoleTitles == null || trackHits.isEmpty() ||
                trackHits.all { normalizedAlbumKey(it) in cand.recordingMainRoleTitles.map(::normalizedAlbumKey).toSet() }
            ScoredCandidate(
                candidate = cand,
                nameMatches = discoveryKey(cand.name) == localKey,
                matchedAlbums = albumHits,
                matchedTracks = trackHits,
                roleCompatible = albumRoleOk && trackRoleOk,
                truncated = cand.evidenceTruncated,
            )
        }

        val corroborated = scored.filter { it.nameMatches && (it.matchedAlbums.isNotEmpty() || it.matchedTracks.isNotEmpty()) }
        val nonMatchingRivalWithHits = scored.any { !it.nameMatches && it.matchedAlbums.isNotEmpty() && it.matchedTracks.isNotEmpty() }
        return when {
            corroborated.size == 1 -> {
                val winner = corroborated.single()
                val roleIncompatible = !winner.roleCompatible
                val rivalTruncated = scored.any { it !== winner && it.nameMatches && it.truncated }
                // R5.1.5 R07: Winner truncation OR single-track with 0 matched recordings can NEVER promote to ALTA_CONFIANZA.
                val winnerTruncated = winner.truncated
                val strong = !roleIncompatible && !nonMatchingRivalWithHits && !rivalTruncated && !winnerTruncated &&
                    winner.matchedAlbums.isNotEmpty() && winner.matchedTracks.isNotEmpty()
                // Also support single-track/album artist without embedded MBID when both album & track match uniquely (E55).
                val singleTrackExact = !roleIncompatible && !nonMatchingRivalWithHits && !rivalTruncated && !winnerTruncated &&
                    localAlbums.size == 1 && localTracks.size == 1 &&
                    winner.matchedAlbums.size == 1 && winner.matchedTracks.size == 1
                ArtistIdentityDecision(
                    resolutionClass = if (strong || singleTrackExact) ArtistIdentityResolutionClass.ALTA_CONFIANZA
                    else ArtistIdentityResolutionClass.PROBABLE,
                    evidenceLevel = if (roleIncompatible) ArtistIdentityEvidenceLevel.NONE
                    else ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
                    proposedMbid = winner.candidate.mbid,
                    proposedPreferredName = winner.candidate.name,
                    matchedAlbums = winner.matchedAlbums,
                    explanationEs = when {
                        roleIncompatible -> "El candidato coincide por título, pero con un rol incompatible; requiere revisión."
                        winnerTruncated -> "La discografía del candidato está truncada; requiere revisión manual."
                        rivalTruncated -> "La discografía de un candidato rival está truncada; requiere revisión manual."
                        strong || singleTrackExact -> "Coincidencia única por nombre y álbum/grabaciones verificadas (sin exigir MBID incrustado)."
                        else -> "Candidato probable por coincidencia parcial; revisa antes de unificar."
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
                proposedMbid = scored.singleOrNull { it.nameMatches }?.candidate?.mbid,
                proposedPreferredName = local.literalCredit.trim(),
                matchedAlbums = emptySet(),
                explanationEs = if (local.tagReadFailed) {
                    "No se pudieron leer las etiquetas y la evidencia externa es insuficiente; requiere revisión."
                } else {
                    "Requiere revisión: los álbumes locales no confirman de forma única un candidato."
                },
            )
        }
    }

    /**
     * R5.1.5 DS-01: Single canonical album-scope serializer shared across Host, Coordinator,
     * and veto checks so multi-album Keep-Separate vetoes can never diverge on `|` vs `,`.
     */
    fun canonicalAlbumScope(albumIds: Iterable<String>): String =
        albumIds.asSequence()
            .flatMap { it.split('|', ',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .joinToString(",")

    /** Canonical sorted veto pair key so (A, B) and (B, A) map identically. */
    fun vetoPairKey(leftContextKey: String, rightContextKey: String): String {
        val a = leftContextKey.trim()
        val b = rightContextKey.trim()
        return if (a <= b) "$a\u0000$b" else "$b\u0000$a"
    }

    /** Checks scoped (canonical `,`), legacy `|` (even unsorted!), and broad empty-scope veto keys consistently. */
    fun hasActivePairVeto(
        activeVetoes: Set<String>,
        leftCredit: String,
        leftAlbumIds: Iterable<String>,
        rightCredit: String,
        rightAlbumIds: Iterable<String>,
    ): Boolean {
        if (activeVetoes.isEmpty()) return false
        val l = leftCredit.trim()
        val r = rightCredit.trim()
        val lScope = canonicalAlbumScope(leftAlbumIds)
        val rScope = canonicalAlbumScope(rightAlbumIds)
        val scopedKey = vetoPairKey("$l\u0001$lScope", "$r\u0001$rScope")
        val legacyPipeKey = vetoPairKey(
            "$l\u0001${lScope.replace(',', '|')}",
            "$r\u0001${rScope.replace(',', '|')}",
        )
        val broadKey = vetoPairKey("$l\u0001", "$r\u0001")
        if (scopedKey in activeVetoes || legacyPipeKey in activeVetoes || broadKey in activeVetoes) {
            return true
        }
        // R2-02: Normalize persisted legacy keys whose album scopes may have been stored unsorted (e.g. "a2|a1").
        return activeVetoes.any { rawKey ->
            val parts = rawKey.split('\u0000')
            if (parts.size != 2) return@any false
            val p0 = parts[0].split('\u0001')
            val p1 = parts[1].split('\u0001')
            if (p0.size != 2 || p1.size != 2) return@any false
            val normalizedStored = vetoPairKey(
                "${p0[0].trim()}\u0001${canonicalAlbumScope(listOf(p0[1]))}",
                "${p1[0].trim()}\u0001${canonicalAlbumScope(listOf(p1[1]))}",
            )
            normalizedStored == scopedKey || normalizedStored == broadKey
        }
    }

    /**
     * Groups credits resolving to the SAME canonical MBID into one logical proposal unit
     * without transitive merges (E54) and respecting persistent "Keep Separate" vetoes (E21/E53).
     */
    fun shouldGroupIntoSingleProposal(
        leftCredit: String,
        rightCredit: String,
        leftDecision: ArtistIdentityDecision,
        rightDecision: ArtistIdentityDecision,
        activeVetoKeys: Set<String>,
        leftAlbumScope: String = "",
        rightAlbumScope: String = "",
    ): Boolean {
        if (leftDecision.resolutionClass != ArtistIdentityResolutionClass.ALTA_CONFIANZA &&
            leftDecision.resolutionClass != ArtistIdentityResolutionClass.RESUELTA
        ) return false
        if (rightDecision.resolutionClass != ArtistIdentityResolutionClass.ALTA_CONFIANZA &&
            rightDecision.resolutionClass != ArtistIdentityResolutionClass.RESUELTA
        ) return false
        val leftMbid = canonicalArtistMbid(leftDecision.proposedMbid) ?: return false
        val rightMbid = canonicalArtistMbid(rightDecision.proposedMbid) ?: return false
        if (leftMbid != rightMbid) return false
        if (hasActivePairVeto(activeVetoKeys, leftCredit, listOf(leftAlbumScope), rightCredit, listOf(rightAlbumScope))) {
            return false
        }
        if (vetoPairKey(discoveryKey(leftCredit), discoveryKey(rightCredit)) in activeVetoKeys) return false
        return true
    }
}
