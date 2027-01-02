package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.ColorVisionPalette
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalColorVisionMode
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.MapCartographicPalette
import java.util.UUID

/**
 * Resolves a contrast-verified color for blocked avatar markers on both the world minimap and
 * People Radar, remapping to the Okabe-Ito-inspired error anchor when [colorVisionMode] is active
 * and clamping contrast against the opaque [haloColor] to at least [chromeFloor] in all modes.
 */
fun resolveBlockedRadarMarkerColor(
    blockedColor: Color,
    haloColor: Color,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): Color {
    val opaqueHalo = haloColor.copy(alpha = 1f)
    val isLightBackdrop = ColorContrast.relativeLuminance(opaqueHalo) > 0.35
    val rawColor = ColorVisionPalette.errorAnchor(colorVisionMode, isLight = isLightBackdrop)
        ?: blockedColor.copy(alpha = 1f)
    return ColorContrast.ensureMinContrast(rawColor, opaqueHalo, chromeFloor)
}

fun resolveMiniMapPipColor(
    pip: MiniMapAvatarPip,
    friendColor: Color,
    blockedColor: Color,
    residentColor: Color,
    haloColor: Color,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): Color {
    val isLightBackdrop = ColorContrast.relativeLuminance(haloColor) > 0.35
    if (pip.relationship == MiniMapRelationshipKind.BLOCKED) {
        return resolveBlockedRadarMarkerColor(
            blockedColor = blockedColor,
            haloColor = haloColor,
            colorVisionMode = colorVisionMode,
            chromeFloor = chromeFloor,
        )
    }
    val customArgb = pip.customColorArgb
    if (customArgb != null) {
        val effectiveArgb = if (colorVisionMode.isActive) {
            val remapped = ColorVisionPalette.remapCustomColor(
                color = Color(customArgb),
                mode = colorVisionMode,
                isLight = isLightBackdrop,
            )
            (
                (0xFF shl 24) or
                    ((remapped.red * 255f).toInt().coerceIn(0, 255) shl 16) or
                    ((remapped.green * 255f).toInt().coerceIn(0, 255) shl 8) or
                    (remapped.blue * 255f).toInt().coerceIn(0, 255)
                ).toLong()
        } else {
            customArgb
        }
        return contrastSafeContactColor(
            colorArgb = effectiveArgb,
            surface = haloColor,
            minRatio = chromeFloor,
        )
    }
    return when (pip.relationship) {
        MiniMapRelationshipKind.FRIEND -> {
            val anchor = ColorVisionPalette.okAnchor(colorVisionMode, isLight = isLightBackdrop)
            if (anchor != null) {
                ColorContrast.ensureMinContrast(anchor, haloColor, chromeFloor)
            } else {
                friendColor
            }
        }

        MiniMapRelationshipKind.BLOCKED -> resolveBlockedRadarMarkerColor(
            blockedColor = blockedColor,
            haloColor = haloColor,
            colorVisionMode = colorVisionMode,
            chromeFloor = chromeFloor,
        )

        MiniMapRelationshipKind.RESIDENT -> residentColor
    }
}

/** Reads the effective, reactive theme setting (including in-app overrides on all API levels). */
@Composable
fun rememberMinimapRadarContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    mapPalette: MapCartographicPalette,
    radarSurfaceColor: Color = colorScheme.surfaceContainerLow,
): MinimapRadarContrastColors {
    val highContrast = LocalHighContrastEnabled.current
    val colorVisionMode = LocalColorVisionMode.current
    return remember(colorScheme, extra, mapPalette, highContrast, colorVisionMode, radarSurfaceColor) {
        resolveMinimapRadarContrastColors(
            colorScheme = colorScheme,
            extra = extra,
            mapPalette = mapPalette,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
            radarSurfaceColor = radarSurfaceColor,
        )
    }
}

/** Resolved high-contrast foreground and halo pairs for the [WorldMinimapOverlay] radar layers. */
data class MinimapRadarContrastColors(
    val propertyLineColor: Color,
    val propertyLineHalo: Color,
    val objectDotColor: Color,
    val objectDotHalo: Color,
    val shoutRingColor: Color,
    val shoutRingHalo: Color,
    val chatRingColor: Color,
    val chatRingHalo: Color,
    val whisperRingColor: Color,
    val whisperRingHalo: Color,
    val fovConeFillColor: Color,
    val fovConeOutlineColor: Color,
    val fovConeOutlineHalo: Color,
    val waypointLineColor: Color,
    val waypointLineHalo: Color,
    val trackingLineColor: Color,
    val trackingLineHalo: Color,
)

/**
 * Resolves opaque foregrounds and contrasting dual-layer halos for [WorldMinimapOverlay]
 * property lines, object dots, whisper/chat/shout range rings, camera FOV cone outline,
 * active waypoint beacon line, and tracked resident line/reticle so every layer maintains
 * >= 3.0:1 non-text contrast (>= 4.5:1 when [highContrast] is enabled) over pure black,
 * pure white, and `surfaceContainerLow` backdrops across all palettes.
 */
fun resolveMinimapRadarContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    mapPalette: MapCartographicPalette,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    radarSurfaceColor: Color = colorScheme.surfaceContainerLow,
): MinimapRadarContrastColors {
    val chromeFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
    fun haloFor(foreground: Color): Color {
        val darkForeground = ColorContrast.relativeLuminance(foreground.copy(alpha = 1f)) < 0.35
        return ColorContrast.bestOnColor(
            container = foreground,
            preferred = if (darkForeground) mapPalette.overlayInk else mapPalette.overlayScrim,
            alternate = if (darkForeground) mapPalette.overlayScrim else mapPalette.overlayInk,
            minRatio = chromeFloor,
        )
    }

    val propertyLineColor = colorScheme.onSurface.copy(alpha = 1f)
    val objectDotColor = colorScheme.onSurfaceVariant.copy(alpha = 1f)
    val shoutRingRaw = ColorVisionPalette.warnAnchor(colorVisionMode, extra.isLight)
        ?: colorScheme.tertiary.copy(alpha = 1f)
    val chatRingRaw = ColorVisionPalette.infoAnchor(colorVisionMode, extra.isLight)
        ?: colorScheme.primary.copy(alpha = 1f)
    val whisperRingRaw = ColorVisionPalette.okAnchor(colorVisionMode, extra.isLight)
        ?: extra.ok.copy(alpha = 1f)
    val shoutRingColor = if (colorVisionMode.isActive) {
        ColorContrast.ensureMinContrast(shoutRingRaw, radarSurfaceColor, chromeFloor)
    } else {
        shoutRingRaw
    }
    val chatRingColor = if (colorVisionMode.isActive) {
        ColorContrast.ensureMinContrast(chatRingRaw, radarSurfaceColor, chromeFloor)
    } else {
        chatRingRaw
    }
    val whisperRingColor = if (colorVisionMode.isActive) {
        ColorContrast.ensureMinContrast(whisperRingRaw, radarSurfaceColor, chromeFloor)
    } else {
        whisperRingRaw
    }
    val fovConeFillColor = chatRingColor.copy(alpha = 0.22f)
    val fovConeOutlineColor = ColorContrast.ensureMinContrast(
        fg = chatRingColor,
        bg = radarSurfaceColor,
        minRatio = chromeFloor,
    )
    val waypointRaw = ColorVisionPalette.errorAnchor(colorVisionMode, extra.isLight)
        ?: colorScheme.tertiary
    val waypointLineColor = ColorContrast.ensureMinContrast(
        fg = waypointRaw,
        bg = radarSurfaceColor,
        minRatio = chromeFloor,
    )
    val trackingRaw = ColorVisionPalette.warnAnchor(colorVisionMode, extra.isLight)
        ?: extra.warn.copy(alpha = 1f)
    val trackingLineColor = ColorContrast.ensureMinContrast(
        fg = trackingRaw,
        bg = radarSurfaceColor,
        minRatio = chromeFloor,
    )

    return MinimapRadarContrastColors(
        propertyLineColor = propertyLineColor,
        propertyLineHalo = haloFor(propertyLineColor),
        objectDotColor = objectDotColor,
        objectDotHalo = haloFor(objectDotColor),
        shoutRingColor = shoutRingColor,
        shoutRingHalo = haloFor(shoutRingColor),
        chatRingColor = chatRingColor,
        chatRingHalo = haloFor(chatRingColor),
        whisperRingColor = whisperRingColor,
        whisperRingHalo = haloFor(whisperRingColor),
        fovConeFillColor = fovConeFillColor,
        fovConeOutlineColor = fovConeOutlineColor,
        fovConeOutlineHalo = haloFor(fovConeOutlineColor),
        waypointLineColor = waypointLineColor,
        waypointLineHalo = haloFor(waypointLineColor),
        trackingLineColor = trackingLineColor,
        trackingLineHalo = haloFor(trackingLineColor),
    )
}

/** Resolved opaque halo, fill, and inner dot colors for a minimap 3D spatial pin marker. */
@Immutable
data class SpatialPinMarkerColors(
    val haloColor: Color,
    val fillColor: Color,
    val innerDotColor: Color,
)

/**
 * Resolves contrast-clamped opaque colors for a persistent 3D spatial pin marker on
 * [WorldMinimapOverlay], preserving the raw [pinColorArgb] hue whenever it already meets
 * [ColorContrast.chromeFloor] against the opaque [haloBackdrop] (`cs.background`).
 */
fun resolveSpatialPinMarkerColors(
    pinColorArgb: Int,
    haloBackdrop: Color,
    highContrast: Boolean = false,
): SpatialPinMarkerColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueHalo = haloBackdrop.copy(alpha = 1f)
    val rawFill = Color(pinColorArgb).copy(alpha = 1f)
    val fillColor = ColorContrast.ensureMinContrast(
        fg = rawFill,
        bg = opaqueHalo,
        minRatio = chromeFloor,
    )
    val innerDotColor = ColorContrast.bestOnColor(
        container = fillColor,
        preferred = ColorContrast.WHITE,
        alternate = ColorContrast.BLACK,
        minRatio = chromeFloor,
    )
    return SpatialPinMarkerColors(
        haloColor = opaqueHalo,
        fillColor = fillColor,
        innerDotColor = innerDotColor,
    )
}

/**
 * Resolves a contrast-verified Pip-Boy minimap range ring color that preserves [preferredAlpha]
 * where headroom permits while guaranteeing at least [ColorContrast.chromeFloor] (`3.0:1`
 * standard, `4.5:1` High Contrast) over both [ringHalo] and [minimapBackdrop].
 */
fun resolvePipBoyMinimapRingColor(
    ringColor: Color,
    preferredAlpha: Float,
    ringHalo: Color,
    minimapBackdrop: Color,
    highContrast: Boolean,
): Color = ColorContrast.resolveInteractiveBorderColor(
    borderColor = ringColor.copy(alpha = preferredAlpha.coerceIn(0f, 1f)),
    backgrounds = listOf(ringHalo.copy(alpha = 1f), minimapBackdrop.copy(alpha = 1f)),
    minRatio = ColorContrast.chromeFloor(highContrast),
    clampOpaque = true,
)

fun DrawScope.drawMiniMapAvatarPips(
    pips: List<MiniMapAvatarPip>,
    selectedId: UUID?,
    viewCenterX: Float,
    viewCenterY: Float,
    zoom: app.linkpoint.core.scene.MiniMapZoom,
    rotateWithCamera: Boolean,
    cameraYawRad: Float,
    friendColor: Color,
    blockedColor: Color,
    residentColor: Color,
    haloColor: Color,
    scratchPipHaloPath: Path,
    scratchPipFillPath: Path,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
) = drawMiniMapAvatarPips(
    pips = pips,
    selectedId = selectedId,
    viewCenterX = viewCenterX,
    viewCenterY = viewCenterY,
    spanMeters = zoom.spanMeters,
    rotateWithCamera = rotateWithCamera,
    cameraYawRad = cameraYawRad,
    friendColor = friendColor,
    blockedColor = blockedColor,
    residentColor = residentColor,
    haloColor = haloColor,
    scratchPipHaloPath = scratchPipHaloPath,
    scratchPipFillPath = scratchPipFillPath,
    colorVisionMode = colorVisionMode,
    chromeFloor = chromeFloor,
)

fun DrawScope.drawMiniMapAvatarPips(
    pips: List<MiniMapAvatarPip>,
    selectedId: UUID?,
    viewCenterX: Float,
    viewCenterY: Float,
    spanMeters: Float,
    rotateWithCamera: Boolean,
    cameraYawRad: Float,
    friendColor: Color,
    blockedColor: Color,
    residentColor: Color,
    haloColor: Color,
    scratchPipHaloPath: Path,
    scratchPipFillPath: Path,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
) {
    val w = size.width
    val h = size.height
    for (pip in pips) {
        val (u, v) = MiniMapNavigation.projectToNormalized(
            worldX = pip.x,
            worldY = pip.y,
            centerX = viewCenterX,
            centerY = viewCenterY,
            spanMeters = spanMeters,
            rotateWithCamera = rotateWithCamera,
            cameraYawRad = cameraYawRad,
        )
        if (u !in 0.04f..0.96f || v !in 0.04f..0.96f) continue
        val pt = Offset(u * w, v * h)
        val pipColor = resolveMiniMapPipColor(
            pip = pip,
            friendColor = friendColor,
            blockedColor = blockedColor,
            residentColor = residentColor,
            haloColor = haloColor,
            colorVisionMode = colorVisionMode,
            chromeFloor = chromeFloor,
        )
        if (selectedId == pip.id) {
            drawCircle(color = haloColor.copy(alpha = 0.72f), radius = 11f, center = pt)
            drawCircle(color = pipColor, radius = 11f, center = pt, style = Stroke(width = 2.2f))
        }

        when (pip.relationship) {
            MiniMapRelationshipKind.FRIEND -> {
                scratchPipHaloPath.reset()
                scratchPipHaloPath.moveTo(pt.x, pt.y - 7.5f)
                scratchPipHaloPath.lineTo(pt.x + 7.5f, pt.y)
                scratchPipHaloPath.lineTo(pt.x, pt.y + 7.5f)
                scratchPipHaloPath.lineTo(pt.x - 7.5f, pt.y)
                scratchPipHaloPath.close()

                scratchPipFillPath.reset()
                scratchPipFillPath.moveTo(pt.x, pt.y - 5.5f)
                scratchPipFillPath.lineTo(pt.x + 5.5f, pt.y)
                scratchPipFillPath.lineTo(pt.x, pt.y + 5.5f)
                scratchPipFillPath.lineTo(pt.x - 5.5f, pt.y)
                scratchPipFillPath.close()

                drawPath(scratchPipHaloPath, color = haloColor)
                drawPath(scratchPipFillPath, color = pipColor)
                drawPath(scratchPipFillPath, color = haloColor, style = Stroke(width = 1f))
                drawPipAltitudeCaret(pt = pt, altitude = pip.altitude, color = pipColor, offsetPx = 8.5f)
            }

            MiniMapRelationshipKind.BLOCKED -> {
                val haloHalf = 6.5f
                val half = 5f
                drawRect(
                    color = haloColor,
                    topLeft = Offset(pt.x - haloHalf, pt.y - haloHalf),
                    size = Size(haloHalf * 2f, haloHalf * 2f),
                )
                drawRect(
                    color = pipColor,
                    topLeft = Offset(pt.x - half, pt.y - half),
                    size = Size(half * 2f, half * 2f),
                    style = Stroke(width = 1.75f),
                )
                val cross = 3.2f
                drawLine(
                    color = pipColor,
                    start = Offset(pt.x - cross, pt.y - cross),
                    end = Offset(pt.x + cross, pt.y + cross),
                    strokeWidth = 1.75f,
                )
                drawLine(
                    color = pipColor,
                    start = Offset(pt.x + cross, pt.y - cross),
                    end = Offset(pt.x - cross, pt.y + cross),
                    strokeWidth = 1.75f,
                )
                drawPipAltitudeCaret(pt = pt, altitude = pip.altitude, color = pipColor, offsetPx = 8f)
            }

            MiniMapRelationshipKind.RESIDENT -> {
                when (pip.altitude) {
                    AltitudeRelation.LEVEL -> {
                        drawCircle(haloColor, radius = 5.5f, center = pt)
                        drawCircle(pipColor, radius = 4f, center = pt)
                    }

                    AltitudeRelation.ABOVE -> {
                        scratchPipHaloPath.reset()
                        scratchPipHaloPath.moveTo(pt.x, pt.y - 6.8f)
                        scratchPipHaloPath.lineTo(pt.x - 6f, pt.y + 5.2f)
                        scratchPipHaloPath.lineTo(pt.x + 6f, pt.y + 5.2f)
                        scratchPipHaloPath.close()

                        scratchPipFillPath.reset()
                        scratchPipFillPath.moveTo(pt.x, pt.y - 5f)
                        scratchPipFillPath.lineTo(pt.x - 4.5f, pt.y + 4f)
                        scratchPipFillPath.lineTo(pt.x + 4.5f, pt.y + 4f)
                        scratchPipFillPath.close()

                        drawPath(scratchPipHaloPath, color = haloColor)
                        drawPath(scratchPipFillPath, color = pipColor)
                    }

                    AltitudeRelation.BELOW -> {
                        scratchPipHaloPath.reset()
                        scratchPipHaloPath.moveTo(pt.x, pt.y + 6.8f)
                        scratchPipHaloPath.lineTo(pt.x - 6f, pt.y - 5.2f)
                        scratchPipHaloPath.lineTo(pt.x + 6f, pt.y - 5.2f)
                        scratchPipHaloPath.close()

                        scratchPipFillPath.reset()
                        scratchPipFillPath.moveTo(pt.x, pt.y + 5f)
                        scratchPipFillPath.lineTo(pt.x - 4.5f, pt.y - 4f)
                        scratchPipFillPath.lineTo(pt.x + 4.5f, pt.y - 4f)
                        scratchPipFillPath.close()

                        drawPath(scratchPipHaloPath, color = haloColor)
                        drawPath(scratchPipFillPath, color = pipColor)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawPipAltitudeCaret(
    pt: Offset,
    altitude: AltitudeRelation,
    color: Color,
    offsetPx: Float,
) {
    when (altitude) {
        AltitudeRelation.LEVEL -> Unit

        AltitudeRelation.ABOVE -> {
            val yTip = pt.y - offsetPx - 3f
            val yBase = pt.y - offsetPx
            drawLine(color, Offset(pt.x - 3f, yBase), Offset(pt.x, yTip), strokeWidth = 1.5f)
            drawLine(color, Offset(pt.x, yTip), Offset(pt.x + 3f, yBase), strokeWidth = 1.5f)
        }

        AltitudeRelation.BELOW -> {
            val yTip = pt.y + offsetPx + 3f
            val yBase = pt.y + offsetPx
            drawLine(color, Offset(pt.x - 3f, yBase), Offset(pt.x, yTip), strokeWidth = 1.5f)
            drawLine(color, Offset(pt.x, yTip), Offset(pt.x + 3f, yBase), strokeWidth = 1.5f)
        }
    }
}

/**
 * Draws a high-contrast dual-layer center crosshair on the minimap radar canvas while D-pad
 * capture is active or while the viewport is panned away from the user's avatar.
 */
fun DrawScope.drawMinimapTargetCrosshair(
    accentColor: Color,
    haloColor: Color,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
) {
    val opaqueHalo = haloColor.copy(alpha = 1f)
    val foreground = ColorContrast.ensureMinContrast(
        fg = accentColor.copy(alpha = 1f),
        bg = opaqueHalo,
        minRatio = chromeFloor,
    )
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val center = Offset(cx, cy)
    val gap = 4.5f
    val arm = 11.5f
    val haloWidth = 3.6f
    val fgWidth = 1.8f

    // Halo pass for >= 3.0:1 / 4.5:1 contrast over any terrain or parcel backdrop
    drawLine(opaqueHalo, Offset(cx - arm, cy), Offset(cx - gap, cy), strokeWidth = haloWidth)
    drawLine(opaqueHalo, Offset(cx + gap, cy), Offset(cx + arm, cy), strokeWidth = haloWidth)
    drawLine(opaqueHalo, Offset(cx, cy - arm), Offset(cx, cy - gap), strokeWidth = haloWidth)
    drawLine(opaqueHalo, Offset(cx, cy + gap), Offset(cx, cy + arm), strokeWidth = haloWidth)
    drawCircle(opaqueHalo, radius = gap, center = center, style = Stroke(width = haloWidth))

    // Foreground pass
    drawLine(foreground, Offset(cx - arm, cy), Offset(cx - gap, cy), strokeWidth = fgWidth)
    drawLine(foreground, Offset(cx + gap, cy), Offset(cx + arm, cy), strokeWidth = fgWidth)
    drawLine(foreground, Offset(cx, cy - arm), Offset(cx, cy - gap), strokeWidth = fgWidth)
    drawLine(foreground, Offset(cx, cy + gap), Offset(cx, cy + arm), strokeWidth = fgWidth)
    drawCircle(foreground, radius = gap, center = center, style = Stroke(width = fgWidth))
    drawCircle(opaqueHalo, radius = 2.4f, center = center)
    drawCircle(foreground, radius = 1.4f, center = center)
}
