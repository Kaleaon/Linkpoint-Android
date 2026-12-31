package app.linkpoint.viewer.data

import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.RenderBackendPrefs
import app.linkpoint.viewer.world.SsaoQuality

/** Device rendering backend, post-FX, Aurora streaming, and background-world preference facade. */
interface PrefsDeviceRendering : RenderBackendPrefs {
    var dynamicSkyIbl: Boolean
    var shadowDetail: Int
    var glowOn: Boolean
    var antiAliasingMode: AntiAliasingMode
    var ssaoQuality: SsaoQuality
    var ssrEnabled: Boolean
    var bounceLightLevel: Int
    var adaptiveExposure: Boolean

    /** Render point lights and projectors worn on avatars (default true). */
    var renderAttachedLights: Boolean

    /** User local point-light cap (`-1` = Auto, `0` = Off, `1..24` = numeric cap; default `-1`). */
    var maxLocalLights: Int

    /** Keep the 3D Filament scene parked in memory when switching to Chat, Map, or other tabs. */
    var keepWorldSceneInBackground: Boolean

    /** Opt-in Android Picture-in-Picture mode when leaving the live 3D World viewport (default off). */
    var pictureInPictureEnabled: Boolean

    /** Selected 3D rendering backend (`filament` or `opengl_es`; default `filament`). */
    var renderEngineBackendKey: String

    /** Selected Filament graphics API preference (`auto`, `vulkan`, or `opengl_es`; default `auto`). */
    var filamentGraphicsApiKey: String

    /** Enable glTF 2.0 PBR materials and PBR terrain layers (tier default: off on CONSTRAINED, on otherwise; auto-disabled on Filament Vulkan < 1.2). */
    var pbrMaterialsEnabled: Boolean

    /**
     * Crash-recovery marker for an in-flight Filament engine attempt, encoded by
     * `RenderBackendProbe.encodeRenderAttemptMarker`. Written synchronously (commit)
     * before native engine creation and cleared once an engine is ready; if it is
     * still present at next process start, the previous attempt never completed
     * (native crash / process death) and the backend auto-reverts to Lumiya GLES
     * instead of crash-looping on the persisted Filament preference.
     */
    var renderAttemptMarker: String

    /**
     * Persisted notice recording that crash-recovery auto-reverted a Filament attempt to
     * OpenGL ES (encoded via `RenderBackendProbe.encodeCrashRecoveryNotice`). Survives
     * subsequent app restarts and device reboots until the user explicitly dismisses the
     * notice, selects a renderer/API, or retries Filament/Vulkan in Graphics Settings.
     */
    var renderCrashRecoveryNotice: String

    /** Sun/moon radial god rays shader pass toggle. */
    var auroraGodRaysEnabled: Boolean

    /** Crepuscular god-ray intensity multiplier in [0f, 1f]. */
    var auroraGodRaysIntensity: Float

    /** Twilight/night northern lights sky dome aurora toggle. */
    var auroraSkyEnabled: Boolean

    /** Northern lights sky curtain intensity multiplier in [0f, 1f]. */
    var auroraSkyIntensity: Float

    /** Atmospheric height/inscatter fog density multiplier in [0f, 2f]. */
    var auroraFogDensityMultiplier: Float

    /** Bloom glow strength multiplier in [0f, 1.5f]. */
    var auroraBloomStrength: Float

    /** Progressive avatar/attachment streaming priority toggle. */
    var auroraProgressiveAvatarStreaming: Boolean

    /** Stylized loading silhouette & feet-up reveal presentation mode for streaming avatars. */
    var auroraAvatarLoadingSilhouetteMode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode

    var weatherPresetKey: String
}

internal class PrefsDeviceRenderingDelegate(
    private val host: PrefsStorageHost,
) : PrefsDeviceRendering {
    override var dynamicSkyIbl: Boolean
        get() = host.sp.getBoolean("dynamic_sky_ibl", host.deviceTierDefaults.dynamicSkyIbl)
        set(v) = host.editPrefs { putBoolean("dynamic_sky_ibl", v) }

    override var shadowDetail: Int
        get() = host.sp.getInt("shadow_detail", host.deviceTierDefaults.shadowDetail)
        set(v) = host.editPrefs { putInt("shadow_detail", v.coerceIn(0, 2)) }

    override var glowOn: Boolean
        get() = host.sp.getBoolean("glow_on", host.deviceTierDefaults.glowOn)
        set(v) = host.editPrefs { putBoolean("glow_on", v) }

    override var antiAliasingMode: AntiAliasingMode
        get() = AntiAliasingMode.byKey(host.sp.getString("anti_aliasing_mode", host.deviceTierDefaults.antiAliasingModeKey))
        set(v) = host.editPrefs { putString("anti_aliasing_mode", v.key) }

    override var ssaoQuality: SsaoQuality
        get() = SsaoQuality.byKey(host.sp.getString("ssao_quality", host.deviceTierDefaults.ssaoQualityKey))
        set(v) = host.editPrefs { putString("ssao_quality", v.key) }

    override var ssrEnabled: Boolean
        get() = host.sp.getBoolean("ssr_enabled", false)
        set(v) = host.editPrefs { putBoolean("ssr_enabled", v) }

    override var bounceLightLevel: Int
        get() = host.sp.getInt("bounce_light_level", app.linkpoint.core.scene.BOUNCE_LIGHT_DEFAULT)
        set(v) = host.editPrefs { putInt("bounce_light_level", v.coerceIn(0, 2)) }

    override var adaptiveExposure: Boolean
        get() = host.sp.getBoolean("adaptive_exposure", app.linkpoint.core.scene.ADAPTIVE_EXPOSURE_DEFAULT)
        set(v) = host.editPrefs { putBoolean("adaptive_exposure", v) }

    override var renderAttachedLights: Boolean
        get() = host.sp.getBoolean(
            "render_attached_lights",
            app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_RENDER_ATTACHED_LIGHTS,
        )
        set(v) = host.editPrefs { putBoolean("render_attached_lights", v) }

    override var maxLocalLights: Int
        get() = app.linkpoint.viewer.world.RenderSettingBounds.clampMaxLocalLights(
            host.sp.getInt(
                "max_local_lights",
                app.linkpoint.viewer.world.RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
            ),
        )
        set(v) = host.editPrefs {
            putInt(
                "max_local_lights",
                app.linkpoint.viewer.world.RenderSettingBounds.clampMaxLocalLights(v),
            )
        }

    override var keepWorldSceneInBackground: Boolean
        get() = host.sp.getBoolean("keep_world_scene_in_background", host.effectiveDefaultKeepWorldSceneInBackground)
        set(v) = host.editPrefs { putBoolean("keep_world_scene_in_background", v) }

    override var pictureInPictureEnabled: Boolean
        get() = host.sp.getBoolean("picture_in_picture_enabled", false)
        set(v) = host.editPrefs { putBoolean("picture_in_picture_enabled", v) }

    override var renderEngineBackendKey: String
        get() = host.sp.getString("render_engine_backend", app.linkpoint.viewer.world.RenderEngineBackend.DEFAULT.key)
            ?: app.linkpoint.viewer.world.RenderEngineBackend.DEFAULT.key

        // Synchronous commit so explicit renderer selections survive an immediate device reboot.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = host.editPrefs(commit = true) {
            putString("render_engine_backend", app.linkpoint.viewer.world.RenderEngineBackend.byKey(v).key)
        }

    override var filamentGraphicsApiKey: String
        get() = host.sp.getString("filament_graphics_api", app.linkpoint.viewer.world.FilamentGraphicsApi.DEFAULT.key)
            ?: app.linkpoint.viewer.world.FilamentGraphicsApi.DEFAULT.key

        // Synchronous commit so explicit graphics API selections (e.g. Vulkan) survive an immediate device reboot.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = host.editPrefs(commit = true) {
            putString("filament_graphics_api", app.linkpoint.viewer.world.FilamentGraphicsApi.byKey(v).key)
        }

    override var pbrMaterialsEnabled: Boolean
        get() = host.sp.getBoolean("pbr_materials_enabled", host.deviceTierDefaults.pbrMaterialsEnabled)
        set(v) = host.editPrefs { putBoolean("pbr_materials_enabled", v) }

    override var renderAttemptMarker: String
        get() = host.sp.getString(Prefs.KEY_RENDER_ATTEMPT_MARKER, "") ?: ""

        // Synchronous commit is the point: the marker must survive a native crash.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = host.editPrefs(commit = true) {
            if (v.isEmpty()) remove(Prefs.KEY_RENDER_ATTEMPT_MARKER) else putString(Prefs.KEY_RENDER_ATTEMPT_MARKER, v)
        }

    override var renderCrashRecoveryNotice: String
        get() = host.sp.getString(Prefs.KEY_RENDER_CRASH_RECOVERY_NOTICE, "") ?: ""

        // Synchronous commit so the crash-recovery explanation survives immediate restarts/reboots.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = host.editPrefs(commit = true) {
            if (v.isEmpty()) {
                remove(Prefs.KEY_RENDER_CRASH_RECOVERY_NOTICE)
            } else {
                putString(Prefs.KEY_RENDER_CRASH_RECOVERY_NOTICE, v)
            }
        }

    override var cachedGpuRenderer: String
        get() = host.sp.getString(Prefs.KEY_CACHED_GPU_RENDERER, "") ?: ""
        set(v) = host.editPrefs { putString(Prefs.KEY_CACHED_GPU_RENDERER, v) }

    override var cachedGpuRendererFingerprint: String
        get() = host.sp.getString(Prefs.KEY_CACHED_GPU_RENDERER_FINGERPRINT, "") ?: ""
        set(v) = host.editPrefs { putString(Prefs.KEY_CACHED_GPU_RENDERER_FINGERPRINT, v) }

    override var cachedGpuMaxTextureSize: Int
        get() = host.sp.getInt(Prefs.KEY_CACHED_GPU_MAX_TEXTURE_SIZE, 0).coerceAtLeast(0)
        set(v) = host.editPrefs { putInt(Prefs.KEY_CACHED_GPU_MAX_TEXTURE_SIZE, v.coerceAtLeast(0)) }

    override var vulkanAutoFallbackFingerprint: String
        get() = host.sp.getString(Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT, "") ?: ""

        // Synchronous commit so the fallback latch survives immediate restarts.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = host.editPrefs(commit = true) {
            if (v.isEmpty()) {
                remove(Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT)
            } else {
                putString(Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT, v)
            }
        }

    override var vulkanAutoFallbackAppVersion: String
        get() = host.owner.readVulkanAutoFallbackAppVersion()
        set(v) = host.owner.writeVulkanAutoFallbackAppVersion(v)

    override var vulkanAutoFallbackReason: String
        get() = host.owner.readVulkanAutoFallbackReason()
        set(v) = host.owner.writeVulkanAutoFallbackReason(v)

    override var vulkanAutoFallbackDetail: String
        get() = host.owner.readVulkanAutoFallbackDetail()
        set(v) = host.owner.writeVulkanAutoFallbackDetail(v)

    override fun setVulkanAutoFallbackLatch(
        fingerprint: String,
        appVersion: String,
        reason: String,
        detail: String,
    ) = host.owner.persistVulkanAutoFallbackLatch(fingerprint, appVersion, reason, detail)

    override fun clearVulkanAutoFallbackLatch() = host.owner.eraseVulkanAutoFallbackLatch()

    override var auroraGodRaysEnabled: Boolean
        get() = host.sp.getBoolean("aurora_god_rays_enabled", host.deviceTierDefaults.auroraGodRaysEnabled)
        set(v) = host.editPrefs { putBoolean("aurora_god_rays_enabled", v) }

    override var auroraGodRaysIntensity: Float
        get() = host.sp.getFloat("aurora_god_rays_intensity", 0.65f).coerceIn(0f, 1f)
        set(v) = host.editPrefs { putFloat("aurora_god_rays_intensity", v.coerceIn(0f, 1f)) }

    override var auroraSkyEnabled: Boolean
        get() = host.sp.getBoolean("aurora_sky_enabled", host.deviceTierDefaults.auroraSkyEnabled)
        set(v) = host.editPrefs { putBoolean("aurora_sky_enabled", v) }

    override var auroraSkyIntensity: Float
        get() = host.sp.getFloat("aurora_sky_intensity", 0.55f).coerceIn(0f, 1f)
        set(v) = host.editPrefs { putFloat("aurora_sky_intensity", v.coerceIn(0f, 1f)) }

    override var auroraFogDensityMultiplier: Float
        get() = host.sp.getFloat("aurora_fog_density_multiplier", 1.0f).coerceIn(0f, 2f)
        set(v) = host.editPrefs { putFloat("aurora_fog_density_multiplier", v.coerceIn(0f, 2f)) }

    override var auroraBloomStrength: Float
        get() = host.sp.getFloat("aurora_bloom_strength", 0.55f).coerceIn(0f, 1.5f)
        set(v) = host.editPrefs { putFloat("aurora_bloom_strength", v.coerceIn(0f, 1.5f)) }

    override var auroraProgressiveAvatarStreaming: Boolean
        get() = host.sp.getBoolean("aurora_progressive_avatar_streaming", true)
        set(v) = host.editPrefs { putBoolean("aurora_progressive_avatar_streaming", v) }

    override var auroraAvatarLoadingSilhouetteMode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode
        get() = app.linkpoint.core.env.AvatarLoadingSilhouetteMode.fromPrefKey(
            host.sp.getString("aurora_avatar_loading_silhouette_mode", null),
        )
        set(v) = host.editPrefs { putString("aurora_avatar_loading_silhouette_mode", v.prefKey) }

    override var weatherPresetKey: String
        get() = host.sp.getString("weather_preset_key", app.linkpoint.core.env.WeatherPreset.CLEAR.name)
            ?: app.linkpoint.core.env.WeatherPreset.CLEAR.name
        set(v) = host.editPrefs { putString("weather_preset_key", v) }
}
