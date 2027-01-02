package app.linkpoint.viewer.ui

import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.speech.RecognitionService
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.voice.DictationState
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Compose Robolectric tests for per-cluster 2D HUD scaling:
 * - Persistence across cold restart via [Prefs] (with clamping of invalid stored floats).
 * - [HudOverlayLayoutControls] renders all 6 cluster sliders, enables Reset when any cluster scale
 *   differs from 1.0f, and resets all 6 to 1.0f on tap.
 * - Changing 2D cluster scales resizes rendered 2D HUD clusters ([WorldMinimapOverlay], [WorldChatBar])
 *   while enforcing >= 48dp touch targets at 75% and keeping worn 3D [MultiHudState] transforms untouched.
 */
@RunWith(RobolectricTestRunner::class)
class HudClusterScaleComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun prefsPersistPerClusterScalesAcrossColdRestartAndClampInvalidValues() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs1 = Prefs(context)
        val saved = HudOverlayLayoutSettings(
            globalScale = 1.15f,
            horizontalPadding = 0.08f,
            topPadding = 0.12f,
            bottomPadding = 0.16f,
            topEssentialsScale = 0.80f,
            movementPadScale = 1.35f,
            actionClusterScale = 0.90f,
            chatBarScale = 1.25f,
            minimapScale = 0.75f,
            perfOverlayScale = 1.40f,
        )
        prefs1.hudOverlayLayoutSettings = saved

        // Simulate cold restart by creating a new Prefs instance backed by the same SharedPreferences.
        val prefs2 = Prefs(context)
        val restored = prefs2.hudOverlayLayoutSettings
        assertEquals(1.15f, restored.globalScale, 1e-4f)
        assertEquals(0.80f, restored.topEssentialsScale, 1e-4f)
        assertEquals(1.35f, restored.movementPadScale, 1e-4f)
        assertEquals(0.90f, restored.actionClusterScale, 1e-4f)
        assertEquals(1.25f, restored.chatBarScale, 1e-4f)
        assertEquals(0.75f, restored.minimapScale, 1e-4f)
        assertEquals(1.40f, restored.perfOverlayScale, 1e-4f)

        // Corrupt persisted floats (out of bounds / NaN) must clamp safely on read.
        val rawSp = context.getSharedPreferences(Prefs.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        rawSp.edit()
            .putFloat("hud_scale_top_essentials", 0.10f)
            .putFloat("hud_scale_movement_pad", 5.0f)
            .putFloat("hud_scale_action_cluster", Float.NaN)
            .apply()

        val clamped = Prefs(context).hudOverlayLayoutSettings
        assertEquals(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE, clamped.topEssentialsScale, 1e-4f)
        assertEquals(HudOverlayLayoutSettings.MAX_CLUSTER_SCALE, clamped.movementPadScale, 1e-4f)
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, clamped.actionClusterScale, 1e-4f)
    }

    @Test
    fun hudOverlayLayoutControlsRendersAllSixClusterSlidersAndResetsAllScalesToDefault() {
        var settings by mutableStateOf(HudOverlayLayoutSettings.DEFAULT)
        var resetCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HudOverlayLayoutControls(
                        settings = settings,
                        onGlobalScaleChange = { settings = settings.copy(globalScale = it).normalized() },
                        onHorizontalPaddingChange = { settings = settings.copy(horizontalPadding = it).normalized() },
                        onTopPaddingChange = { settings = settings.copy(topPadding = it).normalized() },
                        onBottomPaddingChange = { settings = settings.copy(bottomPadding = it).normalized() },
                        onSelectPreset = { settings = settings.withPreset(it) },
                        onTopEssentialsScaleChange = { settings = settings.copy(topEssentialsScale = it).normalized() },
                        onMovementPadScaleChange = { settings = settings.copy(movementPadScale = it).normalized() },
                        onActionClusterScaleChange = { settings = settings.copy(actionClusterScale = it).normalized() },
                        onChatBarScaleChange = { settings = settings.copy(chatBarScale = it).normalized() },
                        onMinimapScaleChange = { settings = settings.copy(minimapScale = it).normalized() },
                        onPerfOverlayScaleChange = { settings = settings.copy(perfOverlayScale = it).normalized() },
                        onReset = {
                            resetCount++
                            settings = HudOverlayLayoutSettings.DEFAULT
                        },
                    )
                }
            }
        }

        // All 6 per-cluster sliders exist
        val clusterSliderTags = listOf(
            "hud_layout_top_essentials_scale_slider",
            "hud_layout_movement_pad_scale_slider",
            "hud_layout_action_cluster_scale_slider",
            "hud_layout_chat_bar_scale_slider",
            "hud_layout_minimap_scale_slider",
            "hud_layout_perf_overlay_scale_slider",
        )
        for (tag in clusterSliderTags) {
            val _ = composeRule.onNodeWithTag(tag).assertExists()
        }

        // At default settings, Reset button is disabled
        val _ = composeRule.onNodeWithTag("hud_layout_reset_button").assertIsNotEnabled()

        // Mutating a single 2D cluster scale enables the Reset button
        composeRule.runOnUiThread {
            settings = settings.copy(minimapScale = 1.35f)
        }
        composeRule.waitForIdle()
        val resetNode = composeRule.onNodeWithTag("hud_layout_reset_button")
        val _ = resetNode.performScrollTo()
        val _ = resetNode.assertIsEnabled()
        val _ = resetNode.performClick()
        composeRule.waitForIdle()

        assertEquals(1, resetCount)
        assertEquals(HudOverlayLayoutSettings.DEFAULT, settings)
        assertTrue(settings.isDefault)
    }

    @Test
    fun scaling2DClustersResizesOverlaysWithoutChangingWorn3DHudGlobalScale() {
        val multiHudState = MultiHudState()
        val _ = multiHudState.reconcileWornHuds(listOf(501L))
        val _ = multiHudState.setGlobalLayout(
            globalScale = 1.10f,
            paddingH = 0f,
            paddingTop = 0f,
            paddingBottom = 0f,
        )
        val initial3DScale = multiHudState.transformFor(501L).scaleFactor

        var layout by mutableStateOf(
            HudOverlayLayoutSettings(
                globalScale = 1.10f,
                minimapScale = 0.75f,
                chatBarScale = 0.75f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val minimapBudget = computeMinimapBudget(
                    viewportWidthDp = 1024.dp,
                    availableHeightDp = 500.dp,
                    scale = layout.minimapScale,
                )
                Box(modifier = Modifier.width(1024.dp)) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        compact = false,
                        canvasSizeOverride = minimapBudget.canvasSizeDp,
                        widthOverride = minimapBudget.widthDp,
                    )
                }
            }
        }

        val smallBounds = composeRule.onNodeWithTag("world_minimap_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        // Even at 75% scale, interactive minimap buttons preserve >= 48dp touch target
        val _ = composeRule.onNodeWithTag("minimap_close_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("minimap_zoom_button").assertHeightIsAtLeast(48.dp)

        // Increase 2D minimapScale to 140% without changing globalScale
        composeRule.runOnUiThread {
            layout = layout.copy(minimapScale = 1.40f)
        }
        composeRule.waitForIdle()

        val largeBounds = composeRule.onNodeWithTag("world_minimap_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "2D minimap width must grow when minimapScale increases (${largeBounds.width} > ${smallBounds.width})",
            largeBounds.width > smallBounds.width,
        )
        assertTrue(
            "2D minimap height must grow when minimapScale increases (${largeBounds.height} > ${smallBounds.height})",
            largeBounds.height > smallBounds.height,
        )

        // Re-applying layout to MultiHudState with only globalScale + padding leaves 3D HUD scale unchanged
        val _ = multiHudState.setGlobalLayout(
            globalScale = layout.globalScale,
            paddingH = layout.horizontalPadding,
            paddingTop = layout.topPadding,
            paddingBottom = layout.bottomPadding,
        )
        assertEquals(
            "Worn 3D HUD globalScale transform must remain unchanged when 2D cluster scales change",
            initial3DScale,
            multiHudState.transformFor(501L).scaleFactor,
            1e-5f,
        )
    }

    @Test
    fun movementPadHorizontalModeToggleScalesWithMovementClusterScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var movementScale by mutableFloatStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val movementButtonSize = computeScaledTouchTargetDp(scale = movementScale)
                val movementSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = movementScale)
                val joystickDiameter = computeJoystickDiameter(
                    viewportWidthDp = 960.dp,
                    viewportHeightDp = 720.dp,
                    scale = movementScale,
                )
                val dpadButtonSize = computeDpadButtonSizeDp(
                    viewportWidthDp = 960.dp,
                    viewportHeightDp = 720.dp,
                    scale = movementScale,
                )
                val fwd = remember { MutableInteractionSource() }
                val left = remember { MutableInteractionSource() }
                val right = remember { MutableInteractionSource() }
                val back = remember { MutableInteractionSource() }
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldMovementPadOverlay(
                        host = app.host,
                        isConnected = true,
                        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
                        extraHudPadH = 0.dp,
                        trailingDrawerClearance = 0.dp,
                        hudBottomClearance = 0.dp,
                        hudEditLayoutMode = false,
                        hardwareInputEnabled = false,
                        chatMiniFeedExpanded = false,
                        movementPadRevealed = true,
                        onMovementPadRevealedChange = {},
                        movementControlStyle = MovementControlStyle.JOYSTICK,
                        camMode = CameraMode.ORBIT,
                        alwaysRun = false,
                        rlvaCanAlwaysRun = true,
                        hapticsEnabled = false,
                        joystickHorizontalMode = JoystickHorizontalMode.TURN,
                        isNarrowActionStack = false,
                        isTabletViewport = true,
                        joystickDiameter = joystickDiameter,
                        dpadButtonSize = dpadButtonSize,
                        movementButtonSize = movementButtonSize,
                        movementSpacing = movementSpacing,
                        onTouchJoystickStateChange = {},
                        onPulseForwardStep = {},
                        onPulseTurnStep = {},
                        onPulseStrafeStep = {},
                        fwdInteraction = fwd,
                        leftInteraction = left,
                        rightInteraction = right,
                        backInteraction = back,
                        onSizeChanged = { _, _ -> },
                    )
                }
            }
        }

        val toggleNode = composeRule.onNodeWithTag("world_joystick_horizontal_mode_toggle")
        val _ = toggleNode.assertIsDisplayed()
        val _ = toggleNode.assertWidthIsAtLeast(48.dp)
        val _ = toggleNode.assertHeightIsAtLeast(48.dp)
        val compactBounds = toggleNode.getUnclippedBoundsInRoot()

        composeRule.runOnUiThread {
            movementScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE
        }
        composeRule.waitForIdle()

        val scaledBounds = toggleNode.getUnclippedBoundsInRoot()
        assertTrue(
            "world_joystick_horizontal_mode_toggle width must grow above 48.dp at 1.40x (actual=${scaledBounds.width})",
            scaledBounds.width > 48.dp,
        )
        assertTrue(
            "world_joystick_horizontal_mode_toggle height must grow above 48.dp at 1.40x (actual=${scaledBounds.height})",
            scaledBounds.height > 48.dp,
        )
        assertTrue(
            "world_joystick_horizontal_mode_toggle must grow from 0.75x to 1.40x (${scaledBounds.height} > ${compactBounds.height})",
            scaledBounds.height > compactBounds.height,
        )
    }

    @Test
    fun actionClusterControlsScaleAbove48DpAt140PercentAndPreserveFloorAt75Percent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeRenderer = FakeWorldRenderEngine()
        var actionScale by mutableFloatStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val actionChipMinHeight = computeScaledTouchTargetDp(scale = actionScale)
                val actionSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = actionScale)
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
                        chatMiniFeedExpanded = false,
                        displayedHud = 101L,
                        rlvaCanShowHud = true,
                        hudPanExpanded = true,
                        onHudPanExpandedChange = {},
                        hudEditLayoutMode = true,
                        onHudEditLayoutModeChange = {},
                        onHudScalePercentChange = {},
                        isNarrowActionStack = false,
                        actionChipMinHeight = actionChipMinHeight,
                        actionSpacing = actionSpacing,
                        isSeated = false,
                        isFlying = false,
                        isConnected = true,
                        isGroundSitting = false,
                        parcelAllowsFly = true,
                        rlvaCanFly = true,
                        rlvaCanSitGround = true,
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
                    )
                }
            }
        }

        val scaledTags = listOf(
            "world_posture_toggle",
            "world_hud_button",
            "world_hud_adjust_toggle",
            "world_hud_pan_toggle",
            "world_hud_scale_up",
            "world_hud_pan_up",
        )
        val compactHeights = scaledTags.associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            val _ = node.assertHeightIsAtLeast(48.dp)
            node.getUnclippedBoundsInRoot().height
        }

        composeRule.runOnUiThread {
            actionScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE
        }
        composeRule.waitForIdle()

        for (tag in scaledTags) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "$tag height must grow above 48.dp at 1.40x scale (actual=${bounds.height})",
                bounds.height > 48.dp,
            )
            assertTrue(
                "$tag height must grow from 0.75x to 1.40x (${bounds.height} > ${compactHeights.getValue(tag)})",
                bounds.height > compactHeights.getValue(tag),
            )
        }
        val postureBounds = composeRule.onNodeWithTag("world_posture_toggle").getUnclippedBoundsInRoot()
        assertTrue(
            "world_posture_toggle square width must grow above 48.dp at 1.40x (actual=${postureBounds.width})",
            postureBounds.width > 48.dp,
        )
    }

    @Test
    fun topEssentialsVoiceAndContextualChipsScaleWithTopEssentialsScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val voice = host.session.voice
        val stateField = VoiceController::class.java.getDeclaredField("_state")
        stateField.isAccessible = true

        @Suppress("UNCHECKED_CAST")
        val voiceStateFlow = stateField.get(voice) as MutableStateFlow<VoiceSessionState>
        val originalVoiceState = voiceStateFlow.value
        val originalLayout = host.hudOverlayLayoutSettings.value
        val originalFilter = host.renderDebugFilter.value

        try {
            voiceStateFlow.value = VoiceSessionState.FAILED
            host.setHighlightTransparent(true)
            host.hudOverlayLayoutSettings.value = originalLayout.copy(
                topEssentialsScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                    Box(modifier = Modifier.width(1024.dp)) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                        )
                    }
                }
            }

            val topChipTags = listOf(
                "voice_cockpit_pill",
                "voice_mixer_open",
                "world_clear_overlays_chip",
            )
            val compactHeights = topChipTags.associateWith { tag ->
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertIsDisplayed()
                val _ = node.assertHeightIsAtLeast(48.dp)
                node.getUnclippedBoundsInRoot().height
            }

            composeRule.runOnUiThread {
                host.hudOverlayLayoutSettings.value = originalLayout.copy(
                    topEssentialsScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                )
            }
            composeRule.waitForIdle()

            for (tag in topChipTags) {
                val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                assertTrue(
                    "$tag height must grow above 48.dp at 1.40x topEssentialsScale (actual=${bounds.height})",
                    bounds.height > 48.dp,
                )
                assertTrue(
                    "$tag height must grow from 0.75x to 1.40x (${bounds.height} > ${compactHeights.getValue(tag)})",
                    bounds.height > compactHeights.getValue(tag),
                )
            }
        } finally {
            voiceStateFlow.value = originalVoiceState
            host.hudOverlayLayoutSettings.value = originalLayout
            host.renderDebugFilter.value = originalFilter
        }
    }

    @Test
    fun worldScriptDebugHudChipScalesWithTopEssentialsMinHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var chipMinHeight by mutableStateOf(computeScaledTouchTargetDp(scale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldScriptDebugHudChip(
                    host = app.host,
                    active = true,
                    onClick = {},
                    minHeight = chipMinHeight,
                )
            }
        }

        val chip = composeRule.onNodeWithTag("world_script_debug_chip")
        val _ = chip.assertIsDisplayed()
        val _ = chip.assertHeightIsAtLeast(48.dp)
        val compactBounds = chip.getUnclippedBoundsInRoot()

        composeRule.runOnUiThread {
            chipMinHeight = computeScaledTouchTargetDp(scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE)
        }
        composeRule.waitForIdle()

        val scaledBounds = chip.getUnclippedBoundsInRoot()
        assertTrue(
            "world_script_debug_chip must grow above 48.dp at 1.40x scale (actual=${scaledBounds.height})",
            scaledBounds.height > 48.dp,
        )
        assertTrue(
            "world_script_debug_chip must grow from 0.75x to 1.40x (${scaledBounds.height} > ${compactBounds.height})",
            scaledBounds.height > compactBounds.height,
        )
    }

    @Test
    fun voiceCockpitHoldToTalkPillScalesAbove48DpAt140PercentAndPreservesFloorAt75Percent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val voice = host.session.voice
        val stateField = VoiceController::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val listenOnlyField = VoiceController::class.java.getDeclaredField("_listenOnly")
        listenOnlyField.isAccessible = true
        val moderatorMutedField = VoiceController::class.java.getDeclaredField("_moderatorMuted")
        moderatorMutedField.isAccessible = true
        val audioFocusField = VoiceController::class.java.getDeclaredField("_audioFocusSuspended")
        audioFocusField.isAccessible = true

        @Suppress("UNCHECKED_CAST")
        val voiceStateFlow = stateField.get(voice) as MutableStateFlow<VoiceSessionState>

        @Suppress("UNCHECKED_CAST")
        val listenOnlyFlow = listenOnlyField.get(voice) as MutableStateFlow<Boolean>

        @Suppress("UNCHECKED_CAST")
        val moderatorMutedFlow = moderatorMutedField.get(voice) as MutableStateFlow<Boolean>

        @Suppress("UNCHECKED_CAST")
        val audioFocusFlow = audioFocusField.get(voice) as MutableStateFlow<Boolean>

        val origState = voiceStateFlow.value
        val origListenOnly = listenOnlyFlow.value
        val origModMuted = moderatorMutedFlow.value
        val origAudioFocus = audioFocusFlow.value
        val origPttEnabled = voice.pttEnabled.value
        val origPttToggle = voice.pttToggleMode.value

        try {
            voiceStateFlow.value = VoiceSessionState.CONNECTED
            listenOnlyFlow.value = false
            moderatorMutedFlow.value = false
            audioFocusFlow.value = false
            voice.setPttEnabled(true)
            voice.setPttToggleMode(false)

            var scale by mutableFloatStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    VoiceCockpitPill(
                        host = host,
                        onOpenControls = {},
                        minHeight = computeScaledTouchTargetDp(scale = scale),
                        itemSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = scale),
                    )
                }
            }

            val holdPill = composeRule.onNodeWithTag("voice_cockpit_pill")
            val mixer = composeRule.onNodeWithTag("voice_mixer_open")
            val _ = holdPill.assertIsDisplayed()
            val _ = holdPill.assertHeightIsAtLeast(48.dp)
            val _ = mixer.assertIsDisplayed()
            val _ = mixer.assertHeightIsAtLeast(48.dp)
            val compactHoldHeight = holdPill.getUnclippedBoundsInRoot().height
            val compactMixerHeight = mixer.getUnclippedBoundsInRoot().height

            composeRule.runOnUiThread {
                scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE
            }
            composeRule.waitForIdle()

            val scaledHoldHeight = holdPill.getUnclippedBoundsInRoot().height
            val scaledMixerHeight = mixer.getUnclippedBoundsInRoot().height
            assertTrue(
                "Hold-to-talk voice_cockpit_pill must grow above 48.dp at 1.40x (actual=$scaledHoldHeight)",
                scaledHoldHeight > 48.dp,
            )
            assertTrue(
                "Hold-to-talk voice_cockpit_pill must grow from 0.75x to 1.40x ($scaledHoldHeight > $compactHoldHeight)",
                scaledHoldHeight > compactHoldHeight,
            )
            assertTrue(
                "voice_mixer_open must grow above 48.dp at 1.40x (actual=$scaledMixerHeight)",
                scaledMixerHeight > 48.dp,
            )
            assertTrue(
                "voice_mixer_open must grow from 0.75x to 1.40x ($scaledMixerHeight > $compactMixerHeight)",
                scaledMixerHeight > compactMixerHeight,
            )
        } finally {
            voiceStateFlow.value = origState
            listenOnlyFlow.value = origListenOnly
            moderatorMutedFlow.value = origModMuted
            audioFocusFlow.value = origAudioFocus
            voice.setPttEnabled(origPttEnabled)
            voice.setPttToggleMode(origPttToggle)
        }
    }

    @Test
    fun scalingPerfAndLagOverlaysTo140PercentGrowsWidthOnWideViewportAndHeightOnCappedPhone() {
        val sampleStats = WorldStats(
            fps = 58,
            targetFps = 60,
            frameTimeMs = 17.2f,
            vramUsedMb = 412,
            drawCalls = 1240,
            triangleCount = 185_000,
            drawn = 310,
            objectsInRegion = 520,
            avatars = 24,
            frameSampleCount = 60,
            p50FrameMs = 16.5f,
            p95FrameMs = 19.8f,
        )
        val sampleSim = SimTelemetry(
            simFps = 44.5f,
            timeDilation = 1.0f,
            physicsFps = 45.0f,
            pingRttMs = 42L,
            packetLossRatio = 0f,
            updatedAtMs = 49_000L,
        )
        var perfScale by mutableFloatStateOf(1.0f)
        var viewportWidth by mutableStateOf(1024.dp)
        var showLagOverlay by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val maxWidth = computeTopStartAvailableWidth(
                    viewportWidthDp = viewportWidth,
                    topStartEndPadding = 64.dp,
                    perfOverlayScale = perfScale,
                )
                Box(modifier = Modifier.width(viewportWidth)) {
                    if (!showLagOverlay) {
                        WorldPerformanceMonitorOverlay(
                            stats = sampleStats,
                            vramBudgetMb = 512,
                            preloadTelemetry = PredictivePreloadTelemetry(),
                            diagnosticHudEnabled = false,
                            onDisableOverlay = {},
                            maxWidth = maxWidth,
                            scale = perfScale,
                        )
                    } else {
                        WorldLagMeterOverlay(
                            worldStats = sampleStats,
                            simTelemetry = sampleSim,
                            regionName = "Sandbox",
                            vramBudgetMb = 512,
                            onDisableOverlay = {},
                            maxWidth = maxWidth,
                            initialExpanded = true,
                            nowMsOverride = 50_000L,
                            scale = perfScale,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Performance monitor width grows beyond 360dp on wide viewport at 1.40x.
        val perfNormalWide = composeRule.onNodeWithTag("world_performance_monitor_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        composeRule.runOnUiThread { perfScale = 1.40f }
        composeRule.waitForIdle()
        val perfLargeWide = composeRule.onNodeWithTag("world_performance_monitor_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Performance monitor width must grow beyond 360dp at 1.40x (${perfLargeWide.width} > ${perfNormalWide.width})",
            perfLargeWide.width > perfNormalWide.width && perfLargeWide.width > HUD_PERF_OVERLAY_MAX_WIDTH,
        )

        // 2. Performance monitor visibly scales text/padding height at 1.40x even on capped 360dp phone.
        composeRule.runOnUiThread {
            viewportWidth = 360.dp
            perfScale = 1.0f
        }
        composeRule.waitForIdle()
        val perfNormalPhone = composeRule.onNodeWithTag("world_performance_monitor_overlay").getUnclippedBoundsInRoot()

        composeRule.runOnUiThread { perfScale = 1.40f }
        composeRule.waitForIdle()
        val perfLargePhone = composeRule.onNodeWithTag("world_performance_monitor_overlay").getUnclippedBoundsInRoot()
        assertTrue(
            "Performance monitor must visibly scale height/text at 1.40x even on capped 360dp phone (${perfLargePhone.height} > ${perfNormalPhone.height})",
            perfLargePhone.height > perfNormalPhone.height,
        )

        // Downscaling to 0.75x preserves >= 48dp touch targets.
        composeRule.runOnUiThread { perfScale = 0.75f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button").assertHeightIsAtLeast(48.dp)

        // 3. Lag meter width grows beyond 360dp on wide viewport at 1.40x.
        composeRule.runOnUiThread {
            showLagOverlay = true
            viewportWidth = 1024.dp
            perfScale = 1.0f
        }
        composeRule.waitForIdle()
        val lagNormalWide = composeRule.onNodeWithTag("world_lag_meter_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        composeRule.runOnUiThread { perfScale = 1.40f }
        composeRule.waitForIdle()
        val lagLargeWide = composeRule.onNodeWithTag("world_lag_meter_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Lag meter width must grow beyond 360dp at 1.40x (${lagLargeWide.width} > ${lagNormalWide.width})",
            lagLargeWide.width > lagNormalWide.width && lagLargeWide.width > HUD_PERF_OVERLAY_MAX_WIDTH,
        )

        // 4. Lag meter visibly scales text/padding height at 1.40x even on capped 360dp phone.
        composeRule.runOnUiThread {
            viewportWidth = 360.dp
            perfScale = 1.0f
        }
        composeRule.waitForIdle()
        val lagNormalPhone = composeRule.onNodeWithTag("world_lag_meter_overlay").getUnclippedBoundsInRoot()

        composeRule.runOnUiThread { perfScale = 1.40f }
        composeRule.waitForIdle()
        val lagLargePhone = composeRule.onNodeWithTag("world_lag_meter_overlay").getUnclippedBoundsInRoot()
        assertTrue(
            "Lag meter must visibly scale height/text at 1.40x even on capped 360dp phone (${lagLargePhone.height} > ${lagNormalPhone.height})",
            lagLargePhone.height > lagNormalPhone.height,
        )

        // Downscaling to 0.75x preserves >= 48dp touch targets.
        composeRule.runOnUiThread { perfScale = 0.75f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_close_button").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun actionClusterGatesAllControlsOnInputEnabledAndPreservesRlvaState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeRenderer = FakeWorldRenderEngine()
        var inputEnabled by mutableStateOf(true)
        var isNarrowActionStack by mutableStateOf(false)
        var rlvaCanFly by mutableStateOf(true)
        var rlvaCanSitGround by mutableStateOf(true)

        var camClicks = 0
        var hudMenuClicks = 0
        var hudPanToggleClicks = 0
        var hudEditToggleClicks = 0
        var hudScalePercentCallbacks = 0
        var hudLowerOffsetClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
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
                        inputEnabled = inputEnabled,
                        chatMiniFeedExpanded = false,
                        displayedHud = 101L,
                        rlvaCanShowHud = true,
                        hudPanExpanded = true,
                        onHudPanExpandedChange = { hudPanToggleClicks++ },
                        hudEditLayoutMode = true,
                        onHudEditLayoutModeChange = { hudEditToggleClicks++ },
                        onHudScalePercentChange = { hudScalePercentCallbacks++ },
                        isNarrowActionStack = isNarrowActionStack,
                        actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
                        isSeated = false,
                        isFlying = false,
                        isConnected = true,
                        isGroundSitting = false,
                        parcelAllowsFly = true,
                        rlvaCanFly = rlvaCanFly,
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
                        onToggleCameraControls = { camClicks++ },
                        isCameraDecoupled = false,
                        localHoverHeight = 0f,
                        visibleHudIds = listOf(101L),
                        wornHuds = listOf(HudOption(localId = 101L, pointId = 35, label = "HUD", pointName = "Center")),
                        detachedSessionHuds = emptyList(),
                        onOpenHudMenu = { hudMenuClicks++ },
                        onSizeChanged = { _, _ -> },
                        hudLowerOffsetActive = false,
                        onToggleHudLowerOffset = { hudLowerOffsetClicks++ },
                    )
                }
            }
        }

        // Expand posture controls while enabled so the Sit chip is visible in the action cluster.
        val _ = composeRule.onNodeWithTag("world_posture_toggle").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val allControlTags = listOf(
            "world_cam_controls_toggle",
            "world_sit_ground_chip",
            "world_fly_chip",
            "world_hud_button",
            "world_posture_toggle",
            "world_hud_pan_up",
            "world_hud_pan_left",
            "world_hud_pan_down",
            "world_hud_pan_right",
            "world_hud_pan_toggle",
            "world_hud_scale_down",
            "world_hud_scale_up",
            "world_hud_reset_layout",
            "world_hud_lower_offset_toggle",
            "world_hud_adjust_toggle",
        )
        for (tag in allControlTags) {
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
        }

        // Opening an overlay sets inputEnabled = false and disables every control in the cluster.
        composeRule.runOnUiThread {
            inputEnabled = false
        }
        composeRule.waitForIdle()

        for (tag in allControlTags) {
            val _ = composeRule.onNodeWithTag(tag).assertIsNotEnabled()
        }

        val callbackTags = listOf(
            "world_cam_controls_toggle",
            "world_hud_button",
            "world_hud_pan_toggle",
            "world_hud_scale_down",
            "world_hud_scale_up",
            "world_hud_reset_layout",
            "world_hud_lower_offset_toggle",
            "world_hud_adjust_toggle",
        )
        for (tag in callbackTags) {
            val _ = composeRule.onNodeWithTag(tag).performClick()
        }
        composeRule.waitForIdle()

        assertEquals(0, camClicks)
        assertEquals(0, hudMenuClicks)
        assertEquals(0, hudPanToggleClicks)
        assertEquals(0, hudEditToggleClicks)
        assertEquals(0, hudScalePercentCallbacks)
        assertEquals(0, hudLowerOffsetClicks)

        // Narrow layout adjust chip must also remain disabled while inputEnabled = false,
        // and RLVa locked stateDescription semantics must be preserved on Sit and Fly chips.
        composeRule.runOnUiThread {
            isNarrowActionStack = true
            rlvaCanFly = false
            rlvaCanSitGround = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_hud_adjust_toggle").assertIsNotEnabled()
        val lockedState = app.getString(FeatureWorldToolsR.string.world_rlva_locked_state)
        val sitState = composeRule.onNodeWithTag("world_sit_ground_chip")
            .assertIsNotEnabled()
            .fetchSemanticsNode()
            .config[SemanticsProperties.StateDescription]
        val flyState = composeRule.onNodeWithTag("world_fly_chip")
            .assertIsNotEnabled()
            .fetchSemanticsNode()
            .config[SemanticsProperties.StateDescription]
        assertEquals(lockedState, sitState)
        assertEquals(lockedState, flyState)

        // Closing the overlay restores interactive controls.
        composeRule.runOnUiThread {
            rlvaCanFly = true
            rlvaCanSitGround = true
            inputEnabled = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_cam_controls_toggle").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, camClicks)
    }

    @Test
    fun shouldUseTwoRowCompactChatBarLayoutRespects160DpInputThreshold() {
        // Default 344dp inner width on 360dp phone with 48dp controls leaves 190dp >= 160dp -> single row
        assertFalse(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 344.dp,
                targetSize = 48.dp,
                stackedChipWidth = 48.dp,
            ),
        )
        // Exact 160dp threshold stays single row: 314 - 4 - 6 - 48 - 48 - 48 = 160dp
        assertFalse(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 314.dp,
                targetSize = 48.dp,
                stackedChipWidth = 48.dp,
            ),
        )
        // Below 160dp input budget switches to two rows
        assertTrue(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 313.dp,
                targetSize = 48.dp,
                stackedChipWidth = 48.dp,
            ),
        )
        // 1.40x scale (67.2dp targets) on 344dp inner width leaves 132.4dp < 160dp -> two rows
        assertTrue(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 344.dp,
                targetSize = computeScaledTouchTargetDp(scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE),
                stackedChipWidth = computeScaledTouchTargetDp(scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE),
            ),
        )
        // Wide localized chip at 1.0x scale that squeezes input below 160dp -> two rows
        assertTrue(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 344.dp,
                targetSize = 48.dp,
                stackedChipWidth = 96.dp,
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun worldChatBarPropagatesScaledTouchTargetsAndReflowsAcrossClusterScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val focusRequester = FocusRequester()
        var chatBarScale by mutableFloatStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)
        var reportedBarHeightPx by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val barMinHeight = computeScaledTouchTargetDp(scale = chatBarScale)
                Box(
                    modifier = Modifier
                        .width(360.dp)
                        .padding(horizontal = 8.dp),
                ) {
                    WorldChatBar(
                        host = app.host,
                        focusRequester = focusRequester,
                        onOpenFullChat = {},
                        compactLayout = true,
                        barMinHeight = barMinHeight,
                        hudScale = chatBarScale,
                        onInputBarHeightChanged = { reportedBarHeightPx = it },
                    )
                }
            }
        }

        val rangeText = app.getString(LocalChatRange.SAY.shortLabelRes)
        val placeholderText = app.getString(LocalChatRange.SAY.placeholderRes)
        val historyCd = app.getString(FeatureSocialR.string.world_chat_history_show_cd)
        val overflowCd = app.getString(FeatureInventoryR.string.inventory_preview_more_actions)
        val sendCd = app.getString(FeatureSocialR.string.social_world_chat_send_local_cd)

        fun readTextLayout(tagOrText: String, byTag: Boolean = false): TextLayoutResult {
            val node = (
                if (byTag) {
                    composeRule.onNodeWithTag(tagOrText, useUnmergedTree = true)
                } else {
                    composeRule.onNodeWithText(tagOrText, useUnmergedTree = true)
                }
                ).assertIsDisplayed().fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue("Node '$tagOrText' must expose GetTextLayoutResult", action?.invoke(layouts) == true)
            return layouts.first()
        }

        fun assertIconBounds(cd: String, expectedDp: Float, label: String) {
            val bounds = composeRule.onNodeWithContentDescription(cd, useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals("$label width", expectedDp, bounds.width.value, 1.0f)
            assertEquals("$label height", expectedDp, bounds.height.value, 1.0f)
        }

        // 0.75x scale: every inner control enforces the >= 48dp floor and stays in a single row,
        // while internal typography and 20dp icons scale down proportionally (15dp).
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_chat_range_toggle")
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_chat_overflow_toggle")
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val smallInputBounds = composeRule.onNodeWithTag("world_chat_input")
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        assertTrue(
            "0.75x compact chat input width (${smallInputBounds.width}) must stay >= 160.dp",
            smallInputBounds.width >= 160.dp,
        )
        assertIconBounds(historyCd, 15f, "0.75x history icon")
        assertIconBounds(overflowCd, 15f, "0.75x overflow icon")
        val smallRangeFontSp = readTextLayout(rangeText).layoutInput.style.fontSize.value
        val smallChannelFontSp = readTextLayout("world_chat_channel_label", byTag = true).layoutInput.style.fontSize.value
        val smallPlaceholderFontSp = readTextLayout(placeholderText).layoutInput.style.fontSize.value

        // 1.0x scale with default English labels: single horizontal row on 360dp phone, 20dp icons.
        composeRule.runOnUiThread {
            chatBarScale = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE
        }
        composeRule.waitForIdle()
        val defaultRangeBounds = composeRule.onNodeWithTag("world_chat_range_toggle").getUnclippedBoundsInRoot()
        val defaultInputBounds = composeRule.onNodeWithTag("world_chat_input").getUnclippedBoundsInRoot()
        assertTrue(
            "1.0x default compact chat bar must stay in a single horizontal row (input.top=${defaultInputBounds.top} < range.bottom=${defaultRangeBounds.bottom})",
            defaultInputBounds.top < defaultRangeBounds.bottom,
        )
        assertTrue(
            "1.0x default compact chat input width (${defaultInputBounds.width}) must stay >= 160.dp",
            defaultInputBounds.width >= 160.dp,
        )
        assertIconBounds(historyCd, 20f, "1.0x history icon")
        assertIconBounds(overflowCd, 20f, "1.0x overflow icon")
        val defaultRangeFontSp = readTextLayout(rangeText).layoutInput.style.fontSize.value
        val defaultChannelFontSp = readTextLayout("world_chat_channel_label", byTag = true).layoutInput.style.fontSize.value
        val defaultPlaceholderFontSp = readTextLayout(placeholderText).layoutInput.style.fontSize.value
        assertTrue("1.0x range fontSize ($defaultRangeFontSp) > 0.75x ($smallRangeFontSp)", defaultRangeFontSp > smallRangeFontSp)
        assertTrue("1.0x channel fontSize ($defaultChannelFontSp) > 0.75x ($smallChannelFontSp)", defaultChannelFontSp > smallChannelFontSp)
        assertTrue("1.0x placeholder fontSize ($defaultPlaceholderFontSp) > 0.75x ($smallPlaceholderFontSp)", defaultPlaceholderFontSp > smallPlaceholderFontSp)
        val singleRowHeightPx = reportedBarHeightPx
        assertTrue("onInputBarHeightChanged must report positive single-row height", singleRowHeightPx > 0)

        // 1.40x scale (67.2dp targets): all inner controls grow to >= 67.2dp, icons scale to 28dp,
        // typography scales up cleanly without clipping, and bar reflows into two rows.
        val expectedMaxTarget = computeScaledTouchTargetDp(scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE)
        composeRule.runOnUiThread {
            chatBarScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(expectedMaxTarget)
            .assertHeightIsAtLeast(expectedMaxTarget)
        val largeRangeBounds = composeRule.onNodeWithTag("world_chat_range_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(expectedMaxTarget)
            .assertHeightIsAtLeast(expectedMaxTarget)
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("world_chat_overflow_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(expectedMaxTarget)
            .assertHeightIsAtLeast(expectedMaxTarget)
        val _ = composeRule.onNodeWithTag("world_chat_send")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(expectedMaxTarget)
            .assertHeightIsAtLeast(expectedMaxTarget)
        val largeInputBounds = composeRule.onNodeWithTag("world_chat_input")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(expectedMaxTarget)
            .getUnclippedBoundsInRoot()

        assertIconBounds(historyCd, 28f, "1.40x history icon")
        assertIconBounds(overflowCd, 28f, "1.40x overflow icon")
        assertIconBounds(sendCd, 28f, "1.40x send icon")
        val largeRangeLayout = readTextLayout(rangeText)
        val largeChannelLayout = readTextLayout("world_chat_channel_label", byTag = true)
        val largePlaceholderFontSp = readTextLayout(placeholderText).layoutInput.style.fontSize.value
        assertTrue("1.40x range fontSize (${largeRangeLayout.layoutInput.style.fontSize.value}) > 1.0x ($defaultRangeFontSp)", largeRangeLayout.layoutInput.style.fontSize.value > defaultRangeFontSp)
        assertTrue("1.40x channel fontSize (${largeChannelLayout.layoutInput.style.fontSize.value}) > 1.0x ($defaultChannelFontSp)", largeChannelLayout.layoutInput.style.fontSize.value > defaultChannelFontSp)
        assertTrue("1.40x placeholder fontSize ($largePlaceholderFontSp) > 1.0x ($defaultPlaceholderFontSp)", largePlaceholderFontSp > defaultPlaceholderFontSp)
        assertFalse("1.40x range label must not ellipsize", largeRangeLayout.isLineEllipsized(0))
        assertFalse("1.40x range label must not overflow vertically", largeRangeLayout.didOverflowHeight)
        assertFalse("1.40x channel label must not ellipsize", largeChannelLayout.isLineEllipsized(0))
        assertFalse("1.40x channel label must not overflow vertically", largeChannelLayout.didOverflowHeight)

        assertTrue(
            "1.40x compact chat bar must reflow input below top strip (input.top=${largeInputBounds.top} >= range.bottom=${largeRangeBounds.bottom})",
            largeInputBounds.top >= largeRangeBounds.bottom,
        )
        assertTrue(
            "1.40x compact chat input width (${largeInputBounds.width}) must stay >= 160.dp",
            largeInputBounds.width >= 160.dp,
        )
        assertTrue(
            "onInputBarHeightChanged must report taller height after two-row reflow ($reportedBarHeightPx > $singleRowHeightPx)",
            reportedBarHeightPx > singleRowHeightPx,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun worldChatDictationBannerScalesTypographyAndIconAcrossClusterScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var chatBarScale by mutableFloatStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)
        val bannerText = app.getString(FeatureSocialR.string.world_world_chat_bar_dictate_listening)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(360.dp)) {
                    WorldChatDictationStatusBanner(
                        listeningState = DictationState.Listening(voiceMicTemporarilyMuted = false),
                        hudScale = chatBarScale,
                    )
                }
            }
        }

        fun measureBanner(): Pair<Float, Float> {
            composeRule.waitForIdle()
            val iconBounds = composeRule.onNodeWithTag("world_chat_dictate_status_icon", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val textNode = composeRule.onNodeWithText(bannerText, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(textNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
            assertFalse("Dictation banner text must not ellipsize at scale=$chatBarScale", layouts.first().isLineEllipsized(0))
            return iconBounds.width.value to layouts.first().layoutInput.style.fontSize.value
        }

        val (smallIconDp, smallFontSp) = measureBanner()
        assertEquals("0.75x dictation mic icon bounded at 12dp", 12f, smallIconDp, 1.0f)

        composeRule.runOnUiThread { chatBarScale = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE }
        val (defaultIconDp, defaultFontSp) = measureBanner()
        assertEquals("1.0x dictation mic icon at 14dp", 14f, defaultIconDp, 1.0f)
        assertTrue("1.0x dictation fontSize ($defaultFontSp) > 0.75x ($smallFontSp)", defaultFontSp > smallFontSp)

        composeRule.runOnUiThread { chatBarScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE }
        val (largeIconDp, largeFontSp) = measureBanner()
        assertEquals("1.40x dictation mic icon at 19.6dp", 19.6f, largeIconDp, 1.0f)
        assertTrue("1.40x dictation fontSize ($largeFontSp) > 1.0x ($defaultFontSp)", largeFontSp > defaultFontSp)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactWorldChatBarKeepsRangeAndChannelUnclippedAtHighFontScaleUppercaseAndFrenchLocale() {
        RuntimeEnvironment.setQualifiers("fr-w360dp-h800dp")
        try {
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            val focusRequester = FocusRequester()
            var fontScale by mutableFloatStateOf(1.5f)
            var chatBarScale by mutableFloatStateOf(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.TERMINAL,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(360.dp)
                                .padding(horizontal = 8.dp),
                        ) {
                            WorldChatBar(
                                host = app.host,
                                focusRequester = focusRequester,
                                onOpenFullChat = {},
                                compactLayout = true,
                                barMinHeight = computeScaledTouchTargetDp(scale = chatBarScale),
                                hudScale = chatBarScale,
                            )
                        }
                    }
                }
            }

            // Cycle Say -> Shout -> Whisper (French uppercase "CHUCHOTER") and target channel 100 ("Canal 100").
            val _ = composeRule.onNodeWithTag("world_chat_range_toggle").performClick()
            val _ = composeRule.onNodeWithTag("world_chat_range_toggle").performClick()
            composeRule.onNodeWithTag("world_chat_input").performTextInput("/100 ")
            composeRule.waitForIdle()

            val expectedRangeText = app.getString(LocalChatRange.WHISPER.shortLabelRes).uppercase()
            val expectedChannelText = app.getString(R.string.world_chat_channel_label, 100)

            fun assertTextLayoutUnclipped(
                label: String,
                role: String,
                expectedText: String,
                layout: TextLayoutResult,
            ) {
                assertEquals("$label: $role text mismatch", expectedText, layout.layoutInput.text.text)
                assertFalse(
                    "$label: $role '$expectedText' must not be ellipsized",
                    layout.isLineEllipsized(0),
                )
                assertEquals(
                    "$label: $role '$expectedText' must render all characters on line 0",
                    expectedText.length,
                    layout.getLineEnd(0, visibleEnd = true),
                )
                assertFalse(
                    "$label: $role '$expectedText' must not overflow vertically",
                    layout.didOverflowHeight,
                )
                val renderedWidth = layout.getLineRight(0) - layout.getLineLeft(0)
                assertTrue(
                    "$label: $role '$expectedText' rendered width ($renderedWidth) must fit within layout width (${layout.size.width})",
                    renderedWidth <= layout.size.width.toFloat(),
                )
            }

            fun assertUnclippedAndWideInput(label: String) {
                val rangeNode = composeRule.onNodeWithText(expectedRangeText, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                val rangeLayouts = mutableListOf<TextLayoutResult>()
                val rangeAction = rangeNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                assertTrue("$label: range label must expose GetTextLayoutResult", rangeAction?.invoke(rangeLayouts) == true)
                assertTextLayoutUnclipped(label, "range label", expectedRangeText, rangeLayouts.first())

                val channelNode = composeRule.onNodeWithTag("world_chat_channel_label", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                val channelLayouts = mutableListOf<TextLayoutResult>()
                val channelAction = channelNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                assertTrue("$label: channel label must expose GetTextLayoutResult", channelAction?.invoke(channelLayouts) == true)
                assertTextLayoutUnclipped(label, "channel label", expectedChannelText, channelLayouts.first())

                val rangeBounds = composeRule.onNodeWithTag("world_chat_range_toggle")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                    .getUnclippedBoundsInRoot()
                val inputBounds = composeRule.onNodeWithTag("world_chat_input")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: input width (${inputBounds.width}) must stay >= 160.dp",
                    inputBounds.width >= 160.dp,
                )
                assertTrue(
                    "$label: compact bar must reflow to two rows (input.top=${inputBounds.top} >= range.bottom=${rangeBounds.bottom})",
                    inputBounds.top >= rangeBounds.bottom,
                )
            }

            // fontScale = 1.5f at 1.0x cluster scale
            assertUnclippedAndWideInput("fr/uppercase/fontScale=1.5f/scale=1.0x")

            // fontScale = 2.0f at 1.0x cluster scale
            composeRule.runOnUiThread {
                fontScale = 2.0f
            }
            composeRule.waitForIdle()
            assertUnclippedAndWideInput("fr/uppercase/fontScale=2.0f/scale=1.0x")

            // fontScale = 2.0f at 1.40x cluster scale (extreme combined scaling)
            composeRule.runOnUiThread {
                chatBarScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE
            }
            composeRule.waitForIdle()
            assertUnclippedAndWideInput("fr/uppercase/fontScale=2.0f/scale=1.40x")
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    fun shouldUseTwoRowCompactChatBarLayoutBudgetsExtraInputChromeWidth() {
        // Without extra chrome, 330dp leaves 176dp >= 160dp -> single row
        assertFalse(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 330.dp,
                targetSize = 48.dp,
                stackedChipWidth = 48.dp,
                extraInputChromeWidth = 0.dp,
            ),
        )
        // Adding 16dp Pip-Boy prompt + compactSpacing on 330dp leaves exactly 160dp -> single row
        assertFalse(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 330.dp,
                targetSize = 48.dp,
                stackedChipWidth = 48.dp,
                extraInputChromeWidth = 16.dp,
            ),
        )
        // 1dp narrower (329dp) with 16dp prompt chrome leaves 159dp < 160dp -> two rows
        assertTrue(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 329.dp,
                targetSize = 48.dp,
                stackedChipWidth = 48.dp,
                extraInputChromeWidth = 16.dp,
            ),
        )
        // Combined Pip-Boy prompt (16dp) + retro input well (12dp) = 28dp on 336dp leaves 154dp < 160dp -> two rows
        assertTrue(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 336.dp,
                targetSize = 48.dp,
                stackedChipWidth = 48.dp,
                extraInputChromeWidth = 28.dp,
            ),
        )
        // Negative extra chrome width is clamped to 0dp and never inflates remaining input budget
        assertTrue(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = 313.dp,
                targetSize = 48.dp,
                stackedChipWidth = 48.dp,
                extraInputChromeWidth = (-20).dp,
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun worldChatBarSelfMeasuresNarrowWidthAndPreservesInputOn360dpAcrossThemesAndFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val focusRequester = FocusRequester()
        var layoutPack by mutableStateOf(LayoutPacks.DEFAULT)
        var fontScale by mutableFloatStateOf(1.0f)

        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                        Box(
                            modifier = Modifier
                                .width(360.dp)
                                .padding(horizontal = 12.dp),
                        ) {
                            // Deliberately omit compactLayout (defaults to false) to verify self-measurement.
                            WorldChatBar(
                                host = app.host,
                                focusRequester = focusRequester,
                                onOpenFullChat = {},
                            )
                        }
                    }
                }
            }

            fun assertCompactInputHealthy(label: String) {
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_chat_overflow_toggle").assertIsDisplayed()
                val inputBounds = composeRule.onNodeWithTag("world_chat_input")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: world_chat_input width (${inputBounds.width}) must stay >= 48.dp",
                    inputBounds.width >= 48.dp,
                )
            }

            assertCompactInputHealthy("MaterialDark/360dp/1.0x")

            composeRule.runOnUiThread {
                layoutPack = LayoutPacks.PIP_BOY
                fontScale = 1.0f
            }
            assertCompactInputHealthy("PipBoy/360dp/1.0x")

            composeRule.runOnUiThread {
                layoutPack = LayoutPacks.PIP_BOY
                fontScale = 1.5f
            }
            assertCompactInputHealthy("PipBoy/360dp/1.5x")
            val placeholderBounds = composeRule.onNodeWithText(
                app.getString(LocalChatRange.SAY.placeholderRes),
                useUnmergedTree = true,
            ).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "PipBoy/360dp/1.5x: placeholder width (${placeholderBounds.width}) must be > 0.dp",
                placeholderBounds.width > 0.dp,
            )

            composeRule.runOnUiThread {
                layoutPack = LayoutPacks.WIN95
                fontScale = 1.5f
            }
            assertCompactInputHealthy("Win95/360dp/1.5x")
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    fun computeChatBarMaxWidthDpAndScaledCompactThresholdProtect160DpInputFloor() {
        // Landscape phones (< 480dp tall): 360dp base scales to 450dp (1.25x) and 504dp (1.40x).
        for ((w, h) in listOf(720 to 360, 800 to 360, 844 to 390)) {
            assertEquals(360.dp, computeChatBarMaxWidthDp(viewportWidthDp = w.dp, viewportHeightDp = h.dp, scale = 1.0f))
            assertEquals(450.dp, computeChatBarMaxWidthDp(viewportWidthDp = w.dp, viewportHeightDp = h.dp, scale = 1.25f))
            assertEquals(504.dp, computeChatBarMaxWidthDp(viewportWidthDp = w.dp, viewportHeightDp = h.dp, scale = 1.40f))
        }

        // Desktop 840x480dp preserves desktop taskbar toggle clearance (140dp per side -> 560dp available).
        assertEquals(560.dp, computeChatBarMaxWidthDp(viewportWidthDp = 840.dp, viewportHeightDp = 480.dp, scale = 1.0f, hasDesktopTaskbar = false))
        assertEquals(560.dp, computeChatBarMaxWidthDp(viewportWidthDp = 840.dp, viewportHeightDp = 480.dp, scale = 1.25f, hasDesktopTaskbar = false))
        assertEquals(560.dp, computeChatBarMaxWidthDp(viewportWidthDp = 840.dp, viewportHeightDp = 480.dp, scale = 1.40f, hasDesktopTaskbar = false))
        assertEquals(680.dp, computeChatBarMaxWidthDp(viewportWidthDp = 840.dp, viewportHeightDp = 480.dp, scale = 1.0f, hasDesktopTaskbar = true))

        // Portrait phones keep existing widths and stay compact at all scales.
        assertEquals(344.dp, computeChatBarMaxWidthDp(viewportWidthDp = 360.dp, viewportHeightDp = 800.dp, scale = 1.0f))
        assertEquals(344.dp, computeChatBarMaxWidthDp(viewportWidthDp = 360.dp, viewportHeightDp = 800.dp, scale = 1.40f))
        assertEquals(374.dp, computeChatBarMaxWidthDp(viewportWidthDp = 390.dp, viewportHeightDp = 844.dp, scale = 1.0f))
        assertEquals(374.dp, computeChatBarMaxWidthDp(viewportWidthDp = 390.dp, viewportHeightDp = 844.dp, scale = 1.40f))

        // Button count helper covers 6-, 7-, and 8-button states.
        assertEquals(6, computeNonCompactChatBarButtonCount(speechRecognitionAvailable = false, showHistoryRecallTrigger = false))
        assertEquals(7, computeNonCompactChatBarButtonCount(speechRecognitionAvailable = true, showHistoryRecallTrigger = false))
        assertEquals(7, computeNonCompactChatBarButtonCount(speechRecognitionAvailable = false, showHistoryRecallTrigger = true))
        assertEquals(8, computeNonCompactChatBarButtonCount(speechRecognitionAvailable = true, showHistoryRecallTrigger = true))

        // Scaled threshold grows monotonically with chatBarScale, button count, density, and chrome.
        val standardTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val threshold100 = computeScaledChatBarCompactThresholdDp(chatBarScale = 1.0f, densityTokens = standardTokens)
        val threshold125 = computeScaledChatBarCompactThresholdDp(chatBarScale = 1.25f, densityTokens = standardTokens)
        val threshold140 = computeScaledChatBarCompactThresholdDp(chatBarScale = 1.40f, densityTokens = standardTokens)
        assertTrue("1.25x threshold ($threshold125) must exceed 1.0x ($threshold100)", threshold125 > threshold100)
        assertTrue("1.40x threshold ($threshold140) must exceed 1.25x ($threshold125)", threshold140 > threshold125)
        assertTrue(
            "8-button threshold must exceed 7-button threshold",
            computeScaledChatBarCompactThresholdDp(chatBarScale = 1.25f, buttonCount = 8) > threshold125,
        )
        assertTrue(
            "Command-prompt chrome must increase compact threshold",
            computeScaledChatBarCompactThresholdDp(chatBarScale = 1.0f, isCommandPromptChrome = true) > threshold100,
        )
        assertTrue(
            "Retro input well chrome must increase compact threshold",
            computeScaledChatBarCompactThresholdDp(chatBarScale = 1.0f, hasRetroInputWell = true) > threshold100,
        )

        // Deterministic matrix: no viewport/scale/density/button-count config may enter non-compact with < 160dp input.
        val viewports = listOf(
            360 to 800,
            390 to 844,
            720 to 360,
            800 to 360,
            844 to 390,
            840 to 480,
            1280 to 800,
        )
        val scales = listOf(0.75f, 1.0f, 1.25f, 1.40f)
        for ((w, h) in viewports) {
            for (scale in scales) {
                val barMaxWidth = computeChatBarMaxWidthDp(
                    viewportWidthDp = w.dp,
                    viewportHeightDp = h.dp,
                    scale = scale,
                    hasDesktopTaskbar = false,
                )
                val targetSize = computeScaledTouchTargetDp(scale = scale)
                for (densityProfile in DensityProfile.entries) {
                    val tokens = LookResolver.densityTokensFor(densityProfile)
                    val inlineChrome = WORLD_CHAT_BAR_ESTIMATED_CHANNEL_BADGE_BASE_WIDTH + tokens.compactSpacing
                    for (buttonCount in listOf(7, 8)) {
                        val useCompact = shouldUseCompactChatBarForWidthBudget(
                            availableWidth = barMaxWidth,
                            targetSize = targetSize,
                            buttonCount = buttonCount,
                            itemSpacing = tokens.microSpacing,
                            inlineChromeWidth = inlineChrome,
                        )
                        val remaining = computeNonCompactChatBarRemainingInputWidthDp(
                            availableWidth = barMaxWidth,
                            targetSize = targetSize,
                            buttonCount = buttonCount,
                            itemSpacing = tokens.microSpacing,
                            inlineChromeWidth = inlineChrome,
                        )
                        if (!useCompact) {
                            assertTrue(
                                "${w}x${h}dp scale=$scale density=$densityProfile buttons=$buttonCount: non-compact remaining input ($remaining) must be >= 160.dp",
                                remaining >= COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
                            )
                        }
                        if ((h < 480 || (w == 840 && h == 480)) && scale >= 1.25f) {
                            assertTrue(
                                "${w}x${h}dp scale=$scale density=$densityProfile buttons=$buttonCount must fall back to compact mode",
                                useCompact,
                            )
                        }
                        if (w == 1280 && h == 800 && densityProfile == DensityProfile.STANDARD && scale >= 1.0f) {
                            assertFalse(
                                "Wide 1280x800dp scale=$scale buttons=$buttonCount must stay non-compact",
                                useCompact,
                            )
                        }
                        if (w <= 390 && h >= 800) {
                            assertTrue(
                                "Portrait ${w}x${h}dp scale=$scale must remain compact",
                                useCompact,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun worldChatBarLandscapePhonesAnd840x480DesktopKeep160DpInputAtScaledSizes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val serviceInfo = ServiceInfo().apply {
            packageName = app.packageName
            name = "app.linkpoint.viewer.FakeScaleRecognitionService"
        }
        shadowPm.addOrUpdateService(serviceInfo)
        shadowPm.addIntentFilterForService(
            ComponentName(serviceInfo.packageName, serviceInfo.name),
            IntentFilter(RecognitionService.SERVICE_INTERFACE),
        )
        app.host.chatSentHistory.clearAll()

        val focusRequester = FocusRequester()
        var viewportWidthDp by mutableStateOf(800.dp)
        var viewportHeightDp by mutableStateOf(360.dp)
        var chatBarScale by mutableFloatStateOf(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)

        RuntimeEnvironment.setQualifiers("w1280dp-h800dp")
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val look = LocalLinkpointLook.current
                    val barMaxWidth = computeChatBarMaxWidthDp(
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        scale = chatBarScale,
                        hasDesktopTaskbar = false,
                    )
                    val compactThreshold = computeScaledChatBarCompactThresholdDp(
                        chatBarScale = chatBarScale,
                        densityTokens = look.densityTokens,
                        isCommandPromptChrome = look.isCommandPromptChrome,
                        hasRetroInputWell = look.retroControlBevel.enabled,
                        fontScale = currentEffectiveFontScale(),
                    )
                    val isCompactChatBar = minOf(viewportWidthDp, barMaxWidth) < compactThreshold
                    val barMinHeight = computeScaledTouchTargetDp(scale = chatBarScale)
                    Box(modifier = Modifier.width(viewportWidthDp)) {
                        Box(modifier = Modifier.widthIn(max = barMaxWidth)) {
                            WorldChatBar(
                                host = app.host,
                                focusRequester = focusRequester,
                                onOpenFullChat = {},
                                compactLayout = isCompactChatBar,
                                barMinHeight = barMinHeight,
                            )
                        }
                    }
                }
            }

            fun verifyViewportScale(
                label: String,
                width: Int,
                height: Int,
                scale: Float,
                expectCompact: Boolean,
            ) {
                composeRule.runOnUiThread {
                    viewportWidthDp = width.dp
                    viewportHeightDp = height.dp
                    chatBarScale = scale
                }
                composeRule.waitForIdle()
                val expectedTarget = computeScaledTouchTargetDp(scale = scale)
                val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(expectedTarget)
                    .assertHeightIsAtLeast(expectedTarget)
                val _ = composeRule.onNodeWithTag("world_chat_range_toggle")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(expectedTarget)
                    .assertHeightIsAtLeast(expectedTarget)
                if (expectCompact) {
                    val _ = composeRule.onNodeWithTag("world_chat_overflow_toggle")
                        .assertIsDisplayed()
                        .assertWidthIsAtLeast(expectedTarget)
                        .assertHeightIsAtLeast(expectedTarget)
                } else {
                    composeRule.onNodeWithTag("world_chat_overflow_toggle").assertDoesNotExist()
                    val _ = composeRule.onNodeWithTag("world_chat_dictate")
                        .assertIsDisplayed()
                        .assertWidthIsAtLeast(expectedTarget)
                        .assertHeightIsAtLeast(expectedTarget)
                    val _ = composeRule.onNodeWithTag("world_chat_translate_toggle")
                        .assertIsDisplayed()
                        .assertWidthIsAtLeast(expectedTarget)
                        .assertHeightIsAtLeast(expectedTarget)
                }
                val inputBounds = composeRule.onNodeWithTag("world_chat_input")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(expectedTarget)
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: world_chat_input width (${inputBounds.width}) must stay >= ${COMPACT_CHAT_BAR_MIN_INPUT_WIDTH}",
                    inputBounds.width >= COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
                )
            }

            // 7-button state (speechRecognitionAvailable = true, no sent history yet)
            for ((w, h) in listOf(720 to 360, 800 to 360, 844 to 390)) {
                verifyViewportScale("7btn/${w}x$h/1.0x", w, h, 1.0f, expectCompact = true)
                verifyViewportScale("7btn/${w}x$h/1.25x", w, h, 1.25f, expectCompact = true)
                verifyViewportScale("7btn/${w}x$h/1.40x", w, h, 1.40f, expectCompact = true)
            }
            verifyViewportScale("7btn/840x480/1.0x", 840, 480, 1.0f, expectCompact = true)
            verifyViewportScale("7btn/840x480/1.25x", 840, 480, 1.25f, expectCompact = true)
            verifyViewportScale("7btn/840x480/1.40x", 840, 480, 1.40f, expectCompact = true)
            verifyViewportScale("7btn/1280x800/1.0x", 1280, 800, 1.0f, expectCompact = false)
            verifyViewportScale("7btn/1280x800/1.25x", 1280, 800, 1.25f, expectCompact = false)
            verifyViewportScale("7btn/1280x800/1.40x", 1280, 800, 1.40f, expectCompact = false)

            // 8-button state (speechRecognitionAvailable = true + showHistoryRecallTrigger = true)
            composeRule.runOnUiThread {
                app.host.chatSentHistory.record(ChatDraftKey.Local, "Previous local message")
            }
            composeRule.waitForIdle()

            for ((w, h) in listOf(720 to 360, 800 to 360, 844 to 390)) {
                verifyViewportScale("8btn/${w}x$h/1.25x", w, h, 1.25f, expectCompact = true)
                verifyViewportScale("8btn/${w}x$h/1.40x", w, h, 1.40f, expectCompact = true)
            }
            // On 840x480dp (560dp available) at 1.0x, seven or more buttons trigger compact fallback
            // so input stays >= 160dp instead of squeezing below the 160dp floor.
            verifyViewportScale("8btn/840x480/1.0x", 840, 480, 1.0f, expectCompact = true)
            verifyViewportScale("8btn/840x480/1.25x", 840, 480, 1.25f, expectCompact = true)
            verifyViewportScale("8btn/840x480/1.40x", 840, 480, 1.40f, expectCompact = true)
            verifyViewportScale("8btn/1280x800/1.40x", 1280, 800, 1.40f, expectCompact = false)
            val _ = composeRule.onNodeWithTag("world_chat_history_recall").assertIsDisplayed()
        } finally {
            app.host.chatSentHistory.clearAll()
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun worldChatBarPreservesInputFocusAcrossScaleDrivenCompactTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val serviceInfo = ServiceInfo().apply {
            packageName = app.packageName
            name = "app.linkpoint.viewer.FakeFocusRecognitionService"
        }
        shadowPm.addOrUpdateService(serviceInfo)
        shadowPm.addIntentFilterForService(
            ComponentName(serviceInfo.packageName, serviceInfo.name),
            IntentFilter(RecognitionService.SERVICE_INTERFACE),
        )
        app.host.chatSentHistory.clearAll()

        val focusRequester = FocusRequester()
        var chatBarScale by mutableFloatStateOf(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)
        var dismissedCount = 0

        RuntimeEnvironment.setQualifiers("w900dp-h480dp")
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val look = LocalLinkpointLook.current
                    val barMaxWidth = computeChatBarMaxWidthDp(
                        viewportWidthDp = 900.dp,
                        viewportHeightDp = 480.dp,
                        scale = chatBarScale,
                        hasDesktopTaskbar = false,
                    )
                    val compactThreshold = computeScaledChatBarCompactThresholdDp(
                        chatBarScale = chatBarScale,
                        densityTokens = look.densityTokens,
                        isCommandPromptChrome = look.isCommandPromptChrome,
                        hasRetroInputWell = look.retroControlBevel.enabled,
                        fontScale = currentEffectiveFontScale(),
                    )
                    val isCompactChatBar = minOf(900.dp, barMaxWidth) < compactThreshold
                    Box(modifier = Modifier.widthIn(max = barMaxWidth)) {
                        WorldChatBar(
                            host = app.host,
                            focusRequester = focusRequester,
                            onOpenFullChat = {},
                            onDismissed = { dismissedCount++ },
                            compactLayout = isCompactChatBar,
                            barMinHeight = computeScaledTouchTargetDp(scale = chatBarScale),
                            hudScale = chatBarScale,
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_chat_translate_toggle").assertIsDisplayed()
            val input = composeRule.onNodeWithTag("world_chat_input")
            val _ = input.performClick()
            input.performTextInput("Hello world")
            composeRule.waitForIdle()
            val _ = input.assertIsFocused()

            // The additional emoji control needs more room than 840dp; this wider desktop
            // can still transition non-compact (1.0x) -> compact (1.25x) -> compact (1.40x) -> non-compact (1.0x)
            for (nextScale in listOf(1.25f, 1.40f, 1.0f)) {
                composeRule.runOnUiThread {
                    chatBarScale = nextScale
                }
                composeRule.waitForIdle()
                if (nextScale > 1.0f) {
                    composeRule.onNodeWithTag("world_chat_translate_toggle").assertDoesNotExist()
                } else {
                    val _ = composeRule.onNodeWithTag("world_chat_translate_toggle").assertIsDisplayed()
                }
                val _ = composeRule.onNodeWithTag("world_chat_input")
                    .assertIsDisplayed()
                    .assertIsFocused()
                    .assertTextContains("Hello world")
                val bounds = composeRule.onNodeWithTag("world_chat_input").getUnclippedBoundsInRoot()
                assertTrue(
                    "world_chat_input width (${bounds.width}) at scale=$nextScale must stay >= ${COMPACT_CHAT_BAR_MIN_INPUT_WIDTH}",
                    bounds.width >= COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
                )
                assertEquals(
                    "Switching chatBarScale to $nextScale while typing must not dismiss the chat bar",
                    0,
                    dismissedCount,
                )
            }
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun phoneTopEssentialsStaysSingleRowAcross100To140ScaleWithConditionalChipsAndMcpKillSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalLayout = host.hudOverlayLayoutSettings.value
        val originalFilter = host.renderDebugFilter.value
        val originalMuted = host.audioSettings.value.masterMuted
        val originalXRay = host.complexityXRayEnabled.value
        val originalKillSwitch = host.mcpKillSwitchEngaged.value

        val phoneViewports = listOf(
            390.dp to 844.dp,
            430.dp to 932.dp,
        )
        val scales = listOf(1.0f, 1.25f, 1.40f)
        var currentViewport by mutableStateOf(phoneViewports.first())

        try {
            if (!originalMuted) {
                host.toggleMasterMute()
            }
            host.setHighlightTransparent(true)
            host.setComplexityXRayEnabled(true)
            host.triggerMcpKillSwitch(source = McpKillSwitchSource.USER)
            host.hudOverlayLayoutSettings.value = originalLayout.copy(topEssentialsScale = scales.first())

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                    val (vpWidth, vpHeight) = currentViewport
                    Box(modifier = Modifier.size(vpWidth, vpHeight)) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                        )
                    }
                }
            }

            for (vp in phoneViewports) {
                for (scale in scales) {
                    composeRule.runOnUiThread {
                        currentViewport = vp
                        host.hudOverlayLayoutSettings.value = originalLayout.copy(topEssentialsScale = scale)
                    }
                    composeRule.waitForIdle()

                    val label = "${vp.first.value.toInt()}x${vp.second.value.toInt()}dp @ ${scale}x"
                    val expectedHeight = computeScaledTouchTargetDp(scale = scale).value
                    val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertEquals(
                        "Phone top essentials bar must remain single-row (${expectedHeight}dp) on $label (measured=${barBounds.height})",
                        expectedHeight,
                        barBounds.height.value,
                        1.5f,
                    )

                    val killSwitchBounds = composeRule.onNodeWithTag("world_mcp_kill_switch_chip")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertTrue(
                        "Top essentials bar (${barBounds.right}) must not overlap MCP Kill Switch (${killSwitchBounds.left}) on $label",
                        barBounds.right <= killSwitchBounds.left + 1.dp,
                    )
                    val _ = composeRule.onNodeWithTag("world_top_essentials_overflow_hint")
                        .assertIsDisplayed()
                }
            }
        } finally {
            host.hudOverlayLayoutSettings.value = originalLayout
            host.renderDebugFilter.value = originalFilter
            if (host.audioSettings.value.masterMuted != originalMuted) {
                host.toggleMasterMute()
            }
            host.setComplexityXRayEnabled(originalXRay)
            if (!originalKillSwitch) {
                host.resetMcpKillSwitch()
            }
        }
    }
}

internal fun computeNonCompactChatBarRemainingInputWidthDp(
    availableWidth: Dp,
    targetSize: Dp,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    rangeButtonWidth: Dp = targetSize,
    outerHorizontalPadding: Dp = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
    itemSpacing: Dp = LookResolver.densityTokensFor(DensityProfile.STANDARD).microSpacing,
    inputRowHorizontalPadding: Dp = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
    inlineChromeWidth: Dp = 0.dp,
): Dp {
    val nonInputWidth = computeNonCompactChatBarMinWidthDp(
        targetSize = targetSize,
        buttonCount = buttonCount,
        rangeButtonWidth = rangeButtonWidth,
        outerHorizontalPadding = outerHorizontalPadding,
        itemSpacing = itemSpacing,
        inputRowHorizontalPadding = inputRowHorizontalPadding,
        inlineChromeWidth = inlineChromeWidth,
        minInputWidth = 0.dp,
    )
    return (availableWidth - nonInputWidth).coerceAtLeast(0.dp)
}
