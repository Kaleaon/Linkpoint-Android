package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.LocalBackdropBlurEnabled
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.XmbSilkWaveRibbonColors
import kotlin.math.PI

/**
 * 2D Compose container wrapper that applies [Modifier.liquidGlassBackdropBlur] whenever an
 * overlay is active (either explicitly via [active] or automatically via [LocalBackdropBlurController]).
 *
 * Must wrap only 2D Compose content layers — never wrap `WorldSurfaceView`.
 */
@Composable
fun LiquidGlassBackdropBlurHost(
    modifier: Modifier = Modifier,
    active: Boolean = LocalBackdropBlurController.current?.hasActiveOverlay == true,
    blurRadiusOverrideDp: Float? = null,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val backdropBlurAllowed = LocalBackdropBlurEnabled.current
    val effectiveRadiusDp = blurRadiusOverrideDp ?: look.backdropBlurRadiusDp
    Box(
        modifier = modifier.liquidGlassBackdropBlur(
            active = active,
            surfaceTreatment = look.surfaceTreatment,
            glassEffectsEnabled = glassEnabled,
            backdropBlurAllowed = backdropBlurAllowed,
            blurRadiusDp = effectiveRadiusDp,
        ),
    ) {
        content()
    }
}

@Immutable
private data class XmbSilkWaveRibbonSpec(
    val yCenterFrac: Float,
    val colors: XmbSilkWaveRibbonColors,
    val freq: Float,
)

/**
 * Serene PlayStation PSP XMB undulating silk wave ribbon backdrop.
 * Gently animates when [animate] is true (respecting [LocalGlassEffectsEnabled],
 * [LocalHighContrastEnabled], and [rememberReducedMotionEnabled]), draws a static luminous
 * ribbon curve when animations are paused or reduced motion is active, and suppresses
 * decorative wave painting in favor of a solid theme background when High Contrast is enabled.
 */
@Composable
fun XmbSilkWaveBackdrop(
    modifier: Modifier = Modifier,
    animate: Boolean = LocalGlassEffectsEnabled.current,
    testTag: String = "psp_xmb_wave_backdrop",
) {
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current
    val motion = rememberEffectiveLinkpointMotion()
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
    val shouldAnimate =
        AccessibleControlsDefaults.shouldRunDecorativeAnimation(
            requested = animate && !highContrast,
            reducedMotion = motion.isMotionCollapsed,
            decorativeMotionAllowed = decorativeMotionAllowed,
        )
    val phaseState: State<Float> = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "xmb_wave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 12_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "xmb_phase",
        )
    } else {
        remember { mutableFloatStateOf(0.65f) }
    }
    val backdropBrush = remember(cs.background, cs.surfaceContainerLow) {
        Brush.verticalGradient(
            listOf(
                cs.background,
                cs.surfaceContainerLow.copy(alpha = ColorContrast.XMB_WAVE_BACKDROP_MID_ALPHA),
                cs.background,
            ),
        )
    }
    val ribbons = remember(
        cs.background,
        cs.surfaceContainerLow,
        cs.onSurface,
        cs.onSurfaceVariant,
        cs.primary,
        cs.secondary,
        cs.tertiary,
        highContrast,
    ) {
        val clamped = ColorContrast.resolveXmbSilkWaveRibbons(cs, highContrast = highContrast)
        listOf(
            XmbSilkWaveRibbonSpec(0.32f, clamped[0], 1.0f),
            XmbSilkWaveRibbonSpec(0.46f, clamped[1], 1.35f),
            XmbSilkWaveRibbonSpec(0.60f, clamped[2], 0.78f),
        )
    }
    val ribbonPaths = remember { List(XmbSilkWaveMath.RIBBON_COUNT) { Path() } }
    val crestPaths = remember { List(XmbSilkWaveMath.RIBBON_COUNT) { Path() } }
    val topYs = remember { FloatArray(XmbSilkWaveMath.SAMPLE_COUNT) }
    val density = LocalDensity.current
    val crestStroke = remember(density) {
        Stroke(width = with(density) { 1.25.dp.toPx() }, cap = StrokeCap.Round)
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag(testTag),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        if (highContrast) {
            drawRect(color = cs.background)
            return@Canvas
        }

        val phase = phaseState.value

        // Rich atmospheric vertical backdrop sheen
        drawRect(brush = backdropBrush)

        val steps = XmbSilkWaveMath.STEPS
        ribbons.forEachIndexed { idx, ribbon ->
            XmbSilkWaveMath.sampleTopEdgeYs(
                height = h,
                yCenterFrac = ribbon.yCenterFrac,
                freq = ribbon.freq,
                phase = phase,
                ribbonIndex = idx,
                outTopY = topYs,
            )

            val path = ribbonPaths[idx]
            path.rewind()
            for (i in 0..steps) {
                val x = (i.toFloat() / steps) * w
                val y = topYs[i]
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            for (i in steps downTo 0) {
                val t = i.toFloat() / steps
                val x = t * w
                val y = XmbSilkWaveMath.bottomEdgeY(
                    t = t,
                    height = h,
                    yCenterFrac = ribbon.yCenterFrac,
                    freq = ribbon.freq,
                    phase = phase,
                    ribbonIndex = idx,
                )
                path.lineTo(x, y)
            }
            path.close()
            drawPath(path = path, color = ribbon.colors.fillColor)

            // Crisp luminous silk top crest hairline (reuses cached topYs without recomputing sin)
            val crest = crestPaths[idx]
            crest.rewind()
            for (i in 0..steps) {
                val x = (i.toFloat() / steps) * w
                val y = topYs[i]
                if (i == 0) crest.moveTo(x, y) else crest.lineTo(x, y)
            }
            drawPath(
                path = crest,
                color = ribbon.colors.crestColor,
                style = crestStroke,
            )
        }
    }
}

/**
 * Iconic Winamp segmented LED spectrum equalizer bar readout with falling peak-hold caps.
 * Uses theme semantic `ok` (bottom), `warn` (mid), `error` (peak), and `onSurface` (peak cap)
 * colors so it stays 100% palette-orthogonal and contrast-safe. Reads the animation phase
 * [State] only inside [Canvas] draw scope to avoid per-frame recompositions, accepts optional
 * live telemetry [levels], and respects [LocalHighContrastEnabled], [rememberReducedMotionEnabled],
 * and [LocalDecorativeMotionAllowed] by freezing bars and peak caps on the static pattern with
 * opaque high-contrast cell colors when High Contrast is enabled.
 */
@Composable
fun WinampEqVisualizer(
    modifier: Modifier = Modifier,
    active: Boolean = true,
    bars: Int = 8,
    levels: FloatArray? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
    val motion = rememberEffectiveLinkpointMotion()
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
    val shouldAnimate =
        AccessibleControlsDefaults.shouldRunDecorativeAnimation(
            requested = active && !highContrast,
            reducedMotion = motion.isMotionCollapsed,
            decorativeMotionAllowed = decorativeMotionAllowed,
        )
    val tickState: State<Float>? = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "winamp_eq")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "eq_phase",
        )
    } else {
        null
    }
    val bandCount = WinampEqMath.clampBandCount(bars)
    val peaks = remember(bandCount) { FloatArray(bandCount) }
    val peakCapColor = if (highContrast) cs.onSurface else cs.onSurface.copy(alpha = 0.88f)
    val unlitColor = if (highContrast) cs.surfaceContainerHighest else cs.outlineVariant.copy(alpha = 0.22f)

    Canvas(
        modifier = modifier.testTag("winamp_eq_visualizer"),
    ) {
        val tick = tickState?.value ?: WinampEqMath.STATIC_PHASE
        val bands = bandCount
        val segments = WinampEqMath.SEGMENTS
        val gapX = 2.dp.toPx()
        val verticalGeometry = WinampEqMath.resolveVerticalGeometry(
            canvasHeightPx = size.height,
            preferredGapYPx = 1.5.dp.toPx(),
            segments = segments,
        )
        val gapY = verticalGeometry.gapYPx
        val barW = ((size.width - gapX * (bands - 1)) / bands).coerceAtLeast(2f)
        val segH = verticalGeometry.segmentHeightPx
        val peakCapH = verticalGeometry.peakCapHeightPx

        for (b in 0 until bands) {
            val level = WinampEqMath.resolveBandLevel(
                bandIndex = b,
                tick = tick,
                levels = levels,
                animate = shouldAnimate,
            )
            val peak = WinampEqMath.updatePeakHold(
                peaks = peaks,
                bandIndex = b,
                currentLevel = level,
                animate = shouldAnimate,
            )
            val litCount = WinampEqMath.litSegmentCount(level, segments)
            val left = b * (barW + gapX)

            for (s in 0 until segments) {
                val top = size.height - (s + 1) * segH - s * gapY
                val segColor = when {
                    s >= segments - 1 -> cs.error
                    s >= segments - 3 -> lp.warn
                    else -> lp.ok
                }
                drawRect(
                    color = if (s < litCount) segColor else unlitColor,
                    topLeft = Offset(left, top),
                    size = Size(barW, segH),
                )
            }

            if (peak > 0f) {
                val peakTop = (size.height * (1f - peak))
                    .coerceIn(0f, (size.height - peakCapH).coerceAtLeast(0f))
                drawRect(
                    color = peakCapColor,
                    topLeft = Offset(left, peakTop),
                    size = Size(barW, peakCapH),
                )
            }
        }
    }
}

/**
 * Classic Mac OS X Aqua left-aligned decorative translucent traffic-light window gel dots
 * derived purely from semantic `error`, `warn`, and `ok` theme tokens.
 */
@Composable
fun MacAquaTrafficLights(
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val dotColors = listOf(cs.error, lp.warn, lp.ok)
    Row(
        modifier = modifier.testTag("mac_aqua_traffic_lights"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        dotColors.forEach { color ->
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .macAquaGel(base = color, highlight = lp.specularHighlight, cornerRadius = 6.dp),
            )
        }
    }
}
