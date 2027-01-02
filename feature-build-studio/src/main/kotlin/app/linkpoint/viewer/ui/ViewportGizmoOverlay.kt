package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.shared.GizmoAxis
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.MeasurePinId
import app.linkpoint.viewer.world.shared.ProjectedAvatarSilhouette
import app.linkpoint.viewer.world.shared.ProjectedAxisHandle
import app.linkpoint.viewer.world.shared.ProjectedClearanceSpan
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedHiddenSelectionOutline
import app.linkpoint.viewer.world.shared.ProjectedIkEffector
import app.linkpoint.viewer.world.shared.ProjectedJointPin
import app.linkpoint.viewer.world.shared.ProjectedLightRadiusSphere
import app.linkpoint.viewer.world.shared.ProjectedMeasurePin
import app.linkpoint.viewer.world.shared.ProjectedMeasureRuler
import app.linkpoint.viewer.world.shared.ProjectedTerrainBrushRing
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Resolved semantic color set for [ViewportGizmoOverlay] axes, avatar clearance silhouettes,
 * and blocked terrain brush rings, remapped to Okabe-Ito-inspired anchors when [ColorVisionMode]
 * is active.
 */
@androidx.compose.runtime.Immutable
data class ViewportGizmoColors(
    val axisColorX: Color,
    val axisColorY: Color,
    val axisColorZ: Color,
    val haloColor: Color,
    val highlightColor: Color,
    val avatarOkColor: Color,
    val avatarWarnColor: Color,
    val blockedTerrainRingColor: Color,
)

fun resolveViewportGizmoColors(
    colorScheme: ColorScheme,
    extra: app.linkpoint.viewer.theme.LinkpointColors,
    colorVisionMode: app.linkpoint.viewer.theme.ColorVisionMode = app.linkpoint.viewer.theme.ColorVisionMode.OFF,
    chromeFloor: Double = app.linkpoint.viewer.theme.ColorContrast.WCAG_AA_CHROME,
): ViewportGizmoColors {
    val haloColor = extra.reticleHalo
    if (!colorVisionMode.isActive) {
        return ViewportGizmoColors(
            axisColorX = colorScheme.error,
            axisColorY = extra.ok,
            axisColorZ = extra.info,
            haloColor = haloColor,
            highlightColor = extra.warn,
            avatarOkColor = extra.ok,
            avatarWarnColor = colorScheme.error,
            blockedTerrainRingColor = colorScheme.error,
        )
    }
    val isLightHalo = app.linkpoint.viewer.theme.ColorContrast.relativeLuminance(haloColor) > 0.35
    val cvdError = app.linkpoint.viewer.theme.ColorVisionPalette.errorAnchor(colorVisionMode, isLightHalo)
        ?.let {
            app.linkpoint.viewer.theme.ColorContrast.ensureMinContrast(
                it,
                haloColor,
                chromeFloor,
            )
        } ?: colorScheme.error
    val cvdOk = app.linkpoint.viewer.theme.ColorVisionPalette.okAnchor(colorVisionMode, isLightHalo)
        ?.let {
            app.linkpoint.viewer.theme.ColorContrast.ensureMinContrast(
                it,
                haloColor,
                chromeFloor,
            )
        } ?: extra.ok
    val cvdInfo = app.linkpoint.viewer.theme.ColorVisionPalette.infoAnchor(colorVisionMode, isLightHalo)
        ?.let {
            app.linkpoint.viewer.theme.ColorContrast.ensureMinContrast(
                it,
                haloColor,
                chromeFloor,
            )
        } ?: extra.info
    val cvdWarn = app.linkpoint.viewer.theme.ColorVisionPalette.warnAnchor(colorVisionMode, isLightHalo)
        ?.let {
            app.linkpoint.viewer.theme.ColorContrast.ensureMinContrast(
                it,
                haloColor,
                chromeFloor,
            )
        } ?: extra.warn
    return ViewportGizmoColors(
        axisColorX = cvdError,
        axisColorY = cvdOk,
        axisColorZ = cvdInfo,
        haloColor = haloColor,
        highlightColor = cvdWarn,
        avatarOkColor = cvdOk,
        avatarWarnColor = cvdError,
        blockedTerrainRingColor = cvdError,
    )
}

data class ViewportGizmoCompositionMetrics(
    var overlayCompositions: Int = 0,
)

val LocalViewportGizmoCompositionMetrics =
    staticCompositionLocalOf<ViewportGizmoCompositionMetrics?> { null }

private data class LightRadiusBadgeModel(
    val localId: Long,
    val radiusMeters: Float,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
)

private data class MeasureRulerBadgeModel(
    val totalMeters: Float,
    val deltaX: Float,
    val deltaY: Float,
    val deltaZ: Float,
)

private data class ClearanceBadgeModel(
    val index: Int,
    val axis: GizmoAxis,
    val gapMeters: Float,
)

private data class AvatarSilhouetteBadgeModel(
    val heightMeters: Float,
    val clearanceInsufficient: Boolean,
    val measuredVerticalClearanceMeters: Float?,
)

private data class TerrainBrushBadgeModel(
    val isBlocked: Boolean,
    val isSampleMode: Boolean,
    val sampleCenterZ: Float,
    val lockedHeightMeters: Float?,
    val actionLabel: String,
    val radiusMeters: Float,
)

private data class GizmoModeBarModel(
    val mode: GizmoMode,
    val coordFrame: GizmoCoordFrame,
    val snapEnabled: Boolean,
    val showAvatarSilhouette: Boolean,
    val avatarHeightMeters: Float,
    val hasBothMeasurePins: Boolean,
    val hasAnyMeasurePin: Boolean,
)

private data class GizmoStructuralUiState(
    val lightRadiusBadges: List<LightRadiusBadgeModel>,
    val deltaText: String?,
    val measureRulerBadge: MeasureRulerBadgeModel?,
    val showMeasurePinAHint: Boolean,
    val clearanceBadges: List<ClearanceBadgeModel>,
    val avatarSilhouetteBadge: AvatarSilhouetteBadgeModel?,
    val terrainBrushBadge: TerrainBrushBadgeModel?,
    val modeBar: GizmoModeBarModel?,
)

private fun buildGizmoStructuralUiState(state: ProjectedGizmoState): GizmoStructuralUiState {
    val lightRadiusBadges = if (state.lightRadiusSpheres.isEmpty()) {
        emptyList()
    } else {
        state.lightRadiusSpheres.mapNotNull { sphere ->
            if (sphere.labelScreenX == null || sphere.labelScreenY == null) {
                null
            } else {
                LightRadiusBadgeModel(
                    localId = sphere.localId,
                    radiusMeters = sphere.radiusMeters,
                    colorR = sphere.colorR,
                    colorG = sphere.colorG,
                    colorB = sphere.colorB,
                )
            }
        }
    }
    val deltaText = state.deltaLabel?.takeIf { it.isNotBlank() }
    val isMeasureMode = state.mode == GizmoMode.MEASURE && !state.isPoserMode
    val measure = if (isMeasureMode) state.measureState else null
    val ruler = measure?.ruler
    val measureRulerBadge = if (ruler != null && ruler.hasSegment && deltaText == null) {
        MeasureRulerBadgeModel(
            totalMeters = ruler.totalMeters,
            deltaX = ruler.deltaX,
            deltaY = ruler.deltaY,
            deltaZ = ruler.deltaZ,
        )
    } else {
        null
    }
    val showMeasurePinAHint = ruler != null && !ruler.hasSegment && ruler.pointA != null && deltaText == null
    val clearanceBadges = if (measure == null || measure.clearanceSpans.isEmpty()) {
        emptyList()
    } else {
        measure.clearanceSpans.take(MAX_VISIBLE_CLEARANCE_BADGES).mapIndexed { index, span ->
            ClearanceBadgeModel(
                index = index,
                axis = span.axis,
                gapMeters = span.gapMeters,
            )
        }
    }
    val avatarSilhouetteBadge = measure?.avatarSilhouette?.let { silhouette ->
        AvatarSilhouetteBadgeModel(
            heightMeters = silhouette.heightMeters,
            clearanceInsufficient = silhouette.clearanceInsufficient,
            measuredVerticalClearanceMeters = silhouette.measuredVerticalClearanceMeters,
        )
    }
    val terrainBrushBadge = state.terrainBrush?.let { brush ->
        TerrainBrushBadgeModel(
            isBlocked = brush.isBlocked,
            isSampleMode = brush.isSampleMode,
            sampleCenterZ = if (brush.isSampleMode) brush.centerWorld.z else 0f,
            lockedHeightMeters = brush.lockedHeightMeters,
            actionLabel = brush.actionLabel,
            radiusMeters = brush.radiusMeters,
        )
    }
    val modeBar = if (!state.isPoserMode && state.terrainBrush == null) {
        val barMeasure = if (state.mode == GizmoMode.MEASURE) state.measureState else null
        GizmoModeBarModel(
            mode = state.mode,
            coordFrame = state.coordFrame,
            snapEnabled = state.snapEnabled,
            showAvatarSilhouette = barMeasure?.showAvatarSilhouette == true,
            avatarHeightMeters = barMeasure?.avatarHeightMeters
                ?: app.linkpoint.viewer.world.shared.ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
            hasBothMeasurePins = barMeasure?.ruler?.hasSegment == true,
            hasAnyMeasurePin = barMeasure?.ruler != null,
        )
    } else {
        null
    }
    return GizmoStructuralUiState(
        lightRadiusBadges = lightRadiusBadges,
        deltaText = deltaText,
        measureRulerBadge = measureRulerBadge,
        showMeasurePinAHint = showMeasurePinAHint,
        clearanceBadges = clearanceBadges,
        avatarSilhouetteBadge = avatarSilhouetteBadge,
        terrainBrushBadge = terrainBrushBadge,
        modeBar = modeBar,
    )
}

/**
 * Shared screen-projected 3D gizmo overlay layered beside `ProjectedWorldLabelOverlay` and
 * `StylusHoverReticleOverlay` in `WorldScreen`.
 *
 * Renders:
 * - Build Studio X/Y/Z translate arrows, rotation arcs, and scale handles in World or Local frame,
 *   plus a compact mode/frame/snap toggle strip.
 * - Avatar Poser projected joint pins and Pitch/Yaw/Roll rotation arcs around the active joint.
 * - A live floating numeric delta badge anchored near the active pivot during drags.
 */
@Composable
fun ViewportGizmoOverlay(
    stateFlow: StateFlow<ProjectedGizmoState>,
    visible: Boolean,
    onModeChange: (GizmoMode) -> Unit,
    onCoordFrameToggle: () -> Unit,
    onSnapToggle: () -> Unit,
    modifier: Modifier = Modifier,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
    topHudClearance: Dp = 64.dp,
    onMeasureReset: () -> Unit = {},
    onMeasureSwapPins: () -> Unit = {},
    onMeasureAvatarSilhouetteToggle: () -> Unit = {},
    onMeasureAvatarHeightCycle: () -> Unit = {},
    horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    if (!visible) return
    val compositionMetrics = LocalViewportGizmoCompositionMetrics.current
    if (compositionMetrics != null) {
        compositionMetrics.overlayCompositions++
    }
    val stateHolder = stateFlow.collectAsStateWithLifecycle()
    val isActive by remember(stateHolder) {
        derivedStateOf { stateHolder.value.active }
    }
    if (!isActive) return

    val structuralState by remember(stateHolder) {
        derivedStateOf { buildGizmoStructuralUiState(stateHolder.value) }
    }

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = app.linkpoint.viewer.theme.LocalLinkpointLook.current
    val colorVisionMode = app.linkpoint.viewer.theme.LocalColorVisionMode.current
    val gizmoColors = remember(cs, lp, colorVisionMode, look.chromeFloor) {
        resolveViewportGizmoColors(
            colorScheme = cs,
            extra = lp,
            colorVisionMode = colorVisionMode,
            chromeFloor = look.chromeFloor,
        )
    }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()

    val axisColorX = gizmoColors.axisColorX
    val axisColorY = gizmoColors.axisColorY
    val axisColorZ = gizmoColors.axisColorZ
    val haloColor = gizmoColors.haloColor
    val highlightColor = gizmoColors.highlightColor
    val selectedPinColor = cs.secondary
    val idlePinColor = cs.onSurface

    val baseStrokePx = with(density) { 2.75.dp.toPx() }
    val activeStrokePx = with(density) { 4.25.dp.toPx() }
    val haloPadPx = with(density) { 2.5.dp.toPx() }
    val arrowHeadLenPx = with(density) { 12.dp.toPx() }
    val scaleBoxHalfPx = with(density) { 5.5.dp.toPx() }
    val pivotRadiusPx = with(density) { 5.dp.toPx() }
    val pinRadiusPx = with(density) { 7.dp.toPx() }
    val selectedPinRadiusPx = with(density) { 9.5.dp.toPx() }
    val dashLenPx = with(density) { 8.dp.toPx() }
    val dashGapPx = with(density) { 5.dp.toPx() }
    val hiddenDashLenPx = with(density) { 5.dp.toPx() }
    val hiddenDashGapPx = with(density) { 3.5.dp.toPx() }
    val lightRingStrokePx = with(density) { 1.5.dp.toPx() }
    val hiddenOutlineStrokePx = with(density) { 1.75.dp.toPx() }
    val clearanceTickHalfPx = with(density) { 6.dp.toPx() }
    val rulerColor = cs.primary
    val avatarOkColor = gizmoColors.avatarOkColor
    val avatarWarnColor = gizmoColors.avatarWarnColor
    val blockedTerrainRingColor = gizmoColors.blockedTerrainRingColor
    val densitySpacing = LocalLinkpointDensity.current

    val marginPx = with(density) { 12.dp.toPx() }
    val badgeOffsetYPx = with(density) { 44.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("viewport_gizmo_overlay"),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("viewport_gizmo_canvas"),
        ) {
            val state = stateHolder.value
            if (!state.active) return@Canvas
            val activeAxis = (state.activeHandle as? GizmoHandleId.Axis)?.axis
            val hoveredAxis = (state.hoveredHandle as? GizmoHandleId.Axis)?.axis
            val alphaMultiplier = if (state.locked) 0.4f else 1f

            if (state.hiddenSelectionOutlines.isNotEmpty()) {
                val hiddenDashEffect = PathEffect.dashPathEffect(floatArrayOf(hiddenDashLenPx, hiddenDashGapPx), 0f)
                for (outline in state.hiddenSelectionOutlines) {
                    drawProjectedHiddenSelectionOutline(
                        outline = outline,
                        outlineColor = highlightColor.copy(alpha = 0.85f),
                        haloColor = haloColor.copy(alpha = 0.72f),
                        strokePx = hiddenOutlineStrokePx,
                        haloPadPx = haloPadPx * 0.8f,
                        dashEffect = hiddenDashEffect,
                    )
                }
            }

            if (state.lightRadiusSpheres.isNotEmpty()) {
                for (sphere in state.lightRadiusSpheres) {
                    val sphereColor = resolveLightSphereTintColor(sphere, fallbackColor = highlightColor)
                    drawProjectedLightRadiusSphere(
                        sphere = sphere,
                        ringColor = sphereColor.copy(alpha = 0.88f),
                        haloColor = haloColor.copy(alpha = 0.55f),
                        strokePx = lightRingStrokePx,
                        haloPadPx = haloPadPx * 0.7f,
                    )
                }
            }

            val terrainBrush = state.terrainBrush
            if (terrainBrush != null) {
                val ringColor = when {
                    terrainBrush.isBlocked -> blockedTerrainRingColor
                    terrainBrush.isSampleMode -> highlightColor
                    else -> cs.primary
                }
                val blockedDashEffect = if (terrainBrush.isBlocked) {
                    PathEffect.dashPathEffect(floatArrayOf(dashLenPx, dashGapPx), 0f)
                } else {
                    null
                }
                drawProjectedTerrainBrushRing(
                    brush = terrainBrush,
                    ringColor = ringColor,
                    haloColor = haloColor.copy(alpha = 0.85f),
                    strokePx = if (terrainBrush.isActiveStroke) activeStrokePx else baseStrokePx,
                    haloPadPx = haloPadPx,
                    crosshairArmPx = arrowHeadLenPx * 0.65f,
                    dashEffect = blockedDashEffect,
                )
            } else if (state.mode == GizmoMode.MEASURE && !state.isPoserMode) {
                val measure = state.measureState
                if (measure != null) {
                    val dashedEffect = PathEffect.dashPathEffect(floatArrayOf(dashLenPx, dashGapPx), 0f)
                    for (span in measure.clearanceSpans) {
                        val spanColor = if (span.overlaps) {
                            highlightColor
                        } else {
                            when (span.axis) {
                                GizmoAxis.X -> axisColorX
                                GizmoAxis.Y -> axisColorY
                                GizmoAxis.Z -> axisColorZ
                            }
                        }
                        drawProjectedClearanceSpan(
                            span = span,
                            color = spanColor,
                            haloColor = haloColor.copy(alpha = 0.85f),
                            strokePx = baseStrokePx,
                            haloPadPx = haloPadPx,
                            tickHalfPx = clearanceTickHalfPx,
                            dashEffect = dashedEffect,
                        )
                    }

                    measure.avatarSilhouette?.let { silhouette ->
                        drawProjectedAvatarSilhouette(
                            silhouette = silhouette,
                            color = if (silhouette.clearanceInsufficient) avatarWarnColor else avatarOkColor,
                            haloColor = haloColor.copy(alpha = 0.88f),
                            strokePx = baseStrokePx,
                            haloPadPx = haloPadPx,
                            dashEffect = if (silhouette.clearanceInsufficient) dashedEffect else null,
                        )
                    }

                    measure.ruler?.let { ruler ->
                        drawProjectedMeasureRuler(
                            ruler = ruler,
                            activePin = (state.activeHandle as? GizmoHandleId.MeasurePin)?.pin,
                            hoveredPin = (state.hoveredHandle as? GizmoHandleId.MeasurePin)?.pin,
                            rulerColor = rulerColor,
                            highlightColor = highlightColor,
                            pinAColor = axisColorX,
                            pinBColor = axisColorZ,
                            haloColor = haloColor.copy(alpha = 0.9f),
                            strokePx = baseStrokePx,
                            activeStrokePx = activeStrokePx,
                            haloPadPx = haloPadPx,
                            pinRadiusPx = pinRadiusPx,
                            selectedPinRadiusPx = selectedPinRadiusPx,
                        )
                    }
                }
            } else {
                for (handle in state.handles) {
                    val baseColor = when (handle.axis) {
                        GizmoAxis.X -> axisColorX
                        GizmoAxis.Y -> axisColorY
                        GizmoAxis.Z -> axisColorZ
                    }
                    val isActive = activeAxis == handle.axis
                    val isHovered = hoveredAxis == handle.axis
                    val color = (if (isActive) highlightColor else baseColor).copy(
                        alpha = (if (activeAxis != null && !isActive) 0.45f else 1f) * alphaMultiplier,
                    )
                    val strokePx = if (isActive || isHovered) activeStrokePx else baseStrokePx
                    drawProjectedAxisHandle(
                        handle = handle,
                        mode = state.mode,
                        color = color,
                        haloColor = haloColor.copy(alpha = 0.85f * alphaMultiplier),
                        strokePx = strokePx,
                        haloPadPx = haloPadPx,
                        arrowHeadLenPx = arrowHeadLenPx,
                        scaleBoxHalfPx = scaleBoxHalfPx,
                    )
                }

                if (state.isPoserMode) {
                    val hoveredBone = (state.hoveredHandle as? GizmoHandleId.JointPin)?.boneName
                    for (pin in state.jointPins) {
                        drawProjectedJointPin(
                            pin = pin,
                            isHovered = hoveredBone == pin.boneName,
                            selectedColor = selectedPinColor,
                            overrideColor = highlightColor,
                            idleColor = idlePinColor,
                            haloColor = haloColor,
                            pinRadiusPx = pinRadiusPx,
                            selectedPinRadiusPx = selectedPinRadiusPx,
                        )
                    }
                    val activeIkLimb = (state.activeHandle as? GizmoHandleId.IkEffector)?.limb
                    val hoveredIkLimb = (state.hoveredHandle as? GizmoHandleId.IkEffector)?.limb
                    for (effector in state.ikEffectors) {
                        drawProjectedIkEffector(
                            effector = effector,
                            isActive = activeIkLimb == effector.limb,
                            isHovered = hoveredIkLimb == effector.limb,
                            activeColor = highlightColor,
                            selectedColor = selectedPinColor,
                            groundedColor = cs.tertiary,
                            idleColor = cs.secondary,
                            haloColor = haloColor,
                            radiusPx = selectedPinRadiusPx * 1.45f,
                        )
                    }
                } else {
                    val pivot = Offset(state.pivotScreenX, state.pivotScreenY)
                    drawCircle(
                        color = haloColor.copy(alpha = 0.9f * alphaMultiplier),
                        radius = pivotRadiusPx + haloPadPx * 0.6f,
                        center = pivot,
                    )
                    drawCircle(
                        color = (if (state.activeHandle != null) highlightColor else cs.onSurface)
                            .copy(alpha = alphaMultiplier),
                        radius = pivotRadiusPx,
                        center = pivot,
                    )
                }
            }
        }

        for (badge in structuralState.lightRadiusBadges) {
            key(badge.localId) {
                val radiusLabel = "${LocaleFormatters.formatDecimal(badge.radiusMeters, decimals = 1)} m"
                val badgeTint = resolveLightSphereTintColor(
                    colorR = badge.colorR,
                    colorG = badge.colorG,
                    colorB = badge.colorB,
                    fallbackColor = highlightColor,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    modifier = Modifier
                        .clampedFloatingBadgeLayout(
                            targetPosition = {
                                val sphere = stateHolder.value.lightRadiusSpheres.firstOrNull {
                                    it.localId == badge.localId
                                }
                                val labelX = sphere?.labelScreenX
                                val labelY = sphere?.labelScreenY
                                if (labelX != null && labelY != null) Offset(labelX, labelY) else null
                            },
                            safeLeftPx = safeLeftPx,
                            safeTopPx = safeTopPx,
                            safeRightPx = safeRightPx,
                            safeBottomPx = safeBottomPx,
                            marginPx = marginPx,
                        )
                        .testTag("viewport_gizmo_light_radius_badge_${badge.localId}"),
                ) {
                    Text(
                        text = radiusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeTint,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = densitySpacing.compactSpacing,
                            vertical = densitySpacing.compactSpacing / 2,
                        ),
                    )
                }
            }
        }

        val deltaText = structuralState.deltaText
        if (deltaText != null) {
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                modifier = Modifier
                    .clampedFloatingBadgeLayout(
                        targetPosition = {
                            val current = stateHolder.value
                            Offset(
                                x = current.pivotScreenX,
                                y = (current.pivotScreenY - badgeOffsetYPx).coerceAtLeast(safeTopPx + marginPx),
                            )
                        },
                        safeLeftPx = safeLeftPx,
                        safeTopPx = safeTopPx,
                        safeRightPx = safeRightPx,
                        safeBottomPx = safeBottomPx,
                        marginPx = marginPx,
                    )
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("viewport_gizmo_delta_badge"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = deltaText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier.padding(
                        horizontal = densitySpacing.listSpacing,
                        vertical = densitySpacing.compactSpacing,
                    ),
                )
            }
        }

        val measureRulerBadge = structuralState.measureRulerBadge
        if (measureRulerBadge != null) {
            val totalLabel = "${LocaleFormatters.formatDecimal(measureRulerBadge.totalMeters, decimals = 2)} m"
            val deltaXLabel = LocaleFormatters.formatSignedMeters(measureRulerBadge.deltaX)
            val deltaYLabel = LocaleFormatters.formatSignedMeters(measureRulerBadge.deltaY)
            val deltaZLabel = LocaleFormatters.formatSignedMeters(measureRulerBadge.deltaZ)
            val deltasLine = viewerStringResource(
                "world_build_studio_measure_deltas",
                "ΔX %1\$s · ΔY %2\$s · ΔZ %3\$s",
                deltaXLabel,
                deltaYLabel,
                deltaZLabel,
            )
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                modifier = Modifier
                    .clampedFloatingBadgeLayout(
                        targetPosition = {
                            val ruler = stateHolder.value.measureState?.ruler ?: return@clampedFloatingBadgeLayout null
                            Offset(
                                x = ruler.midpointScreenX,
                                y = (ruler.midpointScreenY - badgeOffsetYPx).coerceAtLeast(safeTopPx + marginPx),
                            )
                        },
                        safeLeftPx = safeLeftPx,
                        safeTopPx = safeTopPx,
                        safeRightPx = safeRightPx,
                        safeBottomPx = safeBottomPx,
                        marginPx = marginPx,
                    )
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("viewport_gizmo_measure_badge"),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(
                        horizontal = densitySpacing.listSpacing,
                        vertical = densitySpacing.compactSpacing,
                    ),
                ) {
                    Text(
                        text = totalLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = frostedCs.onSurface,
                    )
                    Text(
                        text = deltasLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = frostedCs.onSurfaceVariant,
                    )
                }
            }
        } else if (structuralState.showMeasurePinAHint) {
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                modifier = Modifier
                    .clampedFloatingBadgeLayout(
                        targetPosition = {
                            val pinA = stateHolder.value.measureState?.ruler?.pointA
                                ?: return@clampedFloatingBadgeLayout null
                            Offset(
                                x = pinA.screenX,
                                y = (pinA.screenY - badgeOffsetYPx).coerceAtLeast(safeTopPx + marginPx),
                            )
                        },
                        safeLeftPx = safeLeftPx,
                        safeTopPx = safeTopPx,
                        safeRightPx = safeRightPx,
                        safeBottomPx = safeBottomPx,
                        marginPx = marginPx,
                    )
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("viewport_gizmo_measure_hint"),
            ) {
                val innerCs = MaterialTheme.colorScheme
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_measure_pin_a_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = innerCs.onSurface,
                    modifier = Modifier.padding(
                        horizontal = densitySpacing.listSpacing,
                        vertical = densitySpacing.compactSpacing,
                    ),
                )
            }
        }

        for (badge in structuralState.clearanceBadges) {
            key(badge.index) {
                val axisLetter = when (badge.axis) {
                    GizmoAxis.X -> "X"
                    GizmoAxis.Y -> "Y"
                    GizmoAxis.Z -> "Z"
                }
                val gapFormatted = "${LocaleFormatters.formatDecimal(badge.gapMeters, decimals = 2)} m"
                val badgeText = stringResource(
                    BuildStudioR.string.world_build_studio_measure_clearance_badge,
                    axisLetter,
                    gapFormatted,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    modifier = Modifier
                        .clampedFloatingBadgeLayout(
                            targetPosition = {
                                val span = stateHolder.value.measureState?.clearanceSpans?.getOrNull(badge.index)
                                    ?: return@clampedFloatingBadgeLayout null
                                Offset(span.midpointScreenX, span.midpointScreenY)
                            },
                            safeLeftPx = safeLeftPx,
                            safeTopPx = safeTopPx,
                            safeRightPx = safeRightPx,
                            safeBottomPx = safeBottomPx,
                            marginPx = marginPx,
                        )
                        .linkpointPoliteStatus(mergeDescendants = true)
                        .testTag("viewport_gizmo_clearance_badge_${badge.index}"),
                ) {
                    val surfaceCs = MaterialTheme.colorScheme
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = surfaceCs.onSurface,
                        modifier = Modifier.padding(
                            horizontal = densitySpacing.listSpacing,
                            vertical = densitySpacing.compactSpacing,
                        ),
                    )
                }
            }
        }

        val avatarSilhouetteBadge = structuralState.avatarSilhouetteBadge
        if (avatarSilhouetteBadge != null) {
            val targetHeightFormatted = LocaleFormatters.formatMeters(avatarSilhouetteBadge.heightMeters)
            val avatarBadgeText = if (
                avatarSilhouetteBadge.clearanceInsufficient &&
                avatarSilhouetteBadge.measuredVerticalClearanceMeters != null
            ) {
                val measuredFormatted =
                    "${LocaleFormatters.formatDecimal(avatarSilhouetteBadge.measuredVerticalClearanceMeters, decimals = 2)} m"
                stringResource(
                    BuildStudioR.string.world_build_studio_measure_avatar_low_clearance,
                    measuredFormatted,
                    targetHeightFormatted,
                )
            } else {
                targetHeightFormatted
            }
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                modifier = Modifier
                    .clampedFloatingBadgeLayout(
                        targetPosition = {
                            val silhouette = stateHolder.value.measureState?.avatarSilhouette
                                ?: return@clampedFloatingBadgeLayout null
                            Offset(
                                x = silhouette.headScreenX,
                                y = (silhouette.headScreenY - badgeOffsetYPx * 0.6f).coerceAtLeast(safeTopPx + marginPx),
                            )
                        },
                        safeLeftPx = safeLeftPx,
                        safeTopPx = safeTopPx,
                        safeRightPx = safeRightPx,
                        safeBottomPx = safeBottomPx,
                        marginPx = marginPx,
                    )
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("viewport_gizmo_avatar_badge"),
            ) {
                val sheetCs = MaterialTheme.colorScheme
                Text(
                    text = avatarBadgeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (avatarSilhouetteBadge.clearanceInsufficient) avatarWarnColor else sheetCs.onSurface,
                    modifier = Modifier.padding(
                        horizontal = densitySpacing.listSpacing,
                        vertical = densitySpacing.compactSpacing,
                    ),
                )
            }
        }

        val terrainBrushBadge = structuralState.terrainBrushBadge
        if (terrainBrushBadge != null) {
            val radiusFormatted = LocaleFormatters.formatDecimal(terrainBrushBadge.radiusMeters, decimals = 1)
            val badgeText = when {
                terrainBrushBadge.isBlocked -> stringResource(BuildStudioR.string.world_terrain_sculpt_ring_blocked)

                terrainBrushBadge.isSampleMode -> stringResource(
                    BuildStudioR.string.world_terrain_sculpt_ring_sample_badge,
                    LocaleFormatters.formatDecimal(terrainBrushBadge.sampleCenterZ, decimals = 1),
                )

                terrainBrushBadge.lockedHeightMeters != null -> stringResource(
                    BuildStudioR.string.world_terrain_sculpt_ring_locked_badge,
                    terrainBrushBadge.actionLabel,
                    radiusFormatted,
                    LocaleFormatters.formatDecimal(terrainBrushBadge.lockedHeightMeters, decimals = 1),
                )

                else -> stringResource(
                    BuildStudioR.string.world_terrain_sculpt_ring_badge,
                    terrainBrushBadge.actionLabel,
                    radiusFormatted,
                )
            }
            val badgeColor = when {
                terrainBrushBadge.isBlocked -> blockedTerrainRingColor
                terrainBrushBadge.isSampleMode -> highlightColor
                else -> cs.primary
            }
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                modifier = Modifier
                    .clampedFloatingBadgeLayout(
                        targetPosition = {
                            val brush = stateHolder.value.terrainBrush ?: return@clampedFloatingBadgeLayout null
                            Offset(
                                x = brush.centerScreenX,
                                y = (brush.centerScreenY - badgeOffsetYPx * 1.45f).coerceAtLeast(safeTopPx + marginPx),
                            )
                        },
                        safeLeftPx = safeLeftPx,
                        safeTopPx = safeTopPx,
                        safeRightPx = safeRightPx,
                        safeBottomPx = safeBottomPx,
                        marginPx = marginPx,
                    )
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("viewport_terrain_brush_badge"),
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeColor,
                    modifier = Modifier.padding(
                        horizontal = densitySpacing.listSpacing,
                        vertical = densitySpacing.compactSpacing,
                    ),
                )
            }
        }

        val modeBar = structuralState.modeBar
        if (modeBar != null) {
            val densityTokens = LocalLinkpointLook.current.densityTokens
            val screenPadding = LocalLinkpointDensity.current.screenPadding
            val topLeadingClearance = LocalShellTopLeadingClearance.current
            val topCenterClearance = LocalShellTopCenterClearance.current
            val topSafeAreaInsetDp = with(density) { safeDrawingInsets.getTop(this).toDp() }
            val safeStartDp = with(density) {
                (
                    if (layoutDirection == LayoutDirection.Rtl) {
                        safeDrawingInsets.getRight(this, layoutDirection)
                    } else {
                        safeDrawingInsets.getLeft(this, layoutDirection)
                    }
                    ).toDp()
            }
            val safeEndDp = with(density) {
                (
                    if (layoutDirection == LayoutDirection.Rtl) {
                        safeDrawingInsets.getLeft(this, layoutDirection)
                    } else {
                        safeDrawingInsets.getRight(this, layoutDirection)
                    }
                    ).toDp()
            }
            HingeSafeOverlayFrame(
                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                horizontalAnchor = horizontalAnchor,
                paneContentAlignment = Alignment.TopCenter,
                paneTestTag = "viewport_gizmo_mode_bar_hinge_pane",
                modifier = Modifier.fillMaxSize(),
            ) { overlayMetrics ->
                val constrainedWidthModifier = if (overlayMetrics.isConstrained) {
                    Modifier.widthIn(
                        max = (overlayMetrics.paneWidthDp - screenPadding * 2).coerceAtLeast(0.dp),
                    )
                } else {
                    Modifier
                }
                var modeBarWidthPx by remember { mutableIntStateOf(0) }
                val effectiveModeBarWidthDp = if (modeBarWidthPx > 0) {
                    with(density) { modeBarWidthPx.toDp() }
                } else {
                    320.dp
                }
                val effectiveModeBarTopClearance = maxOf(
                    topLeadingClearance.resolveCenteredOverlayTopClearanceDp(
                        baseTopClearanceDp = topHudClearance,
                        topSafeAreaInsetDp = topSafeAreaInsetDp,
                        containerWidthDp = overlayMetrics.paneWidthDp,
                        centeredWidthDp = effectiveModeBarWidthDp,
                        startPaddingDp = safeStartDp + screenPadding,
                        endPaddingDp = safeEndDp + screenPadding,
                        clearanceGapDp = densityTokens.listSpacing,
                    ),
                    topCenterClearance.resolveCenteredOverlayTopClearanceDp(
                        baseTopClearanceDp = topHudClearance,
                        topSafeAreaInsetDp = topSafeAreaInsetDp,
                        containerWidthDp = overlayMetrics.paneWidthDp,
                        centeredWidthDp = effectiveModeBarWidthDp,
                        startPaddingDp = safeStartDp + screenPadding,
                        endPaddingDp = safeEndDp + screenPadding,
                        clearanceGapDp = densityTokens.listSpacing,
                    ),
                )
                ViewportGizmoModeBar(
                    modeBar = modeBar,
                    hudScale = hudScale,
                    horizontalSpacing = densityTokens.listSpacing,
                    onModeChange = onModeChange,
                    onCoordFrameToggle = onCoordFrameToggle,
                    onSnapToggle = onSnapToggle,
                    onMeasureAvatarSilhouetteToggle = onMeasureAvatarSilhouetteToggle,
                    onMeasureAvatarHeightCycle = onMeasureAvatarHeightCycle,
                    onMeasureSwapPins = onMeasureSwapPins,
                    onMeasureReset = onMeasureReset,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(safeDrawingInsets)
                        .padding(top = effectiveModeBarTopClearance, start = screenPadding, end = screenPadding)
                        .then(constrainedWidthModifier)
                        .onSizeChanged { size ->
                            if (size.width != modeBarWidthPx) {
                                modeBarWidthPx = size.width
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun ViewportGizmoModeBar(
    modeBar: GizmoModeBarModel,
    hudScale: Float,
    horizontalSpacing: Dp,
    onModeChange: (GizmoMode) -> Unit,
    onCoordFrameToggle: () -> Unit,
    onSnapToggle: () -> Unit,
    onMeasureAvatarSilhouetteToggle: () -> Unit,
    onMeasureAvatarHeightCycle: () -> Unit,
    onMeasureSwapPins: () -> Unit,
    onMeasureReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clampedHudScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    ThemedFlowActionRow(
        horizontalSpacing = horizontalSpacing,
        fillMaxWidth = false,
        modifier = modifier.testTag("viewport_gizmo_mode_bar"),
    ) {
        ThemedFlowActionRow(
            horizontalSpacing = horizontalSpacing,
            fillMaxWidth = false,
            modifier = Modifier
                .selectableGroup()
                .testTag("viewport_gizmo_mode_group"),
        ) {
            ThemedHudChip(
                label = viewerStringResource("inventory_bulk_move", "Move"),
                icon = LinkpointIcons.Action.MoveObject,
                selected = modeBar.mode == GizmoMode.TRANSLATE,
                role = Role.RadioButton,
                allowHairlineTab = false,
                scale = clampedHudScale,
                onClick = { onModeChange(GizmoMode.TRANSLATE) },
                modifier = Modifier.testTag("gizmo_mode_translate"),
            )
            ThemedHudChip(
                label = viewerStringResource("world_build_studio_rotation", "Rotation"),
                icon = LinkpointIcons.Action.RotateRight,
                selected = modeBar.mode == GizmoMode.ROTATE,
                role = Role.RadioButton,
                allowHairlineTab = false,
                scale = clampedHudScale,
                onClick = { onModeChange(GizmoMode.ROTATE) },
                modifier = Modifier.testTag("gizmo_mode_rotate"),
            )
            ThemedHudChip(
                label = stringResource(BuildStudioR.string.world_build_studio_size_section),
                icon = LinkpointIcons.Action.Straighten,
                selected = modeBar.mode == GizmoMode.SCALE,
                role = Role.RadioButton,
                allowHairlineTab = false,
                scale = clampedHudScale,
                onClick = { onModeChange(GizmoMode.SCALE) },
                modifier = Modifier.testTag("gizmo_mode_scale"),
            )
            ThemedHudChip(
                label = stringResource(BuildStudioR.string.world_build_studio_measure_mode),
                icon = LinkpointIcons.Action.Pin,
                selected = modeBar.mode == GizmoMode.MEASURE,
                role = Role.RadioButton,
                allowHairlineTab = false,
                scale = clampedHudScale,
                onClick = { onModeChange(GizmoMode.MEASURE) },
                modifier = Modifier.testTag("gizmo_mode_measure"),
            )
        }
        val frameLabel = stringResource(
            when (modeBar.coordFrame) {
                GizmoCoordFrame.WORLD -> BuildStudioR.string.world_build_studio_grid_frame_world
                GizmoCoordFrame.LOCAL -> BuildStudioR.string.world_build_studio_grid_frame_local
                GizmoCoordFrame.REFERENCE -> BuildStudioR.string.world_build_studio_grid_frame_reference
            },
        )
        ThemedHudChip(
            label = frameLabel,
            icon = LinkpointIcons.World.PublicGlobe,
            active = modeBar.coordFrame != GizmoCoordFrame.WORLD,
            role = Role.Button,
            contentDescription = stringResource(BuildStudioR.string.world_build_studio_grid_frame_cd),
            stateDescription = frameLabel,
            scale = clampedHudScale,
            onClick = onCoordFrameToggle,
            modifier = Modifier.testTag("gizmo_frame_toggle"),
        )
        ThemedHudChip(
            label = stringResource(BuildStudioR.string.world_build_studio_grid_snap_off),
            icon = LinkpointIcons.World.GridNetwork,
            checked = modeBar.snapEnabled,
            role = Role.Switch,
            scale = clampedHudScale,
            onClick = onSnapToggle,
            modifier = Modifier.testTag("gizmo_snap_toggle"),
        )
        if (modeBar.mode == GizmoMode.MEASURE) {
            ThemedHudChip(
                label = viewerStringResource("world_build_studio_measure_avatar_toggle", "Avatar"),
                icon = LinkpointIcons.Avatar.Stand,
                checked = modeBar.showAvatarSilhouette,
                role = Role.Switch,
                scale = clampedHudScale,
                onClick = onMeasureAvatarSilhouetteToggle,
                modifier = Modifier.testTag("gizmo_measure_avatar_toggle"),
            )
            if (modeBar.showAvatarSilhouette) {
                val heightLabel = LocaleFormatters.formatMeters(modeBar.avatarHeightMeters)
                ThemedHudChip(
                    label = heightLabel,
                    icon = LinkpointIcons.Action.UploadToTop,
                    role = Role.Button,
                    contentDescription = stringResource(BuildStudioR.string.world_build_studio_measure_avatar_height_cd),
                    stateDescription = heightLabel,
                    scale = clampedHudScale,
                    onClick = onMeasureAvatarHeightCycle,
                    modifier = Modifier.testTag("gizmo_measure_avatar_height"),
                )
            }
            ThemedHudChip(
                label = stringResource(BuildStudioR.string.world_build_studio_measure_swap),
                icon = LinkpointIcons.Action.Refresh,
                enabled = modeBar.hasBothMeasurePins,
                role = Role.Button,
                scale = clampedHudScale,
                onClick = onMeasureSwapPins,
                modifier = Modifier.testTag("gizmo_measure_swap"),
            )
            ThemedHudChip(
                label = stringResource(BuildStudioR.string.world_build_studio_measure_reset),
                icon = LinkpointIcons.Action.ResetUndo,
                enabled = modeBar.hasAnyMeasurePin,
                role = Role.Button,
                scale = clampedHudScale,
                onClick = onMeasureReset,
                modifier = Modifier.testTag("gizmo_measure_reset"),
            )
        }
    }
}

private const val MAX_VISIBLE_CLEARANCE_BADGES: Int = 6

private fun Modifier.clampedFloatingBadgeLayout(
    targetPosition: () -> Offset?,
    safeLeftPx: Float,
    safeTopPx: Float,
    safeRightPx: Float,
    safeBottomPx: Float,
    marginPx: Float,
): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val maxWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else placeable.width.toFloat()
    val maxHeightPx = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else placeable.height.toFloat()
    val minX = (safeLeftPx + marginPx).roundToInt()
    val maxX = (maxWidthPx - safeRightPx - marginPx - placeable.width)
        .roundToInt()
        .coerceAtLeast(minX)
    val minY = (safeTopPx + marginPx).roundToInt()
    val maxY = (maxHeightPx - safeBottomPx - marginPx - placeable.height)
        .roundToInt()
        .coerceAtLeast(minY)
    layout(placeable.width, placeable.height) {
        val target = targetPosition() ?: return@layout
        val px = (target.x - placeable.width / 2f).roundToInt().coerceIn(minX, maxX)
        val py = (target.y - placeable.height / 2f).roundToInt().coerceIn(minY, maxY)
        placeable.place(px, py)
    }
}

private fun DrawScope.drawProjectedMeasureRuler(
    ruler: ProjectedMeasureRuler,
    activePin: MeasurePinId?,
    hoveredPin: MeasurePinId?,
    rulerColor: Color,
    highlightColor: Color,
    pinAColor: Color,
    pinBColor: Color,
    haloColor: Color,
    strokePx: Float,
    activeStrokePx: Float,
    haloPadPx: Float,
    pinRadiusPx: Float,
    selectedPinRadiusPx: Float,
) {
    val pinA = ruler.pointA
    val pinB = ruler.pointB
    if (ruler.hasSegment && pinA != null && pinB != null) {
        val start = Offset(pinA.screenX, pinA.screenY)
        val end = Offset(pinB.screenX, pinB.screenY)
        val segStroke = if (activePin != null) activeStrokePx else strokePx
        drawLine(
            color = haloColor,
            start = start,
            end = end,
            strokeWidth = segStroke + haloPadPx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = if (activePin != null) highlightColor else rulerColor,
            start = start,
            end = end,
            strokeWidth = segStroke,
            cap = StrokeCap.Round,
        )
        if (ruler.endTickAStart != null && ruler.endTickAEnd != null) {
            val tStart = Offset(ruler.endTickAStart!!.first, ruler.endTickAStart!!.second)
            val tEnd = Offset(ruler.endTickAEnd!!.first, ruler.endTickAEnd!!.second)
            drawLine(color = haloColor, start = tStart, end = tEnd, strokeWidth = strokePx + haloPadPx, cap = StrokeCap.Round)
            drawLine(color = rulerColor, start = tStart, end = tEnd, strokeWidth = strokePx, cap = StrokeCap.Round)
        }
        if (ruler.endTickBStart != null && ruler.endTickBEnd != null) {
            val tStart = Offset(ruler.endTickBStart!!.first, ruler.endTickBStart!!.second)
            val tEnd = Offset(ruler.endTickBEnd!!.first, ruler.endTickBEnd!!.second)
            drawLine(color = haloColor, start = tStart, end = tEnd, strokeWidth = strokePx + haloPadPx, cap = StrokeCap.Round)
            drawLine(color = rulerColor, start = tStart, end = tEnd, strokeWidth = strokePx, cap = StrokeCap.Round)
        }
    }

    pinA?.let { pin ->
        drawProjectedMeasurePin(
            pin = pin,
            isActive = activePin == MeasurePinId.POINT_A,
            isHovered = hoveredPin == MeasurePinId.POINT_A,
            baseColor = pinAColor,
            highlightColor = highlightColor,
            haloColor = haloColor,
            pinRadiusPx = pinRadiusPx,
            selectedPinRadiusPx = selectedPinRadiusPx,
            haloPadPx = haloPadPx,
        )
    }
    pinB?.let { pin ->
        drawProjectedMeasurePin(
            pin = pin,
            isActive = activePin == MeasurePinId.POINT_B,
            isHovered = hoveredPin == MeasurePinId.POINT_B,
            baseColor = pinBColor,
            highlightColor = highlightColor,
            haloColor = haloColor,
            pinRadiusPx = pinRadiusPx,
            selectedPinRadiusPx = selectedPinRadiusPx,
            haloPadPx = haloPadPx,
        )
    }
}

private fun DrawScope.drawProjectedMeasurePin(
    pin: ProjectedMeasurePin,
    isActive: Boolean,
    isHovered: Boolean,
    baseColor: Color,
    highlightColor: Color,
    haloColor: Color,
    pinRadiusPx: Float,
    selectedPinRadiusPx: Float,
    haloPadPx: Float,
) {
    val center = Offset(pin.screenX, pin.screenY)
    val radius = when {
        isActive -> selectedPinRadiusPx
        isHovered -> pinRadiusPx * 1.25f
        else -> pinRadiusPx
    }
    val fill = if (isActive || isHovered) highlightColor else baseColor
    drawCircle(
        color = haloColor,
        radius = radius + haloPadPx * 0.7f,
        center = center,
    )
    drawCircle(
        color = fill,
        radius = radius,
        center = center,
    )
}

private fun DrawScope.drawProjectedClearanceSpan(
    span: ProjectedClearanceSpan,
    color: Color,
    haloColor: Color,
    strokePx: Float,
    haloPadPx: Float,
    tickHalfPx: Float,
    dashEffect: PathEffect,
) {
    val start = Offset(span.startScreenX, span.startScreenY)
    val end = Offset(span.endScreenX, span.endScreenY)
    drawLine(
        color = haloColor,
        start = start,
        end = end,
        strokeWidth = strokePx + haloPadPx,
        cap = StrokeCap.Round,
        pathEffect = dashEffect,
    )
    drawLine(
        color = color,
        start = start,
        end = end,
        strokeWidth = strokePx,
        cap = StrokeCap.Round,
        pathEffect = dashEffect,
    )

    val dx = end.x - start.x
    val dy = end.y - start.y
    val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
    if (len > 1e-3f) {
        val nx = -dy / len * tickHalfPx
        val ny = dx / len * tickHalfPx
        val s1 = Offset(start.x - nx, start.y - ny)
        val s2 = Offset(start.x + nx, start.y + ny)
        val e1 = Offset(end.x - nx, end.y - ny)
        val e2 = Offset(end.x + nx, end.y + ny)
        drawLine(color = haloColor, start = s1, end = s2, strokeWidth = strokePx + haloPadPx, cap = StrokeCap.Round)
        drawLine(color = color, start = s1, end = s2, strokeWidth = strokePx, cap = StrokeCap.Round)
        drawLine(color = haloColor, start = e1, end = e2, strokeWidth = strokePx + haloPadPx, cap = StrokeCap.Round)
        drawLine(color = color, start = e1, end = e2, strokeWidth = strokePx, cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawProjectedAvatarSilhouette(
    silhouette: ProjectedAvatarSilhouette,
    color: Color,
    haloColor: Color,
    strokePx: Float,
    haloPadPx: Float,
    dashEffect: PathEffect? = null,
) {
    val foot = Offset(silhouette.footScreenX, silhouette.footScreenY)
    val headTop = Offset(silhouette.headScreenX, silhouette.headScreenY)
    val shL = Offset(silhouette.shoulderLeftScreenX, silhouette.shoulderLeftScreenY)
    val shR = Offset(silhouette.shoulderRightScreenX, silhouette.shoulderRightScreenY)
    val hipL = Offset(silhouette.hipLeftScreenX, silhouette.hipLeftScreenY)
    val hipR = Offset(silhouette.hipRightScreenX, silhouette.hipRightScreenY)
    val shoulderMid = Offset((shL.x + shR.x) * 0.5f, (shL.y + shR.y) * 0.5f)
    val headCenter = Offset((headTop.x + shoulderMid.x) * 0.5f, (headTop.y + shoulderMid.y) * 0.5f)
    val headRadius = (hypot((headTop.x - shoulderMid.x).toDouble(), (headTop.y - shoulderMid.y).toDouble()).toFloat() * 0.45f)
        .coerceAtLeast(3f)
    val footHalfX = (hipR.x - hipL.x) * 0.45f
    val footHalfY = (hipR.y - hipL.y) * 0.45f
    val footL = Offset(foot.x - footHalfX, foot.y - footHalfY)
    val footR = Offset(foot.x + footHalfX, foot.y + footHalfY)

    fun drawStrokedLine(a: Offset, b: Offset) {
        drawLine(
            color = haloColor,
            start = a,
            end = b,
            strokeWidth = strokePx + haloPadPx,
            cap = StrokeCap.Round,
            pathEffect = dashEffect,
        )
        drawLine(
            color = color,
            start = a,
            end = b,
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
            pathEffect = dashEffect,
        )
    }

    // Torso outline (shoulders -> hips)
    val torso = Path().apply {
        moveTo(shL.x, shL.y)
        lineTo(shR.x, shR.y)
        lineTo(hipR.x, hipR.y)
        lineTo(hipL.x, hipL.y)
        close()
    }
    drawPath(
        path = torso,
        color = haloColor,
        style = Stroke(width = strokePx + haloPadPx, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect),
    )
    drawPath(
        path = torso,
        color = color.copy(alpha = 0.22f),
    )
    drawPath(
        path = torso,
        color = color,
        style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect),
    )

    // Legs & floor baseline
    drawStrokedLine(hipL, footL)
    drawStrokedLine(hipR, footR)
    drawStrokedLine(footL, footR)

    // Head circle
    drawCircle(
        color = haloColor,
        radius = headRadius + haloPadPx * 0.5f,
        center = headCenter,
        style = Stroke(width = strokePx + haloPadPx, pathEffect = dashEffect),
    )
    drawCircle(
        color = color.copy(alpha = 0.22f),
        radius = headRadius,
        center = headCenter,
    )
    drawCircle(
        color = color,
        radius = headRadius,
        center = headCenter,
        style = Stroke(width = strokePx, pathEffect = dashEffect),
    )

    // Top clearance cap line at headTop
    val capHalfX = (shR.x - shL.x) * 0.55f
    val capHalfY = (shR.y - shL.y) * 0.55f
    drawStrokedLine(
        Offset(headTop.x - capHalfX, headTop.y - capHalfY),
        Offset(headTop.x + capHalfX, headTop.y + capHalfY),
    )
}

private fun DrawScope.drawProjectedAxisHandle(
    handle: ProjectedAxisHandle,
    mode: GizmoMode,
    color: Color,
    haloColor: Color,
    strokePx: Float,
    haloPadPx: Float,
    arrowHeadLenPx: Float,
    scaleBoxHalfPx: Float,
) {
    if (handle.arcPoints.size >= 2) {
        val path = Path().apply {
            val first = handle.arcPoints.first()
            moveTo(first.first, first.second)
            for (i in 1 until handle.arcPoints.size) {
                val pt = handle.arcPoints[i]
                lineTo(pt.first, pt.second)
            }
        }
        drawPath(
            path = path,
            color = haloColor,
            style = Stroke(width = strokePx + haloPadPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        return
    }

    val start = Offset(handle.originX, handle.originY)
    val end = Offset(handle.tipX, handle.tipY)
    drawLine(
        color = haloColor,
        start = start,
        end = end,
        strokeWidth = strokePx + haloPadPx,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = start,
        end = end,
        strokeWidth = strokePx,
        cap = StrokeCap.Round,
    )

    if (mode == GizmoMode.SCALE) {
        val haloSize = (scaleBoxHalfPx + haloPadPx * 0.5f) * 2f
        drawRect(
            color = haloColor,
            topLeft = Offset(end.x - haloSize * 0.5f, end.y - haloSize * 0.5f),
            size = Size(haloSize, haloSize),
        )
        drawRect(
            color = color,
            topLeft = Offset(end.x - scaleBoxHalfPx, end.y - scaleBoxHalfPx),
            size = Size(scaleBoxHalfPx * 2f, scaleBoxHalfPx * 2f),
        )
    } else {
        val angle = atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble())
        val spread = 0.45
        val left = Offset(
            x = end.x - (arrowHeadLenPx * cos(angle - spread)).toFloat(),
            y = end.y - (arrowHeadLenPx * sin(angle - spread)).toFloat(),
        )
        val right = Offset(
            x = end.x - (arrowHeadLenPx * cos(angle + spread)).toFloat(),
            y = end.y - (arrowHeadLenPx * sin(angle + spread)).toFloat(),
        )
        val headPath = Path().apply {
            moveTo(end.x, end.y)
            lineTo(left.x, left.y)
            lineTo(right.x, right.y)
            close()
        }
        drawPath(
            path = headPath,
            color = haloColor,
            style = Stroke(width = haloPadPx, join = StrokeJoin.Round),
        )
        drawPath(path = headPath, color = color)
    }
}

private fun DrawScope.drawProjectedJointPin(
    pin: ProjectedJointPin,
    isHovered: Boolean,
    selectedColor: Color,
    overrideColor: Color,
    idleColor: Color,
    haloColor: Color,
    pinRadiusPx: Float,
    selectedPinRadiusPx: Float,
) {
    val center = Offset(pin.screenX, pin.screenY)
    val radius = when {
        pin.selected -> selectedPinRadiusPx
        isHovered -> pinRadiusPx * 1.25f
        else -> pinRadiusPx
    }
    val fillColor = when {
        pin.selected -> selectedColor
        isHovered || pin.hasOverride -> overrideColor
        else -> idleColor
    }
    drawCircle(
        color = haloColor.copy(alpha = 0.9f),
        radius = radius + 2.5f,
        center = center,
    )
    drawCircle(
        color = fillColor,
        radius = radius,
        center = center,
    )
}

private fun DrawScope.drawProjectedIkEffector(
    effector: ProjectedIkEffector,
    isActive: Boolean,
    isHovered: Boolean,
    activeColor: Color,
    selectedColor: Color,
    groundedColor: Color,
    idleColor: Color,
    haloColor: Color,
    radiusPx: Float,
) {
    val center = Offset(effector.screenX, effector.screenY)
    val r = when {
        isActive -> radiusPx * 1.25f
        isHovered -> radiusPx * 1.12f
        else -> radiusPx
    }
    val fillColor = when {
        isActive -> activeColor
        effector.grounded -> groundedColor
        effector.selected || isHovered -> selectedColor
        else -> idleColor
    }
    val diamond = Path().apply {
        moveTo(center.x, center.y - r)
        lineTo(center.x + r, center.y)
        lineTo(center.x, center.y + r)
        lineTo(center.x - r, center.y)
        close()
    }
    drawPath(
        path = diamond,
        color = haloColor.copy(alpha = 0.92f),
        style = Stroke(width = 4.5f, join = StrokeJoin.Round),
    )
    drawPath(path = diamond, color = fillColor)
    if (effector.grounded) {
        drawCircle(
            color = groundedColor,
            radius = r + 5f,
            center = center,
            style = Stroke(width = 2.5f),
        )
    }
}

private fun resolveLightSphereTintColor(
    sphere: ProjectedLightRadiusSphere,
    fallbackColor: Color,
): Color = resolveLightSphereTintColor(
    colorR = sphere.colorR,
    colorG = sphere.colorG,
    colorB = sphere.colorB,
    fallbackColor = fallbackColor,
)

private fun resolveLightSphereTintColor(
    colorR: Float,
    colorG: Float,
    colorB: Float,
    fallbackColor: Color,
): Color {
    val r = colorR.coerceIn(0f, 1f)
    val g = colorG.coerceIn(0f, 1f)
    val b = colorB.coerceIn(0f, 1f)
    val maxChannel = maxOf(r, g, b)
    if (maxChannel < 0.15f) return fallbackColor
    val boost = if (maxChannel < 0.65f) 0.65f / maxChannel else 1f
    return Color(
        red = (r * boost).coerceIn(0f, 1f),
        green = (g * boost).coerceIn(0f, 1f),
        blue = (b * boost).coerceIn(0f, 1f),
        alpha = 1f,
    )
}

private fun buildSegmentedRingPath(
    points: List<Pair<Float, Float>>,
    segmentStarts: List<Int>,
    closed: Boolean,
): Path = Path().apply {
    for ((i, pt) in points.withIndex()) {
        if (i == 0 || i in segmentStarts) {
            moveTo(pt.first, pt.second)
        } else {
            lineTo(pt.first, pt.second)
        }
    }
    if (closed) close()
}

private fun DrawScope.drawProjectedLightRadiusSphere(
    sphere: ProjectedLightRadiusSphere,
    ringColor: Color,
    haloColor: Color,
    strokePx: Float,
    haloPadPx: Float,
) {
    for (ring in sphere.rings) {
        if (ring.points.size < 2) continue
        val path = buildSegmentedRingPath(ring.points, ring.segmentStarts, ring.closed)
        drawPath(
            path = path,
            color = haloColor,
            style = Stroke(width = strokePx + haloPadPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = path,
            color = ringColor,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private fun DrawScope.drawProjectedHiddenSelectionOutline(
    outline: ProjectedHiddenSelectionOutline,
    outlineColor: Color,
    haloColor: Color,
    strokePx: Float,
    haloPadPx: Float,
    dashEffect: PathEffect,
) {
    for (edge in outline.edges) {
        val start = Offset(edge.startX, edge.startY)
        val end = Offset(edge.endX, edge.endY)
        drawLine(
            color = haloColor,
            start = start,
            end = end,
            strokeWidth = strokePx + haloPadPx,
            cap = StrokeCap.Round,
            pathEffect = dashEffect,
        )
        drawLine(
            color = outlineColor,
            start = start,
            end = end,
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
            pathEffect = dashEffect,
        )
    }
}

private fun buildTerrainBrushRingPath(
    points: List<Pair<Float, Float>>,
    segmentStarts: List<Int>,
    closed: Boolean,
): Path = buildSegmentedRingPath(points, segmentStarts, closed)

private fun DrawScope.drawProjectedTerrainBrushRing(
    brush: ProjectedTerrainBrushRing,
    ringColor: Color,
    haloColor: Color,
    strokePx: Float,
    haloPadPx: Float,
    crosshairArmPx: Float,
    dashEffect: PathEffect? = null,
) {
    if (brush.outerRingPoints.size >= 2) {
        val outerPath = buildTerrainBrushRingPath(brush.outerRingPoints, brush.outerRingSegmentStarts, brush.outerRingClosed)
        if (brush.outerRingClosed && brush.outerRingPoints.size >= 3) {
            drawPath(
                path = outerPath,
                color = ringColor.copy(alpha = if (brush.isActiveStroke) 0.14f else 0.08f),
            )
        }
        drawPath(
            path = outerPath,
            color = haloColor,
            style = Stroke(width = strokePx + haloPadPx, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect),
        )
        drawPath(
            path = outerPath,
            color = ringColor,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect),
        )
    }

    if (brush.innerRingPoints.size >= 2) {
        val innerPath = buildTerrainBrushRingPath(brush.innerRingPoints, brush.innerRingSegmentStarts, brush.innerRingClosed)
        if (brush.innerRingClosed && brush.innerRingPoints.size >= 3) {
            drawPath(
                path = innerPath,
                color = ringColor.copy(alpha = if (brush.isActiveStroke) 0.16f else 0.09f),
            )
        }
        drawPath(
            path = innerPath,
            color = ringColor.copy(alpha = 0.55f),
            style = Stroke(width = (strokePx * 0.6f).coerceAtLeast(1.5f), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect),
        )
    }

    val center = Offset(brush.centerScreenX, brush.centerScreenY)
    val crossStroke = (strokePx * 0.7f).coerceAtLeast(1.75f)
    drawLine(
        color = haloColor,
        start = Offset(center.x - crosshairArmPx, center.y),
        end = Offset(center.x + crosshairArmPx, center.y),
        strokeWidth = crossStroke + haloPadPx * 0.6f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = haloColor,
        start = Offset(center.x, center.y - crosshairArmPx),
        end = Offset(center.x, center.y + crosshairArmPx),
        strokeWidth = crossStroke + haloPadPx * 0.6f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = ringColor,
        start = Offset(center.x - crosshairArmPx, center.y),
        end = Offset(center.x + crosshairArmPx, center.y),
        strokeWidth = crossStroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = ringColor,
        start = Offset(center.x, center.y - crosshairArmPx),
        end = Offset(center.x, center.y + crosshairArmPx),
        strokeWidth = crossStroke,
        cap = StrokeCap.Round,
    )
    drawCircle(
        color = ringColor,
        radius = (strokePx * 1.1f).coerceAtLeast(3f),
        center = center,
    )
}
