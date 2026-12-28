package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSpriteBuffer
import com.google.android.filament.Box
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

class ParticleBatchSortingAndBoundsTest {
    private fun allocQuadBuffer(quads: Int): ByteBuffer = ByteBuffer.allocateDirect(quads * ParticleBatch.VERTICES_PER_QUAD * ParticleBatch.VERTEX_STRIDE_BYTES)
        .order(ByteOrder.nativeOrder())

    private fun readQuadCenter(buf: ByteBuffer, quadIndex: Int): FloatArray {
        var cx = 0f
        var cy = 0f
        var cz = 0f
        for (v in 0 until ParticleBatch.VERTICES_PER_QUAD) {
            val off = (quadIndex * ParticleBatch.VERTICES_PER_QUAD + v) * ParticleBatch.VERTEX_STRIDE_BYTES
            cx += buf.getFloat(off)
            cy += buf.getFloat(off + 4)
            cz += buf.getFloat(off + 8)
        }
        return floatArrayOf(cx * 0.25f, cy * 0.25f, cz * 0.25f)
    }

    private fun readVertexPos(buf: ByteBuffer, quadIndex: Int, vertexIndex: Int): FloatArray {
        val off = (quadIndex * ParticleBatch.VERTICES_PER_QUAD + vertexIndex) * ParticleBatch.VERTEX_STRIDE_BYTES
        return floatArrayOf(buf.getFloat(off), buf.getFloat(off + 4), buf.getFloat(off + 8))
    }

    private fun computeExactBufferBounds(buf: ByteBuffer, quadCount: Int): FloatArray {
        if (quadCount <= 0) return FloatArray(6)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (q in 0 until quadCount) {
            for (v in 0 until ParticleBatch.VERTICES_PER_QUAD) {
                val p = readVertexPos(buf, q, v)
                if (p[0] < minX) minX = p[0]
                if (p[1] < minY) minY = p[1]
                if (p[2] < minZ) minZ = p[2]
                if (p[0] > maxX) maxX = p[0]
                if (p[1] > maxY) maxY = p[1]
                if (p[2] > maxZ) maxZ = p[2]
            }
        }
        return floatArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
    }

    @Test
    fun blendPresetSortingPolicyEnablesTransparentAndMultiplyAndSkipsAddAndScreen() {
        assertTrue(FilamentParticleBlendPreset.TRANSPARENT.requiresBackToFrontSort)
        assertTrue(FilamentParticleBlendPreset.MULTIPLY.requiresBackToFrontSort)
        assertFalse(FilamentParticleBlendPreset.ADD.requiresBackToFrontSort)
        assertFalse(FilamentParticleBlendPreset.SCREEN.requiresBackToFrontSort)

        val transparentMode = ParticleParams.packBlendMode(
            ParticleParams.BF_SOURCE_ALPHA,
            ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
        )
        val multiplyMode = ParticleParams.packBlendMode(
            ParticleParams.BF_DEST_COLOR,
            ParticleParams.BF_ZERO,
        )
        val addMode = ParticleParams.packBlendMode(
            ParticleParams.BF_SOURCE_ALPHA,
            ParticleParams.BF_ONE,
        )
        val screenMode = ParticleParams.packBlendMode(
            ParticleParams.BF_ONE,
            ParticleParams.BF_ONE_MINUS_SOURCE_COLOR,
        )

        assertTrue(resolveFilamentParticleBlendPreset(transparentMode).requiresBackToFrontSort)
        assertTrue(resolveFilamentParticleBlendPreset(multiplyMode).requiresBackToFrontSort)
        assertFalse(resolveFilamentParticleBlendPreset(addMode).requiresBackToFrontSort)
        assertFalse(resolveFilamentParticleBlendPreset(screenMode).requiresBackToFrontSort)
    }

    @Test
    fun transparentAndMultiplyBatchesEmitBillboardsInDescendingSquaredDistanceOrder() {
        val sprites = ParticleSpriteBuffer(8)
        // Deliberately scrambled distances from camera at (0, 0, 0).
        val coords = listOf(
            floatArrayOf(0f, 4f, 0f), // d^2 = 16
            floatArrayOf(0f, 25f, 0f), // d^2 = 625
            floatArrayOf(0f, 10f, 0f), // d^2 = 100
            floatArrayOf(3f, 4f, 0f), // d^2 = 25
            floatArrayOf(0f, 18f, 0f), // d^2 = 324
        )
        for (c in coords) {
            sprites.add(
                x = c[0],
                y = c[1],
                z = c[2],
                r = 0.8f,
                g = 0.6f,
                b = 0.4f,
                a = 0.75f,
                sizeX = 1f,
                sizeY = 1f,
                glow = 0f,
                emissive = false,
                followVelocity = false,
                vx = 0f,
                vy = 0f,
                vz = 0f,
            )
        }

        val outData = allocQuadBuffer(8)
        val sortIndices = IntArray(8)
        val sortDistSq = FloatArray(8)
        val basisScratch = FloatArray(6)
        val bounds = FloatArray(6)

        for (preset in listOf(FilamentParticleBlendPreset.TRANSPARENT, FilamentParticleBlendPreset.MULTIPLY)) {
            val written = packFilamentParticleBatch(
                sprites = sprites,
                outData = outData,
                capacity = 8,
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                basisScratch = basisScratch,
                sortBackToFront = preset.requiresBackToFrontSort,
                sortIndicesScratch = sortIndices,
                sortDistSqScratch = sortDistSq,
                outBounds = bounds,
            )
            assertEquals(5, written)

            val expectedDistSq = floatArrayOf(625f, 324f, 100f, 25f, 16f)
            for (q in 0 until written) {
                val center = readQuadCenter(outData, q)
                val dSq = center[0] * center[0] + center[1] * center[1] + center[2] * center[2]
                assertEquals("Preset $preset quad $q out of back-to-front order", expectedDistSq[q], dSq, 1e-3f)
            }
        }

        // Orbit camera to (0, 30, 0): draw order must invert so y=4 (farthest from y=30) draws first.
        val writtenOrbited = packFilamentParticleBatch(
            sprites = sprites,
            outData = outData,
            capacity = 8,
            rx = -1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 0f,
            camY = 30f,
            camZ = 0f,
            basisScratch = basisScratch,
            sortBackToFront = FilamentParticleBlendPreset.TRANSPARENT.requiresBackToFrontSort,
            sortIndicesScratch = sortIndices,
            sortDistSqScratch = sortDistSq,
            outBounds = bounds,
        )
        assertEquals(5, writtenOrbited)
        var prevDistSq = Float.POSITIVE_INFINITY
        for (q in 0 until writtenOrbited) {
            val c = readQuadCenter(outData, q)
            val dx = c[0]
            val dy = c[1] - 30f
            val dz = c[2]
            val dSq = dx * dx + dy * dy + dz * dz
            assertTrue("Orbited quad $q ($dSq) must not be farther than previous ($prevDistSq)", dSq <= prevDistSq + 1e-4f)
            prevDistSq = dSq
        }
    }

    @Test
    fun largeBatchExercisesHeapSortPathWithDeterministicTieBreaking() {
        val count = 64
        val sprites = ParticleSpriteBuffer(count)
        for (i in 0 until count) {
            // Pseudo-scrambled distances with intentional equal-distance ties every 4th sprite.
            val dist = ((i * 19 + 7) % 16 + 2).toFloat()
            // Encode input index in X while placing distance purely along Y for equal-dist pairs at same Y,
            // or place on circle of radius `dist` so squared distance is exact while X distinguishes ties.
            val x = if (i % 2 == 0) 0f else 0f
            sprites.add(
                x = x,
                y = dist,
                z = 0f,
                r = (i + 1) / count.toFloat(),
                g = 0.5f,
                b = 0.25f,
                a = 0.9f,
                sizeX = 0.5f,
                sizeY = 0.5f,
                glow = 0f,
                emissive = true,
                followVelocity = false,
                vx = 0f,
                vy = 0f,
                vz = 0f,
            )
        }

        val outData = allocQuadBuffer(count)
        val sortIndices = IntArray(count)
        val sortDistSq = FloatArray(count)
        val written = packFilamentParticleBatch(
            sprites = sprites,
            outData = outData,
            capacity = count,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            sortBackToFront = true,
            sortIndicesScratch = sortIndices,
            sortDistSqScratch = sortDistSq,
        )
        assertEquals(count, written)

        var prevDistSq = Float.POSITIVE_INFINITY
        var prevIdx = -1
        for (q in 0 until written) {
            val c = readQuadCenter(outData, q)
            val dSq = c[1] * c[1]
            val idx = sortIndices[q]
            assertTrue("Quad $q distSq=$dSq must be <= prev=$prevDistSq", dSq <= prevDistSq + 1e-4f)
            if (dSq == prevDistSq) {
                assertTrue("Equal-distance tie at $q must break by ascending index ($prevIdx < $idx)", idx > prevIdx)
            }
            prevDistSq = dSq
            prevIdx = idx
        }
    }

    @Test
    fun addBatchPreservesInputOrderAndBypassesSortingScratchArrays() {
        val sprites = ParticleSpriteBuffer(4)
        val yPositions = floatArrayOf(3f, 20f, 7f, 15f)
        for (y in yPositions) {
            sprites.add(
                x = 0f,
                y = y,
                z = 0f,
                r = 1f,
                g = 0.8f,
                b = 0.2f,
                a = 1f,
                sizeX = 1f,
                sizeY = 1f,
                glow = 0.5f,
                emissive = true,
                followVelocity = false,
                vx = 0f,
                vy = 0f,
                vz = 0f,
            )
        }

        val outData = allocQuadBuffer(4)
        val sentinelIndices = intArrayOf(99, 98, 97, 96)
        val sentinelDists = floatArrayOf(-1f, -2f, -3f, -4f)
        val written = packFilamentParticleBatch(
            sprites = sprites,
            outData = outData,
            capacity = 4,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            sortBackToFront = FilamentParticleBlendPreset.ADD.requiresBackToFrontSort,
            sortIndicesScratch = sentinelIndices,
            sortDistSqScratch = sentinelDists,
        )

        assertEquals(4, written)
        for (q in yPositions.indices) {
            assertEquals("ADD batch must preserve input slot order at quad $q", yPositions[q], readQuadCenter(outData, q)[1], 1e-4f)
        }
        assertArrayEquals(intArrayOf(99, 98, 97, 96), sentinelIndices)
        assertArrayEquals(floatArrayOf(-1f, -2f, -3f, -4f), sentinelDists, 0f)
    }

    @Test
    fun sortedBatchPreservesContiguousRibbonChainsAndSharedEndpointsWhenMixedWithBillboards() {
        val sprites = ParticleSpriteBuffer(10)
        val ribbonStartFlags = ParticleSpriteBuffer.packFlags(emissive = true, followVelocity = false, ribbon = true, ribbonStart = true)
        val ribbonContFlags = ParticleSpriteBuffer.packFlags(emissive = true, followVelocity = false, ribbon = true, ribbonStart = false)

        // Near billboard (y = 4)
        sprites.add(0f, 4f, 0f, 1f, 0f, 0f, 0.9f, 1f, 1f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)
        // Contiguous 3-node ribbon chain -> 2 connected segments
        sprites.addWithPackedFlags(-2f, 12f, 1f, 0.2f, 0.9f, 0.4f, 0.8f, 0.6f, 0.6f, 0.2f, ribbonStartFlags, 0f, 0f, 0f)
        sprites.addWithPackedFlags(0f, 13f, 2f, 0.4f, 0.7f, 0.8f, 0.8f, 0.7f, 0.7f, 0.3f, ribbonContFlags, 0f, 0f, 0f)
        sprites.addWithPackedFlags(2f, 12f, 3f, 0.8f, 0.3f, 0.9f, 0.8f, 0.8f, 0.8f, 0.4f, ribbonContFlags, 0f, 0f, 0f)
        // Far billboard (y = 24) and mid billboard (y = 14)
        sprites.add(0f, 24f, 0f, 0f, 1f, 0f, 0.9f, 1f, 1f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)
        sprites.add(0f, 14f, 0f, 0f, 0f, 1f, 0.9f, 1f, 1f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)

        val outData = allocQuadBuffer(10)
        val bounds = FloatArray(6)
        val written = packFilamentParticleBatch(
            sprites = sprites,
            outData = outData,
            capacity = 10,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            sortBackToFront = true,
            sortIndicesScratch = IntArray(10),
            sortDistSqScratch = FloatArray(10),
            outBounds = bounds,
        )
        // 2 ribbon segments + 3 billboards = 5 quads.
        assertEquals(5, written)

        // Ribbon segments (quads 0 and 1) must remain contiguous with bit-for-bit shared endpoints.
        val seg0EndLeft = readVertexPos(outData, 0, 3)
        val seg0EndRight = readVertexPos(outData, 0, 2)
        val seg1StartLeft = readVertexPos(outData, 1, 0)
        val seg1StartRight = readVertexPos(outData, 1, 1)
        assertArrayEquals("Ribbon left edge must share exact endpoint", seg0EndLeft, seg1StartLeft, 0f)
        assertArrayEquals("Ribbon right edge must share exact endpoint", seg0EndRight, seg1StartRight, 0f)

        // Billboards (quads 2, 3, 4) must be sorted descending by distance: y=24, y=14, y=4.
        assertEquals(24f, readQuadCenter(outData, 2)[1], 1e-4f)
        assertEquals(14f, readQuadCenter(outData, 3)[1], 1e-4f)
        assertEquals(4f, readQuadCenter(outData, 4)[1], 1e-4f)

        // Bounds must match exact min/max across all 5 written quads.
        val expectedBounds = computeExactBufferBounds(outData, written)
        assertArrayEquals(expectedBounds, bounds, 0f)
    }

    @Test
    fun batchBoundsTightlyEncloseWrittenVerticesAndResetSafelyForEmptyOrCulledBatches() {
        val sprites = ParticleSpriteBuffer(4)
        // Sprite 0: center (10, 20, 30), size (2, 4) -> with rx=(1,0,0), ux=(0,0,1): X in [9, 11], Y=20, Z in [28, 32]
        sprites.add(10f, 20f, 30f, 1f, 1f, 1f, 0.8f, 2f, 4f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)
        // Sprite 1: center (-5, 15, 2), size (2, 2) -> X in [-6, -4], Y=15, Z in [1, 3]
        sprites.add(-5f, 15f, 2f, 1f, 1f, 1f, 0.8f, 2f, 2f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)
        // Sprite 2: alpha-culled (alpha = 0f) at extreme coordinates that must NOT pollute bounds
        sprites.add(999f, 999f, 999f, 1f, 1f, 1f, 0f, 10f, 10f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)

        val outData = allocQuadBuffer(4)
        val bounds = FloatArray(6)
        val written = packFilamentParticleBatch(
            sprites = sprites,
            outData = outData,
            capacity = 4,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            sortBackToFront = true,
            sortIndicesScratch = IntArray(4),
            sortDistSqScratch = FloatArray(4),
            outBounds = bounds,
        )
        assertEquals(2, written)
        assertArrayEquals(floatArrayOf(-6f, 15f, 1f, 11f, 20f, 32f), bounds, 1e-5f)
        assertArrayEquals(computeExactBufferBounds(outData, written), bounds, 0f)

        val box = Box()
        assertTrue(applyParticleBatchBoundsToBox(bounds, box))
        assertArrayEquals(floatArrayOf(2.5f, 17.5f, 16.5f), box.center, 1e-5f)
        assertArrayEquals(floatArrayOf(8.5f, 2.5f, 15.5f), box.halfExtent, 1e-5f)

        // Empty batch must return 0 and reset stale bounds cleanly to zeros.
        val empty = ParticleSpriteBuffer(1)
        assertEquals(
            0,
            packFilamentParticleBatch(
                sprites = empty,
                outData = outData,
                capacity = 4,
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                sortBackToFront = true,
                outBounds = bounds,
            ),
        )
        assertArrayEquals(FloatArray(6), bounds, 0f)

        // Fully alpha-culled batch (alpha <= 0.004 or right at the camera lens) must return 0 and zero bounds.
        bounds[0] = 42f
        val culled = ParticleSpriteBuffer(2)
        culled.add(0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)
        culled.add(10f, 10f, 10f, 1f, 1f, 1f, 0.001f, 1f, 1f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)
        assertEquals(
            0,
            packFilamentParticleBatch(
                sprites = culled,
                outData = outData,
                capacity = 4,
                rx = 1f,
                ry = 0f,
                rz = 0f,
                ux = 0f,
                uy = 0f,
                uz = 1f,
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                sortBackToFront = true,
                outBounds = bounds,
            ),
        )
        assertArrayEquals(FloatArray(6), bounds, 0f)

        // Guardrails on applyParticleBatchBoundsToBox: short, inverted, or non-finite inputs return false.
        assertFalse(applyParticleBatchBoundsToBox(FloatArray(5), box))
        assertFalse(applyParticleBatchBoundsToBox(floatArrayOf(5f, 0f, 0f, 1f, 1f, 1f), box))
        assertFalse(applyParticleBatchBoundsToBox(floatArrayOf(Float.NaN, 0f, 0f, 1f, 1f, 1f), box))
        assertFalse(applyParticleBatchBoundsToBox(floatArrayOf(0f, 0f, 0f, Float.POSITIVE_INFINITY, 1f, 1f), box))
    }

    @Test
    fun sortedPathPreservesScaleClampingNearFadeAndHdrIrradianceModulation() {
        val sprites = ParticleSpriteBuffer(2)
        val nearY = FilamentRenderPolicy.PARTICLE_NEAR_FADE_END_METERS * 0.6f
        // Near sprite with runaway size (100f) and non-emissive color.
        sprites.add(0f, nearY, 0f, 0.5f, 0.5f, 0.5f, 1f, 100f, 100f, 0f, emissive = false, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)
        // Far sprite with emissive glow.
        sprites.add(0f, 30f, 0f, 1f, 0.5f, 0.25f, 0.8f, 2f, 2f, 0.8f, emissive = true, followVelocity = false, vx = 0f, vy = 0f, vz = 0f)

        val outData = allocQuadBuffer(2)
        val written = packFilamentParticleBatch(
            sprites = sprites,
            outData = outData,
            capacity = 2,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            irradianceR = 0.4f,
            irradianceG = 0.5f,
            irradianceB = 0.6f,
            sortBackToFront = true,
            sortIndicesScratch = IntArray(2),
            sortDistSqScratch = FloatArray(2),
        )
        assertEquals(2, written)

        // Quad 0 is the far emissive sprite (y=30), Quad 1 is the near non-emissive clamped sprite (y=nearY).
        assertEquals(30f, readQuadCenter(outData, 0)[1], 1e-4f)
        assertEquals(nearY, readQuadCenter(outData, 1)[1], 1e-4f)

        val clampedWidth = readVertexPos(outData, 1, 1)[0] - readVertexPos(outData, 1, 0)[0]
        assertEquals(FilamentRenderPolicy.sanitizeParticleScale(100f), clampedWidth, 1e-4f)

        val expectedNearAlpha = FilamentRenderPolicy.particleNearCameraAlphaFactor(sqrt(nearY * nearY))
        val nearQuadAlphaOffset = (1 * 4) * ParticleBatch.VERTEX_STRIDE_BYTES + 12 + 6
        assertEquals(expectedNearAlpha, halfBitsToFloat(outData.getShort(nearQuadAlphaOffset)), 2e-3f)

        val farQuadRedOffset = 12
        val expectedFarRed = computeParticleHdrChannel(1f, emissive = true, sceneIrradianceChannel = 0.4f, glow = 0.8f)
        assertEquals(expectedFarRed, halfBitsToFloat(outData.getShort(farQuadRedOffset)), 1e-2f)
    }
}
