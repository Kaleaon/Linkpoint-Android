package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class HoistedDesktopCameraHudCustomPositionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveHoistedDesktopCameraHudBoundsHonorsCustomAndSuspensionRules() {
        val sampleBounds = HudRect(left = 48f, top = 72f, right = 260f, bottom = 210f)
        assertEquals(
            sampleBounds,
            resolveHoistedDesktopCameraHudBounds(
                resolvedBounds = sampleBounds,
                hasCustomPosition = true,
                suspendCustomPositions = false,
            ),
        )
        assertNull(
            resolveHoistedDesktopCameraHudBounds(
                resolvedBounds = sampleBounds,
                hasCustomPosition = false,
                suspendCustomPositions = false,
            ),
        )
        assertNull(
            resolveHoistedDesktopCameraHudBounds(
                resolvedBounds = sampleBounds,
                hasCustomPosition = true,
                suspendCustomPositions = true,
            ),
        )
        assertNull(
            resolveHoistedDesktopCameraHudBounds(
                resolvedBounds = null,
                hasCustomPosition = true,
                suspendCustomPositions = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun hoistedCameraHudPersistsCustomPositionAcrossEditModeExitAndRestoresDefaultOnClear() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val prevCamHud = host.desktopCameraHudVisible.value
        val prevZen = host.layoutState.value.zen
        val prevLayout = host.hudOverlayLayoutSettings.value
        val engine = FakeWorldRenderEngine().apply { cameraRig.resetToDefault(0f) }
        val bridge = DesktopCameraHudOverlayBridge()

        try {
            host.setDesktopCameraHudVisible(true)
            val _ = host.layoutPackController.setZen(false)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.PORTRAIT)
            host.setHudDesktopCameraHudScale(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)

            composeRule.setContent {
                HoistedDesktopCameraHudTestHarness(
                    host = host,
                    engine = engine,
                    modalOpen = false,
                    onDismissModal = {},
                    onInventoryBodyClick = {},
                    bridge = bridge,
                )
            }
            composeRule.waitForIdle()

            // Default mode without saved custom position uses Alignment.BottomEnd and null resolvedBounds.
            assertNull(bridge.resolvedBounds)
            val defaultBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val overlayBounds = composeRule.onNodeWithTag("desktop_camera_hud_overlay")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Default hoisted camera HUD should be in the bottom-right quadrant, got $defaultBounds in $overlayBounds",
                defaultBounds.left > overlayBounds.width / 2 && defaultBounds.top > overlayBounds.height / 2,
            )

            // Save a custom top-left position and enter 2D layout edit mode so WorldHud2dClusterSlot renders it.
            val customPos = Hud2dClusterPosition(x = 0.08f, y = 0.22f)
            composeRule.runOnIdle {
                host.setHud2dClusterPosition(
                    clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                    position = customPos,
                    orientation = Hud2dLayoutOrientation.LANDSCAPE,
                )
                host.requestHud2dEditLayoutMode()
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_hud_2d_edit_done").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithTag("desktop_camera_hud").assertCountEquals(1)
            val editModeBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            // Exit 2D layout edit mode; hoisting resumes and must keep exact coordinate parity with edit mode.
            val _ = composeRule.onNodeWithTag("world_hud_2d_edit_done").performClick()
            composeRule.waitForIdle()

            val resolvedBounds = bridge.resolvedBounds
            assertNotNull("Expected hoisted bridge to hold resolved custom bounds after exiting edit mode", resolvedBounds)
            val hoistedCustomBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Hoisted camera HUD left (${hoistedCustomBounds.left}) should match edit-mode slot left (${editModeBounds.left})",
                abs(hoistedCustomBounds.left.value - editModeBounds.left.value) <= 2f,
            )
            assertTrue(
                "Hoisted camera HUD top (${hoistedCustomBounds.top}) should match edit-mode slot top (${editModeBounds.top})",
                abs(hoistedCustomBounds.top.value - editModeBounds.top.value) <= 2f,
            )
            assertTrue(
                "Hoisted camera HUD should match solver resolvedBounds.left (${resolvedBounds!!.left})",
                abs((hoistedCustomBounds.left - overlayBounds.left).value - resolvedBounds.left) <= 2f,
            )
            assertTrue(
                "Hoisted camera HUD should match solver resolvedBounds.top (${resolvedBounds.top})",
                abs((hoistedCustomBounds.top - overlayBounds.top).value - resolvedBounds.top) <= 2f,
            )

            // Clearing the custom position restores default BottomEnd placement.
            composeRule.runOnIdle {
                host.clearHud2dClusterPosition(
                    clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                    orientation = Hud2dLayoutOrientation.LANDSCAPE,
                )
            }
            composeRule.waitForIdle()

            assertNull(bridge.resolvedBounds)
            val restoredBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Cleared custom position should restore default left (${defaultBounds.left}), got ${restoredBounds.left}",
                abs(restoredBounds.left.value - defaultBounds.left.value) <= 2f,
            )
            assertTrue(
                "Cleared custom position should restore default top (${defaultBounds.top}), got ${restoredBounds.top}",
                abs(restoredBounds.top.value - defaultBounds.top.value) <= 2f,
            )
        } finally {
            host.updateHudOverlayLayoutSettings { prevLayout }
            val _ = host.layoutPackController.setZen(prevZen)
            host.setDesktopCameraHudVisible(prevCamHud)
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun hoistedCameraHudReportsLiveSizeOnColdLaunchScaleChangeAndAvoidsSiblingCollision() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val prevCamHud = host.desktopCameraHudVisible.value
        val prevZen = host.layoutState.value.zen
        val prevLayout = host.hudOverlayLayoutSettings.value
        val engine = FakeWorldRenderEngine().apply { cameraRig.resetToDefault(0f) }
        val bridge = DesktopCameraHudOverlayBridge()

        try {
            host.setDesktopCameraHudVisible(true)
            val _ = host.layoutPackController.setZen(false)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
            host.setHudDesktopCameraHudScale(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)
            // Place both DESKTOP_CAMERA_HUD and ACTION_CLUSTER at the same custom coordinates on cold launch.
            val sharedPos = Hud2dClusterPosition(x = 0.2f, y = 0.35f)
            host.setHud2dClusterPosition(
                clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                position = sharedPos,
                orientation = Hud2dLayoutOrientation.LANDSCAPE,
            )
            host.setHud2dClusterPosition(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                position = sharedPos,
                orientation = Hud2dLayoutOrientation.LANDSCAPE,
            )

            composeRule.setContent {
                HoistedDesktopCameraHudTestHarness(
                    host = host,
                    engine = engine,
                    modalOpen = false,
                    onDismissModal = {},
                    onInventoryBodyClick = {},
                    bridge = bridge,
                )
            }
            composeRule.waitForIdle()

            val initialResolved = bridge.resolvedBounds
            assertNotNull("Cold launch with saved custom position should resolve bounds", initialResolved)
            val initialHudBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            // Live measured dimensions must replace the 48dp fallback size in the solver.
            assertTrue(
                "Resolved width (${initialResolved!!.width}) should reflect live panel width (${initialHudBounds.width.value})",
                initialResolved.width > 100f && abs(initialResolved.width - initialHudBounds.width.value) <= 4f,
            )
            assertTrue(
                "Resolved height (${initialResolved.height}) should reflect live panel height (${initialHudBounds.height.value})",
                initialResolved.height > 80f && abs(initialResolved.height - initialHudBounds.height.value) <= 4f,
            )

            // Sibling ACTION_CLUSTER must not overlap the rendered hoisted DesktopCameraHud.
            val actionClusterNodes = composeRule.onAllNodesWithTag("world_hud_2d_cluster_${Hud2dClusterId.ACTION_CLUSTER.key}")
            assertTrue(
                "Expected sibling ACTION_CLUSTER to be present in semantics tree before checking overlap",
                actionClusterNodes.fetchSemanticsNodes().isNotEmpty(),
            )
            val actionBounds = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.ACTION_CLUSTER.key}")
                .getUnclippedBoundsInRoot()
            val overlaps = initialHudBounds.left < actionBounds.right &&
                initialHudBounds.right > actionBounds.left &&
                initialHudBounds.top < actionBounds.bottom &&
                initialHudBounds.bottom > actionBounds.top
            assertTrue(
                "Sibling ACTION_CLUSTER ($actionBounds) must not overlap hoisted DesktopCameraHud ($initialHudBounds)",
                !overlaps,
            )

            // Increasing HUD scale updates measured dimensions reported to the solver.
            composeRule.runOnIdle {
                host.setHudDesktopCameraHudScale(1.35f)
            }
            composeRule.waitForIdle()

            val scaledResolved = bridge.resolvedBounds
            val scaledHudBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertNotNull(scaledResolved)
            assertTrue(
                "Scaled resolved width (${scaledResolved!!.width}) should grow beyond initial (${initialResolved.width})",
                scaledResolved.width > initialResolved.width + 4f,
            )
            assertTrue(
                "Scaled resolved width (${scaledResolved.width}) should track rendered width (${scaledHudBounds.width.value})",
                abs(scaledResolved.width - scaledHudBounds.width.value) <= 4f,
            )
        } finally {
            host.updateHudOverlayLayoutSettings { prevLayout }
            val _ = host.layoutPackController.setZen(prevZen)
            host.setDesktopCameraHudVisible(prevCamHud)
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun hoistedCameraHudPreservesPhysicalCoordinatesInRtlAndSuspendsInFoldableOrOneHanded() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val prevCamHud = host.desktopCameraHudVisible.value
        val prevZen = host.layoutState.value.zen
        val prevLayout = host.hudOverlayLayoutSettings.value
        val engine = FakeWorldRenderEngine().apply { cameraRig.resetToDefault(0f) }
        val bridge = DesktopCameraHudOverlayBridge()
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var posture by mutableStateOf(WindowPostureState.FLAT)

        try {
            host.setDesktopCameraHudVisible(true)
            val _ = host.layoutPackController.setZen(false)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
            host.setHudOneHandedMode(OneHandedHudMode.OFF)
            host.setHud2dClusterPosition(
                clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                position = Hud2dClusterPosition(x = 0.05f, y = 0.25f),
                orientation = Hud2dLayoutOrientation.LANDSCAPE,
            )

            composeRule.setContent {
                CompositionLocalProvider(
                    LocalLayoutDirection provides layoutDirection,
                    LocalWindowPosture provides posture,
                ) {
                    HoistedDesktopCameraHudTestHarness(
                        host = host,
                        engine = engine,
                        modalOpen = false,
                        onDismissModal = {},
                        onInventoryBodyClick = {},
                        bridge = bridge,
                    )
                }
            }
            composeRule.waitForIdle()

            val ltrBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertNotNull(bridge.resolvedBounds)

            // Switching to RTL must keep physical coordinates unchanged (no horizontal flip).
            composeRule.runOnIdle {
                layoutDirection = LayoutDirection.Rtl
            }
            composeRule.waitForIdle()

            val rtlBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "RTL physical left (${rtlBounds.left}) must match LTR left (${ltrBounds.left})",
                abs(rtlBounds.left.value - ltrBounds.left.value) <= 2f,
            )
            assertTrue(
                "RTL physical top (${rtlBounds.top}) must match LTR top (${ltrBounds.top})",
                abs(rtlBounds.top.value - ltrBounds.top.value) <= 2f,
            )

            // Constrained BOOK foldable posture suspends custom positions.
            composeRule.runOnIdle {
                layoutDirection = LayoutDirection.Ltr
                posture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    hingeBoundsPx = HingeBoundsPx(left = 700, top = 0, right = 740, bottom = 900),
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                )
            }
            composeRule.waitForIdle()
            assertNull("Constrained BOOK posture must suspend custom hoisted camera HUD bounds", bridge.resolvedBounds)

            // Constrained TABLETOP foldable posture also suspends custom positions.
            composeRule.runOnIdle {
                posture = WindowPostureState(
                    kind = DevicePostureKind.TABLETOP,
                    hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 1440, bottom = 470),
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                )
            }
            composeRule.waitForIdle()
            assertNull("Constrained TABLETOP posture must suspend custom hoisted camera HUD bounds", bridge.resolvedBounds)

            // Returning to FLAT posture restores the resolved custom bounds.
            composeRule.runOnIdle {
                posture = WindowPostureState.FLAT
            }
            composeRule.waitForIdle()
            assertNotNull("Returning to FLAT posture must restore custom hoisted camera HUD bounds", bridge.resolvedBounds)
        } finally {
            host.updateHudOverlayLayoutSettings { prevLayout }
            val _ = host.layoutPackController.setZen(prevZen)
            host.setDesktopCameraHudVisible(prevCamHud)
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun hoistedCameraHudStaysDisjointFromBookLtrRtlAndTabletopHinges() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val prevCamHud = host.desktopCameraHudVisible.value
        val prevZen = host.layoutState.value.zen
        val prevLayout = host.hudOverlayLayoutSettings.value
        val engine = FakeWorldRenderEngine().apply { cameraRig.resetToDefault(0f) }
        val bridge = DesktopCameraHudOverlayBridge()
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var densityValue = 1f

        try {
            host.setDesktopCameraHudVisible(true)
            val _ = host.layoutPackController.setZen(false)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
            host.setHudOneHandedMode(OneHandedHudMode.OFF)
            host.setHudDesktopCameraHudScale(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)
            // Save a custom position that would straddle a centered hinge if not ignored.
            host.setHud2dClusterPosition(
                clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                position = Hud2dClusterPosition(x = 0.45f, y = 0.45f),
                orientation = Hud2dLayoutOrientation.LANDSCAPE,
            )

            composeRule.setContent {
                densityValue = LocalDensity.current.density
                CompositionLocalProvider(
                    LocalLayoutDirection provides layoutDirection,
                    LocalWindowPosture provides posture,
                ) {
                    HoistedDesktopCameraHudTestHarness(
                        host = host,
                        engine = engine,
                        modalOpen = false,
                        onDismissModal = {},
                        onInventoryBodyClick = {},
                        bridge = bridge,
                    )
                }
            }
            composeRule.waitForIdle()

            val bookHingeLeftDp = 412f
            val bookHingeRightDp = 428f
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = (bookHingeLeftDp * densityValue).toInt(),
                    top = 0,
                    right = (bookHingeRightDp * densityValue).toInt(),
                    bottom = (768f * densityValue).toInt(),
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            )

            // BOOK posture in LTR: trailing pane is physical right [428dp, 840dp].
            composeRule.runOnIdle {
                layoutDirection = LayoutDirection.Ltr
                posture = bookPosture
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_desktop_camera_hud_hinge_pane").assertIsDisplayed()
            val bookLtrBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Hoisted camera HUD in BOOK LTR ($bookLtrBounds) must start at or after hinge right (${bookHingeRightDp}dp)",
                bookLtrBounds.left.value >= bookHingeRightDp - 1.5f,
            )
            assertTrue(
                "Hoisted camera HUD in BOOK LTR ($bookLtrBounds) must fit within 840dp viewport",
                bookLtrBounds.right.value <= 840f + 1.5f,
            )

            // BOOK posture in RTL: trailing pane is physical left [0dp, 412dp].
            composeRule.runOnIdle {
                layoutDirection = LayoutDirection.Rtl
            }
            composeRule.waitForIdle()

            val bookRtlBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Hoisted camera HUD in BOOK RTL ($bookRtlBounds) must stay at or before hinge left (${bookHingeLeftDp}dp)",
                bookRtlBounds.right.value <= bookHingeLeftDp + 1.5f,
            )
            assertTrue(
                "Hoisted camera HUD in BOOK RTL ($bookRtlBounds) must stay within physical left edge",
                bookRtlBounds.left.value >= -1.5f,
            )

            // TABLETOP posture: bottom pane is physical bottom [392dp, 768dp].
            val tabletopHingeTopDp = 376f
            val tabletopHingeBottomDp = 392f
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = (tabletopHingeTopDp * densityValue).toInt(),
                    right = (840f * densityValue).toInt(),
                    bottom = (tabletopHingeBottomDp * densityValue).toInt(),
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            )
            composeRule.runOnIdle {
                layoutDirection = LayoutDirection.Ltr
                posture = tabletopPosture
            }
            composeRule.waitForIdle()

            val tabletopBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Hoisted camera HUD in TABLETOP ($tabletopBounds) must start at or below hinge bottom (${tabletopHingeBottomDp}dp)",
                tabletopBounds.top.value >= tabletopHingeBottomDp - 1.5f,
            )
            assertTrue(
                "Hoisted camera HUD in TABLETOP ($tabletopBounds) must stay within 768dp viewport",
                tabletopBounds.bottom.value <= 768f + 1.5f,
            )
        } finally {
            host.updateHudOverlayLayoutSettings { prevLayout }
            val _ = host.layoutPackController.setZen(prevZen)
            host.setDesktopCameraHudVisible(prevCamHud)
        }
    }
}
