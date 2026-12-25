package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.ui.components.ArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Contrast-verified, immutable color tokens for Art Deco (`NavChrome.LEFT_RAIL`) people radar
 * crosshairs, double-hairline stepped perimeter, 8-point geometric ticks, and range rings.
 */
@Immutable
internal data class ArtDecoRadarColors(
    val crosshair: Color,
    val outerPerimeter: Color,
    val innerPerimeter: Color,
    val cardinalTick: Color,
    val diagonalTick: Color,
    val whisperRing: Color,
    val chatRing: Color,
    val shoutRing: Color,
    val metallicStyle: ArtDecoMetallicStyle,
)

/**
 * Pure, JVM-testable resolver for Art Deco people radar strokes built on
 * [resolveArtDecoMetallicStyle] and [ColorContrast.ensureMinContrast]. Every returned stroke is
 * opaque and meets [ColorContrast.WCAG_AA_CHROME] (3.0:1) against [radarSurfaceColor], rising
 * to the 4.5:1 high-contrast chrome floor when [highContrast] is enabled.
 */
internal fun resolveArtDecoRadarColors(
    metallic: MetallicEffect?,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    okColor: Color,
    radarSurfaceColor: Color,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
): ArtDecoRadarColors {
    val metallicStyle = resolveArtDecoMetallicStyle(
        metallic = metallic,
        fallbackAccent = primary,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
    )
    val chromeFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
    val opaqueSurface = radarSurfaceColor.copy(alpha = 1f)
    val accentPrimary = metallicStyle.solidColor
    val accentHighlight = if (metallicStyle.useGradient && metallicStyle.gradientStops.size >= 3) {
        metallicStyle.gradientStops[2]
    } else {
        metallicStyle.solidColor
    }
    val accentSubtle = metallicStyle.subtleColor

    fun resolveStroke(tint: Color, preferredAlpha: Float): Color {
        val effectiveAlpha = if (highContrast) 1f else preferredAlpha
        return ColorContrast.ensureMinContrast(
            fg = ColorContrast.compositeOver(tint.copy(alpha = effectiveAlpha), opaqueSurface),
            bg = opaqueSurface,
            minRatio = chromeFloor,
        )
    }

    return ArtDecoRadarColors(
        crosshair = resolveStroke(accentSubtle, 0.50f),
        outerPerimeter = resolveStroke(accentPrimary, 0.90f),
        innerPerimeter = resolveStroke(accentSubtle, 0.65f),
        cardinalTick = resolveStroke(accentHighlight, 1f),
        diagonalTick = resolveStroke(secondary, 0.80f),
        whisperRing = resolveStroke(accentPrimary, 0.78f),
        chatRing = resolveStroke(okColor, 0.62f),
        shoutRing = resolveStroke(tertiary, 0.52f),
        metallicStyle = metallicStyle,
    )
}

/**
 * Draws Art Deco geometric perimeter chrome on the people radar scope: a double-hairline stepped
 * outer ring plus sharp 8-point cardinal (with stepped tangent crossbars) and diagonal ticks.
 * Allocates zero [androidx.compose.ui.graphics.Path] or collection objects per draw pass.
 */
internal fun DrawScope.drawArtDecoRadarPerimeter(
    scopeCenter: Offset,
    shoutRadius: Float,
    colors: ArtDecoRadarColors,
) {
    val outerRingRadius = shoutRadius + 3f
    val innerRingRadius = (shoutRadius - 2.5f).coerceAtLeast(4f)
    drawCircle(
        color = colors.outerPerimeter,
        radius = outerRingRadius,
        center = scopeCenter,
        style = Stroke(width = 1.6f),
    )
    drawCircle(
        color = colors.innerPerimeter,
        radius = innerRingRadius,
        center = scopeCenter,
        style = Stroke(width = 1.0f),
    )

    for (i in 0 until 8) {
        val angleRad = (-90.0 + i * 45.0) * PI / 180.0
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val isCardinal = i % 2 == 0
        val innerR = (shoutRadius - if (isCardinal) 8f else 4.5f).coerceAtLeast(4f)
        val outerR = shoutRadius + if (isCardinal) 5f else 3f
        drawLine(
            color = if (isCardinal) colors.cardinalTick else colors.diagonalTick,
            start = Offset(scopeCenter.x + cosA * innerR, scopeCenter.y + sinA * innerR),
            end = Offset(scopeCenter.x + cosA * outerR, scopeCenter.y + sinA * outerR),
            strokeWidth = if (isCardinal) 2.4f else 1.4f,
            cap = StrokeCap.Butt,
        )
        if (isCardinal) {
            val barCenterX = scopeCenter.x + cosA * outerRingRadius
            val barCenterY = scopeCenter.y + sinA * outerRingRadius
            val tangentX = -sinA * 4f
            val tangentY = cosA * 4f
            drawLine(
                color = colors.outerPerimeter,
                start = Offset(barCenterX - tangentX, barCenterY - tangentY),
                end = Offset(barCenterX + tangentX, barCenterY + tangentY),
                strokeWidth = 1.4f,
                cap = StrokeCap.Butt,
            )
        }
    }
}

/**
 * Draws Art Deco dual-layer peripheral sound radar perimeter chrome: a stepped double-hairline
 * ring and sharp 8-point cardinal (with stepped tangent crossbars) and diagonal ticks, each backed
 * by a contrast halo. Allocates zero [androidx.compose.ui.graphics.Path] or collection objects.
 */
internal fun DrawScope.drawArtDecoSoundRadarPerimeter(
    center: Offset,
    radius: Float,
    outerPerimeterColor: Color,
    innerPerimeterColor: Color,
    perimeterHaloColor: Color,
    cardinalTickColor: Color,
    diagonalTickColor: Color,
    tickHaloColor: Color,
    guideHaloPadPx: Float,
    tickHaloPadPx: Float,
) {
    val outerRingRadius = radius + 2.5.dp.toPx()
    val innerRingRadius = (radius - 3.dp.toPx()).coerceAtLeast(4f)
    val outerStrokePx = 1.35.dp.toPx()
    val innerStrokePx = 0.9.dp.toPx()

    drawCircle(
        color = perimeterHaloColor,
        radius = outerRingRadius,
        center = center,
        style = Stroke(width = outerStrokePx + guideHaloPadPx),
    )
    drawCircle(
        color = outerPerimeterColor,
        radius = outerRingRadius,
        center = center,
        style = Stroke(width = outerStrokePx),
    )
    drawCircle(
        color = perimeterHaloColor,
        radius = innerRingRadius,
        center = center,
        style = Stroke(width = innerStrokePx + guideHaloPadPx),
    )
    drawCircle(
        color = innerPerimeterColor,
        radius = innerRingRadius,
        center = center,
        style = Stroke(width = innerStrokePx),
    )

    val cardinalInnerOffset = 6.dp.toPx()
    val cardinalOuterOffset = 4.dp.toPx()
    val diagonalInnerOffset = 3.5.dp.toPx()
    val diagonalOuterOffset = 2.5.dp.toPx()
    val cardinalStrokePx = 2.2.dp.toPx()
    val diagonalStrokePx = 1.4.dp.toPx()
    val crossbarHalfLenPx = 3.dp.toPx()
    val crossbarStrokePx = 1.25.dp.toPx()

    for (i in 0 until 8) {
        val angleRad = (-90.0 + i * 45.0) * PI / 180.0
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val isCardinal = i % 2 == 0
        val innerR = (radius - if (isCardinal) cardinalInnerOffset else diagonalInnerOffset).coerceAtLeast(4f)
        val outerR = radius + if (isCardinal) cardinalOuterOffset else diagonalOuterOffset
        val tickStart = Offset(center.x + cosA * innerR, center.y + sinA * innerR)
        val tickEnd = Offset(center.x + cosA * outerR, center.y + sinA * outerR)
        val tickStrokePx = if (isCardinal) cardinalStrokePx else diagonalStrokePx

        drawLine(
            color = tickHaloColor,
            start = tickStart,
            end = tickEnd,
            strokeWidth = tickStrokePx + tickHaloPadPx,
            cap = StrokeCap.Butt,
        )
        drawLine(
            color = if (isCardinal) cardinalTickColor else diagonalTickColor,
            start = tickStart,
            end = tickEnd,
            strokeWidth = tickStrokePx,
            cap = StrokeCap.Butt,
        )

        if (isCardinal) {
            val barCenterX = center.x + cosA * outerRingRadius
            val barCenterY = center.y + sinA * outerRingRadius
            val tangentX = -sinA * crossbarHalfLenPx
            val tangentY = cosA * crossbarHalfLenPx
            val barStart = Offset(barCenterX - tangentX, barCenterY - tangentY)
            val barEnd = Offset(barCenterX + tangentX, barCenterY + tangentY)
            drawLine(
                color = perimeterHaloColor,
                start = barStart,
                end = barEnd,
                strokeWidth = crossbarStrokePx + tickHaloPadPx,
                cap = StrokeCap.Butt,
            )
            drawLine(
                color = outerPerimeterColor,
                start = barStart,
                end = barEnd,
                strokeWidth = crossbarStrokePx,
                cap = StrokeCap.Butt,
            )
        }
    }
}
