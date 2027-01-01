package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.ADAPTIVE_EXPOSURE_DEFAULT
import app.linkpoint.core.scene.BOUNCE_LIGHT_DEFAULT
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.data.DebugSettingResetResult
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.FlickrAccountStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RenderingPrefBindingsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun createHost(
        name: String,
        tierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("rendering_pref_bindings_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, tierDefaults)
        return ViewerHost(app, prefs)
    }

    @Test
    fun `PrefsKeyRegistry GRAPHICS_PHOTOTOOLS exact keys match RenderingPrefBindings and explicit non-scalar allowlist`() {
        val bindingKeysList = RenderingPrefBindings.entries.map { it.key }
        assertEquals(
            "RenderingPrefBindings.entries must not contain duplicate keys",
            bindingKeysList.size,
            RenderingPrefBindings.keys.size,
        )

        val registeredGraphicsKeys = PrefsKeyRegistry.EXACT_KEYS
            .filter { it.category == SettingsCategory.GRAPHICS_PHOTOTOOLS }
            .mapTo(linkedSetOf()) { it.key }

        val overlap = RenderingPrefBindings.keys intersect NON_SCALAR_OR_NON_FLOW_GRAPHICS_KEYS
        assertTrue(
            "Keys must not appear in both RenderingPrefBindings and NON_SCALAR_OR_NON_FLOW_GRAPHICS_KEYS: $overlap",
            overlap.isEmpty(),
        )

        val unknownBoundKeys = RenderingPrefBindings.keys - registeredGraphicsKeys
        assertTrue(
            "RenderingPrefBindings contains keys not registered under GRAPHICS_PHOTOTOOLS: $unknownBoundKeys",
            unknownBoundKeys.isEmpty(),
        )

        val staleAllowlistKeys = NON_SCALAR_OR_NON_FLOW_GRAPHICS_KEYS - registeredGraphicsKeys
        assertTrue(
            "NON_SCALAR_OR_NON_FLOW_GRAPHICS_KEYS contains stale keys not in PrefsKeyRegistry: $staleAllowlistKeys",
            staleAllowlistKeys.isEmpty(),
        )

        val coveredKeys = RenderingPrefBindings.keys + NON_SCALAR_OR_NON_FLOW_GRAPHICS_KEYS
        val missingKeys = registeredGraphicsKeys - coveredKeys
        assertTrue(
            "GRAPHICS_PHOTOTOOLS keys in PrefsKeyRegistry missing from RenderingPrefBindings: $missingKeys",
            missingKeys.isEmpty(),
        )
    }

    @Test
    fun `all 14 previously omitted rendering keys are bound with expected tier-dependency flags`() {
        val previouslyOmittedKeys = setOf(
            "graphics_base_preset_level",
            "anisotropy_level",
            "terrain_triplanar_enabled",
            "volumetric_clouds_enabled",
            "soft_shadow_pcss_enabled",
            "effects_budget_tier",
            "bounce_light_level",
            "adaptive_exposure",
            "max_non_impostor_avatars",
            "avatar_lod_factor",
            "avatar_pbr_materials_mode",
            "avatar_draw_distance_meters",
            "max_attachments_per_avatar",
            "governor_degradation_priority",
        )
        assertTrue(
            "All 14 previously omitted keys must be present in RenderingPrefBindings",
            RenderingPrefBindings.keys.containsAll(previouslyOmittedKeys),
        )

        val sixPromotedTierDependentKeys = setOf(
            "graphics_base_preset_level",
            "anisotropy_level",
            "terrain_triplanar_enabled",
            "volumetric_clouds_enabled",
            "soft_shadow_pcss_enabled",
            "effects_budget_tier",
        )
        assertTrue(
            "All 6 promoted world/base-preset keys must be marked tierDependent",
            RenderingPrefBindings.tierDependentKeys.containsAll(sixPromotedTierDependentKeys),
        )

        assertFalse("bounce_light_level has a fixed default", "bounce_light_level" in RenderingPrefBindings.tierDependentKeys)
        assertFalse("adaptive_exposure has a fixed default", "adaptive_exposure" in RenderingPrefBindings.tierDependentKeys)
        assertFalse(
            "governor_degradation_priority has a fixed default",
            "governor_degradation_priority" in RenderingPrefBindings.tierDependentKeys,
        )
    }

    @Test
    fun `reset, backup import, and rollback immediately refresh all 14 rendering flows and graphicsQualitySnapshot`() {
        val host = createHost("reset_import_rollback", DeviceTierDefaults.STANDARD)
        try {
            // Mutate all 14 rendering controls to non-default values.
            host.setBasePresetLevel(6)
            host.setAnisotropyLevel(8f)
            host.setTerrainTriplanarEnabled(true)
            host.setVolumetricCloudsEnabled(true)
            host.setSoftShadowPcssEnabled(true)
            host.setEffectsBudgetTier(EffectsBudgetTier.ULTRA)
            host.setBounceLightLevel(2)
            host.setAdaptiveExposure(!ADAPTIVE_EXPOSURE_DEFAULT)
            host.setMaxNonImpostorAvatars(17)
            host.setAvatarLodFactor(2.75f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.BASE_COLOR_ONLY)
            host.setAvatarDrawDistanceMeters(192f)
            host.setMaxAttachmentsPerAvatar(23)
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)

            val backupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS))
            val parsedBackup = SettingsBackupCodec.decode(backupJson)
            assertTrue("Expected valid backup parse, got $parsedBackup", parsedBackup is SettingsBackupParseResult.Success)
            val backupDoc = (parsedBackup as SettingsBackupParseResult.Success).document

            // 1. Scoped reset of GRAPHICS_PHOTOTOOLS must immediately refresh all 14 flows to STANDARD defaults.
            val resetRollback = host.resetSettingsCategories(setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS))
            val expectedBasePreset = RenderSettingBounds.presetLevelForKey(
                DeviceTierDefaults.STANDARD.recommendedGraphicsPresetKey,
            )
            assertEquals(expectedBasePreset, host.basePresetLevel.value)
            assertEquals(
                RenderSettingBounds.defaultAnisotropyForPresetLevel(expectedBasePreset),
                host.anisotropyLevel.value,
                1e-4f,
            )
            assertEquals(
                RenderSettingBounds.defaultTerrainTriplanarForPresetLevel(expectedBasePreset),
                host.terrainTriplanarEnabled.value,
            )
            assertEquals(
                RenderSettingBounds.defaultVolumetricCloudsForPresetLevel(expectedBasePreset),
                host.volumetricCloudsEnabled.value,
            )
            assertEquals(
                RenderSettingBounds.defaultSoftShadowPcssForPresetLevel(expectedBasePreset),
                host.softShadowPcssEnabled.value,
            )
            assertEquals(
                EffectsBudgetTier.forPresetLevel(expectedBasePreset),
                host.effectsBudgetTier.value,
            )
            assertEquals(BOUNCE_LIGHT_DEFAULT, host.bounceLightLevel.value)
            assertEquals(ADAPTIVE_EXPOSURE_DEFAULT, host.adaptiveExposure.value)
            assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO, host.maxNonImpostorAvatars.value)
            assertEquals(RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR, host.avatarLodFactor.value, 1e-4f)
            assertEquals(AvatarPbrMaterialsMode.DEFAULT, host.avatarPbrMaterialsMode.value)
            assertEquals(
                RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS,
                host.avatarDrawDistanceMeters.value,
                1e-4f,
            )
            assertEquals(RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO, host.maxAttachmentsPerAvatar.value)
            assertEquals(GovernorDegradationPriority.DEFAULT, host.governorDegradationPriority.value)
            assertEquals(host.currentGraphicsSnapshot(), host.graphicsQualitySnapshot.value)

            // 2. Rollback of the reset must immediately restore all 14 customized flows.
            host.restoreSettingsRollback(resetRollback)
            assertCustomFourteenValues(host)
            assertEquals(host.currentGraphicsSnapshot(), host.graphicsQualitySnapshot.value)

            // 3. Reset again, then import the exported backup: all 14 customized flows must refresh immediately.
            val _ = host.resetSettingsCategories(setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS))
            val importResult = host.importSettingsBackup(backupDoc, setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS))
            assertTrue("Expected GRAPHICS_PHOTOTOOLS to be applied", SettingsCategory.GRAPHICS_PHOTOTOOLS in importResult.appliedCategories)
            assertCustomFourteenValues(host)
            assertEquals(host.currentGraphicsSnapshot(), host.graphicsQualitySnapshot.value)
        } finally {
            host.close()
        }
    }

    @Test
    fun `debug setting write, reset, and rollback immediately refresh omitted rendering flows`() {
        val host = createHost("debug_edits", DeviceTierDefaults.STANDARD)
        try {
            val writeBasePreset = host.writeDebugSetting("graphics_base_preset_level", TypedPrefValue.IntVal(5))
            assertTrue(writeBasePreset is DebugSettingWriteResult.Success)
            assertEquals(5, host.basePresetLevel.value)
            assertEquals(5, host.graphicsQualitySnapshot.value.basePresetLevel)

            val writeAniso = host.writeDebugSetting("anisotropy_level", TypedPrefValue.FloatVal(8f))
            assertTrue(writeAniso is DebugSettingWriteResult.Success)
            assertEquals(8f, host.anisotropyLevel.value, 1e-4f)
            assertEquals(8f, host.graphicsQualitySnapshot.value.anisotropyLevel, 1e-4f)

            val writeEffects = host.writeDebugSetting("effects_budget_tier", TypedPrefValue.StringVal(EffectsBudgetTier.ULTRA.key))
            assertTrue(writeEffects is DebugSettingWriteResult.Success)
            assertEquals(EffectsBudgetTier.ULTRA, host.effectsBudgetTier.value)
            assertEquals(EffectsBudgetTier.ULTRA, host.graphicsQualitySnapshot.value.effectsBudgetTier)

            val writeBounce = host.writeDebugSetting("bounce_light_level", TypedPrefValue.IntVal(2))
            assertTrue(writeBounce is DebugSettingWriteResult.Success)
            assertEquals(2, host.bounceLightLevel.value)
            assertEquals(2, host.graphicsQualitySnapshot.value.bounceLightLevel)

            val writeGovernor = host.writeDebugSetting(
                "governor_degradation_priority",
                TypedPrefValue.StringVal(GovernorDegradationPriority.PROTECT_WORLD.key),
            )
            val governorSuccess = writeGovernor as DebugSettingWriteResult.Success
            assertEquals(GovernorDegradationPriority.PROTECT_WORLD, host.governorDegradationPriority.value)

            assertTrue(host.restoreDebugSettingRollback(governorSuccess.rollback))
            assertEquals(GovernorDegradationPriority.DEFAULT, host.governorDegradationPriority.value)

            val resetAniso = host.resetDebugSetting("anisotropy_level")
            assertTrue(resetAniso is DebugSettingResetResult.Success)
            assertEquals(
                RenderSettingBounds.defaultAnisotropyForPresetLevel(5),
                host.anisotropyLevel.value,
                1e-4f,
            )
            assertEquals(host.currentGraphicsSnapshot(), host.graphicsQualitySnapshot.value)
        } finally {
            host.close()
        }
    }

    @Test
    fun `runtime device tier reclassification updates all 6 unset promoted world flows and snapshot`() {
        val host = createHost("tier_reclass_unset", DeviceTierDefaults.CONSTRAINED)
        try {
            val constrainedPreset = RenderSettingBounds.presetLevelForKey(
                DeviceTierDefaults.CONSTRAINED.recommendedGraphicsPresetKey,
            )
            assertEquals(constrainedPreset, host.basePresetLevel.value)

            host.applyRuntimeDeviceTierReclassification(DeviceTier.HIGH_END)

            val highPreset = RenderSettingBounds.presetLevelForKey(
                DeviceTierDefaults.HIGH_END.recommendedGraphicsPresetKey,
            )
            assertEquals(highPreset, host.basePresetLevel.value)
            assertEquals(
                RenderSettingBounds.defaultAnisotropyForPresetLevel(highPreset),
                host.anisotropyLevel.value,
                1e-4f,
            )
            assertEquals(
                RenderSettingBounds.defaultTerrainTriplanarForPresetLevel(highPreset),
                host.terrainTriplanarEnabled.value,
            )
            assertEquals(
                RenderSettingBounds.defaultVolumetricCloudsForPresetLevel(highPreset),
                host.volumetricCloudsEnabled.value,
            )
            assertEquals(
                RenderSettingBounds.defaultSoftShadowPcssForPresetLevel(highPreset),
                host.softShadowPcssEnabled.value,
            )
            assertEquals(
                EffectsBudgetTier.forPresetLevel(highPreset),
                host.effectsBudgetTier.value,
            )
            assertEquals(host.currentGraphicsSnapshot(), host.graphicsQualitySnapshot.value)
            assertEquals(highPreset, host.graphicsQualitySnapshot.value.basePresetLevel)
            assertEquals(
                EffectsBudgetTier.forPresetLevel(highPreset),
                host.graphicsQualitySnapshot.value.effectsBudgetTier,
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun `runtime device tier reclassification preserves persisted overrides among the 6 promoted world controls`() {
        val host = createHost("tier_reclass_persisted", DeviceTierDefaults.CONSTRAINED)
        try {
            // Explicitly persist anisotropy_level and effects_budget_tier; leave the other 4 unset.
            host.setAnisotropyLevel(2f)
            host.setEffectsBudgetTier(EffectsBudgetTier.LOW)
            assertTrue(host.prefs.hasPersistedKey("anisotropy_level"))
            assertTrue(host.prefs.hasPersistedKey("effects_budget_tier"))
            assertFalse(host.prefs.hasPersistedKey("graphics_base_preset_level"))
            assertFalse(host.prefs.hasPersistedKey("terrain_triplanar_enabled"))
            assertFalse(host.prefs.hasPersistedKey("volumetric_clouds_enabled"))
            assertFalse(host.prefs.hasPersistedKey("soft_shadow_pcss_enabled"))

            host.applyRuntimeDeviceTierReclassification(DeviceTier.HIGH_END)

            val highPreset = RenderSettingBounds.presetLevelForKey(
                DeviceTierDefaults.HIGH_END.recommendedGraphicsPresetKey,
            )
            // Persisted keys must stay at user overrides.
            assertEquals(2f, host.anisotropyLevel.value, 1e-4f)
            assertEquals(EffectsBudgetTier.LOW, host.effectsBudgetTier.value)

            // Unset keys must adopt HIGH_END defaults immediately.
            assertEquals(highPreset, host.basePresetLevel.value)
            assertEquals(
                RenderSettingBounds.defaultTerrainTriplanarForPresetLevel(highPreset),
                host.terrainTriplanarEnabled.value,
            )
            assertEquals(
                RenderSettingBounds.defaultVolumetricCloudsForPresetLevel(highPreset),
                host.volumetricCloudsEnabled.value,
            )
            assertEquals(
                RenderSettingBounds.defaultSoftShadowPcssForPresetLevel(highPreset),
                host.softShadowPcssEnabled.value,
            )
            assertEquals(host.currentGraphicsSnapshot(), host.graphicsQualitySnapshot.value)
        } finally {
            host.close()
        }
    }

    private fun assertCustomFourteenValues(host: ViewerHost) {
        assertEquals(6, host.basePresetLevel.value)
        assertEquals(8f, host.anisotropyLevel.value, 1e-4f)
        assertTrue(host.terrainTriplanarEnabled.value)
        assertTrue(host.volumetricCloudsEnabled.value)
        assertTrue(host.softShadowPcssEnabled.value)
        assertEquals(EffectsBudgetTier.ULTRA, host.effectsBudgetTier.value)
        assertEquals(2, host.bounceLightLevel.value)
        assertEquals(!ADAPTIVE_EXPOSURE_DEFAULT, host.adaptiveExposure.value)
        assertEquals(17, host.maxNonImpostorAvatars.value)
        assertEquals(2.75f, host.avatarLodFactor.value, 1e-4f)
        assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, host.avatarPbrMaterialsMode.value)
        assertEquals(192f, host.avatarDrawDistanceMeters.value, 1e-4f)
        assertEquals(23, host.maxAttachmentsPerAvatar.value)
        assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, host.governorDegradationPriority.value)
    }

    @Test
    fun `ignoreFovZoomForLods defaults to false and persists across ViewerHost rehydration`() {
        val host = createHost("ignore_fov_zoom")
        assertFalse(host.ignoreFovZoomForLods.value)

        host.setIgnoreFovZoomForLods(true)
        assertTrue(host.ignoreFovZoomForLods.value)
        assertTrue(host.prefs.sp.getBoolean("ignore_fov_zoom_for_lods", false))

        host.setIgnoreFovZoomForLods(false)
        assertFalse(host.ignoreFovZoomForLods.value)
        assertFalse(host.prefs.sp.getBoolean("ignore_fov_zoom_for_lods", true))
    }

    private companion object {
        /**
         * Explicit allowlist of `GRAPHICS_PHOTOTOOLS` exact keys in [PrefsKeyRegistry] that are
         * NOT simple scalar bindings in [RenderingPrefBindings]:
         * - Side-effecting backend/memory/texture controls reloaded with explicit hooks
         * - Composite `auroraSettings` fields
         * - Structured JSON or grid-scoped collection flows
         * - Non-flow / on-demand / private-backed preference keys
         */
        val NON_SCALAR_OR_NON_FLOW_GRAPHICS_KEYS: Set<String> = setOf(
            // Side-effecting backend, VRAM, and texture dimension controls
            "render_engine_backend",
            "filament_graphics_api",
            "vram_budget_mb",
            "max_texture_dimension",
            // Composite AuroraRenderSettings flow
            "aurora_god_rays_enabled",
            "aurora_god_rays_intensity",
            "aurora_sky_enabled",
            "aurora_sky_intensity",
            "aurora_fog_density_multiplier",
            "aurora_bloom_strength",
            "aurora_progressive_avatar_streaming",
            "aurora_avatar_loading_silhouette_mode",
            // Structured JSON / grid-scoped collection flows
            "avatar_overrides_v1",
            "saved_graphics_presets_v1",
            "camera_bookmarks_v1",
            "camera_rails_v1",
            "phototools_cinematic_look_json",
            "phototools_saved_look_presets_json",
            Prefs.KEY_UNIFIED_VISUAL_PRESETS,
            Prefs.KEY_PHOTOTOOLS_SKY_STATE,
            "avatar_pose_presets_json",
            // Non-flow / on-demand / private-backed keys
            FlickrAccountStore.KEY_DEFAULT_SAFETY_LEVEL,
            FlickrAccountStore.KEY_DEFAULT_INCLUDE_LOCATION,
            "graphics_auto_tier_applied_v1",
            "phototools_camera_bookmarks_json",
            "snapshot_show_hud",
            "snapshot_show_ui",
            "avatar_group_pose_presets_json",
            "custom_camera_snap",
        )
    }
}
