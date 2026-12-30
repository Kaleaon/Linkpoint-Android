package app.linkpoint.viewer.world

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.handleDressingRoomTrimEvent
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineDressingRoomTrimRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun viewerHostTrimMemoryDispatchesDressingRoomEventsWithoutOverwritingPrimaryEngine() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("dressing_room_trim_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.CONSTRAINED)
        val host = ViewerHost(app, prefs)

        val primaryEngineTrimTiers = ArrayList<MemoryTrimTier>()
        val primaryEngine = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = primaryEngineTrimTiers.add(tier)
            }
        }
        host.registerActiveRenderEngine(primaryEngine)

        val normalTrims = ArrayList<MemoryTrimTier>()
        var rendererDestroyed = false
        var force2DFallback = false

        val collectJob = launch {
            host.dressingRoomTrimEvent.drop(1).collect { event ->
                handleDressingRoomTrimEvent(
                    tier = event.tier,
                    onNormalTrim = { tier -> val _ = normalTrims.add(tier) },
                    onAggressiveTrim = {
                        rendererDestroyed = true
                        force2DFallback = true
                    },
                )
            }
        }
        // Yield once so collector starts observing before trimMemory signals fire.
        kotlinx.coroutines.yield()

        host.trimMemory(MemoryTrimTier.NORMAL)
        kotlinx.coroutines.yield()
        assertEquals(1L, host.dressingRoomTrimEvent.value.sequence)
        assertEquals(MemoryTrimTier.NORMAL, host.dressingRoomTrimEvent.value.tier)
        assertEquals(listOf(MemoryTrimTier.NORMAL), normalTrims)
        assertFalse(rendererDestroyed)
        assertFalse(force2DFallback)
        assertEquals(listOf(MemoryTrimTier.NORMAL), primaryEngineTrimTiers)

        host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        kotlinx.coroutines.yield()
        assertEquals(2L, host.dressingRoomTrimEvent.value.sequence)
        assertEquals(MemoryTrimTier.AGGRESSIVE, host.dressingRoomTrimEvent.value.tier)
        assertTrue("Aggressive trim must destroy 3D dressing room renderer", rendererDestroyed)
        assertTrue("Aggressive trim must enable 2D lookbook fallback", force2DFallback)
        assertEquals(listOf(MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE), primaryEngineTrimTiers)

        collectJob.cancel()
        host.unregisterActiveRenderEngine(primaryEngine)
    }

    @Test
    fun dressingRoomTrimCoordinatorExecuteGpuCacheFlushEvictsTexturesClearsDecodedAssetsAndSchedulesReload() {
        val textureCache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val texId = java.util.UUID.randomUUID()
        val texData = TextureData(
            width = 4,
            height = 4,
            hasAlpha = false,
            levels = listOf(ByteArray(4 * 4 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        textureCache.uploadMissing(
            keys = listOf(
                DressingRoomTextureKey(texId, TextureColorSpace.SRGB),
                DressingRoomTextureKey(texId, TextureColorSpace.LINEAR),
            ),
            decoded = mapOf(texId to texData),
            createTexture = { _, format ->
                if (format == Texture.InternalFormat.SRGB8_A8) "color-tex" else "linear-tex"
            },
        )
        val coordinator = DressingRoomTrimCoordinator(textureCache)

        var cancelCalls = 0
        var clearSceneCalls = 0
        var clearDecodedCalls = 0
        var trimMaterialsCalls = 0
        var reclaimCalls = 0
        var dirtyCalls = 0
        val events = ArrayList<String>()

        // Timeout on flushAndWait must not destroy GPU textures, while still clearing decoded assets and returning false.
        val timedOut = coordinator.executeGpuCacheFlush(
            flushTextures = true,
            flushGeometry = false,
            cancelAssetLoad = { cancelCalls++ },
            clearDrawnScene = { clearSceneCalls++ },
            flushAndWait = { false },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
            trimMaterials = { trimMaterialsCalls++ },
            reclaimRetiredMaterials = { reclaimCalls++ },
            clearDecodedAssets = { clearDecodedCalls++ },
            markSceneDirty = { dirtyCalls++ },
        )
        assertFalse("Flush timeout must return false so caller re-arms PendingGpuCacheFlushSignal", timedOut)
        assertEquals(1, cancelCalls)
        assertEquals(1, clearSceneCalls)
        assertEquals(1, clearDecodedCalls)
        assertEquals(1, dirtyCalls)
        assertTrue("GPU textures must not be destroyed on flushAndWait timeout", events.isEmpty())
        assertEquals("color-tex", textureCache.colorTexture(texId))

        // Successful flush unbinds before destroying textures, trims materials, clears decoded assets, and marks reload needed.
        val completed = coordinator.executeGpuCacheFlush(
            flushTextures = true,
            flushGeometry = true,
            cancelAssetLoad = { cancelCalls++ },
            clearDrawnScene = { clearSceneCalls++ },
            flushAndWait = { true },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
            trimMaterials = { trimMaterialsCalls++ },
            reclaimRetiredMaterials = { reclaimCalls++ },
            clearDecodedAssets = { clearDecodedCalls++ },
            markSceneDirty = { dirtyCalls++ },
        )
        assertTrue(completed)
        assertEquals(listOf("unbind:color-tex", "destroy:color-tex", "unbind:linear-tex", "destroy:linear-tex"), events)
        assertEquals(1, trimMaterialsCalls)
        assertEquals(1, reclaimCalls)
        assertEquals(2, clearDecodedCalls)
        assertTrue(coordinator.texturesEvictedByTrim)

        var reloadCalls = 0
        assertTrue(
            coordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = false,
                startAssetLoad = { reloadCalls++ },
            ),
        )
        assertEquals(1, reloadCalls)
        assertFalse(coordinator.texturesEvictedByTrim)
    }
}
