package app.linkpoint.viewer.world

import androidx.annotation.StringRes

/**
 * String keys for shared contract enums in `:viewer-contracts`, bound to `:app`'s localized
 * `R.string.*` catalog without depending on `:world`'s `WorldHostBridge`.
 */
enum class ViewerContractStringKey {
    ENUM_ANTI_ALIASING_MODE_FXAA,
    ENUM_ANTI_ALIASING_MODE_FXAA_SHORT_LABEL,
    ENUM_ANTI_ALIASING_MODE_MSAA_4X,
    ENUM_ANTI_ALIASING_MODE_MSAA_4X_SHORT_LABEL,
    ENUM_ANTI_ALIASING_MODE_NONE,
    ENUM_ANTI_ALIASING_MODE_NONE_SHORT_LABEL,
    ENUM_ANTI_ALIASING_MODE_TAA,
    ENUM_ANTI_ALIASING_MODE_TAA_SHORT_LABEL,
    ENUM_AVATAR_PBR_MATERIALS_MODE_BASE_COLOR_ONLY,
    ENUM_AVATAR_PBR_MATERIALS_MODE_BASE_COLOR_ONLY_SHORT_LABEL,
    ENUM_AVATAR_PBR_MATERIALS_MODE_FULL,
    ENUM_AVATAR_PBR_MATERIALS_MODE_FULL_SHORT_LABEL,
    ENUM_AVATAR_PBR_MATERIALS_MODE_MATCH_WORLD,
    ENUM_AVATAR_PBR_MATERIALS_MODE_MATCH_WORLD_SHORT_LABEL,
    ENUM_AVATAR_PBR_MATERIALS_MODE_OFF,
    ENUM_AVATAR_PBR_MATERIALS_MODE_OFF_SHORT_LABEL,
    ENUM_FILAMENT_BACKEND_API_OPENGL_ES,
    ENUM_FILAMENT_BACKEND_API_OPENGL_ES_ENGINE_LABEL,
    ENUM_FILAMENT_BACKEND_API_VULKAN,
    ENUM_FILAMENT_BACKEND_API_VULKAN_ENGINE_LABEL,
    ENUM_FILAMENT_GRAPHICS_API_AUTO_SHORT_LABEL,
    ENUM_FILAMENT_GRAPHICS_API_OPENGL_ES_SHORT_LABEL,
    ENUM_FILAMENT_GRAPHICS_API_VULKAN_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_HIGH,
    ENUM_GRAPHICS_PRESET_HIGH_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_HIGH_SUMMARY,
    ENUM_GRAPHICS_PRESET_HIGH_ULTRA,
    ENUM_GRAPHICS_PRESET_HIGH_ULTRA_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_HIGH_ULTRA_SUMMARY,
    ENUM_GRAPHICS_PRESET_LOW,
    ENUM_GRAPHICS_PRESET_LOW_MID,
    ENUM_GRAPHICS_PRESET_LOW_MID_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_LOW_MID_SUMMARY,
    ENUM_GRAPHICS_PRESET_LOW_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_LOW_SUMMARY,
    ENUM_GRAPHICS_PRESET_MID,
    ENUM_GRAPHICS_PRESET_MID_HIGH,
    ENUM_GRAPHICS_PRESET_MID_HIGH_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_MID_HIGH_SUMMARY,
    ENUM_GRAPHICS_PRESET_MID_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_MID_SUMMARY,
    ENUM_GRAPHICS_PRESET_ULTRA,
    ENUM_GRAPHICS_PRESET_ULTRA_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_ULTRA_SUMMARY,
    ENUM_RENDER_ENGINE_BACKEND_FILAMENT_SHORT_LABEL,
    ENUM_RENDER_ENGINE_BACKEND_OPENGL_ES_SHORT_LABEL,
    ENUM_SNAPSHOT_FORMAT_JPEG,
    ENUM_SNAPSHOT_FORMAT_PNG,
    ENUM_SNAPSHOT_FORMAT_ULTRA_HDR,
    ENUM_SSAO_QUALITY_HIGH,
    ENUM_SSAO_QUALITY_HIGH_SHORT_LABEL,
    ENUM_SSAO_QUALITY_LOW,
    ENUM_SSAO_QUALITY_LOW_SHORT_LABEL,
    ENUM_SSAO_QUALITY_MEDIUM,
    ENUM_SSAO_QUALITY_MEDIUM_SHORT_LABEL,
    ENUM_SSAO_QUALITY_OFF,
    ENUM_SSAO_QUALITY_OFF_SHORT_LABEL,
    ENUM_V_SYNC_MODE_ADAPTIVE,
    ENUM_V_SYNC_MODE_ADAPTIVE_SHORT_LABEL,
    ENUM_V_SYNC_MODE_ADAPTIVE_SUMMARY,
    ENUM_V_SYNC_MODE_LOW_LATENCY,
    ENUM_V_SYNC_MODE_LOW_LATENCY_SHORT_LABEL,
    ENUM_V_SYNC_MODE_LOW_LATENCY_SUMMARY,
    ENUM_V_SYNC_MODE_STRICT,
    ENUM_V_SYNC_MODE_STRICT_SHORT_LABEL,
    ENUM_V_SYNC_MODE_STRICT_SUMMARY,
    FILAMENT_API_AUTO_NAME,
    FILAMENT_API_AUTO_SUBTITLE,
    FILAMENT_API_OPENGL_ES_NAME,
    FILAMENT_API_OPENGL_ES_SUBTITLE,
    FILAMENT_API_VULKAN_NAME,
    FILAMENT_API_VULKAN_SUBTITLE,
    FRAME_RATE_CAP_24,
    FRAME_RATE_CAP_30,
    FRAME_RATE_CAP_45,
    FRAME_RATE_CAP_60,
    FRAME_RATE_CAP_AUTO,
    RENDER_ENGINE_FILAMENT_NAME,
    RENDER_ENGINE_FILAMENT_SUBTITLE,
    RENDER_ENGINE_GLES_NAME,
    RENDER_ENGINE_GLES_SUBTITLE,
}

/** Provider mapping [ViewerContractStringKey] to Android `@StringRes` IDs owned by `:app`. */
fun interface ViewerContractStringResourceProvider {
    @StringRes
    fun resId(key: ViewerContractStringKey): Int
}

/**
 * Lightweight bridge resolving `@StringRes` IDs for shared contract enums without depending on
 * `:world` or `:app`.
 */
object ViewerContractStringBridge {
    private const val FALLBACK_RES_ID_BASE: Int = 0x7F9A0000

    @Volatile
    private var appBridgeDiscoveryAttempted: Boolean = false

    @Volatile
    private var installed: Boolean = false

    @Volatile
    private var stringProviderImpl: ViewerContractStringResourceProvider? = null

    fun install(stringProvider: ViewerContractStringResourceProvider) {
        stringProviderImpl = stringProvider
        installed = true
        appBridgeDiscoveryAttempted = true
    }

    private fun ensureDiscovered() {
        if (installed || appBridgeDiscoveryAttempted) return
        synchronized(this) {
            if (installed || appBridgeDiscoveryAttempted) return
            appBridgeDiscoveryAttempted = true
            val _ =
                runCatching {
                    val clazz = Class.forName("app.linkpoint.viewer.world.AppWorldHostBridge")
                    val method = clazz.getMethod("installIfNeeded")
                    val _ = method.invoke(null)
                }
        }
    }

    @StringRes
    fun stringRes(key: ViewerContractStringKey): Int {
        ensureDiscovered()
        return stringProviderImpl?.resId(key) ?: (FALLBACK_RES_ID_BASE + key.ordinal)
    }
}
