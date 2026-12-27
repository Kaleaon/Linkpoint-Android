package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopAdaptationCameraHudTokens
import app.linkpoint.viewer.theme.DesktopCameraHudTokens
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer

internal const val DESKTOP_CAMERA_ORBIT_YAW_STEP_RAD: Float = 0.22f
internal const val DESKTOP_CAMERA_ORBIT_PITCH_STEP_RAD: Float = 0.14f
internal val DESKTOP_CAMERA_HUD_WIDTH: Dp = 200.dp
internal val DESKTOP_CAMERA_HUD_MAX_WIDTH: Dp = 320.dp
internal val DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT: Dp = 172.dp
internal val DESKTOP_TASKBAR_HEIGHT: Dp = 48.dp
internal val DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH: Dp = 108.dp
internal val DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH: Dp = 120.dp

/**
 * Six interactive actions exposed by the 3x2 [DesktopCameraHud] control grid,
 * matching `linkpoint-design/docs/react/src/components/FloatersDesktop.jsx:L271-L485`.
 */
internal enum class DesktopCameraHudAction {
    ORBIT_UP,
    TOGGLE_MODE,
    ORBIT_DOWN,
    ORBIT_LEFT,
    RESET,
    ORBIT_RIGHT,
}

/**
 * Returns the next [CameraMode] when toggling between `ORB` ([CameraMode.ORBIT]) and
 * `LOOK` ([CameraMode.MOUSELOOK]) from the floating desktop camera HUD.
 */
internal fun nextDesktopCameraHudMode(currentMode: CameraMode): CameraMode = if (currentMode == CameraMode.MOUSELOOK) CameraMode.ORBIT else CameraMode.MOUSELOOK

/**
 * Applies a [DesktopCameraHudAction] directly to [CameraRig] without touching tool drawers,
 * chat bar visibility, or sound radar suppression.
 */
internal fun applyDesktopCameraHudAction(
    cameraRig: CameraRig,
    action: DesktopCameraHudAction,
    avatarYawRadians: Float? = null,
) {
    when (action) {
        DesktopCameraHudAction.ORBIT_UP -> cameraRig.orbit(
            deltaYaw = 0f,
            deltaPitch = DESKTOP_CAMERA_ORBIT_PITCH_STEP_RAD,
        )

        DesktopCameraHudAction.ORBIT_DOWN -> cameraRig.orbit(
            deltaYaw = 0f,
            deltaPitch = -DESKTOP_CAMERA_ORBIT_PITCH_STEP_RAD,
        )

        DesktopCameraHudAction.ORBIT_LEFT -> cameraRig.orbit(
            deltaYaw = DESKTOP_CAMERA_ORBIT_YAW_STEP_RAD,
            deltaPitch = 0f,
        )

        DesktopCameraHudAction.ORBIT_RIGHT -> cameraRig.orbit(
            deltaYaw = -DESKTOP_CAMERA_ORBIT_YAW_STEP_RAD,
            deltaPitch = 0f,
        )

        DesktopCameraHudAction.TOGGLE_MODE -> {
            val nextMode = nextDesktopCameraHudMode(cameraRig.mode)
            cameraRig.selectMode(nextMode, avatarYawRadians)
        }

        DesktopCameraHudAction.RESET -> cameraRig.resetToDefault(avatarYawRadians)
    }
}

/**
 * Resolves the shadow elevation for [DesktopCameraHud] from its legacy [DesktopCameraHudTokens.shadow],
 * suppressing drop shadow to `0.dp` for [ShadowPolicy.BEVEL], [ShadowPolicy.NONE], and flat wireframe
 * packs when [flatOverlayChrome] is true.
 */
internal fun resolveDesktopCameraHudShadowElevation(
    tokens: DesktopCameraHudTokens,
    flatOverlayChrome: Boolean = false,
): Dp = if (flatOverlayChrome) {
    0.dp
} else {
    when (tokens.shadow) {
        ShadowPolicy.NONE -> 0.dp
        ShadowPolicy.BEVEL -> 0.dp
        ShadowPolicy.ELEVATED -> 6.dp
    }
}

/**
 * Resolves the shadow elevation for [DesktopCameraHud] from [DesktopAdaptationCameraHudTokens.shadow].
 */
internal fun resolveDesktopCameraHudShadowElevation(tokens: DesktopAdaptationCameraHudTokens): Dp = LookResolver.resolveDesktopShadowElevation(tokens.shadow, maxElevation = 12.dp)

/**
 * Resolves the outer [BorderStroke] for [DesktopCameraHud]. Omits the flat border under
 * [ShadowPolicy.BEVEL] so the 2dp [bevel3DFrame] remains unobstructed, and under borderless
 * [CardStyle.TONAL] layouts (`M3_EXPRESSIVE`) whose [LayoutPack.borderWidth] is `<= 0.dp`.
 */
internal fun resolveDesktopCameraHudBorder(
    tokens: DesktopCameraHudTokens,
    layout: LayoutPack,
    outlineColor: Color,
    highContrast: Boolean = false,
): BorderStroke? = if (
    tokens.shadow == ShadowPolicy.BEVEL ||
    (layout.look.card == CardStyle.TONAL && !highContrast && layout.borderWidth <= 0.dp)
) {
    null
} else {
    LookResolver.borderStroke(
        color = outlineColor,
        width = layout.borderWidth.coerceAtLeast(if (highContrast) 2.dp else 1.dp),
    )
}

/**
 * Resolves the minimum panel width for [DesktopCameraHud] so that the 3x2 grid always preserves
 * scaled [HUD_MIN_TOUCH_TARGET] width per control even on spacious layout packs whose
 * `densityTokens.listSpacing` exceeds the compact 4dp gap, while preserving the exact 200dp
 * default width at 1.0x scale on standard packs.
 */
internal fun resolveDesktopCameraHudMinWidth(
    gridSpacing: Dp,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    horizontalPadding: Dp = 8.dp,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val scaledBaseWidth = (DESKTOP_CAMERA_HUD_WIDTH.value * clampedScale).dp
    val buttonMinSize = computeScaledTouchTargetDp(scale = clampedScale)
    return maxOf(
        scaledBaseWidth,
        // +2.dp for the panel surface border inset so weighted buttons keep the
        // full scaled touch target instead of landing 1dp short at 0.75x.
        horizontalPadding * 2 + buttonMinSize * 3 + gridSpacing * 2 + 2.dp,
    )
}

/**
 * Scaled fallback dimensions for [DesktopCameraHud] and [DesktopCameraHudTaskbarToggle]
 * derived from clamped `desktopCameraHudScale` (`0.75f..1.40f`).
 */
internal data class DesktopCameraHudScaledFallbackDimensions(
    val panelWidthDp: Dp,
    val panelHeightDp: Dp,
    val taskbarToggleWidthDp: Dp,
    val taskbarToggleReservedWidthDp: Dp,
    val taskbarToggleHeightDp: Dp,
)

/**
 * Computes scaled fallback dimensions for [DesktopCameraHud] and [DesktopCameraHudTaskbarToggle]
 * from [desktopCameraHudScale], clamping out-of-range scales via
 * [HudOverlayLayoutSettings.clampClusterScale] and preserving exact 1.0x constants at default scale.
 */
internal fun resolveDesktopCameraHudScaledFallbackDimensions(
    desktopCameraHudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): DesktopCameraHudScaledFallbackDimensions {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(desktopCameraHudScale)
    val fallbackPanelSpacing = computeScaledHudSpacingDp(
        baseSpacing = 10.dp,
        scale = clampedScale,
        maxSpacing = 14.dp,
    )
    val panelWidthDp = resolveDesktopCameraHudMinWidth(
        gridSpacing = fallbackPanelSpacing,
        hudScale = clampedScale,
    )
    val panelHeightDp = (DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT.value * clampedScale).dp
        .coerceAtLeast(DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT)
    val taskbarToggleWidthDp = if (clampedScale > HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE) {
        (DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH.value * clampedScale).dp
    } else {
        DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH
    }
    val taskbarToggleReservedWidthDp = if (clampedScale > HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE) {
        maxOf(
            (DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH.value * clampedScale).dp,
            taskbarToggleWidthDp,
        )
    } else {
        DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH
    }
    val taskbarToggleHeightDp = computeScaledTouchTargetDp(
        scale = clampedScale,
        baseDp = DESKTOP_TASKBAR_HEIGHT,
    )
    return DesktopCameraHudScaledFallbackDimensions(
        panelWidthDp = panelWidthDp,
        panelHeightDp = panelHeightDp,
        taskbarToggleWidthDp = taskbarToggleWidthDp,
        taskbarToggleReservedWidthDp = taskbarToggleReservedWidthDp,
        taskbarToggleHeightDp = taskbarToggleHeightDp,
    )
}

/**
 * Resolves the button [CornerBasedShape] for [DesktopCameraHud] and [DesktopCameraHudTaskbarToggle]
 * from [DesktopAdaptationCameraHudTokens] while preserving chamfer handling for [CardStyle.CHAMFER]
 * and strict `0.dp` sharp corners when [DesktopAdaptationCameraHudTokens.buttonRadius] is `<= 0.dp`.
 */
internal fun resolveDesktopCameraHudButtonShape(
    layout: LayoutPack,
    cameraHud: DesktopAdaptationCameraHudTokens,
): CornerBasedShape = layout.cameraHudButtonShape(cameraHud)

/**
 * Non-modal floating desktop Camera Controls HUD anchored at bottom right above the desktop
 * taskbar. Uses `LocalLinkpointLook.current.desktopAdaptation.cameraHud` tokens (`panelRadius`,
 * `buttonRadius`, `shadow`) and renders a 3x2 grid:
 * - Row 1: Orbit Up, `ORB`/`LOOK` mode toggle, Orbit Down
 * - Row 2: Orbit Left, Reset View, Orbit Right
 */
@Composable
internal fun DesktopCameraHud(
    camMode: CameraMode,
    onAction: (DesktopCameraHudAction) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidthDp: Dp = DESKTOP_CAMERA_HUD_MAX_WIDTH,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    onSizeMeasured: ((widthPx: Int, heightPx: Int) -> Unit)? = null,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val isChamfer = look.look.card == CardStyle.CHAMFER
    val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
        desktopAdaptation = look.desktopAdaptation,
        isSharpBevel = isSharpBevel,
        flatOverlayChrome = look.flatOverlayChrome,
        isChamfer = isChamfer,
    )
    val buttonShape: Shape = if (isSharpBevel) {
        hudChrome.buttonShape
    } else {
        resolveDesktopCameraHudButtonShape(layout, look.desktopAdaptation.cameraHud)
    }
    val isMacAqua = layout.navChrome == NavChrome.MAC_AQUA
    val hudTitle = stringResource(R.string.desktop_camera_hud_title)
    val modeLabel = if (camMode == CameraMode.MOUSELOOK) {
        stringResource(R.string.desktop_camera_hud_mode_look)
    } else {
        stringResource(R.string.desktop_camera_hud_mode_orb)
    }
    val modeToggleCd = stringResource(R.string.desktop_camera_hud_mode_toggle_cd)
    val clampedHudScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val baseGridSpacing = look.densityTokens.listSpacing
    val gridSpacing = computeScaledHudSpacingDp(
        baseSpacing = baseGridSpacing,
        scale = clampedHudScale,
        maxSpacing = maxOf(14.dp, baseGridSpacing),
    )
    val buttonMinSize = computeScaledTouchTargetDp(scale = clampedHudScale)
    val scaledMinWidth = resolveDesktopCameraHudMinWidth(
        gridSpacing = gridSpacing,
        hudScale = clampedHudScale,
        horizontalPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding,
    )
    val hardMinWidth = LocalLinkpointDensity.current.textButtonHorizontalPadding * 2 +
        HUD_MIN_TOUCH_TARGET * 3 + gridSpacing * 2 + 2.dp
    val effectiveMaxWidth = if (maxWidthDp.isSpecified) {
        maxOf(maxWidthDp, hardMinWidth)
    } else {
        Dp.Unspecified
    }
    val boundedMinWidth = if (effectiveMaxWidth.isSpecified) {
        minOf(scaledMinWidth, effectiveMaxWidth)
    } else {
        scaledMinWidth
    }
    val panelWidthModifier = if (currentEffectiveFontScale() > 1.0f) {
        Modifier
            .widthIn(min = boundedMinWidth, max = effectiveMaxWidth)
            .width(IntrinsicSize.Max)
    } else {
        Modifier.width(boundedMinWidth)
    }
    val panelModifier = modifier
        .then(panelWidthModifier)
        .then(
            if (onSizeMeasured != null) {
                Modifier.onSizeChanged { size ->
                    onSizeMeasured(size.width, size.height)
                }
            } else {
                Modifier
            },
        )
        .then(
            if (isSharpBevel || look.flatOverlayChrome) {
                Modifier
            } else {
                Modifier.desktopShadow(spec = hudChrome.shadow, shape = hudChrome.panelShape)
            },
        )
        .accessibleOverlayPane(hudTitle)
        .onKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                onClose()
                true
            } else {
                false
            }
        }
        .consumeUnconsumedOverlayPointerEvents()
        .testTag("desktop_camera_hud")

    ThemedHudSurface(
        modifier = panelModifier,
        shapeOverride = hudChrome.panelShape,
        shadowElevationOverride = if (isSharpBevel) null else 0.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isMacAqua) Modifier.macAquaPinstripe() else Modifier)
                    .padding(
                        start = if (isMacAqua) 4.dp else LocalLinkpointDensity.current.textButtonHorizontalPadding,
                        top = if (isMacAqua) 4.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                        end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                        bottom = if (isMacAqua) 4.dp else 0.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    if (isMacAqua) {
                        look.densityTokens.compactSpacing
                    } else {
                        look.densityTokens.listSpacing
                    },
                ),
            ) {
                if (isMacAqua) {
                    MacAquaTrafficLightOrbButton(
                        dotColor = MaterialTheme.colorScheme.error,
                        rimBackground = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentDescription = stringResource(R.string.desktop_camera_hud_close_cd),
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onClose()
                        },
                        modifier = Modifier.testTag("desktop_camera_hud_close"),
                        minWidth = buttonMinSize,
                        minHeight = buttonMinSize,
                        chromeTestTag = "desktop_camera_hud_close_orb",
                        sound = UiInteractionSound.DRAWER_CLOSE,
                    )
                }
                val cs = MaterialTheme.colorScheme
                val pinstripeTitleColor = if (isMacAqua) {
                    ColorContrast.bestOnMacAquaPinstripeColor(
                        base = cs.surfaceContainerHigh,
                        stripeColor = cs.onSurface,
                        preferred = cs.onSurface,
                        alternate = cs.onBackground,
                        minRatio = look.textFloor,
                    )
                } else {
                    Color.Unspecified
                }
                Text(
                    text = if (layout.uppercaseHeaders) hudTitle.uppercase() else hudTitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = layout.displayFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = layout.headerLetterSpacing.sp,
                    color = pinstripeTitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("desktop_camera_hud_title"),
                )
                if (!isMacAqua) {
                    ThemedIconButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onClose()
                        },
                        sound = UiInteractionSound.DRAWER_CLOSE,
                        modifier = Modifier
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("desktop_camera_hud_close"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(R.string.desktop_camera_hud_close_cd),
                            modifier = Modifier.size(16.dp * clampedHudScale),
                        )
                    }
                }
            }

            if (isMacAqua) {
                ThemedHorizontalDivider(
                    modifier = Modifier.testTag("desktop_camera_hud_header_divider"),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding, top = 6.dp, end = LocalLinkpointDensity.current.textButtonHorizontalPadding, bottom = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(gridSpacing),
            ) {
                // Row 1: Orbit Up | ORB/LOOK Mode Toggle | Orbit Down
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedFilledTonalIconButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onAction(DesktopCameraHudAction.ORBIT_UP)
                        },
                        shape = buttonShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("desktop_camera_hud_orbit_up"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronUp,
                            contentDescription = stringResource(R.string.desktop_camera_hud_orbit_up_cd),
                        )
                    }

                    ThemedButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onAction(DesktopCameraHudAction.TOGGLE_MODE)
                        },
                        variant = if (camMode == CameraMode.MOUSELOOK) {
                            ThemedButtonVariant.PRIMARY
                        } else {
                            ThemedButtonVariant.TONAL
                        },
                        shape = buttonShape,
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .semantics { contentDescription = modeToggleCd }
                            .testTag("desktop_camera_hud_mode_toggle"),
                    ) {
                        Text(
                            text = modeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }

                    ThemedFilledTonalIconButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onAction(DesktopCameraHudAction.ORBIT_DOWN)
                        },
                        shape = buttonShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("desktop_camera_hud_orbit_down"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = stringResource(R.string.desktop_camera_hud_orbit_down_cd),
                        )
                    }
                }

                // Row 2: Orbit Left | Reset View | Orbit Right
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedFilledTonalIconButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onAction(DesktopCameraHudAction.ORBIT_LEFT)
                        },
                        shape = buttonShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("desktop_camera_hud_orbit_left"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronLeft,
                            contentDescription = stringResource(R.string.desktop_camera_hud_orbit_left_cd),
                        )
                    }

                    ThemedFilledTonalIconButton(
                        onClick = {
                            performHaptic(HapticEffect.CONFIRM)
                            onAction(DesktopCameraHudAction.RESET)
                        },
                        shape = buttonShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("desktop_camera_hud_reset"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Restart,
                            contentDescription = stringResource(R.string.desktop_camera_hud_reset_cd),
                        )
                    }

                    ThemedFilledTonalIconButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onAction(DesktopCameraHudAction.ORBIT_RIGHT)
                        },
                        shape = buttonShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("desktop_camera_hud_orbit_right"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronRight,
                            contentDescription = stringResource(R.string.desktop_camera_hud_orbit_right_cd),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Desktop taskbar `CAM HUD` toggle button that shows or hides [DesktopCameraHud]
 * independently of [WorldCameraControlsSheetContent] and [ActiveWorldTool] mutual exclusion.
 */
@Composable
internal fun DesktopCameraHudTaskbarToggle(
    visible: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    testTag: String = "desktop_taskbar_cam_hud_toggle",
    onSizeMeasured: ((widthPx: Int, heightPx: Int) -> Unit)? = null,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val minHeight = computeScaledTouchTargetDp(scale = clampedScale)
    val minWidth = if (clampedScale > HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE) {
        (DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH.value * clampedScale).dp
    } else {
        HUD_MIN_TOUCH_TARGET
    }
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val isChamfer = look.look.card == CardStyle.CHAMFER
    val buttonShape = if (isSharpBevel) {
        LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = look.desktopAdaptation,
            isSharpBevel = true,
            isChamfer = isChamfer,
        ).buttonShape
    } else {
        resolveDesktopCameraHudButtonShape(layout, look.desktopAdaptation.cameraHud)
    }
    val toggleCd = stringResource(R.string.desktop_taskbar_cam_hud_cd)
    val label = stringResource(R.string.desktop_taskbar_cam_hud)
    val performUiAudio = rememberUiAudioPerformer()

    ThemedHudChip(
        label = label,
        onClick = {
            performUiAudio(
                if (visible) UiInteractionSound.DRAWER_CLOSE else UiInteractionSound.DRAWER_OPEN,
            )
            onToggle()
        },
        icon = LinkpointIcons.Media.Video,
        selected = visible,
        contentDescription = toggleCd,
        shape = buttonShape,
        playInteractionSound = false,
        allowHairlineTab = false,
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
            .then(
                if (onSizeMeasured != null) {
                    Modifier.onSizeChanged { size ->
                        onSizeMeasured(size.width, size.height)
                    }
                } else {
                    Modifier
                },
            )
            .consumeUnconsumedOverlayPointerEvents()
            .testTag(testTag),
    )
}
