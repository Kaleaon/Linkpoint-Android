package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend

internal data class SpatialPinEditorDraft(
    val existingPin: SpatialPin?,
    val regionName: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val gridKey: String,
)

/** Top-level render engine and audio host flows collected by [WorldScreen]. */
internal data class WorldEngineHostState(
    val audioSettings: AudioSettings,
    val renderEngineBackend: RenderEngineBackend,
    val filamentGraphicsApi: FilamentGraphicsApi,
    val renderEngineRetryNonce: Int,
    val renderBackendStatus: RenderBackendStatus,
)

@Composable
internal fun collectWorldEngineHostState(host: ViewerHost): WorldEngineHostState {
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val renderEngineBackend by host.renderEngineBackend.collectAsStateWithLifecycle()
    val filamentGraphicsApi by host.filamentGraphicsApi.collectAsStateWithLifecycle()
    val renderEngineRetryNonce by host.renderEngineRetryNonce.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    return WorldEngineHostState(
        audioSettings = audioSettings,
        renderEngineBackend = renderEngineBackend,
        filamentGraphicsApi = filamentGraphicsApi,
        renderEngineRetryNonce = renderEngineRetryNonce,
        renderBackendStatus = renderBackendStatus,
    )
}

internal data class PerfLagClusterLayout(
    val startPaddingDp: Dp = 8.dp,
    val topOffsetDp: Dp = 8.dp,
    val endPaddingDp: Dp = 8.dp,
    val availableWidthDp: Dp = HUD_PERF_OVERLAY_MAX_WIDTH,
    val maxHeightDp: Dp = HUD_MIN_TOUCH_TARGET,
)

internal data class WorldHudLayoutMetrics(
    val maxWidth: Dp,
    val maxHeight: Dp,
    val isCompactPane: Boolean,
    val isCompactHeight: Boolean,
    val isTabletViewport: Boolean,
    val isNarrowActionStack: Boolean,
    val isCompactMinimap: Boolean,
    val isCompactChatBar: Boolean,
    val viewportMaxHeight: Dp,
    val joystickDiameter: Dp,
    val dpadButtonSize: Dp,
    val movementButtonSize: Dp,
    val movementSpacing: Dp,
    val topEssentialsChipMinHeight: Dp,
    val topEssentialsSpacing: Dp,
    val actionChipMinHeight: Dp,
    val actionSpacing: Dp,
    val chatBarMaxWidth: Dp,
    val chatBarMinHeight: Dp,
    val chatBarScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    val minimapScale: Float,
    val bottomSlots: WorldHudBottomSlots,
    val pick: PickHit?,
    val banner: Pair<PickHit, String>?,
    val extraHudPadH: Dp,
    val extraHudPadTop: Dp,
    val extraHudPadBottom: Dp,
    val dockedViewportHostActive: Boolean,
    val dockedHostLayout: DockedToolHostLayout,
    val dockedTrailingDrawerActive: Boolean,
    val trailingDrawerClearance: Dp,
    val topStartAvailableWidth: Dp,
    val chatBarVisible: Boolean,
    val hudBottomClearance: Dp,
    val bottomCenterClearance: Dp,
    val anyBottomSheetExpanded: Boolean,
    val protectedTopEndBounds: HudRect,
    val imeBottomInsetDp: Dp,
    val minimapClearance: WorldMinimapAndBannerClearance,
    val resolved2dClusterPlacements: Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement>,
    val hud2dDragPreviewContext: WorldHudSlotLayout.Hud2dDragPreviewContext? = null,
    val effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    val oneHandedLayout: WorldHudOneHandedLayoutGeometry? = null,
    val bottomCenterBandBottomPadding: Dp = bottomCenterClearance,
    val showMacroStrip: Boolean = false,
    val hudTapMacros: List<HudTapMacro> = emptyList(),
    val activeTopBannerHeightDp: Dp = 0.dp,
    val foldableSafePanes: WorldHudFoldableSafePaneMetrics = WorldHudFoldableSafePaneMetrics.unconstrained(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
    ),
    val inlineSubViewLayout: WorldInlineSubViewLayout? = null,
    val voiceCaptionsBottomLayout: VoiceCaptionsBottomLayout = VoiceCaptionsBottomLayout(
        WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + extraHudPadBottom,
        VOICE_CAPTIONS_DEFAULT_MAX_WIDTH,
    ),
    val perfLagLayout: PerfLagClusterLayout = PerfLagClusterLayout(),
    val sideToolbarStartClearance: Dp = 0.dp,
    val sideToolbarEndClearance: Dp = 0.dp,
    val sideToolbarReserves: WorldSideToolbarEdgeBandReserves = WorldSideToolbarEdgeBandReserves(),
    val active2dOrientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = maxWidth.value,
        viewportHeightDp = maxHeight.value,
    ),
    val defaultSlotOccupancy: WorldHudDefaultSlotOccupancy = WorldHudDefaultSlotOccupancy.ALL_DEFAULT,
    val showArPassthroughHud: Boolean = false,
    val topLeadingChromeClearanceDp: Dp = 0.dp,
    val topLeadingChromeOccupiedWidthDp: Dp = 0.dp,
    val topCenterChromeClearanceDp: Dp = 0.dp,
    val topCenterChromeOccupiedWidthDp: Dp = 0.dp,
    val vehicleCockpitBudget: VehicleCockpitBudget? = null,
) {
    val isOneHandedActive: Boolean
        get() = effectiveOneHandedMode.isActive
}

internal fun buildStudioTargetSaver(
    resolveObject: (Long) -> SimObject?,
    resolveWorldPosition: (SimObject) -> Vec3 = { it.position },
): Saver<Pair<PickHit?, BuildStudioTab>?, Any> = Saver(
    save = { target ->
        if (target == null) {
            emptyList<Any>()
        } else {
            val (hit, tab) = target
            if (hit == null) {
                listOf(false, tab.name)
            } else {
                listOf(true, tab.name, hit.obj.localId, hit.faceIndex)
            }
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        if (list.size < 2) return@Saver null
        val hasHit = list[0] as? Boolean ?: return@Saver null
        val tabName = list[1] as? String ?: return@Saver null
        val tab = runCatching { BuildStudioTab.valueOf(tabName) }.getOrNull() ?: return@Saver null
        if (!hasHit) {
            null to tab
        } else {
            if (list.size < 4) return@Saver null
            val localId = (list[2] as? Number)?.toLong() ?: return@Saver null
            val faceIndex = (list[3] as? Number)?.toInt() ?: -1
            val obj = resolveObject(localId) ?: return@Saver null
            val worldPos = resolveWorldPosition(obj)
            PickHit(
                obj = obj,
                distance = 0f,
                worldPoint = worldPos,
                localPoint = Vec3.ZERO,
                faceIndex = faceIndex,
                uv = Vec3.ZERO,
                isAvatar = false,
                fullId = obj.fullId,
            ) to tab
        }
    },
)
