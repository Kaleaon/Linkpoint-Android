package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
        val lockedState = app.getString(R.string.world_rlva_locked_state)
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
}
