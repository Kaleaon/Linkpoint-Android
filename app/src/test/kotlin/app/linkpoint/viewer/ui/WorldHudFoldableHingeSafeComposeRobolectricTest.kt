package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.lens.VisualLensOcrEngine
import app.linkpoint.viewer.lens.VisualLensQrEngine
import app.linkpoint.viewer.lens.VisualLensScanner
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.lens.VisualLensHost
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
    fun centeredHud2dClustersVoiceCaptionsMacroStripAndHopItineraryAvoidHingeInBookAndTabletop() {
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
                host.requestHud2dEditLayoutMode()
            }
            composeRule.waitForIdle()

            val centeredClusters = listOf(
                Hud2dClusterId.VOICE_CAPTIONS to false,
                Hud2dClusterId.MACRO_STRIP to false,
                Hud2dClusterId.HOP_ITINERARY to true,
            )

            // BOOK LTR: all centered HUD clusters stay strictly right of the vertical hinge
            for ((clusterId, _) in centeredClusters) {
                val tag = "world_hud_2d_cluster_${clusterId.key}"
                val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertDisjointFromBookHinge(
                    label = "${clusterId.name} BOOK LTR",
                    boundsDp = bounds,
                    density = density,
                    hingeBoundsPx = bookHinge,
                    posture = bookPosture,
                    expectedSide = LayoutDirection.Ltr,
                )
            }

            // BOOK RTL: all centered HUD clusters stay strictly left of the vertical hinge
            composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
            composeRule.waitForIdle()
            for ((clusterId, _) in centeredClusters) {
                val tag = "world_hud_2d_cluster_${clusterId.key}"
                val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertDisjointFromBookHinge(
                    label = "${clusterId.name} BOOK RTL",
                    boundsDp = bounds,
                    density = density,
                    hingeBoundsPx = bookHinge,
                    posture = bookPosture,
                    expectedSide = LayoutDirection.Rtl,
                )
            }

            // TABLETOP: HOP_ITINERARY stays in upper pane; VOICE_CAPTIONS and MACRO_STRIP stay in lower pane
            composeRule.runOnUiThread {
                direction = LayoutDirection.Ltr
                posture = tabletopPosture
            }
            composeRule.waitForIdle()
            for ((clusterId, expectUpperPane) in centeredClusters) {
                val tag = "world_hud_2d_cluster_${clusterId.key}"
                val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertDisjointFromTabletopHinge(
                    label = "${clusterId.name} TABLETOP",
                    boundsDp = bounds,
                    density = density,
                    hingeBoundsPx = tabletopHinge,
                    posture = tabletopPosture,
                    expectUpperPane = expectUpperPane,
                )
            }

            // Verify VOICE_CAPTIONS vertical drag bounds stop strictly before the TABLETOP hinge
            val lowerPaneHeightDp = 440.dp
            val chatBarH = 56.dp
            val captionH = 96.dp
            val bottomPad = 6.dp
            val spacing = 6.dp
            val tabletopVerticalBounds = computeVoiceCaptionVerticalBounds(
                viewportHeightDp = lowerPaneHeightDp,
                topChromeClearanceDp = 0.dp,
                topBannerHeightDp = 0.dp,
                bottomChatBarHeightDp = chatBarH,
                captionHeightDp = captionH,
                bottomPaddingDp = bottomPad,
                interItemSpacingDp = spacing,
            )
            val defaultTopInLowerPane = lowerPaneHeightDp.value - (bottomPad.value + chatBarH.value + spacing.value) - captionH.value
            val maxUpwardTopInLowerPane = defaultTopInLowerPane + tabletopVerticalBounds.minOffsetDp
            assertTrue(
                "VOICE_CAPTIONS upward drag top in lower TABLETOP pane ($maxUpwardTopInLowerPane dp) must stay >= 0.dp (below hinge)",
                maxUpwardTopInLowerPane >= -0.01f,
            )
            assertTrue(
                "VOICE_CAPTIONS upward travel (${tabletopVerticalBounds.minOffsetDp} dp) must be clamped relative to default -260dp",
                tabletopVerticalBounds.minOffsetDp >= VOICE_CAPTION_MIN_OFFSET_DP,
            )
        } finally {
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.PORTRAIT)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun visualLensHostCropOverlayAndSheetAvoidHingeAndClampHeightInBookAndTabletop() {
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
        val longSignText = (1..30).joinToString(separator = "\n") { line ->
            "Sign line $line: Welcome to Sandbox Plaza secondlife://Ahern/128/128/25"
        }
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine { longSignText },
            qrEngine = VisualLensQrEngine { null },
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
                        VisualLensHost(
                            host = host,
                            target = VisualLensSessionTarget.ViewportLens,
                            surfaceViewProvider = { null },
                            onDismiss = {},
                            scannerOverride = scanner,
                            captureSnapshot = { createBitmap(64, 64, Bitmap.Config.ARGB_8888) },
                        )
                    }
                }
            }
        }

        // Wait for crop overlay to appear
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("visual_lens_crop_top_bar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        // Crop canvas stays full-viewport while chrome bars stay disjoint from BOOK LTR hinge
        val canvasBounds = composeRule.onNodeWithTag("visual_lens_crop_canvas").getUnclippedBoundsInRoot()
        assertTrue(
            "VisualLensCropOverlay canvas must span full 720dp width (got ${canvasBounds.right - canvasBounds.left})",
            (canvasBounds.right - canvasBounds.left) >= 719.dp,
        )
        assertDisjointFromBookHinge(
            "VisualLensCropOverlay top bar BOOK LTR",
            composeRule.onNodeWithTag("visual_lens_crop_top_bar").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Ltr,
        )
        assertDisjointFromBookHinge(
            "VisualLensCropOverlay bottom bar BOOK LTR",
            composeRule.onNodeWithTag("visual_lens_crop_bottom_bar").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        // BOOK RTL: both crop bars move to trailing (left) pane
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        assertDisjointFromBookHinge(
            "VisualLensCropOverlay top bar BOOK RTL",
            composeRule.onNodeWithTag("visual_lens_crop_top_bar").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Rtl,
        )
        assertDisjointFromBookHinge(
            "VisualLensCropOverlay bottom bar BOOK RTL",
            composeRule.onNodeWithTag("visual_lens_crop_bottom_bar").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Rtl,
        )

        // TABLETOP: top bar stays in upper pane, bottom bar stays in lower pane
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        assertDisjointFromTabletopHinge(
            "VisualLensCropOverlay top bar TABLETOP",
            composeRule.onNodeWithTag("visual_lens_crop_top_bar").getUnclippedBoundsInRoot(),
            density,
            tabletopHinge,
            tabletopPosture,
            expectUpperPane = true,
        )
        assertDisjointFromTabletopHinge(
            "VisualLensCropOverlay bottom bar TABLETOP",
            composeRule.onNodeWithTag("visual_lens_crop_bottom_bar").getUnclippedBoundsInRoot(),
            density,
            tabletopHinge,
            tabletopPosture,
            expectUpperPane = false,
        )

        // Confirm scan -> VisualLensSheet renders with long OCR text
        val _ = composeRule.onNodeWithTag("visual_lens_crop_scan").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("visual_lens_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        // TABLETOP: VisualLensSheet caps height inside lower pane and never crosses horizontal hinge
        val tabletopSheetBounds = composeRule.onNodeWithTag("visual_lens_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge(
            "VisualLensSheet TABLETOP",
            tabletopSheetBounds,
            density,
            tabletopHinge,
            tabletopPosture,
            expectUpperPane = false,
        )
        assertTrue(
            "VisualLensSheet height (${tabletopSheetBounds.bottom - tabletopSheetBounds.top}) must be clamped below 440dp lower pane",
            (tabletopSheetBounds.bottom - tabletopSheetBounds.top) <= 440.dp,
        )

        // BOOK LTR: VisualLensSheet stays in trailing (right) pane
        composeRule.runOnUiThread {
            posture = bookPosture
            direction = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()
        assertDisjointFromBookHinge(
            "VisualLensSheet BOOK LTR",
            composeRule.onNodeWithTag("visual_lens_sheet").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        // BOOK RTL: VisualLensSheet stays in trailing (left) pane
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        assertDisjointFromBookHinge(
            "VisualLensSheet BOOK RTL",
            composeRule.onNodeWithTag("visual_lens_sheet").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Rtl,
        )
    }
}
