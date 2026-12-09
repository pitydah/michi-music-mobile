package org.michimusic.mobile.navigation

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.ui.metadata.METADATA_EDITOR_ROUTE
import org.michimusic.mobile.ui.metadata.MetadataEditorLaunchHolder
import org.michimusic.mobile.ui.metadata.MetadataEditorLaunchRequest
import org.michimusic.mobile.ui.metadata.MetadataEditorOrigin
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9NavigationAuthorityComposeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var nav: NavHostController

    @After fun clearHandoff() { MetadataEditorLaunchHolder.clear() }

    private fun content() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { Text("Home") }
                composable("library") { Text("Library") }
                composable("album/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                    Text(it.arguments?.getString("id").orEmpty())
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun duplicateNavigationFromSameEntryAndStaleBackAreRejected() {
        content()
        compose.runOnIdle {
            val home = nav.currentBackStackEntry!!
            assertTrue(nav.ui9NavigateFrom(home, "library"))
            assertFalse(nav.ui9NavigateFrom(home, "library"))
            assertFalse(nav.ui9PopFrom(home))
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val library = nav.currentBackStackEntry!!
            assertEquals("library", library.destination.route)
            assertTrue(nav.ui9PopFrom(library))
            assertFalse(nav.ui9PopFrom(library))
            assertEquals("home", nav.currentBackStackEntry?.destination?.route)
        }
    }

    @Test fun sameRoutePatternWithDifferentArgumentsKeepsDistinctHistory() {
        content()
        compose.runOnIdle { assertTrue(nav.ui9NavigateFrom(nav.currentBackStackEntry, "album/a")) }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(nav.ui9NavigateFrom(nav.currentBackStackEntry, "album/b")) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("b", nav.currentBackStackEntry?.arguments?.getString("id"))
            assertTrue(nav.ui9PopFrom(nav.currentBackStackEntry))
            assertEquals("a", nav.currentBackStackEntry?.arguments?.getString("id"))
        }
    }

    @Test fun staleMetadataLaunchCannotReplaceRequestAndCommittedBackClearsIt() {
        val root = mockk<MusicRootAuthority>()
        every { root.revision } returns MutableStateFlow(7L)
        lateinit var launch: (MetadataEditorLaunchRequest) -> Unit
        lateinit var previousActivation: (MetadataEditorLaunchRequest) -> Unit
        fun request(id: String) = MetadataEditorLaunchRequest(
            sourceId = "source", trackId = id, trackUri = "content://ui9/$id",
            origin = MetadataEditorOrigin.TRACK_MENU,
        )
        compose.setContent {
            nav = rememberNavController()
            UI9MetadataHandoffLifecycle(nav)
            NavHost(nav, startDestination = "home") {
                composable("home") { entry ->
                    launch = ui9MetadataLauncher(nav, entry, root)
                    Text("Home")
                }
                composable(METADATA_EDITOR_ROUTE) { Text("Editor") }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val outgoing = launch
            previousActivation = outgoing
            outgoing(request("a"))
            outgoing(request("b"))
            assertEquals("a", MetadataEditorLaunchHolder.peek()?.trackId)
            assertEquals(7L, MetadataEditorLaunchHolder.peek()?.scopeGeneration)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(METADATA_EDITOR_ROUTE, nav.currentBackStackEntry?.destination?.route)
            // Use the native NavController commit path, not the editor's close callback.
            assertTrue(nav.popBackStack())
            assertNull(MetadataEditorLaunchHolder.peek())
        }
        compose.waitForIdle()
        compose.runOnIdle {
            previousActivation(request("stale"))
            assertNull(MetadataEditorLaunchHolder.peek())
            assertEquals("home", nav.currentBackStackEntry?.destination?.route)
            launch(request("b"))
            assertEquals("b", MetadataEditorLaunchHolder.peek()?.trackId)
        }
    }

    @Test fun metadataLaunchWaitsForExistingModalAndRejectsReplacement() {
        val root = mockk<MusicRootAuthority>()
        every { root.revision } returns MutableStateFlow(7L)
        val window = org.michimusic.mobile.ui.components.UI9TouchScopeState()
        lateinit var launch: (MetadataEditorLaunchRequest) -> Unit
        val first = org.michimusic.mobile.ui.components.UI9TouchScopeState()
        val replacement = org.michimusic.mobile.ui.components.UI9TouchScopeState()
        fun request(id: String) = MetadataEditorLaunchRequest(sourceId = "source", trackId = id,
            trackUri = "content://ui9/$id", origin = MetadataEditorOrigin.TRACK_MENU)
        compose.setContent {
            nav = rememberNavController()
            androidx.compose.runtime.CompositionLocalProvider(org.michimusic.mobile.ui.components.LocalUI9TouchScope provides window) {
                UI9MetadataHandoffLifecycle(nav)
                NavHost(nav, startDestination = "home") {
                    composable("home") { entry -> launch = ui9MetadataLauncher(nav, entry, root); Text("Home") }
                    composable(METADATA_EDITOR_ROUTE) { Text("Editor") }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            window.childOpened(first); window.setWindowFocused(false); launch(request("stale"))
            assertNull(MetadataEditorLaunchHolder.peek())
            window.childClosed(first); window.childOpened(replacement); window.childClosed(replacement); window.setWindowFocused(true)
        }
        compose.waitForIdle()
        compose.runOnIdle { assertNull(MetadataEditorLaunchHolder.peek()); assertEquals("home",nav.currentBackStackEntry?.destination?.route) }
        val finalModal = org.michimusic.mobile.ui.components.UI9TouchScopeState()
        compose.runOnIdle { window.childOpened(finalModal); window.setWindowFocused(false); launch(request("exact")); window.childClosed(finalModal) }
        compose.waitForIdle()
        compose.runOnIdle { assertNull(MetadataEditorLaunchHolder.peek()); window.setWindowFocused(true) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(METADATA_EDITOR_ROUTE,nav.currentBackStackEntry?.destination?.route); assertEquals("exact",MetadataEditorLaunchHolder.peek()?.trackId) }
    }

    @Test fun nativePredictiveBackCancellationPreservesDestinationAndCommitRetiresItsLease() {
        lateinit var dispatcher: androidx.activity.OnBackPressedDispatcher
        lateinit var homeLease: UI9NavigationLease
        lateinit var libraryLease: UI9NavigationLease
        compose.setContent {
            dispatcher = requireNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { entry -> homeLease = rememberUI9NavigationLease(nav, entry); Text("Home") }
                composable("library") { entry -> libraryLease = rememberUI9NavigationLease(nav, entry); Text("Library") }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(homeLease.navigate("library")) }
        compose.waitForIdle()
        fun event(progress: Float) = androidx.activity.BackEventCompat(0f, 20f, progress, androidx.activity.BackEventCompat.EDGE_LEFT)
        compose.runOnIdle { dispatcher.dispatchOnBackStarted(event(0f)) }
        compose.waitForIdle()
        compose.runOnIdle { dispatcher.dispatchOnBackProgressed(event(.4f)); dispatcher.dispatchOnBackCancelled() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("library", nav.currentBackStackEntry?.destination?.route); assertTrue("lease must survive cancelled predictive back", libraryLease.current()) }
        compose.runOnIdle { dispatcher.dispatchOnBackStarted(event(0f)) }
        compose.waitForIdle()
        compose.runOnIdle { dispatcher.dispatchOnBackProgressed(event(.8f)); dispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("home", nav.currentBackStackEntry?.destination?.route); assertFalse(libraryLease.current()); assertTrue(homeLease.current()) }
    }

    @Test fun ordinaryRouteLeaseCannotNavigateOrPopAfterReturningToSameEntry() {
        lateinit var homeLease: UI9NavigationLease
        lateinit var priorLease: UI9NavigationLease
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { entry -> homeLease = rememberUI9NavigationLease(nav, entry); Text("Home") }
                composable("library") { Text("Library") }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            priorLease = homeLease
            assertTrue(priorLease.navigate("library"))
            assertFalse(priorLease.navigate("library"))
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertFalse(priorLease.current()); assertFalse(priorLease.navigate("library")); assertFalse(priorLease.pop())
            assertTrue(homeLease.current()); assertTrue(homeLease.navigate("library"))
        }
    }

    @Test fun primaryTabStillClearsSecondaryStackAndRejectsNonPrimaryTarget() {
        content()
        compose.runOnIdle { assertTrue(nav.ui9NavigateFrom(nav.currentBackStackEntry, "album/a")) }
        compose.waitForIdle()
        compose.runOnIdle {
            val album = nav.currentBackStackEntry
            assertFalse(nav.ui9NavigateFrom(album, "album/b", rootTab = true))
            assertTrue(nav.ui9NavigateFrom(album, "library", rootTab = true))
            assertFalse(nav.ui9NavigateFrom(album, "library", rootTab = true))
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("home", nav.previousBackStackEntry?.destination?.route)
            assertTrue(nav.ui9PopFrom(nav.currentBackStackEntry))
            assertFalse(nav.ui9PopFrom(nav.currentBackStackEntry))
        }
    }
}
