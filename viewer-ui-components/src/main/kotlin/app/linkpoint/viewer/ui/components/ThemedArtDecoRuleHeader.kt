package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook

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
