package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudActionChip
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlin.math.ceil
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

val WORLD_INLINE_DRAW_DISTANCE_STEPS: List<Float> = listOf(64f, 96f, 128f, 192f, 256f)

val WORLD_INLINE_STRIP_MAX_WIDTH: Dp = 336.dp
val WORLD_INLINE_CAM_HEIGHT: Dp = 112.dp
val WORLD_INLINE_GFX_HEIGHT: Dp = 176.dp
val HUD_MACRO_STRIP_HEIGHT: Dp = 56.dp
const val WORLD_INLINE_CAM_PILL_WIDTH_DP: Float = 128f
const val WORLD_INLINE_CAM_PILL_HEIGHT_DP: Float = 56f
const val WORLD_INLINE_CAM_ROW_WIDTH_DP: Float = 256f
const val WORLD_INLINE_CAM_ROW_HEIGHT_DP: Float = 48f
private val WORLD_INLINE_SEATED_EXTRA_CLEARANCE: Dp = 56.dp
private val WORLD_INLINE_GFX_POLICY_INDICATOR_BASE_SIZE: Dp = 12.dp
private const val WORLD_INLINE_GFX_TILE_TEXT_LINE_HEIGHT_DP: Float = 36f
private const val WORLD_INLINE_GFX_TILE_CHROME_VERTICAL_DP: Float = 10f
private const val WORLD_INLINE_PILL_CHROME_VERTICAL_DP: Float = 8f
private const val WORLD_INLINE_PILL_TEXT_LINE_HEIGHT_DP: Float = 20f
private const val WORLD_INLINE_ROW_GAP_DP: Float = 8f

/** Three-state vertical layout mode for the inline `GFX` readout strip. */
enum class WorldInlineGfxStripMode {
    FULL,
    COMPACT_ROW,
    HIDDEN,
}

/** Resolved layout and obstacle state for [WorldInlineSubViewOverlay]. */
data class WorldInlineSubViewLayout(
    val visible: Boolean,
    val inlineBottomPadding: Dp,
    val effectiveInlineTopClearance: Dp,
    val availableVerticalClearance: Dp,
    val gfxStripMode: WorldInlineGfxStripMode,
    val obstacleBounds: HudRect? = null,
)

/**
 * Resolves the start and end horizontal paddings (in [Dp]) for [WorldInlineSubViewOverlayHost],
 * applying [sideToolbarStartClearance] and [sideToolbarEndClearance] to keep the centered inline
 * CAM/GFX strip clear of active left/right side toolbar dock rails while preserving book-posture
 * and [trailingDrawerClearance] constraints.
 */
fun computeWorldInlineSubViewHorizontalPadding(
    baseHorizontalPad: Dp,
    sideToolbarStartClearance: Dp,
    sideToolbarEndClearance: Dp,
    trailingDrawerClearance: Dp,
    isBookConstrained: Boolean,
): Pair<Dp, Dp> {
    val safeBase = baseHorizontalPad.coerceAtLeast(0.dp)
    val startPad = if (isBookConstrained) {
        safeBase
    } else {
        maxOf(safeBase, sideToolbarStartClearance.coerceAtLeast(0.dp))
    }
    val endPad = if (isBookConstrained) {
        maxOf(safeBase, sideToolbarEndClearance.coerceAtLeast(0.dp))
    } else {
        maxOf(
            safeBase,
            trailingDrawerClearance.coerceAtLeast(0.dp),
            sideToolbarEndClearance.coerceAtLeast(0.dp),
        )
    }
    return startPad to endPad
}

/**
 * Pure-Kotlin visibility gate for the inline 3D viewport `CAM` / `GFX` sub-view pill and strip.
 * Opt-in via [showInlineCamGfxOverlay], and automatically hides whenever zen mode, PiP, IME,
 * one-handed thumb mode, any blocking/docked sheet or pick overlay, or insufficient vertical
 * clearance (including when [hudMacroStripVisible] occupies the bottom-center band) is active.
 */
fun shouldShowWorldInlineSubViewOverlay(
    showInlineCamGfxOverlay: Boolean,
    zenMode: Boolean,
    isInPip: Boolean,
    imeVisible: Boolean,
    anyOverlayOpen: Boolean,
    dockedViewportHostActive: Boolean,
    hasSelectedPick: Boolean,
    hasQuickTouchBanner: Boolean,
    hud2dEditLayoutMode: Boolean,
    isOneHandedActive: Boolean = false,
    hudMacroStripVisible: Boolean = false,
    hasMacroStripClearance: Boolean = true,
    hasVerticalClearance: Boolean = true,
): Boolean = showInlineCamGfxOverlay &&
    !zenMode &&
    !isInPip &&
    !imeVisible &&
    !anyOverlayOpen &&
    !dockedViewportHostActive &&
    !hasSelectedPick &&
    !hasQuickTouchBanner &&
    !hud2dEditLayoutMode &&
    !isOneHandedActive &&
    (!hudMacroStripVisible || hasMacroStripClearance) &&
    hasVerticalClearance

/**
 * Computes effective top clearance for [WorldInlineSubViewOverlay], accounting for active
 * top-center banners as well as active (collapsed or expanded) minimap height.
 */
fun resolveWorldInlineTopClearance(
    hudTopClearance: Dp,
    minimapTopClearance: Dp,
    activeTopBannerHeightDp: Dp = 0.dp,
    minimapVisible: Boolean = false,
    minimapHeightDp: Dp = HUD_MINIMAP_COLLAPSED_PILL_HEIGHT,
    verticalGutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
): Dp {
    val bannerClearance = if (activeTopBannerHeightDp > 0.dp) {
        hudTopClearance + activeTopBannerHeightDp + verticalGutter
    } else {
        hudTopClearance
    }
    val minimapClearance = if (minimapVisible) {
        minimapTopClearance + minimapHeightDp.coerceAtLeast(0.dp) + verticalGutter
    } else {
        minimapTopClearance
    }
    return maxOf(bannerClearance, minimapClearance)
}

/**
 * Resolves the effective [HudMacroStripOverlay] height (in dp), preferring the measured height
 * when available and falling back to [resolveHudMacroStripFallbackDimensions] for [macroStripScale].
 */
fun resolveWorldInlineMacroStripHeightDp(
    measuredMacroStripHeightDp: Dp = Dp.Unspecified,
    macroStripScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    if (measuredMacroStripHeightDp != Dp.Unspecified && measuredMacroStripHeightDp > 0.dp) {
        return measuredMacroStripHeightDp
    }
    return resolveHudMacroStripFallbackDimensions(macroStripScale = macroStripScale).heightDp
}

/**
 * Resolves the effective vertical height available to [WorldInlineSubViewOverlay] for bottom
 * padding safety caps and vertical clearance checks: during `TABLETOP` posture the inline strip
 * is hosted in the lower pane, so calculations run against [WorldHudFoldableSafePaneMetrics.bottomPaneHeightDp]
 * instead of the full [viewportHeightDp].
 */
fun resolveWorldInlineEffectiveViewportHeightDp(
    viewportHeightDp: Dp,
    foldableSafePanes: WorldHudFoldableSafePaneMetrics,
): Dp = if (foldableSafePanes.isTabletopConstrained) {
    foldableSafePanes.bottomPaneHeightDp
} else {
    viewportHeightDp
}

/**
 * Resolves the effective top clearance for [WorldInlineSubViewOverlay]: during `TABLETOP` posture
 * top chrome (top bar, banner, minimap) sits in the upper pane above the hinge, so the lower pane
 * has `0.dp` top clearance inside its own bounds.
 */
fun resolveWorldInlineEffectiveTopClearanceDp(
    topClearanceDp: Dp,
    foldableSafePanes: WorldHudFoldableSafePaneMetrics,
): Dp = if (foldableSafePanes.isTabletopConstrained) {
    0.dp
} else {
    topClearanceDp
}

/** Computes the remaining vertical clearance (in dp) between top HUD/banners and the inline strip bottom. */
fun computeWorldInlineAvailableVerticalClearance(
    viewportHeightDp: Dp,
    topClearanceDp: Dp,
    inlineBottomPaddingDp: Dp,
    verticalGutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
): Dp = (viewportHeightDp - topClearanceDp - inlineBottomPaddingDp - verticalGutter).coerceAtLeast(0.dp)

/** Resolves the scaled max width of [WorldInlineSubViewOverlay] for [hudScale]. */
fun resolveWorldInlineStripMaxWidthDp(
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    return (WORLD_INLINE_STRIP_MAX_WIDTH.value * clampedScale).dp
}

/**
 * Resolves the required vertical clearance (in dp) for the single-row inline CAM strip or
 * `COMPACT_ROW` GFX strip, expanding with [hudScale], [fontScale], and [largeTypeEnabled]
 * while preserving the [WORLD_INLINE_CAM_HEIGHT] (`112.dp`) baseline floor.
 */
fun resolveWorldInlineCamRequiredHeightDp(
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val sanitizedFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val resolvedFontScale = effectiveFontScale(sanitizedFontScale, largeTypeEnabled).coerceAtLeast(1f)
    val touchTarget = computeScaledTouchTargetDp(scale = clampedScale).value
    val rowGap = WORLD_INLINE_ROW_GAP_DP * clampedScale
    val pillHeight = maxOf(
        touchTarget + WORLD_INLINE_PILL_CHROME_VERTICAL_DP * clampedScale,
        (WORLD_INLINE_PILL_TEXT_LINE_HEIGHT_DP * resolvedFontScale * clampedScale) +
            WORLD_INLINE_PILL_CHROME_VERTICAL_DP * clampedScale,
    )
    val singleRowHeight = maxOf(
        touchTarget,
        (WORLD_INLINE_GFX_TILE_TEXT_LINE_HEIGHT_DP * resolvedFontScale * clampedScale) +
            WORLD_INLINE_GFX_TILE_CHROME_VERTICAL_DP,
    )
    return maxOf(WORLD_INLINE_CAM_HEIGHT, ceil(pillHeight + rowGap + singleRowHeight).dp)
}

/**
 * Resolves the required vertical clearance (in dp) for the 2-row `FULL` inline GFX readout strip,
 * expanding with [hudScale], [fontScale], and [largeTypeEnabled] while preserving the
 * [WORLD_INLINE_GFX_HEIGHT] (`176.dp`) baseline floor.
 */
fun resolveWorldInlineGfxFullRequiredHeightDp(
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val sanitizedFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val resolvedFontScale = effectiveFontScale(sanitizedFontScale, largeTypeEnabled).coerceAtLeast(1f)
    val touchTarget = computeScaledTouchTargetDp(scale = clampedScale).value
    val rowGap = WORLD_INLINE_ROW_GAP_DP * clampedScale
    val pillHeight = maxOf(
        touchTarget + WORLD_INLINE_PILL_CHROME_VERTICAL_DP * clampedScale,
        (WORLD_INLINE_PILL_TEXT_LINE_HEIGHT_DP * resolvedFontScale * clampedScale) +
            WORLD_INLINE_PILL_CHROME_VERTICAL_DP * clampedScale,
    )
    val tileHeight = maxOf(
        touchTarget,
        (WORLD_INLINE_GFX_TILE_TEXT_LINE_HEIGHT_DP * resolvedFontScale * clampedScale) +
            WORLD_INLINE_GFX_TILE_CHROME_VERTICAL_DP,
    )
    return maxOf(WORLD_INLINE_GFX_HEIGHT, ceil(pillHeight + rowGap + tileHeight * 2f + rowGap).dp)
}

/**
 * Resolves the safe vertical headroom reserve (in dp) subtracted from the effective inline viewport
 * height when capping `maxSafeInlineBottomPadding`, expanding with [hudScale], [fontScale], and
 * [largeTypeEnabled].
 */
fun resolveWorldInlineSafeBottomReserveDp(
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
    verticalGutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
): Dp = resolveWorldInlineCamRequiredHeightDp(
    hudScale = hudScale,
    fontScale = fontScale,
    largeTypeEnabled = largeTypeEnabled,
) + verticalGutter

/** Returns true when at least the compact CAM inline strip fits without colliding with top chrome. */
fun hasWorldInlineOverlayVerticalClearance(
    availableVerticalClearanceDp: Dp,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
): Boolean = availableVerticalClearanceDp >= resolveWorldInlineCamRequiredHeightDp(
    hudScale = hudScale,
    fontScale = fontScale,
    largeTypeEnabled = largeTypeEnabled,
)

/**
 * Resolves the 3-state [WorldInlineGfxStripMode] from remaining vertical clearance, expanding
 * thresholds with [hudScale], [fontScale], and [largeTypeEnabled]:
 * - `>= fullThreshold`: [WorldInlineGfxStripMode.FULL] (5-tile 2-row readout strip)
 * - `compactThreshold..<fullThreshold`: [WorldInlineGfxStripMode.COMPACT_ROW] (3-tile single-row Draw/Quality/FPS strip)
 * - `< compactThreshold`: [WorldInlineGfxStripMode.HIDDEN] (hides GFX tab and falls back to CAM)
 */
fun resolveWorldInlineGfxStripMode(
    availableVerticalClearanceDp: Dp,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
): WorldInlineGfxStripMode {
    val fullThreshold = resolveWorldInlineGfxFullRequiredHeightDp(
        hudScale = hudScale,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    )
    val compactThreshold = resolveWorldInlineCamRequiredHeightDp(
        hudScale = hudScale,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    )
    return when {
        availableVerticalClearanceDp >= fullThreshold -> WorldInlineGfxStripMode.FULL
        availableVerticalClearanceDp >= compactThreshold -> WorldInlineGfxStripMode.COMPACT_ROW
        else -> WorldInlineGfxStripMode.HIDDEN
    }
}

/** Returns true when the full GFX readout block fits without colliding with top banners or minimap. */
fun canShowWorldInlineGfxReadoutStrip(
    availableVerticalClearanceDp: Dp,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
): Boolean = resolveWorldInlineGfxStripMode(
    availableVerticalClearanceDp = availableVerticalClearanceDp,
    hudScale = hudScale,
    fontScale = fontScale,
    largeTypeEnabled = largeTypeEnabled,
) == WorldInlineGfxStripMode.FULL

/** Resolves the fallback height (in dp) of [WorldInlineSubViewOverlay] before first measurement. */
fun resolveWorldInlineFallbackHeightDp(
    worldSubView: String,
    gfxStripMode: WorldInlineGfxStripMode,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
): Dp = if (worldSubView == "gfx" && gfxStripMode == WorldInlineGfxStripMode.FULL) {
    resolveWorldInlineGfxFullRequiredHeightDp(
        hudScale = hudScale,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    )
} else {
    resolveWorldInlineCamRequiredHeightDp(
        hudScale = hudScale,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    )
}

/**
 * Computes the viewport-space dp bounding box of [WorldInlineSubViewOverlay] for 2D HUD obstacle
 * avoidance, using measured dimensions when available and falling back to
 * [resolveWorldInlineStripMaxWidthDp] x [resolveWorldInlineFallbackHeightDp].
 */
fun computeWorldInlineSubViewBounds(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    bottomPaddingDp: Dp,
    worldSubView: String,
    gfxStripMode: WorldInlineGfxStripMode,
    startPaddingDp: Dp = 12.dp,
    endPaddingDp: Dp = startPaddingDp,
    measuredWidthDp: Dp = Dp.Unspecified,
    measuredHeightDp: Dp = Dp.Unspecified,
    paneLeftDp: Dp = 0.dp,
    paneTopDp: Dp = 0.dp,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
): HudRect {
    val safeW = viewportWidthDp.coerceAtLeast(0.dp)
    val safeH = viewportHeightDp.coerceAtLeast(0.dp)
    val safeStart = startPaddingDp.coerceAtLeast(0.dp)
    val safeEnd = endPaddingDp.coerceAtLeast(0.dp)
    val availableWidth = (safeW - safeStart - safeEnd).coerceAtLeast(0.dp)
    val rawWidth = if (measuredWidthDp != Dp.Unspecified && measuredWidthDp > 0.dp) {
        measuredWidthDp
    } else {
        resolveWorldInlineStripMaxWidthDp(hudScale = hudScale)
    }
    val effectiveWidth = minOf(rawWidth, availableWidth)
    val fallbackHeight = resolveWorldInlineFallbackHeightDp(
        worldSubView = worldSubView,
        gfxStripMode = gfxStripMode,
        hudScale = hudScale,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    )
    val effectiveHeight = if (measuredHeightDp != Dp.Unspecified && measuredHeightDp > 0.dp) {
        measuredHeightDp
    } else {
        fallbackHeight
    }
    val left = paneLeftDp + safeStart + (availableWidth - effectiveWidth) * 0.5f
    val right = left + effectiveWidth
    val bottom = paneTopDp + (safeH - bottomPaddingDp.coerceAtLeast(0.dp)).coerceIn(0.dp, safeH)
    val top = (bottom - effectiveHeight).coerceAtLeast(paneTopDp)
    return HudRect(
        left = left.value,
        top = top.value,
        right = right.value,
        bottom = bottom.value,
    )
}

/** Cycles draw distance across [WORLD_INLINE_DRAW_DISTANCE_STEPS], wrapping back to `64f`. */
fun nextInlineDrawDistanceMeters(currentMeters: Float): Float = WORLD_INLINE_DRAW_DISTANCE_STEPS.firstOrNull { it > currentMeters + 0.5f }
    ?: WORLD_INLINE_DRAW_DISTANCE_STEPS.first()

/** Resolves the preset label displayed in the inline `QUALITY` tile for [snapshot]. */
fun displayInlineGraphicsPreset(
    snapshot: GraphicsQualitySnapshot,
    excludeAntiAliasing: Boolean = false,
    maxAllowedTextureDimension: Int? = null,
): GraphicsPreset = WorldRenderOptimization.matchingPreset(
    snapshot,
    scope = GraphicsPresetApplyScope.WORLD_ONLY,
    excludeAntiAliasing = excludeAntiAliasing,
    maxAllowedTextureDimension = maxAllowedTextureDimension,
)
    ?: GraphicsPreset.byLevel(
        WorldRenderOptimization.nearestPresetLevel(
            snapshot,
            scope = GraphicsPresetApplyScope.WORLD_ONLY,
            excludeAntiAliasing = excludeAntiAliasing,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        ),
    )

/** Cycles to the next [GraphicsPreset] in the 7-step ladder, wrapping around to [GraphicsPreset.LOW]. */
fun nextInlineGraphicsPreset(
    snapshot: GraphicsQualitySnapshot,
    excludeAntiAliasing: Boolean = false,
    maxAllowedTextureDimension: Int? = null,
): GraphicsPreset {
    val current = displayInlineGraphicsPreset(
        snapshot,
        excludeAntiAliasing = excludeAntiAliasing,
        maxAllowedTextureDimension = maxAllowedTextureDimension,
    )
    val entries = GraphicsPreset.entries
    return entries[(current.ordinal + 1) % entries.size]
}

/** Cycles [FrameRateCap] in declaration order, wrapping back to [FrameRateCap.AUTO]. */
fun nextInlineFrameRateCap(currentCap: FrameRateCap): FrameRateCap {
    val entries = FrameRateCap.entries
    return entries[(currentCap.ordinal + 1) % entries.size]
}

/**
 * Resolves the live V-Sync target FPS to display in the inline `FPS` tile when runtime policy
 * clamps presentation below the user's selected [frameRateCap] (or caps [FrameRateCap.AUTO]),
 * returning `null` when the tile should display [frameRateCap]'s own label.
 */
fun resolveInlineEffectiveFpsTarget(
    frameRateCap: FrameRateCap,
    liveTargetFps: Int?,
    hasPolicyCap: Boolean,
): Int? {
    val live = liveTargetFps?.takeIf { it > 0 } ?: return null
    val selectedCap = frameRateCap.targetFps
    return when {
        selectedCap != null && live < selectedCap -> live
        selectedCap == null && hasPolicyCap -> live
        else -> null
    }
}

/**
 * Cycles Filament shadow detail across allowed runtime levels:
 * - `0` None -> `1` Sun/Moon -> `2` Sun/Moon + Projectors -> `0` when all levels are enabled.
 * - `0` None <-> `1` Sun/Moon when [projectorsShadowEnabled] is false.
 * - `0` None when [sunMoonShadowEnabled] is false.
 */
fun nextInlineShadowDetail(
    currentDetail: Int,
    sunMoonShadowEnabled: Boolean = true,
    projectorsShadowEnabled: Boolean = true,
): Int {
    if (!sunMoonShadowEnabled) return 0
    val effectiveCurrent = when {
        !projectorsShadowEnabled && currentDetail >= 2 -> 1
        else -> currentDetail.coerceIn(0, 2)
    }
    return if (projectorsShadowEnabled) {
        (effectiveCurrent + 1) % 3
    } else {
        if (effectiveCurrent == 0) 1 else 0
    }
}

/**
 * Stateful host connecting [WorldInlineSubViewOverlay] to live [ViewerHost] graphics flows,
 * [rememberGraphicsRuntimePolicyState], and [ScreenSubViewRegistry.SCREEN_WORLD] sub-view selection.
 */
@Composable
fun WorldInlineSubViewOverlayHost(
    host: ViewerHost,
    worldSubView: String,
    camMode: CameraMode,
    onSnapFront: () -> Unit,
    onSelectOrbit: () -> Unit,
    onSelectMouselook: () -> Unit,
    modifier: Modifier = Modifier,
    gfxStripMode: WorldInlineGfxStripMode = WorldInlineGfxStripMode.FULL,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
    val controlCap = runtimePolicy.capabilities
    val graphicsSnapshot by host.graphicsQualitySnapshot.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val batterySaverEnabled by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val telemetryVerbosity by host.telemetryVerbosity.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()

    val excludeAntiAliasing = renderBackendStatus.activeBackend == app.linkpoint.viewer.world.RenderEngineBackend.OPENGL_ES

    val maxAllowedTextureDimension = controlCap.maxAllowedTextureDimension
    val displayPreset = remember(graphicsSnapshot, excludeAntiAliasing, maxAllowedTextureDimension) {
        displayInlineGraphicsPreset(
            graphicsSnapshot,
            excludeAntiAliasing = excludeAntiAliasing,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )
    }
    val effectiveDrawDistanceMeters = remember(
        controlCap,
        graphicsSnapshot.drawDistanceMeters,
        runtimePolicy.governorBudget.drawDistanceScale,
    ) {
        controlCap.effectiveDrawDistanceMeters(
            rawDrawDistanceMeters = graphicsSnapshot.drawDistanceMeters,
            drawDistanceScale = runtimePolicy.governorBudget.drawDistanceScale,
        )
    }
    val drawDistanceScaledDown = effectiveDrawDistanceMeters < graphicsSnapshot.drawDistanceMeters - 0.5f
    val drawPolicyBadgeLabel = controlCap.sliderGovernorBadgeKey(drawDistanceScaledDown)?.localizedLabel()
    val fpsPolicyBadgeLabel = runtimePolicy.frameRateCapBadgeKey?.localizedLabel()
    val effectiveFpsTarget = resolveInlineEffectiveFpsTarget(
        frameRateCap = frameRateCap,
        liveTargetFps = runtimePolicy.vsyncDecision.targetFps.roundToInt(),
        hasPolicyCap = runtimePolicy.frameRateCapBadgeKey != null,
    )
    val effectiveShadowDetail = controlCap.effectiveShadowDetail(graphicsSnapshot.shadowDetail)
    val shadowsEnabled = controlCap.sunMoonShadowEnabled
    val shadowPolicyBadgeLabel = when {
        !controlCap.sunMoonShadowEnabled -> controlCap.sunMoonShadowBadgeKey?.localizedLabel()
        !controlCap.projectorsShadowEnabled -> controlCap.projectorsShadowBadgeKey?.localizedLabel()
        else -> null
    }
    val effectiveBatterySaver = controlCap.effectiveBatterySaverChecked(batterySaverEnabled)
    val batterySaverControlEnabled = controlCap.isBatterySaverControlEnabled
    val batteryPolicyBadgeLabel = controlCap.batterySaverBadgeKey?.localizedLabel()

    WorldInlineSubViewOverlay(
        worldSubView = worldSubView,
        camMode = camMode,
        drawDistanceMeters = effectiveDrawDistanceMeters,
        qualityPreset = displayPreset,
        frameRateCap = frameRateCap,
        shadowDetail = effectiveShadowDetail,
        batterySaverEnabled = effectiveBatterySaver,
        onSelectSubView = { subViewId ->
            host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, subViewId)
        },
        onSnapFront = onSnapFront,
        onSelectOrbit = onSelectOrbit,
        onSelectMouselook = onSelectMouselook,
        onCycleDrawDistance = {
            host.setDrawDistanceMeters(nextInlineDrawDistanceMeters(graphicsSnapshot.drawDistanceMeters))
        },
        onCycleQuality = {
            host.applyGraphicsPreset(
                nextInlineGraphicsPreset(
                    graphicsSnapshot,
                    excludeAntiAliasing = excludeAntiAliasing,
                    maxAllowedTextureDimension = maxAllowedTextureDimension,
                ),
                scope = GraphicsPresetApplyScope.WORLD_ONLY,
            )
        },
        onCycleFrameRateCap = {
            host.setFrameRateCap(nextInlineFrameRateCap(frameRateCap))
        },
        onCycleShadowDetail = {
            if (controlCap.sunMoonShadowEnabled) {
                host.setShadowDetail(
                    nextInlineShadowDetail(
                        currentDetail = graphicsSnapshot.shadowDetail,
                        sunMoonShadowEnabled = controlCap.sunMoonShadowEnabled,
                        projectorsShadowEnabled = controlCap.projectorsShadowEnabled,
                    ),
                )
            }
        },
        onToggleBatterySaver = {
            if (controlCap.isBatterySaverControlEnabled) {
                host.setBatterySaverEnabled(!batterySaverEnabled)
            }
        },
        modifier = modifier,
        gfxStripMode = gfxStripMode,
        telemetryVerbosity = telemetryVerbosity,
        hudScale = hudScale,
        drawPolicyBadgeLabel = drawPolicyBadgeLabel,
        effectiveFpsTarget = effectiveFpsTarget,
        fpsPolicyBadgeLabel = fpsPolicyBadgeLabel,
        shadowsEnabled = shadowsEnabled,
        shadowPolicyBadgeLabel = shadowPolicyBadgeLabel,
        batterySaverControlEnabled = batterySaverControlEnabled,
        batteryPolicyBadgeLabel = batteryPolicyBadgeLabel,
    )
}

/**
 * Non-blocking lower-third inline `CAM` / `GFX` sub-view toggle pill and compact control strip:
 * - `"cam"` displays the `FRONT`, `ORBIT`, and `MOUSELOOK` camera preset chips.
 * - `"gfx"` swaps in the 3-over-2 grid of live tap-to-cycle graphics readout tiles
 *   (`DRAW`, `QUALITY`, `FPS` over `SHADOWS`, `BATTERY`).
 */
@Composable
fun WorldInlineSubViewOverlay(
    worldSubView: String,
    camMode: CameraMode,
    drawDistanceMeters: Float,
    qualityPreset: GraphicsPreset,
    frameRateCap: FrameRateCap,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    onSelectSubView: (String) -> Unit,
    onSnapFront: () -> Unit,
    onSelectOrbit: () -> Unit,
    onSelectMouselook: () -> Unit,
    onCycleDrawDistance: () -> Unit,
    onCycleQuality: () -> Unit,
    onCycleFrameRateCap: () -> Unit,
    onCycleShadowDetail: () -> Unit,
    onToggleBatterySaver: () -> Unit,
    modifier: Modifier = Modifier,
    gfxStripMode: WorldInlineGfxStripMode = WorldInlineGfxStripMode.FULL,
    telemetryVerbosity: TelemetryVerbosity = TelemetryVerbosity.SIMPLE,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    drawPolicyBadgeLabel: String? = null,
    effectiveFpsTarget: Int? = null,
    fpsPolicyBadgeLabel: String? = null,
    shadowsEnabled: Boolean = true,
    shadowPolicyBadgeLabel: String? = null,
    batterySaverControlEnabled: Boolean = true,
    batteryPolicyBadgeLabel: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val scaleTokens = computeSecondaryHudOverlayScaleTokens(
        scale = hudScale,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val clampedScale = scaleTokens.clampedScale
    val touchTargetMinSize = scaleTokens.touchTargetMinSize
    val scaledMaxWidth = resolveWorldInlineStripMaxWidthDp(hudScale = clampedScale)
    val outerSpacing = densityTokens.listSpacing * clampedScale
    val showGfxTab = gfxStripMode != WorldInlineGfxStripMode.HIDDEN
    val isGfxActive = showGfxTab && worldSubView == "gfx"

    Column(
        modifier = modifier
            .widthIn(max = scaledMaxWidth)
            .testTag("world_inline_subview_overlay"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(outerSpacing),
    ) {
        // Inline CAM / GFX segmented toggle pill
        val subViewOptions = buildList {
            add(
                ThemedSegmentedOption(
                    value = "cam",
                    label = stringResource(ViewerResourceBridge.stringResByName("shell_subview_world_camera_short")),
                    contentDescription = stringResource(FeatureWorldToolsR.string.world_inline_subview_cam_cd),
                    testTag = "world_inline_subview_cam",
                ),
            )
            if (showGfxTab) {
                add(
                    ThemedSegmentedOption(
                        value = "gfx",
                        label = stringResource(ViewerResourceBridge.stringResByName("shell_subview_world_graphics_short")),
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_inline_subview_gfx_cd),
                        testTag = "world_inline_subview_gfx",
                    ),
                )
            }
        }
        ThemedSegmentedSelector(
            options = subViewOptions,
            selectedValue = if (isGfxActive) "gfx" else "cam",
            onSelect = onSelectSubView,
            fillMaxWidth = false,
            scrollable = false,
            compact = true,
            useHudScrim = true,
            minTouchTargetHeight = touchTargetMinSize,
            containerTestTag = "world_inline_subview_pill",
        )

        if (isGfxActive) {
            WorldInlineGfxReadoutStrip(
                drawDistanceMeters = drawDistanceMeters,
                qualityPreset = qualityPreset,
                frameRateCap = frameRateCap,
                shadowDetail = shadowDetail,
                batterySaverEnabled = batterySaverEnabled,
                telemetryVerbosity = telemetryVerbosity,
                compactRow = gfxStripMode == WorldInlineGfxStripMode.COMPACT_ROW,
                scaleTokens = scaleTokens,
                onCycleDrawDistance = onCycleDrawDistance,
                onCycleQuality = onCycleQuality,
                onCycleFrameRateCap = onCycleFrameRateCap,
                onCycleShadowDetail = onCycleShadowDetail,
                onToggleBatterySaver = onToggleBatterySaver,
                drawPolicyBadgeLabel = drawPolicyBadgeLabel,
                effectiveFpsTarget = effectiveFpsTarget,
                fpsPolicyBadgeLabel = fpsPolicyBadgeLabel,
                shadowsEnabled = shadowsEnabled,
                shadowPolicyBadgeLabel = shadowPolicyBadgeLabel,
                batterySaverControlEnabled = batterySaverControlEnabled,
                batteryPolicyBadgeLabel = batteryPolicyBadgeLabel,
            )
        } else {
            WorldInlineCamPresetRow(
                camMode = camMode,
                scaleTokens = scaleTokens,
                onSnapFront = onSnapFront,
                onSelectOrbit = onSelectOrbit,
                onSelectMouselook = onSelectMouselook,
            )
        }
    }
}

@Composable
private fun WorldInlineCamPresetRow(
    camMode: CameraMode,
    scaleTokens: SecondaryHudOverlayScaleTokens,
    onSnapFront: () -> Unit,
    onSelectOrbit: () -> Unit,
    onSelectMouselook: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val touchTargetMinSize = scaleTokens.touchTargetMinSize
    val chipSpacing = computeScaledHudSpacingDp(
        baseSpacing = 6.dp,
        scale = scaleTokens.clampedScale,
        minSpacing = 4.dp,
        maxSpacing = 10.dp,
    )
    ThemedFlowActionRow(
        horizontalSpacing = chipSpacing,
        verticalSpacing = chipSpacing,
        modifier = Modifier.testTag("world_inline_cam_row"),
    ) {
        ThemedHudActionChip(
            label = stringResource(ViewerResourceBridge.stringResByName("world_inline_cam_front")),
            accent = cs.primary,
            contentDescription = stringResource(FeatureWorldToolsR.string.world_inline_cam_front_cd),
            onClick = onSnapFront,
            modifier = Modifier
                .defaultMinSize(minWidth = touchTargetMinSize, minHeight = touchTargetMinSize)
                .testTag("world_inline_cam_front"),
        )
        ThemedHudChip(
            label = stringResource(ViewerResourceBridge.stringResByName("world_inline_cam_orbit")),
            selected = camMode == CameraMode.ORBIT,
            accent = cs.primary,
            contentDescription = stringResource(FeatureWorldToolsR.string.world_inline_cam_orbit_cd),
            scale = scaleTokens.clampedScale,
            onClick = onSelectOrbit,
            modifier = Modifier
                .defaultMinSize(minWidth = touchTargetMinSize, minHeight = touchTargetMinSize)
                .testTag("world_inline_cam_orbit"),
        )
        ThemedHudChip(
            label = stringResource(ViewerResourceBridge.stringResByName("world_inline_cam_mouselook")),
            selected = camMode == CameraMode.MOUSELOOK,
            accent = cs.primary,
            contentDescription = stringResource(FeatureWorldToolsR.string.world_inline_cam_mouselook_cd),
            scale = scaleTokens.clampedScale,
            onClick = onSelectMouselook,
            modifier = Modifier
                .defaultMinSize(minWidth = touchTargetMinSize, minHeight = touchTargetMinSize)
                .testTag("world_inline_cam_mouselook"),
        )
    }
}

@Composable
private fun WorldInlineGfxReadoutStrip(
    drawDistanceMeters: Float,
    qualityPreset: GraphicsPreset,
    frameRateCap: FrameRateCap,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    telemetryVerbosity: TelemetryVerbosity,
    compactRow: Boolean,
    scaleTokens: SecondaryHudOverlayScaleTokens,
    onCycleDrawDistance: () -> Unit,
    onCycleQuality: () -> Unit,
    onCycleFrameRateCap: () -> Unit,
    onCycleShadowDetail: () -> Unit,
    onToggleBatterySaver: () -> Unit,
    drawPolicyBadgeLabel: String? = null,
    effectiveFpsTarget: Int? = null,
    fpsPolicyBadgeLabel: String? = null,
    shadowsEnabled: Boolean = true,
    shadowPolicyBadgeLabel: String? = null,
    batterySaverControlEnabled: Boolean = true,
    batteryPolicyBadgeLabel: String? = null,
) {
    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val scaledCompactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing * scaleTokens.clampedScale
    val drawValue = "${drawDistanceMeters.roundToInt()} m"
    val qualityValue = stringResource(qualityPreset.shortLabelRes)
    val fpsValue = if (effectiveFpsTarget != null) {
        stringResource(ViewerResourceBridge.stringResByName("settings_graphics_fps_value"), effectiveFpsTarget)
    } else {
        stringResource(frameRateCap.labelRes())
    }
    val shadowsValue = when (shadowDetail.coerceIn(0, 2)) {
        0 -> stringResource(
            if (isSimple) FeatureWorldToolsR.string.world_inline_gfx_shadows_off_simple else FeatureWorldToolsR.string.world_inline_gfx_shadows_off,
        )

        1 -> stringResource(
            if (isSimple) FeatureWorldToolsR.string.world_inline_gfx_shadows_sun_simple else FeatureWorldToolsR.string.world_inline_gfx_shadows_sun,
        )

        else -> stringResource(
            if (isSimple) FeatureWorldToolsR.string.world_inline_gfx_shadows_all_simple else FeatureWorldToolsR.string.world_inline_gfx_shadows_all,
        )
    }
    val batteryValue = if (batterySaverEnabled) {
        stringResource(
            if (isSimple) FeatureWorldToolsR.string.world_inline_gfx_battery_saver_simple else FeatureWorldToolsR.string.world_inline_gfx_battery_saver,
        )
    } else {
        stringResource(
            if (isSimple) FeatureWorldToolsR.string.world_inline_gfx_battery_full_simple else FeatureWorldToolsR.string.world_inline_gfx_battery_full,
        )
    }

    val drawBaseCd = stringResource(
        if (isSimple) FeatureWorldToolsR.string.world_inline_gfx_draw_cd_simple else FeatureWorldToolsR.string.world_inline_gfx_draw_cd,
        drawValue,
    )
    val drawCd = if (drawPolicyBadgeLabel != null) {
        stringResource(ViewerResourceBridge.stringResByName("world_inline_gfx_policy_capped_cd"), drawBaseCd, drawPolicyBadgeLabel)
    } else {
        drawBaseCd
    }

    val fpsBaseCd = stringResource(
        if (isSimple) FeatureWorldToolsR.string.world_inline_gfx_fps_cd_simple else FeatureWorldToolsR.string.world_inline_gfx_fps_cd,
        fpsValue,
    )
    val fpsCd = if (fpsPolicyBadgeLabel != null) {
        stringResource(ViewerResourceBridge.stringResByName("world_inline_gfx_policy_capped_cd"), fpsBaseCd, fpsPolicyBadgeLabel)
    } else {
        fpsBaseCd
    }

    val shadowsLabel = stringResource(FeatureWorldToolsR.string.world_inline_gfx_shadows_label)
    val shadowsBaseCd = stringResource(FeatureWorldToolsR.string.world_inline_gfx_shadows_cd, shadowsValue)
    val shadowsCd = when {
        !shadowsEnabled && shadowPolicyBadgeLabel != null -> stringResource(
            ViewerResourceBridge.stringResByName("world_inline_gfx_shadows_disabled_cd"),
            shadowsValue,
            shadowPolicyBadgeLabel,
        )

        !shadowsEnabled -> stringResource(
            ViewerResourceBridge.stringResByName("world_inline_gfx_disabled_cd"),
            shadowsLabel,
            shadowsValue,
        )

        shadowPolicyBadgeLabel != null -> stringResource(
            ViewerResourceBridge.stringResByName("world_inline_gfx_policy_capped_cd"),
            shadowsBaseCd,
            shadowPolicyBadgeLabel,
        )

        else -> shadowsBaseCd
    }

    val batteryLabel = stringResource(FeatureWorldToolsR.string.world_inline_gfx_battery_label)
    val batteryCd = when {
        !batterySaverControlEnabled && batteryPolicyBadgeLabel != null -> stringResource(
            ViewerResourceBridge.stringResByName("world_inline_gfx_battery_disabled_cd"),
            batteryValue,
            batteryPolicyBadgeLabel,
        )

        !batterySaverControlEnabled -> stringResource(
            ViewerResourceBridge.stringResByName("world_inline_gfx_disabled_cd"),
            batteryLabel,
            batteryValue,
        )

        else -> stringResource(FeatureWorldToolsR.string.world_inline_gfx_battery_cd, batteryValue)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("world_inline_gfx_strip"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(scaledCompactSpacing),
    ) {
        // Top row: DRAW/VIEW DISTANCE, QUALITY/GRAPHICS, FPS/FRAME RATE
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(scaledCompactSpacing),
        ) {
            WorldInlineGfxReadoutTile(
                label = stringResource(
                    if (isSimple) ViewerResourceBridge.stringResByName("world_inline_gfx_draw_label_simple") else ViewerResourceBridge.stringResByName("world_inline_gfx_draw_label"),
                ),
                value = drawValue,
                accessibleDescription = drawCd,
                highlighted = false,
                scaleTokens = scaleTokens,
                onClick = onCycleDrawDistance,
                policyIndicator = drawPolicyBadgeLabel?.let {
                    {
                        WorldInlineGfxPolicyIndicator(
                            locked = false,
                            scaleTokens = scaleTokens,
                            modifier = Modifier.testTag("world_inline_gfx_draw_policy_indicator"),
                        )
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("world_inline_gfx_draw"),
            )
            WorldInlineGfxReadoutTile(
                label = stringResource(
                    if (isSimple) ViewerResourceBridge.stringResByName("world_inline_gfx_quality_label_simple") else ViewerResourceBridge.stringResByName("world_inline_gfx_quality_label"),
                ),
                value = qualityValue,
                accessibleDescription = stringResource(FeatureWorldToolsR.string.world_inline_gfx_quality_cd, qualityValue),
                highlighted = false,
                scaleTokens = scaleTokens,
                onClick = onCycleQuality,
                modifier = Modifier
                    .weight(1f)
                    .testTag("world_inline_gfx_quality"),
            )
            WorldInlineGfxReadoutTile(
                label = stringResource(
                    if (isSimple) ViewerResourceBridge.stringResByName("world_inline_gfx_fps_label_simple") else ViewerResourceBridge.stringResByName("world_inline_gfx_fps_label"),
                ),
                value = fpsValue,
                accessibleDescription = fpsCd,
                highlighted = false,
                scaleTokens = scaleTokens,
                onClick = onCycleFrameRateCap,
                policyIndicator = fpsPolicyBadgeLabel?.let {
                    {
                        WorldInlineGfxPolicyIndicator(
                            locked = false,
                            scaleTokens = scaleTokens,
                            modifier = Modifier.testTag("world_inline_gfx_fps_policy_indicator"),
                        )
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("world_inline_gfx_fps"),
            )
        }

        // Bottom row: centered SHADOWS, BATTERY (omitted in COMPACT_ROW mode)
        if (!compactRow) {
            Row(
                modifier = Modifier.fillMaxWidth(0.68f),
                horizontalArrangement = Arrangement.spacedBy(scaledCompactSpacing),
            ) {
                WorldInlineGfxReadoutTile(
                    label = shadowsLabel,
                    value = shadowsValue,
                    accessibleDescription = shadowsCd,
                    highlighted = shadowDetail > 0,
                    scaleTokens = scaleTokens,
                    onClick = onCycleShadowDetail,
                    enabled = shadowsEnabled,
                    policyIndicator = if (!shadowsEnabled || shadowPolicyBadgeLabel != null) {
                        {
                            WorldInlineGfxPolicyIndicator(
                                locked = !shadowsEnabled,
                                scaleTokens = scaleTokens,
                                modifier = Modifier.testTag("world_inline_gfx_shadows_policy_indicator"),
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("world_inline_gfx_shadows"),
                )
                WorldInlineGfxReadoutTile(
                    label = batteryLabel,
                    value = batteryValue,
                    accessibleDescription = batteryCd,
                    highlighted = batterySaverEnabled,
                    scaleTokens = scaleTokens,
                    onClick = onToggleBatterySaver,
                    enabled = batterySaverControlEnabled,
                    policyIndicator = if (!batterySaverControlEnabled || batteryPolicyBadgeLabel != null) {
                        {
                            WorldInlineGfxPolicyIndicator(
                                locked = !batterySaverControlEnabled,
                                scaleTokens = scaleTokens,
                                modifier = Modifier.testTag("world_inline_gfx_battery_policy_indicator"),
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("world_inline_gfx_battery"),
                )
            }
        }
    }
}

data class WorldInlineGfxReadoutTileColors(
    val accentColor: Color,
    val containerColorOverride: Color?,
    val borderColorOverride: Color?,
    val labelColor: Color,
    val valueColor: Color,
)

fun resolveWorldInlineGfxPolicyIndicatorTint(
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    locked: Boolean,
): Color = if (locked) {
    stateTokens.hudDisabledContentColor
} else {
    colorScheme.tertiary
}

fun resolveWorldInlineGfxReadoutTileColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    enabled: Boolean,
    highlighted: Boolean,
): WorldInlineGfxReadoutTileColors = if (enabled) {
    WorldInlineGfxReadoutTileColors(
        accentColor = if (highlighted) colorScheme.primary else look.wireframeInactiveBorderColor(colorScheme),
        containerColorOverride = null,
        borderColorOverride = null,
        labelColor = colorScheme.onSurfaceVariant,
        valueColor = if (highlighted) colorScheme.primary else colorScheme.onSurface,
    )
} else {
    WorldInlineGfxReadoutTileColors(
        accentColor = stateTokens.hudDisabledBorderColor,
        containerColorOverride = stateTokens.hudDisabledContainerColor,
        borderColorOverride = stateTokens.hudDisabledBorderColor,
        labelColor = stateTokens.hudDisabledContentColor,
        valueColor = stateTokens.hudDisabledContentColor,
    )
}

@Composable
private fun WorldInlineGfxPolicyIndicator(
    locked: Boolean,
    scaleTokens: SecondaryHudOverlayScaleTokens,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val tint = resolveWorldInlineGfxPolicyIndicatorTint(
        colorScheme = cs,
        stateTokens = stateTokens,
        locked = locked,
    )
    Icon(
        imageVector = if (locked) LinkpointIcons.System.Locked else LinkpointIcons.Status.WarningAmber,
        contentDescription = null,
        tint = tint,
        modifier = modifier.size(WORLD_INLINE_GFX_POLICY_INDICATOR_BASE_SIZE * scaleTokens.clampedScale),
    )
}

@Composable
private fun WorldInlineGfxReadoutTile(
    label: String,
    value: String,
    accessibleDescription: String,
    highlighted: Boolean,
    scaleTokens: SecondaryHudOverlayScaleTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    policyIndicator: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val stateTokens = rememberThemedControlStateTokens()
    val performHaptic = rememberHapticPerformer()
    val interactionSource = remember { MutableInteractionSource() }
    val touchTargetMinSize = scaleTokens.touchTargetMinSize
    val labelStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelSmall)
    val valueStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.titleSmall)
    val microGap = look.densityTokens.microSpacing * scaleTokens.clampedScale
    val tileColors = resolveWorldInlineGfxReadoutTileColors(
        look = look,
        colorScheme = cs,
        stateTokens = stateTokens,
        enabled = enabled,
        highlighted = highlighted,
    )
    val labelColor = tileColors.labelColor
    val valueColor = tileColors.valueColor

    ThemedHudSurface(
        accentColor = tileColors.accentColor,
        containerColorOverride = tileColors.containerColorOverride,
        borderOverride = tileColors.borderColorOverride?.let { borderColor ->
            look.borderStroke(
                color = borderColor,
                enforceContrast = false,
            )
        },
        modifier = modifier
            .defaultMinSize(minWidth = touchTargetMinSize, minHeight = touchTargetMinSize)
            .clip(look.panelShape)
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = enabled,
                shape = look.panelShape,
                stateTokens = stateTokens,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = accessibleDescription
                role = Role.Button
                if (!enabled) {
                    disabled()
                }
            }
            .audioClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onClick()
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = touchTargetMinSize)
                .padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(microGap),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(microGap),
                ) {
                    Text(
                        text = label,
                        style = labelStyle,
                        color = labelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (policyIndicator != null) {
                        policyIndicator()
                    }
                }
                Text(
                    text = value,
                    style = valueStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = valueColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

fun resolveWorldInlineSubViewBottomPadding(
    baseBottomCenterPadding: Dp,
    isSeated: Boolean,
    hudMacroStripVisible: Boolean = false,
    macroStripBottomPadding: Dp = 0.dp,
    macroStripHeight: Dp = HUD_MACRO_STRIP_HEIGHT,
    verticalGutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
): Dp {
    val seatedAdjusted = if (isSeated) {
        baseBottomCenterPadding + WORLD_INLINE_SEATED_EXTRA_CLEARANCE
    } else {
        baseBottomCenterPadding
    }
    return if (hudMacroStripVisible) {
        val macroStripTopClearance = macroStripBottomPadding + macroStripHeight + verticalGutter
        maxOf(seatedAdjusted, macroStripTopClearance)
    } else {
        seatedAdjusted
    }
}
