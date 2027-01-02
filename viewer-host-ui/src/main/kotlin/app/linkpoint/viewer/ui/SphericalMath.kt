package app.linkpoint.viewer.ui

import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Projected 2D viewport location of a spherical direction. */
data class ProjectedSphericalPoint(
    /** Normalized horizontal coordinate (`0f` left edge .. `1f` right edge). */
    val normX: Float,
    /** Normalized vertical coordinate (`0f` top edge .. `1f` bottom edge). */
    val normY: Float,
    /** True when the point is in front of the camera and within the visible viewport margin. */
    val visible: Boolean,
)

/** Spherical direction in degrees. */
data class SphericalAngle(
    /** Azimuth heading in `[0f, 360f)`, where `0°` = North (`-Z`) and `90°` = East (`+X`). */
    val yawDeg: Float,
    /** Elevation angle in `[-85f, 85f]`, where `+` tilts upward (`+Y`). */
    val pitchDeg: Float,
)

/** Inward-facing UV sphere geometry buffers for OpenGL ES 3.0 equirectangular rendering. */
class SphericalMeshData(
    val positions: FloatArray,
    val texCoords: FloatArray,
    val indices: ShortArray,
)

/** Compass readout parts for the top heading indicator pill. */
data class CompassHeadingDisplay(
    val leftCardinal: String,
    val centerLabel: String,
    val rightCardinal: String,
)

/**
 * Pure-Kotlin spherical panorama math: heading normalization, `GPano:PoseHeadingDegrees` XMP
 * extraction, inward-facing UV sphere generation, and hotspot projection/unprojection.
 */
object SphericalMath {
    const val MIN_FOV_DEG = 45f
    const val MAX_FOV_DEG = 110f
    const val DEFAULT_FOV_DEG = 75f
    const val MIN_PITCH_DEG = -85f
    const val MAX_PITCH_DEG = 85f

    private const val DEG_TO_RAD = (PI / 180.0).toFloat()
    private const val RAD_TO_DEG = (180.0 / PI).toFloat()
    private val CARDINALS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    private val GPANO_ELEMENT_REGEX = Regex(
        """<GPano:PoseHeadingDegrees>\s*([-+]?\d+(?:\.\d+)?)\s*</GPano:PoseHeadingDegrees>""",
        RegexOption.IGNORE_CASE,
    )
    private val GPANO_ATTR_REGEX = Regex(
        """GPano:PoseHeadingDegrees\s*=\s*["']\s*([-+]?\d+(?:\.\d+)?)\s*["']""",
        RegexOption.IGNORE_CASE,
    )

    fun normalizeYawDegrees(yawDeg: Float): Float {
        if (!yawDeg.isFinite()) return 0f
        var y = yawDeg % 360f
        if (y < 0f) y += 360f
        return if (y >= 360f) 0f else y
    }

    fun clampPitchDegrees(pitchDeg: Float): Float {
        if (!pitchDeg.isFinite()) return 0f
        return pitchDeg.coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)
    }

    fun clampFovDegrees(fovDeg: Float): Float {
        if (!fovDeg.isFinite()) return DEFAULT_FOV_DEG
        return fovDeg.coerceIn(MIN_FOV_DEG, MAX_FOV_DEG)
    }

    /**
     * Extracts `GPano:PoseHeadingDegrees` from an XMP XML packet string, returning a normalized
     * heading in `[0f, 360f)` or `null` if not present or invalid.
     */
    fun extractGpanoPoseHeadingDegrees(xmpText: String?): Float? {
        if (xmpText.isNullOrBlank()) return null
        val raw = GPANO_ELEMENT_REGEX.find(xmpText)?.groupValues?.getOrNull(1)
            ?: GPANO_ATTR_REGEX.find(xmpText)?.groupValues?.getOrNull(1)
            ?: return null
        val parsed = raw.toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
        return normalizeYawDegrees(parsed)
    }

    /**
     * Scans the leading JPEG/XMP header bytes (up to [maxScanBytes]) for an embedded
     * `GPano:PoseHeadingDegrees` tag without decoding the full bitmap.
     */
    fun extractGpanoPoseHeadingDegrees(bytes: ByteArray?, maxScanBytes: Int = 131_072): Float? {
        if (bytes == null || bytes.isEmpty()) return null
        val len = bytes.size.coerceAtMost(maxScanBytes)
        val ascii = String(bytes, 0, len, Charsets.ISO_8859_1)
        return extractGpanoPoseHeadingDegrees(ascii)
    }

    /**
     * Formats the current camera yaw heading into the compass pill labels (e.g. `NW`, `N 004°`, `NE`).
     */
    fun formatCompassHeading(yawDeg: Float): CompassHeadingDisplay {
        val norm = normalizeYawDegrees(yawDeg)
        val rounded = norm.roundToInt() % 360
        val idx = ((norm / 45f).roundToInt()) % CARDINALS.size
        val leftIdx = (idx + CARDINALS.size - 1) % CARDINALS.size
        val rightIdx = (idx + 1) % CARDINALS.size
        val centerCardinal = CARDINALS[idx]
        return CompassHeadingDisplay(
            leftCardinal = CARDINALS[leftIdx],
            centerLabel = String.format(Locale.US, "%s %03d°", centerCardinal, rounded),
            rightCardinal = CARDINALS[rightIdx],
        )
    }

    /**
     * Builds an inward-facing unit UV sphere centered at the origin with `u = 0.5` aligned to `-Z`
     * (`yaw = 0°`), `u = 0.75` to `+X` (`yaw = 90°`), and `v = 0` at zenith `+Y`.
     */
    fun buildInwardSphereMesh(
        stacks: Int = 32,
        slices: Int = 64,
    ): SphericalMeshData {
        val safeStacks = stacks.coerceIn(8, 96)
        val safeSlices = slices.coerceIn(16, 128)
        val vertexCount = (safeStacks + 1) * (safeSlices + 1)
        val positions = FloatArray(vertexCount * 3)
        val texCoords = FloatArray(vertexCount * 2)
        var pIdx = 0
        var tIdx = 0
        for (i in 0..safeStacks) {
            val v = i.toFloat() / safeStacks.toFloat()
            val phi = v * PI.toFloat()
            val sinPhi = sin(phi)
            val cosPhi = cos(phi)
            for (j in 0..safeSlices) {
                val u = j.toFloat() / safeSlices.toFloat()
                val theta = (u - 0.5f) * 2f * PI.toFloat()
                positions[pIdx++] = sinPhi * sin(theta)
                positions[pIdx++] = cosPhi
                positions[pIdx++] = -sinPhi * cos(theta)
                texCoords[tIdx++] = u
                texCoords[tIdx++] = v
            }
        }
        val indexCount = safeStacks * safeSlices * 6
        val indices = ShortArray(indexCount)
        var iIdx = 0
        for (i in 0 until safeStacks) {
            for (j in 0 until safeSlices) {
                val a = (i * (safeSlices + 1) + j).toShort()
                val b = (a + safeSlices + 1).toShort()
                val c = (a + 1).toShort()
                val d = (b + 1).toShort()
                // Inward-facing CCW winding
                indices[iIdx++] = a
                indices[iIdx++] = c
                indices[iIdx++] = b
                indices[iIdx++] = b
                indices[iIdx++] = c
                indices[iIdx++] = d
            }
        }
        return SphericalMeshData(positions = positions, texCoords = texCoords, indices = indices)
    }

    /**
     * Projects a spherical target `(targetYawDeg, targetPitchDeg)` into normalized viewport
     * coordinates `[0, 1] x [0, 1]` for a perspective camera looking at `(cameraYawDeg, cameraPitchDeg)`
     * with vertical [fovDeg] and [aspectRatio] (`width / height`).
     */
    fun projectSphericalToViewport(
        targetYawDeg: Float,
        targetPitchDeg: Float,
        cameraYawDeg: Float,
        cameraPitchDeg: Float,
        fovDeg: Float,
        aspectRatio: Float,
    ): ProjectedSphericalPoint {
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0.01f) aspectRatio else 1f
        val ty = normalizeYawDegrees(targetYawDeg) * DEG_TO_RAD
        val tp = clampPitchDegrees(targetPitchDeg) * DEG_TO_RAD
        val vx = cos(tp) * sin(ty)
        val vy = sin(tp)
        val vz = -cos(tp) * cos(ty)

        val cy = normalizeYawDegrees(cameraYawDeg) * DEG_TO_RAD
        val cp = clampPitchDegrees(cameraPitchDeg) * DEG_TO_RAD

        // Rotate world into camera space: -camYaw around Y, then -camPitch around X.
        val x1 = vx * cos(cy) + vz * sin(cy)
        val z1 = -vx * sin(cy) + vz * cos(cy)
        val y2 = vy * cos(cp) + z1 * sin(cp)
        val z2 = -vy * sin(cp) + z1 * cos(cp)

        if (z2 >= -0.05f) {
            return ProjectedSphericalPoint(normX = -1f, normY = -1f, visible = false)
        }
        val tanHalfV = tan((clampFovDegrees(fovDeg) * DEG_TO_RAD) * 0.5f)
        val ndcX = (x1 / -z2) / (tanHalfV * safeAspect)
        val ndcY = (y2 / -z2) / tanHalfV
        val normX = ndcX * 0.5f + 0.5f
        val normY = 0.5f - ndcY * 0.5f
        val visible = normX in -0.1f..1.1f && normY in -0.1f..1.1f
        return ProjectedSphericalPoint(normX = normX, normY = normY, visible = visible)
    }

    /**
     * Unprojects a normalized viewport tap/drag coordinate `(normX, normY)` in `[0, 1] x [0, 1]`
     * back to a spherical `(yawDeg, pitchDeg)` direction on the unit sphere.
     */
    fun unprojectViewportToSpherical(
        normX: Float,
        normY: Float,
        cameraYawDeg: Float,
        cameraPitchDeg: Float,
        fovDeg: Float,
        aspectRatio: Float,
    ): SphericalAngle {
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0.01f) aspectRatio else 1f
        val tanHalfV = tan((clampFovDegrees(fovDeg) * DEG_TO_RAD) * 0.5f)
        val ndcX = (normX.coerceIn(0f, 1f) - 0.5f) * 2f
        val ndcY = (0.5f - normY.coerceIn(0f, 1f)) * 2f

        val rx = ndcX * tanHalfV * safeAspect
        val ry = ndcY * tanHalfV
        val rz = -1f
        val invLen = 1f / sqrt(rx * rx + ry * ry + rz * rz)
        val cx = rx * invLen
        val cyRay = ry * invLen
        val cz = rz * invLen

        val cy = normalizeYawDegrees(cameraYawDeg) * DEG_TO_RAD
        val cp = clampPitchDegrees(cameraPitchDeg) * DEG_TO_RAD

        // Inverse camera rotation: +camPitch around X, then +camYaw around Y.
        val vy = cyRay * cos(cp) - cz * sin(cp)
        val z1 = cyRay * sin(cp) + cz * cos(cp)
        val vx = cx * cos(cy) - z1 * sin(cy)
        val vz = cx * sin(cy) + z1 * cos(cy)

        val pitchDeg = clampPitchDegrees(asin(vy.coerceIn(-1f, 1f)) * RAD_TO_DEG)
        val yawDeg = normalizeYawDegrees(atan2(vx, -vz) * RAD_TO_DEG)
        return SphericalAngle(yawDeg = yawDeg, pitchDeg = pitchDeg)
    }
}
