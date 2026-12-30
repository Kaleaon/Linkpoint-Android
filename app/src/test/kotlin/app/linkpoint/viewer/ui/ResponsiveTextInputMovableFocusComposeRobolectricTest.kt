package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.core.model.PlacesInventorySnapshot
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric Compose UI tests verifying that responsive text inputs backed by `movableContentOf`
 * preserve keyboard focus and text state across layout-branch transitions without firing spurious
 * dismissal callbacks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class ResponsiveTextInputMovableFocusComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldChatBar_preservesFocusAndTextAcrossAllThreeWidthModesWithoutDismissing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var barWidthDp by mutableStateOf(720.dp)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val focusRequester = remember { FocusRequester() }
                Box(Modifier.width(barWidthDp)) {
                    WorldChatBar(
                        host = app.host,
                        focusRequester = focusRequester,
                        onOpenFullChat = {},
                        onDismissed = { dismissCount++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_chat_input").performClick()
        composeRule.onNodeWithTag("world_chat_input").performTextInput("Hello world")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Hello world")
        assertEquals("Initial focus must not trigger onDismissed", 0, dismissCount)

        // Wide -> single-row compact
        composeRule.runOnUiThread { barWidthDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Hello world")
        assertEquals("Wide -> compact transition must not trigger onDismissed", 0, dismissCount)

        // Single-row compact -> two-row compact
        composeRule.runOnUiThread { barWidthDp = 260.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Hello world")
        assertEquals("Compact -> two-row compact transition must not trigger onDismissed", 0, dismissCount)

        // Two-row compact -> wide
        composeRule.runOnUiThread { barWidthDp = 720.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Hello world")
        assertEquals("Two-row compact -> wide transition must not trigger onDismissed", 0, dismissCount)
    }

    @Test
    fun lslSearchAndReplaceToolbar_preservesFindInputFocusAcrossRowAndColumnBreakpoints() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var toolbarWidthDp by mutableStateOf(560.dp)
        var searchQuery by mutableStateOf("")
        var replaceQuery by mutableStateOf("")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(toolbarWidthDp)) {
                    LslSearchAndReplaceToolbar(
                        host = app.host,
                        readOnly = false,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        matchCase = false,
                        onToggleMatchCase = {},
                        resolvedMatchIndex = 0,
                        matchCount = 1,
                        onPrevMatch = {},
                        onNextMatch = {},
                        showReplaceRow = true,
                        onToggleReplaceRow = {},
                        onCloseSearch = {},
                        replaceQuery = replaceQuery,
                        onReplaceQueryChange = { replaceQuery = it },
                        onReplaceCurrent = {},
                        onReplaceAll = {},
                        goToLineInput = "",
                        onGoToLineInputChange = {},
                        onGoToLine = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_find_input").performClick()
        composeRule.onNodeWithTag("lsl_find_input").performTextInput("llSay")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_find_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("lsl_find_input").assertTextContains("llSay")

        // Wide Row -> stacked Column
        composeRule.runOnUiThread { toolbarWidthDp = 320.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_find_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("lsl_find_input").assertTextContains("llSay")

        // Stacked Column -> wide Row
        composeRule.runOnUiThread { toolbarWidthDp = 560.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_find_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("lsl_find_input").assertTextContains("llSay")
    }

    @Test
    fun placesDrawerTabs_preservesLandmarkFilterFocusAcrossListAndTileGridToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var tileView by mutableStateOf(false)
        var landmarkFilter by mutableStateOf("")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(Modifier.width(720.dp).height(600.dp)) {
                    PlacesLandmarksTabContent(
                        host = app.host,
                        placesSnapshot = PlacesInventorySnapshot(),
                        favorites = emptyList(),
                        resolvedLandmarks = emptyMap(),
                        mapBlocks = emptyMap(),
                        mapBlocksFetchedAtMs = 0L,
                        landmarkTree = LandmarkFolderTree(rootFolderId = null),
                        landmarkFilter = landmarkFilter,
                        onLandmarkFilterChange = { landmarkFilter = it },
                        filteredLandmarks = emptyList(),
                        flattenedLandmarkRows = emptyList(),
                        expandedLandmarkFolderIds = emptySet(),
                        onExpandedLandmarkFolderIdsChange = {},
                        otherFoldersExpanded = false,
                        onOtherFoldersExpandedChange = {},
                        otherFoldersLabel = "Other",
                        tileView = tileView,
                        onToggleTileView = { tileView = !tileView },
                        isConnected = true,
                        landmarkTeleportAllowed = true,
                        isMutatingLandmark = false,
                        disconnectedMsg = "Disconnected",
                        onStatusError = {},
                        onRequestNewFolder = {},
                        onRequestReorderFavorites = {},
                        onDismiss = {},
                        onCopySlurl = {},
                        onShareSlurl = {},
                        onPreviewOnMap = {},
                        onEdit = {},
                        onMove = {},
                        onDelete = {},
                        headerContent = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_landmarks_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_landmarks_filter").performClick()
        composeRule.onNodeWithTag("places_landmarks_filter").performTextInput("Ahern")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("places_landmarks_filter").assertIsFocused()
        val _ = composeRule.onNodeWithTag("places_landmarks_filter").assertTextContains("Ahern")

        // LazyColumn -> LazyVerticalGrid
        composeRule.runOnUiThread { tileView = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("places_landmarks_grid").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_landmarks_filter").assertIsFocused()
        val _ = composeRule.onNodeWithTag("places_landmarks_filter").assertTextContains("Ahern")

        // LazyVerticalGrid -> LazyColumn
        composeRule.runOnUiThread { tileView = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("places_landmarks_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_landmarks_filter").assertIsFocused()
        val _ = composeRule.onNodeWithTag("places_landmarks_filter").assertTextContains("Ahern")
    }
}
