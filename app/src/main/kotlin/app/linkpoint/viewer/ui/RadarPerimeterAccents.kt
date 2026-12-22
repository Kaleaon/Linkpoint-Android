package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import app.linkpoint.viewer.theme.NavChrome
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun DrawScope.drawRadarPerimeterAccents(
    navChrome: NavChrome,
    shoutRadius: Float,
    scopeCenter: Offset,
    primary: Color,
    secondary: Color,
    subtlePrimaryTint: Color,
    reticleStroke: Color,
    reticleHalo: Color,
    specularHighlight: Color,
) {
    when (navChrome) {
        NavChrome.PIP_BOY -> {
            for (i in 0 until 16) {
                val angleRad = (i * 22.5) * PI / 180.0
                val tickLen = if (i % 4 == 0) 9f else 4.5f
                val innerR = shoutRadius - tickLen
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                drawLine(
                    color = if (i % 4 == 0) primary else reticleStroke,
                    start = Offset(scopeCenter.x + cosA * innerR, scopeCenter.y + sinA * innerR),
                    end = Offset(scopeCenter.x + cosA * shoutRadius, scopeCenter.y + sinA * shoutRadius),
                    strokeWidth = if (i % 4 == 0) 2f else 1.2f,
                )
            }
        }

        NavChrome.STARGATE_COMMAND -> {
            for (i in 0 until 7) {
                val angleRad = (-90.0 + i * (360.0 / 7.0)) * PI / 180.0
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                val outer = shoutRadius + 4f
                val inner = shoutRadius - 8f
                drawLine(
                    color = if (i == 0) primary else secondary,
                    start = Offset(scopeCenter.x + cosA * inner, scopeCenter.y + sinA * inner),
                    end = Offset(scopeCenter.x + cosA * outer, scopeCenter.y + sinA * outer),
                    strokeWidth = if (i == 0) 3.2f else 2.2f,
                )
            }
        }

        NavChrome.LIQUID_GLASS -> {
            drawCircle(
                color = reticleHalo,
                radius = shoutRadius,
                center = scopeCenter,
                style = Stroke(width = 3.5f),
            )
        }

        NavChrome.ORBITAL_HUD -> {
            drawCircle(
                color = reticleHalo,
                radius = shoutRadius,
                center = scopeCenter,
                style = Stroke(width = 3f),
            )
            drawCircle(
                color = primary.copy(alpha = 0.35f),
                radius = shoutRadius + 3f,
                center = scopeCenter,
                style = Stroke(width = 1.25f),
            )
        }

        NavChrome.M3_EXPRESSIVE -> {
            drawCircle(
                color = subtlePrimaryTint,
                radius = shoutRadius,
                center = scopeCenter,
            )
        }

        NavChrome.WINAMP_CLASSIC -> {
            drawCircle(
                color = primary.copy(alpha = 0.50f),
                radius = shoutRadius,
                center = scopeCenter,
                style = Stroke(width = 1.5f),
            )
        }

        NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA -> {
            drawCircle(
                color = specularHighlight.copy(alpha = 0.28f),
                radius = shoutRadius,
                center = scopeCenter,
                style = Stroke(width = 2.5f),
            )
        }

        NavChrome.PSP_XMB -> {
            drawCircle(
                color = primary.copy(alpha = 0.35f),
                radius = shoutRadius,
                center = scopeCenter,
                style = Stroke(width = 1.25f),
            )
        }

        else -> Unit
    }
}
