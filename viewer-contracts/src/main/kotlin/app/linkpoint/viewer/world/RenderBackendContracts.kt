package app.linkpoint.viewer.world

import androidx.annotation.StringRes

/** Minimal preferences contract for GPU probe and Vulkan auto-fallback persistence. */
interface RenderBackendPrefs {
    var cachedGpuRenderer: String
    var cachedGpuRendererFingerprint: String
    var cachedGpuMaxTextureSize: Int
    var vulkanAutoFallbackFingerprint: String
    var vulkanAutoFallbackAppVersion: String
    var vulkanAutoFallbackReason: String
    var vulkanAutoFallbackDetail: String

    fun setVulkanAutoFallbackLatch(
        fingerprint: String,
        appVersion: String,
        reason: String,
        detail: String,
    )

    fun clearVulkanAutoFallbackLatch()
}

/**
 * Selectable 3D rendering backend for Linkpoint's World viewport.
 */
enum class RenderEngineBackend(
    val key: String,
    @param:StringRes val displayNameRes: Int,
    val shortLabel: String,
    @param:StringRes val subtitleRes: Int,
    @param:StringRes val shortLabelRes: Int,
) {
    FILAMENT(
        key = "filament",
        displayNameRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.RENDER_ENGINE_FILAMENT_NAME),
        shortLabel = "Filament",
        subtitleRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.RENDER_ENGINE_FILAMENT_SUBTITLE),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_RENDER_ENGINE_BACKEND_FILAMENT_SHORT_LABEL),
    ),
    OPENGL_ES(
        key = "opengl_es",
        displayNameRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.RENDER_ENGINE_GLES_NAME),
        shortLabel = "OpenGL ES",
        subtitleRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.RENDER_ENGINE_GLES_SUBTITLE),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_RENDER_ENGINE_BACKEND_OPENGL_ES_SHORT_LABEL),
    ),
    ;

    companion object {
        val DEFAULT: RenderEngineBackend = FILAMENT

        fun byKey(key: String?): RenderEngineBackend = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * User-selectable graphics API preference for Filament's `WorldRenderer`.
 */
enum class FilamentGraphicsApi(
    val key: String,
    @param:StringRes val displayNameRes: Int,
    val shortLabel: String,
    @param:StringRes val subtitleRes: Int,
    @param:StringRes val shortLabelRes: Int,
) {
    AUTO(
        key = "auto",
        displayNameRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FILAMENT_API_AUTO_NAME),
        shortLabel = "Auto",
        subtitleRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FILAMENT_API_AUTO_SUBTITLE),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_FILAMENT_GRAPHICS_API_AUTO_SHORT_LABEL),
    ),
    VULKAN(
        key = "vulkan",
        displayNameRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FILAMENT_API_VULKAN_NAME),
        shortLabel = "Vulkan",
        subtitleRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FILAMENT_API_VULKAN_SUBTITLE),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_FILAMENT_GRAPHICS_API_VULKAN_SHORT_LABEL),
    ),
    OPENGL_ES(
        key = "opengl_es",
        displayNameRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FILAMENT_API_OPENGL_ES_NAME),
        shortLabel = "OpenGL ES",
        subtitleRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FILAMENT_API_OPENGL_ES_SUBTITLE),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_FILAMENT_GRAPHICS_API_OPENGL_ES_SHORT_LABEL),
    ),
    ;

    companion object {
        val DEFAULT: FilamentGraphicsApi = AUTO

        fun byKey(key: String?): FilamentGraphicsApi = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * User-selectable V-Sync and frame-pacing policy for Linkpoint's Filament 3D viewport.
 */
enum class VSyncMode(
    val key: String,
    val label: String,
    val shortLabel: String,
    val summary: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val shortLabelRes: Int,
    @param:StringRes val summaryRes: Int,
) {
    ADAPTIVE(
        key = "adaptive",
        label = "Adaptive V-Sync",
        shortLabel = "Adaptive",
        summary = "Dynamically balances frame latency and tearing prevention from live display refresh rate, battery/thermal state, and GPU load",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_ADAPTIVE),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_ADAPTIVE_SHORT_LABEL),
        summaryRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_ADAPTIVE_SUMMARY),
    ),
    STRICT(
        key = "strict",
        label = "Strict V-Sync",
        shortLabel = "Strict",
        summary = "Locks every frame to display V-Sync with extra GPU headroom to prevent tearing and micro-stutter",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_STRICT),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_STRICT_SHORT_LABEL),
        summaryRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_STRICT_SUMMARY),
    ),
    LOW_LATENCY(
        key = "low_latency",
        label = "Low Latency",
        shortLabel = "Low Latency",
        summary = "Minimizes frame queuing and presentation headroom for fastest camera and touch response",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY),
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY_SHORT_LABEL),
        summaryRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY_SUMMARY),
    ),
    ;

    companion object {
        val DEFAULT: VSyncMode = ADAPTIVE

        fun byKey(key: String?): VSyncMode = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Optional user-selected frame-rate ceiling decoupled from Battery Saver visual downgrades.
 */
enum class FrameRateCap(
    val key: String,
    /** Target FPS ceiling, or `null` for [AUTO] (no explicit user cap). */
    val targetFps: Int?,
    val shortLabel: String,
    @param:StringRes val shortLabelRes: Int,
) {
    AUTO(
        key = "auto",
        targetFps = null,
        shortLabel = "Auto",
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FRAME_RATE_CAP_AUTO),
    ),
    FPS_24(
        key = "24",
        targetFps = 24,
        shortLabel = "24 FPS",
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FRAME_RATE_CAP_24),
    ),
    FPS_30(
        key = "30",
        targetFps = 30,
        shortLabel = "30 FPS",
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FRAME_RATE_CAP_30),
    ),
    FPS_45(
        key = "45",
        targetFps = 45,
        shortLabel = "45 FPS",
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FRAME_RATE_CAP_45),
    ),
    FPS_60(
        key = "60",
        targetFps = 60,
        shortLabel = "60 FPS",
        shortLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.FRAME_RATE_CAP_60),
    ),
    ;

    companion object {
        val DEFAULT: FrameRateCap = AUTO

        fun byKey(key: String?): FrameRateCap = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}
