package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.AccountAccentColor
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Resolves [accent] to a Compose [Color] guaranteed to meet at least [minContrast] (defaulting to
 * WCAG AA `4.5:1`) against [surfaceColor] across both light and dark Linkpoint theme packs.
 */
fun resolveAccountAccentColor(
    accent: AccountAccentColor,
    surfaceColor: Color,
    isLight: Boolean,
    minContrast: Double = ColorContrast.WCAG_AA_TEXT,
): Color {
    val base = Color(if (isLight) accent.lightSurfaceArgb else accent.darkSurfaceArgb)
    return ColorContrast.ensureMinContrast(
        fg = base,
        bg = surfaceColor,
        minRatio = minContrast,
    )
}

/**
 * Composable helper resolving [accent] against [surfaceColor] using the active Linkpoint theme
 * polarity and high-contrast text floor.
 */
@Composable
fun rememberResolvedAccountAccentColor(
    accent: AccountAccentColor,
    surfaceColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
): Color {
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    return resolveAccountAccentColor(
        accent = accent,
        surfaceColor = surfaceColor,
        isLight = lp.isLight,
        minContrast = look.textFloor,
    )
}

/** Subtle opaque container tint composited from [accentColor] over [surfaceColor]. */
fun resolveAccountAccentContainerColor(
    accentColor: Color,
    surfaceColor: Color,
    alpha: Float = 0.14f,
): Color = accentColor.copy(alpha = alpha).compositeOver(surfaceColor)

/** Resolves the look-driven border specification for [AccountRoleBadgePill]. */
fun resolveAccountRoleBadgeBorderSpec(
    look: ResolvedLook,
    accentColor: Color,
): ThemedBorderSpec = resolveThemedBorderSpec(
    look = look,
    color = accentColor,
    width = look.controlBorderWidth,
    shape = look.badgeShape,
)

/**
 * Compact pill displaying a saved account's role badge (e.g. `Main`, `Store`, `RP`) tinted with
 * the account's contrast-safe accent color.
 */
@Composable
fun AccountRoleBadgePill(
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    surfaceColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val badgeShape = look.badgeShape
    val containerColor = resolveAccountAccentContainerColor(accentColor, surfaceColor, alpha = 0.15f)
    val foregroundColor = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = containerColor,
        minRatio = look.textFloor,
    )
    val borderSpec = resolveAccountRoleBadgeBorderSpec(
        look = look,
        accentColor = accentColor,
    )
    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .clip(badgeShape)
            .background(containerColor, badgeShape)
            .themedBorder(
                color = borderSpec.color,
                width = borderSpec.width,
                shape = borderSpec.shape,
            )
            .padding(horizontal = density.compactSpacing, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = foregroundColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Curated 6-swatch accent color selector for per-account visual isolation.
 * Each swatch maintains a `>= 48.dp` touch target while keeping a crisp visual indicator.
 */
@Composable
fun AccountAccentSwatchRow(
    selected: AccountAccentColor,
    surfaceColor: Color,
    isLight: Boolean,
    onSelect: (AccountAccentColor) -> Unit,
    modifier: Modifier = Modifier,
    swatchTestTagPrefix: String = "alt_accent_swatch_",
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val swatchShape = look.badgeShape
    FlowRow(
        modifier = modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
    ) {
        AccountAccentColor.entries.forEach { preset ->
            val isSelected = preset == selected
            val swatchColor = resolveAccountAccentColor(
                accent = preset,
                surfaceColor = surfaceColor,
                isLight = isLight,
                minContrast = look.textFloor,
            )
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(swatchShape)
                    .themedAudioSelectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        shape = swatchShape,
                        drawBorder = false,
                        onClick = { onSelect(preset) },
                    )
                    .semantics {
                        contentDescription = preset.label
                        this.selected = isSelected
                    }
                    .testTag("$swatchTestTagPrefix${preset.key}"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isSelected) 32.dp else 28.dp)
                        .clip(swatchShape)
                        .then(
                            if (isSelected) {
                                Modifier
                                    .themedBorder(
                                        color = cs.onSurface,
                                        width = look.emphasisBorderWidth(2.dp),
                                        shape = swatchShape,
                                        allowOnTonal = true,
                                    )
                                    .padding(3.dp)
                            } else {
                                Modifier.themedBorder(
                                    color = cs.outlineVariant,
                                    width = look.controlBorderWidth,
                                    shape = swatchShape,
                                    allowOnTonal = true,
                                )
                            },
                        )
                        .clip(swatchShape)
                        .background(swatchColor, swatchShape),
                )
            }
        }
    }
}
