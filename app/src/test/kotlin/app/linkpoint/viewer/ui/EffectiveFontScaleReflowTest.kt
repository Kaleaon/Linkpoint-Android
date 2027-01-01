package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LARGE_TYPE_FONT_SCALE_FLOOR
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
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
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.shouldStackInlineTranscriptSearchControls
import app.linkpoint.viewer.ui.components.shouldUseFourColumnMetricStrip
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral unit and Compose Robolectric tests verifying that in-app Large Type at Android 1.0x
 * font scale activates responsive layout guards and HUD geometry scaling via
 * [currentEffectiveFontScale], while preserving default 1.0x layouts and OS >= 1.35x scaling.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class EffectiveFontScaleReflowTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

        // DesktopChrome resolveDesktopTaskbarWidthCaps (+21.dp camHudReserve at 1.35f floor, +30.dp at 1.5f)
        val capsDefault1x = resolveDesktopTaskbarWidthCaps(
            taskbarWidth = 1024.dp,
            fontScale = effectiveFontScale(fontScale = 1.0f, largeTypeEnabled = false),
        )
        val capsLargeType1x = resolveDesktopTaskbarWidthCaps(
            taskbarWidth = 1024.dp,
            fontScale = effectiveFontScale(fontScale = 1.0f, largeTypeEnabled = true),
        )
        val capsOs15x = resolveDesktopTaskbarWidthCaps(
            taskbarWidth = 1024.dp,
            fontScale = effectiveFontScale(fontScale = 1.5f, largeTypeEnabled = false),
        )
        assertEquals(21f, (capsDefault1x.dockMaxWidth - capsLargeType1x.dockMaxWidth).value, 0.01f)
        assertEquals(30f, (capsDefault1x.dockMaxWidth - capsOs15x.dockMaxWidth).value, 0.01f)

        // PipBoyInventoryTerminal shouldUseTwoRowPipBoyCommandBar (1.35f threshold on wide >= 680.dp)
        assertTrue(
            shouldUseTwoRowPipBoyCommandBar(
                maxWidth = 600.dp,
                fontScale = effectiveFontScale(fontScale = 1.0f, largeTypeEnabled = false),
            ),
        )
        assertFalse(
            shouldUseTwoRowPipBoyCommandBar(
                maxWidth = 680.dp,
                fontScale = effectiveFontScale(fontScale = 1.0f, largeTypeEnabled = false),
            ),
        )
        assertTrue(
            shouldUseTwoRowPipBoyCommandBar(
                maxWidth = 680.dp,
                fontScale = effectiveFontScale(fontScale = 1.0f, largeTypeEnabled = true),
            ),
        )
        assertTrue(
            shouldUseTwoRowPipBoyCommandBar(
                maxWidth = 680.dp,
                fontScale = effectiveFontScale(fontScale = 1.5f, largeTypeEnabled = false),
            ),
        )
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

    @Composable
    private fun makeDesktopShellState(
        host: app.linkpoint.viewer.ViewerHost,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 2,500",
        isWide = true,
        isCompactHeight = false,
        snack = SnackbarHostState(),
        host = host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        telemetry = ShellTelemetrySummary(
            fps = 60,
            simStatus = "SIM OK",
            regionName = "Ahern",
            regionMaturity = "G",
            connectionState = ConnectionState.CONNECTED,
        ),
        desktopChrome = DesktopChromeState(
            enabled = true,
            floaters = defaultDesktopFloaters(),
            clockText = "14:25",
        ),
        splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
    )

    @Test
    fun cacheSettingsSection_stacksActionBarUnderLargeTypeAt1xAndOs15x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var osFontScale by mutableFloatStateOf(1.0f)
        var largeTypeEnabled by mutableStateOf(false)

        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CACHE, "prefs")

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = osFontScale),
                    LocalReduceMotionPreference provides true,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        largeTypeEnabled = largeTypeEnabled,
                    ) {
                        Box(modifier = Modifier.size(560.dp, 760.dp)) {
                            CacheScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.lastCacheOverviewRefreshJob?.isCompleted == true
            }
            composeRule.waitForIdle()

            // 1.0x default: input and Apply button stay on the same row.
            val inputDefault = composeRule.onNodeWithTag("settings_cache_limit_input")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val applyDefault = composeRule.onNodeWithTag("settings_cache_limit_apply")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected cache limit Apply button to remain inline at 1.0x default (input=$inputDefault, apply=$applyDefault)",
                applyDefault.top < inputDefault.bottom,
            )

            // 1.0x + Large Type: compact action bar stacks Apply below the input field.
            composeRule.runOnUiThread {
                osFontScale = 1.0f
                largeTypeEnabled = true
            }
            composeRule.waitForIdle()
            val inputLargeType = composeRule.onNodeWithTag("settings_cache_limit_input")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val applyLargeType = composeRule.onNodeWithTag("settings_cache_limit_apply")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected cache limit Apply button to stack below input under Large Type at 1.0x (input=$inputLargeType, apply=$applyLargeType)",
                applyLargeType.top >= inputLargeType.bottom - 1.dp,
            )

            // 1.5x OS scale: compact action bar also stacks Apply below the input field.
            composeRule.runOnUiThread {
                osFontScale = 1.5f
                largeTypeEnabled = false
            }
            composeRule.waitForIdle()
            val inputOs15x = composeRule.onNodeWithTag("settings_cache_limit_input")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val applyOs15x = composeRule.onNodeWithTag("settings_cache_limit_apply")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected cache limit Apply button to stack below input at 1.5x OS scale (input=$inputOs15x, apply=$applyOs15x)",
                applyOs15x.top >= inputOs15x.bottom - 1.dp,
            )
        } finally {
            host.subViews.reset()
        }
    }

    @Test
    fun desktopCameraHud_expandsWithIntrinsicSizeMaxUnderLargeTypeAt1xAndOs15x() {
        var osFontScale by mutableFloatStateOf(1.0f)
        var largeTypeEnabled by mutableStateOf(false)
        var minHudWidth = 0.dp
        val viewportWidth = 840.dp
        val viewportHeight = 480.dp
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
        val dockedTrailingClearance = HUD_DOCKED_SIDE_DRAWER_WIDTH + HUD_DOCKED_SIDE_DRAWER_MARGIN + HUD_SLOT_HORIZONTAL_GUTTER
        val clusterWidth = 174.dp
        val clusterHeight = 160.dp
        val placement = computeDesktopCameraHudPlacement(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            trailingDrawerClearance = dockedTrailingClearance,
            bottomEndClusterVisible = true,
            measuredBottomEndClusterHeight = clusterHeight,
            fallbackBottomEndClusterHeight = clusterHeight,
            measuredBottomEndClusterWidth = clusterWidth,
            fallbackBottomEndClusterWidth = clusterWidth,
        )
        val maxHudWidth = placement.maxPanelWidthDp

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = osFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.POLISHED,
                    largeTypeEnabled = largeTypeEnabled,
                ) {
                    minHudWidth = resolveDesktopCameraHudMinWidth(LocalLinkpointLook.current.densityTokens.listSpacing)
                    Box(modifier = Modifier.size(viewportWidth, viewportHeight)) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                            maxWidthDp = maxHudWidth,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val widthDefault = composeRule.onNodeWithTag("desktop_camera_hud")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertEquals(
            "Expected DesktopCameraHud to stay at fixed minHudWidth at 1.0x default",
            minHudWidth.value,
            widthDefault.value,
            1.5f,
        )

        composeRule.runOnIdle {
            osFontScale = 1.0f
            largeTypeEnabled = true
        }
        composeRule.waitForIdle()
        val widthLargeType = composeRule.onNodeWithTag("desktop_camera_hud")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected DesktopCameraHud to expand beyond default width ($widthDefault) and stay <= $maxHudWidth under Large Type at 1.0x, got $widthLargeType",
            widthLargeType >= minHudWidth && widthLargeType > widthDefault && widthLargeType <= maxHudWidth + 1.dp,
        )

        composeRule.runOnIdle {
            osFontScale = 1.5f
            largeTypeEnabled = false
        }
        composeRule.waitForIdle()
        val widthOs15x = composeRule.onNodeWithTag("desktop_camera_hud")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected DesktopCameraHud to expand beyond default width ($widthDefault) and stay <= $maxHudWidth at 1.5x OS scale, got $widthOs15x",
            widthOs15x >= minHudWidth && widthOs15x > widthDefault && widthOs15x <= maxHudWidth + 1.dp,
        )

        composeRule.runOnIdle {
            osFontScale = 2.0f
            largeTypeEnabled = true
        }
        composeRule.waitForIdle()
        val widthOs20xLargeType = composeRule.onNodeWithTag("desktop_camera_hud")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected DesktopCameraHud at 2.0x + Large Type ($widthOs20xLargeType) to stay capped at <= $maxHudWidth",
            widthOs20xLargeType <= maxHudWidth + 1.dp,
        )
        val gridButtonTags = listOf(
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
        )
        for (tag in gridButtonTags) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Expected $tag width >= 48dp at 2.0x + Large Type, got ${bounds.width}", bounds.width >= 47.5.dp)
            assertTrue("Expected $tag height >= 48dp at 2.0x + Large Type, got ${bounds.height}", bounds.height >= 47.5.dp)
        }
        val panelRect = placement.panelBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            panelWidthDp = widthOs20xLargeType,
        )
        val clusterRight = (viewportWidth - dockedTrailingClearance).value
        val clusterRect = HudRect(
            left = clusterRight - clusterWidth.value,
            top = (viewportHeight - hudBottomClearance - clusterHeight).value,
            right = clusterRight,
            bottom = (viewportHeight - hudBottomClearance).value,
        )
        assertFalse(
            "Expected DesktopCameraHud at 2.0x + Large Type not to overlap bottom-end cluster: panel=$panelRect cluster=$clusterRect",
            panelRect.overlaps(clusterRect),
        )
    }

    @Test
    fun desktopChromeTaskbar_reservesExtraCamHudWidthUnderLargeTypeAt1xAndOs15x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var osFontScale by mutableFloatStateOf(1.0f)
        var largeTypeEnabled by mutableStateOf(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = osFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = largeTypeEnabled,
                ) {
                    Box(modifier = Modifier.size(width = 720.dp, height = 120.dp)) {
                        DesktopTaskbar(state = makeDesktopShellState(host))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockDefaultWidth = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width

        composeRule.runOnIdle {
            osFontScale = 1.0f
            largeTypeEnabled = true
        }
        composeRule.waitForIdle()
        val dockLargeTypeWidth = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertEquals(
            "Expected DesktopTaskbar dock cap to shrink by 21.dp for +21.dp camHudReserve under Large Type at 1.0x " +
                "(default=$dockDefaultWidth, largeType=$dockLargeTypeWidth)",
            21f,
            (dockDefaultWidth - dockLargeTypeWidth).value,
            1.5f,
        )

        composeRule.runOnIdle {
            osFontScale = 1.5f
            largeTypeEnabled = false
        }
        composeRule.waitForIdle()
        val dockOs15xWidth = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertEquals(
            "Expected DesktopTaskbar dock cap to shrink by 30.dp for +30.dp camHudReserve at 1.5x OS scale " +
                "(default=$dockDefaultWidth, os15x=$dockOs15xWidth)",
            30f,
            (dockDefaultWidth - dockOs15xWidth).value,
            1.5f,
        )
    }

    @Test
    fun floaterWindowFrame_enforcesMinTouchTargetButtonHeightUnderLargeTypeAt1xAndOs15x() {
        var osFontScale by mutableFloatStateOf(1.0f)
        var largeTypeEnabled by mutableStateOf(false)
        var minTouchTarget = 48.dp

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = osFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = largeTypeEnabled,
                ) {
                    minTouchTarget = LocalLinkpointLook.current.densityTokens.minTouchTarget
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "eff_font_test",
                            title = "Chat",
                            rect = LpRect(40, 40, 380, 300),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text("Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val buttonTags = listOf(
            "floater_shade_eff_font_test",
            "floater_minimise_eff_font_test",
            "floater_close_eff_font_test",
        )
        val defaultCloseHeight = composeRule.onNodeWithTag("floater_close_eff_font_test")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected floater caption button height (>= $minTouchTarget) at 1.0x default, got $defaultCloseHeight",
            defaultCloseHeight >= minTouchTarget,
        )

        composeRule.runOnIdle {
            osFontScale = 1.0f
            largeTypeEnabled = true
        }
        composeRule.waitForIdle()
        for (tag in buttonTags) {
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(minTouchTarget)
        }

        composeRule.runOnIdle {
            osFontScale = 1.5f
            largeTypeEnabled = false
        }
        composeRule.waitForIdle()
        for (tag in buttonTags) {
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(minTouchTarget)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    fun pipBoyInventoryTerminal_switchesToTwoRowCommandBarUnderLargeTypeAt1xAndOs15x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val sampleInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(
                    id = rootId,
                    parentId = UUID(0L, 0L),
                    name = "My Inventory",
                    typeDefault = 8,
                    version = 1,
                ),
            ),
        )
        var osFontScale by mutableFloatStateOf(1.0f)
        var largeTypeEnabled by mutableStateOf(false)

        try {
            setSessionInventory(host.session, sampleInventory)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = osFontScale),
                    LocalReduceMotionPreference provides true,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.PIP_BOY,
                        largeTypeEnabled = largeTypeEnabled,
                    ) {
                        Box(modifier = Modifier.size(680.dp, 760.dp)) {
                            InventoryScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // 1.0x default at 680.dp (>= 680.dp): single-row command bar omits the second-row actions container.
            composeRule.onNodeWithTag("inventory_pipboy_breadcrumb").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_pipboy_command_actions").assertDoesNotExist()

            // 1.0x + Large Type: two-row command bar stacks actions below breadcrumb.
            composeRule.runOnIdle {
                osFontScale = 1.0f
                largeTypeEnabled = true
            }
            composeRule.waitForIdle()
            val breadcrumbLargeType = composeRule.onNodeWithTag("inventory_pipboy_breadcrumb")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val actionsLargeType = composeRule.onNodeWithTag("inventory_pipboy_command_actions")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Pip-Boy command actions to stack below breadcrumb under Large Type at 1.0x " +
                    "(breadcrumb=$breadcrumbLargeType, actions=$actionsLargeType)",
                actionsLargeType.top >= breadcrumbLargeType.bottom - 1.dp,
            )

            // 1.5x OS scale: two-row command bar also stacks actions below breadcrumb.
            composeRule.runOnIdle {
                osFontScale = 1.5f
                largeTypeEnabled = false
            }
            composeRule.waitForIdle()
            val breadcrumbOs15x = composeRule.onNodeWithTag("inventory_pipboy_breadcrumb")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val actionsOs15x = composeRule.onNodeWithTag("inventory_pipboy_command_actions")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Pip-Boy command actions to stack below breadcrumb at 1.5x OS scale " +
                    "(breadcrumb=$breadcrumbOs15x, actions=$actionsOs15x)",
                actionsOs15x.top >= breadcrumbOs15x.bottom - 1.dp,
            )
        } finally {
            setSessionInventory(host.session, InventoryState())
            host.subViews.reset()
        }
    }
}
