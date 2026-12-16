package org.michimusic.mobile.ui.screens

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Collections

/** Atlas never resolves raw tags. The Mobile composition root must enumerate
 * the COMPLETE, already-disambiguated canonical registry from Genre Fix,
 * not a library subset, poster catalogue, alias list or MAIP document.
 * taxonomyRevision must identify the exact upstream taxonomy release.
 */
internal class AtlasGenreRegistrySnapshot private constructor(
    val taxonomyRevision: String,
    canonicalIds: List<String>,
    seeds: Set<String>,
) {
    val genreIds: Set<String> = Collections.unmodifiableSet(LinkedHashSet(canonicalIds))
    val seedIds: Set<String> = Collections.unmodifiableSet(LinkedHashSet(seeds))
    val sha256: String = atlasImportDigest(ByteArrayOutputStream().let { buffer ->
        DataOutputStream(buffer).use { out ->
            // MARG v1: exact JVM UTF-16 lexical order and modified UTF strings.
            out.writeInt(0x4D415247); out.writeInt(1); out.writeUTF(taxonomyRevision)
            out.writeInt(genreIds.size); genreIds.sorted().forEach { out.writeUTF(it) }
            out.writeInt(seedIds.size); seedIds.sorted().forEach { out.writeUTF(it) }
        }
        buffer.toByteArray()
    })

    fun containsExact(id: String): Boolean = id in genreIds

    /** Export for the authorized desktop editor only; no file/SAF/network I/O.
     * Escaping every non-ASCII UTF-16 unit makes the JSON transport deterministic.
     */
    fun exportJson(): String {
        fun quote(value: String): String = buildString {
            append('"')
            value.forEach { ch ->
                when (ch) {
                    '"', '\\' -> { append('\\'); append(ch) }
                    in ' '..'~' -> append(ch)
                    else -> { append("\\u"); append(ch.code.toString(16).padStart(4, '0')) }
                }
            }
            append('"')
        }
        fun entries(values: Set<String>) = values.sorted().joinToString(",", "[", "]") { quote(it) }
        return "{\"format\":\"MARG-v1\",\"taxonomyRevision\":${quote(taxonomyRevision)}," +
            "\"genreIds\":${entries(genreIds)},\"seedIds\":${entries(seedIds)},\"sha256\":${quote(sha256)}}\n"
    }

    companion object {
        fun fromCanonicalRegistry(taxonomyRevision: String, canonicalIds: List<String>): AtlasGenreRegistrySnapshot? {
            if (!taxonomyRevision.matches(Regex("[A-Za-z0-9._:-]{1,128}")) ||
                canonicalIds.size !in 1..1024) return null
            val snapshot = canonicalIds.toList()
            if (snapshot.distinct().size != snapshot.size || snapshot.any { id ->
                    !atlasCanonicalIdShape(id) || genreIsUnclassified(id)
                }) return null
            val seeds = MichiAtlasEditorialCatalog.curatedKeys()
            // A retired seed requires explicit reconciliation of the seed catalogue.
            // Never silently remap its history to a replacement identifier.
            if (!snapshot.containsAll(seeds)) return null
            return AtlasGenreRegistrySnapshot(taxonomyRevision, snapshot, seeds)
        }
    }
}

internal fun atlasCanonicalIdShape(id: String): Boolean =
    id.isNotBlank() && id.length <= 96 && id == id.trim() &&
        id.none { it.isISOControl() } && atlasRegistryWellFormedUtf16(id)

internal fun atlasRegistryWellFormedUtf16(id: String): Boolean {
    var i = 0
    while (i < id.length) {
        val ch = id[i++]
        if (Character.isHighSurrogate(ch)) {
            if (i == id.length || !Character.isLowSurrogate(id[i++])) return false
        } else if (Character.isLowSurrogate(ch)) return false
    }
    return true
}

internal data class AtlasGenreRegistryDelta(val added: List<String>, val removed: List<String>)

internal fun atlasGenreRegistryDelta(before: AtlasGenreRegistrySnapshot,
    after: AtlasGenreRegistrySnapshot): AtlasGenreRegistryDelta = AtlasGenreRegistryDelta(
    (after.genreIds - before.genreIds).sorted(), (before.genreIds - after.genreIds).sorted())
