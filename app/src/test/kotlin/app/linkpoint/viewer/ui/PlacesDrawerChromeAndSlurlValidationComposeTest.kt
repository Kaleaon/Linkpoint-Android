package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi", application = TestLinkpointApp::class)
class PlacesDrawerChromeAndSlurlValidationComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun favoritesSwitchIsScopedToFavoritesTabAndDuplicateSaveHereButtonsAreRemoved() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Ahern", access = 13, handle = 1L))
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    val open by host.placesDrawerOpen.collectAsState()
                    if (open) {
                        PlacesDrawer(
                            host = host,
                            onDismiss = host::closePlacesDrawer,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Single header Save Here action exists; duplicate tab buttons do not exist.
        val _ = composeRule.onNodeWithTag("places_create_landmark_here")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("places_favorites_save_here_button").assertDoesNotExist()
        composeRule.onNodeWithTag("places_landmarks_save_here_button").assertDoesNotExist()

        // Favorites tab shows the Favorites bar switch.
        val _ = composeRule.onNodeWithTag("places_favorites_bar_switch").assertIsDisplayed()

        // Switching to Landmarks hides the Favorites bar switch and shows full-width filter without duplicate Save Here.
        val _ = composeRule.onNodeWithTag("places_tab_strip")
            .performScrollToNode(hasTestTag("places_tab_landmarks"))
        val _ = composeRule.onNodeWithTag("places_tab_landmarks")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("places_favorites_bar_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("places_landmarks_save_here_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("places_landmarks_filter").assertIsDisplayed()

        // Switching to History hides the Favorites bar switch.
        val _ = composeRule.onNodeWithTag("places_tab_strip")
            .performScrollToNode(hasTestTag("places_tab_history"))
        val _ = composeRule.onNodeWithTag("places_tab_history")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("places_favorites_bar_switch").assertDoesNotExist()

        // Switching to Destinations hides the Favorites bar switch.
        val _ = composeRule.onNodeWithTag("places_tab_strip")
            .performScrollToNode(hasTestTag("places_tab_destinations"))
        val _ = composeRule.onNodeWithTag("places_tab_destinations")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("places_favorites_bar_switch").assertDoesNotExist()
    }

    @Test
    fun allFourTabLabelsRenderWithoutEllipsisClippingAt360dpWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = host,
                        onDismiss = host::closePlacesDrawer,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedTabs = listOf(
            "places_tab_favorites" to app.getString(R.string.world_places_tab_favorites),
            "places_tab_landmarks" to app.getString(R.string.world_places_tab_landmarks),
            "places_tab_history" to app.getString(R.string.world_places_tab_history),
            "places_tab_destinations" to app.getString(R.string.world_places_tab_destinations),
        )
        for ((tag, label) in expectedTabs) {
            val _ = composeRule.onNodeWithTag("places_tab_strip")
                .performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val chipNode = composeRule.onNodeWithTag(tag)
            val _ = chipNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

            val layouts = mutableListOf<TextLayoutResult>()
            val _ = composeRule.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                    val _ = action(layouts)
                }
            assertTrue("Expected text layout result for tab '$label'", layouts.isNotEmpty())
            val layout = layouts.first()
            assertFalse(
                "Tab label '$label' must not ellipsize at 360dp viewport width " +
                    "(size=${layout.size}, lineRight=${layout.getLineRight(0)}, " +
                    "isLineEllipsized=${layout.isLineEllipsized(0)}, lineCount=${layout.lineCount})",
                layout.isLineEllipsized(0) || layout.getLineRight(0) > layout.size.width.toFloat(),
            )
        }
    }

    @Test
    fun compactInlineBackForwardButtonsRenderWithoutSeparateRowWhenHistoryAvailable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_teleportHistory",
            TeleportHistoryState(
                backStack = listOf(
                    TeleportHistoryEntry("Ahern", 1L, 128f, 128f, 30f, 1000L),
                ),
                forwardStack = listOf(
                    TeleportHistoryEntry("Morris", 2L, 128f, 128f, 30f, 2000L),
                ),
            ),
        )
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = host,
                        onDismiss = host::closePlacesDrawer,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("places_tp_back_forward_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("places_tp_back_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("places_tp_forward_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun invalidSlurlShowsInlineErrorKeepsDrawerOpenAndClearsOnEdit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    val open by host.placesDrawerOpen.collectAsState()
                    if (open) {
                        PlacesDrawer(
                            host = host,
                            onDismiss = host::closePlacesDrawer,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedError = app.getString(R.string.world_places_invalid_slurl)

        for (invalidInput in listOf("///", "https://example.com")) {
            composeRule.onNodeWithTag("places_slurl_input").performTextClearance()
            composeRule.onNodeWithTag("places_slurl_input").performTextInput(invalidInput)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("places_slurl_go_button")
                .assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()

            assertTrue(
                "Drawer must remain open for invalid input '$invalidInput'",
                host.placesDrawerOpen.value,
            )
            val _ = composeRule.onNodeWithText(expectedError).assertIsDisplayed()
            val errorSemantic = composeRule.onNodeWithTag("places_slurl_input")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.Error)
            assertEquals(expectedError, errorSemantic)

            // Editing the input immediately clears the error state.
            composeRule.onNodeWithTag("places_slurl_input").performTextInput("a")
            composeRule.waitForIdle()
            composeRule.onNodeWithText(expectedError).assertDoesNotExist()
            val clearedSemantic = composeRule.onNodeWithTag("places_slurl_input")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.Error)
            assertNull(clearedSemantic)
        }
    }
}
