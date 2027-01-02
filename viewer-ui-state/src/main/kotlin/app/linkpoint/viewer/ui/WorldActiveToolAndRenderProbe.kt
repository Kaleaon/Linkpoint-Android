package app.linkpoint.viewer.ui

import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

const val SHARED_RENDER_PROBE_TIMEOUT_MS: Long = 350L

/**
 * Awaits `ViewerHost.renderBackendProbeJob` on [Dispatchers.Default] up to [timeoutMs] so
 * [WorldScreen] reuses the shared GLES/Vulkan/EGL probe result (and any runtime `DeviceTier`
 * reclassification) without running duplicate GPU probes or blocking the main thread.
 */
suspend fun awaitSharedRenderBackendProbe(
    probeJob: Job?,
    statusProvider: () -> RenderBackendStatus,
    timeoutMs: Long = SHARED_RENDER_PROBE_TIMEOUT_MS,
): Triple<Int, Int, VulkanCapabilityInfo> = withContext(Dispatchers.Default) {
    if (probeJob != null && !probeJob.isCompleted) {
        val _ = withTimeoutOrNull(timeoutMs.coerceAtLeast(0L)) {
            probeJob.join()
        }
    }
    val sharedStatus = statusProvider()
    Triple(
        sharedStatus.detectedGlesMajor,
        sharedStatus.detectedGlesMinor,
        sharedStatus.vulkanCapability,
    )
}

enum class WorldToolPresentationMode {
    NONE,
    DOCKED_VIEWPORT,
    MODAL_SHEET,
}

/**
 * Width tier for `world_docked_tool_host` when docked as a trailing side drawer on tablets
 * (`>= 600.dp`).
 */
enum class DockedToolHostWidthTier {
    /** Standard `340.dp` trailing side drawer for lightweight HUD drawers. */
    STANDARD_DRAWER,

    /** Content-reader trailing side drawer targeting `480.dp` while preserving a live 3D viewport floor. */
    CONTENT_READER_DRAWER,

    /** Creative-studio trailing panel scaling up to `720.dp` while preserving a live 3D viewport floor. */
    CREATIVE_STUDIO,
}

enum class ActiveWorldTool(
    val presentationMode: WorldToolPresentationMode,
    val dockedWidthTier: DockedToolHostWidthTier = DockedToolHostWidthTier.STANDARD_DRAWER,
) {
    NONE(WorldToolPresentationMode.NONE),
    TOOLS_MENU(WorldToolPresentationMode.MODAL_SHEET),
    COMMAND_PALETTE(WorldToolPresentationMode.MODAL_SHEET),
    QUICK_PREFS(WorldToolPresentationMode.DOCKED_VIEWPORT),
    AO(WorldToolPresentationMode.DOCKED_VIEWPORT),
    PHOTOTOOLS(WorldToolPresentationMode.DOCKED_VIEWPORT),
    EEP_EDITOR(WorldToolPresentationMode.DOCKED_VIEWPORT, DockedToolHostWidthTier.CREATIVE_STUDIO),
    POSER(WorldToolPresentationMode.DOCKED_VIEWPORT),
    PLACES(WorldToolPresentationMode.DOCKED_VIEWPORT, DockedToolHostWidthTier.CREATIVE_STUDIO),
    BODY_SHAPE(WorldToolPresentationMode.DOCKED_VIEWPORT, DockedToolHostWidthTier.CREATIVE_STUDIO),
    OUTFITS(WorldToolPresentationMode.DOCKED_VIEWPORT, DockedToolHostWidthTier.CREATIVE_STUDIO),
    VOICE_MIXER(WorldToolPresentationMode.MODAL_SHEET),
    RLVA_AUDIT(WorldToolPresentationMode.MODAL_SHEET),
    LOVENSE_CONTROL(WorldToolPresentationMode.MODAL_SHEET),
    LSL_BRIDGE(WorldToolPresentationMode.MODAL_SHEET),
    AVATAR_HEALTH(WorldToolPresentationMode.MODAL_SHEET),
    COMBAT_STATUS(WorldToolPresentationMode.MODAL_SHEET),
    PARCEL_BUDGET(WorldToolPresentationMode.MODAL_SHEET),
    VENUE_PROFILE(WorldToolPresentationMode.MODAL_SHEET),
    GRIEF_GUARD_TRAY(WorldToolPresentationMode.MODAL_SHEET),
    VISUAL_COMFORT(WorldToolPresentationMode.MODAL_SHEET),
    GESTURES(WorldToolPresentationMode.MODAL_SHEET),
    TARGET_PICKER(WorldToolPresentationMode.MODAL_SHEET),
    ANIMATION_EXPLORER(WorldToolPresentationMode.DOCKED_VIEWPORT),
    BUILD_STUDIO(WorldToolPresentationMode.DOCKED_VIEWPORT, DockedToolHostWidthTier.CREATIVE_STUDIO),
    ATTACHMENT_FITTER(WorldToolPresentationMode.DOCKED_VIEWPORT, DockedToolHostWidthTier.STANDARD_DRAWER),
    TERRAIN_SCULPT(WorldToolPresentationMode.DOCKED_VIEWPORT),
    SCRIPT_DEBUG(WorldToolPresentationMode.DOCKED_VIEWPORT, DockedToolHostWidthTier.CONTENT_READER_DRAWER),
}

fun isDockedViewportPanelOpen(
    activeTool: ActiveWorldTool,
    camControlsExpanded: Boolean,
): Boolean = activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT ||
    camControlsExpanded
