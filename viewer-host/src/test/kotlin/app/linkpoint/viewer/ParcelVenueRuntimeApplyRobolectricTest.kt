package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.data.ParcelVenueKey
import app.linkpoint.viewer.data.ParcelVenueProfile
import app.linkpoint.viewer.data.ParcelVenueSnapshot
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.SsaoQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ParcelVenueRuntimeApplyRobolectricTest {

    private companion object {
        val ALL_24_GRAPHICS_PREF_KEYS: List<String> = listOf(
            "draw_distance_meters",
            "max_drawn_objects",
            "mesh_lod_factor",
            "dynamic_resolution_enabled",
            "shadow_detail",
            "shadow_resolution_scale",
            "glow_on",
            "bounce_light_level",
            "adaptive_exposure",
            "dynamic_sky_ibl",
            "gpu_skinning_enabled",
            "vram_budget_mb",
            "max_texture_dimension",
            "max_avatar_complexity",
            "max_non_impostor_avatars",
            "anti_aliasing_mode",
            "ssao_quality",
            "ssr_enabled",
            "keep_world_scene_in_background",
            "predictive_texture_preloading",
            "aurora_god_rays_enabled",
            "aurora_sky_enabled",
            "pbr_materials_enabled",
            "avatar_physics_detail",
        )
    }

    private fun createHost(
        defaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
    ): Pair<Prefs, ViewerHost> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("venue_runtime_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, defaults)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )
        return prefs to host
    }

    @Test
    fun applyingAndRevertingVenueProfileWritesZeroGraphicsKeysAndPreservesTierReclassification() {
        val (prefs, host) = createHost(DeviceTierDefaults.STANDARD)
        try {
            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            for (key in ALL_24_GRAPHICS_PREF_KEYS) {
                assertFalse("Expected $key unpersisted before venue apply", prefs.hasPersistedKey(key))
            }

            val clubUuid = UUID.fromString("11111111-2222-3333-4444-555555555555")
            val homeUuid = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
            val gridScope = host.activeGridCacheKey.value
            val ultraVenue = ParcelVenueSnapshot(
                graphicsPresetKey = GraphicsPreset.ULTRA.key,
                drawDistanceMeters = 320f,
                maxAvatarComplexity = 250_000,
                musicOn = true,
                musicVolume = 0.5f,
                mediaOn = false,
                voiceMuted = true,
                miniMapVisible = false,
            )
            val _ = host.parcelVenueProfileStore.upsert(
                ParcelVenueProfile(
                    key = ParcelVenueKey(gridScope = gridScope, parcelId = clubUuid.toString()),
                    parcelName = "Ultra Photo Stage",
                    regionName = "Stage",
                    snapshot = ultraVenue,
                ),
            )

            // Enter profiled parcel: applies runtime overrides without persisting graphics prefs.
            host.parcelVenueProfileController.onLocationChanged(
                ParcelVenueLocation(
                    gridScope = gridScope,
                    regionHandle = 100L,
                    regionName = "Stage",
                    parcel = ParcelInfo(
                        localId = 1,
                        name = "Ultra Photo Stage",
                        description = "",
                        areaSqm = 2048,
                        ownerId = null,
                        maxPrims = 500,
                        totalPrims = 100,
                        musicUrl = "",
                        mediaUrl = "",
                        parcelId = clubUuid,
                    ),
                    isConnected = true,
                ),
            )
            assertEquals(320f, host.drawDistanceMeters.value)
            assertEquals(250_000, host.maxAvatarComplexity.value)
            assertEquals(GraphicsPreset.ULTRA.maxDrawnObjects, host.maxDrawnObjects.value)
            for (key in ALL_24_GRAPHICS_PREF_KEYS) {
                assertFalse("Venue apply must not persist graphics key $key", prefs.hasPersistedKey(key))
            }

            // Leave profiled parcel: restores baseline without persisting graphics prefs.
            host.parcelVenueProfileController.onLocationChanged(
                ParcelVenueLocation(
                    gridScope = gridScope,
                    regionHandle = 200L,
                    regionName = "Home",
                    parcel = ParcelInfo(
                        localId = 2,
                        name = "Quiet Home",
                        description = "",
                        areaSqm = 1024,
                        ownerId = null,
                        maxPrims = 300,
                        totalPrims = 50,
                        musicUrl = "",
                        mediaUrl = "",
                        parcelId = homeUuid,
                    ),
                    isConnected = true,
                ),
            )
            for (key in ALL_24_GRAPHICS_PREF_KEYS) {
                assertFalse("Venue revert must not persist graphics key $key", prefs.hasPersistedKey(key))
            }

            // Subsequent runtime tier reclassification to CONSTRAINED must update all uncustomized defaults.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            val constrained = DeviceTierDefaults.CONSTRAINED
            assertEquals(constrained.drawDistanceMeters, host.drawDistanceMeters.value)
            assertEquals(constrained.maxDrawnObjects, host.maxDrawnObjects.value)
            assertEquals(constrained.lodFactor, host.lodFactor.value)
            assertEquals(constrained.shadowDetail, host.shadowDetail.value)
            assertEquals(constrained.pbrMaterialsEnabled, host.pbrMaterialsEnabled.value)
            assertEquals(constrained.dynamicSkyIbl, host.dynamicSkyIbl.value)
            assertEquals(constrained.predictiveTexturePreloading, host.predictiveTexturePreloading.value)
            assertEquals(constrained.keepWorldSceneInBackground, host.keepWorldSceneInBackground.value)
            assertEquals(constrained.avatarPhysicsDetail, host.avatarPhysicsDetail.value)
            assertEquals(constrained.maxAvatarComplexity, host.maxAvatarComplexity.value)
        } finally {
            host.scope.cancel()
        }
    }

    @Test
    fun restoreBaselineToViewerReclampsForConstrainedTierBatterySaverAndThermalProtection() {
        val (_, host) = createHost(DeviceTierDefaults.STANDARD)
        try {
            val ultraBaseline = ParcelVenueBaseline(
                graphicsSnapshot = GraphicsPreset.ULTRA.toSnapshot(),
                venueSnapshot = ParcelVenueSnapshot(
                    graphicsPresetKey = GraphicsPreset.ULTRA.key,
                    drawDistanceMeters = 512f,
                    maxAvatarComplexity = 350_000,
                    musicOn = false,
                    musicVolume = 0.5f,
                    mediaOn = false,
                    voiceMuted = false,
                    miniMapVisible = true,
                ),
            )

            // 1. Constrained device tier re-clamps baseline to DeviceTierDefaults.CONSTRAINED.
            ParcelVenueProfileController.restoreBaselineToViewer(
                host = host,
                baseline = ultraBaseline,
                caps = ParcelVenueRuntimeCaps(deviceTier = DeviceTier.CONSTRAINED),
            )
            val constrained = DeviceTierDefaults.CONSTRAINED
            assertEquals(constrained.drawDistanceMeters, host.drawDistanceMeters.value)
            assertEquals(constrained.maxAvatarComplexity, host.maxAvatarComplexity.value)
            assertEquals(constrained.maxDrawnObjects, host.maxDrawnObjects.value)
            assertEquals(constrained.lodFactor, host.lodFactor.value)
            assertEquals(constrained.shadowDetail, host.shadowDetail.value)
            assertEquals(constrained.pbrMaterialsEnabled, host.pbrMaterialsEnabled.value)
            assertEquals(constrained.dynamicSkyIbl, host.dynamicSkyIbl.value)
            assertEquals(constrained.predictiveTexturePreloading, host.predictiveTexturePreloading.value)
            assertEquals(constrained.keepWorldSceneInBackground, host.keepWorldSceneInBackground.value)
            assertEquals(constrained.avatarPhysicsDetail, host.avatarPhysicsDetail.value)
            assertEquals(AntiAliasingMode.NONE, host.antiAliasingMode.value)
            assertEquals(SsaoQuality.OFF, host.ssaoQuality.value)
            assertFalse(host.ssrEnabled.value)

            // 2. Battery saver re-clamps baseline to LOW_MID + battery saver draw/complexity caps.
            ParcelVenueProfileController.restoreBaselineToViewer(
                host = host,
                baseline = ultraBaseline,
                caps = ParcelVenueRuntimeCaps(batterySaverActive = true),
            )
            assertEquals(ParcelVenueProfilePolicy.BATTERY_SAVER_MAX_DRAW_DISTANCE_METERS, host.drawDistanceMeters.value)
            assertEquals(ParcelVenueProfilePolicy.BATTERY_SAVER_MAX_AVATAR_COMPLEXITY, host.maxAvatarComplexity.value)
            assertEquals(GraphicsPreset.LOW_MID.maxDrawnObjects, host.maxDrawnObjects.value)
            assertEquals(GraphicsPreset.LOW_MID.lodFactor, host.lodFactor.value)
            assertEquals(GraphicsPreset.LOW_MID.shadowDetail, host.shadowDetail.value)
            assertFalse(host.keepWorldSceneInBackground.value)
            assertFalse(host.ssrEnabled.value)

            // 3. Thermal protection re-clamps baseline to LOW + thermal draw/complexity caps.
            ParcelVenueProfileController.restoreBaselineToViewer(
                host = host,
                baseline = ultraBaseline,
                caps = ParcelVenueRuntimeCaps(thermalProtectionActive = true),
            )
            assertEquals(ParcelVenueProfilePolicy.THERMAL_MAX_DRAW_DISTANCE_METERS, host.drawDistanceMeters.value)
            assertEquals(ParcelVenueProfilePolicy.THERMAL_MAX_AVATAR_COMPLEXITY, host.maxAvatarComplexity.value)
            assertEquals(GraphicsPreset.LOW.maxDrawnObjects, host.maxDrawnObjects.value)
            assertEquals(GraphicsPreset.LOW.lodFactor, host.lodFactor.value)
            assertEquals(GraphicsPreset.LOW.shadowDetail, host.shadowDetail.value)
            assertFalse(host.pbrMaterialsEnabled.value)
            assertFalse(host.dynamicSkyIbl.value)
            assertFalse(host.predictiveTexturePreloading.value)
            assertFalse(host.keepWorldSceneInBackground.value)
        } finally {
            host.scope.cancel()
        }
    }

    @Test
    fun clampingVenueProfileOnConstrainedDevicePreservesSavedProfileOnDisk() {
        val (_, host) = createHost(DeviceTierDefaults.CONSTRAINED)
        try {
            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            val venueUuid = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-111111111111")
            val gridScope = host.activeGridCacheKey.value
            val savedUltra = ParcelVenueSnapshot(
                graphicsPresetKey = GraphicsPreset.ULTRA.key,
                drawDistanceMeters = 512f,
                maxAvatarComplexity = 350_000,
            )
            val _ = host.parcelVenueProfileStore.upsert(
                ParcelVenueProfile(
                    key = ParcelVenueKey(gridScope = gridScope, parcelId = venueUuid.toString()),
                    parcelName = "Ultra Gallery",
                    regionName = "Gallery",
                    snapshot = savedUltra,
                ),
            )

            host.parcelVenueProfileController.onLocationChanged(
                ParcelVenueLocation(
                    gridScope = gridScope,
                    regionHandle = 500L,
                    regionName = "Gallery",
                    parcel = ParcelInfo(
                        localId = 5,
                        name = "Ultra Gallery",
                        description = "",
                        areaSqm = 4096,
                        ownerId = null,
                        maxPrims = 1000,
                        totalPrims = 200,
                        musicUrl = "",
                        mediaUrl = "",
                        parcelId = venueUuid,
                    ),
                    isConnected = true,
                ),
            )

            // Runtime state is clamped to CONSTRAINED.
            assertTrue(host.parcelVenueProfileState.value.clampedByDeviceLimits)
            assertEquals(DeviceTierDefaults.CONSTRAINED.drawDistanceMeters, host.drawDistanceMeters.value)
            assertEquals(DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity, host.maxAvatarComplexity.value)
            assertEquals(DeviceTierDefaults.CONSTRAINED.maxDrawnObjects, host.maxDrawnObjects.value)
            assertFalse(host.pbrMaterialsEnabled.value)

            // Stored profile on disk remains untouched (still Ultra / 512m / 350k).
            val persisted = host.parcelVenueProfileStore.findMatch(
                gridScope = gridScope,
                parcelId = venueUuid,
                regionHandle = 500L,
                parcelLocalId = 5,
            )
            assertEquals(GraphicsPreset.ULTRA.key, persisted?.snapshot?.graphicsPresetKey)
            assertEquals(512f, persisted?.snapshot?.drawDistanceMeters)
            assertEquals(350_000, persisted?.snapshot?.maxAvatarComplexity)
        } finally {
            host.scope.cancel()
        }
    }
}
