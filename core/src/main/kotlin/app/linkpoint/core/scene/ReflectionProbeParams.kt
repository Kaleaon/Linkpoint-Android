package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Reflection probe extra-parameter block (`PARAMS_REFLECTION_PROBE = 0x90`,
 * `LLReflectionProbeParams` in official viewer `indra/llprimitive/llprimitive.h`
 * and `llprimitive.cpp`).
 *
 * Wire layout (9 bytes, little-endian):
 * - `ambiance` (F32, offset 0): local ambient / sky IBL scale (`0.0` = fully enclosed interior, `1.0` = full sky ambiance).
 * - `clip_distance` (F32, offset 4): near clip plane distance in metres.
 * - `flags` (U8, offset 8): bitfield (`0x01` box volume vs sphere/ellipsoid, `0x02` dynamic, `0x04` mirror).
 */
const val PARAMS_REFLECTION_PROBE = 0x90
const val REFLECTION_PROBE_PAYLOAD_SIZE = 9

const val REFLECTION_PROBE_FLAG_BOX = 0x01
const val REFLECTION_PROBE_FLAG_DYNAMIC = 0x02
const val REFLECTION_PROBE_FLAG_MIRROR = 0x04

const val REFLECTION_PROBE_MIN_AMBIANCE = 0f
const val REFLECTION_PROBE_MAX_AMBIANCE = 100f
const val REFLECTION_PROBE_MIN_CLIP_DISTANCE = 0f

private fun readProbeF32Le(data: ByteArray, offset: Int): Float {
    val bits = (data[offset].toInt() and 0xFF) or
        ((data[offset + 1].toInt() and 0xFF) shl 8) or
        ((data[offset + 2].toInt() and 0xFF) shl 16) or
        ((data[offset + 3].toInt() and 0xFF) shl 24)
    return Float.fromBits(bits)
}

private fun writeProbeF32Le(out: ByteArray, offset: Int, value: Float) {
    val bits = value.toRawBits()
    out[offset] = (bits and 0xFF).toByte()
    out[offset + 1] = ((bits ushr 8) and 0xFF).toByte()
    out[offset + 2] = ((bits ushr 16) and 0xFF).toByte()
    out[offset + 3] = ((bits ushr 24) and 0xFF).toByte()
}

data class ReflectionProbeParams(
    /** Local ambiance multiplier (`0.0` = dark/enclosed interior, `1.0` = full outdoor sky IBL). */
    val ambiance: Float = 0f,
    /** Near clip distance for probe capture in metres. */
    val clipDistance: Float = 0f,
    /** True for box influence volume (`FLAG_BOX`), false for sphere/ellipsoid volume. */
    val isBox: Boolean = false,
    /** True when the probe updates dynamically (`FLAG_DYNAMIC`). */
    val isDynamic: Boolean = false,
    /** True when the probe is a planar mirror (`FLAG_MIRROR`). */
    val isMirror: Boolean = false,
) {
    /** Reconstructed 8-bit wire flags bitfield. */
    val flags: Int
        get() = (if (isBox) REFLECTION_PROBE_FLAG_BOX else 0) or
            (if (isDynamic) REFLECTION_PROBE_FLAG_DYNAMIC else 0) or
            (if (isMirror) REFLECTION_PROBE_FLAG_MIRROR else 0)

    /** Encode the 9-byte `PARAMS_REFLECTION_PROBE` (0x90) wire payload. */
    fun encode(): ByteArray {
        val out = ByteArray(REFLECTION_PROBE_PAYLOAD_SIZE)
        writeProbeF32Le(out, 0, sanitizeAmbiance(ambiance))
        writeProbeF32Le(out, 4, sanitizeClipDistance(clipDistance))
        out[8] = (flags and 0xFF).toByte()
        return out
    }

    companion object {
        val DEFAULT = ReflectionProbeParams()

        private fun sanitizeAmbiance(value: Float): Float = if (value.isFinite()) value.coerceIn(REFLECTION_PROBE_MIN_AMBIANCE, REFLECTION_PROBE_MAX_AMBIANCE) else 0f

        private fun sanitizeClipDistance(value: Float): Float = if (value.isFinite()) value.coerceAtLeast(REFLECTION_PROBE_MIN_CLIP_DISTANCE) else 0f

        /**
         * Parse a `PARAMS_REFLECTION_PROBE` (0x90) payload.
         * Returns `null` when [data] is shorter than [REFLECTION_PROBE_PAYLOAD_SIZE] (9 bytes).
         * Non-finite floats are clamped to `0f` and unknown flag bits are ignored without throwing.
         */
        fun parse(data: ByteArray): ReflectionProbeParams? {
            if (data.size < REFLECTION_PROBE_PAYLOAD_SIZE) return null
            val ambiance = sanitizeAmbiance(readProbeF32Le(data, 0))
            val clipDistance = sanitizeClipDistance(readProbeF32Le(data, 4))
            val flags = data[8].toInt() and 0xFF
            return ReflectionProbeParams(
                ambiance = ambiance,
                clipDistance = clipDistance,
                isBox = (flags and REFLECTION_PROBE_FLAG_BOX) != 0,
                isDynamic = (flags and REFLECTION_PROBE_FLAG_DYNAMIC) != 0,
                isMirror = (flags and REFLECTION_PROBE_FLAG_MIRROR) != 0,
            )
        }
    }
}

/**
 * Reusable render-thread scratch holder for [ReflectionProbeEvaluator.selectActiveProbesInto].
 *
 * Avoids per-frame `ArrayList`, temporary sorting array, and `Vec3` allocations when selecting
 * the camera-enclosing probe and up to `maxCount - 1` nearest visible secondary probes in a
 * single [SceneStore.forEachReflectionProbe] pass.
 */
class ActiveProbeSelectionScratch(
    capacity: Int = ReflectionProbeEvaluator.DEFAULT_MAX_ACTIVE_PROBES,
) {
    private val initialCap = capacity.coerceAtLeast(1)

    /** Camera-enclosing probe resolved with doorway hysteresis, or `null` when outdoors. */
    var enclosingProbe: SimObject? = null
        internal set

    private val _activeProbes = ArrayList<SimObject>(initialCap)

    /** Ordered active probes (slot 0 = [enclosingProbe] if non-null, then nearest visible secondary probes). */
    val activeProbes: List<SimObject> get() = _activeProbes

    internal val mutableActiveProbes: ArrayList<SimObject> get() = _activeProbes

    internal var secondaryProbes: Array<SimObject?> = arrayOfNulls(initialCap)
    internal var secondaryDist: FloatArray = FloatArray(initialCap)
    internal var secondaryVol: FloatArray = FloatArray(initialCap)
    internal var secondaryId: LongArray = LongArray(initialCap)

    internal fun ensureCapacity(maxCount: Int) {
        if (maxCount <= secondaryProbes.size) return
        secondaryProbes = arrayOfNulls(maxCount)
        secondaryDist = FloatArray(maxCount)
        secondaryVol = FloatArray(maxCount)
        secondaryId = LongArray(maxCount)
    }

    fun clear() {
        enclosingProbe = null
        _activeProbes.clear()
        secondaryProbes.fill(null)
    }
}

/**
 * Zero-allocation reflection probe containment and priority selection.
 *
 * Evaluates active reflection probes in [SceneStore] against a camera world position,
 * choosing the enclosing probe with the smallest volume (tie-broken by ascending `localId`).
 */
object ReflectionProbeEvaluator {
    private const val ELLIPSOID_VOLUME_FACTOR = (PI / 6.0).toFloat()
    private const val MIN_HALF_EXTENT = 1e-4f
    private const val MAX_PARENT_DEPTH = 8

    /** Default spatial hysteresis margin (meters) to prevent probe toggling at boundaries. */
    const val DEFAULT_HYSTERESIS_METERS = 0.25f

    /** Default maximum number of active non-mirror probes selected per frame (matches 4-slot LRU cache). */
    const val DEFAULT_MAX_ACTIVE_PROBES = 4
    private const val MAX_HYSTERESIS_HALF_EXTENT_RATIO = 0.25f

    /** Volume of a probe prim's influence region (`|sx*sy*sz|` for box, `(pi/6)*|sx*sy*sz|` for ellipsoid). */
    fun volume(scaleX: Float, scaleY: Float, scaleZ: Float, isBox: Boolean): Float {
        val boxVol = abs(scaleX * scaleY * scaleZ)
        if (!boxVol.isFinite() || boxVol <= 0f) return Float.POSITIVE_INFINITY
        return if (isBox) boxVol else boxVol * ELLIPSOID_VOLUME_FACTOR
    }

    /**
     * Returns true when world-space point `(camX, camY, camZ)` lies inside the oriented box
     * or ellipsoid defined by world center `(posX, posY, posZ)`, unit rotation `(rotX, rotY, rotZ, rotW)`,
     * and full extents `(scaleX, scaleY, scaleZ)`. Performs zero heap allocations.
     */
    fun containsPoint(
        camX: Float,
        camY: Float,
        camZ: Float,
        posX: Float,
        posY: Float,
        posZ: Float,
        rotX: Float,
        rotY: Float,
        rotZ: Float,
        rotW: Float,
        scaleX: Float,
        scaleY: Float,
        scaleZ: Float,
        isBox: Boolean,
        marginMeters: Float = 0f,
    ): Boolean {
        val baseHx = abs(scaleX) * 0.5f
        val baseHy = abs(scaleY) * 0.5f
        val baseHz = abs(scaleZ) * 0.5f
        if (baseHx < MIN_HALF_EXTENT || baseHy < MIN_HALF_EXTENT || baseHz < MIN_HALF_EXTENT) return false

        val safeMargin = if (marginMeters.isFinite() && marginMeters > 0f) marginMeters else 0f
        val hx = baseHx + minOf(safeMargin, baseHx * MAX_HYSTERESIS_HALF_EXTENT_RATIO)
        val hy = baseHy + minOf(safeMargin, baseHy * MAX_HYSTERESIS_HALF_EXTENT_RATIO)
        val hz = baseHz + minOf(safeMargin, baseHz * MAX_HYSTERESIS_HALF_EXTENT_RATIO)

        val dx = camX - posX
        val dy = camY - posY
        val dz = camZ - posZ

        // Rotate (dx, dy, dz) by conjugate of unit quaternion q = (rotX, rotY, rotZ, rotW):
        // q* = (-rotX, -rotY, -rotZ, rotW); v' = v + 2 * cross(q*.xyz, cross(q*.xyz, v) + q*.w * v)
        val qx = -rotX
        val qy = -rotY
        val qz = -rotZ
        val qw = rotW

        val tx = 2f * (qy * dz - qz * dy)
        val ty = 2f * (qz * dx - qx * dz)
        val tz = 2f * (qx * dy - qy * dx)

        val lx = dx + qw * tx + (qy * tz - qz * ty)
        val ly = dy + qw * ty + (qz * tx - qx * tz)
        val lz = dz + qw * tz + (qx * ty - qy * tx)

        val nx = lx / hx
        val ny = ly / hy
        val nz = lz / hz
        return if (isBox) {
            abs(nx) <= 1f && abs(ny) <= 1f && abs(nz) <= 1f
        } else {
            nx * nx + ny * ny + nz * nz <= 1f
        }
    }

    /**
     * Finds the smallest reflection probe in [scene] that encloses `(camX, camY, camZ)`,
     * or `null` if the camera is outside all matching reflection probes. Allocates nothing on the hot path.
     *
     * When [includeMirrors] is `false`, planar mirror probes (`probe.isMirror == true`) are skipped
     * so local cubemap capture and ambient volume attenuation select only non-mirror room probes.
     *
     * When [previousProbeLocalId] is non-null and [hysteresisMeters] > 0, keeps the previous probe
     * active while the camera remains within its expanded hysteresis boundary (up to
     * `min(hysteresisMeters, halfExtent * 0.25)`) unless the camera enters a strictly smaller
     * enclosing probe. This prevents rapid oscillation when hovering near room doorways or probe edges.
     */
    fun findEnclosingProbe(
        scene: SceneStore,
        camX: Float,
        camY: Float,
        camZ: Float,
        includeMirrors: Boolean = true,
        previousProbeLocalId: Long? = null,
        hysteresisMeters: Float = 0f,
    ): SimObject? {
        if (!scene.hasReflectionProbes) return null
        var best: SimObject? = null
        var bestVolume = Float.POSITIVE_INFINITY
        var bestLocalId = Long.MAX_VALUE

        scene.forEachReflectionProbe { obj ->
            val probe = obj.reflectionProbe ?: return@forEachReflectionProbe
            if (!includeMirrors && probe.isMirror) return@forEachReflectionProbe
            val sx = obj.scale.x
            val sy = obj.scale.y
            val sz = obj.scale.z
            val vol = volume(sx, sy, sz, probe.isBox)
            if (vol > bestVolume || (vol == bestVolume && obj.localId >= bestLocalId)) {
                return@forEachReflectionProbe
            }

            if (containsObjectPoint(scene, obj, probe.isBox, camX, camY, camZ, marginMeters = 0f)) {
                best = obj
                bestVolume = vol
                bestLocalId = obj.localId
            }
        }

        if (previousProbeLocalId != null &&
            hysteresisMeters.isFinite() &&
            hysteresisMeters > 0f &&
            best?.localId != previousProbeLocalId
        ) {
            val prevObj = scene.get(previousProbeLocalId)
            val prevProbe = prevObj?.reflectionProbe
            if (prevObj != null && prevProbe != null && (includeMirrors || !prevProbe.isMirror)) {
                val prevVolume = volume(prevObj.scale.x, prevObj.scale.y, prevObj.scale.z, prevProbe.isBox)
                val enteringSmallerNestedProbe = best != null && bestVolume < prevVolume
                if (!enteringSmallerNestedProbe &&
                    containsObjectPoint(scene, prevObj, prevProbe.isBox, camX, camY, camZ, marginMeters = hysteresisMeters)
                ) {
                    return prevObj
                }
            }
        }
        return best
    }

    /**
     * Single-pass, zero-allocation probe selection writing the camera-enclosing probe (with
     * doorway hysteresis) and up to `maxCount - 1` nearest frustum-visible secondary probes into
     * [out] during one [SceneStore.forEachReflectionProbe] iteration.
     *
     * Preserves exact enclosing-probe selection, doorway hysteresis, frustum culling, and
     * secondary tie-breaking (ascending surface distance, smaller volume, ascending `localId`).
     */
    fun selectActiveProbesInto(
        scene: SceneStore,
        camX: Float,
        camY: Float,
        camZ: Float,
        out: ActiveProbeSelectionScratch,
        maxCount: Int = DEFAULT_MAX_ACTIVE_PROBES,
        includeMirrors: Boolean = false,
        previousCameraProbeLocalId: Long? = null,
        hysteresisMeters: Float = DEFAULT_HYSTERESIS_METERS,
        maxDistanceMeters: Float = Float.POSITIVE_INFINITY,
        culler: FrustumCuller? = null,
    ) {
        out.enclosingProbe = null
        out.mutableActiveProbes.clear()
        if (!scene.hasReflectionProbes || maxCount <= 0) return

        val collectSecondary = maxCount > 1
        if (collectSecondary) {
            out.ensureCapacity(maxCount)
        }
        val selected = out.secondaryProbes
        val selectedDist = out.secondaryDist
        val selectedVol = out.secondaryVol
        val selectedId = out.secondaryId
        var selectedCount = 0

        var bestEnclosing: SimObject? = null
        var bestEnclosingVolume = Float.POSITIVE_INFINITY
        var bestEnclosingLocalId = Long.MAX_VALUE

        scene.forEachReflectionProbe { obj ->
            val probe = obj.reflectionProbe ?: return@forEachReflectionProbe
            if (!includeMirrors && probe.isMirror) return@forEachReflectionProbe
            val sx = obj.scale.x
            val sy = obj.scale.y
            val sz = obj.scale.z
            val absSx = abs(sx)
            val absSy = abs(sy)
            val absSz = abs(sz)
            val vol = volume(sx, sy, sz, probe.isBox)
            if (!vol.isFinite() ||
                absSx * 0.5f < MIN_HALF_EXTENT ||
                absSy * 0.5f < MIN_HALF_EXTENT ||
                absSz * 0.5f < MIN_HALF_EXTENT
            ) {
                return@forEachReflectionProbe
            }

            // Accumulate world transform in scalar registers (zero allocation).
            var px = obj.position.x
            var py = obj.position.y
            var pz = obj.position.z
            var rx = obj.rotation.x
            var ry = obj.rotation.y
            var rz = obj.rotation.z
            var rw = obj.rotation.w
            var curParentId = obj.parentId
            var depth = 0
            while (curParentId != 0L) {
                val parent = scene.get(curParentId)
                if (parent == null || ++depth > MAX_PARENT_DEPTH) {
                    return@forEachReflectionProbe
                }
                val prx = parent.rotation.x
                val pry = parent.rotation.y
                val prz = parent.rotation.z
                val prw = parent.rotation.w

                val tx = 2f * (pry * pz - prz * py)
                val ty = 2f * (prz * px - prx * pz)
                val tz = 2f * (prx * py - pry * px)
                px = parent.position.x + px + prw * tx + (pry * tz - prz * ty)
                py = parent.position.y + py + prw * ty + (prz * tx - prx * tz)
                pz = parent.position.z + pz + prw * tz + (prx * ty - pry * tx)

                val nrx = prw * rx + prx * rw + pry * rz - prz * ry
                val nry = prw * ry - prx * rz + pry * rw + prz * rx
                val nrz = prw * rz + prx * ry - pry * rx + prz * rw
                val nrw = prw * rw - prx * rx - pry * ry - prz * rz
                rx = nrx
                ry = nry
                rz = nrz
                rw = nrw
                curParentId = parent.parentId
            }

            if (vol < bestEnclosingVolume || (vol == bestEnclosingVolume && obj.localId < bestEnclosingLocalId)) {
                if (containsPoint(
                        camX, camY, camZ,
                        px, py, pz,
                        rx, ry, rz, rw,
                        sx, sy, sz,
                        probe.isBox,
                        marginMeters = 0f,
                    )
                ) {
                    bestEnclosing = obj
                    bestEnclosingVolume = vol
                    bestEnclosingLocalId = obj.localId
                }
            }

            if (!collectSecondary) return@forEachReflectionProbe

            val boundingRadius = 0.5f * sqrt(absSx * absSx + absSy * absSy + absSz * absSz)
            val dx = px - camX
            val dy = py - camY
            val dz = pz - camZ
            val centerDist = sqrt(dx * dx + dy * dy + dz * dz)
            val surfaceDist = (centerDist - boundingRadius).coerceAtLeast(0f)
            if (maxDistanceMeters.isFinite() && surfaceDist > maxDistanceMeters) {
                return@forEachReflectionProbe
            }
            if (selectedCount == maxCount &&
                !isBetterCandidate(
                    dist = surfaceDist,
                    vol = vol,
                    localId = obj.localId,
                    otherDist = selectedDist[maxCount - 1],
                    otherVol = selectedVol[maxCount - 1],
                    otherLocalId = selectedId[maxCount - 1],
                )
            ) {
                return@forEachReflectionProbe
            }
            if (culler != null && !culler.intersectsSphere(px, py, pz, boundingRadius)) {
                return@forEachReflectionProbe
            }

            // Insertion sort into the small bounded array (up to maxCount candidates so excluding
            // cameraProbe still preserves maxCount - 1 secondary probes).
            var insertAt = selectedCount
            while (insertAt > 0 && isBetterCandidate(
                    dist = surfaceDist,
                    vol = vol,
                    localId = obj.localId,
                    otherDist = selectedDist[insertAt - 1],
                    otherVol = selectedVol[insertAt - 1],
                    otherLocalId = selectedId[insertAt - 1],
                )
            ) {
                if (insertAt < maxCount) {
                    selected[insertAt] = selected[insertAt - 1]
                    selectedDist[insertAt] = selectedDist[insertAt - 1]
                    selectedVol[insertAt] = selectedVol[insertAt - 1]
                    selectedId[insertAt] = selectedId[insertAt - 1]
                }
                insertAt--
            }
            if (insertAt < maxCount) {
                selected[insertAt] = obj
                selectedDist[insertAt] = surfaceDist
                selectedVol[insertAt] = vol
                selectedId[insertAt] = obj.localId
                if (selectedCount < maxCount) selectedCount++
            }
        }

        var cameraProbe = bestEnclosing
        if (previousCameraProbeLocalId != null &&
            hysteresisMeters.isFinite() &&
            hysteresisMeters > 0f &&
            cameraProbe?.localId != previousCameraProbeLocalId
        ) {
            val prevObj = scene.get(previousCameraProbeLocalId)
            val prevProbe = prevObj?.reflectionProbe
            if (prevObj != null && prevProbe != null && (includeMirrors || !prevProbe.isMirror)) {
                val prevVolume = volume(prevObj.scale.x, prevObj.scale.y, prevObj.scale.z, prevProbe.isBox)
                val enteringSmallerNestedProbe = cameraProbe != null && bestEnclosingVolume < prevVolume
                if (!enteringSmallerNestedProbe &&
                    containsObjectPoint(scene, prevObj, prevProbe.isBox, camX, camY, camZ, marginMeters = hysteresisMeters)
                ) {
                    cameraProbe = prevObj
                }
            }
        }

        out.enclosingProbe = cameraProbe
        val activeList = out.mutableActiveProbes
        if (cameraProbe != null) {
            val _ = activeList.add(cameraProbe)
        }
        for (i in 0 until selectedCount) {
            val candidate = selected[i]
            selected[i] = null
            if (candidate == null || activeList.size >= maxCount) continue
            if (cameraProbe != null && candidate.localId == cameraProbe.localId) continue
            val _ = activeList.add(candidate)
        }
    }

    /**
     * Selects up to [maxCount] prioritized active non-mirror reflection probes near `(camX, camY, camZ)`.
     *
     * Slot 0 is always the camera-enclosing probe (resolved with [previousCameraProbeLocalId] and
     * [hysteresisMeters] so doorway hysteresis is preserved). Remaining slots are filled with the
     * nearest visible probes within [maxDistanceMeters] and intersecting [culler] (when non-null),
     * ordered by ascending surface distance, then smaller volume, then ascending `localId`.
     */
    fun selectActiveProbes(
        scene: SceneStore,
        camX: Float,
        camY: Float,
        camZ: Float,
        maxCount: Int = DEFAULT_MAX_ACTIVE_PROBES,
        includeMirrors: Boolean = false,
        previousCameraProbeLocalId: Long? = null,
        hysteresisMeters: Float = DEFAULT_HYSTERESIS_METERS,
        maxDistanceMeters: Float = Float.POSITIVE_INFINITY,
        culler: FrustumCuller? = null,
    ): List<SimObject> {
        if (!scene.hasReflectionProbes || maxCount <= 0) return emptyList()
        val scratch = ActiveProbeSelectionScratch(maxCount)
        selectActiveProbesInto(
            scene = scene,
            camX = camX,
            camY = camY,
            camZ = camZ,
            out = scratch,
            maxCount = maxCount,
            includeMirrors = includeMirrors,
            previousCameraProbeLocalId = previousCameraProbeLocalId,
            hysteresisMeters = hysteresisMeters,
            maxDistanceMeters = maxDistanceMeters,
            culler = culler,
        )
        return if (scratch.activeProbes.isEmpty()) emptyList() else scratch.activeProbes
    }

    /**
     * Finds the smallest reflection probe among [candidates] (typically the up-to-4 active probes
     * returned by [selectActiveProbes]) that encloses `(pointX, pointY, pointZ)`, or `null` if
     * none encloses the point.
     */
    fun findEnclosingProbeAmong(
        scene: SceneStore,
        pointX: Float,
        pointY: Float,
        pointZ: Float,
        candidates: List<SimObject>,
        boxOnly: Boolean = true,
    ): SimObject? {
        if (candidates.isEmpty()) return null
        var best: SimObject? = null
        var bestVolume = Float.POSITIVE_INFINITY
        var bestLocalId = Long.MAX_VALUE
        for (obj in candidates) {
            val probe = obj.reflectionProbe ?: continue
            if (probe.isMirror) continue
            if (boxOnly && !probe.isBox) continue
            val vol = volume(obj.scale.x, obj.scale.y, obj.scale.z, probe.isBox)
            if (vol > bestVolume || (vol == bestVolume && obj.localId >= bestLocalId)) {
                continue
            }
            if (containsObjectPoint(scene, obj, probe.isBox, pointX, pointY, pointZ, marginMeters = 0f)) {
                best = obj
                bestVolume = vol
                bestLocalId = obj.localId
            }
        }
        return best
    }

    private fun isBetterCandidate(
        dist: Float,
        vol: Float,
        localId: Long,
        otherDist: Float,
        otherVol: Float,
        otherLocalId: Long,
    ): Boolean {
        if (dist != otherDist) return dist < otherDist
        if (vol != otherVol) return vol < otherVol
        return localId < otherLocalId
    }

    private fun containsObjectPoint(
        scene: SceneStore,
        obj: SimObject,
        isBox: Boolean,
        camX: Float,
        camY: Float,
        camZ: Float,
        marginMeters: Float,
    ): Boolean {
        // Accumulate world transform in scalar registers (zero allocation).
        var px = obj.position.x
        var py = obj.position.y
        var pz = obj.position.z
        var rx = obj.rotation.x
        var ry = obj.rotation.y
        var rz = obj.rotation.z
        var rw = obj.rotation.w

        var curParentId = obj.parentId
        var depth = 0
        while (curParentId != 0L) {
            val parent = scene.get(curParentId)
            if (parent == null || ++depth > MAX_PARENT_DEPTH) {
                return false
            }
            val prx = parent.rotation.x
            val pry = parent.rotation.y
            val prz = parent.rotation.z
            val prw = parent.rotation.w

            // p.position + p.rotation.rotate(pos)
            val tx = 2f * (pry * pz - prz * py)
            val ty = 2f * (prz * px - prx * pz)
            val tz = 2f * (prx * py - pry * px)
            px = parent.position.x + px + prw * tx + (pry * tz - prz * ty)
            py = parent.position.y + py + prw * ty + (prz * tx - prx * tz)
            pz = parent.position.z + pz + prw * tz + (prx * ty - pry * tx)

            // p.rotation * rot
            val nrx = prw * rx + prx * rw + pry * rz - prz * ry
            val nry = prw * ry - prx * rz + pry * rw + prz * rx
            val nrz = prw * rz + prx * ry - pry * rx + prz * rw
            val nrw = prw * rw - prx * rx - pry * ry - prz * rz
            rx = nrx
            ry = nry
            rz = nrz
            rw = nrw
            curParentId = parent.parentId
        }

        return containsPoint(
            camX, camY, camZ,
            px, py, pz,
            rx, ry, rz, rw,
            obj.scale.x, obj.scale.y, obj.scale.z,
            isBox,
            marginMeters = marginMeters,
        )
    }
}

/**
 * Smoothly tracks the local reflection probe ambiance scale (`1.0` outdoors, `probe.ambiance`
 * inside the smallest enclosing probe) so entering/exiting indoor spaces attenuates outdoor
 * sky IBL without popping or per-frame allocations.
 */
class LocalReflectionProbeAmbiance(
    private val tauSeconds: Float = DEFAULT_TAU_SECONDS,
) {
    /** Current smoothed local ambiance multiplier applied to outdoor sky IBL (`1.0` outdoors). */
    var currentAmbiance: Float = OUTDOOR_AMBIANCE
        private set

    /** Target local ambiance multiplier from the latest enclosing probe (`1.0` outdoors). */
    var targetAmbiance: Float = OUTDOOR_AMBIANCE
        private set

    /** LocalId of the currently enclosing reflection probe, or `null` when outdoors. */
    var activeProbeLocalId: Long? = null
        private set

    /**
     * Advances the smoother toward [enclosingProbe]'s ambiance (`1.0` when `null`).
     * Returns true when [currentAmbiance] moved by a meaningful amount.
     */
    fun update(enclosingProbe: SimObject?, dtSeconds: Float): Boolean {
        val probe = enclosingProbe?.reflectionProbe
        activeProbeLocalId = if (probe != null) enclosingProbe.localId else null
        targetAmbiance = probe?.ambiance?.coerceIn(REFLECTION_PROBE_MIN_AMBIANCE, REFLECTION_PROBE_MAX_AMBIANCE)
            ?: OUTDOOR_AMBIANCE

        val diff = targetAmbiance - currentAmbiance
        if (abs(diff) <= SNAP_EPSILON) {
            if (currentAmbiance == targetAmbiance) return false
            currentAmbiance = targetAmbiance
            return true
        }
        val dt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0f, MAX_DT_SECONDS) else 0f
        if (dt <= 0f) return false
        val alpha = if (tauSeconds <= 0f) 1f else 1f - exp(-dt / tauSeconds)
        val next = currentAmbiance + diff * alpha
        currentAmbiance = if (abs(targetAmbiance - next) <= SNAP_EPSILON) targetAmbiance else next
        return true
    }

    fun reset() {
        currentAmbiance = OUTDOOR_AMBIANCE
        targetAmbiance = OUTDOOR_AMBIANCE
        activeProbeLocalId = null
    }

    companion object {
        const val OUTDOOR_AMBIANCE = 1f
        const val DEFAULT_TAU_SECONDS = 0.25f
        private const val SNAP_EPSILON = 1e-3f
        private const val MAX_DT_SECONDS = 2f
    }
}
