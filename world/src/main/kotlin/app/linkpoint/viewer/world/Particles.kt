@file:Suppress("ktlint:standard:filename")

package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSpriteBuffer
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.sqrt

private const val SRGB_LUT_STEPS = 1024

/**
 * Precomputed float sRGB EOTF lookup table (1,025 entries over `[0, 1]`) with linear
 * interpolation, eliminating per-channel `Double.pow(2.4)` calls during particle packing
 * with `< 1e-6` max error relative to the exact IEC 61966-2-1 curve.
 */
private val SRGB_TO_LINEAR_LUT: FloatArray = FloatArray(SRGB_LUT_STEPS + 1) { i ->
    val c = i.toDouble() / SRGB_LUT_STEPS
    if (c <= 0.04045) {
        (c / 12.92).toFloat()
    } else {
        ((c + 0.055) / 1.055).pow(2.4).toFloat()
    }
}

/** Converts a single sRGB color channel in `[0, 1]` to linear light. */
internal fun srgbToLinearChannel(c: Float): Float {
    if (!c.isFinite() || c <= 0f) return 0f
    if (c >= 1f) return 1f
    val scaled = c * SRGB_LUT_STEPS
    val idx = scaled.toInt()
    if (idx >= SRGB_LUT_STEPS) return 1f
    val frac = scaled - idx
    val lo = SRGB_TO_LINEAR_LUT[idx]
    return lo + (SRGB_TO_LINEAR_LUT[idx + 1] - lo) * frac
}

/**
 * Computes linear scene irradiance `(ambient + sun * 0.5)` for non-emissive particle billboards,
 * clamped to a physically plausible floor so midnight smoke remains dimly legible.
 */
internal fun computeParticleSceneIrradiance(
    ambient: FloatArray,
    lightColor: FloatArray,
    outIrradiance: FloatArray,
) {
    for (i in 0..2) {
        val a = if (i < ambient.size && ambient[i].isFinite()) ambient[i].coerceAtLeast(0f) else 0f
        val l = if (i < lightColor.size && lightColor[i].isFinite()) lightColor[i].coerceAtLeast(0f) else 0f
        outIrradiance[i] = (a + l * 0.5f).coerceIn(
            ParticleBatch.MIN_NON_EMISSIVE_IRRADIANCE,
            ParticleBatch.MAX_SCENE_IRRADIANCE,
        )
    }
}

/**
 * Computes linear HDR radiance for one particle RGB channel: converts sRGB to linear, modulates
 * non-emissive particles by scene irradiance, and applies the HDR glow bloom boost.
 */
internal fun computeParticleHdrChannel(
    srgbChannel: Float,
    emissive: Boolean,
    sceneIrradianceChannel: Float,
    glow: Float,
): Float {
    val linear = srgbToLinearChannel(srgbChannel)
    val lit = if (emissive) {
        linear
    } else {
        val safeIrradiance = if (sceneIrradianceChannel.isFinite()) {
            sceneIrradianceChannel.coerceAtLeast(ParticleBatch.MIN_NON_EMISSIVE_IRRADIANCE)
        } else {
            ParticleBatch.MIN_NON_EMISSIVE_IRRADIANCE
        }
        linear * safeIrradiance
    }
    val safeGlow = if (glow.isFinite()) glow.coerceIn(0f, 1f) else 0f
    return lit * (1f + safeGlow * ParticleBatch.PARTICLE_GLOW_BLOOM_GAIN)
}

/**
 * Resolves the orthonormal quad basis `(rotR, rotU)` in the camera plane into [outBasis]
 * (`[rotRx, rotRy, rotRz, rotUx, rotUy, rotUz]`). When [followVelocity] is true and the velocity
 * projection onto `(R, U)` exceeds epsilon, aligns `+Y` (`rotU`) with the projected velocity vector.
 */
internal fun resolveParticleBillboardBasis(
    followVelocity: Boolean,
    vx: Float,
    vy: Float,
    vz: Float,
    rx: Float,
    ry: Float,
    rz: Float,
    ux: Float,
    uy: Float,
    uz: Float,
    outBasis: FloatArray,
) {
    if (followVelocity) {
        val projR = vx * rx + vy * ry + vz * rz
        val projU = vx * ux + vy * uy + vz * uz
        val lenSq = projR * projR + projU * projU
        if (lenSq.isFinite() && lenSq > ParticleBatch.VELOCITY_ALIGN_EPSILON_SQ) {
            val invLen = 1f / sqrt(lenSq)
            val dirR = projR * invLen
            val dirU = projU * invLen
            // rotR = dirU * R - dirR * U; rotU = dirR * R + dirU * U
            outBasis[0] = dirU * rx - dirR * ux
            outBasis[1] = dirU * ry - dirR * uy
            outBasis[2] = dirU * rz - dirR * uz
            outBasis[3] = dirR * rx + dirU * ux
            outBasis[4] = dirR * ry + dirU * uy
            outBasis[5] = dirR * rz + dirU * uz
            return
        }
    }
    outBasis[0] = rx
    outBasis[1] = ry
    outBasis[2] = rz
    outBasis[3] = ux
    outBasis[4] = uy
    outBasis[5] = uz
}

/**
 * Gates soft-particle depth fade to Standard/High tiers when a scene depth texture is available,
 * optional post-FX is allowed, and neither Battery Saver, GPU overload, thermal throttling, nor
 * the adaptive governor's CONSERVE budget is active.
 */
internal fun shouldEnableParticleSoftDepthFade(
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean,
    conserveBudget: Boolean,
    hasSceneDepthTexture: Boolean,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    allowOptionalPostFx: Boolean = true,
): Boolean = hasSceneDepthTexture &&
    deviceTier != DeviceTier.CONSTRAINED &&
    !batterySaverEnabled &&
    !conserveBudget &&
    !gpuOverloaded &&
    !thermalThrottling &&
    allowOptionalPostFx

/**
 * Per-[DeviceTier] capacity limits for Filament [ParticleBatch] allocations.
 */
internal data class FilamentParticleBufferLimits(
    val batchCapacity: Int,
    val maxBatches: Int,
) {
    /** Combined GPU VB/IB + 3-slot [DirectVertexBufferRing] bytes per allocated [ParticleBatch]. */
    val estimatedBytesPerBatch: Int
        get() {
            val vertexBytes = batchCapacity * ParticleBatch.VERTICES_PER_QUAD * ParticleBatch.VERTEX_STRIDE_BYTES
            val indexBytes = batchCapacity * ParticleBatch.INDICES_PER_QUAD * ParticleBatch.INDEX_BYTES
            val ringBytes = vertexBytes * DirectVertexBufferRing.DEFAULT_SLOT_COUNT
            return vertexBytes + indexBytes + ringBytes
        }

    /** Peak combined GPU + direct native bytes if all [maxBatches] slots are resident simultaneously. */
    val estimatedPeakBytes: Int
        get() = estimatedBytesPerBatch * maxBatches
}

/**
 * Scales Filament [ParticleBatch] per-batch quad capacity and maximum concurrent batch count from
 * [DeviceTierDefaults.maxParticles], keeping every batch within the global particle ceiling on
 * [DeviceTier.CONSTRAINED] while preserving existing [DeviceTier.HIGH_END] ceilings.
 */
internal fun resolveFilamentParticleBufferLimits(deviceTier: DeviceTier): FilamentParticleBufferLimits {
    val maxParticles = DeviceTierDefaults.forTier(deviceTier).maxParticles
    val batchCapacity = maxParticles.coerceIn(1, ParticleBatch.DEFAULT_CAPACITY)
    val highEndMaxParticles = DeviceTierDefaults.HIGH_END.maxParticles.coerceAtLeast(1)
    val maxBatches =
        ((maxParticles * ParticleBatch.HIGH_END_MAX_BATCHES) / highEndMaxParticles)
            .coerceIn(ParticleBatch.MIN_BATCHES, ParticleBatch.HIGH_END_MAX_BATCHES)
    return FilamentParticleBufferLimits(
        batchCapacity = batchCapacity,
        maxBatches = maxBatches,
    )
}

/**
 * Rotates CPU vertex writes across a fixed ring of persistent native-order direct [ByteBuffer]
 * slots so Filament's asynchronous `setBufferAt` uploads never race with subsequent frames while
 * keeping steady-state updates allocation-free.
 */
internal class DirectVertexBufferRing(
    val byteCapacity: Int,
    val slotCount: Int = DEFAULT_SLOT_COUNT,
) {
    private var slots: Array<ByteBuffer>?
    private var nextIndex: Int = 0

    init {
        require(byteCapacity > 0) { "byteCapacity must be positive (was $byteCapacity)" }
        require(slotCount >= 2) { "slotCount must be at least 2 (was $slotCount)" }
        slots = Array(slotCount) {
            ByteBuffer.allocateDirect(byteCapacity).order(ByteOrder.nativeOrder())
        }
    }

    fun acquire(): ByteBuffer {
        val ring = checkNotNull(slots) { "DirectVertexBufferRing has been released" }
        val buf = ring[nextIndex]
        nextIndex = (nextIndex + 1) % ring.size
        buf.clear()
        return buf
    }

    fun release() {
        slots = null
        nextIndex = 0
    }

    companion object {
        const val DEFAULT_SLOT_COUNT: Int = 3
    }
}

/**
 * Canonical precompiled Filament particle blend presets used to map LSL `PSYS_PART_BF_*` pairs
 * onto a compact set of `.filamat` materials without compiling a combinatorial blend matrix.
 */
enum class FilamentParticleBlendPreset {
    TRANSPARENT,
    ADD,
    MULTIPLY,
    SCREEN,
    ;

    /**
     * Whether this blend preset is order-dependent and requires back-to-front sorting
     * (`TRANSPARENT` and `MULTIPLY`), versus commutative presets (`ADD` and `SCREEN`) that can
     * bypass sorting.
     */
    val requiresBackToFrontSort: Boolean
        get() = when (this) {
            TRANSPARENT, MULTIPLY -> true
            ADD, SCREEN -> false
        }
}

/**
 * Maps a packed LSL `(blendFuncSource, blendFuncDest)` [blendMode] onto the nearest canonical
 * [FilamentParticleBlendPreset], completely independent of `PSYS_PART_EMISSIVE_MASK`.
 */
internal fun resolveFilamentParticleBlendPreset(blendMode: Int): FilamentParticleBlendPreset {
    val src = ParticleParams.unpackBlendFuncSource(blendMode)
    val dst = ParticleParams.unpackBlendFuncDest(blendMode)
    return when {
        dst == ParticleParams.BF_ONE &&
            (
                src == ParticleParams.BF_ONE ||
                    src == ParticleParams.BF_SOURCE_ALPHA ||
                    src == ParticleParams.BF_SOURCE_COLOR
                ) -> FilamentParticleBlendPreset.ADD

        (src == ParticleParams.BF_ONE && dst == ParticleParams.BF_ONE_MINUS_SOURCE_COLOR) ||
            (src == ParticleParams.BF_ONE_MINUS_DEST_COLOR && dst == ParticleParams.BF_ONE) ||
            (src == ParticleParams.BF_ONE_MINUS_DEST_COLOR && dst == ParticleParams.BF_ONE_MINUS_SOURCE_COLOR) ||
            (src == ParticleParams.BF_SOURCE_ALPHA && dst == ParticleParams.BF_ONE_MINUS_SOURCE_COLOR) -> FilamentParticleBlendPreset.SCREEN

        (src == ParticleParams.BF_DEST_COLOR && dst == ParticleParams.BF_ZERO) ||
            (src == ParticleParams.BF_ZERO && dst == ParticleParams.BF_SOURCE_COLOR) ||
            (src == ParticleParams.BF_DEST_COLOR && dst == ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA) ||
            (src == ParticleParams.BF_DEST_COLOR && dst == ParticleParams.BF_SOURCE_COLOR) ||
            (src == ParticleParams.BF_ZERO && dst == ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA) ||
            (src == ParticleParams.BF_ZERO && dst == ParticleParams.BF_ONE_MINUS_SOURCE_COLOR) -> FilamentParticleBlendPreset.MULTIPLY

        else -> FilamentParticleBlendPreset.TRANSPARENT
    }
}

/** Returns `true` when [index] starts a connected ribbon segment to `index + 1` in [sprites]. */
internal fun isRibbonSegmentStart(sprites: ParticleSpriteBuffer, index: Int): Boolean {
    if (index < 0 || index + 1 >= sprites.size) return false
    val f0 = sprites.flags(index)
    if (!ParticleSpriteBuffer.isRibbonFlag(f0)) return false
    val f1 = sprites.flags(index + 1)
    return ParticleSpriteBuffer.isRibbonFlag(f1) && !ParticleSpriteBuffer.isRibbonStartFlag(f1)
}

/**
 * Computes the unit camera-aligned ribbon side vector `(sx, sy, sz)` for ribbon node [nodeIndex]
 * into `outSide[outOffset..outOffset+2]`. Because the tangent at each interior node is computed
 * solely from that node's chain neighbors, adjacent quad segments `(k-1 -> k)` and `(k -> k+1)`
 * share bit-for-bit identical endpoint vertices without gaps.
 */
internal fun resolveParticleRibbonSideVector(
    sprites: ParticleSpriteBuffer,
    nodeIndex: Int,
    camX: Float,
    camY: Float,
    camZ: Float,
    rx: Float,
    ry: Float,
    rz: Float,
    outSide: FloatArray,
    outOffset: Int = 0,
) {
    val count = sprites.size
    val flags = sprites.flags(nodeIndex)
    val hasPrev = nodeIndex > 0 &&
        !ParticleSpriteBuffer.isRibbonStartFlag(flags) &&
        ParticleSpriteBuffer.isRibbonFlag(sprites.flags(nodeIndex - 1))
    val hasNext = nodeIndex + 1 < count &&
        ParticleSpriteBuffer.isRibbonFlag(sprites.flags(nodeIndex + 1)) &&
        !ParticleSpriteBuffer.isRibbonStartFlag(sprites.flags(nodeIndex + 1))

    val px = sprites.x(nodeIndex)
    val py = sprites.y(nodeIndex)
    val pz = sprites.z(nodeIndex)

    var tx = 0f
    var ty = 0f
    var tz = 0f
    if (hasPrev && hasNext) {
        tx = sprites.x(nodeIndex + 1) - sprites.x(nodeIndex - 1)
        ty = sprites.y(nodeIndex + 1) - sprites.y(nodeIndex - 1)
        tz = sprites.z(nodeIndex + 1) - sprites.z(nodeIndex - 1)
        if (tx * tx + ty * ty + tz * tz <= ParticleBatch.VELOCITY_ALIGN_EPSILON_SQ) {
            tx = sprites.x(nodeIndex + 1) - px
            ty = sprites.y(nodeIndex + 1) - py
            tz = sprites.z(nodeIndex + 1) - pz
        }
        if (tx * tx + ty * ty + tz * tz <= ParticleBatch.VELOCITY_ALIGN_EPSILON_SQ) {
            tx = px - sprites.x(nodeIndex - 1)
            ty = py - sprites.y(nodeIndex - 1)
            tz = pz - sprites.z(nodeIndex - 1)
        }
    } else if (hasNext) {
        tx = sprites.x(nodeIndex + 1) - px
        ty = sprites.y(nodeIndex + 1) - py
        tz = sprites.z(nodeIndex + 1) - pz
    } else if (hasPrev) {
        tx = px - sprites.x(nodeIndex - 1)
        ty = py - sprites.y(nodeIndex - 1)
        tz = pz - sprites.z(nodeIndex - 1)
    }

    val vx = camX - px
    val vy = camY - py
    val vz = camZ - pz
    val cx = ty * vz - tz * vy
    val cy = tz * vx - tx * vz
    val cz = tx * vy - ty * vx
    val lenSq = cx * cx + cy * cy + cz * cz
    if (lenSq.isFinite() && lenSq > ParticleBatch.VELOCITY_ALIGN_EPSILON_SQ) {
        val invLen = 1f / sqrt(lenSq)
        outSide[outOffset] = cx * invLen
        outSide[outOffset + 1] = cy * invLen
        outSide[outOffset + 2] = cz * invLen
    } else {
        outSide[outOffset] = rx
        outSide[outOffset + 1] = ry
        outSide[outOffset + 2] = rz
    }
}

/**
 * Counts the number of connected ribbon segments in the chain starting at [chainStart] within
 * [sprites]. Returns `0` when the chain has fewer than 2 nodes.
 */
internal fun countRibbonChainSegments(sprites: ParticleSpriteBuffer, chainStart: Int): Int {
    val count = sprites.size
    var end = chainStart
    while (end + 1 < count) {
        val nextFlags = sprites.flags(end + 1)
        if (!ParticleSpriteBuffer.isRibbonFlag(nextFlags) || ParticleSpriteBuffer.isRibbonStartFlag(nextFlags)) {
            break
        }
        end++
    }
    return end - chainStart
}

/**
 * Sorts `indices[0 until count]` and `distSq[0 until count]` in-place in descending squared
 * camera-distance order (farthest first), breaking ties deterministically by ascending sprite
 * index. Uses insertion sort for small batches and in-place heapsort for larger batches so
 * sorting allocates zero heap objects and guarantees `O(n log n)` worst-case time.
 */
internal fun sortBillboardSpritesBackToFront(
    indices: IntArray,
    distSq: FloatArray,
    count: Int,
) {
    if (count <= 1) return
    if (count <= BILLBOARD_INSERTION_SORT_THRESHOLD) {
        for (i in 1 until count) {
            val keyIdx = indices[i]
            val keyDist = distSq[i]
            var j = i - 1
            while (j >= 0 && comesAfterBackToFront(distSq[j], indices[j], keyDist, keyIdx)) {
                indices[j + 1] = indices[j]
                distSq[j + 1] = distSq[j]
                j--
            }
            indices[j + 1] = keyIdx
            distSq[j + 1] = keyDist
        }
        return
    }
    // Build a max-heap under comesAfterBackToFront so the nearest sprite (last in draw order) sits
    // at the root and is popped to the tail on each extraction step.
    for (start in (count ushr 1) - 1 downTo 0) {
        siftDownBackToFront(indices, distSq, start, count)
    }
    for (end in count - 1 downTo 1) {
        val tmpIdx = indices[0]
        indices[0] = indices[end]
        indices[end] = tmpIdx
        val tmpDist = distSq[0]
        distSq[0] = distSq[end]
        distSq[end] = tmpDist
        siftDownBackToFront(indices, distSq, 0, end)
    }
}

private const val BILLBOARD_INSERTION_SORT_THRESHOLD = 24

private fun comesAfterBackToFront(
    distA: Float,
    idxA: Int,
    distB: Float,
    idxB: Int,
): Boolean = distA < distB || (distA == distB && idxA > idxB)

private fun siftDownBackToFront(
    indices: IntArray,
    distSq: FloatArray,
    start: Int,
    heapSize: Int,
) {
    var root = start
    while (true) {
        val left = (root shl 1) + 1
        if (left >= heapSize) break
        var target = root
        if (comesAfterBackToFront(distSq[left], indices[left], distSq[target], indices[target])) {
            target = left
        }
        val right = left + 1
        if (right < heapSize &&
            comesAfterBackToFront(distSq[right], indices[right], distSq[target], indices[target])
        ) {
            target = right
        }
        if (target == root) break
        val tmpIdx = indices[root]
        indices[root] = indices[target]
        indices[target] = tmpIdx
        val tmpDist = distSq[root]
        distSq[root] = distSq[target]
        distSq[target] = tmpDist
        root = target
    }
}

/**
 * Applies tight world-space `[minX, minY, minZ, maxX, maxY, maxZ]` bounds to a reusable Filament
 * [Box] via `setCenter` and `setHalfExtent`. Returns `false` if [minMaxBounds] has fewer than 6
 * elements or contains non-finite or inverted coordinates.
 */
internal fun applyParticleBatchBoundsToBox(
    minMaxBounds: FloatArray,
    targetBox: Box,
): Boolean {
    if (minMaxBounds.size < 6) return false
    val minX = minMaxBounds[0]
    val minY = minMaxBounds[1]
    val minZ = minMaxBounds[2]
    val maxX = minMaxBounds[3]
    val maxY = minMaxBounds[4]
    val maxZ = minMaxBounds[5]
    if (!minX.isFinite() || !minY.isFinite() || !minZ.isFinite() ||
        !maxX.isFinite() || !maxY.isFinite() || !maxZ.isFinite() ||
        minX > maxX || minY > maxY || minZ > maxZ
    ) {
        return false
    }
    targetBox.setCenter(
        (minX + maxX) * 0.5f,
        (minY + maxY) * 0.5f,
        (minZ + maxZ) * 0.5f,
    )
    targetBox.setHalfExtent(
        ((maxX - minX) * 0.5f).coerceAtLeast(0f),
        ((maxY - minY) * 0.5f).coerceAtLeast(0f),
        ((maxZ - minZ) * 0.5f).coerceAtLeast(0f),
    )
    return true
}

private fun expandParticleBounds(
    bounds: FloatArray,
    x: Float,
    y: Float,
    z: Float,
) {
    if (x < bounds[0]) bounds[0] = x
    if (y < bounds[1]) bounds[1] = y
    if (z < bounds[2]) bounds[2] = z
    if (x > bounds[3]) bounds[3] = x
    if (y > bounds[4]) bounds[4] = y
    if (z > bounds[5]) bounds[5] = z
}

private fun emitBillboardQuad(
    sprites: ParticleSpriteBuffer,
    spriteIndex: Int,
    effectiveAlpha: Float,
    outData: ByteBuffer,
    rx: Float,
    ry: Float,
    rz: Float,
    ux: Float,
    uy: Float,
    uz: Float,
    irradianceR: Float,
    irradianceG: Float,
    irradianceB: Float,
    basisScratch: FloatArray,
    outBounds: FloatArray?,
) {
    val flags = sprites.flags(spriteIndex)
    val sx = sprites.x(spriteIndex)
    val sy = sprites.y(spriteIndex)
    val sz = sprites.z(spriteIndex)
    val hx = FilamentRenderPolicy.sanitizeParticleScale(sprites.sizeX(spriteIndex)) * 0.5f
    val hy = FilamentRenderPolicy.sanitizeParticleScale(sprites.sizeY(spriteIndex)) * 0.5f
    val emissive = ParticleSpriteBuffer.isEmissiveFlag(flags)
    val followVelocity = ParticleSpriteBuffer.isFollowVelocityFlag(flags)
    val glow = sprites.glow(spriteIndex)
    val rHalf = floatToHalfBits(computeParticleHdrChannel(sprites.r(spriteIndex), emissive, irradianceR, glow))
    val gHalf = floatToHalfBits(computeParticleHdrChannel(sprites.g(spriteIndex), emissive, irradianceG, glow))
    val bHalf = floatToHalfBits(computeParticleHdrChannel(sprites.b(spriteIndex), emissive, irradianceB, glow))
    val aHalf = floatToHalfBits(effectiveAlpha)

    resolveParticleBillboardBasis(
        followVelocity = followVelocity,
        vx = sprites.vx(spriteIndex),
        vy = sprites.vy(spriteIndex),
        vz = sprites.vz(spriteIndex),
        rx = rx,
        ry = ry,
        rz = rz,
        ux = ux,
        uy = uy,
        uz = uz,
        outBasis = basisScratch,
    )
    val rxH = basisScratch[0] * hx
    val ryH = basisScratch[1] * hx
    val rzH = basisScratch[2] * hx
    val uxH = basisScratch[3] * hy
    val uyH = basisScratch[4] * hy
    val uzH = basisScratch[5] * hy

    val x0 = sx - rxH - uxH
    val y0 = sy - ryH - uyH
    val z0 = sz - rzH - uzH
    val x1 = sx + rxH - uxH
    val y1 = sy + ryH - uyH
    val z1 = sz + rzH - uzH
    val x2 = sx + rxH + uxH
    val y2 = sy + ryH + uyH
    val z2 = sz + rzH + uzH
    val x3 = sx - rxH + uxH
    val y3 = sy - ryH + uyH
    val z3 = sz - rzH + uzH

    if (outBounds != null) {
        expandParticleBounds(outBounds, x0, y0, z0)
        expandParticleBounds(outBounds, x1, y1, z1)
        expandParticleBounds(outBounds, x2, y2, z2)
        expandParticleBounds(outBounds, x3, y3, z3)
    }

    // Bottom-left (-1, -1, 0, 0)
    outData.putFloat(x0).putFloat(y0).putFloat(z0)
        .putShort(rHalf).putShort(gHalf).putShort(bHalf).putShort(aHalf)
        .putFloat(0f).putFloat(0f)
    // Bottom-right (+1, -1, 1, 0)
    outData.putFloat(x1).putFloat(y1).putFloat(z1)
        .putShort(rHalf).putShort(gHalf).putShort(bHalf).putShort(aHalf)
        .putFloat(1f).putFloat(0f)
    // Top-right (+1, +1, 1, 1)
    outData.putFloat(x2).putFloat(y2).putFloat(z2)
        .putShort(rHalf).putShort(gHalf).putShort(bHalf).putShort(aHalf)
        .putFloat(1f).putFloat(1f)
    // Top-left (-1, +1, 0, 1)
    outData.putFloat(x3).putFloat(y3).putFloat(z3)
        .putShort(rHalf).putShort(gHalf).putShort(bHalf).putShort(aHalf)
        .putFloat(0f).putFloat(1f)
}

/**
 * Packs visible camera-facing particle quads and connected ribbon quad segments from a packed
 * [ParticleSpriteBuffer] into [outData] using Filament's vertex layout (`FLOAT3 position +
 * HALF4 linear HDR color + FLOAT2 uv`), clamping runaway sizes and softly fading particles near
 * the camera lens.
 *
 * When [sortBackToFront] is `true`, visible non-ribbon billboard sprites are sorted in descending
 * squared camera-distance order (farthest first) using [sortIndicesScratch] and [sortDistSqScratch]
 * while connected ribbon chains preserve contiguous node ordering. When [outBounds] (length >= 6)
 * is provided, receives tight world-space `[minX, minY, minZ, maxX, maxY, maxZ]` of all written
 * quad vertices (or all zeros when no quads are written).
 *
 * @return Number of visible particle quads written into [outData].
 */
internal fun packFilamentParticleBatch(
    sprites: ParticleSpriteBuffer,
    outData: ByteBuffer,
    capacity: Int,
    rx: Float,
    ry: Float,
    rz: Float,
    ux: Float,
    uy: Float,
    uz: Float,
    camX: Float,
    camY: Float,
    camZ: Float,
    irradianceR: Float = 1f,
    irradianceG: Float = 1f,
    irradianceB: Float = 1f,
    basisScratch: FloatArray = FloatArray(6),
    sortBackToFront: Boolean = false,
    sortIndicesScratch: IntArray? = null,
    sortDistSqScratch: FloatArray? = null,
    outBounds: FloatArray? = null,
): Int {
    outData.clear()
    val bounds = if (outBounds != null && outBounds.size >= 6) outBounds else null
    if (bounds != null) {
        bounds[0] = Float.POSITIVE_INFINITY
        bounds[1] = Float.POSITIVE_INFINITY
        bounds[2] = Float.POSITIVE_INFINITY
        bounds[3] = Float.NEGATIVE_INFINITY
        bounds[4] = Float.NEGATIVE_INFINITY
        bounds[5] = Float.NEGATIVE_INFINITY
    }
    val count = sprites.size
    if (capacity <= 0 || count <= 0) {
        if (bounds != null) {
            for (k in 0..5) bounds[k] = 0f
        }
        outData.flip()
        return 0
    }

    var written = 0
    var activeRibbonStart = -1
    var activeRibbonSegments = 0
    var cachedRibbonEndIndex = -1
    var cachedEndRHalf: Short = 0
    var cachedEndGHalf: Short = 0
    var cachedEndBHalf: Short = 0
    var cachedEndAHalf: Short = 0

    var sortIndices: IntArray? = null
    var sortDistSq: FloatArray? = null
    var maxSortable = 0
    var billboardCount = 0
    if (sortBackToFront) {
        val fallbackSize = minOf(count, capacity)
        val indices = sortIndicesScratch ?: IntArray(fallbackSize)
        val dists = sortDistSqScratch ?: FloatArray(fallbackSize)
        sortIndices = indices
        sortDistSq = dists
        maxSortable = minOf(indices.size, dists.size)
    }

    for (i in 0 until count) {
        if (written >= capacity) break
        val flags = sprites.flags(i)
        if (ParticleSpriteBuffer.isRibbonFlag(flags)) {
            if (activeRibbonStart < 0 || ParticleSpriteBuffer.isRibbonStartFlag(flags)) {
                activeRibbonStart = i
                activeRibbonSegments = countRibbonChainSegments(sprites, i)
                cachedRibbonEndIndex = -1
            }
            if (!isRibbonSegmentStart(sprites, i)) {
                cachedRibbonEndIndex = -1
                continue
            }
            val j = i + 1
            val sx0 = sprites.x(i)
            val sy0 = sprites.y(i)
            val sz0 = sprites.z(i)
            val sx1 = sprites.x(j)
            val sy1 = sprites.y(j)
            val sz1 = sprites.z(j)

            val d0x = sx0 - camX
            val d0y = sy0 - camY
            val d0z = sz0 - camZ
            val d1x = sx1 - camX
            val d1y = sy1 - camY
            val d1z = sz1 - camZ
            val nearFade0 = FilamentRenderPolicy.particleNearCameraAlphaFactor(sqrt(d0x * d0x + d0y * d0y + d0z * d0z))
            val nearFade1 = FilamentRenderPolicy.particleNearCameraAlphaFactor(sqrt(d1x * d1x + d1y * d1y + d1z * d1z))
            val alpha0 = sprites.a(i).coerceIn(0f, 1f) * nearFade0
            val alpha1 = sprites.a(j).coerceIn(0f, 1f) * nearFade1
            if (alpha0 <= 0.004f && alpha1 <= 0.004f) {
                cachedRibbonEndIndex = -1
                continue
            }

            val hw0 = FilamentRenderPolicy.sanitizeParticleScale(sprites.sizeX(i)) * 0.5f
            val hw1 = FilamentRenderPolicy.sanitizeParticleScale(sprites.sizeX(j)) * 0.5f
            resolveParticleRibbonSideVector(sprites, i, camX, camY, camZ, rx, ry, rz, basisScratch, outOffset = 0)
            resolveParticleRibbonSideVector(sprites, j, camX, camY, camZ, rx, ry, rz, basisScratch, outOffset = 3)
            val side0x = basisScratch[0] * hw0
            val side0y = basisScratch[1] * hw0
            val side0z = basisScratch[2] * hw0
            val side1x = basisScratch[3] * hw1
            val side1y = basisScratch[4] * hw1
            val side1z = basisScratch[5] * hw1

            val r0Half: Short
            val g0Half: Short
            val b0Half: Short
            val a0Half: Short
            if (cachedRibbonEndIndex == i) {
                r0Half = cachedEndRHalf
                g0Half = cachedEndGHalf
                b0Half = cachedEndBHalf
                a0Half = cachedEndAHalf
            } else {
                val emissive0 = ParticleSpriteBuffer.isEmissiveFlag(flags)
                val glow0 = sprites.glow(i)
                r0Half = floatToHalfBits(computeParticleHdrChannel(sprites.r(i), emissive0, irradianceR, glow0))
                g0Half = floatToHalfBits(computeParticleHdrChannel(sprites.g(i), emissive0, irradianceG, glow0))
                b0Half = floatToHalfBits(computeParticleHdrChannel(sprites.b(i), emissive0, irradianceB, glow0))
                a0Half = floatToHalfBits(alpha0)
            }
            val emissive1 = ParticleSpriteBuffer.isEmissiveFlag(sprites.flags(j))
            val glow1 = sprites.glow(j)
            val r1Half = floatToHalfBits(computeParticleHdrChannel(sprites.r(j), emissive1, irradianceR, glow1))
            val g1Half = floatToHalfBits(computeParticleHdrChannel(sprites.g(j), emissive1, irradianceG, glow1))
            val b1Half = floatToHalfBits(computeParticleHdrChannel(sprites.b(j), emissive1, irradianceB, glow1))
            val a1Half = floatToHalfBits(alpha1)
            cachedRibbonEndIndex = j
            cachedEndRHalf = r1Half
            cachedEndGHalf = g1Half
            cachedEndBHalf = b1Half
            cachedEndAHalf = a1Half

            val segIndex = i - activeRibbonStart
            val invSegs = 1f / activeRibbonSegments.coerceAtLeast(1).toFloat()
            val v0 = segIndex * invSegs
            val v1 = (segIndex + 1) * invSegs

            val x0 = sx0 - side0x
            val y0 = sy0 - side0y
            val z0 = sz0 - side0z
            val x1 = sx0 + side0x
            val y1 = sy0 + side0y
            val z1 = sz0 + side0z
            val x2 = sx1 + side1x
            val y2 = sy1 + side1y
            val z2 = sz1 + side1z
            val x3 = sx1 - side1x
            val y3 = sy1 - side1y
            val z3 = sz1 - side1z

            if (bounds != null) {
                expandParticleBounds(bounds, x0, y0, z0)
                expandParticleBounds(bounds, x1, y1, z1)
                expandParticleBounds(bounds, x2, y2, z2)
                expandParticleBounds(bounds, x3, y3, z3)
            }

            // Start-left (0, v0)
            outData.putFloat(x0).putFloat(y0).putFloat(z0)
                .putShort(r0Half).putShort(g0Half).putShort(b0Half).putShort(a0Half)
                .putFloat(0f).putFloat(v0)
            // Start-right (1, v0)
            outData.putFloat(x1).putFloat(y1).putFloat(z1)
                .putShort(r0Half).putShort(g0Half).putShort(b0Half).putShort(a0Half)
                .putFloat(1f).putFloat(v0)
            // End-right (1, v1)
            outData.putFloat(x2).putFloat(y2).putFloat(z2)
                .putShort(r1Half).putShort(g1Half).putShort(b1Half).putShort(a1Half)
                .putFloat(1f).putFloat(v1)
            // End-left (0, v1)
            outData.putFloat(x3).putFloat(y3).putFloat(z3)
                .putShort(r1Half).putShort(g1Half).putShort(b1Half).putShort(a1Half)
                .putFloat(0f).putFloat(v1)
            written++
            continue
        }
        activeRibbonStart = -1
        activeRibbonSegments = 0
        cachedRibbonEndIndex = -1

        val sx = sprites.x(i)
        val sy = sprites.y(i)
        val sz = sprites.z(i)
        val dx = sx - camX
        val dy = sy - camY
        val dz = sz - camZ
        val distSq = dx * dx + dy * dy + dz * dz
        val dist = sqrt(distSq)
        val nearFade = FilamentRenderPolicy.particleNearCameraAlphaFactor(dist)
        val effectiveAlpha = (sprites.a(i).coerceIn(0f, 1f) * nearFade)
        if (effectiveAlpha <= 0.004f) continue

        if (sortBackToFront) {
            if (billboardCount < maxSortable) {
                sortIndices!![billboardCount] = i
                sortDistSq!![billboardCount] = if (distSq.isFinite()) distSq else Float.MAX_VALUE
                billboardCount++
            }
            continue
        }

        emitBillboardQuad(
            sprites = sprites,
            spriteIndex = i,
            effectiveAlpha = effectiveAlpha,
            outData = outData,
            rx = rx,
            ry = ry,
            rz = rz,
            ux = ux,
            uy = uy,
            uz = uz,
            irradianceR = irradianceR,
            irradianceG = irradianceG,
            irradianceB = irradianceB,
            basisScratch = basisScratch,
            outBounds = bounds,
        )
        written++
    }

    if (sortBackToFront && billboardCount > 0 && written < capacity) {
        val indices = sortIndices!!
        val dists = sortDistSq!!
        sortBillboardSpritesBackToFront(indices, dists, billboardCount)
        val remaining = capacity - written
        val toEmit = minOf(billboardCount, remaining)
        for (k in 0 until toEmit) {
            val spriteIdx = indices[k]
            val dSq = dists[k]
            val nearFade = FilamentRenderPolicy.particleNearCameraAlphaFactor(sqrt(dSq))
            val effectiveAlpha = sprites.a(spriteIdx).coerceIn(0f, 1f) * nearFade
            emitBillboardQuad(
                sprites = sprites,
                spriteIndex = spriteIdx,
                effectiveAlpha = effectiveAlpha,
                outData = outData,
                rx = rx,
                ry = ry,
                rz = rz,
                ux = ux,
                uy = uy,
                uz = uz,
                irradianceR = irradianceR,
                irradianceG = irradianceG,
                irradianceB = irradianceB,
                basisScratch = basisScratch,
                outBounds = bounds,
            )
            written++
        }
    }

    if (bounds != null &&
        (
            written == 0 ||
                !bounds[0].isFinite() ||
                !bounds[1].isFinite() ||
                !bounds[2].isFinite() ||
                !bounds[3].isFinite() ||
                !bounds[4].isFinite() ||
                !bounds[5].isFinite()
            )
    ) {
        for (k in 0..5) bounds[k] = 0f
    }

    outData.flip()
    return written
}

/**
 * Draws up to [capacity] camera-facing particle quads in one renderable. Vertices are rebuilt on
 * the CPU each frame in world space, so the entity keeps an identity transform.
 */
class ParticleBatch(
    private val engine: Engine,
    private val scene: Scene,
    material: MaterialInstance,
    private val capacity: Int = DEFAULT_CAPACITY,
    val blendPreset: FilamentParticleBlendPreset = FilamentParticleBlendPreset.TRANSPARENT,
) {
    private val stride = VERTEX_STRIDE_BYTES // position (12) + linear HDR HALF4 color (8) + uv (8)
    private val vb: VertexBuffer
    private val ib: IndexBuffer
    private val entity: Int
    private val dataRing: DirectVertexBufferRing
    private val quadBasis = FloatArray(6)
    private val sortIndices = IntArray(capacity.coerceAtLeast(0))
    private val sortDistSq = FloatArray(capacity.coerceAtLeast(0))
    private val batchBoundsMinMax = FloatArray(6)
    private val batchBoundsBox = Box()
    private val rm get() = engine.renderableManager

    val sortBackToFront: Boolean = blendPreset.requiresBackToFrontSort

    var activeQuadCount: Int = 0
        private set

    val activeDrawCalls: Int get() = if (activeQuadCount > 0) 1 else 0
    val activeTriangleCount: Int get() = activeQuadCount * 2

    /** Resident GPU vertex and index buffer bytes owned by this batch (excluding CPU staging ring). */
    @Volatile
    var estimatedGpuBytes: Long = 0L
        private set

    val estimatedGeometryBytes: Long get() = estimatedGpuBytes

    init {
        require(capacity in 1..MAX_UNSIGNED_SHORT_QUADS) {
            "ParticleBatch capacity must be in 1..$MAX_UNSIGNED_SHORT_QUADS (was $capacity)"
        }
        estimatedGpuBytes = estimatedGpuBytes(capacity)
        vb = VertexBuffer.Builder().bufferCount(1).vertexCount(capacity * VERTICES_PER_QUAD)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, stride)
            .attribute(VertexBuffer.VertexAttribute.COLOR, 0, VertexBuffer.AttributeType.HALF4, 12, stride)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 20, stride)
            .build(engine)
        ib = IndexBuffer.Builder().indexCount(capacity * INDICES_PER_QUAD).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        entity = EntityManager.get().create()
        dataRing = DirectVertexBufferRing(capacity * VERTICES_PER_QUAD * stride)

        val idx = ByteBuffer.allocateDirect(capacity * INDICES_PER_QUAD * INDEX_BYTES).order(ByteOrder.nativeOrder())
        for (q in 0 until capacity) {
            val b = q * VERTICES_PER_QUAD
            for (i in intArrayOf(b, b + 1, b + 2, b, b + 2, b + 3)) idx.putShort(i.toShort())
        }
        idx.flip()
        ib.setBuffer(engine, idx)
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 1.0e5f, 1.0e5f, 1.0e5f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, 0)
            .material(0, material)
            .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
            .build(engine, entity)
        scene.addEntity(entity)
    }

    /**
     * Fill the batch with camera-facing sprites, clamping runaway sizes and softly fading
     * particles that clip right into the camera lens.
     *
     * @return Number of visible particle quads written into the GPU vertex buffer.
     */
    fun update(
        sprites: ParticleSpriteBuffer?,
        rx: Float,
        ry: Float,
        rz: Float,
        ux: Float,
        uy: Float,
        uz: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
        irradianceR: Float = 1f,
        irradianceG: Float = 1f,
        irradianceB: Float = 1f,
    ): Int {
        if (sprites == null || sprites.isEmpty) {
            activeQuadCount = 0
            rm.setGeometryAt(rm.getInstance(entity), 0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, 0)
            return 0
        }
        val data = dataRing.acquire()
        val written = packFilamentParticleBatch(
            sprites = sprites,
            outData = data,
            capacity = capacity,
            rx = rx,
            ry = ry,
            rz = rz,
            ux = ux,
            uy = uy,
            uz = uz,
            camX = camX,
            camY = camY,
            camZ = camZ,
            irradianceR = irradianceR,
            irradianceG = irradianceG,
            irradianceB = irradianceB,
            basisScratch = quadBasis,
            sortBackToFront = sortBackToFront,
            sortIndicesScratch = sortIndices,
            sortDistSqScratch = sortDistSq,
            outBounds = batchBoundsMinMax,
        )
        val ri = rm.getInstance(entity)
        if (written > 0) {
            vb.setBufferAt(engine, 0, data.duplicate().order(ByteOrder.nativeOrder()))
            if (applyParticleBatchBoundsToBox(batchBoundsMinMax, batchBoundsBox)) {
                rm.setAxisAlignedBoundingBox(ri, batchBoundsBox)
            }
        }
        activeQuadCount = written
        rm.setGeometryAt(ri, 0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, written * 6)
        return written
    }

    fun destroy() {
        activeQuadCount = 0
        estimatedGpuBytes = 0L
        dataRing.release()
        scene.remove(entity)
        engine.destroyEntity(entity)
        EntityManager.get().destroy(entity)
        engine.destroyVertexBuffer(vb)
        engine.destroyIndexBuffer(ib)
    }

    companion object {
        const val DEFAULT_CAPACITY: Int = 512
        const val MIN_BATCHES: Int = 4
        const val HIGH_END_MAX_BATCHES: Int = 12
        const val VERTEX_STRIDE_BYTES: Int = 12 + 8 + 8
        const val VERTICES_PER_QUAD: Int = 4
        const val INDICES_PER_QUAD: Int = 6
        const val INDEX_BYTES: Int = 2

        /** Pure-Kotlin GPU vertex + index buffer byte estimate for a [ParticleBatch] of [capacity] quads. */
        fun estimatedGpuBytes(capacity: Int): Long {
            val safeCapacity = capacity.coerceAtLeast(0).toLong()
            return safeCapacity * (VERTICES_PER_QUAD * VERTEX_STRIDE_BYTES + INDICES_PER_QUAD * INDEX_BYTES).toLong()
        }
        const val MAX_UNSIGNED_SHORT_QUADS: Int = 65_535 / VERTICES_PER_QUAD
        const val PARTICLE_GLOW_BLOOM_GAIN: Float = 2.5f
        const val MIN_NON_EMISSIVE_IRRADIANCE: Float = 0.08f
        const val MAX_SCENE_IRRADIANCE: Float = 4.0f
        const val VELOCITY_ALIGN_EPSILON_SQ: Float = 1e-6f
        const val DEFAULT_SOFT_FADE_DISTANCE_METERS: Float = 0.5f
    }
}
