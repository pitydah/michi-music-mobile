package org.michimusic.mobile.ui.screens

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class MichiAtlasEvidenceImporterTest {
    // Generated test keys and synthetic facts are never distributed in Mobile.
    private val key by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    private val fixtureRegistry = "a".repeat(64)
    private val empty = AtlasEvidenceCorpus(0, emptyList())
    private fun record(id: String = "fixture") = AtlasKnowledgeEvidence(id, "fixture-r1", "Synthetic test summary",
        AtlasSource("Fixture", "https://example.org/source"), reviews = listOf(AtlasFactReview("approval-$id", "fixture-license")))
    private fun verifier(keys: Map<String, java.security.PublicKey> = mapOf("test-key" to key.public),
        ids: Set<String> = setOf("fixture", "other", "pop")) = AtlasEvidenceImportVerifier(keys, ids, fixtureRegistry)
    private fun signed(base: AtlasEvidenceCorpus, next: AtlasEvidenceCorpus, signer: KeyPair = key, registryDigest: String = fixtureRegistry,
        dossierDigest: String = "b".repeat(64), version: Int = 2, rawSigner: ByteArray? = null,
        legacyPayload: Boolean = false, legacyBase: Boolean = false): ByteArray {
        val payload = if (legacyPayload) atlasEncodeRecoveryBase(next) else atlasEncodeEvidence(next)
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeInt(0x4D414950); out.writeInt(version)
            if (rawSigner == null) out.writeUTF("test-key") else {
                out.writeShort(rawSigner.size); out.write(rawSigner)
            }
            out.write(MessageDigest.getInstance("SHA-256").digest(
                if (legacyBase) atlasEncodeRecoveryBase(base) else atlasEncodeEvidence(base)))
            if (version == 2) {
                out.write(registryDigest.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
                out.write(dossierDigest.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            }
            out.writeInt(payload.size); out.write(payload)
        }
        val body = buffer.toByteArray()
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(signer.private); update(body); sign()
        }
        return ByteArrayOutputStream().let { result ->
            DataOutputStream(result).use { it.write(body); it.writeInt(signature.size); it.write(signature) }
            result.toByteArray()
        }
    }

    @Test fun signedPackageRequiresPinnedKeyAndExactCanonicalIdentity() {
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())))
        assertNotNull(verifier().verify(bytes))
        assertNull(verifier(emptyMap()).verify(bytes))
        assertNull(verifier(ids = setOf("other")).verify(bytes))
        val otherKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertNull(verifier().verify(signed(empty, AtlasEvidenceCorpus(1, listOf(record())), otherKey)))
    }

    @Test fun changedSignatureOrEnvelopeAndTrailingBytesAreRejected() {
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())))
        val tampered = bytes.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertNull(verifier().verify(tampered))
        val changedBase = bytes.copyOf().apply { this[20] = (this[20].toInt() xor 1).toByte() }
        assertNull(verifier().verify(changedBase))
        assertNull(verifier().verify(bytes + byteArrayOf(0)))
        assertNull(verifier().verify(bytes.copyOf(bytes.size - 1)))
    }

    @Test fun previewReportsAddUpdateRemoveAndRejectsSameRevisionDifferentBase() {
        val before = AtlasEvidenceCorpus(2, listOf(record(), record("other")))
        val updated = record().copy(overview = "Updated synthetic summary")
        val next = AtlasEvidenceCorpus(3, listOf(updated))
        val verified = requireNotNull(verifier().verify(signed(before, next)))
        val preview = requireNotNull(atlasImportPreview(before, verified))
        assertEquals(listOf("fixture"), preview.updated)
        assertEquals(listOf("other"), preview.removed)
        assertTrue(preview.added.isEmpty())
        assertNull(atlasImportPreview(before.copy(records = listOf(record())), verified))
        assertNull(atlasImportPreview(next, verified))
        val first = requireNotNull(verifier().verify(signed(empty, AtlasEvidenceCorpus(1, listOf(record())))))
        assertEquals(listOf("fixture"), atlasImportPreview(empty, first)?.added)
    }

    @Test fun skippedRevisionAndUnknownRelationTargetAreRejected() {
        val skip = requireNotNull(verifier().verify(signed(empty, AtlasEvidenceCorpus(2, listOf(record())))))
        assertNull(atlasImportPreview(empty, skip))
        val base = record()
        val edge = AtlasVerifiedRelation(base.genreId, "not-in-registry", AtlasRelationKind.ASSOCIATED_WITH,
            listOf(base.source), "Fixture target", "Synthetic association")
        val extended = base.copy(relations = listOf(edge), reviews = base.reviews + AtlasFactReview("edge-review", "fixture-license"))
        assertNull(verifier().verify(signed(empty, AtlasEvidenceCorpus(1, listOf(extended)))))
    }

    @Test fun boundedReaderClosesInputAndRejectsOversize() = runBlocking {
        var closed = false
        val stream = object : ByteArrayInputStream(byteArrayOf(1, 2)) {
            override fun close() { closed = true; super.close() }
        }
        assertArrayEquals(byteArrayOf(1, 2), atlasReadImportPackage { stream })
        assertTrue(closed)
        assertTrue(runCatching { atlasReadImportPackage { ByteArrayInputStream(ByteArray(ATLAS_IMPORT_MAX_BYTES + 1)) } }.isFailure)
    }

    @Test fun cancelledDocumentReadClosesStreamAndPublishesNoPackage() = runBlocking {
        for (returnedCount in listOf(1, -1)) {
            val reads = java.util.concurrent.atomic.AtomicInteger()
            val closed = java.util.concurrent.atomic.AtomicBoolean()
            val published = java.util.concurrent.atomic.AtomicBoolean()
            val reader = launch(start = CoroutineStart.LAZY) {
                val owner = requireNotNull(kotlin.coroutines.coroutineContext[Job])
                atlasReadImportPackage {
                    object : java.io.InputStream() {
                        override fun read(): Int = error("Unexpected single-byte read")
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            reads.incrementAndGet()
                            owner.cancel()
                            if (returnedCount > 0) b[off] = 7
                            return returnedCount
                        }
                        override fun close() { closed.set(true) }
                    }
                }
                published.set(true)
            }
            reader.start()
            reader.join()
            assertTrue(reader.isCancelled)
            assertEquals(1, reads.get())
            assertTrue(closed.get())
            assertFalse(published.get())
        }
    }

    @Test fun explicitReviewConsentAndEpochMustBothRemainCurrent() {
        val epoch = AtlasEvidenceEpoch(7)
        assertTrue(atlasImportReviewIsCurrent(epoch, epoch, true))
        assertFalse(atlasImportReviewIsCurrent(epoch, epoch, false))
        assertFalse(atlasImportReviewIsCurrent(epoch, AtlasEvidenceEpoch(8), true))
        assertFalse(atlasImportReviewIsCurrent(epoch, epoch.copy(updating = true), true))
        val updating = epoch.copy(updating = true)
        assertFalse(atlasImportReviewIsCurrent(updating, updating, true))
    }


    @Test fun importConfigurationRequiresAtLeastOneUsablePinAndGenreRegistry() {
        assertTrue(verifier().isConfigured)
        assertFalse(verifier(emptyMap()).isConfigured)
        assertFalse(verifier(ids = emptySet()).isConfigured)
        assertFalse(verifier(mapOf("invalid key id" to key.public)).isConfigured)
    }

    private fun registry(ids: Set<String>, revision: String = "fixture-taxonomy-v1") =
        requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry(revision, ids.toList()))

    @Test fun releaseAuthorityChecksPinAndRevisionWindow() {
        val publicKey = key.public as java.security.interfaces.RSAPublicKey
        val ids = MichiAtlasEditorialCatalog.curatedKeys() + "fixture"
        val pin = AtlasEditorialPin("test-key", publicKey, atlasImportDigest(publicKey.encoded), 2, 3)
        val registry = registry(ids)
        val authority = requireNotNull(atlasEditorialVerifier(listOf(pin), registry))
        assertNull(authority.verify(signed(empty, AtlasEvidenceCorpus(1, listOf(record())), registryDigest = registry.sha256)))
        assertNotNull(authority.verify(signed(empty, AtlasEvidenceCorpus(2, listOf(record())), registryDigest = registry.sha256)))
        assertNull(authority.verify(signed(empty, AtlasEvidenceCorpus(4, listOf(record())), registryDigest = registry.sha256)))
        assertNull(atlasEditorialVerifier(listOf(pin.copy(spkiSha256 = "0".repeat(64))), registry(ids)))
        assertNull(atlasEditorialVerifier(listOf(pin, pin), registry(ids)))
        assertNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", listOf("fixture")))
        assertFalse(requireNotNull(atlasEditorialVerifier(emptyList(), registry(ids))).isConfigured)
    }

    @Test fun durablePolicyRejectsGenericVerifierButAcceptsRevocationOnlyRelease() {
        val generic = AtlasEvidenceImportVerifier(mapOf("test-key" to key.public), setOf("fixture"),
            fixtureRegistry, policyVersion = 2, policyDigest = "c".repeat(64))
        assertTrue(generic.isConfigured)
        assertFalse(generic.isPersistentPolicy)
        val retired = requireNotNull(atlasEditorialVerifier(emptyList(),
            registry(MichiAtlasEditorialCatalog.curatedKeys() + "fixture"), 2))
        assertTrue(retired.isPersistentPolicy)
        assertFalse(retired.isConfigured)
    }

    @Test fun releaseAuthorityReconstructsKeyFromPinnedDerWithoutRetainingCallerObject() {
        val original = key.public as java.security.interfaces.RSAPublicKey
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        var backing = original
        var reads = 0
        val mutable = object : java.security.interfaces.RSAPublicKey by original {
            override fun getEncoded(): ByteArray { reads++; return backing.encoded }
            override fun getModulus() = backing.modulus
            override fun getPublicExponent() = backing.publicExponent
        }
        val registry = registry(MichiAtlasEditorialCatalog.curatedKeys() + "fixture")
        val pin = AtlasEditorialPin("test-key", mutable, atlasImportDigest(original.encoded), 1, 5)
        val policy = requireNotNull(atlasEditorialVerifier(listOf(pin), registry))
        assertEquals(1, reads)
        backing = other.public as java.security.interfaces.RSAPublicKey
        assertNotNull(policy.verify(signed(empty, AtlasEvidenceCorpus(1, listOf(record())),
            registryDigest = registry.sha256)))
        assertNull(policy.verify(signed(empty, AtlasEvidenceCorpus(1, listOf(record())),
            signer = other, registryDigest = registry.sha256)))
        assertEquals(1, reads)
        assertNull(atlasEditorialVerifier(listOf(pin), registry))
    }

    @Test fun providerRuntimeFailureDuringVerificationReturnsNoAuthority() {
        val policy = AtlasEvidenceImportVerifier(mapOf("test-key" to key.public), setOf("fixture"),
            fixtureRegistry, allowedRevision = { _, _ -> throw java.security.ProviderException("fixture") })
        assertNull(policy.verify(signed(empty, AtlasEvidenceCorpus(1, listOf(record())))))
    }

    @Test fun installedEnvelopeRetainsSignatureAndCanBeQuarantined() {
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())))
        val verified = requireNotNull(verifier().verify(bytes))
        assertEquals(verified.corpus, atlasStoredCorpus(bytes))
        assertNull(verifier(emptyMap()).verify(bytes))
        val legacy = atlasEncodeEvidence(verified.corpus)
        assertEquals(verified.corpus, atlasStoredCorpus(legacy))
        assertNull(verifier().verify(legacy))
        assertFalse(atlasEvidenceReceipt(bytes, 1).contentEquals(atlasEvidenceReceipt(legacy, 1)))
    }

    @Test fun policyIdentityChangesWithPinsRegistryAndVersion() {
        val pub = key.public as java.security.interfaces.RSAPublicKey
        val ids = MichiAtlasEditorialCatalog.curatedKeys() + "fixture"
        val pin = AtlasEditorialPin("test-key", pub, atlasImportDigest(pub.encoded), 1, 5)
        val a = requireNotNull(atlasEditorialVerifier(listOf(pin), registry(ids), 1))
        val retired = requireNotNull(atlasEditorialVerifier(emptyList(), registry(ids), 2))
        assertNotEquals(a.policyDigest, retired.policyDigest)
        assertFalse(retired.isConfigured)
        assertNull(retired.verify(signed(empty, AtlasEvidenceCorpus(1, listOf(record())))))
        assertNotEquals(a.policyDigest, requireNotNull(atlasEditorialVerifier(listOf(pin), registry(ids + "other"), 1)).policyDigest)
        assertNotEquals(a.policyDigest, requireNotNull(atlasEditorialVerifier(listOf(pin.copy(lastRevision = 4)), registry(ids), 1)).policyDigest)
    }

    @Test fun policyFloorRejectsRollbackAndSameVersionConflict() {
        val a = "a".repeat(64); val b = "b".repeat(64)
        assertTrue(atlasPolicyFloorAllows(2, a, 2, a))
        assertTrue(atlasPolicyFloorAllows(2, a, 3, b))
        assertFalse(atlasPolicyFloorAllows(2, a, 1, a))
        assertFalse(atlasPolicyFloorAllows(2, a, 2, b))
        assertFalse(atlasPolicyFloorAllows(2, a, 3, "invalid"))
    }

    @Test fun changedRegistryQuarantinesRetiredIdentityAndRejectsSamePolicyVersion() {
        val pub = key.public as java.security.interfaces.RSAPublicKey
        val seeds = MichiAtlasEditorialCatalog.curatedKeys()
        val pin = AtlasEditorialPin("test-key", pub, atlasImportDigest(pub.encoded), 1, 5)
        val before = registry(seeds + "fixture")
        val after = registry(seeds, "fixture-taxonomy-v2")
        val a = requireNotNull(atlasEditorialVerifier(listOf(pin), before, 1))
        val b = requireNotNull(atlasEditorialVerifier(listOf(pin), after, 2))
        val installed = signed(empty, AtlasEvidenceCorpus(1, listOf(record())), registryDigest = before.sha256)
        assertNotNull(a.verify(installed))
        assertNull(b.verify(installed))
        assertEquals(listOf("fixture"), atlasGenreRegistryDelta(before, after).removed)
        assertFalse(atlasPolicyFloorAllows(1, a.policyDigest, 1, b.policyDigest))
        val successor = signed(atlasStoredCorpus(installed), AtlasEvidenceCorpus(2, emptyList()), registryDigest = after.sha256)
        assertNotNull(b.verify(successor))
        assertNotNull(atlasImportPreview(atlasStoredCorpus(installed), requireNotNull(b.verify(successor))))
    }
    @Test fun v2BindsTaxonomyAndDossierAndV1IsRecoveryOnly() {
        val next = AtlasEvidenceCorpus(1, listOf(record()))
        val good = signed(empty, next)
        val verified = requireNotNull(verifier().verify(good))
        assertEquals(fixtureRegistry, verified.registryDigest)
        assertEquals("b".repeat(64), verified.dossierDigest)
        assertNull(verifier().verify(signed(empty, next, registryDigest = "c".repeat(64))))
        assertNull(verifier().verify(signed(empty, next, dossierDigest = "0".repeat(64))))
        val legacy = signed(empty, next, version = 1)
        assertNull(verifier().verify(legacy))
        assertEquals(next, atlasStoredCorpus(legacy))
        assertEquals(next, atlasStoredCorpus(good))
        // Tamper with dossier hash after signing (4+4+2+8+32+32).
        val changed = good.copyOf().apply { this[82] = (this[82].toInt() xor 1).toByte() }
        assertNull(verifier().verify(changed))
    }

    @Test fun unchangedIdsWithNewTaxonomyRevisionDoNotReauthorizeOldPackage() {
        val pub = key.public as java.security.interfaces.RSAPublicKey
        val ids = MichiAtlasEditorialCatalog.curatedKeys() + "fixture"
        val pin = AtlasEditorialPin("test-key", pub, atlasImportDigest(pub.encoded), 1, 5)
        val old = registry(ids, "old")
        val current = registry(ids, "new")
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())), registryDigest = old.sha256)
        assertNotNull(requireNotNull(atlasEditorialVerifier(listOf(pin), old)).verify(bytes))
        assertNull(requireNotNull(atlasEditorialVerifier(listOf(pin), current, 2)).verify(bytes))
    }

    @Test fun readMemoReusesOnlyExactDigestAndSameImmutablePolicy() {
        val pub = key.public as java.security.interfaces.RSAPublicKey
        val registry = registry(MichiAtlasEditorialCatalog.curatedKeys() + "fixture")
        val pin = AtlasEditorialPin("test-key", pub, atlasImportDigest(pub.encoded), 1, 5)
        val policy = requireNotNull(atlasEditorialVerifier(listOf(pin), registry))
        val replacement = requireNotNull(atlasEditorialVerifier(listOf(pin), registry))
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())), registryDigest = registry.sha256)
        val digest = atlasImportDigest(bytes)
        val memo = AtlasEvidenceReadMemo()
        var decodes = 0
        var verifies = 0
        fun decode() = memo.structural(digest) { decodes++; atlasStoredCorpus(bytes) }
        fun authenticate(p: AtlasEvidenceImportVerifier) = memo.authenticate(digest, p) { verifies++; p.verify(bytes) }
        assertEquals(1L, decode().revision)
        val first = requireNotNull(authenticate(policy))
        assertSame(first, authenticate(policy))
        assertEquals(first.corpus, decode())
        assertEquals(1, decodes)
        assertEquals(1, verifies)
        assertEquals(first.corpus.records.single(), memo.record(digest, policy, first, "fixture"))
        assertNotSame(first.corpus.records.single(), memo.record(digest, policy, first, "fixture"))
        assertNotNull(authenticate(replacement))
        assertEquals(2, verifies)
        val tampered = bytes.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertNull(memo.authenticate(atlasImportDigest(tampered), replacement) { replacement.verify(tampered) })
        assertNull(memo.authenticate("0".repeat(64), replacement) { replacement.verify(bytes) })
    }

    @Test fun readMemoDoesNotCacheMutableRevisionPredicateOrNegativeResults() {
        var allowed = true
        val policy = AtlasEvidenceImportVerifier(mapOf("test-key" to key.public), setOf("fixture"),
            fixtureRegistry, allowedRevision = { _, _ -> allowed })
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())))
        val digest = atlasImportDigest(bytes)
        val memo = AtlasEvidenceReadMemo()
        var verifies = 0
        fun authenticate() = memo.authenticate(digest, policy) { verifies++; policy.verify(bytes) }
        assertNotNull(authenticate())
        allowed = false
        assertNull(authenticate())
        allowed = true
        assertNotNull(authenticate())
        assertEquals(3, verifies)
    }

    @Test fun changedEvidenceIdsExcludeUnchangedRecords() {
        val before = AtlasEvidenceCorpus(1, listOf(record(), record("other"), record("removed")))
        val after = AtlasEvidenceCorpus(2, listOf(record(), record("other").copy(overview = "Changed"), record("added")))
        val bytes = signed(before, after)
        val verified = requireNotNull(verifier(ids = setOf("fixture", "other", "added")).verify(bytes))
        val preview = requireNotNull(atlasImportPreview(before, verified))
        assertEquals(setOf("other", "removed", "added"), atlasChangedEvidenceIds(preview))
        assertFalse("fixture" in atlasChangedEvidenceIds(preview))
        assertTrue(atlasChangedEvidenceIds(preview.copy(added = emptyList(), updated = emptyList(), removed = emptyList())).isEmpty())
    }

    @Test fun finalReadLeaseDropsSignatureMemoButPreservesObservation() {
        val pub = key.public as java.security.interfaces.RSAPublicKey
        val registry = registry(MichiAtlasEditorialCatalog.curatedKeys() + "fixture")
        val pin = AtlasEditorialPin("test-key", pub, atlasImportDigest(pub.encoded), 1, 5)
        val policy = requireNotNull(atlasEditorialVerifier(listOf(pin), registry))
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())), registryDigest = registry.sha256)
        val digest = atlasImportDigest(bytes)
        val memo = AtlasEvidenceReadMemo(retainWithoutSession = false)
        var verifies = 0
        fun authenticate() = memo.authenticate(digest, policy) { verifies++; policy.verify(bytes) }
        val lease = memo.openSession()
        assertNotNull(authenticate()); assertNotNull(authenticate()); assertEquals(1, verifies)
        lease.close()
        assertEquals(digest, memo.authenticatedDigest())
        val next = memo.openSession()
        try {
            assertNotNull(authenticate()); assertNotNull(authenticate()); assertEquals(2, verifies)
        } finally { next.close() }
        val pending = memo.openSession()
        assertNotNull(memo.authenticate(digest, policy) { verifies++; pending.close(); policy.verify(bytes) })
        assertEquals(digest, memo.authenticatedDigest())
        val last = memo.openSession()
        try { assertNotNull(authenticate()); assertEquals(4, verifies) } finally { last.close() }
    }
    @Test fun reviewCannotCrossEpochOrPolicyEvenWithUnchangedBase() {
        val next = AtlasEvidenceCorpus(1, listOf(record()))
        val verified = requireNotNull(verifier().verify(signed(empty, next)))
        val preview = requireNotNull(atlasImportPreview(empty, verified))
        val epoch = AtlasEvidenceEpoch(9)
        val review = AtlasEvidenceImportReview(preview, epoch, 4L, "a".repeat(64), Any())
        assertTrue(atlasImportReviewMatches(review, epoch, 4L, "a".repeat(64)))
        assertFalse(atlasImportReviewMatches(review, epoch.copy(updating = true), 4L, "a".repeat(64)))
        assertFalse(atlasImportReviewMatches(review, AtlasEvidenceEpoch(10), 4L, "a".repeat(64)))
        assertFalse(atlasImportReviewMatches(review, epoch, 5L, "a".repeat(64)))
        assertFalse(atlasImportReviewMatches(review, epoch, 4L, "b".repeat(64)))
    }

    @Test fun policyFloorRequiresCanonicalPositiveLongAndExactDigest() {
        val hash = "a".repeat(64)
        fun read(value: String) = atlasParsePolicyFloor(value.toByteArray(Charsets.US_ASCII))
        assertEquals(1L to hash, read("1:$hash"))
        assertEquals(Long.MAX_VALUE to hash, read("${Long.MAX_VALUE}:$hash"))
        for (prefix in listOf("0", "-1", "+1", "01", " 1", "9223372036854775808"))
            assertNull(read("$prefix:$hash"))
        assertNull(read("1:${hash.uppercase()}"))
        val zero = "0".repeat(64)
        assertNull(read("1:$zero"))
        assertFalse(atlasPolicyFloorAllows(1, hash, 2, zero))
        assertFalse(atlasPolicyFloorAllows(1, zero, 2, hash))
    }

    @Test fun signedOverlongModifiedUtfSignerIsRejected() {
        // Overlong encoding of ASCII 't' followed by the remaining pinned key ID.
        val raw = byteArrayOf(0xc1.toByte(), 0xb4.toByte()) + "est-key".toByteArray(Charsets.US_ASCII)
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())), rawSigner = raw)
        assertNull(verifier().verify(bytes))
        assertTrue(runCatching { atlasStoredCorpus(bytes) }.isFailure)
        assertEquals(1L, atlasStoredCorpusForRecovery(bytes).revision)
    }

    @Test fun legacySourceCanOnlyBeUsedAsRecoveryBase() {
        val old = record().copy(source = AtlasSource("Fixture", "https://example.org/café"))
        val predecessor = AtlasEvidenceCorpus(1, listOf(old))
        val installed = signed(empty, predecessor, legacyPayload = true)
        assertNull(verifier().verify(installed))
        assertTrue(runCatching { atlasStoredCorpus(installed) }.isFailure)
        assertEquals(predecessor, atlasStoredCorpusForRecovery(installed))
        val next = AtlasEvidenceCorpus(2, listOf(record()))
        val candidate = requireNotNull(verifier().verify(signed(predecessor, next, legacyBase = true)))
        assertNull(atlasImportPreview(predecessor, candidate))
        val preview = requireNotNull(atlasImportPreview(predecessor, candidate, allowLegacyBase = true))
        assertTrue(preview.legacyBase)
        assertEquals(listOf("fixture"), preview.updated)
        assertNull(atlasImportPreview(predecessor, candidate.copy(baseDigest = "0".repeat(64)), allowLegacyBase = true))
        assertNull(atlasImportPreview(predecessor, candidate.copy(corpus = next.copy(revision = 3)), allowLegacyBase = true))
    }

    @Test fun rawV2RecoveryRejectsChecksumValidNonCanonicalRecordOrder() {
        val first = record("fixture")
        val second = record("other")
        val a = atlasEncodeEvidence(AtlasEvidenceCorpus(1, listOf(first)))
        val b = atlasEncodeEvidence(AtlasEvidenceCorpus(1, listOf(second)))
        val canonical = atlasEncodeEvidence(AtlasEvidenceCorpus(1, listOf(first, second)))
        val body = canonical.copyOfRange(0, 20) + b.copyOfRange(20, b.size - 32) +
            a.copyOfRange(20, a.size - 32)
        val reversed = body + MessageDigest.getInstance("SHA-256").digest(body)
        // Both records are well formed; the raw v2 byte order is not.
        assertEquals(2, atlasDecodeEvidence(reversed).records.size)
        assertTrue(runCatching { atlasStoredCorpus(reversed) }.isFailure)
        assertTrue(runCatching { atlasStoredCorpusForRecovery(reversed) }.isFailure)
        assertEquals(AtlasEvidenceCorpus(1, listOf(first, second)), atlasStoredCorpusForRecovery(canonical))
        val historical = first.copy(source = AtlasSource("Fixture", "https://example.org/café"))
        val legacy = AtlasEvidenceCorpus(1, listOf(historical))
        assertEquals(legacy, atlasStoredCorpusForRecovery(atlasEncodeRecoveryBase(legacy)))
    }

    @Test fun recoveryNeverPermitsLegacySuccessorOrDamagedPayload() {
        val old = AtlasEvidenceCorpus(1, listOf(record().copy(source = AtlasSource("Fixture", "https://example.org/café"))))
        val next = old.copy(revision = 2)
        assertNull(verifier().verify(signed(old, next, legacyPayload = true, legacyBase = true)))
        val raw = atlasEncodeRecoveryBase(old).copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertTrue(runCatching { atlasStoredCorpusForRecovery(raw) }.isFailure)
    }

    @Test fun genericPolicyWithMutablePredicateCannotAcquirePersistentAuthority() {
        var enabled = true
        val policy = AtlasEvidenceImportVerifier(mapOf("test-key" to key.public), setOf("fixture"),
            fixtureRegistry, policyVersion = 2, policyDigest = "c".repeat(64),
            allowedRevision = { _, _ -> enabled })
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(record())))
        assertFalse(policy.immutablePolicy)
        assertFalse(policy.isPersistentPolicy)
        assertNotNull(policy.verify(bytes))
        enabled = false
        assertNull(policy.verify(bytes))
    }

    @Test fun verifiedCorpusAndReviewListsCannotBeMutated() {
        val base = record()
        val edge = AtlasVerifiedRelation("fixture", "other", AtlasRelationKind.ASSOCIATED_WITH,
            listOf(base.source), "Other", "Synthetic association")
        val extended = base.copy(relations = listOf(edge), reviews = base.reviews +
            AtlasFactReview("fixture-edge", "fixture-license"))
        val bytes = signed(empty, AtlasEvidenceCorpus(1, listOf(extended, record("other"))))
        val verified = requireNotNull(verifier().verify(bytes))
        val admitted = verified.corpus.records.first { it.genreId == "fixture" }
        assertTrue(runCatching { (verified.corpus.records as MutableList<*>).clear() }.isFailure)
        assertTrue(runCatching { (admitted.reviews as MutableList<*>).clear() }.isFailure)
        assertTrue(runCatching { (admitted.relations.single().sources as MutableList<*>).clear() }.isFailure)
        val preview = requireNotNull(atlasImportPreview(empty, verified))
        assertTrue(runCatching { (preview.added as MutableList<*>).clear() }.isFailure)
        assertEquals(listOf("fixture", "other"), preview.added)
        assertEquals(verified.corpus, atlasStoredCorpus(bytes))
        assertEquals(atlasCorpusDigest(verified.corpus), atlasCorpusDigest(atlasStoredCorpus(bytes)))
    }
}
