package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlin.math.roundToInt

internal val WORLD_INLINE_DRAW_DISTANCE_STEPS: List<Float> = listOf(64f, 96f, 128f, 192f, 256f)

internal val WORLD_INLINE_STRIP_MAX_WIDTH: Dp = 336.dp
internal val WORLD_INLINE_CAM_HEIGHT: Dp = 112.dp
internal val WORLD_INLINE_GFX_HEIGHT: Dp = 176.dp
internal val HUD_MACRO_STRIP_HEIGHT: Dp = 56.dp
internal const val WORLD_INLINE_CAM_PILL_WIDTH_DP: Float = 128f
internal const val WORLD_INLINE_CAM_PILL_HEIGHT_DP: Float = 56f
internal const val WORLD_INLINE_CAM_ROW_WIDTH_DP: Float = 256f
internal const val WORLD_INLINE_CAM_ROW_HEIGHT_DP: Float = 48f
private val WORLD_INLINE_SEATED_EXTRA_CLEARANCE: Dp = 56.dp

/** Three-state vertical layout mode for the inline `GFX` readout strip. */
internal enum class WorldInlineGfxStripMode {
    FULL,
    COMPACT_ROW,
    HIDDEN,
}

/** Resolved layout and obstacle state for [WorldInlineSubViewOverlay]. */
internal data class WorldInlineSubViewLayout(
    val visible: Boolean,
    val inlineBottomPadding: Dp,
    val effectiveInlineTopClearance: Dp,
    val availableVerticalClearance: Dp,
    val gfxStripMode: WorldInlineGfxStripMode,
    val obstacleBounds: HudRect? = null,
)

/**
 * Pure-Kotlin visibility gate for the inline 3D viewport `CAM` / `GFX` sub-view pill and strip.
 * Opt-in via [showInlineCamGfxOverlay], and automatically hides whenever zen mode, PiP, IME,
 * one-handed thumb mode, any blocking/docked sheet or pick overlay, or insufficient vertical
 * clearance (including when [hudMacroStripVisible] occupies the bottom-center band) is active.
 */
internal fun shouldShowWorldInlineSubViewOverlay(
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
internal fun resolveWorldInlineTopClearance(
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
internal fun resolveWorldInlineMacroStripHeightDp(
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
internal fun resolveWorldInlineEffectiveViewportHeightDp(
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
internal fun resolveWorldInlineEffectiveTopClearanceDp(
    topClearanceDp: Dp,
    foldableSafePanes: WorldHudFoldableSafePaneMetrics,
): Dp = if (foldableSafePanes.isTabletopConstrained) {
    0.dp
} else {
    topClearanceDp
}

/** Computes the remaining vertical clearance (in dp) between top HUD/banners and the inline strip bottom. */
internal fun computeWorldInlineAvailableVerticalClearance(
    viewportHeightDp: Dp,
    topClearanceDp: Dp,
    inlineBottomPaddingDp: Dp,
    verticalGutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
): Dp = (viewportHeightDp - topClearanceDp - inlineBottomPaddingDp - verticalGutter).coerceAtLeast(0.dp)

/** Returns true when at least the compact CAM inline strip fits without colliding with top chrome. */
internal fun hasWorldInlineOverlayVerticalClearance(
    availableVerticalClearanceDp: Dp,
): Boolean = availableVerticalClearanceDp >= WORLD_INLINE_CAM_HEIGHT

/**
 * Resolves the 3-state [WorldInlineGfxStripMode] from remaining vertical clearance:
 * - `>= 176.dp`: [WorldInlineGfxStripMode.FULL] (5-tile 2-row readout strip)
 * - `112.dp..<176.dp`: [WorldInlineGfxStripMode.COMPACT_ROW] (3-tile single-row Draw/Quality/FPS strip)
 * - `< 112.dp`: [WorldInlineGfxStripMode.HIDDEN] (hides GFX tab and falls back to CAM)
 */
internal fun resolveWorldInlineGfxStripMode(
    availableVerticalClearanceDp: Dp,
): WorldInlineGfxStripMode = when {
    availableVerticalClearanceDp >= WORLD_INLINE_GFX_HEIGHT -> WorldInlineGfxStripMode.FULL
    availableVerticalClearanceDp >= WORLD_INLINE_CAM_HEIGHT -> WorldInlineGfxStripMode.COMPACT_ROW
    else -> WorldInlineGfxStripMode.HIDDEN
}

/** Returns true when the full 176dp GFX readout block fits without colliding with top banners or minimap. */
internal fun canShowWorldInlineGfxReadoutStrip(
    availableVerticalClearanceDp: Dp,
): Boolean = resolveWorldInlineGfxStripMode(availableVerticalClearanceDp) == WorldInlineGfxStripMode.FULL

/** Resolves the fallback height (in dp) of [WorldInlineSubViewOverlay] before first measurement. */
internal fun resolveWorldInlineFallbackHeightDp(
    worldSubView: String,
    gfxStripMode: WorldInlineGfxStripMode,
): Dp = if (worldSubView == "gfx" && gfxStripMode == WorldInlineGfxStripMode.FULL) {
    WORLD_INLINE_GFX_HEIGHT
} else {
    WORLD_INLINE_CAM_HEIGHT
}

/**
 * Computes the viewport-space dp bounding box of [WorldInlineSubViewOverlay] for 2D HUD obstacle
 * avoidance, using measured dimensions when available and falling back to
 * [WORLD_INLINE_STRIP_MAX_WIDTH] x [resolveWorldInlineFallbackHeightDp].
 */
internal fun computeWorldInlineSubViewBounds(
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
): HudRect {
    val safeW = viewportWidthDp.coerceAtLeast(0.dp)
    val safeH = viewportHeightDp.coerceAtLeast(0.dp)
    val safeStart = startPaddingDp.coerceAtLeast(0.dp)
    val safeEnd = endPaddingDp.coerceAtLeast(0.dp)
    val availableWidth = (safeW - safeStart - safeEnd).coerceAtLeast(0.dp)
    val rawWidth = if (measuredWidthDp != Dp.Unspecified && measuredWidthDp > 0.dp) {
        measuredWidthDp
    } else {
        WORLD_INLINE_STRIP_MAX_WIDTH
    }
    val effectiveWidth = minOf(rawWidth, availableWidth)
    val fallbackHeight = resolveWorldInlineFallbackHeightDp(
        worldSubView = worldSubView,
        gfxStripMode = gfxStripMode,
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
internal fun nextInlineDrawDistanceMeters(currentMeters: Float): Float = WORLD_INLINE_DRAW_DISTANCE_STEPS.firstOrNull { it > currentMeters + 0.5f }
    ?: WORLD_INLINE_DRAW_DISTANCE_STEPS.first()

/** Resolves the preset label displayed in the inline `QUALITY` tile for [snapshot]. */
internal fun displayInlineGraphicsPreset(snapshot: GraphicsQualitySnapshot): GraphicsPreset = WorldRenderOptimization.matchingPreset(snapshot)
    ?: GraphicsPreset.byLevel(WorldRenderOptimization.nearestPresetLevel(snapshot))

/** Cycles to the next [GraphicsPreset] in the 7-step ladder, wrapping around to [GraphicsPreset.LOW]. */
internal fun nextInlineGraphicsPreset(snapshot: GraphicsQualitySnapshot): GraphicsPreset {
    val current = displayInlineGraphicsPreset(snapshot)
    val entries = GraphicsPreset.entries
    return entries[(current.ordinal + 1) % entries.size]
}

/** Cycles [FrameRateCap] in declaration order, wrapping back to [FrameRateCap.AUTO]. */
internal fun nextInlineFrameRateCap(currentCap: FrameRateCap): FrameRateCap {
    val entries = FrameRateCap.entries
    return entries[(currentCap.ordinal + 1) % entries.size]
}

/** Cycles Filament shadow detail (`0` None -> `1` Sun/Moon -> `2` Sun/Moon + Projectors -> `0`). */
internal fun nextInlineShadowDetail(currentDetail: Int): Int = (currentDetail.coerceIn(0, 2) + 1) % 3

/**
 * Stateful host connecting [WorldInlineSubViewOverlay] to live [ViewerHost] graphics flows and
 * [ScreenSubViewRegistry.SCREEN_WORLD] sub-view selection.
 */
@Composable
internal fun WorldInlineSubViewOverlayHost(
    host: ViewerHost,
    worldSubView: String,
    camMode: CameraMode,
    onSnapFront: () -> Unit,
    onSelectOrbit: () -> Unit,
    onSelectMouselook: () -> Unit,
    modifier: Modifier = Modifier,
    gfxStripMode: WorldInlineGfxStripMode = WorldInlineGfxStripMode.FULL,
) {
    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    val shadowDetail by host.shadowDetail.collectAsStateWithLifecycle()
    val shadowScale by host.shadowResolutionScale.collectAsStateWithLifecycle()
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    val bounceLightLevel by host.bounceLightLevel.collectAsStateWithLifecycle()
    val adaptiveExposure by host.adaptiveExposure.collectAsStateWithLifecycle()
    val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    val gpuSkinning by host.gpuSkinningEnabled.collectAsStateWithLifecycle()
    val vramBudgetMb by host.vramBudgetMb.collectAsStateWithLifecycle()
    val maxTextureDimension by host.maxTextureDimension.collectAsStateWithLifecycle()
    val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val maxNonImpostorAvatars by host.maxNonImpostorAvatars.collectAsStateWithLifecycle()
    val avatarLodFactor by host.avatarLodFactor.collectAsStateWithLifecycle()
    val avatarPbrMaterialsMode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
    val avatarDrawDistanceMeters by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
    val maxAttachmentsPerAvatar by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
    val avatarPhysicsDetail by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsStateWithLifecycle()
    val predictivePreloading by host.predictiveTexturePreloading.collectAsStateWithLifecycle()
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()
    val pbrMaterialsEnabled by host.pbrMaterialsEnabled.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val batterySaverEnabled by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val telemetryVerbosity by host.telemetryVerbosity.collectAsStateWithLifecycle()

    val graphicsSnapshot = remember(
        drawDistanceMeters,
        maxDrawnObjects,
        lodFactor,
        dynamicResolution,
        shadowDetail,
        shadowScale,
        glowOn,
        bounceLightLevel,
        adaptiveExposure,
        skyIbl,
        gpuSkinning,
        vramBudgetMb,
        maxTextureDimension,
        maxAvatarComplexity,
        maxNonImpostorAvatars,
        avatarLodFactor,
        avatarPbrMaterialsMode,
        avatarDrawDistanceMeters,
        maxAttachmentsPerAvatar,
        avatarPhysicsDetail,
        antiAliasingMode,
        ssaoQuality,
        ssrEnabled,
        keepWorldInBackground,
        predictivePreloading,
        auroraSettings.godRaysEnabled,
        auroraSettings.skyAuroraEnabled,
        pbrMaterialsEnabled,
    ) {
        GraphicsQualitySnapshot(
            drawDistanceMeters = drawDistanceMeters,
            maxDrawnObjects = maxDrawnObjects,
            lodFactor = lodFactor,
            dynamicResolutionEnabled = dynamicResolution,
            shadowDetail = shadowDetail,
            shadowResolutionScale = shadowScale,
            glowOn = glowOn,
            bounceLightLevel = bounceLightLevel,
            adaptiveExposure = adaptiveExposure,
            dynamicSkyIbl = skyIbl,
            gpuSkinningEnabled = gpuSkinning,
            vramBudgetMb = vramBudgetMb,
            maxAvatarComplexity = maxAvatarComplexity,
            maxNonImpostorAvatars = maxNonImpostorAvatars,
            avatarLodFactor = avatarLodFactor,
            avatarPbrMaterialsMode = avatarPbrMaterialsMode,
            avatarDrawDistanceMeters = avatarDrawDistanceMeters,
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            avatarPhysicsDetail = avatarPhysicsDetail,
            antiAliasingMode = antiAliasingMode,
            ssaoQuality = ssaoQuality,
            ssrEnabled = ssrEnabled,
            maxTextureDimension = maxTextureDimension,
            keepWorldSceneInBackground = keepWorldInBackground,
            predictiveTexturePreloading = predictivePreloading,
            auroraGodRaysEnabled = auroraSettings.godRaysEnabled,
            auroraSkyEnabled = auroraSettings.skyAuroraEnabled,
            pbrMaterialsEnabled = pbrMaterialsEnabled,
        )
    }

    val displayPreset = remember(graphicsSnapshot) {
        displayInlineGraphicsPreset(graphicsSnapshot)
    }

    WorldInlineSubViewOverlay(
        worldSubView = worldSubView,
        camMode = camMode,
        drawDistanceMeters = drawDistanceMeters,
        qualityPreset = displayPreset,
        frameRateCap = frameRateCap,
        shadowDetail = shadowDetail,
        batterySaverEnabled = batterySaverEnabled,
        onSelectSubView = { subViewId ->
            host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, subViewId)
        },
        onSnapFront = onSnapFront,
        onSelectOrbit = onSelectOrbit,
        onSelectMouselook = onSelectMouselook,
        onCycleDrawDistance = {
            host.setDrawDistanceMeters(nextInlineDrawDistanceMeters(drawDistanceMeters))
        },
        onCycleQuality = {
            host.applyGraphicsPreset(nextInlineGraphicsPreset(graphicsSnapshot))
        },
        onCycleFrameRateCap = {
            host.setFrameRateCap(nextInlineFrameRateCap(frameRateCap))
        },
        onCycleShadowDetail = {
            host.setShadowDetail(nextInlineShadowDetail(shadowDetail))
        },
        onToggleBatterySaver = {
            host.setBatterySaverEnabled(!batterySaverEnabled)
        },
        modifier = modifier,
        gfxStripMode = gfxStripMode,
        telemetryVerbosity = telemetryVerbosity,
    )
}

/**
 * Non-blocking lower-third inline `CAM` / `GFX` sub-view toggle pill and compact control strip:
 * - `"cam"` displays the `FRONT`, `ORBIT`, and `MOUSELOOK` camera preset chips.
 * - `"gfx"` swaps in the 3-over-2 grid of live tap-to-cycle graphics readout tiles
 *   (`DRAW`, `QUALITY`, `FPS` over `SHADOWS`, `BATTERY`).
 */
@Composable
internal fun WorldInlineSubViewOverlay(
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
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val showGfxTab = gfxStripMode != WorldInlineGfxStripMode.HIDDEN
    val isGfxActive = showGfxTab && worldSubView == "gfx"

    Column(
        modifier = modifier
            .widthIn(max = WORLD_INLINE_STRIP_MAX_WIDTH)
            .testTag("world_inline_subview_overlay"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        // Inline CAM / GFX segmented toggle pill
        ThemedHudSurface(
            modifier = Modifier.testTag("world_inline_subview_pill"),
        ) {
            ThemedFlowActionRow(
                modifier = Modifier
                    .padding(LocalLinkpointDensity.current.microSpacing)
                    .selectableGroup(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
                fillMaxWidth = false,
            ) {
                ThemedHudChip(
                    label = stringResource(R.string.shell_subview_world_camera_short),
                    selected = !isGfxActive,
                    accent = cs.primary,
                    role = Role.Tab,
                    contentDescription = stringResource(R.string.world_inline_subview_cam_cd),
                    onClick = { onSelectSubView("cam") },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .testTag("world_inline_subview_cam"),
                )
                if (showGfxTab) {
                    ThemedHudChip(
                        label = stringResource(R.string.shell_subview_world_graphics_short),
                        selected = isGfxActive,
                        accent = cs.primary,
                        role = Role.Tab,
                        contentDescription = stringResource(R.string.world_inline_subview_gfx_cd),
                        onClick = { onSelectSubView("gfx") },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("world_inline_subview_gfx"),
                    )
                }
            }
        }

        if (isGfxActive) {
            WorldInlineGfxReadoutStrip(
                drawDistanceMeters = drawDistanceMeters,
                qualityPreset = qualityPreset,
                frameRateCap = frameRateCap,
                shadowDetail = shadowDetail,
                batterySaverEnabled = batterySaverEnabled,
                telemetryVerbosity = telemetryVerbosity,
                compactRow = gfxStripMode == WorldInlineGfxStripMode.COMPACT_ROW,
                onCycleDrawDistance = onCycleDrawDistance,
                onCycleQuality = onCycleQuality,
                onCycleFrameRateCap = onCycleFrameRateCap,
                onCycleShadowDetail = onCycleShadowDetail,
                onToggleBatterySaver = onToggleBatterySaver,
            )
        } else {
            WorldInlineCamPresetRow(
                camMode = camMode,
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
    onSnapFront: () -> Unit,
    onSelectOrbit: () -> Unit,
    onSelectMouselook: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
        modifier = Modifier.testTag("world_inline_cam_row"),
    ) {
        ThemedHudChip(
            label = stringResource(R.string.world_inline_cam_front),
            selected = false,
            accent = cs.primary,
            contentDescription = stringResource(R.string.world_inline_cam_front_cd),
            onClick = onSnapFront,
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                .testTag("world_inline_cam_front"),
        )
        ThemedHudChip(
            label = stringResource(R.string.world_inline_cam_orbit),
            selected = camMode == CameraMode.ORBIT,
            accent = cs.primary,
            contentDescription = stringResource(R.string.world_inline_cam_orbit_cd),
            onClick = onSelectOrbit,
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                .testTag("world_inline_cam_orbit"),
        )
        ThemedHudChip(
            label = stringResource(R.string.world_inline_cam_mouselook),
            selected = camMode == CameraMode.MOUSELOOK,
            accent = cs.primary,
            contentDescription = stringResource(R.string.world_inline_cam_mouselook_cd),
            onClick = onSelectMouselook,
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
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
    onCycleDrawDistance: () -> Unit,
    onCycleQuality: () -> Unit,
    onCycleFrameRateCap: () -> Unit,
    onCycleShadowDetail: () -> Unit,
    onToggleBatterySaver: () -> Unit,
) {
    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val drawValue = "${drawDistanceMeters.roundToInt()} m"
    val qualityValue = stringResource(qualityPreset.shortLabelRes)
    val fpsValue = stringResource(frameRateCap.labelRes())
    val shadowsValue = when (shadowDetail.coerceIn(0, 2)) {
        0 -> stringResource(
            if (isSimple) R.string.world_inline_gfx_shadows_off_simple else R.string.world_inline_gfx_shadows_off,
        )

        1 -> stringResource(
            if (isSimple) R.string.world_inline_gfx_shadows_sun_simple else R.string.world_inline_gfx_shadows_sun,
        )

        else -> stringResource(
            if (isSimple) R.string.world_inline_gfx_shadows_all_simple else R.string.world_inline_gfx_shadows_all,
        )
    }
    val batteryValue = if (batterySaverEnabled) {
        stringResource(
            if (isSimple) R.string.world_inline_gfx_battery_saver_simple else R.string.world_inline_gfx_battery_saver,
        )
    } else {
        stringResource(
            if (isSimple) R.string.world_inline_gfx_battery_full_simple else R.string.world_inline_gfx_battery_full,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("world_inline_gfx_strip"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        // Top row: DRAW/VIEW DISTANCE, QUALITY/GRAPHICS, FPS/FRAME RATE
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            WorldInlineGfxReadoutTile(
                label = stringResource(
                    if (isSimple) R.string.world_inline_gfx_draw_label_simple else R.string.world_inline_gfx_draw_label,
                ),
                value = drawValue,
                accessibleDescription = stringResource(
                    if (isSimple) R.string.world_inline_gfx_draw_cd_simple else R.string.world_inline_gfx_draw_cd,
                    drawValue,
                ),
                highlighted = false,
                onClick = onCycleDrawDistance,
                modifier = Modifier
                    .weight(1f)
                    .testTag("world_inline_gfx_draw"),
            )
            WorldInlineGfxReadoutTile(
                label = stringResource(
                    if (isSimple) R.string.world_inline_gfx_quality_label_simple else R.string.world_inline_gfx_quality_label,
                ),
                value = qualityValue,
                accessibleDescription = stringResource(R.string.world_inline_gfx_quality_cd, qualityValue),
                highlighted = false,
                onClick = onCycleQuality,
                modifier = Modifier
                    .weight(1f)
                    .testTag("world_inline_gfx_quality"),
            )
            WorldInlineGfxReadoutTile(
                label = stringResource(
                    if (isSimple) R.string.world_inline_gfx_fps_label_simple else R.string.world_inline_gfx_fps_label,
                ),
                value = fpsValue,
                accessibleDescription = stringResource(
                    if (isSimple) R.string.world_inline_gfx_fps_cd_simple else R.string.world_inline_gfx_fps_cd,
                    fpsValue,
                ),
                highlighted = false,
                onClick = onCycleFrameRateCap,
                modifier = Modifier
                    .weight(1f)
                    .testTag("world_inline_gfx_fps"),
            )
        }

        // Bottom row: centered SHADOWS, BATTERY (omitted in COMPACT_ROW mode)
        if (!compactRow) {
            Row(
                modifier = Modifier.fillMaxWidth(0.68f),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                WorldInlineGfxReadoutTile(
                    label = stringResource(R.string.world_inline_gfx_shadows_label),
                    value = shadowsValue,
                    accessibleDescription = stringResource(R.string.world_inline_gfx_shadows_cd, shadowsValue),
                    highlighted = shadowDetail > 0,
                    onClick = onCycleShadowDetail,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("world_inline_gfx_shadows"),
                )
                WorldInlineGfxReadoutTile(
                    label = stringResource(R.string.world_inline_gfx_battery_label),
                    value = batteryValue,
                    accessibleDescription = stringResource(R.string.world_inline_gfx_battery_cd, batteryValue),
                    highlighted = batterySaverEnabled,
                    onClick = onToggleBatterySaver,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("world_inline_gfx_battery"),
                )
            }
        }
    }
}

@Composable
private fun WorldInlineGfxReadoutTile(
    label: String,
    value: String,
    accessibleDescription: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val performHaptic = rememberHapticPerformer()

    ThemedHudSurface(
        accentColor = if (highlighted) cs.primary else cs.outlineVariant,
        modifier = modifier
            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
            .clip(look.panelShape)
            .semantics(mergeDescendants = true) {
                contentDescription = accessibleDescription
                role = Role.Button
            }
            .audioClickable(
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
                .defaultMinSize(minHeight = HUD_MIN_TOUCH_TARGET)
                .padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (highlighted) cs.primary else cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal fun resolveWorldInlineSubViewBottomPadding(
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
