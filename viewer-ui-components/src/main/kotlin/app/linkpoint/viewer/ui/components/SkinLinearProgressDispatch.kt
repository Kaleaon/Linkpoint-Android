package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SkinProgressStyle

/**
 * Shared customization options passed into the 11 [SkinProgressStyle] linear renderers so both
 * [ThemedLinearProgressIndicator] (default heights & semantics) and [ThemedLinearTrack] (compact
 * heights, gradient brushes, test-tagged fill overlays, ceiling markers, and custom semantics)
 * share a single exhaustive rendering pipeline.
 */
@Immutable
internal data class LinearTrackRenderOptions(
    val fillBrush: Brush? = null,
    val fillModifier: Modifier = Modifier,
    val borderColor: Color? = null,
    val shape: Shape? = null,
    val height: Dp? = null,
    val markerFraction: Float? = null,
    val markerColor: Color = Color.Unspecified,
    val markerWidth: Dp = 2.dp,
    val exposeSemantics: Boolean = true,
) {
    companion object {
        val Default = LinearTrackRenderOptions()
    }
}

internal fun Modifier.linearProgressTrackSize(
    options: LinearTrackRenderOptions,
    defaultMinHeight: Dp,
): Modifier = if (options.height != null) {
    fillMaxWidth().height(options.height)
} else {
    defaultMinSize(minWidth = 240.dp, minHeight = defaultMinHeight)
}

/**
 * Attaches caller-supplied [modifier] (for example `Modifier.testTag("texture_console_vram_fill")`)
 * to a fill-sized transparent overlay node on Canvas-rendered [SkinProgressStyle] implementations.
 */
@Composable
internal fun BoxScope.LinearTrackFillModifierOverlay(
    clampedProgress: Float?,
    modifier: Modifier = Modifier,
) {
    if (modifier !== Modifier && clampedProgress != null && clampedProgress > 0f) {
        Box(
            modifier = modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction = clampedProgress),
        )
    }
}

/**
 * Renders an RTL-aware vertical ceiling marker over any [SkinProgressStyle] linear track when
 * [markerFraction] is finite.
 */
@Composable
internal fun BoxScope.LinearTrackCeilingMarkerOverlay(
    markerFraction: Float?,
    markerColor: Color,
    markerWidth: Dp,
) {
    val clampedMarker = markerFraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return
    Canvas(modifier = Modifier.fillMaxSize()) {
        val markerWidthPx = markerWidth.toPx().coerceAtLeast(1f)
        val rawX = if (layoutDirection == LayoutDirection.Rtl) {
            size.width * (1f - clampedMarker) - markerWidthPx
        } else {
            size.width * clampedMarker
        }
        val x = rawX.coerceIn(0f, (size.width - markerWidthPx).coerceAtLeast(0f))
        drawRect(
            color = markerColor,
            topLeft = Offset(x, 0f),
            size = Size(markerWidthPx, size.height),
        )
    }
}

/**
 * Exhaustive 11-style dispatcher shared by [ThemedLinearProgressIndicator] and [ThemedLinearTrack].
 *
 * Intentionally omits an `else` branch so adding a new [SkinProgressStyle] fails compilation
 * until every linear progress surface handles it.
 */
@Composable
internal fun DispatchThemedLinearProgress(
    progress: (() -> Float)?,
    modifier: Modifier,
    color: Color,
    trackColor: Color,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    when (look.controlProfile.progressStyle) {
        SkinProgressStyle.RETRO_BEVEL -> SkinRetroLinearProgressIndicatorInternal(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.MAC_AQUA_GEL -> SkinMacAquaLinearProgressIndicatorInternal(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.SKEUOMORPH_GROOVE -> SkinSkeuomorphLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.SEGMENTED_BLOCKS -> SkinSegmentedBlocksLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.SEGMENTED_PILLS -> SkinSegmentedPillsLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.CHAMFERED_HUD -> SkinChamferedHudLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.STARGATE_CHEVRONS -> SkinStargateChevronsLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.HAIRLINE_RULE -> SkinHairlineRuleLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.SHARP_BLOCK -> SkinSharpBlockLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.GLASS_SPECULAR -> SkinGlassSpecularLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )

        SkinProgressStyle.SOFT_ROUNDED -> SkinSoftRoundedLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            options = options,
        )
    }
}
