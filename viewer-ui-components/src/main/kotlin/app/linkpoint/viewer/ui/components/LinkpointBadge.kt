package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Pure formatting helper for unread badge counters (`null` when `<= 0`, `"99+"` above 99). */
fun formatBadgeCount(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

@Immutable
internal data class ResolvedLinkpointBadgeStyle(
    val containerColor: Color,
    val contentColor: Color,
    val shape: Shape,
    val border: BorderStroke?,
)

internal fun resolveLinkpointBadgeStyle(
    extra: LinkpointColors,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highContrast: Boolean,
    hostBackdropColor: Color? = null,
): ResolvedLinkpointBadgeStyle {
    val effectiveHighContrast = highContrast || look.highContrast
    val containerColor = extra.badge
    val textFloor = maxOf(look.textFloor, ColorContrast.textFloor(effectiveHighContrast))
    val contentColor = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
        ColorContrast.bestOnGlossedColor(
            base = containerColor,
            highlight = glossHighlight,
            preferred = extra.onBadge,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = extra.onBadge,
            bg = containerColor,
            minRatio = textFloor,
        )
    }
    val border = if (effectiveHighContrast) {
        val chromeFloor = maxOf(look.chromeFloor, ColorContrast.chromeFloor(true))
        val borderBackgrounds = buildList {
            add(containerColor)
            hostBackdropColor
                ?.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
                ?.let { bg ->
                    add(if (bg.alpha < 1f) ColorContrast.compositeOver(bg, colorScheme.surface) else bg.copy(alpha = 1f))
                }
            addAll(look.cardContrastBackdrops)
            add(colorScheme.surface)
        }.distinct()
        val combinedBorderColor = ColorContrast.resolveInteractiveBorderColor(
            borderColor = look.controlBorder,
            backgrounds = borderBackgrounds,
            minRatio = chromeFloor,
            clampOpaque = true,
        )
        val hcBorderColor = if (ColorContrast.compositedContrastRatio(combinedBorderColor, containerColor) < chromeFloor) {
            ColorContrast.resolveInteractiveBorderColor(
                borderColor = look.controlBorder,
                backgrounds = listOf(containerColor),
                minRatio = chromeFloor,
                clampOpaque = true,
            )
        } else {
            combinedBorderColor
        }
        look.borderStroke(
            color = hcBorderColor,
            width = look.controlBorderWidth,
            enforceContrast = false,
        )
    } else {
        look.cardBorder
    }
    return ResolvedLinkpointBadgeStyle(
        containerColor = containerColor,
        contentColor = contentColor,
        shape = look.badgeShape,
        border = border,
    )
}

/**
 * Theme-aware, WCAG-contrast-checked unread counter badge routed through
 * [ThemedSurface] (`role = [ThemedSurfaceRole.BADGE]`) using [LocalLinkpoint.current.badge] /
 * [LocalLinkpoint.current.onBadge], [LocalLinkpointLook.current.badgeShape],
 * [LocalLinkpointLook.current.cardBorder] (or [LocalLinkpointLook.current.controlBorderWidth]
 * framing in High Contrast), and [scaledAvatarSize] across all 21 `NavChrome` layout packs.
 */
@Composable
fun LinkpointBadge(
    count: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tag: String? = null,
    includeSemantics: Boolean = true,
) {
    val label = formatBadgeCount(count) ?: return
    val extra = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val hostBackdropColor = LocalThemedSurfaceBackdropColor.current
    val cs = MaterialTheme.colorScheme
    val style = resolveLinkpointBadgeStyle(
        extra = extra,
        look = look,
        colorScheme = cs,
        highContrast = highContrast,
        hostBackdropColor = hostBackdropColor,
    )
    val minSize = scaledAvatarSize(18.dp)
    val badgeModifier = if (includeSemantics) {
        val cd = contentDescription ?: pluralStringResource(UiComponentsR.plurals.shell_badge_unread_cd, count, count)
        val baseModifier = modifier
            .defaultMinSize(minWidth = minSize, minHeight = minSize)
            .semantics(mergeDescendants = true) {
                this.contentDescription = cd
            }
        if (tag != null) baseModifier.testTag(tag) else baseModifier
    } else {
        modifier
            .defaultMinSize(minWidth = minSize, minHeight = minSize)
            .clearAndSetSemantics {
                if (tag != null) {
                    testTag = tag
                }
            }
    }
    ThemedSurface(
        modifier = badgeModifier,
        role = ThemedSurfaceRole.BADGE,
        shape = style.shape,
        containerColor = style.containerColor,
        contentColor = style.contentColor,
        border = style.border,
        useDefaultBorder = true,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = density.hudChipHorizontalPadding, vertical = 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = style.contentColor,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
