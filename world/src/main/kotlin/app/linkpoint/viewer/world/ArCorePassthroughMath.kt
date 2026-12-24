package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin snapshot of an ARCore Environmental HDR light estimate converted into
 * Linkpoint's Z-up world coordinate system.
 */
data class ArCoreHdrLightEstimate(
    /** Normalized light-travel direction in Linkpoint Z-up space (matching Filament `LightManager.setDirection`). */
    val directionX: Float,
    val directionY: Float,
    val directionZ: Float,
    /** Normalized linear RGB directional light color in `[0, 1]`. */
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    /** Directional light intensity in lux, clamped to Filament-safe physical bounds. */
    val intensityLux: Float,
    /** 9-band x RGB (27 floats) 3-band spherical harmonics irradiance in Linkpoint Z-up space. */
    val shCoefficients: FloatArray,
    /** Estimated ambient RGB intensity for unlit/amblit compatibility. */
    val ambientRgb: FloatArray,
    val timestampNanos: Long = 0L,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ArCoreHdrLightEstimate) return false
        return directionX == other.directionX &&
            directionY == other.directionY &&
            directionZ == other.directionZ &&
            colorR == other.colorR &&
            colorG == other.colorG &&
            colorB == other.colorB &&
            intensityLux == other.intensityLux &&
            shCoefficients.contentEquals(other.shCoefficients) &&
            ambientRgb.contentEquals(other.ambientRgb) &&
            timestampNanos == other.timestampNanos
    }

    override fun hashCode(): Int {
        var result = directionX.hashCode()
        result = 31 * result + directionY.hashCode()
        result = 31 * result + directionZ.hashCode()
        result = 31 * result + colorR.hashCode()
        result = 31 * result + colorG.hashCode()
        result = 31 * result + colorB.hashCode()
        result = 31 * result + intensityLux.hashCode()
        result = 31 * result + shCoefficients.contentHashCode()
        result = 31 * result + ambientRgb.contentHashCode()
        result = 31 * result + timestampNanos.hashCode()
        return result
    }
}

/**
 * Pure-Kotlin coordinate conversion between ARCore's right-handed Y-up tracking space
 * (`+X` right, `+Y` up, `-Z` forward) and Linkpoint's right-handed Z-up Second Life space
 * (`+X` east, `+Y` north, `+Z` up).
 */
object ArCoreCoordinateBridge {
    const val MIN_AVATAR_SCALE = 0.35f
    const val MAX_AVATAR_SCALE = 2.50f
    const val MIN_SUBJECT_SCALE = 0.02f
    const val MAX_SUBJECT_SCALE = 2.50f
    const val DEFAULT_TABLETOP_FOOTPRINT_METERS = 0.50f
    const val DEFAULT_ANCHOR_DISTANCE_METERS = 2.0f
    const val DEFAULT_TABLETOP_ANCHOR_DISTANCE_METERS = 1.25f

    /** Clamp avatar scale ratio to a comfortable AR tabletop-to-life-size range. */
    fun clampScale(scale: Float): Float = if (scale.isFinite()) {
        scale.coerceIn(MIN_AVATAR_SCALE, MAX_AVATAR_SCALE)
    } else {
        1.0f
    }

    /** Clamp generalized spatial inspector subject scale ratio (`0.02x` to `2.50x`). */
    fun clampSubjectScale(scale: Float): Float = if (scale.isFinite()) {
        scale.coerceIn(MIN_SUBJECT_SCALE, MAX_SUBJECT_SCALE)
    } else {
        1.0f
    }

    /**
     * Compute the tabletop auto-fit scale factor so a subject with metric [boundsSizeMeters]
     * fits inside a desk footprint of [targetFootprintMeters] (default `0.50 m`).
     * Objects already smaller than or equal to [targetFootprintMeters] default to `1.0f` (true scale).
     */
    fun computeTabletopAutoFitScale(
        boundsSizeMeters: Vec3,
        targetFootprintMeters: Float = DEFAULT_TABLETOP_FOOTPRINT_METERS,
    ): Float {
        val sx = if (boundsSizeMeters.x.isFinite()) abs(boundsSizeMeters.x) else 0f
        val sy = if (boundsSizeMeters.y.isFinite()) abs(boundsSizeMeters.y) else 0f
        val sz = if (boundsSizeMeters.z.isFinite()) abs(boundsSizeMeters.z) else 0f
        val maxExtent = max(sx, max(sy, sz))
        val safeTarget = if (targetFootprintMeters.isFinite() && targetFootprintMeters > 1e-3f) {
            targetFootprintMeters
        } else {
            DEFAULT_TABLETOP_FOOTPRINT_METERS
        }
        if (maxExtent <= safeTarget || maxExtent <= 1e-4f) {
            return 1.0f
        }
        return clampSubjectScale(safeTarget / maxExtent)
    }

    /**
     * Format a human-readable scale ratio badge for the inspector UI (e.g. `"1:4"`, `"1:1"`, `"1.5x"`).
     */
    fun formatScaleRatioBadge(scale: Float): String {
        val safe = clampSubjectScale(scale)
        if (abs(safe - 1.0f) <= 0.03f) return "1:1"
        return if (safe < 1.0f) {
            val denom = (1.0f / safe).let { kotlin.math.round(it).toInt().coerceIn(2, 50) }
            "1:$denom"
        } else {
            val tenths = kotlin.math.round(safe * 10f).toInt()
            "${tenths / 10}.${tenths % 10}x"
        }
    }

    /**
     * Compute Filament camera near/far clip planes in Linkpoint world space for an ARCore subject
     * rendered at [subjectScale], keeping physical near clipping around ~5 cm without near-plane
     * clipping or depth precision collapse across `0.02x` to `2.50x`.
     */
    fun computeSubjectNearFarPlanes(
        subjectScale: Float,
        subjectRadiusMeters: Float = 1.0f,
    ): Pair<Float, Float> {
        val safeScale = clampSubjectScale(subjectScale)
        val safeRadius = if (subjectRadiusMeters.isFinite() && subjectRadiusMeters > 0.01f) {
            subjectRadiusMeters
        } else {
            1.0f
        }
        val near = (0.05f / safeScale).coerceIn(0.02f, 5.0f)
        val far = max(60f, max(40f / safeScale, safeRadius * 12f)).coerceIn(60f, 2500f)
        return near to far
    }

    /** Convert a direction or point vector from ARCore Y-up `(x, y, z)` to Linkpoint Z-up `(x, -z, y)`. */
    fun arVectorToWorldZUp(x: Float, y: Float, z: Float): Vec3 = Vec3(x, -z, y)

    /**
     * Resolve the avatar's sole/foot position in Linkpoint Z-up space from its center/pelvis
     * position [avatarCenterPos], subtracting [soleToPelvisOffsetMeters] (defaulting to
     * [AvatarRig.SOLE_TO_PELVIS]).
     */
    fun resolveAvatarFootPosition(
        avatarCenterPos: Vec3,
        soleToPelvisOffsetMeters: Float = AvatarRig.SOLE_TO_PELVIS,
    ): Vec3 = Vec3(
        avatarCenterPos.x,
        avatarCenterPos.y,
        avatarCenterPos.z - soleToPelvisOffsetMeters,
    )

    /**
     * Compute a column-major 4x4 Filament camera model matrix (`DoubleArray(16)`) in Linkpoint's
     * Z-up world space so the avatar standing at [avatarFootPos] appears anchored at [anchorMatrixAr]
     * with user [yawOffsetRad] and [avatarScale].
     */
    fun computeFilamentCameraModelMatrix(
        cameraMatrixAr: FloatArray,
        anchorMatrixAr: FloatArray,
        avatarFootPos: Vec3,
        yawOffsetRad: Float = 0f,
        avatarScale: Float = 1f,
    ): DoubleArray = computeSubjectCameraModelMatrix(
        cameraMatrixAr = cameraMatrixAr,
        anchorMatrixAr = anchorMatrixAr,
        subjectBasePos = avatarFootPos,
        yawOffsetRad = yawOffsetRad,
        subjectScale = clampScale(avatarScale),
    )

    /**
     * Compute a column-major 4x4 Filament camera model matrix (`DoubleArray(16)`) in Linkpoint's
     * Z-up world space so an arbitrary bounding-box subject resting at [subjectBasePos] appears
     * anchored at [anchorMatrixAr] with user [yawOffsetRad] and generalized [subjectScale]
     * (`0.02x` to `2.50x`).
     *
     * Both [cameraMatrixAr] and [anchorMatrixAr] are column-major 4x4 rigid-body transforms
     * (`FloatArray(16)`) as returned by ARCore `Pose.toMatrix(...)`.
     */
    fun computeSubjectCameraModelMatrix(
        cameraMatrixAr: FloatArray,
        anchorMatrixAr: FloatArray,
        subjectBasePos: Vec3,
        yawOffsetRad: Float = 0f,
        subjectScale: Float = 1f,
    ): DoubleArray {
        require(cameraMatrixAr.size >= 16) { "cameraMatrixAr must have at least 16 floats" }
        require(anchorMatrixAr.size >= 16) { "anchorMatrixAr must have at least 16 floats" }

        val safeScale = clampSubjectScale(subjectScale)
        val invScale = 1.0 / safeScale.toDouble()

        // Invert rigid-body anchorMatrixAr: R_a^T and -R_a^T * t_a
        val ax = anchorMatrixAr[12].toDouble()
        val ay = anchorMatrixAr[13].toDouble()
        val az = anchorMatrixAr[14].toDouble()

        val dx = cameraMatrixAr[12].toDouble() - ax
        val dy = cameraMatrixAr[13].toDouble() - ay
        val dz = cameraMatrixAr[14].toDouble() - az

        // Relative translation in anchor-local ARCore Y-up space: t_rel = R_a^T * (t_c - t_a)
        val relTx = anchorMatrixAr[0] * dx + anchorMatrixAr[1] * dy + anchorMatrixAr[2] * dz
        val relTy = anchorMatrixAr[4] * dx + anchorMatrixAr[5] * dy + anchorMatrixAr[6] * dz
        val relTz = anchorMatrixAr[8] * dx + anchorMatrixAr[9] * dy + anchorMatrixAr[10] * dz

        // Relative rotation in anchor-local ARCore Y-up space: R_rel = R_a^T * R_c (column-major 3x3)
        val rRel = DoubleArray(9)
        for (col in 0 until 3) {
            val c0 = cameraMatrixAr[col * 4].toDouble()
            val c1 = cameraMatrixAr[col * 4 + 1].toDouble()
            val c2 = cameraMatrixAr[col * 4 + 2].toDouble()
            rRel[col * 3 + 0] = anchorMatrixAr[0] * c0 + anchorMatrixAr[1] * c1 + anchorMatrixAr[2] * c2
            rRel[col * 3 + 1] = anchorMatrixAr[4] * c0 + anchorMatrixAr[5] * c1 + anchorMatrixAr[6] * c2
            rRel[col * 3 + 2] = anchorMatrixAr[8] * c0 + anchorMatrixAr[9] * c1 + anchorMatrixAr[10] * c2
        }

        // Apply inverse user yaw around ARCore +Y so dragging rotates the subject in place.
        val cosY = cos(-yawOffsetRad.toDouble())
        val sinY = sin(-yawOffsetRad.toDouble())

        val yawTx = (cosY * relTx + sinY * relTz) * invScale
        val yawTy = relTy * invScale
        val yawTz = (-sinY * relTx + cosY * relTz) * invScale

        // Apply R_y(-yaw) to each basis column of R_rel, then map Y-up -> Z-up: (x, y, z) -> (x, -z, y).
        val out = DoubleArray(16)
        for (col in 0 until 3) {
            val bx = rRel[col * 3 + 0]
            val by = rRel[col * 3 + 1]
            val bz = rRel[col * 3 + 2]
            val rx = cosY * bx + sinY * bz
            val ry = by
            val rz = -sinY * bx + cosY * bz
            // Map ARCore (rx, ry, rz) -> Linkpoint Z-up (rx, -rz, ry)
            out[col * 4 + 0] = rx
            out[col * 4 + 1] = -rz
            out[col * 4 + 2] = ry
            out[col * 4 + 3] = 0.0
        }

        out[12] = subjectBasePos.x.toDouble() + yawTx
        out[13] = subjectBasePos.y.toDouble() - yawTz
        out[14] = subjectBasePos.z.toDouble() + yawTy
        out[15] = 1.0
        return out
    }

    /**
     * Build a default virtual anchor matrix in front of the current ARCore camera when no
     * horizontal surface has been tapped yet, so the avatar still tracks smoothly in 6DoF.
     */
    fun buildDefaultAnchorInFrontOfCamera(
        cameraMatrixAr: FloatArray,
        distanceMeters: Float = DEFAULT_ANCHOR_DISTANCE_METERS,
    ): FloatArray {
        val out = FloatArray(16)
        out[0] = 1f
        out[5] = 1f
        out[10] = 1f
        out[15] = 1f
        if (cameraMatrixAr.size < 16) return out
        // Forward vector in ARCore camera coordinates is -Z (column 2 negated), projected onto XZ plane.
        val fx = -cameraMatrixAr[8]
        val fz = -cameraMatrixAr[10]
        val horizLen = sqrt((fx * fx + fz * fz).toDouble()).toFloat()
        val nx = if (horizLen > 1e-4f) fx / horizLen else 0f
        val nz = if (horizLen > 1e-4f) fz / horizLen else -1f
        out[12] = cameraMatrixAr[12] + nx * distanceMeters
        out[13] = cameraMatrixAr[13] - 0.85f
        out[14] = cameraMatrixAr[14] + nz * distanceMeters
        return out
    }

    /** Convert a column-major 4x4 FloatArray projection matrix to DoubleArray for Filament Camera. */
    fun floatMatrixToDouble(src: FloatArray): DoubleArray {
        val out = DoubleArray(16)
        val count = minOf(src.size, 16)
        for (i in 0 until count) {
            out[i] = src[i].toDouble()
        }
        return out
    }

    /**
     * Adjust an ARCore column-major 4x4 projection matrix for a different target aspect ratio
     * (e.g., 16:9 MP4 video recording from a portrait phone viewport) while preserving vertical FOV.
     */
    fun adaptProjectionForAspect(
        arProjection: DoubleArray,
        displayAspect: Double,
        targetAspect: Double,
    ): DoubleArray {
        val out = arProjection.copyOf(16)
        if (displayAspect.isFinite() && targetAspect.isFinite() && displayAspect > 1e-4 && targetAspect > 1e-4) {
            out[0] = out[0] * (displayAspect / targetAspect)
        }
        return out
    }

    /**
     * Compute aspect-adjusted fullscreen camera quad UVs matching [adaptProjectionForAspect] for
     * [targetAspect] while preserving vertical FOV and display center alignment.
     *
     * Expects 8 floats in quad vertex order `(-1,-1), (+1,-1), (-1,+1), (+1,+1)` as produced by
     * ARCore `transformCoordinates2d`. Works across all 0°/90°/180°/270° sensor orientations by
     * scaling each horizontal edge `(v0->v1)` and `(v2->v3)` about its midpoint by
     * `targetAspect / displayAspect`. Writes into [out] to avoid per-frame allocations.
     */
    fun adaptCameraQuadUvsForAspect(
        displayUvs: FloatArray,
        displayAspect: Double,
        targetAspect: Double,
        out: FloatArray = FloatArray(8),
    ): FloatArray {
        require(displayUvs.size >= 8) { "displayUvs must have at least 8 floats" }
        require(out.size >= 8) { "out must have at least 8 floats" }
        if (!displayAspect.isFinite() || !targetAspect.isFinite() || displayAspect <= 1e-4 || targetAspect <= 1e-4) {
            displayUvs.copyInto(out, 0, 0, 8)
            return out
        }
        val scaleX = (targetAspect / displayAspect).toFloat()
        if (!scaleX.isFinite() || abs(scaleX - 1f) <= 1e-5f) {
            displayUvs.copyInto(out, 0, 0, 8)
            return out
        }

        // Bottom edge: vertex 0 (-1, -1) to vertex 1 (+1, -1)
        val uBottomCenter = 0.5f * (displayUvs[0] + displayUvs[2])
        val vBottomCenter = 0.5f * (displayUvs[1] + displayUvs[3])
        val duBottomHalf = 0.5f * (displayUvs[2] - displayUvs[0]) * scaleX
        val dvBottomHalf = 0.5f * (displayUvs[3] - displayUvs[1]) * scaleX
        out[0] = uBottomCenter - duBottomHalf
        out[1] = vBottomCenter - dvBottomHalf
        out[2] = uBottomCenter + duBottomHalf
        out[3] = vBottomCenter + dvBottomHalf

        // Top edge: vertex 2 (-1, +1) to vertex 3 (+1, +1)
        val uTopCenter = 0.5f * (displayUvs[4] + displayUvs[6])
        val vTopCenter = 0.5f * (displayUvs[5] + displayUvs[7])
        val duTopHalf = 0.5f * (displayUvs[6] - displayUvs[4]) * scaleX
        val dvTopHalf = 0.5f * (displayUvs[7] - displayUvs[5]) * scaleX
        out[4] = uTopCenter - duTopHalf
        out[5] = vTopCenter - dvTopHalf
        out[6] = uTopCenter + duTopHalf
        out[7] = vTopCenter + dvTopHalf
        return out
    }
}

/**
 * Temporal EMA smoother and coordinate converter for ARCore Environmental HDR light estimation.
 * Smoothly blends directional light direction, color, intensity, and 9-band spherical harmonics
 * across frames so moving between warm indoor and bright outdoor rooms never snaps or flickers.
 */
class ArCoreHdrLightSmoother(
    private val timeConstantSeconds: Float = DEFAULT_TIME_CONSTANT_SECONDS,
) {
    private var hasState = false
    private var dirX = 0f
    private var dirY = 0.4f
    private var dirZ = -0.9165f
    private var colorR = 1f
    private var colorG = 1f
    private var colorB = 1f
    private var intensityLux = DEFAULT_INTENSITY_LUX
    private val sh = FloatArray(SH_FLOAT_COUNT)
    private val ambient = FloatArray(3)

    /** Reset all smoothing state (e.g., when restarting an ARCore session or toggling Live Light Match). */
    fun reset() {
        hasState = false
        sh.fill(0f)
        ambient.fill(0f)
    }

    /**
     * Convert raw ARCore Environmental HDR light estimate values into Linkpoint Z-up space and
     * advance the exponential moving average by [dtSeconds].
     *
     * @param mainLightDirAr 3-float direction TO the main light in ARCore Y-up space.
     * @param mainLightIntensityRgb 3-float linear RGB intensity from ARCore `getEnvironmentalHdrMainLightIntensity`.
     * @param ambientShAr 27-float (9x3) spherical harmonics from ARCore `getEnvironmentalHdrAmbientSphericalHarmonics`.
     * @param anchorYawOffsetRad Current user anchor yaw rotation around vertical axis.
     * @param dtSeconds Elapsed frame delta time in seconds.
     * @param timestampNanos ARCore frame timestamp.
     */
    fun update(
        mainLightDirAr: FloatArray,
        mainLightIntensityRgb: FloatArray,
        ambientShAr: FloatArray,
        anchorYawOffsetRad: Float = 0f,
        dtSeconds: Float = 0.016f,
        timestampNanos: Long = 0L,
    ): ArCoreHdrLightEstimate {
        // ARCore returns direction TOWARD the light; Filament LightManager.setDirection expects
        // light-travel direction (FROM light toward scene), so negate and rotate Y-up -> Z-up.
        val rawToX = mainLightDirAr.getOrElse(0) { 0f }.finiteOrDefault(0f)
        val rawToY = mainLightDirAr.getOrElse(1) { 1f }.finiteOrDefault(1f)
        val rawToZ = mainLightDirAr.getOrElse(2) { 0f }.finiteOrDefault(0f)

        val cosY = cos(-anchorYawOffsetRad.toDouble()).toFloat()
        val sinY = sin(-anchorYawOffsetRad.toDouble()).toFloat()
        val rotToX = cosY * rawToX + sinY * rawToZ
        val rotToY = rawToY
        val rotToZ = -sinY * rawToX + cosY * rawToZ

        // Convert to Linkpoint Z-up and negate for Filament light-travel vector.
        var travelX = -rotToX
        var travelY = rotToZ
        var travelZ = -rotToY
        // Keep directional light predominantly downward so contact shadows always project onto the floor.
        if (travelZ > -MIN_DOWNWARD_Z) {
            travelZ = -MIN_DOWNWARD_Z
        }
        val len = sqrt((travelX * travelX + travelY * travelY + travelZ * travelZ).toDouble()).toFloat()
        if (len > 1e-4f) {
            travelX /= len
            travelY /= len
            travelZ /= len
        } else {
            travelX = 0f
            travelY = 0.35f
            travelZ = -0.9367f
        }

        // Extract normalized linear RGB color and Filament lux intensity from ARCore HDR RGB.
        val rRaw = mainLightIntensityRgb.getOrElse(0) { 1f }.finiteOrDefault(1f).coerceAtLeast(0f)
        val gRaw = mainLightIntensityRgb.getOrElse(1) { 1f }.finiteOrDefault(1f).coerceAtLeast(0f)
        val bRaw = mainLightIntensityRgb.getOrElse(2) { 1f }.finiteOrDefault(1f).coerceAtLeast(0f)
        val maxChannel = max(rRaw, max(gRaw, bRaw))
        val targetColorR: Float
        val targetColorG: Float
        val targetColorB: Float
        val targetLux: Float
        if (maxChannel > 1e-4f) {
            targetColorR = (rRaw / maxChannel).coerceIn(0f, 1f)
            targetColorG = (gRaw / maxChannel).coerceIn(0f, 1f)
            targetColorB = (bRaw / maxChannel).coerceIn(0f, 1f)
            targetLux = (maxChannel * HDR_TO_LUX_SCALE).coerceIn(MIN_INTENSITY_LUX, MAX_INTENSITY_LUX)
        } else {
            targetColorR = 1f
            targetColorG = 1f
            targetColorB = 1f
            targetLux = MIN_INTENSITY_LUX
        }

        // Convert 9-band spherical harmonics from ARCore Y-up to Linkpoint Z-up.
        val targetSh = convertArCoreShToWorldZUp(ambientShAr)
        val targetAmbientR = (targetSh[0] * SH_L0_TO_AMBIENT).coerceIn(0.08f, 1.5f)
        val targetAmbientG = (targetSh[1] * SH_L0_TO_AMBIENT).coerceIn(0.08f, 1.5f)
        val targetAmbientB = (targetSh[2] * SH_L0_TO_AMBIENT).coerceIn(0.08f, 1.5f)

        val alpha = if (!hasState) {
            1f
        } else {
            val safeDt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0.001f, 0.25f) else 0.016f
            val tau = timeConstantSeconds.coerceAtLeast(0.01f)
            (1.0 - exp((-safeDt / tau).toDouble())).toFloat().coerceIn(0.02f, 1f)
        }

        dirX += (travelX - dirX) * alpha
        dirY += (travelY - dirY) * alpha
        dirZ += (travelZ - dirZ) * alpha
        val smoothedLen = sqrt((dirX * dirX + dirY * dirY + dirZ * dirZ).toDouble()).toFloat()
        if (smoothedLen > 1e-4f) {
            dirX /= smoothedLen
            dirY /= smoothedLen
            dirZ /= smoothedLen
        }

        colorR += (targetColorR - colorR) * alpha
        colorG += (targetColorG - colorG) * alpha
        colorB += (targetColorB - colorB) * alpha
        intensityLux += (targetLux - intensityLux) * alpha

        for (i in 0 until SH_FLOAT_COUNT) {
            sh[i] += (targetSh[i] - sh[i]) * alpha
        }
        ambient[0] += (targetAmbientR - ambient[0]) * alpha
        ambient[1] += (targetAmbientG - ambient[1]) * alpha
        ambient[2] += (targetAmbientB - ambient[2]) * alpha
        hasState = true

        return ArCoreHdrLightEstimate(
            directionX = dirX,
            directionY = dirY,
            directionZ = dirZ,
            colorR = colorR,
            colorG = colorG,
            colorB = colorB,
            intensityLux = intensityLux,
            shCoefficients = sh.copyOf(),
            ambientRgb = ambient.copyOf(),
            timestampNanos = timestampNanos,
        )
    }

    companion object {
        const val SH_FLOAT_COUNT = 27
        const val DEFAULT_TIME_CONSTANT_SECONDS = 0.18f
        const val DEFAULT_INTENSITY_LUX = 35_000f
        const val MIN_INTENSITY_LUX = 5_000f
        const val MAX_INTENSITY_LUX = 110_000f
        private const val HDR_TO_LUX_SCALE = 55_000f
        private const val MIN_DOWNWARD_Z = 0.28f
        private const val SH_L0_TO_AMBIENT = 0.85f

        /**
         * Convert ARCore 9-band spherical harmonics (Y-up: L0, L1(y,z,x), L2(xy,yz,3z^2-1,xz,x^2-y^2))
         * into Linkpoint Z-up space via `(x, y, z)_AR -> (x, -z, y)_SL`.
         */
        fun convertArCoreShToWorldZUp(src: FloatArray): FloatArray {
            val out = FloatArray(SH_FLOAT_COUNT)
            if (src.size < SH_FLOAT_COUNT) {
                // Safe neutral grey ambient L0 fallback.
                out[0] = 0.35f
                out[1] = 0.35f
                out[2] = 0.35f
                return out
            }
            for (c in 0 until 3) {
                val l0 = src[0 * 3 + c].finiteOrDefault(0.35f).coerceIn(0f, 8f)
                val l1y = src[1 * 3 + c].finiteOrDefault(0f).coerceIn(-4f, 4f)
                val l1z = src[2 * 3 + c].finiteOrDefault(0f).coerceIn(-4f, 4f)
                val l1x = src[3 * 3 + c].finiteOrDefault(0f).coerceIn(-4f, 4f)

                val l2xy = src[4 * 3 + c].finiteOrDefault(0f).coerceIn(-4f, 4f)
                val l2yz = src[5 * 3 + c].finiteOrDefault(0f).coerceIn(-4f, 4f)
                val l2z2 = src[6 * 3 + c].finiteOrDefault(0f).coerceIn(-4f, 4f)
                val l2xz = src[7 * 3 + c].finiteOrDefault(0f).coerceIn(-4f, 4f)
                val l2x2y2 = src[8 * 3 + c].finiteOrDefault(0f).coerceIn(-4f, 4f)

                // Band 0 (DC) is rotation-invariant.
                out[0 * 3 + c] = l0
                // Band 1: y_SL = -z_AR, z_SL = y_AR, x_SL = x_AR
                out[1 * 3 + c] = -l1z
                out[2 * 3 + c] = l1y
                out[3 * 3 + c] = l1x
                // Band 2 under +90 deg X rotation:
                // xy_SL = -xz_AR, yz_SL = -yz_AR, xz_SL = xy_AR
                out[4 * 3 + c] = -l2xz
                out[5 * 3 + c] = -l2yz
                out[6 * 3 + c] = -0.5f * l2z2 - 0.8660254f * l2x2y2
                out[7 * 3 + c] = l2xy
                out[8 * 3 + c] = -0.8660254f * l2z2 + 0.5f * l2x2y2
            }
            return out
        }

        private fun Float.finiteOrDefault(default: Float): Float = if (isFinite() && abs(this) < 1e6f) this else default
    }
}
