package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFrostedCompositeEnvelope
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Shared 48dp Undo and Redo icon buttons for [ThemedToolPanel] `headerActions` across
 * Avatar Poser Studio, Body Shape Studio, and Build Studio.
 */
@Composable
fun ThemedUndoRedoHeaderActions(
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    undoTestTag: String,
    redoTestTag: String,
    modifier: Modifier = Modifier,
    undoContentDescription: String = viewerStringResource(ViewerHostStringKey.SHELL_UNDO_ACTION),
    redoContentDescription: String = viewerStringResource(ViewerHostStringKey.SHELL_REDO_ACTION),
) {
    val performHaptic = rememberHapticPerformer()
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedIconButton(
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                onUndo()
            },
            enabled = canUndo,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .testTag(undoTestTag),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Undo,
                contentDescription = undoContentDescription,
            )
        }
        ThemedIconButton(
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                onRedo()
            },
            enabled = canRedo,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .testTag(redoTestTag),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Refresh,
                contentDescription = redoContentDescription,
            )
        }
    }
}

/**
 * Accessible >= 48.dp icon button whose `contentDescription` starts with [actionLabel] followed by
 * [entityName] so repeated row icons are uniquely identified by TalkBack and Voice Access
 * (WCAG 2.2 SC 2.4.6, 2.5.3).
 */
@Composable
fun ThemedEntityIconButton(
    icon: ImageVector,
    actionLabel: String,
    entityName: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalContentColor.current,
    iconSize: Dp = 20.dp,
    fallbackEntity: String = "",
    playInteractionSound: Boolean = true,
) {
    val spokenLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        action = actionLabel,
        entity = entityName,
        fallbackEntity = fallbackEntity,
    )
    ThemedIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(
            minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
            minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
        ),
        playInteractionSound = playInteractionSound,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = spokenLabel,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Accessible >= 48.dp text/action button whose accessible name starts with the exact visible
 * [actionLabel] followed by [entityName] (WCAG 2.2 SC 2.4.6, 2.5.3).
 */
@Composable
fun ThemedEntityActionButton(
    actionLabel: String,
    entityName: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: EntityActionButtonStyle = EntityActionButtonStyle.OUTLINED,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    fallbackEntity: String = "",
    playInteractionSound: Boolean = true,
) {
    val spokenLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        action = actionLabel,
        entity = entityName,
        fallbackEntity = fallbackEntity,
    )
    var labelLayoutResult by remember(actionLabel) { mutableStateOf<TextLayoutResult?>(null) }
    val buttonModifier = modifier
        .defaultMinSize(
            minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
            minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
        )
        .semantics(mergeDescendants = true) {
            contentDescription = spokenLabel
            labelLayoutResult?.let { result ->
                this[SemanticsActions.GetTextLayoutResult] = AccessibilityAction(null) { layouts ->
                    layouts.add(result)
                    true
                }
            }
        }
    val buttonContent: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
        }
        Text(
            text = actionLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { labelLayoutResult = it },
            // The merged button semantics already carry the entity-scoped
            // contentDescription; keep TalkBack from speaking the label twice.
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
    val variant = when (style) {
        EntityActionButtonStyle.FILLED -> ThemedButtonVariant.PRIMARY
        EntityActionButtonStyle.TONAL -> ThemedButtonVariant.TONAL
        EntityActionButtonStyle.OUTLINED -> ThemedButtonVariant.OUTLINED
        EntityActionButtonStyle.TEXT -> ThemedButtonVariant.TEXT
    }
    ThemedButton(
        onClick = onClick,
        modifier = buttonModifier,
        variant = variant,
        enabled = enabled,
        colors = colors,
        contentPadding = contentPadding,
        playInteractionSound = playInteractionSound,
        content = buttonContent,
    )
}

/**
 * Accessible >= 48.dp entity-qualified [ThemedChip] with a non-color check indicator when selected
 * and an accessible name starting with [label] followed by [entityName] (WCAG 2.2 SC 1.4.1, 2.4.6, 2.5.3).
 */
@Composable
fun ThemedEntityFilterChip(
    label: String,
    entityName: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showSelectedCheck: Boolean = true,
    fallbackEntity: String = "",
) {
    val spokenLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        action = label,
        entity = entityName,
        fallbackEntity = fallbackEntity,
    )
    ThemedChip(
        onClick = onClick,
        label = {
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .semantics(mergeDescendants = true) {
                contentDescription = spokenLabel
            },
        selected = selected,
        enabled = enabled,
        leadingIcon = if (selected && showSelectedCheck) {
            {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            null
        },
    )
}

internal fun resolveThemedStatusBadgeColors(
    tone: StatusBadgeTone,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    ok: Color,
    warn: Color,
    surface: Color = colorScheme.surface,
    blendFraction: Float? = null,
    highContrast: Boolean = look.highContrast,
    backgroundEnvelope: List<Color> = emptyList(),
): StatusBadgeColors = AccessibleControlsDefaults.resolveStatusBadgeColors(
    tone = tone,
    surface = surface,
    surfaceVariant = colorScheme.surfaceVariant,
    onSurface = colorScheme.onSurface,
    onSurfaceVariant = colorScheme.onSurfaceVariant,
    primary = colorScheme.primary,
    error = colorScheme.error,
    ok = ok,
    warn = warn,
    outlineVariant = look.wireframeInactiveBorderColor(colorScheme),
    blendFraction = blendFraction,
    brutalist = look.usesWireframeChromePolicy,
    highContrast = highContrast || look.highContrast,
    backgroundEnvelope = backgroundEnvelope,
)

/**
 * Non-color status pill combining a contrast-verified border, optional icon, text label, and
 * programmatic `stateDescription` semantics (WCAG 2.2 SC 1.4.1, 4.1.2, G14, G182, G207).
 */
@Composable
fun ThemedStatusBadge(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: StatusBadgeTone = StatusBadgeTone.NEUTRAL,
    stateDescriptionText: String? = null,
    surface: Color = MaterialTheme.colorScheme.surface,
    blendFraction: Float? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val backgroundEnvelope = LocalFrostedCompositeEnvelope.current
    val colors = resolveThemedStatusBadgeColors(
        tone = tone,
        look = look,
        colorScheme = cs,
        ok = lp.ok,
        warn = lp.warn,
        surface = surface,
        blendFraction = blendFraction,
        highContrast = highContrast,
        backgroundEnvelope = backgroundEnvelope,
    )
    ThemedSurface(
        modifier = modifier.semantics(
            mergeDescendants = true,
            properties = AccessibleControlsDefaults.buildStatusSemantics(
                label = label,
                state = stateDescriptionText ?: label,
            ),
        ),
        role = ThemedSurfaceRole.BADGE,
        containerColor = colors.containerColor,
        borderColor = colors.borderColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.iconTint,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun resolveThemedStatusCardColors(
    tone: StatusBadgeTone,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    ok: Color,
    warn: Color,
    parentSurface: Color = colorScheme.surfaceContainerHigh,
    blendFraction: Float? = null,
    rawTitleAccent: Color? = null,
    highContrast: Boolean = look.highContrast,
    backgroundEnvelope: List<Color> = emptyList(),
): StatusCardColors = AccessibleControlsDefaults.resolveStatusCardColors(
    tone = tone,
    parentSurface = parentSurface,
    surfaceVariant = colorScheme.surfaceVariant,
    onSurface = colorScheme.onSurface,
    onSurfaceVariant = colorScheme.onSurfaceVariant,
    primary = colorScheme.primary,
    error = colorScheme.error,
    ok = ok,
    warn = warn,
    outlineVariant = look.wireframeInactiveBorderColor(colorScheme),
    blendFraction = blendFraction,
    rawTitleAccent = rawTitleAccent,
    brutalist = look.usesWireframeChromePolicy,
    highContrast = highContrast || look.highContrast,
    backgroundEnvelope = backgroundEnvelope,
)

/**
 * Shared contrast-calibrated status card and inline banner surface built on
 * [AccessibleControlsDefaults.resolveStatusCardColors] and [ThemedSurface].
 *
 * Preserves visual theme identity across all layout packs by routing container framing,
 * surface treatments, and border strokes through [ThemedSurface] and [LocalLinkpointLook],
 * while providing WCAG 2.1 AA calibrated [StatusCardColors] (`>= 4.5:1` text, `>= 3.0:1`
 * icon and border) to [content].
 */
@Composable
fun ThemedStatusCard(
    tone: StatusBadgeTone,
    modifier: Modifier = Modifier,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    shape: Shape? = null,
    parentSurface: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    blendFraction: Float? = null,
    rawTitleAccent: Color? = null,
    borderWidth: Dp? = null,
    content: @Composable (StatusCardColors) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val backgroundEnvelope = LocalFrostedCompositeEnvelope.current
    val colors = resolveThemedStatusCardColors(
        tone = tone,
        look = look,
        colorScheme = cs,
        ok = lp.ok,
        warn = lp.warn,
        parentSurface = parentSurface,
        blendFraction = blendFraction,
        rawTitleAccent = rawTitleAccent,
        highContrast = highContrast,
        backgroundEnvelope = backgroundEnvelope,
    )
    val borderStroke = borderWidth?.let { width ->
        look.borderStroke(color = colors.borderColor, width = width)
    }
    ThemedSurface(
        modifier = modifier,
        role = role,
        shape = shape,
        containerColor = colors.containerColor,
        contentColor = colors.primaryTextColor,
        border = borderStroke,
        borderColor = if (borderStroke == null) colors.borderColor else null,
    ) {
        content(colors)
    }
}
