package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.ObjectUpdateBlip
import app.linkpoint.core.scene.ObjectUpdateBlipKind
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSprite
import app.linkpoint.core.scene.ParticleSpriteBuffer
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.world.gles.CATEGORY_BEACON_HEIGHT_METERS
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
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
        val blipDraws = mutableListOf<BeaconDraw>()

        data class ParticleDraw(
            val textureId: UUID,
            val blendMode: Int,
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
            blendMode: Int,
            indexCount: Int,
            indexByteOffset: Int,
        ) {
            particleDraws += ParticleDraw(textureId, blendMode, indexCount, indexByteOffset)
            events += "particles:$textureId:$blendMode:$indexCount:$indexByteOffset"
        }

        override fun drawBeacons(
            indexCount: Int,
            indexByteOffset: Int,
        ) {
            beaconDraws += BeaconDraw(indexCount, indexByteOffset)
            events += "beacons:$indexCount:$indexByteOffset"
        }

        override fun drawObjectUpdateBlips(
            indexCount: Int,
            indexByteOffset: Int,
        ) {
            blipDraws += BeaconDraw(indexCount, indexByteOffset)
            events += "blips:$indexCount:$indexByteOffset"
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
        glow: Float = 0f,
        emissive: Boolean = false,
        followVelocity: Boolean = false,
        vx: Float = 0f,
        vy: Float = 0f,
        vz: Float = 0f,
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
        glow = glow,
        emissive = emissive,
        followVelocity = followVelocity,
        vx = vx,
        vy = vy,
        vz = vz,
    )

    private fun batchSetOf(vararg entries: Pair<Pair<UUID, Int>, List<ParticleSprite>>): ParticleBatchSet {
        val set = ParticleBatchSet(entries.size.coerceAtLeast(1))
        for ((key, sprites) in entries) {
            val buf = set.getOrCreate(key.first, key.second, expectedAdditionalSprites = sprites.size)
            for (s in sprites) buf.add(s)
        }
        return set
    }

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
        assertEquals(ObjectUpdateBlip.MAX_ACTIVE_BLIPS, packer.maxBlips)
        assertEquals(2113, packer.maxQuads)
        assertEquals(2113 * 4 * 44, packer.vertexBufferCapacityBytes)
        assertEquals(371_888, packer.vertexBufferCapacityBytes)
        assertEquals(2113 * 6 * 2, packer.indexBufferCapacityBytes)
        assertTrue(packer.maxQuads * GlesParticleBatchPacker.VERTICES_PER_QUAD <= 65_535)
    }

    @Test
    fun multiBatchSceneAndBeaconsPackIntoSingleOrphanedUploadWithNonOverlappingOffsets() {
        val packer = GlesParticleBatchPacker()
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        // 16 distinct (textureId, blendMode) batches totaling 1,024 sprites + 1 world beacon + 64 category beacons.
        val addBlend = ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE)
        val batches = ParticleBatchSet(16)
        val expectedKeys = mutableListOf<Pair<UUID, Int>>()
        for (b in 0 until 16) {
            val key = UUID(0L, b.toLong() + 1L) to (if (b % 2 == 1) addBlend else ParticleParams.DEFAULT_BLEND_MODE)
            expectedKeys += key
            val buf = batches.getOrCreate(key.first, key.second, expectedAdditionalSprites = 64)
            for (i in 0 until 64) {
                buf.add(sprite(x = (b * 100 + i).toFloat()))
            }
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

        // 16 particle batches drawn back-to-front (batch 15 farthest from origin -> batch 0 closest)
        // with non-overlapping byte offsets.
        assertEquals(16, sink.particleDraws.size)
        for (i in 0 until 16) {
            val expectedFirstQuad = i * 64
            val expectedKey = expectedKeys[15 - i]
            val draw = sink.particleDraws[i]
            assertEquals(expectedKey.first, draw.textureId)
            assertEquals(expectedKey.second, draw.blendMode)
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

        val emptyBatches = batchSetOf((UUID(0L, 1L) to ParticleParams.DEFAULT_BLEND_MODE) to emptyList())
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
        val addBlend = ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE)
        val batches =
            batchSetOf(
                (UUID(0L, 10L) to ParticleParams.DEFAULT_BLEND_MODE) to List(1000) { sprite(x = it.toFloat()) },
                (UUID(0L, 20L) to addBlend) to List(600) { sprite(x = (1000 + it).toFloat()) },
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
        // Batch 1 (x = 1000..1535, 536 sprites) is farther from origin than Batch 0 (x = 0..999, 1000 sprites).
        assertEquals(0, packer.batchFirstQuad(0))
        assertEquals(536, packer.batchQuadCount(0))
        assertEquals(536, packer.batchFirstQuad(1))
        assertEquals(1000, packer.batchQuadCount(1))
        assertEquals(1536, packer.beaconFirstQuad)
        assertEquals(65, packer.beaconQuadCount)
        assertEquals(1601 * GlesParticleBatchPacker.BYTES_PER_QUAD, buffer.remaining())
    }

    @Test
    fun vertexPayloadPreservesSpriteAndBeaconGeometryAndColors() {
        val packer = GlesParticleBatchPacker(maxParticles = 4, maxBeacons = 4)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        val s =
            sprite(
                x = 10f,
                y = 20f,
                z = 30f,
                sizeX = 2f,
                sizeY = 4f,
                r = 0.2f,
                g = 0.4f,
                b = 0.6f,
                a = 0.8f,
                glow = 0.75f,
                emissive = true,
            )
        val cb = CategoryBeacon(localId = 7L, category = BeaconCategory.PHYSICAL, position = Vec3(5f, 6f, 7f), distanceSq = 1f)

        val totalQuads =
            packer.packFrame(
                outBuffer = buffer,
                particleBatches = batchSetOf((UUID(0L, 1L) to ParticleParams.DEFAULT_BLEND_MODE) to listOf(s)),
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

        // Sprite quad: bottom-left corner at (10 - 1, 20, 30 - 2) = (9, 20, 28), uv = (0, 0), params = (0.75, 1.0).
        assertEquals(9f, buffer.getFloat(), 1e-5f)
        assertEquals(20f, buffer.getFloat(), 1e-5f)
        assertEquals(28f, buffer.getFloat(), 1e-5f)
        assertEquals(0.2f, buffer.getFloat(), 1e-5f)
        assertEquals(0.4f, buffer.getFloat(), 1e-5f)
        assertEquals(0.6f, buffer.getFloat(), 1e-5f)
        assertEquals(0.8f, buffer.getFloat(), 1e-5f)
        assertEquals(0f, buffer.getFloat(), 1e-5f)
        assertEquals(0f, buffer.getFloat(), 1e-5f)
        assertEquals(0.75f, buffer.getFloat(), 1e-5f)
        assertEquals(1f, buffer.getFloat(), 1e-5f)

        // Jump to second quad (category beacon), vertex 2 (top-right): (5 + 0.08, 6, 7 + 96), uv = (1, 1), params = (0, 1).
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
        assertEquals(0f, buffer.getFloat(), 1e-5f)
        assertEquals(1f, buffer.getFloat(), 1e-5f)
    }

    @Test
    fun scratchStorageReusesCleanlyAcrossGrowingAndShrinkingFrames() {
        val packer = GlesParticleBatchPacker()
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        // Frame 1: 40 distinct batches (exceeds initial scratch capacity of 32).
        val addBlend = ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE)
        val manyBatches = ParticleBatchSet(40)
        for (i in 0 until 40) {
            val mode = if (i % 2 == 0) ParticleParams.DEFAULT_BLEND_MODE else addBlend
            manyBatches.getOrCreate(UUID(0L, i.toLong() + 1L), mode).add(sprite(x = i.toFloat()))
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
                particleBatches = ParticleBatchSet.EMPTY,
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

        // Verify last quad (maxQuads - 1 -> base vertex (maxQuads - 1) * 4)
        val expectedBase = (packer.maxQuads - 1) * 4
        val lastQuadByteOffset = (packer.maxQuads - 1) * 6 * 2
        idxBuf.position(lastQuadByteOffset)
        assertEquals(expectedBase, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(expectedBase + 1, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(expectedBase + 2, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(expectedBase, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(expectedBase + 2, idxBuf.getShort().toInt() and 0xFFFF)
        assertEquals(expectedBase + 3, idxBuf.getShort().toInt() and 0xFFFF)
    }

    @Test
    fun sortsInterleavedSpritesBackToFrontAndCoalescesConsecutiveMatchingRuns() {
        val packer = GlesParticleBatchPacker(maxParticles = 16, maxBeacons = 4)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        val texA = UUID(0L, 100L)
        val texB = UUID(0L, 200L)
        val addBlend = ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE)
        // Camera sits at (10, 0, 0). Distances along X:
        //  farA1 (x=50, d=40), farA2 (x=40, d=30) -> coalesced texA run (2 quads)
        //  midB  (x=30, d=20)                     -> texB run (1 quad)
        //  nearA (x=15, d=5)                      -> texA run (1 quad)
        val batches = batchSetOf(
            (texA to ParticleParams.DEFAULT_BLEND_MODE) to listOf(
                sprite(x = 15f, y = 0f, z = 0f, sizeX = 0f, sizeY = 0f, r = 0.1f),
                sprite(x = 50f, y = 0f, z = 0f, sizeX = 0f, sizeY = 0f, r = 0.9f),
                sprite(x = 40f, y = 0f, z = 0f, sizeX = 0f, sizeY = 0f, r = 0.7f),
            ),
            (texB to addBlend) to listOf(
                sprite(x = 30f, y = 0f, z = 0f, sizeX = 0f, sizeY = 0f, r = 0.5f, emissive = true),
            ),
        )

        val totalQuads = packer.packFrame(
            outBuffer = buffer,
            particleBatches = batches,
            beacon = null,
            categoryBeacons = emptyList(),
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 10f,
            camY = 0f,
            camZ = 0f,
        )

        assertEquals(4, totalQuads)
        assertEquals(3, packer.particleBatchCount)

        // Run 0: texA (default blend), 2 quads coalesced (x=50, x=40)
        assertEquals(texA, packer.batchTextureId(0))
        assertEquals(ParticleParams.DEFAULT_BLEND_MODE, packer.batchBlendMode(0))
        assertEquals(0, packer.batchFirstQuad(0))
        assertEquals(2, packer.batchQuadCount(0))

        // Run 1: texB (additive blend), 1 quad (x=30)
        assertEquals(texB, packer.batchTextureId(1))
        assertEquals(addBlend, packer.batchBlendMode(1))
        assertEquals(2, packer.batchFirstQuad(1))
        assertEquals(1, packer.batchQuadCount(1))

        // Run 2: texA (default blend), 1 quad (x=15)
        assertEquals(texA, packer.batchTextureId(2))
        assertEquals(ParticleParams.DEFAULT_BLEND_MODE, packer.batchBlendMode(2))
        assertEquals(3, packer.batchFirstQuad(2))
        assertEquals(1, packer.batchQuadCount(2))

        // Verify vertex 0 X coordinate of each quad is strictly descending in distance from camX=10.
        val expectedX = floatArrayOf(50f, 40f, 30f, 15f)
        for (q in expectedX.indices) {
            buffer.position(q * GlesParticleBatchPacker.BYTES_PER_QUAD)
            assertEquals(expectedX[q], buffer.getFloat(), 1e-5f)
        }
    }

    @Test
    fun velocityFollowingSpriteOrientsQuadAlongProjectedVelocityAndFallsBackWhenStationary() {
        val packer = GlesParticleBatchPacker(maxParticles = 8, maxBeacons = 4)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        // Camera plane: R = (1, 0, 0), U = (0, 0, 1).
        // Moving sprite at (10, 0, 0) with velocity along +X (4, 0, 0):
        //   rotU = (1, 0, 0), rotR = (0, 0, -1).
        //   With sizeX=2 (hx=1), sizeY=6 (hy=3):
        //   v0 = center - rotR*hx - rotU*hy = (10 - 3, 0, 0 + 1) = (7, 0, 1)
        //   v2 = center + rotR*hx + rotU*hy = (10 + 3, 0, 0 - 1) = (13, 0, -1)
        val moving = sprite(
            x = 10f,
            y = 0f,
            z = 0f,
            sizeX = 2f,
            sizeY = 6f,
            followVelocity = true,
            vx = 4f,
            vy = 0f,
            vz = 0f,
        )
        // Stationary sprite closer to camera at (2, 0, 0) with followVelocity=true and zero velocity:
        //   Falls back to R=(1,0,0), U=(0,0,1).
        //   With sizeX=2 (hx=1), sizeY=4 (hy=2):
        //   v0 = (2 - 1, 0, 0 - 2) = (1, 0, -2)
        //   v2 = (2 + 1, 0, 0 + 2) = (3, 0, 2)
        val stationary = sprite(
            x = 2f,
            y = 0f,
            z = 0f,
            sizeX = 2f,
            sizeY = 4f,
            followVelocity = true,
            vx = 0f,
            vy = 0f,
            vz = 0f,
        )

        val totalQuads = packer.packFrame(
            outBuffer = buffer,
            particleBatches = batchSetOf((UUID(0L, 1L) to ParticleParams.DEFAULT_BLEND_MODE) to listOf(stationary, moving)),
            beacon = null,
            categoryBeacons = emptyList(),
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
        )
        assertEquals(2, totalQuads)

        // Quad 0 is moving (farther at x=10).
        buffer.position(0)
        assertEquals(7f, buffer.getFloat(), 1e-5f)
        assertEquals(0f, buffer.getFloat(), 1e-5f)
        assertEquals(1f, buffer.getFloat(), 1e-5f)

        buffer.position(2 * GlesParticleBatchPacker.VERTEX_STRIDE_BYTES)
        assertEquals(13f, buffer.getFloat(), 1e-5f)
        assertEquals(0f, buffer.getFloat(), 1e-5f)
        assertEquals(-1f, buffer.getFloat(), 1e-5f)

        // Quad 1 is stationary (closer at x=2), using camera R/U fallback.
        val q1Offset = GlesParticleBatchPacker.BYTES_PER_QUAD
        buffer.position(q1Offset)
        assertEquals(1f, buffer.getFloat(), 1e-5f)
        assertEquals(0f, buffer.getFloat(), 1e-5f)
        assertEquals(-2f, buffer.getFloat(), 1e-5f)

        buffer.position(q1Offset + 2 * GlesParticleBatchPacker.VERTEX_STRIDE_BYTES)
        assertEquals(3f, buffer.getFloat(), 1e-5f)
        assertEquals(0f, buffer.getFloat(), 1e-5f)
        assertEquals(2f, buffer.getFloat(), 1e-5f)
    }

    @Test
    fun packedGlowAndEmissiveAttributesClampNonFiniteAndOutOfRangeValues() {
        val packer = GlesParticleBatchPacker(maxParticles = 4, maxBeacons = 2)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())

        val litLow = sprite(x = 30f, glow = -0.5f, emissive = false)
        val glowingHigh = sprite(x = 20f, glow = 2.5f, emissive = true)
        val nanGlow = sprite(x = 10f, glow = Float.NaN, emissive = false)
        val worldBeacon = WorldBeacon(label = "Beacon", position = Vec3(5f, 5f, 5f))

        val totalQuads = packer.packFrame(
            outBuffer = buffer,
            particleBatches = batchSetOf((UUID(0L, 1L) to ParticleParams.DEFAULT_BLEND_MODE) to listOf(nanGlow, glowingHigh, litLow)),
            beacon = worldBeacon,
            categoryBeacons = emptyList(),
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
        )
        assertEquals(4, totalQuads)

        fun readParams(quadIndex: Int): Pair<Float, Float> {
            buffer.position(quadIndex * GlesParticleBatchPacker.BYTES_PER_QUAD + 36)
            return buffer.getFloat() to buffer.getFloat()
        }

        // Quad 0: litLow (x=30) -> glow clamped to 0, emissive 0
        assertEquals(0f to 0f, readParams(0))
        // Quad 1: glowingHigh (x=20) -> glow clamped to 1, emissive 1
        assertEquals(1f to 1f, readParams(1))
        // Quad 2: nanGlow (x=10) -> NaN glow sanitized to 0, emissive 0
        assertEquals(0f to 0f, readParams(2))
        // Quad 3: trailing world beacon -> fullbright (emissive=1) with glow=0
        assertEquals(0f to 1f, readParams(3))
    }

    @Test
    fun filamentParticleBatchAndGlesParticleBatchPackerProduceMatchingQuadGeometryAndUvParity() {
        val texId = UUID(0xABC0L, 0xDEF1L)
        // Ordered strictly far-to-near from camera at (0, 0, 0) so GLES back-to-front sort preserves index order.
        val spriteBuf = ParticleSpriteBuffer(4)
        spriteBuf.add(
            x = 20f,
            y = 5f,
            z = 8f,
            r = 0.8f,
            g = 0.4f,
            b = 0.2f,
            a = 0.9f,
            sizeX = 1.5f,
            sizeY = 2.5f,
            glow = 0.6f,
            emissive = true,
            followVelocity = true,
            vx = 3f,
            vy = 0f,
            vz = 4f,
        )
        spriteBuf.add(
            x = 10f,
            y = 2f,
            z = 4f,
            r = 0.3f,
            g = 0.7f,
            b = 0.9f,
            a = 0.75f,
            sizeX = 2.0f,
            sizeY = 1.0f,
            glow = 0.0f,
            emissive = false,
            followVelocity = false,
            vx = 0f,
            vy = 0f,
            vz = 0f,
        )

        val batchSet = ParticleBatchSet(1)
        val glesBuf = batchSet.getOrCreate(texId, blendMode = ParticleParams.DEFAULT_BLEND_MODE, expectedAdditionalSprites = 2)
        for (i in 0 until spriteBuf.size) glesBuf.add(spriteBuf.toSprite(i))

        val rx = 1f
        val ry = 0f
        val rz = 0f
        val ux = 0f
        val uy = 0f
        val uz = 1f

        val filamentOut = ByteBuffer.allocateDirect(4 * ParticleBatch.VERTICES_PER_QUAD * ParticleBatch.VERTEX_STRIDE_BYTES)
            .order(ByteOrder.nativeOrder())
        val filamentWritten = packFilamentParticleBatch(
            sprites = spriteBuf,
            outData = filamentOut,
            capacity = 4,
            rx = rx,
            ry = ry,
            rz = rz,
            ux = ux,
            uy = uy,
            uz = uz,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            irradianceR = 1f,
            irradianceG = 1f,
            irradianceB = 1f,
        )

        val packer = GlesParticleBatchPacker(maxParticles = 4, maxBeacons = 2)
        val glesOut = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        val glesWritten = packer.packFrame(
            outBuffer = glesOut,
            particleBatches = batchSet,
            beacon = null,
            categoryBeacons = emptyList(),
            rx = rx,
            ry = ry,
            rz = rz,
            ux = ux,
            uy = uy,
            uz = uz,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
        )

        assertEquals(2, filamentWritten)
        assertEquals(2, glesWritten)

        // Compare all 4 vertices of both quads for exact position and UV parity, plus HDR color/alpha consistency.
        for (q in 0 until 2) {
            for (v in 0 until 4) {
                val fOff = (q * 4 + v) * ParticleBatch.VERTEX_STRIDE_BYTES
                val gOff = (q * 4 + v) * GlesParticleBatchPacker.VERTEX_STRIDE_BYTES
                filamentOut.position(fOff)
                glesOut.position(gOff)

                val fx = filamentOut.getFloat()
                val fy = filamentOut.getFloat()
                val fz = filamentOut.getFloat()
                val fR = halfBitsToFloat(filamentOut.getShort())
                val fG = halfBitsToFloat(filamentOut.getShort())
                val fB = halfBitsToFloat(filamentOut.getShort())
                val fA = halfBitsToFloat(filamentOut.getShort())
                val fU = filamentOut.getFloat()
                val fV = filamentOut.getFloat()

                val gx = glesOut.getFloat()
                val gy = glesOut.getFloat()
                val gz = glesOut.getFloat()
                val gR = glesOut.getFloat()
                val gG = glesOut.getFloat()
                val gB = glesOut.getFloat()
                val gA = glesOut.getFloat()
                val gU = glesOut.getFloat()
                val gV = glesOut.getFloat()
                val gGlow = glesOut.getFloat()
                val gEmissive = glesOut.getFloat()

                assertEquals("quad=$q v=$v x mismatch", gx, fx, 1e-5f)
                assertEquals("quad=$q v=$v y mismatch", gy, fy, 1e-5f)
                assertEquals("quad=$q v=$v z mismatch", gz, fz, 1e-5f)
                assertEquals("quad=$q v=$v u mismatch", gU, fU, 1e-5f)
                assertEquals("quad=$q v=$v v mismatch", gV, fV, 1e-5f)
                assertEquals("quad=$q v=$v alpha mismatch", gA, fA, 2e-3f)
                // Verify Filament linear HDR channels match GLES sRGB + glow + emissive formula.
                val expectedEmissive = gEmissive > 0.5f
                assertEquals(computeParticleHdrChannel(gR, expectedEmissive, 1f, gGlow), fR, 5e-3f)
                assertEquals(computeParticleHdrChannel(gG, expectedEmissive, 1f, gGlow), fG, 5e-3f)
                assertEquals(computeParticleHdrChannel(gB, expectedEmissive, 1f, gGlow), fB, 5e-3f)
            }
        }
    }

    @Test
    fun filamentAndGlesPackersEmitConnectedRibbonQuadSegmentsSharingEndpointsWithoutGaps() {
        val texId = UUID(0x7777L, 0x8888L)
        val batchSet = ParticleBatchSet(1)
        val ribbonBuf = batchSet.getOrCreate(texId, blendMode = ParticleParams.DEFAULT_BLEND_MODE, expectedAdditionalSprites = 6)

        // Ribbon chain 1: 4 nodes -> 3 connected segments.
        val chain1FlagsStart = ParticleSpriteBuffer.packFlags(emissive = true, followVelocity = false, ribbon = true, ribbonStart = true)
        val chain1FlagsCont = ParticleSpriteBuffer.packFlags(emissive = true, followVelocity = false, ribbon = true, ribbonStart = false)
        val points1 = listOf(
            Vec3(0f, 10f, 0f),
            Vec3(2f, 11f, 1f),
            Vec3(4f, 10f, 3f),
            Vec3(6f, 12f, 2f),
        )
        for ((idx, p) in points1.withIndex()) {
            ribbonBuf.addWithPackedFlags(
                x = p.x,
                y = p.y,
                z = p.z,
                r = 1f,
                g = 0.5f,
                b = 0.25f,
                a = 1f,
                sizeX = 0.8f + idx * 0.1f,
                sizeY = 0.8f,
                glow = 0.2f,
                packedFlags = if (idx == 0) chain1FlagsStart else chain1FlagsCont,
                vx = 0f,
                vy = 0f,
                vz = 0f,
            )
        }
        // Ribbon chain 2 in the same batch: 2 nodes -> 1 segment (must NOT bridge from chain 1's last node).
        ribbonBuf.addWithPackedFlags(20f, 10f, 0f, 0.2f, 0.8f, 1f, 1f, 0.6f, 0.6f, 0f, chain1FlagsStart, 0f, 0f, 0f)
        ribbonBuf.addWithPackedFlags(22f, 10f, 1f, 0.2f, 0.8f, 1f, 1f, 0.6f, 0.6f, 0f, chain1FlagsCont, 0f, 0f, 0f)

        val filamentOut = ByteBuffer.allocateDirect(8 * ParticleBatch.VERTICES_PER_QUAD * ParticleBatch.VERTEX_STRIDE_BYTES)
            .order(ByteOrder.nativeOrder())
        val filamentWritten = packFilamentParticleBatch(
            sprites = ribbonBuf,
            outData = filamentOut,
            capacity = 8,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 3f,
            camY = 0f,
            camZ = 1f,
        )
        // 3 segments from chain 1 + 1 segment from chain 2 = 4 quads (no stray bridge quad).
        assertEquals(4, filamentWritten)

        // Verify adjacent segments in chain 1 share bit-for-bit identical endpoints (seg[k].v3 == seg[k+1].v0, seg[k].v2 == seg[k+1].v1).
        fun readFilamentPos(quad: Int, vert: Int): FloatArray {
            filamentOut.position((quad * 4 + vert) * ParticleBatch.VERTEX_STRIDE_BYTES)
            return floatArrayOf(filamentOut.getFloat(), filamentOut.getFloat(), filamentOut.getFloat())
        }
        for (seg in 0 until 2) {
            val endLeft = readFilamentPos(seg, 3)
            val endRight = readFilamentPos(seg, 2)
            val nextStartLeft = readFilamentPos(seg + 1, 0)
            val nextStartRight = readFilamentPos(seg + 1, 1)
            for (c in 0..2) {
                assertEquals("Filament ribbon gap on left edge between seg $seg and ${seg + 1}", endLeft[c], nextStartLeft[c], 0f)
                assertEquals("Filament ribbon gap on right edge between seg $seg and ${seg + 1}", endRight[c], nextStartRight[c], 0f)
            }
        }

        // Now verify GLES packer emits the same 4 connected segments and shares endpoints identically.
        val packer = GlesParticleBatchPacker(maxParticles = 8, maxBeacons = 2)
        val glesOut = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        val glesWritten = packer.packFrame(
            outBuffer = glesOut,
            particleBatches = batchSet,
            beacon = null,
            categoryBeacons = emptyList(),
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 3f,
            camY = 0f,
            camZ = 1f,
        )
        assertEquals(4, glesWritten)

        // Collect GLES segment edges and verify every Filament segment has an exact matching quad in GLES.
        fun readGlesPos(quad: Int, vert: Int): FloatArray {
            glesOut.position((quad * 4 + vert) * GlesParticleBatchPacker.VERTEX_STRIDE_BYTES)
            return floatArrayOf(glesOut.getFloat(), glesOut.getFloat(), glesOut.getFloat())
        }
        for (fQuad in 0 until 4) {
            val f0 = readFilamentPos(fQuad, 0)
            val f1 = readFilamentPos(fQuad, 1)
            val f2 = readFilamentPos(fQuad, 2)
            val f3 = readFilamentPos(fQuad, 3)
            val matched = (0 until 4).any { gQuad ->
                val g0 = readGlesPos(gQuad, 0)
                val g1 = readGlesPos(gQuad, 1)
                val g2 = readGlesPos(gQuad, 2)
                val g3 = readGlesPos(gQuad, 3)
                (0..2).all { c ->
                    kotlin.math.abs(f0[c] - g0[c]) < 1e-5f &&
                        kotlin.math.abs(f1[c] - g1[c]) < 1e-5f &&
                        kotlin.math.abs(f2[c] - g2[c]) < 1e-5f &&
                        kotlin.math.abs(f3[c] - g3[c]) < 1e-5f
                }
            }
            assertTrue("Expected GLES packer to emit exact matching connected ribbon quad for segment $fQuad", matched)
        }
    }

    @Test
    fun filamentBlendPresetsAndGlesBlendFactorsMapDecodedLslBlendPairsAccurately() {
        val alphaMode = ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA)
        val addMode = ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE)
        val multiplyMode = ParticleParams.packBlendMode(ParticleParams.BF_DEST_COLOR, ParticleParams.BF_ZERO)
        val screenMode = ParticleParams.packBlendMode(ParticleParams.BF_ONE, ParticleParams.BF_ONE_MINUS_SOURCE_COLOR)

        // Filament canonical blend preset mapping (independent of emissive).
        assertEquals(FilamentParticleBlendPreset.TRANSPARENT, resolveFilamentParticleBlendPreset(alphaMode))
        assertEquals(FilamentParticleBlendPreset.ADD, resolveFilamentParticleBlendPreset(addMode))
        assertEquals(FilamentParticleBlendPreset.MULTIPLY, resolveFilamentParticleBlendPreset(multiplyMode))
        assertEquals(FilamentParticleBlendPreset.SCREEN, resolveFilamentParticleBlendPreset(screenMode))

        // OpenGL ES exact glBlendFunc factor mapping.
        assertEquals(GLES20.GL_SRC_ALPHA, GlesEnvironmentPasses.resolveParticleBlendSrcFactor(alphaMode))
        assertEquals(GLES20.GL_ONE_MINUS_SRC_ALPHA, GlesEnvironmentPasses.resolveParticleBlendDstFactor(alphaMode))
        assertEquals(GLES20.GL_SRC_ALPHA, GlesEnvironmentPasses.resolveParticleBlendSrcFactor(addMode))
        assertEquals(GLES20.GL_ONE, GlesEnvironmentPasses.resolveParticleBlendDstFactor(addMode))
        assertEquals(GLES20.GL_DST_COLOR, GlesEnvironmentPasses.resolveParticleBlendSrcFactor(multiplyMode))
        assertEquals(GLES20.GL_ZERO, GlesEnvironmentPasses.resolveParticleBlendDstFactor(multiplyMode))
        assertEquals(GLES20.GL_ONE, GlesEnvironmentPasses.resolveParticleBlendSrcFactor(screenMode))
        assertEquals(GLES20.GL_ONE_MINUS_SRC_COLOR, GlesEnvironmentPasses.resolveParticleBlendDstFactor(screenMode))
    }

    @Test
    fun packFrameSkipsInvisibleParticleTexturesEvenWithoutCustomPredicate() {
        val packer = GlesParticleBatchPacker(maxParticles = 16, maxBeacons = 4)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        val visibleTex = UUID(0L, 42L)
        val batches = batchSetOf(
            (AvatarTextureSlots.IMG_INVISIBLE to ParticleParams.DEFAULT_BLEND_MODE) to listOf(
                sprite(x = 30f),
                sprite(x = 25f),
            ),
            (AvatarTextureSlots.IMG_TRANSPARENT to ParticleParams.DEFAULT_BLEND_MODE) to listOf(
                sprite(x = 20f),
            ),
            (visibleTex to ParticleParams.DEFAULT_BLEND_MODE) to listOf(
                sprite(x = 10f),
            ),
        )

        val totalQuads = packer.packFrame(
            outBuffer = buffer,
            particleBatches = batches,
            beacon = null,
            categoryBeacons = emptyList(),
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
        )

        assertEquals(1, totalQuads)
        assertEquals(1, packer.particleBatchCount)
        assertEquals(visibleTex, packer.batchTextureId(0))
        assertEquals(1, packer.batchQuadCount(0))

        val sink = RecordingDrawSink()
        packer.dispatch(buffer, sink)
        assertEquals(1, sink.particleDraws.size)
        assertEquals(visibleTex, sink.particleDraws[0].textureId)
    }

    @Test
    fun packFrameSuppressesPendingCustomTexturesWhilePreservingResidentAndUntexturedBatches() {
        val packer = GlesParticleBatchPacker(maxParticles = 16, maxBeacons = 4)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        val pendingTex = UUID(0L, 1001L)
        val residentTex = UUID(0L, 1002L)
        val residentSet = setOf(residentTex)
        val readinessPredicate: (UUID) -> Boolean = { texId ->
            !AvatarTextureSlots.isInvisibleTexture(texId) &&
                FilamentRenderPolicy.shouldRenderParticleBatch(
                    hasRequestedTexture = texId != FaceAppearance.NULL_ID && texId != FaceAppearance.BLANK_ID,
                    textureResident = texId in residentSet,
                )
        }
        val batches = batchSetOf(
            (pendingTex to ParticleParams.DEFAULT_BLEND_MODE) to listOf(sprite(x = 40f), sprite(x = 35f)),
            (FaceAppearance.NULL_ID to ParticleParams.DEFAULT_BLEND_MODE) to listOf(sprite(x = 30f)),
            (FaceAppearance.BLANK_ID to ParticleParams.DEFAULT_BLEND_MODE) to listOf(sprite(x = 20f)),
            (residentTex to ParticleParams.DEFAULT_BLEND_MODE) to listOf(sprite(x = 10f)),
        )

        val totalQuads = packer.packFrame(
            outBuffer = buffer,
            particleBatches = batches,
            beacon = null,
            categoryBeacons = emptyList(),
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            shouldRenderTexture = readinessPredicate,
        )

        assertEquals(3, totalQuads)
        assertEquals(3, packer.particleBatchCount)
        val sink = RecordingDrawSink()
        packer.dispatch(buffer, sink)
        assertEquals(
            listOf(FaceAppearance.NULL_ID, FaceAppearance.BLANK_ID, residentTex),
            sink.particleDraws.map { it.textureId },
        )
    }

    @Test
    fun skippedInvisibleAndPendingBatchesDoNotConsumeSpriteBudget() {
        val packer = GlesParticleBatchPacker(maxParticles = 8, maxBeacons = 2)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        val pendingTex = UUID(0L, 2001L)
        val readyTex = UUID(0L, 2002L)
        val batches = batchSetOf(
            (AvatarTextureSlots.IMG_INVISIBLE to ParticleParams.DEFAULT_BLEND_MODE) to List(5) { sprite(x = (50 + it).toFloat()) },
            (pendingTex to ParticleParams.DEFAULT_BLEND_MODE) to List(5) { sprite(x = (40 + it).toFloat()) },
            (readyTex to ParticleParams.DEFAULT_BLEND_MODE) to List(4) { sprite(x = (10 + it).toFloat()) },
        )

        val totalQuads = packer.packFrame(
            outBuffer = buffer,
            particleBatches = batches,
            beacon = null,
            categoryBeacons = emptyList(),
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            maxSpritesTotal = 4,
            shouldRenderTexture = { it == readyTex },
        )

        assertEquals(4, totalQuads)
        assertEquals(1, packer.particleBatchCount)
        assertEquals(readyTex, packer.batchTextureId(0))
        assertEquals(4, packer.batchQuadCount(0))
    }

    @Test
    fun beaconsStillPackAndDispatchWhenAllParticleBatchesAreSkipped() {
        val packer = GlesParticleBatchPacker(maxParticles = 8, maxBeacons = 4)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        val pendingTex = UUID(0L, 3001L)
        val batches = batchSetOf(
            (AvatarTextureSlots.IMG_INVISIBLE to ParticleParams.DEFAULT_BLEND_MODE) to listOf(sprite(x = 20f)),
            (pendingTex to ParticleParams.DEFAULT_BLEND_MODE) to listOf(sprite(x = 15f)),
        )
        val worldBeacon = WorldBeacon(label = "Destination", position = Vec3(10f, 20f, 30f))
        val categoryBeacons = listOf(categoryBeacon(id = 1L), categoryBeacon(id = 2L))

        val totalQuads = packer.packFrame(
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
            shouldRenderTexture = { false },
        )

        assertEquals(3, totalQuads)
        assertEquals(0, packer.particleBatchCount)
        assertEquals(0, packer.beaconFirstQuad)
        assertEquals(3, packer.beaconQuadCount)

        val sink = RecordingDrawSink()
        packer.dispatch(buffer, sink)
        assertEquals(1, sink.orphanCalls)
        assertEquals(1, sink.uploadCalls)
        assertTrue(sink.particleDraws.isEmpty())
        assertEquals(1, sink.beaconDraws.size)
        assertEquals(3 * 6, sink.beaconDraws[0].indexCount)
        assertEquals(0, sink.beaconDraws[0].indexByteOffset)
        assertTrue(sink.blipDraws.isEmpty())
    }

    @Test
    fun objectUpdateBlipsPackRisingQuadsWithKindColorAndDispatchSeparately() {
        val packer = GlesParticleBatchPacker(maxParticles = 4, maxBeacons = 2, maxBlips = 8)
        val buffer = ByteBuffer.allocateDirect(packer.vertexBufferCapacityBytes).order(ByteOrder.nativeOrder())
        val t0 = 10_000_000_000L
        val tHalf = t0 + 500_000_000L // 0.5s -> +1.0m Z rise
        val blips = listOf(
            ObjectUpdateBlip(
                x = 10f,
                y = 20f,
                z = 30f,
                kind = ObjectUpdateBlipKind.FULL,
                createdNanos = t0,
            ),
            ObjectUpdateBlip(
                x = 12f,
                y = 22f,
                z = 32f,
                kind = ObjectUpdateBlipKind.MATERIAL_OVERRIDE,
                createdNanos = t0,
            ),
        )

        val totalQuads = packer.packFrame(
            outBuffer = buffer,
            particleBatches = ParticleBatchSet.EMPTY,
            beacon = null,
            categoryBeacons = emptyList(),
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            objectUpdateBlips = blips,
            nowNanos = tHalf,
        )

        assertEquals(2, totalQuads)
        assertEquals(0, packer.blipFirstQuad)
        assertEquals(2, packer.blipQuadCount)

        // Quad 0 vertex 0: center at (10, 20, 31) with halfExtent = 0.12 -> (9.88, 20, 30.88), FULL color.
        buffer.position(0)
        assertEquals(10f - 0.12f, buffer.getFloat(), 1e-4f)
        assertEquals(20f, buffer.getFloat(), 1e-4f)
        assertEquals(31f - 0.12f, buffer.getFloat(), 1e-4f)
        assertEquals(ObjectUpdateBlipKind.FULL.r, buffer.getFloat(), 1e-4f)
        assertEquals(ObjectUpdateBlipKind.FULL.g, buffer.getFloat(), 1e-4f)
        assertEquals(ObjectUpdateBlipKind.FULL.b, buffer.getFloat(), 1e-4f)
        assertEquals(blips[0].resolveAlpha(tHalf), buffer.getFloat(), 1e-4f)

        val sink = RecordingDrawSink()
        packer.dispatch(buffer, sink)
        assertEquals(1, sink.orphanCalls)
        assertEquals(1, sink.uploadCalls)
        assertTrue(sink.particleDraws.isEmpty())
        assertTrue(sink.beaconDraws.isEmpty())
        assertEquals(1, sink.blipDraws.size)
        assertEquals(2 * 6, sink.blipDraws[0].indexCount)
        assertEquals(0, sink.blipDraws[0].indexByteOffset)
    }
}
