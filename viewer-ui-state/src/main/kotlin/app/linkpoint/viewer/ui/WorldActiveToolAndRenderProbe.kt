package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

const val SHARED_RENDER_PROBE_TIMEOUT_MS: Long = 350L

/**
 * Awaits [ViewerHost.renderBackendProbeJob] on [Dispatchers.Default] up to [timeoutMs] so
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

enum class ActiveWorldTool(val presentationMode: WorldToolPresentationMode) {
    NONE(WorldToolPresentationMode.NONE),
    TOOLS_MENU(WorldToolPresentationMode.MODAL_SHEET),
    COMMAND_PALETTE(WorldToolPresentationMode.MODAL_SHEET),
    QUICK_PREFS(WorldToolPresentationMode.DOCKED_VIEWPORT),
    AO(WorldToolPresentationMode.DOCKED_VIEWPORT),
    PHOTOTOOLS(WorldToolPresentationMode.DOCKED_VIEWPORT),
    EEP_EDITOR(WorldToolPresentationMode.DOCKED_VIEWPORT),
    POSER(WorldToolPresentationMode.DOCKED_VIEWPORT),
    PLACES(WorldToolPresentationMode.DOCKED_VIEWPORT),
    BODY_SHAPE(WorldToolPresentationMode.DOCKED_VIEWPORT),
    OUTFITS(WorldToolPresentationMode.DOCKED_VIEWPORT),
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
    BUILD_STUDIO(WorldToolPresentationMode.DOCKED_VIEWPORT),
    TERRAIN_SCULPT(WorldToolPresentationMode.DOCKED_VIEWPORT),
    SCRIPT_DEBUG(WorldToolPresentationMode.DOCKED_VIEWPORT),
}

fun isDockedViewportPanelOpen(
    activeTool: ActiveWorldTool,
    camControlsExpanded: Boolean,
): Boolean = activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT ||
    camControlsExpanded
