package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDiffuseTransmissionCache
import app.linkpoint.viewer.world.gles.GlesSplitClearcoatCache
import app.linkpoint.viewer.world.gles.GlesSplitSheenCache
import app.linkpoint.viewer.world.gles.GlesSplitSpecularCache
import app.linkpoint.viewer.world.gles.GlesSplitTransmissionThicknessCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.gles.evictGlesSplitMaterialCachesBySourceTextureId
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedDiffuseTransmissionResult
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitClearcoatPackCache
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.SplitSheenPackCache
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import com.google.android.filament.Box
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Deterministic JVM benchmarks for deferred draw-load telemetry refresh and GPU cache eviction
 * hot paths:
 * - [refreshVisibleDrawLoadIfCameraChanged] (steady-camera O(1) hit and moved-camera frustum rescan)
 * - [invalidatePackedPbrFaceState] across resident [Drawn] entries
 * - [evictGlesSplitMaterialCachesBySourceTextureId] across all 5 GPU + 5 CPU split-material caches
 * - [Drawn.forEachAppliedTextureId] across all 20 texture slots
 */
class WorldRendererTelemetryAndCacheEvictionBenchmarkTest {

    private companion object {
        const val SUITE = "WorldRendererTelemetryAndCacheEvictionBenchmarkTest"
        const val WARMUP_ITERS = 64
        const val SAMPLE_COUNT = 35
    }

    private fun deterministicUuid(seed: Long): UUID = UUID(0x1000_2000_3000_4000L xor (seed * 0x517C_C1B7_2722_0A95L), 0x8000_0000_0000_0000UL.toLong() xor seed)

    private fun unsafeInstance(): Unsafe {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        return field.get(null) as Unsafe
    }

    private class NoOpGlesTextureGlOps : GlesTextureGlOps {
        private var nextHandle = 100
        var deleteCount = 0

        override fun glGenTexture(): Int = nextHandle++

        override fun glDeleteTexture(glId: Int) {
            deleteCount++
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) = Unit

        override fun glTexParameteri(target: Int, pname: Int, param: Int) = Unit

        override fun glTexParameterf(target: Int, pname: Int, param: Float) = Unit

        override fun glPixelStorei(pname: Int, param: Int) = Unit

        override fun glTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer,
        ) = Unit

        override fun glCompressedTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            imageSize: Int,
            data: ByteBuffer,
        ) = Unit

        override fun glGenerateMipmap(target: Int) = Unit

        override fun glGetError(): Int = GLES20.GL_NO_ERROR
    }

    private fun buildSceneWithResidents(
        drawnCount: Int,
        staticCount: Int,
    ): Triple<SceneStore, List<Long>, List<Long>> {
        val scene = SceneStore()
        val drawnIds = ArrayList<Long>(drawnCount)
        val staticIds = ArrayList<Long>(staticCount)
        for (i in 0 until drawnCount) {
            val id = 1_000L + i
            val col = i % 32
            val row = i / 32
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = deterministicUuid(id),
                    position = Vec3((col - 16) * 4f, (row - 8) * 4f, 25f),
                    scale = Vec3(1.5f, 1.5f, 1.5f),
                ),
            )
            drawnIds += id
        }
        for (i in 0 until staticCount) {
            val id = 10_000L + i
            val col = i % 32
            val row = i / 32
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = deterministicUuid(id),
                    position = Vec3((col - 16) * 4f + 2f, (row - 8) * 4f + 2f, 26f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                ),
            )
            staticIds += id
        }
        return Triple(scene, drawnIds, staticIds)
    }

    private fun buildDrawnList(count: Int, facesPerDrawn: Int): List<Drawn> {
        val unsafe = unsafeInstance()
        val dummyScene = unsafe.allocateInstance(Scene::class.java) as Scene
        val dummyVb = unsafe.allocateInstance(VertexBuffer::class.java) as VertexBuffer
        val dummyIb = unsafe.allocateInstance(IndexBuffer::class.java) as IndexBuffer
        val sharedFaces = List(facesPerDrawn) { faceIdx ->
            GpuFace(
                vb = dummyVb,
                ib = dummyIb,
                indexCount = 36,
                bounds = Box(0f, 0f, 0f, 0.5f, 0.5f, 0.5f),
                faceIndex = faceIdx,
                vertexCount = 24,
            )
        }
        val apps = List(facesPerDrawn) { null }
        return List(count) { idx ->
            Drawn(
                entity = idx + 1,
                signature = idx,
                faces = sharedFaces,
                apps = apps,
                owner = dummyScene,
            ).also { drawn ->
                for (f in 0 until facesPerDrawn) {
                    val baseSeed = (idx * 64 + f * 32).toLong()
                    drawn.applied[f] = deterministicUuid(baseSeed + 1)
                    drawn.appliedNormal[f] = deterministicUuid(baseSeed + 2)
                    drawn.appliedLuminanceBump[f] = deterministicUuid(baseSeed + 3)
                    drawn.appliedMr[f] = deterministicUuid(baseSeed + 4)
                    drawn.appliedOcclusion[f] = deterministicUuid(baseSeed + 5)
                    drawn.appliedEmissive[f] = deterministicUuid(baseSeed + 6)
                    drawn.appliedSpecular[f] = deterministicUuid(baseSeed + 7)
                    drawn.appliedSpecularColor[f] = deterministicUuid(baseSeed + 8)
                    drawn.appliedClearcoat[f] = deterministicUuid(baseSeed + 9)
                    drawn.appliedClearcoatRoughness[f] = deterministicUuid(baseSeed + 10)
                    drawn.appliedClearcoatNormal[f] = deterministicUuid(baseSeed + 11)
                    drawn.appliedSheen[f] = deterministicUuid(baseSeed + 12)
                    drawn.appliedSheenRoughness[f] = deterministicUuid(baseSeed + 13)
                    drawn.appliedAnisotropy[f] = deterministicUuid(baseSeed + 14)
                    drawn.appliedIridescence[f] = deterministicUuid(baseSeed + 15)
                    drawn.appliedIridescenceThickness[f] = deterministicUuid(baseSeed + 16)
                    drawn.appliedDiffuseTransmission[f] = deterministicUuid(baseSeed + 17)
                    drawn.appliedDiffuseTransmissionColor[f] = deterministicUuid(baseSeed + 18)
                    drawn.appliedTransmission[f] = deterministicUuid(baseSeed + 19)
                    drawn.appliedThickness[f] = deterministicUuid(baseSeed + 20)
                }
            }
        }
    }

    private fun smallMipData(
        format: TexturePixelFormat,
        usage: TextureUsage,
        bytesPerPixel: Int,
    ): TextureData = TextureData(
        width = 4,
        height = 4,
        hasAlpha = bytesPerPixel == 4,
        levels = listOf(
            ByteArray(4 * 4 * bytesPerPixel) { 0x40 },
            ByteArray(2 * 2 * bytesPerPixel) { 0x40 },
            ByteArray(1 * 1 * bytesPerPixel) { 0x40 },
        ),
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = 4,
        pixelFormat = format,
        usage = usage,
        isTopDown = false,
    )

    @Test
    fun benchmarkRefreshVisibleDrawLoadSteadyCamera() {
        val (scene, drawnIds, staticIds) = buildSceneWithResidents(drawnCount = 512, staticCount = 512)
        val pose = CameraPose(
            eye = Vec3(0f, -20f, 25f),
            center = Vec3(0f, 10f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val culler = FrustumCuller.fromCamera(pose = pose, aspect = 16f / 9f, near = 0.25f, far = 128f)
        val visibleIds = HashSet<Long>(1024)
        var lastSignature = 0L
        var hasSnapshot = false
        var recomputeCount = 0

        val initial = refreshVisibleDrawLoadIfCameraChanged(
            pose = pose,
            fovDegrees = 60f,
            lastCameraSignature = lastSignature,
            hasVisibleCandidateSnapshot = hasSnapshot,
            scene = scene,
            drawnResidentIds = drawnIds,
            staticResidentIds = staticIds,
            culler = culler,
            outVisibleIds = visibleIds,
            onSignatureUpdated = { lastSignature = it },
            onSnapshotEstablished = { hasSnapshot = true },
            recomputeDrawnLoadMetrics = { recomputeCount++ },
        )
        assertTrue(initial)
        assertTrue(hasSnapshot)
        assertEquals(1, recomputeCount)

        val innerOps = 2_000
        var sink = 0L

        repeat(WARMUP_ITERS) {
            var hits = 0L
            for (i in 0 until innerOps) {
                val refreshed = refreshVisibleDrawLoadIfCameraChanged(
                    pose = pose,
                    fovDegrees = 60f,
                    lastCameraSignature = lastSignature,
                    hasVisibleCandidateSnapshot = hasSnapshot,
                    scene = scene,
                    drawnResidentIds = drawnIds,
                    staticResidentIds = staticIds,
                    culler = culler,
                    outVisibleIds = visibleIds,
                    onSignatureUpdated = { lastSignature = it },
                    onSnapshotEstablished = { hasSnapshot = true },
                    recomputeDrawnLoadMetrics = { recomputeCount++ },
                )
                if (!refreshed) hits++
            }
            sink += hits
        }

        assertEquals(1, recomputeCount)

        val samplesNanos = LongArray(SAMPLE_COUNT)
        for (s in 0 until SAMPLE_COUNT) {
            val start = System.nanoTime()
            var localSink = 0L
            for (i in 0 until innerOps) {
                val refreshed = refreshVisibleDrawLoadIfCameraChanged(
                    pose = pose,
                    fovDegrees = 60f,
                    lastCameraSignature = lastSignature,
                    hasVisibleCandidateSnapshot = hasSnapshot,
                    scene = scene,
                    drawnResidentIds = drawnIds,
                    staticResidentIds = staticIds,
                    culler = culler,
                    outVisibleIds = visibleIds,
                    onSignatureUpdated = { lastSignature = it },
                    onSnapshotEstablished = { hasSnapshot = true },
                    recomputeDrawnLoadMetrics = { recomputeCount++ },
                )
                if (!refreshed) localSink++
            }
            samplesNanos[s] = System.nanoTime() - start
            sink = sink xor localSink
        }

        assertEquals(1, recomputeCount)
        assertFalse(visibleIds.isEmpty())

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "refresh_visible_draw_load_steady_camera",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkRefreshVisibleDrawLoadMovedCamera() {
        val (scene, drawnIds, staticIds) = buildSceneWithResidents(drawnCount = 512, staticCount = 512)
        val northPose = CameraPose(
            eye = Vec3(0f, -20f, 25f),
            center = Vec3(0f, 10f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val southPose = CameraPose(
            eye = Vec3(0f, 20f, 25f),
            center = Vec3(0f, -10f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val northCuller = FrustumCuller.fromCamera(pose = northPose, aspect = 16f / 9f, near = 0.25f, far = 128f)
        val southCuller = FrustumCuller.fromCamera(pose = southPose, aspect = 16f / 9f, near = 0.25f, far = 128f)
        val visibleIds = HashSet<Long>(1024)
        var lastSignature = 0L
        var hasSnapshot = false
        var recomputeCount = 0
        val batchSize = 8
        var sink = 0L

        repeat(WARMUP_ITERS) { iter ->
            val useNorth = (iter and 1) == 0
            val refreshed = refreshVisibleDrawLoadIfCameraChanged(
                pose = if (useNorth) northPose else southPose,
                fovDegrees = 60f,
                lastCameraSignature = lastSignature,
                hasVisibleCandidateSnapshot = hasSnapshot,
                scene = scene,
                drawnResidentIds = drawnIds,
                staticResidentIds = staticIds,
                culler = if (useNorth) northCuller else southCuller,
                outVisibleIds = visibleIds,
                onSignatureUpdated = { lastSignature = it },
                onSnapshotEstablished = { hasSnapshot = true },
                recomputeDrawnLoadMetrics = { recomputeCount++ },
            )
            sink += (if (refreshed) 1L else 0L) + visibleIds.size.toLong()
        }

        assertTrue(recomputeCount > 0)

        val samplesNanos = LongArray(SAMPLE_COUNT)
        for (s in 0 until SAMPLE_COUNT) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until batchSize) {
                val useNorth = ((s * batchSize + b) and 1) == 0
                val refreshed = refreshVisibleDrawLoadIfCameraChanged(
                    pose = if (useNorth) northPose else southPose,
                    fovDegrees = 60f,
                    lastCameraSignature = lastSignature,
                    hasVisibleCandidateSnapshot = hasSnapshot,
                    scene = scene,
                    drawnResidentIds = drawnIds,
                    staticResidentIds = staticIds,
                    culler = if (useNorth) northCuller else southCuller,
                    outVisibleIds = visibleIds,
                    onSignatureUpdated = { lastSignature = it },
                    onSnapshotEstablished = { hasSnapshot = true },
                    recomputeDrawnLoadMetrics = { recomputeCount++ },
                )
                localSink += (if (refreshed) 1L else 0L) + visibleIds.size.toLong()
            }
            samplesNanos[s] = (System.nanoTime() - start) / batchSize
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "refresh_visible_draw_load_moved_camera",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkInvalidatePackedPbrFaceState256Drawn() {
        val drawnEntries = buildDrawnList(count = 256, facesPerDrawn = 8)
        val innerOps = 64
        var sink = 0L

        fun runInnerBatch(batchIndex: Int): Long {
            var localSink = 0L
            for (op in 0 until innerOps) {
                if ((op and 3) == 0) {
                    for (d in drawnEntries) {
                        d.appliedSpecularPacked[0] = true
                        d.appliedSpecularPacked[4] = true
                        d.appliedSpecularChannelMask[0] = SpecularChannelMode.MASK_RGBA
                        d.appliedSpecularChannelMask[4] = SpecularChannelMode.MASK_RGBA
                        d.staticSingletonSynced = true
                    }
                }
                invalidatePackedPbrFaceState(
                    drawnEntries = drawnEntries,
                    packedFlags = { it.appliedSpecularPacked },
                    resetMasks = { d, i -> d.appliedSpecularChannelMask[i] = SpecularChannelMode.MASK_NONE },
                )
                localSink += if (drawnEntries[(batchIndex + op) and 255].staticSingletonSynced) 0L else 1L
            }
            return localSink
        }

        repeat(WARMUP_ITERS) { iter ->
            sink = sink xor runInnerBatch(iter)
        }

        assertFalse(drawnEntries[0].staticSingletonSynced)
        assertFalse(drawnEntries[0].appliedSpecularPacked[0])

        val samplesNanos = LongArray(SAMPLE_COUNT)
        for (s in 0 until SAMPLE_COUNT) {
            val start = System.nanoTime()
            val localSink = runInnerBatch(s)
            samplesNanos[s] = System.nanoTime() - start
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "invalidate_packed_pbr_face_state_256_drawn",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkEvictGlesSplitMaterialCachesBySourceTextureId() {
        val glOps = NoOpGlesTextureGlOps()
        val specGpu = GlesSplitSpecularCache(glOps = glOps, isEs3 = true, maxEntries = 256, maxBytes = 64L * 1024 * 1024)
        val ccGpu = GlesSplitClearcoatCache(glOps = glOps, isEs3 = true, maxEntries = 256, maxBytes = 64L * 1024 * 1024)
        val sheenGpu = GlesSplitSheenCache(glOps = glOps, isEs3 = true, maxEntries = 256, maxBytes = 64L * 1024 * 1024)
        val ttGpu = GlesSplitTransmissionThicknessCache(glOps = glOps, isEs3 = true, maxEntries = 256, maxBytes = 64L * 1024 * 1024)
        val dtGpu = GlesDiffuseTransmissionCache(glOps = glOps, isEs3 = true, maxEntries = 256, maxBytes = 64L * 1024 * 1024)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val specCpu = SplitSpecularPackCache(workerScope = scope, ownsScope = false, maxEntries = 256, maxBytes = 64L * 1024 * 1024)
            val ccCpu = SplitClearcoatPackCache(workerScope = scope, ownsScope = false, maxEntries = 256, maxBytes = 64L * 1024 * 1024)
            val sheenCpu = SplitSheenPackCache(workerScope = scope, ownsScope = false, maxEntries = 256, maxBytes = 64L * 1024 * 1024)
            val ttCpu = SplitTransmissionThicknessPackCache(workerScope = scope, ownsScope = false, maxEntries = 256, maxBytes = 64L * 1024 * 1024)
            val dtCpu = DiffuseTransmissionPackCache(workerScope = scope, ownsScope = false, maxEntries = 256, maxBytes = 64L * 1024 * 1024)

            val transform = TextureTransform()
            val rgbaMip = smallMipData(TexturePixelFormat.RGBA8, TextureUsage.SRGB_COLOR, 4)
            val rgMip = smallMipData(TexturePixelFormat.RG8, TextureUsage.LINEAR_DATA, 2)
            val specPayload = PackedSpecularResult(rgbaMip, false, transform, 84L)
            val ccPayload = PackedClearcoatResult(rgMip, false, transform, 42L)
            val sheenPayload = PackedSheenResult(rgbaMip, false, transform, 84L)
            val ttPayload = PackedTransmissionThicknessResult(rgMip, false, transform, 42L)
            val dtPayload = PackedDiffuseTransmissionResult(rgbaMip, false, transform, 84L)

            val residentCount = 64
            for (i in 0 until residentCount) {
                val idA = deterministicUuid(50_000L + i * 2L)
                val idB = deterministicUuid(50_001L + i * 2L)
                val _ = specGpu.getOrUpload(SplitSpecularKey(idA, transform, idB, transform, 4), specPayload, true)
                val _ = ccGpu.getOrUpload(SplitClearcoatKey(idA, transform, idB, transform, 4), ccPayload)
                val _ = sheenGpu.getOrUpload(SplitSheenKey(idA, transform, idB, transform, 4), sheenPayload, true)
                val _ = ttGpu.getOrUpload(SplitTransmissionThicknessKey(idA, transform, idB, transform, 4), ttPayload)
                val _ = dtGpu.getOrUpload(DiffuseTransmissionPackKey(idA, transform, idB, transform, 4), dtPayload, true)
                val _ = specCpu.put(SplitSpecularKey(idA, transform, idB, transform, 4), specPayload)
                val _ = ccCpu.put(SplitClearcoatKey(idA, transform, idB, transform, 4), ccPayload)
                val _ = sheenCpu.put(SplitSheenKey(idA, transform, idB, transform, 4), sheenPayload)
                val _ = ttCpu.put(SplitTransmissionThicknessKey(idA, transform, idB, transform, 4), ttPayload)
                val _ = dtCpu.put(DiffuseTransmissionPackKey(idA, transform, idB, transform, 4), dtPayload)
            }

            val targetId = deterministicUuid(999_001L)
            val partnerId = deterministicUuid(999_002L)
            val specTarget = SplitSpecularKey(targetId, transform, partnerId, transform, 4)
            val ccTarget = SplitClearcoatKey(targetId, transform, partnerId, transform, 4)
            val sheenTarget = SplitSheenKey(targetId, transform, partnerId, transform, 4)
            val ttTarget = SplitTransmissionThicknessKey(targetId, transform, partnerId, transform, 4)
            val dtTarget = DiffuseTransmissionPackKey(targetId, transform, partnerId, transform, 4)

            fun seedTarget() {
                val _ = specGpu.getOrUpload(specTarget, specPayload, true)
                val _ = ccGpu.getOrUpload(ccTarget, ccPayload)
                val _ = sheenGpu.getOrUpload(sheenTarget, sheenPayload, true)
                val _ = ttGpu.getOrUpload(ttTarget, ttPayload)
                val _ = dtGpu.getOrUpload(dtTarget, dtPayload, true)
                val _ = specCpu.put(specTarget, specPayload)
                val _ = ccCpu.put(ccTarget, ccPayload)
                val _ = sheenCpu.put(sheenTarget, sheenPayload)
                val _ = ttCpu.put(ttTarget, ttPayload)
                val _ = dtCpu.put(dtTarget, dtPayload)
            }

            val missIds = Array(16) { idx -> deterministicUuid(800_000L + idx) }
            val innerEvicts = 32
            var sink = 0L

            repeat(WARMUP_ITERS) {
                seedTarget()
                val evicted = evictGlesSplitMaterialCachesBySourceTextureId(
                    sourceId = targetId,
                    splitSpecularGpuCache = specGpu,
                    splitSpecularPackCache = specCpu,
                    splitClearcoatGpuCache = ccGpu,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCache = sheenGpu,
                    splitSheenPackCache = sheenCpu,
                    splitTransmissionThicknessGpuCache = ttGpu,
                    splitTransmissionThicknessPackCache = ttCpu,
                    diffuseTransmissionGpuCache = dtGpu,
                    diffuseTransmissionPackCache = dtCpu,
                )
                assertEquals(10, evicted)
                sink += evicted.toLong()
            }

            val samplesNanos = LongArray(SAMPLE_COUNT)
            for (s in 0 until SAMPLE_COUNT) {
                seedTarget()
                val start = System.nanoTime()
                var localSink = 0L
                localSink += evictGlesSplitMaterialCachesBySourceTextureId(
                    sourceId = targetId,
                    splitSpecularGpuCache = specGpu,
                    splitSpecularPackCache = specCpu,
                    splitClearcoatGpuCache = ccGpu,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCache = sheenGpu,
                    splitSheenPackCache = sheenCpu,
                    splitTransmissionThicknessGpuCache = ttGpu,
                    splitTransmissionThicknessPackCache = ttCpu,
                    diffuseTransmissionGpuCache = dtGpu,
                    diffuseTransmissionPackCache = dtCpu,
                ).toLong()
                for (m in 0 until innerEvicts) {
                    localSink += evictGlesSplitMaterialCachesBySourceTextureId(
                        sourceId = missIds[m and 15],
                        splitSpecularGpuCache = specGpu,
                        splitSpecularPackCache = specCpu,
                        splitClearcoatGpuCache = ccGpu,
                        splitClearcoatPackCache = ccCpu,
                        splitSheenGpuCache = sheenGpu,
                        splitSheenPackCache = sheenCpu,
                        splitTransmissionThicknessGpuCache = ttGpu,
                        splitTransmissionThicknessPackCache = ttCpu,
                        diffuseTransmissionGpuCache = dtGpu,
                        diffuseTransmissionPackCache = dtCpu,
                    ).toLong()
                }
                samplesNanos[s] = System.nanoTime() - start
                sink = sink xor localSink
            }

            assertTrue(glOps.deleteCount > 0)

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)

            BenchmarkReporter.recordNanos(
                suite = SUITE,
                metric = "evict_gles_split_material_caches_by_source_id",
                samplesNanos = samplesNanos,
                unit = "ms",
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun benchmarkDrawnForEachAppliedTextureId20Slots() {
        val drawnEntries = buildDrawnList(count = 128, facesPerDrawn = 8)
        val innerPasses = 32
        var sink = 0L

        var verifiedSlotCount = 0
        drawnEntries[0].forEachAppliedTextureId { verifiedSlotCount++ }
        assertEquals(8 * 20, verifiedSlotCount)

        repeat(WARMUP_ITERS) {
            var acc = 0L
            for (d in drawnEntries) {
                d.forEachAppliedTextureId { id ->
                    acc += id.leastSignificantBits
                }
            }
            sink = sink xor acc
        }

        val samplesNanos = LongArray(SAMPLE_COUNT)
        for (s in 0 until SAMPLE_COUNT) {
            val start = System.nanoTime()
            var localSink = 0L
            for (p in 0 until innerPasses) {
                for (d in drawnEntries) {
                    d.forEachAppliedTextureId { id ->
                        localSink += id.leastSignificantBits
                    }
                }
            }
            samplesNanos[s] = System.nanoTime() - start
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "drawn_for_each_applied_texture_id_20_slots",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }
}
