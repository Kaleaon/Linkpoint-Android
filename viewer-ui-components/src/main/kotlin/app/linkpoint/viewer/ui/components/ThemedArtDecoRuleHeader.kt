package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.ShimmerEffect

data class ArtDecoRuleHeaderColors(
    val eyebrow: Color,
    val subtitle: Color,
)

fun resolveArtDecoRuleHeaderColors(
    colorScheme: ColorScheme,
    surfaceBackground: Color,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
): ArtDecoRuleHeaderColors = ArtDecoRuleHeaderColors(
    eyebrow = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = surfaceBackground,
        minRatio = textFloor,
    ),
    subtitle = ColorContrast.ensureMinContrast(
        fg = colorScheme.onSurfaceVariant,
        bg = surfaceBackground,
        minRatio = textFloor,
    ),
)

/** Art Deco double-rule header banner matching canonical RuleHead framing. */
@Composable
fun ThemedArtDecoRuleHeader(
    eyebrow: String,
    subtitle: String,
    headerLetterSpacing: Float,
    modifier: Modifier = Modifier,
    surfaceBackground: Color = MaterialTheme.colorScheme.surface,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val metallic = LocalLinkpoint.current.metallic
    val shimmer = LocalLinkpoint.current.shimmer
    val eyebrowTracking = headerLetterSpacing.coerceAtMost(LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING).sp
    val colors = resolveArtDecoRuleHeaderColors(
        colorScheme = cs,
        surfaceBackground = surfaceBackground,
        textFloor = look.textFloor,
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        ArtDecoRuleHeaderDivider(
            modifier = Modifier.testTag("art_deco_rule_header_top_divider"),
            metallic = metallic,
            shimmer = shimmer,
            fallbackAccent = cs.primary,
            showSteppedTicks = true,
            surfaceBackground = surfaceBackground,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Text(
                text = eyebrow,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = eyebrowTracking),
                fontWeight = FontWeight.Bold,
                color = colors.eyebrow,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("art_deco_rule_header_eyebrow"),
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = eyebrowTracking),
                    color = colors.subtitle,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("art_deco_rule_header_subtitle"),
                )
            }
        }
        ThemedHorizontalDivider(
            modifier = Modifier.testTag("art_deco_rule_header_bottom_divider"),
            style = ThemedDividerStyle.SINGLE,
        )
    }
}

/**
 * Stepped geometric Art Deco double-hairline rule divider tinted by the active palette's
 * metallic gold tokens (degrading to solid accent gold in reduced-motion or high-contrast mode).
 */
@Composable
fun ArtDecoRuleHeaderDivider(
    modifier: Modifier = Modifier,
    metallic: MetallicEffect? = LocalLinkpoint.current.metallic,
    fallbackAccent: Color = MaterialTheme.colorScheme.primary,
    showSteppedTicks: Boolean = true,
    isFocused: Boolean = true,
    surfaceBackground: Color = LocalThemedSurfaceBackdropColor.current ?: MaterialTheme.colorScheme.surface,
    shimmer: ShimmerEffect? = LocalLinkpoint.current.shimmer,
) {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val style = remember(
        metallic,
        shimmer,
        fallbackAccent,
        reducedMotion,
        highContrast,
        isFocused,
        surfaceBackground,
    ) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = isFocused,
            surfaceBackground = surfaceBackground,
            shimmer = shimmer,
        )
    }
    val shimmerPhaseState = rememberArtDecoShimmerPhase(
        style = style,
        isFocused = isFocused,
    )
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(if (showSteppedTicks) 6.dp else 4.dp),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas
        val primaryStroke = 1.5.dp.toPx().coerceAtLeast(1f)
        val secondaryStroke = 1.dp.toPx().coerceAtLeast(1f)
        val brush = style.horizontalBrush(w, shimmerPhaseState.value)
        val topY = primaryStroke / 2f
        val bottomY = (h - secondaryStroke / 2f).coerceAtLeast(topY + primaryStroke)

        // Primary upper metallic hairline
        drawLine(
            brush = brush,
            start = Offset(0f, topY),
            end = Offset(w, topY),
            strokeWidth = primaryStroke,
        )

        // Inset lower stepped hairline using calibrated subtleColor at full alpha
        val stepInset = if (showSteppedTicks) 8.dp.toPx().coerceAtMost(w * 0.15f) else 0f
        drawLine(
            color = style.subtleColor,
            start = Offset(stepInset, bottomY),
            end = Offset((w - stepInset).coerceAtLeast(stepInset), bottomY),
            strokeWidth = secondaryStroke,
        )

        if (showSteppedTicks && stepInset >= 3f) {
            drawLine(
                brush = brush,
                start = Offset(stepInset, topY),
                end = Offset(stepInset, bottomY),
                strokeWidth = secondaryStroke,
            )
            drawLine(
                brush = brush,
                start = Offset(w - stepInset, topY),
                end = Offset(w - stepInset, bottomY),
                strokeWidth = secondaryStroke,
            )
        }
    }
}
