package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Texture
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import sun.misc.Unsafe
import java.util.UUID

/**
 * Pure-Kotlin JVM unit tests for [MultiRegionTerrainCoordinator] verifying control fan-out,
 * lazy neighbor state replay, Developer Mode visibility isolation, retired material reclamation,
 * and neighbor lifecycle pruning without loading Filament JNI.
 */
class MultiRegionTerrainCoordinatorTest {

    private data class TriplanarCall(
        val enabled: Boolean,
        val fadeStartMeters: Float,
        val fadeEndMeters: Float,
    )

    private data class DeviceTierCall(
        val tier: DeviceTier,
        val maxTextureDimension: Int,
    )

    private data class CausticsCall(
        val strength: Float,
        val timeSeconds: Float,
        val colorR: Float,
        val colorG: Float,
        val colorB: Float,
        val frozen: Boolean,
    )

    private class FakeTerrainTarget(
        val label: String,
        val activeTextures: MutableSet<UUID> = LinkedHashSet(),
        var materialHandle: Long = 0L,
    ) : FilamentTerrainControlTarget {
        var visible: Boolean = true
            private set
        val visibilityHistory = ArrayList<Boolean>()
        var rebindDetailSamplersCalls: Int = 0
            private set
        val triplanarHistory = ArrayList<TriplanarCall>()
        val deviceTierHistory = ArrayList<DeviceTierCall>()
        var replaceLitMaterialCalls: Int = 0
            private set
        var resetPbrCachesCalls: Int = 0
            private set
        val trimTierHistory = ArrayList<MemoryTrimTier>()
        val trimAggressiveHistory = ArrayList<Boolean>()
        val causticsHistory = ArrayList<CausticsCall>()
        var collectTexturesCalls: Int = 0
            private set
        var collectMaterialInstancesCalls: Int = 0
            private set
        var destroyDeferredCalls: Int = 0
            private set
        var destroyCalls: Int = 0
            private set

        override fun setVisible(show: Boolean) {
            visible = show
            val _ = visibilityHistory.add(show)
        }

        override fun rebindDetailSamplers() {
            rebindDetailSamplersCalls++
        }

        override fun setTriplanarEnabled(
            enabled: Boolean,
            fadeStartMeters: Float,
            fadeEndMeters: Float,
        ) {
            val _ = triplanarHistory.add(TriplanarCall(enabled, fadeStartMeters, fadeEndMeters))
        }

        override fun updateDeviceTier(tier: DeviceTier) {
            updateDeviceTier(tier, TERRAIN_PBR_ARRAY_DIMENSION)
        }

        override fun updateDeviceTier(tier: DeviceTier, maxTextureDimension: Int) {
            val _ = deviceTierHistory.add(DeviceTierCall(tier, maxTextureDimension))
        }

        override fun replaceLitMaterial() {
            replaceLitMaterialCalls++
            materialHandle += 1000L
        }

        override fun resetPbrCaches() {
            resetPbrCachesCalls++
        }

        override fun trimMemory(tier: MemoryTrimTier) {
            val _ = trimTierHistory.add(tier)
        }

        override fun trimMemory(aggressive: Boolean) {
            val _ = trimAggressiveHistory.add(aggressive)
        }

        override fun updateUnderwaterCaustics(
            strength: Float,
            timeSeconds: Float,
            colorR: Float,
            colorG: Float,
            colorB: Float,
            frozen: Boolean,
        ) {
            val _ = causticsHistory.add(CausticsCall(strength, timeSeconds, colorR, colorG, colorB, frozen))
        }

        override fun collectActiveTextures(out: MutableSet<UUID>) {
            collectTexturesCalls++
            val _ = out.addAll(activeTextures)
        }

        override fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
            collectMaterialInstancesCalls++
            if (materialHandle != 0L) {
                val _ = out.add(materialHandle)
            }
        }

        override fun destroyDeferred() {
            destroyDeferredCalls++
        }

        override fun destroy() {
            destroyCalls++
        }
    }

    private fun allocateRenderableManagerStub(): RenderableManager {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null) as Unsafe
        return unsafe.allocateInstance(RenderableManager::class.java) as RenderableManager
    }

    @Test(timeout = 15_000L)
    fun fansOutAllRuntimeControlsToRootAndEveryActiveNeighbor() {
        val rootTex = UUID(0L, 1L)
        val n1Tex = UUID(0L, 2L)
        val n2Tex = UUID(0L, 3L)
        val root = FakeTerrainTarget("root", activeTextures = linkedSetOf(rootTex), materialHandle = 101L)
        val coordinator = MultiRegionTerrainCoordinator(root)
        val neighbor1 = coordinator.getOrCreateNeighbor(10L) {
            FakeTerrainTarget("n1", activeTextures = linkedSetOf(n1Tex), materialHandle = 201L)
        }
        val neighbor2 = coordinator.getOrCreateNeighbor(20L) {
            FakeTerrainTarget("n2", activeTextures = linkedSetOf(n2Tex), materialHandle = 301L)
        }
        val allTargets = listOf(root, neighbor1, neighbor2)

        // 1. Anisotropy sampler rebind.
        coordinator.rebindDetailSamplers()
        for (t in allTargets) {
            assertEquals("rebindDetailSamplers on ${t.label}", 1, t.rebindDetailSamplersCalls)
        }

        // 2. Triplanar cliff projection and fade distances.
        coordinator.setTriplanarEnabled(enabled = true, fadeStartMeters = 48f, fadeEndMeters = 112f)
        for (t in allTargets) {
            assertEquals(
                "setTriplanarEnabled on ${t.label}",
                TriplanarCall(enabled = true, fadeStartMeters = 48f, fadeEndMeters = 112f),
                t.triplanarHistory.last(),
            )
        }

        // 3. Device tier + texture dimension update and lit material replacement.
        val rm = allocateRenderableManagerStub()
        val beforeSwapHandles = HashSet<Long>()
        coordinator.collectActiveMaterialInstances(beforeSwapHandles, rm)
        assertEquals(setOf(101L, 201L, 301L), beforeSwapHandles)

        coordinator.updateDeviceTier(DeviceTier.CONSTRAINED, 256)
        coordinator.replaceLitMaterial()
        for (t in allTargets) {
            assertEquals(
                "updateDeviceTier on ${t.label}",
                listOf(DeviceTierCall(DeviceTier.CONSTRAINED, 256)),
                t.deviceTierHistory,
            )
            assertEquals("replaceLitMaterial on ${t.label}", 1, t.replaceLitMaterialCalls)
        }

        // After replaceLitMaterial, retired generation handles (101, 201, 301) are no longer pinned.
        val afterSwapHandles = HashSet<Long>()
        coordinator.collectActiveMaterialInstances(afterSwapHandles, rm)
        assertEquals(setOf(1101L, 1201L, 1301L), afterSwapHandles)
        assertFalse(101L in afterSwapHandles)
        assertFalse(201L in afterSwapHandles)
        assertFalse(301L in afterSwapHandles)

        // 4. Texture flush: resetPbrCaches + updateDeviceTier.
        coordinator.resetPbrCaches()
        coordinator.updateDeviceTier(DeviceTier.STANDARD, 512)
        for (t in allTargets) {
            assertEquals("resetPbrCaches on ${t.label}", 1, t.resetPbrCachesCalls)
            assertEquals(
                "second updateDeviceTier on ${t.label}",
                DeviceTierCall(DeviceTier.STANDARD, 512),
                t.deviceTierHistory.last(),
            )
        }

        // 5. Tiered and aggressive memory trims.
        coordinator.trimMemory(MemoryTrimTier.NORMAL)
        coordinator.trimMemory(aggressive = true)
        for (t in allTargets) {
            assertEquals("trimMemory(tier) on ${t.label}", listOf(MemoryTrimTier.NORMAL), t.trimTierHistory)
            assertEquals("trimMemory(aggressive) on ${t.label}", listOf(true), t.trimAggressiveHistory)
        }

        // 6. Underwater caustics.
        coordinator.updateUnderwaterCaustics(
            strength = 0.65f,
            timeSeconds = 12.5f,
            colorR = 0.2f,
            colorG = 0.7f,
            colorB = 0.9f,
            frozen = true,
        )
        for (t in allTargets) {
            assertEquals(
                "updateUnderwaterCaustics on ${t.label}",
                listOf(CausticsCall(0.65f, 12.5f, 0.2f, 0.7f, 0.9f, true)),
                t.causticsHistory,
            )
        }

        // 7. Active texture collection.
        val activeTextures = HashSet<UUID>()
        coordinator.collectActiveTextures(activeTextures)
        assertEquals(setOf(rootTex, n1Tex, n2Tex), activeTextures)
        for (t in allTargets) {
            assertEquals("collectActiveTextures on ${t.label}", 1, t.collectTexturesCalls)
        }
    }

    @Test(timeout = 15_000L)
    fun replaysCachedTriplanarAndNeighborVisibilityOnLazyNeighborCreation() {
        val root = FakeTerrainTarget("root")
        val coordinator = MultiRegionTerrainCoordinator(root)

        // Mutate state before any neighbor exists.
        coordinator.setTriplanarEnabled(enabled = true, fadeStartMeters = 32f, fadeEndMeters = 80f)
        coordinator.setVisibility(showRoot = true, showNeighbors = false)

        val neighbor1 = coordinator.getOrCreateNeighbor(100L) { FakeTerrainTarget("n1") }
        assertEquals(listOf(false), neighbor1.visibilityHistory)
        assertFalse(neighbor1.visible)
        assertEquals(
            listOf(TriplanarCall(enabled = true, fadeStartMeters = 32f, fadeEndMeters = 80f)),
            neighbor1.triplanarHistory,
        )

        // Subsequent lookup for the same handle returns the existing instance without recreating or re-applying.
        val sameNeighbor = coordinator.getOrCreateNeighbor(100L) {
            fail("Existing neighbor handle must not invoke factory again")
            FakeTerrainTarget("unexpected")
        }
        assertSame(neighbor1, sameNeighbor)
        assertEquals(1, neighbor1.visibilityHistory.size)
        assertEquals(1, neighbor1.triplanarHistory.size)

        // Update cached state, then lazily create a second neighbor.
        coordinator.setTriplanarEnabled(enabled = false, fadeStartMeters = 0f, fadeEndMeters = 0f)
        coordinator.setVisibility(showRoot = true, showNeighbors = true)

        val neighbor2 = coordinator.getOrCreateNeighbor(200L) { FakeTerrainTarget("n2") }
        assertTrue(neighbor2.visible)
        assertEquals(listOf(true), neighbor2.visibilityHistory)
        assertEquals(
            listOf(TriplanarCall(enabled = false, fadeStartMeters = 0f, fadeEndMeters = 0f)),
            neighbor2.triplanarHistory,
        )
    }

    @Test(timeout = 15_000L)
    fun preservesIndependentRootAndNeighborVisibilityForDeveloperIsolation() {
        val root = FakeTerrainTarget("root")
        val coordinator = MultiRegionTerrainCoordinator(root)
        val existingNeighbor = coordinator.getOrCreateNeighbor(1L) { FakeTerrainTarget("existing") }

        assertTrue(coordinator.rootVisible)
        assertTrue(coordinator.neighborsVisible)
        assertTrue(root.visible)
        assertTrue(existingNeighbor.visible)

        // Developer Mode object isolation: showTerrain = true, isolatedLocalId != null -> root visible, neighbors hidden.
        coordinator.setVisibility(showRoot = true, showNeighbors = false)
        assertTrue(coordinator.rootVisible)
        assertFalse(coordinator.neighborsVisible)
        assertTrue(root.visible)
        assertFalse(existingNeighbor.visible)

        // A neighbor created during isolation starts hidden while root stays visible.
        val lazyNeighbor = coordinator.getOrCreateNeighbor(2L) { FakeTerrainTarget("lazy") }
        assertTrue(root.visible)
        assertFalse(lazyNeighbor.visible)

        // Hiding terrain entirely hides both root and neighbors.
        coordinator.setVisibility(showRoot = false, showNeighbors = false)
        assertFalse(root.visible)
        assertFalse(existingNeighbor.visible)
        assertFalse(lazyNeighbor.visible)

        // Clearing isolation with showTerrain = true restores root and all neighbors.
        coordinator.setVisibility(showRoot = true, showNeighbors = true)
        assertTrue(root.visible)
        assertTrue(existingNeighbor.visible)
        assertTrue(lazyNeighbor.visible)
    }

    @Test(timeout = 15_000L)
    fun retainNeighborsAndTeardownLifecycleDestroyOnlyRemovedTargets() {
        val root = FakeTerrainTarget("root")
        val coordinator = MultiRegionTerrainCoordinator(root)
        val n1 = coordinator.getOrCreateNeighbor(1L) { FakeTerrainTarget("n1") }
        val n2 = coordinator.getOrCreateNeighbor(2L) { FakeTerrainTarget("n2") }
        val n3 = coordinator.getOrCreateNeighbor(3L) { FakeTerrainTarget("n3") }

        assertTrue(coordinator.hasNeighbors)
        assertEquals(3, coordinator.neighborCount)

        // Retain only handle 2L -> live-evicts 1L and 3L via destroyDeferred() (never immediate destroy()).
        coordinator.retainNeighbors(setOf(2L))
        assertEquals(1, coordinator.neighborCount)
        assertEquals(1, n1.destroyDeferredCalls)
        assertEquals(0, n1.destroyCalls)
        assertEquals(0, n2.destroyDeferredCalls)
        assertEquals(0, n2.destroyCalls)
        assertEquals(1, n3.destroyDeferredCalls)
        assertEquals(0, n3.destroyCalls)

        // Future broadcasts reach only root and retained neighbor 2L.
        coordinator.rebindDetailSamplers()
        assertEquals(1, root.rebindDetailSamplersCalls)
        assertEquals(0, n1.rebindDetailSamplersCalls)
        assertEquals(1, n2.rebindDetailSamplersCalls)
        assertEquals(0, n3.rebindDetailSamplersCalls)

        val visited = ArrayList<String>()
        coordinator.forEachNeighbor { val _ = visited.add(it.label) }
        assertEquals(listOf("n2"), visited)

        // destroyAllNeighbors live-evicts remaining neighbors via destroyDeferred() and leaves root intact.
        coordinator.destroyAllNeighbors()
        assertFalse(coordinator.hasNeighbors)
        assertEquals(0, root.destroyDeferredCalls)
        assertEquals(0, root.destroyCalls)
        assertEquals(1, n2.destroyDeferredCalls)
        assertEquals(0, n2.destroyCalls)

        // clearNeighborsCpuOnly drops references without calling destroyDeferred() or destroy().
        val n4 = coordinator.getOrCreateNeighbor(4L) { FakeTerrainTarget("n4") }
        coordinator.clearNeighborsCpuOnly()
        assertFalse(coordinator.hasNeighbors)
        assertEquals(0, n4.destroyDeferredCalls)
        assertEquals(0, n4.destroyCalls)

        // destroyAll (flushed full teardown) immediately destroys root and active neighbors without deferring.
        val n5 = coordinator.getOrCreateNeighbor(5L) { FakeTerrainTarget("n5") }
        coordinator.destroyAll()
        assertFalse(coordinator.hasNeighbors)
        assertEquals(0, root.destroyDeferredCalls)
        assertEquals(1, root.destroyCalls)
        assertEquals(0, n5.destroyDeferredCalls)
        assertEquals(1, n5.destroyCalls)
    }

    private fun unsafeInstance(): Unsafe {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        return field.get(null) as Unsafe
    }

    private fun setField(target: Any, name: String, value: Any?) {
        var clazz: Class<*>? = target.javaClass
        while (clazz != null) {
            val found = clazz.declaredFields.firstOrNull { it.name == name }
            if (found != null) {
                found.isAccessible = true
                found.set(target, value)
                return
            }
            clazz = clazz.superclass
        }
        throw NoSuchFieldException("Field '$name' not found on ${target.javaClass.name}")
    }

    private fun solidRgbaData(dim: Int): TextureData = TextureData(
        width = dim,
        height = dim,
        hasAlpha = false,
        levels = listOf(ByteArray(dim * dim * 4) { 0x7F }),
        pixelFormat = TexturePixelFormat.RGBA8,
        isTopDown = true,
    )

    private fun createSharedPbrResourcesStub(
        unsafe: Unsafe,
        dim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    ): SharedTerrainPbrResources {
        val stagingPool = createTerrainPbrStagingPool(DeviceTier.STANDARD)
        val sliceCache = TerrainPbrSliceCache(
            dim = dim,
            maxEntries = 8,
            dispatcher = Dispatchers.Unconfined,
            stagingPool = stagingPool,
        )
        return SharedTerrainPbrResources(
            formatProfile = TerrainPbrArrayFormatProfile.uncompressed(),
            stagingPool = stagingPool,
            sliceCache = sliceCache,
            defaultDetailArray = unsafe.allocateInstance(Texture::class.java) as Texture,
            defaultNormalArray = unsafe.allocateInstance(Texture::class.java) as Texture,
            defaultMrArray = unsafe.allocateInstance(Texture::class.java) as Texture,
            defaultEmissiveArray = unsafe.allocateInstance(Texture::class.java) as Texture,
        )
    }

    private fun createTerrainRendererStub(
        unsafe: Unsafe,
        shared: SharedTerrainPbrResources,
        ownsSharedResources: Boolean,
        tier: DeviceTier = DeviceTier.STANDARD,
        dim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    ): Pair<TerrainRenderer, TerrainPbrArrayUploader<Texture>> {
        val terrain = unsafe.allocateInstance(TerrainRenderer::class.java) as TerrainRenderer
        val uploader = TerrainPbrArrayUploader<Texture>(
            dim = dim,
            supportsRgba8Mipmaps = true,
            supportsSrgb8A8Mipmaps = true,
            stagingPool = shared.stagingPool,
            formatProfile = shared.formatProfile,
            createTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
            createSrgbTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
            generateMipmaps = {},
            destroyTexture = {},
        )
        val dummyEngine = unsafe.allocateInstance(Engine::class.java) as Engine
        val dummyMaterialInstance = unsafe.allocateInstance(MaterialInstance::class.java) as MaterialInstance
        setField(terrain, "chunkEntities", IntArray(TerrainChunkGrid.CHUNK_COUNT))
        setField(terrain, "chunkInScene", BooleanArray(TerrainChunkGrid.CHUNK_COUNT))
        setField(terrain, "chunkVisibilityBatch", EntityBatchBuffer(initialCapacity = TerrainChunkGrid.CHUNK_COUNT))
        setField(terrain, "pbrState", TerrainPbrLayerState())
        setField(terrain, "currentDeviceTier", tier)
        setField(terrain, "pbrArrayDimension", dim)
        setField(terrain, "ownsSharedResources", ownsSharedResources)
        setField(terrain, "sharedPbrResources", shared)
        setField(terrain, "pbrArrayFormatProfile", shared.formatProfile)
        setField(terrain, "pbrStagingPool", shared.stagingPool)
        setField(terrain, "sliceCache", shared.sliceCache)
        setField(terrain, "defaultDetailArray", shared.defaultDetailArray)
        setField(terrain, "defaultNormalArray", shared.defaultNormalArray)
        setField(terrain, "defaultMrArray", shared.defaultMrArray)
        setField(terrain, "defaultEmissiveArray", shared.defaultEmissiveArray)
        setField(terrain, "pbrArrayUploader", uploader)
        setField(
            terrain,
            "materialOwnership",
            TerrainMaterialOwnership(true, dummyMaterialInstance) { dummyMaterialInstance },
        )
        setField(terrain, "textureDestroyer", FilamentTextureDestroyer(engine = dummyEngine))
        setField(terrain, "secondaryTrimCooldown", TerrainSecondaryTrimCooldown())
        return terrain to uploader
    }

    @Test(timeout = 15_000L)
    fun destroyingNeighborLeavesSharedSliceCacheAndDefaultTexturesAlive() {
        val unsafe = unsafeInstance()
        val shared = createSharedPbrResourcesStub(unsafe, dim = 4)
        val (neighbor, _) = createTerrainRendererStub(
            unsafe = unsafe,
            shared = shared,
            ownsSharedResources = false,
            dim = 4,
        )
        val destroyedByNeighbor = ArrayList<Texture>()
        try {
            val beforeId = UUID(0L, 11L)
            val _ = shared.sliceCache.requestOrGet(beforeId) { solidRgbaData(4) }
            assertNotNull(shared.sliceCache.requestOrGet(beforeId, null))
            assertEquals(1, shared.sliceCache.readyCount)

            // Borrowing neighbor must skip destroying shared default textures and clearing sliceCache.
            neighbor.releaseOwnedPbrResources { destroyedByNeighbor += it }
            assertTrue("Borrowing neighbor must not destroy shared default textures", destroyedByNeighbor.isEmpty())
            assertEquals("Borrowing neighbor must not clear shared sliceCache", 1, shared.sliceCache.readyCount)

            // Shared sliceCache coroutine scope remains active for root and other neighbors.
            val afterNeighborDestroyId = UUID(0L, 12L)
            val _ = shared.sliceCache.requestOrGet(afterNeighborDestroyId) { solidRgbaData(4) }
            assertNotNull(
                "Shared sliceCache must continue serving requests after neighbor destroy",
                shared.sliceCache.requestOrGet(afterNeighborDestroyId, null),
            )
            assertEquals(2, shared.sliceCache.readyCount)

            // Standalone renderer owning its own resources destroys defaults and clears its sliceCache.
            val standaloneShared = createSharedPbrResourcesStub(unsafe, dim = 4)
            val (standalone, _) = createTerrainRendererStub(
                unsafe = unsafe,
                shared = standaloneShared,
                ownsSharedResources = true,
                dim = 4,
            )
            val destroyedByStandalone = ArrayList<Texture>()
            standalone.releaseOwnedPbrResources { destroyedByStandalone += it }
            assertEquals(4, destroyedByStandalone.size)
            val standaloneAfterId = UUID(0L, 13L)
            val _ = standaloneShared.sliceCache.requestOrGet(standaloneAfterId) { solidRgbaData(4) }
            assertNull(
                "Standalone sliceCache scope must be cancelled on destroy",
                standaloneShared.sliceCache.requestOrGet(standaloneAfterId, null),
            )

            // WorldRenderer teardown destroys shared resources after all renderers are destroyed.
            val destroyedByOwner = ArrayList<Texture>()
            shared.destroy { destroyedByOwner += it }
            assertEquals(
                setOf(
                    shared.defaultDetailArray,
                    shared.defaultNormalArray,
                    shared.defaultMrArray,
                    shared.defaultEmissiveArray,
                ),
                destroyedByOwner.toSet(),
            )
            assertEquals(0, shared.sliceCache.readyCount)
            val ownerAfterId = UUID(0L, 14L)
            val _ = shared.sliceCache.requestOrGet(ownerAfterId) { solidRgbaData(4) }
            assertNull(
                "Shared sliceCache scope must be cancelled when owner destroys SharedTerrainPbrResources",
                shared.sliceCache.requestOrGet(ownerAfterId, null),
            )
        } finally {
            shared.sliceCache.clear()
        }
    }

    @Test(timeout = 15_000L)
    fun updateDeviceTierReleasesMismatchedArraysOnRootAndEveryNeighborSharingSliceCache() {
        val unsafe = unsafeInstance()
        val shared = createSharedPbrResourcesStub(unsafe, dim = TERRAIN_PBR_ARRAY_DIMENSION)
        val (root, rootUploader) = createTerrainRendererStub(
            unsafe = unsafe,
            shared = shared,
            ownsSharedResources = false,
            tier = DeviceTier.STANDARD,
            dim = TERRAIN_PBR_ARRAY_DIMENSION,
        )
        val (neighbor1, n1Uploader) = createTerrainRendererStub(
            unsafe = unsafe,
            shared = shared,
            ownsSharedResources = false,
            tier = DeviceTier.STANDARD,
            dim = TERRAIN_PBR_ARRAY_DIMENSION,
        )
        val (neighbor2, n2Uploader) = createTerrainRendererStub(
            unsafe = unsafe,
            shared = shared,
            ownsSharedResources = false,
            tier = DeviceTier.STANDARD,
            dim = TERRAIN_PBR_ARRAY_DIMENSION,
        )

        val coordinator = MultiRegionTerrainCoordinator(root)
        val _ = coordinator.getOrCreateNeighbor(1L) { neighbor1 }
        val _ = coordinator.getOrCreateNeighbor(2L) { neighbor2 }

        try {
            val slice512 = ByteArray(TERRAIN_PBR_ARRAY_DIMENSION * TERRAIN_PBR_ARRAY_DIMENSION * 4)
            rootUploader.uploadDetailSlice(0, slice512)
            n1Uploader.uploadDetailSlice(0, slice512)
            n2Uploader.uploadDetailSlice(0, slice512)
            assertNotNull(rootUploader.detailArrayTex)
            assertNotNull(n1Uploader.detailArrayTex)
            assertNotNull(n2Uploader.detailArrayTex)

            // Downgrading STANDARD (512) -> CONSTRAINED (256) updates the shared sliceCache on root first;
            // every neighbor must still detect nextDim != pbrArrayDimension and release its 512x512 arrays.
            coordinator.updateDeviceTier(DeviceTier.CONSTRAINED, TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED)

            assertEquals(TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED, shared.sliceCache.currentDim)
            assertNull("Root must release 512x512 detail array on dimension downgrade", rootUploader.detailArrayTex)
            assertNull("Neighbor 1 must release 512x512 detail array even after root updated shared sliceCache", n1Uploader.detailArrayTex)
            assertNull("Neighbor 2 must release 512x512 detail array even after root updated shared sliceCache", n2Uploader.detailArrayTex)
            assertEquals(0L, root.estimatedGpuTextureBytes)
            assertEquals(0L, neighbor1.estimatedGpuTextureBytes)
            assertEquals(0L, neighbor2.estimatedGpuTextureBytes)
        } finally {
            shared.sliceCache.clear()
        }
    }
}
