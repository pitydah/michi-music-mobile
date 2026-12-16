package org.michimusic.mobile.ui.screens

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** K17: local evidence selected by Mobile, not model-generated free text.
 * The future adapter must resolve approved evidence IDs from its local store.
 * Merely having a safe URL is NOT approval. This port belongs to the trusted
 * application composition root; never expose it to raw Kitty output.
 */
internal data class AtlasKnowledgeEvidence(
    val genreId: String,
    val revision: String,
    val overview: String,
    val source: AtlasSource,
    val milestones: List<AtlasMilestone> = emptyList(),
    val reviews: List<AtlasFactReview> = emptyList(),
    val scenes: List<AtlasMusicScene> = emptyList(),
    val relations: List<AtlasVerifiedRelation> = emptyList(),
)

internal data class AtlasEvidenceEpoch(val number: Long, val updating: Boolean = false)
private val atlasFixedEvidenceEpoch = MutableStateFlow(AtlasEvidenceEpoch(0)).asStateFlow()

internal fun interface AtlasKnowledgeEvidenceProvider {
    val changes: StateFlow<AtlasEvidenceEpoch> get() = atlasFixedEvidenceEpoch
    suspend fun findApprovedEvidence(canonicalGenreId: String): AtlasKnowledgeEvidence?

    /** At most one bounded route's identities. Custom providers retain the
     * conservative per-ID fallback; the production provider reads one pack. */
    suspend fun findApprovedEvidenceBatch(ids: Set<String>): Map<String, AtlasKnowledgeEvidence> {
        if (ids.size > ATLAS_MAX_ROUTE_DEPTH) return emptyMap()
        val expected = changes.value
        if (expected.updating) return emptyMap()
        val result = linkedMapOf<String, AtlasKnowledgeEvidence>()
        for (id in ids) {
            coroutineContext.ensureActive()
            if (changes.value != expected) return emptyMap()
            if (!atlasCanonicalIdShape(id) || genreIsUnclassified(id)) continue
            findApprovedEvidence(id)?.let { atlasKnowledgeSnapshot(id, it) }
                ?.let { result[id] = it }
        }
        coroutineContext.ensureActive()
        return if (changes.value == expected) Collections.unmodifiableMap(result) else emptyMap()
    }
}

private fun atlasSeedEvidence(id: String): AtlasKnowledgeEvidence? =
    MichiAtlasEditorialCatalog.find(id)?.let {
        AtlasKnowledgeEvidence(it.genreId, "atlas-seed-k14", it.overview,
            it.overviewSource, it.milestones.take(6)).detached()
    }

internal object AtlasSeedKnowledgeProvider : AtlasKnowledgeEvidenceProvider {
    override suspend fun findApprovedEvidence(canonicalGenreId: String): AtlasKnowledgeEvidence? =
        atlasSeedEvidence(canonicalGenreId)
}

/** A provider may only return the exact immutable seed or a reviewed extension.
 * Approval metadata is necessary, not sufficient to authenticate an importer.
 */
internal fun atlasKnowledgeIsAuthoritative(id: String, evidence: AtlasKnowledgeEvidence): Boolean {
    if (evidence.genreId != id) return false
    val seed = atlasSeedEvidence(id)
    return if (seed != null) atlasKnowledgeIsAdmissible(id, evidence) && evidence == seed
        else atlasApprovedRecordIsValid(evidence)
}

/** Check a displayed dynamic source at dispatch, not just at composition. */
internal fun atlasKnowledgeSourceIsCurrent(
    evidence: AtlasKnowledgeEvidence,
    source: AtlasSource,
    requestedEpoch: AtlasEvidenceEpoch,
    currentEpoch: AtlasEvidenceEpoch,
    currentGenreId: String,
): Boolean = !requestedEpoch.updating && requestedEpoch == currentEpoch &&
    evidence.genreId == currentGenreId && atlasSourceIsSafe(source) &&
    (evidence.source == source || evidence.milestones.any { it.source == source } ||
        evidence.scenes.any { it.source == source } || evidence.relations.any { source in it.sources })

internal const val ATLAS_KNOWLEDGE_SCHEMA = 3
internal const val ATLAS_KNOWLEDGE_MAX_BYTES = 6L * 1024 * 1024
internal const val ATLAS_KNOWLEDGE_MAX_ITEMS = 1024
private const val ATLAS_KNOWLEDGE_FILE_MAX = 24 * 1024

internal sealed interface AtlasKnowledgeState {
    data object Missing : AtlasKnowledgeState
    data object Unavailable : AtlasKnowledgeState
    data class Ready(val evidence: AtlasKnowledgeEvidence, val saved: Boolean) : AtlasKnowledgeState
}

internal fun atlasKnowledgeIsAdmissible(id: String, evidence: AtlasKnowledgeEvidence): Boolean =
    atlasKnowledgeShape(id, evidence, legacyBase = false)

// K35 compatibility is used only to reconstruct a receipt-bound predecessor.
// Never call this predicate to grant display, import or model authority.
internal fun atlasLegacyBaseIsAdmissible(id: String, evidence: AtlasKnowledgeEvidence): Boolean =
    atlasKnowledgeShape(id, evidence, legacyBase = true)

private fun atlasKnowledgeShape(id: String, evidence: AtlasKnowledgeEvidence, legacyBase: Boolean): Boolean {
    if (!atlasEvidenceCollectionSizesFit(evidence)) return false
    fun identity(value: String) = if (legacyBase)
        value.isNotBlank() && value.length <= 96 && value.none { it.isISOControl() }
    else atlasCanonicalIdShape(value) && !genreIsUnclassified(value)
    fun source(s: AtlasSource): Boolean {
        if (!legacyBase) return atlasSourceIsSafe(s)
        if (s.title.isBlank() || s.title.length > 200 || s.url.length > 2048 ||
            s.title.any { it.isISOControl() } || s.url.any { it.isISOControl() } ||
            !atlasRegistryWellFormedUtf16(s.title) || !atlasRegistryWellFormedUtf16(s.url)) return false
        return try {
            val uri = java.net.URI(s.url)
            uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                uri.port == -1 && uri.fragment == null
        } catch (_: java.net.URISyntaxException) { false }
    }
    fun acceptedRelations(): List<AtlasVerifiedRelation> = if (!legacyBase)
        atlasAcceptedRelations(id, evidence.relations)
    else evidence.relations.filter { edge ->
        edge.fromGenreId == id && identity(edge.toGenreId) && edge.toGenreId != id &&
            edge.sources.isNotEmpty() && edge.sources.all(::source)
    }.distinctBy { Triple(it.fromGenreId, it.toGenreId, it.kind) }.take(12)
    fun bounded(text: String, max: Int) = text.isNotBlank() && text.length <= max &&
        atlasRegistryWellFormedUtf16(text) && text.none { it.isISOControl() && it != '\n' && it != '\t' }
    return identity(id) && atlasRegistryWellFormedUtf16(id) && evidence.genreId == id && bounded(evidence.revision, 128) &&
        bounded(evidence.overview, 2400) && source(evidence.source) &&
        (evidence.reviews.isEmpty() || (evidence.reviews.size == atlasEvidenceFactCount(evidence) &&
            evidence.reviews.all(::atlasFactReviewIsValid) &&
            evidence.reviews.map { it.approvalId }.distinct().size == evidence.reviews.size)) &&
        evidence.milestones.size <= 6 && evidence.milestones.all {
            bounded(it.period, 128) && bounded(it.title, 240) && bounded(it.description, 1200) &&
                source(it.source)
        } && evidence.scenes.size <= 6 && evidence.scenes.all {
            bounded(it.place, 240) && bounded(it.period, 128) && bounded(it.context, 1200) &&
                source(it.source)
        } && evidence.relations.size <= 12 &&
        acceptedRelations() == evidence.relations &&
        evidence.relations.all { edge ->
            edge.kind in setOf(AtlasRelationKind.INFLUENCES, AtlasRelationKind.INFLUENCED_BY,
                AtlasRelationKind.SUBGENRE_OF, AtlasRelationKind.FUSION_OF, AtlasRelationKind.ASSOCIATED_WITH) &&
                bounded(edge.explanation, 1200) && bounded(edge.targetDisplayName, 240) &&
                edge.sources.size in 1..3
        }
}

internal fun atlasEvidenceFactCount(evidence: AtlasKnowledgeEvidence): Int =
    1 + evidence.milestones.size + evidence.scenes.size + evidence.relations.size

internal fun atlasEvidenceSources(evidence: AtlasKnowledgeEvidence): List<AtlasSource> =
    (listOf(evidence.source) + evidence.milestones.map { it.source } +
        evidence.scenes.map { it.source } + evidence.relations.flatMap { it.sources }).distinctBy { it.url }

internal fun atlasEvidencePage(id: String, title: String, evidence: AtlasKnowledgeEvidence?): AtlasEditorialPage? {
    MichiAtlasEditorialCatalog.find(id)?.let { return it }
    val admitted = evidence?.let { atlasKnowledgeSnapshot(id, it) } ?: return null
    return AtlasEditorialPage(id, title, admitted.overview, admitted.source,
        admitted.milestones, admitted.scenes, admitted.relations)
}

/** K23: validate every directed hop against the current authority. The root may
 * be a genre with no history. A revoked or missing hop truncates the trail.
 * No cache writes or generation are performed by the resolver. */
internal suspend fun atlasValidatedTrail(
    rootId: String,
    proposed: List<String>,
    pageFor: suspend (String) -> AtlasEditorialPage?,
): List<String> {
    if (!atlasRouteShape(rootId, proposed)) return listOf(rootId)
    val accepted = mutableListOf(rootId)
    if (proposed.size <= 1) return accepted
    var source = pageFor(rootId)?.takeIf { it.genreId == rootId } ?: return accepted
    for (destination in proposed.drop(1)) {
        coroutineContext.ensureActive()
        if (atlasAcceptedRelations(source.genreId, source.relations).none { it.toGenreId == destination }) break
        val next = pageFor(destination)?.takeIf { it.genreId == destination } ?: break
        accepted.add(destination)
        source = next
    }
    return accepted
}

/** Request only the non-seed identities in a well-shaped route, once. This
 * context is local to the validation call; never reuse it on a later tap. */
internal suspend fun atlasValidateDocumentedTrail(
    rootId: String, proposed: List<String>, present: Set<String>,
    provider: AtlasKnowledgeEvidenceProvider, expected: AtlasEvidenceEpoch,
): List<String> {
    if (expected.updating || provider.changes.value != expected ||
        !atlasRouteShape(rootId, proposed) || proposed.size <= 1) return listOf(rootId)
    val requested = proposed.filterTo(linkedSetOf()) { id ->
        id in present && MichiAtlasEditorialCatalog.find(id) == null
    }
    val evidence = if (requested.isEmpty()) emptyMap() else provider.findApprovedEvidenceBatch(requested)
    coroutineContext.ensureActive()
    if (provider.changes.value != expected) return listOf(rootId)
    val result = atlasValidatedTrail(rootId, proposed) { id ->
        if (provider.changes.value != expected) null
        else MichiAtlasEditorialCatalog.find(id) ?: if (id in requested)
            atlasEvidencePage(id, id, evidence[id]) else null
    }
    coroutineContext.ensureActive()
    return if (provider.changes.value == expected) result else listOf(rootId)
}

/** Resolve an editorial page without materializing a derived card. */
internal suspend fun atlasResolveRoutePage(
    id: String, present: Set<String>, provider: AtlasKnowledgeEvidenceProvider,
    epoch: AtlasEvidenceEpoch,
): AtlasEditorialPage? {
    if (epoch.updating || provider.changes.value != epoch ||
        !atlasCanonicalIdShape(id) || genreIsUnclassified(id)) return null
    val seed = MichiAtlasEditorialCatalog.find(id)
    val page = if (seed != null) seed else {
        if (!atlasCacheGenreIsAdmitted(id, present)) return null
        val evidence = provider.findApprovedEvidence(id) ?: return null
        coroutineContext.ensureActive()
        if (provider.changes.value != epoch) return null
        atlasEvidencePage(id, id, evidence)
    }
    // Materializing a provider-owned record may overlap revocation. Never
    // publish a completed page solely on the strength of the pre-copy epoch.
    coroutineContext.ensureActive()
    return page.takeIf { provider.changes.value == epoch }
}

/** Reject oversized collections before copying or traversing their contents.
 * These limits also apply to the historical recovery shape; no wire change. */
private fun atlasEvidenceCollectionSizesFit(evidence: AtlasKnowledgeEvidence): Boolean =
    evidence.milestones.size <= 6 && evidence.scenes.size <= 6 && evidence.relations.size <= 12 &&
        evidence.reviews.size <= 25 && evidence.relations.all { it.sources.size in 1..3 }

private fun <T> atlasFrozenEvidenceList(items: List<T>): List<T> =
    Collections.unmodifiableList(ArrayList(items))

/** Internal trusted records are copied with no writable collection views. */
internal fun AtlasKnowledgeEvidence.detached(): AtlasKnowledgeEvidence = copy(
    milestones = atlasFrozenEvidenceList(milestones), reviews = atlasFrozenEvidenceList(reviews),
    scenes = atlasFrozenEvidenceList(scenes),
    relations = atlasFrozenEvidenceList(relations.map { it.copy(sources = atlasFrozenEvidenceList(it.sources)) }),
)

/** Provider boundary: validate the exact detached snapshot that will be used.
 * Providers must publish stable collections during the call; this is not a
 * synchronization primitive for arbitrary concurrent mutation in the host. */
internal fun atlasKnowledgeSnapshot(id: String, evidence: AtlasKnowledgeEvidence): AtlasKnowledgeEvidence? {
    if (evidence.genreId != id || !atlasEvidenceCollectionSizesFit(evidence)) return null
    return evidence.detached().takeIf { atlasKnowledgeIsAuthoritative(id, it) }
}


/** Deterministic bounded serialization of the composed factual card.
 * Bytes are accepted on read ONLY if they match the current trusted evidence.
 * No parser of untrusted cached data, no stale fact published after revocation.
 */
private fun atlasKnowledgeBytes(evidence: AtlasKnowledgeEvidence): ByteArray =
    ByteArrayOutputStream().let { buffer ->
        DataOutputStream(buffer).use { out ->
            fun source(s: AtlasSource) { out.writeUTF(s.title); out.writeUTF(s.url) }
            out.writeInt(ATLAS_KNOWLEDGE_SCHEMA)
            out.writeUTF(evidence.genreId)
            out.writeUTF(evidence.revision)
            out.writeUTF(evidence.overview)
            source(evidence.source)
            out.writeInt(evidence.milestones.size)
            evidence.milestones.forEach {
                out.writeUTF(it.period); out.writeUTF(it.title); out.writeUTF(it.description)
                source(it.source)
            }
            atlasWriteEvidenceExtensions(out, evidence)
            out.writeInt(evidence.reviews.size)
            evidence.reviews.forEach { out.writeUTF(it.approvalId); out.writeUTF(it.licenseRef) }
        }
        buffer.toByteArray()
    }

internal fun atlasKnowledgeFileName(scope: String, genreId: String): String =
    "k${ATLAS_KNOWLEDGE_SCHEMA}_${atlasCardDigest(scope)}_${atlasCardDigest(genreId)}.bin"

/** Oversized membership is not proof of absence. Skip membership pruning in
 * that case; schema cleanup and actual disk quotas still apply. */
internal fun atlasKnowledgePruneNames(scope: String, present: Set<String>,
    checkpoint: () -> Unit = {}): Set<String>? {
    checkpoint()
    if (present.size > ATLAS_KNOWLEDGE_MAX_ITEMS) return null
    val prefix = "k${ATLAS_KNOWLEDGE_SCHEMA}_${atlasCardDigest(scope)}_"
    val names = HashSet<String>(present.size)
    for (id in present) {
        checkpoint()
        if (atlasCacheGenreIsAdmitted(id, present)) names.add(prefix + atlasCardDigest(id) + ".bin")
    }
    checkpoint()
    return names
}

/** Durable private storage, separate from evictable WebP art. No track metadata.
 * A current evidence provider is still required: bytes never grant factual authority.
 * Single process mutex; Android integration must confirm the process model.
 */
internal object MichiAtlasKnowledgeStore {
    private val mutex = Mutex()
    private val filePattern = Regex("k[123]_[0-9a-f]{64}_[0-9a-f]{64}\\.bin")

    private fun directory(context: Context) = File(context.noBackupFilesDir, "michi-atlas-knowledge")
    private fun legacyDirectory(context: Context) = File(context.filesDir, "michi-atlas-knowledge")
    private fun baseName(name: String) = name.removeSuffix(".new").removeSuffix(".bak")
    private fun clearLegacy(context: Context, checkpoint: () -> Unit): Boolean {
        checkpoint()
        val old = legacyDirectory(context)
        if (!old.exists()) return true
        val entries = atlasPrivateDirectoryEntries(old, checkpoint) ?: return false
        entries.map { baseName(it.name) }.filter { filePattern.matches(it) }.distinct().forEach {
            checkpoint()
            AtomicFile(File(old, it)).delete()
        }
        checkpoint()
        return old.listFiles()?.none { filePattern.matches(baseName(it.name)) } == true
    }
    private fun matchesBytes(atomic: AtomicFile, bytes: ByteArray): Boolean = try {
        atomic.openRead().use { input ->
            val actual = ByteArray(bytes.size)
            var offset = 0
            while (offset < actual.size) {
                val count = input.read(actual, offset, actual.size - offset)
                if (count <= 0) break
                offset += count
            }
            offset == actual.size && input.read() == -1 && actual.contentEquals(bytes)
        }
    } catch (_: IOException) { false }

    suspend fun loadOrCompose(
        context: Context,
        scopeIdentity: String,
        genreId: String,
        presentGenreIds: Set<String>,
        provider: AtlasKnowledgeEvidenceProvider,
        expectedEpoch: AtlasEvidenceEpoch = provider.changes.value,
    ): AtlasKnowledgeState = withContext(Dispatchers.IO) {
        if (expectedEpoch.updating || provider.changes.value != expectedEpoch)
            return@withContext AtlasKnowledgeState.Unavailable
        if (!atlasCacheGenreIsAdmitted(genreId, presentGenreIds)) return@withContext AtlasKnowledgeState.Missing
        val stableScope = atlasCardStableScope(scopeIdentity)
            ?: return@withContext AtlasKnowledgeState.Unavailable
        try {
            // Provider is a local, approved evidence lookup, never automatic inference or network.
            val evidence = provider.findApprovedEvidence(genreId)?.let {
                atlasKnowledgeSnapshot(genreId, it)
            }
            coroutineContext.ensureActive()
            if (provider.changes.value != expectedEpoch) return@withContext AtlasKnowledgeState.Unavailable
            if (evidence == null) {
                mutex.withLock {
                    if (provider.changes.value != expectedEpoch) return@withLock
                    val directory = directory(context)
                    val worker = coroutineContext
                    clearLegacy(context) { worker.ensureActive() }
                    worker.ensureActive()
                    if (provider.changes.value != expectedEpoch) return@withLock
                    if (atlasPrivateDirectoryIsSafe(directory) { worker.ensureActive() }) {
                        worker.ensureActive()
                        if (provider.changes.value != expectedEpoch) return@withLock
                        AtomicFile(File(directory, atlasKnowledgeFileName(stableScope, genreId))).delete()
                        prune(directory, stableScope, presentGenreIds, null) { worker.ensureActive() }
                    }
                }
                return@withContext if (provider.changes.value == expectedEpoch) AtlasKnowledgeState.Missing
                    else AtlasKnowledgeState.Unavailable
            }
            val bytes = atlasKnowledgeBytes(evidence)
            if (bytes.size > ATLAS_KNOWLEDGE_FILE_MAX) {
                coroutineContext.ensureActive()
                return@withContext if (provider.changes.value == expectedEpoch)
                    AtlasKnowledgeState.Ready(evidence, false) else AtlasKnowledgeState.Unavailable
            }
            val saved = mutex.withLock {
                coroutineContext.ensureActive()
                if (provider.changes.value != expectedEpoch) return@withLock false
                try {
                    val directory = directory(context)
                    val worker = coroutineContext
                    if (!clearLegacy(context) { worker.ensureActive() }) return@withLock false
                    if (!directory.isDirectory && !directory.mkdirs()) return@withLock false
                    if (!atlasPrivateDirectoryIsSafe(directory) { worker.ensureActive() }) return@withLock false
                    val file = File(directory, atlasKnowledgeFileName(stableScope, genreId))
                    val atomic = AtomicFile(file)
                    val matches = matchesBytes(atomic, bytes)
                    worker.ensureActive()
                    if (provider.changes.value != expectedEpoch) return@withLock false
                    // Recover/discard derived auxiliaries, then reserve the full staged
                    // record while protecting the existing committed record.
                    prune(directory, stableScope, presentGenreIds, file.name) { worker.ensureActive() }
                    worker.ensureActive()
                    if (provider.changes.value != expectedEpoch) return@withLock false
                    if (!atlasAdmitCacheWrite(directory, ATLAS_KNOWLEDGE_MAX_BYTES,
                            ATLAS_KNOWLEDGE_MAX_ITEMS, if (matches) 0L else bytes.size.toLong(),
                            if (matches) 0 else 1, file.name, { worker.ensureActive() }) { filePattern.matches(baseName(it)) })
                        return@withLock false
                    worker.ensureActive()
                    if (provider.changes.value != expectedEpoch) return@withLock false
                    if (!matches) {
                        var stream: FileOutputStream? = null
                        try {
                            val opened = atomic.startWrite()
                            stream = opened
                            opened.write(bytes)
                            coroutineContext.ensureActive()
                            // If policy changed while bytes were being written,
                            // the finally block aborts the derived write.
                            if (provider.changes.value != expectedEpoch) return@withLock false
                            atomic.finishWrite(opened)
                            stream = null
                        } finally {
                            stream?.let(atomic::failWrite)
                        }
                    }
                    worker.ensureActive()
                    if (provider.changes.value != expectedEpoch) return@withLock false
                    file.setLastModified(System.currentTimeMillis())
                    prune(directory, stableScope, presentGenreIds, file.name) { worker.ensureActive() }
                    matchesBytes(atomic, bytes)
                } catch (_: IOException) { false }
                catch (_: SecurityException) { false }
            }
            coroutineContext.ensureActive()
            if (provider.changes.value == expectedEpoch) AtlasKnowledgeState.Ready(evidence, saved)
            else AtlasKnowledgeState.Unavailable
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AtlasKnowledgeState.Unavailable
        }
    }

    // Called after an explicit evidence transaction, while the provider is invalidated.
    // All cached copies for a withdrawn genre are removed across library scopes.
    // Even if deletion fails, the provider remains the sole authority on next read.
    suspend fun invalidateGenres(context: Context, genres: Set<String>): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (genres.isEmpty()) return@withLock true
                val suffixes = genres.mapTo(HashSet()) { "_${atlasCardDigest(it)}.bin" }
                try {
                    var success = true
                    for (directory in listOf(directory(context), legacyDirectory(context))) {
                        if (!directory.exists()) continue
                        if (!atlasPrivateDirectoryIsSafe(directory)) { success = false; continue }
                        val files = directory.listFiles()
                        if (files == null) { success = false; continue }
                        val names = files.map { baseName(it.name) }
                            .filter { filePattern.matches(it) && "_${it.substringAfterLast('_')}" in suffixes }.distinct()
                        names.forEach { AtomicFile(File(directory, it)).delete() }
                        if (names.any { name -> listOf(name, "$name.new", "$name.bak").any {
                            File(directory, it).exists()
                        } }) success = false
                    }
                    success
                } catch (_: SecurityException) { false }
            }
        }

    // On a policy transition, discard all derived documentary copies, including
    // seeds (cheap to reconstruct). Do not touch generated artwork or audio.
    suspend fun invalidateAll(context: Context): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                var success = true
                for (directory in listOf(directory(context), legacyDirectory(context))) {
                    if (!directory.exists()) continue
                    if (!atlasPrivateDirectoryIsSafe(directory)) { success = false; continue }
                    val files = directory.listFiles()
                    if (files == null) { success = false; continue }
                    val names = files.map { baseName(it.name) }.filter { filePattern.matches(it) }.distinct()
                    names.forEach { AtomicFile(File(directory, it)).delete() }
                    if (names.any { name -> listOf(name, "$name.new", "$name.bak").any {
                        File(directory, it).exists()
                    } }) success = false
                }
                success
            } catch (_: SecurityException) { false }
        }
    }

    private fun prune(directory: File, scope: String, present: Set<String>, protectedName: String?,
        checkpoint: () -> Unit) {
        checkpoint()
        val prefix = "k${ATLAS_KNOWLEDGE_SCHEMA}_${atlasCardDigest(scope)}_"
        val files = atlasPrivateDirectoryEntries(directory, checkpoint) ?: return
        val names = files.map { checkpoint(); baseName(it.name) }.filter { filePattern.matches(it) }.distinct()
        val allowed = if (names.any { checkpoint(); it != protectedName && it.startsWith(prefix) })
            atlasKnowledgePruneNames(scope, present, checkpoint) else null
        for (name in names) {
            checkpoint()
            if (name == protectedName) continue
            val file = File(directory, name)
            val hasAuxiliary = File(directory, "$name.new").exists() || File(directory, "$name.bak").exists()
            if (hasAuxiliary || !file.isFile || file.length() !in 1L..ATLAS_KNOWLEDGE_FILE_MAX.toLong() ||
                (name.startsWith("k1_") || name.startsWith("k2_")) || (allowed != null && name.startsWith(prefix) && name !in allowed)) {
                // Derived data can always be rebuilt from the authority; never restore it as fact.
                AtomicFile(file).delete()
            }
        }
        checkpoint()
        atlasAdmitCacheWrite(directory, ATLAS_KNOWLEDGE_MAX_BYTES, ATLAS_KNOWLEDGE_MAX_ITEMS,
            0L, 0, protectedName, checkpoint) { filePattern.matches(baseName(it)) }
    }
}
