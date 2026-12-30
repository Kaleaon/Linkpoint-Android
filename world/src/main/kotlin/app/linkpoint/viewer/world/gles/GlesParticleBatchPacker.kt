package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.ObjectUpdateBlip
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleSpriteBuffer
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.world.countRibbonChainSegments
import app.linkpoint.viewer.world.isRibbonSegmentStart
import app.linkpoint.viewer.world.resolveParticleBillboardBasis
import app.linkpoint.viewer.world.resolveParticleRibbonSideVector
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Draw command sink for [GlesParticleBatchPacker.dispatch].
 *
 * Implementations issue one VBO orphan (`glBufferData(..., null, GL_STREAM_DRAW)`), one contiguous
 * upload (`glBufferSubData(..., 0, ...)`), and indexed offset draws (`glDrawElements(..., offset)`)
 * for each particle batch and the trailing beacon batch.
 */
internal interface GlesParticleDrawSink {
    fun orphanVbo(capacityBytes: Int)

    fun uploadVbo(
        offsetBytes: Int,
        sizeBytes: Int,
        data: ByteBuffer,
    )

    fun drawParticleBatch(
        textureId: UUID,
        blendMode: Int,
        indexCount: Int,
        indexByteOffset: Int,
    )

    fun drawBeacons(
        indexCount: Int,
        indexByteOffset: Int,
    )

    fun drawObjectUpdateBlips(
        indexCount: Int,
        indexByteOffset: Int,
    ) {}
}

/**
 * Pure-Kotlin per-frame vertex packer for GLES particles and sky beacons.
 *
 * Packs all non-empty `(textureId, blendMode)` particle batches (billboards and connected ribbon
 * quad segments) followed by the optional world beacon and frustum-visible category beacons into
 * one contiguous [ByteBuffer] pass, recording non-overlapping `(firstQuad, quadCount)` ranges in
 * reusable primitive scratch arrays so steady-state frames allocate zero heap objects.
 */
internal class GlesParticleBatchPacker(
    val maxParticles: Int = DEFAULT_MAX_PARTICLES,
    val maxBeacons: Int = MAX_BEACON_QUADS,
    val maxBlips: Int = MAX_OBJECT_UPDATE_BLIP_QUADS,
) {
    init {
        require(maxParticles >= 0) { "maxParticles must be >= 0, got $maxParticles" }
        require(maxBeacons >= 0) { "maxBeacons must be >= 0, got $maxBeacons" }
        require(maxBlips >= 0) { "maxBlips must be >= 0, got $maxBlips" }
        require((maxParticles + maxBeacons + maxBlips) * VERTICES_PER_QUAD <= MAX_UNSIGNED_SHORT_VERTICES) {
            "Total vertex count ${(maxParticles + maxBeacons + maxBlips) * VERTICES_PER_QUAD} exceeds 16-bit GL_UNSIGNED_SHORT limit"
        }
    }

    val maxQuads: Int = maxParticles + maxBeacons + maxBlips
    val vertexBufferCapacityBytes: Int = maxQuads * BYTES_PER_QUAD
    val indexBufferCapacityBytes: Int = maxQuads * INDICES_PER_QUAD * INDEX_BYTES

    private var batchTextureIds = arrayOfNulls<UUID>(INITIAL_BATCH_CAPACITY)
    private var batchBlendModes = IntArray(INITIAL_BATCH_CAPACITY)
    private var batchFirstQuads = IntArray(INITIAL_BATCH_CAPACITY)
    private var batchQuadCounts = IntArray(INITIAL_BATCH_CAPACITY)

    private var sortBatchIndex = IntArray(0)
    private var sortSpriteIndex = IntArray(0)
    private var sortBlendModes = IntArray(0)
    private var sortDistSq = FloatArray(0)
    private var sortV0 = FloatArray(0)
    private var sortV1 = FloatArray(0)
    private var sortOrder = IntArray(0)
    private var sortScratch = IntArray(0)
    private val basisScratch = FloatArray(6)

    var particleBatchCount: Int = 0
        private set

    var beaconFirstQuad: Int = 0
        private set

    var beaconQuadCount: Int = 0
        private set

    var blipFirstQuad: Int = 0
        private set

    var blipQuadCount: Int = 0
        private set

    var totalQuads: Int = 0
        private set

    fun batchTextureId(index: Int): UUID {
        require(index in 0 until particleBatchCount) { "Batch index $index out of bounds ($particleBatchCount)" }
        return batchTextureIds[index]!!
    }

    fun batchBlendMode(index: Int): Int {
        require(index in 0 until particleBatchCount) { "Batch index $index out of bounds ($particleBatchCount)" }
        return batchBlendModes[index]
    }

    fun batchFirstQuad(index: Int): Int {
        require(index in 0 until particleBatchCount) { "Batch index $index out of bounds ($particleBatchCount)" }
        return batchFirstQuads[index]
    }

    fun batchQuadCount(index: Int): Int {
        require(index in 0 until particleBatchCount) { "Batch index $index out of bounds ($particleBatchCount)" }
        return batchQuadCounts[index]
    }

    fun batchIndexCount(index: Int): Int = batchQuadCount(index) * INDICES_PER_QUAD

    fun batchIndexByteOffset(index: Int): Int = batchFirstQuad(index) * INDICES_PER_QUAD * INDEX_BYTES

    val beaconIndexCount: Int
        get() = beaconQuadCount * INDICES_PER_QUAD

    val beaconIndexByteOffset: Int
        get() = beaconFirstQuad * INDICES_PER_QUAD * INDEX_BYTES

    /**
     * Populates a static 16-bit `GL_UNSIGNED_SHORT` index buffer with sequential quad triangle
     * indices for `[0, maxQuads)` and flips [outBuffer] for upload.
     */
    fun fillQuadIndices(outBuffer: ByteBuffer) {
        outBuffer.clear()
        for (q in 0 until maxQuads) {
            val base = q * VERTICES_PER_QUAD
            outBuffer.putShort(base.toShort())
            outBuffer.putShort((base + 1).toShort())
            outBuffer.putShort((base + 2).toShort())
            outBuffer.putShort(base.toShort())
            outBuffer.putShort((base + 2).toShort())
            outBuffer.putShort((base + 3).toShort())
        }
        outBuffer.flip()
    }

    /**
     * Packs all active particle batches and beacons for one frame sequentially into [outBuffer],
     * flips [outBuffer] for a single `glBufferSubData` upload, and returns the total quad count.
     */
    fun packFrame(
        outBuffer: ByteBuffer,
        particleBatches: ParticleBatchSet,
        beacon: WorldBeacon?,
        categoryBeacons: List<CategoryBeacon>,
        rx: Float,
        ry: Float,
        rz: Float,
        ux: Float,
        uy: Float,
        uz: Float,
        maxSpritesTotal: Int = maxParticles,
        beaconHalfWidth: Float = WORLD_BEACON_HALF_WIDTH,
        frustumCuller: FrustumCuller? = null,
        camX: Float = 0f,
        camY: Float = 0f,
        camZ: Float = 0f,
        shouldRenderTexture: ((UUID) -> Boolean)? = null,
        objectUpdateBlips: List<ObjectUpdateBlip> = emptyList(),
        nowNanos: Long = 0L,
    ): Int {
        val prevBatchCount = particleBatchCount
        for (i in 0 until prevBatchCount) {
            batchTextureIds[i] = null
        }
        particleBatchCount = 0
        beaconFirstQuad = 0
        beaconQuadCount = 0
        blipFirstQuad = 0
        blipQuadCount = 0
        totalQuads = 0

        outBuffer.clear()
        val effectiveMaxQuads = minOf(maxQuads, outBuffer.capacity() / BYTES_PER_QUAD)
        if (effectiveMaxQuads <= 0) {
            outBuffer.flip()
            return 0
        }

        var nextQuad = 0
        val spriteBudget = minOf(maxSpritesTotal.coerceIn(0, maxParticles), effectiveMaxQuads)
        if (spriteBudget > 0 && particleBatches.isNotEmpty) {
            var spriteCount = 0
            for (b in 0 until particleBatches.batchCount) {
                val sprites = particleBatches.bufferAt(b)
                if (sprites.isEmpty) continue
                if (spriteCount >= spriteBudget) break
                val texId = particleBatches.textureIdAt(b)
                if (AvatarTextureSlots.isInvisibleTexture(texId)) continue
                if (shouldRenderTexture != null && !shouldRenderTexture(texId)) continue
                val batchBlendMode = particleBatches.blendModeAt(b)
                var activeRibbonStart = -1
                var activeRibbonSegments = 0
                val n = sprites.size
                for (i in 0 until n) {
                    if (spriteCount >= spriteBudget) break
                    val flags = sprites.flags(i)
                    if (ParticleSpriteBuffer.isRibbonFlag(flags)) {
                        if (activeRibbonStart < 0 || ParticleSpriteBuffer.isRibbonStartFlag(flags)) {
                            activeRibbonStart = i
                            activeRibbonSegments = countRibbonChainSegments(sprites, i)
                        }
                        if (!isRibbonSegmentStart(sprites, i)) continue
                        val j = i + 1
                        val mx = (sprites.x(i) + sprites.x(j)) * 0.5f - camX
                        val my = (sprites.y(i) + sprites.y(j)) * 0.5f - camY
                        val mz = (sprites.z(i) + sprites.z(j)) * 0.5f - camZ
                        val d2 = mx * mx + my * my + mz * mz
                        val invSegs = 1f / activeRibbonSegments.coerceAtLeast(1).toFloat()
                        val segIdx = i - activeRibbonStart
                        ensureSortCapacity(spriteCount + 1)
                        sortBatchIndex[spriteCount] = b
                        sortSpriteIndex[spriteCount] = i
                        sortBlendModes[spriteCount] = batchBlendMode
                        sortDistSq[spriteCount] = if (d2.isFinite()) d2 else Float.MAX_VALUE
                        sortV0[spriteCount] = segIdx * invSegs
                        sortV1[spriteCount] = (segIdx + 1) * invSegs
                        sortOrder[spriteCount] = spriteCount
                        spriteCount++
                    } else {
                        activeRibbonStart = -1
                        activeRibbonSegments = 0
                        val dx = sprites.x(i) - camX
                        val dy = sprites.y(i) - camY
                        val dz = sprites.z(i) - camZ
                        val d2 = dx * dx + dy * dy + dz * dz
                        ensureSortCapacity(spriteCount + 1)
                        sortBatchIndex[spriteCount] = b
                        sortSpriteIndex[spriteCount] = i
                        sortBlendModes[spriteCount] = batchBlendMode
                        sortDistSq[spriteCount] = if (d2.isFinite()) d2 else Float.MAX_VALUE
                        sortV0[spriteCount] = 0f
                        sortV1[spriteCount] = 1f
                        sortOrder[spriteCount] = spriteCount
                        spriteCount++
                    }
                }
            }

            if (spriteCount > 0) {
                sortIndicesBackToFront(spriteCount)

                val firstIdx = sortOrder[0]
                var runTexId = particleBatches.textureIdAt(sortBatchIndex[firstIdx])
                var runBlendMode = sortBlendModes[firstIdx]
                var runFirstQuad = nextQuad
                var runCount = 0

                for (i in 0 until spriteCount) {
                    val idx = sortOrder[i]
                    val bIdx = sortBatchIndex[idx]
                    val sIdx = sortSpriteIndex[idx]
                    val sprites = particleBatches.bufferAt(bIdx)
                    val texId = particleBatches.textureIdAt(bIdx)
                    val blendMode = sortBlendModes[idx]

                    if (runCount > 0 && (texId != runTexId || blendMode != runBlendMode)) {
                        recordParticleBatch(runTexId, runBlendMode, runFirstQuad, runCount)
                        runTexId = texId
                        runBlendMode = blendMode
                        runFirstQuad = nextQuad
                        runCount = 0
                    }

                    val flags = sprites.flags(sIdx)
                    if (ParticleSpriteBuffer.isRibbonFlag(flags)) {
                        val nextIdx = sIdx + 1
                        val sx0 = sprites.x(sIdx)
                        val sy0 = sprites.y(sIdx)
                        val sz0 = sprites.z(sIdx)
                        val sx1 = sprites.x(nextIdx)
                        val sy1 = sprites.y(nextIdx)
                        val sz1 = sprites.z(nextIdx)
                        val hw0 = sprites.sizeX(sIdx) * 0.5f
                        val hw1 = sprites.sizeX(nextIdx) * 0.5f
                        resolveParticleRibbonSideVector(sprites, sIdx, camX, camY, camZ, rx, ry, rz, basisScratch, outOffset = 0)
                        resolveParticleRibbonSideVector(sprites, nextIdx, camX, camY, camZ, rx, ry, rz, basisScratch, outOffset = 3)
                        val side0x = basisScratch[0] * hw0
                        val side0y = basisScratch[1] * hw0
                        val side0z = basisScratch[2] * hw0
                        val side1x = basisScratch[3] * hw1
                        val side1y = basisScratch[4] * hw1
                        val side1z = basisScratch[5] * hw1
                        val rawGlow0 = sprites.glow(sIdx)
                        val rawGlow1 = sprites.glow(nextIdx)
                        val glow0 = if (rawGlow0.isFinite()) rawGlow0.coerceIn(0f, 1f) else 0f
                        val glow1 = if (rawGlow1.isFinite()) rawGlow1.coerceIn(0f, 1f) else 0f
                        val emissive0 = if (ParticleSpriteBuffer.isEmissiveFlag(flags)) 1f else 0f
                        val emissive1 = if (sprites.isEmissive(nextIdx)) 1f else 0f
                        putRibbonQuad(
                            outBuffer = outBuffer,
                            x0 = sx0 - side0x,
                            y0 = sy0 - side0y,
                            z0 = sz0 - side0z,
                            x1 = sx0 + side0x,
                            y1 = sy0 + side0y,
                            z1 = sz0 + side0z,
                            x2 = sx1 + side1x,
                            y2 = sy1 + side1y,
                            z2 = sz1 + side1z,
                            x3 = sx1 - side1x,
                            y3 = sy1 - side1y,
                            z3 = sz1 - side1z,
                            r0 = sprites.r(sIdx),
                            g0 = sprites.g(sIdx),
                            b0 = sprites.b(sIdx),
                            a0 = sprites.a(sIdx),
                            glow0 = glow0,
                            emissive0 = emissive0,
                            r1 = sprites.r(nextIdx),
                            g1 = sprites.g(nextIdx),
                            b1 = sprites.b(nextIdx),
                            a1 = sprites.a(nextIdx),
                            glow1 = glow1,
                            emissive1 = emissive1,
                            v0 = sortV0[idx],
                            v1 = sortV1[idx],
                        )
                    } else {
                        resolveParticleBillboardBasis(
                            followVelocity = ParticleSpriteBuffer.isFollowVelocityFlag(flags),
                            vx = sprites.vx(sIdx),
                            vy = sprites.vy(sIdx),
                            vz = sprites.vz(sIdx),
                            rx = rx,
                            ry = ry,
                            rz = rz,
                            ux = ux,
                            uy = uy,
                            uz = uz,
                            outBasis = basisScratch,
                        )
                        val brx = basisScratch[0]
                        val bry = basisScratch[1]
                        val brz = basisScratch[2]
                        val bux = basisScratch[3]
                        val buy = basisScratch[4]
                        val buz = basisScratch[5]
                        val sx = sprites.x(sIdx)
                        val sy = sprites.y(sIdx)
                        val sz = sprites.z(sIdx)
                        val hx = sprites.sizeX(sIdx) * 0.5f
                        val hy = sprites.sizeY(sIdx) * 0.5f
                        val rawGlow = sprites.glow(sIdx)
                        val glow = if (rawGlow.isFinite()) rawGlow.coerceIn(0f, 1f) else 0f
                        val emissiveFlag = if (ParticleSpriteBuffer.isEmissiveFlag(flags)) 1f else 0f

                        putQuad(
                            outBuffer,
                            sx - brx * hx - bux * hy,
                            sy - bry * hx - buy * hy,
                            sz - brz * hx - buz * hy,
                            sx + brx * hx - bux * hy,
                            sy + bry * hx - buy * hy,
                            sz + brz * hx - buz * hy,
                            sx + brx * hx + bux * hy,
                            sy + bry * hx + buy * hy,
                            sz + brz * hx + buz * hy,
                            sx - brx * hx + bux * hy,
                            sy - bry * hx + buy * hy,
                            sz - brz * hx + buz * hy,
                            sprites.r(sIdx),
                            sprites.g(sIdx),
                            sprites.b(sIdx),
                            sprites.a(sIdx),
                            glow,
                            emissiveFlag,
                        )
                    }
                    nextQuad++
                    runCount++
                }
                if (runCount > 0) {
                    recordParticleBatch(runTexId, runBlendMode, runFirstQuad, runCount)
                }
            }
        }

        beaconFirstQuad = nextQuad
        var emittedBeacons = 0
        val beaconBudget = minOf(maxBeacons, effectiveMaxQuads - nextQuad)
        if (beacon != null && emittedBeacons < beaconBudget) {
            val bx = beacon.position.x
            val by = beacon.position.y
            val bz = beacon.position.z
            val halfW = WORLD_BEACON_HALF_WIDTH
            val topZ = bz + WORLD_BEACON_HEIGHT_METERS
            putQuad(
                outBuffer,
                bx - rx * halfW,
                by - ry * halfW,
                bz,
                bx + rx * halfW,
                by + ry * halfW,
                bz,
                bx + rx * halfW,
                by + ry * halfW,
                topZ,
                bx - rx * halfW,
                by - ry * halfW,
                topZ,
                0.15f,
                0.92f,
                1.0f,
                0.78f,
                0f,
                1f,
            )
            emittedBeacons++
            nextQuad++
        }
        if (categoryBeacons.isNotEmpty() && emittedBeacons < beaconBudget) {
            val safeHalfW = beaconHalfWidth.coerceIn(0.08f, 1.0f)
            for (i in categoryBeacons.indices) {
                if (emittedBeacons >= beaconBudget) break
                val cb = categoryBeacons[i]
                val bx = cb.position.x
                val by = cb.position.y
                val bz = cb.position.z
                if (frustumCuller != null &&
                    !BeaconClassifier.isColumnVisible(
                        frustumCuller = frustumCuller,
                        x = bx,
                        y = by,
                        z = bz,
                        halfWidthMeters = safeHalfW,
                        heightMeters = CATEGORY_BEACON_HEIGHT_METERS,
                    )
                ) {
                    continue
                }
                val topZ = bz + CATEGORY_BEACON_HEIGHT_METERS
                val cat = cb.category
                putQuad(
                    outBuffer,
                    bx - rx * safeHalfW,
                    by - ry * safeHalfW,
                    bz,
                    bx + rx * safeHalfW,
                    by + ry * safeHalfW,
                    bz,
                    bx + rx * safeHalfW,
                    by + ry * safeHalfW,
                    topZ,
                    bx - rx * safeHalfW,
                    by - ry * safeHalfW,
                    topZ,
                    cat.r,
                    cat.g,
                    cat.b,
                    cat.a,
                    0f,
                    1f,
                )
                emittedBeacons++
                nextQuad++
            }
        }

        beaconQuadCount = emittedBeacons
        blipFirstQuad = nextQuad
        var emittedBlips = 0
        val blipBudget = minOf(maxBlips, effectiveMaxQuads - nextQuad)
        if (objectUpdateBlips.isNotEmpty() && emittedBlips < blipBudget) {
            val halfSize = OBJECT_UPDATE_BLIP_HALF_SIZE_METERS
            val rightX = rx * halfSize
            val rightY = ry * halfSize
            val rightZ = rz * halfSize
            val upX = ux * halfSize
            val upY = uy * halfSize
            val upZ = uz * halfSize
            for (i in objectUpdateBlips.indices) {
                if (emittedBlips >= blipBudget) break
                val blip = objectUpdateBlips[i]
                val alpha = blip.resolveAlpha(nowNanos)
                if (alpha <= 0f) continue
                val cx = blip.x
                val cy = blip.y
                val cz = blip.resolveWorldZ(nowNanos)
                val kind = blip.kind
                putQuad(
                    outBuffer,
                    cx - rightX - upX,
                    cy - rightY - upY,
                    cz - rightZ - upZ,
                    cx + rightX - upX,
                    cy + rightY - upY,
                    cz + rightZ - upZ,
                    cx + rightX + upX,
                    cy + rightY + upY,
                    cz + rightZ + upZ,
                    cx - rightX + upX,
                    cy - rightY + upY,
                    cz - rightZ + upZ,
                    kind.r,
                    kind.g,
                    kind.b,
                    alpha,
                    0f,
                    1f,
                )
                emittedBlips++
                nextQuad++
            }
        }
        blipQuadCount = emittedBlips
        totalQuads = nextQuad
        outBuffer.flip()
        return totalQuads
    }

    /**
     * Dispatches one VBO orphan, one VBO upload at offset 0, and offset-indexed draw commands for
     * every recorded particle batch followed by the beacon batch and always-on-top object update blips.
     * No-ops when [totalQuads] is 0.
     */
    fun dispatch(
        data: ByteBuffer,
        sink: GlesParticleDrawSink,
    ) {
        if (totalQuads <= 0) return
        sink.orphanVbo(vertexBufferCapacityBytes)
        sink.uploadVbo(0, data.remaining(), data)
        for (i in 0 until particleBatchCount) {
            sink.drawParticleBatch(
                textureId = batchTextureIds[i]!!,
                blendMode = batchBlendModes[i],
                indexCount = batchQuadCounts[i] * INDICES_PER_QUAD,
                indexByteOffset = batchFirstQuads[i] * INDICES_PER_QUAD * INDEX_BYTES,
            )
        }
        if (beaconQuadCount > 0) {
            sink.drawBeacons(
                indexCount = beaconQuadCount * INDICES_PER_QUAD,
                indexByteOffset = beaconFirstQuad * INDICES_PER_QUAD * INDEX_BYTES,
            )
        }
        if (blipQuadCount > 0) {
            sink.drawObjectUpdateBlips(
                indexCount = blipQuadCount * INDICES_PER_QUAD,
                indexByteOffset = blipFirstQuad * INDICES_PER_QUAD * INDEX_BYTES,
            )
        }
    }

    private fun ensureSortCapacity(required: Int) {
        if (required <= sortOrder.size) return
        var nextCapacity = if (sortOrder.isEmpty()) INITIAL_SORT_CAPACITY else sortOrder.size
        while (nextCapacity < required) {
            nextCapacity *= 2
        }
        nextCapacity = minOf(nextCapacity, maxParticles.coerceAtLeast(required))
        sortBatchIndex = sortBatchIndex.copyOf(nextCapacity)
        sortSpriteIndex = sortSpriteIndex.copyOf(nextCapacity)
        sortBlendModes = sortBlendModes.copyOf(nextCapacity)
        sortDistSq = sortDistSq.copyOf(nextCapacity)
        sortV0 = sortV0.copyOf(nextCapacity)
        sortV1 = sortV1.copyOf(nextCapacity)
        sortOrder = sortOrder.copyOf(nextCapacity)
        sortScratch = sortScratch.copyOf(nextCapacity)
    }

    /**
     * Stable, allocation-free bottom-up merge sort ordering [sortOrder] `[0, count)` by descending
     * [sortDistSq] (back-to-front relative to the camera).
     */
    private fun sortIndicesBackToFront(count: Int) {
        if (count <= 1) return
        var src = sortOrder
        var dst = sortScratch
        var width = 1
        while (width < count) {
            var left = 0
            while (left < count) {
                val mid = minOf(left + width, count)
                val right = minOf(left + width * 2, count)
                var i = left
                var j = mid
                var k = left
                while (i < mid && j < right) {
                    val idxI = src[i]
                    val idxJ = src[j]
                    if (sortDistSq[idxI] >= sortDistSq[idxJ]) {
                        dst[k++] = idxI
                        i++
                    } else {
                        dst[k++] = idxJ
                        j++
                    }
                }
                while (i < mid) dst[k++] = src[i++]
                while (j < right) dst[k++] = src[j++]
                left = right
            }
            val tmp = src
            src = dst
            dst = tmp
            width = width shl 1
        }
        if (src !== sortOrder) {
            src.copyInto(sortOrder, destinationOffset = 0, startIndex = 0, endIndex = count)
        }
    }

    private fun recordParticleBatch(
        textureId: UUID,
        blendMode: Int,
        firstQuad: Int,
        quadCount: Int,
    ) {
        val idx = particleBatchCount
        if (idx >= batchTextureIds.size) {
            val nextCapacity = batchTextureIds.size * 2
            batchTextureIds = batchTextureIds.copyOf(nextCapacity)
            batchBlendModes = batchBlendModes.copyOf(nextCapacity)
            batchFirstQuads = batchFirstQuads.copyOf(nextCapacity)
            batchQuadCounts = batchQuadCounts.copyOf(nextCapacity)
        }
        batchTextureIds[idx] = textureId
        batchBlendModes[idx] = blendMode
        batchFirstQuads[idx] = firstQuad
        batchQuadCounts[idx] = quadCount
        particleBatchCount = idx + 1
    }

    private fun putRibbonQuad(
        outBuffer: ByteBuffer,
        x0: Float,
        y0: Float,
        z0: Float,
        x1: Float,
        y1: Float,
        z1: Float,
        x2: Float,
        y2: Float,
        z2: Float,
        x3: Float,
        y3: Float,
        z3: Float,
        r0: Float,
        g0: Float,
        b0: Float,
        a0: Float,
        glow0: Float,
        emissive0: Float,
        r1: Float,
        g1: Float,
        b1: Float,
        a1: Float,
        glow1: Float,
        emissive1: Float,
        v0: Float,
        v1: Float,
    ) {
        outBuffer
            .putFloat(x0)
            .putFloat(y0)
            .putFloat(z0)
            .putFloat(r0)
            .putFloat(g0)
            .putFloat(b0)
            .putFloat(a0)
            .putFloat(0f)
            .putFloat(v0)
            .putFloat(glow0)
            .putFloat(emissive0)
        outBuffer
            .putFloat(x1)
            .putFloat(y1)
            .putFloat(z1)
            .putFloat(r0)
            .putFloat(g0)
            .putFloat(b0)
            .putFloat(a0)
            .putFloat(1f)
            .putFloat(v0)
            .putFloat(glow0)
            .putFloat(emissive0)
        outBuffer
            .putFloat(x2)
            .putFloat(y2)
            .putFloat(z2)
            .putFloat(r1)
            .putFloat(g1)
            .putFloat(b1)
            .putFloat(a1)
            .putFloat(1f)
            .putFloat(v1)
            .putFloat(glow1)
            .putFloat(emissive1)
        outBuffer
            .putFloat(x3)
            .putFloat(y3)
            .putFloat(z3)
            .putFloat(r1)
            .putFloat(g1)
            .putFloat(b1)
            .putFloat(a1)
            .putFloat(0f)
            .putFloat(v1)
            .putFloat(glow1)
            .putFloat(emissive1)
    }

    private fun putQuad(
        outBuffer: ByteBuffer,
        x0: Float,
        y0: Float,
        z0: Float,
        x1: Float,
        y1: Float,
        z1: Float,
        x2: Float,
        y2: Float,
        z2: Float,
        x3: Float,
        y3: Float,
        z3: Float,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
        glow: Float,
        emissive: Float,
    ) {
        outBuffer
            .putFloat(x0)
            .putFloat(y0)
            .putFloat(z0)
            .putFloat(r)
            .putFloat(g)
            .putFloat(b)
            .putFloat(a)
            .putFloat(0f)
            .putFloat(0f)
            .putFloat(glow)
            .putFloat(emissive)
        outBuffer
            .putFloat(x1)
            .putFloat(y1)
            .putFloat(z1)
            .putFloat(r)
            .putFloat(g)
            .putFloat(b)
            .putFloat(a)
            .putFloat(1f)
            .putFloat(0f)
            .putFloat(glow)
            .putFloat(emissive)
        outBuffer
            .putFloat(x2)
            .putFloat(y2)
            .putFloat(z2)
            .putFloat(r)
            .putFloat(g)
            .putFloat(b)
            .putFloat(a)
            .putFloat(1f)
            .putFloat(1f)
            .putFloat(glow)
            .putFloat(emissive)
        outBuffer
            .putFloat(x3)
            .putFloat(y3)
            .putFloat(z3)
            .putFloat(r)
            .putFloat(g)
            .putFloat(b)
            .putFloat(a)
            .putFloat(0f)
            .putFloat(1f)
            .putFloat(glow)
            .putFloat(emissive)
    }

    companion object {
        const val VERTEX_STRIDE_BYTES: Int = 12 + 16 + 8 + 8 // pos3f + color4f + uv2f + params2f(glow, emissive)
        const val VERTICES_PER_QUAD: Int = 4
        const val INDICES_PER_QUAD: Int = 6
        const val INDEX_BYTES: Int = 2 // GL_UNSIGNED_SHORT
        const val BYTES_PER_QUAD: Int = VERTICES_PER_QUAD * VERTEX_STRIDE_BYTES
        const val MAX_UNSIGNED_SHORT_VERTICES: Int = 65_535
        const val DEFAULT_MAX_PARTICLES: Int = 1536
        const val MAX_BEACON_QUADS: Int = 1 + BeaconClassifier.DEFAULT_MAX_BEACONS
        const val MAX_OBJECT_UPDATE_BLIP_QUADS: Int = ObjectUpdateBlip.MAX_ACTIVE_BLIPS
        const val OBJECT_UPDATE_BLIP_HALF_SIZE_METERS: Float = 0.12f
        const val WORLD_BEACON_HALF_WIDTH: Float = 0.22f
        const val WORLD_BEACON_HEIGHT_METERS: Float = 96f
        private const val INITIAL_BATCH_CAPACITY: Int = 32
        private const val INITIAL_SORT_CAPACITY: Int = 64
    }
}
