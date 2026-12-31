package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

@Immutable
internal data class ResolvedRegionHealthBadgeStyle(
    val dotColor: Color,
    val dotShape: Shape,
    val dotBorder: BorderStroke?,
    val labelColor: Color,
)

internal fun resolveRegionHealthBadgeStyle(
    health: MapTiles.RegionHealth,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highContrast: Boolean,
    hostBackdropColor: Color? = null,
): ResolvedRegionHealthBadgeStyle {
    val effectiveHighContrast = highContrast || look.highContrast
    val textFloor = maxOf(look.textFloor, ColorContrast.textFloor(effectiveHighContrast))
    val chromeFloor = maxOf(look.chromeFloor, ColorContrast.chromeFloor(effectiveHighContrast))
    val dotColor = if (health == MapTiles.RegionHealth.ONLINE) {
        colorScheme.primary
    } else {
        colorScheme.error
    }
    val preferredLabelColor = if (
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        look.liquidGlassSecondaryForeground != Color.Unspecified &&
        look.liquidGlassSecondaryForeground != Color.Transparent
    ) {
        look.liquidGlassSecondaryForeground
    } else {
        colorScheme.onSurfaceVariant
    }
    val normalizedHostBackdrop = hostBackdropColor
        ?.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
        ?.let { bg ->
            if (bg.alpha < 1f) ColorContrast.compositeOver(bg, colorScheme.surface) else bg.copy(alpha = 1f)
        }
    val hostBackdrops = if (normalizedHostBackdrop != null) {
        val hostIsLight = ColorContrast.isLightSurface(normalizedHostBackdrop)
        buildList {
            add(normalizedHostBackdrop)
            when (look.surfaceTreatment) {
                SurfaceTreatment.GLOSS -> {
                    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme)
                    add(ColorContrast.aeroGlossCompositedSurface(normalizedHostBackdrop, glossHighlight))
                    if (ColorContrast.isLightSurface(look.glossCardSurface) == hostIsLight) {
                        add(look.glossCardSurface)
                    }
                }

                SurfaceTreatment.FROSTED -> {
                    look.frostedCardEnvelope
                        .filter { ColorContrast.isLightSurface(it) == hostIsLight }
                        .forEach(::add)
                }

                SurfaceTreatment.STANDARD,
                SurfaceTreatment.BEVEL,
                SurfaceTreatment.AQUA_PORCELAIN,
                -> Unit
            }
        }.distinct()
    } else {
        (look.cardContrastBackdrops + colorScheme.surface).distinct()
    }
    val labelColor = if (normalizedHostBackdrop != null && look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        val glossHighlight = ColorContrast.specularHighlightFor(colorScheme)
        val glossChecked = ColorContrast.bestOnGlossedColor(
            base = normalizedHostBackdrop,
            highlight = glossHighlight,
            preferred = preferredLabelColor,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
        ColorContrast.ensureMinContrastAgainstAll(
            fg = glossChecked,
            backgrounds = hostBackdrops,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = preferredLabelColor,
            backgrounds = hostBackdrops,
            minRatio = textFloor,
        )
    }
    val needsDotBorder = effectiveHighContrast || look.chromeProfile == ChromeProfile.BRUTALIST
    val dotBorder = if (needsDotBorder) {
        val baseBorderColor = look.resolveInteractiveBorderColor(
            color = look.controlBorder,
            containerColor = dotColor,
            extraBackgrounds = hostBackdrops,
            clampOpaque = true,
        )
        val checkedBorderColor = ColorContrast.resolveInteractiveBorderColor(
            borderColor = baseBorderColor,
            backgrounds = hostBackdrops,
            minRatio = chromeFloor,
            clampOpaque = true,
        )
        look.borderStroke(
            color = checkedBorderColor,
            width = look.controlBorderWidth,
            enforceContrast = false,
        )
    } else {
        null
    }
    return ResolvedRegionHealthBadgeStyle(
        dotColor = dotColor,
        dotShape = look.hudStatusIndicatorShape,
        dotBorder = dotBorder,
        labelColor = labelColor,
    )
}

/**
 * Compact status indicator showing whether a region is Online or Offline based on fresh
 * [MapBlockInfo] data. Renders nothing when [health] is [MapTiles.RegionHealth.UNKNOWN].
 */
@Composable
fun RegionHealthBadge(
    health: MapTiles.RegionHealth,
    modifier: Modifier = Modifier,
    testTag: String = "teleport_region_health_badge",
) {
    if (!MapTiles.showsDestinationBadge(health)) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val hostBackdropColor = LocalThemedSurfaceBackdropColor.current
    val density = look.densityTokens
    val style = resolveRegionHealthBadgeStyle(
        health = health,
        look = look,
        colorScheme = cs,
        highContrast = highContrast,
        hostBackdropColor = hostBackdropColor,
    )
    val dotSize = scaledAvatarSize(8.dp)
    val healthLabel = if (health == MapTiles.RegionHealth.ONLINE) {
        viewerStringResource("world_map_sim_status_online", "Online")
    } else {
        viewerStringResource("world_map_sim_status_offline", "Offline")
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        modifier = modifier
            .clearAndSetSemantics {
                contentDescription = healthLabel
                this.testTag = testTag
            },
    ) {
        Box(
            modifier = Modifier
                .size(dotSize)
                .clip(style.dotShape)
                .background(style.dotColor)
                .then(
                    if (style.dotBorder != null) {
                        Modifier.themedBorder(
                            border = style.dotBorder,
                            shape = style.dotShape,
                            allowOnTonal = true,
                        )
                    } else {
                        Modifier
                    },
                ),
        )
        Text(
            text = healthLabel,
            style = MaterialTheme.typography.labelSmall,
            color = style.labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Convenience overload that evaluates [MapTiles.regionHealth] from held [MapBlockInfo] data
 * and omits the badge whenever the verdict is [MapTiles.RegionHealth.UNKNOWN].
 */
@Composable
fun RegionHealthBadge(
    block: MapBlockInfo?,
    fetchedAtMs: Long,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
    testTag: String = "teleport_region_health_badge",
) {
    val health = MapTiles.regionHealth(block, fetchedAtMs, nowMs)
    RegionHealthBadge(
        health = health,
        modifier = modifier,
        testTag = testTag,
    )
}
