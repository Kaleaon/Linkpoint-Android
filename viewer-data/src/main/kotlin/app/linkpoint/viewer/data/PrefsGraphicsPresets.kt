package app.linkpoint.viewer.data

import java.util.UUID

// VRAM, texture, avatar complexity, graphics presets, camera bookmarks/rails, XR, and haptics preferences.

/** Configurable GPU texture VRAM budget in megabytes (64..1024 MB, default 256 MB). */
var Prefs.vramBudgetMb: Int
    get() = sp.getInt("vram_budget_mb", deviceTierDefaults.vramBudgetMb).coerceIn(64, 1024)
    set(v) = editPrefs { putInt("vram_budget_mb", v.coerceIn(64, 1024)) }

/** Maximum decoded texture dimension in pixels ({128, 256, 512, 1024}, tier-aware default). */
var Prefs.maxTextureDimension: Int
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampMaxTextureDimension(
        sp.getInt(
            "max_texture_dimension",
            deviceTierDefaults.maxTextureDimension,
        ),
    )
    set(v) = editPrefs {
        putInt(
            "max_texture_dimension",
            app.linkpoint.viewer.world.RenderSettingBounds.clampMaxTextureDimension(v),
        )
    }

/** Max avatar render complexity (ARC) before JellyDoll fallback (`0` = Unlimited, `15k..350k`, default 120k). */
var Prefs.maxAvatarComplexity: Int
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampMaxAvatarComplexity(
        sp.getInt("max_avatar_complexity", deviceTierDefaults.maxAvatarComplexity),
    )
    set(v) = editPrefs {
        putInt(
            "max_avatar_complexity",
            app.linkpoint.viewer.world.RenderSettingBounds.clampMaxAvatarComplexity(v),
        )
    }

/** Max nearby full-detail non-impostor avatars (`-1` = Auto, `0` = Unlimited, `1..65` = numeric cap). */
var Prefs.maxNonImpostorAvatars: Int
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampMaxNonImpostorAvatars(
        sp.getInt(
            "max_non_impostor_avatars",
            app.linkpoint.viewer.world.RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
        ),
    )
    set(v) = editPrefs {
        putInt(
            "max_non_impostor_avatars",
            app.linkpoint.viewer.world.RenderSettingBounds.clampMaxNonImpostorAvatars(v),
        )
    }

/** Independent avatar attachment mesh LOD factor (`0f` = Match World, `0.5f..4.0f` = override). */
var Prefs.avatarLodFactor: Float
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampAvatarLodFactor(
        sp.getFloat(
            "avatar_lod_factor",
            app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR,
        ),
    )
    set(v) = editPrefs {
        putFloat(
            "avatar_lod_factor",
            app.linkpoint.viewer.world.RenderSettingBounds.clampAvatarLodFactor(v),
        )
    }

/** Avatar PBR material mode key (`match_world`, `full`, `base_color_only`, `off`). */
var Prefs.avatarPbrMaterialsModeKey: String
    get() = app.linkpoint.viewer.world.AvatarPbrMaterialsMode.byKey(
        sp.getString("avatar_pbr_materials_mode", app.linkpoint.viewer.world.AvatarPbrMaterialsMode.DEFAULT.key),
    ).key
    set(v) = editPrefs {
        putString("avatar_pbr_materials_mode", app.linkpoint.viewer.world.AvatarPbrMaterialsMode.byKey(v).key)
    }

/** Avatar PBR material mode (`MATCH_WORLD`, `FULL`, `BASE_COLOR_ONLY`, `OFF`). */
var Prefs.avatarPbrMaterialsMode: app.linkpoint.viewer.world.AvatarPbrMaterialsMode
    get() = app.linkpoint.viewer.world.AvatarPbrMaterialsMode.byKey(avatarPbrMaterialsModeKey)
    set(v) {
        avatarPbrMaterialsModeKey = v.key
    }

/** Remote avatar draw distance in meters (`0f` = Match World, `16f..512f` = cap). */
var Prefs.avatarDrawDistanceMeters: Float
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampAvatarDrawDistance(
        sp.getFloat(
            "avatar_draw_distance_meters",
            app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS,
        ),
    )
    set(v) = editPrefs {
        putFloat(
            "avatar_draw_distance_meters",
            app.linkpoint.viewer.world.RenderSettingBounds.clampAvatarDrawDistance(v),
        )
    }

/** Max rendered body attachments per remote avatar (`-1` = Auto, `0` = Unlimited, `1..64` = numeric cap). */
var Prefs.maxAttachmentsPerAvatar: Int
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampMaxAttachmentsPerAvatar(
        sp.getInt(
            "max_attachments_per_avatar",
            app.linkpoint.viewer.world.RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
        ),
    )
    set(v) = editPrefs {
        putInt(
            "max_attachments_per_avatar",
            app.linkpoint.viewer.world.RenderSettingBounds.clampMaxAttachmentsPerAvatar(v),
        )
    }

/** Always render friends in full detail even above the global ARC ceiling (off by default). */
var Prefs.alwaysShowFriends: Boolean
    get() = sp.getBoolean("always_show_friends", false)
    set(v) = editPrefs { putBoolean("always_show_friends", v) }

/** Hide all non-self, non-friend avatars and their body attachments locally (off by default). */
var Prefs.renderFriendsOnly: Boolean
    get() = sp.getBoolean("render_friends_only", false)
    set(v) = editPrefs { putBoolean("render_friends_only", v) }

/** OpenXR-ready stereoscopic side-by-side preview toggle (off by default). */
var Prefs.stereoPreviewEnabled: Boolean
    get() = sp.getBoolean("stereo_preview_enabled", false)
    set(v) = editPrefs { putBoolean("stereo_preview_enabled", v) }

/** Hardware GPU bone skinning via Filament's skinning variant of core prim materials (on by default). */
var Prefs.gpuSkinningEnabled: Boolean
    get() = sp.getBoolean("gpu_skinning_enabled", true)
    set(v) = editPrefs { putBoolean("gpu_skinning_enabled", v) }

/** Directional Sun/Moon shadow map resolution multiplier (0.5x..1.5x, default 1.0x). */
var Prefs.shadowResolutionScale: Float
    get() = sp.getFloat("shadow_resolution_scale", deviceTierDefaults.shadowResolutionScale)
        .coerceIn(0.5f, 1.5f)
    set(v) = editPrefs { putFloat("shadow_resolution_scale", v.coerceIn(0.5f, 1.5f)) }

/** 3D viewport draw distance in meters (64..256 m, default 160 m). */
var Prefs.drawDistanceMeters: Float
    get() = sp.getFloat(
        "draw_distance_meters",
        deviceTierDefaults.drawDistanceMeters,
    ).coerceIn(
        app.linkpoint.viewer.world.RenderSettingBounds.MIN_DRAW_DISTANCE_METERS,
        app.linkpoint.viewer.world.RenderSettingBounds.MAX_DRAW_DISTANCE_METERS,
    )
    set(v) = editPrefs {
        putFloat(
            "draw_distance_meters",
            app.linkpoint.viewer.world.RenderSettingBounds.clampDrawDistance(v),
        )
    }

/** Opt-in progressive draw distance stepping starting at 32 m on login/teleport (default off). */
var Prefs.progressiveDrawDistanceEnabled: Boolean
    get() = sp.getBoolean("progressive_draw_distance_enabled", false)
    set(v) = editPrefs { putBoolean("progressive_draw_distance_enabled", v) }

/** Interval in seconds between progressive draw distance doubling steps (5..30 s, default 20 s). */
var Prefs.progressiveDrawDistanceIntervalSeconds: Int
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampProgressiveDrawDistanceIntervalSeconds(
        sp.getInt(
            "progressive_draw_distance_interval_seconds",
            app.linkpoint.viewer.world.RenderSettingBounds.DEFAULT_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
        ),
    )
    set(v) = editPrefs {
        putInt(
            "progressive_draw_distance_interval_seconds",
            app.linkpoint.viewer.world.RenderSettingBounds.clampProgressiveDrawDistanceIntervalSeconds(v),
        )
    }

/** Maximum rendered objects in the 3D scene (300..2000, default 1200). */
var Prefs.maxDrawnObjects: Int
    get() = sp.getInt(
        "max_drawn_objects",
        deviceTierDefaults.maxDrawnObjects,
    ).coerceIn(
        app.linkpoint.viewer.world.RenderSettingBounds.MIN_DRAWN_OBJECTS,
        app.linkpoint.viewer.world.RenderSettingBounds.MAX_DRAWN_OBJECTS,
    )
    set(v) = editPrefs {
        putInt(
            "max_drawn_objects",
            app.linkpoint.viewer.world.RenderSettingBounds.clampMaxObjects(v),
        )
    }

/** Mesh Level-of-Detail bias factor (`RenderVolumeLODFactor`, 0.5x..2.0x, default 1.0x). */
var Prefs.lodFactor: Float
    get() = sp.getFloat(
        "mesh_lod_factor",
        deviceTierDefaults.lodFactor,
    ).coerceIn(
        app.linkpoint.viewer.world.RenderSettingBounds.MIN_LOD_FACTOR,
        app.linkpoint.viewer.world.RenderSettingBounds.MAX_LOD_FACTOR,
    )
    set(v) = editPrefs {
        putFloat(
            "mesh_lod_factor",
            app.linkpoint.viewer.world.RenderSettingBounds.clampLodFactor(v),
        )
    }

/** Mirror of Second Life's `IgnoreFOVZoomForLODs` (false = scale mesh LOD by camera FOV zoom). */
var Prefs.ignoreFovZoomForLods: Boolean
    get() = sp.getBoolean("ignore_fov_zoom_for_lods", false)
    set(v) = editPrefs { putBoolean("ignore_fov_zoom_for_lods", v) }

/** Avatar body physics detail factor (`RenderAvatarPhysicsLODFactor`, 0.0f..1.0f). */
var Prefs.avatarPhysicsDetail: Float
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampAvatarPhysicsDetail(
        sp.getFloat("avatar_physics_detail", deviceTierDefaults.avatarPhysicsDetail),
    )
    set(v) = editPrefs {
        putFloat(
            "avatar_physics_detail",
            app.linkpoint.viewer.world.RenderSettingBounds.clampAvatarPhysicsDetail(v),
        )
    }

/** Filament GPU-timed dynamic resolution scaling (on by default for smoother mobile framerates). */
var Prefs.dynamicResolutionEnabled: Boolean
    get() = sp.getBoolean("dynamic_resolution_enabled", true)
    set(v) = editPrefs { putBoolean("dynamic_resolution_enabled", v) }

/** Battery Saver mode: reduces 3D render resolution (50%–72% scale) and caps framerate to 30 FPS. */
var Prefs.batterySaverEnabled: Boolean
    get() = sp.getBoolean("battery_saver_enabled", false)
    set(v) = editPrefs { putBoolean("battery_saver_enabled", v) }

/** V-Sync & frame pacing policy (`adaptive`, `strict`, `low_latency`; default `adaptive`). */
var Prefs.vsyncModeKey: String
    get() = sp.getString("vsync_mode", app.linkpoint.viewer.world.VSyncMode.DEFAULT.key)
        ?: app.linkpoint.viewer.world.VSyncMode.DEFAULT.key
    set(v) = editPrefs { putString("vsync_mode", app.linkpoint.viewer.world.VSyncMode.byKey(v).key) }

/** Decoupled user frame-rate cap (`auto`, `24`, `30`, `45`, `60`; default `auto`). */
var Prefs.frameRateCapKey: String
    get() = sp.getString("frame_rate_cap", deviceTierDefaults.frameRateCapKey)
        ?: deviceTierDefaults.frameRateCapKey
    set(v) = editPrefs { putString("frame_rate_cap", app.linkpoint.viewer.world.FrameRateCap.byKey(v).key) }

/** Adaptive frame governor degradation priority (`balanced`, `protect_avatars`, `protect_world`; default `balanced`). */
var Prefs.governorDegradationPriorityKey: String
    get() = sp.getString(
        "governor_degradation_priority",
        app.linkpoint.core.scene.GovernorDegradationPriority.DEFAULT.key,
    ) ?: app.linkpoint.core.scene.GovernorDegradationPriority.DEFAULT.key
    set(v) = editPrefs {
        putString(
            "governor_degradation_priority",
            app.linkpoint.core.scene.GovernorDegradationPriority.byKey(v).key,
        )
    }

/** Predictive frustum mipmap preloading: preloads low-res mipmaps before objects enter the viewport. */
var Prefs.predictiveTexturePreloading: Boolean
    get() = sp.getBoolean("predictive_texture_preloading", deviceTierDefaults.predictiveTexturePreloading)
    set(v) = editPrefs { putBoolean("predictive_texture_preloading", v) }

/** One-time flag recording whether startup hardware-tier graphics defaults have been bootstrapped. */
var Prefs.graphicsAutoTierApplied: Boolean
    get() = sp.getBoolean("graphics_auto_tier_applied_v1", false)
    set(v) = editPrefs { putBoolean("graphics_auto_tier_applied_v1", v) }

/** Explicit pinned base graphics preset tier (`0..6`) anchoring internal shader knobs. */
var Prefs.basePresetLevel: Int
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampBasePresetLevel(
        sp.getInt(
            "graphics_base_preset_level",
            app.linkpoint.viewer.world.RenderSettingBounds.presetLevelForKey(deviceTierDefaults.recommendedGraphicsPresetKey),
        ),
    )
    set(v) = editPrefs {
        putInt(
            "graphics_base_preset_level",
            app.linkpoint.viewer.world.RenderSettingBounds.clampBasePresetLevel(v),
        )
    }

/** Hardware anisotropic filtering level (`0f`, `2f`, `4f`, `8f`). */
var Prefs.anisotropyLevel: Float
    get() = app.linkpoint.viewer.world.RenderSettingBounds.clampAnisotropyLevel(
        sp.getFloat(
            "anisotropy_level",
            app.linkpoint.viewer.world.RenderSettingBounds.defaultAnisotropyForPresetLevel(basePresetLevel),
        ),
    )
    set(v) = editPrefs {
        putFloat(
            "anisotropy_level",
            app.linkpoint.viewer.world.RenderSettingBounds.clampAnisotropyLevel(v),
        )
    }

/** Slope-gated triplanar cliff projection on PBR terrain. */
var Prefs.terrainTriplanarEnabled: Boolean
    get() = sp.getBoolean(
        "terrain_triplanar_enabled",
        app.linkpoint.viewer.world.RenderSettingBounds.defaultTerrainTriplanarForPresetLevel(basePresetLevel),
    )
    set(v) = editPrefs { putBoolean("terrain_triplanar_enabled", v) }

/** Volumetric cloud self-shadowing and cirrus parallax deck (Filament). */
var Prefs.volumetricCloudsEnabled: Boolean
    get() = sp.getBoolean(
        "volumetric_clouds_enabled",
        app.linkpoint.viewer.world.RenderSettingBounds.defaultVolumetricCloudsForPresetLevel(basePresetLevel),
    )
    set(v) = editPrefs { putBoolean("volumetric_clouds_enabled", v) }

/** Percentage-Closer Soft Shadows (PCSS) filtering (Filament). */
var Prefs.softShadowPcssEnabled: Boolean
    get() = sp.getBoolean(
        "soft_shadow_pcss_enabled",
        app.linkpoint.viewer.world.RenderSettingBounds.defaultSoftShadowPcssForPresetLevel(basePresetLevel),
    )
    set(v) = editPrefs { putBoolean("soft_shadow_pcss_enabled", v) }

/** Explicit effects budget tier controlling local light, particle, and weather drop ceilings. */
var Prefs.effectsBudgetTier: app.linkpoint.viewer.world.EffectsBudgetTier
    get() = app.linkpoint.viewer.world.EffectsBudgetTier.byKey(
        sp.getString(
            "effects_budget_tier",
            app.linkpoint.viewer.world.EffectsBudgetTier.forPresetLevel(basePresetLevel).key,
        ),
    )
    set(v) = editPrefs { putString("effects_budget_tier", v.key) }

/** Persist all fields of [snapshot] into SharedPreferences in a single batched edit. */
fun Prefs.applyGraphicsSnapshot(snapshot: app.linkpoint.viewer.world.GraphicsQualitySnapshot) {
    val s = snapshot.clamped()
    editPrefs {
        putFloat("draw_distance_meters", s.drawDistanceMeters)
        putInt("max_drawn_objects", s.maxDrawnObjects)
        putFloat("mesh_lod_factor", s.lodFactor)
        putBoolean("dynamic_resolution_enabled", s.dynamicResolutionEnabled)
        putInt("shadow_detail", s.shadowDetail)
        putFloat("shadow_resolution_scale", s.shadowResolutionScale)
        putBoolean("glow_on", s.glowOn)
        putInt("bounce_light_level", s.bounceLightLevel)
        putBoolean("adaptive_exposure", s.adaptiveExposure)
        putBoolean("dynamic_sky_ibl", s.dynamicSkyIbl)
        putBoolean("gpu_skinning_enabled", s.gpuSkinningEnabled)
        putInt("vram_budget_mb", s.vramBudgetMb)
        putInt("max_texture_dimension", s.maxTextureDimension)
        putInt("max_avatar_complexity", s.maxAvatarComplexity)
        putInt("max_non_impostor_avatars", s.maxNonImpostorAvatars)
        putString("anti_aliasing_mode", s.antiAliasingMode.key)
        putString("ssao_quality", s.ssaoQuality.key)
        putBoolean("ssr_enabled", s.ssrEnabled)
        putBoolean("keep_world_scene_in_background", s.keepWorldSceneInBackground)
        putBoolean("predictive_texture_preloading", s.predictiveTexturePreloading)
        putBoolean("aurora_god_rays_enabled", s.auroraGodRaysEnabled)
        putBoolean("aurora_sky_enabled", s.auroraSkyEnabled)
        putBoolean("pbr_materials_enabled", s.pbrMaterialsEnabled)
        putFloat("avatar_physics_detail", s.avatarPhysicsDetail)
        putInt("graphics_base_preset_level", s.basePresetLevel)
        putFloat("anisotropy_level", s.anisotropyLevel)
        putBoolean("terrain_triplanar_enabled", s.terrainTriplanarEnabled)
        putBoolean("volumetric_clouds_enabled", s.volumetricCloudsEnabled)
        putBoolean("soft_shadow_pcss_enabled", s.softShadowPcssEnabled)
        putString("effects_budget_tier", s.effectsBudgetTier.key)
        putFloat("avatar_lod_factor", s.avatarLodFactor)
        putString("avatar_pbr_materials_mode", s.avatarPbrMaterialsMode.key)
        putFloat("avatar_draw_distance_meters", s.avatarDrawDistanceMeters)
        putInt("max_attachments_per_avatar", s.maxAttachmentsPerAvatar)
    }
}

/** User-saved named Second Life–style graphics presets (JSON). */
fun Prefs.loadSavedGraphicsPresets(): List<app.linkpoint.viewer.world.SavedGraphicsPreset> = app.linkpoint.viewer.world.SavedGraphicsPresetCodec.decode(sp.getString("saved_graphics_presets_v1", null))

fun Prefs.saveSavedGraphicsPresets(presets: List<app.linkpoint.viewer.world.SavedGraphicsPreset>) {
    editPrefs {
        putString("saved_graphics_presets_v1", app.linkpoint.viewer.world.SavedGraphicsPresetCodec.encode(presets))
    }
}

/** Saved Phototools camera bookmarks (versioned JSON, bounded to 50 entries). */
fun Prefs.loadCameraBookmarks(): List<app.linkpoint.core.scene.CameraBookmark> {
    val rawV1 = sp.getString("camera_bookmarks_v1", null)
    if (!rawV1.isNullOrBlank()) return CameraBookmarkCodec.decode(rawV1)
    return CameraBookmarkCodec.decode(sp.getString("phototools_camera_bookmarks_json", null))
}

fun Prefs.saveCameraBookmarks(bookmarks: List<app.linkpoint.core.scene.CameraBookmark>) {
    editPrefs {
        putString("camera_bookmarks_v1", CameraBookmarkCodec.encode(bookmarks))
    }
}

/** Saved Phototools multi-keyframe camera rails (versioned JSON, bounded to 20 entries). */
fun Prefs.loadCameraRails(): List<app.linkpoint.core.scene.CameraRail> = app.linkpoint.core.scene.CameraRailCodec.decode(sp.getString("camera_rails_v1", null))

fun Prefs.saveCameraRails(rails: List<app.linkpoint.core.scene.CameraRail>) {
    editPrefs {
        putString("camera_rails_v1", app.linkpoint.core.scene.CameraRailCodec.encode(rails))
    }
}

/** Per-resident JellyDoll / Always-Render overrides (versioned LRU JSON, bounded to 500 entries), scoped per grid. */
fun Prefs.loadAvatarOverrideRecords(gridScope: String = activeGridCacheKey): Map<UUID, AvatarOverrideRecord> {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "avatar_overrides_v2_$scope"
    if (sp.contains(canonicalKey)) {
        return AvatarOverrideCodec.decodeRecords(sp.getString(canonicalKey, null))
    }
    if (sp.contains("avatar_overrides_v1")) {
        val legacyRaw = sp.getString("avatar_overrides_v1", null)
        val decoded = AvatarOverrideCodec.decodeRecords(legacyRaw)
        editPrefs {
            if (decoded.isNotEmpty()) {
                putString(canonicalKey, AvatarOverrideCodec.encodeRecords(decoded))
            }
            remove("avatar_overrides_v1")
        }
        return decoded
    }
    return emptyMap()
}

fun Prefs.saveAvatarOverrideRecords(
    records: Map<UUID, AvatarOverrideRecord>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "avatar_overrides_v2_$scope"
    editPrefs {
        putString(canonicalKey, AvatarOverrideCodec.encodeRecords(records))
        if (sp.contains("avatar_overrides_v1")) {
            remove("avatar_overrides_v1")
        }
    }
}

fun Prefs.loadAvatarOverrides(gridScope: String = activeGridCacheKey): Map<UUID, app.linkpoint.core.scene.AvatarRenderOverride> {
    val records = loadAvatarOverrideRecords(gridScope)
    if (records.isEmpty()) return emptyMap()
    val out = LinkedHashMap<UUID, app.linkpoint.core.scene.AvatarRenderOverride>(records.size)
    for ((id, rec) in records) {
        out[id] = rec.override
    }
    return out
}

fun Prefs.saveAvatarOverrides(
    overrides: Map<UUID, app.linkpoint.core.scene.AvatarRenderOverride>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "avatar_overrides_v2_$scope"
    editPrefs {
        putString(canonicalKey, AvatarOverrideCodec.encode(overrides))
        if (sp.contains("avatar_overrides_v1")) {
            remove("avatar_overrides_v1")
        }
    }
}

/** Per-pack LpLayoutPackSwitcher namespaced panel/slot override map (versioned JSON). */
var Prefs.layoutPackOverrides: Map<String, String>
    get() = LayoutPackOverridesCodec.decode(sp.getString("layout_pack_overrides_v1", null))
    set(v) = editPrefs {
        putString("layout_pack_overrides_v1", LayoutPackOverridesCodec.encode(v))
    }

/** OpenXR stereo Interpupillary Distance in millimeters (55..74 mm, default 64 mm). */
var Prefs.xrIpdMm: Float
    get() = sp.getFloat("xr_ipd_mm", 64f).coerceIn(55f, 74f)
    set(v) = editPrefs { putFloat("xr_ipd_mm", v.coerceIn(55f, 74f)) }

/** Use hardware IMU rotation vector sensor for stereo/OpenXR head tracking. */
var Prefs.xrHeadTrackingEnabled: Boolean
    get() = sp.getBoolean("xr_head_tracking_enabled", true)
    set(v) = editPrefs { putBoolean("xr_head_tracking_enabled", v) }

/** Use hardware rotation vector sensor for handheld mono camera look (default off). */
var Prefs.handheldGyroEnabled: Boolean
    get() = sp.getBoolean("handheld_gyro_enabled", false)
    set(v) = editPrefs { putBoolean("handheld_gyro_enabled", v) }

/** Expand camera zoom range up to 496m and bypass simulator constraint planes while keeping RLVa limits (default off). */
var Prefs.disableCameraConstraints: Boolean
    get() = sp.getBoolean("disable_camera_constraints", false)
    set(v) = editPrefs { putBoolean("disable_camera_constraints", v) }

/** Flycam linear flight speed in meters per second (clamped to FlycamState bounds). */
var Prefs.flycamSpeedMetersPerSec: Float
    get() = sp.getFloat("flycam_speed_mps", app.linkpoint.core.scene.FlycamState.DEFAULT_SPEED_METERS_PER_SEC)
        .coerceIn(
            app.linkpoint.core.scene.FlycamState.MIN_SPEED_METERS_PER_SEC,
            app.linkpoint.core.scene.FlycamState.MAX_SPEED_METERS_PER_SEC,
        )
    set(v) = editPrefs {
        putFloat(
            "flycam_speed_mps",
            v.coerceIn(
                app.linkpoint.core.scene.FlycamState.MIN_SPEED_METERS_PER_SEC,
                app.linkpoint.core.scene.FlycamState.MAX_SPEED_METERS_PER_SEC,
            ),
        )
    }

/** Flycam velocity damping / feathering in [0.0, 1.0]. */
var Prefs.flycamFeathering: Float
    get() = sp.getFloat("flycam_feathering", app.linkpoint.core.scene.FlycamState.DEFAULT_FEATHERING)
        .coerceIn(
            app.linkpoint.core.scene.FlycamState.MIN_FEATHERING,
            app.linkpoint.core.scene.FlycamState.MAX_FEATHERING,
        )
    set(v) = editPrefs {
        putFloat(
            "flycam_feathering",
            v.coerceIn(
                app.linkpoint.core.scene.FlycamState.MIN_FEATHERING,
                app.linkpoint.core.scene.FlycamState.MAX_FEATHERING,
            ),
        )
    }

/** When true, Flycam smoothly levels camera roll back toward 0° when no roll input is active. */
var Prefs.flycamAutoLeveling: Boolean
    get() = sp.getBoolean("flycam_auto_leveling", true)
    set(v) = editPrefs { putBoolean("flycam_auto_leveling", v) }

/** Serialized editable keyboard & game controller InputConfig. */
var Prefs.inputConfigRaw: String?
    get() = sp.getString("input_config_v1", null)
    set(v) = editPrefs { putString("input_config_v1", v) }

/** Automatic local crash, native-exit/ANR, and error capture (enabled by default). */
var Prefs.bugAutoCaptureEnabled: Boolean
    get() = sp.getBoolean("bug_auto_capture", true)
    set(v) = editPrefs { putBoolean("bug_auto_capture", v) }

/** Automatic background HTTPS upload of sanitized bug reports to [bugUploadEndpoint] (enabled by default). */
var Prefs.bugAutoUploadEnabled: Boolean
    get() = sp.getBoolean("bug_auto_upload", true)
    set(v) = editPrefs { putBoolean("bug_auto_upload", v) }

/** Automatically export sanitized Markdown bug reports to the Downloads/Linkpoint folder (Android 10+). */
var Prefs.bugAutoSaveDownloadsEnabled: Boolean
    get() = sp.getBoolean("bug_auto_save_downloads", false)
    set(v) = editPrefs { putBoolean("bug_auto_save_downloads", v) }

/**
 * Bug collector endpoint URL. Defaults to [app.linkpoint.viewer.BuildConfig.BUG_REPORT_ENDPOINT]
 * when unset, while permitting explicit user overrides or clearing to disable upload.
 */
var Prefs.bugUploadEndpoint: String
    get() = if (!sp.contains(Prefs.KEY_BUG_UPLOAD_ENDPOINT)) {
        ViewerDataHostBridge.defaultBugReportEndpoint()
    } else {
        sp.getString(Prefs.KEY_BUG_UPLOAD_ENDPOINT, "") ?: ""
    }
    set(v) = editPrefs { putString(Prefs.KEY_BUG_UPLOAD_ENDPOINT, v) }

/** Tag of a GitHub release the user chose to skip ("" = none). A newer release has a different tag and still pops up. */
var Prefs.updateSkippedTag: String
    get() = sp.getString("update_skipped_tag", "") ?: ""
    set(v) = editPrefs { putString("update_skipped_tag", v) }

/** Deferred verified update (newline-encoded tag/name/apk asset, "" = none); restored on launch/foreground. */
var Prefs.updateDeferredInstall: String
    get() = sp.getString("update_deferred_install", "") ?: ""
    set(v) = editPrefs { putString("update_deferred_install", v) }

/** When the last GitHub update check ran; automatic checks throttle to one per 6 h. */
var Prefs.updateLastCheckMs: Long
    get() = sp.getLong("update_last_check_ms", 0L)
    set(v) = editPrefs { putLong("update_last_check_ms", v) }

/** Timestamp of the most recent Android ApplicationExitInfo already recorded. */
var Prefs.bugLastExitTimestampMs: Long
    get() = sp.getLong("bug_last_exit_ts", 0L)
    set(v) = editPrefs { putLong("bug_last_exit_ts", v) }

/** Quick-touch mode: tapping an in-world object immediately sends face Touch without opening the context sheet first. */
var Prefs.quickTouchEnabled: Boolean
    get() = sp.getBoolean("quick_touch_enabled", false)
    set(v) = editPrefs { putBoolean("quick_touch_enabled", v) }

/** Anchored 8-slice radial pie menu on in-world object/avatar picks (when false, opens WorldActionSheet directly). */
var Prefs.radialPieMenuEnabled: Boolean
    get() = sp.getBoolean("radial_pie_menu_enabled", true)
    set(v) = editPrefs { putBoolean("radial_pie_menu_enabled", v) }

/** Tactile haptic feedback for 3D viewport interactions, HUD controls, and settings toggles. */
var Prefs.hapticFeedbackEnabled: Boolean
    get() = sp.getBoolean("haptic_feedback_enabled", true)
    set(v) = editPrefs { putBoolean("haptic_feedback_enabled", v) }

/** Textured phone LRA waveforms for Second Life world events (collisions, teleports, payments, sit, landing). */
var Prefs.worldHapticsEnabled: Boolean
    get() = sp.getBoolean("world_haptics_enabled", true)
    set(v) = editPrefs { putBoolean("world_haptics_enabled", v) }

/** Dual-motor Bluetooth gamepad rumble routed to the active controller on API 31+. */
var Prefs.gamepadRumbleEnabled: Boolean
    get() = sp.getBoolean("gamepad_rumble_enabled", true)
    set(v) = editPrefs { putBoolean("gamepad_rumble_enabled", v) }

/** Intensity multiplier (`0.0f..1.0f`) for world event phone haptics and gamepad rumble. */
var Prefs.worldHapticsIntensity: Float
    get() = sp.getFloat("world_haptics_intensity", 0.8f).coerceIn(0f, 1f)
    set(v) = editPrefs { putFloat("world_haptics_intensity", v.coerceIn(0f, 1f)) }

/** Quiet mode immediately suppresses world event vibrations without disabling UI touch haptics. */
var Prefs.worldHapticsQuietMode: Boolean
    get() = sp.getBoolean("world_haptics_quiet_mode", false)
    set(v) = editPrefs { putBoolean("world_haptics_quiet_mode", v) }

/** In-app reduced motion toggle (supplements Android Settings.Global.ANIMATOR_DURATION_SCALE). */
var Prefs.reduceMotionEnabled: Boolean
    get() = sp.getBoolean("reduce_motion_enabled", false)
    set(v) = editPrefs { putBoolean("reduce_motion_enabled", v) }

/** Preference key for the optional explicit live-telemetry pause override (`null` = follow reduced motion). */
const val KEY_TELEMETRY_PAUSED_OVERRIDE: String = "telemetry_paused_override"

/**
 * Optional explicit user override for pausing live telemetry (`null` = follow reduced motion).
 */
var Prefs.telemetryPausedOverride: Boolean?
    get() = if (sp.contains(KEY_TELEMETRY_PAUSED_OVERRIDE)) {
        sp.getBoolean(KEY_TELEMETRY_PAUSED_OVERRIDE, false)
    } else {
        null
    }
    set(v) = editPrefs {
        if (v == null) {
            remove(KEY_TELEMETRY_PAUSED_OVERRIDE)
        } else {
            putBoolean(KEY_TELEMETRY_PAUSED_OVERRIDE, v)
        }
    }

/** Unified 3D visual comfort shield preset (`OFF`, `COMFORT`, `STRICT`). */
var Prefs.visualComfortMode: app.linkpoint.core.scene.VisualComfortMode
    get() = app.linkpoint.core.scene.VisualComfortMode.fromStorageName(
        sp.getString("visual_comfort_mode", app.linkpoint.core.scene.VisualComfortMode.OFF.name),
    )
    set(v) = editPrefs { putString("visual_comfort_mode", v.name) }

/** Whether discrete animated textures are rate-capped/frozen by the visual comfort shield. */
var Prefs.visualComfortStrobeRateCap: Boolean
    get() = sp.getBoolean(
        "visual_comfort_strobe_cap",
        visualComfortMode != app.linkpoint.core.scene.VisualComfortMode.OFF,
    )
    set(v) = editPrefs { putBoolean("visual_comfort_strobe_cap", v) }

/** Whether HDR emissive output and bloom glare are capped by the visual comfort shield. */
var Prefs.visualComfortGlareCeiling: Boolean
    get() = sp.getBoolean(
        "visual_comfort_glare_ceiling",
        visualComfortMode != app.linkpoint.core.scene.VisualComfortMode.OFF,
    )
    set(v) = editPrefs { putBoolean("visual_comfort_glare_ceiling", v) }

/** Whether directional sun jumps and storm lightning flashes are smoothed by the visual comfort shield. */
var Prefs.visualComfortSmoothSkyLightning: Boolean
    get() = sp.getBoolean(
        "visual_comfort_smooth_sky",
        visualComfortMode != app.linkpoint.core.scene.VisualComfortMode.OFF,
    )
    set(v) = editPrefs { putBoolean("visual_comfort_smooth_sky", v) }

/** Whether objects flashing above 3 Hz are auto-quarantined by GriefGuardCoordinator. */
var Prefs.visualComfortAutoQuarantineStrobes: Boolean
    get() = sp.getBoolean(
        "visual_comfort_auto_quarantine",
        visualComfortMode != app.linkpoint.core.scene.VisualComfortMode.OFF,
    )
    set(v) = editPrefs { putBoolean("visual_comfort_auto_quarantine", v) }

/** Aggregate visual comfort shield settings persisted in [Prefs]. */
var Prefs.visualComfortSettings: app.linkpoint.core.scene.VisualComfortSettings
    get() {
        val mode = visualComfortMode
        val defaultOn = mode != app.linkpoint.core.scene.VisualComfortMode.OFF
        return app.linkpoint.core.scene.VisualComfortSettings(
            mode = mode,
            strobeRateCapEnabled = sp.getBoolean("visual_comfort_strobe_cap", defaultOn),
            glareBloomCeilingEnabled = sp.getBoolean("visual_comfort_glare_ceiling", defaultOn),
            smoothSkyLightningEnabled = sp.getBoolean("visual_comfort_smooth_sky", defaultOn),
            autoQuarantineStrobesEnabled = sp.getBoolean("visual_comfort_auto_quarantine", defaultOn),
        )
    }
    set(v) = editPrefs {
        putString("visual_comfort_mode", v.mode.name)
        putBoolean("visual_comfort_strobe_cap", v.strobeRateCapEnabled)
        putBoolean("visual_comfort_glare_ceiling", v.glareBloomCeilingEnabled)
        putBoolean("visual_comfort_smooth_sky", v.smoothSkyLightningEnabled)
        putBoolean("visual_comfort_auto_quarantine", v.autoQuarantineStrobesEnabled)
    }

/** Developer Mode: reveals the floating 3D Scene Inspector & Self-Diagnostic Sweep on the World view. */
var Prefs.developerModeEnabled: Boolean
    get() = sp.getBoolean("developer_mode_enabled", false)
    set(v) = editPrefs { putBoolean("developer_mode_enabled", v) }

/**
 * Developer override controlling hardware keypad / flip-phone navigation mode.
 */
enum class KeypadModeOverride(val storageKey: String) {
    /** Follow Android hardware configuration automatically. */
    AUTO("auto"),

    /** Force keypad / flip-phone navigation and soft-key bars on. */
    FORCE_ON("force_on"),

    /** Force keypad / flip-phone navigation and soft-key bars off even when keypad hardware is reported. */
    FORCE_OFF("force_off"),
    ;

    companion object {
        fun fromStorageKey(raw: String?): KeypadModeOverride = when (raw?.trim()?.lowercase()) {
            FORCE_ON.storageKey -> FORCE_ON
            FORCE_OFF.storageKey -> FORCE_OFF
            AUTO.storageKey -> AUTO
            else -> AUTO
        }
    }
}

/**
 * Developer tri-state override for keypad / flip-phone navigation and soft-key bars.
 *
 * Preserves backward compatibility with legacy boolean `keypad_mode_override_enabled`:
 * if the new `keypad_mode_override` key has not yet been written and the legacy boolean
 * was enabled, resolves to [KeypadModeOverride.FORCE_ON].
 */
var Prefs.keypadModeOverride: KeypadModeOverride
    get() {
        val raw = sp.getString("keypad_mode_override", null)
        if (raw != null) {
            return KeypadModeOverride.fromStorageKey(raw)
        }
        return if (sp.getBoolean("keypad_mode_override_enabled", false)) {
            KeypadModeOverride.FORCE_ON
        } else {
            KeypadModeOverride.AUTO
        }
    }
    set(v) = editPrefs {
        putString("keypad_mode_override", v.storageKey)
        putBoolean("keypad_mode_override_enabled", v == KeypadModeOverride.FORCE_ON)
    }

/** Legacy boolean accessor mirroring [keypadModeOverride] == [KeypadModeOverride.FORCE_ON]. */
var Prefs.keypadModeOverrideEnabled: Boolean
    get() = keypadModeOverride == KeypadModeOverride.FORCE_ON
    set(v) {
        keypadModeOverride = if (v) KeypadModeOverride.FORCE_ON else KeypadModeOverride.AUTO
    }

/** Performance Monitor Overlay: shows expanded live FPS, frame time, draw, VRAM, and preloader metrics on WorldScreen. */
var Prefs.performanceMonitorEnabled: Boolean
    get() = sp.getBoolean("performance_monitor_enabled", false)
    set(v) = editPrefs { putBoolean("performance_monitor_enabled", v) }

/** Compact render stats HUD strip (Filament/OpenGL ES FPS, avatars, meshes, VRAM) toggled from World Tools. */
var Prefs.showRenderStats: Boolean
    get() = sp.getBoolean("show_render_stats", false)
    set(v) = editPrefs { putBoolean("show_render_stats", v) }
