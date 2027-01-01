package app.linkpoint.viewer.world

import android.os.Build
import androidx.annotation.StringRes
import app.linkpoint.core.DeviceTier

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
 * Resolved native Filament graphics backend API active in `WorldRenderer`.
 */
enum class FilamentBackendApi(
    val label: String,
    val engineLabel: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val engineLabelRes: Int,
) {
    VULKAN(
        label = "Vulkan",
        engineLabel = "Filament (Vulkan)",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_FILAMENT_BACKEND_API_VULKAN),
        engineLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_FILAMENT_BACKEND_API_VULKAN_ENGINE_LABEL),
    ),
    OPENGL_ES(
        label = "OpenGL ES",
        engineLabel = "Filament (OpenGL ES)",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_FILAMENT_BACKEND_API_OPENGL_ES),
        engineLabelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_FILAMENT_BACKEND_API_OPENGL_ES_ENGINE_LABEL),
    ),
}

/**
 * Structured reason explaining why Filament automatically fell back to OpenGL ES.
 * Formatted into localized user-facing text by Compose UI via `stringResource`.
 */
sealed interface RenderFallbackReason {
    data class GlesVersionTooLow(val major: Int, val minor: Int) : RenderFallbackReason
    data class FilamentInitFailed(val detail: String) : RenderFallbackReason
    data class VulkanUnsupported(val major: Int, val minor: Int) : RenderFallbackReason
    data class VulkanInitFailed(val detail: String) : RenderFallbackReason
}

/**
 * Structured reason explaining why [FilamentGraphicsApi.AUTO] selected OpenGL ES instead of Vulkan.
 * Formatted into localized user-facing text by Compose UI via `stringResource`.
 */
sealed interface VulkanAutoSelectionReason {
    data class VulkanUnsupported(val major: Int, val minor: Int) : VulkanAutoSelectionReason
    data class SdkTooOld(val sdkInt: Int, val minSdkInt: Int = Build.VERSION_CODES.R) : VulkanAutoSelectionReason
    data class DriverDenylisted(val driverLabel: String) : VulkanAutoSelectionReason
    data object GpuRendererUnverified : VulkanAutoSelectionReason
    data object RuntimeCrashLatched : VulkanAutoSelectionReason
    data class InitFailureLatched(val detail: String = "") : VulkanAutoSelectionReason
}

/**
 * Detected Android Vulkan hardware capability metadata queried via `PackageManager`
 * without opening a Vulkan instance or native graphics context.
 */
data class VulkanCapabilityInfo(
    val supported: Boolean = false,
    val versionRaw: Int = 0,
    val major: Int = 0,
    val minor: Int = 0,
    val patch: Int = 0,
    val hardwareLevel: Int = -1,
    val sdkInt: Int = 0,
    val gpuRenderer: String = "",
    val deviceModel: String = "",
    val board: String = "",
) {
    /** Human-readable Vulkan version label (e.g., `Vulkan 1.3.0`, `Vulkan 1.1.0`, or `No Vulkan`). */
    val versionLabel: String
        get() = if (supported && major > 0) "Vulkan $major.$minor.$patch" else "No Vulkan"

    /** True when the device declares Vulkan 1.1 or newer. */
    val isVulkan11OrHigher: Boolean
        get() = supported && (major > 1 || (major == 1 && minor >= 1))

    /** True when the device declares Vulkan 1.2 or newer. */
    val isVulkan12OrHigher: Boolean
        get() = supported && (major > 1 || (major == 1 && minor >= 2))

    /**
     * True when the device declares a Vulkan driver below 1.2 (for example Vulkan 1.0 or 1.1.x).
     * Devices without Vulkan (`supported == false`) return `false`.
     */
    val isVulkanBelow12: Boolean
        get() = supported && major > 0 && !isVulkan12OrHigher
}

/**
 * Live status snapshot of Linkpoint's 3D render engine selection, detected OpenGL ES / Vulkan
 * capability, and whether an automatic fallback occurred.
 */
data class RenderBackendStatus(
    val requestedBackend: RenderEngineBackend = RenderEngineBackend.DEFAULT,
    val activeBackend: RenderEngineBackend = RenderEngineBackend.DEFAULT,
    val detectedGlesMajor: Int = 3,
    val detectedGlesMinor: Int = 0,
    val fallbackOccurred: Boolean = false,
    val fallbackReason: RenderFallbackReason? = null,
    val noticeDismissed: Boolean = false,
    val requestedFilamentApi: FilamentGraphicsApi = FilamentGraphicsApi.DEFAULT,
    val activeFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    val vulkanCapability: VulkanCapabilityInfo = VulkanCapabilityInfo(),
    val autoSelectionReason: VulkanAutoSelectionReason? = null,
    val crashRecoveryReverted: Boolean = false,
    val gpuSkinningSupported: Boolean = true,
) {
    /** Human-readable GPU capability badge (e.g., `OpenGL ES 3.2`, `OpenGL ES 2.0`). */
    val detectedGlesLabel: String
        get() = if (detectedGlesMajor > 0) "OpenGL ES $detectedGlesMajor.$detectedGlesMinor" else "Unknown GLES"

    /** Combined detected GPU capability summary including Vulkan version when supported. */
    val detectedGpuLabel: String
        get() = if (vulkanCapability.supported && vulkanCapability.major > 0) {
            "$detectedGlesLabel · ${vulkanCapability.versionLabel}"
        } else {
            detectedGlesLabel
        }

    /** Human-readable requested graphics API label (e.g., `Filament (Vulkan)`, `Filament (Auto)`, `OpenGL ES`). */
    val requestedGraphicsApiLabel: String
        get() = when (requestedBackend) {
            RenderEngineBackend.FILAMENT -> "${requestedBackend.shortLabel} (${requestedFilamentApi.shortLabel})"
            RenderEngineBackend.OPENGL_ES -> requestedBackend.shortLabel
        }

    /** Human-readable active graphics API label (e.g., `Filament (Vulkan)`, `Filament (OpenGL ES)`). */
    val activeGraphicsApiLabel: String
        get() = when (activeBackend) {
            RenderEngineBackend.FILAMENT -> activeFilamentApi.engineLabel
            RenderEngineBackend.OPENGL_ES -> activeBackend.shortLabel
        }

    /** True when the active backend or explicit Filament API differs from what was requested. */
    val isRequestedDifferentFromActive: Boolean
        get() = requestedBackend != activeBackend ||
            (requestedBackend == RenderEngineBackend.FILAMENT && requestedFilamentApi == FilamentGraphicsApi.VULKAN && activeFilamentApi != FilamentBackendApi.VULKAN) ||
            (requestedBackend == RenderEngineBackend.FILAMENT && requestedFilamentApi == FilamentGraphicsApi.OPENGL_ES && activeFilamentApi != FilamentBackendApi.OPENGL_ES)

    /** True when the in-viewport auto-fallback banner should be visible to the user. */
    val showFallbackBanner: Boolean
        get() = fallbackOccurred && !noticeDismissed

    /** True when PBR material and terrain paths are auto-disabled because Filament is running on Vulkan < 1.2. */
    val pbrAutoDisabledForVulkan: Boolean
        get() = activeBackend == RenderEngineBackend.FILAMENT &&
            activeFilamentApi == FilamentBackendApi.VULKAN &&
            vulkanCapability.isVulkanBelow12

    /** Effective PBR enablement combining the user preference, device tier ceiling, and active-backend Vulkan < 1.2 auto-fallback policy. */
    fun effectivePbrEnabled(
        userEnabled: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Boolean = userEnabled && deviceTier != DeviceTier.CONSTRAINED && !pbrAutoDisabledForVulkan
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
