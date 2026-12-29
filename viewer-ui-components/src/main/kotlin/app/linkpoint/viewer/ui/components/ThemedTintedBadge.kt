package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveTintedSurfaceText

/**
 * Reusable contrast-verified tinted status badge built on [ThemedSurface] (`role =
 * [ThemedSurfaceRole.BADGE]`) and [resolveTintedSurfaceText].
 *
 * Supports Material color roles (`primary`, `secondary`, `tertiary`, `error`, `onSurfaceVariant`),
 * [app.linkpoint.viewer.theme.LinkpointColors.ok] / `warn`, neutral tones, and arbitrary user ARGB
 * swatches while guaranteeing >= `4.5:1` text contrast in AA mode and >= `7.0:1` in High-Contrast
 * mode across all 64 canonical palettes and 21 layout packs.
 */
@Composable
fun ThemedTintedBadge(
    text: String,
    tintColor: Color,
    modifier: Modifier = Modifier,
    tintAlpha: Float = 0.15f,
    preferredContentColor: Color = tintColor,
    preferredSecondaryContentColor: Color = preferredContentColor,
    shape: Shape? = null,
    showBorder: Boolean = false,
    preferredBorderColor: Color? = if (showBorder) tintColor else null,
    useDefaultBorder: Boolean = showBorder,
    textStyle: TextStyle = MaterialTheme.typography.labelSmall,
    fontWeight: FontWeight? = null,
    maxLines: Int = 1,
    softWrap: Boolean = true,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    horizontalPadding: Dp? = null,
    verticalPadding: Dp = 2.dp,
    extraBackdrops: List<Color> = emptyList(),
    leadingContent: (@Composable (contentColor: Color) -> Unit)? = null,
    trailingContent: (@Composable (secondaryContentColor: Color) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val isBrutalist = look.chromeProfile == ChromeProfile.BRUTALIST
    val effectivePreferredBorderColor = if (isBrutalist) {
        preferredBorderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
            ?: tintColor.takeIf { it != Color.Transparent && it != Color.Unspecified }
            ?: cs.outlineVariant
    } else {
        preferredBorderColor
    }
    val effectiveUseDefaultBorder = if (isBrutalist) true else useDefaultBorder
    val effectiveShape = if (isBrutalist) look.badgeShape else shape
    val resolved = cs.resolveTintedSurfaceText(
        look = look,
        tintColor = tintColor,
        tintAlpha = tintAlpha,
        preferredContentColor = preferredContentColor,
        preferredSecondaryContentColor = preferredSecondaryContentColor,
        preferredBorderColor = effectivePreferredBorderColor,
        extraBackdrops = extraBackdrops,
        highContrast = highContrast,
    )
    val effectiveHorizontalPadding = horizontalPadding ?: density.textButtonHorizontalPadding

    ThemedSurface(
        modifier = modifier,
        role = ThemedSurfaceRole.BADGE,
        shape = effectiveShape,
        containerColor = resolved.containerColor,
        contentColor = resolved.contentColor,
        borderColor = resolved.borderColor,
        useDefaultBorder = effectiveUseDefaultBorder,
    ) {
        if (leadingContent == null && trailingContent == null) {
            Text(
                text = text,
                style = textStyle,
                fontWeight = fontWeight,
                color = resolved.contentColor,
                maxLines = maxLines,
                softWrap = softWrap,
                overflow = overflow,
                modifier = Modifier.padding(horizontal = effectiveHorizontalPadding, vertical = verticalPadding),
            )
        } else {
            Row(
                modifier = Modifier.padding(horizontal = effectiveHorizontalPadding, vertical = verticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                leadingContent?.invoke(resolved.contentColor)
                Text(
                    text = text,
                    style = textStyle,
                    fontWeight = fontWeight,
                    color = resolved.contentColor,
                    maxLines = maxLines,
                    softWrap = softWrap,
                    overflow = overflow,
                )
                trailingContent?.invoke(resolved.secondaryContentColor)
            }
        }
    }
}
