package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose semantics tests verifying migrated one-shot action chips across
 * `app` and `feature-world-tools` expose `Role.Button`, omit `Selected` and `ToggleableState`,
 * meet the `48.dp` minimum touch height, and preserve RLVa `StateDescription` notices across both
 * chip-enabled (`M3_EXPRESSIVE`) and hairline (`METRO`) layout packs (WCAG 2.2 SC 4.1.2).
 */
@RunWith(RobolectricTestRunner::class)
class StatelessActionChipSemanticsRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun touchCockpitSitChipExposesStatelessButtonSemanticsAndPreservesRlvaLockNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)
        var activePack by mutableStateOf(packs.first())
        val cameraRig = CameraRig()
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                inputEnabled = true,
                isSeated = false,
                isGroundSitting = false,
                isFlying = false,
                parcelAllowsFly = true,
                rlvaCanFly = true,
                rlvaCanSitGround = true,
                rlvaCanUnsit = true,
            ),
        )
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )
        var sitClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onSitOnGround = { sitClicks++ },
                    ),
                )
            }
        }

        val rlvaLockedState = app.getString(FeatureWorldToolsR.string.world_rlva_locked_state)

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                driveState = driveState.copy(rlvaCanSitGround = true)
            }
            composeRule.waitForIdle()

            val beforeClicks = sitClicks
            val _ = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground")
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
                .performClick()
            composeRule.waitForIdle()
            assertEquals(beforeClicks + 1, sitClicks)

            composeRule.runOnUiThread {
                driveState = driveState.copy(rlvaCanSitGround = false)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground")
                .assertHeightIsAtLeast(48.dp)
                .assertIsNotEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, rlvaLockedState))
        }
    }

    @Test
    fun inlineSubViewFrontChipExposesStatelessButtonWhileOrbitRemainsSelectable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)
        var activePack by mutableStateOf(packs.first())
        var frontClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                WorldInlineSubViewOverlayHost(
                    host = app.host,
                    worldSubView = "cam",
                    camMode = CameraMode.ORBIT,
                    onSnapFront = { frontClicks++ },
                    onSelectOrbit = {},
                    onSelectMouselook = {},
                )
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
            }
            composeRule.waitForIdle()

            val beforeClicks = frontClicks
            val _ = composeRule.onNodeWithTag("world_inline_cam_front")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
                .performClick()
            composeRule.waitForIdle()
            assertEquals(beforeClicks + 1, frontClicks)

            val _ = composeRule.onNodeWithTag("world_inline_cam_orbit")
                .assertHeightIsAtLeast(48.dp)
                .assertIsSelected()
        }
    }

    @Test
    fun hudSitGroundChipExposesStatelessButtonSemanticsAndPreservesRlvaLockNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)
        var activePack by mutableStateOf(packs.first())
        var rlvaCanSitGround by mutableStateOf(true)
        val fakeRenderer = FakeWorldRenderEngine()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                val up = remember { MutableInteractionSource() }
                val down = remember { MutableInteractionSource() }
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldCamFlyActionCluster(
                        host = app.host,
                        renderer = fakeRenderer,
                        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
                        extraHudPadH = 0.dp,
                        trailingDrawerClearance = 0.dp,
                        hudBottomClearance = 0.dp,
                        inputEnabled = true,
                        chatMiniFeedExpanded = false,
                        displayedHud = 101L,
                        rlvaCanShowHud = true,
                        hudPanExpanded = false,
                        onHudPanExpandedChange = {},
                        hudEditLayoutMode = false,
                        onHudEditLayoutModeChange = {},
                        onHudScalePercentChange = {},
                        isNarrowActionStack = false,
                        actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
                        isSeated = false,
                        isFlying = false,
                        isConnected = true,
                        isGroundSitting = false,
                        parcelAllowsFly = true,
                        rlvaCanFly = true,
                        rlvaCanSitGround = rlvaCanSitGround,
                        rlvaCanUnsit = true,
                        hapticsEnabled = false,
                        scriptControls = ScriptControlState(),
                        upInteraction = up,
                        downInteraction = down,
                        onPulseVerticalStep = {},
                        onCancelVerticalStep = {},
                        camMode = CameraMode.ORBIT,
                        touchFirePressed = false,
                        onTouchFirePressedChange = {},
                        camControlsExpanded = false,
                        onToggleCameraControls = {},
                        isCameraDecoupled = false,
                        localHoverHeight = 0f,
                        visibleHudIds = listOf(101L),
                        wornHuds = listOf(HudOption(localId = 101L, pointId = 35, label = "HUD", pointName = "Center")),
                        detachedSessionHuds = emptyList(),
                        onOpenHudMenu = {},
                        onSizeChanged = { _, _ -> },
                        hudLowerOffsetActive = false,
                        onToggleHudLowerOffset = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_posture_toggle").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val rlvaLockedState = app.getString(FeatureWorldToolsR.string.world_rlva_locked_state)

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                rlvaCanSitGround = true
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_sit_ground_chip")
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))

            composeRule.runOnUiThread {
                rlvaCanSitGround = false
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_sit_ground_chip")
                .assertHeightIsAtLeast(48.dp)
                .assertIsNotEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, rlvaLockedState))
        }
    }
}
