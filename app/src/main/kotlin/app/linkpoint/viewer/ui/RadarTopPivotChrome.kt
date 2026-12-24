package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import app.linkpoint.viewer.theme.NavChrome
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun radarHeadingConeAlpha(
    navChrome: NavChrome,
    crtEnabled: Boolean = false,
): Float = when (navChrome) {
    NavChrome.PIP_BOY -> if (crtEnabled) 0.30f else 0.22f
    NavChrome.STARGATE_COMMAND -> 0.26f
    NavChrome.CYBERPUNK -> 0.28f
    NavChrome.LIQUID_GLASS -> 0.18f
    NavChrome.ORBITAL_HUD -> 0.20f
    NavChrome.M3_EXPRESSIVE -> 0.26f
    NavChrome.TOP_PIVOT -> 0.28f
    NavChrome.LEFT_RAIL -> 0.25f
    else -> 0.22f
}

internal fun radarDrawsTopPivotCardinalTicks(navChrome: NavChrome): Boolean = navChrome == NavChrome.TOP_PIVOT

internal fun DrawScope.drawTopPivotRadarTicks(
    scopeCenter: Offset,
    shoutRadius: Float,
    primary: Color,
    reticleStroke: Color,
) {
    for (i in 0 until 8) {
        val angleRad = (-90.0 + i * 45.0) * PI / 180.0
        val isCardinal = i % 2 == 0
        val tickLen = if (isCardinal) 10f else 5f
        val innerR = shoutRadius - tickLen
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        drawLine(
            color = if (isCardinal) primary else reticleStroke.copy(alpha = 0.70f),
            start = Offset(scopeCenter.x + cosA * innerR, scopeCenter.y + sinA * innerR),
            end = Offset(scopeCenter.x + cosA * shoutRadius, scopeCenter.y + sinA * shoutRadius),
            strokeWidth = if (isCardinal) 2.5f else 1.25f,
            cap = StrokeCap.Butt,
        )
    }
}
