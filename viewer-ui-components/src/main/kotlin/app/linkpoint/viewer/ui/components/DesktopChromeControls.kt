package app.linkpoint.viewer.ui.components

import android.graphics.BlurMaskFilter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.withSave
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.DesktopShadowSpec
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
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.ui.StargateChevronLockBar
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
/**
 * Android minimum touch target size (48dp x 48dp) for desktop chrome controls
 * (top menu bar headers, telemetry triggers, inline chat input/submit, and taskbar buttons).
 */
val DESKTOP_MIN_TARGET_SIZE: Dp = 48.dp

/**
 * Contrast-verified foreground colors for persistent desktop bars ([app.linkpoint.viewer.ui.DesktopMenuBar]
 * and [app.linkpoint.viewer.ui.DesktopTaskbar]) across all 5 [SurfaceTreatment] variants.
 */
data class DesktopBarForegroundColors(
    val primaryText: Color,
    val secondaryText: Color,
    val accentText: Color,
    val expandedContent: Color,
)

/**
 * Resolves a WCAG 2.2 AA (`>= 4.5:1`) foreground color against a desktop bar or bar-control
 * surface under [surfaceTreatment], accounting for peak gloss sheen (`GLOSS`), frosted glass
 * composite envelopes (`FROSTED` when [glassEnabled] is `true`), Aqua porcelain top highlights
 * (`AQUA_PORCELAIN`), and opaque fallback surfaces when glass effects are disabled.
 */
fun resolveDesktopSurfaceForegroundColor(
    surfaceTreatment: SurfaceTreatment,
    containerColor: Color,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    isLight: Boolean,
    glassEnabled: Boolean,
    preferred: Color,
    alternate: Color? = null,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    frostedAlpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    frostedRefractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    paletteOverlayColor: Color = Color.Unspecified,
    paletteOverlayOpacity: Float = 0f,
    paletteOverlayBlendMode: String? = null,
): Color {
    val opaqueBase = if (containerColor == Color.Transparent || containerColor.alpha == 0f) {
        colorScheme.surface.copy(alpha = 1f)
    } else {
        containerColor.copy(alpha = 1f)
    }
    return when {
        surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val highlight = if (glassEnabled) {
                specularHighlight
            } else {
                resolveFrutigerAeroGlossColors(colorScheme).highlight
            }
            ColorContrast.bestOnGlossedColor(
                base = opaqueBase,
                highlight = highlight,
                preferred = preferred,
                alternate = alternate,
                minRatio = minRatio,
            )
        }

        surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled -> {
            val backgrounds = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = opaqueBase,
                alpha = frostedAlpha,
                highlight = specularHighlight,
                isLight = isLight,
                refractionStrength = frostedRefractionStrength,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
                minTextContrast = minRatio,
            )
            pickContrastColorAgainstAll(
                preferred = preferred,
                alternate = alternate,
                backgrounds = backgrounds,
                minRatio = minRatio,
            )
        }

        surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> {
            val porcelainHighlight = if (isLight) {
                colorScheme.surfaceContainerLowest
            } else {
                specularHighlight
            }
            val porcelainPeakAlpha = if (isLight) 0.16f else 0.08f
            val porcelainPeak = ColorContrast.compositeOver(
                foreground = porcelainHighlight.copy(alpha = porcelainPeakAlpha),
                background = opaqueBase,
            )
            pickContrastColorAgainstAll(
                preferred = preferred,
                alternate = alternate,
                backgrounds = listOf(opaqueBase, porcelainPeak),
                minRatio = minRatio,
            )
        }

        else -> {
            pickContrastColorAgainstAll(
                preferred = preferred,
                alternate = alternate,
                backgrounds = listOf(opaqueBase),
                minRatio = minRatio,
            )
        }
    }
}

private fun pickContrastColorAgainstAll(
    preferred: Color,
    alternate: Color?,
    backgrounds: List<Color>,
    minRatio: Double,
): Color {
    val pref = preferred.copy(alpha = 1f)
    if (backgrounds.all { bg -> ColorContrast.contrastRatio(pref, bg) >= minRatio }) {
        return pref
    }
    if (alternate != null) {
        val alt = alternate.copy(alpha = 1f)
        if (backgrounds.all { bg -> ColorContrast.contrastRatio(alt, bg) >= minRatio }) {
            return alt
        }
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = pref,
        backgrounds = backgrounds,
        minRatio = minRatio,
    )
}

fun resolveDesktopBarForegroundColors(
    surfaceTreatment: SurfaceTreatment,
    barContainerColor: Color,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    isLight: Boolean,
    glassEnabled: Boolean,
    frostedAlpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    frostedRefractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    paletteOverlayColor: Color = Color.Unspecified,
    paletteOverlayOpacity: Float = 0f,
    paletteOverlayBlendMode: String? = null,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): DesktopBarForegroundColors {
    val primaryText = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = surfaceTreatment,
        containerColor = barContainerColor,
        colorScheme = colorScheme,
        specularHighlight = specularHighlight,
        isLight = isLight,
        glassEnabled = glassEnabled,
        minRatio = minTextContrast,
        frostedAlpha = frostedAlpha,
        frostedRefractionStrength = frostedRefractionStrength,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        preferred = colorScheme.onSurface,
        alternate = colorScheme.onBackground,
    )
    val secondaryText = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = surfaceTreatment,
        containerColor = barContainerColor,
        colorScheme = colorScheme,
        specularHighlight = specularHighlight,
        isLight = isLight,
        glassEnabled = glassEnabled,
        minRatio = minTextContrast,
        frostedAlpha = frostedAlpha,
        frostedRefractionStrength = frostedRefractionStrength,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        preferred = colorScheme.onSurfaceVariant,
        alternate = primaryText,
    )
    val accentText = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = surfaceTreatment,
        containerColor = barContainerColor,
        colorScheme = colorScheme,
        specularHighlight = specularHighlight,
        isLight = isLight,
        glassEnabled = glassEnabled,
        minRatio = minTextContrast,
        frostedAlpha = frostedAlpha,
        frostedRefractionStrength = frostedRefractionStrength,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        preferred = colorScheme.primary,
        alternate = primaryText,
    )
    val expandedContent = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = surfaceTreatment,
        containerColor = colorScheme.primaryContainer,
        colorScheme = colorScheme,
        specularHighlight = specularHighlight,
        isLight = isLight,
        glassEnabled = glassEnabled,
        minRatio = minTextContrast,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        preferred = colorScheme.onPrimaryContainer,
        alternate = colorScheme.onSurface,
    )
    return DesktopBarForegroundColors(
        primaryText = primaryText,
        secondaryText = secondaryText,
        accentText = accentText,
        expandedContent = expandedContent,
    )
}

/**
 * Applies a [DesktopShadowSpec] to desktop chrome surfaces (floaters, dropdowns, and camera HUD).
 * Caches the shape outline per size change via [drawWithCache] and renders both hard-offset
 * (`blurRadius <= 0.dp`) and blurred soft shadows (`blurRadius > 0.dp`) translated by
 * [DesktopShadowSpec.offsetX] and [DesktopShadowSpec.offsetY].
 */
fun Modifier.desktopShadow(
    spec: DesktopShadowSpec,
    shape: Shape,
): Modifier {
    if (!spec.enabled || spec.color.alpha <= 0f) return this
    return this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val offsetXPx = spec.offsetX.toPx()
        val offsetYPx = spec.offsetY.toPx()
        val blurPx = spec.blurRadius.toPx()
        if (!blurPx.isFinite() || blurPx <= 0f) {
            onDrawBehind {
                translate(left = offsetXPx, top = offsetYPx) {
                    drawOutline(outline = outline, color = spec.color)
                }
            }
        } else {
            val paint = Paint().apply {
                isAntiAlias = true
                color = spec.color
                asFrameworkPaint().maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
            onDrawBehind {
                drawIntoCanvas { canvas ->
                    canvas.withSave {
                        canvas.translate(offsetXPx, offsetYPx)
                        canvas.drawOutline(outline, paint)
                    }
                }
            }
        }
    }
}

/**
 * Resolves whether desktop chrome controls should stroke a flat interactive hover/press border
 * via [Modifier.themedInteractiveState]. Suppresses flat borders when a custom frame modifier is
 * installed or when the active look renders a sharp retro bevel or rounded Skeuomorph tactile
 * bevel, matching [Modifier.themedInteractiveState]'s default bevel policy.
 */
fun shouldDrawDesktopChromeInteractiveBorder(
    look: ResolvedLook,
    isSharpBevel: Boolean,
    hasCustomFrameModifier: Boolean,
): Boolean {
    val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
    return !hasCustomFrameModifier &&
        !isSharpBevel &&
        !isRoundedBevel &&
        !look.usesSkeuomorphTactileBevel()
}

/**
 * Shared accessible menu bar header trigger used by [app.linkpoint.viewer.ui.DesktopMenuButtonsRow]
 * and [app.linkpoint.viewer.ui.Win95MenuBarStrip].
 *
 * Exposes [Role.Button] and localized expanded/collapsed `stateDescription` via
 * [Modifier.linkpointExpandableSemantics] (WCAG 2.2 SC 4.1.2, Techniques G10 & G135), wires a
 * contrast-verified focus ring via [Modifier.linkpointFocusRingIndicator] (WCAG 2.2 SC 2.4.7),
 * and enforces at least [minWidth] x [minHeight] target bounds (WCAG 2.2 SC 2.5.8).
 */
@Composable
fun DesktopMenuBarTrigger(
    label: String,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = expanded,
    minWidth: Dp = DESKTOP_MIN_TARGET_SIZE,
    minHeight: Dp = DESKTOP_MIN_TARGET_SIZE,
    shape: Shape = LookResolver.resolveDesktopCornerShape(
        radius = LocalLinkpointLook.current.desktopAdaptation.windowChrome.controlRadius,
        isChamfer = LocalLinkpointLook.current.look.card == CardStyle.CHAMFER,
        chamferMode = LocalLinkpointLook.current.chamferMode,
    ),
    containerColor: Color = if (expanded) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        Color.Transparent
    },
    contentColor: Color = if (expanded) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    },
    contentPadding: PaddingValues = PaddingValues(horizontal = 8.dp),
    frameModifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    onHovered: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    textTransform: DesktopTextTransform = LocalLinkpointLook.current.desktopAdaptation.menuBar.textTransform,
    labelStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelMedium.copy(
        fontSize = metadataFontSize(LocalLinkpointLook.current.desktopAdaptation.menuBar.fontSize),
        letterSpacing = LocalLinkpointLook.current.desktopAdaptation.menuBar.letterSpacingEm.em,
    ),
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val displayLabel = LookResolver.applyDesktopTextTransform(label, textTransform)
    val isIdleTransparent = containerColor == Color.Transparent || containerColor.alpha == 0f
    val effectiveContainerColor = if (isIdleTransparent) Color.Transparent else containerColor
    val hasCustomFrameModifier = frameModifier != Modifier
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val applyTreatment = !(hasCustomFrameModifier && look.surfaceTreatment == SurfaceTreatment.BEVEL)
    val triggerBorder = resolveDesktopMenuBarTriggerBorder(
        look = look,
        expanded = expanded,
        expandedColor = cs.primary,
        idleColor = cs.outlineVariant,
        hasCustomFrameModifier = hasCustomFrameModifier,
        isSharpBevel = isSharpBevel,
        isIdleTransparent = isIdleTransparent,
    )
    val resolvedContentColor = if (isIdleTransparent) {
        contentColor
    } else {
        resolveDesktopSurfaceForegroundColor(
            surfaceTreatment = look.surfaceTreatment,
            containerColor = effectiveContainerColor,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            isLight = lp.isLight,
            glassEnabled = glassEnabled,
            preferred = contentColor,
            alternate = cs.onSurface,
            minRatio = look.textFloor,
            paletteOverlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            paletteOverlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            paletteOverlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null,
        )
    }

    val effectiveMinWidth = maxOf(minWidth, DESKTOP_MIN_TARGET_SIZE)
    val effectiveMinHeight = maxOf(minHeight, DESKTOP_MIN_TARGET_SIZE)
    val isHovered by interactionSource.collectIsHoveredAsState()
    val currentOnHovered by rememberUpdatedState(onHovered)
    LaunchedEffect(isHovered) {
        if (isHovered) {
            currentOnHovered?.invoke()
        }
    }

    ThemedSurface(
        modifier = modifier
            .defaultMinSize(minWidth = effectiveMinWidth, minHeight = effectiveMinHeight)
            .linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)
            .then(frameModifier)
            .then(
                if (focusRequester != null) {
                    Modifier.focusRequester(focusRequester)
                } else {
                    Modifier
                },
            )
            .then(
                if (onFocused != null) {
                    Modifier.onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            onFocused()
                        }
                    }
                } else {
                    Modifier
                },
            )
            .linkpointExpandableSemantics(
                expanded = expanded,
                role = Role.Button,
            )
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
        containerColor = effectiveContainerColor,
        contentColor = resolvedContentColor,
        border = triggerBorder,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = isIdleTransparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        applySurfaceTreatment = applyTreatment,
        bevelRaised = rememberBevelRaised(
            look = look,
            interactionSource = interactionSource,
            selectedOrActive = expanded,
        ),
    ) {
        Box(
            modifier = Modifier.padding(contentPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = displayLabel,
                style = labelStyle,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                color = resolvedContentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Resolves the clip and focus-ring shape for [DesktopDropdownMenuItemRow] from [look].
 * Collapses sharp [CardStyle.BEVEL] looks (such as Win95 and Winamp Classic) to [RectangleShape]
 * and resolves [CardStyle.CHAMFER] looks (such as Cyberpunk and Stargate) to [CutCornerShape].
 */
fun resolveDesktopDropdownMenuItemShape(look: ResolvedLook): Shape = LookResolver.resolveDesktopCornerShape(
    radius = look.desktopAdaptation.menuBar.dropdownRadius,
    forceSharp = LookResolver.isSharpBevel(look),
    isChamfer = look.look.card == CardStyle.CHAMFER,
    chamferMode = look.chamferMode,
)

/**
 * Shared accessible dropdown menu item for desktop menus.
 *
 * Exposes [Role.Checkbox] and [androidx.compose.ui.state.ToggleableState] when [checked] is
 * non-null (such as the 20 `View` floater toggles) and [Role.Button] for action items
 * (WCAG 2.2 SC 4.1.2, Techniques G10 & G135). Synchronizes [FocusRequester] and
 * [Modifier.linkpointFocusRingIndicator] so keyboard arrow traversal moves real Compose focus
 * and displays the two-color focus ring (WCAG 2.2 SC 2.4.7, Techniques G195 & C40).
 */
@Composable
fun DesktopDropdownMenuItemRow(
    id: String,
    label: String,
    shortcutLabel: String?,
    checked: Boolean?,
    isActive: Boolean,
    enabled: Boolean,
    minHeight: Dp,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onHovered: (() -> Unit)? = null,
    shape: Shape = resolveDesktopDropdownMenuItemShape(LocalLinkpointLook.current),
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    toggleSound: ((Boolean) -> UiInteractionSound?)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val stateTokens = rememberThemedControlStateTokens()
    val disabledContentColor = if (isActive) {
        stateTokens.dropdownSelectedDisabledContentColor
    } else {
        stateTokens.dropdownDisabledContentColor
    }
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val currentOnHovered by rememberUpdatedState(onHovered)
    LaunchedEffect(isHovered, enabled) {
        if (enabled && isHovered) {
            currentOnHovered?.invoke()
        }
    }
    val interactiveModifier = if (checked != null) {
        Modifier.audioToggleable(
            value = checked,
            interactionSource = interactionSource,
            indication = ripple(),
            enabled = enabled,
            role = Role.Checkbox,
            sound = toggleSound,
            onValueChange = { onClick() },
        )
    } else {
        Modifier.audioClickable(
            interactionSource = interactionSource,
            indication = ripple(),
            enabled = enabled,
            role = Role.Button,
            sound = sound,
            onClick = onClick,
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .clip(shape)
            .background(
                if (isActive) cs.secondaryContainer else cs.surface.copy(alpha = 0f),
            )
            .focusRequester(focusRequester)
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    onFocused()
                }
            }
            .focusable(
                enabled = enabled,
                interactionSource = interactionSource,
            )
            .then(interactiveModifier)
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = enabled,
                shape = shape,
                pointerIcon = PointerIcon.Hand,
            )
            .linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)
            .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (checked != null) {
            Box(
                modifier = Modifier.size(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = if (enabled) cs.primary else disabledContentColor,
                        modifier = Modifier
                            .size(14.dp)
                            .testTag("desktop_menu_check_$id"),
                    )
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                !enabled -> disabledContentColor
                isActive -> cs.onSecondaryContainer
                else -> cs.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!shortcutLabel.isNullOrBlank()) {
            Text(
                text = shortcutLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = look.monoFontFamily,
                    fontSize = metadataFontSize(10.sp),
                    lineHeight = metadataLineHeight(10.sp, 14.sp),
                ),
                color = if (enabled) cs.onSurfaceVariant else disabledContentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Top-bar telemetry button enforcing >= 48dp x 48dp touch target size
 * with explicit [Role.Button] semantics and inset focus ring (WCAG 2.2 SC 2.4.7).
 */
@Composable
fun DesktopStatusActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = LookResolver.resolveDesktopCornerShape(
        radius = LocalLinkpointLook.current.desktopAdaptation.windowChrome.controlRadius,
        forceSharp = LookResolver.isSharpBevel(LocalLinkpointLook.current),
        isChamfer = LocalLinkpointLook.current.look.card == CardStyle.CHAMFER,
        chamferMode = LocalLinkpointLook.current.chamferMode,
    ),
    contentPadding: PaddingValues = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    content: @Composable BoxScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val useRetroBevel = look.retroControlBevel.enabled
    val interactionSource = remember { MutableInteractionSource() }
    val bevelPolarity = rememberRetroBevelPolarity(
        look = look,
        interactionSource = interactionSource,
    )
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = DESKTOP_MIN_TARGET_SIZE, minHeight = DESKTOP_MIN_TARGET_SIZE)
            .clip(shape)
            .then(
                if (useRetroBevel) {
                    Modifier
                        .background(cs.surface)
                        .retroBevelChrome(look = look, polarity = bevelPolarity)
                } else {
                    Modifier
                },
            )
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = true,
                shape = shape,
                pointerIcon = PointerIcon.Hand,
                drawBorder = !useRetroBevel,
            )
            .linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)
            .audioClickable(
                interactionSource = interactionSource,
                indication = if (useRetroBevel) null else ripple(),
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * Shared accessible inline nearby-chat form wrapping [BasicTextField].
 *
 * Attaches a persistent localized `contentDescription` to the text field independent of placeholder
 * visibility (WCAG 2.2 SC 3.3.2 & SC 4.1.2) and wires a shared [MutableInteractionSource] into
 * [Modifier.linkpointFocusRingIndicator] on the enclosing form container so keyboard focus displays
 * a visible two-color focus ring (WCAG 2.2 SC 2.4.7).
 */
@Composable
fun DesktopInlineChatInput(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    minWidth: Dp,
    maxWidth: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onFocusChanged: (Boolean) -> Unit = {},
    onReturnFocusToViewport: () -> Unit = {},
    shape: Shape = LookResolver.resolveDesktopCornerShape(
        radius = LocalLinkpointLook.current.desktopAdaptation.taskbar.quickChatBorderRadius,
        isChamfer = LocalLinkpointLook.current.look.card == CardStyle.CHAMFER,
        chamferMode = LocalLinkpointLook.current.chamferMode,
    ),
    frameModifier: Modifier? = null,
    submitFrameModifier: Modifier = Modifier,
    submitSound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val useFrostedGlass = frameModifier == null &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val inputInteractionSource = remember { MutableInteractionSource() }
    val sayInteractionSource = remember { MutableInteractionSource() }
    val focusManager = LocalFocusManager.current
    val performUiAudio = LocalUiAudioFeedback.current
    var wasInputFocused by remember { mutableStateOf(false) }
    val isSayPressed = enabled && sayInteractionSource.collectIsPressedAsState().value
    val chatInputLabel = stringResource(UiComponentsR.string.shell_desktop_nearby_chat_label)
    val sayButtonDescription = stringResource(UiComponentsR.string.shell_desktop_send_nearby_chat_cd)
    val offlinePlaceholder = viewerStringResource("quick_reply_error_offline", "Offline — reconnect to send.")
    val hasCustomFrameModifier = frameModifier != null
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
    val quickChatRadius = look.desktopAdaptation.taskbar.quickChatBorderRadius
    val applyTreatment = !(hasCustomFrameModifier && look.surfaceTreatment == SurfaceTreatment.BEVEL) && !useFrostedGlass
    val sayAquaGelStyle = if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        resolveDesktopChatSayAquaGelStyle(
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled),
        )
    } else {
        null
    }
    val resolvedSubmitFrameModifier = if (
        submitFrameModifier == Modifier &&
        sayAquaGelStyle == null
    ) {
        when {
            look.retroControlBevel.enabled -> Modifier.retroBevelChrome(
                look = look,
                polarity = resolveRetroBevelPolarity(pressed = isSayPressed),
            )

            isSharpBevel -> Modifier.bevel3DFrame( // guardrail-allow-raw-bevel3d: non-retro sharp-bevel fallback
                sunken = isSayPressed,
                doubleBevel = false,
                cornerRadius = 0.dp,
            )

            isRoundedBevel -> Modifier.roundedTactileBevel(
                cornerRadii = SurfaceCornerRadii(
                    topStart = 0.dp,
                    bottomStart = 0.dp,
                    topEnd = quickChatRadius,
                    bottomEnd = quickChatRadius,
                ),
                raised = !isSayPressed,
                drawRim = false,
            )

            else -> Modifier
        }
    } else {
        submitFrameModifier
    }
    val sayPillShape = if (sayAquaGelStyle != null) {
        RoundedCornerShape(sayAquaGelStyle.cornerRadius)
    } else {
        shape
    }
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val resolvedTextColor = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = look.surfaceTreatment,
        containerColor = look.inputContainer,
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        isLight = lp.isLight,
        glassEnabled = glassEnabled,
        preferred = cs.onSurface,
        alternate = cs.onBackground,
        minRatio = look.textFloor,
        frostedAlpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
        frostedRefractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
        paletteOverlayColor = overlayColor,
        paletteOverlayOpacity = overlayOpacity,
        paletteOverlayBlendMode = overlayBlendMode,
    )
    val resolvedPlaceholderColor = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = look.surfaceTreatment,
        containerColor = look.inputContainer,
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        isLight = lp.isLight,
        glassEnabled = glassEnabled,
        preferred = cs.onSurfaceVariant,
        alternate = resolvedTextColor,
        minRatio = look.textFloor,
        frostedAlpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
        frostedRefractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
        paletteOverlayColor = overlayColor,
        paletteOverlayOpacity = overlayOpacity,
        paletteOverlayBlendMode = overlayBlendMode,
    )
    val disabledAlpha = if (look.highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
    } else {
        ThemedControlStateTokens.DISABLED_ALPHA
    }
    val effectiveTextColor = if (enabled) {
        resolvedTextColor
    } else {
        resolvedTextColor.copy(alpha = resolvedTextColor.alpha * disabledAlpha)
    }
    val effectivePlaceholderColor = if (enabled) {
        resolvedPlaceholderColor
    } else {
        resolvedPlaceholderColor.copy(alpha = resolvedPlaceholderColor.alpha * disabledAlpha)
    }

    val effectiveHeight = maxOf(height, DESKTOP_MIN_TARGET_SIZE)
    val density = LocalLinkpointDensity.current
    val leadingTextPadding = LookResolver.resolveDesktopCapsuleBarHorizontalPadding(
        layout = layout,
        basePadding = density.textButtonHorizontalPadding,
        barHeight = effectiveHeight,
        verticalPadding = density.microSpacing,
    )
    val useSplitRetroLayout = look.retroControlBevel.enabled || isSharpBevel
    val surfaceContainerColor = if (useFrostedGlass) {
        look.inputContainer.copy(alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA)
    } else {
        look.inputContainer
    }
    val contentCs = MaterialTheme.colorScheme

    val chatInputField: @Composable (Modifier) -> Unit = { fieldModifier ->
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            interactionSource = inputInteractionSource,
            textStyle = MaterialTheme.typography.labelSmall.copy(color = effectiveTextColor),
            cursorBrush = SolidColor(contentCs.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (enabled) onSubmit() }),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = effectiveHeight)
                        .padding(
                            start = leadingTextPadding,
                            end = density.textButtonHorizontalPadding,
                            top = density.microSpacing,
                            bottom = density.microSpacing,
                        ),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = if (enabled) {
                                viewerStringResource("shell_desktop_nearby_chat_placeholder", "Nearby Chat…")
                            } else {
                                offlinePlaceholder
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = effectivePlaceholderColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
            modifier = fieldModifier
                .defaultMinSize(minWidth = DESKTOP_MIN_TARGET_SIZE, minHeight = effectiveHeight)
                .fillMaxHeight()
                .themedInteractiveState(
                    interactionSource = inputInteractionSource,
                    enabled = enabled,
                    shape = shape,
                    pointerIcon = PointerIcon.Text,
                    drawBorder = false,
                )
                .semantics {
                    contentDescription = chatInputLabel
                }
                .autoWorldTextInputFocus()
                .onFocusChanged { focusState ->
                    val lostFocusWhileDisabled = wasInputFocused && !focusState.isFocused && !enabled
                    wasInputFocused = focusState.isFocused
                    onFocusChanged(focusState.isFocused)
                    if (lostFocusWhileDisabled) {
                        onReturnFocusToViewport()
                    }
                }
                .onPreviewKeyEvent { keyEvent ->
                    when {
                        enabled && handleInlineTextFieldEnterKeyEvent(
                            keyEvent = keyEvent,
                            singleLine = true,
                            onSubmit = {
                                submitSound?.let { performUiAudio(it) }
                                onSubmit()
                            },
                        ) -> true

                        keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape -> {
                            focusManager.clearFocus(force = true)
                            onReturnFocusToViewport()
                            true
                        }

                        else -> false
                    }
                }
                .testTag("desktop_taskbar_chat_input"),
        )
    }

    val saySubmitButton: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = DESKTOP_MIN_TARGET_SIZE, minHeight = effectiveHeight)
                .fillMaxHeight()
                .then(
                    when {
                        !enabled ->
                            Modifier
                                .clip(sayPillShape)
                                .background(stateTokens.buttonPrimaryDisabledContainerColor)

                        sayAquaGelStyle != null ->
                            Modifier
                                .clip(sayPillShape)
                                .macAquaGel(
                                    base = sayAquaGelStyle.base,
                                    highlight = sayAquaGelStyle.highlight,
                                    cornerRadius = sayAquaGelStyle.cornerRadius,
                                )

                        else -> Modifier.background(contentCs.primary)
                    },
                )
                .linkpointFocusRingIndicator(interactionSource = sayInteractionSource, shape = sayPillShape)
                .then(resolvedSubmitFrameModifier)
                .semantics {
                    contentDescription = sayButtonDescription
                }
                .themedInteractiveState(
                    interactionSource = sayInteractionSource,
                    enabled = enabled,
                    shape = sayPillShape,
                    pointerIcon = PointerIcon.Hand,
                    drawBorder = sayAquaGelStyle == null &&
                        submitFrameModifier == Modifier &&
                        !look.retroControlBevel.enabled &&
                        !isSharpBevel &&
                        !isRoundedBevel,
                )
                .audioClickable(
                    interactionSource = sayInteractionSource,
                    indication = ripple(),
                    enabled = enabled,
                    role = Role.Button,
                    sound = submitSound,
                    onClick = onSubmit,
                )
                .padding(
                    horizontal = LocalLinkpointDensity.current.listSpacing,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                )
                .testTag("desktop_taskbar_chat_say"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(UiComponentsR.string.shell_desktop_say_button),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (enabled) {
                    sayAquaGelStyle?.contentColor ?: contentCs.onPrimary
                } else {
                    stateTokens.buttonPrimaryDisabledContentColor
                },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (useSplitRetroLayout) {
        Row(
            modifier = modifier
                .widthIn(min = minWidth, max = maxWidth)
                .heightIn(min = effectiveHeight)
                .height(IntrinsicSize.Min)
                .testTag("desktop_taskbar_chat_form"),
            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSurface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = effectiveHeight)
                    .fillMaxHeight()
                    // Only the actual text field observes the input hover/press state; the well keeps focus feedback.
                    .linkpointFocusRingIndicator(interactionSource = inputInteractionSource, shape = shape)
                    .then(frameModifier ?: Modifier)
                    .testTag("desktop_taskbar_chat_input_well"),
                role = ThemedSurfaceRole.BADGE,
                shape = shape,
                containerColor = surfaceContainerColor,
                contentColor = effectiveTextColor,
                useDefaultBorder = !hasCustomFrameModifier && !isSharpBevel,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                applySurfaceTreatment = applyTreatment,
                bevelRaised = false,
                enabled = enabled,
            ) {
                chatInputField(Modifier.fillMaxWidth())
            }
            saySubmitButton()
        }
    } else {
        ThemedSurface(
            modifier = modifier
                .widthIn(min = minWidth, max = maxWidth)
                .heightIn(min = effectiveHeight)
                .height(IntrinsicSize.Min)
                // Only the actual text field observes the input hover/press state; the form keeps focus feedback.
                .linkpointFocusRingIndicator(interactionSource = inputInteractionSource, shape = shape)
                .then(frameModifier ?: Modifier)
                .testTag("desktop_taskbar_chat_form"),
            role = ThemedSurfaceRole.BADGE,
            shape = shape,
            containerColor = surfaceContainerColor,
            contentColor = effectiveTextColor,
            useDefaultBorder = !hasCustomFrameModifier && !isSharpBevel,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            applySurfaceTreatment = applyTreatment,
            bevelRaised = false,
            enabled = enabled,
        ) {
            Row(
                modifier = Modifier.height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                chatInputField(Modifier.weight(1f))
                saySubmitButton()
            }
        }
    }
}

/**
 * Resolves the border for [DesktopMenuBarTrigger] from [look].
 * Omits the flat border when a custom [hasCustomFrameModifier] (such as Win95 3D bevels) is
 * supplied, under sharp retro [SurfaceTreatment.BEVEL] packs, when the trigger is idle-transparent,
 * or under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`, where [ResolvedLook.panelBorder]
 * is `null`). Otherwise returns a [ResolvedLook.borderStroke] using [expandedColor] when
 * [expanded] or [idleColor] when collapsed.
 */
fun resolveDesktopMenuBarTriggerBorder(
    look: ResolvedLook,
    expanded: Boolean,
    expandedColor: Color,
    idleColor: Color,
    hasCustomFrameModifier: Boolean = false,
    isSharpBevel: Boolean = LookResolver.isSharpBevel(look),
    isIdleTransparent: Boolean = false,
): BorderStroke? = when {
    hasCustomFrameModifier ||
        isSharpBevel ||
        isIdleTransparent ||
        (look.look.card == CardStyle.TONAL && look.panelBorder == null) -> null

    expanded -> look.borderStroke(expandedColor, width = look.controlBorderWidth)

    else -> look.borderStroke(idleColor, width = look.controlBorderWidth)
}

/**
 * Resolves the border for [DesktopInlineChatInput] from [look].
 * Omits the flat border when a custom [hasCustomFrameModifier] is supplied, under sharp retro
 * [SurfaceTreatment.BEVEL] packs, or under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`,
 * where [ResolvedLook.panelBorder] is `null`, relying on the filled [ResolvedLook.inputContainer]
 * and keyboard focus ring). Otherwise preserves [ResolvedLook.borderStroke] with [outlineColor].
 */
fun resolveDesktopInlineChatInputBorder(
    look: ResolvedLook,
    outlineColor: Color,
    hasCustomFrameModifier: Boolean = false,
    isSharpBevel: Boolean = LookResolver.isSharpBevel(look),
): BorderStroke? = if (
    hasCustomFrameModifier ||
    isSharpBevel ||
    (look.look.card == CardStyle.TONAL && look.panelBorder == null)
) {
    null
} else {
    look.borderStroke(outlineColor)
}

/**
 * Resolves the border width for desktop taskbar pills and toggle/dock buttons from [look].
 * Borderless [CardStyle.TONAL] layouts (`M3_EXPRESSIVE`, where [ResolvedLook.panelBorder] is
 * `null`) return `0.dp` so taskbar controls stay borderless and rely on tonal container fills,
 * focus dots, check indicators, and keyboard focus rings. Sharp [CardStyle.BOX] and
 * [CardStyle.FLAT] layouts (such as Brutalist, Terminal, and Metro) keep their canonical
 * [ResolvedLook.controlBorderWidth] (`1.dp`) across both active and inactive states, while other
 * layouts emphasize active controls with a thicker `2.dp` border.
 */
fun resolveDesktopTaskbarControlBorderWidth(
    look: ResolvedLook,
    isActive: Boolean,
): Dp {
    if (look.look.card == CardStyle.TONAL && look.panelBorder == null) {
        return 0.dp
    }
    val isSharpFlatOrBox = (look.look.card == CardStyle.BOX || look.look.card == CardStyle.FLAT) &&
        look.cornerProfile == CornerProfile.SHARP
    return when {
        isSharpFlatOrBox -> look.controlBorderWidth
        isActive -> maxOf(2.dp, look.controlBorderWidth)
        else -> look.controlBorderWidth
    }
}

/**
 * Resolves the leading focus indicator shape for [DesktopTaskbarWindowPill] from [look].
 * [CardStyle.CHAMFER] layouts use [CutCornerShape] (`2.dp`);
 * sharp [CardStyle.BOX], [CardStyle.FLAT], [CardStyle.BEVEL], and [CardStyle.RULE] layouts (such
 * as Brutalist, Terminal, Metro, Win95, and Art Deco) use [RectangleShape] to preserve their 0dp
 * sharp grid; sharp [CardStyle.QUIET] layouts (Press) use [RoundedCornerShape] (`2.dp`) to match
 * their micro-radius controls; other layouts use [CircleShape].
 */
fun resolveDesktopTaskbarFocusIndicatorShape(look: ResolvedLook): Shape = LookResolver.desktopTaskbarFocusIndicatorShapeFor(look)

/**
 * Pure, JVM-testable resolver for the Mac OS Aqua desktop taskbar SAY pill button.
 * Delegates to [resolveMacAquaGelStyle] using [policy] so highlight alpha is attenuated against
 * [macAquaGelSpecularPeak] to maintain [MacAquaAccessibilityPolicy.textFloor] label contrast.
 */
fun resolveDesktopChatSayAquaGelStyle(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaGelStyle = resolveMacAquaGelStyle(
    containerColor = colorScheme.primary,
    primary = colorScheme.primary,
    scrim = colorScheme.scrim,
    specularHighlight = specularHighlight,
    foreground = colorScheme.onPrimary,
    alternateForeground = colorScheme.onSurface,
    minContrastRatio = policy.textFloor,
    cornerRadius = 999.dp,
    allowSpecular = policy.allowGelSpecular,
)

data class MacAquaControlGelColors(
    val base: Color,
    val highlight: Color,
    val contentColor: Color,
)

/**
 * Pure, JVM-testable resolver for Mac OS Aqua liquid-gel active taskbar controls.
 * Delegates to [resolveMacAquaGelStyle] using [policy] so light containers are grounded and
 * specular highlight alpha is attenuated against [macAquaGelSpecularPeak] to guarantee
 * [MacAquaAccessibilityPolicy.textFloor] contrast for label and indicator content.
 */
fun resolveMacAquaControlGelColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaControlGelColors {
    val gel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primaryContainer,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = colorScheme.onPrimaryContainer,
        alternateForeground = colorScheme.onPrimary,
        minContrastRatio = policy.textFloor,
        cornerRadius = 999.dp,
        allowSpecular = policy.allowGelSpecular,
    )
    return MacAquaControlGelColors(
        base = gel.base,
        highlight = gel.highlight,
        contentColor = requireNotNull(gel.contentColor),
    )
}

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
): DesktopTaskbarControlChromeColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val preferred = when {
        isActive -> colorScheme.primary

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
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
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
        useFrostedGlass -> basePillColor.copy(alpha = frostedAlpha)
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
                        cornerRadius = 999.dp,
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
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        applySurfaceTreatment = applyTreatment,
        bevelRaised = rememberBevelRaised(
            look = look,
            interactionSource = interactionSource,
            selectedOrActive = isFocused,
        ),
    ) {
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
                    activeColor = pillContentColor,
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
                        fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Normal,
                        color = pillContentColor,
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
                                .background(pillContentColor),
                        )
                    }

                    isMinimized -> {
                        Icon(
                            imageVector = LinkpointIcons.Action.Decrease,
                            contentDescription = null,
                            tint = pillContentColor,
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
                    fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Normal,
                    color = pillContentColor,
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
    val compactGap = (look.densityTokens.listSpacing / 2).coerceAtLeast(2.dp)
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
        useFrostedGlass -> baseContainerColor.copy(alpha = frostedAlpha)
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
                        cornerRadius = 999.dp,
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
            horizontalArrangement = Arrangement.spacedBy(compactGap, Alignment.CenterHorizontally),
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
