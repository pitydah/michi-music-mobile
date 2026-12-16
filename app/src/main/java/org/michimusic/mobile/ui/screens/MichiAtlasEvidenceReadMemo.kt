package org.michimusic.mobile.ui.screens

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/** Evidence operations are serialized by the store mutex. A short monitor
 * protects retention metadata only; never hold it across decoding, signature
 * checks, I/O, index construction or record copying. Closing the final screen
 * releases the strong references without forgetting the last observed digest.
 */
internal class AtlasEvidenceReadMemo(private val retainWithoutSession: Boolean = true) {
    private data class Entry(
        val digest: String,
        val corpus: AtlasEvidenceCorpus,
        val verifier: AtlasEvidenceImportVerifier? = null,
        val verified: AtlasVerifiedImport? = null,
        val index: Map<String, AtlasKnowledgeEvidence> = emptyMap(),
    )
    private val gate = Any()
    private var leases = 0
    private var generation = 0L
    private var entry: Entry? = null
    // Only the evidence-store mutex owns this observation, independent of
    // the UI retention lease. Disposing UI must not weaken rollback checks.
    private var observedDigest: String? = null
    private fun retaining() = retainWithoutSession || leases > 0

    fun openSession(): Closeable {
        synchronized(gate) { leases++ }
        val released = AtomicBoolean(false)
        return Closeable {
            if (released.compareAndSet(false, true)) synchronized(gate) {
                leases--
                if (!retaining()) { generation++; entry = null }
                Unit
            }
        }
    }

    fun authenticatedDigest(): String? = observedDigest

    fun clear() {
        observedDigest = null
        synchronized(gate) { generation++; entry = null }
    }

    fun structural(key: String, decode: () -> AtlasEvidenceCorpus): AtlasEvidenceCorpus {
        val ticket = synchronized(gate) {
            entry?.takeIf { it.digest == key }?.let { return it.corpus }
            entry = null; generation++
            generation.takeIf { retaining() }
        }
        if (observedDigest != key) observedDigest = null
        val decoded = decode()
        synchronized(gate) {
            if (ticket != null && ticket == generation && retaining()) entry = Entry(key, decoded)
            Unit
        }
        return decoded
    }

    fun authenticate(key: String, policy: AtlasEvidenceImportVerifier,
        verify: () -> AtlasVerifiedImport?): AtlasVerifiedImport? {
        val ticket = synchronized(gate) {
            val previous = entry
            if (policy.immutablePolicy && previous != null && previous.digest == key && previous.verifier === policy)
                previous.verified?.let { return it }
            entry = previous?.takeIf { it.digest == key }?.copy(verifier = null,
                verified = null, index = emptyMap())
            generation++
            generation.takeIf { retaining() && policy.immutablePolicy }
        }
        observedDigest = null
        val result = verify()?.takeIf { it.packageDigest == key } ?: return null
        if (policy.immutablePolicy) {
            observedDigest = key
            if (ticket != null) {
                val indexed = result.corpus.records.associateBy { it.genreId }
                synchronized(gate) {
                    if (ticket == generation && retaining())
                        entry = Entry(key, result.corpus, policy, result, indexed)
                    Unit
                }
            }
        }
        return result
    }

    fun record(key: String, policy: AtlasEvidenceImportVerifier,
        result: AtlasVerifiedImport, id: String): AtlasKnowledgeEvidence? {
        val snapshot = synchronized(gate) { entry }
        return (if (snapshot != null && snapshot.digest == key && snapshot.verifier === policy && snapshot.verified === result)
            snapshot.index[id] else result.corpus.records.singleOrNull { it.genreId == id })?.detached()
    }
}

/** A revision-zero receipt is a durable bootstrap marker, not a signed pack.
 * Only its exact digest authorizes the empty virtual base and stage cleanup.
 */
internal fun atlasEmptyEvidenceReceipt(): ByteArray =
    atlasEvidenceReceipt(atlasEncodeEvidence(AtlasEvidenceCorpus(0, emptyList())), 0)

internal fun atlasIsEmptyEvidenceReceipt(receipt: ByteArray): Boolean =
    receipt.contentEquals(atlasEmptyEvidenceReceipt())

internal fun atlasChangedEvidenceIds(preview: AtlasEvidenceImportPreview): Set<String> =
    (preview.added + preview.updated + preview.removed).toSet()
