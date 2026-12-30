package app.linkpoint.viewer.world

import android.content.Context
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.WorldHapticEvent
import java.util.Locale

/**
 * `:app`-side implementation of [WorldHostBridge], binding `:world` callbacks and [WorldStringKey]
 * lookups to `:app`'s haptics, locale formatters, preferences, and localized `R.string.*` catalog.
 */
object AppWorldHostBridge {
    @Volatile
    private var installed: Boolean = false

    @JvmStatic
    fun installIfNeeded() {
        if (installed) return
        synchronized(this) {
            if (installed) return
            ViewerContractStringBridge.install(
                stringProvider = ViewerContractStringResourceProvider(::resolveContractStringRes),
            )
            WorldHostBridge.install(
                performHaptic = { view, cue, enabled ->
                    LinkpointHaptics.perform(view, cue.toHapticEffect(), enabled)
                },
                localeFormatter =
                object : WorldLocaleFormatter {
                    override fun formatDecimal(
                        value: Float,
                        decimals: Int,
                        locale: Locale,
                    ): String = LocaleFormatters.formatDecimal(value, decimals = decimals, locale = locale)

                    override fun formatMeters(
                        meters: Float,
                        locale: Locale,
                    ): String = LocaleFormatters.formatMeters(meters, locale = locale)

                    override fun format(
                        pattern: String,
                        vararg args: Any?,
                        locale: Locale,
                    ): String = LocaleFormatters.format(pattern, *args, locale = locale)
                },
                renderBackendPrefsFactory = { context: Context ->
                    runCatching { Prefs(context) }.getOrNull()
                },
                stringProvider = WorldStringResourceProvider(::resolveStringRes),
                appVersionTokenProvider = { context: Context? ->
                    val info = AppVersion.read(context)
                    RenderBackendProbe.formatAppVersionToken(info.versionName, info.versionCode)
                },
            )
            installed = true
        }
    }

    fun WorldHapticCue.toHapticEffect(): HapticEffect = when (this) {
        WorldHapticCue.GESTURE_START -> HapticEffect.GESTURE_START
        WorldHapticCue.CHIP_TAP -> HapticEffect.CHIP_TAP
        WorldHapticCue.SLIDER_STEP -> HapticEffect.SLIDER_STEP
        WorldHapticCue.CONFIRM -> HapticEffect.CONFIRM
        WorldHapticCue.HUD_TAP -> HapticEffect.HUD_TAP
    }

    fun WorldGizmoHaptic.toWorldHapticEvent(): WorldHapticEvent = when (this) {
        WorldGizmoHaptic.AxisSelect -> WorldHapticEvent.GizmoAxisSelect
        is WorldGizmoHaptic.SnapDetent -> WorldHapticEvent.GizmoSnapDetent(isZeroCrossing = isZeroCrossing)
    }

    private fun resolveStringRes(key: WorldStringKey): Int = when (key) {
        WorldStringKey.ENUM_ANTI_ALIASING_MODE_FXAA -> R.string.enum_anti_aliasing_mode_fxaa
        WorldStringKey.ENUM_ANTI_ALIASING_MODE_FXAA_SHORT_LABEL -> R.string.enum_anti_aliasing_mode_fxaa_short_label
        WorldStringKey.ENUM_ANTI_ALIASING_MODE_MSAA_4X -> R.string.enum_anti_aliasing_mode_msaa_4x
        WorldStringKey.ENUM_ANTI_ALIASING_MODE_MSAA_4X_SHORT_LABEL -> R.string.enum_anti_aliasing_mode_msaa_4x_short_label
        WorldStringKey.ENUM_ANTI_ALIASING_MODE_NONE -> R.string.enum_anti_aliasing_mode_none
        WorldStringKey.ENUM_ANTI_ALIASING_MODE_NONE_SHORT_LABEL -> R.string.enum_anti_aliasing_mode_none_short_label
        WorldStringKey.ENUM_ANTI_ALIASING_MODE_TAA -> R.string.enum_anti_aliasing_mode_taa
        WorldStringKey.ENUM_ANTI_ALIASING_MODE_TAA_SHORT_LABEL -> R.string.enum_anti_aliasing_mode_taa_short_label
        WorldStringKey.ENUM_FILAMENT_BACKEND_API_OPENGL_ES -> R.string.enum_filament_backend_api_opengl_es
        WorldStringKey.ENUM_FILAMENT_BACKEND_API_OPENGL_ES_ENGINE_LABEL -> R.string.enum_filament_backend_api_opengl_es_engine_label
        WorldStringKey.ENUM_FILAMENT_BACKEND_API_VULKAN -> R.string.enum_filament_backend_api_vulkan
        WorldStringKey.ENUM_FILAMENT_BACKEND_API_VULKAN_ENGINE_LABEL -> R.string.enum_filament_backend_api_vulkan_engine_label
        WorldStringKey.ENUM_FILAMENT_GRAPHICS_API_AUTO_SHORT_LABEL -> R.string.enum_filament_graphics_api_auto_short_label
        WorldStringKey.ENUM_FILAMENT_GRAPHICS_API_OPENGL_ES_SHORT_LABEL -> R.string.enum_filament_graphics_api_opengl_es_short_label
        WorldStringKey.ENUM_FILAMENT_GRAPHICS_API_VULKAN_SHORT_LABEL -> R.string.enum_filament_graphics_api_vulkan_short_label
        WorldStringKey.ENUM_GRAPHICS_PRESET_HIGH -> R.string.enum_graphics_preset_high
        WorldStringKey.ENUM_GRAPHICS_PRESET_HIGH_SHORT_LABEL -> R.string.enum_graphics_preset_high_short_label
        WorldStringKey.ENUM_GRAPHICS_PRESET_HIGH_SUMMARY -> R.string.enum_graphics_preset_high_summary
        WorldStringKey.ENUM_GRAPHICS_PRESET_HIGH_ULTRA -> R.string.enum_graphics_preset_high_ultra
        WorldStringKey.ENUM_GRAPHICS_PRESET_HIGH_ULTRA_SHORT_LABEL -> R.string.enum_graphics_preset_high_ultra_short_label
        WorldStringKey.ENUM_GRAPHICS_PRESET_HIGH_ULTRA_SUMMARY -> R.string.enum_graphics_preset_high_ultra_summary
        WorldStringKey.ENUM_GRAPHICS_PRESET_LOW -> R.string.enum_graphics_preset_low
        WorldStringKey.ENUM_GRAPHICS_PRESET_LOW_MID -> R.string.enum_graphics_preset_low_mid
        WorldStringKey.ENUM_GRAPHICS_PRESET_LOW_MID_SHORT_LABEL -> R.string.enum_graphics_preset_low_mid_short_label
        WorldStringKey.ENUM_GRAPHICS_PRESET_LOW_MID_SUMMARY -> R.string.enum_graphics_preset_low_mid_summary
        WorldStringKey.ENUM_GRAPHICS_PRESET_LOW_SHORT_LABEL -> R.string.enum_graphics_preset_low_short_label
        WorldStringKey.ENUM_GRAPHICS_PRESET_LOW_SUMMARY -> R.string.enum_graphics_preset_low_summary
        WorldStringKey.ENUM_GRAPHICS_PRESET_MID -> R.string.enum_graphics_preset_mid
        WorldStringKey.ENUM_GRAPHICS_PRESET_MID_HIGH -> R.string.enum_graphics_preset_mid_high
        WorldStringKey.ENUM_GRAPHICS_PRESET_MID_HIGH_SHORT_LABEL -> R.string.enum_graphics_preset_mid_high_short_label
        WorldStringKey.ENUM_GRAPHICS_PRESET_MID_HIGH_SUMMARY -> R.string.enum_graphics_preset_mid_high_summary
        WorldStringKey.ENUM_GRAPHICS_PRESET_MID_SHORT_LABEL -> R.string.enum_graphics_preset_mid_short_label
        WorldStringKey.ENUM_GRAPHICS_PRESET_MID_SUMMARY -> R.string.enum_graphics_preset_mid_summary
        WorldStringKey.ENUM_GRAPHICS_PRESET_ULTRA -> R.string.enum_graphics_preset_ultra
        WorldStringKey.ENUM_GRAPHICS_PRESET_ULTRA_SHORT_LABEL -> R.string.enum_graphics_preset_ultra_short_label
        WorldStringKey.ENUM_GRAPHICS_PRESET_ULTRA_SUMMARY -> R.string.enum_graphics_preset_ultra_summary
        WorldStringKey.ENUM_RENDER_ENGINE_BACKEND_FILAMENT_SHORT_LABEL -> R.string.enum_render_engine_backend_filament_short_label
        WorldStringKey.ENUM_RENDER_ENGINE_BACKEND_OPENGL_ES_SHORT_LABEL -> R.string.enum_render_engine_backend_opengl_es_short_label
        WorldStringKey.ENUM_SNAPSHOT_FORMAT_JPEG -> R.string.enum_snapshot_format_jpeg
        WorldStringKey.ENUM_SNAPSHOT_FORMAT_PNG -> R.string.enum_snapshot_format_png
        WorldStringKey.ENUM_SNAPSHOT_FORMAT_ULTRA_HDR -> R.string.enum_snapshot_format_ultra_hdr
        WorldStringKey.ENUM_SNAPSHOT_FRAMING_MODE_CROP -> R.string.enum_snapshot_framing_mode_crop
        WorldStringKey.ENUM_SNAPSHOT_FRAMING_MODE_FIT -> R.string.enum_snapshot_framing_mode_fit
        WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_CUSTOM -> R.string.enum_snapshot_resolution_custom
        WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_HD_1080P -> R.string.enum_snapshot_resolution_hd_1080p
        WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_HI_RES_2K -> R.string.enum_snapshot_resolution_hi_res_2k
        WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_NATIVE -> R.string.enum_snapshot_resolution_native
        WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_PORTRAIT_4_5 -> R.string.enum_snapshot_resolution_portrait_4_5
        WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_SQUARE_1080 -> R.string.enum_snapshot_resolution_square_1080
        WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_VERTICAL_9_16 -> R.string.enum_snapshot_resolution_vertical_9_16
        WorldStringKey.ENUM_SSAO_QUALITY_HIGH -> R.string.enum_ssao_quality_high
        WorldStringKey.ENUM_SSAO_QUALITY_HIGH_SHORT_LABEL -> R.string.enum_ssao_quality_high_short_label
        WorldStringKey.ENUM_SSAO_QUALITY_LOW -> R.string.enum_ssao_quality_low
        WorldStringKey.ENUM_SSAO_QUALITY_LOW_SHORT_LABEL -> R.string.enum_ssao_quality_low_short_label
        WorldStringKey.ENUM_SSAO_QUALITY_MEDIUM -> R.string.enum_ssao_quality_medium
        WorldStringKey.ENUM_SSAO_QUALITY_MEDIUM_SHORT_LABEL -> R.string.enum_ssao_quality_medium_short_label
        WorldStringKey.ENUM_SSAO_QUALITY_OFF -> R.string.enum_ssao_quality_off
        WorldStringKey.ENUM_SSAO_QUALITY_OFF_SHORT_LABEL -> R.string.enum_ssao_quality_off_short_label
        WorldStringKey.ENUM_V_SYNC_MODE_ADAPTIVE -> R.string.enum_v_sync_mode_adaptive
        WorldStringKey.ENUM_V_SYNC_MODE_ADAPTIVE_SHORT_LABEL -> R.string.enum_v_sync_mode_adaptive_short_label
        WorldStringKey.ENUM_V_SYNC_MODE_ADAPTIVE_SUMMARY -> R.string.enum_v_sync_mode_adaptive_summary
        WorldStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY -> R.string.enum_v_sync_mode_low_latency
        WorldStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY_SHORT_LABEL -> R.string.enum_v_sync_mode_low_latency_short_label
        WorldStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY_SUMMARY -> R.string.enum_v_sync_mode_low_latency_summary
        WorldStringKey.ENUM_V_SYNC_MODE_STRICT -> R.string.enum_v_sync_mode_strict
        WorldStringKey.ENUM_V_SYNC_MODE_STRICT_SHORT_LABEL -> R.string.enum_v_sync_mode_strict_short_label
        WorldStringKey.ENUM_V_SYNC_MODE_STRICT_SUMMARY -> R.string.enum_v_sync_mode_strict_summary
        WorldStringKey.ENUM_VIDEO_RESOLUTION_FHD_1080P -> R.string.enum_video_resolution_fhd_1080p
        WorldStringKey.ENUM_VIDEO_RESOLUTION_HD_720P -> R.string.enum_video_resolution_hd_720p
        WorldStringKey.ENUM_VIDEO_RESOLUTION_PORTRAIT_4_5 -> R.string.enum_video_resolution_portrait_4_5
        WorldStringKey.ENUM_VIDEO_RESOLUTION_SD_480P -> R.string.enum_video_resolution_sd_480p
        WorldStringKey.ENUM_VIDEO_RESOLUTION_SQUARE_1_1 -> R.string.enum_video_resolution_square_1_1
        WorldStringKey.ENUM_VIDEO_RESOLUTION_VERTICAL_9_16 -> R.string.enum_video_resolution_vertical_9_16
        WorldStringKey.FILAMENT_API_AUTO_NAME -> R.string.filament_api_auto_name
        WorldStringKey.FILAMENT_API_AUTO_SUBTITLE -> R.string.filament_api_auto_subtitle
        WorldStringKey.FILAMENT_API_OPENGL_ES_NAME -> R.string.filament_api_opengl_es_name
        WorldStringKey.FILAMENT_API_OPENGL_ES_SUBTITLE -> R.string.filament_api_opengl_es_subtitle
        WorldStringKey.FILAMENT_API_VULKAN_NAME -> R.string.filament_api_vulkan_name
        WorldStringKey.FILAMENT_API_VULKAN_SUBTITLE -> R.string.filament_api_vulkan_subtitle
        WorldStringKey.FRAME_RATE_CAP_24 -> R.string.frame_rate_cap_24
        WorldStringKey.FRAME_RATE_CAP_30 -> R.string.frame_rate_cap_30
        WorldStringKey.FRAME_RATE_CAP_45 -> R.string.frame_rate_cap_45
        WorldStringKey.FRAME_RATE_CAP_60 -> R.string.frame_rate_cap_60
        WorldStringKey.FRAME_RATE_CAP_AUTO -> R.string.frame_rate_cap_auto
        WorldStringKey.RENDER_ENGINE_FILAMENT_NAME -> R.string.render_engine_filament_name
        WorldStringKey.RENDER_ENGINE_FILAMENT_SUBTITLE -> R.string.render_engine_filament_subtitle
        WorldStringKey.RENDER_ENGINE_GLES_NAME -> R.string.render_engine_gles_name
        WorldStringKey.RENDER_ENGINE_GLES_SUBTITLE -> R.string.render_engine_gles_subtitle
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_ADAPT -> R.string.settings_graphics_vsync_badge_adapt
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_ECO -> R.string.settings_graphics_vsync_badge_eco
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_GAME_ECO -> R.string.settings_graphics_vsync_badge_game_eco
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_LOW_LATENCY -> R.string.settings_graphics_vsync_badge_low_latency
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_PIP -> R.string.settings_graphics_vsync_badge_pip
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_SAVER -> R.string.settings_graphics_vsync_badge_saver
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_STRICT -> R.string.settings_graphics_vsync_badge_strict
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_CAP -> R.string.settings_graphics_vsync_badge_suffix_cap
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_LOAD -> R.string.settings_graphics_vsync_badge_suffix_load
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_LOW_BATTERY -> R.string.settings_graphics_vsync_badge_suffix_low_battery
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_SAVER -> R.string.settings_graphics_vsync_badge_suffix_saver
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_THERMAL -> R.string.settings_graphics_vsync_badge_suffix_thermal
        WorldStringKey.SETTINGS_GRAPHICS_VSYNC_BADGE_THERMAL -> R.string.settings_graphics_vsync_badge_thermal
        WorldStringKey.SHELL_BUG_REPORT_SNAPSHOT_SOURCE_ATTACHED_IMAGE -> R.string.shell_bug_report_snapshot_source_attached_image
        WorldStringKey.SHELL_BUG_REPORT_SNAPSHOT_SOURCE_LIVE_VIEWPORT -> R.string.shell_bug_report_snapshot_source_live_viewport
        WorldStringKey.SHELL_BUG_REPORT_SNAPSHOT_SOURCE_VIEWPORT -> R.string.shell_bug_report_snapshot_source_viewport
        WorldStringKey.WORLD_A11Y_DISTANCE_METERS -> R.string.world_a11y_distance_meters
        WorldStringKey.WORLD_A11Y_OBJECT_FALLBACK -> R.string.world_a11y_object_fallback
        WorldStringKey.WORLD_A11Y_RESIDENT_FALLBACK -> R.string.world_a11y_resident_fallback
        WorldStringKey.WORLD_A11Y_ROLE_INTERACTIVE_OBJECT -> R.string.world_a11y_role_interactive_object
        WorldStringKey.WORLD_A11Y_ROLE_OBJECT -> R.string.world_a11y_role_object
        WorldStringKey.WORLD_A11Y_ROLE_RESIDENT -> R.string.world_a11y_role_resident
        WorldStringKey.WORLD_A11Y_TARGET_LABEL -> R.string.world_a11y_target_label
        WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_DRAIN_FAILED -> R.string.world_video_error_encoder_drain_failed
        WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED -> R.string.world_video_error_encoder_failed
        WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_INIT_FAILED -> R.string.world_video_error_encoder_init_failed
        WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_WORKER_UNAVAILABLE -> R.string.world_video_error_encoder_worker_unavailable
        WorldStringKey.WORLD_VIDEO_ERROR_FINALIZE_FAILED -> R.string.world_video_error_finalize_failed
        WorldStringKey.WORLD_VIDEO_ERROR_REPLAY_ENCODER_INIT_FAILED -> R.string.world_video_error_replay_encoder_init_failed
        WorldStringKey.WORLD_VIDEO_ERROR_REPLAY_SAVE_WORKER_UNAVAILABLE -> R.string.world_video_error_replay_save_worker_unavailable
        WorldStringKey.WORLD_VIDEO_ERROR_SAVE_FAILED -> R.string.world_video_error_save_failed
        WorldStringKey.WORLD_VIDEO_ERROR_SAVE_FAILED_MOVIES -> R.string.world_video_error_save_failed_movies
        WorldStringKey.WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED -> R.string.world_video_error_save_replay_failed
        WorldStringKey.WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED_MOVIES -> R.string.world_video_error_save_replay_failed_movies
        WorldStringKey.WORLD_VIDEO_ERROR_STORAGE_RECORD -> R.string.world_video_error_storage_record
        WorldStringKey.WORLD_VIDEO_ERROR_STORAGE_SAVE_REPLAY -> R.string.world_video_error_storage_save_replay
        WorldStringKey.WORLD_VIEWPORT_3D_CD -> R.string.world_viewport_3d_cd
    }

    private fun resolveContractStringRes(key: ViewerContractStringKey): Int = when (key) {
        ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_FXAA -> R.string.enum_anti_aliasing_mode_fxaa
        ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_FXAA_SHORT_LABEL -> R.string.enum_anti_aliasing_mode_fxaa_short_label
        ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_MSAA_4X -> R.string.enum_anti_aliasing_mode_msaa_4x
        ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_MSAA_4X_SHORT_LABEL -> R.string.enum_anti_aliasing_mode_msaa_4x_short_label
        ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_NONE -> R.string.enum_anti_aliasing_mode_none
        ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_NONE_SHORT_LABEL -> R.string.enum_anti_aliasing_mode_none_short_label
        ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_TAA -> R.string.enum_anti_aliasing_mode_taa
        ViewerContractStringKey.ENUM_ANTI_ALIASING_MODE_TAA_SHORT_LABEL -> R.string.enum_anti_aliasing_mode_taa_short_label
        ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_BASE_COLOR_ONLY -> R.string.enum_avatar_pbr_materials_mode_base_color_only
        ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_BASE_COLOR_ONLY_SHORT_LABEL -> R.string.enum_avatar_pbr_materials_mode_base_color_only_short_label
        ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_FULL -> R.string.enum_avatar_pbr_materials_mode_full
        ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_FULL_SHORT_LABEL -> R.string.enum_avatar_pbr_materials_mode_full_short_label
        ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_MATCH_WORLD -> R.string.enum_avatar_pbr_materials_mode_match_world
        ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_MATCH_WORLD_SHORT_LABEL -> R.string.enum_avatar_pbr_materials_mode_match_world_short_label
        ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_OFF -> R.string.enum_avatar_pbr_materials_mode_off
        ViewerContractStringKey.ENUM_AVATAR_PBR_MATERIALS_MODE_OFF_SHORT_LABEL -> R.string.enum_avatar_pbr_materials_mode_off_short_label
        ViewerContractStringKey.ENUM_FILAMENT_BACKEND_API_OPENGL_ES -> R.string.enum_filament_backend_api_opengl_es
        ViewerContractStringKey.ENUM_FILAMENT_BACKEND_API_OPENGL_ES_ENGINE_LABEL -> R.string.enum_filament_backend_api_opengl_es_engine_label
        ViewerContractStringKey.ENUM_FILAMENT_BACKEND_API_VULKAN -> R.string.enum_filament_backend_api_vulkan
        ViewerContractStringKey.ENUM_FILAMENT_BACKEND_API_VULKAN_ENGINE_LABEL -> R.string.enum_filament_backend_api_vulkan_engine_label
        ViewerContractStringKey.ENUM_FILAMENT_GRAPHICS_API_AUTO_SHORT_LABEL -> R.string.enum_filament_graphics_api_auto_short_label
        ViewerContractStringKey.ENUM_FILAMENT_GRAPHICS_API_OPENGL_ES_SHORT_LABEL -> R.string.enum_filament_graphics_api_opengl_es_short_label
        ViewerContractStringKey.ENUM_FILAMENT_GRAPHICS_API_VULKAN_SHORT_LABEL -> R.string.enum_filament_graphics_api_vulkan_short_label
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_HIGH -> R.string.enum_graphics_preset_high
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_HIGH_SHORT_LABEL -> R.string.enum_graphics_preset_high_short_label
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_HIGH_SUMMARY -> R.string.enum_graphics_preset_high_summary
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_HIGH_ULTRA -> R.string.enum_graphics_preset_high_ultra
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_HIGH_ULTRA_SHORT_LABEL -> R.string.enum_graphics_preset_high_ultra_short_label
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_HIGH_ULTRA_SUMMARY -> R.string.enum_graphics_preset_high_ultra_summary
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_LOW -> R.string.enum_graphics_preset_low
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_LOW_MID -> R.string.enum_graphics_preset_low_mid
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_LOW_MID_SHORT_LABEL -> R.string.enum_graphics_preset_low_mid_short_label
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_LOW_MID_SUMMARY -> R.string.enum_graphics_preset_low_mid_summary
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_LOW_SHORT_LABEL -> R.string.enum_graphics_preset_low_short_label
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_LOW_SUMMARY -> R.string.enum_graphics_preset_low_summary
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_MID -> R.string.enum_graphics_preset_mid
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_MID_HIGH -> R.string.enum_graphics_preset_mid_high
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_MID_HIGH_SHORT_LABEL -> R.string.enum_graphics_preset_mid_high_short_label
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_MID_HIGH_SUMMARY -> R.string.enum_graphics_preset_mid_high_summary
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_MID_SHORT_LABEL -> R.string.enum_graphics_preset_mid_short_label
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_MID_SUMMARY -> R.string.enum_graphics_preset_mid_summary
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_ULTRA -> R.string.enum_graphics_preset_ultra
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_ULTRA_SHORT_LABEL -> R.string.enum_graphics_preset_ultra_short_label
        ViewerContractStringKey.ENUM_GRAPHICS_PRESET_ULTRA_SUMMARY -> R.string.enum_graphics_preset_ultra_summary
        ViewerContractStringKey.ENUM_RENDER_ENGINE_BACKEND_FILAMENT_SHORT_LABEL -> R.string.enum_render_engine_backend_filament_short_label
        ViewerContractStringKey.ENUM_RENDER_ENGINE_BACKEND_OPENGL_ES_SHORT_LABEL -> R.string.enum_render_engine_backend_opengl_es_short_label
        ViewerContractStringKey.ENUM_SNAPSHOT_FORMAT_JPEG -> R.string.enum_snapshot_format_jpeg
        ViewerContractStringKey.ENUM_SNAPSHOT_FORMAT_PNG -> R.string.enum_snapshot_format_png
        ViewerContractStringKey.ENUM_SNAPSHOT_FORMAT_ULTRA_HDR -> R.string.enum_snapshot_format_ultra_hdr
        ViewerContractStringKey.ENUM_SSAO_QUALITY_HIGH -> R.string.enum_ssao_quality_high
        ViewerContractStringKey.ENUM_SSAO_QUALITY_HIGH_SHORT_LABEL -> R.string.enum_ssao_quality_high_short_label
        ViewerContractStringKey.ENUM_SSAO_QUALITY_LOW -> R.string.enum_ssao_quality_low
        ViewerContractStringKey.ENUM_SSAO_QUALITY_LOW_SHORT_LABEL -> R.string.enum_ssao_quality_low_short_label
        ViewerContractStringKey.ENUM_SSAO_QUALITY_MEDIUM -> R.string.enum_ssao_quality_medium
        ViewerContractStringKey.ENUM_SSAO_QUALITY_MEDIUM_SHORT_LABEL -> R.string.enum_ssao_quality_medium_short_label
        ViewerContractStringKey.ENUM_SSAO_QUALITY_OFF -> R.string.enum_ssao_quality_off
        ViewerContractStringKey.ENUM_SSAO_QUALITY_OFF_SHORT_LABEL -> R.string.enum_ssao_quality_off_short_label
        ViewerContractStringKey.ENUM_V_SYNC_MODE_ADAPTIVE -> R.string.enum_v_sync_mode_adaptive
        ViewerContractStringKey.ENUM_V_SYNC_MODE_ADAPTIVE_SHORT_LABEL -> R.string.enum_v_sync_mode_adaptive_short_label
        ViewerContractStringKey.ENUM_V_SYNC_MODE_ADAPTIVE_SUMMARY -> R.string.enum_v_sync_mode_adaptive_summary
        ViewerContractStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY -> R.string.enum_v_sync_mode_low_latency
        ViewerContractStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY_SHORT_LABEL -> R.string.enum_v_sync_mode_low_latency_short_label
        ViewerContractStringKey.ENUM_V_SYNC_MODE_LOW_LATENCY_SUMMARY -> R.string.enum_v_sync_mode_low_latency_summary
        ViewerContractStringKey.ENUM_V_SYNC_MODE_STRICT -> R.string.enum_v_sync_mode_strict
        ViewerContractStringKey.ENUM_V_SYNC_MODE_STRICT_SHORT_LABEL -> R.string.enum_v_sync_mode_strict_short_label
        ViewerContractStringKey.ENUM_V_SYNC_MODE_STRICT_SUMMARY -> R.string.enum_v_sync_mode_strict_summary
        ViewerContractStringKey.FILAMENT_API_AUTO_NAME -> R.string.filament_api_auto_name
        ViewerContractStringKey.FILAMENT_API_AUTO_SUBTITLE -> R.string.filament_api_auto_subtitle
        ViewerContractStringKey.FILAMENT_API_OPENGL_ES_NAME -> R.string.filament_api_opengl_es_name
        ViewerContractStringKey.FILAMENT_API_OPENGL_ES_SUBTITLE -> R.string.filament_api_opengl_es_subtitle
        ViewerContractStringKey.FILAMENT_API_VULKAN_NAME -> R.string.filament_api_vulkan_name
        ViewerContractStringKey.FILAMENT_API_VULKAN_SUBTITLE -> R.string.filament_api_vulkan_subtitle
        ViewerContractStringKey.FRAME_RATE_CAP_24 -> R.string.frame_rate_cap_24
        ViewerContractStringKey.FRAME_RATE_CAP_30 -> R.string.frame_rate_cap_30
        ViewerContractStringKey.FRAME_RATE_CAP_45 -> R.string.frame_rate_cap_45
        ViewerContractStringKey.FRAME_RATE_CAP_60 -> R.string.frame_rate_cap_60
        ViewerContractStringKey.FRAME_RATE_CAP_AUTO -> R.string.frame_rate_cap_auto
        ViewerContractStringKey.RENDER_ENGINE_FILAMENT_NAME -> R.string.render_engine_filament_name
        ViewerContractStringKey.RENDER_ENGINE_FILAMENT_SUBTITLE -> R.string.render_engine_filament_subtitle
        ViewerContractStringKey.RENDER_ENGINE_GLES_NAME -> R.string.render_engine_gles_name
        ViewerContractStringKey.RENDER_ENGINE_GLES_SUBTITLE -> R.string.render_engine_gles_subtitle
    }
}
