package app.linkpoint.viewer.world

import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import kotlin.math.floor
import kotlin.math.max

/**
 * Pure-Kotlin mirrors of GPU projector shadow math used exclusively by `:world` unit tests.
 */
internal object ProjectorShadowMathTestSupport {
    /** Clamped UV bounds for a single projector atlas tile (`slotIndex` in `0..1`). */
    data class AtlasTileUvBounds(
        val minU: Float,
        val maxU: Float,
        val minV: Float,
        val maxV: Float,
    )

    /**
     * Half-texel inset UV bounds for [slotIndex] in the `2 * slotSize x slotSize` shadow atlas.
     * Slot 0 occupies `[0.0, 0.5]` horizontally and slot 1 occupies `[0.5, 1.0]`.
     */
    fun atlasTileUvBounds(slotIndex: Int, slotSize: Int): AtlasTileUvBounds {
        val safeSlot = ProjectorShadowPass.sanitizeSlotSize(slotSize)
        val atlasW = (safeSlot * ProjectorShadowPass.MAX_ATLAS_SLOTS).toFloat()
        val atlasH = safeSlot.toFloat()
        val halfTexelU = 0.5f / atlasW
        val halfTexelV = 0.5f / atlasH
        val tileStartU = if (slotIndex == 0) 0f else 0.5f
        val tileEndU = if (slotIndex == 0) 0.5f else 1.0f
        return AtlasTileUvBounds(
            minU = tileStartU + halfTexelU,
            maxU = tileEndU - halfTexelU,
            minV = halfTexelV,
            maxV = 1.0f - halfTexelV,
        )
    }

    /**
     * Map local `[0, 1]^2` projector UV coordinates into [slotIndex]'s atlas tile and clamp
     * strictly within its half-texel-inset bounds to prevent cross-slot bleeding.
     */
    fun mapAndClampAtlasUv(
        localU: Float,
        localV: Float,
        slotIndex: Int,
        slotSize: Int,
    ): FloatArray {
        val bounds = atlasTileUvBounds(slotIndex, slotSize)
        val tileOriginU = if (slotIndex == 0) 0f else 0.5f
        val u = (localU * 0.5f + tileOriginU).coerceIn(bounds.minU, bounds.maxU)
        val v = localV.coerceIn(bounds.minV, bounds.maxV)
        return floatArrayOf(u, v)
    }

    /**
     * Pure-Kotlin mirror of the manual bilinear PCF shadow comparison in
     * `materials/include/pbr_lit_normal_and_post.glsl` with strict per-tile clamping.
     *
     * [sampleDepthAtUv] receives the clamped `(u, v)` coordinates of each of the 4 bilinear
     * taps and returns the reversed-Z depth stored in the atlas at that texel.
     */
    fun evaluateAtlasShadowVisibilityBilinearPcf(
        lightSpaceMatrix: FloatArray,
        worldPos: Vec3,
        surfaceNormal: Vec3,
        projectorOrigin: Vec3,
        slotIndex: Int,
        slotSize: Int,
        sampleDepthAtUv: (u: Float, v: Float) -> Float,
    ): Float {
        val projected = projectWorldPoint(lightSpaceMatrix, worldPos)
        val localU = projected[0]
        val localV = projected[1]
        val ndcZ = projected[2]
        val cw = projected[3]
        if (cw <= 0f || localU < 0f || localU > 1f || localV < 0f || localV > 1f) return 1f
        val toLight = (projectorOrigin - worldPos).normalized()
        val nl = max(surfaceNormal.dot(toLight), 0f)
        val bias = max(0.005f * (1f - nl), 0.001f) * ndcZ
        val refDepth = ndcZ + bias

        val texelInfo = ProjectorShadowPass.atlasTexelSizeUniform(slotSize)
        val invAtlasW = texelInfo[0]
        val invAtlasH = texelInfo[1]
        val atlasW = texelInfo[2]
        val atlasH = texelInfo[3]
        val bounds = atlasTileUvBounds(slotIndex, slotSize)
        val tileOriginU = if (slotIndex == 0) 0f else 0.5f

        val atlasU = localU * 0.5f + tileOriginU
        val atlasV = localV
        val texelX = atlasU * atlasW - 0.5f
        val texelY = atlasV * atlasH - 0.5f
        val baseX = floor(texelX)
        val baseY = floor(texelY)
        val fracX = texelX - baseX
        val fracY = texelY - baseY

        val u0 = ((baseX + 0.5f) * invAtlasW).coerceIn(bounds.minU, bounds.maxU)
        val v0 = ((baseY + 0.5f) * invAtlasH).coerceIn(bounds.minV, bounds.maxV)
        val u1 = ((baseX + 1.5f) * invAtlasW).coerceIn(bounds.minU, bounds.maxU)
        val v1 = ((baseY + 1.5f) * invAtlasH).coerceIn(bounds.minV, bounds.maxV)

        val s00 = if (refDepth >= sampleDepthAtUv(u0, v0)) 1f else 0f
        val s10 = if (refDepth >= sampleDepthAtUv(u1, v0)) 1f else 0f
        val s01 = if (refDepth >= sampleDepthAtUv(u0, v1)) 1f else 0f
        val s11 = if (refDepth >= sampleDepthAtUv(u1, v1)) 1f else 0f
        val row0 = s00 + (s10 - s00) * fracX
        val row1 = s01 + (s11 - s01) * fracX
        return row0 + (row1 - row0) * fracY
    }

    /**
     * Pure-Kotlin reversed-Z infinite-far light-space matrix (`P * V`) matching Filament's
     * `Camera.setProjection` + `Camera.lookAt` for [projector].
     */
    fun buildLightSpaceMatrix(
        projector: SpotProjector,
        out: FloatArray = FloatArray(16),
    ): FloatArray {
        val f = 1.0 / projector.tanHalfFov.toDouble().coerceAtLeast(1e-4)
        val aspect = ProjectorShadowPass.safeAspectFor(projector)
        val near = ProjectorShadowPass.safeNearFor(projector)
        val sx = f / aspect
        val sy = f
        val r = projector.right
        val u = projector.up
        val a = projector.axis
        val o = projector.origin
        val rDotO = r.x.toDouble() * o.x + r.y.toDouble() * o.y + r.z.toDouble() * o.z
        val uDotO = u.x.toDouble() * o.x + u.y.toDouble() * o.y + u.z.toDouble() * o.z
        val aDotO = a.x.toDouble() * o.x + a.y.toDouble() * o.y + a.z.toDouble() * o.z

        out[0] = (sx * r.x).toFloat()
        out[1] = (sy * u.x).toFloat()
        out[2] = 0f
        out[3] = a.x

        out[4] = (sx * r.y).toFloat()
        out[5] = (sy * u.y).toFloat()
        out[6] = 0f
        out[7] = a.y

        out[8] = (sx * r.z).toFloat()
        out[9] = (sy * u.z).toFloat()
        out[10] = 0f
        out[11] = a.z

        out[12] = (-sx * rDotO).toFloat()
        out[13] = (-sy * uDotO).toFloat()
        out[14] = near.toFloat()
        out[15] = (-aDotO).toFloat()
        return out
    }

    /**
     * Project [worldPos] by column-major [lightSpaceMatrix] into `(u, v, ndcZ, clipW)`.
     */
    fun projectWorldPoint(lightSpaceMatrix: FloatArray, worldPos: Vec3): FloatArray {
        val cx = lightSpaceMatrix[0] * worldPos.x +
            lightSpaceMatrix[4] * worldPos.y +
            lightSpaceMatrix[8] * worldPos.z +
            lightSpaceMatrix[12]
        val cy = lightSpaceMatrix[1] * worldPos.x +
            lightSpaceMatrix[5] * worldPos.y +
            lightSpaceMatrix[9] * worldPos.z +
            lightSpaceMatrix[13]
        val cz = lightSpaceMatrix[2] * worldPos.x +
            lightSpaceMatrix[6] * worldPos.y +
            lightSpaceMatrix[10] * worldPos.z +
            lightSpaceMatrix[14]
        val cw = lightSpaceMatrix[3] * worldPos.x +
            lightSpaceMatrix[7] * worldPos.y +
            lightSpaceMatrix[11] * worldPos.z +
            lightSpaceMatrix[15]
        if (cw <= 0f) return floatArrayOf(-1f, -1f, 0f, cw)
        val ndcX = cx / cw
        val ndcY = cy / cw
        val ndcZ = cz / cw
        return floatArrayOf(ndcX * 0.5f + 0.5f, ndcY * 0.5f + 0.5f, ndcZ, cw)
    }

    /**
     * Pure-Kotlin mirror of the reversed-Z depth comparison in `prim_lit.mat` /
     * `prim_lit_mask.mat` / `prim_lit_blend.mat` for single-tap shadow visibility (`0f` = occluded,
     * `1f` = lit).
     */
    fun evaluateShadowVisibility(
        lightSpaceMatrix: FloatArray,
        worldPos: Vec3,
        surfaceNormal: Vec3,
        projectorOrigin: Vec3,
        sampledDepth: Float,
    ): Float {
        val projected = projectWorldPoint(lightSpaceMatrix, worldPos)
        val u = projected[0]
        val v = projected[1]
        val ndcZ = projected[2]
        val cw = projected[3]
        if (cw <= 0f || u < 0f || u > 1f || v < 0f || v > 1f) return 1f
        val toLight = (projectorOrigin - worldPos).normalized()
        val nl = max(surfaceNormal.dot(toLight), 0f)
        val bias = max(0.005f * (1f - nl), 0.001f) * ndcZ
        val refDepth = ndcZ + bias
        return if (refDepth >= sampledDepth) 1f else 0f
    }
}
