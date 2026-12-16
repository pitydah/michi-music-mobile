package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track

class MichiAtlasEvidenceStoreTest {
    // Synthetic fixtures, not real musical history or approved release content.
    private fun record(id: String = "fixture-genre") = AtlasKnowledgeEvidence(
        id, "fixture-r1", "Synthetic test summary", AtlasSource("Fixture", "https://example.org/source"),
        listOf(AtlasMilestone("Fixture period", "Fixture title", "Fixture description",
            AtlasSource("Fixture milestone", "https://example.org/milestone"))),
        listOf(AtlasFactReview("fixture-approval-1", "fixture-license"),
            AtlasFactReview("fixture-approval-2", "fixture-license")))

    @Test fun recoveryNamespaceAcceptsOnlyExactBaseAndAtomicSidecarNames() {
        val bases = setOf("approved-v1.bin", "revision.receipt", "approved.stage", "policy.floor")
        assertTrue(atlasEvidenceNamespaceIsKnown(emptySet()))
        assertTrue(atlasEvidenceNamespaceIsKnown(bases.flatMap { listOf(it, "$it.bak", "$it.new") }.toSet()))
        for (unknown in listOf("other.bin", "approved-v1.bin.new.bak", "policy.floor.old",
            "POLICY.FLOOR", "../revision.receipt", "approved.stage ")) {
            assertFalse(atlasEvidenceNamespaceIsKnown(bases + unknown))
        }
    }

    @Test fun codecRoundTripPreservesReviewForEachFact() {
        val corpus = AtlasEvidenceCorpus(8, listOf(record()))
        assertEquals(corpus, atlasDecodeEvidence(atlasEncodeEvidence(corpus)))
    }

    @Test fun noApprovalAndSeedOverrideAreRejected() {
        assertFalse(atlasApprovedRecordIsValid(record().copy(reviews = emptyList())))
        assertFalse(atlasApprovedRecordIsValid(record("pop")))
        assertFalse(atlasApprovedRecordIsValid(record().copy(source = AtlasSource("Bad", "http://example.org"))))
    }

    @Test fun duplicateGenresAndTrailingBytesAreRejected() {
        assertTrue(runCatching { atlasEncodeEvidence(AtlasEvidenceCorpus(1, listOf(record(), record()))) }.isFailure)
        val bytes = atlasEncodeEvidence(AtlasEvidenceCorpus(1, listOf(record())))
        assertTrue(runCatching { atlasDecodeEvidence(bytes + byteArrayOf(1)) }.isFailure)
        assertTrue(runCatching { atlasDecodeEvidence(bytes.copyOf(bytes.size - 1)) }.isFailure)
    }

    @Test fun alteredPayloadIsRejected() {
        val bytes = atlasEncodeEvidence(AtlasEvidenceCorpus(1, listOf(record())))
        bytes[12] = (bytes[12].toInt() xor 1).toByte()
        assertTrue(runCatching { atlasDecodeEvidence(bytes) }.isFailure)
    }

    @Test fun providerMustReturnExactSeedOrReviewedExtension() = kotlinx.coroutines.runBlocking {
        val seed = requireNotNull(AtlasSeedKnowledgeProvider.findApprovedEvidence("pop"))
        assertTrue(atlasKnowledgeIsAuthoritative("pop", seed))
        assertFalse(atlasKnowledgeIsAuthoritative("pop", seed.copy(overview = "Altered seed")))
        assertFalse(atlasKnowledgeIsAuthoritative("fixture-genre", record().copy(reviews = emptyList())))
        assertTrue(atlasKnowledgeIsAuthoritative("fixture-genre", record()))
    }

    @Test fun displayedSourceMustStillBelongToCurrentEvidenceEpoch() {
        val evidence = record()
        val epoch = AtlasEvidenceEpoch(3)
        assertTrue(atlasKnowledgeSourceIsCurrent(evidence, evidence.source, epoch, epoch, evidence.genreId))
        assertFalse(atlasKnowledgeSourceIsCurrent(evidence, evidence.source, epoch, AtlasEvidenceEpoch(4), evidence.genreId))
        assertFalse(atlasKnowledgeSourceIsCurrent(evidence, evidence.source, epoch, epoch, "another-genre"))
        assertFalse(atlasKnowledgeSourceIsCurrent(evidence, AtlasSource("Other", "https://example.org/other"), epoch, epoch, evidence.genreId))
    }

    @Test fun watermarkRejectsDisappearanceRollbackAndSameRevisionConflict() {
        val watermark = AtlasEvidenceWatermark()
        val a = ByteArray(32) { 1 }; val b = ByteArray(32) { 2 }
        assertTrue(watermark.acceptMissing())
        assertTrue(watermark.accept(3, a))
        assertTrue(watermark.accept(3, a.copyOf()))
        assertFalse(watermark.acceptMissing())
        assertFalse(watermark.accept(2, a))
        assertFalse(watermark.accept(3, b))
        assertTrue(watermark.accept(4, b))
    }

    @Test fun approvalHandleCannotBeReusedAcrossGenres() {
        assertTrue(runCatching { atlasEncodeEvidence(AtlasEvidenceCorpus(1,
            listOf(record(), record("other-fixture")))) }.isFailure)
    }

    @Test fun emptyCorpusCanRetainRevocationRevision() {
        val empty = AtlasEvidenceCorpus(9, emptyList())
        assertEquals(empty, atlasDecodeEvidence(atlasEncodeEvidence(empty)))
    }

    @Test fun v2RoundTripRequiresReviewForSceneAndRelation() {
        val base = record()
        val scene = AtlasMusicScene("Fixture place", "Fixture period", "Fixture context", base.source)
        val edge = AtlasVerifiedRelation(base.genreId, "pop", AtlasRelationKind.ASSOCIATED_WITH,
            listOf(base.source), "Pop", "Synthetic documented association")
        val extended = base.copy(scenes = listOf(scene), relations = listOf(edge), reviews = base.reviews +
            listOf(AtlasFactReview("fixture-scene", "fixture-license"), AtlasFactReview("fixture-edge", "fixture-license")))
        val pack = AtlasEvidenceCorpus(12, listOf(extended))
        assertEquals(pack, atlasDecodeEvidence(atlasEncodeEvidence(pack)))
        assertFalse(atlasApprovedRecordIsValid(extended.copy(reviews = base.reviews)))
        assertFalse(atlasApprovedRecordIsValid(extended.copy(relations = listOf(edge.copy(fromGenreId = "other")))))
        assertFalse(atlasApprovedRecordIsValid(extended.copy(relations = listOf(edge.copy(kind = AtlasRelationKind.INFLUENCE)))))
        val page = requireNotNull(atlasEvidencePage(base.genreId, "Fixture", extended))
        assertEquals(listOf(scene), page.scenes)
        assertEquals(listOf(edge), page.relations)
        assertNull(atlasEvidencePage("other", "Other", extended))
    }

    @Test fun durableReceiptBindsExactCorpusBytesAndRevision() {
        val old = atlasEncodeEvidence(AtlasEvidenceCorpus(1, listOf(record())))
        val next = atlasEncodeEvidence(AtlasEvidenceCorpus(2, emptyList()))
        val receipt = atlasEvidenceReceipt(next, 2)
        atlasValidateEvidenceReceipt(receipt)
        assertEquals(76, receipt.size)
        assertFalse(receipt.contentEquals(atlasEvidenceReceipt(old, 1)))
        assertFalse(receipt.contentEquals(atlasEvidenceReceipt(next, 1)))
        val corrupt = receipt.copyOf(); corrupt[20] = (corrupt[20].toInt() xor 1).toByte()
        assertTrue(runCatching { atlasValidateEvidenceReceipt(corrupt) }.isFailure)
    }

    @Test fun extensionSceneSourceCannotOutliveItsEpoch() {
        val base = record()
        val sceneSource = AtlasSource("Fixture scene", "https://example.org/scene")
        val evidence = base.copy(scenes = listOf(AtlasMusicScene("Fixture", "Period", "Context", sceneSource)),
            reviews = base.reviews + AtlasFactReview("scene-review", "fixture-license"))
        val epoch = AtlasEvidenceEpoch(12)
        assertTrue(atlasKnowledgeSourceIsCurrent(evidence, sceneSource, epoch, epoch, evidence.genreId))
        assertFalse(atlasKnowledgeSourceIsCurrent(evidence, sceneSource, epoch, AtlasEvidenceEpoch(13, true), evidence.genreId))
    }

    @Test fun onlyExactEmptyReceiptAuthorizesBootstrapRecovery() {
        val receipt = atlasEmptyEvidenceReceipt()
        atlasValidateEvidenceReceipt(receipt)
        assertTrue(atlasIsEmptyEvidenceReceipt(receipt))
        assertFalse(atlasIsEmptyEvidenceReceipt(atlasEvidenceReceipt(atlasEncodeEvidence(AtlasEvidenceCorpus(1, emptyList())), 1)))
        val altered = receipt.copyOf().apply { this[12] = (this[12].toInt() xor 1).toByte() }
        assertFalse(atlasIsEmptyEvidenceReceipt(altered))
        val watermark = AtlasEvidenceWatermark()
        assertTrue(watermark.accept(0, receipt.copyOfRange(12, 44)))
        assertFalse(watermark.acceptMissing())
        assertTrue(watermark.accept(1, ByteArray(32) { 5 }))
        assertFalse(watermark.accept(0, receipt.copyOfRange(12, 44)))
    }

    @Test fun structuralMemoIsBoundedToOneExactDigest() {
        val memo = AtlasEvidenceReadMemo()
        var calls = 0
        fun read(key: String, revision: Long) = memo.structural(key) {
            calls++; AtlasEvidenceCorpus(revision, emptyList())
        }
        assertSame(read("a", 1), read("a", 1))
        assertEquals(1, calls)
        assertEquals(2L, read("b", 2).revision)
        assertEquals(1L, read("a", 1).revision)
        assertEquals(3, calls)
        memo.clear()
        assertEquals(1L, read("a", 1).revision)
        assertEquals(4, calls)
    }

    @Test fun trailUsesOneBoundedBatchAndRejectsAbsentScope() = kotlinx.coroutines.runBlocking {
        val second = record("fixture-destination").copy(reviews = listOf(
            AtlasFactReview("destination-summary", "fixture-license"),
            AtlasFactReview("destination-milestone", "fixture-license")))
        val base = record()
        val edge = AtlasVerifiedRelation(base.genreId, second.genreId, AtlasRelationKind.ASSOCIATED_WITH,
            listOf(base.source), "Fixture destination", "Synthetic association")
        val first = base.copy(relations = listOf(edge), reviews = base.reviews +
            AtlasFactReview("fixture-relation", "fixture-license"))
        val route = listOf(first.genreId, second.genreId)
        var calls = 0
        val provider = object : AtlasKnowledgeEvidenceProvider {
            override suspend fun findApprovedEvidence(canonicalGenreId: String): AtlasKnowledgeEvidence? =
                error("Batch route must not use per-ID lookup")
            override suspend fun findApprovedEvidenceBatch(ids: Set<String>): Map<String, AtlasKnowledgeEvidence> {
                calls++
                return listOf(first, second).filter { it.genreId in ids }.associateBy { it.genreId }
            }
        }
        val epoch = provider.changes.value
        assertEquals(route, atlasValidateDocumentedTrail(first.genreId, route, route.toSet(), provider, epoch))
        assertEquals(1, calls)
        assertEquals(listOf(first.genreId), atlasValidateDocumentedTrail(first.genreId, route,
            setOf(first.genreId), provider, epoch))
        assertEquals(2, calls)
        assertEquals(listOf(first.genreId), atlasValidateDocumentedTrail(first.genreId,
            listOf(first.genreId, first.genreId), route.toSet(), provider, epoch))
        assertEquals(2, calls)
    }

    @Test fun epochChangeDuringBatchRejectsEntireRoute() = kotlinx.coroutines.runBlocking {
        val first = record()
        val mutable = kotlinx.coroutines.flow.MutableStateFlow(AtlasEvidenceEpoch(5))
        val provider = object : AtlasKnowledgeEvidenceProvider {
            override val changes = mutable
            override suspend fun findApprovedEvidence(canonicalGenreId: String): AtlasKnowledgeEvidence? = null
            override suspend fun findApprovedEvidenceBatch(ids: Set<String>): Map<String, AtlasKnowledgeEvidence> {
                mutable.value = AtlasEvidenceEpoch(6)
                return mapOf(first.genreId to first)
            }
        }
        val route = listOf(first.genreId, "pop")
        assertEquals(listOf(first.genreId), atlasValidateDocumentedTrail(first.genreId, route,
            route.toSet(), provider, AtlasEvidenceEpoch(5)))
    }
    @Test fun lastSessionReleasesCorpusAndLateDecodeCannotRepopulate() {
        val memo = AtlasEvidenceReadMemo(retainWithoutSession = false)
        var decodes = 0
        val key = "fixture-digest"
        fun read() = memo.structural(key) { decodes++; AtlasEvidenceCorpus(0, emptyList()) }
        val first = memo.openSession()
        val second = memo.openSession()
        read(); read(); assertEquals(1, decodes)
        first.close(); first.close()
        read(); assertEquals(1, decodes)
        second.close()
        read(); read(); assertEquals(3, decodes)
        val third = memo.openSession()
        memo.structural(key) { decodes++; third.close(); AtlasEvidenceCorpus(0, emptyList()) }
        val fourth = memo.openSession()
        try { read(); read(); assertEquals(5, decodes) } finally { fourth.close() }
    }
    @Test fun wireTextRejectsUnpairedSurrogatesAndSourceTitleControls() {
        val base = record()
        val malformed = 0xD800.toChar().toString()
        assertFalse(atlasApprovedRecordIsValid(base.copy(overview = malformed)))
        assertFalse(atlasApprovedRecordIsValid(base.copy(source = base.source.copy(title = "a\nTitle"))))
        assertFalse(atlasApprovedRecordIsValid(base.copy(source = base.source.copy(title = malformed))))
        assertFalse(atlasApprovedRecordIsValid(base.copy(reviews = base.reviews.map { it.copy(licenseRef = malformed) })))
        assertTrue(atlasApprovedRecordIsValid(base.copy(overview = "Music 🎵")))
    }


    @Test fun missingPolicyFloorCannotBootstrapOverColdStartEvidence() {
        assertTrue(atlasMayBootstrapPolicyFloor(false, emptySet()))
        assertFalse(atlasMayBootstrapPolicyFloor(true, emptySet()))
        for (name in listOf("approved-v1.bin", "revision.receipt", "approved.stage",
            "approved-v1.bin.bak", "revision.receipt.new", "approved.stage.new", "unknown")) {
            assertFalse(name, atlasMayBootstrapPolicyFloor(false, setOf(name)))
        }
    }

    @Test fun missingPolicyFloorCannotBootstrapOverEmptyReceiptMarker() {
        // Even a revision-zero receipt means a policy was established earlier.
        assertFalse(atlasMayBootstrapPolicyFloor(false, setOf("revision.receipt")))
    }


    @Test fun receiptObservationFencesRollbackBeforeCorpusRecovery() {
        val watermark = AtlasEvidenceWatermark()
        val older = atlasEvidenceReceipt(byteArrayOf(1), 8)
        val observed = atlasEvidenceReceipt(byteArrayOf(2), 9)
        val conflict = atlasEvidenceReceipt(byteArrayOf(3), 9)
        assertTrue(watermark.observeReceipt(observed))
        assertFalse(watermark.acceptMissing())
        assertFalse(watermark.observeReceipt(older))
        assertFalse(watermark.observeReceipt(conflict))
        assertTrue(watermark.observeReceipt(observed.copyOf()))
        assertTrue(watermark.observeReceipt(atlasEvidenceReceipt(byteArrayOf(4), 10)))
    }

    @Test fun checksumValidButImpossibleBootstrapCannotAdvanceStructuralFloor() {
        val watermark = AtlasEvidenceWatermark()
        val wrong = atlasEvidenceReceipt(byteArrayOf(1), 0)
        assertTrue(runCatching { watermark.observeReceipt(wrong) }.isFailure)
        assertTrue(watermark.acceptMissing())
        assertTrue(watermark.observeReceipt(atlasEmptyEvidenceReceipt()))
        assertFalse(watermark.acceptMissing())
        assertTrue(watermark.observeReceipt(atlasEvidenceReceipt(byteArrayOf(2), 1)))
    }

    @Test fun invalidReceiptCannotAdvanceStructuralFloor() {
        val watermark = AtlasEvidenceWatermark()
        val bad = atlasEvidenceReceipt(byteArrayOf(1), 10).apply {
            this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte()
        }
        assertTrue(runCatching { watermark.observeReceipt(bad) }.isFailure)
        assertTrue(watermark.acceptMissing())
        assertTrue(watermark.observeReceipt(atlasEvidenceReceipt(byteArrayOf(1), 1)))
    }

    @Test fun unclassifiedIdentityNeverBecomesCurrentEvidence() {
        val id = groupLibraryGenres(listOf(Track(id = "x", title = "X", genre = ""))).single().id
        assertTrue(genreIsUnclassified(id))
        val candidate = record(id)
        assertFalse(atlasKnowledgeIsAdmissible(id, candidate))
        assertFalse(atlasKnowledgeIsAuthoritative(id, candidate))
        assertFalse(atlasApprovedRecordIsValid(candidate))
        assertTrue(runCatching { atlasEncodeEvidence(AtlasEvidenceCorpus(1, listOf(candidate))) }.isFailure)
        assertNull(atlasEvidencePage(id, "Unclassified", candidate))
    }

    @Test fun admittedEvidenceIsDetachedAndCannotBeMutatedThroughJvmViews() {
        val original = record()
        val milestones = original.milestones.toMutableList()
        val reviews = original.reviews.toMutableList()
        val sources = mutableListOf(AtlasSource("Relation", "https://example.org/relation"))
        val relation = AtlasVerifiedRelation(original.genreId, "fixture-target", AtlasRelationKind.ASSOCIATED_WITH,
            sources, "Target", "Synthetic relation")
        reviews.add(AtlasFactReview("fixture-approval-3", "fixture-license"))
        val candidate = original.copy(milestones = milestones, reviews = reviews, relations = listOf(relation))
        val admitted = requireNotNull(atlasKnowledgeSnapshot(original.genreId, candidate))
        milestones.clear(); reviews.clear(); sources.clear()
        assertEquals(1, admitted.milestones.size)
        assertEquals(3, admitted.reviews.size)
        assertEquals(1, admitted.relations.single().sources.size)
        assertTrue(atlasKnowledgeIsAuthoritative(original.genreId, admitted))
        assertTrue(runCatching { (admitted.milestones as MutableList<*>).clear() }.isFailure)
        assertTrue(runCatching { (admitted.reviews as MutableList<*>).clear() }.isFailure)
        assertTrue(runCatching { (admitted.relations as MutableList<*>).clear() }.isFailure)
        assertTrue(runCatching { (admitted.relations.single().sources as MutableList<*>).clear() }.isFailure)
    }

    @Test fun providerSnapshotRejectsOversizedCollectionsBeforeCopy() {
        val original = record()
        val excessive = object : AbstractList<AtlasMilestone>() {
            override val size = 7
            override fun get(index: Int): AtlasMilestone = error("Oversized list must not be traversed")
        }
        assertNull(atlasKnowledgeSnapshot(original.genreId, original.copy(milestones = excessive)))
        assertFalse(atlasKnowledgeIsAdmissible(original.genreId, original.copy(milestones = excessive)))
        assertNull(atlasKnowledgeSnapshot("different", original))
    }

    @Test fun routeResolutionRejectsEpochChangedDuringEvidenceCopy() = kotlinx.coroutines.runBlocking {
        val original = record()
        val flow = kotlinx.coroutines.flow.MutableStateFlow(AtlasEvidenceEpoch(5))
        val changing = object : AbstractList<AtlasMilestone>() {
            override val size = original.milestones.size
            override fun get(index: Int): AtlasMilestone {
                flow.value = AtlasEvidenceEpoch(6)
                return original.milestones[index]
            }
        }
        val provider = object : AtlasKnowledgeEvidenceProvider {
            override val changes = flow
            override suspend fun findApprovedEvidence(canonicalGenreId: String) = original.copy(milestones = changing)
        }
        assertNull(atlasResolveRoutePage(original.genreId, setOf(original.genreId), provider, AtlasEvidenceEpoch(5)))
        assertEquals(AtlasEvidenceEpoch(6), flow.value)
    }

    @Test fun defaultBatchDoesNotQueryInvalidCanonicalIdentities() = kotlinx.coroutines.runBlocking {
        val original = record()
        val calls = mutableListOf<String>()
        val provider = AtlasKnowledgeEvidenceProvider { id -> calls.add(id); original }
        val sentinel = groupLibraryGenres(listOf(Track(id = "x", title = "X", genre = ""))).single().id
        val found = provider.findApprovedEvidenceBatch(setOf(" padded", sentinel, "x\uD800", original.genreId))
        assertEquals(listOf(original.genreId), calls)
        assertEquals(setOf(original.genreId), found.keys)
    }
}
