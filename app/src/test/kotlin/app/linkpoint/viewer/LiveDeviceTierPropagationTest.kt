package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.awaitSharedRenderBackendProbe
import app.linkpoint.viewer.world.ActiveRenderEngineRegistry
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.PendingDeviceTierSignal
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class LiveDeviceTierPropagationTest {

    @Test
    fun `applyRenderMemoryBudget forwards texture cache byte caps to TextureFetcher`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_budget_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)

        host.applyRenderMemoryBudget(64)
        val expected = MemoryBudgetProfile.forAndroidContext(context = app, vramBudgetMb = 64)
        assertEquals(expected.textureDecodedCacheBytes, host.textures.maxDecodedCacheBytes)
        assertEquals(expected.textureMipCacheBytes, host.textures.maxMipCacheBytes)
        assertEquals(expected.textureStagedRawBytes, host.textures.maxStagedRawBytesLimit)
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification updates TextureFetcher and active renderer even with persisted max_texture_dimension`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_persisted_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        // Simulate a user who explicitly persisted a 1024px texture cap before weak GPU reclassification.
        prefs.maxTextureDimension = 1024
        assertTrue(prefs.hasPersistedKey("max_texture_dimension"))

        val host = ViewerHost(app, prefs)
        val engine = TierTrackingRenderEngine()
        host.registerActiveRenderEngine(engine)
        try {
            assertEquals(1024, host.textures.maxDimension)
            assertEquals(1024, host.textures.tierMaxDimension)

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            // Stored user preference is preserved, while effective TextureFetcher ceilings are clamped to 256.
            assertEquals(1024, prefs.maxTextureDimension)
            assertEquals(256, host.textures.tierMaxDimension)
            assertEquals(256, host.textures.maxDimension)
            assertEquals(256, host.maxTextureDimension.value)
            assertEquals(DeviceTier.CONSTRAINED, host.deviceTier)
            assertEquals(DeviceTier.CONSTRAINED, host.deviceTierState.value)

            // Active registered renderer receives both GPU texture cache invalidation and live tier update.
            assertEquals(listOf(true to false), engine.flushCalls)
            assertEquals(listOf(DeviceTier.CONSTRAINED), engine.tierUpdates)
        } finally {
            host.unregisterActiveRenderEngine(engine)
        }
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification updates all six fetchers and memoryBudgetProfile even with persisted vram_budget_mb`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_vram_persisted_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        prefs.vramBudgetMb = 512
        assertTrue(prefs.hasPersistedKey("vram_budget_mb"))

        val host = ViewerHost(app, prefs)
        assertEquals(DeviceTier.STANDARD, host.memoryBudgetProfile.deviceTier)
        assertEquals(AssetStreamingTier.STANDARD.meshMaxConcurrent, host.meshes.maxConcurrent)

        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

        // Persisted user preference is preserved, while runtime budget and all six non-texture fetchers scale down.
        assertEquals(512, prefs.vramBudgetMb)
        assertEquals(512, host.vramBudgetMb.value)
        assertEquals(DeviceTier.CONSTRAINED, host.memoryBudgetProfile.deviceTier)
        assertTrue(
            "Reclassified budget must shrink GPU geometry cache below 72 MiB",
            host.memoryBudgetProfile.totalGpuGeometryCacheBytes < 72L * 1024L * 1024L,
        )

        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxConcurrent, host.meshes.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxPriorityConcurrent, host.meshes.maxPriorityConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxDecodeConcurrent, host.meshes.maxDecodeConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxPriorityDecodeConcurrent, host.meshes.maxPriorityDecodeConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxResponseBytes, host.meshes.maxResponseBytes)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxInflatedBytes, host.meshes.maxInflatedBytes)

        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxConcurrent, host.sculpts.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxPriorityConcurrent, host.sculpts.maxPriorityConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxResponseBytes, host.sculpts.maxResponseBytes)
        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxSourcePixels, host.sculpts.maxSourcePixels)

        assertEquals(AssetStreamingTier.CONSTRAINED.materialMaxConcurrent, host.materials.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.materialMaxPriorityConcurrent, host.materials.maxPriorityConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.materialMaxResponseBytes, host.materials.maxResponseBytes)

        assertEquals(AssetStreamingTier.CONSTRAINED.legacyMaterialMaxConcurrent, host.legacyMaterials.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.legacyMaterialMaxBatchSize, host.legacyMaterials.maxBatchSize)
        assertEquals(AssetStreamingTier.CONSTRAINED.legacyMaterialMaxResponseBytes, host.legacyMaterials.maxResponseBytes)

        assertEquals(AssetStreamingTier.CONSTRAINED.animMaxConcurrent, host.animations.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.animMaxPriorityConcurrent, host.animations.maxPriorityConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.animMaxResponseBytes, host.animations.maxResponseBytes)

        assertEquals(AssetStreamingTier.CONSTRAINED.soundMaxConcurrent, host.sounds.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.soundMaxBytesPerSound, host.sounds.maxBytesPerSound)

        assertEquals(host.memoryBudgetProfile.legacyMaterialCacheEntries, host.legacyMaterials.maxEntries)
        assertEquals(host.memoryBudgetProfile.animCacheBytes, host.animations.maxCachedBytes)
        assertEquals(host.memoryBudgetProfile.soundRawCacheBytes, host.sounds.maxCacheBytes)
    }

    @Test
    fun `PendingDeviceTierSignal coalesces updates and ActiveRenderEngineRegistry dispatches updateDeviceTier`() {
        val signal = PendingDeviceTierSignal()
        assertFalse(signal.isPending)
        assertNull(signal.consume())

        signal.request(DeviceTier.STANDARD)
        signal.request(DeviceTier.CONSTRAINED)
        assertTrue(signal.isPending)
        assertEquals(DeviceTier.CONSTRAINED, signal.consume())
        assertFalse(signal.isPending)
        assertNull(signal.consume())

        val registry = ActiveRenderEngineRegistry()
        assertFalse(registry.dispatchUpdateDeviceTier(DeviceTier.CONSTRAINED))

        val engine = TierTrackingRenderEngine()
        registry.register(engine)
        assertTrue(registry.dispatchUpdateDeviceTier(DeviceTier.CONSTRAINED))
        assertEquals(listOf(DeviceTier.CONSTRAINED), engine.tierUpdates)

        registry.unregister(engine)
        assertFalse(registry.dispatchUpdateDeviceTier(DeviceTier.STANDARD))
    }

    @Test
    fun `awaitSharedRenderBackendProbe awaits completing probe job and falls back cleanly on bounded timeout`() = runBlocking {
        // 1. Completing job: awaits until finished and reuses the updated RenderBackendStatus.
        val statusFlow = MutableStateFlow(
            RenderBackendStatus(
                detectedGlesMajor = 3,
                detectedGlesMinor = 0,
                vulkanCapability = VulkanCapabilityInfo(gpuRenderer = ""),
            ),
        )
        val probeJob = launch(Dispatchers.Default) {
            delay(20L)
            statusFlow.value = RenderBackendStatus(
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                vulkanCapability = VulkanCapabilityInfo(
                    supported = true,
                    major = 1,
                    minor = 3,
                    gpuRenderer = "PowerVR Rogue GE8320",
                ),
            )
        }
        val (major, minor, capability) = awaitSharedRenderBackendProbe(
            probeJob = probeJob,
            statusProvider = { statusFlow.value },
            timeoutMs = 500L,
        )
        assertEquals(3, major)
        assertEquals(2, minor)
        assertEquals("PowerVR Rogue GE8320", capability.gpuRenderer)

        // 2. Stalled job: returns after bounded timeout with existing non-blocking status.
        val gate = CompletableDeferred<Unit>()
        val stalledJob = launch(Dispatchers.Default) {
            gate.await()
        }
        val fallbackStatus = RenderBackendStatus(
            detectedGlesMajor = 3,
            detectedGlesMinor = 1,
            vulkanCapability = VulkanCapabilityInfo(supported = false, gpuRenderer = ""),
        )
        try {
            val (fbMajor, fbMinor, fbCap) = awaitSharedRenderBackendProbe(
                probeJob = stalledJob,
                statusProvider = { fallbackStatus },
                timeoutMs = 30L,
            )
            assertEquals(3, fbMajor)
            assertEquals(1, fbMinor)
            assertEquals("", fbCap.gpuRenderer)
            assertTrue("Stalled job should still be active after bounded timeout", stalledJob.isActive)
        } finally {
            gate.complete(Unit)
            stalledJob.cancel()
        }
    }

    private class TierTrackingRenderEngine(
        backend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    ) : FakeWorldRenderEngine(backend) {
        val flushCalls = CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
        val tierUpdates = CopyOnWriteArrayList<DeviceTier>()

        override fun updateDeviceTier(tier: DeviceTier) {
            tierUpdates.add(tier)
        }

        override fun invalidateGpuCaches(
            flushTextures: Boolean,
            flushGeometry: Boolean,
            flushMedia: Boolean,
        ) {
            flushCalls.add(flushTextures to flushGeometry)
        }
    }
}
