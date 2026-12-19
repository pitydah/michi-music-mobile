package org.michimusic.mobile.ui.screens

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Track

class MichiAtlasKittyGatewayTest {
    private val relationPin = AtlasKittyModelPin(ATLAS_KITTY_RELATION_DOMAIN, "test-v1", "a".repeat(64))
    private val evidencePin = AtlasKittyModelPin(ATLAS_KITTY_EVIDENCE_DOMAIN, "test-v1", "b".repeat(64))
    private val access = AtlasKittyAccess(1, "local-scope", "pop", AtlasEvidenceEpoch(0),
        genrePresent = true, optedIn = true, relationPin = relationPin, evidencePin = evidencePin)
    private val source = AtlasSource("Archive", "https://example.org/study")
    private val edge = AtlasVerifiedRelation("pop", "rock", AtlasRelationKind.ASSOCIATED_WITH, listOf(source))
    private val evidence = AtlasKnowledgeEvidence("fixture-genre", "r1", "Approved overview", source,
        listOf(AtlasMilestone("1980s", "Event", "Approved text", source)),
        listOf(AtlasFactReview("a1", "reviewed-license"), AtlasFactReview("a2", "reviewed-license")))

    @Test fun gateIsOffWithoutPresenceConsentExactModelAndStableEpoch() {
        assertTrue(access.permits(ATLAS_KITTY_RELATION_DOMAIN))
        assertFalse(access.copy(optedIn = false).permits(ATLAS_KITTY_RELATION_DOMAIN))
        assertFalse(access.copy(genrePresent = false).permits(ATLAS_KITTY_RELATION_DOMAIN))
        assertFalse(access.copy(relationPin = null).permits(ATLAS_KITTY_RELATION_DOMAIN))
        assertFalse(access.copy(relationPin = evidencePin).permits(ATLAS_KITTY_RELATION_DOMAIN))
        assertFalse(access.copy(evidenceEpoch = AtlasEvidenceEpoch(1, true)).permits(ATLAS_KITTY_EVIDENCE_DOMAIN))
    }

    @Test fun staleOrDisabledRequestDoesNotCallRanker() = runBlocking {
        var calls = 0
        val denied = access.copy(optedIn = false, generation = 2)
        val flow = MutableStateFlow(denied)
        val gateway = MichiAtlasKittyGateway(flow, AtlasKittyRelationRanker {
            calls++
            AtlasKittyResponse.Abstained
        })
        assertNull(gateway.rankRelationsOnUserAction(denied, listOf(edge)))
        assertNull(gateway.rankRelationsOnUserAction(access, listOf(edge)))
        assertEquals(0, calls)
    }

    @Test fun evidenceIsSelectedOnlyFromUniqueApprovedHandles() {
        val request = requireNotNull(atlasKittyEvidenceRequest(evidence))
        assertEquals(listOf("a1", "a2"), request.approvalIds)
        assertNull(atlasKittyEvidenceRequest(evidence.copy(reviews = emptyList())))
        assertNull(atlasKittyEvidenceRequest(evidence.copy(genreId = "pop")))
        assertNull(atlasKittyEvidenceRequest(evidence.copy(reviews = listOf(evidence.reviews.first(), evidence.reviews.first()))))
        assertEquals(listOf("a2", "a1"), atlasKittyEvidenceOrder(request,
            AtlasKittyEvidenceRanking(evidencePin, listOf("a2")), evidencePin))
        assertNull(atlasKittyEvidenceOrder(request, AtlasKittyEvidenceRanking(evidencePin, listOf("invented")), evidencePin))
        assertNull(atlasKittyEvidenceOrder(request, AtlasKittyEvidenceRanking(evidencePin, listOf("a2", "a2")), evidencePin))
        assertNull(atlasKittyEvidenceOrder(request, AtlasKittyEvidenceRanking(evidencePin.copy(version = "wrong"), listOf("a2")), evidencePin))
    }

    @Test fun equalEpochFromAnotherProviderIsNotTheSameAuthority() {
        val first = AtlasKnowledgeEvidenceProvider { evidence }
        val second = AtlasKnowledgeEvidenceProvider { evidence }
        val gateway = MichiAtlasKittyGateway(MutableStateFlow(access))
        val suggestion = AtlasKittySuggestion(access, listOf("a1"), first)
        assertTrue(gateway.isCurrentEvidence(suggestion, first))
        assertFalse(gateway.isCurrentEvidence(suggestion, second))
    }

    @Test fun previousSuggestionCannotSurviveRevocationAndRegrant() {
        val flow = MutableStateFlow(access)
        val gateway = MichiAtlasKittyGateway(flow)
        val suggestion = AtlasKittySuggestion(access, listOf(edge))
        assertTrue(gateway.isCurrent(suggestion))
        flow.value = access.copy(generation = 2, optedIn = false)
        assertFalse(gateway.isCurrent(suggestion))
        flow.value = access.copy(generation = 3)
        assertFalse(gateway.isCurrent(suggestion))
    }

    @Test fun invalidRankIsAbstentionNotAnAcceptedEditorialFallback() {
        val request = requireNotNull(atlasKittyRequestForDocumentedRelations("pop", listOf(edge)))
        val key = request.candidates.single()
        fun ranked(ranks: List<AtlasKittyRank>) = AtlasKittyResponse.Ranked(
            relationPin.domain, relationPin.version, relationPin.sha256, ranks)
        val invalid = listOf(
            ranked(emptyList()),
            ranked(listOf(AtlasKittyRank(key, Double.NaN))),
            ranked(listOf(AtlasKittyRank(key, 1.01))),
            ranked(listOf(AtlasKittyRank(key.copy(toGenreId = "unknown"), 0.9))),
            ranked(listOf(AtlasKittyRank(key, 0.8), AtlasKittyRank(key, 0.7))),
        )
        for (response in invalid) {
            assertNull(atlasKittyAcceptedOrder(request, response, listOf(edge)))
            assertEquals(listOf(edge), atlasKittyCuratedOrder(request, response, listOf(edge)))
        }
        assertEquals(listOf(edge), atlasKittyAcceptedOrder(request,
            ranked(listOf(AtlasKittyRank(key, 0.8))), listOf(edge)))
        assertNull(atlasKittyAcceptedOrder(request, AtlasKittyResponse.Abstained, listOf(edge)))
    }

    @Test fun requestIdentityAndModelVersionControlsAreRejected() {
        val request = requireNotNull(atlasKittyRequestForDocumentedRelations("pop", listOf(edge)))
        val valid = AtlasKittyResponse.Ranked(relationPin.domain, relationPin.version,
            relationPin.sha256, listOf(AtlasKittyRank(request.candidates.single(), 0.5)))
        assertNull(atlasKittyAcceptedOrder(request.copy(candidates = emptyList()), valid, listOf(edge)))
        assertNull(atlasKittyAcceptedOrder(request, valid.copy(modelVersion = "bad\nversion"), listOf(edge)))
        assertNull(atlasKittyAcceptedOrder(request, valid.copy(domain = "wrong"), listOf(edge)))
    }


    @Test fun malformedIdentityAndEmptyModelDigestNeverAuthorizeInference() {
        val id = groupLibraryGenres(listOf(Track(id = "x", title = "X", genre = ""))).single().id
        assertTrue(genreIsUnclassified(id))
        for (invalid in listOf(id, " pop", "pop ", "x\uD800")) {
            assertFalse(access.copy(genreId = invalid).permits(ATLAS_KITTY_RELATION_DOMAIN))
            assertFalse(access.copy(genreId = invalid).permits(ATLAS_KITTY_EVIDENCE_DOMAIN))
        }
        assertFalse(access.copy(relationPin = relationPin.copy(sha256 = "0".repeat(64)))
            .permits(ATLAS_KITTY_RELATION_DOMAIN))
    }

    @Test fun modelCannotMutateRequestCandidatesOrInsertUnapprovedHandles() {
        val request = requireNotNull(atlasKittyEvidenceRequest(evidence))
        assertTrue(runCatching { (request.approvalIds as MutableList<String>).add("invented") }.isFailure)
        val ranking = AtlasKittyEvidenceRanking(evidencePin, listOf("a2"))
        assertEquals(listOf("a2", "a1"), atlasKittyEvidenceOrder(request, ranking, evidencePin))
        assertNull(atlasKittyEvidenceOrder(request.copy(approvalIds = listOf("a1", "a1")), ranking, evidencePin))
        assertNull(atlasKittyEvidenceOrder(request.copy(approvalIds = listOf("a2", "bad handle")), ranking, evidencePin))
        assertNull(atlasKittyEvidenceOrder(request.copy(genreId = " fixture-genre"), ranking, evidencePin))
        val relation = requireNotNull(atlasKittyRequestForDocumentedRelations("pop", listOf(edge)))
        assertTrue(runCatching { (relation.candidates as MutableList<AtlasKittyRelationKey>).clear() }.isFailure)
        assertEquals(listOf(AtlasKittyRelationKey(edge.toGenreId, edge.kind)), relation.candidates)
    }

    @Test fun futureRankerUsesOriginalSeedEdgeInsteadOfMutableCallerCopy() {
        val seed = requireNotNull(MichiAtlasEditorialCatalog.find("new wave"))
        val edge = seed.relations.first()
        val sources = edge.sources.toMutableList()
        val supplied = edge.copy(sources = sources)
        val candidates = requireNotNull(atlasKittyAdmittedSeedRelations(seed.genreId, listOf(supplied)))
        val request = requireNotNull(atlasKittyRequestForDocumentedRelations(seed.genreId, candidates))
        sources.clear()
        val response = AtlasKittyResponse.Ranked(relationPin.domain, relationPin.version, relationPin.sha256,
            listOf(AtlasKittyRank(request.candidates.single(), 0.9)))
        val result = requireNotNull(atlasKittyAcceptedOrder(request, response, candidates))
        assertTrue(result.single() === edge)
        assertTrue(result.single().sources.isNotEmpty())
        assertNull(atlasKittyAdmittedSeedRelations(seed.genreId, listOf(supplied)))
        assertFalse(access.copy(relationPin = relationPin.copy(version = "bad\uD800"))
            .permits(ATLAS_KITTY_RELATION_DOMAIN))
    }

    @Test fun defaultDisabledRankerRemainsInertWithoutRuntimeAndReturnsNoSuggestion() = runBlocking {
        val seed = requireNotNull(MichiAtlasEditorialCatalog.find("new wave"))
        val seedAccess = access.copy(genreId = seed.genreId)
        val gateway = MichiAtlasKittyGateway(MutableStateFlow(seedAccess))
        assertNull(gateway.rankRelationsOnUserAction(seedAccess, seed.relations))
    }

    @Test fun nonCooperativeRankerTimeoutFallsBackWithoutInvalidSuggestion() = runBlocking {
        val seed = requireNotNull(MichiAtlasEditorialCatalog.find("new wave"))
        val seedAccess = access.copy(genreId = seed.genreId)
        val never = CompletableDeferred<AtlasKittyResponse>()
        val gateway = MichiAtlasKittyGateway(MutableStateFlow(seedAccess), AtlasKittyRelationRanker {
            never.await()
        })
        val started = System.nanoTime()
        assertNull(gateway.rankRelationsOnUserAction(seedAccess, seed.relations))
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("gateway exceeded its cooperative budget: ${elapsedMs}ms", elapsedMs < 5_000)
    }
}
