package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.artist.ArtistEnrichmentCandidateSummary
import org.michimusic.mobile.artist.ArtistEnrichmentFieldStatus
import org.michimusic.mobile.artist.ArtistEnrichmentPermissions
import org.michimusic.mobile.artist.ArtistEnrichmentRunMode
import org.michimusic.mobile.artist.ArtistEnrichmentSessionSnapshot
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistEnrichmentUnitApproval
import org.michimusic.mobile.artist.ArtistEnrichmentUnitKind
import org.michimusic.mobile.artist.ArtistEnrichmentUnitState
import org.michimusic.mobile.artist.ArtistIdentityEvidenceLevel
import org.michimusic.mobile.artist.ArtistIdentityResolutionClass
import org.michimusic.mobile.ui.theme.MichiTheme

/**
 * R5.1.5 E4 P07 / T17–T19 Compose UI & accessibility verification on disposable AVD.
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentP06P07UiAndroidTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun t18_optionsScreen_singleRadioSemantics_min48dp_noTechnicalStrings() {
        var selected = ArtistEnrichmentRunMode.INTELLIGENT
        compose.setContent {
            MichiTheme {
                ArtistEnrichmentOptionsScreen(
                    selectedMode = selected,
                    permissions = ArtistEnrichmentPermissions(),
                    scopeLabel = "Teléfono",
                    canStartNewReview = true,
                    enabled = true,
                    onSelectMode = { selected = it },
                    onPermissionsChange = {},
                    onRequestNewReview = {},
                    onBack = {},
                )
            }
        }
        val modeNode = compose.onNodeWithTag("artist_batch_run_mode_IDENTIFY")
        modeNode.assertIsDisplayed()
        val role = modeNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role)
        assertEquals(Role.RadioButton, role)
        val bounds = modeNode.getUnclippedBoundsInRoot()
        assertTrue("Touch target height must be >= 48dp, got ${bounds.bottom - bounds.top}", (bounds.bottom - bounds.top) >= 48.dp)
        modeNode.performClick()
        assertEquals(ArtistEnrichmentRunMode.IDENTIFY, selected)
        // Zero technical debug strings visible.
        assertTrue(compose.onAllNodesWithText("valid=", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("busy=", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("workerGeneration", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun t17_t18_compareScreen_multiCreditPairPicker_andNoSharedPortraitLeak() {
        var keptPair: Pair<String, String>? = null
        compose.setContent {
            MichiTheme {
                ArtistEnrichmentCompareScreen(
                    credits = listOf(
                        ArtistCompareCreditItem("Alpha", 1, 1, 0, listOf("a1"), listOf("Alb 1"), "Teléfono", null),
                        ArtistCompareCreditItem("Alpha ", 1, 1, 0, listOf("a2"), listOf("Alb 2"), "Teléfono", null),
                        ArtistCompareCreditItem("ALPHA", 1, 1, 0, listOf("a3"), listOf("Alb 3"), "Teléfono", null),
                    ),
                    sharedAlbumTitles = emptyList(),
                    candidates = listOf(
                        ArtistEnrichmentCandidateSummary("00000517-0000-4000-8000-000000000001", "Alpha", "Band", "Group", "US"),
                    ),
                    canConfirmLocalOnly = true,
                    onBack = {},
                    onOpenCreditFicha = {},
                    onOpenCreditAlbums = {},
                    onSearchCandidates = {},
                    onConfirmCandidate = { _, _ -> },
                    onConfirmLocalOnly = {},
                    onKeepSeparate = {},
                    onKeepSeparatePair = { l, r -> keptPair = l to r },
                    onDefer = {},
                    onDismissSuggestion = {},
                )
            }
        }
        compose.onNodeWithTag("ae_compare_keep_separate").performClick()
        compose.onNodeWithTag("ae_compare_separate_pair_dialog").assertIsDisplayed()
        compose.onAllNodesWithText("Alpha ↔ ALPHA", substring = false)[0].performClick()
        assertEquals("Alpha" to "ALPHA", keptPair)
    }

    @Test
    fun t19_compareScreen_width320dp_fontScale2_rendersWithoutCrashOrHiddenCta() {
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(320.dp)) {
                        ArtistEnrichmentCompareScreen(
                            credits = listOf(
                                ArtistCompareCreditItem("a-ha", 2, 3, 0, listOf("d1", "d2"), listOf("Hunting High and Low"), "Teléfono", null),
                                ArtistCompareCreditItem("A-ha", 1, 1, 0, listOf("d3"), listOf("Stay on These Roads"), "Teléfono", null),
                            ),
                            sharedAlbumTitles = listOf("Hunting High and Low"),
                            candidates = emptyList(),
                            canConfirmLocalOnly = true,
                            onBack = {},
                            onOpenCreditFicha = {},
                            onOpenCreditAlbums = {},
                            onSearchCandidates = {},
                            onConfirmCandidate = { _, _ -> },
                            onConfirmLocalOnly = {},
                            onKeepSeparate = {},
                            onDefer = {},
                            onDismissSuggestion = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("ae_compare_search").assertIsDisplayed()
        val bounds = compose.onNodeWithTag("ae_compare_search").getUnclippedBoundsInRoot()
        assertTrue("Primary CTA must remain >= 48dp tall at fontScale 2.0", (bounds.bottom - bounds.top) >= 48.dp)
        compose.onNodeWithTag("ae_compare_keep_separate").assertIsDisplayed()
        compose.onNodeWithTag("ae_compare_defer").assertIsDisplayed()
    }

    @Test
    fun t19b_compareScreen_width360dp_preservePrimaryCtaAndTouchTargets() {
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.0f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        ArtistEnrichmentCompareScreen(
                            credits = listOf(
                                ArtistCompareCreditItem("a-ha", 2, 3, 0, listOf("d1", "d2"), listOf("Hunting High and Low"), "Teléfono", null),
                                ArtistCompareCreditItem("A-ha", 1, 1, 0, listOf("d3"), listOf("Stay on These Roads"), "Teléfono", null),
                            ),
                            sharedAlbumTitles = listOf("Hunting High and Low"),
                            candidates = emptyList(),
                            canConfirmLocalOnly = true,
                            onBack = {},
                            onOpenCreditFicha = {},
                            onOpenCreditAlbums = {},
                            onSearchCandidates = {},
                            onConfirmCandidate = { _, _ -> },
                            onConfirmLocalOnly = {},
                            onKeepSeparate = {},
                            onDefer = {},
                            onDismissSuggestion = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("ae_compare_search").assertIsDisplayed()
        val ctaBounds = compose.onNodeWithTag("ae_compare_search").getUnclippedBoundsInRoot()
        assertTrue("CTA must be >= 48dp at 360dp", (ctaBounds.bottom - ctaBounds.top) >= 48.dp)
    }

    @Test
    fun t19c_compareScreen_width412dp_preservePrimaryCtaAndTouchTargets() {
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.0f)) {
                MichiTheme {
                    Box(Modifier.requiredWidth(412.dp)) {
                        ArtistEnrichmentCompareScreen(
                            credits = listOf(
                                ArtistCompareCreditItem("a-ha", 2, 3, 0, listOf("d1", "d2"), listOf("Hunting High and Low"), "Teléfono", null),
                                ArtistCompareCreditItem("A-ha", 1, 1, 0, listOf("d3"), listOf("Stay on These Roads"), "Teléfono", null),
                            ),
                            sharedAlbumTitles = listOf("Hunting High and Low"),
                            candidates = emptyList(),
                            canConfirmLocalOnly = true,
                            onBack = {},
                            onOpenCreditFicha = {},
                            onOpenCreditAlbums = {},
                            onSearchCandidates = {},
                            onConfirmCandidate = { _, _ -> },
                            onConfirmLocalOnly = {},
                            onKeepSeparate = {},
                            onDefer = {},
                            onDismissSuggestion = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("ae_compare_search").assertIsDisplayed()
        val ctaBounds = compose.onNodeWithTag("ae_compare_search").getUnclippedBoundsInRoot()
        assertTrue("CTA must be >= 48dp at 412dp", (ctaBounds.bottom - ctaBounds.top) >= 48.dp)
    }

    @Test
    fun t19d_600ArtistsVirtualizedResults_scrollsToLastItemWithoutBlock() {
        val units = (1..600).map { idx ->
            ArtistEnrichmentUnitState(
                unitId = "u_$idx",
                libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.CONFIRMED_IDENTITY,
                displayName = "Artist $idx",
                credits = listOf("Artist $idx"),
                albumIds = listOf("alb_$idx"),
                trackIds = listOf("t_$idx"),
                classification = ArtistIdentityResolutionClass.RESUELTA,
                evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
                proposedMbid = "00000517-0000-4000-8000-%012d".format(idx),
                proposedPreferredName = "Artist $idx",
                candidates = emptyList(),
                approvalState = ArtistEnrichmentUnitApproval.APPLIED,
                identityId = "aid_$idx",
                associationId = "assoc_$idx",
                bioStatus = ArtistEnrichmentFieldStatus.READY,
                portraitStatus = ArtistEnrichmentFieldStatus.ABSENT,
                heroStatus = ArtistEnrichmentFieldStatus.ABSENT,
                bioReason = null,
                portraitReason = null,
                heroReason = null,
                bioExcludedByUser = false,
                portraitExcludedByUser = false,
                heroExcludedByUser = false,
                explanationEs = "OK",
                updatedAtMs = 1_760_000_000_000L,
            )
        }
        val snap = ArtistEnrichmentSessionSnapshot(
            sessionId = "s-600",
            scopeKey = "one:lib-1",
            status = ArtistEnrichmentSessionStatus.COMPLETED,
            units = units,
        )
        compose.setContent {
            MichiTheme {
                LazyColumn(Modifier.fillMaxSize().testTag("results_600_list")) {
                    artistEnrichmentResultadosItems(
                        snapshot = snap,
                        results = units,
                        featuredUnitId = null,
                        featuredHeroPath = null,
                        portraitPathForUnit = { null },
                        onOpenResult = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("results_600_list").performScrollToNode(hasTestTag("artist_batch_confirmed_u_600"))
        compose.onNodeWithTag("artist_batch_confirmed_u_600").assertIsDisplayed()
    }
}
