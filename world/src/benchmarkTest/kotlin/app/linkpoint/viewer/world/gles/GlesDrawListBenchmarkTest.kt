package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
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
}
