package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MeshOccluderProxyBox
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.ThermalHeadroomTier
import java.util.Arrays
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.tan

/**
 * Low-level software occlusion rasterizer + Hi-Z pyramid backend abstraction.
 *
 * Production Android builds use [NativeSoftwareOcclusionRasterizer] (`liblinkpoint_occlusion.so`
 * with ARM NEON SIMD + portable scalar paths); host JVM unit tests automatically fall back to
 * [KotlinSoftwareOcclusionRasterizer] without needing Android `.so` binaries.
 */
interface SoftwareOcclusionBackend {
    val isNative: Boolean

    fun rasterizeAndBuildHiZ(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        occluderBoxes: FloatArray,
        occluderCount: Int,
        hizPyramid: FloatArray,
    ): Int

    fun rasterizeWithTerrainAndBuildHiZ(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        occluderBoxes: FloatArray,
        occluderCount: Int,
        terrainMinHeights: FloatArray?,
        terrainGridDim: Int,
        terrainCellSize: Float,
        terrainSkirtDepth: Float,
        camX: Float = Float.NaN,
        camY: Float = Float.NaN,
        camZ: Float = Float.NaN,
        cameraClearance: Float = HeightmapSnapshot.OCCLUSION_CAMERA_MARGIN_M,
        hizPyramid: FloatArray,
    ): Int = rasterizeAndBuildHiZ(
        width = width,
        height = height,
        viewProj = viewProj,
        occluderBoxes = occluderBoxes,
        occluderCount = occluderCount,
        hizPyramid = hizPyramid,
    )

    fun testBoxes(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        hizPyramid: FloatArray,
        testBoxes: FloatArray,
        testCount: Int,
        outOccluded: ByteArray,
    ): Int
}

/**
 * JNI bridge to `liblinkpoint_occlusion.so` with automatic fallback to
 * [KotlinSoftwareOcclusionRasterizer] on host JVM where native Android `.so` libraries are absent.
 */
object NativeSoftwareOcclusionRasterizer : SoftwareOcclusionBackend {
    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("linkpoint_occlusion")
        nativeIsAvailable()
    }.getOrDefault(false)

    override val isNative: Boolean
        get() = libraryLoaded

    override fun rasterizeAndBuildHiZ(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        occluderBoxes: FloatArray,
        occluderCount: Int,
        hizPyramid: FloatArray,
    ): Int {
        if (libraryLoaded) {
            return nativeRasterizeAndBuildHiZ(
                width,
                height,
                viewProj,
                occluderBoxes,
                occluderCount,
                hizPyramid,
            )
        }
        return KotlinSoftwareOcclusionRasterizer.rasterizeAndBuildHiZ(
            width = width,
            height = height,
            viewProj = viewProj,
            occluderBoxes = occluderBoxes,
            occluderCount = occluderCount,
            hizPyramid = hizPyramid,
        )
    }

    override fun rasterizeWithTerrainAndBuildHiZ(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        occluderBoxes: FloatArray,
        occluderCount: Int,
        terrainMinHeights: FloatArray?,
        terrainGridDim: Int,
        terrainCellSize: Float,
        terrainSkirtDepth: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
        cameraClearance: Float,
        hizPyramid: FloatArray,
    ): Int {
        if (libraryLoaded) {
            return nativeRasterizeWithTerrainAndBuildHiZ(
                width,
                height,
                viewProj,
                occluderBoxes,
                occluderCount,
                terrainMinHeights,
                terrainGridDim,
                terrainCellSize,
                terrainSkirtDepth,
                camX,
                camY,
                camZ,
                cameraClearance,
                hizPyramid,
            )
        }
        return KotlinSoftwareOcclusionRasterizer.rasterizeWithTerrainAndBuildHiZ(
            width = width,
            height = height,
            viewProj = viewProj,
            occluderBoxes = occluderBoxes,
            occluderCount = occluderCount,
            terrainMinHeights = terrainMinHeights,
            terrainGridDim = terrainGridDim,
            terrainCellSize = terrainCellSize,
            terrainSkirtDepth = terrainSkirtDepth,
            camX = camX,
            camY = camY,
            camZ = camZ,
            cameraClearance = cameraClearance,
            hizPyramid = hizPyramid,
        )
    }

    override fun testBoxes(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        hizPyramid: FloatArray,
        testBoxes: FloatArray,
        testCount: Int,
        outOccluded: ByteArray,
    ): Int {
        if (libraryLoaded) {
            return nativeTestBoxes(
                width,
                height,
                viewProj,
                hizPyramid,
                testBoxes,
                testCount,
                outOccluded,
            )
        }
        return KotlinSoftwareOcclusionRasterizer.testBoxes(
            width = width,
            height = height,
            viewProj = viewProj,
            hizPyramid = hizPyramid,
            testBoxes = testBoxes,
            testCount = testCount,
            outOccluded = outOccluded,
        )
    }

    @JvmStatic
    private external fun nativeIsAvailable(): Boolean

    @JvmStatic
    private external fun nativeRasterizeAndBuildHiZ(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        occluderBoxes: FloatArray,
        occluderCount: Int,
        hizPyramid: FloatArray,
    ): Int

    @JvmStatic
    private external fun nativeRasterizeWithTerrainAndBuildHiZ(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        occluderBoxes: FloatArray,
        occluderCount: Int,
        terrainMinHeights: FloatArray?,
        terrainGridDim: Int,
        terrainCellSize: Float,
        terrainSkirtDepth: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
        cameraClearance: Float,
        hizPyramid: FloatArray,
    ): Int

    @JvmStatic
    private external fun nativeTestBoxes(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        hizPyramid: FloatArray,
        testBoxes: FloatArray,
        testCount: Int,
        outOccluded: ByteArray,
    ): Int
}

/**
 * Pure-Kotlin JVM fallback implementing the exact same inner-conservative quad rasterizer,
 * max-depth Hi-Z mip pyramid, and conservative 8-corner Hi-Z test as `linkpoint_occlusion.cpp`.
 */
object KotlinSoftwareOcclusionRasterizer : SoftwareOcclusionBackend {
    const val DEFAULT_WIDTH: Int = 256
    const val DEFAULT_HEIGHT: Int = 128
    const val BOX_STRIDE_FLOATS: Int = 12

    private const val NEAR_CLIP_W: Float = 0.05f
    private const val DEPTH_BIAS: Float = 1.0e-5f
    private const val MAX_CLIPPED_VERTS: Int = 6
    private const val MAX_MIP_LEVELS: Int = 16

    // Outward-facing CCW quad indices for unit cube corners indexed by
    // bit0 = +axisX, bit1 = +axisY, bit2 = +axisZ.
    private val CUBE_FACES = intArrayOf(
        0, 4, 6, 2, // -X
        1, 3, 7, 5, // +X
        0, 1, 5, 4, // -Y
        2, 6, 7, 3, // +Y
        0, 2, 3, 1, // -Z
        4, 5, 7, 6, // +Z
    )

    private class ThreadScratch {
        val offsets = IntArray(MAX_MIP_LEVELS)
        val widths = IntArray(MAX_MIP_LEVELS)
        val heights = IntArray(MAX_MIP_LEVELS)
        val cornersX = FloatArray(8)
        val cornersY = FloatArray(8)
        val cornersZ = FloatArray(8)
        val cornersW = FloatArray(8)
        val faceInX = FloatArray(4)
        val faceInY = FloatArray(4)
        val faceInZ = FloatArray(4)
        val faceInW = FloatArray(4)
        val clipX = FloatArray(MAX_CLIPPED_VERTS)
        val clipY = FloatArray(MAX_CLIPPED_VERTS)
        val clipZ = FloatArray(MAX_CLIPPED_VERTS)
        val clipW = FloatArray(MAX_CLIPPED_VERTS)
        val screenX = FloatArray(MAX_CLIPPED_VERTS)
        val screenY = FloatArray(MAX_CLIPPED_VERTS)
        val screenZ = FloatArray(MAX_CLIPPED_VERTS)
        val edgeA = FloatArray(MAX_CLIPPED_VERTS)
        val edgeB = FloatArray(MAX_CLIPPED_VERTS)
        val edgeC = FloatArray(MAX_CLIPPED_VERTS)
        val rowE = FloatArray(MAX_CLIPPED_VERTS)
        val curE = FloatArray(MAX_CLIPPED_VERTS)
    }

    private val threadScratch = ThreadLocal.withInitial { ThreadScratch() }

    override val isNative: Boolean
        get() = false

    fun hizPyramidFloatCount(width: Int, height: Int): Int {
        if (!isPowerOfTwo(width) || !isPowerOfTwo(height)) return 0
        if (width > (1 shl (MAX_MIP_LEVELS - 1)) || height > (1 shl (MAX_MIP_LEVELS - 1))) return 0
        var total = 0L
        var w = width
        var h = height
        while (true) {
            total += w.toLong() * h
            if (total > Int.MAX_VALUE) return 0
            if (w == 1 && h == 1) break
            w = if (w > 1) w ushr 1 else 1
            h = if (h > 1) h ushr 1 else 1
        }
        return total.toInt()
    }

    override fun rasterizeAndBuildHiZ(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        occluderBoxes: FloatArray,
        occluderCount: Int,
        hizPyramid: FloatArray,
    ): Int = rasterizeWithTerrainAndBuildHiZ(
        width = width,
        height = height,
        viewProj = viewProj,
        occluderBoxes = occluderBoxes,
        occluderCount = occluderCount,
        terrainMinHeights = null,
        terrainGridDim = 0,
        terrainCellSize = 0f,
        terrainSkirtDepth = 0f,
        camX = Float.NaN,
        camY = Float.NaN,
        camZ = Float.NaN,
        cameraClearance = 0f,
        hizPyramid = hizPyramid,
    )

    override fun rasterizeWithTerrainAndBuildHiZ(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        occluderBoxes: FloatArray,
        occluderCount: Int,
        terrainMinHeights: FloatArray?,
        terrainGridDim: Int,
        terrainCellSize: Float,
        terrainSkirtDepth: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
        cameraClearance: Float,
        hizPyramid: FloatArray,
    ): Int {
        if (viewProj.size < 16 || occluderCount < 0 || terrainGridDim < 0) return -1
        val required = hizPyramidFloatCount(width, height)
        if (required <= 0 || hizPyramid.size < required) return -1
        if (occluderCount > 0 && occluderCount > occluderBoxes.size / BOX_STRIDE_FLOATS) return -1
        if (terrainGridDim > 0) {
            val cellCount = terrainGridDim.toLong() * terrainGridDim
            if (terrainMinHeights == null || cellCount > terrainMinHeights.size ||
                terrainCellSize <= 0f || terrainSkirtDepth <= 0f
            ) {
                return -1
            }
        }

        val s = threadScratch.get()!!
        val levels = computeMipOffsets(width, height, s.offsets, s.widths, s.heights)
        Arrays.fill(hizPyramid, 0, width * height, 1.0f)

        val halfW = width * 0.5f
        val halfH = height * 0.5f
        val m0 = viewProj[0]
        val m1 = viewProj[1]
        val m2 = viewProj[2]
        val m3 = viewProj[3]
        val m4 = viewProj[4]
        val m5 = viewProj[5]
        val m6 = viewProj[6]
        val m7 = viewProj[7]
        val m8 = viewProj[8]
        val m9 = viewProj[9]
        val m10 = viewProj[10]
        val m11 = viewProj[11]
        val m12 = viewProj[12]
        val m13 = viewProj[13]
        val m14 = viewProj[14]
        val m15 = viewProj[15]

        var rasterized = 0

        // 1. Rasterize conservative terrain heightfield cells (skipping unloaded NaN cells and underground cameras).
        if (terrainGridDim > 0 && terrainMinHeights != null) {
            var skipTerrain = false
            if (camX.isFinite() && camY.isFinite() && camZ.isFinite() && cameraClearance.isFinite()) {
                val gxF = floor(camX / terrainCellSize)
                val gyF = floor(camY / terrainCellSize)
                val gridDimF = terrainGridDim.toFloat()
                if (gxF >= 0f && gxF < gridDimF && gyF >= 0f && gyF < gridDimF) {
                    val camGx = gxF.toInt()
                    val camGy = gyF.toInt()
                    if (camGx in 0 until terrainGridDim && camGy in 0 until terrainGridDim) {
                        val camMinH = terrainMinHeights[camGy * terrainGridDim + camGx]
                        if (camMinH.isFinite() && camZ <= camMinH + cameraClearance) {
                            skipTerrain = true
                        }
                    }
                }
            }
            if (!skipTerrain) {
                for (gy in 0 until terrainGridDim) {
                    val y0 = gy * terrainCellSize
                    val y1 = y0 + terrainCellSize
                    val rowOff = gy * terrainGridDim
                    for (gx in 0 until terrainGridDim) {
                        val minH = terrainMinHeights[rowOff + gx]
                        if (!minH.isFinite()) continue
                        val x0 = gx * terrainCellSize
                        val x1 = x0 + terrainCellSize
                        val z1 = minH
                        val z0 = minH - terrainSkirtDepth

                        var anyInFront = false
                        var allPosW = true
                        var allLeft = true
                        var allRight = true
                        var allBottom = true
                        var allTop = true
                        var allFar = true
                        for (c in 0 until 8) {
                            val px = if ((c and 1) != 0) x1 else x0
                            val py = if ((c and 2) != 0) y1 else y0
                            val pz = if ((c and 4) != 0) z1 else z0
                            val cx = m0 * px + m4 * py + m8 * pz + m12
                            val cy = m1 * px + m5 * py + m9 * pz + m13
                            val cz = m2 * px + m6 * py + m10 * pz + m14
                            val cw = m3 * px + m7 * py + m11 * pz + m15
                            s.cornersX[c] = cx
                            s.cornersY[c] = cy
                            s.cornersZ[c] = cz
                            s.cornersW[c] = cw
                            if (cw >= NEAR_CLIP_W) anyInFront = true
                            if (cw <= 0f) {
                                allPosW = false
                            } else if (allPosW) {
                                if (cx >= -cw) allLeft = false
                                if (cx <= cw) allRight = false
                                if (cy >= -cw) allBottom = false
                                if (cy <= cw) allTop = false
                                if (cz <= cw) allFar = false
                            }
                        }
                        if (!anyInFront) continue
                        if (allPosW && (allLeft || allRight || allBottom || allTop || allFar)) continue
                        if (rasterizeCorners(s, width, height, halfW, halfH, hizPyramid)) {
                            rasterized++
                        }
                    }
                }
            }
        }

        // 2. Rasterize conservative opaque oriented box occluders.
        for (b in 0 until occluderCount) {
            val base = b * BOX_STRIDE_FLOATS
            val cx = occluderBoxes[base]
            val cy = occluderBoxes[base + 1]
            val cz = occluderBoxes[base + 2]
            val axx = occluderBoxes[base + 3]
            val axy = occluderBoxes[base + 4]
            val axz = occluderBoxes[base + 5]
            val ayx = occluderBoxes[base + 6]
            val ayy = occluderBoxes[base + 7]
            val ayz = occluderBoxes[base + 8]
            val azx = occluderBoxes[base + 9]
            val azy = occluderBoxes[base + 10]
            val azz = occluderBoxes[base + 11]

            var anyInFront = false
            for (c in 0 until 8) {
                val sx = if ((c and 1) != 0) 1.0f else -1.0f
                val sy = if ((c and 2) != 0) 1.0f else -1.0f
                val sz = if ((c and 4) != 0) 1.0f else -1.0f
                val px = cx + sx * axx + sy * ayx + sz * azx
                val py = cy + sx * axy + sy * ayy + sz * azy
                val pz = cz + sx * axz + sy * ayz + sz * azz
                s.cornersX[c] = m0 * px + m4 * py + m8 * pz + m12
                s.cornersY[c] = m1 * px + m5 * py + m9 * pz + m13
                s.cornersZ[c] = m2 * px + m6 * py + m10 * pz + m14
                val cw = m3 * px + m7 * py + m11 * pz + m15
                s.cornersW[c] = cw
                if (cw >= NEAR_CLIP_W) anyInFront = true
            }
            if (!anyInFront) continue

            if (rasterizeCorners(s, width, height, halfW, halfH, hizPyramid)) {
                rasterized++
            }
        }

        buildHiZPyramid(levels, s.offsets, s.widths, s.heights, hizPyramid)
        return rasterized
    }

    private fun rasterizeCorners(
        s: ThreadScratch,
        width: Int,
        height: Int,
        halfW: Float,
        halfH: Float,
        hizPyramid: FloatArray,
    ): Boolean {
        var boxWroteFace = false
        for (f in 0 until 6) {
            val fOff = f * 4
            for (k in 0 until 4) {
                val idx = CUBE_FACES[fOff + k]
                s.faceInX[k] = s.cornersX[idx]
                s.faceInY[k] = s.cornersY[idx]
                s.faceInZ[k] = s.cornersZ[idx]
                s.faceInW[k] = s.cornersW[idx]
            }
            val clippedCount = clipPolyNearW(s)
            if (clippedCount < 3) continue
            for (v in 0 until clippedCount) {
                val invW = 1.0f / s.clipW[v]
                s.screenX[v] = (s.clipX[v] * invW + 1.0f) * halfW
                s.screenY[v] = (1.0f - s.clipY[v] * invW) * halfH
                s.screenZ[v] = s.clipZ[v] * invW
            }
            rasterizeConvexPolyConservative(s, clippedCount, width, height, hizPyramid)
            boxWroteFace = true
        }
        return boxWroteFace
    }

    override fun testBoxes(
        width: Int,
        height: Int,
        viewProj: FloatArray,
        hizPyramid: FloatArray,
        testBoxes: FloatArray,
        testCount: Int,
        outOccluded: ByteArray,
    ): Int {
        if (viewProj.size < 16 || testCount < 0) return -1
        if (testCount == 0) return 0
        val required = hizPyramidFloatCount(width, height)
        if (required <= 0 || hizPyramid.size < required) return -1
        if (testCount > testBoxes.size / BOX_STRIDE_FLOATS || outOccluded.size < testCount) return -1

        val s = threadScratch.get()!!
        val levels = computeMipOffsets(width, height, s.offsets, s.widths, s.heights)

        val halfW = width * 0.5f
        val halfH = height * 0.5f
        val maxXBound = (width - 1).toFloat()
        val maxYBound = (height - 1).toFloat()
        val m0 = viewProj[0]
        val m1 = viewProj[1]
        val m2 = viewProj[2]
        val m3 = viewProj[3]
        val m4 = viewProj[4]
        val m5 = viewProj[5]
        val m6 = viewProj[6]
        val m7 = viewProj[7]
        val m8 = viewProj[8]
        val m9 = viewProj[9]
        val m10 = viewProj[10]
        val m11 = viewProj[11]
        val m12 = viewProj[12]
        val m13 = viewProj[13]
        val m14 = viewProj[14]
        val m15 = viewProj[15]

        var occludedCount = 0
        for (b in 0 until testCount) {
            val base = b * BOX_STRIDE_FLOATS
            val cx = testBoxes[base]
            val cy = testBoxes[base + 1]
            val cz = testBoxes[base + 2]
            val axx = testBoxes[base + 3]
            val axy = testBoxes[base + 4]
            val axz = testBoxes[base + 5]
            val ayx = testBoxes[base + 6]
            val ayy = testBoxes[base + 7]
            val ayz = testBoxes[base + 8]
            val azx = testBoxes[base + 9]
            val azy = testBoxes[base + 10]
            val azz = testBoxes[base + 11]

            var minSx = maxXBound
            var maxSx = 0.0f
            var minSy = maxYBound
            var maxSy = 0.0f
            var minZ = 1.0f
            var crossesNear = false

            for (c in 0 until 8) {
                val sx = if ((c and 1) != 0) 1.0f else -1.0f
                val sy = if ((c and 2) != 0) 1.0f else -1.0f
                val sz = if ((c and 4) != 0) 1.0f else -1.0f
                val px = cx + sx * axx + sy * ayx + sz * azx
                val py = cy + sx * axy + sy * ayy + sz * azy
                val pz = cz + sx * axz + sy * ayz + sz * azz
                val cw = m3 * px + m7 * py + m11 * pz + m15
                if (cw <= NEAR_CLIP_W) {
                    crossesNear = true
                    break
                }
                val invW = 1.0f / cw
                val pxS = ((m0 * px + m4 * py + m8 * pz + m12) * invW + 1.0f) * halfW
                val pyS = (1.0f - (m1 * px + m5 * py + m9 * pz + m13) * invW) * halfH
                val pzS = (m2 * px + m6 * py + m10 * pz + m14) * invW
                if (pxS < minSx) minSx = pxS
                if (pxS > maxSx) maxSx = pxS
                if (pyS < minSy) minSy = pyS
                if (pyS > maxSy) maxSy = pyS
                if (pzS < minZ) minZ = pzS
            }

            if (crossesNear || minZ <= 0.0f ||
                maxSx < 0.0f || minSx > maxXBound || maxSy < 0.0f || minSy > maxYBound
            ) {
                outOccluded[b] = 0
                continue
            }

            val x0 = maxOf(0, floor(minSx).toInt())
            val x1 = minOf(width - 1, floor(maxSx).toInt())
            val y0 = maxOf(0, floor(minSy).toInt())
            val y1 = minOf(height - 1, floor(maxSy).toInt())
            if (x0 > x1 || y0 > y1) {
                outOccluded[b] = 0
                continue
            }

            val span = maxOf(x1 - x0 + 1, y1 - y0 + 1)
            var mip = if (span > 1) 31 - Integer.numberOfLeadingZeros(span) else 0
            if (mip >= levels) mip = levels - 1
            while (mip + 1 < levels) {
                val mx0 = minOf(s.widths[mip] - 1, x0 ushr mip)
                val mx1 = minOf(s.widths[mip] - 1, x1 ushr mip)
                val my0 = minOf(s.heights[mip] - 1, y0 ushr mip)
                val my1 = minOf(s.heights[mip] - 1, y1 ushr mip)
                if ((mx1 - mx0) <= 1 && (my1 - my0) <= 1) break
                mip++
            }

            val mipOff = s.offsets[mip]
            val mw = s.widths[mip]
            val mh = s.heights[mip]
            val mx0 = minOf(mw - 1, x0 ushr mip)
            val mx1 = minOf(mw - 1, x1 ushr mip)
            val my0 = minOf(mh - 1, y0 ushr mip)
            val my1 = minOf(mh - 1, y1 ushr mip)

            var maxOccZ = 0.0f
            for (my in my0..my1) {
                val rowOff = mipOff + my * mw
                for (mx in mx0..mx1) {
                    val v = hizPyramid[rowOff + mx]
                    if (v > maxOccZ) maxOccZ = v
                }
            }

            val occluded = minZ > (maxOccZ + DEPTH_BIAS)
            outOccluded[b] = if (occluded) 1 else 0
            if (occluded) occludedCount++
        }
        return occludedCount
    }

    private fun isPowerOfTwo(v: Int): Boolean = v > 0 && (v and (v - 1)) == 0

    private fun computeMipOffsets(
        width: Int,
        height: Int,
        outOffsets: IntArray,
        outWidths: IntArray,
        outHeights: IntArray,
    ): Int {
        var levels = 0
        var offset = 0
        var w = width
        var h = height
        while (levels < MAX_MIP_LEVELS) {
            outOffsets[levels] = offset
            outWidths[levels] = w
            outHeights[levels] = h
            offset += w * h
            levels++
            if (w == 1 && h == 1) break
            w = if (w > 1) w ushr 1 else 1
            h = if (h > 1) h ushr 1 else 1
        }
        return levels
    }

    private fun clipPolyNearW(s: ThreadScratch): Int {
        var outCount = 0
        var prevX = s.faceInX[3]
        var prevY = s.faceInY[3]
        var prevZ = s.faceInZ[3]
        var prevW = s.faceInW[3]
        var prevD = prevW - NEAR_CLIP_W
        var prevIn = prevD >= 0.0f

        for (i in 0 until 4) {
            val currX = s.faceInX[i]
            val currY = s.faceInY[i]
            val currZ = s.faceInZ[i]
            val currW = s.faceInW[i]
            val currD = currW - NEAR_CLIP_W
            val currIn = currD >= 0.0f

            if (currIn != prevIn && outCount < MAX_CLIPPED_VERTS) {
                val denom = prevD - currD
                val t = if (abs(denom) > 1e-12f) prevD / denom else 0.0f
                s.clipX[outCount] = prevX + (currX - prevX) * t
                s.clipY[outCount] = prevY + (currY - prevY) * t
                s.clipZ[outCount] = prevZ + (currZ - prevZ) * t
                s.clipW[outCount] = prevW + (currW - prevW) * t
                outCount++
            }
            if (currIn && outCount < MAX_CLIPPED_VERTS) {
                s.clipX[outCount] = currX
                s.clipY[outCount] = currY
                s.clipZ[outCount] = currZ
                s.clipW[outCount] = currW
                outCount++
            }
            prevX = currX
            prevY = currY
            prevZ = currZ
            prevW = currW
            prevD = currD
            prevIn = currIn
        }
        return outCount
    }

    private fun rasterizeConvexPolyConservative(
        s: ThreadScratch,
        count: Int,
        width: Int,
        height: Int,
        depthBuf: FloatArray,
    ) {
        if (count < 3) return
        val v0x = s.screenX[0]
        val v0y = s.screenY[0]
        val v0z = s.screenZ[0]

        var bestArea2 = 0.0f
        var bestI = 1
        var bestJ = 2
        var signedArea2 = 0.0f
        for (i in 1 until count - 1) {
            val ax = s.screenX[i] - v0x
            val ay = s.screenY[i] - v0y
            val bx = s.screenX[i + 1] - v0x
            val by = s.screenY[i + 1] - v0y
            val triArea2 = ax * by - ay * bx
            signedArea2 += triArea2
            if (triArea2 < bestArea2) {
                bestArea2 = triArea2
                bestI = i
                bestJ = i + 1
            }
        }
        if (signedArea2 >= -1e-4f || bestArea2 >= -1e-5f) return

        var minXf = v0x
        var maxXf = v0x
        var minYf = v0y
        var maxYf = v0y
        for (i in 1 until count) {
            val vx = s.screenX[i]
            val vy = s.screenY[i]
            if (vx < minXf) minXf = vx
            if (vx > maxXf) maxXf = vx
            if (vy < minYf) minYf = vy
            if (vy > maxYf) maxYf = vy
        }

        val minX = maxOf(0, floor(minXf).toInt())
        val maxX = minOf(width - 1, ceil(maxXf).toInt() - 1)
        val minY = maxOf(0, floor(minYf).toInt())
        val maxY = minOf(height - 1, ceil(maxYf).toInt() - 1)
        if (minX > maxX || minY > maxY) return

        val invArea = 1.0f / bestArea2
        val dzA = s.screenZ[bestI] - v0z
        val dzB = s.screenZ[bestJ] - v0z
        val dxA = s.screenX[bestI] - v0x
        val dyA = s.screenY[bestI] - v0y
        val dxB = s.screenX[bestJ] - v0x
        val dyB = s.screenY[bestJ] - v0y
        val dzDx = (dzA * dyB - dzB * dyA) * invArea
        val dzDy = (dxA * dzB - dxB * dzA) * invArea
        val zPixelConserv = 0.5f * (abs(dzDx) + abs(dzDy))
        val zOrigin = v0z - dzDx * v0x - dzDy * v0y + zPixelConserv

        var edgeCount = 0
        for (i in 0 until count) {
            val next = if (i + 1 == count) 0 else i + 1
            val p0x = s.screenX[i]
            val p0y = s.screenY[i]
            val dx = s.screenX[next] - p0x
            val dy = s.screenY[next] - p0y
            if (dx * dx + dy * dy < 1e-8f) continue
            val a = dy
            val b = -dx
            val c = dx * p0y - dy * p0x - 0.5f * (abs(a) + abs(b))
            s.edgeA[edgeCount] = a
            s.edgeB[edgeCount] = b
            s.edgeC[edgeCount] = c
            edgeCount++
        }
        if (edgeCount < 3) return

        val startX = minX + 0.5f
        val startY = minY + 0.5f
        for (e in 0 until edgeCount) {
            s.rowE[e] = s.edgeA[e] * startX + s.edgeB[e] * startY + s.edgeC[e]
        }
        var rowZ = zOrigin + dzDx * startX + dzDy * startY

        for (py in minY..maxY) {
            val rowOff = py * width
            for (e in 0 until edgeCount) {
                s.curE[e] = s.rowE[e]
            }
            var curZ = rowZ
            for (px in minX..maxX) {
                var inside = true
                for (e in 0 until edgeCount) {
                    if (s.curE[e] < 0.0f) {
                        inside = false
                        break
                    }
                }
                if (inside) {
                    val clampedZ = curZ.coerceIn(0.0f, 1.0f)
                    val idx = rowOff + px
                    if (clampedZ < depthBuf[idx]) {
                        depthBuf[idx] = clampedZ
                    }
                }
                for (e in 0 until edgeCount) {
                    s.curE[e] += s.edgeA[e]
                }
                curZ += dzDx
            }
            for (e in 0 until edgeCount) {
                s.rowE[e] += s.edgeB[e]
            }
            rowZ += dzDy
        }
    }

    private fun buildHiZPyramid(
        levels: Int,
        offsets: IntArray,
        widths: IntArray,
        heights: IntArray,
        hiz: FloatArray,
    ) {
        for (lvl in 1 until levels) {
            val srcOff = offsets[lvl - 1]
            val dstOff = offsets[lvl]
            val srcW = widths[lvl - 1]
            val srcH = heights[lvl - 1]
            val dstW = widths[lvl]
            val dstH = heights[lvl]

            if (srcW >= 2 && srcH >= 2) {
                for (y in 0 until dstH) {
                    val r0 = srcOff + (y * 2) * srcW
                    val r1 = srcOff + (y * 2 + 1) * srcW
                    val outRow = dstOff + y * dstW
                    for (x in 0 until dstW) {
                        val sx = x * 2
                        val m0 = maxOf(hiz[r0 + sx], hiz[r0 + sx + 1])
                        val m1 = maxOf(hiz[r1 + sx], hiz[r1 + sx + 1])
                        hiz[outRow + x] = maxOf(m0, m1)
                    }
                }
            } else if (srcW >= 2) {
                for (x in 0 until dstW) {
                    hiz[dstOff + x] = maxOf(hiz[srcOff + x * 2], hiz[srcOff + x * 2 + 1])
                }
            } else {
                for (y in 0 until dstH) {
                    hiz[dstOff + y] = maxOf(hiz[srcOff + y * 2], hiz[srcOff + y * 2 + 1])
                }
            }
        }
    }
}

/**
 * Allocation-free builder for the column-major 4x4 region-space (Z-up) perspective View-Projection
 * matrix matching [app.linkpoint.core.scene.FrustumCuller.fromCamera].
 */
object OcclusionViewProj {
    fun buildFromCamera(
        pose: CameraPose,
        aspect: Float,
        near: Float = 0.1f,
        far: Float = 256f,
        outMatrix: FloatArray,
    ): Boolean {
        if (outMatrix.size < 16 || !aspect.isFinite() || aspect <= 0.05f || near <= 0f || far <= near) {
            return false
        }
        val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val right = fwd.cross(pose.up).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val up = right.cross(fwd).normalized(1e-6f, Vec3(0f, 0f, 1f))

        val halfTan = tan(Math.toRadians((pose.fovYDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()
        if (!halfTan.isFinite() || halfTan <= 1e-6f) return false
        val fy = 1.0f / halfTan
        val fx = fy / aspect.coerceAtLeast(0.2f)
        val a = far / (far - near)
        val b = -(near * far) / (far - near)

        val ex = pose.eye.x
        val ey = pose.eye.y
        val ez = pose.eye.z
        val tx = -(right.x * ex + right.y * ey + right.z * ez)
        val ty = -(up.x * ex + up.y * ey + up.z * ez)
        val tz = -(fwd.x * ex + fwd.y * ey + fwd.z * ez)

        outMatrix[0] = right.x * fx
        outMatrix[1] = up.x * fy
        outMatrix[2] = fwd.x * a
        outMatrix[3] = fwd.x

        outMatrix[4] = right.y * fx
        outMatrix[5] = up.y * fy
        outMatrix[6] = fwd.y * a
        outMatrix[7] = fwd.y

        outMatrix[8] = right.z * fx
        outMatrix[9] = up.z * fy
        outMatrix[10] = fwd.z * a
        outMatrix[11] = fwd.z

        outMatrix[12] = tx * fx
        outMatrix[13] = ty * fy
        outMatrix[14] = tz * a + b
        outMatrix[15] = tz
        return true
    }

    /** Packs an oriented box `(center, rot, halfExtents)` into 12 floats at `out[offset..offset+11]`. */
    fun packObb(
        center: Vec3,
        rot: Quat,
        hx: Float,
        hy: Float,
        hz: Float,
        out: FloatArray,
        offset: Int,
    ) {
        val qx = rot.x
        val qy = rot.y
        val qz = rot.z
        val qw = rot.w
        val xx = qx * qx
        val yy = qy * qy
        val zz = qz * qz
        val xy = qx * qy
        val xz = qx * qz
        val yz = qy * qz
        val wx = qw * qx
        val wy = qw * qy
        val wz = qw * qz

        out[offset] = center.x
        out[offset + 1] = center.y
        out[offset + 2] = center.z

        // Rotated local X * hx
        out[offset + 3] = (1f - 2f * (yy + zz)) * hx
        out[offset + 4] = (2f * (xy + wz)) * hx
        out[offset + 5] = (2f * (xz - wy)) * hx

        // Rotated local Y * hy
        out[offset + 6] = (2f * (xy - wz)) * hy
        out[offset + 7] = (1f - 2f * (xx + zz)) * hy
        out[offset + 8] = (2f * (yz + wx)) * hy

        // Rotated local Z * hz
        out[offset + 9] = (2f * (xz + wy)) * hz
        out[offset + 10] = (2f * (yz - wx)) * hz
        out[offset + 11] = (1f - 2f * (xx + yy)) * hz
    }

    /** Packs an axis-aligned box `(center, halfExtents)` into 12 floats at `out[offset..offset+11]`. */
    fun packAabb(
        cx: Float,
        cy: Float,
        cz: Float,
        hx: Float,
        hy: Float,
        hz: Float,
        out: FloatArray,
        offset: Int,
    ) {
        out[offset] = cx
        out[offset + 1] = cy
        out[offset + 2] = cz
        out[offset + 3] = hx
        out[offset + 4] = 0f
        out[offset + 5] = 0f
        out[offset + 6] = 0f
        out[offset + 7] = hy
        out[offset + 8] = 0f
        out[offset + 9] = 0f
        out[offset + 10] = 0f
        out[offset + 11] = hz
    }
}

/**
 * Per-pass configuration for software Hi-Z occlusion culling in [SharedSceneCuller].
 */
data class OcclusionCullingConfig(
    val enabled: Boolean = true,
    val viewProj: FloatArray? = null,
    val pbrAlphaModeForFace: (SimObject, Int) -> AlphaMode? = { _, _ -> null },
    val textureHasAlpha: ((UUID) -> Boolean?)? = null,
    val meshOccluderProxyBox: ((UUID) -> MeshOccluderProxyBox?)? = null,
    val heightmapSnapshot: HeightmapSnapshot? = null,
    val backend: SoftwareOcclusionBackend = NativeSoftwareOcclusionRasterizer,
    val width: Int = KotlinSoftwareOcclusionRasterizer.DEFAULT_WIDTH,
    val height: Int = KotlinSoftwareOcclusionRasterizer.DEFAULT_HEIGHT,
    val maxOccluders: Int = DEFAULT_MAX_OCCLUDERS,
    val hysteresisFrames: Int = DEFAULT_HYSTERESIS_FRAMES,
) {
    companion object {
        const val DEFAULT_MAX_OCCLUDERS: Int = 96
        const val DEFAULT_HYSTERESIS_FRAMES: Int = 2
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OcclusionCullingConfig) return false
        return enabled == other.enabled &&
            (viewProj?.contentEquals(other.viewProj) ?: (other.viewProj == null)) &&
            heightmapSnapshot === other.heightmapSnapshot &&
            width == other.width &&
            height == other.height &&
            maxOccluders == other.maxOccluders &&
            hysteresisFrames == other.hysteresisFrames
    }

    override fun hashCode(): Int {
        var result = enabled.hashCode()
        result = 31 * result + (viewProj?.contentHashCode() ?: 0)
        result = 31 * result + (heightmapSnapshot?.version ?: 0)
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + maxOccluders
        result = 31 * result + hysteresisFrames
        return result
    }
}

/**
 * Policy helpers for conservative opaque box occluder selection and tier/debug gating.
 */
object SoftwareOcclusionPolicy {
    private const val PARAM_EPS: Float = 1e-3f
    private const val MIN_OCCLUDER_THICKNESS_M: Float = 0.05f
    private const val MIN_OCCLUDER_MAJOR_EXTENT_M: Float = 0.5f
    private const val OPAQUE_ALPHA_THRESHOLD: Float = 0.99f
    private const val BOX_FACE_COUNT: Int = 6

    /**
     * Software occlusion is automatically disabled on [DeviceTier.CONSTRAINED], when
     * [RenderDebugFilter.enableOcclusionCulling] is turned off, when Battery Saver is active,
     * under non-[ThermalHeadroomTier.NORMAL] thermal pressure, or under
     * [AdaptiveFrameGovernor.BudgetTier.CONSERVE] frame pacing.
     */
    fun isEnabled(
        deviceTier: DeviceTier,
        filter: RenderDebugFilter,
        thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        batterySaverEnabled: Boolean = false,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    ): Boolean = deviceTier != DeviceTier.CONSTRAINED &&
        filter.enableOcclusionCulling &&
        !batterySaverEnabled &&
        thermalTier == ThermalHeadroomTier.NORMAL &&
        budgetTier != AdaptiveFrameGovernor.BudgetTier.CONSERVE

    /**
     * Returns true iff [o] is a conservative solid opaque un-hollowed, un-cut, un-twisted,
     * un-tapered, un-sheared box prim whose 6 faces all have full opacity and no alpha-masked,
     * alpha-blended, or unresolved PBR material.
     */
    fun isEligibleOpaqueBoxOccluder(
        o: SimObject,
        pbrAlphaModeForFace: (SimObject, Int) -> AlphaMode? = { _, _ -> null },
        textureHasAlpha: ((UUID) -> Boolean?)? = null,
    ): Boolean {
        if (o.pcode != PCode.PRIM) return false
        if (o.sculpt != null) return false
        if (o.hasFlexible || o.flexible != null) return false
        if (o.isAnimesh || o.isReflectionProbe) return false
        if (WaterPrim.isWaterMarker(o.text)) return false

        val sx = abs(o.scale.x)
        val sy = abs(o.scale.y)
        val sz = abs(o.scale.z)
        if (sx < MIN_OCCLUDER_THICKNESS_M || sy < MIN_OCCLUDER_THICKNESS_M || sz < MIN_OCCLUDER_THICKNESS_M) {
            return false
        }
        var majorAxes = 0
        if (sx >= MIN_OCCLUDER_MAJOR_EXTENT_M) majorAxes++
        if (sy >= MIN_OCCLUDER_MAJOR_EXTENT_M) majorAxes++
        if (sz >= MIN_OCCLUDER_MAJOR_EXTENT_M) majorAxes++
        if (majorAxes < 2) return false

        val p = o.params
        // Solid box: linear path (0x10) + square profile (low nibble == 1).
        if (p.pathCurve != 0x10) return false
        if ((p.profileCurve and 0x0F) != 1) return false
        if (p.pathBegin > PARAM_EPS || p.pathEnd < 1f - PARAM_EPS) return false
        if (p.profileBegin > PARAM_EPS || p.profileEnd < 1f - PARAM_EPS) return false
        if (p.profileHollow > PARAM_EPS) return false
        if (abs(p.twist) > PARAM_EPS || abs(p.twistBegin) > PARAM_EPS) return false
        if (abs(p.taperX) > PARAM_EPS || abs(p.taperY) > PARAM_EPS) return false
        if (abs(p.shearX) > PARAM_EPS || abs(p.shearY) > PARAM_EPS) return false
        if (abs(p.pathScaleX - 1f) > PARAM_EPS || abs(p.pathScaleY - 1f) > PARAM_EPS) return false
        if (abs(p.skew) > PARAM_EPS || abs(p.radiusOffset) > PARAM_EPS) return false

        return areFacesConservativeOpaque(o, BOX_FACE_COUNT, pbrAlphaModeForFace, textureHasAlpha)
    }

    /**
     * Returns the conservative local-space [MeshOccluderProxyBox] iff [o] is an opaque, non-rigged,
     * solid uploaded mesh ([SculptKind.MESH]) carrying a verified proxy box whose world-scaled
     * extents meet minimum occluder dimensions and whose faces are all provably opaque.
     *
     * Sculpted prims, flexible prims, animesh, reflection probes, water markers, alpha-blended /
     * alpha-masked / unresolved-texture / unresolved-PBR faces are always excluded.
     */
    fun resolveEligibleOpaqueMeshOccluderProxyBox(
        o: SimObject,
        pbrAlphaModeForFace: (SimObject, Int) -> AlphaMode? = { _, _ -> null },
        textureHasAlpha: ((UUID) -> Boolean?)? = null,
        meshOccluderProxyBox: ((UUID) -> MeshOccluderProxyBox?)? = null,
    ): MeshOccluderProxyBox? {
        if (o.pcode != PCode.PRIM) return null
        val sculpt = o.sculpt ?: return null
        if (sculpt.kind != SculptKind.MESH) return null
        if (o.hasFlexible || o.flexible != null) return null
        if (o.isAnimesh || o.isReflectionProbe) return null
        if (WaterPrim.isWaterMarker(o.text)) return null

        val proxy = meshOccluderProxyBox?.invoke(sculpt.assetId) ?: return null
        val wx = abs(o.scale.x) * proxy.extentX
        val wy = abs(o.scale.y) * proxy.extentY
        val wz = abs(o.scale.z) * proxy.extentZ
        if (wx < MIN_OCCLUDER_THICKNESS_M || wy < MIN_OCCLUDER_THICKNESS_M || wz < MIN_OCCLUDER_THICKNESS_M) {
            return null
        }
        var majorAxes = 0
        if (wx >= MIN_OCCLUDER_MAJOR_EXTENT_M) majorAxes++
        if (wy >= MIN_OCCLUDER_MAJOR_EXTENT_M) majorAxes++
        if (wz >= MIN_OCCLUDER_MAJOR_EXTENT_M) majorAxes++
        if (majorAxes < 2) return null

        val faceCount = maxOf(proxy.faceCount, o.materialIds.size).coerceAtLeast(1)
        if (!areFacesConservativeOpaque(o, faceCount, pbrAlphaModeForFace, textureHasAlpha)) {
            return null
        }
        return proxy
    }

    private fun areFacesConservativeOpaque(
        o: SimObject,
        faceCount: Int,
        pbrAlphaModeForFace: (SimObject, Int) -> AlphaMode?,
        textureHasAlpha: ((UUID) -> Boolean?)?,
    ): Boolean {
        val textures = o.textures
        for (faceIdx in 0 until faceCount) {
            if (textures != null) {
                val face = textures.face(faceIdx)
                val alpha = if (face.color.size >= 4) face.color[3] else 1f
                if (!alpha.isFinite() || alpha < OPAQUE_ALPHA_THRESHOLD) return false
            }
            val pbrAlpha = pbrAlphaModeForFace(o, faceIdx)
            // PBR OPAQUE explicitly ignores texture alpha. Legacy textured faces are
            // not known opaque until the texture metadata proves it; a missing texture
            // or an unconfigured resolver must not turn alpha-cutout geometry into a wall.
            val face = textures?.face(faceIdx)
            if (pbrAlpha != AlphaMode.OPAQUE && face != null && face.hasTexture &&
                face.textureId != FaceAppearance.BLANK_ID && textureHasAlpha?.invoke(face.textureId) != false
            ) {
                return false
            }
            if (pbrAlpha == AlphaMode.MASK || pbrAlpha == AlphaMode.BLEND) {
                return false
            }
            val matId = o.materialIds.getOrNull(faceIdx)
            if (matId != null && matId != FaceAppearance.NULL_ID && pbrAlpha == null) {
                // Conservative: never use a face with an unresolved PBR material as an occluder.
                return false
            }
        }
        return true
    }
}

/**
 * Allocation-free open-addressed primitive tracker implementing temporal occlusion hysteresis:
 * requires [requiredFrames] (default 2) consecutive occluded frames before hiding an object,
 * and unhides immediately (streak = 0) on the first visible frame.
 *
 * Owned per-thread inside [SharedSceneCuller.Scratch].
 */
internal class OcclusionHysteresisTracker(initialCapacity: Int = 256) {
    private var mask: Int
    private var keys: LongArray
    private var streaks: IntArray
    private var epochs: IntArray
    private var size: Int = 0
    private var currentEpoch: Int = 0

    init {
        var cap = 16
        while (cap < initialCapacity) cap = cap shl 1
        mask = cap - 1
        keys = LongArray(cap) { EMPTY_KEY }
        streaks = IntArray(cap)
        epochs = IntArray(cap)
    }

    fun beginFrame() {
        currentEpoch++
        if (currentEpoch == 0) {
            Arrays.fill(epochs, 0)
            currentEpoch = 1
        }
    }

    /**
     * Records a raw occlusion test result for [localId] in the current frame.
     * Returns the updated consecutive occluded streak (`0` when visible).
     */
    fun recordResult(localId: Long, rawOccluded: Boolean): Int {
        if (localId == EMPTY_KEY) return 0
        if (!rawOccluded) {
            removeIfPresent(localId)
            return 0
        }
        if ((size + 1) * 10 >= keys.size * 7) {
            rehash(keys.size shl 1)
        }
        var slot = hash(localId) and mask
        var firstTombstone = -1
        while (true) {
            val k = keys[slot]
            if (k == localId) {
                val nextStreak = if (epochs[slot] == currentEpoch - 1) streaks[slot] + 1 else 1
                streaks[slot] = nextStreak
                epochs[slot] = currentEpoch
                return nextStreak
            }
            if (k == EMPTY_KEY) {
                val target = if (firstTombstone >= 0) firstTombstone else slot
                keys[target] = localId
                streaks[target] = 1
                epochs[target] = currentEpoch
                size++
                return 1
            }
            if (k == TOMBSTONE_KEY && firstTombstone < 0) {
                firstTombstone = slot
            }
            slot = (slot + 1) and mask
        }
    }

    /** Prunes entries that were not seen as occluded in the current frame (so absent objects reset). */
    fun endFrame() {
        val epoch = currentEpoch
        for (i in keys.indices) {
            val k = keys[i]
            if (k != EMPTY_KEY && k != TOMBSTONE_KEY && epochs[i] != epoch) {
                keys[i] = TOMBSTONE_KEY
                streaks[i] = 0
                epochs[i] = 0
                size--
            }
        }
    }

    fun clear() {
        Arrays.fill(keys, EMPTY_KEY)
        Arrays.fill(streaks, 0)
        Arrays.fill(epochs, 0)
        size = 0
        currentEpoch = 0
    }

    private fun removeIfPresent(localId: Long) {
        var slot = hash(localId) and mask
        while (true) {
            val k = keys[slot]
            if (k == EMPTY_KEY) return
            if (k == localId) {
                keys[slot] = TOMBSTONE_KEY
                streaks[slot] = 0
                epochs[slot] = 0
                size--
                return
            }
            slot = (slot + 1) and mask
        }
    }

    private fun rehash(newCap: Int) {
        val oldKeys = keys
        val oldStreaks = streaks
        val oldEpochs = epochs
        keys = LongArray(newCap) { EMPTY_KEY }
        streaks = IntArray(newCap)
        epochs = IntArray(newCap)
        mask = newCap - 1
        size = 0
        for (i in oldKeys.indices) {
            val k = oldKeys[i]
            if (k != EMPTY_KEY && k != TOMBSTONE_KEY) {
                var slot = hash(k) and mask
                while (keys[slot] != EMPTY_KEY) {
                    slot = (slot + 1) and mask
                }
                keys[slot] = k
                streaks[slot] = oldStreaks[i]
                epochs[slot] = oldEpochs[i]
                size++
            }
        }
    }

    private fun hash(id: Long): Int {
        var x = id xor (id ushr 33)
        x *= -0xae502812aa7333L
        x = x xor (x ushr 33)
        return x.toInt()
    }

    companion object {
        private const val EMPTY_KEY: Long = Long.MIN_VALUE
        private const val TOMBSTONE_KEY: Long = Long.MIN_VALUE + 1L
    }
}
