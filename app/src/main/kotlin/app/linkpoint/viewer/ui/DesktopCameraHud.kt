package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopAdaptationCameraHudTokens
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LcarsPillCap
import app.linkpoint.viewer.ui.components.LcarsSweepBar
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.Win95HudTitlebarBand
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.isWin95SharpBevelChrome
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveSharpBevelFrameInset
import app.linkpoint.viewer.ui.components.sharpBevelFrameInset
import app.linkpoint.viewer.ui.components.stargateTacticalColors

/**
 * Prevents the 3x2 camera grid's Material `ButtonDefaults.MinWidth` from inflating the outer
 * `width(IntrinsicSize.Max)` measurement above `boundedMinWidth` while keeping normal layout
 * measurement unchanged; [resolveDesktopCameraHudMinWidth] already enforces the 3-column grid floor.
 */
private object IgnoreMaxIntrinsicWidthModifier : LayoutModifier {
    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeRelative(0, 0)
        }
    }

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(
        measurable: IntrinsicMeasurable,
        height: Int,
    ): Int = 0
}

/**
 * Deterministically maps [CameraMode] to an active chevron index (`0..6`) for the
 * Stargate Command [StargateChevronTelemetryAccent] strip in [DesktopCameraHud].
 */
internal fun resolveStargateCameraHudChevronActiveIndex(camMode: CameraMode): Int = when (camMode) {
    CameraMode.ORBIT -> 2
    CameraMode.MOUSELOOK -> 5
    CameraMode.FOCUS -> 4
    CameraMode.FREE_PAN -> 6
    CameraMode.FLYCAM -> 3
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
    val sharpBevelInset = resolveSharpBevelFrameInset(
        look = look,
        layout = layout,
        isSharpBevel = isSharpBevel,
    )
    val isWin95SharpBevel = isWin95SharpBevelChrome(look = look, layout = layout)
    val isChamfer = look.look.card == CardStyle.CHAMFER
    val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
        desktopAdaptation = look.desktopAdaptation,
        isSharpBevel = isSharpBevel,
        flatOverlayChrome = look.flatOverlayChrome,
        isChamfer = isChamfer,
        chamferMode = layout.chamferMode,
    )
    val buttonShape: Shape = if (isSharpBevel) {
        hudChrome.buttonShape
    } else {
        resolveDesktopCameraHudButtonShape(layout, look.desktopAdaptation.cameraHud)
    }
    val isMacAqua = layout.navChrome == NavChrome.MAC_AQUA
    val isStargateCommand = layout.navChrome == NavChrome.STARGATE_COMMAND
    val isArtDeco = layout.navChrome == NavChrome.LEFT_RAIL
    val showLcarsSweep = hudChrome.showElbowBar
    val lcarsSweepColors = if (showLcarsSweep) {
        resolveLcarsDesktopSweepColors(
            colorScheme = MaterialTheme.colorScheme,
            surfaceBackground = look.cardSurface,
            accentBand = hudChrome.accentBand,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val stargateColors = if (isStargateCommand) {
        stargateTacticalColors(
            colorScheme = MaterialTheme.colorScheme,
            surfaceBackground = look.viewportOverlaySurface,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val hudTitle = stringResource(R.string.desktop_camera_hud_title)
    val modeLabel = if (camMode == CameraMode.MOUSELOOK) {
        stringResource(R.string.desktop_camera_hud_mode_look)
    } else {
        stringResource(R.string.desktop_camera_hud_mode_orb)
    }
    val modeToggleCd = stringResource(R.string.desktop_camera_hud_mode_toggle_cd)
    val scaleTokens = computeSecondaryHudOverlayScaleTokens(
        scale = hudScale,
        baseIconSize = 16.dp,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val clampedHudScale = scaleTokens.clampedScale
    val baseGridSpacing = look.densityTokens.listSpacing
    val gridSpacing = computeScaledHudSpacingDp(
        baseSpacing = baseGridSpacing,
        scale = clampedHudScale,
        maxSpacing = maxOf(14.dp, baseGridSpacing),
    )
    val buttonMinSize = scaleTokens.touchTargetMinSize
    val closeIconSize = scaleTokens.iconSize
    val gridIconSize = scaleTokens.scaledIconSize(24.dp)
    val labelSmallStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelSmall)
    val scaledMinWidth = resolveDesktopCameraHudMinWidth(
        gridSpacing = gridSpacing,
        hudScale = clampedHudScale,
        horizontalPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding + sharpBevelInset,
    )
    val hardMinWidth = (LocalLinkpointDensity.current.textButtonHorizontalPadding + sharpBevelInset) * 2 +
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
    val panelWidthModifier = Modifier
        .widthIn(min = boundedMinWidth, max = effectiveMaxWidth)
        .width(IntrinsicSize.Max)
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
            if (look.flatOverlayChrome) {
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
        shadowElevationOverride = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sharpBevelFrameInset(
                    look = look,
                    layout = layout,
                    isSharpBevel = isSharpBevel,
                ),
        ) {
            if (isWin95SharpBevel) {
                Win95HudTitlebarBand(
                    title = if (layout.uppercaseHeaders) hudTitle.uppercase() else hudTitle,
                    titleStyle = labelSmallStyle.copy(
                        fontFamily = layout.displayFontFamily,
                        letterSpacing = layout.headerLetterSpacing.sp,
                    ),
                    titleModifier = Modifier.testTag("desktop_camera_hud_title"),
                    horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                    trailingContent = {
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
                                modifier = Modifier.size(closeIconSize),
                            )
                        }
                    },
                    modifier = Modifier.testTag("desktop_camera_hud_win95_titlebar"),
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isMacAqua) Modifier.macAquaPinstripe() else Modifier)
                        .padding(
                            start = if (isMacAqua) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            top = if (isMacAqua) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.menuItemVerticalPadding,
                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            bottom = if (isMacAqua) LocalLinkpointDensity.current.microSpacing else 0.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(
                        if (isMacAqua) {
                            look.densityTokens.compactSpacing
                        } else {
                            gridSpacing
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
                            glyph = MacAquaTrafficLightGlyph.CLOSE,
                        )
                    }
                    if (lcarsSweepColors != null) {
                        val hudCapWidth = (hudChrome.elbowWidth * 0.5f)
                            .coerceIn(look.lcars.sectionCapWidth, hudChrome.elbowWidth.coerceAtLeast(look.lcars.sectionCapWidth))
                        LcarsPillCap(
                            color = lcarsSweepColors.capColor,
                            width = hudCapWidth,
                            height = look.lcars.settingsCapHeight,
                            shape = hudChrome.titleCapShape,
                            modifier = Modifier.clearAndSetSemantics {
                                testTag = "desktop_camera_hud_lcars_pill_cap"
                            },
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
                        style = labelSmallStyle,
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
                                modifier = Modifier.size(closeIconSize),
                            )
                        }
                    }
                }
            }

            if (lcarsSweepColors != null) {
                LcarsSweepBar(
                    height = look.lcars.desktopCameraHudSweepHeight,
                    primaryColor = lcarsSweepColors.primarySweepColor,
                    secondaryColor = lcarsSweepColors.secondarySweepColor,
                    tertiaryColor = lcarsSweepColors.tertiarySweepColor,
                    accentBlockWidth = look.lcars.compactSweepAccentBlockWidth,
                    endCapWidth = look.lcars.compactSweepEndCapWidth,
                    endCapShape = hudChrome.titleCapShape,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                        .clearAndSetSemantics {
                            testTag = "desktop_camera_hud_lcars_sweep_bar"
                        },
                )
            } else if (isMacAqua) {
                ThemedHorizontalDivider(
                    modifier = Modifier.testTag("desktop_camera_hud_header_divider"),
                )
            } else if (stargateColors != null) {
                StargateChevronTelemetryAccent(
                    activeIndex = resolveStargateCameraHudChevronActiveIndex(camMode),
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            bottom = LocalLinkpointDensity.current.microSpacing,
                        )
                        .height(4.dp)
                        .clearAndSetSemantics {
                            testTag = "desktop_camera_hud_stargate_chevron_accent"
                        },
                )
                ThemedHorizontalDivider(
                    thickness = resolveShellRuleWidth(layout.borderWidth),
                    color = stargateColors.divider,
                    modifier = Modifier.testTag("desktop_camera_hud_stargate_divider"),
                )
            } else if (isArtDeco) {
                ArtDecoRuleHeaderDivider(
                    fallbackAccent = MaterialTheme.colorScheme.primary,
                    showSteppedTicks = true,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier.testTag("desktop_camera_hud_art_deco_divider"),
                )
            }

            Column(
                modifier = Modifier
                    .then(IgnoreMaxIntrinsicWidthModifier)
                    .fillMaxWidth()
                    .padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding, top = LocalLinkpointDensity.current.compactSpacing, end = LocalLinkpointDensity.current.textButtonHorizontalPadding, bottom = LocalLinkpointDensity.current.menuItemVerticalPadding),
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
                            modifier = Modifier
                                .size(gridIconSize)
                                .testTag("desktop_camera_hud_orbit_up_icon"),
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
                            style = labelSmallStyle,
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
                            modifier = Modifier
                                .size(gridIconSize)
                                .testTag("desktop_camera_hud_orbit_down_icon"),
                        )
                    }
                }

                // Row 2: Orbit Left | Reset View | Orbit Right (forced LTR so physical left/right
                // positions and chevron glyphs never mirror in RTL locales)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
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
                                modifier = Modifier
                                    .size(gridIconSize)
                                    .testTag("desktop_camera_hud_orbit_left_icon"),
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
                                modifier = Modifier
                                    .size(gridIconSize)
                                    .testTag("desktop_camera_hud_reset_icon"),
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
                                modifier = Modifier
                                    .size(gridIconSize)
                                    .testTag("desktop_camera_hud_orbit_right_icon"),
                            )
                        }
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
            chamferMode = layout.chamferMode,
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
