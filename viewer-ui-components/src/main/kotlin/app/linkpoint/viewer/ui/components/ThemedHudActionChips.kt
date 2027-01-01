package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import app.linkpoint.viewer.data.HudOverlayLayoutSettings

/**
 * Shared stateless one-shot HUD action chip omitting `selected` and `checked` state.
 *
 * Delegates directly to [ThemedHudChip] with `selected = null`, `checked = null`, and
 * `role = Role.Button` so TalkBack announces a stateless button without a spurious
 * "not selected" state while preserving HUD styling, long-click menus, and custom
 * `stateDescription` notices (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun ThemedHudActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    recessed: Boolean = false,
    allowHairlineTab: Boolean = true,
    showLabel: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    ThemedHudChip(
        label = label,
        onClick = onClick,
        modifier = modifier,
        icon = icon,
        active = active,
        accent = accent,
        role = Role.Button,
        selected = null,
        checked = null,
        enabled = enabled,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        playInteractionSound = playInteractionSound,
        shape = shape,
        recessed = recessed,
        allowHairlineTab = allowHairlineTab,
        showLabel = showLabel,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel,
        scale = scale,
        trailingContent = trailingContent,
    )
}
