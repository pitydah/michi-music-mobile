package org.michimusic.mobile.ui.screens

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.ProviderException
import java.security.spec.X509EncodedKeySpec
import java.util.Collections
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

// MAIP v2: magic, version, key ID (modified UTF), base SHA-256,
// current MARG SHA-256, approved dossier SHA-256,
// payload length, canonical MAE v2 payload, signature length, RSA signature.
// The signature covers every byte before the signature length.
internal const val ATLAS_IMPORT_MAX_BYTES = ATLAS_EVIDENCE_MAX_BYTES - 76 - 84
private const val ATLAS_IMPORT_MAGIC = 0x4D414950

internal fun atlasImportDigest(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

// MAIP key IDs are ASCII. Reject overlong modified-UTF encodings even if
// DataInputStream.readUTF would decode them to a valid pinned identifier.
private fun DataInputStream.readCanonicalSignerId(): String {
    val length = readUnsignedShort()
    require(length in 1..96)
    val raw = ByteArray(length).also { readFully(it) }
    val id = raw.toString(Charsets.US_ASCII)
    require(id.matches(Regex("[A-Za-z0-9._:-]{1,96}")))
    return id
}

private fun ByteArray.atlasImportHex(): String = joinToString("") { "%02x".format(it.toInt() and 255) }

internal fun atlasCorpusDigest(corpus: AtlasEvidenceCorpus): String = atlasImportDigest(atlasEncodeEvidence(corpus))

internal data class AtlasVerifiedImport(
    val keyId: String,
    val baseDigest: String,
    val corpus: AtlasEvidenceCorpus,
    val packageDigest: String,
    val registryDigest: String,
    val dossierDigest: String,
)

/** No key is accepted from a package. Only pins supplied by the trusted
 * application composition root may authorize evidence. No default key. */
internal class AtlasEvidenceImportVerifier private constructor(
    trustedKeys: Map<String, PublicKey>,
    canonicalGenreIds: Set<String>,
    private val registrySha256: String,
    internal val policyVersion: Long,
    internal val policyDigest: String,
    private val allowedRevision: (String, Long) -> Boolean,
    internal val immutablePolicy: Boolean,
) {
    // Generic verification cannot opt into persistence or signature memoization.
    constructor(trustedKeys: Map<String, PublicKey>, canonicalGenreIds: Set<String>,
        registrySha256: String, policyVersion: Long = 0, policyDigest: String = "",
        allowedRevision: (String, Long) -> Boolean = { _, _ -> true }) : this(
        trustedKeys, canonicalGenreIds, registrySha256, policyVersion, policyDigest,
        allowedRevision, false)

    companion object {
        /** The sole persistent construction path validates the pinned SPKI and
         * derives its own policy digest and immutable revision intervals. */
        fun fromReleasePins(pins: List<AtlasEditorialPin>, registry: AtlasGenreRegistrySnapshot,
            policyVersion: Long): AtlasEvidenceImportVerifier? {
            if (policyVersion <= 0 || pins.size > 16) return null
            val ids = registry.genreIds
            val snapshot = pins.toList()
            if (snapshot.map { it.keyId }.distinct().size != snapshot.size ||
                snapshot.map { it.spkiSha256 }.distinct().size != snapshot.size) return null
            if (snapshot.any { pin ->
                !pin.keyId.matches(Regex("[A-Za-z0-9._:-]{1,96}")) ||
                    !pin.spkiSha256.matches(Regex("[0-9a-f]{64}")) ||
                    pin.firstRevision <= 0 || pin.lastRevision < pin.firstRevision
            }) return null
            // The pinned SPKI is the authority. Never retain the caller's key object
            // (its getters or underlying provider could otherwise disagree with it).
            val pinnedKeys = try {
                snapshot.associate { pin ->
                    if (pin.publicKey.format != "X.509") return null
                    val encoded = pin.publicKey.encoded ?: return null
                    if (encoded.size !in 1..1024) return null
                    val der = encoded.copyOf()
                    if (atlasImportDigest(der) != pin.spkiSha256) return null
                    val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der)) as? RSAPublicKey
                        ?: return null
                    if (key.modulus.bitLength() !in 2048..4096 || !key.encoded.contentEquals(der)) return null
                    pin.keyId to key
                }
            } catch (_: GeneralSecurityException) { return null }
              catch (_: IllegalArgumentException) { return null }
              catch (_: SecurityException) { return null }
              catch (_: ProviderException) { return null }
            val ranges = snapshot.associate { it.keyId to it.firstRevision..it.lastRevision }
            val policyBytes = java.io.ByteArrayOutputStream().let { buffer ->
                java.io.DataOutputStream(buffer).use { out ->
                    out.writeLong(policyVersion)
                    out.writeInt(snapshot.size)
                    snapshot.sortedBy { it.keyId }.forEach { pin ->
                        out.writeUTF(pin.keyId); out.writeUTF(pin.spkiSha256)
                        out.writeLong(pin.firstRevision); out.writeLong(pin.lastRevision)
                    }
                    // Changing taxonomy revision or membership requires a new policyVersion.
                    out.writeUTF(registry.sha256)
                    // Validation semantics are part of the authority, not merely pins.
                    // Existing installations must receive a strictly newer policyVersion.
                    out.writeUTF("atlas-editorial-validation-k37-v1")
                }
                buffer.toByteArray()
            }
            return AtlasEvidenceImportVerifier(pinnedKeys, ids,
                registrySha256 = registry.sha256, policyVersion = policyVersion, policyDigest = atlasImportDigest(policyBytes),
                allowedRevision = { keyId, revision -> ranges[keyId]?.contains(revision) == true },
                immutablePolicy = true)
        }
    }

    private val keys = trustedKeys.toMap()
    private val genreIds = canonicalGenreIds.toSet()
    // Generic verifiers remain useful for isolated validation, but cannot
    // establish or advance the durable release floor or expose an importer.
    val isPersistentPolicy: Boolean = immutablePolicy && policyVersion > 0 &&
        policyDigest.matches(Regex("[0-9a-f]{64}")) && policyDigest.any { it != '0' }
    val isConfigured: Boolean = registrySha256.matches(Regex("[0-9a-f]{64}")) &&
        registrySha256.any { it != '0' } && genreIds.isNotEmpty() && keys.any { (id, key) ->
        id.matches(Regex("[A-Za-z0-9._:-]{1,96}")) && key is RSAPublicKey &&
            key.modulus.bitLength() in 2048..4096
    }

    fun verify(bytes: ByteArray): AtlasVerifiedImport? {
        if (bytes.size !in 64..ATLAS_IMPORT_MAX_BYTES || !isConfigured) return null
        val stable = bytes.copyOf()
        return try {
            DataInputStream(ByteArrayInputStream(stable)).use { input ->
                require(input.readInt() == ATLAS_IMPORT_MAGIC && input.readInt() == 2)
                val keyId = input.readCanonicalSignerId()
                val key = keys[keyId] as? RSAPublicKey ?: return null
                require(key.modulus.bitLength() in 2048..4096)
                val base = ByteArray(32).also { input.readFully(it) }
                val registry = ByteArray(32).also { input.readFully(it) }.atlasImportHex()
                val dossier = ByteArray(32).also { input.readFully(it) }.atlasImportHex()
                require(registry == registrySha256 && dossier.any { it != '0' })
                val payloadLength = input.readInt()
                require(payloadLength in 52..(ATLAS_EVIDENCE_MAX_BYTES - 76))
                require(payloadLength <= input.available() - 4)
                val payload = ByteArray(payloadLength).also { input.readFully(it) }
                val signedLength = stable.size - input.available()
                val signatureLength = input.readInt()
                require(signatureLength == (key.modulus.bitLength() + 7) / 8 && signatureLength == input.available())
                val signature = ByteArray(signatureLength).also { input.readFully(it) }
                val verifier = Signature.getInstance("SHA256withRSA")
                verifier.initVerify(key)
                verifier.update(stable, 0, signedLength)
                if (!verifier.verify(signature)) return null
                val corpus = atlasDecodeEvidence(payload)
                require(corpus.revision > 0 && allowedRevision(keyId, corpus.revision))
                // No legacy encoding, unknown tail, alternate ordering or duplicate IDs.
                require(atlasEncodeEvidence(corpus).contentEquals(payload))
                require(corpus.records.all { record ->
                    record.genreId in genreIds && record.relations.all { it.toGenreId in genreIds }
                })
                AtlasVerifiedImport(keyId, base.joinToString("") { "%02x".format(it.toInt() and 255) },
                    corpus, atlasImportDigest(stable), registry, dossier)
            }
        } catch (_: IOException) { null }
          catch (_: IllegalArgumentException) { null }
          catch (_: GeneralSecurityException) { null }
          catch (_: SecurityException) { null }
          catch (_: java.security.ProviderException) { null }
    }
}

/** Structural decode for recovery/CAS ONLY; never grants display authority. */
internal fun atlasStoredCorpus(bytes: ByteArray): AtlasEvidenceCorpus =
    atlasStoredCorpusShape(bytes, legacyBase = false)

// The caller must bind bytes to the durable receipt and revision BEFORE
// using this result. This is not a signature verifier and never publishes.
internal fun atlasStoredCorpusForRecovery(bytes: ByteArray): AtlasEvidenceCorpus = try {
    atlasStoredCorpus(bytes)
} catch (_: IllegalArgumentException) {
    atlasStoredCorpusShape(bytes, legacyBase = true)
}


private fun atlasStoredCorpusShape(bytes: ByteArray, legacyBase: Boolean): AtlasEvidenceCorpus {
    require(bytes.size in 52..ATLAS_EVIDENCE_MAX_BYTES)
    DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        val magic = input.readInt()
        if (magic == 0x4D414531) {
            val schema = input.readInt()
            val corpus = if (legacyBase) atlasDecodeRecoveryBase(bytes) else atlasDecodeEvidence(bytes)
            // v2 raw recovery must bind the exact canonical predecessor bytes,
            // just like the payload of a MAIP. Preserve historical v1 decoding
            // (which predates the v2 encoder) for structural recovery only.
            if (schema == 2) {
                val canonical = if (legacyBase) atlasEncodeRecoveryBase(corpus) else atlasEncodeEvidence(corpus)
                require(canonical.contentEquals(bytes))
            }
            return corpus
        }
        require(bytes.size <= ATLAS_IMPORT_MAX_BYTES && magic == ATLAS_IMPORT_MAGIC)
        val version = input.readInt()
        require(version == 1 || version == 2)
        if (version == 2 && !legacyBase) input.readCanonicalSignerId()
        else require(input.readUTF().matches(Regex("[A-Za-z0-9._:-]{1,96}")))
        input.readFully(ByteArray(32))
        // v1 is structural recovery only. No display trust is granted here.
        if (version == 2) input.readFully(ByteArray(64))
        val length = input.readInt()
        require(length in 52..ATLAS_EVIDENCE_MAX_BYTES && length <= input.available() - 4)
        val payload = ByteArray(length).also { input.readFully(it) }
        val sigLength = input.readInt()
        require(sigLength in 256..512 && sigLength == input.available())
        val corpus = if (legacyBase) atlasDecodeRecoveryBase(payload) else atlasDecodeEvidence(payload)
        val canonical = if (legacyBase) atlasEncodeRecoveryBase(corpus) else atlasEncodeEvidence(corpus)
        require(corpus.revision > 0 && canonical.contentEquals(payload))
        return corpus
    }
}

/** Caller opens only an explicitly selected local document. Close on all exits.
 * Do not trust declared document length, MIME or filename. Cancellation is
 * cooperative; a blocking document provider read still requires host control. */
internal suspend fun atlasReadImportPackage(open: () -> InputStream): ByteArray = withContext(Dispatchers.IO) {
    coroutineContext.ensureActive()
    open().use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            coroutineContext.ensureActive()
            val count = input.read(buffer)
            // A provider can return after cancellation, including at EOF.
            // Do not copy stale bytes or materialize an obsolete package.
            coroutineContext.ensureActive()
            if (count < 0) break
            if (count == 0 || count > ATLAS_IMPORT_MAX_BYTES - out.size()) throw IOException("Invalid import size")
            out.write(buffer, 0, count)
        }
        coroutineContext.ensureActive()
        out.toByteArray()
    }
}

internal fun atlasImportReviewIsCurrent(reviewEpoch: AtlasEvidenceEpoch,
    actualEpoch: AtlasEvidenceEpoch, consent: Boolean): Boolean =
    consent && !reviewEpoch.updating && reviewEpoch == actualEpoch

internal data class AtlasEvidenceImportPreview(
    val packageDigest: String,
    val signerId: String,
    val registryDigest: String,
    val dossierDigest: String,
    val baseRevision: Long,
    val nextRevision: Long,
    val added: List<String>,
    val updated: List<String>,
    val removed: List<String>,
    val legacyBase: Boolean = false,
)

/** Captured under the store mutex after policy admission and base recovery.
 * Not a persisted token, and not an authority by itself: commit rechecks all bytes.
 */
internal data class AtlasEvidenceImportReview(
    val preview: AtlasEvidenceImportPreview,
    val epoch: AtlasEvidenceEpoch,
    val policyVersion: Long,
    val policyDigest: String,
    // In-memory issuer identity; never serialized or used as a signature.
    val issuer: Any,
)

internal fun atlasImportReviewMatches(review: AtlasEvidenceImportReview,
    currentEpoch: AtlasEvidenceEpoch, policyVersion: Long, policyDigest: String): Boolean =
    atlasImportReviewIsCurrent(review.epoch, currentEpoch, true) &&
        review.policyVersion == policyVersion && review.policyDigest == policyDigest

// Compute the predecessor hash under the current grammar, or reconstruct
// historical K35 bytes only when the caller has admitted a receipt-bound base.
internal fun atlasRecoveryBaseDigest(previous: AtlasEvidenceCorpus): String = try {
    atlasCorpusDigest(previous)
} catch (_: IllegalArgumentException) {
    atlasImportDigest(atlasEncodeRecoveryBase(previous))
}

internal fun atlasImportPreview(previous: AtlasEvidenceCorpus, verified: AtlasVerifiedImport,
    allowLegacyBase: Boolean = false): AtlasEvidenceImportPreview? {
    val strictDigest = try { atlasCorpusDigest(previous) } catch (_: IllegalArgumentException) { null }
    val baseDigest = strictDigest ?: if (allowLegacyBase)
        atlasImportDigest(atlasEncodeRecoveryBase(previous)) else return null
    if (previous.revision == Long.MAX_VALUE || verified.corpus.revision != previous.revision + 1 ||
        baseDigest != verified.baseDigest) return null
    val before = previous.records.associateBy { it.genreId }
    val after = verified.corpus.records.associateBy { it.genreId }
    return AtlasEvidenceImportPreview(verified.packageDigest, verified.keyId, verified.registryDigest, verified.dossierDigest,
        previous.revision, verified.corpus.revision,
        Collections.unmodifiableList((after.keys - before.keys).sorted()),
        Collections.unmodifiableList((after.keys intersect before.keys).filter { before[it] != after[it] }.sorted()),
        Collections.unmodifiableList((before.keys - after.keys).sorted()), legacyBase = strictDigest == null)
}

/** Internal local import service; NOT connected to UI or a distributed key.
 * Host must display the exact preview and receive explicit confirmation.
 * Reverify bytes, signer, canonical IDs and digest on commit. The store CAS
 * checks both base revision and digest inside its existing transaction mutex. */
internal class MichiAtlasEvidenceImporter(
    context: Context,
    private val verifier: AtlasEvidenceImportVerifier,
) {
    private val application = context.applicationContext

    suspend fun preview(bytes: ByteArray): AtlasEvidenceImportReview? =
        MichiAtlasEvidenceStore.previewSignedCorpus(application, verifier, bytes)

    suspend fun commit(bytes: ByteArray, confirmed: AtlasEvidenceImportReview): AtlasEvidenceChange =
        MichiAtlasEvidenceStore.replaceSignedCorpus(application, verifier, bytes, confirmed)
}
