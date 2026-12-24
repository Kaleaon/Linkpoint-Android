package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.subtleContainerTint

/**
 * Shared theme-aware inline status banner applying [Modifier.linkpointAssertiveAlert]
 * (`LiveRegionMode.Assertive`, default when [tone] is [StatusBadgeTone.ERROR]) or
 * [Modifier.linkpointPoliteStatus] (`LiveRegionMode.Polite`, default for non-error tones) per
 * WCAG 2.2 SC 4.1.3 & SC 3.3.1 (Techniques ARIA19 & ARIA22), with optional [trailingAction]
 * (for inline refresh buttons) and [bottomAction] (for full-width retry or override buttons) slots.
 */
@Composable
fun ThemedInlineStatusBanner(
    message: String,
    modifier: Modifier = Modifier,
    tone: StatusBadgeTone = StatusBadgeTone.ERROR,
    icon: ImageVector? = Icons.Filled.ErrorOutline,
    textStyle: TextStyle = MaterialTheme.typography.bodySmall,
    liveRegionMode: LiveRegionMode = if (tone == StatusBadgeTone.ERROR) {
        LiveRegionMode.Assertive
    } else {
        LiveRegionMode.Polite
    },
    trailingAction: (@Composable () -> Unit)? = null,
    bottomAction: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val (containerColor, borderColor, contentColor) = when (tone) {
        StatusBadgeTone.ERROR -> Triple(
            cs.subtleContainerTint(ContainerTone.ERROR),
            cs.error.copy(alpha = 0.6f),
            cs.error,
        )

        StatusBadgeTone.WARNING -> Triple(
            cs.surfaceContainerLow,
            lp.warn.copy(alpha = 0.7f),
            cs.onSurface,
        )

        StatusBadgeTone.POSITIVE -> Triple(
            cs.surfaceContainerLow,
            lp.ok.copy(alpha = 0.7f),
            cs.onSurface,
        )

        StatusBadgeTone.PRIMARY -> Triple(
            cs.subtleContainerTint(ContainerTone.PRIMARY),
            cs.primary.copy(alpha = 0.5f),
            cs.primary,
        )

        StatusBadgeTone.NEUTRAL -> Triple(
            cs.surfaceContainerLow,
            cs.outlineVariant.copy(alpha = 0.7f),
            cs.onSurfaceVariant,
        )
    }
    val iconTint = when (tone) {
        StatusBadgeTone.WARNING -> lp.warn
        StatusBadgeTone.POSITIVE -> lp.ok
        else -> contentColor
    }
    val verticalPad = if (trailingAction != null && bottomAction == null) 6.dp else 10.dp
    val liveRegionModifier = when (liveRegionMode) {
        LiveRegionMode.Assertive -> Modifier.linkpointAssertiveAlert(mergeDescendants = true)
        else -> Modifier.linkpointPoliteStatus(mergeDescendants = true)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = look.tileShape,
        containerColor = containerColor,
        borderColor = borderColor,
        modifier = modifier
            .fillMaxWidth()
            .then(liveRegionModifier),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = look.densityTokens.screenPadding, vertical = verticalPad),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = message,
                    style = textStyle,
                    color = contentColor,
                    modifier = Modifier.weight(1f),
                )
                trailingAction?.invoke()
            }
            bottomAction?.invoke()
        }
    }
}
