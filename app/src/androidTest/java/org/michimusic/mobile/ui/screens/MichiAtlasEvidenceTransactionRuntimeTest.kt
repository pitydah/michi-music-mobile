package org.michimusic.mobile.ui.screens

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic, isolated on-device store regressions. A new engine simulates
 * loss of in-memory observations; this is NOT an OS process-death test.
 * No production key, corpus, application store or musical file is touched. */
@RunWith(AndroidJUnit4::class)
class MichiAtlasEvidenceTransactionRuntimeTest {
    private val key by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    private val registry = requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry(
        "fixture-runtime-v1", MichiAtlasEditorialCatalog.curatedKeys().sorted() + "fixture-runtime"))
    private val empty = AtlasEvidenceCorpus(0, emptyList())
    private fun corpus(revision: Long) = AtlasEvidenceCorpus(revision, listOf(AtlasKnowledgeEvidence(
        "fixture-runtime", "fixture-r$revision", "Synthetic test summary $revision",
        AtlasSource("Fixture", "https://example.org/source"),
        reviews = listOf(AtlasFactReview("fixture-approval-$revision", "fixture-license")))))

    private fun policy(version: Long, active: Boolean = true): AtlasEvidenceImportVerifier {
        val pins = if (active) listOf(AtlasEditorialPin("fixture-key", key.public as java.security.interfaces.RSAPublicKey,
            atlasImportDigest(key.public.encoded), 1, 10)) else emptyList()
        return requireNotNull(atlasEditorialVerifier(pins, registry, version))
    }

    private fun signed(base: AtlasEvidenceCorpus, next: AtlasEvidenceCorpus): ByteArray {
        val payload = atlasEncodeEvidence(next)
        val body = ByteArrayOutputStream().let { buffer ->
            DataOutputStream(buffer).use { out ->
                out.writeInt(0x4D414950); out.writeInt(2); out.writeUTF("fixture-key")
                out.write(MessageDigest.getInstance("SHA-256").digest(atlasEncodeEvidence(base)))
                out.write(registry.sha256.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
                out.write(ByteArray(32) { 7 }); out.writeInt(payload.size); out.write(payload)
            }
            buffer.toByteArray()
        }
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(key.private); update(body); sign()
        }
        return ByteArrayOutputStream().let { buffer ->
            DataOutputStream(buffer).use { it.write(body); it.writeInt(signature.size); it.write(signature) }
            buffer.toByteArray()
        }
    }

    private suspend fun isolated(block: suspend (Context, File) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File.createTempFile("atlas-evidence-fixture", ".dir", base.cacheDir).apply {
            check(delete()); check(mkdir())
        }
        try {
            val noBackup = File(root, "noBackup").apply { check(mkdir()) }
            val files = File(root, "files").apply { check(mkdir()) }
            val cache = File(root, "cache").apply { check(mkdir()) }
            val context = object : ContextWrapper(base) {
                override fun getNoBackupFilesDir(): File = noBackup
                override fun getFilesDir(): File = files
                override fun getCacheDir(): File = cache
            }
            block(context, File(noBackup, "michi-atlas-evidence"))
        } finally { root.deleteRecursively() }
    }

    private suspend fun commit(store: AtlasEvidenceStoreEngine, context: Context,
        verifier: AtlasEvidenceImportVerifier, bytes: ByteArray): AtlasEvidenceChange {
        val review = requireNotNull(store.previewSignedCorpus(context, verifier, bytes))
        return store.replaceSignedCorpus(context, verifier, bytes, review)
    }

    @Test fun committedSuccessorAndWithdrawalSurviveFreshEngine() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val store = AtlasEvidenceStoreEngine()
            val first = signed(empty, corpus(1))
            assertEquals(AtlasEvidenceChange.Committed(1, true), commit(store, context, verifier, first))
            val cold = AtlasEvidenceStoreEngine()
            assertEquals(AtlasEditorialStatus.Verified(1, 1), cold.inspect(context, verifier))
            assertEquals(corpus(1).records.single(), cold.find(context, "fixture-runtime", verifier))
            // Derived copies of the withdrawn genre, across current and legacy
            // private directories, must be purged without touching unrelated data.
            val derived = listOf(context.noBackupFilesDir, context.filesDir).flatMap { parent ->
                val knowledge = File(parent, "michi-atlas-knowledge").apply { check(mkdir()) }
                listOf("scope-a", "scope-b").map { scope ->
                    File(knowledge, atlasKnowledgeFileName(scope, "fixture-runtime")).apply { writeBytes(byteArrayOf(1)) }
                }
            }
            val unrelated = File(derived.first().parentFile, atlasKnowledgeFileName("scope-a", "pop"))
                .apply { writeBytes(byteArrayOf(9)) }
            val second = signed(corpus(1), AtlasEvidenceCorpus(2, emptyList()))
            assertEquals(AtlasEvidenceChange.Committed(2, true), commit(cold, context, verifier, second))
            assertTrue(derived.none { it.exists() })
            assertArrayEquals(byteArrayOf(9), unrelated.readBytes())
            val restarted = AtlasEvidenceStoreEngine()
            assertEquals(AtlasEditorialStatus.Verified(2, 0), restarted.inspect(context, verifier))
            assertNull(restarted.find(context, "fixture-runtime", verifier))
            assertArrayEquals(second, File(dir, "approved-v1.bin").readBytes())
            assertFalse(File(dir, "approved.stage").exists())
        }
    }

    @Test fun interruptionBeforeReceiptKeepsOldCorpusAndDiscardsStage() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val first = signed(empty, corpus(1))
            assertTrue(commit(AtlasEvidenceStoreEngine(), context, verifier, first) is AtlasEvidenceChange.Committed)
            val interrupted = AtlasEvidenceStoreEngine { boundary ->
                if (boundary == AtlasEvidenceCommitBoundary.STAGE_CONFIRMED) throw IOException("fixture interruption")
            }
            assertEquals(AtlasEvidenceChange.Unavailable,
                commit(interrupted, context, verifier, signed(corpus(1), corpus(2))))
            assertTrue(File(dir, "approved.stage").isFile)
            val restarted = AtlasEvidenceStoreEngine()
            assertEquals(AtlasEditorialStatus.Verified(1, 1), restarted.inspect(context, verifier))
            assertArrayEquals(first, File(dir, "approved-v1.bin").readBytes())
            assertFalse(File(dir, "approved.stage").exists())
        }
    }

    @Test fun firstImportInterruptedBeforeReceiptRemainsEmpty() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val interrupted = AtlasEvidenceStoreEngine { boundary ->
                if (boundary == AtlasEvidenceCommitBoundary.STAGE_CONFIRMED) throw IOException("fixture interruption")
            }
            assertEquals(AtlasEvidenceChange.Unavailable, commit(interrupted, context, verifier, signed(empty, corpus(1))))
            assertArrayEquals(atlasEmptyEvidenceReceipt(), File(dir, "revision.receipt").readBytes())
            val restarted = AtlasEvidenceStoreEngine()
            assertEquals(AtlasEditorialStatus.Empty, restarted.inspect(context, verifier))
            assertFalse(File(dir, "approved.stage").exists())
            assertFalse(File(dir, "approved-v1.bin").exists())
        }
    }

    @Test fun interruptionAfterReceiptPromotesOnlyMatchingStage() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val first = signed(empty, corpus(1))
            assertTrue(commit(AtlasEvidenceStoreEngine(), context, verifier, first) is AtlasEvidenceChange.Committed)
            val second = signed(corpus(1), corpus(2))
            val interrupted = AtlasEvidenceStoreEngine { boundary ->
                if (boundary == AtlasEvidenceCommitBoundary.RECEIPT_CONFIRMED) throw IOException("fixture interruption")
            }
            assertEquals(AtlasEvidenceChange.Unavailable, commit(interrupted, context, verifier, second))
            assertArrayEquals(first, File(dir, "approved-v1.bin").readBytes())
            assertArrayEquals(second, File(dir, "approved.stage").readBytes())
            val restarted = AtlasEvidenceStoreEngine()
            assertEquals(AtlasEditorialStatus.Verified(2, 1), restarted.inspect(context, verifier))
            assertArrayEquals(second, File(dir, "approved-v1.bin").readBytes())
            assertFalse(File(dir, "approved.stage").exists())
        }
    }

    @Test fun confirmedReceiptFencesRollbackEvenBeforePromotionOrRead() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val first = signed(empty, corpus(1))
            assertTrue(commit(AtlasEvidenceStoreEngine(), context, verifier, first) is AtlasEvidenceChange.Committed)
            val receipt = File(dir, "revision.receipt")
            val oldReceipt = receipt.readBytes()
            val interrupted = AtlasEvidenceStoreEngine { boundary ->
                if (boundary == AtlasEvidenceCommitBoundary.RECEIPT_CONFIRMED) throw IOException("fixture interruption")
            }
            assertEquals(AtlasEvidenceChange.Unavailable,
                commit(interrupted, context, verifier, signed(corpus(1), corpus(2))))
            // Deliberate rollback of fixture files only, before a second read.
            assertTrue(File(dir, "approved.stage").delete())
            receipt.writeBytes(oldReceipt)
            assertEquals(AtlasEditorialStatus.Unavailable, interrupted.inspect(context, verifier))
            assertTrue(runCatching { interrupted.find(context, "fixture-runtime", verifier) }.exceptionOrNull() is IOException)
            assertArrayEquals(first, File(dir, "approved-v1.bin").readBytes())
        }
    }

    @Test fun missingOrCorruptCommittedStageNeverFallsBackToOldPack() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val first = signed(empty, corpus(1))
            assertTrue(commit(AtlasEvidenceStoreEngine(), context, verifier, first) is AtlasEvidenceChange.Committed)
            val interrupted = AtlasEvidenceStoreEngine { boundary ->
                if (boundary == AtlasEvidenceCommitBoundary.RECEIPT_CONFIRMED) throw IOException("fixture interruption")
            }
            assertEquals(AtlasEvidenceChange.Unavailable,
                commit(interrupted, context, verifier, signed(corpus(1), corpus(2))))
            File(dir, "approved.stage").writeBytes(byteArrayOf(1, 2, 3))
            val restarted = AtlasEvidenceStoreEngine()
            assertEquals(AtlasEditorialStatus.Unavailable, restarted.inspect(context, verifier))
            assertTrue(runCatching { restarted.find(context, "fixture-runtime", verifier) }.exceptionOrNull() is IOException)
            assertArrayEquals(first, File(dir, "approved-v1.bin").readBytes())
            assertArrayEquals(byteArrayOf(1, 2, 3), File(dir, "approved.stage").readBytes())
        }
    }

    @Test fun unknownNamespaceBlocksRecoveryWithoutDeletingForeignFile() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val first = signed(empty, corpus(1))
            val store = AtlasEvidenceStoreEngine()
            assertTrue(commit(store, context, verifier, first) is AtlasEvidenceChange.Committed)
            val unknown = File(dir, "unexpected.bin").apply { writeBytes(byteArrayOf(4, 2)) }
            val before = store.changes.value
            assertEquals(AtlasEditorialStatus.Unavailable, store.inspect(context, verifier))
            val after = store.changes.value
            assertNotEquals(before, after)
            assertEquals(AtlasEditorialStatus.Unavailable, store.inspect(context, verifier))
            assertEquals(after, store.changes.value)
            assertArrayEquals(byteArrayOf(4, 2), unknown.readBytes())
            assertArrayEquals(first, File(dir, "approved-v1.bin").readBytes())
            assertTrue(unknown.delete())
            assertEquals(AtlasEditorialStatus.Verified(1, 1), store.inspect(context, verifier))
        }
    }

    @Test fun sameVersionDifferentPolicyCannotReplaceAdmittedPolicy() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val store = AtlasEvidenceStoreEngine()
            assertTrue(commit(store, context, verifier, signed(empty, corpus(1))) is AtlasEvidenceChange.Committed)
            val before = store.changes.value
            val floor = File(dir, "policy.floor").readBytes()
            assertEquals(AtlasEditorialStatus.PolicyRejected, store.inspect(context, policy(1, active = false)))
            assertEquals(before, store.changes.value)
            assertArrayEquals(floor, File(dir, "policy.floor").readBytes())
            assertEquals(AtlasEditorialStatus.Verified(1, 1), store.inspect(context, verifier))
        }
    }

    @Test fun failedNewPolicyWriteBlocksOlderAuthorityAndPermitsExactRetry() = runBlocking {
        isolated { context, dir ->
            val original = policy(1)
            val revoked = policy(2, active = false)
            var fail = false
            val store = AtlasEvidenceStoreEngine { boundary ->
                if (fail && boundary == AtlasEvidenceCommitBoundary.POLICY_WRITE) throw IOException("fixture write failure")
            }
            assertTrue(commit(store, context, original, signed(empty, corpus(1))) is AtlasEvidenceChange.Committed)
            val next = signed(corpus(1), corpus(2))
            val review = requireNotNull(store.previewSignedCorpus(context, original, next))
            val floor = File(dir, "policy.floor")
            val originalBytes = floor.readBytes()
            fail = true
            assertEquals(AtlasEditorialStatus.Unavailable, store.inspect(context, revoked))
            assertArrayEquals(originalBytes, floor.readBytes())
            assertEquals(AtlasEditorialStatus.PolicyRejected, store.inspect(context, original))
            assertNull(store.find(context, "fixture-runtime", original))
            assertEquals(AtlasEvidenceChange.Conflict, store.replaceSignedCorpus(context, original, next, review))
            fail = false
            assertTrue(store.inspect(context, revoked) is AtlasEditorialStatus.RecoveryBase)
            assertEquals("2:${revoked.policyDigest}", floor.readText())
            assertEquals(AtlasEditorialStatus.PolicyRejected, store.inspect(context, original))
            assertNull(store.find(context, "fixture-runtime", revoked))
            val restarted = AtlasEvidenceStoreEngine()
            assertEquals(AtlasEditorialStatus.PolicyRejected, restarted.inspect(context, original))
            assertTrue(restarted.inspect(context, revoked) is AtlasEditorialStatus.RecoveryBase)
        }
    }

    @Test fun consentCannotTransferToFreshEngineWithEqualEpochAndPolicy() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val bytes = signed(empty, corpus(1))
            // Bootstrap the durable floor before creating either review owner,
            // so both cold engines start from the same numeric epoch.
            assertEquals(AtlasEditorialStatus.Empty, AtlasEvidenceStoreEngine().inspect(context, verifier))
            val first = AtlasEvidenceStoreEngine()
            val old = requireNotNull(first.previewSignedCorpus(context, verifier, bytes))
            // Sequential owners: the first engine is no longer used.
            val restarted = AtlasEvidenceStoreEngine()
            val fresh = requireNotNull(restarted.previewSignedCorpus(context, verifier, bytes))
            assertEquals(old.epoch, fresh.epoch)
            assertEquals(old.preview, fresh.preview)
            assertNotSame(old.issuer, fresh.issuer)
            assertEquals(AtlasEvidenceChange.Conflict,
                restarted.replaceSignedCorpus(context, verifier, bytes, old))
            assertFalse(File(dir, "approved-v1.bin").exists())
            assertEquals(AtlasEvidenceChange.Committed(1, true),
                restarted.replaceSignedCorpus(context, verifier, bytes, fresh))
        }
    }

    @Test fun twoConcurrentConfirmedSuccessorsCanCommitOnlyOne() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val store = AtlasEvidenceStoreEngine()
            val first = signed(empty, corpus(1))
            val alternative = corpus(1).let { candidate -> candidate.copy(records = candidate.records.map {
                it.copy(overview = "Alternative synthetic summary")
            }) }
            val second = signed(empty, alternative)
            val reviewA = requireNotNull(store.previewSignedCorpus(context, verifier, first))
            val reviewB = requireNotNull(store.previewSignedCorpus(context, verifier, second))
            assertEquals(reviewA.epoch, reviewB.epoch)
            val start = CompletableDeferred<Unit>()
            val results = coroutineScope {
                val a = async { start.await(); store.replaceSignedCorpus(context, verifier, first, reviewA) }
                val b = async { start.await(); store.replaceSignedCorpus(context, verifier, second, reviewB) }
                start.complete(Unit)
                listOf(a.await(), b.await())
            }
            assertEquals(1, results.count { it is AtlasEvidenceChange.Committed })
            assertEquals(1, results.count { it == AtlasEvidenceChange.Conflict })
            val winner = if (results[0] is AtlasEvidenceChange.Committed) first else second
            assertArrayEquals(winner, File(dir, "approved-v1.bin").readBytes())
            assertEquals(AtlasEditorialStatus.Verified(1, 1), store.inspect(context, verifier))
        }
    }

    @Test fun differentSignedPackageCannotReuseConsentEvenAtSameRevision() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val store = AtlasEvidenceStoreEngine()
            val original = signed(empty, corpus(1))
            val alternate = signed(empty, AtlasEvidenceCorpus(1, emptyList()))
            val review = requireNotNull(store.previewSignedCorpus(context, verifier, original))
            assertEquals(AtlasEvidenceChange.Rejected,
                store.replaceSignedCorpus(context, verifier, alternate, review))
            assertFalse(File(dir, "approved-v1.bin").exists())
            assertEquals(AtlasEvidenceChange.Committed(1, true),
                store.replaceSignedCorpus(context, verifier, original, review))
        }
    }

    @Test fun concurrentDoubleConfirmationCannotReplayCommittedRevision() = runBlocking {
        isolated { context, dir ->
            val verifier = policy(1)
            val store = AtlasEvidenceStoreEngine()
            val bytes = signed(empty, corpus(1))
            val review = requireNotNull(store.previewSignedCorpus(context, verifier, bytes))
            val start = CompletableDeferred<Unit>()
            val results = coroutineScope {
                val a = async { start.await(); store.replaceSignedCorpus(context, verifier, bytes, review) }
                val b = async { start.await(); store.replaceSignedCorpus(context, verifier, bytes, review) }
                start.complete(Unit)
                listOf(a.await(), b.await())
            }
            assertEquals(1, results.count { it is AtlasEvidenceChange.Committed })
            assertEquals(1, results.count { it == AtlasEvidenceChange.Conflict })
            assertArrayEquals(bytes, File(dir, "approved-v1.bin").readBytes())
            assertNull(store.previewSignedCorpus(context, verifier, bytes))
        }
    }
}
