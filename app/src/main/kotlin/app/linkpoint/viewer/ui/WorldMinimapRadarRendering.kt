package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelOverlayGrid
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.parcel.ParcelOverlaySnapshot
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapChatRanges
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapObjectDot
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MINIMAP_OVERLAY_SCRIM_ALPHA
import app.linkpoint.viewer.theme.MapCartographicPalette
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.RadarRingStyle
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementHelper
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementTracker
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.NonModalPanelFocusEffect
import app.linkpoint.viewer.ui.components.PIP_BOY_SHOUT_RING_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_WHISPER_RING_ALPHA
import app.linkpoint.viewer.ui.components.PipBoyMapTerrainScrimOverlay
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.TransitionPoliteAnnouncer
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.autoPilotAnnouncementLabels
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.pipBoyMapBackdropColor
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun resolveMiniMapPipColor(
    pip: MiniMapAvatarPip,
    friendColor: Color,
    blockedColor: Color,
    residentColor: Color,
    haloColor: Color,
): Color {
    if (pip.relationship == MiniMapRelationshipKind.BLOCKED) return blockedColor
    val customArgb = pip.customColorArgb
    if (customArgb != null) {
        return contrastSafeContactColor(
            colorArgb = customArgb,
            surface = haloColor,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    return when (pip.relationship) {
        MiniMapRelationshipKind.FRIEND -> friendColor
        MiniMapRelationshipKind.BLOCKED -> blockedColor
        MiniMapRelationshipKind.RESIDENT -> residentColor
    }
}

/** Reads the effective, reactive theme setting (including in-app overrides on all API levels). */
@Composable
internal fun rememberMinimapRadarContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    mapPalette: MapCartographicPalette,
): MinimapRadarContrastColors {
    val highContrast = LocalHighContrastEnabled.current
    return remember(colorScheme, extra, mapPalette, highContrast) {
        resolveMinimapRadarContrastColors(colorScheme, extra, mapPalette, highContrast)
    }
}

/** Resolved high-contrast foreground and halo pairs for the [WorldMinimapOverlay] radar layers. */
internal data class MinimapRadarContrastColors(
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
)

/**
 * Resolves opaque foregrounds and contrasting dual-layer halos for [WorldMinimapOverlay]
 * property lines, object dots, whisper/chat/shout range rings, camera FOV cone outline,
 * and active waypoint beacon line so every layer maintains >= 3.0:1 non-text contrast
 * (>= 4.5:1 when [highContrast] is enabled) over pure black, pure white, and
 * `surfaceContainerLow` backdrops across all palettes.
 */
internal fun resolveMinimapRadarContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    mapPalette: MapCartographicPalette,
    highContrast: Boolean = false,
): MinimapRadarContrastColors {
    val chromeFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
    fun haloFor(foreground: Color): Color = ColorContrast.bestOnColor(
        container = foreground,
        preferred = mapPalette.overlayScrim,
        alternate = mapPalette.overlayInk,
        minRatio = chromeFloor,
    )

    val propertyLineColor = colorScheme.onSurface.copy(alpha = 1f)
    val objectDotColor = colorScheme.onSurfaceVariant.copy(alpha = 1f)
    val shoutRingColor = colorScheme.tertiary.copy(alpha = 1f)
    val chatRingColor = colorScheme.primary.copy(alpha = 1f)
    val whisperRingColor = extra.ok.copy(alpha = 1f)
    val fovConeFillColor = colorScheme.primary.copy(alpha = 0.22f)
    val fovConeOutlineColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = colorScheme.surfaceContainerLow,
        minRatio = chromeFloor,
    )
    val waypointLineColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.tertiary,
        bg = colorScheme.surfaceContainerLow,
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
    )
}

/**
 * Resolves a contrast-verified Pip-Boy minimap shout ring color that preserves the dimmed
 * phosphor alpha where headroom permits while guaranteeing at least [ColorContrast.chromeFloor]
 * (`3.0:1` standard, `4.5:1` High Contrast) over both [shoutRingHalo] and [minimapBackdrop].
 */
internal fun resolvePipBoyMinimapShoutRingColor(
    shoutRingColor: Color,
    shoutRingHalo: Color,
    minimapBackdrop: Color,
    highContrast: Boolean,
): Color = ColorContrast.resolveInteractiveBorderColor(
    borderColor = shoutRingColor.copy(alpha = PIP_BOY_SHOUT_RING_ALPHA),
    backgrounds = listOf(shoutRingHalo.copy(alpha = 1f), minimapBackdrop.copy(alpha = 1f)),
    minRatio = ColorContrast.chromeFloor(highContrast),
    clampOpaque = true,
)

internal fun DrawScope.drawMiniMapAvatarPips(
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
) {
    val w = size.width
    val h = size.height
    for (pip in pips) {
        val (u, v) = MiniMapNavigation.projectToNormalized(
            worldX = pip.x,
            worldY = pip.y,
            centerX = viewCenterX,
            centerY = viewCenterY,
            zoom = zoom,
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
                    color = blockedColor,
                    topLeft = Offset(pt.x - half, pt.y - half),
                    size = Size(half * 2f, half * 2f),
                    style = Stroke(width = 1.75f),
                )
                val cross = 3.2f
                drawLine(
                    color = blockedColor,
                    start = Offset(pt.x - cross, pt.y - cross),
                    end = Offset(pt.x + cross, pt.y + cross),
                    strokeWidth = 1.75f,
                )
                drawLine(
                    color = blockedColor,
                    start = Offset(pt.x + cross, pt.y - cross),
                    end = Offset(pt.x - cross, pt.y + cross),
                    strokeWidth = 1.75f,
                )
                drawPipAltitudeCaret(pt = pt, altitude = pip.altitude, color = blockedColor, offsetPx = 8f)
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
