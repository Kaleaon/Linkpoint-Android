package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.DesktopTextTransform
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight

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
                color = LocalContentColor.current,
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
    active: Boolean = false,
    enabled: Boolean = true,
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
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val useRetroBevel = look.retroControlBevel.enabled
    val useSkeuomorphBevel = look.usesSkeuomorphTactileBevel() && !highContrast
    val interactionSource = remember { MutableInteractionSource() }
    val bevelPolarity = rememberRetroBevelPolarity(
        look = look,
        interactionSource = interactionSource,
        selectedOrChecked = active,
    )
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = DESKTOP_MIN_TARGET_SIZE, minHeight = DESKTOP_MIN_TARGET_SIZE)
            .clip(shape)
            .then(
                if (useRetroBevel || useSkeuomorphBevel) {
                    Modifier.background(cs.surface)
                } else {
                    Modifier
                },
            )
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = enabled,
                shape = shape,
                pointerIcon = PointerIcon.Hand,
                drawBorder = look.shouldDrawInteractiveBorder(),
            )
            .linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)
            .then(
                if (useRetroBevel) {
                    Modifier.retroBevelChrome(look = look, polarity = bevelPolarity)
                } else {
                    Modifier
                },
            )
            .desktopSkeuomorphTactileBevelChrome(
                look = look,
                interactionSource = interactionSource,
                shape = shape,
                selectedOrActive = active,
                enabled = enabled,
                clipToShape = false,
                highContrast = highContrast,
            )
            .audioClickable(
                interactionSource = interactionSource,
                indication = if (useRetroBevel) null else ripple(),
                enabled = enabled,
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
        content = content,
    )
}
