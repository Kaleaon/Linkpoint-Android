package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CompactChromePrimitivesStateRetentionComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedToolPanelRetainsFocusAndLocalStateAcrossCompactHeightAndAdaptiveFlagTransitions() {
        var adaptiveEnabled by mutableStateOf(false)
        var panelHeightDp by mutableStateOf(520.dp)
        var query by mutableStateOf("")
        var observedCounter = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = panelHeightDp)) {
                    ThemedToolPanel(
                        title = "Adaptive Inspector",
                        compactHeightScrollAdaptive = adaptiveEnabled,
                        scrollableBody = false,
                        modifier = Modifier.fillMaxWidth(),
                        footer = {
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.testTag("panel_footer_action"),
                            ) {
                                Text("Apply")
                            }
                        },
                    ) {
                        var localCount by remember { mutableIntStateOf(0) }
                        observedCounter = localCount
                        Column(modifier = Modifier.fillMaxWidth()) {
                            ThemedSearchTextField(
                                value = query,
                                onValueChange = { query = it },
                                accessibilityLabel = "Filter panel",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("panel_search_field"),
                            )
                            ThemedButton(
                                onClick = { localCount++ },
                                modifier = Modifier.testTag("panel_increment_btn"),
                            ) {
                                Text("Count: $localCount")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val searchField = composeRule.onNodeWithTag("panel_search_field")
        val _ = searchField.performSemanticsAction(SemanticsActions.RequestFocus)
        searchField.performTextInput("sky")
        val _ = composeRule.onNodeWithTag("panel_increment_btn").performClick()
        val _ = composeRule.onNodeWithTag("panel_increment_btn").performClick()
        composeRule.waitForIdle()

        val _ = searchField.assertIsFocused()
        assertEquals("sky", query)
        assertEquals(2, observedCounter)

        // Enable compactHeightScrollAdaptive and shrink height to trigger unified scroll unpinning.
        composeRule.runOnUiThread {
            adaptiveEnabled = true
            panelHeightDp = 160.dp
        }
        composeRule.waitForIdle()

        val _ = searchField.assertIsFocused()
        assertEquals(2, observedCounter)
        val _ = composeRule.onNodeWithTag("panel_increment_btn").assertTextContains("Count: 2")

        // Expand back out of compact height and disable adaptive flag.
        composeRule.runOnUiThread {
            panelHeightDp = 520.dp
            adaptiveEnabled = false
        }
        composeRule.waitForIdle()

        val _ = searchField.assertIsFocused()
        assertEquals(2, observedCounter)
        val _ = composeRule.onNodeWithTag("panel_increment_btn").assertTextContains("Count: 2")
    }

    @Test
    fun compactChromeAdaptiveListRetainsFocusAndPerItemStateAcrossUnifiedScrollToggle() {
        var unifiedScroll by mutableStateOf(false)
        var itemQuery by mutableStateOf("")
        var headerCountObserved = 0
        var itemCountObserved = 0
        var footerCountObserved = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val outerScroll = rememberScrollState()
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                    Column(
                        modifier = Modifier
                            .size(width = 360.dp, height = 420.dp)
                            .then(if (unifiedScroll) Modifier.verticalScroll(outerScroll) else Modifier),
                    ) {
                        CompactChromeAdaptiveList(
                            items = listOf("alpha", "beta"),
                            key = { it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (unifiedScroll) Modifier else Modifier.height(360.dp)),
                            headerSlots = listOf(
                                CompactChromeAdaptiveListSlot(key = "hdr") {
                                    var headerCount by remember { mutableIntStateOf(0) }
                                    headerCountObserved = headerCount
                                    ThemedButton(
                                        onClick = { headerCount++ },
                                        modifier = Modifier.testTag("adaptive_list_header_btn"),
                                    ) {
                                        Text("Header: $headerCount")
                                    }
                                },
                            ),
                            footerSlots = listOf(
                                CompactChromeAdaptiveListSlot(key = "ftr") {
                                    var footerCount by remember { mutableIntStateOf(0) }
                                    footerCountObserved = footerCount
                                    ThemedButton(
                                        onClick = { footerCount++ },
                                        modifier = Modifier.testTag("adaptive_list_footer_btn"),
                                    ) {
                                        Text("Footer: $footerCount")
                                    }
                                },
                            ),
                        ) { entry ->
                            var itemCount by remember { mutableIntStateOf(0) }
                            if (entry == "alpha") {
                                itemCountObserved = itemCount
                            }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (entry == "alpha") {
                                    ThemedSearchTextField(
                                        value = itemQuery,
                                        onValueChange = { itemQuery = it },
                                        accessibilityLabel = "Alpha note",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("adaptive_list_alpha_input"),
                                    )
                                }
                                ThemedButton(
                                    onClick = { itemCount++ },
                                    modifier = Modifier.testTag("adaptive_list_btn_$entry"),
                                ) {
                                    Text("$entry: $itemCount")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("adaptive_list_alpha_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        input.performTextInput("pinned")
        val _ = composeRule.onNodeWithTag("adaptive_list_header_btn").performClick()
        val _ = composeRule.onNodeWithTag("adaptive_list_btn_alpha").performClick()
        val _ = composeRule.onNodeWithTag("adaptive_list_btn_alpha").performClick()
        val _ = composeRule.onNodeWithTag("adaptive_list_footer_btn").performClick()
        composeRule.waitForIdle()

        val _ = input.assertIsFocused()
        assertEquals(1, headerCountObserved)
        assertEquals(2, itemCountObserved)
        assertEquals(1, footerCountObserved)

        // Toggle into unified scroll (Column) and verify focus + all slot states survive.
        composeRule.runOnUiThread { unifiedScroll = true }
        composeRule.waitForIdle()

        val _ = input.assertIsFocused()
        assertEquals("pinned", itemQuery)
        assertEquals(1, headerCountObserved)
        assertEquals(2, itemCountObserved)
        assertEquals(1, footerCountObserved)

        // Toggle back to pinned LazyColumn and verify state & focus remain intact.
        composeRule.runOnUiThread { unifiedScroll = false }
        composeRule.waitForIdle()

        val _ = input.assertIsFocused()
        assertEquals(1, headerCountObserved)
        assertEquals(2, itemCountObserved)
        assertEquals(1, footerCountObserved)
    }

    @Test
    fun compactChromeAdaptiveGridRetainsFocusAndCellStateAcrossUnifiedScrollToggle() {
        var unifiedScroll by mutableStateOf(false)
        var cellQuery by mutableStateOf("")
        var headerCountObserved = 0
        var cellCountObserved = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val outerScroll = rememberScrollState()
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                    Column(
                        modifier = Modifier
                            .size(width = 360.dp, height = 420.dp)
                            .then(if (unifiedScroll) Modifier.verticalScroll(outerScroll) else Modifier),
                    ) {
                        CompactChromeAdaptiveGrid(
                            sections = listOf(
                                CompactChromeAdaptiveGridSection(
                                    id = "gestures",
                                    items = listOf("wave", "bow"),
                                    key = { it },
                                    header = {
                                        var hdrCount by remember { mutableIntStateOf(0) }
                                        headerCountObserved = hdrCount
                                        ThemedButton(
                                            onClick = { hdrCount++ },
                                            modifier = Modifier.testTag("adaptive_grid_header_btn"),
                                        ) {
                                            Text("GridHdr: $hdrCount")
                                        }
                                    },
                                ),
                            ),
                            minCellSize = 140.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (unifiedScroll) Modifier else Modifier.height(360.dp)),
                        ) { entry ->
                            var cellCount by remember { mutableIntStateOf(0) }
                            if (entry == "wave") {
                                cellCountObserved = cellCount
                            }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (entry == "wave") {
                                    ThemedSearchTextField(
                                        value = cellQuery,
                                        onValueChange = { cellQuery = it },
                                        accessibilityLabel = "Wave alias",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("adaptive_grid_wave_input"),
                                    )
                                }
                                ThemedButton(
                                    onClick = { cellCount++ },
                                    modifier = Modifier.testTag("adaptive_grid_btn_$entry"),
                                ) {
                                    Text("$entry: $cellCount")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("adaptive_grid_wave_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        input.performTextInput("hello")
        val _ = composeRule.onNodeWithTag("adaptive_grid_header_btn").performClick()
        val _ = composeRule.onNodeWithTag("adaptive_grid_btn_wave").performClick()
        val _ = composeRule.onNodeWithTag("adaptive_grid_btn_wave").performClick()
        composeRule.waitForIdle()

        val _ = input.assertIsFocused()
        assertEquals(1, headerCountObserved)
        assertEquals(2, cellCountObserved)

        composeRule.runOnUiThread { unifiedScroll = true }
        composeRule.waitForIdle()

        val _ = input.assertIsFocused()
        val _ = composeRule.onNodeWithTag("adaptive_grid_btn_wave").assertIsDisplayed()
        assertEquals("hello", cellQuery)
        assertEquals(1, headerCountObserved)
        assertEquals(2, cellCountObserved)

        composeRule.runOnUiThread { unifiedScroll = false }
        composeRule.waitForIdle()

        val _ = input.assertIsFocused()
        assertEquals(1, headerCountObserved)
        assertEquals(2, cellCountObserved)
    }
}
