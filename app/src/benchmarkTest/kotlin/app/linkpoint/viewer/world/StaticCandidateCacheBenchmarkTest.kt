package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Opt-in JVM microbenchmark over 1,000 static objects x 4 faces comparing uncached static-candidate
 * preparation and unconditional reused-batch transform recomputation against cached preparation
 * and unchanged-batch transform skipping.
 * Run explicitly via `./gradlew :app:benchmarkTest`.
 */
class StaticCandidateCacheBenchmarkTest {

    private data class MockPreparedCandidate(
        val matSig: Int,
        val shaderPaths: Array<String>,
        val referencedTextures: Set<UUID>,
    )

    @Test
    fun benchmarkThousandStaticObjectsSteadyStateAndSingleUpdate() {
        val objectCount = 1_000
        val facesPerObject = 4
        val iterations = 100
        val textures = Array(objectCount * facesPerObject) { idx -> UUID(0x57A71CL, idx.toLong() + 1L) }
        val fingerprints = Array(objectCount) { idx ->
            StaticCandidateInputFingerprint(
                sig = 20_000 + idx,
                meshLod = "high",
                castShadows = true,
                targetDim = 512,
                allowSecondaryMaps = true,
                secondaryTargetMaxDimension = 256,
                allowLitBlend = true,
                allowTwoPassBlend = true,
                pbrMaterialVersion = 1L,
                legacyMaterialVersion = 1L,
            )
        }
        val posX = FloatArray(objectCount) { (it % 64) * 2.5f }
        val posY = FloatArray(objectCount) { (it / 64) * 2.5f }
        val posZ = FloatArray(objectCount) { 25f }

        val storedInputs = FloatArray(objectCount * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE)
        val storedTransforms = FloatArray(objectCount * 16)
        val scratchTransforms = FloatArray(objectCount * 16)
        val scratchTx = FloatArray(16)
        for (i in 0 until objectCount) {
            StaticInstancingPolicy.writeTransformInputs(
                storedInputs, i, posX[i], posY[i], posZ[i], 0f, 0f, 0f, 1f, 1f, 1f, 1f,
            )
            Geometry.transform(posX[i], posY[i], posZ[i], 0f, 0f, 0f, 1f, 1f, 1f, 1f, out = scratchTx)
            System.arraycopy(scratchTx, 0, storedTransforms, i * 16, 16)
        }

        fun prepareUncached(objIdx: Int): MockPreparedCandidate {
            val shaderPaths = Array(facesPerObject) { "prim_lit" }
            val refTex = HashSet<UUID>(facesPerObject)
            var matSig = facesPerObject
            val texBase = objIdx * facesPerObject
            for (f in 0 until facesPerObject) {
                val tex = textures[texBase + f]
                val _ = refTex.add(tex)
                matSig = matSig * 31 + tex.hashCode()
                matSig = matSig * 31 + shaderPaths[f].hashCode()
            }
            return MockPreparedCandidate(matSig, shaderPaths, refTex)
        }

        // Prime cache for steady-state measurement.
        val cache = PreparedStaticCandidateCache<MockPreparedCandidate>()
        for (i in 0 until objectCount) {
            val prepared = prepareUncached(i)
            cache.put(
                localId = i.toLong() + 1L,
                value = prepared,
                fingerprint = fingerprints[i],
                referencedTextures = prepared.referencedTextures,
                hasPreviewMip = false,
                hasUnresolvedPbrMaterial = false,
                hasUnresolvedLegacyMaterial = false,
            )
        }

        // Baseline (before): unconditionally prepare all 1,000 objects and recompute/diff all 1,000 transforms.
        var baselinePreparations = 0
        var baselineTransforms = 0
        var baselineChecksum = 0
        val baselineSamplesNs = LongArray(iterations)
        val baselineStartNs = System.nanoTime()
        repeat(iterations) { iter ->
            val iterStart = System.nanoTime()
            for (i in 0 until objectCount) {
                val prepared = prepareUncached(i)
                baselinePreparations++
                baselineChecksum = baselineChecksum xor prepared.matSig
            }
            for (i in 0 until objectCount) {
                Geometry.transform(posX[i], posY[i], posZ[i], 0f, 0f, 0f, 1f, 1f, 1f, 1f, out = scratchTx)
                System.arraycopy(scratchTx, 0, scratchTransforms, i * 16, 16)
                baselineTransforms++
            }
            if (StaticInstancingPolicy.transformsDiffer(storedTransforms, scratchTransforms, objectCount * 16)) {
                baselineChecksum++
            }
            baselineSamplesNs[iter] = System.nanoTime() - iterStart
        }
        val baselineNs = System.nanoTime() - baselineStartNs

        // Optimized (after): cached static candidates + unchanged-batch transform skipping with 1 object mutated per sync.
        var optimizedPreparations = 0
        var optimizedTransforms = 0
        var optimizedChecksum = 0
        val optimizedSamplesNs = LongArray(iterations)
        val optimizedStartNs = System.nanoTime()
        repeat(iterations) { iter ->
            val iterStart = System.nanoTime()
            val mutatedIdx = iter % objectCount
            val _ = cache.markDirtyForTexture(textures[mutatedIdx * facesPerObject])
            for (i in 0 until objectCount) {
                val id = i.toLong() + 1L
                val cached = cache.getIfValid(id, fingerprints[i])
                val resolved = if (cached != null) {
                    cached
                } else {
                    val prepared = prepareUncached(i)
                    optimizedPreparations++
                    cache.put(
                        localId = id,
                        value = prepared,
                        fingerprint = fingerprints[i],
                        referencedTextures = prepared.referencedTextures,
                        hasPreviewMip = false,
                        hasUnresolvedPbrMaterial = false,
                        hasUnresolvedLegacyMaterial = false,
                    )
                    prepared
                }
                optimizedChecksum = optimizedChecksum xor resolved.matSig
            }
            var anyMoved = false
            for (i in 0 until objectCount) {
                if (!StaticInstancingPolicy.memberTransformInputMatches(
                        storedInputs, i, posX[i], posY[i], posZ[i], 0f, 0f, 0f, 1f, 1f, 1f, 1f,
                    )
                ) {
                    anyMoved = true
                    break
                }
            }
            if (StaticInstancingPolicy.shouldRecomputeReusedBatchTransforms(anyMoved, boundsDirty = false)) {
                for (i in 0 until objectCount) {
                    Geometry.transform(posX[i], posY[i], posZ[i], 0f, 0f, 0f, 1f, 1f, 1f, 1f, out = scratchTx)
                    System.arraycopy(scratchTx, 0, scratchTransforms, i * 16, 16)
                    optimizedTransforms++
                }
            }
            optimizedSamplesNs[iter] = System.nanoTime() - iterStart
        }
        val optimizedNs = System.nanoTime() - optimizedStartNs

        BenchmarkReporter.recordNanos(
            suite = "StaticCandidateCacheBenchmarkTest",
            metric = "optimized_sync_1000_objs",
            samplesNanos = optimizedSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "StaticCandidateCacheBenchmarkTest",
            metric = "baseline_sync_1000_objs",
            samplesNanos = baselineSamplesNs,
            unit = "ms",
        )

        assertEquals(baselineChecksum, optimizedChecksum)
        assertEquals(objectCount * iterations, baselinePreparations)
        assertEquals(iterations, optimizedPreparations)
        assertEquals(objectCount * iterations, baselineTransforms)
        assertEquals(0, optimizedTransforms)
        assertTrue("Expected optimized path to be faster than baseline", optimizedNs < baselineNs)
    }
}
