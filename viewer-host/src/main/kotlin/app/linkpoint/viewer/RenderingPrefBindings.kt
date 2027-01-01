package app.linkpoint.viewer

import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.data.AvatarNameplatePrefKeys
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.alwaysShowFriends
import app.linkpoint.viewer.data.anisotropyLevel
import app.linkpoint.viewer.data.avatarDrawDistanceMeters
import app.linkpoint.viewer.data.avatarGroupTitleMode
import app.linkpoint.viewer.data.avatarLodFactor
import app.linkpoint.viewer.data.avatarNameplateBriefSeconds
import app.linkpoint.viewer.data.avatarNameplateMode
import app.linkpoint.viewer.data.avatarPbrMaterialsMode
import app.linkpoint.viewer.data.avatarPhysicsDetail
import app.linkpoint.viewer.data.basePresetLevel
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.colorizeContactSetNameplates
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.dynamicResolutionEnabled
import app.linkpoint.viewer.data.effectsBudgetTier
import app.linkpoint.viewer.data.frameRateCapKey
import app.linkpoint.viewer.data.governorDegradationPriorityKey
import app.linkpoint.viewer.data.gpuSkinningEnabled
import app.linkpoint.viewer.data.highlightFriendsNameplates
import app.linkpoint.viewer.data.ignoreFovZoomForLods
import app.linkpoint.viewer.data.lodFactor
import app.linkpoint.viewer.data.maxAttachmentsPerAvatar
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.maxDrawnObjects
import app.linkpoint.viewer.data.maxNonImpostorAvatars
import app.linkpoint.viewer.data.predictiveTexturePreloading
import app.linkpoint.viewer.data.progressiveDrawDistanceEnabled
import app.linkpoint.viewer.data.progressiveDrawDistanceIntervalSeconds
import app.linkpoint.viewer.data.renderFriendsOnly
import app.linkpoint.viewer.data.shadowResolutionScale
import app.linkpoint.viewer.data.showOwnNameplate
import app.linkpoint.viewer.data.showRenderStats
import app.linkpoint.viewer.data.softShadowPcssEnabled
import app.linkpoint.viewer.data.stereoPreviewEnabled
import app.linkpoint.viewer.data.terrainTriplanarEnabled
import app.linkpoint.viewer.data.volumetricCloudsEnabled
import app.linkpoint.viewer.data.vsyncModeKey
import app.linkpoint.viewer.data.xrHeadTrackingEnabled
import app.linkpoint.viewer.data.xrIpdMm
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.VSyncMode
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Single binding connecting a persisted `GRAPHICS_PHOTOTOOLS` preference [key] to its
 * [Prefs] reader, live [MutableStateFlow] on [ViewerHost], and whether its default value
 * depends on [app.linkpoint.core.DeviceTierDefaults] (directly or via `basePresetLevel`).
 */
internal class RenderingPrefBinding<T>(
    val key: String,
    val tierDependent: Boolean,
    private val readFromPrefs: (Prefs) -> T,
    private val targetFlow: (ViewerHost) -> MutableStateFlow<T>,
) {
    fun rehydrate(host: ViewerHost, prefs: Prefs = host.prefs) {
        targetFlow(host).value = readFromPrefs(prefs)
    }
}

/**
 * Centralized registry of scalar `GRAPHICS_PHOTOTOOLS` preference bindings shared by
 * [ViewerHostSettingsBackupController.reloadPreferencesFromStore] and
 * [applyRuntimeDeviceTierReclassificationImpl].
 *
 * Side-effecting controls (`render_engine_backend`, `filament_graphics_api`, `vram_budget_mb`,
 * `max_texture_dimension`), composite flows (`auroraSettings`), and structured JSON/grid-scoped
 * presets remain handled explicitly in their existing hook order.
 */
internal object RenderingPrefBindings {
    val entries: List<RenderingPrefBinding<*>> = listOf(
        // Core lighting, shadows, and material toggles
        RenderingPrefBinding("pbr_materials_enabled", tierDependent = true, { it.pbrMaterialsEnabled }, { it.pbrMaterialsEnabled }),
        RenderingPrefBinding("dynamic_sky_ibl", tierDependent = true, { it.dynamicSkyIbl }, { it.dynamicSkyIbl }),
        RenderingPrefBinding("shadow_detail", tierDependent = true, { it.shadowDetail }, { it.shadowDetail }),
        RenderingPrefBinding("shadow_resolution_scale", tierDependent = true, { it.shadowResolutionScale }, { it.shadowResolutionScale }),
        RenderingPrefBinding("glow_on", tierDependent = true, { it.glowOn }, { it.glowOn }),
        RenderingPrefBinding("anti_aliasing_mode", tierDependent = true, { it.antiAliasingMode }, { it.antiAliasingMode }),
        RenderingPrefBinding("ssao_quality", tierDependent = true, { it.ssaoQuality }, { it.ssaoQuality }),
        RenderingPrefBinding("ssr_enabled", tierDependent = false, { it.ssrEnabled }, { it.ssrEnabled }),
        // Promoted world shader & base preset controls (defaults derive from deviceTierDefaults / basePresetLevel)
        RenderingPrefBinding("graphics_base_preset_level", tierDependent = true, { it.basePresetLevel }, { it.basePresetLevel }),
        RenderingPrefBinding("anisotropy_level", tierDependent = true, { it.anisotropyLevel }, { it.anisotropyLevel }),
        RenderingPrefBinding("terrain_triplanar_enabled", tierDependent = true, { it.terrainTriplanarEnabled }, { it.terrainTriplanarEnabled }),
        RenderingPrefBinding("volumetric_clouds_enabled", tierDependent = true, { it.volumetricCloudsEnabled }, { it.volumetricCloudsEnabled }),
        RenderingPrefBinding("soft_shadow_pcss_enabled", tierDependent = true, { it.softShadowPcssEnabled }, { it.softShadowPcssEnabled }),
        RenderingPrefBinding("effects_budget_tier", tierDependent = true, { it.effectsBudgetTier }, { it.effectsBudgetTier }),
        // Fixed-default interior lighting & exposure controls
        RenderingPrefBinding("render_attached_lights", tierDependent = false, { it.renderAttachedLights }, { it.renderAttachedLights }),
        RenderingPrefBinding("max_local_lights", tierDependent = false, { it.maxLocalLights }, { it.maxLocalLights }),
        RenderingPrefBinding("bounce_light_level", tierDependent = false, { it.bounceLightLevel }, { it.bounceLightLevel }),
        RenderingPrefBinding("adaptive_exposure", tierDependent = false, { it.adaptiveExposure }, { it.adaptiveExposure }),
        // World geometry, draw distance, and frame pacing
        RenderingPrefBinding("draw_distance_meters", tierDependent = true, { it.drawDistanceMeters }, { it.drawDistanceMeters }),
        RenderingPrefBinding(
            "progressive_draw_distance_enabled",
            tierDependent = false,
            { it.progressiveDrawDistanceEnabled },
            { it.progressiveDrawDistanceEnabled },
        ),
        RenderingPrefBinding(
            "progressive_draw_distance_interval_seconds",
            tierDependent = false,
            { it.progressiveDrawDistanceIntervalSeconds },
            { it.progressiveDrawDistanceIntervalSeconds },
        ),
        RenderingPrefBinding("max_drawn_objects", tierDependent = true, { it.maxDrawnObjects }, { it.maxDrawnObjects }),
        RenderingPrefBinding("mesh_lod_factor", tierDependent = true, { it.lodFactor }, { it.lodFactor }),
        RenderingPrefBinding("ignore_fov_zoom_for_lods", tierDependent = false, { it.ignoreFovZoomForLods }, { it.ignoreFovZoomForLods }),
        RenderingPrefBinding("dynamic_resolution_enabled", tierDependent = false, { it.dynamicResolutionEnabled }, { it.dynamicResolutionEnabled }),
        RenderingPrefBinding("battery_saver_enabled", tierDependent = false, { it.batterySaverEnabled }, { it.batterySaverEnabled }),
        RenderingPrefBinding("vsync_mode", tierDependent = false, { VSyncMode.byKey(it.vsyncModeKey) }, { it.vsyncMode }),
        RenderingPrefBinding("frame_rate_cap", tierDependent = true, { FrameRateCap.byKey(it.frameRateCapKey) }, { it._frameRateCap }),
        RenderingPrefBinding(
            "governor_degradation_priority",
            tierDependent = false,
            { GovernorDegradationPriority.byKey(it.governorDegradationPriorityKey) },
            { it.governorDegradationPriority },
        ),
        RenderingPrefBinding("predictive_texture_preloading", tierDependent = true, { it.predictiveTexturePreloading }, { it.predictiveTexturePreloading }),
        RenderingPrefBinding("keep_world_scene_in_background", tierDependent = true, { it.keepWorldSceneInBackground }, { it.keepWorldSceneInBackground }),
        RenderingPrefBinding("picture_in_picture_enabled", tierDependent = false, { it.pictureInPictureEnabled }, { it.pictureInPictureEnabled }),
        // Avatar complexity, LOD, and rendering controls
        RenderingPrefBinding("max_avatar_complexity", tierDependent = true, { it.maxAvatarComplexity }, { it.maxAvatarComplexity }),
        RenderingPrefBinding("max_non_impostor_avatars", tierDependent = true, { it.maxNonImpostorAvatars }, { it.maxNonImpostorAvatars }),
        RenderingPrefBinding("avatar_lod_factor", tierDependent = true, { it.avatarLodFactor }, { it.avatarLodFactor }),
        RenderingPrefBinding("avatar_pbr_materials_mode", tierDependent = true, { it.avatarPbrMaterialsMode }, { it.avatarPbrMaterialsMode }),
        RenderingPrefBinding("avatar_draw_distance_meters", tierDependent = true, { it.avatarDrawDistanceMeters }, { it.avatarDrawDistanceMeters }),
        RenderingPrefBinding("max_attachments_per_avatar", tierDependent = true, { it.maxAttachmentsPerAvatar }, { it.maxAttachmentsPerAvatar }),
        RenderingPrefBinding("avatar_physics_detail", tierDependent = true, { it.avatarPhysicsDetail }, { it.avatarPhysicsDetail }),
        RenderingPrefBinding("always_show_friends", tierDependent = false, { it.alwaysShowFriends }, { it.alwaysShowFriends }),
        RenderingPrefBinding("render_friends_only", tierDependent = false, { it.renderFriendsOnly }, { it.renderFriendsOnly }),
        RenderingPrefBinding("stereo_preview_enabled", tierDependent = false, { it.stereoPreviewEnabled }, { it.stereoPreviewEnabled }),
        RenderingPrefBinding("gpu_skinning_enabled", tierDependent = false, { it.gpuSkinningEnabled }, { it.gpuSkinningEnabled }),
        // Overlays, nameplates, chat bubbles, parcel lines, telemetry, XR, and weather
        RenderingPrefBinding("show_hover_text", tierDependent = false, { it.showHoverText }, { it.showHoverText }),
        RenderingPrefBinding("show_avatar_nameplates", tierDependent = false, { it.showAvatarNameplates }, { it.showAvatarNameplates }),
        RenderingPrefBinding(AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_MODE, tierDependent = false, { it.avatarNameplateMode }, { it.avatarNameplateMode }),
        RenderingPrefBinding(
            AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_BRIEF_SECONDS,
            tierDependent = false,
            { it.avatarNameplateBriefSeconds },
            { it.avatarNameplateBriefSeconds },
        ),
        RenderingPrefBinding(
            AvatarNameplatePrefKeys.AVATAR_GROUP_TITLE_MODE,
            tierDependent = false,
            { it.avatarGroupTitleMode },
            { it.avatarGroupTitleMode },
        ),
        RenderingPrefBinding(AvatarNameplatePrefKeys.SHOW_OWN_NAMEPLATE, tierDependent = false, { it.showOwnNameplate }, { it.showOwnNameplate }),
        RenderingPrefBinding(
            AvatarNameplatePrefKeys.HIGHLIGHT_FRIENDS_NAMEPLATES,
            tierDependent = false,
            { it.highlightFriendsNameplates },
            { it.highlightFriendsNameplates },
        ),
        RenderingPrefBinding(
            AvatarNameplatePrefKeys.COLORIZE_CONTACT_SET_NAMEPLATES,
            tierDependent = false,
            { it.colorizeContactSetNameplates },
            { it.colorizeContactSetNameplates },
        ),
        RenderingPrefBinding(Prefs.KEY_SHOW_CHAT_BUBBLES, tierDependent = false, { it.showChatBubbles }, { it.showChatBubbles }),
        RenderingPrefBinding("chat_bubble_opacity", tierDependent = false, { it.chatBubbleOpacity }, { it.chatBubbleOpacity }),
        RenderingPrefBinding("chat_bubble_fade_seconds", tierDependent = false, { it.chatBubbleFadeSeconds }, { it.chatBubbleFadeSeconds }),
        RenderingPrefBinding("show_object_chat_bubbles", tierDependent = false, { it.showObjectChatBubbles }, { it.showObjectChatBubbles }),
        RenderingPrefBinding("show_property_lines", tierDependent = false, { it.showPropertyLines }, { it.showPropertyLines }),
        RenderingPrefBinding("show_land_owners", tierDependent = false, { it.showLandOwners }, { it.showLandOwners }),
        RenderingPrefBinding("ban_line_mode", tierDependent = false, { it.banLineMode }, { it.banLineMode }),
        RenderingPrefBinding("show_render_stats", tierDependent = false, { it.showRenderStats }, { it.showRenderStats }),
        RenderingPrefBinding("show_lag_meter", tierDependent = false, { it.showLagMeter }, { it.showLagMeter }),
        RenderingPrefBinding("telemetry_verbosity", tierDependent = false, { it.telemetryVerbosity }, { it.telemetryVerbosity }),
        RenderingPrefBinding("xr_ipd_mm", tierDependent = false, { it.xrIpdMm }, { it.xrIpdMm }),
        RenderingPrefBinding("xr_head_tracking_enabled", tierDependent = false, { it.xrHeadTrackingEnabled }, { it.xrHeadTrackingEnabled }),
        RenderingPrefBinding("weather_preset_key", tierDependent = false, { WeatherPreset.fromKey(it.weatherPresetKey).toSettings() }, { it.weatherSettings }),
    )

    val keys: Set<String> = entries.mapTo(linkedSetOf()) { it.key }

    val tierDependentKeys: Set<String> = entries.filter { it.tierDependent }.mapTo(linkedSetOf()) { it.key }

    /** Rehydrates every scalar rendering preference flow on [host] from [prefs]. */
    fun rehydrateAll(host: ViewerHost, prefs: Prefs = host.prefs) {
        for (binding in entries) {
            binding.rehydrate(host, prefs)
        }
    }

    /**
     * Rehydrates all tier-dependent scalar rendering preference flows on [host] whose keys
     * are not explicitly persisted in [prefs].
     */
    fun rehydrateTierDependentUnset(host: ViewerHost, prefs: Prefs = host.prefs) {
        for (binding in entries) {
            if (binding.tierDependent && !prefs.hasPersistedKey(binding.key)) {
                binding.rehydrate(host, prefs)
            }
        }
    }
}
