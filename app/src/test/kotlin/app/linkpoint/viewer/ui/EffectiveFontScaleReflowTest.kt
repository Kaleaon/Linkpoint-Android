package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LARGE_TYPE_FONT_SCALE_FLOOR
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveComposerInputBar
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveCoordinateInputGroup
import app.linkpoint.viewer.ui.components.AdaptiveHeaderActionBar
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.shouldStackInlineTranscriptSearchControls
import app.linkpoint.viewer.ui.components.shouldUseFourColumnMetricStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral unit and Compose Robolectric tests verifying that in-app Large Type at Android 1.0x
 * font scale activates responsive layout guards and HUD geometry scaling via
 * [currentEffectiveFontScale], while preserving default 1.0x layouts and OS >= 1.35x scaling.
 */
@RunWith(RobolectricTestRunner::class)
class EffectiveFontScaleReflowTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pureBreakpoints_activateUnderLargeTypeAt1xAndPreserveDefaultAndOs15x() {
        // AdaptiveActionBarPrimitives.isCompactActionBarSpace (1.3f threshold)
        assertFalse(isCompactActionBarSpace(maxWidth = 480.dp, fontScale = 1.0f, largeTypeEnabled = false))
        assertTrue(isCompactActionBarSpace(maxWidth = 480.dp, fontScale = 1.0f, largeTypeEnabled = true))
        assertTrue(isCompactActionBarSpace(maxWidth = 480.dp, fontScale = 1.5f, largeTypeEnabled = false))
        assertTrue(isCompactActionBarSpace(maxWidth = 480.dp, fontScale = 1.5f, largeTypeEnabled = true))

        // DestinationScreens TransactionsHeroCard shouldUseFourColumnMetricStrip (1.3f threshold)
        assertTrue(shouldUseFourColumnMetricStrip(maxWidth = 720.dp, fontScale = 1.0f, largeTypeEnabled = false))
        assertFalse(shouldUseFourColumnMetricStrip(maxWidth = 720.dp, fontScale = 1.0f, largeTypeEnabled = true))
        assertFalse(shouldUseFourColumnMetricStrip(maxWidth = 720.dp, fontScale = 1.5f, largeTypeEnabled = false))
        assertFalse(shouldUseFourColumnMetricStrip(maxWidth = 720.dp, fontScale = 1.5f, largeTypeEnabled = true))

        // TranscriptSearch shouldStackInlineTranscriptSearchControls (1.3f threshold)
        assertFalse(shouldStackInlineTranscriptSearchControls(maxWidth = 480.dp, fontScale = 1.0f, largeTypeEnabled = false))
        assertTrue(shouldStackInlineTranscriptSearchControls(maxWidth = 480.dp, fontScale = 1.0f, largeTypeEnabled = true))
        assertTrue(shouldStackInlineTranscriptSearchControls(maxWidth = 480.dp, fontScale = 1.5f, largeTypeEnabled = false))

        // GridSearchScreen shouldStackGridSearchControls (1.3f threshold)
        assertFalse(shouldStackGridSearchControls(measuredWidthDp = 560.dp, fontScale = 1.0f, supportsAdvancedFilters = true, largeTypeEnabled = false))
        assertTrue(shouldStackGridSearchControls(measuredWidthDp = 560.dp, fontScale = 1.0f, supportsAdvancedFilters = true, largeTypeEnabled = true))
        assertTrue(shouldStackGridSearchControls(measuredWidthDp = 560.dp, fontScale = 1.5f, supportsAdvancedFilters = true, largeTypeEnabled = false))

        // LslScriptEditorDialog shouldStackLslFindRow / shouldStackLslReplaceRow (1.15f threshold)
        assertFalse(shouldStackLslFindRow(innerWidth = 600.dp, fontScale = 1.0f, largeTypeEnabled = false))
        assertTrue(shouldStackLslFindRow(innerWidth = 600.dp, fontScale = 1.0f, largeTypeEnabled = true))
        assertFalse(shouldStackLslReplaceRow(innerWidth = 600.dp, fontScale = 1.0f, largeTypeEnabled = false))
        assertTrue(shouldStackLslReplaceRow(innerWidth = 600.dp, fontScale = 1.0f, largeTypeEnabled = true))

        // MapScreen shouldStackMapDestinationBar (1.3f threshold)
        assertFalse(shouldStackMapDestinationBar(maxWidth = 520.dp, fontScale = 1.0f, largeTypeEnabled = false))
        assertTrue(shouldStackMapDestinationBar(maxWidth = 520.dp, fontScale = 1.0f, largeTypeEnabled = true))
        assertTrue(shouldStackMapDestinationBar(maxWidth = 520.dp, fontScale = 1.5f, largeTypeEnabled = false))

        // PlacesDrawer shouldUseCompactQuickTeleportIconButton (1.3f threshold)
        assertFalse(shouldUseCompactQuickTeleportIconButton(isCompactBar = true, fontScale = 1.0f, largeTypeEnabled = false))
        assertTrue(shouldUseCompactQuickTeleportIconButton(isCompactBar = true, fontScale = 1.0f, largeTypeEnabled = true))
        assertFalse(shouldUseCompactQuickTeleportIconButton(isCompactBar = false, fontScale = 1.0f, largeTypeEnabled = true))
        assertTrue(shouldUseCompactQuickTeleportIconButton(isCompactBar = true, fontScale = 1.5f, largeTypeEnabled = false))

        // WorldToolsMenuSheet resolveWorldToolsGridColumns (1.15f threshold -> 3 cols to 2 cols)
        assertEquals(3, resolveWorldToolsGridColumns(availableWidthDp = 420.dp, fontScale = 1.0f, largeTypeEnabled = false))
        assertEquals(2, resolveWorldToolsGridColumns(availableWidthDp = 420.dp, fontScale = 1.0f, largeTypeEnabled = true))
        assertEquals(2, resolveWorldToolsGridColumns(availableWidthDp = 420.dp, fontScale = 1.5f, largeTypeEnabled = false))
    }

    @Test
    fun worldHudGeometryAndMinimapHeader_applyLargeTypeFloorAt1xAndPreserveOs15x() {
        // WorldMinimapOverlay: at 200.dp container width, 2 buttons (96.dp) + 16.dp padding -> 88.dp remaining.
        // At 1.0x (required 80.dp) it fits on one row; with Large Type (required 80 * 1.35 = 108.dp) it stacks.
        assertFalse(shouldStackMinimapHeader(containerWidthDp = 200.dp, fontScale = 1.0f, buttonCount = 2, largeTypeEnabled = false))
        assertTrue(shouldStackMinimapHeader(containerWidthDp = 200.dp, fontScale = 1.0f, buttonCount = 2, largeTypeEnabled = true))
        assertTrue(shouldStackMinimapHeader(containerWidthDp = 200.dp, fontScale = 1.5f, buttonCount = 2, largeTypeEnabled = false))

        // WorldRadialPieMenu: Large Type at 1.0x scales identically to 1.35f, while OS 1.5x stays at 1.5x.
        val default1x = computeRadialPieGeometry(viewportWidthDp = 480f, viewportHeightDp = 900f, fontScale = 1.0f, largeTypeEnabled = false)
        val largeType1x = computeRadialPieGeometry(viewportWidthDp = 480f, viewportHeightDp = 900f, fontScale = 1.0f, largeTypeEnabled = true)
        val os135x = computeRadialPieGeometry(viewportWidthDp = 480f, viewportHeightDp = 900f, fontScale = LARGE_TYPE_FONT_SCALE_FLOOR, largeTypeEnabled = false)
        val os15x = computeRadialPieGeometry(viewportWidthDp = 480f, viewportHeightDp = 900f, fontScale = 1.5f, largeTypeEnabled = false)
        val os15xLargeType = computeRadialPieGeometry(viewportWidthDp = 480f, viewportHeightDp = 900f, fontScale = 1.5f, largeTypeEnabled = true)

        assertTrue(
            "Expected Large Type at 1.0x (${largeType1x.outerRadiusDp}) to scale above default 1.0x (${default1x.outerRadiusDp})",
            largeType1x.outerRadiusDp > default1x.outerRadiusDp,
        )
        assertEquals(os135x, largeType1x)
        assertEquals(os15x, os15xLargeType)
        assertTrue(
            "Expected OS 1.5x (${os15x.outerRadiusDp}) to scale above Large Type 1.35x (${largeType1x.outerRadiusDp})",
            os15x.outerRadiusDp > largeType1x.outerRadiusDp,
        )
    }

    @Test
    fun currentEffectiveFontScale_readsThemeLargeTypeAndPreservesHigherOsScaleWithoutMutatingLocalDensity() {
        var defaultScale = 0f
        var defaultRawDensityScale = 0f
        var largeTypeScale = 0f
        var largeTypeRawDensityScale = 0f
        var os15xWithLargeType = 0f

        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = base.density, fontScale = 1.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), largeTypeEnabled = false) {
                    defaultScale = currentEffectiveFontScale()
                    defaultRawDensityScale = LocalDensity.current.fontScale
                }
                LinkpointTheme(palette = Palettes.ALL.first(), largeTypeEnabled = true) {
                    largeTypeScale = currentEffectiveFontScale()
                    largeTypeRawDensityScale = LocalDensity.current.fontScale
                    CompositionLocalProvider(
                        LocalDensity provides Density(density = base.density, fontScale = 1.5f),
                    ) {
                        os15xWithLargeType = currentEffectiveFontScale()
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(1.0f, defaultScale, 0.001f)
        assertEquals(1.0f, defaultRawDensityScale, 0.001f)
        assertEquals(LARGE_TYPE_FONT_SCALE_FLOOR, largeTypeScale, 0.001f)
        assertEquals(1.0f, largeTypeRawDensityScale, 0.001f)
        assertEquals(1.5f, os15xWithLargeType, 0.001f)
        assertEquals(effectiveFontScale(1.0f, true), largeTypeScale, 0.001f)
    }

    @Test
    fun adaptiveActionBarPrimitives_activateCompactReflowUnderLargeTypeAt1x() {
        var composerCompactOff: Boolean? = null
        var composerCompactOn: Boolean? = null

        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = base.density, fontScale = 1.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), largeTypeEnabled = false) {
                    Box(modifier = Modifier.width(480.dp)) {
                        AdaptiveHeaderActionBar(
                            title = { Text("Header Off") },
                            secondaryActions = listOf(
                                AdaptiveActionItem(label = "Secondary", onClick = {}, testTag = "header_sec_off"),
                            ),
                            overflowButtonTestTag = "header_overflow_off",
                        )
                    }
                    Box(modifier = Modifier.width(480.dp)) {
                        AdaptiveComposerInputBar(
                            input = { isCompact ->
                                composerCompactOff = isCompact
                                Text("Input")
                            },
                            primarySubmit = { Text("Send") },
                        )
                    }
                }
                LinkpointTheme(palette = Palettes.ALL.first(), largeTypeEnabled = true) {
                    Box(modifier = Modifier.width(480.dp)) {
                        AdaptiveHeaderActionBar(
                            title = { Text("Header On") },
                            secondaryActions = listOf(
                                AdaptiveActionItem(label = "Secondary", onClick = {}, testTag = "header_sec_on"),
                            ),
                            overflowButtonTestTag = "header_overflow_on",
                        )
                    }
                    Box(modifier = Modifier.width(480.dp)) {
                        AdaptiveComposerInputBar(
                            input = { isCompact ->
                                composerCompactOn = isCompact
                                Text("Input")
                            },
                            primarySubmit = { Text("Send") },
                        )
                    }
                    Box(modifier = Modifier.width(480.dp)) {
                        AdaptiveCardActionBar(
                            actions = listOf(
                                AdaptiveCardButtonAction(label = "First", onClick = {}, testTag = "card_btn_1"),
                                AdaptiveCardButtonAction(label = "Second", onClick = {}, testTag = "card_btn_2"),
                            ),
                            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                        )
                    }
                    Box(modifier = Modifier.width(480.dp)) {
                        AdaptiveContentActionRow(
                            content = { Text("Row Title", modifier = Modifier.testTag("content_row_title")) },
                            actions = { Text("Action", modifier = Modifier.testTag("content_row_action")) },
                        )
                    }
                    Box(modifier = Modifier.width(480.dp)) {
                        AdaptiveCoordinateInputGroup(
                            xField = { m -> Text("X", modifier = m.testTag("coord_x")) },
                            yField = { m -> Text("Y", modifier = m.testTag("coord_y")) },
                            zField = { m -> Text("Z", modifier = m.testTag("coord_z")) },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Header action bar: inline when Large Type is off, collapsed to overflow when Large Type is on.
        composeRule.onNodeWithTag("header_sec_off", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("header_overflow_off", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("header_sec_on", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("header_overflow_on", useUnmergedTree = true).assertIsDisplayed()

        // Composer input bar: non-compact when off, compact when on.
        assertEquals(false, composerCompactOff)
        assertEquals(true, composerCompactOn)

        // Card action bar (STACKED_ROWS): full-width stacked vertically under Large Type.
        val btn1Bounds = composeRule.onNodeWithTag("card_btn_1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val btn2Bounds = composeRule.onNodeWithTag("card_btn_2", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Expected card_btn_2 to stack below card_btn_1 under Large Type", btn2Bounds.top >= btn1Bounds.bottom - 1f)

        // Content action row: action stacks below title under Large Type.
        val titleBounds = composeRule.onNodeWithTag("content_row_title", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val actionBounds = composeRule.onNodeWithTag("content_row_action", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Expected content_row_action to stack below content_row_title under Large Type", actionBounds.top >= titleBounds.bottom - 1f)

        // Coordinate input group: Z stacks below X under Large Type.
        val xBounds = composeRule.onNodeWithTag("coord_x", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val zBounds = composeRule.onNodeWithTag("coord_z", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Expected coord_z to stack below coord_x under Large Type", zBounds.top >= xBounds.bottom - 1f)
    }

    @Test
    fun transcriptSearchAndMapDestinationBar_stackControlsUnderLargeTypeAt1x() {
        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = base.density, fontScale = 1.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), largeTypeEnabled = true) {
                    Box(modifier = Modifier.width(480.dp)) {
                        InlineTranscriptSearchBar(
                            visible = true,
                            query = "hello",
                            onQueryChange = {},
                            activeMatchIndex = 0,
                            totalMatches = 2,
                            onPrevious = {},
                            onNext = {},
                            onClose = {},
                            worldInput = WorldInputController(),
                            testTagPrefix = "large_type_chat",
                        )
                    }
                    Box(modifier = Modifier.width(480.dp)) {
                        MapDestinationBar(
                            destination = "Sandbox",
                            onDestinationChange = {},
                            parsedDestination = null,
                            destinationError = null,
                            isConnected = true,
                            isSearching = false,
                            onCopySlurl = {},
                            onFind = {},
                            onTeleport = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val searchInputBounds = composeRule.onNodeWithTag("large_type_chat_search_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val searchNextBounds = composeRule.onNodeWithTag("large_type_chat_search_next", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "Expected InlineTranscriptSearchBar controls to stack below input under Large Type",
            searchNextBounds.top >= searchInputBounds.bottom - 1f,
        )

        val mapInputBounds = composeRule.onNodeWithTag("map_destination_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val mapGoBounds = composeRule.onNodeWithTag("map_teleport_button", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "Expected MapDestinationBar actions to stack below input under Large Type",
            mapGoBounds.top >= mapInputBounds.bottom - 1f,
        )
    }
}
