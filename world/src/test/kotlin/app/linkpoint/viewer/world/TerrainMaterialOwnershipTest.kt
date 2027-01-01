package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral unit tests for [TerrainMaterialOwnership] verifying that [TerrainRenderer]'s unlit
 * chunk material instance is dedicated and caller-owned rather than borrowed from [Materials]'s
 * evictable face cache, so aggressive cache trim/eviction during teleports never destroys it.
 */
class TerrainMaterialOwnershipTest {

    private class FakeMaterialInstance(val handle: Long, val label: String) {
        var destroyed: Boolean = false
    }

    @Test
    fun `lit mode aliases chunkInstance to litInstance and destroys it once`() {
        val lit = FakeMaterialInstance(handle = 100L, label = "terrain-lit")
        var unlitFactoryCalls = 0
        val ownership = TerrainMaterialOwnership(
            useLitMaterial = true,
            litInstance = lit,
            createUnlitInstance = {
                unlitFactoryCalls++
                FakeMaterialInstance(handle = 101L, label = "unexpected-unlit")
            },
        )

        assertSame("Lit mode must bind litInstance directly", lit, ownership.chunkInstance)
        assertFalse("Lit mode must not own a separate chunk instance", ownership.ownsDedicatedChunkInstance)
        assertEquals("Lit mode must not allocate an unlit instance", 0, unlitFactoryCalls)

        val unregisteredLit = mutableListOf<FakeMaterialInstance>()
        val unregisteredUnlit = mutableListOf<FakeMaterialInstance>()
        val destroyed = mutableListOf<FakeMaterialInstance>()

        ownership.destroy(
            unregisterLit = { unregisteredLit += it },
            unregisterUnlit = { unregisteredUnlit += it },
            destroyInstance = {
                assertFalse("MaterialInstance must not be double-destroyed", it.destroyed)
                it.destroyed = true
                destroyed += it
            },
        )

        assertEquals(listOf(lit), unregisteredLit)
        assertTrue("Lit mode must not unregister an unlit terrain instance", unregisteredUnlit.isEmpty())
        assertEquals(listOf(lit), destroyed)
        assertTrue(lit.destroyed)
    }

    @Test
    fun `unlit mode owns a dedicated instance independent of Materials face cache eviction and trim`() {
        val retiredFaceInstances = mutableListOf<FakeMaterialInstance>()
        val faceCache = BoundedMaterialCache<String, FakeMaterialInstance>(maxEntries = 4) { _, evicted ->
            retiredFaceInstances += evicted
        }

        // Populate Materials' evictable face cache with unrelated world face instances.
        val cachedFace1 = faceCache.getOrPut("face-1") { FakeMaterialInstance(handle = 201L, label = "face-1") }
        val cachedFace2 = faceCache.getOrPut("face-2") { FakeMaterialInstance(handle = 202L, label = "face-2") }

        val lit = FakeMaterialInstance(handle = 300L, label = "terrain-lit")
        val ownership = TerrainMaterialOwnership(
            useLitMaterial = false,
            litInstance = lit,
            createUnlitInstance = { FakeMaterialInstance(handle = 301L, label = "terrain-unlit-owned") },
        )

        assertNotSame("Unlit mode must allocate a dedicated chunk instance", lit, ownership.chunkInstance)
        assertTrue("Unlit mode must report owning a dedicated chunk instance", ownership.ownsDedicatedChunkInstance)
        assertEquals("Dedicated unlit terrain instance must not enter face cache", 2, faceCache.size)

        // Simulate aggressive teleport/trim cache eviction + retirement reclamation when terrain
        // chunks have been reset (activeNativeObjects is empty).
        faceCache.evictAll()
        val reclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retiredFaceInstances,
            activeNativeObjects = emptySet(),
            nativeObjectOf = { if (it.destroyed) 0L else it.handle },
            onDestroy = { mi ->
                mi.destroyed = true
                true
            },
        )

        assertEquals("All cached face instances should be reclaimed after aggressive trim", 2, reclaimed)
        assertTrue(cachedFace1.destroyed)
        assertTrue(cachedFace2.destroyed)
        assertFalse(
            "TerrainRenderer's dedicated unlit chunkMaterialInstance must survive face cache eviction and trim",
            ownership.chunkInstance.destroyed,
        )
        assertFalse("Lit terrain instance must survive face cache eviction and trim", ownership.litInstance.destroyed)

        // Finally, TerrainRenderer.destroy() must unregister and destroy both owned instances.
        val unregisteredLit = mutableListOf<FakeMaterialInstance>()
        val unregisteredUnlit = mutableListOf<FakeMaterialInstance>()
        val destroyed = mutableListOf<FakeMaterialInstance>()

        ownership.destroy(
            unregisterLit = { unregisteredLit += it },
            unregisterUnlit = { unregisteredUnlit += it },
            destroyInstance = {
                assertFalse("MaterialInstance must not be double-destroyed", it.destroyed)
                it.destroyed = true
                destroyed += it
            },
        )

        assertEquals(listOf(lit), unregisteredLit)
        assertEquals(listOf(ownership.chunkInstance), unregisteredUnlit)
        assertEquals(listOf(lit, ownership.chunkInstance), destroyed)
        assertTrue(lit.destroyed)
        assertTrue(ownership.chunkInstance.destroyed)
    }

    private class FakeTexture(val label: String) {
        var destroyCount: Int = 0
        val alive: Boolean get() = destroyCount == 0
    }

    @Test(timeout = 15_000L)
    fun `live eviction defers textures and materials and reclaims retired materials before textures drain`() {
        val litV1 = FakeMaterialInstance(handle = 401L, label = "terrain-lit-v1")
        val litV2 = FakeMaterialInstance(handle = 402L, label = "terrain-lit-v2")
        val unlit = FakeMaterialInstance(handle = 403L, label = "terrain-unlit")
        val ownership = TerrainMaterialOwnership(
            useLitMaterial = false,
            litInstance = litV1,
            createUnlitInstance = { unlit },
        )

        val retiredMaterials = mutableListOf<FakeMaterialInstance>()
        val events = mutableListOf<String>()

        // Simulate device-tier swap calling replaceLitMaterial() before live neighbor eviction.
        val previousLit = ownership.replaceLitInstance(litV2)
        assertSame(litV1, previousLit)
        retiredMaterials += previousLit

        val composition = FakeTexture("composition")
        val defaultDetail = FakeTexture("defaultDetail")
        val defaultNormal = FakeTexture("defaultNormal")
        val defaultMr = FakeTexture("defaultMr")
        val defaultEmissive = FakeTexture("defaultEmissive")

        var immediatePbrDestroyCalls = 0
        val dim = 4
        val sliceRgba = ByteArray(dim * dim * 4) { 0xFF.toByte() }
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 256, maxTotalRetainedBytes = 1024L)
        var nextTexIndex = 0
        val uploader = TerrainPbrArrayUploader(
            dim = dim,
            supportsRgba8Mipmaps = false,
            stagingPool = pool,
            createTexture = { _, _ -> FakeTexture("pbr-linear-${nextTexIndex++}") },
            createSrgbTexture = { _, _ -> FakeTexture("pbr-srgb-${nextTexIndex++}") },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
            generateMipmaps = {},
            destroyTexture = { tex ->
                immediatePbrDestroyCalls++
                tex.destroyCount++
                events += "immediate-tex:${tex.label}"
            },
        )
        uploader.uploadDetailSlice(0, sliceRgba)
        uploader.uploadNormalSlice(0, sliceRgba)
        uploader.uploadMrSlice(0, sliceRgba)
        uploader.uploadEmissiveSlice(0, sliceRgba)
        val pbrDetail = uploader.detailArrayTex!!
        val pbrNormal = uploader.normalArrayTex!!
        val pbrMr = uploader.mrArrayTex!!
        val pbrEmissive = uploader.emissiveArrayTex!!

        val destroyQueue = DeferredTextureDestroyQueue<FakeTexture>(
            frameDelay = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
            isAlive = { it.alive },
            destroy = { tex ->
                tex.destroyCount++
                events += "deferred-tex:${tex.label}"
            },
        )

        var chunksReset = false
        var cpuCachesCleared = false
        var immediateMaterialDestroyCalls = 0
        var immediateTextureDestroyCalls = 0

        teardownTerrainResources(
            deferGpuResources = true,
            compositionTexture = composition,
            defaultDetailArray = defaultDetail,
            defaultNormalArray = defaultNormal,
            defaultMrArray = defaultMr,
            defaultEmissiveArray = defaultEmissive,
            resetChunksAndBuffers = {
                chunksReset = true
                events += "chunks-reset"
            },
            retireMaterials = {
                ownership.retire(
                    retireLit = { mi ->
                        retiredMaterials += mi
                        events += "retire-lit:${mi.label}"
                    },
                    retireUnlit = { mi ->
                        retiredMaterials += mi
                        events += "retire-unlit:${mi.label}"
                    },
                )
            },
            destroyMaterialsImmediately = {
                immediateMaterialDestroyCalls++
            },
            destroyPbrArrays = { releaseTexture ->
                uploader.destroy(onDestroyTexture = releaseTexture)
            },
            retireTexture = { tex ->
                val _ = destroyQueue.enqueue(tex)
            },
            destroyTextureImmediately = {
                immediateTextureDestroyCalls++
            },
            clearCpuCaches = {
                cpuCachesCleared = true
            },
        )

        val allTextures = listOf(
            composition,
            pbrDetail,
            pbrNormal,
            pbrMr,
            pbrEmissive,
            defaultDetail,
            defaultNormal,
            defaultMr,
            defaultEmissive,
        )

        // Chunks and CPU caches clear immediately; zero immediate GPU material/texture destructions occur.
        assertTrue("Chunks must detach immediately during live eviction", chunksReset)
        assertTrue("CPU caches must clear during live eviction", cpuCachesCleared)
        assertEquals("Live eviction must not destroy materials immediately", 0, immediateMaterialDestroyCalls)
        assertEquals("Live eviction must not destroy textures immediately", 0, immediateTextureDestroyCalls)
        assertEquals("Live eviction must not invoke uploader's immediate destroyTexture", 0, immediatePbrDestroyCalls)
        assertEquals(allTextures.size, destroyQueue.pendingCount)
        for (tex in allTextures) {
            assertTrue("${tex.label} must remain alive immediately after live eviction", tex.alive)
            assertTrue("${tex.label} must be pending destroy", destroyQueue.isPendingDestroy(tex))
        }
        assertFalse(litV1.destroyed)
        assertFalse(litV2.destroyed)
        assertFalse(unlit.destroyed)

        // Post-frame 1: reclaim retired terrain instances BEFORE textureDestroyer drains.
        val reclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retiredMaterials,
            activeNativeObjects = emptySet(),
            nativeObjectOf = { if (it.destroyed) 0L else it.handle },
            onDestroy = { mi ->
                mi.destroyed = true
                events += "destroy-mi:${mi.label}"
                true
            },
        )
        assertEquals("All retired terrain instances (replaced lit + evicted lit + unlit) must reclaim", 3, reclaimed)
        assertTrue(litV1.destroyed)
        assertTrue(litV2.destroyed)
        assertTrue(unlit.destroyed)

        // Frames 1 and 2: textures still deferred.
        assertEquals(0, destroyQueue.onFrameCompleted())
        assertEquals(0, destroyQueue.onFrameCompleted())
        for (tex in allTextures) {
            assertTrue("${tex.label} must survive until frame 3", tex.alive)
        }

        // Frame 3: all 9 retired textures drain cleanly once.
        assertEquals(allTextures.size, destroyQueue.onFrameCompleted())
        assertEquals(0, destroyQueue.pendingCount)
        for (tex in allTextures) {
            assertEquals("${tex.label} must be destroyed exactly once", 1, tex.destroyCount)
        }

        // Verify all retired MaterialInstances were destroyed strictly BEFORE any texture was destroyed.
        val lastMaterialDestroyIdx = events.indexOfLast { it.startsWith("destroy-mi:") }
        val firstTextureDestroyIdx = events.indexOfFirst { it.startsWith("deferred-tex:") }
        assertTrue("Expected material destroys before texture destroys: $events", lastMaterialDestroyIdx in 0 until firstTextureDestroyIdx)
    }

    @Test(timeout = 15_000L)
    fun `flushed teardown destroys all terrain materials and textures immediately without double-destroy`() {
        val lit = FakeMaterialInstance(handle = 501L, label = "terrain-lit")
        val ownership = TerrainMaterialOwnership(
            useLitMaterial = true,
            litInstance = lit,
            createUnlitInstance = { FakeMaterialInstance(handle = 502L, label = "unused") },
        )
        val composition = FakeTexture("composition")
        val defaultDetail = FakeTexture("defaultDetail")
        val defaultNormal = FakeTexture("defaultNormal")
        val defaultMr = FakeTexture("defaultMr")
        val defaultEmissive = FakeTexture("defaultEmissive")

        val destroyQueue = DeferredTextureDestroyQueue<FakeTexture>(
            frameDelay = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
            isAlive = { it.alive },
            destroy = { it.destroyCount++ },
        )
        val dim = 4
        val sliceRgba = ByteArray(dim * dim * 4) { 0xFF.toByte() }
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 256, maxTotalRetainedBytes = 1024L)
        val uploader = TerrainPbrArrayUploader(
            dim = dim,
            supportsRgba8Mipmaps = false,
            stagingPool = pool,
            createTexture = { _, _ -> FakeTexture("pbr-detail") },
            createSrgbTexture = { _, _ -> FakeTexture("pbr-detail") },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
            generateMipmaps = {},
            destroyTexture = { tex -> val _ = destroyQueue.destroyImmediately(tex) },
        )
        uploader.uploadDetailSlice(0, sliceRgba)
        val pbrDetail = uploader.detailArrayTex!!

        var deferredMaterialRetires = 0
        var deferredTextureEnqueues = 0
        teardownTerrainResources(
            deferGpuResources = false,
            compositionTexture = composition,
            defaultDetailArray = defaultDetail,
            defaultNormalArray = defaultNormal,
            defaultMrArray = defaultMr,
            defaultEmissiveArray = defaultEmissive,
            resetChunksAndBuffers = {},
            retireMaterials = { deferredMaterialRetires++ },
            destroyMaterialsImmediately = {
                ownership.destroy(
                    unregisterLit = {},
                    unregisterUnlit = {},
                    destroyInstance = { mi ->
                        assertFalse("MaterialInstance must not be double-destroyed", mi.destroyed)
                        mi.destroyed = true
                    },
                )
            },
            destroyPbrArrays = { releaseTexture ->
                uploader.destroy(onDestroyTexture = releaseTexture)
            },
            retireTexture = { deferredTextureEnqueues++ },
            destroyTextureImmediately = { tex -> val _ = destroyQueue.destroyImmediately(tex) },
            clearCpuCaches = {},
        )

        assertEquals(0, deferredMaterialRetires)
        assertEquals(0, deferredTextureEnqueues)
        assertTrue(lit.destroyed)
        assertEquals(0, destroyQueue.pendingCount)
        // Calling flushAll() afterwards must not double-destroy anything.
        assertEquals(0, destroyQueue.flushAll())
        for (tex in listOf(composition, pbrDetail, defaultDetail, defaultNormal, defaultMr, defaultEmissive)) {
            assertEquals("${tex.label} must be destroyed exactly once", 1, tex.destroyCount)
        }
    }

    @Test(timeout = 15_000L)
    fun `live eviction of borrowing neighbor leaves shared default arrays alive`() {
        val composition = FakeTexture("composition")
        val defaultDetail = FakeTexture("shared-defaultDetail")
        val defaultNormal = FakeTexture("shared-defaultNormal")
        val defaultMr = FakeTexture("shared-defaultMr")
        val defaultEmissive = FakeTexture("shared-defaultEmissive")

        val destroyQueue = DeferredTextureDestroyQueue<FakeTexture>(
            frameDelay = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
            isAlive = { it.alive },
            destroy = { it.destroyCount++ },
        )
        val dim = 4
        val sliceRgba = ByteArray(dim * dim * 4) { 0xFF.toByte() }
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 256, maxTotalRetainedBytes = 1024L)
        val uploader = TerrainPbrArrayUploader(
            dim = dim,
            supportsRgba8Mipmaps = false,
            stagingPool = pool,
            createTexture = { _, _ -> FakeTexture("neighbor-pbr-detail") },
            createSrgbTexture = { _, _ -> FakeTexture("neighbor-pbr-detail") },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
            generateMipmaps = {},
            destroyTexture = { tex -> val _ = destroyQueue.destroyImmediately(tex) },
        )
        uploader.uploadDetailSlice(0, sliceRgba)
        val pbrDetail = uploader.detailArrayTex!!

        teardownTerrainResources(
            deferGpuResources = true,
            compositionTexture = composition,
            defaultDetailArray = defaultDetail,
            defaultNormalArray = defaultNormal,
            defaultMrArray = defaultMr,
            defaultEmissiveArray = defaultEmissive,
            resetChunksAndBuffers = {},
            retireMaterials = {},
            destroyMaterialsImmediately = {},
            destroyPbrArrays = { releaseTexture ->
                uploader.destroy(onDestroyTexture = releaseTexture)
            },
            retireTexture = { tex -> val _ = destroyQueue.enqueue(tex) },
            destroyTextureImmediately = { tex -> val _ = destroyQueue.destroyImmediately(tex) },
            clearCpuCaches = {},
            ownsDefaultArrays = false,
        )

        // Only per-region textures (composition + pbrDetail) are queued; shared default arrays stay untouched.
        assertEquals(2, destroyQueue.pendingCount)
        assertTrue(destroyQueue.isPendingDestroy(composition))
        assertTrue(destroyQueue.isPendingDestroy(pbrDetail))
        for (sharedDefault in listOf(defaultDetail, defaultNormal, defaultMr, defaultEmissive)) {
            assertFalse(
                "${sharedDefault.label} must not be queued for destruction by a borrowing neighbor",
                destroyQueue.isPendingDestroy(sharedDefault),
            )
        }

        // Draining the deferred queue destroys per-region textures and leaves shared defaults alive.
        assertEquals(0, destroyQueue.onFrameCompleted())
        assertEquals(0, destroyQueue.onFrameCompleted())
        assertEquals(2, destroyQueue.onFrameCompleted())
        assertEquals(1, composition.destroyCount)
        assertEquals(1, pbrDetail.destroyCount)
        for (sharedDefault in listOf(defaultDetail, defaultNormal, defaultMr, defaultEmissive)) {
            assertTrue("${sharedDefault.label} must remain alive after neighbor eviction", sharedDefault.alive)
            assertEquals(0, sharedDefault.destroyCount)
        }
    }
}
