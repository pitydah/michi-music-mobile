package org.michimusic.mobile.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** K02: offline historical assertions must be source-bound and exact-key only. */
class MichiAtlasEditorialCatalogTest {
    @Test fun nineteenEditorialPagesHaveExactRegistryKeys() {
        val keys = setOf("pop", "new wave", "synth-pop", "krautrock", "trip-hop",
            "ndw", "darkwave", "art rock", "son cubano", "punk", "hip-hop",
            "techno", "salsa", "progressive rock", "tango", "reggae", "cumbia",
            "bossa nova", "afrobeat")
        assertEquals(keys, MichiAtlasEditorialCatalog.curatedKeys())
        keys.forEach { key ->
            val page = requireNotNull(MichiAtlasEditorialCatalog.find(key))
            assertEquals(key, page.genreId)
            assertTrue(atlasPageIsValid(page))
            assertTrue(page.displayName.isNotBlank())
            assertTrue(atlasPageSources(page).isNotEmpty())
        }
        assertEquals("synth-pop", genreGroupingKey("Synth Pop"))
        assertEquals("trip-hop", genreGroupingKey("Trip Hop"))
        assertEquals("new wave", genreGroupingKey("New-Wave"))
        assertEquals("ndw", genreGroupingKey("Neue Deutsche Welle"))
        assertEquals("art rock", genreGroupingKey("Art-Rock"))
        assertEquals("son cubano", genreGroupingKey("Son Cubano"))
        assertEquals("darkwave", genreGroupingKey("Dark Wave"))
    }

    @Test fun comparisonRetainsAdmittedRelationInsteadOfCallerOwnedSources() {
        val origin = requireNotNull(MichiAtlasEditorialCatalog.find("new wave"))
        val edge = origin.relations.first { it.toGenreId == "synth-pop" }
        val sources = edge.sources.toMutableList()
        val supplied = edge.copy(sources = sources)
        val compared = requireNotNull(atlasDocumentedComparison("new wave", supplied, emptyList()))
        assertTrue(compared.relation === edge)
        sources.clear()
        assertEquals(edge.sources, compared.relation.sources)
        assertNull(atlasDocumentedComparison("new wave", supplied, emptyList()))
    }

    @Test fun strictIdentityNeverBorrowsNearbyButDifferentHistory() {
        assertNull(MichiAtlasEditorialCatalog.find("pop rock"))
        assertNull(MichiAtlasEditorialCatalog.find("k-pop"))
        assertNull(MichiAtlasEditorialCatalog.find("synth pop"))
        assertNull(MichiAtlasEditorialCatalog.find("Trip Hop"))
        assertNull(MichiAtlasEditorialCatalog.find("salsa romántica"))
        assertNull(MichiAtlasEditorialCatalog.find("dark wave"))
        assertNull(MichiAtlasEditorialCatalog.find(""))
    }

    @Test fun everyClaimAndRelationHasAnHttpsSourceAndNoSelfEdges() {
        MichiAtlasEditorialCatalog.curatedKeys().forEach { id ->
            val page = requireNotNull(MichiAtlasEditorialCatalog.find(id))
            assertTrue(atlasPageSources(page).all(::atlasSourceIsSafe))
            assertEquals(page.relations, atlasAcceptedRelations(id, page.relations))
            assertTrue(page.relations.none { it.fromGenreId == it.toGenreId })
            assertTrue(page.relations.all { it.explanation.isNotBlank() && it.targetDisplayName.isNotBlank() })
        }
        assertTrue(requireNotNull(MichiAtlasEditorialCatalog.find("pop")).relations.isEmpty())
    }

    @Test fun sourceValidatorRejectsFakeLinksAndMalformedOrigins() {
        assertFalse(atlasSourceIsSafe(AtlasSource("Fuente", "http://example.org")))
        assertFalse(atlasSourceIsSafe(AtlasSource("Fuente", "https://")))
        assertFalse(atlasSourceIsSafe(AtlasSource("Fuente", "https://bad host.example")))
        assertFalse(atlasSourceIsSafe(AtlasSource("Fuente", "https://user:pass@example.org/")))
        assertFalse(atlasSourceIsSafe(AtlasSource("Fuente", "https://example.org/#fragment")))
        assertFalse(atlasSourceIsSafe(AtlasSource("", "https://example.org")))
        assertTrue(atlasSourceIsSafe(AtlasSource("Fuente", "https://example.org/research")))
    }

    @Test fun rejectedUnsourcedClaimInvalidatesThePageAtomically() {
        val original = requireNotNull(MichiAtlasEditorialCatalog.find("trip-hop"))
        val invalid = original.copy(
            milestones = original.milestones + AtlasMilestone(
                "1996", "Afirmación sin evidencia", "No se publica",
                AtlasSource("", "javascript:alert(1)"),
            ),
        )
        assertFalse(atlasPageIsValid(invalid))
        assertTrue(atlasPageIsValid(original))
    }

    @Test fun documentedDestinationsNowHavePublishedSourceBackedPages() {
        val ndw = requireNotNull(MichiAtlasEditorialCatalog.find("ndw"))
        assertEquals(2, ndw.milestones.size)
        assertTrue(ndw.scenes.single().place.contains("Düsseldorf"))
        assertTrue(ndw.relations.any { it.toGenreId == "punk" })
        assertEquals("Punk", requireNotNull(MichiAtlasEditorialCatalog.find("punk")).displayName)

        val dark = requireNotNull(MichiAtlasEditorialCatalog.find("darkwave"))
        assertEquals("new wave", dark.relations.single().toGenreId)
        val newWave = requireNotNull(MichiAtlasEditorialCatalog.find("new wave"))
        assertTrue(newWave.relations.any { it.toGenreId == "darkwave" })
        assertEquals("Son Cubano", requireNotNull(MichiAtlasEditorialCatalog.find("son cubano")).displayName)
        assertEquals("Art Rock", requireNotNull(MichiAtlasEditorialCatalog.find("art rock")).displayName)
    }

    @Test fun fivePreviousUnpublishedTargetsNowHaveTypedAndSourcedReturnEdges() {
        val expectations = mapOf(
            "punk" to ("ndw" to AtlasRelationKind.INFLUENCES),
            "hip-hop" to ("trip-hop" to AtlasRelationKind.INFLUENCES),
            "techno" to ("krautrock" to AtlasRelationKind.INFLUENCED_BY),
            "salsa" to ("son cubano" to AtlasRelationKind.INFLUENCED_BY),
            "progressive rock" to ("art rock" to AtlasRelationKind.ASSOCIATED_WITH),
        )
        expectations.forEach { (key, targetAndKind) ->
            val page = requireNotNull(MichiAtlasEditorialCatalog.find(key))
            assertTrue(atlasPageIsValid(page))
            assertTrue(page.relations.any { relation ->
                relation.fromGenreId == key && relation.toGenreId == targetAndKind.first &&
                    relation.kind == targetAndKind.second &&
                    relation.sources.all(::atlasSourceIsSafe)
            })
            assertTrue(page.milestones.all { it.period.isNotBlank() })
            assertTrue(atlasPageSources(page).all(::atlasSourceIsSafe))
        }
    }

    @Test fun newCuratedGenresNeverBorrowNonCanonicalAliasHistories() {
        assertNull(MichiAtlasEditorialCatalog.find("hip hop"))
        assertNull(MichiAtlasEditorialCatalog.find("Hip-Hop"))
        assertNull(MichiAtlasEditorialCatalog.find("Rock Progresivo"))
        assertNull(MichiAtlasEditorialCatalog.find("progressive-rock"))
        assertNull(MichiAtlasEditorialCatalog.find("techno detroit"))
        assertNull(MichiAtlasEditorialCatalog.find("punk rock"))
    }

    @Test fun fiveMoreRegionalPagesRequireExactKeysAndConservativeAttribution() {
        val keys = setOf("tango", "reggae", "cumbia", "bossa nova", "afrobeat")
        keys.forEach { key ->
            val article = requireNotNull(MichiAtlasEditorialCatalog.find(key))
            assertEquals(key, article.genreId)
            assertTrue(article.milestones.isNotEmpty())
            assertTrue(article.scenes.isNotEmpty())
            assertTrue(atlasPageIsValid(article))
            assertTrue(atlasPageSources(article).all(::atlasSourceIsSafe))
        }
        // Alias or nearby musical styles must NOT borrow an unrelated history.
        listOf("afrobeats", "Afrobeat", "bossa-nova", "reggaeton", "tango argentino",
            "cumbia villera", "samba").forEach { alias ->
            assertNull(MichiAtlasEditorialCatalog.find(alias))
        }
    }

    @Test fun regionalRelationsAreEvidenceBoundAndDoNotCreateTargetPages() {
        val knownEdges = mapOf(
            "reggae" to ("ska" to AtlasRelationKind.INFLUENCED_BY),
            "cumbia" to ("chicha" to AtlasRelationKind.INFLUENCES),
            "bossa nova" to ("samba" to AtlasRelationKind.INFLUENCED_BY),
            "afrobeat" to ("highlife" to AtlasRelationKind.INFLUENCED_BY),
        )
        knownEdges.forEach { (id, keyAndKind) ->
            val article = requireNotNull(MichiAtlasEditorialCatalog.find(id))
            val relation = article.relations.single()
            assertEquals(id, relation.fromGenreId)
            assertEquals(keyAndKind.first, relation.toGenreId)
            assertEquals(keyAndKind.second, relation.kind)
            assertTrue(relation.sources.all(::atlasSourceIsSafe))
            // The relation can be explained without falsely claiming its own Atlas page.
            assertNull(MichiAtlasEditorialCatalog.find(relation.toGenreId))
        }
        // UNESCO's account covers two countries; do not manufacture a Tango ancestry.
        val tango = requireNotNull(MichiAtlasEditorialCatalog.find("tango"))
        assertEquals(2, tango.scenes.size)
        assertTrue(tango.relations.isEmpty())
    }

    @Test fun timelineAndGeographyAreExplicitNotDerivedFromLocalFiles() {
        val trip = requireNotNull(MichiAtlasEditorialCatalog.find("trip-hop"))
        assertTrue(trip.milestones.any { it.period == "1991" })
        assertTrue(trip.scenes.any { it.place.startsWith("Bristol") })
        val kraft = requireNotNull(MichiAtlasEditorialCatalog.find("krautrock"))
        assertTrue(kraft.scenes.any { it.place == "Alemania Occidental" })
        assertEquals(1, kraft.relations.count { it.kind == AtlasRelationKind.INFLUENCES })
    }
    @Test fun portableSourceGrammarRejectsAmbiguousAuthorityAndMalformedEscapes() {
        val accepted = listOf("https://Example.org/a%20b?x=1&y=2", "https://example.org", "https://example.org/" + "a".repeat(2028))
        val rejected = listOf("https://-bad.example/a", "https://example..org/a", "https://example.org./a",
            "https://example.org:443/a", "https://user@example.org/a", "https://127.0.0.1/a",
            "https://example.org/a%2", "https://example.org/café", "https://example.org/a#x",
            "https://example.org/a\\b", "https://example.org/a[b]", "https://example.org/" + "a".repeat(2029))
        accepted.forEach { assertTrue(it, atlasSourceIsSafe(AtlasSource("Fixture", it))) }
        rejected.forEach { assertFalse(it, atlasSourceIsSafe(AtlasSource("Fixture", it))) }
    }

    @Test fun seedAuthorityCannotBeMutatedThroughReturnedCollections() {
        val keys = MichiAtlasEditorialCatalog.curatedKeys()
        val page = requireNotNull(MichiAtlasEditorialCatalog.find("new wave"))
        val edge = page.relations.first()
        val before = keys.toSet()
        assertTrue(runCatching { (keys as MutableSet<String>).remove("new wave") }.isFailure)
        assertTrue(runCatching { (page.milestones as MutableList<AtlasMilestone>).clear() }.isFailure)
        assertTrue(runCatching { (page.scenes as MutableList<AtlasMusicScene>).clear() }.isFailure)
        assertTrue(runCatching { (page.relations as MutableList<AtlasVerifiedRelation>).clear() }.isFailure)
        assertTrue(runCatching { (edge.sources as MutableList<AtlasSource>).clear() }.isFailure)
        assertEquals(before, MichiAtlasEditorialCatalog.curatedKeys())
        assertEquals(page, MichiAtlasEditorialCatalog.find("new wave"))
        assertFalse(atlasPageIsValid(page.copy(genreId = " new wave")))
    }

    @Test fun incompleteOrOversizedRelationCannotValidateEditorialPage() {
        val page = requireNotNull(MichiAtlasEditorialCatalog.find("new wave"))
        val edge = page.relations.first()
        assertFalse(atlasPageIsValid(page.copy(relations = listOf(edge.copy(explanation = "")))))
        assertFalse(atlasPageIsValid(page.copy(relations = listOf(edge.copy(targetDisplayName = "")))))
        assertFalse(atlasPageIsValid(page.copy(relations = listOf(edge.copy(sources = List(4) { edge.sources.first() })))))
        assertTrue(atlasPageIsValid(page))
    }
}
