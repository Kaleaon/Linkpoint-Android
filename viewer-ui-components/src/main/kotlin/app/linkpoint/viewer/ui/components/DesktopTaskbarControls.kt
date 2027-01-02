package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopTextTransform
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.StargateChevronLockBar
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Resolves the default shape for [DesktopTaskbarWindowPill] and [DesktopTaskbarToggleButton]
 * from [look], using `look.desktopAdaptation.taskbar.buttonRadius` under [SurfaceTreatment.GLOSS],
 * [SurfaceTreatment.AQUA_PORCELAIN], [SurfaceTreatment.FROSTED], or
 * [ResolvedLook.usesMacAquaFloatingDock], and preserving [defaultShape] for other themes.
 */
fun resolveDesktopTaskbarControlShape(
    look: ResolvedLook,
    defaultShape: Shape,
): Shape = if (
    look.surfaceTreatment == SurfaceTreatment.GLOSS ||
    look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN ||
    look.surfaceTreatment == SurfaceTreatment.FROSTED ||
    look.usesMacAquaFloatingDock
) {
    RoundedCornerShape(look.desktopAdaptation.taskbar.buttonRadius)
} else {
    defaultShape
}

/**
 * Resolves the surrounding desktop taskbar backdrop color matching `DesktopChrome`'s
 * `barContainerColor` policy so taskbar control borders can be contrast-clamped against both
 * their own container and the taskbar surface behind them.
 */
fun resolveDesktopTaskbarBackdropColor(
    colorScheme: ColorScheme,
    surfaceTreatment: SurfaceTreatment,
    isSharpBevel: Boolean,
    glassEnabled: Boolean = false,
    isPressEditorial: Boolean = false,
): Color = when {
    isSharpBevel || isPressEditorial -> colorScheme.surface

    surfaceTreatment == SurfaceTreatment.GLOSS ||
        surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN ||
        (surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) -> colorScheme.surfaceContainerHigh

    else -> colorScheme.surfaceContainer
}

/**
 * Resolved WCAG 2.1 AA non-text (`>= 3.0:1`) container and border colors for
 * [DesktopTaskbarWindowPill] and [DesktopTaskbarToggleButton].
 */
@Immutable
data class DesktopTaskbarControlChromeColors(
    val containerColor: Color,
    val borderColor: Color,
)

/**
 * Resolves a WCAG 2.1 AA non-text (`>= 3.0:1`) border color (and minimally adjusted container
 * color only when [containerColor] and [taskbarBackdrop] have opposite luminance polarity) for
 * [DesktopTaskbarWindowPill] and [DesktopTaskbarToggleButton], mirroring
 * `resolveCyberpunkShellChromeColors`.
 */
fun resolveDesktopTaskbarControlBorderColors(
    colorScheme: ColorScheme,
    containerColor: Color,
    taskbarBackdrop: Color = colorScheme.surfaceContainer,
    isActive: Boolean,
    isMinimized: Boolean = false,
    highContrast: Boolean = false,
    chromeProfile: ChromeProfile = ChromeProfile.STANDARD,
): DesktopTaskbarControlChromeColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val preferred = when {
        isActive -> colorScheme.primary

        chromeProfile == ChromeProfile.TERMINAL_CRT -> colorScheme.primary.copy(alpha = 1f)

        isMinimized -> ColorContrast.compositeOver(
            foreground = colorScheme.outlineVariant.copy(alpha = 0.6f), // guardrail-allow-contrast-clamped-border: clamped via ensureMinContrastAgainstBoth
            background = taskbarBackdrop.copy(alpha = 1f),
        )

        else -> colorScheme.outlineVariant
    }
    val opaqueContainer = containerColor.copy(alpha = 1f)
    val opaqueBackdrop = taskbarBackdrop.copy(alpha = 1f)
    val dualBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = preferred,
        bg1 = opaqueContainer,
        bg2 = opaqueBackdrop,
        minRatio = chromeFloor,
    )
    if (
        ColorContrast.contrastRatio(dualBorder, opaqueContainer) >= chromeFloor &&
        ColorContrast.contrastRatio(dualBorder, opaqueBackdrop) >= chromeFloor
    ) {
        return DesktopTaskbarControlChromeColors(
            containerColor = containerColor,
            borderColor = dualBorder,
        )
    }
    val borderAnchor = if (
        ColorContrast.contrastRatio(ColorContrast.WHITE, opaqueBackdrop) >=
        ColorContrast.contrastRatio(ColorContrast.BLACK, opaqueBackdrop)
    ) {
        ColorContrast.WHITE
    } else {
        ColorContrast.BLACK
    }
    val adjustedContainer = ColorContrast.ensureMinContrast(
        fg = opaqueContainer,
        bg = borderAnchor,
        minRatio = chromeFloor,
    )
    val adjustedBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = preferred,
        bg1 = adjustedContainer,
        bg2 = opaqueBackdrop,
        minRatio = chromeFloor,
    )
    return DesktopTaskbarControlChromeColors(
        containerColor = adjustedContainer,
        borderColor = adjustedBorder,
    )
}

/**
 * Resolves WCAG 2.2 content color for desktop taskbar controls against the base [containerColor]
 * and, when [applyGlossTreatment] is `true`, the peak Frutiger Aero specular highlight surface,
 * enforcing [minRatio] (callers should pass [ResolvedLook.textFloor]).
 */
fun resolveDesktopTaskbarControlContentColor(
    containerColor: Color,
    preferredContentColor: Color,
    alternateContentColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    applyGlossTreatment: Boolean,
    minRatio: Double,
): Color {
    if (!applyGlossTreatment) {
        return ColorContrast.bestOnColor(
            container = containerColor.copy(alpha = 1f),
            preferred = preferredContentColor,
            alternate = alternateContentColor,
            minRatio = minRatio,
        )
    }
    val highlight = resolveFrutigerAeroGlossColors(colorScheme, extra).highlight
    return ColorContrast.bestOnGlossedColor(
        base = containerColor,
        highlight = highlight,
        preferred = preferredContentColor,
        alternate = alternateContentColor,
        minRatio = minRatio,
    )
}

/**
 * Shared accessible taskbar window pill exposing [Role.Button], selection state, localized
 * window state description (`Active window`, `Open`, or `Minimized`), and non-color visual cues
 * (leading focus marker + semibold text + resolved active border for focused windows, minimize
 * icon + italic styling for minimized windows) to satisfy WCAG 2.2 SC 4.1.2, SC 1.4.1, SC 2.4.7,
 * and SC 2.5.8.
 */
@Composable
fun DesktopTaskbarWindowPill(
    title: String,
    isFocused: Boolean,
    isMinimized: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = DESKTOP_MIN_TARGET_SIZE,
    shape: Shape = LookResolver.resolveDesktopCornerShape(
        radius = LocalLinkpointLook.current.desktopAdaptation.taskbar.buttonRadius,
        isChamfer = LocalLinkpointLook.current.look.card == CardStyle.CHAMFER,
        chamferMode = LocalLinkpointLook.current.chamferMode,
    ),
    frameModifier: Modifier? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    useStargateLockBar: Boolean = false,
    lockBarTestTag: String? = null,
    badgeCount: Int = 0,
    badgeTestTag: String? = null,
    textTransform: DesktopTextTransform = DesktopTextTransform.NONE,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    activeFontWeight: FontWeight = FontWeight.SemiBold,
    inactiveFontWeight: FontWeight = FontWeight.Normal,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val displayTitle = LookResolver.applyDesktopTextTransform(title, textTransform)
    val compactGap = (look.densityTokens.listSpacing / 2).coerceAtLeast(2.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val hasCustomFrameModifier = frameModifier != null
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val useAquaGel = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN && isFocused && !hasCustomFrameModifier
    val aquaGel = if (useAquaGel) {
        resolveMacAquaControlGelColors(
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled),
        )
    } else {
        null
    }
    val useFrostedGlass = frameModifier == null &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val applyTreatment = !(hasCustomFrameModifier && look.surfaceTreatment == SurfaceTreatment.BEVEL) && !useAquaGel && !useFrostedGlass
    val rawPillColor = when {
        isFocused -> cs.primaryContainer
        isMinimized -> cs.surfaceContainerLow
        else -> cs.surfaceContainerHigh
    }
    val taskbarBackdrop = resolveDesktopTaskbarBackdropColor(
        colorScheme = cs,
        surfaceTreatment = look.surfaceTreatment,
        isSharpBevel = isSharpBevel,
        glassEnabled = glassEnabled,
        isPressEditorial = layout.navChrome == NavChrome.BOTTOM_EDITORIAL,
    )
    val resolvedPillChrome = resolveDesktopTaskbarControlBorderColors(
        colorScheme = cs,
        containerColor = rawPillColor,
        taskbarBackdrop = taskbarBackdrop,
        isActive = isFocused,
        isMinimized = isMinimized,
        highContrast = look.highContrast,
        chromeProfile = look.chromeProfile,
    )
    val basePillColor = resolvedPillChrome.containerColor
    val pillBorderColor = resolvedPillChrome.borderColor
    val frostedAlpha = when {
        isFocused -> ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA
        isMinimized -> ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA
        else -> ColorContrast.LIQUID_GLASS_CARD_ALPHA
    }
    val pillContainerColor = when {
        useAquaGel -> Color.Transparent
        useFrostedGlass && !look.usesWireframeChromePolicy -> basePillColor.copy(alpha = frostedAlpha)
        else -> basePillColor
    }
    val preferredContentColor = when {
        isFocused -> cs.onPrimaryContainer
        isMinimized -> cs.onSurfaceVariant
        else -> cs.onSurface
    }
    val pillIsLight = if (isFocused) ColorContrast.isLightSurface(basePillColor) else lp.isLight
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val pillContentColor = aquaGel?.contentColor ?: resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = look.surfaceTreatment,
        containerColor = basePillColor,
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        isLight = pillIsLight,
        glassEnabled = glassEnabled,
        minRatio = look.textFloor,
        frostedAlpha = frostedAlpha,
        frostedRefractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
        paletteOverlayColor = overlayColor,
        paletteOverlayOpacity = overlayOpacity,
        paletteOverlayBlendMode = overlayBlendMode,
        preferred = preferredContentColor,
        alternate = cs.onSurface,
    )
    val pillBorderWidth = resolveDesktopTaskbarControlBorderWidth(look = look, isActive = isFocused)
    val focusIndicatorShape = resolveDesktopTaskbarFocusIndicatorShape(look)
    val windowStateLabel = when {
        isFocused -> stringResource(UiComponentsR.string.shell_desktop_window_state_active)
        isMinimized -> stringResource(UiComponentsR.string.shell_desktop_window_state_minimized)
        else -> stringResource(UiComponentsR.string.shell_desktop_window_state_open)
    }

    val effectiveTargetHeight = maxOf(height, DESKTOP_MIN_TARGET_SIZE)
    val clampedBadgeCount = badgeCount.coerceAtLeast(0)
    val pillStateDescription = if (clampedBadgeCount > 0) {
        val unreadLabel = pluralStringResource(
            UiComponentsR.plurals.shell_badge_unread_cd,
            clampedBadgeCount,
            clampedBadgeCount,
        )
        "$windowStateLabel, $unreadLabel"
    } else {
        windowStateLabel
    }

    ThemedSurface(
        modifier = modifier
            .defaultMinSize(minWidth = DESKTOP_MIN_TARGET_SIZE, minHeight = effectiveTargetHeight)
            .heightIn(min = effectiveTargetHeight)
            .clip(shape)
            .linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)
            .then(
                when {
                    frameModifier != null -> frameModifier

                    aquaGel != null -> Modifier.macAquaGel(
                        base = aquaGel.base,
                        highlight = aquaGel.highlight,
                        cornerRadius = look.desktopAdaptation.taskbar.buttonRadius,
                    )

                    else -> Modifier
                },
            )
            .semantics {
                selected = isFocused
                stateDescription = pillStateDescription
            }
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = true,
                shape = shape,
                pointerIcon = PointerIcon.Hand,
                drawBorder = shouldDrawDesktopChromeInteractiveBorder(
                    look = look,
                    isSharpBevel = isSharpBevel,
                    hasCustomFrameModifier = hasCustomFrameModifier,
                ),
            )
            .audioClickable(
                interactionSource = interactionSource,
                indication = ripple(),
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            ),
        role = ThemedSurfaceRole.BADGE,
        shape = shape,
        containerColor = pillContainerColor,
        contentColor = pillContentColor,
        border = if (hasCustomFrameModifier || isSharpBevel || pillBorderWidth <= 0.dp) {
            null
        } else {
            look.borderStroke(
                color = pillBorderColor,
                width = pillBorderWidth,
                containerColor = basePillColor,
                extraBackgrounds = listOf(taskbarBackdrop),
            )
        },
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        applySurfaceTreatment = applyTreatment,
        bevelRaised = rememberBevelRaised(
            look = look,
            interactionSource = interactionSource,
            selectedOrActive = isFocused,
        ),
    ) {
        val resolvedContentColor = LocalContentColor.current
        if (useStargateLockBar && !isMinimized) {
            val inactiveLockBarColor = ColorContrast.ensureMinContrast(
                fg = cs.outlineVariant,
                bg = basePillColor.copy(alpha = 1f),
                minRatio = look.chromeFloor,
            )
            Column(
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing, Alignment.CenterVertically),
            ) {
                StargateChevronLockBar(
                    active = isFocused,
                    activeColor = resolvedContentColor,
                    inactiveColor = inactiveLockBarColor,
                    modifier = if (lockBarTestTag != null) Modifier.testTag(lockBarTestTag) else Modifier,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(compactGap, Alignment.CenterHorizontally),
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = letterSpacing,
                        fontWeight = if (isFocused) activeFontWeight else inactiveFontWeight,
                        color = resolvedContentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (clampedBadgeCount > 0) {
                        LinkpointBadge(
                            count = clampedBadgeCount,
                            tag = badgeTestTag,
                            includeSemantics = false,
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(compactGap, Alignment.CenterHorizontally),
            ) {
                when {
                    isFocused -> {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(focusIndicatorShape)
                                .background(resolvedContentColor),
                        )
                    }

                    isMinimized -> {
                        Icon(
                            imageVector = LinkpointIcons.Action.Decrease,
                            contentDescription = null,
                            tint = resolvedContentColor,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontStyle = if (isMinimized) FontStyle.Italic else FontStyle.Normal,
                    ),
                    letterSpacing = letterSpacing,
                    fontWeight = if (isFocused) activeFontWeight else inactiveFontWeight,
                    color = resolvedContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (clampedBadgeCount > 0) {
                    LinkpointBadge(
                        count = clampedBadgeCount,
                        tag = badgeTestTag,
                        includeSemantics = false,
                    )
                }
            }
        }
    }
}

/**
 * Shared accessible taskbar toggle/dock button used by `CAM HUD` and the 8 default dock buttons.
 *
 * Exposes [Role.Button], [androidx.compose.ui.state.ToggleableState] via [Modifier.audioToggleable],
 * and full descriptive [accessibleLabel] via `contentDescription` (WCAG 2.2 SC 4.1.2). Pairs
 * active container colors with a resolved active border and a leading checkmark indicator so state
 * is never communicated by color alone (WCAG 2.2 SC 1.4.1).
 */
@Composable
fun DesktopTaskbarToggleButton(
    accessibleLabel: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = DESKTOP_MIN_TARGET_SIZE,
    shape: Shape = LookResolver.resolveDesktopCornerShape(
        radius = LocalLinkpointLook.current.desktopAdaptation.taskbar.buttonRadius,
        isChamfer = LocalLinkpointLook.current.look.card == CardStyle.CHAMFER,
        chamferMode = LocalLinkpointLook.current.chamferMode,
    ),
    contentPadding: PaddingValues = PaddingValues(horizontal = 7.dp, vertical = 4.dp),
    contentSpacing: Dp = (LocalLinkpointLook.current.densityTokens.listSpacing / 2).coerceAtLeast(2.dp),
    activeIndicatorTestTag: String? = null,
    frameModifier: Modifier? = null,
    sound: ((Boolean) -> UiInteractionSound?)? = null,
    content: @Composable RowScope.(contentColor: Color) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val interactionSource = remember { MutableInteractionSource() }
    val hasCustomFrameModifier = frameModifier != null
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val useAquaGel = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN && active && !hasCustomFrameModifier
    val aquaGel = if (useAquaGel) {
        resolveMacAquaControlGelColors(
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled),
        )
    } else {
        null
    }
    val useFrostedGlass = frameModifier == null &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val applyTreatment = !(hasCustomFrameModifier && look.surfaceTreatment == SurfaceTreatment.BEVEL) && !useAquaGel && !useFrostedGlass
    val rawContainerColor = if (active) cs.primaryContainer else cs.surfaceContainerHigh
    val taskbarBackdrop = resolveDesktopTaskbarBackdropColor(
        colorScheme = cs,
        surfaceTreatment = look.surfaceTreatment,
        isSharpBevel = isSharpBevel,
        glassEnabled = glassEnabled,
        isPressEditorial = layout.navChrome == NavChrome.BOTTOM_EDITORIAL,
    )
    val resolvedToggleChrome = resolveDesktopTaskbarControlBorderColors(
        colorScheme = cs,
        containerColor = rawContainerColor,
        taskbarBackdrop = taskbarBackdrop,
        isActive = active,
        highContrast = look.highContrast,
        chromeProfile = look.chromeProfile,
    )
    val baseContainerColor = resolvedToggleChrome.containerColor
    val borderColor = resolvedToggleChrome.borderColor
    val frostedAlpha = if (active) {
        ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA
    } else {
        ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA
    }
    val containerColor = when {
        useAquaGel -> Color.Transparent
        useFrostedGlass && !look.usesWireframeChromePolicy -> baseContainerColor.copy(alpha = frostedAlpha)
        else -> baseContainerColor
    }
    val preferredContentColor = if (active) cs.onPrimaryContainer else cs.onSurface
    val toggleIsLight = if (active) ColorContrast.isLightSurface(baseContainerColor) else lp.isLight
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val contentColor = aquaGel?.contentColor ?: resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = look.surfaceTreatment,
        containerColor = baseContainerColor,
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        isLight = toggleIsLight,
        glassEnabled = glassEnabled,
        minRatio = look.textFloor,
        frostedAlpha = frostedAlpha,
        frostedRefractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
        paletteOverlayColor = overlayColor,
        paletteOverlayOpacity = overlayOpacity,
        paletteOverlayBlendMode = overlayBlendMode,
        preferred = preferredContentColor,
        alternate = cs.onSurface,
    )
    val borderWidth = resolveDesktopTaskbarControlBorderWidth(look = look, isActive = active)

    val effectiveTargetHeight = maxOf(height, DESKTOP_MIN_TARGET_SIZE)

    ThemedSurface(
        modifier = modifier
            .defaultMinSize(minWidth = DESKTOP_MIN_TARGET_SIZE, minHeight = effectiveTargetHeight)
            .heightIn(min = effectiveTargetHeight)
            .clip(shape)
            .linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)
            .then(
                when {
                    frameModifier != null -> frameModifier

                    aquaGel != null -> Modifier.macAquaGel(
                        base = aquaGel.base,
                        highlight = aquaGel.highlight,
                        cornerRadius = look.desktopAdaptation.taskbar.buttonRadius,
                    )

                    else -> Modifier
                },
            )
            .semantics {
                contentDescription = accessibleLabel
            }
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = enabled,
                shape = shape,
                pointerIcon = PointerIcon.Hand,
                drawBorder = shouldDrawDesktopChromeInteractiveBorder(
                    look = look,
                    isSharpBevel = isSharpBevel,
                    hasCustomFrameModifier = hasCustomFrameModifier,
                ),
            )
            .audioToggleable(
                value = active,
                interactionSource = interactionSource,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                sound = sound,
                onValueChange = { onClick() },
            ),
        role = ThemedSurfaceRole.BADGE,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = if (hasCustomFrameModifier || isSharpBevel || borderWidth <= 0.dp) {
            null
        } else {
            look.borderStroke(
                color = borderColor,
                width = borderWidth,
                containerColor = baseContainerColor,
                extraBackgrounds = listOf(taskbarBackdrop),
            )
        },
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        applySurfaceTreatment = applyTreatment,
        bevelRaised = rememberBevelRaised(
            look = look,
            interactionSource = interactionSource,
            selectedOrActive = active,
            enabled = enabled,
        ),
        enabled = enabled,
    ) {
        val resolvedContentColor = LocalContentColor.current
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(contentSpacing, Alignment.CenterHorizontally),
        ) {
            if (active) {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    tint = resolvedContentColor,
                    modifier = Modifier
                        .size(11.dp)
                        .then(
                            if (activeIndicatorTestTag != null) {
                                Modifier.testTag(activeIndicatorTestTag)
                            } else {
                                Modifier
                            },
                        ),
                )
            }
            content(resolvedContentColor)
        }
    }
}
