package app.linkpoint.viewer.world

import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.ParticleSprite
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.world.gles.CATEGORY_BEACON_HEIGHT_METERS
import app.linkpoint.viewer.world.gles.GlesParticleBatchPacker
import app.linkpoint.viewer.world.gles.GlesParticleDrawSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Pure-Kotlin JVM unit tests for [GlesParticleBatchPacker] covering single orphaned VBO uploads,
 * multi-batch offset draw ranges, beacon appending, zero-sprite frames, capacity clamping, and
 * 16-bit index buffer generation.
 */
class GlesParticleBatchPackerTest {
    private class RecordingDrawSink : GlesParticleDrawSink {
        val events = mutableListOf<String>()
        var orphanCalls = 0
        var lastOrphanCapacityBytes = 0
        var uploadCalls = 0
        var lastUploadOffsetBytes = -1
        var lastUploadSizeBytes = -1
        val particleDraws = mutableListOf<ParticleDraw>()
        val beaconDraws = mutableListOf<BeaconDraw>()

        data class ParticleDraw(
            val textureId: UUID,
            val emissive: Boolean,
            val indexCount: Int,
            val indexByteOffset: Int,
        )

        data class BeaconDraw(
            val indexCount: Int,
            val indexByteOffset: Int,
        )

        override fun orphanVbo(capacityBytes: Int) {
            orphanCalls++
            lastOrphanCapacityBytes = capacityBytes
            events += "orphan:$capacityBytes"
        }

        override fun uploadVbo(
            offsetBytes: Int,
            sizeBytes: Int,
            data: ByteBuffer,
        ) {
            uploadCalls++
            lastUploadOffsetBytes = offsetBytes
            lastUploadSizeBytes = sizeBytes
            events += "upload:$offsetBytes:$sizeBytes"
        }

        override fun drawParticleBatch(
            textureId: UUID,
            emissive: Boolean,
            indexCount: Int,
            indexByteOffset: Int,
        ) {
            particleDraws += ParticleDraw(textureId, emissive, indexCount, indexByteOffset)
            events += "particles:$textureId:$emissive:$indexCount:$indexByteOffset"
        }

        override fun drawBeacons(
            indexCount: Int,
            indexByteOffset: Int,
        ) {
            beaconDraws += BeaconDraw(indexCount, indexByteOffset)
            events += "beacons:$indexCount:$indexByteOffset"
        }
    }

    private fun sprite(
        x: Float,
        y: Float = 2f,
        z: Float = 3f,
        sizeX: Float = 2f,
        sizeY: Float = 4f,
        r: Float = 0.5f,
        g: Float = 0.6f,
        b: Float = 0.7f,
        a: Float = 0.8f,
    ): ParticleSprite = ParticleSprite(
        x = x,
        y = y,
        z = z,
        sizeX = sizeX,
        sizeY = sizeY,
        r = r,
        g = g,
        b = b,
        a = a,
    )

    private fun categoryBeacon(
        id: Long,
        category: BeaconCategory = BeaconCategory.SCRIPTED,
    ): CategoryBeacon = CategoryBeacon(
        localId = id,
        category = category,
        position = Vec3(id.toFloat(), 10f, 20f),
        distanceSq = id.toFloat() * id.toFloat(),
    )

    @Test
    fun defaultCapacityHoldsFullParticlesPlusAllBeaconsWithin16BitIndexLimit() {
        val packer = GlesParticleBatchPacker()

        assertEquals(1536, packer.maxParticles)
        assertEquals(1 + BeaconClassifier.DEFAULT_MAX_BEACONS, packer.maxBeacons)
        assertEquals(65, packer.maxBeacons)
        assertEquals(1601, packer.maxQuads)
        assertEquals(1601 * 4 * 36, packer.vertexBufferCapacityBytes)
        assertEquals(230_544, packer.vertexBufferCapacityBytes)
        assertEquals(1601 * 6 * 2, packer.indexBufferCapacityBytes)
        assertTrue(packer.maxQuads * GlesParticleBatchPacker.VERTICES_PER_QUAD <= 65_535)
    }

    @Test
    fun multiBatchSceneAndBeaconsPackIntoSingleOrphanedUploadWithNonOverlappingOffsets() {
        val packer = GlesParticleBatchPacker()
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        // 16 distinct (textureId, emissive) batches totaling 1,024 sprites + 1 world beacon + 64 category beacons.
        val batches = LinkedHashMap<Pair<UUID, Boolean>, List<ParticleSprite>>()
        val expectedKeys = mutableListOf<Pair<UUID, Boolean>>()
        for (b in 0 until 16) {
            val key = UUID(0L, b.toLong() + 1L) to (b % 2 == 1)
            expectedKeys += key
            batches[key] = List(64) { i -> sprite(x = (b * 100 + i).toFloat()) }
        }
        val worldBeacon = WorldBeacon(label = "Target", position = Vec3(50f, 60f, 70f))
        val categoryBeacons = List(BeaconClassifier.DEFAULT_MAX_BEACONS) { i ->
            categoryBeacon(id = i.toLong() + 1L, category = BeaconCategory.entries[i % BeaconCategory.entries.size])
        }

        val totalQuads =
            packer.packFrame(
                outBuffer = buffer,
                particleBatches = batches,
                beacon = worldBeacon,
                categoryBeacons = categoryBeacons,
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
            )

        assertEquals(1024 + 65, totalQuads)
        assertEquals(16, packer.particleBatchCount)
        assertEquals(1024, packer.beaconFirstQuad)
        assertEquals(65, packer.beaconQuadCount)
        assertEquals(totalQuads * GlesParticleBatchPacker.BYTES_PER_QUAD, buffer.remaining())

        val sink = RecordingDrawSink()
        packer.dispatch(buffer, sink)

        // Exactly 1 orphan and 1 upload at offset 0 (down from 17 glBufferSubData calls).
        assertEquals(1, sink.orphanCalls)
        assertEquals(packer.vertexBufferCapacityBytes, sink.lastOrphanCapacityBytes)
        assertEquals(1, sink.uploadCalls)
        assertEquals(0, sink.lastUploadOffsetBytes)
        assertEquals(totalQuads * GlesParticleBatchPacker.BYTES_PER_QUAD, sink.lastUploadSizeBytes)
        assertEquals("orphan:${packer.vertexBufferCapacityBytes}", sink.events[0])
        assertEquals("upload:0:${totalQuads * GlesParticleBatchPacker.BYTES_PER_QUAD}", sink.events[1])

        // 16 particle batches drawn in exact insertion order with non-overlapping byte offsets.
        assertEquals(16, sink.particleDraws.size)
        for (i in 0 until 16) {
            val expectedFirstQuad = i * 64
            val draw = sink.particleDraws[i]
            assertEquals(expectedKeys[i].first, draw.textureId)
            assertEquals(expectedKeys[i].second, draw.emissive)
            assertEquals(64 * 6, draw.indexCount)
            assertEquals(expectedFirstQuad * 6 * 2, draw.indexByteOffset)
        }

        // Single trailing beacon draw starting immediately after the last particle quad.
        assertEquals(1, sink.beaconDraws.size)
        assertEquals(65 * 6, sink.beaconDraws[0].indexCount)
        assertEquals(1024 * 6 * 2, sink.beaconDraws[0].indexByteOffset)
        assertTrue(sink.events.last().startsWith("beacons:"))
    }

    @Test
    fun zeroSpriteAndEmptyFramesEmitZeroGlCalls() {
        val packer = GlesParticleBatchPacker()
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        val sink = RecordingDrawSink()

        val emptyBatches = mapOf((UUID(0L, 1L) to false) to emptyList<ParticleSprite>())
        val totalQuads =
            packer.packFrame(
                outBuffer = buffer,
                particleBatches = emptyBatches,
                beacon = null,
                categoryBeacons = emptyList(),
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
            )

        assertEquals(0, totalQuads)
        assertEquals(0, buffer.remaining())
        assertEquals(0, packer.particleBatchCount)
        assertEquals(0, packer.beaconQuadCount)

        packer.dispatch(buffer, sink)
        assertEquals(0, sink.orphanCalls)
        assertEquals(0, sink.uploadCalls)
        assertTrue(sink.particleDraws.isEmpty())
        assertTrue(sink.beaconDraws.isEmpty())
    }

    @Test
    fun fullBudgetAndExcessBeaconsClampSafelyWithoutBufferOverflow() {
        val packer = GlesParticleBatchPacker()
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        // 1,600 sprites requested (clamped to 1,536), 1 world beacon, and 80 category beacons (clamped to 64).
        val batches =
            linkedMapOf(
                (UUID(0L, 10L) to false) to List(1000) { sprite(x = it.toFloat()) },
                (UUID(0L, 20L) to true) to List(600) { sprite(x = (1000 + it).toFloat()) },
            )
        val worldBeacon = WorldBeacon(label = "Goal", position = Vec3(1f, 2f, 3f))
        val excessCategoryBeacons = List(80) { i -> categoryBeacon(id = i.toLong() + 1L) }

        val totalQuads =
            packer.packFrame(
                outBuffer = buffer,
                particleBatches = batches,
                beacon = worldBeacon,
                categoryBeacons = excessCategoryBeacons,
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
            )

        assertEquals(1601, totalQuads)
        assertEquals(2, packer.particleBatchCount)
        assertEquals(0, packer.batchFirstQuad(0))
        assertEquals(1000, packer.batchQuadCount(0))
        assertEquals(1000, packer.batchFirstQuad(1))
        assertEquals(536, packer.batchQuadCount(1))
        assertEquals(1536, packer.beaconFirstQuad)
        assertEquals(65, packer.beaconQuadCount)
        assertEquals(packer.vertexBufferCapacityBytes, buffer.remaining())
    }

    @Test
    fun vertexPayloadPreservesSpriteAndBeaconGeometryAndColors() {
        val packer = GlesParticleBatchPacker(maxParticles = 4, maxBeacons = 4)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        val s = sprite(x = 10f, y = 20f, z = 30f, sizeX = 2f, sizeY = 4f, r = 0.2f, g = 0.4f, b = 0.6f, a = 0.8f)
        val cb = CategoryBeacon(localId = 7L, category = BeaconCategory.PHYSICAL, position = Vec3(5f, 6f, 7f), distanceSq = 1f)

        val totalQuads =
            packer.packFrame(
                outBuffer = buffer,
                particleBatches = mapOf((UUID(0L, 1L) to false) to listOf(s)),
                beacon = null,
                categoryBeacons = listOf(cb),
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
                beaconHalfWidth = 0.01f, // clamped to 0.08f
            )

        assertEquals(2, totalQuads)

        // Sprite quad: bottom-left corner at (10 - 1, 20, 30 - 2) = (9, 20, 28), uv = (0, 0).
        assertEquals(9f, buffer.getFloat(), 1e-5f)
        assertEquals(20f, buffer.getFloat(), 1e-5f)
        assertEquals(28f, buffer.getFloat(), 1e-5f)
        assertEquals(0.2f, buffer.getFloat(), 1e-5f)
        assertEquals(0.4f, buffer.getFloat(), 1e-5f)
        assertEquals(0.6f, buffer.getFloat(), 1e-5f)
        assertEquals(0.8f, buffer.getFloat(), 1e-5f)
        assertEquals(0f, buffer.getFloat(), 1e-5f)
        assertEquals(0f, buffer.getFloat(), 1e-5f)

        // Jump to second quad (category beacon), vertex 2 (top-right): (5 + 0.08, 6, 7 + 96), uv = (1, 1).
        val beaconV2Offset = GlesParticleBatchPacker.BYTES_PER_QUAD + 2 * GlesParticleBatchPacker.VERTEX_STRIDE_BYTES
        buffer.position(beaconV2Offset)
        assertEquals(5.08f, buffer.getFloat(), 1e-5f)
        assertEquals(6f, buffer.getFloat(), 1e-5f)
        assertEquals(7f + CATEGORY_BEACON_HEIGHT_METERS, buffer.getFloat(), 1e-5f)
        assertEquals(BeaconCategory.PHYSICAL.r, buffer.getFloat(), 1e-5f)
        assertEquals(BeaconCategory.PHYSICAL.g, buffer.getFloat(), 1e-5f)
        assertEquals(BeaconCategory.PHYSICAL.b, buffer.getFloat(), 1e-5f)
        assertEquals(BeaconCategory.PHYSICAL.a, buffer.getFloat(), 1e-5f)
        assertEquals(1f, buffer.getFloat(), 1e-5f)
        assertEquals(1f, buffer.getFloat(), 1e-5f)
    }

    @Test
    fun scratchStorageReusesCleanlyAcrossGrowingAndShrinkingFrames() {
        val packer = GlesParticleBatchPacker()
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        // Frame 1: 40 distinct batches (exceeds initial scratch capacity of 32).
        val manyBatches = LinkedHashMap<Pair<UUID, Boolean>, List<ParticleSprite>>()
        for (i in 0 until 40) {
            manyBatches[UUID(0L, i.toLong() + 1L) to (i % 2 == 0)] = listOf(sprite(x = i.toFloat()))
        }
        val frame1Quads =
            packer.packFrame(
                outBuffer = buffer,
                particleBatches = manyBatches,
                beacon = null,
                categoryBeacons = emptyList(),
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
            )
        assertEquals(40, frame1Quads)
        assertEquals(40, packer.particleBatchCount)

        // Frame 2: only 1 beacon, 0 particles.
        val frame2Quads =
            packer.packFrame(
                outBuffer = buffer,
                particleBatches = emptyMap(),
                beacon = WorldBeacon(label = "Home", position = Vec3(0f, 0f, 0f)),
                categoryBeacons = emptyList(),
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
            )
        assertEquals(1, frame2Quads)
        assertEquals(0, packer.particleBatchCount)
        assertEquals(0, packer.beaconFirstQuad)
        assertEquals(1, packer.beaconQuadCount)

        val sink = RecordingDrawSink()
        packer.dispatch(buffer, sink)
        assertEquals(1, sink.orphanCalls)
        assertEquals(1, sink.uploadCalls)
        assertTrue(sink.particleDraws.isEmpty())
        assertEquals(1, sink.beaconDraws.size)
        assertEquals(0, sink.beaconDraws[0].indexByteOffset)
        assertEquals(6, sink.beaconDraws[0].indexCount)
    }

    @Test
    fun fillQuadIndicesGeneratesSequential16BitTriangleIndices() {
        val packer = GlesParticleBatchPacker()
        val idxBuf = ByteBuffer.allocateDirect(packer.indexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        packer.fillQuadIndices(idxBuf)

        assertEquals(packer.indexBufferCapacityBytes, idxBuf.remaining())
        // Verify first quad (0,1,2, 0,2,3)
        assertEquals(0, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(1, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(2, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(0, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(2, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(3, idxBuf.getShort().toInt() and 0xFFFF)

        // Verify last quad (1600 -> base vertex 6400)
        val lastQuadByteOffset = (packer.maxQuads - 1) * 6 * 2
        idxBuf.position(lastQuadByteOffset)
        assertEquals(6400, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(6401, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(6402, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(6400, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(6402, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(6403, idxBuf.getShort().toInt() and 0xFFFF)
    }
}
