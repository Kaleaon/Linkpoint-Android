package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalPanelSpineHeaderHeightReporter
import app.linkpoint.viewer.ui.components.PanelSpineContainer
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose regression tests for [WorldModalToolSheetHost],
 * [WorldModalToolSheet], and [ThemedToolPanel] LCARS spine reporter isolation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldModalToolSheetChromeContractRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
        val host = app.host
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        val inputModeManager = LocalInputModeManager.current
        val windowInfo = LocalWindowInfo.current
        val scope = rememberCoroutineScope()
        val hostWindowView = remember { View(app) }
        val backPreviewState = rememberPredictiveBackPreviewState()
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
        )
        val state = remember(renderer, host) {
            WorldScreenState(
                host = host,
                renderer = renderer,
                selection = renderer to status,
                engineHolder = arrayOf(renderer),
                composedRendererHolder = arrayOf(renderer),
                ctx = app,
                focusManager = focusManager,
                hostWindowView = hostWindowView,
                scope = scope,
                isActiveFlow = MutableStateFlow(true),
                xrManager = OpenXrSessionManager(context = app, displayRotationProvider = { 0 }),
                gyroViewfinder = HandheldGyroViewfinderController(context = app, displayRotationProvider = { 0 }),
                gyroController = GyroCameraController(context = app, displayRotationProvider = { 0 }),
                decoupledYawState = DecoupledYawAccumulator(0f),
                dragAndStylusState = WorldDragAndStylusState(),
                worldBackPreviewState = backPreviewState,
                selectedSnapshotFormatState = mutableStateOf(SnapshotFormat.JPEG),
                selectedSnapshotResolutionState = mutableStateOf(SnapshotResolution.NATIVE),
                compositionGuideModeState = mutableStateOf(CompositionGuideMode.OFF),
                showAspectFrameMaskState = mutableStateOf(false),
                customSnapshotSizeState = mutableStateOf(CustomSnapshotSize()),
                phototoolsCaptureModeState = mutableStateOf(PhototoolsCaptureMode.PHOTO),
                selectedVideoResolutionState = mutableStateOf(VideoResolution.HD_720P),
                selectedVideoAudioModeState = mutableStateOf(VideoAudioMode.WORLD_AUDIO),
                selectedReplayWindowSecondsState = mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS),
                dockedDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                lastNonPeekDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                initialIsActive = true,
                initialLifecycleResumed = true,
            )
        }
        state.owner = owner
        state.density = density
        state.inputModeManager = inputModeManager
        state.windowInfo = windowInfo
        return state
    }

    private fun createTestWorldHudMetrics(): WorldHudLayoutMetrics {
        val viewportWidth = 411.dp
        val viewportHeight = 891.dp
        val bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT)
        val dockedHostLayout = computeDockedToolHostLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = 56.dp,
        )
        val minimapClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = viewportWidth,
            viewportMaxHeightDp = viewportHeight,
            hudTopClearance = 56.dp,
            hudBottomClearance = 96.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 112.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 112.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = false,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
        )
        return WorldHudLayoutMetrics(
            maxWidth = viewportWidth,
            maxHeight = viewportHeight,
            isCompactPane = true,
            isCompactHeight = false,
            isTabletViewport = false,
            isNarrowActionStack = false,
            isCompactMinimap = true,
            isCompactChatBar = true,
            viewportMaxHeight = viewportHeight,
            joystickDiameter = 112.dp,
            dpadButtonSize = 48.dp,
            movementButtonSize = 48.dp,
            movementSpacing = 6.dp,
            topEssentialsChipMinHeight = 48.dp,
            topEssentialsSpacing = 6.dp,
            actionChipMinHeight = 48.dp,
            actionSpacing = 6.dp,
            chatBarMaxWidth = 380.dp,
            chatBarMinHeight = 48.dp,
            minimapScale = 1f,
            bottomSlots = bottomSlots,
            pick = null,
            banner = null,
            extraHudPadH = 0.dp,
            extraHudPadTop = 0.dp,
            extraHudPadBottom = 0.dp,
            dockedViewportHostActive = false,
            dockedHostLayout = dockedHostLayout,
            dockedTrailingDrawerActive = false,
            trailingDrawerClearance = 0.dp,
            topStartAvailableWidth = 360.dp,
            chatBarVisible = true,
            hudBottomClearance = 96.dp,
            bottomCenterClearance = 96.dp,
            anyBottomSheetExpanded = false,
            protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
            imeBottomInsetDp = 0.dp,
            minimapClearance = minimapClearance,
            resolved2dClusterPlacements = emptyMap(),
        )
    }

    private fun isCloseButtonMatcher(): SemanticsMatcher = hasAnyAncestor(hasTestTag("tool_panel_chrome_header")) and
        hasClickAction() and
        SemanticsMatcher("has close contentDescription") { node ->
            val descriptions = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            descriptions.any { it.contains("close", ignoreCase = true) }
        }

    @Test
    fun selfFramedWorldModalToolSheetsRenderSingleHeaderAndSingleCloseButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState

        composeRule.setContent {
            val metrics = remember { createTestWorldHudMetrics() }
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = CanonicalLayoutPacks.LCARS,
            ) {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                Box(modifier = Modifier.size(411.dp, 891.dp)) {
                    with(state) {
                        WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val selfFramedTools = listOf(
            ActiveWorldTool.RLVA_AUDIT,
            ActiveWorldTool.LOVENSE_CONTROL,
            ActiveWorldTool.LSL_BRIDGE,
            ActiveWorldTool.AVATAR_HEALTH,
            ActiveWorldTool.GESTURES,
            ActiveWorldTool.TARGET_PICKER,
        )

        for (tool in selfFramedTools) {
            composeRule.runOnIdle { state.activeTool = tool }
            composeRule.waitForIdle()

            val headers = composeRule
                .onAllNodesWithTag("tool_panel_chrome_header", useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertEquals(
                "Self-framed tool $tool must render exactly one tool_panel_chrome_header",
                1,
                headers.size,
            )

            val closeButtons = composeRule
                .onAllNodes(isCloseButtonMatcher(), useUnmergedTree = false)
                .fetchSemanticsNodes()
            assertEquals(
                "Self-framed tool $tool must render exactly one close button inside its header",
                1,
                closeButtons.size,
            )

            // Verify delegateHeaderFocus wired LocalPanelHeaderFocusRequester into the child header.
            val _ = composeRule.onNode(
                hasAnyAncestor(hasTestTag("tool_panel_chrome_header")) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.Focused),
                useUnmergedTree = true,
            ).assertIsDisplayed()

            // Clicking the single close button dismisses back to NONE.
            val _ = composeRule
                .onNode(isCloseButtonMatcher(), useUnmergedTree = false)
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            assertEquals(
                "Closing self-framed tool $tool must reset activeTool to NONE",
                ActiveWorldTool.NONE,
                state.activeTool,
            )
        }
    }

    @Test
    fun bodyOnlyToolsAndToolsMenuKeepTitledOuterHeaderAndSingleCloseButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState

        composeRule.setContent {
            val metrics = remember { createTestWorldHudMetrics() }
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = CanonicalLayoutPacks.LCARS,
            ) {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                Box(modifier = Modifier.size(411.dp, 891.dp)) {
                    with(state) {
                        WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val titledHostTools = listOf(
            ActiveWorldTool.TOOLS_MENU,
            ActiveWorldTool.VOICE_MIXER,
            ActiveWorldTool.COMBAT_STATUS,
            ActiveWorldTool.VENUE_PROFILE,
            ActiveWorldTool.PARCEL_BUDGET,
            ActiveWorldTool.GRIEF_GUARD_TRAY,
            ActiveWorldTool.VISUAL_COMFORT,
        )

        for (tool in titledHostTools) {
            composeRule.runOnIdle { state.activeTool = tool }
            composeRule.waitForIdle()

            val headers = composeRule
                .onAllNodesWithTag("tool_panel_chrome_header", useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (tool == ActiveWorldTool.VOICE_MIXER) {
                // UnifiedSoundSheetContent renders collapsible body sections inside the outer titled sheet;
                // verify there is still only one closeable sheet header (the outer host header).
                assertTrue(
                    "Titled-host tool $tool must render its outer tool_panel_chrome_header",
                    headers.isNotEmpty(),
                )
            } else {
                assertEquals(
                    "Titled-host tool $tool must render exactly one tool_panel_chrome_header",
                    1,
                    headers.size,
                )
            }

            val closeButtons = composeRule
                .onAllNodesWithTag("world_tools_close_button", useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertEquals(
                "Titled-host tool $tool must render exactly one world_tools_close_button",
                1,
                closeButtons.size,
            )
            val allHeaderCloseButtons = composeRule
                .onAllNodes(isCloseButtonMatcher(), useUnmergedTree = false)
                .fetchSemanticsNodes()
            assertEquals(
                "Titled-host tool $tool must render exactly one close button across all headers",
                1,
                allHeaderCloseButtons.size,
            )

            val _ = composeRule
                .onNodeWithTag("world_tools_close_button", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            assertEquals(
                "Closing titled-host tool $tool must reset activeTool to NONE",
                ActiveWorldTool.NONE,
                state.activeTool,
            )
        }
    }

    @Test
    fun themedToolPanelIsolatesSpineHeaderHeightReporterFromBodyAndFooterNestedPanels() {
        val reportedHeights = mutableListOf<Int>()
        var showNestedBodyPanel by mutableStateOf(false)
        var showNestedFooterPanel by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = CanonicalLayoutPacks.LCARS,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                val style = panelChromeStyle(
                    pack = layout,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    resolvedLook = look,
                )
                PanelSpineContainer(
                    spine = style.spine,
                    accentColor = cs.primary,
                    modifier = Modifier.size(360.dp, 640.dp),
                ) { contentModifier ->
                    val parentReporter = LocalPanelSpineHeaderHeightReporter.current
                    CompositionLocalProvider(
                        LocalPanelSpineHeaderHeightReporter provides { heightPx ->
                            reportedHeights += heightPx
                            parentReporter?.invoke(heightPx)
                        },
                    ) {
                        ThemedToolPanel(
                            title = "Outer LCARS Panel",
                            subtitle = "Primary header",
                            accentColor = cs.primary,
                            onClose = {},
                            embeddedInSheet = true,
                            modifier = contentModifier.fillMaxWidth(),
                            footer = {
                                Text("Outer footer action")
                                if (showNestedFooterPanel) {
                                    ThemedToolPanel(
                                        title = "Nested Footer Panel",
                                        subtitle = "Must not report to outer spine",
                                        accentColor = cs.secondary,
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Box(modifier = Modifier.height(24.dp))
                                    }
                                }
                            },
                        ) {
                            Text("Outer body content")
                            if (showNestedBodyPanel) {
                                ThemedToolPanel(
                                    title = "Nested Body Panel",
                                    subtitle = "Must not overwrite outer spine height",
                                    accentColor = cs.tertiary,
                                    embeddedInSheet = true,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Box(modifier = Modifier.height(40.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialHeight = reportedHeights.lastOrNull() ?: 0
        assertTrue(
            "Outer PanelChromeHeader must report a positive height to PanelSpineContainer, got $reportedHeights",
            initialHeight > 0,
        )
        val countBeforeNested = reportedHeights.size

        // Mount nested panels in body and footer — outer spine reporter must not receive any writes.
        composeRule.runOnIdle {
            showNestedBodyPanel = true
            showNestedFooterPanel = true
        }
        composeRule.waitForIdle()
        assertEquals(
            "Mounting nested ThemedToolPanels in body/footer must not overwrite outer spine height",
            countBeforeNested,
            reportedHeights.size,
        )
        assertEquals(initialHeight, reportedHeights.last())

        // Unmount nested panels — onDispose must not reset outer spine height to 0.
        composeRule.runOnIdle {
            showNestedBodyPanel = false
            showNestedFooterPanel = false
        }
        composeRule.waitForIdle()
        assertEquals(
            "Disposing nested ThemedToolPanels in body/footer must not reset outer spine height",
            countBeforeNested,
            reportedHeights.size,
        )
        assertFalse(
            "Outer spine reporter must not receive 0 on nested panel disposal",
            reportedHeights.contains(0),
        )
    }

    @Test
    fun worldModalToolSheetTitlelessHostWiresSpineReporterToSingleChildHeader() {
        val reportedHeights = mutableListOf<Int>()
        var showNestedBodyPanel by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = CanonicalLayoutPacks.LCARS,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                val headerFocusRequester = remember { FocusRequester() }
                WorldModalToolSheet(
                    onDismissRequest = {},
                    isToolsMenu = false,
                    paneTitleText = "Self Framed Tool",
                    sheetState = sheetState,
                    accentColor = MaterialTheme.colorScheme.primary,
                    closeTestTag = "world_tools_close_button",
                    playTransitionSound = false,
                    headerFocusRequester = headerFocusRequester,
                    childOwnsChrome = true,
                ) {
                    val spineReporter = LocalPanelSpineHeaderHeightReporter.current
                    CompositionLocalProvider(
                        LocalPanelSpineHeaderHeightReporter provides { heightPx ->
                            reportedHeights += heightPx
                            spineReporter?.invoke(heightPx)
                        },
                    ) {
                        ThemedToolPanel(
                            title = "Self Framed Tool",
                            subtitle = "Dynamic status",
                            accentColor = MaterialTheme.colorScheme.primary,
                            onClose = {},
                            closeTestTag = "child_tool_close",
                            embeddedInSheet = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("child_self_framed_panel"),
                        ) {
                            Text("Child body")
                            if (showNestedBodyPanel) {
                                ThemedToolPanel(
                                    title = "Inner Nested Panel",
                                    embeddedInSheet = true,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Nested")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "Titleless WorldModalToolSheet with self-framed child must render exactly one tool_panel_chrome_header",
            1,
            composeRule.onAllNodesWithTag("tool_panel_chrome_header", useUnmergedTree = true).fetchSemanticsNodes().size,
        )
        assertEquals(
            "Titleless WorldModalToolSheet must not render outer world_tools_close_button",
            0,
            composeRule.onAllNodesWithTag("world_tools_close_button", useUnmergedTree = true).fetchSemanticsNodes().size,
        )
        val _ = composeRule.onNodeWithTag("child_tool_close", useUnmergedTree = true).assertIsDisplayed()

        val initialHeight = reportedHeights.lastOrNull() ?: 0
        assertTrue(
            "Child PanelChromeHeader must report its height to the outer titleless sheet PanelSpineContainer",
            initialHeight > 0,
        )
        val countBeforeNested = reportedHeights.size

        composeRule.runOnIdle { showNestedBodyPanel = true }
        composeRule.waitForIdle()
        composeRule.runOnIdle { showNestedBodyPanel = false }
        composeRule.waitForIdle()

        assertEquals(
            "Nested panel mount/dispose inside self-framed sheet body must not overwrite or zero-reset outer spine height",
            countBeforeNested,
            reportedHeights.size,
        )
        assertEquals(initialHeight, reportedHeights.last())
    }
}
