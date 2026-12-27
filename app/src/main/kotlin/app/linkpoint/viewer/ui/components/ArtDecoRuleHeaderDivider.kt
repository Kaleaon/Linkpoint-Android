package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.rememberHighContrastEnabled
import app.linkpoint.viewer.theme.rememberReducedMotionEnabled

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
    surfaceBackground: Color = MaterialTheme.colorScheme.surface,
) {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val style = remember(metallic, fallbackAccent, reducedMotion, highContrast, isFocused, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = isFocused,
            surfaceBackground = surfaceBackground,
        )
    }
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
        val brush = style.horizontalBrush(w)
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
