package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.lens.VisualLensOcrEngine
import app.linkpoint.viewer.lens.VisualLensQrEngine
import app.linkpoint.viewer.lens.VisualLensScanner
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.lens.VisualLensCropOverlay
import app.linkpoint.viewer.ui.lens.VisualLensHost
import app.linkpoint.viewer.voice.VoiceCaptionSegment
import app.linkpoint.viewer.voice.VoiceCaptionState
import app.linkpoint.viewer.voice.VoiceLiveCaptionController
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that all five World HUD overlay hosts
 * ([WorldTopCenterBannerSlot], [WorldDockedOverlayBand], [WorldInlineSubViewOverlayHost],
 * [WorldChatBar] with [VoiceLiveCaptionOverlay], and [WorldRadialPieMenuContent]) stay strictly
 * disjoint from vertical (`BOOK` LTR/RTL) and horizontal (`TABLETOP`) hinges, preserve chat draft
 * text and focus across live `FLAT -> BOOK -> TABLETOP -> FLAT` transitions, and allow taps outside
 * visible overlay bounds to pass through to underlying viewport controls.
 */
@RunWith(RobolectricTestRunner::class)
class WorldHudFoldableHingeSafeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertDisjointFromBookHinge(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hingeBoundsPx: HingeBoundsPx,
        posture: WindowPostureState,
        expectedSide: LayoutDirection? = null,
    ) {
        val leftPx = with(density) { boundsDp.left.toPx() }
        val topPx = with(density) { boundsDp.top.toPx() }
        val rightPx = with(density) { boundsDp.right.toPx() }
        val bottomPx = with(density) { boundsDp.bottom.toPx() }

        assertTrue("$label must have positive width (got ${rightPx - leftPx}px)", rightPx > leftPx)
        assertTrue("$label must have positive height (got ${bottomPx - topPx}px)", bottomPx > topPx)

        val minGapPx = with(density) { resolveMinHingeGapDp(posture).dp.toPx() }
        val rawGap = (hingeBoundsPx.right - hingeBoundsPx.left).toFloat().coerceAtLeast(0f)
        val effectiveGap = maxOf(rawGap, minGapPx)
        val midpoint = (hingeBoundsPx.left + hingeBoundsPx.right) * 0.5f
        val safeGapStart = if (rawGap < effectiveGap) midpoint - effectiveGap * 0.5f else hingeBoundsPx.left.toFloat()
        val safeGapEnd = safeGapStart + effectiveGap

        when (expectedSide) {
            LayoutDirection.Rtl -> {
                assertTrue(
                    "$label in BOOK RTL must stay left of hinge gap (rightPx=$rightPx, safeGapStart=$safeGapStart)",
                    rightPx <= safeGapStart + 1f,
                )
            }

            LayoutDirection.Ltr -> {
                assertTrue(
                    "$label in BOOK LTR must stay right of hinge gap (leftPx=$leftPx, safeGapEnd=$safeGapEnd)",
                    leftPx >= safeGapEnd - 1f,
                )
            }

            null -> {
                assertTrue(
                    "$label in BOOK must be strictly left or right of hinge gap (leftPx=$leftPx, rightPx=$rightPx, gap=[$safeGapStart, $safeGapEnd])",
                    rightPx <= safeGapStart + 1f || leftPx >= safeGapEnd - 1f,
                )
            }
        }
    }

    private fun assertInBookPane(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hingeBoundsPx: HingeBoundsPx,
        posture: WindowPostureState,
        layoutDirection: LayoutDirection,
        horizontalAnchor: HingeSafeOverlayHorizontalAnchor,
    ) {
        val expectPhysicalLeft = when (horizontalAnchor) {
            HingeSafeOverlayHorizontalAnchor.LEADING -> layoutDirection == LayoutDirection.Ltr
            HingeSafeOverlayHorizontalAnchor.TRAILING -> layoutDirection == LayoutDirection.Rtl
        }
        assertDisjointFromBookHinge(
            label = label,
            boundsDp = boundsDp,
            density = density,
            hingeBoundsPx = hingeBoundsPx,
            posture = posture,
            expectedSide = if (expectPhysicalLeft) LayoutDirection.Rtl else LayoutDirection.Ltr,
        )
    }

    private fun assertDisjointFromTabletopHinge(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hingeBoundsPx: HingeBoundsPx,
        posture: WindowPostureState,
        expectUpperPane: Boolean,
    ) {
        val leftPx = with(density) { boundsDp.left.toPx() }
        val topPx = with(density) { boundsDp.top.toPx() }
        val rightPx = with(density) { boundsDp.right.toPx() }
        val bottomPx = with(density) { boundsDp.bottom.toPx() }

        assertTrue("$label must have positive width (got ${rightPx - leftPx}px)", rightPx > leftPx)
        assertTrue("$label must have positive height (got ${bottomPx - topPx}px)", bottomPx > topPx)

        val minGapPx = with(density) { resolveMinHingeGapDp(posture).dp.toPx() }
        val rawGap = (hingeBoundsPx.bottom - hingeBoundsPx.top).toFloat().coerceAtLeast(0f)
        val effectiveGap = maxOf(rawGap, minGapPx)
        val midpoint = (hingeBoundsPx.top + hingeBoundsPx.bottom) * 0.5f
        val safeGapStart = if (rawGap < effectiveGap) midpoint - effectiveGap * 0.5f else hingeBoundsPx.top.toFloat()
        val safeGapEnd = safeGapStart + effectiveGap

        if (expectUpperPane) {
            assertTrue(
                "$label in TABLETOP must stay above hinge gap (bottomPx=$bottomPx, safeGapStart=$safeGapStart)",
                bottomPx <= safeGapStart + 1f,
            )
        } else {
            assertTrue(
                "$label in TABLETOP must stay below hinge gap (topPx=$topPx, safeGapEnd=$safeGapEnd)",
                topPx >= safeGapEnd - 1f,
            )
        }
    }

    private fun sampleRadialSlices(): List<RadialPieSliceState> = resolveRadialPieSlices(
        isAvatar = false,
        hasTargetId = true,
        isSelfAvatar = false,
        hasOwnerProfileId = true,
        canPerformWorldInventoryActions = true,
        isMuted = false,
        touchBlockedByRlva = false,
        sitBlockedByRlva = false,
    )

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldTopCenterBannerSlotAvoidsHingeInBookLtrRtlAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            val renderer = remember { FakeWorldRenderEngine() }
            val focusRequester = remember { FocusRequester() }
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldTopCenterBannerSlot(
                            activeTopBanner = TopCenterBannerKind.CAPTURE_STATUS,
                            zenMode = false,
                            hudTopClearance = 66.dp,
                            topBannerMaxWidth = 460.dp,
                            topBannerEndPadding = 12.dp,
                            onHeightChanged = {},
                            host = app.host,
                            renderer = renderer,
                            wornHuds = emptyList(),
                            displayedHud = null,
                            hudScalePercent = 100,
                            onHudScalePercentChange = {},
                            onExitHudEditLayoutMode = {},
                            hasCustom2dHudPositions = false,
                            onReset2dHudLayout = {},
                            onExitHud2dEditLayoutMode = {},
                            onCancelDiagnosticPick = {},
                            mcpStatus = McpRuntimeStatus.Stopped,
                            mcpKillSwitchEngaged = false,
                            mcpPendingApprovals = emptyList(),
                            mcpKillChipFocusRequester = focusRequester,
                            renderBackendStatus = RenderBackendStatus(),
                            onOpenGraphicsSettings = {},
                            miniMapState = MiniMapState(),
                            autoPilotState = AutoPilotState.Idle,
                            captureStatus = "Saving high-resolution snapshot to gallery...",
                            captureInProgress = false,
                            onDismissCaptureStatus = {},
                            onResumeFreezeFrame = {},
                            camMode = CameraMode.ORBIT,
                            camFocusTarget = null,
                            griefPanicShield = GriefPanicShieldState(),
                            griefGuardState = GriefGuardState(),
                            onOpenGriefGuardTray = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrBounds = composeRule.onNodeWithTag("world_top_center_banner_slot").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("WorldTopCenterBannerSlot BOOK LTR", ltrBounds, density, bookHinge, bookPosture, LayoutDirection.Ltr)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlBounds = composeRule.onNodeWithTag("world_top_center_banner_slot").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("WorldTopCenterBannerSlot BOOK RTL", rtlBounds, density, bookHinge, bookPosture, LayoutDirection.Rtl)

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val tabletopBounds = composeRule.onNodeWithTag("world_top_center_banner_slot").getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("WorldTopCenterBannerSlot TABLETOP", tabletopBounds, density, tabletopHinge, tabletopPosture, expectUpperPane = true)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldDockedDrawerIncludingExpandedPlacesAvoidsHingeInBookLtrRtlAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        try {
            host.closePlacesDrawer()
            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalLayoutDirection provides direction,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(
                                host = host,
                                selection = selection,
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.openPlacesDrawer(PlacesTab.DESTINATIONS)
            }
            composeRule.waitForIdle()
            val ltrDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("Docked Places drawer BOOK LTR", ltrDrawer, density, bookHinge, bookPosture, LayoutDirection.Ltr)

            // Verify Places expandedFullWidth = true remains inside a single pane in BOOK LTR
            val expandNodes = composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("places_destinations_open_fullscreen"))
            if (expandNodes.fetchSemanticsNodes().isNotEmpty()) {
                val _ = composeRule.onNodeWithTag("places_destinations_open_fullscreen").performClick()
                composeRule.waitForIdle()
                val expandedLtr = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").getUnclippedBoundsInRoot()
                assertDisjointFromBookHinge("Expanded Places drawer BOOK LTR", expandedLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr)
            }

            composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
            composeRule.waitForIdle()
            val rtlDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("Docked Places drawer BOOK RTL", rtlDrawer, density, bookHinge, bookPosture, LayoutDirection.Rtl)

            composeRule.runOnUiThread {
                direction = LayoutDirection.Ltr
                posture = tabletopPosture
            }
            composeRule.waitForIdle()
            val tabletopDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("Docked Places drawer TABLETOP", tabletopDrawer, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
        } finally {
            host.closePlacesDrawer()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldInlineSubViewOverlayHostAvoidsHingeInBookLtrRtlAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            paneContentAlignment = Alignment.BottomCenter,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            WorldInlineSubViewOverlayHost(
                                host = app.host,
                                worldSubView = "cam",
                                camMode = CameraMode.ORBIT,
                                onSnapFront = {},
                                onSelectOrbit = {},
                                onSelectMouselook = {},
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrBounds = composeRule.onNodeWithTag("world_inline_cam_row").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("WorldInlineSubViewOverlayHost BOOK LTR", ltrBounds, density, bookHinge, bookPosture, LayoutDirection.Ltr)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlBounds = composeRule.onNodeWithTag("world_inline_cam_row").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("WorldInlineSubViewOverlayHost BOOK RTL", rtlBounds, density, bookHinge, bookPosture, LayoutDirection.Rtl)

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val tabletopBounds = composeRule.onNodeWithTag("world_inline_cam_row").getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("WorldInlineSubViewOverlayHost TABLETOP", tabletopBounds, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldChatBarAndLiveCaptionsAvoidHingeAndPreserveDraftAndFocusAcrossPostures() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        var posture by mutableStateOf(WindowPostureState.FLAT)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        host.closePlacesDrawer()
        composeRule.setContent {
            density = LocalDensity.current
            val focusRequester = remember { FocusRequester() }
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            paneContentAlignment = Alignment.BottomCenter,
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            val maxChatWidth = if (overlayMetrics.isConstrained && overlayMetrics.postureKind == DevicePostureKind.BOOK) {
                                (overlayMetrics.paneWidthDp - 16.dp).coerceAtLeast(0.dp)
                            } else {
                                680.dp
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                                    .widthIn(max = maxChatWidth),
                            ) {
                                VoiceLiveCaptionOverlay(host = host)
                                WorldChatBar(
                                    host = host,
                                    focusRequester = focusRequester,
                                    onOpenFullChat = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val inputNode = composeRule.onNodeWithTag("world_chat_input")
        val _ = inputNode.assertIsDisplayed()
        val _ = inputNode.performClick()
        inputNode.performTextInput("Hello foldable grid")
        composeRule.waitForIdle()
        val _ = inputNode.assertIsFocused()
        val _ = inputNode.assertTextContains("Hello foldable grid")

        // FLAT -> BOOK (LTR)
        composeRule.runOnUiThread { posture = bookPosture }
        composeRule.waitForIdle()
        val bookLtrBounds = composeRule.onNodeWithTag("world_chat_bar").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("WorldChatBar BOOK LTR", bookLtrBounds, density, bookHinge, bookPosture, LayoutDirection.Ltr)
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Hello foldable grid")

        // BOOK (LTR) -> BOOK (RTL)
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val bookRtlBounds = composeRule.onNodeWithTag("world_chat_bar").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("WorldChatBar BOOK RTL", bookRtlBounds, density, bookHinge, bookPosture, LayoutDirection.Rtl)
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Hello foldable grid")

        // BOOK -> TABLETOP
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val tabletopBounds = composeRule.onNodeWithTag("world_chat_bar").getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("WorldChatBar TABLETOP", tabletopBounds, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Hello foldable grid")

        // TABLETOP -> FLAT
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Hello foldable grid")
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun hingeSafeWorldOverlaysPassTouchesOutsideBoundsThroughToUnderlyingViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var viewportClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val focusRequester = remember { FocusRequester() }
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // Underlying 3D viewport control in the leading (left) pane
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .width(200.dp)
                                .fillMaxHeight()
                                .clickable { viewportClicks++ }
                                .testTag("underlying_world_viewport_target"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("3D Viewport")
                        }
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            paneContentAlignment = Alignment.BottomCenter,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            WorldChatBar(
                                host = app.host,
                                focusRequester = focusRequester,
                                onOpenFullChat = {},
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("underlying_world_viewport_target").performClick()
        composeRule.waitForIdle()
        assertEquals("Tap outside HingeSafeOverlayFrame overlay bounds must reach underlying viewport", 1, viewportClicks)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldRadialPieMenuContentAvoidsHingeWithNullAndNearCreaseTapsAndPreservesFullScrim() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var anchorX by mutableStateOf<Float?>(null)
        var anchorY by mutableStateOf<Float?>(null)
        var dismissCount by mutableIntStateOf(0)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldRadialPieMenuContent(
                            targetName = "Sandbox Prim",
                            anchorXPx = anchorX,
                            anchorYPx = anchorY,
                            slices = sampleRadialSlices(),
                            onSelectAction = {},
                            onMoreActions = {},
                            onDismiss = { dismissCount++ },
                        )
                    }
                }
            }
        }

        // 1. BOOK LTR with null tap (Mouselook reticle pick) -> trailing (right) pane
        composeRule.waitForIdle()
        val ltrRing = composeRule.onNodeWithTag("world_radial_ring").getUnclippedBoundsInRoot()
        val ltrPill = composeRule.onNodeWithTag("world_radial_more_actions").getUnclippedBoundsInRoot()
        val scrimBounds = composeRule.onNodeWithTag("world_radial_scrim").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("Radial ring BOOK LTR null tap", ltrRing, density, bookHinge, bookPosture, LayoutDirection.Ltr)
        assertDisjointFromBookHinge("Radial More Actions pill BOOK LTR null tap", ltrPill, density, bookHinge, bookPosture, LayoutDirection.Ltr)
        assertTrue(
            "Full-viewport dismiss scrim must span entire 720dp width (got ${scrimBounds.right - scrimBounds.left})",
            (scrimBounds.right - scrimBounds.left) >= 719.dp,
        )

        // 2. BOOK RTL with null tap -> trailing (left) pane
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlRing = composeRule.onNodeWithTag("world_radial_ring").getUnclippedBoundsInRoot()
        val rtlPill = composeRule.onNodeWithTag("world_radial_more_actions").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("Radial ring BOOK RTL null tap", rtlRing, density, bookHinge, bookPosture, LayoutDirection.Rtl)
        assertDisjointFromBookHinge("Radial More Actions pill BOOK RTL null tap", rtlPill, density, bookHinge, bookPosture, LayoutDirection.Rtl)

        // 3. BOOK LTR near-crease tap on left side of hinge -> snaps into left pane
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            anchorX = 345f
            anchorY = 450f
        }
        composeRule.waitForIdle()
        val nearCreaseRing = composeRule.onNodeWithTag("world_radial_ring").getUnclippedBoundsInRoot()
        val nearCreasePill = composeRule.onNodeWithTag("world_radial_more_actions").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("Radial ring BOOK near-crease left tap", nearCreaseRing, density, bookHinge, bookPosture, LayoutDirection.Rtl)
        assertDisjointFromBookHinge("Radial More Actions pill BOOK near-crease left tap", nearCreasePill, density, bookHinge, bookPosture, LayoutDirection.Rtl)

        // 4. TABLETOP with null tap -> lower pane below horizontal hinge
        composeRule.runOnUiThread {
            posture = tabletopPosture
            anchorX = null
            anchorY = null
        }
        composeRule.waitForIdle()
        val tabletopRing = composeRule.onNodeWithTag("world_radial_ring").getUnclippedBoundsInRoot()
        val tabletopPill = composeRule.onNodeWithTag("world_radial_more_actions").getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("Radial ring TABLETOP null tap", tabletopRing, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
        assertDisjointFromTabletopHinge("Radial More Actions pill TABLETOP null tap", tabletopPill, density, tabletopHinge, tabletopPosture, expectUpperPane = false)

        // 5. Tapping the full-viewport dismiss scrim dismisses the radial menu
        val _ = composeRule.onNodeWithTag("world_radial_scrim").performClick()
        composeRule.waitForIdle()
        assertEquals("Tapping full-viewport scrim must dismiss radial menu", 1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun worldChatBarBookMode2dEditStaysHingeSafeAndPreservesLandscapeCustomPosition() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bookHinge = HingeBoundsPx(left = 410, top = 0, right = 430, bottom = 768)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val savedLandscapePos = Hud2dClusterPosition(0f, 0.5f)
        var posture by mutableStateOf(bookPosture)
        lateinit var density: Density

        try {
            host.closePlacesDrawer()
            host.setHud2dClusterPosition(
                clusterId = Hud2dClusterId.CHAT_BAR,
                position = savedLandscapePos,
                orientation = Hud2dLayoutOrientation.LANDSCAPE,
            )

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalLayoutDirection provides LayoutDirection.Ltr,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(
                                host = host,
                                selection = selection,
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.requestHud2dEditLayoutMode()
            }
            composeRule.waitForIdle()

            // Confirm 2D HUD edit mode is active.
            val _ = composeRule.onNodeWithTag("world_hud_2d_edit_done").assertIsDisplayed()

            // In BOOK posture, CHAT_BAR must stay disjoint from the vertical hinge in default alignment
            // without exposing drag handles or overwriting saved LANDSCAPE coordinates.
            val bookChatBounds = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.CHAT_BAR.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge(
                label = "CHAT_BAR during BOOK 2D edit mode",
                boundsDp = bookChatBounds,
                density = density,
                hingeBoundsPx = bookHinge,
                posture = bookPosture,
                expectedSide = LayoutDirection.Ltr,
            )
            composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.CHAT_BAR.key}").assertDoesNotExist()
            composeRule.onNodeWithTag("world_hud_2d_drag_surface_${Hud2dClusterId.CHAT_BAR.key}").assertDoesNotExist()
            assertEquals(
                "Saved LANDSCAPE CHAT_BAR position must remain intact during BOOK 2D edit mode",
                savedLandscapePos,
                host.hudOverlayLayoutSettings.value.clusterPositionFor(
                    Hud2dClusterId.CHAT_BAR,
                    Hud2dLayoutOrientation.LANDSCAPE,
                ),
            )

            // Unfolding back to FLAT immediately restores 2D grid editing and the intact LANDSCAPE position.
            composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
            composeRule.waitForIdle()
            val _ = composeRule
                .onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.CHAT_BAR.key}")
                .assertIsDisplayed()
            val flatChatBounds = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.CHAT_BAR.key}")
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Unfolded FLAT CHAT_BAR must move up from book-mode bottom alignment to saved LANDSCAPE row " +
                    "(flatTop=${flatChatBounds.top}, bookTop=${bookChatBounds.top})",
                flatChatBounds.top.value < bookChatBounds.top.value - 100f,
            )
            assertTrue(
                "Unfolded FLAT CHAT_BAR must restore saved left-edge LANDSCAPE position " +
                    "(flatLeft=${flatChatBounds.left}, bookLeft=${bookChatBounds.left})",
                flatChatBounds.left.value < bookChatBounds.left.value - 100f,
            )
            assertEquals(
                "Saved LANDSCAPE CHAT_BAR position must remain intact after unfolding to FLAT",
                savedLandscapePos,
                host.hudOverlayLayoutSettings.value.clusterPositionFor(
                    Hud2dClusterId.CHAT_BAR,
                    Hud2dLayoutOrientation.LANDSCAPE,
                ),
            )
        } finally {
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.PORTRAIT)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldVoiceCaptionsMacroStripAndHopItineraryAvoidHingeInBookLtrRtlAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        @Suppress("UNCHECKED_CAST")
        val captionStateField = VoiceLiveCaptionController::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val captionEnabledField = VoiceLiveCaptionController::class.java.getDeclaredField("enabled").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val captionStateFlow = captionStateField.get(host.voiceLiveCaptions) as MutableStateFlow<VoiceCaptionState>
        val originalCaptionState = captionStateFlow.value
        val originalCaptionEnabled = captionEnabledField.getBoolean(host.voiceLiveCaptions)

        val testMacroId = "foldable-test-macro"
        try {
            host.closePlacesDrawer()
            val _ = host.addHudTapMacro(
                HudTapMacro(
                    id = testMacroId,
                    label = "Dance",
                    hudKey = HudStableKey.ObjectUuid(UUID.fromString("11111111-2222-3333-4444-555555555555")),
                    hudLabel = "Dance HUD",
                ),
            )
            host.setHudMacroStripVisible(true)
            host.hopItineraryController.bindAccount("foldable-test-account")
            val tour = host.hopItineraryController.createItinerary("Foldable Grid Tour")
            val _ = host.hopItineraryController.addStop(
                itineraryId = tour.id,
                stop = HopItineraryStop(
                    id = "stop-1",
                    title = "Sandbox Plaza",
                    regionName = "Sandbox",
                    status = HopStopStatus.PENDING,
                ),
            )
            host.hopItineraryController.startItinerary(tour.id)

            captionEnabledField.setBoolean(host.voiceLiveCaptions, true)
            captionStateFlow.value = VoiceCaptionState(
                supported = true,
                enabled = true,
                active = true,
                activeSpeakerName = "Ada Resident",
                segments = listOf(
                    VoiceCaptionSegment(
                        id = 1L,
                        speakerId = UUID.randomUUID(),
                        speakerName = "Ada Resident",
                        text = "Testing foldable hinge-safe voice captions.",
                        timestampMs = 1_700_000_000_000L,
                        isFinal = true,
                    ),
                ),
            )

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalLayoutDirection provides direction,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(
                                host = host,
                                selection = selection,
                            )
                        }
                    }
                }
            }

            // 1. BOOK LTR
            composeRule.waitForIdle()
            val captionsLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.VOICE_CAPTIONS.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val macroLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MACRO_STRIP.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val hopLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.HOP_ITINERARY.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("VOICE_CAPTIONS BOOK LTR", captionsLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr)
            assertDisjointFromBookHinge("MACRO_STRIP BOOK LTR", macroLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr)
            assertDisjointFromBookHinge("HOP_ITINERARY BOOK LTR", hopLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr)

            // 2. BOOK RTL
            composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
            composeRule.waitForIdle()
            val captionsRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.VOICE_CAPTIONS.key}")
                .getUnclippedBoundsInRoot()
            val macroRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MACRO_STRIP.key}")
                .getUnclippedBoundsInRoot()
            val hopRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.HOP_ITINERARY.key}")
                .getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("VOICE_CAPTIONS BOOK RTL", captionsRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl)
            assertDisjointFromBookHinge("MACRO_STRIP BOOK RTL", macroRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl)
            assertDisjointFromBookHinge("HOP_ITINERARY BOOK RTL", hopRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl)

            // 3. TABLETOP
            composeRule.runOnUiThread {
                direction = LayoutDirection.Ltr
                posture = tabletopPosture
            }
            composeRule.waitForIdle()
            val captionsTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.VOICE_CAPTIONS.key}")
                .getUnclippedBoundsInRoot()
            val macroTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MACRO_STRIP.key}")
                .getUnclippedBoundsInRoot()
            val hopTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.HOP_ITINERARY.key}")
                .getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("VOICE_CAPTIONS TABLETOP", captionsTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
            assertDisjointFromTabletopHinge("MACRO_STRIP TABLETOP", macroTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
            assertDisjointFromTabletopHinge("HOP_ITINERARY TABLETOP", hopTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = true)
        } finally {
            captionEnabledField.setBoolean(host.voiceLiveCaptions, originalCaptionEnabled)
            captionStateFlow.value = originalCaptionState
            host.setHudMacroStripVisible(false)
            val _ = host.deleteHudTapMacro(testMacroId)
            host.hopItineraryController.exitActiveItinerary()
            host.hopItineraryController.reset()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun visualLensSheetAvoidsBookHingeAndClampsHeightInTabletopPosture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        val longSignText = (1..24).joinToString(separator = "\n") { idx ->
            "Sign notice line $idx: Visit secondlife://Ahern/128/128/25 for foldable layout verification."
        }
        val fakeScanner = VisualLensScanner(
            ocrEngine = object : VisualLensOcrEngine {
                override suspend fun recognizeText(bitmap: android.graphics.Bitmap): String = longSignText
            },
            qrEngine = object : VisualLensQrEngine {
                override suspend fun decodeQr(bitmap: android.graphics.Bitmap): String? = null
            },
        )
        val target = VisualLensSessionTarget.ViewportLens

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        VisualLensHost(
                            host = app.host,
                            target = target,
                            surfaceViewProvider = { null },
                            onDismiss = {},
                            scannerOverride = fakeScanner,
                            captureSnapshot = { createBitmap(64, 64) },
                        )
                    }
                }
            }
        }

        // Confirm scan from crop overlay so VisualLensSheet is shown
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("visual_lens_crop_scan").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 1. BOOK LTR
        val sheetLtr = composeRule.onNodeWithTag("visual_lens_sheet").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("VisualLensSheet BOOK LTR", sheetLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr)

        // 2. BOOK RTL
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val sheetRtl = composeRule.onNodeWithTag("visual_lens_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("VisualLensSheet BOOK RTL", sheetRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl)

        // 3. TABLETOP: sheet must clamp height inside lower pane instead of overflowing 460dp across the crease
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val sheetTabletop = composeRule.onNodeWithTag("visual_lens_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("VisualLensSheet TABLETOP", sheetTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
        assertTrue(
            "VisualLensSheet height (${sheetTabletop.bottom - sheetTabletop.top}) must be capped below 440dp lower pane height",
            (sheetTabletop.bottom - sheetTabletop.top) <= 440.dp,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun visualLensCropOverlayChromeBarsAvoidHingeWhileCropSurfaceRemainsFullViewport() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var cropRect by mutableStateOf(NormalizedCropRect.DEFAULT)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            val snapshot = remember { createBitmap(64, 64).asImageBitmap() }
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        VisualLensCropOverlay(
                            snapshotImage = snapshot,
                            cropRect = cropRect,
                            onCropChange = { cropRect = it },
                            onConfirmScan = {},
                            onRecapture = {},
                            onCancel = {},
                        )
                    }
                }
            }
        }

        // 1. BOOK LTR: header & action bar disjoint from vertical hinge; crop canvas stays full-viewport
        composeRule.waitForIdle()
        val canvasBounds = composeRule.onNodeWithTag("visual_lens_crop_canvas").getUnclippedBoundsInRoot()
        assertTrue(
            "Crop canvas must remain full-viewport width (got ${canvasBounds.right - canvasBounds.left})",
            (canvasBounds.right - canvasBounds.left) >= 719.dp,
        )
        assertTrue(
            "Crop canvas must remain full-viewport height (got ${canvasBounds.bottom - canvasBounds.top})",
            (canvasBounds.bottom - canvasBounds.top) >= 899.dp,
        )
        val headerLtr = composeRule.onNodeWithTag("visual_lens_crop_header").getUnclippedBoundsInRoot()
        val actionBarLtr = composeRule.onNodeWithTag("visual_lens_crop_action_bar").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("VisualLensCropOverlay header BOOK LTR", headerLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr)
        assertDisjointFromBookHinge("VisualLensCropOverlay action bar BOOK LTR", actionBarLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr)

        // 2. BOOK RTL
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val headerRtl = composeRule.onNodeWithTag("visual_lens_crop_header").getUnclippedBoundsInRoot()
        val actionBarRtl = composeRule.onNodeWithTag("visual_lens_crop_action_bar").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("VisualLensCropOverlay header BOOK RTL", headerRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl)
        assertDisjointFromBookHinge("VisualLensCropOverlay action bar BOOK RTL", actionBarRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl)

        // 3. TABLETOP: header in upper pane, action bar in lower pane
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val headerTabletop = composeRule.onNodeWithTag("visual_lens_crop_header").getUnclippedBoundsInRoot()
        val actionBarTabletop = composeRule.onNodeWithTag("visual_lens_crop_action_bar").getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("VisualLensCropOverlay header TABLETOP", headerTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = true)
        assertDisjointFromTabletopHinge("VisualLensCropOverlay action bar TABLETOP", actionBarTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldDockedOverlayBandPreservesToolStateAcross600dpPlacementTransition() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var containerWidthDp by mutableStateOf(420.dp)

        try {
            host.closePlacesDrawer()
            composeRule.setContent {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(containerWidthDp)
                            .fillMaxHeight(),
                    ) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.openPlacesDrawer(PlacesTab.DESTINATIONS)
            }
            composeRule.waitForIdle()

            // Below 600dp: docked tool mounts in BOTTOM_SHEET inside WorldDockedBottomCenterColumn.
            val _ = composeRule.onNodeWithTag("world_docked_bottom_center_column").assertIsDisplayed()
            composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertDoesNotExist()

            val slurlInput = composeRule.onNodeWithTag("places_slurl_input")
            val _ = slurlInput.assertIsDisplayed()
            val _ = slurlInput.performClick()
            slurlInput.performTextInput("secondlife://Ahern/128/128/24")
            composeRule.waitForIdle()
            val _ = slurlInput.assertTextContains("secondlife://Ahern/128/128/24")

            // Cross 600dp upward -> TRAILING_SIDE_DRAWER: local tool input must survive intact.
            composeRule.runOnUiThread { containerWidthDp = 720.dp }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_slurl_input")
                .assertIsDisplayed()
                .assertTextContains("secondlife://Ahern/128/128/24")

            // Cross 600dp downward -> BOTTOM_SHEET: local tool input must still survive intact.
            composeRule.runOnUiThread { containerWidthDp = 420.dp }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_docked_bottom_center_column").assertIsDisplayed()
            composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("places_slurl_input")
                .assertIsDisplayed()
                .assertTextContains("secondlife://Ahern/128/128/24")
        } finally {
            host.closePlacesDrawer()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun tabletopImeRelocatesBottomAnchoredWorldOverlaysAboveHingeAndRestoresOnClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        lateinit var density: Density
        var rootView: View? = null

        @Suppress("UNCHECKED_CAST")
        val captionStateField = VoiceLiveCaptionController::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val captionEnabledField = VoiceLiveCaptionController::class.java.getDeclaredField("enabled").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val captionStateFlow = captionStateField.get(host.voiceLiveCaptions) as MutableStateFlow<VoiceCaptionState>
        val originalCaptionState = captionStateFlow.value
        val originalCaptionEnabled = captionEnabledField.getBoolean(host.voiceLiveCaptions)
        val testMacroId = "foldable-ime-test-macro"

        try {
            val _ = host.addHudTapMacro(
                HudTapMacro(
                    id = testMacroId,
                    label = "Wave",
                    hudKey = HudStableKey.ObjectUuid(UUID.fromString("22222222-3333-4444-5555-666666666666")),
                    hudLabel = "Wave HUD",
                ),
            )
            host.setHudMacroStripVisible(true)
            captionEnabledField.setBoolean(host.voiceLiveCaptions, true)
            captionStateFlow.value = VoiceCaptionState(
                supported = true,
                enabled = true,
                active = true,
                activeSpeakerName = "Ada Resident",
                segments = listOf(
                    VoiceCaptionSegment(
                        id = 2L,
                        speakerId = UUID.randomUUID(),
                        speakerName = "Ada Resident",
                        text = "Tabletop IME caption relocation test.",
                        timestampMs = 1_700_000_000_000L,
                        isFinal = true,
                    ),
                ),
            )
            host.closePlacesDrawer()

            composeRule.setContent {
                density = LocalDensity.current
                rootView = LocalView.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(
                                host = host,
                                selection = selection,
                            )
                            HingeSafeOverlayFrame(
                                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                                paneContentAlignment = Alignment.BottomCenter,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                WorldInlineSubViewOverlayHost(
                                    host = host,
                                    worldSubView = "cam",
                                    camMode = CameraMode.ORBIT,
                                    onSnapFront = {},
                                    onSelectOrbit = {},
                                    onSelectMouselook = {},
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(12.dp),
                                )
                            }
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val chatInput = composeRule.onNodeWithTag("world_chat_input")
            val _ = chatInput.performClick()
            chatInput.performTextInput("Tabletop IME chat")
            composeRule.waitForIdle()

            // IME closed: all bottom-anchored world overlays sit below the horizontal hinge.
            assertDisjointFromTabletopHinge(
                "Inline subview (IME closed)",
                composeRule.onNodeWithTag("world_inline_cam_row").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = false,
            )
            assertDisjointFromTabletopHinge(
                "Voice captions (IME closed)",
                composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.VOICE_CAPTIONS.key}").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = false,
            )
            assertDisjointFromTabletopHinge(
                "HUD macro strip (IME closed)",
                composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MACRO_STRIP.key}").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = false,
            )
            assertDisjointFromTabletopHinge(
                "World chat bar (IME closed)",
                composeRule.onNodeWithTag("world_chat_bar").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = false,
            )

            // Open IME (320px leaves 120px < 200dp below hinge) -> all bottom-anchored overlays relocate above hinge.
            val view = requireNotNull(rootView)
            composeRule.runOnIdle {
                val imeInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 320))
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
            }
            composeRule.waitForIdle()

            assertDisjointFromTabletopHinge(
                "Inline subview (IME open)",
                composeRule.onNodeWithTag("world_inline_cam_row").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = true,
            )
            assertDisjointFromTabletopHinge(
                "Voice captions (IME open)",
                composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.VOICE_CAPTIONS.key}").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = true,
            )
            composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MACRO_STRIP.key}")
                .assertDoesNotExist()
            assertDisjointFromTabletopHinge(
                "World chat bar (IME open)",
                composeRule.onNodeWithTag("world_chat_bar").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = true,
            )
            val _ = composeRule.onNodeWithTag("world_chat_input")
                .assertIsFocused()
                .assertTextContains("Tabletop IME chat")

            // Close IME -> all overlays return below the hinge with focus & draft preserved.
            composeRule.runOnIdle {
                val closedInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, closedInsets)
            }
            composeRule.waitForIdle()

            assertDisjointFromTabletopHinge(
                "HUD macro strip (IME closed again)",
                composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MACRO_STRIP.key}").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = false,
            )
            assertDisjointFromTabletopHinge(
                "World chat bar (IME closed again)",
                composeRule.onNodeWithTag("world_chat_bar").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = false,
            )
            val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Tabletop IME chat")

            // Open docked Places trailing drawer and verify it also relocates above the hinge under IME.
            composeRule.runOnUiThread {
                host.openPlacesDrawer(PlacesTab.DESTINATIONS)
            }
            composeRule.waitForIdle()
            assertDisjointFromTabletopHinge(
                "Docked trailing drawer (IME closed)",
                composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = false,
            )
            composeRule.runOnIdle {
                val imeInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 320))
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
            }
            composeRule.waitForIdle()
            assertDisjointFromTabletopHinge(
                "Docked trailing drawer (IME open)",
                composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = true,
            )
            composeRule.runOnIdle {
                val closedInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, closedInsets)
            }
            composeRule.waitForIdle()
            assertDisjointFromTabletopHinge(
                "Docked trailing drawer (IME closed again)",
                composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").getUnclippedBoundsInRoot(),
                density,
                tabletopHinge,
                tabletopPosture,
                expectUpperPane = false,
            )
        } finally {
            host.closePlacesDrawer()
            host.setHudMacroStripVisible(false)
            val _ = host.deleteHudTapMacro(testMacroId)
            captionStateFlow.value = originalCaptionState
            captionEnabledField.setBoolean(host.voiceLiveCaptions, originalCaptionEnabled)
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun worldTopEssentialsPerfLagMinimapAndDesktopCameraHudAvoidHingeInBookLtrRtlAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bookHinge = HingeBoundsPx(left = 410, top = 0, right = 430, bottom = 768)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 374, right = 840, bottom = 394)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        val originalPerfMonitor = host.performanceMonitorEnabled.value
        val originalMiniMapVisible = host.miniMapState.value.visible
        val originalDesktopCamVisible = host.desktopCameraHudVisible.value
        try {
            host.closePlacesDrawer()
            host.setPerformanceMonitorEnabled(true)
            host.setMiniMapVisible(true)
            host.setDesktopCameraHudVisible(true)

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalLayoutDirection provides direction,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(
                                host = host,
                                selection = selection,
                            )
                        }
                    }
                }
            }

            // 1. BOOK LTR: TOP_ESSENTIALS & PERF_LAG in LEADING (physical left); MINIMAP & DESKTOP_CAMERA_HUD in TRAILING (physical right)
            composeRule.waitForIdle()
            val topEssentialsLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val perfLagLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.PERF_LAG.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val minimapLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MINIMAP.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val desktopCamLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.DESKTOP_CAMERA_HUD.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertInBookPane("TOP_ESSENTIALS BOOK LTR", topEssentialsLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
            assertInBookPane("PERF_LAG BOOK LTR", perfLagLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
            assertInBookPane("MINIMAP BOOK LTR", minimapLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.TRAILING)
            assertInBookPane("DESKTOP_CAMERA_HUD BOOK LTR", desktopCamLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.TRAILING)

            // 2. BOOK RTL: LEADING mirrors to physical right; TRAILING mirrors to physical left
            composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
            composeRule.waitForIdle()
            val topEssentialsRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
                .getUnclippedBoundsInRoot()
            val perfLagRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.PERF_LAG.key}")
                .getUnclippedBoundsInRoot()
            val minimapRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MINIMAP.key}")
                .getUnclippedBoundsInRoot()
            val desktopCamRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.DESKTOP_CAMERA_HUD.key}")
                .getUnclippedBoundsInRoot()
            assertInBookPane("TOP_ESSENTIALS BOOK RTL", topEssentialsRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)
            assertInBookPane("PERF_LAG BOOK RTL", perfLagRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)
            assertInBookPane("MINIMAP BOOK RTL", minimapRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.TRAILING)
            assertInBookPane("DESKTOP_CAMERA_HUD BOOK RTL", desktopCamRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.TRAILING)

            // 3. TABLETOP: TOP_ESSENTIALS, PERF_LAG, MINIMAP above crease; DESKTOP_CAMERA_HUD below crease
            composeRule.runOnUiThread {
                direction = LayoutDirection.Ltr
                posture = tabletopPosture
            }
            composeRule.waitForIdle()
            val topEssentialsTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
                .getUnclippedBoundsInRoot()
            val perfLagTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.PERF_LAG.key}")
                .getUnclippedBoundsInRoot()
            val minimapTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MINIMAP.key}")
                .getUnclippedBoundsInRoot()
            val desktopCamTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.DESKTOP_CAMERA_HUD.key}")
                .getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("TOP_ESSENTIALS TABLETOP", topEssentialsTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = true)
            assertDisjointFromTabletopHinge("PERF_LAG TABLETOP", perfLagTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = true)
            assertDisjointFromTabletopHinge("MINIMAP TABLETOP", minimapTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = true)
            assertDisjointFromTabletopHinge("DESKTOP_CAMERA_HUD TABLETOP", desktopCamTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
        } finally {
            host.setPerformanceMonitorEnabled(originalPerfMonitor)
            host.setMiniMapVisible(originalMiniMapVisible)
            host.setDesktopCameraHudVisible(originalDesktopCamVisible)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldMovementPadAndActionClusterMirrorBookPanesWithThumbstickPlacementAndAvoidTabletopHinge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        val originalThumbstickPlacement = host.thumbstickPlacement.value
        try {
            host.closePlacesDrawer()
            host.setThumbstickPlacement(ThumbstickPlacement.LEFT)

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalLayoutDirection provides direction,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(
                                host = host,
                                selection = selection,
                            )
                        }
                    }
                }
            }

            // 1. BOOK LTR + LEFT thumbstick: MOVEMENT_PAD in LEADING, ACTION_CLUSTER in TRAILING
            composeRule.waitForIdle()
            val moveLeftLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MOVEMENT_PAD.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val actionLeftLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.ACTION_CLUSTER.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertInBookPane("MOVEMENT_PAD LEFT LTR", moveLeftLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
            assertInBookPane("ACTION_CLUSTER LEFT LTR", actionLeftLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.TRAILING)

            // 2. Swap thumbstickPlacement -> RIGHT: MOVEMENT_PAD moves to TRAILING, ACTION_CLUSTER moves to LEADING
            composeRule.runOnUiThread { host.setThumbstickPlacement(ThumbstickPlacement.RIGHT) }
            composeRule.waitForIdle()
            val moveRightLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MOVEMENT_PAD.key}")
                .getUnclippedBoundsInRoot()
            val actionRightLtr = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.ACTION_CLUSTER.key}")
                .getUnclippedBoundsInRoot()
            assertInBookPane("MOVEMENT_PAD RIGHT LTR", moveRightLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.TRAILING)
            assertInBookPane("ACTION_CLUSTER RIGHT LTR", actionRightLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)

            // 3. BOOK RTL + RIGHT thumbstick: panes mirror cleanly across the vertical crease
            composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
            composeRule.waitForIdle()
            val moveRightRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MOVEMENT_PAD.key}")
                .getUnclippedBoundsInRoot()
            val actionRightRtl = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.ACTION_CLUSTER.key}")
                .getUnclippedBoundsInRoot()
            assertInBookPane("MOVEMENT_PAD RIGHT RTL", moveRightRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.TRAILING)
            assertInBookPane("ACTION_CLUSTER RIGHT RTL", actionRightRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)

            // 4. TABLETOP: both bottom control clusters stay below the horizontal crease
            composeRule.runOnUiThread {
                direction = LayoutDirection.Ltr
                posture = tabletopPosture
            }
            composeRule.waitForIdle()
            val moveTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MOVEMENT_PAD.key}")
                .getUnclippedBoundsInRoot()
            val actionTabletop = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.ACTION_CLUSTER.key}")
                .getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("MOVEMENT_PAD TABLETOP", moveTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
            assertDisjointFromTabletopHinge("ACTION_CLUSTER TABLETOP", actionTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
        } finally {
            host.setThumbstickPlacement(originalThumbstickPlacement)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun scriptDialogMacroReplayBannerAvoidsHingeInBookLtrRtlAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        val socialField = host.session.javaClass.getDeclaredField("socialState").apply {
            isAccessible = true
        }
        val socialState = checkNotNull(socialField.get(host.session))
        val replayFlowField = socialState.javaClass.getDeclaredField("_scriptDialogMacroReplay").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val replayFlow = replayFlowField.get(socialState) as MutableStateFlow<ScriptDialogMacroReplayState>
        val originalReplayState = replayFlow.value
        try {
            replayFlow.value = ScriptDialogMacroReplayState.Running(
                macroName = "Foldable Dance Macro",
                objectId = UUID.fromString("22222222-3333-4444-5555-666666666666"),
                steps = listOf(
                    ScriptDialogMacroStep(kind = ScriptDialogMacroStepKind.BUTTON, value = "Play"),
                    ScriptDialogMacroStep(kind = ScriptDialogMacroStepKind.BUTTON, value = "Confirm"),
                ),
                currentStepIndex = 0,
                waitingForNextDialog = true,
                stepStartedAtMs = 1_700_000_000_000L,
            )

            composeRule.setContent {
                density = LocalDensity.current
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalLayoutDirection provides direction,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            SystemDialogSheetHost(
                                host = host,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }

            // 1. BOOK LTR: banner stays inside trailing (physical right) pane
            composeRule.waitForIdle()
            val bannerLtr = composeRule.onNodeWithTag("script_dialog_macro_replay_status")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertInBookPane("ScriptDialogMacroReplayBanner BOOK LTR", bannerLtr, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.TRAILING)

            // 2. BOOK RTL: banner stays inside trailing (physical left) pane
            composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
            composeRule.waitForIdle()
            val bannerRtl = composeRule.onNodeWithTag("script_dialog_macro_replay_status")
                .getUnclippedBoundsInRoot()
            assertInBookPane("ScriptDialogMacroReplayBanner BOOK RTL", bannerRtl, density, bookHinge, bookPosture, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.TRAILING)

            // 3. TABLETOP: banner stays inside lower pane below the horizontal crease
            composeRule.runOnUiThread {
                direction = LayoutDirection.Ltr
                posture = tabletopPosture
            }
            composeRule.waitForIdle()
            val bannerTabletop = composeRule.onNodeWithTag("script_dialog_macro_replay_status")
                .getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("ScriptDialogMacroReplayBanner TABLETOP", bannerTabletop, density, tabletopHinge, tabletopPosture, expectUpperPane = false)
        } finally {
            replayFlow.value = originalReplayState
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldDockedBottomCenterColumnRoutesToLeadingPaneWhenTrailingDrawerActiveInBookLtrAndRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        val isSeatedField = host.session.javaClass.getDeclaredField("_isSeated").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val isSeatedFlow = isSeatedField.get(host.session) as MutableStateFlow<Boolean>
        val originalSeated = isSeatedFlow.value

        try {
            host.closePlacesDrawer()
            isSeatedFlow.value = true

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalLayoutDirection provides direction,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(
                                host = host,
                                selection = selection,
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.openPlacesDrawer(PlacesTab.DESTINATIONS)
            }
            composeRule.waitForIdle()

            // 1. BOOK LTR: trailing drawer in TRAILING (physical right), Stand Up in LEADING (physical left)
            val ltrDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val ltrStandUp = composeRule.onNodeWithTag("world_stand_up_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertInBookPane(
                label = "Docked trailing drawer BOOK LTR",
                boundsDp = ltrDrawer,
                density = density,
                hingeBoundsPx = bookHinge,
                posture = bookPosture,
                layoutDirection = LayoutDirection.Ltr,
                horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
            )
            assertInBookPane(
                label = "Stand Up button BOOK LTR with active drawer",
                boundsDp = ltrStandUp,
                density = density,
                hingeBoundsPx = bookHinge,
                posture = bookPosture,
                layoutDirection = LayoutDirection.Ltr,
                horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
            )
            assertNonOverlapping("BOOK LTR drawer vs Stand Up button", ltrDrawer, ltrStandUp)

            // 2. BOOK RTL: trailing drawer in TRAILING (physical left), Stand Up in LEADING (physical right)
            composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
            composeRule.waitForIdle()
            val rtlDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val rtlStandUp = composeRule.onNodeWithTag("world_stand_up_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertInBookPane(
                label = "Docked trailing drawer BOOK RTL",
                boundsDp = rtlDrawer,
                density = density,
                hingeBoundsPx = bookHinge,
                posture = bookPosture,
                layoutDirection = LayoutDirection.Rtl,
                horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
            )
            assertInBookPane(
                label = "Stand Up button BOOK RTL with active drawer",
                boundsDp = rtlStandUp,
                density = density,
                hingeBoundsPx = bookHinge,
                posture = bookPosture,
                layoutDirection = LayoutDirection.Rtl,
                horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
            )
            assertNonOverlapping("BOOK RTL drawer vs Stand Up button", rtlDrawer, rtlStandUp)

            // 3. Closing the trailing drawer returns Stand Up to TRAILING in BOOK posture
            composeRule.runOnUiThread {
                direction = LayoutDirection.Ltr
                host.closePlacesDrawer()
            }
            composeRule.waitForIdle()
            val closedStandUp = composeRule.onNodeWithTag("world_stand_up_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertInBookPane(
                label = "Stand Up button BOOK LTR without active drawer",
                boundsDp = closedStandUp,
                density = density,
                hingeBoundsPx = bookHinge,
                posture = bookPosture,
                layoutDirection = LayoutDirection.Ltr,
                horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
            )
        } finally {
            isSeatedFlow.value = originalSeated
            host.closePlacesDrawer()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldTopCenterBannerSlotAvoidsDockedTrailingDrawerInBookLtrRtlTabletopAndFlat() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(DevicePostureKind.BOOK, bookHinge, true, FoldingFeature.OcclusionType.FULL)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(DevicePostureKind.TABLETOP, tabletopHinge, true, FoldingFeature.OcclusionType.FULL)
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            val renderer = remember { FakeWorldRenderEngine() }
            val focusRequester = remember { FocusRequester() }
            CompositionLocalProvider(LocalWindowPosture provides posture, LocalLayoutDirection provides direction) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldTopCenterBannerSlot(
                            activeTopBanner = TopCenterBannerKind.CAPTURE_STATUS,
                            zenMode = false,
                            hudTopClearance = 66.dp,
                            topBannerMaxWidth = 460.dp,
                            topBannerEndPadding = 340.dp,
                            dockedTrailingDrawerActive = true,
                            onHeightChanged = {},
                            host = app.host,
                            renderer = renderer,
                            wornHuds = emptyList(),
                            displayedHud = null,
                            hudScalePercent = 100,
                            onHudScalePercentChange = {},
                            onExitHudEditLayoutMode = {},
                            hasCustom2dHudPositions = false,
                            onReset2dHudLayout = {},
                            onExitHud2dEditLayoutMode = {},
                            onCancelDiagnosticPick = {},
                            mcpStatus = McpRuntimeStatus.Stopped,
                            mcpKillSwitchEngaged = false,
                            mcpPendingApprovals = emptyList(),
                            mcpKillChipFocusRequester = focusRequester,
                            renderBackendStatus = RenderBackendStatus(),
                            onOpenGraphicsSettings = {},
                            miniMapState = MiniMapState(),
                            autoPilotState = AutoPilotState.Idle,
                            captureStatus = "Saving high-resolution snapshot to gallery...",
                            captureInProgress = false,
                            onDismissCaptureStatus = {},
                            onResumeFreezeFrame = {},
                            camMode = CameraMode.ORBIT,
                            camFocusTarget = null,
                            griefPanicShield = GriefPanicShieldState(),
                            griefGuardState = GriefGuardState(),
                            onOpenGriefGuardTray = {},
                        )
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                            paneContentAlignment = Alignment.TopEnd,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Box(Modifier.size(width = 300.dp, height = 420.dp).testTag("world_docked_trailing_drawer_slot"))
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrBanner = composeRule.onNodeWithTag("world_top_center_banner_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        val ltrDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("Banner BOOK LTR", ltrBanner, density, bookHinge, bookPosture, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK LTR banner vs docked drawer", ltrBanner, ltrDrawer)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlBanner = composeRule.onNodeWithTag("world_top_center_banner_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        val rtlDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("Banner BOOK RTL", rtlBanner, density, bookHinge, bookPosture, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK RTL banner vs docked drawer", rtlBanner, rtlDrawer)

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val tabletopBanner = composeRule.onNodeWithTag("world_top_center_banner_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("Banner TABLETOP", tabletopBanner, density, tabletopHinge, tabletopPosture, expectUpperPane = true)

        composeRule.runOnUiThread { posture = WindowPostureState() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_top_center_banner_slot").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun worldChatBarOnFoldableBook840dpKeeps48dpRangeToggleAndNonCollapsedLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 1200)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            val focusRequester = remember { FocusRequester() }
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            paneContentAlignment = Alignment.BottomCenter,
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            val chatBarMaxWidth = computeChatBarMaxWidthDp(
                                viewportWidthDp = 840.dp,
                                viewportHeightDp = 1200.dp,
                                hasDesktopTaskbar = false,
                                safePaneWidthDp = overlayMetrics.paneWidthDp,
                            )
                            Box(
                                modifier = Modifier
                                    .widthIn(max = chatBarMaxWidth)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                WorldChatBar(
                                    host = app.host,
                                    focusRequester = focusRequester,
                                    onOpenFullChat = {},
                                    compactLayout = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val chatBarBounds = composeRule.onNodeWithTag("world_chat_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            label = "WorldChatBar BOOK 840dp LTR",
            boundsDp = chatBarBounds,
            density = density,
            hingeBoundsPx = bookHinge,
            posture = bookPosture,
            expectedSide = LayoutDirection.Ltr,
        )

        val rangeToggleBounds = composeRule.onNodeWithTag("world_chat_range_toggle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val rangeToggleWidth = rangeToggleBounds.right - rangeToggleBounds.left
        val rangeToggleHeight = rangeToggleBounds.bottom - rangeToggleBounds.top
        assertTrue(
            "world_chat_range_toggle width must be >= 48dp (got $rangeToggleWidth)",
            rangeToggleWidth >= 48.dp,
        )
        assertTrue(
            "world_chat_range_toggle height must be >= 48dp (got $rangeToggleHeight)",
            rangeToggleHeight >= 48.dp,
        )

        val sayBounds = composeRule.onNodeWithText("Say", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Say label must not collapse horizontally (bounds=$sayBounds)", (sayBounds.right - sayBounds.left) > 0.dp)
        assertTrue("Say label must not collapse vertically (bounds=$sayBounds)", (sayBounds.bottom - sayBounds.top) > 0.dp)

        val channelBounds = composeRule.onNodeWithTag("world_chat_channel_label", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "world_chat_channel_label must not collapse horizontally (bounds=$channelBounds)",
            (channelBounds.right - channelBounds.left) > 0.dp,
        )
        assertTrue(
            "world_chat_channel_label must not collapse vertically (bounds=$channelBounds)",
            (channelBounds.bottom - channelBounds.top) > 0.dp,
        )
    }

    private fun assertNonOverlapping(label: String, first: DpRect, second: DpRect) {
        val overlapsHorizontally = first.left < second.right && second.left < first.right
        val overlapsVertically = first.top < second.bottom && second.top < first.bottom
        assertTrue("$label must not overlap (first=$first, second=$second)", !(overlapsHorizontally && overlapsVertically))
    }
}
