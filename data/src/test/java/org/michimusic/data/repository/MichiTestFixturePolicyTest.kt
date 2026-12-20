package org.michimusic.data.repository

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class MichiTestFixturePolicyTest {

    @Before
    fun clearSession() {
        MichiTestFixtureSession.revokeStagingFolder("Music/MPXHost")
        MichiTestFixtureSession.revokeStagingFolder("Music/ME13T48")
    }

    @After
    fun tearDown() {
        MichiTestFixtureSession.revokeStagingFolder("Music/MPXHost")
        MichiTestFixtureSession.revokeStagingFolder("Music/ME13T48")
    }

    @Test
    fun excludesOrphanedTestStagingFoldersWhenSessionIsEmpty() {
        assertTrue(isExcludedTestStagingPath("Music/MPXHost/", "MPXHost"))
        assertTrue(isExcludedTestStagingPath("Music/MPXHost/sub/", "sub"))
        assertTrue(isExcludedTestStagingPath("Music/ME13T48/", "ME13T48"))
        assertTrue(isExcludedTestStagingPath("music\\michitestsandbox\\", "michitestsandbox"))
        assertTrue(isExcludedTestStagingPath(null, "ME13Reconciler"))
    }

    @Test
    fun allowsStagingFolderOnlyWhileExplicitlyOptedIn() {
        MichiTestFixtureSession.allowStagingFolder("Music/MPXHost")
        assertFalse(isExcludedTestStagingPath("Music/MPXHost/", "MPXHost"))
        assertFalse(isExcludedTestStagingPath("Music/MPXHost/nested/", "nested"))
        assertTrue(isExcludedTestStagingPath("Music/ME13T48/", "ME13T48"))

        MichiTestFixtureSession.revokeStagingFolder("Music/MPXHost")
        assertTrue(isExcludedTestStagingPath("Music/MPXHost/", "MPXHost"))
    }

    @Test
    fun neverExcludesNormalUserFoldersOrSubstrings() {
        assertFalse(isExcludedTestStagingPath("Music/", "Music"))
        assertFalse(isExcludedTestStagingPath("Music/Propaganda/", "Propaganda"))
        assertFalse(isExcludedTestStagingPath("Download/", "Download"))
        assertFalse(isExcludedTestStagingPath("Music/MyMPXHostCollection/", "MyMPXHostCollection"))
        assertFalse(isExcludedTestStagingPath("Music/Duran Duran/", "Duran Duran"))
        assertFalse(isExcludedTestStagingPath(null, "Propaganda"))
    }

    @Test
    fun deduplicateCatalogAliasesCollapsesExactAliasOnly() {
        val primary = Track(
            id = "t1",
            title = "A View To A Kill",
            artist = "Duran Duran",
            source = TrackSource.LOCAL,
            sourceId = "dev-1",
            filepath = "content://media/external/audio/media/42",
        )
        val exactAlias = primary.copy(title = "A View To A Kill")
        val sameTitleDifferentUri = primary.copy(
            id = "t2",
            filepath = "content://media/external/audio/media/99",
        )
        val remixDifferentId = primary.copy(
            id = "t3",
            title = "A View To A Kill (Extended Remix)",
            filepath = "content://media/external/audio/media/100",
        )
        val sameTitleDifferentOwner = primary.copy(
            id = "t1",
            source = TrackSource.STREAMING,
            sourceId = "srv-1",
            filepath = "content://media/external/audio/media/42",
        )

        val deduped = deduplicateCatalogAliases(
            listOf(primary, exactAlias, sameTitleDifferentUri, remixDifferentId, sameTitleDifferentOwner)
        )
        assertEquals(4, deduped.size)
        assertEquals(
            listOf("t1", "t2", "t3", "t1"),
            deduped.map { it.id },
        )
        assertEquals(
            canonicalTrackAliasKey(primary),
            canonicalTrackAliasKey(exactAlias),
        )
        assertTrue(canonicalTrackAliasKey(primary) != canonicalTrackAliasKey(sameTitleDifferentUri))
        assertTrue(canonicalTrackAliasKey(primary) != canonicalTrackAliasKey(sameTitleDifferentOwner))
    }

    @Test
    fun deduplicateCatalogAliasesPreservesDistinctVirtualCueSegmentsOnSameFile() {
        val cue1 = Track(
            id = "cue-v1-0123456789abcdef0123456789abcdef-1",
            title = "Movement I",
            artist = "Artist",
            source = TrackSource.LOCAL,
            sourceId = "",
            filepath = "content://media/external/audio/media/77",
        )
        val cue2 = cue1.copy(
            id = "cue-v1-fedcba9876543210fedcba9876543210-2",
            title = "Movement II",
        )
        val cue1Alias = cue1.copy()

        val deduped = deduplicateCatalogAliases(listOf(cue1, cue2, cue1Alias))
        assertEquals(2, deduped.size)
        assertEquals(listOf(cue1.id, cue2.id), deduped.map { it.id })
    }

    @Test
    fun matchesStagingFolderRefusesReusedUserUriAndUnlistedFolders() {
        assertTrue(MichiTestFixtureSession.matchesStagingFolder("Music/MPXHost", "Music/MPXHost"))
        assertTrue(MichiTestFixtureSession.matchesStagingFolder("Music/MPXHost/sub/", "Music/MPXHost"))
        assertFalse(MichiTestFixtureSession.matchesStagingFolder("Music/Propaganda", "Music/MPXHost"))
        assertFalse(MichiTestFixtureSession.matchesStagingFolder("Music/MyMPXHost", "Music/MPXHost"))
        assertFalse(MichiTestFixtureSession.matchesStagingFolder(null, "Music/MPXHost"))
        assertFalse(MichiTestFixtureSession.matchesStagingFolder("Music/UserFolder", "Music/UserFolder"))
    }

    @Test
    fun classifyFixtureUriQueryDistinguishesUncertainGoneReusedAndDeletable() {
        assertEquals(
            MichiTestFixtureSession.FixtureUriAction.UNCERTAIN_RETAIN,
            MichiTestFixtureSession.classifyFixtureUriQuery(
                cursorAvailable = false, rowFound = false, relativePath = null, expectedFolder = "Music/MPXHost",
            ),
        )
        assertEquals(
            MichiTestFixtureSession.FixtureUriAction.CONFIRMED_GONE,
            MichiTestFixtureSession.classifyFixtureUriQuery(
                cursorAvailable = true, rowFound = false, relativePath = null, expectedFolder = "Music/MPXHost",
            ),
        )
        assertEquals(
            MichiTestFixtureSession.FixtureUriAction.UNCERTAIN_RETAIN,
            MichiTestFixtureSession.classifyFixtureUriQuery(
                cursorAvailable = true, rowFound = true, relativePath = null, expectedFolder = "Music/MPXHost",
            ),
        )
        assertEquals(
            MichiTestFixtureSession.FixtureUriAction.REUSED_USER_URI,
            MichiTestFixtureSession.classifyFixtureUriQuery(
                cursorAvailable = true, rowFound = true, relativePath = "Music/MyLibrary", expectedFolder = "Music/MPXHost",
            ),
        )
        assertEquals(
            MichiTestFixtureSession.FixtureUriAction.DELETE_ALLOWED,
            MichiTestFixtureSession.classifyFixtureUriQuery(
                cursorAvailable = true, rowFound = true, relativePath = "Music/MPXHost/", expectedFolder = "Music/MPXHost",
            ),
        )
    }
}
