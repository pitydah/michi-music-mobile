package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistVariantDiscoveryTest {
    private fun id(n: Int) = "00000000-0000-4000-8000-${n.toString().padStart(12, '0')}"
    private fun candidate(n: Int, name: String = "Artist $n") = ArtistLookupCandidate(id(n), name)
    private fun album(n: Int, title: String) = ArtistPublicAlbum(id(n), title, 1985, "Album")
    private fun page(offset: Int, vararg albums: ArtistPublicAlbum) = ArtistDiscographyPage(albums.toList(), offset, offset + albums.size, offset + albums.size)
    private val credits = listOf(ArtistVariantSearchCredit("a-ha", listOf("Hunting High and Low")), ArtistVariantSearchCredit("A-ha", listOf("Scoundrel Days")))
    private class Gateway(
        val candidates: suspend (String) -> List<ArtistLookupCandidate>,
        val pages: suspend (String, Int) -> ArtistDiscographyPage,
    ) : ArtistEnrichmentGateway, ArtistDiscographyGateway {
        val queries = mutableListOf<String>()
        val albums = mutableListOf<Pair<String, Int>>()
        override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
            queries += localCredit; return candidates(localCredit)
        }
        override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile = error("Must not fetch or persist profile")
        override suspend fun fetchAlbumGroups(confirmedMbid: String, offset: Int): ArtistDiscographyPage {
            albums += confirmedMbid to offset; return pages(confirmedMbid, offset)
        }
    }
    private suspend fun Gateway.search(input: List<ArtistVariantSearchCredit> = credits, current: () -> Boolean = { true }) =
        ArtistVariantDiscovery(this, this).search(input, current)

    @Test fun noProviderCallUntilExplicitSearch() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> page(off) })
        ArtistVariantDiscovery(g, g)
        assertTrue(g.queries.isEmpty() && g.albums.isEmpty())
    }
    @Test fun sharedMbidIsFetchedOnceAndRanksDiscographyForBothCredits() = runBlocking {
        val g = Gateway({ if (it == "a-ha") listOf(candidate(1), candidate(2)) else listOf(candidate(1)) },
            { mbid, off -> if (mbid == id(1)) page(off, album(10, "Hunting High and Low"), album(11, "Scoundrel Days")) else page(off) })
        val r = g.search()
        assertEquals(listOf("a-ha", "A-ha"), g.queries)
        assertEquals(2, g.albums.size)
        assertEquals(id(1), r.candidates.first().candidate.mbid)
        assertEquals(setOf("a-ha", "A-ha"), r.candidates.first().foundFor)
        assertEquals(2, r.candidates.first().matches.values.flatten().size)
        assertEquals(4, r.queryCount)
    }
    @Test fun titlesNotNamesDetermineOrderingOfHints() = runBlocking {
        val g = Gateway({ listOf(candidate(1, "A"), candidate(2, "Z")) }, { mbid, off ->
            if (mbid == id(2)) page(off, album(10, "Scoundrel Days")) else page(off) })
        assertEquals(id(2), g.search().candidates.first().candidate.mbid)
    }
    @Test fun titleComparisonIsStrictExceptUnicodeCaseAndWhitespace() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> page(off, album(10, "Café  Azul"), album(11, "A-ha"), album(12, "Album (Deluxe)")) })
        val r = g.search(listOf(ArtistVariantSearchCredit("a-ha", listOf("CAFE\u0301 AZUL", "A ha", "Album")), ArtistVariantSearchCredit("A-ha", listOf("Cafe Azul"))))
        assertEquals(1, r.candidates.single().matches.getValue("a-ha").size)
        assertTrue(r.candidates.single().matches.getValue("A-ha").isEmpty())
    }
    @Test fun duplicateTitleAcrossReleaseGroupsIsNotCountedAsUniqueHint() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> page(off, album(10, "Scoundrel Days"), album(11, "Scoundrel Days")) })
        assertTrue(g.search().candidates.single().matches.values.flatten().isEmpty())
    }
    @Test fun duplicateLocalTitleDoesNotInflateMatches() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> page(off, album(10, "Scoundrel Days")) })
        val input = listOf(ArtistVariantSearchCredit("a-ha", listOf("Scoundrel Days", "SC O")), ArtistVariantSearchCredit("A-ha", listOf("Scoundrel Days", "SCOUNDREL DAYS")))
        assertEquals(1, g.search(input).candidates.single().matches.getValue("A-ha").size)
    }
    @Test fun failedSearchIsDifferentFromEmptyAndOtherCreditContinues() = runBlocking {
        val g = Gateway({ if (it == "a-ha") error("offline") else listOf(candidate(1)) }, { _, off -> page(off) })
        val r = g.search()
        assertEquals(setOf("a-ha"), r.failedCredits)
        assertEquals(1, r.candidates.size)
    }
    @Test fun discographyErrorDoesNotDiscardOtherCandidates() = runBlocking {
        val g = Gateway({ listOf(candidate(1), candidate(2)) }, { mbid, off -> if (mbid == id(1)) error("offline") else page(off) })
        val r = g.search()
        assertEquals(ArtistVariantDiscographyStatus.FAILED, r.candidates.single { it.candidate.mbid == id(1) }.discographyStatus)
        assertEquals(ArtistVariantDiscographyStatus.COMPLETE, r.candidates.single { it.candidate.mbid == id(2) }.discographyStatus)
    }
    @Test fun boundedPagesReportLimitedNotAbsence() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> ArtistDiscographyPage(listOf(album(10 + off, "Other")), off, off + 1, 200) })
        val r = g.search()
        assertEquals(listOf(id(1) to 0, id(1) to 1), g.albums)
        assertEquals(ArtistVariantDiscographyStatus.LIMITED, r.candidates.single().discographyStatus)
    }
    @Test fun malformedPaginationStopsWithoutLooping() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> ArtistDiscographyPage(emptyList(), off, off, 100) })
        assertEquals(ArtistVariantDiscographyStatus.FAILED, g.search().candidates.single().discographyStatus)
        assertEquals(1, g.albums.size)
    }
    @Test fun changingDiscographyTotalNeverLooksComplete() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off ->
            ArtistDiscographyPage(listOf(album(10 + off, "Other")), off, off + 1, if (off == 0) 100 else 2) })
        assertEquals(ArtistVariantDiscographyStatus.FAILED, g.search().candidates.single().discographyStatus)
    }
    @Test fun parserDroppedRowsDoNotLookComplete() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> ArtistDiscographyPage(emptyList(), off, off + 1, 1) })
        assertEquals(ArtistVariantDiscographyStatus.FAILED, g.search().candidates.single().discographyStatus)
    }
    @Test fun duplicateReleaseOnLaterPageDoesNotLookComplete() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> ArtistDiscographyPage(listOf(album(10, "Other")), off, off + 1, 2) })
        assertEquals(ArtistVariantDiscographyStatus.FAILED, g.search().candidates.single().discographyStatus)
    }
    @Test fun maximumCandidateAndRequestBudgetsAreHonest() = runBlocking {
        val g = Gateway({ name -> (1..5).map { candidate(name.toInt() * 10 + it) } }, { _, off -> ArtistDiscographyPage(listOf(album(off + 200, "Other")), off, off + 1, 200) })
        val r = g.search((1..4).map { ArtistVariantSearchCredit(it.toString(), emptyList()) })
        assertEquals(20, r.totalCandidates); assertEquals(6, r.candidates.size)
        assertEquals(16, r.queryCount)
    }
    @Test fun invalidInputAndIdsDoNotTriggerUnboundedQueries() = runBlocking {
        val g = Gateway({ listOf(ArtistLookupCandidate("invalid", "Fake")) }, { _, off -> page(off) })
        assertTrue(!ArtistVariantDiscovery.accepts(credits + credits.first()))
        assertTrue(!ArtistVariantDiscovery.accepts(credits.map { it.copy(credit = "\n") }))
        assertTrue(g.search().candidates.isEmpty())
        assertTrue(g.albums.isEmpty())
    }
    @Test fun contextRevokedBeforeFirstCallStopsAllIo() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, off -> page(off) })
        var cancelled = false
        try { g.search(current = { false }) } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled && g.queries.isEmpty() && g.albums.isEmpty())
    }
    @Test fun contextRevokedAfterProviderResponseStopsFurtherIo() = runBlocking {
        var current = true
        val g = Gateway({ current = false; listOf(candidate(1)) }, { _, off -> page(off) })
        var cancelled = false
        try { g.search(current = { current }) } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled); assertEquals(1, g.queries.size); assertTrue(g.albums.isEmpty())
    }
    @Test fun providerCancellationPropagatesRatherThanBecomingFailure() = runBlocking {
        val g = Gateway({ listOf(candidate(1)) }, { _, _ -> throw CancellationException("cancel") })
        var cancelled = false
        try { g.search() } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled)
    }
}
