package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardDoubleArrowLeft
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.CyberpunkTelemetryHeaderRule
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.PipBoyHeaderTelemetryRule
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrame
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.pipBoyTacticalPanelFrame
import app.linkpoint.viewer.ui.components.rememberChromeArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.shouldDrawHudIconButtonExplicitBorder
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.ViewportTouchController
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Dedicated full-screen tools available on the primary display during Theater Mode. */
enum class TouchCockpitTab(
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    TRACKPAD(R.string.world_touch_cockpit_tab_trackpad, LinkpointIcons.Action.TouchInteract),
    CHAT(R.string.world_touch_cockpit_tab_chat, LinkpointIcons.Comms.ChatThread),
    RADAR(R.string.world_touch_cockpit_tab_radar, LinkpointIcons.Nav.Radar),
    INVENTORY(R.string.world_touch_cockpit_tab_inventory, LinkpointIcons.Inventory.Object),
    PHOTOTOOLS(R.string.world_touch_cockpit_tab_phototools, LinkpointIcons.Media.CameraSnapshot),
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

internal const val TRACKPAD_PINCH_DEADZONE_PX = 6f
internal const val TRACKPAD_MOUSELOOK_EXIT_THRESHOLD_METERS = 0.2f
internal const val TRACKPAD_TWO_FINGER_PAN_DEADZONE_PX = 12f
internal const val TRACKPAD_ZOOM_STEP_METERS = 1.0f
internal const val TRACKPAD_KEY_ORBIT_STEP_PX = 24f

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
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val isStargate = pack.navChrome == NavChrome.STARGATE_COMMAND
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val isCyberpunk = pack.navChrome == NavChrome.CYBERPUNK
    val isArtDeco = pack.navChrome == NavChrome.LEFT_RAIL
    val stargateColors = if (isStargate) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = cs.primary,
            surfaceBackground = cs.background,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val pipBoyAccent = if (isPipBoy) {
        resolvePipBoyTacticalAccentColor(
            accentColor = cs.primary,
            surfaceBackground = cs.background,
            highContrast = look.highContrast,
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
    val topLeadingClearanceDp = if (topLeadingClearance.isActive) {
        val topSafeAreaDp = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
        topLeadingClearance.resolveUnconsumedTopClearanceDp(topSafeAreaDp)
    } else {
        0.dp
    }

    ThemedSurface(
        modifier = modifier
            .then(if (topLeadingClearanceDp > 0.dp) Modifier.padding(top = topLeadingClearanceDp) else Modifier)
            .fillMaxSize()
            .then(
                when {
                    stargateColors != null -> Modifier.stargateTacticalFrame(
                        borderColor = stargateColors.border,
                        chevronColor = stargateColors.chevronActive,
                        chamferSize = rootFrameStyle.chamferSize,
                        showChevronNotches = rootFrameStyle.showChevronNotches,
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
        Column(modifier = Modifier.fillMaxSize()) {
            TouchCockpitHeader(
                presentationState = presentationState,
                activeTab = activeTab,
                onToggleShowWornHuds = onToggleShowWornHuds,
                onExitTheaterMode = onExitTheaterMode,
                modifier = Modifier
                    .onSizeChanged { size ->
                        headerHeightDp = with(density) { size.height.toDp() }
                    }
                    .testTag("world_touch_cockpit_header"),
            )
            if (isArtDeco) {
                ArtDecoRuleHeaderDivider(
                    fallbackAccent = cs.primary,
                    showSteppedTicks = true,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier.testTag("world_touch_cockpit_art_deco_header_divider"),
                )
            } else {
                ThemedHorizontalDivider(color = dividerColor)
            }
            TouchCockpitTabStrip(
                selectedTab = activeTab,
                onSelectTab = selectTab,
            )
            ThemedHorizontalDivider(color = dividerColor)
            if (driveState.isSeated) {
                TouchCockpitSeatedStandBanner(
                    isConnected = driveState.isConnected,
                    rlvaCanUnsit = driveState.rlvaCanUnsit,
                    inputEnabled = driveState.inputEnabled,
                    onStandUp = driveCallbacks.onStandUp,
                )
                ThemedHorizontalDivider(color = dividerColor)
            }
            val showExitMouselook = driveState.camMode == CameraMode.MOUSELOOK
            val showReleaseKeys = shouldShowReleaseKeysChip(driveState.scriptControls)
            if (showExitMouselook || showReleaseKeys) {
                TouchCockpitContextualActionsBanner(
                    showExitMouselook = showExitMouselook,
                    isMouselookForced = driveState.isMouselookForced,
                    showReleaseKeys = showReleaseKeys,
                    isConnected = driveState.isConnected,
                    onToggleMouselook = driveCallbacks.onToggleMouselook,
                    onReleaseScriptControls = driveCallbacks.onReleaseScriptControls,
                )
                ThemedHorizontalDivider(color = dividerColor)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("world_touch_cockpit_content"),
            ) {
                when (activeTab) {
                    TouchCockpitTab.TRACKPAD -> CameraTrackpadPane(
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = bodyYawRadiansProvider,
                        showWornHuds = presentationState.showWornHudsOnExternalDisplay,
                        worldKeyboardFocusActive = worldKeyboardFocusActive,
                        driveState = driveState,
                        driveCallbacks = driveCallbacks,
                        driveInteractions = resolvedInteractions,
                        modifier = Modifier.fillMaxSize(),
                    )

                    TouchCockpitTab.CHAT -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_chat_pane"),
                    ) {
                        chatContent()
                    }

                    TouchCockpitTab.RADAR -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_radar_pane"),
                    ) {
                        radarContent()
                    }

                    TouchCockpitTab.INVENTORY -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_inventory_pane"),
                    ) {
                        inventoryContent()
                    }

                    TouchCockpitTab.PHOTOTOOLS -> Box(
                        modifier = Modifier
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
) {
    WorldTouchCockpit(
        presentationState = presentationState,
        cameraRig = cameraRig,
        bodyYawRadiansProvider = { host.session.bodyYawRadians },
        onToggleShowWornHuds = host::setExternalDisplayShowWornHuds,
        onExitTheaterMode = { host.setTheaterModeEnabled(false) },
        chatContent = { ChatScreen(host) },
        radarContent = { PeopleHubScreen(host) },
        inventoryContent = { InventoryScreen(host) },
        phototoolsContent = phototoolsContent,
        onSelectRadarTab = { host.peopleHubTab.value = PeopleHubTab.NEARBY },
        selectedTab = selectedTab,
        onSelectTab = onSelectTab,
        worldKeyboardFocusActive = worldKeyboardFocusActive,
        driveState = driveState,
        driveCallbacks = driveCallbacks,
        driveInteractions = driveInteractions,
        modifier = modifier,
    )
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
    val standLockedState = stringResource(WorldToolsR.string.world_rlva_locked_state)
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
                    text = stringResource(R.string.world_world_action_stand),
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
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val exitMouselookLabel = stringResource(R.string.world_touch_cockpit_exit_mouselook)
    val exitMouselookCd = stringResource(R.string.world_touch_cockpit_exit_mouselook_cd)
    val exitMouselookState = stringResource(
        if (isMouselookForced) {
            WorldToolsR.string.world_rlva_locked_state
        } else {
            WorldToolsR.string.camera_mode_mouselook
        },
    )
    val releaseKeysLabel = stringResource(R.string.world_release_keys_chip)
    val releaseKeysCd = stringResource(R.string.world_release_keys_cd)
    val releaseKeysState = stringResource(
        if (isConnected) {
            R.string.world_touch_cockpit_release_keys_active_state
        } else {
            R.string.world_touch_cockpit_disconnected_state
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
                onClick = onToggleMouselook,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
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
                onClick = onReleaseScriptControls,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_release_keys_chip"),
            )
        }
    }
}

internal data class WorldTouchCockpitRootFrameStyle(
    val shape: Shape,
    val chamferSize: Dp,
    val showChevronNotches: Boolean,
)

internal fun resolveWorldTouchCockpitRootFrameStyle(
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

internal data class TouchCockpitHeaderFrameStyle(
    val shape: Shape,
    val border: BorderStroke?,
    val chamferSize: Dp,
)

internal fun resolveTouchCockpitHeaderFrameStyle(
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
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val isStargate = pack.navChrome == NavChrome.STARGATE_COMMAND
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val isCyberpunk = pack.navChrome == NavChrome.CYBERPUNK
    val isArtDeco = pack.navChrome == NavChrome.LEFT_RAIL
    val pipBoyAccent = if (isPipBoy) {
        resolvePipBoyTacticalAccentColor(
            accentColor = cs.primary,
            surfaceBackground = look.viewportOverlaySurface,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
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
    val displayFallback = stringResource(R.string.world_touch_cockpit_external_display_fallback)
    val displayName = presentationState.activeDisplayName?.takeIf { it.isNotBlank() } ?: displayFallback
    val resolution = presentationState.activeResolutionLabel
    val displaySubtitle = if (resolution.isNotEmpty()) "$displayName • $resolution" else displayName
    val hudToggleCd = stringResource(R.string.world_touch_cockpit_show_hud_cd)
    val exitCd = stringResource(R.string.world_touch_cockpit_exit_cd)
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
                        strokeWidth = 1.5.dp,
                    )

                    cyberpunkColors != null -> Modifier.cyberpunkTacticalFrame(
                        borderColor = cyberpunkColors.border,
                        tickColor = cyberpunkColors.tick,
                        cutSize = headerFrameStyle.chamferSize,
                        armLength = 8.dp,
                        strokeWidth = 1.5.dp,
                    )

                    else -> Modifier
                },
            ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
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
                        text = stringResource(R.string.world_touch_cockpit_title),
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
                        text = stringResource(R.string.world_touch_cockpit_exit),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val hudToggleInteractionSource = remember { MutableInteractionSource() }
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = look.chipShape,
                containerColor = contentCs.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(look.chipShape)
                    .themedInteractiveState(
                        interactionSource = hudToggleInteractionSource,
                        shape = look.chipShape,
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = LocalLinkpointDensity.current.screenPadding,
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.world_touch_cockpit_show_hud),
                            style = MaterialTheme.typography.labelLarge,
                            color = contentCs.onSurface,
                        )
                        Text(
                            text = stringResource(
                                if (presentationState.showWornHudsOnExternalDisplay) {
                                    R.string.world_touch_cockpit_hud_visible_badge
                                } else {
                                    R.string.world_touch_cockpit_hud_free_badge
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
}

@Composable
private fun TouchCockpitTabStrip(
    selectedTab: TouchCockpitTab,
    onSelectTab: (TouchCockpitTab) -> Unit,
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
        modifier = Modifier.padding(
            horizontal = density.textButtonHorizontalPadding,
            vertical = density.compactSpacing,
        ),
    )
}

@Composable
private fun CameraTrackpadPane(
    cameraRig: CameraRig,
    bodyYawRadiansProvider: () -> Float,
    showWornHuds: Boolean,
    worldKeyboardFocusActive: Boolean,
    driveState: TouchCockpitDriveState,
    driveCallbacks: TouchCockpitDriveCallbacks,
    driveInteractions: TouchCockpitDriveInteractions,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()
    val isPipBoy = layout.navChrome == NavChrome.PIP_BOY
    val pipBoyTrackpadAccent = if (isPipBoy) {
        resolvePipBoyTacticalAccentColor(
            accentColor = cs.primary,
            surfaceBackground = cs.surfaceContainerLow,
            highContrast = look.highContrast,
        )
    } else {
        cs.primary
    }
    val trackpadCd = stringResource(R.string.world_touch_cockpit_trackpad_cd)
    val performUiAudio = rememberUiAudioPerformer()
    val orbitLeftLabel = stringResource(R.string.world_touch_cockpit_orbit_left)
    val orbitRightLabel = stringResource(R.string.world_touch_cockpit_orbit_right)
    val orbitUpLabel = stringResource(R.string.world_touch_cockpit_orbit_up)
    val orbitDownLabel = stringResource(R.string.world_touch_cockpit_orbit_down)
    val zoomInLabel = stringResource(R.string.world_touch_cockpit_zoom_in)
    val zoomOutLabel = stringResource(R.string.world_touch_cockpit_zoom_out)
    val resetCameraLabel = stringResource(R.string.world_touch_cockpit_preset_reset)

    val orbitLeft = { cameraRig.handleTouchDrag(deltaXPx = -TRACKPAD_KEY_ORBIT_STEP_PX, deltaYPx = 0f) }
    val orbitRight = { cameraRig.handleTouchDrag(deltaXPx = TRACKPAD_KEY_ORBIT_STEP_PX, deltaYPx = 0f) }
    val orbitUp = { cameraRig.handleTouchDrag(deltaXPx = 0f, deltaYPx = -TRACKPAD_KEY_ORBIT_STEP_PX) }
    val orbitDown = { cameraRig.handleTouchDrag(deltaXPx = 0f, deltaYPx = TRACKPAD_KEY_ORBIT_STEP_PX) }
    val zoomIn = { cameraRig.zoom(-TRACKPAD_ZOOM_STEP_METERS) }
    val zoomOut = { cameraRig.zoom(TRACKPAD_ZOOM_STEP_METERS) }
    val resetCamera = { cameraRig.resetToDefault(bodyYawRadiansProvider()) }

    val latestDriveCallbacks by rememberUpdatedState(driveCallbacks)
    LaunchedEffect(driveState.inputEnabled) {
        if (!driveState.inputEnabled) {
            latestDriveCallbacks.onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
            latestDriveCallbacks.onCancelVerticalStep()
            latestDriveCallbacks.onTouchFirePressedChange(false)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            latestDriveCallbacks.onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
            latestDriveCallbacks.onCancelVerticalStep()
            latestDriveCallbacks.onTouchFirePressedChange(false)
        }
    }

    Column(
        modifier = modifier.padding(LocalLinkpointDensity.current.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (driveState.thumbstickPlacement != ThumbstickPlacement.RIGHT) {
                TouchCockpitDrivePadColumn(
                    driveState = driveState,
                    driveCallbacks = driveCallbacks,
                    driveInteractions = driveInteractions,
                )
            }
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = look.panelShape,
                containerColor = cs.surfaceContainerLow,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(look.panelShape)
                    .pipBoyTacticalPanelFrame(
                        enabled = isPipBoy,
                        color = pipBoyTrackpadAccent,
                    )
                    .linkpointDpadCapture(
                        shape = look.panelShape,
                        enabled = driveState.inputEnabled,
                        captureEnabled = driveState.inputEnabled && !worldKeyboardFocusActive,
                        onCapturedKeyEvent = { event ->
                            if (!driveState.inputEnabled || worldKeyboardFocusActive) return@linkpointDpadCapture false
                            if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                            when (classifyKeypadZoomKey(event.key, event.type)) {
                                KeypadZoomAction.ZOOM_IN -> {
                                    zoomIn()
                                    return@linkpointDpadCapture true
                                }

                                KeypadZoomAction.ZOOM_OUT -> {
                                    zoomOut()
                                    return@linkpointDpadCapture true
                                }

                                null -> Unit
                            }
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    orbitLeft()
                                    true
                                }

                                Key.DirectionRight -> {
                                    orbitRight()
                                    true
                                }

                                Key.DirectionUp -> {
                                    orbitUp()
                                    true
                                }

                                Key.DirectionDown -> {
                                    orbitDown()
                                    true
                                }

                                else -> false
                            }
                        },
                    )
                    .pointerInput(cameraRig, driveState.inputEnabled) {
                        if (!driveState.inputEnabled) return@pointerInput
                        awaitEachGesture {
                            val _ = awaitFirstDown(requireUnconsumed = false)
                            val gestureStartedInMouselook = cameraRig.mode == CameraMode.MOUSELOOK
                            var multiTouchSeen = currentEvent.changes.count { it.pressed } >= 2
                            var twoFingerPanAccumX = 0f
                            var twoFingerPanAccumY = 0f
                            var twoFingerPanEngaged = false
                            var pinchSpreadAccumPx = 0f
                            var pinchSeen = false
                            var mouselookExitAccumMeters = 0f
                            do {
                                val event = awaitPointerEvent()
                                val canceled = event.changes.any { it.isConsumed }
                                if (canceled) break
                                val pressedCount = event.changes.count { it.pressed }
                                val pointerTopologyStable = event.changes.none { it.pressed != it.previousPressed }
                                if (pressedCount >= 2) {
                                    multiTouchSeen = true
                                    if (!pointerTopologyStable) {
                                        mouselookExitAccumMeters = 0f
                                        if (!pinchSeen) {
                                            pinchSpreadAccumPx = 0f
                                        }
                                        if (!twoFingerPanEngaged) {
                                            twoFingerPanAccumX = 0f
                                            twoFingerPanAccumY = 0f
                                        }
                                    } else {
                                        val zoom = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        val currentCentroidSize = event.calculateCentroidSize(useCurrent = true)
                                        val previousCentroidSize = event.calculateCentroidSize(useCurrent = false)
                                        if (!twoFingerPanEngaged) {
                                            if (!pinchSeen && currentCentroidSize.isFinite() && previousCentroidSize.isFinite()) {
                                                pinchSpreadAccumPx += currentCentroidSize - previousCentroidSize
                                                if (abs(pinchSpreadAccumPx) > TRACKPAD_PINCH_DEADZONE_PX) {
                                                    // A pinch wins over centroid drift until every finger lifts.
                                                    pinchSeen = true
                                                    twoFingerPanAccumX = 0f
                                                    twoFingerPanAccumY = 0f
                                                }
                                            }
                                            if (pinchSeen && zoom.isFinite() && zoom > 0f && abs(zoom - 1f) > 0.001f) {
                                                val deltaMeters = ViewportTouchController.pinchRatioToDeltaMeters(
                                                    currentDistance = cameraRig.distance,
                                                    pinchRatio = zoom,
                                                )
                                                if (deltaMeters.isFinite()) {
                                                    if (cameraRig.mode == CameraMode.MOUSELOOK) {
                                                        if (deltaMeters > 0f) {
                                                            mouselookExitAccumMeters += deltaMeters
                                                            if (mouselookExitAccumMeters > TRACKPAD_MOUSELOOK_EXIT_THRESHOLD_METERS) {
                                                                val exitDelta = mouselookExitAccumMeters
                                                                mouselookExitAccumMeters = 0f
                                                                cameraRig.zoom(exitDelta)
                                                            }
                                                        } else {
                                                            mouselookExitAccumMeters = 0f
                                                        }
                                                    } else {
                                                        mouselookExitAccumMeters = 0f
                                                        cameraRig.zoom(deltaMeters)
                                                    }
                                                }
                                            }
                                        }
                                        if (!pinchSeen && !gestureStartedInMouselook && cameraRig.mode != CameraMode.MOUSELOOK) {
                                            if (
                                                pan.x.isFinite() &&
                                                pan.y.isFinite() &&
                                                (abs(pan.x) > 0.01f || abs(pan.y) > 0.01f)
                                            ) {
                                                if (!twoFingerPanEngaged) {
                                                    twoFingerPanAccumX += pan.x
                                                    twoFingerPanAccumY += pan.y
                                                    val distSq =
                                                        twoFingerPanAccumX * twoFingerPanAccumX +
                                                            twoFingerPanAccumY * twoFingerPanAccumY
                                                    val deadzoneSq =
                                                        TRACKPAD_TWO_FINGER_PAN_DEADZONE_PX *
                                                            TRACKPAD_TWO_FINGER_PAN_DEADZONE_PX
                                                    if (distSq > deadzoneSq) {
                                                        twoFingerPanEngaged = true
                                                        pinchSpreadAccumPx = 0f
                                                        cameraRig.handleTwoFingerPan(pan.x, pan.y)
                                                    }
                                                } else {
                                                    cameraRig.handleTwoFingerPan(pan.x, pan.y)
                                                }
                                            }
                                        } else {
                                            twoFingerPanAccumX = 0f
                                            twoFingerPanAccumY = 0f
                                            twoFingerPanEngaged = false
                                        }
                                    }
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) {
                                            change.consume()
                                        }
                                    }
                                } else {
                                    mouselookExitAccumMeters = 0f
                                    if (!pinchSeen) {
                                        pinchSpreadAccumPx = 0f
                                    }
                                    twoFingerPanAccumX = 0f
                                    twoFingerPanAccumY = 0f
                                    twoFingerPanEngaged = false
                                    if (pressedCount == 1 && !multiTouchSeen) {
                                        if (pointerTopologyStable) {
                                            val pan = event.calculatePan()
                                            if (
                                                pan.x.isFinite() &&
                                                pan.y.isFinite() &&
                                                (abs(pan.x) > 0.01f || abs(pan.y) > 0.01f)
                                            ) {
                                                cameraRig.handleTouchDrag(
                                                    deltaXPx = pan.x,
                                                    deltaYPx = pan.y,
                                                )
                                                event.changes.forEach { change ->
                                                    if (change.positionChanged()) {
                                                        change.consume()
                                                    }
                                                }
                                            }
                                        }
                                    } else if (pressedCount == 1) {
                                        event.changes.forEach { change ->
                                            if (change.positionChanged()) {
                                                change.consume()
                                            }
                                        }
                                    }
                                }
                            } while (pressedCount > 0)
                        }
                    }
                    .semantics {
                        contentDescription = trackpadCd
                        if (driveState.inputEnabled) {
                            customActions = listOf(
                                audioCustomAccessibilityAction(orbitLeftLabel, performUiAudio) {
                                    orbitLeft()
                                    true
                                },
                                audioCustomAccessibilityAction(orbitRightLabel, performUiAudio) {
                                    orbitRight()
                                    true
                                },
                                audioCustomAccessibilityAction(orbitUpLabel, performUiAudio) {
                                    orbitUp()
                                    true
                                },
                                audioCustomAccessibilityAction(orbitDownLabel, performUiAudio) {
                                    orbitDown()
                                    true
                                },
                                audioCustomAccessibilityAction(zoomInLabel, performUiAudio) {
                                    zoomIn()
                                    true
                                },
                                audioCustomAccessibilityAction(zoomOutLabel, performUiAudio) {
                                    zoomOut()
                                    true
                                },
                                audioCustomAccessibilityAction(resetCameraLabel, performUiAudio) {
                                    resetCamera()
                                    true
                                },
                            )
                        } else {
                            disabled()
                        }
                    }
                    .testTag("world_touch_cockpit_trackpad_surface"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(LocalLinkpointDensity.current.cardPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.TouchInteract,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = stringResource(R.string.world_touch_cockpit_trackpad_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.world_touch_cockpit_trackpad_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                if (showWornHuds) {
                                    R.string.world_touch_cockpit_hud_visible_badge
                                } else {
                                    R.string.world_touch_cockpit_hud_free_badge
                                },
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (driveState.thumbstickPlacement == ThumbstickPlacement.RIGHT) {
                TouchCockpitDrivePadColumn(
                    driveState = driveState,
                    driveCallbacks = driveCallbacks,
                    driveInteractions = driveInteractions,
                )
            }
        }

        // Integrated locomotion & posture action strip (Jump/Crouch or Up/Down while flying, Fly, Always Run, Ground Sit)
        TouchCockpitPostureRow(
            driveState = driveState,
            driveCallbacks = driveCallbacks,
            driveInteractions = driveInteractions,
            borderWidth = look.controlBorderWidth,
        )

        ThemedFlowActionRow {
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    orbitLeft()
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_orbit_left"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronLeft, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                Text(orbitLeftLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    orbitRight()
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_orbit_right"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                Text(orbitRightLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    orbitUp()
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_orbit_up"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronUp, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                Text(orbitUpLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    orbitDown()
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_orbit_down"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronDown, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                Text(orbitDownLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    zoomIn()
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_zoom_in"),
            ) {
                Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                Text(zoomInLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    zoomOut()
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_zoom_out"),
            ) {
                Icon(LinkpointIcons.Action.Decrease, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                Text(zoomOutLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    cameraRig.snapToPreset(CameraSnapPreset.BEHIND, bodyYawRadiansProvider())
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_preset_behind"),
            ) {
                Text(stringResource(R.string.world_touch_cockpit_preset_behind), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    cameraRig.snapToPreset(CameraSnapPreset.FRONT, bodyYawRadiansProvider())
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_preset_front"),
            ) {
                Text(stringResource(R.string.world_touch_cockpit_preset_front), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    cameraRig.snapToPreset(CameraSnapPreset.OVERHEAD, bodyYawRadiansProvider())
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_preset_overhead"),
            ) {
                Text(stringResource(R.string.world_touch_cockpit_preset_overhead), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    resetCamera()
                },
                enabled = driveState.inputEnabled,
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_preset_reset"),
            ) {
                Text(resetCameraLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun TouchCockpitDrivePadColumn(
    driveState: TouchCockpitDriveState,
    driveCallbacks: TouchCockpitDriveCallbacks,
    driveInteractions: TouchCockpitDriveInteractions,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = LocalGlassEffectsEnabled.current,
    )
    val effectiveHorizontalMode = effectiveJoystickHorizontalMode(
        mode = driveState.camMode,
        preferred = driveState.joystickHorizontalMode,
    )
    val isMouselookStrafeLocked = driveState.camMode == CameraMode.MOUSELOOK
    val isStrafe = effectiveHorizontalMode == JoystickHorizontalMode.STRAFE
    val modeStateText = stringResource(
        if (isStrafe) {
            WorldToolsR.string.world_joystick_mode_strafe
        } else {
            WorldToolsR.string.world_joystick_mode_turn
        },
    )

    Column(
        modifier = Modifier
            .widthIn(min = 156.dp, max = 220.dp)
            .testTag("world_touch_cockpit_drive_deck"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val movementStyleBorderModifier = if (drawExplicitBorder) {
                Modifier.themedBorder(
                    color = look.controlBorder,
                    width = look.controlBorderWidth,
                    shape = look.buttonShape,
                )
            } else {
                Modifier
            }
            ThemedFilledTonalIconButton(
                onClick = {
                    driveCallbacks.onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
                    driveCallbacks.onToggleMovementStyle()
                },
                enabled = driveState.inputEnabled,
                shape = look.buttonShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = cs.surfaceContainerHigh,
                    contentColor = cs.onSurface,
                ),
                drawBevelRim = !drawExplicitBorder,
                modifier = Modifier
                    .size(48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .then(movementStyleBorderModifier)
                    .testTag("world_touch_cockpit_movement_style_toggle"),
            ) {
                Icon(
                    imageVector = if (driveState.movementControlStyle == MovementControlStyle.JOYSTICK) {
                        LinkpointIcons.Action.MoveObject
                    } else {
                        LinkpointIcons.System.Gamepad
                    },
                    contentDescription = if (driveState.movementControlStyle == MovementControlStyle.JOYSTICK) {
                        stringResource(WorldToolsR.string.world_touch_joystick_action_switch_dpad)
                    } else {
                        stringResource(WorldToolsR.string.world_touch_joystick_action_switch_joystick)
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
            val horizontalModeBorderModifier = if (drawExplicitBorder) {
                Modifier.themedBorder(
                    color = if (isStrafe) cs.primary else look.controlBorder,
                    width = look.controlBorderWidth,
                    shape = look.buttonShape,
                )
            } else {
                Modifier
            }
            ThemedFilledTonalIconButton(
                onClick = {
                    if (!isMouselookStrafeLocked) {
                        driveCallbacks.onToggleHorizontalMode()
                    }
                },
                enabled = driveState.inputEnabled && !isMouselookStrafeLocked,
                shape = look.buttonShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (isStrafe) cs.primaryContainer else cs.surfaceContainerHigh,
                    contentColor = if (isStrafe) cs.onPrimaryContainer else cs.onSurface,
                ),
                active = isStrafe,
                drawBevelRim = !drawExplicitBorder,
                modifier = Modifier
                    .size(48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .then(horizontalModeBorderModifier)
                    .semantics { stateDescription = modeStateText }
                    .testTag("world_touch_cockpit_horizontal_mode_toggle"),
            ) {
                Icon(
                    imageVector = if (isStrafe) Icons.Filled.SwapHoriz else LinkpointIcons.Action.Restart,
                    contentDescription = stringResource(
                        when {
                            isMouselookStrafeLocked -> WorldToolsR.string.world_joystick_mode_strafe
                            isStrafe -> WorldToolsR.string.world_joystick_mode_strafe_cd
                            else -> WorldToolsR.string.world_joystick_mode_turn_cd
                        },
                    ),
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        if (driveState.movementControlStyle == MovementControlStyle.JOYSTICK) {
            VirtualTouchJoystick(
                horizontalMode = effectiveHorizontalMode,
                onStateChanged = driveCallbacks.onTouchJoystickStateChange,
                diameter = 136.dp,
                inputEnabled = driveState.inputEnabled,
                onDiscreteStep = { direction ->
                    when (
                        resolveTouchJoystickDiscreteStep(
                            driveState.camMode,
                            driveState.joystickHorizontalMode,
                            direction,
                        )
                    ) {
                        WorldAction.MOVE_FORWARD -> driveCallbacks.onPulseForwardStep(1)
                        WorldAction.MOVE_BACKWARD -> driveCallbacks.onPulseForwardStep(-1)
                        WorldAction.TURN_LEFT -> driveCallbacks.onPulseTurnStep(1)
                        WorldAction.TURN_RIGHT -> driveCallbacks.onPulseTurnStep(-1)
                        WorldAction.STRAFE_LEFT -> driveCallbacks.onPulseStrafeStep(1)
                        WorldAction.STRAFE_RIGHT -> driveCallbacks.onPulseStrafeStep(-1)
                        else -> Unit
                    }
                },
                onSwitchToDpad = {
                    driveCallbacks.onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
                    driveCallbacks.onToggleMovementStyle()
                },
            )
        } else {
            val isDpadStrafeMode = isStrafe
            Column(
                modifier = Modifier.testTag("world_touch_cockpit_dpad"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                DirectionalPadButton(
                    icon = LinkpointIcons.Nav.ChevronUp,
                    label = stringResource(WorldToolsR.string.world_touch_joystick_action_forward),
                    interactionSource = driveInteractions.forward,
                    onStepClick = { driveCallbacks.onPulseForwardStep(1) },
                    testTag = "world_touch_cockpit_move_forward",
                    enabled = driveState.inputEnabled,
                    containerColor = cs.surfaceContainerHigh,
                )
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DirectionalPadButton(
                            icon = if (isDpadStrafeMode) {
                                Icons.Filled.KeyboardDoubleArrowLeft
                            } else {
                                LinkpointIcons.Nav.ChevronLeft
                            },
                            label = stringResource(
                                if (isDpadStrafeMode) {
                                    WorldToolsR.string.world_touch_joystick_action_strafe_left
                                } else {
                                    WorldToolsR.string.world_touch_joystick_action_turn_left
                                },
                            ),
                            interactionSource = driveInteractions.left,
                            onStepClick = {
                                if (isDpadStrafeMode) {
                                    driveCallbacks.onPulseStrafeStep(1)
                                } else {
                                    driveCallbacks.onPulseTurnStep(1)
                                }
                            },
                            testTag = "world_touch_cockpit_move_left",
                            enabled = driveState.inputEnabled,
                            containerColor = cs.surfaceContainerHigh,
                        )
                        Spacer(Modifier.size(LocalLinkpointDensity.current.minTouchTarget))
                        DirectionalPadButton(
                            icon = if (isDpadStrafeMode) {
                                Icons.Filled.KeyboardDoubleArrowRight
                            } else {
                                LinkpointIcons.Nav.ChevronRight
                            },
                            label = stringResource(
                                if (isDpadStrafeMode) {
                                    WorldToolsR.string.world_touch_joystick_action_strafe_right
                                } else {
                                    WorldToolsR.string.world_touch_joystick_action_turn_right
                                },
                            ),
                            interactionSource = driveInteractions.right,
                            onStepClick = {
                                if (isDpadStrafeMode) {
                                    driveCallbacks.onPulseStrafeStep(-1)
                                } else {
                                    driveCallbacks.onPulseTurnStep(-1)
                                }
                            },
                            testTag = "world_touch_cockpit_move_right",
                            enabled = driveState.inputEnabled,
                            containerColor = cs.surfaceContainerHigh,
                        )
                    }
                }
                DirectionalPadButton(
                    icon = LinkpointIcons.Nav.ChevronDown,
                    label = stringResource(WorldToolsR.string.world_touch_joystick_action_backward),
                    interactionSource = driveInteractions.back,
                    onStepClick = { driveCallbacks.onPulseForwardStep(-1) },
                    testTag = "world_touch_cockpit_move_back",
                    enabled = driveState.inputEnabled,
                    containerColor = cs.surfaceContainerHigh,
                )
            }
        }
    }
}

@Composable
private fun TouchCockpitPostureRow(
    driveState: TouchCockpitDriveState,
    driveCallbacks: TouchCockpitDriveCallbacks,
    driveInteractions: TouchCockpitDriveInteractions,
    borderWidth: androidx.compose.ui.unit.Dp,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = LocalGlassEffectsEnabled.current,
    )
    val performHaptic = rememberHapticPerformer()
    val rlvaLockedState = stringResource(WorldToolsR.string.world_rlva_locked_state)

    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        if (shouldShowFireButton(driveState.camMode == CameraMode.MOUSELOOK, driveState.scriptControls)) {
            ContextualFireButton(
                pressed = driveState.touchFirePressed,
                onPressedChanged = driveCallbacks.onTouchFirePressedChange,
                enabled = driveState.inputEnabled,
            )
        }

        if (shouldShowVerticalButtons(driveState.isSeated, driveState.scriptControls)) {
            val useFlightLabels = shouldUseFlightVerticalLabels(
                driveState.isFlying,
                driveState.isSeated,
                driveState.scriptControls,
            )
            val upLabel = stringResource(if (useFlightLabels) UiComponentsR.string.world_world_up else WorldToolsR.string.world_world_jump)
            val downLabel = stringResource(if (useFlightLabels) WorldToolsR.string.world_world_down else WorldToolsR.string.world_world_crouch)
            VerticalMovementButton(
                label = upLabel,
                interactionSource = driveInteractions.up,
                onStepClick = { driveCallbacks.onPulseVerticalStep(1) },
                onSustainedHoldRelease = driveCallbacks.onCancelVerticalStep,
                testTag = "world_touch_cockpit_move_up",
                enabled = driveState.inputEnabled,
                shape = look.chipShape,
                maxLines = 1,
            )
            VerticalMovementButton(
                label = downLabel,
                interactionSource = driveInteractions.down,
                onStepClick = { driveCallbacks.onPulseVerticalStep(-1) },
                onSustainedHoldRelease = driveCallbacks.onCancelVerticalStep,
                testTag = "world_touch_cockpit_move_down",
                enabled = driveState.inputEnabled,
                shape = look.chipShape,
                maxLines = 1,
            )
        }

        if (!driveState.isSeated) {
            val flyEnabled = driveState.inputEnabled && isFlyChipEnabled(
                isConnected = driveState.isConnected,
                isFlying = driveState.isFlying,
                rlvaCanFly = driveState.rlvaCanFly,
            )
            val flyRlvaLocked = isFlyChipRlvaLocked(
                isFlying = driveState.isFlying,
                rlvaCanFly = driveState.rlvaCanFly,
            )
            val flyContentDescription = if (!driveState.parcelAllowsFly) {
                stringResource(WorldToolsR.string.world_fly_parcel_restricted_cd)
            } else {
                stringResource(WorldToolsR.string.world_world_fly)
            }
            ThemedChip(
                selected = driveState.isFlying,
                enabled = flyEnabled,
                onClick = {
                    performHaptic(if (driveState.isFlying) HapticEffect.TOGGLE_OFF else HapticEffect.TOGGLE_ON)
                    driveCallbacks.onToggleFly()
                },
                shape = look.chipShape,
                label = { Text(stringResource(WorldToolsR.string.world_world_fly), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        contentDescription = flyContentDescription
                        if (flyRlvaLocked) {
                            stateDescription = rlvaLockedState
                        }
                    }
                    .testTag("world_touch_cockpit_fly_toggle"),
            )
        }

        val runEnabled = driveState.inputEnabled && driveState.isConnected && driveState.rlvaCanAlwaysRun
        val runStateText = stringResource(
            when {
                !driveState.rlvaCanAlwaysRun -> WorldToolsR.string.world_always_run_state_locked
                driveState.alwaysRun -> WorldToolsR.string.world_always_run_state_on
                else -> WorldToolsR.string.world_always_run_state_off
            },
        )
        val alwaysRunBorderModifier = if (drawExplicitBorder) {
            Modifier.themedBorder(
                color = when {
                    !runEnabled -> cs.themedBorderTint(look.controlBorder, alpha = 0.5f)
                    driveState.alwaysRun -> cs.primary
                    else -> look.controlBorder
                },
                width = borderWidth,
                shape = look.buttonShape,
                enforceContrast = runEnabled,
            )
        } else {
            Modifier
        }
        Box(modifier = Modifier.size(48.dp)) {
            ThemedFilledTonalIconButton(
                onClick = {
                    performHaptic(if (driveState.alwaysRun) HapticEffect.TOGGLE_OFF else HapticEffect.TOGGLE_ON)
                    driveCallbacks.onToggleAlwaysRun()
                },
                enabled = runEnabled,
                shape = look.buttonShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (driveState.alwaysRun) cs.primaryContainer else cs.surfaceContainerHigh,
                    contentColor = if (driveState.alwaysRun) cs.onPrimaryContainer else cs.onSurface,
                ),
                active = driveState.alwaysRun,
                drawBevelRim = !drawExplicitBorder,
                modifier = Modifier
                    .size(48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .then(alwaysRunBorderModifier)
                    .semantics { stateDescription = runStateText }
                    .testTag("world_touch_cockpit_always_run_toggle"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.Walk,
                    contentDescription = stringResource(
                        when {
                            !driveState.rlvaCanAlwaysRun -> WorldToolsR.string.world_always_run_locked_cd
                            driveState.alwaysRun -> WorldToolsR.string.world_always_run_on_cd
                            else -> WorldToolsR.string.world_always_run_off_cd
                        },
                    ),
                    modifier = Modifier.size(22.dp),
                )
            }
            if (!driveState.rlvaCanAlwaysRun) {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.surfaceContainerHigh,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = null,
                            tint = contentCs.tertiary,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
            }
        }

        if (!driveState.isGroundSitting && !driveState.isFlying) {
            val sitEnabled = isSitChipEnabled(
                isConnected = driveState.isConnected,
                isSeated = driveState.isSeated,
                rlvaCanSitGround = driveState.rlvaCanSitGround,
                rlvaCanUnsit = driveState.rlvaCanUnsit,
                isFlying = driveState.isFlying || driveState.isLocomotionFlying || driveState.isFlyingSlow,
                isFalling = driveState.isFalling,
                isJumping = driveState.isJumping,
            )
            val sitRlvaLocked = isSitChipRlvaLocked(
                isSeated = driveState.isSeated,
                rlvaCanSitGround = driveState.rlvaCanSitGround,
                rlvaCanUnsit = driveState.rlvaCanUnsit,
            )
            ThemedChip(
                selected = false,
                enabled = driveState.inputEnabled && sitEnabled,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    driveCallbacks.onSitOnGround()
                },
                shape = look.chipShape,
                label = { Text(stringResource(WorldToolsR.string.world_world_sit), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        if (sitRlvaLocked) {
                            stateDescription = rlvaLockedState
                        }
                    }
                    .testTag("world_touch_cockpit_sit_ground"),
            )
        }
    }
}
