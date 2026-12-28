package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.requiresOpaqueChrome
import app.linkpoint.viewer.theme.subtleContainerTint

@Immutable
internal data class ThemedInlineStatusBannerColors(
    val containerColor: Color,
    val borderColor: Color,
    val contentColor: Color,
)

internal fun resolveThemedInlineStatusBannerColors(
    tone: StatusBadgeTone,
    cs: ColorScheme,
    lp: LinkpointColors,
    highContrast: Boolean = false,
    opaqueChrome: Boolean = false,
): ThemedInlineStatusBannerColors = when (tone) {
    StatusBadgeTone.ERROR -> ThemedInlineStatusBannerColors(
        containerColor = cs.subtleContainerTint(
            ContainerTone.ERROR,
            highContrast = highContrast,
            opaqueChrome = opaqueChrome,
        ),
        borderColor = cs.error,
        contentColor = cs.error,
    )

    StatusBadgeTone.WARNING -> ThemedInlineStatusBannerColors(
        containerColor = cs.surfaceContainerLow,
        borderColor = lp.warn,
        contentColor = cs.onSurface,
    )

    StatusBadgeTone.POSITIVE -> ThemedInlineStatusBannerColors(
        containerColor = cs.surfaceContainerLow,
        borderColor = lp.ok,
        contentColor = cs.onSurface,
    )

    StatusBadgeTone.PRIMARY -> ThemedInlineStatusBannerColors(
        containerColor = cs.subtleContainerTint(
            ContainerTone.PRIMARY,
            highContrast = highContrast,
            opaqueChrome = opaqueChrome,
        ),
        borderColor = cs.primary,
        contentColor = cs.primary,
    )

    StatusBadgeTone.NEUTRAL -> ThemedInlineStatusBannerColors(
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        contentColor = cs.onSurfaceVariant,
    )
}

@Immutable
internal data class ThemedInlineStatusBannerStyle(
    val role: ThemedSurfaceRole,
    val shape: Shape,
    val containerColor: Color,
    val borderColor: Color?,
    val contentColor: Color,
    val iconTint: Color,
)

internal fun resolveThemedInlineStatusBannerStyle(
    tone: StatusBadgeTone,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    linkpointColors: LinkpointColors,
): ThemedInlineStatusBannerStyle {
    val colors = resolveThemedInlineStatusBannerColors(
        tone = tone,
        cs = colorScheme,
        lp = linkpointColors,
        highContrast = look.highContrast,
        opaqueChrome = look.requiresOpaqueChrome(),
    )
    val iconTint = when (tone) {
        StatusBadgeTone.WARNING -> linkpointColors.warn
        StatusBadgeTone.POSITIVE -> linkpointColors.ok
        else -> colors.contentColor
    }
    val isRuleCard = look.look.card == CardStyle.RULE
    val borderColor = if (look.look.card == CardStyle.TONAL && !look.highContrast) null else colors.borderColor
    return ThemedInlineStatusBannerStyle(
        role = if (isRuleCard) ThemedSurfaceRole.CARD else ThemedSurfaceRole.TILE,
        shape = if (isRuleCard) look.cardShape else look.tileShape,
        containerColor = colors.containerColor,
        borderColor = borderColor,
        contentColor = colors.contentColor,
        iconTint = iconTint,
    )
}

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
    icon: ImageVector? = LinkpointIcons.Status.BadgeAlert,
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
    val bannerStyle = resolveThemedInlineStatusBannerStyle(
        tone = tone,
        look = look,
        colorScheme = cs,
        linkpointColors = lp,
    )
    val verticalPad = if (trailingAction != null && bottomAction == null) 6.dp else 10.dp
    val liveRegionModifier = when (liveRegionMode) {
        LiveRegionMode.Assertive -> Modifier.linkpointAssertiveAlert(mergeDescendants = true)
        else -> Modifier.linkpointPoliteStatus(mergeDescendants = true)
    }

    ThemedSurface(
        role = bannerStyle.role,
        shape = bannerStyle.shape,
        containerColor = bannerStyle.containerColor,
        borderColor = bannerStyle.borderColor,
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
                        tint = bannerStyle.iconTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = message,
                    style = textStyle,
                    color = bannerStyle.contentColor,
                    modifier = Modifier.weight(1f),
                )
                trailingAction?.invoke()
            }
            bottomAction?.invoke()
        }
    }
}
