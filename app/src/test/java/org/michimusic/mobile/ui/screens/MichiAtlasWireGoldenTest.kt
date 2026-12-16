package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test

/** Known-answer vector authored from the documented MAE v2 wire fields. */
class MichiAtlasWireGoldenTest {
    @Test fun emptyBaseHasExactCanonicalBytes() {
        val expected = "4d41453100000002000000000000000000000000e25b52b38fa13833991c44e007ae1f943d34ac2ad8cfa0d98a695a926a6a63ff"
        val encoded = atlasEncodeEvidence(AtlasEvidenceCorpus(0L, emptyList()))
        assertEquals(expected, encoded.joinToString("") { "%02x".format(it.toInt() and 255) })
        assertEquals(AtlasEvidenceCorpus(0L, emptyList()), atlasDecodeEvidence(encoded))
    }
    @Test fun nonemptyVectorBindsUnicodeAndEveryFactReview() {
        val source = AtlasSource("Fixture", "https://Example.org/a%20b?x=1&y=2")
        val record = AtlasKnowledgeEvidence("fixture", "r1", "Café 🎵", source,
            milestones = listOf(AtlasMilestone("P", "T", "D", source)),
            reviews = (0..3).map { AtlasFactReview("review-$it", "rights") },
            scenes = listOf(AtlasMusicScene("Place", "P", "Context", source)),
            relations = listOf(AtlasVerifiedRelation("fixture", "pop", AtlasRelationKind.ASSOCIATED_WITH,
                listOf(source), "Pop", "Context")))
        val corpus = AtlasEvidenceCorpus(1, listOf(record))
        val bytes = atlasEncodeEvidence(corpus)
        assertEquals(407, bytes.size)
        assertEquals("d3c220fc7dbcf2d9e8ccba1e63c6169d935992e0d54cf30967eebfbcb46969f9", atlasImportDigest(bytes))
        assertEquals(corpus, atlasDecodeEvidence(bytes))
    }
}
