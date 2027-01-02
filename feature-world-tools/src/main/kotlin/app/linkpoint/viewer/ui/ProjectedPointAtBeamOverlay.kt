package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ViewportDualToneStrokeColors
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.world.shared.ProjectedPointAtBeam
import kotlinx.coroutines.flow.StateFlow

private const val POINTAT_OUTER_GLOW_ALPHA = 0.28f
private const val POINTAT_MID_GLOW_ALPHA = 0.58f
private const val POINTAT_CORE_ALPHA = 0.95f
private const val POINTAT_RING_OUTER_ALPHA = 0.35f
private const val POINTAT_RING_INNER_ALPHA = 0.90f
private const val POINTAT_STROKE_CACHE_SIZE = 64

/**
 * Contrast-verified dual-tone stroke and halo color pairs for a single projected PointAt beam's
 * accent-colored segments, source anchor, and concentric target rings.
 */
@Immutable
data class ProjectedPointAtBeamStrokeColorSet(
    val midGlow: ViewportDualToneStrokeColors,
    val outerRing: ViewportDualToneStrokeColors,
    val innerRing: ViewportDualToneStrokeColors,
    val sourceAnchor: ViewportDualToneStrokeColors,
)

/**
 * Resolves contrast-verified dual-tone stroke and halo pairs for a PointAt beam accent color
 * via [resolveViewportDualToneStrokeColors].
 */
fun resolveProjectedPointAtBeamStrokeColors(
    colorArgb: Int,
    preferredHalo: Color,
    alternateHalo: Color,
    highContrast: Boolean = false,
): ProjectedPointAtBeamStrokeColorSet {
    val accent = Color(colorArgb)
    return ProjectedPointAtBeamStrokeColorSet(
        midGlow = resolveViewportDualToneStrokeColors(
            strokeColor = accent,
            preferredHalo = preferredHalo,
            alternateHalo = alternateHalo,
            highContrast = highContrast,
            preferredStrokeAlpha = POINTAT_MID_GLOW_ALPHA,
        ),
        outerRing = resolveViewportDualToneStrokeColors(
            strokeColor = accent,
            preferredHalo = preferredHalo,
            alternateHalo = alternateHalo,
            highContrast = highContrast,
            preferredStrokeAlpha = POINTAT_RING_OUTER_ALPHA,
        ),
        innerRing = resolveViewportDualToneStrokeColors(
            strokeColor = accent,
            preferredHalo = preferredHalo,
            alternateHalo = alternateHalo,
            highContrast = highContrast,
            preferredStrokeAlpha = POINTAT_RING_INNER_ALPHA,
        ),
        sourceAnchor = resolveViewportDualToneStrokeColors(
            strokeColor = accent,
            preferredHalo = preferredHalo,
            alternateHalo = alternateHalo,
            highContrast = highContrast,
            preferredStrokeAlpha = POINTAT_OUTER_GLOW_ALPHA,
        ),
    )
}

/**
 * Resolves contrast-verified dual-tone stroke and halo colors for the PointAt segmented bright
 * core line and anchor center dots via [resolveViewportDualToneStrokeColors].
 */
fun resolveProjectedPointAtCoreColors(
    coreColor: Color,
    preferredHalo: Color,
    alternateHalo: Color,
    highContrast: Boolean = false,
): ViewportDualToneStrokeColors = resolveViewportDualToneStrokeColors(
    strokeColor = coreColor,
    preferredHalo = preferredHalo,
    alternateHalo = alternateHalo,
    highContrast = highContrast,
    preferredStrokeAlpha = POINTAT_CORE_ALPHA,
)

private class ProjectedPointAtStrokeColorCache(
    private val preferredHalo: Color,
    private val alternateHalo: Color,
    private val highContrast: Boolean,
    private val maxEntries: Int = POINTAT_STROKE_CACHE_SIZE,
) {
    private val entries = object : LinkedHashMap<Int, ProjectedPointAtBeamStrokeColorSet>(
        minOf(maxEntries, 32),
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<Int, ProjectedPointAtBeamStrokeColorSet>?,
        ): Boolean = size > maxEntries
    }

    fun resolve(colorArgb: Int): ProjectedPointAtBeamStrokeColorSet {
        entries[colorArgb]?.let { return it }
        val resolved = resolveProjectedPointAtBeamStrokeColors(
            colorArgb = colorArgb,
            preferredHalo = preferredHalo,
            alternateHalo = alternateHalo,
            highContrast = highContrast,
        )
        entries[colorArgb] = resolved
        return resolved
    }
}

/**
 * Non-interactive 2D Compose [Canvas] overlay that renders projected avatar `EffectPointAt`
 * glowing segmented selection beams and concentric target rings above `WorldSurfaceView`
 * and strictly beneath RLVa vision-sphere scrims and HUD controls.
 *
 * Isolates [beamsFlow] collection inside this leaf composable so camera movement never
 * triggers recomposition of `WorldScreen`, intercepts zero pointer events, and adds zero
 * TalkBack nodes.
 */
@Composable
fun ProjectedPointAtBeamOverlay(
    beamsFlow: StateFlow<List<ProjectedPointAtBeam>>,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!visible) return

    val beamsState = beamsFlow.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val extraColors = LocalLinkpoint.current
    val highContrast = look.highContrast
    val strokeColorCache = remember(extraColors.reticleHalo, cs.onSurface, highContrast) {
        ProjectedPointAtStrokeColorCache(
            preferredHalo = extraColors.reticleHalo,
            alternateHalo = cs.onSurface,
            highContrast = highContrast,
        )
    }
    val coreColors = remember(cs.onPrimary, extraColors.reticleHalo, cs.onSurface, highContrast) {
        resolveProjectedPointAtCoreColors(
            coreColor = cs.onPrimary,
            preferredHalo = extraColors.reticleHalo,
            alternateHalo = cs.onSurface,
            highContrast = highContrast,
        )
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_pointat_beam_overlay"),
    ) {
        val beams = beamsState.value
        if (beams.isEmpty() || size.width <= 1f || size.height <= 1f) return@Canvas

        val haloPadPx = (if (highContrast) 2.5.dp else 2.dp).toPx()
        val dotHaloPadPx = (if (highContrast) 1.75.dp else 1.25.dp).toPx()
        val outerGlowWidth = (if (highContrast) 12.dp else 10.dp).toPx()
        val midGlowWidth = (if (highContrast) 5.5.dp else 4.5.dp).toPx()
        val coreWidth = (if (highContrast) 2.5.dp else 2.dp).toPx()
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 4.dp.toPx()), 0f)
        val sourceHaloRadius = 7.dp.toPx()
        val sourceCoreRadius = 3.dp.toPx()
        val targetOuterRadius = 15.dp.toPx()
        val targetInnerRadius = 9.dp.toPx()
        val targetCoreRadius = 3.dp.toPx()
        val outerRingWidth = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.5.dp).toPx()
        val innerRingWidth = (if (highContrast) 2.5.dp else 2.dp).toPx()
        val outerRingHaloStroke = Stroke(width = outerRingWidth + haloPadPx)
        val outerRingStroke = Stroke(width = outerRingWidth)
        val innerRingHaloStroke = Stroke(width = innerRingWidth + haloPadPx)
        val innerRingStroke = Stroke(width = innerRingWidth)

        // Draw far-to-near so closer selection beams remain crisp on top.
        for (i in beams.lastIndex downTo 0) {
            val beam = beams[i]
            val accent = Color(beam.colorArgb)
            val strokeColors = strokeColorCache.resolve(beam.colorArgb)
            val origin = Offset(beam.sourceScreenX, beam.sourceScreenY)
            val target = Offset(beam.targetScreenX, beam.targetScreenY)

            // Outer atmospheric glow along the beam
            drawLine(
                color = accent.copy(alpha = POINTAT_OUTER_GLOW_ALPHA),
                start = origin,
                end = target,
                strokeWidth = outerGlowWidth,
                cap = StrokeCap.Round,
            )
            // Mid luminous beam body with luminance-opposing halo
            drawLine(
                color = strokeColors.midGlow.halo,
                start = origin,
                end = target,
                strokeWidth = midGlowWidth + haloPadPx,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = strokeColors.midGlow.stroke,
                start = origin,
                end = target,
                strokeWidth = midGlowWidth,
                cap = StrokeCap.Round,
            )
            // Segmented bright core with contrasting halo
            drawLine(
                color = coreColors.halo,
                start = origin,
                end = target,
                strokeWidth = coreWidth + haloPadPx,
                cap = StrokeCap.Round,
                pathEffect = dashEffect,
            )
            drawLine(
                color = coreColors.stroke,
                start = origin,
                end = target,
                strokeWidth = coreWidth,
                cap = StrokeCap.Round,
                pathEffect = dashEffect,
            )

            // Source hand glow anchor with contrasting halo
            drawCircle(
                color = strokeColors.sourceAnchor.halo,
                radius = sourceHaloRadius + dotHaloPadPx,
                center = origin,
            )
            drawCircle(
                color = strokeColors.sourceAnchor.stroke,
                radius = sourceHaloRadius,
                center = origin,
            )
            drawCircle(
                color = coreColors.halo,
                radius = sourceCoreRadius + dotHaloPadPx,
                center = origin,
            )
            drawCircle(
                color = coreColors.stroke,
                radius = sourceCoreRadius,
                center = origin,
            )

            // Concentric target rings at selection point with contrasting halos
            drawCircle(
                color = strokeColors.outerRing.halo,
                radius = targetOuterRadius,
                center = target,
                style = outerRingHaloStroke,
            )
            drawCircle(
                color = strokeColors.outerRing.stroke,
                radius = targetOuterRadius,
                center = target,
                style = outerRingStroke,
            )
            drawCircle(
                color = strokeColors.innerRing.halo,
                radius = targetInnerRadius,
                center = target,
                style = innerRingHaloStroke,
            )
            drawCircle(
                color = strokeColors.innerRing.stroke,
                radius = targetInnerRadius,
                center = target,
                style = innerRingStroke,
            )
            drawCircle(
                color = coreColors.halo,
                radius = targetCoreRadius + dotHaloPadPx,
                center = target,
            )
            drawCircle(
                color = coreColors.stroke,
                radius = targetCoreRadius,
                center = target,
            )
        }
    }
}
