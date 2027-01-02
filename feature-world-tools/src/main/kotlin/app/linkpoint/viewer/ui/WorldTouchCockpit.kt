package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.rememberEffectiveHighContrast
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.CyberpunkTelemetryHeaderRule
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.PipBoyHeaderTelemetryRule
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrame
import app.linkpoint.viewer.ui.components.pipBoyTacticalPanelFrame
import app.linkpoint.viewer.ui.components.rememberChromeArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.rememberPipBoyBracketStrokeWidth
import app.linkpoint.viewer.ui.components.rememberPipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Dedicated full-screen tools available on the primary display during Theater Mode. */
enum class TouchCockpitTab(
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    TRACKPAD(FeatureWorldToolsR.string.world_touch_cockpit_tab_trackpad, LinkpointIcons.Action.TouchInteract),
    CHAT(FeatureWorldToolsR.string.world_touch_cockpit_tab_chat, LinkpointIcons.Comms.ChatThread),
    RADAR(FeatureWorldToolsR.string.world_touch_cockpit_tab_radar, LinkpointIcons.Nav.Radar),
    INVENTORY(FeatureWorldToolsR.string.world_touch_cockpit_tab_inventory, LinkpointIcons.Inventory.Object),
    PHOTOTOOLS(FeatureWorldToolsR.string.world_touch_cockpit_tab_phototools, LinkpointIcons.Media.CameraSnapshot),
}

/** Avatar locomotion, posture, and permission state rendered inside [WorldTouchCockpit]. */
data class TouchCockpitDriveState(
    val isConnected: Boolean = true,
    val isSeated: Boolean = false,
    val isGroundSitting: Boolean = false,
    val isFlying: Boolean = false,
    val isLocomotionFlying: Boolean = false,
    val isFlyingSlow: Boolean = false,
    val isFalling: Boolean = false,
    val isJumping: Boolean = false,
    val alwaysRun: Boolean = false,
    val camMode: CameraMode = CameraMode.ORBIT,
    val movementControlStyle: MovementControlStyle = MovementControlStyle.JOYSTICK,
    val joystickHorizontalMode: JoystickHorizontalMode = JoystickHorizontalMode.TURN,
    val thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    val parcelAllowsFly: Boolean = true,
    val rlvaCanFly: Boolean = true,
    val rlvaCanAlwaysRun: Boolean = true,
    val rlvaCanSitGround: Boolean = true,
    val rlvaCanUnsit: Boolean = true,
    val scriptControls: ScriptControlState = ScriptControlState(),
    val inputEnabled: Boolean = true,
    val touchFirePressed: Boolean = false,
    val isMouselookForced: Boolean = false,
    val vehicleCockpitState: VehicleCockpitControlState = VehicleCockpitControlState(),
    val vehicleTelemetry: VehicleTelemetrySnapshot = VehicleTelemetrySnapshot(),
    val regionBorderGuard: RegionBorderGuardState = RegionBorderGuardState.SAFE,
    val movementPadScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
)

/** Callbacks for touch locomotion and posture actions inside [WorldTouchCockpit]. */
data class TouchCockpitDriveCallbacks(
    val onTouchJoystickStateChange: (TouchJoystickState) -> Unit = {},
    val onPulseForwardStep: (Int) -> Unit = {},
    val onPulseTurnStep: (Int) -> Unit = {},
    val onPulseStrafeStep: (Int) -> Unit = {},
    val onPulseVerticalStep: (Int) -> Unit = {},
    val onCancelVerticalStep: () -> Unit = {},
    val onToggleFly: () -> Unit = {},
    val onToggleAlwaysRun: () -> Unit = {},
    val onSitOnGround: () -> Unit = {},
    val onStandUp: () -> Unit = {},
    val onToggleMovementStyle: () -> Unit = {},
    val onToggleHorizontalMode: () -> Unit = {},
    val onTouchFirePressedChange: (Boolean) -> Unit = {},
    val onReleaseScriptControls: () -> Unit = {},
    val onToggleMouselook: () -> Unit = {},
    val onToggleVehicleThrottleLatch: (Int) -> Unit = {},
    val onStopVehicleThrottle: () -> Unit = {},
    val onToggleVehicleThrottleMode: () -> Unit = {},
    val onNudgeVehicleSteeringTrim: (Int) -> Unit = {},
    val onCenterVehicleSteeringTrim: () -> Unit = {},
    val onToggleVehicleAutoSlow: () -> Unit = {},
    val onSetVehiclePreferStandardPad: (Boolean) -> Unit = {},
)

/** Shared press interaction sources so sustained holds on cockpit buttons drive continuous movement. */
class TouchCockpitDriveInteractions(
    val forward: MutableInteractionSource = MutableInteractionSource(),
    val back: MutableInteractionSource = MutableInteractionSource(),
    val left: MutableInteractionSource = MutableInteractionSource(),
    val right: MutableInteractionSource = MutableInteractionSource(),
    val up: MutableInteractionSource = MutableInteractionSource(),
    val down: MutableInteractionSource = MutableInteractionSource(),
)

const val TRACKPAD_PINCH_DEADZONE_PX = 6f
const val TRACKPAD_MOUSELOOK_EXIT_THRESHOLD_METERS = 0.2f
const val TRACKPAD_TWO_FINGER_PAN_DEADZONE_PX = 12f
const val TRACKPAD_ZOOM_STEP_METERS = 1.0f
const val TRACKPAD_KEY_ORBIT_STEP_PX = 24f

/**
 * Primary-screen Touch Cockpit displayed while Linkpoint projects a full-screen 3D world onto an
 * external `android.app.Presentation` display. Provides an integrated avatar drive deck and
 * multi-touch camera trackpad, a persistent Stand bar whenever seated, a quick toggle for HUD-free
 * vs HUD-visible external projection, and full-screen Chat, Radar, Inventory, and Phototools panes.
 */
@Composable
fun WorldTouchCockpit(
    presentationState: ExternalPresentationState,
    cameraRig: CameraRig,
    bodyYawRadiansProvider: () -> Float,
    onToggleShowWornHuds: (Boolean) -> Unit,
    onExitTheaterMode: () -> Unit,
    chatContent: @Composable () -> Unit,
    radarContent: @Composable () -> Unit,
    inventoryContent: @Composable () -> Unit,
    phototoolsContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onSelectRadarTab: () -> Unit = {},
    selectedTab: TouchCockpitTab? = null,
    onSelectTab: ((TouchCockpitTab) -> Unit)? = null,
    worldKeyboardFocusActive: Boolean = false,
    driveState: TouchCockpitDriveState = TouchCockpitDriveState(),
    driveCallbacks: TouchCockpitDriveCallbacks = TouchCockpitDriveCallbacks(),
    driveInteractions: TouchCockpitDriveInteractions? = null,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val isStargate = pack.navChrome == NavChrome.STARGATE_COMMAND
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val isCyberpunk = pack.navChrome == NavChrome.CYBERPUNK
    val isArtDeco = pack.navChrome == NavChrome.LEFT_RAIL
    val effectiveHighContrast = rememberEffectiveHighContrast(look)
    val stargateColors = if (isStargate) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = cs.primary,
            surfaceBackground = cs.background,
            highContrast = effectiveHighContrast,
        )
    } else {
        null
    }
    val pipBoyAccent = if (isPipBoy) {
        rememberPipBoyTacticalAccentColor(
            accentColor = cs.primary,
            surfaceBackground = cs.background,
            look = look,
            highContrast = effectiveHighContrast,
        )
    } else {
        null
    }
    val cyberpunkColors = if (isCyberpunk) {
        cyberpunkTacticalColors(
            colorScheme = cs,
            accentColor = cs.primary,
            surfaceBackground = cs.background,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val artDecoStyle = rememberChromeArtDecoMetallicStyle(
        pack = pack,
        accentColor = cs.primary,
        surfaceBackground = cs.background,
        highContrast = look.highContrast,
    )
    val dividerColor = stargateColors?.divider
        ?: pipBoyAccent
        ?: cyberpunkColors?.divider
        ?: artDecoStyle?.subtleColor
        ?: Color.Unspecified
    val density = LocalDensity.current
    var headerHeightDp by remember { mutableStateOf(0.dp) }
    var internalSelectedTab by rememberSaveable { mutableStateOf(TouchCockpitTab.TRACKPAD) }
    val activeTab = selectedTab ?: internalSelectedTab
    val selectTab: (TouchCockpitTab) -> Unit = { nextTab ->
        internalSelectedTab = nextTab
        onSelectTab?.invoke(nextTab)
    }
    val resolvedInteractions = driveInteractions ?: remember { TouchCockpitDriveInteractions() }

    LaunchedEffect(activeTab) {
        if (activeTab == TouchCockpitTab.RADAR) {
            onSelectRadarTab()
        }
    }

    val rootFrameStyle = resolveWorldTouchCockpitRootFrameStyle(navChrome = pack.navChrome)
    val topLeadingClearance = LocalShellTopLeadingClearance.current
    val topCenterClearance = LocalShellTopCenterClearance.current
    val topSafeAreaDp = if (topLeadingClearance.isActive || topCenterClearance.isActive) {
        with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
    } else {
        0.dp
    }
    val topChromeClearanceDp = maxOf(
        topLeadingClearance.resolveUnconsumedTopClearanceDp(topSafeAreaDp),
        topCenterClearance.resolveUnconsumedTopClearanceDp(topSafeAreaDp),
    )

    ThemedSurface(
        modifier = modifier
            .then(if (topChromeClearanceDp > 0.dp) Modifier.padding(top = topChromeClearanceDp) else Modifier)
            .fillMaxSize()
            .then(
                when {
                    stargateColors != null -> Modifier.stargateTacticalFrame(
                        borderColor = stargateColors.border,
                        chevronColor = stargateColors.chevronActive,
                        chamferSize = rootFrameStyle.chamferSize,
                        showChevronNotches = rootFrameStyle.showChevronNotches,
                        sideChevronColor = stargateColors.chevronSide,
                        highContrast = effectiveHighContrast,
                    )

                    pipBoyAccent != null -> Modifier.pipBoyTacticalPanelFrame(
                        enabled = true,
                        color = pipBoyAccent,
                    )

                    cyberpunkColors != null -> Modifier.cyberpunkTacticalFrame(
                        borderColor = cyberpunkColors.border,
                        tickColor = cyberpunkColors.tick,
                        cutSize = rootFrameStyle.chamferSize,
                    )

                    isArtDeco -> Modifier.artDecoSteppedFrame(
                        fallbackAccent = cs.primary,
                        surfaceBackground = cs.background,
                        topSurfaceBackground = look.viewportOverlaySurface,
                        topZoneHeight = headerHeightDp,
                    )

                    else -> Modifier
                },
            )
            .testTag("world_touch_cockpit"),
        role = ThemedSurfaceRole.PANEL,
        shape = rootFrameStyle.shape,
        containerColor = cs.background,
        contentColor = cs.onBackground,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = true,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        val posture = LocalWindowPosture.current
        val layoutDirection = LocalLayoutDirection.current
        var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
        var containerWidthPx by remember { mutableFloatStateOf(0f) }
        var containerHeightPx by remember { mutableFloatStateOf(0f) }

        val showExitMouselook = driveState.camMode == CameraMode.MOUSELOOK
        val showReleaseKeys = shouldShowReleaseKeysChip(driveState.scriptControls)
        val showContextualBanner = showExitMouselook || showReleaseKeys
        val headerDivider: @Composable () -> Unit = {
            if (isArtDeco) {
                ArtDecoRuleHeaderDivider(
                    fallbackAccent = surfaceCs.primary,
                    showSteppedTicks = true,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier.testTag("world_touch_cockpit_art_deco_header_divider"),
                )
            } else {
                ThemedHorizontalDivider(color = dividerColor)
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    val nextOrigin = coords.positionInWindow()
                    val nextWidth = coords.size.width.toFloat()
                    val nextHeight = coords.size.height.toFloat()
                    if (nextOrigin != containerOriginInWindow) containerOriginInWindow = nextOrigin
                    if (nextWidth != containerWidthPx) containerWidthPx = nextWidth
                    if (nextHeight != containerHeightPx) containerHeightPx = nextHeight
                },
        ) {
            val isCompactHeight = maxHeight > 0.dp && maxHeight < HUD_SHORT_VIEWPORT_MAX_HEIGHT
            val effectiveContainerWidthPx = if (containerWidthPx > 0f) containerWidthPx else constraints.maxWidth.toFloat()
            val effectiveContainerHeightPx = if (containerHeightPx > 0f) containerHeightPx else constraints.maxHeight.toFloat()

            val useRootTwoPaneScaffold =
                (posture.isTabletop || posture.isBook) && activeTab != TouchCockpitTab.TRACKPAD
            val bookTrackpadGeometry = if (posture.isBook && activeTab == TouchCockpitTab.TRACKPAD) {
                posture.hingeBoundsPx?.let { bounds ->
                    with(density) {
                        computeHingeSplitGeometry(
                            containerOriginPx = containerOriginInWindow.x,
                            containerSizePx = effectiveContainerWidthPx,
                            hingeStartPx = bounds.left.toFloat(),
                            hingeEndPx = bounds.right.toFloat(),
                            minHingeGapPx = resolveMinHingeGapDp(posture).dp.toPx(),
                            minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP.dp.toPx(),
                        )
                    }
                }?.resolveForLayoutDirection(layoutDirection)
            } else {
                null
            }
            val cockpitLayoutTransitionKey = Triple(
                posture.kind,
                useRootTwoPaneScaffold,
                bookTrackpadGeometry != null,
            )
            val headerSlot = rememberMovableSlot<Boolean>(
                transitionKey = cockpitLayoutTransitionKey,
            ) { compact, focusModifier ->
                TouchCockpitHeader(
                    presentationState = presentationState,
                    activeTab = activeTab,
                    onToggleShowWornHuds = onToggleShowWornHuds,
                    onExitTheaterMode = onExitTheaterMode,
                    compactHeight = compact,
                    modifier = focusModifier
                        .onSizeChanged { size ->
                            headerHeightDp = with(density) { size.height.toDp() }
                        }
                        .testTag("world_touch_cockpit_header"),
                )
            }
            val tabStripSlot = rememberMovableSlot<Boolean>(
                transitionKey = cockpitLayoutTransitionKey,
            ) { compact, focusModifier ->
                TouchCockpitTabStrip(
                    selectedTab = activeTab,
                    onSelectTab = selectTab,
                    compactHeight = compact,
                    modifier = focusModifier,
                )
            }
            val bannersSlot = rememberMovableSlot<Boolean>(
                transitionKey = cockpitLayoutTransitionKey,
            ) { compact, focusModifier ->
                Column(modifier = focusModifier.fillMaxWidth()) {
                    if (compact) {
                        if (driveState.isSeated || showContextualBanner) {
                            TouchCockpitCompactBannersRow(
                                isSeated = driveState.isSeated,
                                isConnected = driveState.isConnected,
                                rlvaCanUnsit = driveState.rlvaCanUnsit,
                                inputEnabled = driveState.inputEnabled,
                                onStandUp = driveCallbacks.onStandUp,
                                showExitMouselook = showExitMouselook,
                                isMouselookForced = driveState.isMouselookForced,
                                showReleaseKeys = showReleaseKeys,
                                onToggleMouselook = driveCallbacks.onToggleMouselook,
                                onReleaseScriptControls = driveCallbacks.onReleaseScriptControls,
                                hudScale = hudScale,
                            )
                            ThemedHorizontalDivider(color = dividerColor)
                        }
                    } else {
                        if (driveState.isSeated) {
                            TouchCockpitSeatedStandBanner(
                                isConnected = driveState.isConnected,
                                rlvaCanUnsit = driveState.rlvaCanUnsit,
                                inputEnabled = driveState.inputEnabled,
                                onStandUp = driveCallbacks.onStandUp,
                            )
                            ThemedHorizontalDivider(color = dividerColor)
                        }
                        if (showContextualBanner) {
                            TouchCockpitContextualActionsBanner(
                                showExitMouselook = showExitMouselook,
                                isMouselookForced = driveState.isMouselookForced,
                                showReleaseKeys = showReleaseKeys,
                                isConnected = driveState.isConnected,
                                onToggleMouselook = driveCallbacks.onToggleMouselook,
                                onReleaseScriptControls = driveCallbacks.onReleaseScriptControls,
                                hudScale = hudScale,
                            )
                            ThemedHorizontalDivider(color = dividerColor)
                        }
                    }
                }
            }
            val contentSlot = rememberMovableSlot<Boolean>(
                transitionKey = cockpitLayoutTransitionKey,
            ) { compact, focusModifier ->
                when (activeTab) {
                    TouchCockpitTab.TRACKPAD -> CameraTrackpadPane(
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = bodyYawRadiansProvider,
                        showWornHuds = presentationState.showWornHudsOnExternalDisplay,
                        worldKeyboardFocusActive = worldKeyboardFocusActive,
                        driveState = driveState,
                        driveCallbacks = driveCallbacks,
                        driveInteractions = resolvedInteractions,
                        compactHeight = compact,
                        modifier = focusModifier.fillMaxSize(),
                    )

                    TouchCockpitTab.CHAT -> Box(
                        modifier = focusModifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_chat_pane"),
                    ) {
                        CompositionLocalProvider(LocalShellSubscreenHeaderController provides null) {
                            chatContent()
                        }
                    }

                    TouchCockpitTab.RADAR -> Box(
                        modifier = focusModifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_radar_pane"),
                    ) {
                        radarContent()
                    }

                    TouchCockpitTab.INVENTORY -> Box(
                        modifier = focusModifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_inventory_pane"),
                    ) {
                        inventoryContent()
                    }

                    TouchCockpitTab.PHOTOTOOLS -> Box(
                        modifier = focusModifier
                            .fillMaxSize()
                            .padding(
                                horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                vertical = LocalLinkpointDensity.current.compactSpacing,
                            )
                            .testTag("world_touch_cockpit_phototools_pane"),
                    ) {
                        phototoolsContent()
                    }
                }
            }

            val useCompactChrome = isCompactHeight || (posture.isTabletop && activeTab == TouchCockpitTab.TRACKPAD)
            val renderFlatColumn: @Composable () -> Unit = {
                Column(modifier = Modifier.fillMaxSize()) {
                    headerSlot(useCompactChrome)
                    headerDivider()
                    tabStripSlot(useCompactChrome)
                    ThemedHorizontalDivider(color = dividerColor)
                    bannersSlot(useCompactChrome)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("world_touch_cockpit_content"),
                    ) {
                        contentSlot(isCompactHeight)
                    }
                }
            }
            when {
                useRootTwoPaneScaffold -> {
                    val splitMode = if (posture.isTabletop) {
                        SplitCockpitMode.TABLETOP
                    } else {
                        SplitCockpitMode.BOOK
                    }
                    FoldableTwoPaneScaffold(
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = containerOriginInWindow,
                        containerWidthPx = effectiveContainerWidthPx,
                        containerHeightPx = effectiveContainerHeightPx,
                        fallbackToSinglePaneInTabletopWithoutHinge = true,
                        fallbackToSinglePaneInBookWithoutHinge = true,
                        horizontalHingeDividerColor = dividerColor,
                        verticalHingeDividerColor = dividerColor,
                        primaryContent = { paneModifier ->
                            Column(
                                modifier = paneModifier.verticalScroll(rememberScrollState()),
                            ) {
                                headerSlot(isCompactHeight)
                                headerDivider()
                                tabStripSlot(isCompactHeight)
                                ThemedHorizontalDivider(color = dividerColor)
                                bannersSlot(isCompactHeight)
                            }
                        },
                        secondaryContent = { paneModifier ->
                            Box(
                                modifier = paneModifier.testTag("world_touch_cockpit_content"),
                            ) {
                                contentSlot(isCompactHeight)
                            }
                        },
                    )
                }

                bookTrackpadGeometry != null -> {
                    val leadingWidthDp = with(density) { bookTrackpadGeometry.startSizePx.toDp() }
                    val hingeGapDp = with(density) { bookTrackpadGeometry.hingeGapPx.toDp() }
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Box(modifier = Modifier.width(leadingWidthDp)) {
                                headerSlot(isCompactHeight)
                            }
                            Spacer(modifier = Modifier.width(hingeGapDp))
                            Column(modifier = Modifier.weight(1f)) {
                                tabStripSlot(isCompactHeight)
                                bannersSlot(isCompactHeight)
                            }
                        }
                        headerDivider()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("world_touch_cockpit_content"),
                        ) {
                            contentSlot(isCompactHeight)
                        }
                    }
                }

                else -> renderFlatColumn()
            }
        }
    }
}

@Composable
fun WorldTouchCockpit(
    host: ViewerHost,
    presentationState: ExternalPresentationState,
    cameraRig: CameraRig,
    phototoolsContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    selectedTab: TouchCockpitTab? = null,
    onSelectTab: ((TouchCockpitTab) -> Unit)? = null,
    worldKeyboardFocusActive: Boolean = false,
    driveState: TouchCockpitDriveState = TouchCockpitDriveState(),
    driveCallbacks: TouchCockpitDriveCallbacks = TouchCockpitDriveCallbacks(),
    driveInteractions: TouchCockpitDriveInteractions? = null,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    WorldTouchCockpit(
        presentationState = presentationState,
        cameraRig = cameraRig,
        bodyYawRadiansProvider = { host.session.bodyYawRadians },
        onToggleShowWornHuds = host::setExternalDisplayShowWornHuds,
        onExitTheaterMode = { host.setTheaterModeEnabled(false) },
        chatContent = { FeatureWorldToolsHostBridge.modals.ChatScreen(host) },
        radarContent = { FeatureWorldToolsHostBridge.modals.PeopleHubScreen(host) },
        inventoryContent = { FeatureWorldToolsHostBridge.modals.InventoryScreen(host) },
        phototoolsContent = phototoolsContent,
        onSelectRadarTab = { host.peopleHubTab.value = PeopleHubTab.NEARBY },
        selectedTab = selectedTab,
        onSelectTab = onSelectTab,
        worldKeyboardFocusActive = worldKeyboardFocusActive,
        driveState = driveState,
        driveCallbacks = driveCallbacks,
        driveInteractions = driveInteractions,
        hudScale = hudScale,
        modifier = modifier,
    )
}

@Composable
private fun TouchCockpitCompactBannersRow(
    isSeated: Boolean,
    isConnected: Boolean,
    rlvaCanUnsit: Boolean,
    inputEnabled: Boolean,
    onStandUp: () -> Unit,
    showExitMouselook: Boolean,
    isMouselookForced: Boolean,
    showReleaseKeys: Boolean,
    onToggleMouselook: () -> Unit,
    onReleaseScriptControls: () -> Unit,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val look = LocalLinkpointLook.current
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val chipMinSize = computeScaledTouchTargetDp(scale = clampedScale)
    val performHaptic = rememberHapticPerformer()
    val standLockedState = stringResource(FeatureWorldToolsR.string.world_rlva_locked_state)
    val exitMouselookLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_exit_mouselook)
    val exitMouselookCd = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_exit_mouselook_cd)
    val exitMouselookState = stringResource(
        if (isMouselookForced) {
            FeatureWorldToolsR.string.world_rlva_locked_state
        } else {
            FeatureWorldToolsR.string.camera_mode_mouselook
        },
    )
    val releaseKeysLabel = stringResource(FeatureWorldToolsR.string.world_release_keys_chip)
    val releaseKeysCd = stringResource(FeatureWorldToolsR.string.world_release_keys_cd)
    val releaseKeysState = stringResource(
        if (isConnected) {
            FeatureWorldToolsR.string.world_touch_cockpit_release_keys_active_state
        } else {
            FeatureWorldToolsR.string.world_touch_cockpit_disconnected_state
        },
    )
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        containerColor = look.viewportOverlaySurface,
        border = look.viewportOverlayBorder,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointDensity.current
        LinkpointHorizontalScrollStrip(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.compactSpacing),
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSeated) {
                ThemedButton(
                    enabled = isStandUpButtonEnabled(
                        isConnected = isConnected,
                        rlvaCanUnsit = rlvaCanUnsit,
                        inputEnabled = inputEnabled,
                    ),
                    onClick = {
                        if (inputEnabled) {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onStandUp()
                        }
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = contentCs.tertiaryContainer,
                        contentColor = contentCs.onTertiaryContainer,
                    ),
                    border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
                        null
                    } else {
                        look.borderStroke(color = contentCs.hudOverlayBorderColor(look, contentCs.tertiary))
                    },
                    shape = look.chipShape,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 112.dp, minHeight = 48.dp)
                        .semantics {
                            if (!rlvaCanUnsit) {
                                stateDescription = standLockedState
                            }
                        }
                        .testTag("world_touch_cockpit_stand_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.SitTarget,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_world_action_stand),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showExitMouselook || showReleaseKeys) {
                Row(
                    modifier = Modifier.testTag("world_touch_cockpit_contextual_banner"),
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showExitMouselook) {
                        ThemedHudChip(
                            label = exitMouselookLabel,
                            icon = if (isMouselookForced) LinkpointIcons.System.Locked else LinkpointIcons.Action.Close,
                            active = !isMouselookForced,
                            accent = if (isMouselookForced) contentCs.tertiary else contentCs.primary,
                            enabled = !isMouselookForced,
                            contentDescription = exitMouselookCd,
                            stateDescription = exitMouselookState,
                            scale = clampedScale,
                            onClick = onToggleMouselook,
                            modifier = Modifier
                                .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                                .testTag("world_touch_cockpit_exit_mouselook_button"),
                        )
                    }
                    if (showReleaseKeys) {
                        ThemedHudChip(
                            label = releaseKeysLabel,
                            icon = LinkpointIcons.System.Unlocked,
                            active = isConnected,
                            accent = contentCs.primary,
                            enabled = isConnected,
                            contentDescription = releaseKeysCd,
                            stateDescription = releaseKeysState,
                            scale = clampedScale,
                            onClick = onReleaseScriptControls,
                            modifier = Modifier
                                .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                                .testTag("world_touch_cockpit_release_keys_chip"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TouchCockpitSeatedStandBanner(
    isConnected: Boolean,
    rlvaCanUnsit: Boolean,
    inputEnabled: Boolean,
    onStandUp: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val performHaptic = rememberHapticPerformer()
    val standLockedState = stringResource(FeatureWorldToolsR.string.world_rlva_locked_state)
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        containerColor = look.viewportOverlaySurface,
        border = look.viewportOverlayBorder,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.screenPadding,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                enabled = isStandUpButtonEnabled(
                    isConnected = isConnected,
                    rlvaCanUnsit = rlvaCanUnsit,
                    inputEnabled = inputEnabled,
                ),
                onClick = {
                    if (inputEnabled) {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onStandUp()
                    }
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = contentCs.tertiaryContainer,
                    contentColor = contentCs.onTertiaryContainer,
                ),
                border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
                    null
                } else {
                    look.borderStroke(color = contentCs.hudOverlayBorderColor(look, contentCs.tertiary))
                },
                shape = look.chipShape,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 128.dp, minHeight = 48.dp)
                    .semantics {
                        if (!rlvaCanUnsit) {
                            stateDescription = standLockedState
                        }
                    }
                    .testTag("world_touch_cockpit_stand_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.SitTarget,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_world_action_stand),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TouchCockpitContextualActionsBanner(
    showExitMouselook: Boolean,
    isMouselookForced: Boolean,
    showReleaseKeys: Boolean,
    isConnected: Boolean,
    onToggleMouselook: () -> Unit,
    onReleaseScriptControls: () -> Unit,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val chipMinSize = computeScaledTouchTargetDp(scale = clampedScale)
    val exitMouselookLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_exit_mouselook)
    val exitMouselookCd = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_exit_mouselook_cd)
    val exitMouselookState = stringResource(
        if (isMouselookForced) {
            FeatureWorldToolsR.string.world_rlva_locked_state
        } else {
            FeatureWorldToolsR.string.camera_mode_mouselook
        },
    )
    val releaseKeysLabel = stringResource(FeatureWorldToolsR.string.world_release_keys_chip)
    val releaseKeysCd = stringResource(FeatureWorldToolsR.string.world_release_keys_cd)
    val releaseKeysState = stringResource(
        if (isConnected) {
            FeatureWorldToolsR.string.world_touch_cockpit_release_keys_active_state
        } else {
            FeatureWorldToolsR.string.world_touch_cockpit_disconnected_state
        },
    )

    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(look.panelSurface)
            .padding(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.compactSpacing,
            )
            .testTag("world_touch_cockpit_contextual_banner"),
        horizontalSpacing = 8.dp,
        verticalSpacing = 6.dp,
    ) {
        if (showExitMouselook) {
            ThemedHudChip(
                label = exitMouselookLabel,
                icon = if (isMouselookForced) LinkpointIcons.System.Locked else LinkpointIcons.Action.Close,
                active = !isMouselookForced,
                accent = if (isMouselookForced) cs.tertiary else cs.primary,
                enabled = !isMouselookForced,
                contentDescription = exitMouselookCd,
                stateDescription = exitMouselookState,
                scale = clampedScale,
                onClick = onToggleMouselook,
                modifier = Modifier
                    .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                    .testTag("world_touch_cockpit_exit_mouselook_button"),
            )
        }
        if (showReleaseKeys) {
            ThemedHudChip(
                label = releaseKeysLabel,
                icon = LinkpointIcons.System.Unlocked,
                active = isConnected,
                accent = cs.primary,
                enabled = isConnected,
                contentDescription = releaseKeysCd,
                stateDescription = releaseKeysState,
                scale = clampedScale,
                onClick = onReleaseScriptControls,
                modifier = Modifier
                    .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                    .testTag("world_touch_cockpit_release_keys_chip"),
            )
        }
    }
}

data class WorldTouchCockpitRootFrameStyle(
    val shape: Shape,
    val chamferSize: Dp,
    val showChevronNotches: Boolean,
)

fun resolveWorldTouchCockpitRootFrameStyle(
    navChrome: NavChrome,
): WorldTouchCockpitRootFrameStyle {
    val resolved = resolveChamferedContainerFrameStyle(
        navChrome = navChrome,
        role = ChamferedContainerFrameRole.TOUCH_COCKPIT_ROOT,
    )
    return WorldTouchCockpitRootFrameStyle(
        shape = resolved.shape,
        chamferSize = resolved.chamferSize,
        showChevronNotches = resolved.showChevronNotches,
    )
}

data class TouchCockpitHeaderFrameStyle(
    val shape: Shape,
    val border: BorderStroke?,
    val chamferSize: Dp,
)

fun resolveTouchCockpitHeaderFrameStyle(
    navChrome: NavChrome,
    fallbackBorder: BorderStroke?,
): TouchCockpitHeaderFrameStyle {
    val resolved = resolveChamferedContainerFrameStyle(
        navChrome = navChrome,
        role = ChamferedContainerFrameRole.TOUCH_COCKPIT_HEADER,
        fallbackBorder = fallbackBorder,
    )
    return TouchCockpitHeaderFrameStyle(
        shape = resolved.shape,
        border = resolved.border,
        chamferSize = resolved.chamferSize,
    )
}

@Composable
private fun TouchCockpitHeader(
    presentationState: ExternalPresentationState,
    activeTab: TouchCockpitTab,
    onToggleShowWornHuds: (Boolean) -> Unit,
    onExitTheaterMode: () -> Unit,
    modifier: Modifier = Modifier,
    compactHeight: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val isStargate = pack.navChrome == NavChrome.STARGATE_COMMAND
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val isCyberpunk = pack.navChrome == NavChrome.CYBERPUNK
    val isArtDeco = pack.navChrome == NavChrome.LEFT_RAIL
    val pipBoyEffectiveHighContrast = rememberEffectiveHighContrast(look)
    val pipBoyAccent = if (isPipBoy) {
        rememberPipBoyTacticalAccentColor(
            accentColor = cs.primary,
            surfaceBackground = look.viewportOverlaySurface,
            look = look,
            highContrast = pipBoyEffectiveHighContrast,
        )
    } else {
        null
    }
    val pipBoyBracketStrokeWidth = rememberPipBoyBracketStrokeWidth(
        baseWidth = 1.5.dp,
        look = look,
        highContrast = pipBoyEffectiveHighContrast,
    )
    val cyberpunkColors = if (isCyberpunk) {
        cyberpunkTacticalColors(
            colorScheme = cs,
            accentColor = cs.primary,
            surfaceBackground = look.viewportOverlaySurface,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val displayFallback = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_external_display_fallback)
    val displayName = presentationState.activeDisplayName?.takeIf { it.isNotBlank() } ?: displayFallback
    val resolution = presentationState.activeResolutionLabel
    val displaySubtitle = if (resolution.isNotEmpty()) "$displayName • $resolution" else displayName
    val hudToggleCd = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_show_hud_cd)
    val exitCd = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_exit_cd)
    val performHaptic = rememberHapticPerformer()

    val density = look.densityTokens
    val headerFrameStyle = resolveTouchCockpitHeaderFrameStyle(
        navChrome = pack.navChrome,
        fallbackBorder = look.viewportOverlayBorder,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = headerFrameStyle.shape,
        containerColor = look.viewportOverlaySurface,
        border = headerFrameStyle.border,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .then(
                when {
                    pipBoyAccent != null -> Modifier.pipBoyTacticalPanelFrame(
                        enabled = true,
                        color = pipBoyAccent,
                        armLength = 8.dp,
                        strokeWidth = pipBoyBracketStrokeWidth,
                    )

                    cyberpunkColors != null -> Modifier.cyberpunkTacticalFrame(
                        borderColor = cyberpunkColors.border,
                        tickColor = cyberpunkColors.tick,
                        cutSize = headerFrameStyle.chamferSize,
                        armLength = 8.dp,
                        strokeWidth = look.cornerTickStrokeWidth(baseWidth = 1.5.dp),
                    )

                    else -> Modifier
                },
            ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (compactHeight) density.compactSpacing else density.cardPadding,
                    vertical = if (compactHeight) 2.dp else density.rowVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(if (compactHeight) density.microSpacing else density.listSpacing),
        ) {
            if (isStargate) {
                StargateChevronTelemetryAccent(
                    activeIndex = activeTab.ordinal % 7,
                    accentColor = contentCs.primary,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .testTag("world_touch_cockpit_stargate_chevron_accent"),
                )
            } else if (isPipBoy) {
                PipBoyHeaderTelemetryRule(
                    activeIndex = activeTab.ordinal,
                    accentColor = contentCs.primary,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .testTag("world_touch_cockpit_pipboy_telemetry_rule"),
                )
            } else if (isCyberpunk) {
                CyberpunkTelemetryHeaderRule(
                    activeIndex = activeTab.ordinal,
                    accentColor = contentCs.primary,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .testTag("world_touch_cockpit_cyberpunk_telemetry_rule"),
                )
            } else if (isArtDeco) {
                ArtDecoRuleHeaderDivider(
                    fallbackAccent = contentCs.primary,
                    showSteppedTicks = true,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier.testTag("world_touch_cockpit_art_deco_header_rule"),
                )
            }
            val hudToggleInteractionSource = remember { MutableInteractionSource() }
            val hudToggleSlot = rememberMovableSlot<Boolean>(
                transitionKey = compactHeight,
            ) { isCompactTile, focusModifier ->
                val hudToggleShape = if (isCompactTile) look.chipShape else look.tileShape
                ThemedSurface( // guardrail-allow-non-overlay-surface: inner HUD toggle tile inside TouchCockpitHeader
                    role = ThemedSurfaceRole.TILE,
                    shape = hudToggleShape,
                    containerColor = contentCs.surfaceContainerHigh,
                    modifier = focusModifier
                        .then(if (isCompactTile) Modifier else Modifier.fillMaxWidth())
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(hudToggleShape)
                        .themedInteractiveState(
                            interactionSource = hudToggleInteractionSource,
                            shape = hudToggleShape,
                        )
                        .audioToggleable(
                            value = presentationState.showWornHudsOnExternalDisplay,
                            interactionSource = hudToggleInteractionSource,
                            indication = LocalIndication.current,
                            role = Role.Switch,
                            onValueChange = { next ->
                                performHaptic(if (next) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF)
                                onToggleShowWornHuds(next)
                            },
                        )
                        .semantics { contentDescription = hudToggleCd }
                        .testTag("world_touch_cockpit_hud_toggle"),
                ) {
                    if (isCompactTile) {
                        Row(
                            modifier = Modifier.padding(horizontal = density.compactSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_show_hud),
                                style = MaterialTheme.typography.labelMedium,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            ThemedSwitch(
                                checked = presentationState.showWornHudsOnExternalDisplay,
                                onCheckedChange = null,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.compactSpacing,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_show_hud),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = contentCs.onSurface,
                                )
                                Text(
                                    text = stringResource(
                                        if (presentationState.showWornHudsOnExternalDisplay) {
                                            FeatureWorldToolsR.string.world_touch_cockpit_hud_visible_badge
                                        } else {
                                            FeatureWorldToolsR.string.world_touch_cockpit_hud_free_badge
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                            ThemedSwitch(
                                checked = presentationState.showWornHudsOnExternalDisplay,
                                onCheckedChange = null,
                            )
                        }
                    }
                }
            }
            if (compactHeight) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Media.ParcelStream,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = displaySubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("world_touch_cockpit_display_info"),
                        )
                    }
                    hudToggleSlot(true)
                    ThemedButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onExitTheaterMode()
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        shape = look.chipShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = exitCd }
                            .testTag("world_touch_cockpit_exit_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_exit),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Media.ParcelStream,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = displaySubtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("world_touch_cockpit_display_info"),
                        )
                    }
                    ThemedButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onExitTheaterMode()
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        shape = look.chipShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = exitCd }
                            .testTag("world_touch_cockpit_exit_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_exit),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                hudToggleSlot(false)
            }
        }
    }
}

@Composable
private fun TouchCockpitTabStrip(
    selectedTab: TouchCockpitTab,
    onSelectTab: (TouchCockpitTab) -> Unit,
    modifier: Modifier = Modifier,
    compactHeight: Boolean = false,
) {
    val density = LocalLinkpointDensity.current
    ThemedSegmentedSelector(
        options = TouchCockpitTab.entries.map { tab ->
            ThemedSegmentedOption(
                value = tab,
                label = stringResource(tab.labelRes),
                icon = tab.icon,
                testTag = "world_touch_cockpit_tab_${tab.name.lowercase()}",
            )
        },
        selectedValue = selectedTab,
        onSelect = onSelectTab,
        compact = true,
        scrollable = true,
        modifier = modifier.padding(
            horizontal = if (compactHeight) density.compactSpacing else density.textButtonHorizontalPadding,
            vertical = if (compactHeight) 0.dp else density.compactSpacing,
        ),
    )
}
