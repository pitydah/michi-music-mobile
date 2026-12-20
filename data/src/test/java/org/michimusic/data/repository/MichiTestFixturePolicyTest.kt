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
}
