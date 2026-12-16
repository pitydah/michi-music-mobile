package org.michimusic.mobile.ui.screens

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** An approval is issued by the trusted Mobile editorial importer, never by Kitty.
 * licenseRef identifies the actual reuse decision; this syntax check is not legal review.
 * One review per summary and milestone, in the same order as the displayed facts.
 */
internal data class AtlasFactReview(val approvalId: String, val licenseRef: String)

internal fun atlasFactReviewIsValid(review: AtlasFactReview): Boolean =
    review.approvalId.matches(Regex("[A-Za-z0-9._:-]{1,96}")) &&
        review.licenseRef.isNotBlank() && review.licenseRef.length <= 160 &&
        review.licenseRef.none { it.isISOControl() } && atlasRegistryWellFormedUtf16(review.licenseRef)

internal const val ATLAS_EVIDENCE_MAX_BYTES = 2 * 1024 * 1024
private const val ATLAS_EVIDENCE_MAX_RECORDS = 1024
private const val ATLAS_EVIDENCE_SCHEMA = 2
private const val ATLAS_EVIDENCE_MAGIC = 0x4D414531 // MAE1
private const val ATLAS_EVIDENCE_DIGEST_BYTES = 32
private const val ATLAS_EVIDENCE_BODY_MAX = ATLAS_EVIDENCE_MAX_BYTES - ATLAS_EVIDENCE_DIGEST_BYTES

internal data class AtlasEvidenceCorpus(val revision: Long, val records: List<AtlasKnowledgeEvidence>)

/** Process-local rollback fence. All calls are under the store mutex.
 * A missing file after a successful read, or different bytes at the same
 * revision, is not a new empty corpus. Durable anti-rollback is a separate gate.
 */
internal class AtlasEvidenceWatermark {
    private var revision: Long? = null
    private var checksum: ByteArray? = null

    fun acceptMissing(): Boolean = revision == null

    /** Observe a validated receipt even when neither corpus candidate can be
     * recovered. The receipt is a structural floor, not editorial authority. */
    fun observeReceipt(receipt: ByteArray): Boolean {
        atlasValidateEvidenceReceipt(receipt)
        val next = DataInputStream(ByteArrayInputStream(receipt)).use {
            it.readInt(); it.readLong()
        }
        return accept(next, receipt.copyOfRange(12, 44))
    }

    fun accept(nextRevision: Long, nextChecksum: ByteArray): Boolean {
        if (nextRevision < 0 || nextChecksum.size != 32) return false
        val previous = revision
        if (previous != null && (nextRevision < previous ||
            (nextRevision == previous && checksum?.contentEquals(nextChecksum) != true))) return false
        revision = nextRevision
        checksum = nextChecksum.copyOf()
        return true
    }
}

internal sealed interface AtlasEvidenceChange {
    data class Committed(val revision: Long, val derivedCopiesPurged: Boolean) : AtlasEvidenceChange
    data object Conflict : AtlasEvidenceChange
    data object Rejected : AtlasEvidenceChange
    data object Unavailable : AtlasEvidenceChange
}

/** This pack is an extension of the immutable reviewed seed corpus, NOT a replacement.
 * A seed correction/revocation must update the bundled editorial catalogue itself;
 * otherwise old graph/comparison content could bypass this store. Reject such records.
 */
internal fun atlasApprovedRecordIsValid(record: AtlasKnowledgeEvidence): Boolean =
    atlasRecordShape(record, legacyBase = false)

private fun atlasRecordShape(record: AtlasKnowledgeEvidence, legacyBase: Boolean): Boolean =
    record.genreId !in MichiAtlasEditorialCatalog.curatedKeys() &&
        (if (legacyBase) atlasLegacyBaseIsAdmissible(record.genreId, record)
         else atlasKnowledgeIsAdmissible(record.genreId, record)) &&
        record.reviews.size == atlasEvidenceFactCount(record) &&
        record.reviews.map { it.approvalId }.distinct().size == record.reviews.size

// Extension fields are serialized after v1 milestones; approvals follow the same
// fixed order: summary, milestones, scenes, relations. No inferred inverse edges.
internal fun atlasWriteEvidenceExtensions(out: DataOutputStream, record: AtlasKnowledgeEvidence) {
    fun source(s: AtlasSource) { out.writeUTF(s.title); out.writeUTF(s.url) }
    out.writeInt(record.scenes.size)
    record.scenes.forEach { out.writeUTF(it.place); out.writeUTF(it.period); out.writeUTF(it.context); source(it.source) }
    out.writeInt(record.relations.size)
    record.relations.forEach { edge ->
        out.writeUTF(edge.toGenreId); out.writeUTF(edge.kind.name)
        out.writeUTF(edge.targetDisplayName); out.writeUTF(edge.explanation)
        out.writeInt(edge.sources.size); edge.sources.forEach { source(it) }
    }
}

private class AtlasBoundedBuffer : ByteArrayOutputStream() {
    override fun write(b: Int) {
        if (count >= ATLAS_EVIDENCE_BODY_MAX) throw IOException("Evidence pack exceeds budget")
        super.write(b)
    }
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len > ATLAS_EVIDENCE_BODY_MAX - count) throw IOException("Evidence pack exceeds budget")
        super.write(b, off, len)
    }
}

internal fun atlasEncodeEvidence(corpus: AtlasEvidenceCorpus): ByteArray =
    atlasEncodeEvidenceShape(corpus, legacyBase = false)

// Only the predecessor digest/canonical byte check may use this encoding.
internal fun atlasEncodeRecoveryBase(corpus: AtlasEvidenceCorpus): ByteArray =
    atlasEncodeEvidenceShape(corpus, legacyBase = true)

private fun atlasEncodeEvidenceShape(corpus: AtlasEvidenceCorpus, legacyBase: Boolean): ByteArray {
    require(corpus.revision >= 0 && corpus.records.size <= ATLAS_EVIDENCE_MAX_RECORDS)
    require(corpus.revision != 0L || corpus.records.isEmpty())
    require(corpus.records.map { it.genreId }.distinct().size == corpus.records.size)
    val approvals = HashSet<String>()
    val buffer = AtlasBoundedBuffer()
    DataOutputStream(buffer).use { out ->
        fun source(s: AtlasSource) { out.writeUTF(s.title); out.writeUTF(s.url) }
        fun review(r: AtlasFactReview) { out.writeUTF(r.approvalId); out.writeUTF(r.licenseRef) }
        out.writeInt(ATLAS_EVIDENCE_MAGIC); out.writeInt(ATLAS_EVIDENCE_SCHEMA)
        out.writeLong(corpus.revision); out.writeInt(corpus.records.size)
        corpus.records.sortedBy { it.genreId }.forEach { record ->
            require(atlasRecordShape(record, legacyBase))
            require(record.reviews.all { approvals.add(it.approvalId) })
            out.writeUTF(record.genreId); out.writeUTF(record.revision)
            out.writeUTF(record.overview); source(record.source); review(record.reviews.first())
            out.writeInt(record.milestones.size)
            record.milestones.forEachIndexed { index, milestone ->
                out.writeUTF(milestone.period); out.writeUTF(milestone.title)
                out.writeUTF(milestone.description); source(milestone.source)
                review(record.reviews[index + 1])
            }
            atlasWriteEvidenceExtensions(out, record)
            record.reviews.drop(1 + record.milestones.size).forEach { review(it) }
        }
    }
    val payload = buffer.toByteArray()
    return payload + MessageDigest.getInstance("SHA-256").digest(payload)
}

internal fun atlasDecodeEvidence(bytes: ByteArray): AtlasEvidenceCorpus =
    atlasDecodeEvidenceShape(bytes, legacyBase = false)

internal fun atlasDecodeRecoveryBase(bytes: ByteArray): AtlasEvidenceCorpus =
    atlasDecodeEvidenceShape(bytes, legacyBase = true)

private fun atlasDecodeEvidenceShape(bytes: ByteArray, legacyBase: Boolean): AtlasEvidenceCorpus {
    require(bytes.size in (20 + ATLAS_EVIDENCE_DIGEST_BYTES)..ATLAS_EVIDENCE_MAX_BYTES)
    val payloadSize = bytes.size - ATLAS_EVIDENCE_DIGEST_BYTES
    val checksum = bytes.copyOfRange(payloadSize, bytes.size)
    val actual = MessageDigest.getInstance("SHA-256").run {
        update(bytes, 0, payloadSize); digest()
    }
    require(MessageDigest.isEqual(actual, checksum))
    // Decode the bounded slice without allocating a second full payload.
    DataInputStream(ByteArrayInputStream(bytes, 0, payloadSize)).use { input ->
        fun source() = AtlasSource(input.readUTF(), input.readUTF())
        fun review() = AtlasFactReview(input.readUTF(), input.readUTF())
        require(input.readInt() == ATLAS_EVIDENCE_MAGIC)
        val schema = input.readInt(); require(schema in 1..ATLAS_EVIDENCE_SCHEMA)
        val revision = input.readLong(); val count = input.readInt()
        require(revision >= 0 && count in 0..ATLAS_EVIDENCE_MAX_RECORDS)
        require(revision != 0L || count == 0)
        val seen = HashSet<String>()
        val approvals = HashSet<String>()
        val records = List(count) {
            val id = input.readUTF(); val recordRevision = input.readUTF()
            val overview = input.readUTF(); val overviewSource = source()
            val reviews = arrayListOf(review())
            val n = input.readInt(); require(n in 0..6)
            val milestones = List(n) {
                AtlasMilestone(input.readUTF(), input.readUTF(), input.readUTF(), source()).also {
                    reviews.add(review())
                }
            }
            val scenes = if (schema == 1) emptyList() else {
                val size = input.readInt(); require(size in 0..6)
                List(size) { AtlasMusicScene(input.readUTF(), input.readUTF(), input.readUTF(), source()) }
            }
            val relations = if (schema == 1) emptyList() else {
                val size = input.readInt(); require(size in 0..12)
                List(size) {
                    val target = input.readUTF(); val kind = AtlasRelationKind.valueOf(input.readUTF())
                    val title = input.readUTF(); val explanation = input.readUTF()
                    val sources = input.readInt(); require(sources in 1..3)
                    AtlasVerifiedRelation(id, target, kind, List(sources) { source() }, title, explanation)
                }
            }
            repeat(scenes.size + relations.size) { reviews.add(review()) }
            AtlasKnowledgeEvidence(id, recordRevision, overview, overviewSource, milestones, reviews, scenes, relations).also {
                require(seen.add(id) && atlasRecordShape(it, legacyBase))
                require(it.reviews.all { review -> approvals.add(review.approvalId) })
            }.detached()
        }
        require(input.read() == -1) // no appended/unknown records
        // The memo retains these decoded records: never publish a mutable
        // collection that could diverge from the authenticated package digest.
        return AtlasEvidenceCorpus(revision, Collections.unmodifiableList(records))
    }
}

internal fun atlasEvidenceReceipt(bytes: ByteArray, revision: Long): ByteArray =
    ByteArrayOutputStream().let { buffer ->
        DataOutputStream(buffer).use { out ->
            out.writeInt(0x4D415232); out.writeLong(revision)
            out.write(MessageDigest.getInstance("SHA-256").digest(bytes))
        }
        buffer.toByteArray().let { it + MessageDigest.getInstance("SHA-256").digest(it) }
    }

internal fun atlasValidateEvidenceReceipt(receipt: ByteArray) {
    require(receipt.size == 76)
    require(MessageDigest.isEqual(receipt.copyOfRange(44, 76),
        MessageDigest.getInstance("SHA-256").digest(receipt.copyOfRange(0, 44))))
    val revision = DataInputStream(ByteArrayInputStream(receipt)).use {
        require(it.readInt() == 0x4D415232)
        it.readLong().also { value -> require(value >= 0) }
    }
    require(receipt.copyOfRange(12, 44).any { it != 0.toByte() })
    // Revision zero has exactly one legal structural identity. Reject a
    // checksum-valid but impossible bootstrap marker before observing a floor.
    if (revision == 0L) require(atlasIsEmptyEvidenceReceipt(receipt))
}


// A policy version can only advance, or be reused with its exact identity.
internal fun atlasPolicyFloorAllows(previousVersion: Long, previousDigest: String,
    nextVersion: Long, nextDigest: String): Boolean =
    previousVersion > 0 && nextVersion >= previousVersion &&
        previousDigest.matches(Regex("[0-9a-f]{64}")) && previousDigest.any { it != '0' } &&
        nextDigest.matches(Regex("[0-9a-f]{64}")) && nextDigest.any { it != '0' } &&
        (nextVersion > previousVersion || nextDigest == previousDigest)

/** A missing floor is only a bootstrap when the private namespace is empty
 * and no policy has already been observed. After process death, remaining
 * corpus/receipt/stage files are evidence that this is not a new install.
 * Does not detect a coordinated removal of all persistent state. */
internal fun atlasMayBootstrapPolicyFloor(observedPolicy: Boolean, existingNames: Set<String>): Boolean =
    !observedPolicy && existingNames.isEmpty()

/** Recovery may inspect only the exact durable namespace, including the
 * two AtomicFile sidecars per base. Unknown entries are never removed or
 * interpreted as an empty corpus. Directory safety is checked separately. */
private val atlasEvidenceBaseNames = setOf("approved-v1.bin", "revision.receipt", "approved.stage", "policy.floor")
internal fun atlasEvidenceNamespaceIsKnown(names: Set<String>): Boolean =
    names.all { name -> atlasEvidenceBaseNames.any { base ->
        name == base || name == "$base.bak" || name == "$base.new"
    } }

/** Canonical, bounded on-disk floor; reject signs, padding and overflow. */
internal fun atlasParsePolicyFloor(bytes: ByteArray): Pair<Long, String>? {
    if (bytes.size !in 66..84) return null
    val raw = bytes.toString(Charsets.US_ASCII)
    if (!raw.matches(Regex("[1-9][0-9]{0,18}:[0-9a-f]{64}"))) return null
    val version = raw.substringBefore(':').toLongOrNull() ?: return null
    val digest = raw.substringAfter(':')
    if (digest.all { it == '0' }) return null
    return version to digest
}

/** Private, bounded, offline authority for approved non-seed evidence.
 * Only a trusted Mobile editorial importer may publish a signed successor.
 * No UI or network import is exposed here. A full-pack CAS avoids resurrecting
 * withdrawn records via an old writer. Process-local mutex, no background jobs.
 */
// One production owner per private namespace. The engine is also used by
// Android regression fixtures in a separate, disposable private directory.
// Fault boundaries are synchronous, off-main, and no-op in production.
internal enum class AtlasEvidenceCommitBoundary { POLICY_WRITE, STAGE_CONFIRMED, RECEIPT_CONFIRMED }
internal object MichiAtlasEvidenceStore : AtlasEvidenceStoreEngine()

internal open class AtlasEvidenceStoreEngine(
    private val checkpoint: (AtlasEvidenceCommitBoundary) -> Unit = {},
) {
    private val mutex = Mutex()
    private val reviewIssuer = Any()
    private val watermark = AtlasEvidenceWatermark()
    private val memo = AtlasEvidenceReadMemo(retainWithoutSession = false)
    private var observedPolicy: Pair<Long, String>? = null
    // A validated newer release intent must not resurrect an older authority
    // merely because writing the floor failed. This additional fence is local
    // to the process; the durable floor remains independently verified.
    private var requestedPolicy: Pair<Long, String>? = null
    // Track structural observations too: a pending import review may exist
    // before any authenticated corpus has ever been displayed.
    private var observedStorage: Pair<Long, String>? = null
    private var policyReadFailed = false
    private var corpusReadFailed = false
    private val epoch = MutableStateFlow(AtlasEvidenceEpoch(0))
    val changes = epoch.asStateFlow()
    // No disk or mutex on UI disposal; only the short retention monitor.
    fun openReadSession(): java.io.Closeable = memo.openSession()

    private fun file(context: Context): File =
        File(File(context.noBackupFilesDir, "michi-atlas-evidence"), "approved-v1.bin")

    private fun receiptFile(target: File) = File(target.parentFile, "revision.receipt")
    private fun stagedFile(target: File) = File(target.parentFile, "approved.stage")

    private fun existsAtomic(file: File): Boolean = file.exists() ||
        File(file.path + ".bak").exists() || File(file.path + ".new").exists()

    private fun readBounded(file: File, min: Int, max: Int): ByteArray =
        AtomicFile(file).openRead().use { input ->
            val length = input.channel.size()
            if (length !in min.toLong()..max.toLong()) throw IOException("Invalid local record size")
            ByteArray(length.toInt()).also {
                DataInputStream(input).readFully(it)
                if (input.read() != -1) throw IOException("Local record changed while reading")
            }
        }

    private fun writeAtomic(file: File, bytes: ByteArray) {
        val atomic = AtomicFile(file)
        var stream: FileOutputStream? = null
        try {
            val opened = atomic.startWrite(); stream = opened
            opened.write(bytes); opened.fd.sync()
            atomic.finishWrite(opened); stream = null
        } finally { stream?.let(atomic::failWrite) }
        if (!readBounded(file, bytes.size, bytes.size).contentEquals(bytes))
            throw IOException("Local record write not confirmed")
    }

    private fun writeReceipt(file: File, bytes: ByteArray) {
        atlasValidateEvidenceReceipt(bytes)
        writeAtomic(file, bytes)
        // The exact receipt has already been read back. Remember it NOW,
        // before any further directory inspection, promotion or cache work.
        if (!watermark.observeReceipt(bytes)) throw IOException("Receipt conflicts with observed floor")
    }

    // Receipt is intentionally independent of the corpus. It detects a stale
    // corpus restored alone, not an attacker restoring ALL private files.
    private data class Stored(val bytes: ByteArray?, val corpus: AtlasEvidenceCorpus, val digest: String? = null)

    // Only the release composition root supplies policy. Persist a monotonic
    // floor even when the current corpus is quarantined. No downgrade or
    // same-version change of pins/registry is accepted by K27-aware readers.
    private fun invalidateObservedAuthority() {
        memo.clear()
        if (!epoch.value.updating) epoch.value = AtlasEvidenceEpoch(epoch.value.number + 1)
    }

    private fun notePolicyFailure() {
        // Invalidate once per observed failure episode, even on an empty base.
        // Repeated failed reads must not cause an epoch/recomposition loop.
        if (!policyReadFailed) { policyReadFailed = true; invalidateObservedAuthority() }
    }

    private suspend fun admitPolicy(context: Context, verifier: AtlasEvidenceImportVerifier): Boolean = try {
        admitPolicyLocked(context, verifier)
    } catch (failure: IOException) {
        notePolicyFailure(); throw failure
    } catch (failure: IllegalArgumentException) {
        notePolicyFailure(); throw failure
    } catch (failure: SecurityException) {
        notePolicyFailure(); throw failure
    }

    private suspend fun admitPolicyLocked(context: Context, verifier: AtlasEvidenceImportVerifier): Boolean {
        if (!verifier.isPersistentPolicy) return false
        val requested = requestedPolicy
        if (requested != null && !atlasPolicyFloorAllows(requested.first, requested.second,
                verifier.policyVersion, verifier.policyDigest)) return false
        val parent = file(context).parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Evidence directory unavailable")
        if (!atlasPrivateDirectoryIsSafe(parent)) throw IOException("Unsafe evidence directory")
        val names = parent.list()?.toSet() ?: throw IOException("Unreadable evidence directory")
        if (!atlasEvidenceNamespaceIsKnown(names)) throw IOException("Unknown evidence directory entry")
        val policy = File(parent, "policy.floor")
        val next = "${verifier.policyVersion}:${verifier.policyDigest}".toByteArray(Charsets.US_ASCII)
        val observed = observedPolicy
        // An obsolete caller is not evidence of disk corruption. In particular
        // do not clear a newer screen's authenticated observation on rejection.
        if (observed != null && !atlasPolicyFloorAllows(observed.first, observed.second,
                verifier.policyVersion, verifier.policyDigest)) return false
        val hasFloor = existsAtomic(policy)
        if (!hasFloor) {
            // Never install a fresh floor over orphaned evidence, even on a
            // cold process with no in-memory observation. Check the entire
            // dedicated namespace, not only the current corpus filename.
            if (!atlasMayBootstrapPolicyFloor(observed != null, names))
                throw IOException("Missing policy floor in non-empty evidence store")
        }
        if (hasFloor) {
            val disk = atlasParsePolicyFloor(readBounded(policy, 66, 84))
                ?: throw IOException("Invalid policy floor")
            if (observed != null && !atlasPolicyFloorAllows(observed.first, observed.second, disk.first, disk.second))
                throw IOException("Policy floor rollback or conflict")
            if (observed != null && disk != observed) invalidateObservedAuthority()
            observedPolicy = disk
            policyReadFailed = false
            if (!atlasPolicyFloorAllows(disk.first, disk.second, verifier.policyVersion, verifier.policyDigest)) return false
            if (verifier.policyVersion == disk.first) {
                requestedPolicy = disk
                return true
            }
        }
        // The policy advance invalidates live projections before any disk write.
        coroutineContext.ensureActive()
        return withContext(NonCancellable) {
            val number = epoch.value.number + 1
            epoch.value = AtlasEvidenceEpoch(number, updating = true)
            memo.clear()
            try {
                requestedPolicy = verifier.policyVersion to verifier.policyDigest
                checkpoint(AtlasEvidenceCommitBoundary.POLICY_WRITE)
                writeAtomic(policy, next)
                observedPolicy = verifier.policyVersion to verifier.policyDigest
                policyReadFailed = false
                // Best-effort physical cleanup; the authenticated provider is
                // still required even if derived-file deletion fails.
                MichiAtlasKnowledgeStore.invalidateAll(context)
                true
            } finally { epoch.value = AtlasEvidenceEpoch(number + 1) }
        }
    }

    private fun read(context: Context): Stored {
        return try {
            readCommitted(context).also { stored ->
                // A virtual empty base is distinguishable from no observation.
                // Track the structural identity independently of memo retention.
                val identity = stored.corpus.revision to (stored.digest ?: "")
                val prior = observedStorage
                observedStorage = identity
                corpusReadFailed = false
                if (prior != null && prior != identity) invalidateObservedAuthority()
            }
        } catch (failure: IOException) {
            noteCorpusFailure(); throw failure
        } catch (failure: IllegalArgumentException) {
            noteCorpusFailure(); throw failure
        } catch (failure: SecurityException) {
            noteCorpusFailure(); throw failure
        }
    }

    private fun noteCorpusFailure() {
        if (!corpusReadFailed) { corpusReadFailed = true; invalidateObservedAuthority() }
    }

    private fun readCommitted(context: Context): Stored {
        val target = file(context)
        val receipt = receiptFile(target)
        val stage = stagedFile(target)
        val parent = target.parentFile ?: throw IOException("Evidence directory unavailable")
        if (!atlasPrivateDirectoryIsSafe(parent)) throw IOException("Unsafe evidence directory")
        val names = parent.list()?.toSet() ?: throw IOException("Unreadable evidence directory")
        if (!atlasEvidenceNamespaceIsKnown(names)) throw IOException("Unknown evidence directory entry")
        val hasReceipt = existsAtomic(receipt)
        val hasTarget = existsAtomic(target)
        if (!hasReceipt && !hasTarget) {
            memo.clear()
            if (existsAtomic(stage) || !watermark.acceptMissing())
                throw IOException("Previously observed evidence is missing or transaction incomplete")
            return Stored(null, AtlasEvidenceCorpus(0, emptyList()))
        }
        if (!hasReceipt) throw IOException("Missing durable receipt")
        val expected = readBounded(receipt, 76, 76)
        // Observe the durable receipt before looking for a matching target or
        // stage. A valid higher receipt with a missing pack must not allow a
        // later restoration of an older pair in this same process.
        if (!watermark.observeReceipt(expected))
            throw IOException("Evidence receipt rollback or conflict")
        if (!hasTarget && atlasIsEmptyEvidenceReceipt(expected)) {
            // Durable bootstrap: death before the first receipt publication
            // leaves only an uncommitted stage. Never expose that stage.
            if (!watermark.accept(0, expected.copyOfRange(12, 44)))
                throw IOException("Empty bootstrap rollback")
            memo.clear()
            if (existsAtomic(stage)) AtomicFile(stage).delete()
            if (existsAtomic(stage)) throw IOException("Uncommitted stage cleanup failed")
            return Stored(null, AtlasEvidenceCorpus(0, emptyList()))
        }
        fun candidate(file: File): Stored? {
            if (!existsAtomic(file)) return null
            return try {
                val bytes = readBounded(file, 52, ATLAS_EVIDENCE_MAX_BYTES)
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                // Reject a stale target before decoding it. The receipt is
                // checked again against the decoded revision, not just bytes.
                if (!MessageDigest.isEqual(digest, expected.copyOfRange(12, 44))) return null
                val key = digest.joinToString("") { "%02x".format(it.toInt() and 255) }
                val corpus = memo.structural(key) { atlasStoredCorpusForRecovery(bytes) }
                val revision = DataInputStream(ByteArrayInputStream(expected)).use {
                    it.readInt(); it.readLong()
                }
                if (corpus.revision != revision) return null
                Stored(bytes, corpus, key)
            } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
        }
        val committed = candidate(target)
        val selected = committed ?: run {
            val pending = candidate(stage) ?: throw IOException("Corpus does not match durable receipt")
            // Check rollback BEFORE destructive promotion. Never delete the
            // current target first; Android rename replaces a regular file
            // atomically in the same private directory or reports failure.
            if (!watermark.accept(pending.corpus.revision, expected.copyOfRange(12, 44)))
                throw IOException("Staged evidence rollback")
            if (listOf(target, stage).any { f ->
                    File(f.path + ".bak").exists() || File(f.path + ".new").exists()
                } || !stage.renameTo(target)) throw IOException("Pending evidence promotion failed")
            candidate(target) ?: throw IOException("Recovered corpus unreadable")
        }
        if (!watermark.accept(selected.corpus.revision, expected.copyOfRange(12, 44)))
            throw IOException("Evidence revision rollback or conflicting corpus")
        if (existsAtomic(stage)) AtomicFile(stage).delete()
        if (existsAtomic(stage)) throw IOException("Uncommitted stage cleanup failed")
        return selected
    }

    private fun authenticate(stored: Stored, verifier: AtlasEvidenceImportVerifier): AtlasVerifiedImport? {
        val bytes = stored.bytes ?: return null
        val digest = stored.digest ?: return null
        val previous = memo.authenticatedDigest()
        val verified = memo.authenticate(digest, verifier) { verifier.verify(bytes) }
        // If a fresh verification loses previously observed trust, invalidate
        // outstanding UI projections once. A persistently quarantined corpus
        // must not generate a new epoch on every unsuccessful read.
        if (verified == null && previous == digest) invalidateObservedAuthority()
        return verified
    }

    // Seed pages do not require reading or verifying the extension, but a
    // newer trusted policy still advances the shared epoch before returning.
    suspend fun admitForSeed(context: Context, verifier: AtlasEvidenceImportVerifier?): Unit =
        withContext(Dispatchers.IO) { mutex.withLock {
            if (verifier != null) admitPolicy(context, verifier)
            Unit
        } }

    /** Diagnostic uses the same mutex, receipt and admission rules as reads.
     * It never exposes a quarantined record or claims that a missing signer
     * is the particular cause of a verification failure. No periodic polling.
     */
    suspend fun inspect(context: Context, verifier: AtlasEvidenceImportVerifier?): AtlasEditorialStatus =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    if (verifier == null) {
                        val target = file(context)
                        if (target.parentFile?.exists() == true && !atlasPrivateDirectoryIsSafe(target.parentFile!!))
                            return@withLock AtlasEditorialStatus.Unavailable
                        // No authority: inspect presence only. AtomicFile.openRead
                        // may promote a backup or delete an auxiliary file; that
                        // recovery belongs to a configured, admitted authority.
                        val parent = target.parentFile
                        val hasLocalState = if (parent?.exists() == true) {
                            (parent.list() ?: return@withLock AtlasEditorialStatus.Unavailable).isNotEmpty()
                        } else false
                        return@withLock if (hasLocalState) AtlasEditorialStatus.UnconfiguredWithLocalData
                        else AtlasEditorialStatus.NotConfigured
                    }
                    if (!admitPolicy(context, verifier)) {
                        return@withLock AtlasEditorialStatus.PolicyRejected
                    }
                    val stored = read(context)
                    if (stored.bytes == null) return@withLock if (verifier.isConfigured)
                        AtlasEditorialStatus.Empty else AtlasEditorialStatus.NoActiveSigners
                    val verified = authenticate(stored, verifier) ?: return@withLock AtlasEditorialStatus.RecoveryBase(
                        stored.corpus.revision, atlasRecoveryBaseDigest(stored.corpus))
                    AtlasEditorialStatus.Verified(verified.corpus.revision, verified.corpus.records.size)
                } catch (_: IOException) { AtlasEditorialStatus.Unavailable }
                  catch (_: IllegalArgumentException) { AtlasEditorialStatus.Unavailable }
                  catch (_: SecurityException) { AtlasEditorialStatus.Unavailable }
            }
        }

    suspend fun find(context: Context, id: String, verifier: AtlasEvidenceImportVerifier?): AtlasKnowledgeEvidence? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val expected = epoch.value
                coroutineContext.ensureActive()
                if (expected.updating || verifier == null || !admitPolicy(context, verifier)) {
                    return@withLock null
                }
                coroutineContext.ensureActive()
                if (epoch.value != expected) return@withLock null
                val stored = read(context)
                val digest = stored.digest ?: return@withLock null
                coroutineContext.ensureActive()
                if (epoch.value != expected) return@withLock null
                val verified = authenticate(stored, verifier) ?: return@withLock null
                coroutineContext.ensureActive()
                if (epoch.value != expected) return@withLock null
                // Same publication contract as a batch: never cross an epoch
                // change inside this call, even if the new corpus is valid.
                val record = memo.record(digest, verifier, verified, id)
                coroutineContext.ensureActive()
                record.takeIf { epoch.value == expected }
            }
        }

    /** One authenticated read for a bounded navigation operation. No result
     * survives the operation as an additional session cache. */
    suspend fun findBatch(context: Context, ids: Set<String>, verifier: AtlasEvidenceImportVerifier?):
        Map<String, AtlasKnowledgeEvidence> = withContext(Dispatchers.IO) {
        if (ids.isEmpty() || ids.size > ATLAS_MAX_ROUTE_DEPTH) return@withContext emptyMap()
        mutex.withLock {
            val expected = epoch.value
            coroutineContext.ensureActive()
            if (expected.updating || verifier == null || !admitPolicy(context, verifier)) {
                return@withLock emptyMap()
            }
            coroutineContext.ensureActive()
            if (epoch.value != expected) return@withLock emptyMap()
            val stored = read(context)
            val digest = stored.digest ?: return@withLock emptyMap()
            coroutineContext.ensureActive()
            if (epoch.value != expected) return@withLock emptyMap()
            val verified = authenticate(stored, verifier) ?: return@withLock emptyMap()
            coroutineContext.ensureActive()
            if (epoch.value != expected) return@withLock emptyMap()
            val result = linkedMapOf<String, AtlasKnowledgeEvidence>()
            for (id in ids) {
                coroutineContext.ensureActive()
                if (!atlasCanonicalIdShape(id) || genreIsUnclassified(id)) continue
                memo.record(digest, verifier, verified, id)?.let { result[id] = it }
            }
            coroutineContext.ensureActive()
            if (epoch.value == expected) java.util.Collections.unmodifiableMap(result) else emptyMap()
        }
    }

    // Capture review after the first policy-floor write and any recovery. A
    // quarantined base is usable only for structural CAS, not display authority.
    suspend fun previewSignedCorpus(context: Context, verifier: AtlasEvidenceImportVerifier,
        packageBytes: ByteArray): AtlasEvidenceImportReview? = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                coroutineContext.ensureActive()
                if (!verifier.isConfigured || !admitPolicy(context, verifier)) return@withLock null
                coroutineContext.ensureActive()
                val verified = verifier.verify(packageBytes) ?: return@withLock null
                coroutineContext.ensureActive()
                val current = read(context).corpus
                coroutineContext.ensureActive()
                val preview = atlasImportPreview(current, verified, allowLegacyBase = true) ?: return@withLock null
                coroutineContext.ensureActive()
                val captured = epoch.value
                if (captured.updating) return@withLock null
                AtlasEvidenceImportReview(preview, captured, verifier.policyVersion, verifier.policyDigest, reviewIssuer)
            } catch (_: IOException) { null }
              catch (_: IllegalArgumentException) { null }
              catch (_: SecurityException) { null }
        }
    }

    // No unsigned replace/revoke entry point remains. A withdrawal is a signed
    // successor (possibly empty) using the exact quarantined base digest.
    suspend fun replaceSignedCorpus(context: Context, verifier: AtlasEvidenceImportVerifier,
        packageBytes: ByteArray, confirmed: AtlasEvidenceImportReview): AtlasEvidenceChange =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                coroutineContext.ensureActive()
                if (packageBytes.size !in 64..ATLAS_IMPORT_MAX_BYTES) return@withLock AtlasEvidenceChange.Rejected
                if (confirmed.issuer !== reviewIssuer ||
                    !atlasImportReviewMatches(confirmed, epoch.value, verifier.policyVersion, verifier.policyDigest))
                    return@withLock AtlasEvidenceChange.Conflict
                val bytes = packageBytes.copyOf()
                val previous = try {
                    if (!admitPolicy(context, verifier)) return@withLock AtlasEvidenceChange.Rejected
                    coroutineContext.ensureActive()
                    read(context).corpus
                } catch (_: IOException) { return@withLock AtlasEvidenceChange.Unavailable }
                  catch (_: IllegalArgumentException) { return@withLock AtlasEvidenceChange.Unavailable }
                  catch (_: SecurityException) { return@withLock AtlasEvidenceChange.Unavailable }
                coroutineContext.ensureActive()
                val verified = verifier.verify(bytes) ?: return@withLock AtlasEvidenceChange.Rejected
                coroutineContext.ensureActive()
                // Admission/recovery may have advanced the epoch even while
                // preserving the same structural base. Consent cannot cross it.
                if (!atlasImportReviewMatches(confirmed, epoch.value, verifier.policyVersion, verifier.policyDigest))
                    return@withLock AtlasEvidenceChange.Conflict
                if (verified.packageDigest != confirmed.preview.packageDigest) return@withLock AtlasEvidenceChange.Rejected
                val admittedPreview = atlasImportPreview(previous, verified, allowLegacyBase = true)
                    ?: return@withLock AtlasEvidenceChange.Conflict
                if (admittedPreview != confirmed.preview) return@withLock AtlasEvidenceChange.Conflict
                val next = verified.corpus
                val affected = atlasChangedEvidenceIds(admittedPreview)
                // Once commit starts, finish the tiny local transaction and publish a fresh
                // epoch even on failure. UI producers reject all obsolete epochs.
                coroutineContext.ensureActive()
                withContext(NonCancellable) {
                    val number = epoch.value.number + 1
                    epoch.value = AtlasEvidenceEpoch(number, updating = true)
                    memo.clear()
                    try {
                        val target = file(context)
                        val parent = target.parentFile ?: return@withContext AtlasEvidenceChange.Unavailable
                        if (!parent.isDirectory && !parent.mkdirs()) return@withContext AtlasEvidenceChange.Unavailable
                        val receipt = receiptFile(target)
                        val stage = stagedFile(target)
                        // Bound temporary footprint: one old pack + one new pack + receipts.
                        // Refuse unknown/residual files rather than evict approved evidence.
                        val names = setOf(target.name, receipt.name, "policy.floor")
                        val children = parent.listFiles() ?: return@withContext AtlasEvidenceChange.Unavailable
                        if (!atlasPrivateDirectoryIsSafe(parent) || children.any { it.name !in names } ||
                            bytes.size > ATLAS_EVIDENCE_MAX_BYTES - 76 - 84 ||
                            parent.usableSpace < bytes.size.toLong() + 152L)
                            return@withContext AtlasEvidenceChange.Unavailable
                        // Establish a recoverable empty base before staging the
                        // first pack. Old orphan stages without a receipt still
                        // fail closed; they are not proof of an empty history.
                        if (!existsAtomic(receipt) && !existsAtomic(target) && previous.revision == 0L) {
                            writeReceipt(receipt, atlasEmptyEvidenceReceipt())
                        }
                        writeAtomic(stage, bytes)
                        checkpoint(AtlasEvidenceCommitBoundary.STAGE_CONFIRMED)
                        // Publish receipt before promotion. On interruption, read() can
                        // recover the exact committed stage or fail closed, never use an old pack.
                        writeReceipt(receipt, atlasEvidenceReceipt(bytes, next.revision))
                        checkpoint(AtlasEvidenceCommitBoundary.RECEIPT_CONFIRMED)
                        // AtomicFile.finishWrite alone does not report all filesystem failures.
                        val committed = read(context)
                        if (committed.bytes?.contentEquals(bytes) != true || committed.digest != verified.packageDigest) {
                            return@withContext AtlasEvidenceChange.Unavailable
                        }
                        // The very same bytes were verified inside this mutex;
                        // reuse that result only for the immutable release policy.
                        memo.authenticate(verified.packageDigest, verifier) { verified }
                        val purged = try {
                            // Previously quarantined records may have left derived copies
                            // with obsolete schema/identity. Do not retain them on migration.
                            if (admittedPreview.legacyBase) MichiAtlasKnowledgeStore.invalidateAll(context)
                            else MichiAtlasKnowledgeStore.invalidateGenres(context, affected)
                        }
                            catch (_: IOException) { false }
                            catch (_: SecurityException) { false }
                        AtlasEvidenceChange.Committed(next.revision, purged)
                    } catch (_: IOException) { AtlasEvidenceChange.Unavailable }
                    catch (_: IllegalArgumentException) { AtlasEvidenceChange.Unavailable }
                    catch (_: SecurityException) { AtlasEvidenceChange.Unavailable }
                    finally { epoch.value = AtlasEvidenceEpoch(number + 1) }
                }
            }
        }
}

/** The built-in seed catalogue retains its existing independent authority.
 * An unreadable extension cannot be silently replaced by cached model text.
 */
internal class AtlasLocalKnowledgeProvider(context: Context, private val verifier: AtlasEvidenceImportVerifier? = null) : AtlasKnowledgeEvidenceProvider {
    private val application = context.applicationContext
    override val changes = MichiAtlasEvidenceStore.changes
    override suspend fun findApprovedEvidenceBatch(ids: Set<String>): Map<String, AtlasKnowledgeEvidence> {
        if (ids.size > ATLAS_MAX_ROUTE_DEPTH) return emptyMap()
        val expected = changes.value
        if (expected.updating) return emptyMap()
        val result = linkedMapOf<String, AtlasKnowledgeEvidence>()
        val extensions = linkedSetOf<String>()
        for (id in ids) {
            coroutineContext.ensureActive()
            if (!atlasCanonicalIdShape(id) || genreIsUnclassified(id)) continue
            val seed = AtlasSeedKnowledgeProvider.findApprovedEvidence(id)
            if (seed != null) result[id] = seed else extensions.add(id)
        }
        try {
            if (extensions.isNotEmpty()) result.putAll(MichiAtlasEvidenceStore.findBatch(application, extensions, verifier))
            else if (result.isNotEmpty()) MichiAtlasEvidenceStore.admitForSeed(application, verifier)
        } catch (_: IOException) { }
          catch (_: IllegalArgumentException) { }
          catch (_: SecurityException) { }
        coroutineContext.ensureActive()
        return if (changes.value == expected) java.util.Collections.unmodifiableMap(result) else emptyMap()
    }
    override suspend fun findApprovedEvidence(canonicalGenreId: String): AtlasKnowledgeEvidence? {
        // Apply policy even when opening a seed, but independent seed content
        // remains available if the extension is corrupt or not configured.
        if (!atlasCanonicalIdShape(canonicalGenreId) || genreIsUnclassified(canonicalGenreId)) return null
        val seed = AtlasSeedKnowledgeProvider.findApprovedEvidence(canonicalGenreId)
        return try {
            if (seed != null) {
                MichiAtlasEvidenceStore.admitForSeed(application, verifier)
                seed
            } else MichiAtlasEvidenceStore.find(application, canonicalGenreId, verifier)
        } catch (_: IOException) { seed }
          catch (_: IllegalArgumentException) { seed }
          catch (_: SecurityException) { seed }
    }
}
