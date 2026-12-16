package app.linkpoint.viewer.data

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ConfigurationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.DeviceTierThresholds
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.GLOW_DEFAULT
import app.linkpoint.core.scene.SHADOW_DETAIL_DEFAULT
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.world.DeviceCapabilityProbe
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.WorldRenderOptimization
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class DeviceTierPrefsAndProbeTest {

    @Before
    fun setUp() {
        RenderBackendProbe.resetGpuRendererCacheForTests()
    }

    @After
    fun tearDown() {
        RenderBackendProbe.resetGpuRendererCacheForTests()
    }

    private fun freshSharedPreferences(name: String): SharedPreferences {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        return sp
    }

    @Test
    fun `constrained tier defaults apply to empty SharedPreferences and ViewerHost without writing keys`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = freshSharedPreferences("device_tier_constrained_test")
        val prefs = Prefs(sp, DeviceTierDefaults.CONSTRAINED)

        assertEquals(0, prefs.shadowDetail)
        assertEquals(SsaoQuality.OFF, prefs.ssaoQuality)
        assertFalse(prefs.glowOn)
        assertFalse(prefs.dynamicSkyIbl)
        assertEquals(64f, prefs.drawDistanceMeters, 0.001f)
        assertEquals(500, prefs.maxDrawnObjects)
        assertEquals(128, prefs.vramBudgetMb)
        assertEquals(256, prefs.maxTextureDimension)
        assertEquals(0.75f, prefs.lodFactor, 0.001f)
        assertEquals(35_000, prefs.maxAvatarComplexity)
        assertEquals(0.5f, prefs.shadowResolutionScale, 0.001f)
        assertEquals(FrameRateCap.FPS_30.key, prefs.frameRateCapKey)
        assertFalse(prefs.predictiveTexturePreloading)
        assertFalse(prefs.keepWorldSceneInBackground)
        assertFalse(prefs.crtEffectsEnabled)
        assertFalse(prefs.glassEffectsEnabled)
        assertEquals(512, prefs.cacheTotalLimitMb)

        // Reading fallbacks must never write keys into SharedPreferences.
        assertTrue(sp.all.isEmpty())

        // Exporting settings backup must contain zero tier-default keys.
        val backup = prefs.exportSettingsBackup(appVersion = "test")
        assertTrue(backup.categories.values.all { it.isEmpty() })

        prefs.graphicsAutoTierApplied = true
        val host = ViewerHost(app, prefs)
        assertEquals(0.75f, host.lodFactor.value, 0.001f)
        assertEquals(256, host.maxTextureDimension.value)
        assertEquals(256, host.textures.maxDimension)
        assertEquals(35_000, host.maxAvatarComplexity.value)
        assertEquals(0.5f, host.shadowResolutionScale.value, 0.001f)
        assertEquals(FrameRateCap.FPS_30, host.frameRateCap.value)
        assertFalse(sp.contains("max_texture_dimension"))
        assertFalse(sp.contains("mesh_lod_factor"))
        assertFalse(sp.contains("max_avatar_complexity"))
        assertFalse(sp.contains("shadow_resolution_scale"))
        assertFalse(sp.contains("frame_rate_cap"))
    }

    @Test
    fun `standard and high-end tier defaults preserve full flagship defaults without writing keys`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        for (defaults in listOf(DeviceTierDefaults.STANDARD, DeviceTierDefaults.HIGH_END)) {
            val sp = freshSharedPreferences("device_tier_${defaults.tier.name.lowercase()}_test")
            val prefs = Prefs(sp, defaults)

            assertEquals(SHADOW_DETAIL_DEFAULT, prefs.shadowDetail)
            assertEquals(SsaoQuality.MEDIUM, prefs.ssaoQuality)
            assertEquals(GLOW_DEFAULT, prefs.glowOn)
            assertTrue(prefs.dynamicSkyIbl)
            assertEquals(WorldRenderOptimization.DEFAULT_DRAW_DISTANCE_METERS, prefs.drawDistanceMeters, 0.001f)
            assertEquals(WorldRenderOptimization.DEFAULT_DRAWN_OBJECTS, prefs.maxDrawnObjects)
            assertEquals(256, prefs.vramBudgetMb)
            assertEquals(512, prefs.maxTextureDimension)
            assertEquals(WorldRenderOptimization.DEFAULT_LOD_FACTOR, prefs.lodFactor, 0.001f)
            assertEquals(AvatarComplexity.DEFAULT_MAX_COMPLEXITY, prefs.maxAvatarComplexity)
            assertEquals(1.0f, prefs.shadowResolutionScale, 0.001f)
            assertEquals(FrameRateCap.AUTO.key, prefs.frameRateCapKey)
            assertTrue(prefs.predictiveTexturePreloading)
            assertTrue(prefs.keepWorldSceneInBackground)
            assertTrue(prefs.crtEffectsEnabled)
            assertTrue(prefs.glassEffectsEnabled)
            assertEquals(AssetCacheManager.DEFAULT_TOTAL_CACHE_MB, prefs.cacheTotalLimitMb)

            assertTrue(sp.all.isEmpty())
            val backup = prefs.exportSettingsBackup(appVersion = "test")
            assertTrue(backup.categories.values.all { it.isEmpty() })

            prefs.graphicsAutoTierApplied = true
            val host = ViewerHost(app, prefs)
            assertEquals(WorldRenderOptimization.DEFAULT_LOD_FACTOR, host.lodFactor.value, 0.001f)
            assertEquals(512, host.maxTextureDimension.value)
            assertEquals(512, host.textures.maxDimension)
            assertEquals(AvatarComplexity.DEFAULT_MAX_COMPLEXITY, host.maxAvatarComplexity.value)
            assertEquals(1.0f, host.shadowResolutionScale.value, 0.001f)
            assertEquals(FrameRateCap.AUTO, host.frameRateCap.value)
            assertFalse(sp.contains("max_texture_dimension"))
            assertFalse(sp.contains("mesh_lod_factor"))
            assertFalse(sp.contains("max_avatar_complexity"))
            assertFalse(sp.contains("shadow_resolution_scale"))
            assertFalse(sp.contains("frame_rate_cap"))
        }
    }

    @Test
    fun `explicit user writes persist in SharedPreferences and override tier defaults across restarts`() {
        val sp = freshSharedPreferences("device_tier_override_test")
        val firstLaunch = Prefs(sp, DeviceTierDefaults.CONSTRAINED)
        firstLaunch.shadowDetail = 2
        firstLaunch.ssaoQuality = SsaoQuality.HIGH
        firstLaunch.glowOn = true
        firstLaunch.drawDistanceMeters = 192f
        firstLaunch.cacheTotalLimitMb = 1024
        firstLaunch.lodFactor = 1.5f
        firstLaunch.maxAvatarComplexity = 180_000
        firstLaunch.shadowResolutionScale = 1.25f
        firstLaunch.frameRateCapKey = FrameRateCap.FPS_60.key

        // Simulated restart on the same constrained device.
        val secondLaunch = Prefs(sp, DeviceTierDefaults.CONSTRAINED)
        assertEquals(2, secondLaunch.shadowDetail)
        assertEquals(SsaoQuality.HIGH, secondLaunch.ssaoQuality)
        assertTrue(secondLaunch.glowOn)
        assertEquals(192f, secondLaunch.drawDistanceMeters, 0.001f)
        assertEquals(1024, secondLaunch.cacheTotalLimitMb)
        assertEquals(1.5f, secondLaunch.lodFactor, 0.001f)
        assertEquals(180_000, secondLaunch.maxAvatarComplexity)
        assertEquals(1.25f, secondLaunch.shadowResolutionScale, 0.001f)
        assertEquals(FrameRateCap.FPS_60.key, secondLaunch.frameRateCapKey)
        // Untouched keys still resolve to constrained defaults.
        assertFalse(secondLaunch.crtEffectsEnabled)
        assertFalse(secondLaunch.glassEffectsEnabled)
        assertEquals(500, secondLaunch.maxDrawnObjects)

        val backup = secondLaunch.exportSettingsBackup(appVersion = "test")
        val exportedKeys = backup.categories.values.flatMap { it.keys }.toSet()
        assertEquals(
            setOf(
                "shadow_detail",
                "ssao_quality",
                "glow_on",
                "draw_distance_meters",
                "cache_total_limit_mb",
                "mesh_lod_factor",
                "max_avatar_complexity",
                "shadow_resolution_scale",
                "frame_rate_cap",
            ),
            exportedKeys,
        )
    }

    @Test
    fun `DeviceCapabilityProbe classifies constrained, standard, and high-end hardware profiles`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val shadowAm = shadowOf(am)
        val shadowPm = shadowOf(context.packageManager)

        // Start from a capable baseline (GLES 3.2 + Vulkan + 256 MiB memory class).
        shadowAm.setMemoryClass(256)
        shadowAm.setDeviceConfigurationInfo(ConfigurationInfo().apply { reqGlEsVersion = 0x00030002 })
        shadowPm.setSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, true)

        // Low-RAM device -> CONSTRAINED.
        shadowAm.setIsLowRamDevice(true)
        shadowAm.setMemoryClass(256)
        shadowAm.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 8L * DeviceTierThresholds.BYTES_PER_GIB })
        val lowRamProfile = DeviceCapabilityProbe.probeHardwareProfile(context)
        assertTrue(lowRamProfile.isLowRamDevice)
        assertEquals(3, lowRamProfile.glesMajor)
        assertEquals(2, lowRamProfile.glesMinor)
        assertTrue(lowRamProfile.vulkanSupported)
        assertEquals(DeviceTier.CONSTRAINED, DeviceCapabilityProbe.probeDeviceTier(context))

        // 4 GiB non-low-RAM device -> CONSTRAINED.
        shadowAm.setIsLowRamDevice(false)
        shadowAm.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 4L * DeviceTierThresholds.BYTES_PER_GIB })
        assertEquals(DeviceTier.CONSTRAINED, DeviceCapabilityProbe.probeDeviceTier(context))

        // 6 GiB device with memoryClass <= 192 -> CONSTRAINED.
        shadowAm.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 6L * DeviceTierThresholds.BYTES_PER_GIB })
        shadowAm.setMemoryClass(192)
        assertEquals(DeviceTier.CONSTRAINED, DeviceCapabilityProbe.probeDeviceTier(context))
        shadowAm.setMemoryClass(256)

        // 6 GiB capable Vulkan device -> STANDARD.
        assertEquals(DeviceTier.STANDARD, DeviceCapabilityProbe.probeDeviceTier(context))

        // 6 GiB device with OpenGL ES 2.0 -> CONSTRAINED.
        shadowAm.setDeviceConfigurationInfo(ConfigurationInfo().apply { reqGlEsVersion = 0x00020000 })
        assertEquals(DeviceTier.CONSTRAINED, DeviceCapabilityProbe.probeDeviceTier(context))
        shadowAm.setDeviceConfigurationInfo(ConfigurationInfo().apply { reqGlEsVersion = 0x00030002 })

        // 6 GiB device with no Vulkan support -> CONSTRAINED.
        shadowPm.setSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, false)
        assertEquals(DeviceTier.CONSTRAINED, DeviceCapabilityProbe.probeDeviceTier(context))
        shadowPm.setSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, true)

        // 12 GiB non-low-RAM device -> HIGH_END.
        shadowAm.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 12L * DeviceTierThresholds.BYTES_PER_GIB })
        assertEquals(DeviceTier.HIGH_END, DeviceCapabilityProbe.probeDeviceTier(context))

        // 12 GiB device with cached weak GPU renderer -> CONSTRAINED without EGL probe.
        val appPrefs = Prefs(context)
        try {
            appPrefs.cachedGpuRenderer = "PowerVR Rogue GE8320"
            appPrefs.cachedGpuRendererFingerprint = Build.FINGERPRINT.orEmpty().trim()
            RenderBackendProbe.resetGpuRendererCacheForTests()
            val weakGpuProfile = DeviceCapabilityProbe.probeHardwareProfile(context)
            assertEquals("PowerVR Rogue GE8320", weakGpuProfile.gpuRenderer)
            assertEquals(DeviceTier.CONSTRAINED, DeviceCapabilityProbe.probeDeviceTier(context))
        } finally {
            appPrefs.cachedGpuRenderer = ""
            appPrefs.cachedGpuRendererFingerprint = ""
            RenderBackendProbe.resetGpuRendererCacheForTests()
        }
    }

    @Test
    fun `ViewerHost derives textureMemoryTier from deviceTier without re-probing ActivityManager`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val shadowAm = shadowOf(am)

        // Configure ActivityManager as a flagship device, then verify a CONSTRAINED host still gets CONSTRAINED.
        shadowAm.setIsLowRamDevice(false)
        shadowAm.setMemoryClass(512)
        shadowAm.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 12L * DeviceTierThresholds.BYTES_PER_GIB })
        val constrainedHost = ViewerHost(app, Prefs(freshSharedPreferences("tex_tier_constrained"), DeviceTierDefaults.CONSTRAINED))
        assertEquals(TextureMemoryTier.CONSTRAINED, constrainedHost.textureMemoryTier)
        assertEquals(TextureMemoryTier.fromDeviceTier(constrainedHost.deviceTier), constrainedHost.textureMemoryTier)

        // Configure ActivityManager as a low-RAM device, then verify STANDARD and HIGH_END hosts still get STANDARD.
        shadowAm.setIsLowRamDevice(true)
        shadowAm.setMemoryClass(128)
        shadowAm.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 2L * DeviceTierThresholds.BYTES_PER_GIB })
        val standardHost = ViewerHost(app, Prefs(freshSharedPreferences("tex_tier_standard"), DeviceTierDefaults.STANDARD))
        assertEquals(TextureMemoryTier.STANDARD, standardHost.textureMemoryTier)
        assertEquals(TextureMemoryTier.fromDeviceTier(standardHost.deviceTier), standardHost.textureMemoryTier)

        val highEndHost = ViewerHost(app, Prefs(freshSharedPreferences("tex_tier_high_end"), DeviceTierDefaults.HIGH_END))
        assertEquals(TextureMemoryTier.STANDARD, highEndHost.textureMemoryTier)
        assertEquals(TextureMemoryTier.fromDeviceTier(highEndHost.deviceTier), highEndHost.textureMemoryTier)
    }

    @Test
    fun `Prefs(context) inherits LinkpointApp deviceTierDefaults without writing to SharedPreferences`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val constrainedApp = object : LinkpointApp() {
            override fun probeDeviceHardwareProfile(): DeviceHardwareProfile = DeviceHardwareProfile(
                isLowRamDevice = false,
                totalRamBytes = 4L * DeviceTierThresholds.BYTES_PER_GIB,
                memoryClassMb = 256,
                largeMemoryClassMb = 512,
                maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            )

            override fun initNativeGraphics() {}

            override fun getApplicationContext(): Context = this

            fun attachAndCreate(base: Context) {
                attachBaseContext(base)
                onCreate()
            }
        }
        constrainedApp.attachAndCreate(baseContext)
        assertEquals(DeviceTier.CONSTRAINED, constrainedApp.deviceTier)
        assertEquals(DeviceTierDefaults.CONSTRAINED, constrainedApp.deviceTierDefaults)

        val sp = constrainedApp.getSharedPreferences("linkpoint", Context.MODE_PRIVATE)
        sp.edit().clear().commit()

        val secondaryPrefs = Prefs(ContextWrapper(constrainedApp))
        assertEquals(DeviceTierDefaults.CONSTRAINED, secondaryPrefs.deviceTierDefaults)
        assertEquals(DeviceTierDefaults.CONSTRAINED, Prefs(constrainedApp).deviceTierDefaults)
        assertEquals(0, secondaryPrefs.shadowDetail)
        assertEquals(SsaoQuality.OFF, secondaryPrefs.ssaoQuality)
        assertFalse(secondaryPrefs.glowOn)
        assertFalse(secondaryPrefs.dynamicSkyIbl)
        assertEquals(64f, secondaryPrefs.drawDistanceMeters, 0.001f)
        assertEquals(500, secondaryPrefs.maxDrawnObjects)
        assertEquals(128, secondaryPrefs.vramBudgetMb)
        assertFalse(secondaryPrefs.predictiveTexturePreloading)
        assertFalse(secondaryPrefs.keepWorldSceneInBackground)
        assertFalse(secondaryPrefs.crtEffectsEnabled)
        assertFalse(secondaryPrefs.glassEffectsEnabled)
        assertEquals(512, secondaryPrefs.cacheTotalLimitMb)
        assertTrue(sp.all.isEmpty())
    }

    @Test
    fun `ViewerHost resetGraphicsToRecommended applies tier-specific GraphicsPreset`() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        val constrainedHost = ViewerHost(app, Prefs(freshSharedPreferences("host_constrained"), DeviceTierDefaults.CONSTRAINED))
        assertEquals(DeviceTier.CONSTRAINED, constrainedHost.session.deviceTier)
        constrainedHost.applyGraphicsPreset(GraphicsPreset.ULTRA)
        constrainedHost.resetGraphicsToRecommended()
        assertEquals(GraphicsPreset.LOW, constrainedHost.recommendedGraphicsPreset)
        assertTrue(constrainedHost.currentGraphicsSnapshot().approxEquals(GraphicsPreset.LOW.toSnapshot()))

        val standardHost = ViewerHost(app, Prefs(freshSharedPreferences("host_standard"), DeviceTierDefaults.STANDARD))
        assertEquals(DeviceTier.STANDARD, standardHost.session.deviceTier)
        standardHost.applyGraphicsPreset(GraphicsPreset.ULTRA)
        standardHost.resetGraphicsToRecommended()
        assertEquals(GraphicsPreset.MID, standardHost.recommendedGraphicsPreset)
        assertTrue(standardHost.currentGraphicsSnapshot().approxEquals(GraphicsPreset.MID.toSnapshot()))

        val highEndHost = ViewerHost(app, Prefs(freshSharedPreferences("host_high_end"), DeviceTierDefaults.HIGH_END))
        assertEquals(DeviceTier.HIGH_END, highEndHost.session.deviceTier)
        highEndHost.applyGraphicsPreset(GraphicsPreset.LOW)
        highEndHost.resetGraphicsToRecommended()
        assertEquals(GraphicsPreset.HIGH, highEndHost.recommendedGraphicsPreset)
        assertTrue(highEndHost.currentGraphicsSnapshot().approxEquals(GraphicsPreset.HIGH.toSnapshot()))
    }

    @Test
    fun `constrained ViewerHost clamps 1024px backup restore and runtime updates to 256px while preserving stored preference`() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        // Export a 1024px graphics backup from a STANDARD device.
        val sourceSp = freshSharedPreferences("device_tier_backup_source")
        val sourcePrefs = Prefs(sourceSp, DeviceTierDefaults.STANDARD)
        sourcePrefs.maxTextureDimension = 1024
        val backup = sourcePrefs.exportSettingsBackup(
            appVersion = "test",
            categories = setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS),
        )

        // Restore onto a CONSTRAINED device.
        val constrainedSp = freshSharedPreferences("device_tier_backup_constrained")
        val constrainedPrefs = Prefs(constrainedSp, DeviceTierDefaults.CONSTRAINED)
        constrainedPrefs.graphicsAutoTierApplied = true
        val constrainedHost = ViewerHost(app, constrainedPrefs)
        assertEquals(256, constrainedHost.textures.maxDimension)
        assertEquals(256, constrainedHost.maxTextureDimension.value)

        val importResult = constrainedHost.importSettingsBackup(
            document = backup,
            selectedCategories = setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS),
        )
        assertTrue(importResult.appliedEntryCount > 0)
        // Stored preference stays 1024 for lossless re-export, while effective cap stays 256.
        assertEquals(1024, constrainedPrefs.maxTextureDimension)
        assertEquals(256, constrainedHost.textures.maxDimension)
        assertEquals(256, constrainedHost.maxTextureDimension.value)

        // Runtime attempt to raise to 1024 stays capped at 256.
        constrainedHost.setMaxTextureDimension(1024)
        assertEquals(1024, constrainedPrefs.maxTextureDimension)
        assertEquals(256, constrainedHost.textures.maxDimension)
        assertEquals(256, constrainedHost.maxTextureDimension.value)

        // Runtime lowering to 128 still works on CONSTRAINED devices.
        constrainedHost.setMaxTextureDimension(128)
        assertEquals(128, constrainedPrefs.maxTextureDimension)
        assertEquals(128, constrainedHost.textures.maxDimension)
        assertEquals(128, constrainedHost.maxTextureDimension.value)

        // STANDARD devices keep the full 1024px ceiling.
        val standardSp = freshSharedPreferences("device_tier_backup_standard")
        val standardPrefs = Prefs(standardSp, DeviceTierDefaults.STANDARD)
        standardPrefs.graphicsAutoTierApplied = true
        val standardHost = ViewerHost(app, standardPrefs)
        standardHost.setMaxTextureDimension(1024)
        assertEquals(1024, standardHost.textures.maxDimension)
        assertEquals(1024, standardHost.maxTextureDimension.value)
    }

    @Test
    fun `DeviceCapabilityProbe probe avoids EGL probe by default on cold startup`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val shadowAm = shadowOf(am)
        val shadowPm = shadowOf(context.packageManager)

        shadowAm.setIsLowRamDevice(false)
        shadowAm.setMemoryClass(512)
        shadowAm.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 12L * DeviceTierThresholds.BYTES_PER_GIB })
        shadowAm.setDeviceConfigurationInfo(ConfigurationInfo().apply { reqGlEsVersion = 0x00030002 })
        shadowPm.setSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, true)

        val appPrefs = Prefs(context)
        try {
            // Cold cache: no persisted GPU renderer. Default probe(context) must keep allowEglProbe = false
            // and never populate cachedGpuRenderer via EGL on startup.
            appPrefs.cachedGpuRenderer = ""
            appPrefs.cachedGpuRendererFingerprint = ""
            RenderBackendProbe.resetGpuRendererCacheForTests()

            val coldProfile = DeviceCapabilityProbe.probe(context)
            assertEquals(3, coldProfile.glesMajor)
            assertEquals(2, coldProfile.glesMinor)
            assertFalse(coldProfile.vulkanDriverDenylisted)
            assertEquals("", appPrefs.cachedGpuRenderer)

            // Warm cache: when a denylisted GPU renderer is already cached for this Build.FINGERPRINT,
            // probe(context) still reads it without touching EGL.
            appPrefs.cachedGpuRenderer = "PowerVR Rogue GE8320"
            appPrefs.cachedGpuRendererFingerprint = Build.FINGERPRINT.orEmpty().trim()
            RenderBackendProbe.resetGpuRendererCacheForTests()

            val warmProfile = DeviceCapabilityProbe.probe(context)
            assertTrue(warmProfile.vulkanDriverDenylisted)
        } finally {
            appPrefs.cachedGpuRenderer = ""
            appPrefs.cachedGpuRendererFingerprint = ""
            RenderBackendProbe.resetGpuRendererCacheForTests()
        }
    }
}
