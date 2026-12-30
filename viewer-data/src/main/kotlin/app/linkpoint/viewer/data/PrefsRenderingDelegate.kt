package app.linkpoint.viewer.data

import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.SsaoQuality

/** Device graphics, Filament/GLES backend selection, crash recovery, Aurora shaders, and background 3D scene preferences. */
interface DeviceRenderingPrefs {
    var dynamicSkyIbl: Boolean
    var shadowDetail: Int
    var glowOn: Boolean
    var antiAliasingMode: AntiAliasingMode
    var ssaoQuality: SsaoQuality
    var ssrEnabled: Boolean
    var bounceLightLevel: Int
    var adaptiveExposure: Boolean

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
}

internal class PrefsRenderingDelegate(
    private val storage: PrefsStorageHost,
) : DeviceRenderingPrefs {
    override var dynamicSkyIbl: Boolean
        get() = storage.sp.getBoolean("dynamic_sky_ibl", storage.deviceTierDefaults.dynamicSkyIbl)
        set(v) = storage.editPrefs { putBoolean("dynamic_sky_ibl", v) }

    override var shadowDetail: Int
        get() = storage.sp.getInt("shadow_detail", storage.deviceTierDefaults.shadowDetail)
        set(v) = storage.editPrefs { putInt("shadow_detail", v.coerceIn(0, 2)) }

    override var glowOn: Boolean
        get() = storage.sp.getBoolean("glow_on", storage.deviceTierDefaults.glowOn)
        set(v) = storage.editPrefs { putBoolean("glow_on", v) }

    override var antiAliasingMode: AntiAliasingMode
        get() = AntiAliasingMode.byKey(
            storage.sp.getString("anti_aliasing_mode", storage.deviceTierDefaults.antiAliasingModeKey),
        )
        set(v) = storage.editPrefs { putString("anti_aliasing_mode", v.key) }

    override var ssaoQuality: SsaoQuality
        get() = SsaoQuality.byKey(
            storage.sp.getString("ssao_quality", storage.deviceTierDefaults.ssaoQualityKey),
        )
        set(v) = storage.editPrefs { putString("ssao_quality", v.key) }

    override var ssrEnabled: Boolean
        get() = storage.sp.getBoolean("ssr_enabled", false)
        set(v) = storage.editPrefs { putBoolean("ssr_enabled", v) }

    override var bounceLightLevel: Int
        get() = storage.sp.getInt("bounce_light_level", app.linkpoint.core.scene.BOUNCE_LIGHT_DEFAULT)
        set(v) = storage.editPrefs { putInt("bounce_light_level", v.coerceIn(0, 2)) }

    override var adaptiveExposure: Boolean
        get() = storage.sp.getBoolean("adaptive_exposure", app.linkpoint.core.scene.ADAPTIVE_EXPOSURE_DEFAULT)
        set(v) = storage.editPrefs { putBoolean("adaptive_exposure", v) }

    override var keepWorldSceneInBackground: Boolean
        get() = storage.sp.getBoolean(
            "keep_world_scene_in_background",
            storage.effectiveDefaultKeepWorldSceneInBackground,
        )
        set(v) = storage.editPrefs { putBoolean("keep_world_scene_in_background", v) }

    override var pictureInPictureEnabled: Boolean
        get() = storage.sp.getBoolean("picture_in_picture_enabled", false)
        set(v) = storage.editPrefs { putBoolean("picture_in_picture_enabled", v) }

    override var renderEngineBackendKey: String
        get() = storage.sp.getString("render_engine_backend", app.linkpoint.viewer.world.RenderEngineBackend.DEFAULT.key)
            ?: app.linkpoint.viewer.world.RenderEngineBackend.DEFAULT.key

        // Synchronous commit so explicit renderer selections survive an immediate device reboot.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = storage.editPrefs(commit = true) {
            putString("render_engine_backend", app.linkpoint.viewer.world.RenderEngineBackend.byKey(v).key)
        }

    override var filamentGraphicsApiKey: String
        get() = storage.sp.getString("filament_graphics_api", app.linkpoint.viewer.world.FilamentGraphicsApi.DEFAULT.key)
            ?: app.linkpoint.viewer.world.FilamentGraphicsApi.DEFAULT.key

        // Synchronous commit so explicit graphics API selections (e.g. Vulkan) survive an immediate device reboot.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = storage.editPrefs(commit = true) {
            putString("filament_graphics_api", app.linkpoint.viewer.world.FilamentGraphicsApi.byKey(v).key)
        }

    override var pbrMaterialsEnabled: Boolean
        get() = storage.sp.getBoolean("pbr_materials_enabled", storage.deviceTierDefaults.pbrMaterialsEnabled)
        set(v) = storage.editPrefs { putBoolean("pbr_materials_enabled", v) }

    override var renderAttemptMarker: String
        get() = storage.sp.getString(Prefs.KEY_RENDER_ATTEMPT_MARKER, "") ?: ""

        // Synchronous commit is the point: the marker must survive a native crash.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = storage.editPrefs(commit = true) {
            if (v.isEmpty()) remove(Prefs.KEY_RENDER_ATTEMPT_MARKER) else putString(Prefs.KEY_RENDER_ATTEMPT_MARKER, v)
        }

    override var renderCrashRecoveryNotice: String
        get() = storage.sp.getString(Prefs.KEY_RENDER_CRASH_RECOVERY_NOTICE, "") ?: ""

        // Synchronous commit so the crash-recovery explanation survives immediate restarts/reboots.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = storage.editPrefs(commit = true) {
            if (v.isEmpty()) {
                remove(Prefs.KEY_RENDER_CRASH_RECOVERY_NOTICE)
            } else {
                putString(Prefs.KEY_RENDER_CRASH_RECOVERY_NOTICE, v)
            }
        }

    override var auroraGodRaysEnabled: Boolean
        get() = storage.sp.getBoolean("aurora_god_rays_enabled", storage.deviceTierDefaults.auroraGodRaysEnabled)
        set(v) = storage.editPrefs { putBoolean("aurora_god_rays_enabled", v) }

    override var auroraGodRaysIntensity: Float
        get() = storage.sp.getFloat("aurora_god_rays_intensity", 0.65f).coerceIn(0f, 1f)
        set(v) = storage.editPrefs { putFloat("aurora_god_rays_intensity", v.coerceIn(0f, 1f)) }

    override var auroraSkyEnabled: Boolean
        get() = storage.sp.getBoolean("aurora_sky_enabled", storage.deviceTierDefaults.auroraSkyEnabled)
        set(v) = storage.editPrefs { putBoolean("aurora_sky_enabled", v) }

    override var auroraSkyIntensity: Float
        get() = storage.sp.getFloat("aurora_sky_intensity", 0.55f).coerceIn(0f, 1f)
        set(v) = storage.editPrefs { putFloat("aurora_sky_intensity", v.coerceIn(0f, 1f)) }

    override var auroraFogDensityMultiplier: Float
        get() = storage.sp.getFloat("aurora_fog_density_multiplier", 1.0f).coerceIn(0f, 2f)
        set(v) = storage.editPrefs { putFloat("aurora_fog_density_multiplier", v.coerceIn(0f, 2f)) }

    override var auroraBloomStrength: Float
        get() = storage.sp.getFloat("aurora_bloom_strength", 0.55f).coerceIn(0f, 1.5f)
        set(v) = storage.editPrefs { putFloat("aurora_bloom_strength", v.coerceIn(0f, 1.5f)) }

    override var auroraProgressiveAvatarStreaming: Boolean
        get() = storage.sp.getBoolean("aurora_progressive_avatar_streaming", true)
        set(v) = storage.editPrefs { putBoolean("aurora_progressive_avatar_streaming", v) }

    override var auroraAvatarLoadingSilhouetteMode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode
        get() = app.linkpoint.core.env.AvatarLoadingSilhouetteMode.fromPrefKey(
            storage.sp.getString("aurora_avatar_loading_silhouette_mode", null),
        )
        set(v) = storage.editPrefs { putString("aurora_avatar_loading_silhouette_mode", v.prefKey) }
}
