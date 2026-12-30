package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

internal data class MacAquaPanelChromeColors(
    val titleColor: Color = Color.Unspecified,
    val bodyContentColor: Color = Color.Unspecified,
    val subtitleColor: Color = Color.Unspecified,
    val headerSubtitleColor: Color = Color.Unspecified,
    val closeIconTint: Color = Color.Unspecified,
)

internal fun resolveMacAquaPanelChromeColors(
    navChrome: NavChrome,
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    effectivePanelSurface: Color,
    subtitlePlacement: PanelSubtitlePlacement,
    glassEnabled: Boolean,
): MacAquaPanelChromeColors {
    val isMacAquaHeader = navChrome == NavChrome.MAC_AQUA
    val isAquaPorcelain = resolved.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    if (!isMacAquaHeader && !isAquaPorcelain) {
        return MacAquaPanelChromeColors()
    }
    val macAquaPolicy = MacAquaAccessibilityPolicy.from(
        look = resolved,
        glassEnabled = glassEnabled,
    )
    val stripeColor = if (macAquaPolicy.allowPinstripe) {
        colorScheme.onSurface
    } else {
        colorScheme.surfaceContainerHigh
    }
    val titleColor = if (isMacAquaHeader) {
        resolved.macAquaPinstripeForeground.takeIf { it != Color.Unspecified }
            ?: ColorContrast.bestOnMacAquaPinstripeColor(
                base = colorScheme.surfaceContainerHigh,
                stripeColor = stripeColor,
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onBackground,
                minRatio = resolved.textFloor,
            )
    } else {
        Color.Unspecified
    }
    val headerSecondaryColor = if (isMacAquaHeader) {
        resolved.macAquaPinstripeSecondaryForeground.takeIf { it != Color.Unspecified }
            ?: ColorContrast.bestOnMacAquaPinstripeColor(
                base = colorScheme.surfaceContainerHigh,
                stripeColor = stripeColor,
                preferred = colorScheme.onSurfaceVariant,
                minRatio = resolved.textFloor,
            )
    } else {
        Color.Unspecified
    }
    val needsAquaPorcelainBody = isAquaPorcelain || isMacAquaHeader
    val isLightPorcelain = needsAquaPorcelainBody && ColorContrast.isLightSurface(effectivePanelSurface)
    val porcelainHighlight = if (needsAquaPorcelainBody) {
        ColorContrast.aquaPorcelainHighlightFor(
            colorScheme = colorScheme,
            isLightBackdrop = isLightPorcelain,
            specularHighlight = resolved.specularHighlight,
        )
    } else {
        Color.Unspecified
    }
    val bodyContentColor = if (needsAquaPorcelainBody) {
        ColorContrast.bestOnAquaPorcelainColor(
            base = effectivePanelSurface,
            highlight = porcelainHighlight,
            shadow = colorScheme.scrim,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onBackground,
            isLightBackdrop = isLightPorcelain,
            minRatio = resolved.textFloor,
        )
    } else {
        Color.Unspecified
    }
    val subtitleColor = when {
        !isMacAquaHeader -> Color.Unspecified

        subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER -> {
            val belowIsLight = ColorContrast.isLightSurface(effectivePanelSurface)
            val belowHighlight = ColorContrast.aquaPorcelainHighlightFor(
                colorScheme = colorScheme,
                isLightBackdrop = belowIsLight,
                specularHighlight = resolved.specularHighlight,
            )
            ColorContrast.bestOnAquaPorcelainColor(
                base = effectivePanelSurface,
                highlight = belowHighlight,
                shadow = colorScheme.scrim,
                preferred = colorScheme.onSurfaceVariant,
                isLightBackdrop = belowIsLight,
                minRatio = resolved.textFloor,
            )
        }

        else -> headerSecondaryColor
    }
    return MacAquaPanelChromeColors(
        titleColor = titleColor,
        bodyContentColor = bodyContentColor,
        subtitleColor = subtitleColor,
        headerSubtitleColor = headerSecondaryColor,
        closeIconTint = headerSecondaryColor,
    )
}
