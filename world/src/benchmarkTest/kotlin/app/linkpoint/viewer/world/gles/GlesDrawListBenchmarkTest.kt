package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.viewer.world.shared.RegionObjectKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Deterministic pure-JVM microbenchmarks for [GlesDrawListPlanner] and in-place draw-item
 * texture rebinding hot paths:
 * - [GlesDrawListPlanner.planDrawLists] opaque/transparent partitioning, sorting, and batching
 * - [GlesDrawListPlanner.planOpaqueInstanceBatchesInto] & [GlesDrawListPlanner.planShadowInstanceBatchesInto]
 * - [applyUploadedTexturesToDrawItems] & [rebindOrClearDrawItemsTexture] incremental texture rebinding
 */
class GlesDrawListBenchmarkTest {
    @Test
    fun benchmarkDrawListPlanningBatchingAndTextureRebind() {
        val itemCount = 600
        val textureIds = Array(48) { idx -> UUID(0x1100L + idx, 0x2200L + idx) }
        val normalIds = Array(16) { idx -> UUID(0x3300L + idx, 0x4400L + idx) }
        val mrIds = Array(16) { idx -> UUID(0x5500L + idx, 0x6600L + idx) }
        val bonePalette = FloatArray(16 * 32) { idx -> if (idx % 16 in intArrayOf(0, 5, 10, 15)) 1f else 0f }
        val identityModel = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            128f, 128f, 25f, 1f,
        )

        val baseItems = ArrayList<GlesDrawItem<Int>>(itemCount)
        for (i in 0 until itemCount) {
            val isTransparent = (i % 6) == 0
            val isRigged = !isTransparent && (i % 15) == 1
            val isFullbright = !isTransparent && !isRigged && (i % 10) == 2
            val isPbr = !isFullbright && (i % 3) == 0
            val isMasked = !isTransparent && (i % 8) == 3
            val meshHandle = 1 + (i % 20)
            val depthBand = i % 7
            val distSq = ((depthBand + 1) * (depthBand + 1) * 28f) + (i % 19) * 3.5f
            val texSlot = i % textureIds.size
            val glTexId = if ((i % 5) == 0) 1 else 100 + texSlot
            baseItems += GlesDrawItem(
                localId = 1_000L + i.toLong(),
                mesh = meshHandle,
                modelMatrix = identityModel,
                textureGlId = glTexId,
                colorR = 0.8f,
                colorG = 0.85f,
                colorB = 0.9f,
                colorA = if (isTransparent) 0.55f else 1f,
                alphaCutoff = if (isMasked) 0.5f else 0f,
                fullbright = isFullbright,
                isTransparent = isTransparent,
                isRigged = isRigged,
                boneMatrices = if (isRigged) bonePalette else null,
                boneCount = if (isRigged) 32 else 0,
                distSq = distSq,
                skeletonGroupKey = if (isRigged) (1L + (i % 4)) else 0L,
                isPbr = isPbr,
                metallic = if (isPbr) 0.25f else 0f,
                roughness = if (isPbr) 0.65f else 0.85f,
                normalTexGlId = if (isPbr && (i % 2) == 0) 300 + (i % normalIds.size) else 0,
                mrTexGlId = if (isPbr && (i % 3) == 0) 400 + (i % mrIds.size) else 0,
                hasNormalMap = isPbr && (i % 2) == 0,
                hasMrMap = isPbr && (i % 3) == 0,
                diffuseTextureId = textureIds[texSlot],
                normalTextureId = if (isPbr) normalIds[i % normalIds.size] else null,
                mrTextureId = if (isPbr) mrIds[i % mrIds.size] else null,
                diffuseAlphaPolicy = if (isTransparent) GlesDiffuseAlphaPolicy.FIXED else GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA,
            )
        }

        val initialBuckets = GlesDrawListPlanner.planDrawLists(baseItems)
        val sortedOpaque = initialBuckets.opaque
        assertTrue("Expected opaque items", sortedOpaque.size > 400)
        assertTrue("Expected transparent items", initialBuckets.transparent.size >= 80)
        assertTrue("Expected instanced opaque batches", initialBuckets.opaqueBatches.any { it.isInstanced })

        val opaqueScratch = GlesOpaqueBatchScratch<Int>()
        val shadowScratch = GlesShadowBatchScratch<Int>()
        val rebindItems = ArrayList(baseItems)
        val uploadedSet = HashSet<UUID>(16).apply {
            for (k in 0 until 12) {
                val _ = add(textureIds[k])
            }
            for (k in 0 until 4) {
                val _ = add(normalIds[k])
                val _ = add(mrIds[k])
            }
        }
        val bindingById = HashMap<UUID, GlesResolvedTextureBinding>(32).apply {
            for (k in 0 until 12) {
                put(
                    textureIds[k],
                    GlesResolvedTextureBinding(
                        glId = 500 + k,
                        isTopDown = (k and 1) == 0,
                        hasAlpha = false,
                        isFullyTransparent = false,
                        isSrgb = true,
                    ),
                )
            }
            for (k in 0 until 4) {
                put(normalIds[k], GlesResolvedTextureBinding(glId = 600 + k, isTopDown = true))
                put(mrIds[k], GlesResolvedTextureBinding(glId = 700 + k, isTopDown = false))
            }
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runPlanDrawListsBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val buckets = GlesDrawListPlanner.planDrawLists(baseItems)
                acc += buckets.opaque.size.toLong() +
                    buckets.transparent.size.toLong() +
                    buckets.opaqueBatches.size.toLong()
            }
            return acc
        }

        fun runScratchBatchingPass(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val opaqueBatches = GlesDrawListPlanner.planOpaqueInstanceBatchesInto(
                    opaqueItems = sortedOpaque,
                    scratch = opaqueScratch,
                )
                GlesDrawListPlanner.planShadowInstanceBatchesInto(
                    shadowCasters = sortedOpaque,
                    scratch = shadowScratch,
                )
                acc += opaqueBatches.size.toLong() + shadowScratch.batches.size.toLong()
            }
            return acc
        }

        fun runTextureRebindBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val toggle = (i and 1) == 0
                val res = applyUploadedTexturesToDrawItems(
                    items = rebindItems,
                    uploadedIds = uploadedSet,
                    whiteTextureId = 1,
                    resolveBinding = { id, _ ->
                        val base = bindingById[id]
                        if (base != null && !toggle) base.copy(glId = base.glId + 1000) else base
                    },
                )
                val rebound = rebindOrClearDrawItemsTexture(
                    items = rebindItems,
                    oldGlId = if (toggle) 500 else 1500,
                    replacementGlId = if (toggle) 2500 else 500,
                    whiteTextureId = 1,
                    replacementFlipY = toggle,
                    replacementIsSrgb = true,
                )
                acc += res.updatedCount.toLong() + if (rebound) 1L else 0L
            }
            return acc
        }

        // Warmup JIT
        repeat(15) {
            blackhole.consume(runPlanDrawListsBatch(iterations = 4))
            blackhole.consume(runScratchBatchingPass(iterations = 4))
            blackhole.consume(runTextureRebindBatch(iterations = 8))
        }

        val samples = 30
        val planSamplesNs = LongArray(samples)
        val batchScratchSamplesNs = LongArray(samples)
        val rebindSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val planAcc = runPlanDrawListsBatch(iterations = 10)
            planSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(planAcc)

            val t1 = System.nanoTime()
            val batchAcc = runScratchBatchingPass(iterations = 15)
            batchScratchSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(batchAcc)

            val t2 = System.nanoTime()
            val rebindAcc = runTextureRebindBatch(iterations = 30)
            rebindSamplesNs[s] = System.nanoTime() - t2
            blackhole.consume(rebindAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 3L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordAllocations(
            suite = "GlesDrawListBenchmarkTest",
            metric = "plan_draw_lists_600_items_alloc_bytes",
            sampleCount = samples,
            warmupPasses = 4,
            maxAllowedBytes = 220_000L,
        ) {
            blackhole.consume(runPlanDrawListsBatch(iterations = 1))
        }
        BenchmarkReporter.recordAllocations(
            suite = "GlesDrawListBenchmarkTest",
            metric = "plan_opaque_and_shadow_batches_into_600_items_alloc_bytes",
            sampleCount = samples,
            warmupPasses = 4,
            maxAllowedBytes = 210_000L,
        ) {
            blackhole.consume(runScratchBatchingPass(iterations = 1))
        }
        BenchmarkReporter.recordAllocations(
            suite = "GlesDrawListBenchmarkTest",
            metric = "rebind_uploaded_textures_600_items_alloc_bytes",
            sampleCount = samples,
            warmupPasses = 4,
            maxAllowedBytes = 85_000L,
        ) {
            blackhole.consume(runTextureRebindBatch(iterations = 1))
        }

        BenchmarkReporter.recordNanos(
            suite = "GlesDrawListBenchmarkTest",
            metric = "plan_draw_lists_600_items_10_frames",
            samplesNanos = planSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesDrawListBenchmarkTest",
            metric = "plan_opaque_and_shadow_batches_into_600_items_15_frames",
            samplesNanos = batchScratchSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesDrawListBenchmarkTest",
            metric = "rebind_uploaded_textures_600_items_30_passes",
            samplesNanos = rebindSamplesNs,
        )
    }

    @Test
    fun benchmarkMultiObjectBatchPatchingAndScratchSplicing() {
        val itemCount = 600
        val patchedObjectCount = 32
        val identityModel = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            128f, 128f, 25f, 1f,
        )
        val baseItems = ArrayList<GlesDrawItem<Int>>(itemCount)
        for (i in 0 until itemCount) {
            val isTransparent = (i % 6) == 0
            val isPbr = (i % 3) == 0
            val isMasked = !isTransparent && (i % 8) == 3
            val depthBand = i % 7
            val distSq = ((depthBand + 1) * (depthBand + 1) * 28f) + (i % 19) * 3.5f
            baseItems += GlesDrawItem(
                localId = 1_000L + i.toLong(),
                mesh = 1 + (i % 20),
                modelMatrix = identityModel,
                textureGlId = 100 + (i % 48),
                colorR = 0.8f,
                colorG = 0.85f,
                colorB = 0.9f,
                colorA = if (isTransparent) 0.55f else 1f,
                alphaCutoff = if (isMasked) 0.5f else 0f,
                isTransparent = isTransparent,
                distSq = distSq,
                isPbr = isPbr,
                metallic = if (isPbr) 0.25f else 0f,
                roughness = if (isPbr) 0.65f else 0.85f,
            )
        }

        val affectedKeys = LinkedHashSet<RegionObjectKey>(patchedObjectCount)
        val perObjectUpdatesA = ArrayList<Pair<RegionObjectKey, List<GlesDrawItem<Int>>>>(patchedObjectCount)
        val perObjectUpdatesB = ArrayList<Pair<RegionObjectKey, List<GlesDrawItem<Int>>>>(patchedObjectCount)
        val batchItemsA = ArrayList<GlesDrawItem<Int>>(patchedObjectCount)
        val batchItemsB = ArrayList<GlesDrawItem<Int>>(patchedObjectCount)
        for (k in 0 until patchedObjectCount) {
            val idx = k * (itemCount / patchedObjectCount)
            val base = baseItems[idx]
            val key = RegionObjectKey(0L, base.localId)
            val _ = affectedKeys.add(key)
            val itemA = base.copy(textureGlId = 600 + k)
            val itemB = base.copy(textureGlId = 700 + k)
            perObjectUpdatesA += key to listOf(itemA)
            perObjectUpdatesB += key to listOf(itemB)
            batchItemsA += itemA
            batchItemsB += itemB
        }

        val perObjectCache = RetainedGlesDrawCache<Int>()
        val batchCache = RetainedGlesDrawCache<Int>()
        val perObjectBuckets = perObjectCache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) { baseItems }
        val batchBuckets = batchCache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) { baseItems }

        // Verify exact equivalence between per-object and batched patching before timing.
        for ((key, items) in perObjectUpdatesA) {
            assertTrue(perObjectCache.replaceObjectItems(key, items))
        }
        assertTrue(batchCache.replaceObjectsBatch(affectedKeys, batchItemsA))
        assertEquals(perObjectBuckets.opaque, batchBuckets.opaque)
        assertEquals(perObjectBuckets.transmissive, batchBuckets.transmissive)
        assertEquals(perObjectBuckets.transparent, batchBuckets.transparent)
        assertEquals(perObjectBuckets.opaqueBatches, batchBuckets.opaqueBatches)

        val perObjectScratch = ArrayList(baseItems)
        val batchScratch = ArrayList(baseItems)
        val blackhole = BenchmarkBlackhole()

        fun runPerObjectCachePatch(iterations: Int): Long {
            var acc = 0L
            for (iter in 0 until iterations) {
                val updates = if ((iter and 1) == 0) perObjectUpdatesA else perObjectUpdatesB
                for (i in updates.indices) {
                    val (key, items) = updates[i]
                    val _ = perObjectCache.replaceObjectItems(key, items)
                }
                acc += perObjectBuckets.opaqueBatches.size.toLong()
            }
            return acc
        }

        fun runBatchCachePatch(iterations: Int): Long {
            var acc = 0L
            for (iter in 0 until iterations) {
                val items = if ((iter and 1) == 0) batchItemsA else batchItemsB
                val _ = batchCache.replaceObjectsBatch(affectedKeys, items)
                acc += batchBuckets.opaqueBatches.size.toLong()
            }
            return acc
        }

        fun runPerObjectScratchSplice(iterations: Int): Long {
            var acc = 0L
            for (iter in 0 until iterations) {
                val updates = if ((iter and 1) == 0) perObjectUpdatesA else perObjectUpdatesB
                for (i in updates.indices) {
                    val (key, items) = updates[i]
                    spliceObjectItemsInScratch(perObjectScratch, key, items)
                }
                acc += perObjectScratch.size.toLong()
            }
            return acc
        }

        fun runBatchScratchSplice(iterations: Int): Long {
            var acc = 0L
            for (iter in 0 until iterations) {
                val items = if ((iter and 1) == 0) batchItemsA else batchItemsB
                spliceObjectsBatchInScratch(batchScratch, affectedKeys, items)
                acc += batchScratch.size.toLong()
            }
            return acc
        }

        // Warmup JIT
        repeat(25) {
            blackhole.consume(runPerObjectCachePatch(iterations = 4))
            blackhole.consume(runBatchCachePatch(iterations = 4))
            blackhole.consume(runPerObjectScratchSplice(iterations = 10))
            blackhole.consume(runBatchScratchSplice(iterations = 10))
        }

        val samples = 30
        val perObjectPatchNs = LongArray(samples)
        val batchPatchNs = LongArray(samples)
        val perObjectSpliceNs = LongArray(samples)
        val batchSpliceNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            blackhole.consume(runPerObjectCachePatch(iterations = 4))
            perObjectPatchNs[s] = System.nanoTime() - t0

            val t1 = System.nanoTime()
            blackhole.consume(runBatchCachePatch(iterations = 4))
            batchPatchNs[s] = System.nanoTime() - t1

            val t2 = System.nanoTime()
            blackhole.consume(runPerObjectScratchSplice(iterations = 10))
            perObjectSpliceNs[s] = System.nanoTime() - t2

            val t3 = System.nanoTime()
            blackhole.consume(runBatchScratchSplice(iterations = 10))
            batchSpliceNs[s] = System.nanoTime() - t3
        }

        BenchmarkReporter.recordNanos(
            suite = "GlesDrawListBenchmarkTest",
            metric = "replace_object_items_per_object_32_of_600_4_frames",
            samplesNanos = perObjectPatchNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesDrawListBenchmarkTest",
            metric = "replace_objects_batch_32_of_600_4_frames",
            samplesNanos = batchPatchNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesDrawListBenchmarkTest",
            metric = "splice_object_items_per_object_32_of_600_10_passes",
            samplesNanos = perObjectSpliceNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesDrawListBenchmarkTest",
            metric = "splice_objects_batch_32_of_600_10_passes",
            samplesNanos = batchSpliceNs,
        )

        val medianPerObjectPatch = perObjectPatchNs.sorted()[samples / 2]
        val medianBatchPatch = batchPatchNs.sorted()[samples / 2]
        val medianPerObjectSplice = perObjectSpliceNs.sorted()[samples / 2]
        val medianBatchSplice = batchSpliceNs.sorted()[samples / 2]
        assertTrue(
            "Expected batch cache patch (${medianBatchPatch}ns) to be faster than per-object (${medianPerObjectPatch}ns)",
            medianBatchPatch < medianPerObjectPatch,
        )
        assertTrue(
            "Expected batch scratch splice (${medianBatchSplice}ns) to be faster than per-object (${medianPerObjectSplice}ns)",
            medianBatchSplice < medianPerObjectSplice,
        )
    }
}
